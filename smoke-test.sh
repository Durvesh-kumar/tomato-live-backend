#!/usr/bin/env bash
set -euo pipefail

# ==========================================
# Tomato Live Backend - Smoke Test Script
# ==========================================
BASE_URL="${BASE_URL:-http://localhost:8080}"
HEALTH_PATH="${HEALTH_PATH:-/api/health}"
DOCS_PATH="${DOCS_PATH:-/v3/api-docs}"
WEBHOOK_PATH="${WEBHOOK_PATH:-/api/payments/webhook}"

RATE_LIMIT_HITS="${RATE_LIMIT_HITS:-115}"
PAYMENT_WEBHOOK_SECRET="${PAYMENT_WEBHOOK_SECRET:-whsec_aiopen_r2_test}"

REDIS_HOST="${SPRING_DATA_REDIS_HOST:-valkey-b1d9e39-durvesh88999-5ce7.d.aivencloud.com}"
REDIS_PORT="${SPRING_DATA_REDIS_PORT:-12850}"
REDIS_USER="${SPRING_DATA_REDIS_USERNAME:-default}"
REDIS_PASS="${SPRING_DATA_REDIS_PASSWORD:-}"
REDIS_SSL="${SPRING_DATA_REDIS_SSL_ENABLED:-true}"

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

echo "=========================================="
echo "1) Health & OpenAPI Docs check"
echo "=========================================="
curl -i -s "${BASE_URL}${DOCS_PATH}" | head -n 5
echo ""
HEALTH_CODE=$(curl -s -o /dev/null -w "%{http_code}" "${BASE_URL}${HEALTH_PATH}")
echo "Health (${HEALTH_PATH}) -> HTTP $HEALTH_CODE"

echo ""
echo "=========================================="
echo "2) Redis / Valkey connectivity & DBSIZE (before)"
echo "=========================================="
DBSIZE_BEFORE="N/A"
if [ "$HAS_REDIS_CLI" -eq 1 ]; then
  PING_OUT=$(redis-cli -u "$REDIS_URI" PING 2>/dev/null || echo "FAIL")
  echo "Redis PING: $PING_OUT"
  if [ "$PING_OUT" != "PONG" ]; then
    echo "ERROR: Redis/Valkey PING failed. Check host/port/password/TLS."
    exit 1
  fi
  DBSIZE_BEFORE=$(redis-cli -u "$REDIS_URI" DBSIZE 2>/dev/null | awk '{print $NF}' || echo "N/A")
  echo "DBSIZE before burst: $DBSIZE_BEFORE"
else
  echo "WARN: redis-cli not available or SPRING_DATA_REDIS_PASSWORD empty; skipping direct CLI check."
fi

echo ""
echo "=========================================="
echo "3) Rate-Limit + Redis burst test (${RATE_LIMIT_HITS} hits)"
echo "=========================================="
C200=0
C429=0
C_OTHER=0

for i in $(seq 1 "$RATE_LIMIT_HITS"); do
  CODE=$(curl -s -o /dev/null -w "%{http_code}" "${BASE_URL}${HEALTH_PATH}")
  if [ "$CODE" -eq 200 ]; then
    C200=$((C200 + 1))
  elif [ "$CODE" -eq 429 ]; then
    C429=$((C429 + 1))
  else
    C_OTHER=$((C_OTHER + 1))
  fi
  if [ $((i % 25)) -eq 0 ] || [ "$CODE" -eq 429 ]; then
    echo "req #$i -> HTTP $CODE"
  fi
done

echo "Burst summary -> 200: $C200 | 429: $C429 | other: $C_OTHER"

echo ""
echo "=========================================="
echo "4) Redis / Valkey DBSIZE & keys (after)"
echo "=========================================="
DBSIZE_AFTER="N/A"
if [ "$HAS_REDIS_CLI" -eq 1 ]; then
  DBSIZE_AFTER=$(redis-cli -u "$REDIS_URI" DBSIZE 2>/dev/null | awk '{print $NF}' || echo "N/A")
  echo "DBSIZE after burst:  $DBSIZE_AFTER"
  echo "Sample rate-limit keys (up to 10):"
  redis-cli -u "$REDIS_URI" --scan --pattern "*rate*" 2>/dev/null | head -n 10 || true
fi

echo ""
echo "=========================================="
echo "5) Payment Webhook idempotency test"
echo "=========================================="
PAYLOAD='{"eventId":"evt_smoke_1","status":"PAID"}'

echo "--- First webhook call ---"
curl -i -s -X POST "${BASE_URL}${WEBHOOK_PATH}" \
  -H "Content-Type: application/json" \
  -H "X-Webhook-Secret: ${PAYMENT_WEBHOOK_SECRET}" \
  -d "$PAYLOAD" | head -n 10

echo "--- Duplicate webhook call (same eventId) ---"
curl -i -s -X POST "${BASE_URL}${WEBHOOK_PATH}" \
  -H "Content-Type: application/json" \
  -H "X-Webhook-Secret: ${PAYMENT_WEBHOOK_SECRET}" \
  -d "$PAYLOAD" | head -n 10

echo ""
echo "=========================================="
echo "6) Final Verdict"
echo "=========================================="
if [ "$HAS_REDIS_CLI" -eq 1 ] && [ "$DBSIZE_BEFORE" != "N/A" ] && [ "$DBSIZE_AFTER" != "N/A" ]; then
  if [ "$DBSIZE_AFTER" -gt "$DBSIZE_BEFORE" ] 2>/dev/null; then
    echo "PASS: Redis mein naye keys likhe gaye (DBSIZE ${DBSIZE_BEFORE} -> ${DBSIZE_AFTER})."
  else
    echo "WARN: DBSIZE nahi badha (${DBSIZE_BEFORE} -> ${DBSIZE_AFTER}). Rate-limiter fail-open/in-memory ho sakta hai ya endpoint bypass hai."
  fi
fi

if [ "$C429" -ge 1 ]; then
  echo "PASS: Rate limiter ne 429 trigger kiya (${C429} blocked)."
else
  echo "WARN: 429 trigger nahi hua. Check karein ki limit 100/60s se zyada hits bheje gaye ya ${HEALTH_PATH} exempt hai."
fi