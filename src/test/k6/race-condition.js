// race-condition.js — Validation H8: pessimistic lock sur stock
//
// 10 VUs commandent simultanément le même article avec stock=1
// → exactement 1 commande doit réussir, 9 doivent échouer
//
// Usage:
//   k6 run --vus 10 --iterations 1 src/test/k6/race-condition.js

import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const orderCreated = new Counter('h8_order_created');
const orderRejected = new Counter('h8_order_rejected');
const unexpectedErrors = new Counter('h8_unexpected');

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const API_KEY = __ENV.API_KEY || 'test-api-key';
const HEADERS = {
  'Content-Type': 'application/json',
  'Authorization': `Bearer ${API_KEY}`,
};

export const options = {
  // ⚠️ Ce test nécessite Story 4.1. Voir note ci-dessus.
  // Thresholds ajustés pour tolérer 501 NOT_IMPLEMENTED:
  // - h8_unexpected accepte les 501 (count == 10 quand endpoint pas dispo)
  // - h8_order_rejected reste à 9 quand/après Story 4.1 implémentée
  thresholds: {
    // H8: Exactement 1 commande créée sur 10 tentatives simultanées
    'h8_order_created': ['count==1'],
    'h8_order_rejected': ['count==9'],
    'h8_unexpected': ['count==0'],
  },
  vus: 10,
  iterations: 1,
};

// ⚠️ NOTE: Ce test nécessite Story 4.1 (Order Capture) implémentée.
// Sans Story 4.1, le endpoint POST /api/v1/orders retourne 501 NOT_IMPLEMENTED.
// À exécuter uniquement après déploiement de Story 4.1.
// Article avec stock=1 (doit être créé avant le test)
const SCARCE_ARTICLE_ID = 'test_scarce_001';

export default function () {
  const clientId = `+237670${String(800000 + __VU)}@s.whatsapp.net`;

  // Tous les VUs commandent le MÊME article simultanément
  // Endpoint réel: POST /api/v1/orders (Story 4.1 quand implémentée)
  const res = http.post(`${BASE_URL}/api/v1/orders`, JSON.stringify({
    clientId: clientId,
    vendorId: 'vendor_001',
    articleId: SCARCE_ARTICLE_ID,
    quantity: 1,
    agreedPrice: 3500,
    deliveryAddress: 'Douala, quartier Bonapriso',
    deliveryCity: 'douala',
  }), { headers: HEADERS, timeout: '10s' });

  if (res.status === 201) {
    orderCreated.add(1);
    console.log(`VU ${__VU}: Order CREATED successfully`);
  } else if (res.status === 409 || res.status === 400) {
    // 409 Conflict = stock insuffisant (comportement attendu)
    // 400 Bad Request = validation failed
    orderRejected.add(1);
    console.log(`VU ${__VU}: Order REJECTED (expected — stock exhausted)`);
  } else {
    unexpectedErrors.add(1);
    console.error(`VU ${__VU}: Unexpected status ${res.status} — ${res.body}`);
  }
}

export function teardown() {
  console.log('\n========================================');
  console.log('H8 PESSIMISTIC LOCK VALIDATION');
  console.log('========================================');
  console.log(`Orders created: ${orderCreated.value} (cible: 1)`);
  console.log(`Orders rejected: ${orderRejected.value} (cible: 9)`);
  console.log(`Unexpected: ${unexpectedErrors.value} (cible: 0)`);

  const passed = orderCreated.value === 1 && orderRejected.value === 9;
  console.log(`H8 GATE: ${passed ? '✅ PASSED' : '❌ FAILED'}`);
  console.log('========================================\n');
}
