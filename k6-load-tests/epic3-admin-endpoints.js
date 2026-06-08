// k6-load-tests/epic3-admin-endpoints.js
// Story 3.8 AC-5: Test de charge pour validation NFR-7 (99% uptime) & NFR-8 (<1% error rate)
// Usage: k6 run k6-load-tests/epic3-admin-endpoints.js

import http from 'k6/http';
import { check, sleep, group } from 'k6';
import { Trend, Rate } from 'k6/metrics';

// Métriques custom
const errorRate = new Rate('errors');
const adminLatency = new Trend('admin_latency');
const cityLatency = new Trend('city_latency');
const muteLatency = new Trend('mute_latency');
const healthLatency = new Trend('health_latency');

export const options = {
    scenarios: {
        // Scénario 1 : Charge normale (simule 50 vendeurs simultanés)
        normal_load: {
            executor: 'ramping-vus',
            startVUs: 0,
            stages: [
                { duration: '30s', target: 20 },   // Montée progressive
                { duration: '1m', target: 50 },     // Pic à 50 users
                { duration: '30s', target: 0 },     // Descente
            ],
        },
        // Scénario 2 : Spike test (pic soudain)
        spike_test: {
            executor: 'ramping-arrival-rate',
            startRate: 10,
            timeUnit: '1s',
            preAllocatedVUs: 10,
            maxVUs: 50,
            stages: [
                { duration: '10s', target: 10 },     // Base
                { duration: '10s', target: 100 },    // Spike!
                { duration: '10s', target: 10 },     // Retour normal
            ],
        },
    },
    thresholds: {
        'errors': ['rate<0.01'],                     // NFR-8: <1% error rate
        'http_req_duration': ['p(95)<3000'],         // p95 <3s
        'admin_latency': ['p(95)<1000'],             // Admin <1s
        'city_latency': ['p(95)<500'],               // City validate <500ms
        'health_latency': ['p(95)<200'],             // Health <200ms
        'http_req_failed': ['rate<0.01'],            // Échecs HTTP <1%
    },
};

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const VENDOR_ID = 'vendor_001';

export default function () {
    group('Health Check', () => {
        const res = http.get(`${BASE_URL}/actuator/health`);
        check(res, {
            'health UP': (r) => r.status === 200,
        });
        healthLatency.add(res.timings.duration);
        errorRate.add(res.status >= 500); // NFR-8: seuls les 5xx comptent comme erreurs
        sleep(3);
    });

    group('Admin Session Status', () => {
        const res = http.get(`${BASE_URL}/api/v1/admin/session/status?vendorId=${VENDOR_ID}`);
        check(res, {
            'admin status 2xx/404': (r) => r.status === 200 || r.status === 404,
        });
        adminLatency.add(res.timings.duration);
        errorRate.add(res.status >= 500);
        sleep(1);
    });

    group('City Validation', () => {
        const payload = JSON.stringify({
            vendorId: VENDOR_ID,
            deliveryAddress: 'Yaoundé, Mendong, marché central'
        });
        const params = { headers: { 'Content-Type': 'application/json' } };
        const res = http.post(`${BASE_URL}/api/v1/cities/validate`, payload, params);
        check(res, {
            'city validate 2xx/4xx': (r) => r.status >= 200 && r.status < 500,
        });
        cityLatency.add(res.timings.duration);
        errorRate.add(res.status >= 500);
        sleep(0.5);
    });

    group('Mute Status Check', () => {
        const res = http.get(`${BASE_URL}/api/v1/admin/mute/status?vendorId=${VENDOR_ID}`);
        check(res, {
            'mute status 2xx/404': (r) => r.status === 200 || r.status === 404,
        });
        muteLatency.add(res.timings.duration);
        errorRate.add(res.status >= 500);
        sleep(0.5);
    });

    group('Prometheus Metrics', () => {
        const res = http.get(`${BASE_URL}/actuator/prometheus`);
        check(res, {
            'prometheus OK': (r) => r.status === 200,
        });
        errorRate.add(res.status >= 500); // NFR-8: seuls les 5xx comptent
        sleep(0.5);
    });
}

export function teardown() {
    console.log('');
    console.log('============================================');
    console.log('=== Epic 3 Validation Gate NFR-7/NFR-8 ===');
    console.log('============================================');
    console.log(`Error Rate: ${(errorRate.value * 100).toFixed(2)}%`);
    console.log(`NFR-8 (<1% error rate): ${errorRate.value < 0.01 ? '✅ PASS' : '❌ FAIL'}`);
    console.log(`Health p95: ${healthLatency.values.p95?.toFixed(1) || 'N/A'}ms`);
    console.log(`Admin p95: ${adminLatency.values.p95?.toFixed(1) || 'N/A'}ms`);
    console.log(`City p95: ${cityLatency.values.p95?.toFixed(1) || 'N/A'}ms`);
    console.log('============================================');
}
