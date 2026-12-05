#!/bin/bash
# Notification E2E Verification Script
# Prerequisites: PostgreSQL, Redis, API server running
# Usage: bash verify/notification-e2e/run-e2e.sh [BASE_URL]
# Examples:
#   bash verify/notification-e2e/run-e2e.sh                          # localhost
#   bash verify/notification-e2e/run-e2e.sh https://api.example.com  # 운영

set -e
BASE=${1:-http://localhost:8080}

signup() {
  curl -s -X POST $BASE/api/v1/auth/signup \
    -H "Content-Type: application/json; charset=utf-8" \
    --data-raw "{\"email\":\"$1\",\"password\":\"Test1234!\",\"agreements\":[{\"type\":\"SERVICE_TERMS\",\"version\":\"1.0\",\"agreed\":true},{\"type\":\"PRIVACY_POLICY\",\"version\":\"1.0\",\"agreed\":true}]}"
}

login() {
  curl -s -X POST $BASE/api/v1/auth/login \
    -H "Content-Type: application/json; charset=utf-8" \
    --data-raw "{\"email\":\"$1\",\"password\":\"Test1234!\"}" | grep -o '"accessToken":"[^"]*"' | head -1 | cut -d'"' -f4
}

echo "[1] Create test users"
signup "e2e_a@test.com" > /dev/null 2>&1
signup "e2e_b@test.com" > /dev/null 2>&1
signup "e2e_c@test.com" > /dev/null 2>&1

echo "[2] Promote to THERAPIST"
docker exec builders-db psql -U builders -d builders -c \
  "UPDATE users SET role='THERAPIST' WHERE email IN ('e2e_a@test.com','e2e_b@test.com','e2e_c@test.com');" > /dev/null

echo "[3] Login"
TOKEN_A=$(login "e2e_a@test.com")
TOKEN_B=$(login "e2e_b@test.com")
TOKEN_C=$(login "e2e_c@test.com")

echo "[4] Create post as User A"
POST_ID=$(curl -s -X POST $BASE/api/v1/posts \
  -H "Content-Type: application/json; charset=utf-8" \
  -H "Authorization: Bearer $TOKEN_A" \
  --data-raw '{"content":"E2E notification test post"}' | grep -o '"id":[0-9]*' | head -1 | cut -d: -f2)
echo "    Post ID: $POST_ID"

echo "[5] SSE connect User A"
TMPDIR=$(mktemp -d)
curl -s -N -H "Authorization: Bearer $TOKEN_A" -H "Accept: text/event-stream" \
  $BASE/api/v1/notifications/subscribe > "$TMPDIR/sse_a.log" 2>&1 &
PID_A=$!
sleep 2

echo "[6] User B comments"
curl -s -X POST "$BASE/api/v1/posts/$POST_ID/comments" \
  -H "Content-Type: application/json; charset=utf-8" \
  -H "Authorization: Bearer $TOKEN_B" \
  --data-raw '{"content":"E2E comment"}' > /dev/null
sleep 2

echo "[7] Check notification"
if grep -q "event:notification" "$TMPDIR/sse_a.log"; then
  echo "    PASS: Notification received via SSE"
  grep "data:" "$TMPDIR/sse_a.log" | tail -1
else
  echo "    FAIL: No notification received"
fi

kill $PID_A 2>/dev/null
wait $PID_A 2>/dev/null
rm -rf "$TMPDIR"
echo "Done."
