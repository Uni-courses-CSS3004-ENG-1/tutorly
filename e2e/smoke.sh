#!/usr/bin/env bash
# End-to-end check of the running stack, through the gateway only, like a browser:
#   sign up a tutor and a student -> Kafka makes their profiles -> the student books -> the tutor
#   confirms (payment hold) and completes -> Kafka tells the catalogue -> the load balancer took turns.
#
#   e2e/smoke.sh                       against http://localhost:8080 (docker compose up)
#   e2e/smoke.sh https://example.org   against another gateway
set -euo pipefail

BASE="${1:-http://localhost:8080}"
RUN="$(date +%s)$RANDOM"          # new emails every run
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

pass() { echo "  ok   $*"; }
fail() { echo "  FAIL $*"; exit 1; }
json() { python3 -c "import json,sys; d=json.load(sys.stdin); print(eval(sys.argv[1]))" "$1"; }

# call METHOD PATH [TOKEN] [BODY] -> prints the status; the body is in $TMP/body, the headers in $TMP/headers
call() {
  local args=(-s -o "$TMP/body" -D "$TMP/headers" -w '%{http_code}' -X "$1" "$BASE$2")
  [ -n "${3:-}" ] && args+=(-H "Authorization: Bearer $3")
  [ -n "${4:-}" ] && args+=(-H 'Content-Type: application/json' --data "$4")
  curl "${args[@]}"
}

# wait_for SECONDS DESCRIPTION COMMAND...: retries until the command succeeds (events take a moment)
wait_for() {
  local seconds=$1 what=$2; shift 2
  for _ in $(seq 1 $((seconds * 2))); do
    if "$@"; then pass "$what"; return; fi
    perl -e 'select(undef,undef,undef,0.5)'
  done
  fail "$what (waited ${seconds}s)"
}

echo "1. every service answers through the gateway"
for s in auth catalog booking; do
  [ "$(call GET /health/$s)" = 200 ] || fail "$s-service health"
  pass "$s-service UP"
done

echo "2. sign-up (auth-service, auth-db)"
# the bodies are built first: inside $( ) an old bash would split the JSON at its commas
TUTOR_FORM='{"password":"correct-horse","role":"TUTOR","name":"Smoke Tutor '$RUN'","email":"tutor'$RUN'@smoke.test","subject":"Chemistry","hourlyRate":30,"bio":"e2e"}'
STUDENT_FORM='{"password":"correct-horse","role":"STUDENT","name":"Smoke Student '$RUN'","email":"student'$RUN'@smoke.test"}'
AGAIN_FORM='{"password":"correct-horse","role":"STUDENT","name":"Again","email":"student'$RUN'@smoke.test"}'
LOGIN_FORM='{"username":"student'$RUN'@smoke.test","password":"correct-horse"}'

[ "$(call POST /api/v1/auth/register '' "$TUTOR_FORM")" = 201 ] || fail "tutor sign-up: $(cat "$TMP/body")"
TUTOR=$(json 'd["accessToken"]' < "$TMP/body"); pass "tutor signed up"
[ "$(call POST /api/v1/auth/register '' "$STUDENT_FORM")" = 201 ] || fail "student sign-up: $(cat "$TMP/body")"
STUDENT=$(json 'd["accessToken"]' < "$TMP/body"); pass "student signed up"
[ "$(call POST /api/v1/auth/register '' "$AGAIN_FORM")" = 409 ] || fail "a taken email must be 409"
pass "a taken email is 409"
[ "$(call POST /api/v1/auth/login '' "$LOGIN_FORM")" = 200 ] || fail "login"
pass "login with the email"

echo "3. Kafka accounts.registered -> catalog-service made both profiles"
profile_ready() { [ "$(call GET /api/v1/account "$1")" = 200 ]; }
wait_for 20 "tutor profile in catalog-db" profile_ready "$TUTOR"
TUTOR_ID=$(json 'd["tutorId"]' < "$TMP/body")
[ "$(json 'd["subject"]' < "$TMP/body")" = Chemistry ] || fail "tutor profile fields"
wait_for 20 "student profile in catalog-db" profile_ready "$STUDENT"
in_catalogue() { call GET /api/v1/tutors >/dev/null; grep -q "$TUTOR_ID" "$TMP/body"; }
wait_for 5 "tutor in the public catalogue" in_catalogue

echo "4. Kafka catalog.profiles -> booking-service can book the tutor"
STARTS=$(python3 -c "import datetime as d; print((d.datetime.now(d.timezone.utc)+d.timedelta(days=3)).replace(minute=0,second=0,microsecond=0).isoformat())")
BOOKING='{"tutorId":"'$TUTOR_ID'","subject":"Chemistry","startsAt":"'$STARTS'"}'
book() { [ "$(call POST /api/v1/lessons/book "$STUDENT" "$BOOKING")" = 201 ]; }
wait_for 20 "student booked the tutor" book
LESSON=$(json 'd["id"]' < "$TMP/body")
[ "$(json 'd["tutorName"]' < "$TMP/body")" = "Smoke Tutor $RUN" ] || fail "lesson card names the tutor"
[ "$(json 'd["studentName"]' < "$TMP/body")" = "Smoke Student $RUN" ] || fail "lesson card names the student"
pass "the lesson card carries both names"

echo "5. the lesson workflow (booking-service, booking-db, payment stub)"
[ "$(call POST /api/v1/lessons/$LESSON/confirm "$STUDENT")" = 403 ] || fail "a student must not confirm"
pass "a student cannot confirm"
[ "$(call POST /api/v1/lessons/$LESSON/confirm "$TUTOR")" = 200 ] || fail "confirm: $(cat "$TMP/body")"
pass "tutor confirmed (payment held)"
[ "$(call POST /api/v1/lessons/$LESSON/complete "$TUTOR")" = 200 ] || fail "complete: $(cat "$TMP/body")"
pass "tutor completed"
[ "$(call GET /api/v1/lessons/mine "$STUDENT")" = 200 ] && grep -q COMPLETED "$TMP/body" || fail "student sees it"
pass "the student sees it COMPLETED"

echo "6. Kafka lessons.completed -> the catalogue counts the lesson"
counted() { call GET /api/v1/tutors >/dev/null; python3 -c "
import json,sys; cards=[c for c in json.load(open('$TMP/body')) if c['id']=='$TUTOR_ID']
sys.exit(0 if cards and cards[0]['lessonsTaught']==1 else 1)"; }
wait_for 20 "lessonsTaught is 1" counted

echo "7. the load balancer takes turns between the copies of each service"
for s in "catalog:/api/v1/tutors" "booking:/api/v1/lessons/mine" "auth:/api/me"; do
  name=${s%%:*}; path=${s#*:}
  for _ in 1 2 3 4 5 6; do call GET "$path" "$STUDENT" >/dev/null; grep -i '^x-instance:' "$TMP/headers" | tr -d '\r' ; done | sort -u > "$TMP/seen"
  n=$(wc -l < "$TMP/seen" | tr -d ' ')
  [ "$n" -ge 2 ] || fail "$name: only one copy answered ($(cat "$TMP/seen"))"
  pass "$name-service: $n copies answered"
done

echo "8. anything else is closed"
[ "$(call GET /api/v1/nothing-here)" = 404 ] || fail "unknown API path"
pass "unknown API path is 404"
[ "$(call GET /api/v1/lessons/mine)" = 401 ] || fail "no token"
pass "no token is 401"

echo "smoke test passed"
