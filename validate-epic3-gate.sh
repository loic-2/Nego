#!/bin/bash
# validate-epic3-gate.sh — Rapport de validation NFR-7/NFR-8 pour Epic 3
# Story 3.8 AC-8
# Usage: bash validate-epic3-gate.sh [BASE_URL]

set -e

BASE_URL="${1:-http://localhost:8080}"
VENDOR_ID="vendor_001"
REPORT_DIR="_bmad-output/test-artifacts"
mkdir -p "$REPORT_DIR"
REPORT_FILE="$REPORT_DIR/epic3-gate-report-$(date +%Y%m%d-%H%M%S).json"

PASS=0
FAIL=0
RESULTS=""

echo ""
echo "==============================================="
echo "  Validation Gate Epic 3 — NFR-7 & NFR-8"
echo "  $(date '+%Y-%m-%d %H:%M:%S')"
echo "  Target: $BASE_URL"
echo "==============================================="
echo ""

# Helper function
check_endpoint() {
    local label="$1"
    local method="$2"
    local url="$3"
    local data="${4:-}"
    local expected="${5:-2xx}"
    
    echo -n "  $label... "
    
    local http_code
    if [ "$method" = "POST" ]; then
        http_code=$(curl -s -o /dev/null -w "%{http_code}" \
            -X POST "$BASE_URL$url" \
            -H "Content-Type: application/json" \
            -d "$data" 2>/dev/null || echo "000")
    else
        http_code=$(curl -s -o /dev/null -w "%{http_code}" \
            "$BASE_URL$url" 2>/dev/null || echo "000")
    fi
    
    local status="PASS"
    if [ "$expected" = "2xx" ] && [ "$http_code" -ge 200 ] && [ "$http_code" -lt 300 ]; then
        status="PASS"
    elif [ "$expected" = "not5xx" ] && [ "$http_code" -lt 500 ]; then
        status="PASS"
    elif [ "$expected" = "not500" ] && [ "$http_code" -lt 500 ] && [ "$http_code" != "000" ]; then
        status="PASS"
    else
        status="FAIL"
    fi
    
    if [ "$status" = "PASS" ]; then
        echo "✅ (HTTP $http_code)"
        PASS=$((PASS + 1))
    else
        echo "❌ (HTTP $http_code, expected $expected)"
        FAIL=$((FAIL + 1))
    fi
    
    RESULTS="$RESULTS{\"label\":\"$label\",\"status\":\"$status\",\"http_code\":$http_code},"
}

# 1. Health checks (NFR-7 proxy)
echo "1. Health Probes (NFR-7):"
check_endpoint "Health" "GET" "/actuator/health" "" "2xx"
check_endpoint "Readiness" "GET" "/actuator/health/readiness" "" "2xx"
check_endpoint "Liveness" "GET" "/actuator/health/liveness" "" "2xx"
echo ""

# 2. Metrics endpoints
echo "2. Metrics Endpoints:"
check_endpoint "Metrics" "GET" "/actuator/metrics" "" "2xx"
check_endpoint "Prometheus" "GET" "/actuator/prometheus" "" "2xx"
echo ""

# 3. Epic 3 Admin Endpoints
echo "3. Epic 3 Admin Endpoints:"
check_endpoint "Admin Session Status" "GET" "/api/v1/admin/session/status?vendorId=$VENDOR_ID" "" "not500"
check_endpoint "Vendor by Phone" "GET" "/api/v1/admin/vendor-by-phone?phone=%2B237670000001" "" "not500"
check_endpoint "Mute Status" "GET" "/api/v1/admin/mute/status?vendorId=$VENDOR_ID" "" "not500"
echo ""

# 4. City Routing Endpoints (Epic 3.7)
echo "4. City Routing Endpoints:"
check_endpoint "City List" "GET" "/api/v1/cities/$VENDOR_ID" "" "not500"
check_endpoint "City Validate" "POST" "/api/v1/cities/validate" \
    '{"vendorId":"'$VENDOR_ID'","deliveryAddress":"Yaoundé, Mendong"}' "not500"
echo ""

# 5. Secret Commands (Epic 3.7)
echo "5. Secret Commands:"
check_endpoint "Secret Detect" "POST" "/api/v1/messages/secret-detect" \
    '{"vendorId":"'$VENDOR_ID'","phoneNumber":"+237670000001","messageText":"Bonjour"}' "not500"
echo ""

# 6. Custom metrics validation
echo "6. Custom Metrics:"
echo -n "  custom.errors.total... "
if curl -s "$BASE_URL/actuator/prometheus" 2>/dev/null | grep -q "custom.errors.total"; then
    echo "✅"
    PASS=$((PASS + 1))
else
    echo "❌ (metric not found)"
    FAIL=$((FAIL + 1))
fi
RESULTS="$RESULTS{\"label\":\"custom.errors.total\",\"status\":\"$([ $? -eq 0 ] && echo 'PASS' || echo 'FAIL')\"},"

echo -n "  custom.admin.sessions.active... "
if curl -s "$BASE_URL/actuator/prometheus" 2>/dev/null | grep -q "custom.admin.sessions.active"; then
    echo "✅"
    PASS=$((PASS + 1))
else
    echo "❌ (metric not found)"
    FAIL=$((FAIL + 1))
fi
RESULTS="$RESULTS{\"label\":\"custom.admin.sessions.active\",\"status\":\"$([ $? -eq 0 ] && echo 'PASS' || echo 'FAIL')\"},"

echo ""
echo "==============================================="

TOTAL=$((PASS + FAIL))
if [ $FAIL -eq 0 ]; then
    echo "  ✅ GATE PASSED — $PASS/$TOTAL checks OK"
else
    echo "  ❌ GATE FAILED — $FAIL/$TOTAL checks failed"
fi
echo "==============================================="

# Générer le rapport JSON
RESULTS="${RESULTS%,}"  # Remove trailing comma
cat > "$REPORT_FILE" << EOF
{
  "timestamp": "$(date -Iseconds)",
  "target": "$BASE_URL",
  "epic": "3",
  "gate": "NFR-7/NFR-8",
  "summary": {
    "total": $TOTAL,
    "passed": $PASS,
    "failed": $FAIL,
    "verdict": "$([ $FAIL -eq 0 ] && echo 'PASS' || echo 'FAIL')"
  },
  "results": [$RESULTS]
}
EOF

echo ""
echo "📋 Rapport: $REPORT_FILE"
echo ""

exit $FAIL
