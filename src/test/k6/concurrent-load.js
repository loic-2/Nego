// concurrent-load.js — Validation NFR-6: 50+ messages simultanés
//
// Usage:
//   k6 run --vus 50 --duration 30s src/test/k6/concurrent-load.js

import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend, Counter } from 'k6/metrics';

const pricingLatency = new Trend('concurrent_pricing_latency');
const errors = new Rate('concurrent_errors');
const timeouts = new Counter('concurrent_timeouts');
const successCount = new Counter('concurrent_success');

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const API_KEY = __ENV.API_KEY || 'test-api-key';

const HEADERS = {
  'Content-Type': 'application/json',
  'Authorization': `Bearer ${API_KEY}`,
};

// 50 clients uniques — chaque VU a un client_id fixe
const CLIENTS = Array.from({ length: 50 }, (_, i) =>
  `+237670${String(100000 + i)}@s.whatsapp.net`
);

export const options = {
  thresholds: {
    'concurrent_pricing_latency': ['p(95)<200'],   // Pricing <200ms même sous charge
    'concurrent_errors': ['rate<0.01'],              // <1% d'erreurs
    'concurrent_timeouts': ['count<3'],              // Max 2 timeouts tolérés sur 50
    'http_req_duration': ['p(95)<3000'],             // Requêtes HTTP <3s
    'http_req_failed': ['rate<0.01'],
    'concurrent_success': ['rate>0.90'],             // Au moins 90% des messages reçus
  },
};

export default function () {
  // Chaque VU utilise un client_id fixe (__VU = 1..50)
  const clientIdx = (__VU - 1) % CLIENTS.length;
  const clientId = CLIENTS[clientIdx];

  // Étape 1: Réception message
  const receiveRes = http.post(`${BASE_URL}/api/v1/messages/receive`, JSON.stringify({
    clientId: clientId,
    vendorId: 'vendor_001',
    messageText: `Combien pour ${10 + clientIdx} tomates ?`,
    messageType: 'text',
    phoneNumber: clientId.replace('@s.whatsapp.net', '').replace('+', ''),
  }), { headers: HEADERS, timeout: '10s' });

  if (receiveRes.status === 201) {
    successCount.add(1);
  } else {
    errors.add(1);
  }

  // Étape 2: Pricing (point critique de concurrence — lock pessimiste)
  const pricingStart = Date.now();
  const pricingRes = http.post(`${BASE_URL}/api/v1/negotiate`, JSON.stringify({
    clientId: clientId,
    vendorId: 'vendor_001',
    articleId: 'tomate_caisse',
    quantity: 10 + clientIdx,
    message: `Combien pour ${10 + clientIdx} tomates ?`,
    messageType: 'text',
    phoneNumber: clientId.replace('@s.whatsapp.net', '').replace('+', ''),
    detectedLanguage: 'fr',
    language: 'fr',
    clientSegment: 'street',
    intent: 'inquiry',
  }), { headers: HEADERS, timeout: '10s' });

  const latency = Date.now() - pricingStart;
  pricingLatency.add(latency);

  if (pricingRes.status !== 200) {
    errors.add(1);
  }
  if (latency > 10000) {
    timeouts.add(1);
  }

  sleep(1);
}
