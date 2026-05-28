// chaos-failover.js — Validation H2 (LLM failover <2s) et H1 (Redis fallback)
//
// Prérequis:
//   - Script de chaos: Redis KO simulable via `docker compose stop redis`
//   - Gemini timeout simulable via toxiproxy ou en configurant un timeout court
//
// Usage:
//   k6 run --vus 5 --duration 60s src/test/k6/chaos-failover.js

import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend, Counter, Rate } from 'k6/metrics';

const failoverLatency = new Trend('failover_latency_ms');
const groqFallbackCount = new Counter('groq_fallback_count');
const redisFallbackCount = new Counter('redis_fallback_count');
const failoverSuccess = new Rate('failover_success');

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const API_KEY = __ENV.API_KEY || 'test-api-key';
const HEADERS = {
  'Content-Type': 'application/json',
  'Authorization': `Bearer ${API_KEY}`,
};

export const options = {
  thresholds: {
    // H2: failover LLM < 2s (2000ms)
    'failover_latency_ms': ['p(95)<2000'],
    // Au moins 80% des failovers réussissent sans erreur 5xx
    'failover_success': ['rate>0.80'],
  },
  scenarios: {
    chaos_llm_failover: {
      executor: 'constant-vus',
      vus: 5,
      duration: '60s',
      exec: 'llmFailoverTest',
    },
  },
};

export function llmFailoverTest() {
  const clientId = `+237670${__VU}00000@s.whatsapp.net`;

  // Appel LLM avec timeout court pour forcer failover Gemini → Groq
  const start = Date.now();
  const llmRes = http.post(`${BASE_URL}/api/v1/llm/generate`, JSON.stringify({
    clientId: clientId,
    vendorId: 'vendor_001',
    conversationId: 999,
    pricingDecisionId: 1,
    suggestedPrice: 3500,
    maxDiscount: 500,
    minAllowedPrice: 3000,
    articleId: 'tomate_caisse',
    articleName: 'Tomate (caisse)',
    quantity: 50,
    intent: 'inquiry',
    detectedLanguage: 'fr',
    clientSegment: 'street',
    messageHistory: [],
  }), { headers: HEADERS, timeout: '8s' });

  const latency = Date.now() - start;
  failoverLatency.add(latency);

  if (llmRes.status === 200) {
    failoverSuccess.add(true);
    const body = JSON.parse(llmRes.body);
    if (body.data?.fallbackTriggered === true) {
      groqFallbackCount.add(1);
      console.log(`[H2] LLM failover triggered in ${latency}ms — reason: ${body.data?.fallbackReason}`);
    }
  } else {
    failoverSuccess.add(false);
    console.error(`[H2] LLM generation failed: ${llmRes.status} — ${llmRes.body}`);
  }

  // Vérification Redis fallback (H1) — pricing via negotiate
  const pricingRes = http.post(`${BASE_URL}/api/v1/negotiate`, JSON.stringify({
    clientId: clientId,
    vendorId: 'vendor_001',
    articleId: 'tomate_caisse',
    quantity: 50,
    message: 'test pricing',
    messageType: 'text',
    phoneNumber: clientId.replace('@s.whatsapp.net', '').replace('+', ''),
    detectedLanguage: 'fr',    language: 'fr',    language: 'fr',
    clientSegment: 'street',
    intent: 'inquiry',
  }), { headers: HEADERS, timeout: '5s' });

  // ⚠️ Note H1: La détection de fallback Redis nécessite d'ajouter un champ
  // `cacheHit: boolean` dans PricingResponse.java (actuellement inexistant).
  // En attendant, le test vérifie que le pricing répond (200) même sans Redis.
  if (pricingRes.status === 200) {
    // Le pricing a réussi (Redis ou fallback PostgreSQL)
    const pricingBody = JSON.parse(pricingRes.body);
    // TODO Story 1.3: Ajouter cacheHit à PricingResponse.java
    // Quand présent, vérifier: if (pricingBody.data?.cacheHit === false) { ... }
    console.log(`[H1] Pricing responded (status=200) — Redis or PostgreSQL fallback`);
  }

  sleep(2);
}

export function teardown() {
  console.log('\n========================================');
  console.log('CHAOS FAILOVER RÉSULTATS');
  console.log('========================================');
  console.log(`Groq fallback count: ${groqFallbackCount.value}`);
  console.log(`Redis fallback count: ${redisFallbackCount.value}`);
  console.log('========================================\n');
}
