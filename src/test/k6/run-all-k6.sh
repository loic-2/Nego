#!/bin/bash
# ============================================================================
# EPIC 2 k6 VALIDATION GATE — Exécution complète
# ============================================================================
# Usage:
#   chmod +x src/test/k6/run-all-k6.sh
#   ./src/test/k6/run-all-k6.sh
#
# Prérequis:
#   - docker compose up -d (PostgreSQL + Redis + Spring Boot + n8n)
#   - k6 installé (https://k6.io/docs/get-started/installation/)
#   - Article test_scarce_001 créé avec stock=1 pour H8
#
# Variables d'environnement:
#   BASE_URL  — Spring Boot base URL (défaut: http://localhost:8080)
#   N8N_URL   — n8n base URL (défaut: http://localhost:5678)
#   API_KEY   — API key pour auth (défaut: test-api-key)
# ============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RESULTS_DIR="${SCRIPT_DIR}/results/$(date +%Y%m%d_%H%M%S)"
mkdir -p "${RESULTS_DIR}"

BASE_URL="${BASE_URL:-http://localhost:8080}"
N8N_URL="${N8N_URL:-http://localhost:5678}"
API_KEY="${API_KEY:-test-api-key}"

PASSED=0
FAILED=0
TOTAL=0

# Couleurs
GREEN='\033[0;32m'
RED='\033[0;31m'
YELLOW='\033[1;33m'
NC='\033[0m'

run_k6_test() {
  local test_name="$1"
  local test_file="$2"
  local extra_args="${3:-}"

  TOTAL=$((TOTAL + 1))
  echo ""
  echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
  echo "🔬 Running: ${test_name}"
  echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"

  local result_file="${RESULTS_DIR}/${test_name}.json"

  if k6 run \
    --out json="${result_file}" \
    --summary-export="${RESULTS_DIR}/${test_name}_summary.json" \
    -e BASE_URL="${BASE_URL}" \
    -e N8N_URL="${N8N_URL}" \
    -e API_KEY="${API_KEY}" \
    ${extra_args} \
    "${test_file}" 2>&1 | tee "${RESULTS_DIR}/${test_name}.log"; then

    echo -e "${GREEN}✅ ${test_name}: PASSED${NC}"
    PASSED=$((PASSED + 1))
  else
    local exit_code=$?
    echo -e "${RED}❌ ${test_name}: FAILED (exit code: ${exit_code})${NC}"
    FAILED=$((FAILED + 1))
  fi
}

# ============================================================================
# ÉTAPE 0: Vérification prérequis
# ============================================================================
echo "🔍 Vérification des prérequis..."

if ! command -v k6 &> /dev/null; then
  echo -e "${RED}❌ k6 n'est pas installé. Installez-le: https://k6.io/docs/get-started/installation/${NC}"
  exit 1
fi

echo "  k6 version: $(k6 version)"

# Health check Spring Boot
if curl -s -o /dev/null -w "%{http_code}" "${BASE_URL}/actuator/health" | grep -q "200"; then
  echo -e "  ${GREEN}✅ Spring Boot: OK${NC}"
else
  echo -e "${YELLOW}⚠️  Spring Boot health check failed — les tests peuvent échouer${NC}"
fi

# ============================================================================
# ÉTAPE 1: Test de latence E2E (NFR-1, NFR-2, NFR-4, H3)
# ============================================================================
run_k6_test "01-e2e-latency" "${SCRIPT_DIR}/e2e-latency.js"

# ============================================================================
# ÉTAPE 2: Test de charge concurrente (NFR-6)
# ============================================================================
run_k6_test "02-concurrent-load" "${SCRIPT_DIR}/concurrent-load.js"

# ============================================================================
# ÉTAPE 3: Test de chaos failover (H1, H2)
# ============================================================================
run_k6_test "03-chaos-failover" "${SCRIPT_DIR}/chaos-failover.js"

# ============================================================================
# ÉTAPE 4: Test de file séquentielle (H12)
# ============================================================================
run_k6_test "04-sequential-queue" "${SCRIPT_DIR}/sequential-queue.js"

# ============================================================================
# ÉTAPE 5: Test de Mute State (FR-8)
# ============================================================================
run_k6_test "05-mute-state" "${SCRIPT_DIR}/mute-state.js"

# ============================================================================
# ÉTAPE 6: Test de latence variable (H3 distribution)
# ============================================================================
run_k6_test "06-variable-latency" "${SCRIPT_DIR}/variable-latency.js"

# ============================================================================
# ÉTAPE 7: Test de race condition (H8)
# ============================================================================
# ⚠️ Ce test nécessite Story 4.1 (Order Capture) + article stock=1 créé.
# Désactivé tant que Story 4.1 n'est pas implémentée.
# Pour activer: décommenter la ligne ci-dessous
# run_k6_test "07-race-condition" "${SCRIPT_DIR}/race-condition.js"
echo "⏭️  07-race-condition: SKIPPED (requires Story 4.1 — Order Capture)"

# ============================================================================
# RAPPORT FINAL
# ============================================================================
echo ""
echo "╔══════════════════════════════════════════════════════════╗"
echo "║          EPIC 2 GATE — RAPPORT FINAL k6                ║"
echo "╚══════════════════════════════════════════════════════════╝"
echo ""
echo "  Tests exécutés : ${TOTAL}"
echo -e "  ${GREEN}✅ Passés : ${PASSED}${NC}"
echo -e "  ${RED}❌ Échoués : ${FAILED}${NC}"
echo ""
echo "  Résultats détaillés : ${RESULTS_DIR}/"
echo ""

# Critère Go/No-Go
echo ""
echo "⏭️  Skipped: 07-race-condition (requires Story 4.1)"
echo ""
if [ ${FAILED} -eq 0 ]; then
  echo -e "╔══════════════════════════════════════════════════════════╗"
  echo -e "║  ${GREEN}🟢 GATE EPIC 2: GO ✅${NC}                                   ║"
  echo -e "║  Tous les tests de performance et chaos sont validés.   ║"
  echo -e "║  L'Epic 2 est prêt pour le déploiement.                ║"
  echo -e "╚══════════════════════════════════════════════════════════╝"
  exit 0
else
  echo -e "╔══════════════════════════════════════════════════════════╗"
  echo -e "║  ${RED}🔴 GATE EPIC 2: NO-GO ❌${NC}                               ║"
  echo -e "║  ${FAILED} test(s) ont échoué. Corrections requises             ║"
  echo -e "║  avant de procéder à l'Epic 3.                         ║"
  echo -e "╚══════════════════════════════════════════════════════════╝"
  exit 1
fi
