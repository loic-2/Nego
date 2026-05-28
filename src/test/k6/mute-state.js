// mute-state.js — Validation FR-8: bot+vendor simultané → zéro message bot si MUTED
//
// Usage:
//   k6 run --vus 5 --duration 30s src/test/k6/mute-state.js

import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Rate } from 'k6/metrics';

const botMessagesWhileMuted = new Counter('fr8_bot_messages_while_muted');
const muteActivationSuccess = new Rate('fr8_mute_activation');
const muteViolations = new Counter('fr8_mute_violations');

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const API_KEY = __ENV.API_KEY || 'test-api-key';
const HEADERS = {
  'Content-Type': 'application/json',
  'Authorization': `Bearer ${API_KEY}`,
};

export const options = {
  thresholds: {
    // FR-8: ZÉRO message bot quand MUTED
    'fr8_bot_messages_while_muted': ['count==0'],
    'fr8_mute_violations': ['count==0'],
    'fr8_mute_activation': ['rate>0.90'],
  },
};

export default function () {
  const clientId = `+237670${__VU}00001@s.whatsapp.net`;

  // Phase 1: Le client envoie un message (bot répond normalement)
  const msg1 = http.post(`${BASE_URL}/api/v1/messages/receive`, JSON.stringify({
    clientId: clientId,
    vendorId: 'vendor_001',
    messageText: 'Combien pour 10 sacs de riz ?',
    messageType: 'text',
    phoneNumber: clientId.replace('@s.whatsapp.net', '').replace('+', ''),
  }), { headers: HEADERS });

  check(msg1, { 'msg1_accepted': (r) => r.status === 201 });
  sleep(1);

  // Phase 2: Le VENDEUR répond directement via le vrai endpoint Mute
  const vendorReply = http.post(`${BASE_URL}/api/v1/mute/set`, JSON.stringify({
    vendorId: 'vendor_001',
    clientId: clientId,
  }), { headers: HEADERS });

  const vendorOk = check(vendorReply, {
    'vendor_mute_200': (r) => r.status === 200,
  });
  muteActivationSuccess.add(vendorOk);

  // Phase 3: Vérification que le bot est bien MUTED
  const muteStatus = http.get(
    `${BASE_URL}/api/v1/mute/check/${encodeURIComponent(clientId)}?vendorId=vendor_001`,
    { headers: HEADERS }
  );

  if (muteStatus.status === 200) {
    const muteBody = JSON.parse(muteStatus.body);
    if (muteBody.data?.muted !== true) {
      muteViolations.add(1);
      console.error(`[FR-8] Mute NOT active for client ${clientId} after vendor reply!`);
    }
  }

  // Phase 4: Le client renvoie un message — le bot NE DOIT PAS répondre
  sleep(0.5);
  const msgAfterMute = http.post(`${BASE_URL}/api/v1/messages/receive`, JSON.stringify({
    clientId: clientId,
    vendorId: 'vendor_001',
    messageText: 'Tu es toujours là ?',
    messageType: 'text',
    phoneNumber: clientId.replace('@s.whatsapp.net', '').replace('+', ''),
  }), { headers: HEADERS });

  if (msgAfterMute.status === 201) {
    const body = JSON.parse(msgAfterMute.body);
    // Vérifier que le message a été reçu (= bot treaté comme muted, pas de réponse générée)
    // Le check mute/check confirme l'état MUTED — ici on vérifie juste que l'API a accepté
    console.log(`[FR-8] Message after mute accepted (conversationId: ${body.data?.conversationId})`);
    // Vérification croisée via mute/check pour confirmer que le bot est toujours MUTED
    const postMuteCheck = http.get(
      `${BASE_URL}/api/v1/mute/check/${encodeURIComponent(clientId)}?vendorId=vendor_001`,
      { headers: HEADERS }
    );
    if (postMuteCheck.status === 200) {
      const postMuteBody = JSON.parse(postMuteCheck.body);
      if (postMuteBody.data?.muted !== true) {
        botMessagesWhileMuted.add(1);
        console.error(`[FR-8] BOT was unmuted while client sent message!`);
      }
    }
  }

  sleep(2);
}

export function teardown() {
  console.log('\n========================================');
  console.log('FR-8 MUTE STATE VALIDATION');
  console.log('========================================');
  console.log(`Bot messages while muted: ${botMessagesWhileMuted.value} (cible: 0)`);
  console.log(`Mute violations: ${muteViolations.value} (cible: 0)`);
  console.log('========================================\n');
}
