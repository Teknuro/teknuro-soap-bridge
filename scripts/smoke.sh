#!/usr/bin/env bash
# C17 container smoke (SPEC A13): start the bridge + mock SOAP service with compose, then check that
#   1. the bridge container runs as a non-root user,
#   2. readiness reports UP,
#   3. one GET through the bridge to the mock returns 200.
# Always tears the stack down. Talks only to localhost and the local mock, never to a real system.
#
# Env: BASE_URL   (default http://localhost:8080)
#      MGMT_URL   (default http://localhost:8081)
#      PERSON_ID  (default P000123, SYNTHETIC)
#      TIMEOUT_S  readiness wait (default 60)
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
BASE_URL="${BASE_URL:-http://localhost:8080}"
MGMT_URL="${MGMT_URL:-http://localhost:8081}"
PERSON_ID="${PERSON_ID:-P000123}"
TIMEOUT_S="${TIMEOUT_S:-60}"

fail() { echo "smoke: FAIL: $*" >&2; docker compose logs --no-color --tail=50 bridge >&2; exit 1; }
cleanup() { docker compose down -v --remove-orphans >/dev/null 2>&1; }
trap cleanup EXIT

[[ -f compose.yaml ]] || { echo "smoke: no compose.yaml" >&2; exit 2; }
# A throwaway WS-Security password per run: the mock ignores it, and nothing secret is committed.
export BRIDGE_WS_SECURITY_PASSWORD="${BRIDGE_WS_SECURITY_PASSWORD:-$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')}"

docker compose up -d --build

# 1. non-root
cid="$(docker compose ps -q bridge)"
[[ -n "$cid" ]] || fail "bridge container not running"
user="$(docker inspect --format '{{.Config.User}}' "$cid")"
case "$user" in ""|root|0|0:*|root:*) fail "bridge runs as root (USER='$user')" ;; esac
echo "smoke: runs as user '$user'"

# 2. readiness
deadline=$((SECONDS + TIMEOUT_S))
until curl -fsS "$MGMT_URL/actuator/health/readiness" 2>/dev/null | grep -q '"status":"UP"'; do
  (( SECONDS < deadline )) || fail "readiness not UP within ${TIMEOUT_S}s"
  sleep 2
done
echo "smoke: readiness UP"

# 3. one request through the bridge to the mock
status="$(curl -sS -o /dev/null -w '%{http_code}' -H 'X-Correlation-ID: smoke-1' "$BASE_URL/api/v1/persons/$PERSON_ID")"
[[ "$status" == "200" ]] || fail "GET /api/v1/persons/$PERSON_ID returned $status"
echo "smoke: GET /api/v1/persons/$PERSON_ID -> 200"

echo "smoke: passed"
