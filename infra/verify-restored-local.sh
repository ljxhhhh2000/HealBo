#!/usr/bin/env bash
# Read-only post-restore verification. Login creates only a session; every other
# request is a GET. Never invoke the mutating acceptance smoke from restore.
set -euo pipefail

MAX_ATTEMPTS="${VERIFY_MAX_ATTEMPTS:-30}"
RETRY_DELAY_SECONDS="${VERIFY_RETRY_DELAY_SECONDS:-2}"
BASE_URL="${HEALBO_BASE_URL:-http://localhost:5173}"
API_URL="${HEALBO_API_URL:-http://localhost:8080}"
VERIFY_DATE="${HEALBO_VERIFY_DATE:-$(date -u +%F)}"
TMP_DIR="$(mktemp -d)"
RESPONSE_FILE="$TMP_DIR/response.json"
trap 'rm -rf "$TMP_DIR"' EXIT
CURL=(curl --silent --show-error --fail --connect-timeout 2 --max-time 10)

if ! [[ "$MAX_ATTEMPTS" =~ ^[1-9][0-9]*$ ]]; then
  printf 'VERIFY_MAX_ATTEMPTS must be a positive integer\n' >&2
  exit 2
fi
if ! [[ "$RETRY_DELAY_SECONDS" =~ ^[0-9]+$ ]]; then
  printf 'VERIFY_RETRY_DELAY_SECONDS must be a non-negative integer\n' >&2
  exit 2
fi

wait_for_health() {
  local name="$1" url="$2" attempt
  for ((attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)); do
    if response="$("${CURL[@]}" "$url")" && [[ "$response" == *'"status":"UP"'* ]]; then
      printf '%s -> PASS (attempt %d/%d)\n' "$name" "$attempt" "$MAX_ATTEMPTS"
      return 0
    fi
    if ((attempt < MAX_ATTEMPTS)); then
      sleep "$RETRY_DELAY_SECONDS"
    fi
  done
  printf '%s -> FAIL: %s\n' "$name" "$url" >&2
  return 1
}

request() {
  local name="$1" method="$2" url="$3" cookie_jar="${4:-}" csrf_token="${5:-}" data_file="${6:-}"
  local -a args=(--request "$method" --header 'Accept: application/json'
    --output "$RESPONSE_FILE" --write-out '%{http_code}')
  if [[ -n "$cookie_jar" ]]; then
    args+=(--cookie "$cookie_jar" --cookie-jar "$cookie_jar")
  fi
  if [[ -n "$csrf_token" ]]; then
    args+=(--header "X-XSRF-TOKEN: $csrf_token")
  fi
  if [[ -n "$data_file" ]]; then
    args+=(--header 'Content-Type: application/json' --data-binary "@$data_file")
  fi
  local status
  status="$("${CURL[@]}" "${args[@]}" "$url")"
  if [[ "$status" != 200 ]]; then
    printf '%s -> FAIL (HTTP %s): ' "$name" "$status" >&2
    cat "$RESPONSE_FILE" >&2
    printf '\n' >&2
    return 1
  fi
  printf '%s -> PASS (HTTP %s)\n' "$name" "$status"
}

json_field() {
  local field="$1"
  node -e '
    const fs = require("node:fs");
    const value = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
    if (value[process.argv[2]] === undefined || value[process.argv[2]] === null) process.exit(1);
    process.stdout.write(String(value[process.argv[2]]));
  ' "$RESPONSE_FILE" "$field"
}

require_array() {
  local name="$1"
  node -e '
    const fs = require("node:fs");
    const value = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
    if (!Array.isArray(value)) throw new Error("Expected an array");
  ' "$RESPONSE_FILE"
  printf '%s -> PASS (JSON array)\n' "$name"
}

array_first_id() {
  node -e '
    const fs = require("node:fs");
    const value = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
    if (!Array.isArray(value) || value.length === 0 || value[0].id === undefined) process.exit(1);
    process.stdout.write(String(value[0].id));
  ' "$RESPONSE_FILE"
}

login() {
  local label="$1" username="$2" password="$3" cookie_jar="$4"
  local csrf_token data_file
  request "$label CSRF" GET "$BASE_URL/api/auth/csrf" "$cookie_jar"
  csrf_token="$(json_field token)"
  data_file="$TMP_DIR/$label-login.json"
  node -e '
    const fs = require("node:fs");
    fs.writeFileSync(process.argv[1], JSON.stringify({ username: process.argv[2], password: process.argv[3] }));
  ' "$data_file" "$username" "$password"
  request "$label login/session creation" POST "$BASE_URL/api/auth/login" \
    "$cookie_jar" "$csrf_token" "$data_file"
  request "$label /me" GET "$BASE_URL/api/me" "$cookie_jar"
}

wait_for_health 'API health' "$API_URL/actuator/health"
wait_for_health 'Proxied API health' "$BASE_URL/api/actuator/health"
request 'Web shell' GET "$BASE_URL/"

if [[ "${HEALBO_VERIFY_LOGIN:-0}" != 1 ]]; then
  printf 'Read-only health checks passed. Login verification disabled.\n'
  exit 0
fi
printf 'Optional login verification may change login attempt counters.\n'
PATIENT_USERNAME="${HEALBO_DEMO_PATIENT_USERNAME:?Set an existing test patient login}"
PATIENT_PASSWORD="${HEALBO_DEMO_PATIENT_PASSWORD:?Set the test patient password}"
ADMIN_USERNAME="${HEALBO_BOOTSTRAP_ADMIN_EMAIL:?Set an existing administrator email}"
ADMIN_PASSWORD="${HEALBO_BOOTSTRAP_ADMIN_PASSWORD:?Set the administrator password}"

PATIENT_COOKIES="$TMP_DIR/patient.cookies"
ADMIN_COOKIES="$TMP_DIR/admin.cookies"
login patient "$PATIENT_USERNAME" "$PATIENT_PASSWORD" "$PATIENT_COOKIES"
login admin "$ADMIN_USERNAME" "$ADMIN_PASSWORD" "$ADMIN_COOKIES"

request 'Departments' GET "$BASE_URL/api/departments" "$PATIENT_COOKIES"
require_array 'Departments'
DEPARTMENT_ID="$(array_first_id || true)"
request 'Doctors' GET "$BASE_URL/api/doctors" "$PATIENT_COOKIES"
require_array 'Doctors'
DOCTOR_ID="$(array_first_id || true)"
if [[ -n "$DEPARTMENT_ID" && -n "$DOCTOR_ID" ]]; then
  request 'Department schedules' GET \
    "$BASE_URL/api/schedules/by-department?departmentId=$DEPARTMENT_ID&date=$VERIFY_DATE" \
    "$PATIENT_COOKIES"
  require_array 'Department schedules'
  request 'Doctor schedules' GET \
    "$BASE_URL/api/schedules?doctorId=$DOCTOR_ID&date=$VERIFY_DATE" "$PATIENT_COOKIES"
  require_array 'Doctor schedules'
else
  printf 'Schedule reads -> SKIP (no active department/doctor in restored data)\n'
fi

request 'Admin accounts (read-only)' GET "$BASE_URL/api/admin/accounts" "$ADMIN_COOKIES"
require_array 'Admin accounts'
request 'Admin knowledge (read-only)' GET "$BASE_URL/api/admin/knowledge" "$ADMIN_COOKIES"
require_array 'Admin knowledge'
request 'Admin handoff tickets (read-only)' GET "$BASE_URL/api/admin/handoff-tickets" "$ADMIN_COOKIES"
require_array 'Admin handoff tickets'
request 'Admin audit (read-only)' GET "$BASE_URL/api/admin/audit" "$ADMIN_COOKIES"
require_array 'Admin audit'
if [[ -n "$DOCTOR_ID" ]]; then
  request 'Admin schedules (read-only)' GET \
    "$BASE_URL/api/admin/schedules?doctorId=$DOCTOR_ID&date=$VERIFY_DATE" "$ADMIN_COOKIES"
  require_array 'Admin schedules'
else
  printf 'Admin schedules -> SKIP (no active doctor in restored data)\n'
fi

printf 'Read-only post-restore verification -> PASS (no acceptance mutations performed)\n'
