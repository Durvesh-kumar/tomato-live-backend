#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# Tomato Live Backend - Smoke Test Script
# ------------------------------------------------------------------------------
# Purpose:
#   Quickly verifies core production/local readiness checks:
#     1. Actuator health & OpenAPI documentation endpoints
#     2. Redis/Valkey connectivity and keyspace count (if redis-cli is available)
#     3. Fixed-window RateLimitFilter enforcement (HTTP 429 burst check)
#     4. Payment webhook HMAC-SHA256 signature verification (valid & forged)
#
# Usage:
#   BASE_URL=http://localhost:8080 bash scripts/smoke-test.sh
#   RATE_LIMIT_PATH=/api/auth/login TEST_ORDER_ID=<uuid> bash scripts/smoke-test.sh
# ==============================================================================

# ------------------------------------------------------------------------------
# Configuration (override via environment variables as needed)
# ------------------------------------------------------------------------------
BASE_URL="${BASE_URL:-http://localhost:8080}"
HEALTH_PATH="${HEALTH_PATH:-/actuator/health}"
DOCS_PATH="${DOCS_PATH:-/v3/api-docs}"

# Must point to a public, non-excluded endpoint so Spring Security doesn't
# short-circuit with 403 before RateLimitFilter executes.
RATE_LIMIT_PATH="${RATE_LIMIT_PATH:-/api/auth/login}"
WEBHOOK_PATH="${WEBHOOK_PATH:-/api/payments/webhook}"

# Number of requests to send in burst test (should exceed app.rate-limit.max-requests)
RATE_LIMIT_HITS="${RATE_LIMIT_HITS:-115}"

# Webhook HMAC signing secret and sample order UUID (override with a real DB order UUID)
PAYMENT_WEBHOOK_SECRET="${PAYMENT_WEBHOOK_SECRET:-whsec_aiopen_r2_test}"
TEST_ORDER_ID="${TEST_ORDER_ID:-00000000-0000-0000-0000-000000000001}"

# Optional direct Redis/Valkey CLI verification settings
REDIS_HOST="${SPRING_DATA_REDIS_HOST:-valkey-b1d9e39-durvesh88999-5ce7.d.aivencloud.com}"
REDIS_PORT="${SPRING_DATA_REDIS_PORT:-12850}"
REDIS_USER="${SPRING_DATA_REDIS_USERNAME:-default}"
REDIS_PASS="${SPRING_DATA_REDIS_PASSWORD:-}"
REDIS_SSL="${SPRING_DATA_REDIS_SSL_ENABLED:-true}"

# Detect whether redis-cli can be used directly
HAS_REDIS_CLI=0
REDIS_URI=""

if command -v redis-cli >/dev/null 2>&1 && [ -n "$REDIS_PASS" ]; then
  HAS_REDIS_CLI=1
  if [ "$REDIS_SSL" = "true" ]; then
    REDIS_URI="rediss://${REDIS_USER}:${REDIS_PASS}@${REDIS_HOST}:${REDIS_PORT}"
  else
    REDIS_URI="redis://${REDIS_USER}:${REDIS_PASS}@${REDIS_HOST}:${REDIS_PORT}"
  fi
fi

# ------------------------------------------------------------------------------
# 1) Health & OpenAPI Docs Check
# ------------------------------------------------------------------------------
echo "=========================================="
echo "1) Health & OpenAPI Docs check"
echo "=========================================="
# '|| true' prevents SIGPIPE from aborting script under 'set -o pipefail'
curl -i -s "${BASE_URL}${DOCS_PATH}" | head -n 5 || true
echo ""

HEALTH_CODE=$(curl -s -o /dev/null -w "%{http_code}" "${BASE_URL}${HEALTH_PATH}")
echo "Health (${HEALTH_PATH}) -> HTTP ${HEALTH_CODE}"

# ------------------------------------------------------------------------------
# 2) Redis / Valkey Connectivity & DBSIZE (Before Burst)
# ------------------------------------------------------------------------------
echo ""
echo "=========================================="
echo "2) Redis / Valkey connectivity & DBSIZE (before)"
echo "=========================================="
DBSIZE_BEFORE="N/A"
if [ "$HAS_REDIS_CLI" -eq 1 ]; then
  PING_OUT=$(redis-cli -u "$REDIS_URI" PING 2>/dev/null || echo "FAIL")
  echo "Redis PING: ${PING_OUT}"
  if [ "$PING_OUT" != "PONG" ]; then
    echo "ERROR: Redis/Valkey PING failed. Check host/port/password/TLS."
    exit 1
  fi
  DBSIZE_BEFORE=$(redis-cli -u "$REDIS_URI" DBSIZE 2>/dev/null | awk '{print $NF}' || echo "N/A")
  echo "DBSIZE before burst: ${DBSIZE_BEFORE}"
else
  echo "WARN: redis-cli not available or SPRING_DATA_REDIS_PASSWORD empty; skipping direct CLI check."
fi

# ------------------------------------------------------------------------------
# 3) Rate-Limit + Redis Burst Test
# ------------------------------------------------------------------------------
echo ""
echo "=========================================="
echo "3) Rate-Limit + Redis burst test (${RATE_LIMIT_HITS} hits on ${RATE_LIMIT_PATH})"
echo "=========================================="
C_ALLOWED=0
C429=0
C_OTHER=0

for i in $(seq 1 "$RATE_LIMIT_HITS"); do
  # Send a lightweight request to trigger RateLimitFilter counter increment
  CODE=$(curl -s -o /dev/null -w "%{http_code}" \
    -X POST "${BASE_URL}${RATE_LIMIT_PATH}" \
    -H "Content-Type: application/json" \
    -d '{}')

  if [ "$CODE" -eq 429 ]; then
    C429=$((C429 + 1))
  elif [ "$CODE" -eq 200 ] || [ "$CODE" -eq 400 ] || [ "$CODE" -eq 401 ] || [ "$CODE" -eq 403 ]; then
    C_ALLOWED=$((C_ALLOWED + 1))
  else
    C_OTHER=$((C_OTHER + 1))
  fi

  # Log progress every 25 requests and immediately on 429s
  if [ $((i % 25)) -eq 0 ] || [ "$CODE" -eq 429 ]; then
    echo "req #${i} -> HTTP ${CODE}"
  fi
done

echo "Burst summary -> allowed(200/400/401/403): ${C_ALLOWED} | 429: ${C429} | other: ${C_OTHER}"

# ------------------------------------------------------------------------------
# 4) Redis / Valkey DBSIZE & Sample Keys (After Burst)
# ------------------------------------------------------------------------------
echo ""
echo "=========================================="
echo "4) Redis / Valkey DBSIZE & keys (after)"
echo "=========================================="
DBSIZE_AFTER="N/A"
if [ "$HAS_REDIS_CLI" -eq 1 ]; then
  DBSIZE_AFTER=$(redis-cli -u "$REDIS_URI" DBSIZE 2>/dev/null | awk '{print $NF}' || echo "N/A")
  echo "DBSIZE after burst: ${DBSIZE_AFTER}"
  echo "Sample rate-limit keys (up to 10):"
  redis-cli -u "$REDIS_URI" --scan --pattern "*rate_limit*" 2>/dev/null | head -n 10 || true
else
  echo "Skipped (direct redis-cli not configured)."
fi

# ------------------------------------------------------------------------------
# 5) Payment Webhook HMAC-SHA256 Signature Test
# ------------------------------------------------------------------------------
echo ""
echo "=========================================="
echo "5) Payment Webhook signature test"
echo "=========================================="
TS=$(date +%s)
PAYLOAD="{\"id\":\"evt_smoke_${TS}\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"${TEST_ORDER_ID}\",\"amount\":250.00}}"
SIG=""

if command -v openssl >/dev/null 2>&1; then
  # Sign raw payload as "<timestamp>.<raw_body>" using HMAC-SHA256
  HEX=$(printf '%s.%s' "$TS" "$PAYLOAD" | openssl dgst -sha256 -hmac "$PAYMENT_WEBHOOK_SECRET" | awk '{print $NF}')
  SIG="t=${TS},v1=${HEX}"
else
  echo "WARN: openssl not found; signed webhook header will be empty."
fi

echo "--- Signed webhook call (404 expected if TEST_ORDER_ID is a dummy UUID, 200 if real) ---"
curl -i -s -X POST "${BASE_URL}${WEBHOOK_PATH}" \
  -H "Content-Type: application/json" \
  -H "X-Signature: ${SIG}" \
  -d "$PAYLOAD" | head -n 10 || true

echo ""
echo "--- Forged webhook call (401 expected) ---"
curl -i -s -X POST "${BASE_URL}${WEBHOOK_PATH}" \
  -H "Content-Type: application/json" \
  -H "X-Signature: t=1,v1=deadbeef" \
  -d "$PAYLOAD" | head -n 10 || true

# ------------------------------------------------------------------------------
# 6) Final Verdict
# ------------------------------------------------------------------------------
echo ""
echo "=========================================="
echo "6) Final Verdict"
echo "=========================================="
if [ "$HAS_REDIS_CLI" -eq 1 ] && [ "$DBSIZE_BEFORE" != "N/A" ] && [ "$DBSIZE_AFTER" != "N/A" ]; then
  if [ "$DBSIZE_AFTER" -gt "$DBSIZE_BEFORE" ] 2>/dev/null; then
    echo "PASS: New keys written to Redis (DBSIZE ${DBSIZE_BEFORE} -> ${DBSIZE_AFTER})."
  else
    echo "WARN: Redis DBSIZE did not increase (${DBSIZE_BEFORE} -> ${DBSIZE_AFTER})."
  fi
fi

if [ "$C429" -ge 1 ]; then
  echo "PASS: Rate limiter triggered HTTP 429 (${C429} request(s) blocked)."
else
  echo "WARN: HTTP 429 was not triggered. Verify app.rate-limit.enabled=true and maxRequests < ${RATE_LIMIT_HITS}."
fi