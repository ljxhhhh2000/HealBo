#!/usr/bin/env bash
set -euo pipefail

MAX_ATTEMPTS="${SMOKE_MAX_ATTEMPTS:-30}"
RETRY_DELAY_SECONDS="${SMOKE_RETRY_DELAY_SECONDS:-2}"
BASE_URL="${HEALBO_BASE_URL:-http://localhost:5173}"
SMOKE_RUN_ID="${SMOKE_RUN_ID:-$(date +%s)$$}"
TMP_DIR="$(mktemp -d)"
RESPONSE_FILE="$TMP_DIR/response.json"
RESPONSE_BODY=""
CURL=(curl --silent --show-error --connect-timeout 2 --max-time 10)

trap 'rm -rf "$TMP_DIR"' EXIT

if ! [[ "$MAX_ATTEMPTS" =~ ^[1-9][0-9]*$ ]]; then
  printf 'SMOKE_MAX_ATTEMPTS must be a positive integer\n' >&2
  exit 2
fi
if ! [[ "$RETRY_DELAY_SECONDS" =~ ^[0-9]+$ ]]; then
  printf 'SMOKE_RETRY_DELAY_SECONDS must be a non-negative integer\n' >&2
  exit 2
fi
if ! [[ "$SMOKE_RUN_ID" =~ ^[A-Za-z0-9_-]{1,30}$ ]]; then
  printf 'SMOKE_RUN_ID must contain 1-30 letters, digits, underscores, or hyphens\n' >&2
  exit 2
fi

check_endpoint() {
  local name="$1"
  local url="$2"
  local expected="${3:-}"
  local attempt response
  if (($# >= 3)); then
    shift 3
  else
    shift 2
  fi

  for ((attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)); do
    if response="$("${CURL[@]}" --fail "$@" "$url")" &&
      [[ "$response" == *"$expected"* ]]; then
      printf '%s -> PASS (attempt %d/%d)\n' "$name" "$attempt" "$MAX_ATTEMPTS"
      return 0
    fi

    if ((attempt < MAX_ATTEMPTS)); then
      printf '%s -> attempt %d/%d failed; retrying in %ss\n' \
        "$name" "$attempt" "$MAX_ATTEMPTS" "$RETRY_DELAY_SECONDS" >&2
      sleep "$RETRY_DELAY_SECONDS"
    fi
  done

  printf '%s -> FAIL after %d attempts: %s\n' "$name" "$MAX_ATTEMPTS" "$url" >&2
  return 1
}

request() {
  local name="$1"
  local expected_status="$2"
  local method="$3"
  local url="$4"
  local cookie_jar="$5"
  local data="${6:-}"
  local csrf_token="${7:-}"
  local status
  local -a args=(--request "$method" --header 'Accept: application/json'
    --output "$RESPONSE_FILE" --write-out '%{http_code}')

  if [[ -n "$cookie_jar" ]]; then
    args+=(--cookie "$cookie_jar" --cookie-jar "$cookie_jar")
  fi
  if [[ -n "$csrf_token" ]]; then
    args+=(--header "X-XSRF-TOKEN: $csrf_token")
  fi
  if [[ -n "$data" ]]; then
    args+=(--header 'Content-Type: application/json' --data "$data")
  fi

  status="$("${CURL[@]}" "${args[@]}" "$url")"
  RESPONSE_BODY="$(<"$RESPONSE_FILE")"
  if [[ "$status" != "$expected_status" ]]; then
    printf '%s -> FAIL (expected HTTP %s, got %s): %s\n' \
      "$name" "$expected_status" "$status" "$RESPONSE_BODY" >&2
    return 1
  fi

  printf '%s -> PASS (HTTP %s)\n' "$name" "$status"
}

require_contains() {
  local name="$1"
  local expected="$2"
  if [[ "$RESPONSE_BODY" != *"$expected"* ]]; then
    printf '%s -> FAIL (missing %s): %s\n' "$name" "$expected" "$RESPONSE_BODY" >&2
    return 1
  fi
}

json_string_field() {
  local field="$1"
  local pattern="\"${field}\"[[:space:]]*:[[:space:]]*\"([^\"]+)\""
  if [[ "$RESPONSE_BODY" =~ $pattern ]]; then
    printf '%s\n' "${BASH_REMATCH[1]}"
    return 0
  fi
  printf 'Could not read JSON string field %s from: %s\n' "$field" "$RESPONSE_BODY" >&2
  return 1
}

json_number_field() {
  local field="$1"
  local pattern="\"${field}\"[[:space:]]*:[[:space:]]*([0-9]+)"
  if [[ "$RESPONSE_BODY" =~ $pattern ]]; then
    printf '%s\n' "${BASH_REMATCH[1]}"
    return 0
  fi
  printf 'Could not read JSON number field %s from: %s\n' "$field" "$RESPONSE_BODY" >&2
  return 1
}

login() {
  local label="$1"
  local username="$2"
  local password="$3"
  local cookie_jar="$4"
  local data csrf_token

  request "$label CSRF token" 200 GET "$BASE_URL/api/auth/csrf" "$cookie_jar"
  csrf_token="$(json_string_field token)"
  printf -v data '{"username":"%s","password":"%s"}' "$username" "$password"
  request "$label login" 200 POST "$BASE_URL/api/auth/login" \
    "$cookie_jar" "$data" "$csrf_token"
  require_contains "$label login" "\"username\":\"$username\""
}

check_endpoint 'API health' 'http://localhost:8080/actuator/health' '"status":"UP"'
check_endpoint 'Web' "$BASE_URL/"
check_endpoint 'Proxied API health' "$BASE_URL/api/actuator/health" '"status":"UP"'
check_endpoint 'Milvus health' 'http://localhost:9091/healthz' 'OK'

PATIENT_COOKIES="$TMP_DIR/patient.cookies"
ADMIN_COOKIES="$TMP_DIR/admin.cookies"
TEST_ACCOUNT_COOKIES="$TMP_DIR/test-account.cookies"
DENIED_COOKIES="$TMP_DIR/denied.cookies"

login 'Patient' 'patient01' 'Patient@123' "$PATIENT_COOKIES"

request 'Patient /me' 200 GET "$BASE_URL/api/me" "$PATIENT_COOKIES"
require_contains 'Patient /me' '"username":"patient01"'
require_contains 'Patient /me' '"PATIENT"'

login 'Admin' 'admin01' 'Admin@123' "$ADMIN_COOKIES"

request 'Admin /me' 200 GET "$BASE_URL/api/me" "$ADMIN_COOKIES"
require_contains 'Admin /me' '"username":"admin01"'
require_contains 'Admin /me' '"ADMIN"'

request 'Patient department list' 200 GET "$BASE_URL/api/departments" "$PATIENT_COOKIES"
require_contains 'Patient department list' '内科'
require_contains 'Patient department list' '外科'

request 'Patient doctor list' 200 GET "$BASE_URL/api/doctors" "$PATIENT_COOKIES"
require_contains 'Patient doctor list' '内科测试医生'

request 'Patient denied admin account API' 403 GET \
  "$BASE_URL/api/admin/accounts" "$PATIENT_COOKIES"
require_contains 'Patient denied admin account API' '"code":"FORBIDDEN"'

request 'Admin CSRF token' 200 GET "$BASE_URL/api/auth/csrf" "$ADMIN_COOKIES"
CSRF_TOKEN="$(json_string_field token)"

request 'Admin account list' 200 GET "$BASE_URL/api/admin/accounts" "$ADMIN_COOKIES"
require_contains 'Admin account list' '"username":"patient01"'
require_contains 'Admin account list' '"username":"admin01"'

SMOKE_USERNAME="smoke${SMOKE_RUN_ID}"
SMOKE_PASSWORD='Smoke@12345'
printf -v ACCOUNT_JSON \
  '{"username":"%s","password":"%s","role":"PATIENT"}' \
  "$SMOKE_USERNAME" "$SMOKE_PASSWORD"

request 'Admin creates test account' 201 POST "$BASE_URL/api/admin/accounts" \
  "$ADMIN_COOKIES" "$ACCOUNT_JSON" "$CSRF_TOKEN"
require_contains 'Admin creates test account' "\"username\":\"$SMOKE_USERNAME\""
require_contains 'Admin creates test account' '"enabled":true'
ACCOUNT_ID="$(json_string_field id)"

request 'Admin lists created test account' 200 GET \
  "$BASE_URL/api/admin/accounts" "$ADMIN_COOKIES"
require_contains 'Admin lists created test account' "\"username\":\"$SMOKE_USERNAME\""

login 'Created test account' "$SMOKE_USERNAME" "$SMOKE_PASSWORD" "$TEST_ACCOUNT_COOKIES"

request 'Admin disables test account' 200 POST \
  "$BASE_URL/api/admin/accounts/$ACCOUNT_ID/disable" \
  "$ADMIN_COOKIES" '' "$CSRF_TOKEN"
require_contains 'Admin disables test account' "\"id\":\"$ACCOUNT_ID\""
require_contains 'Admin disables test account' '"enabled":false'

request 'Admin lists disabled test account' 200 GET \
  "$BASE_URL/api/admin/accounts" "$ADMIN_COOKIES"
DISABLED_ACCOUNT_PATTERN="\{[^{}]*\"id\":\"${ACCOUNT_ID}\"[^{}]*\"enabled\":false[^{}]*\}"
if [[ "$RESPONSE_BODY" =~ $DISABLED_ACCOUNT_PATTERN ]]; then
  printf 'Admin lists disabled test account state -> PASS\n'
else
  printf 'Admin lists disabled test account state -> FAIL: %s\n' "$RESPONSE_BODY" >&2
  exit 1
fi

request 'Disabled test account CSRF token' 200 GET \
  "$BASE_URL/api/auth/csrf" "$DENIED_COOKIES"
DISABLED_CSRF_TOKEN="$(json_string_field token)"
printf -v DISABLED_LOGIN_JSON \
  '{"username":"%s","password":"%s"}' "$SMOKE_USERNAME" "$SMOKE_PASSWORD"
request 'Disabled test account login denied' 401 POST "$BASE_URL/api/auth/login" \
  "$DENIED_COOKIES" "$DISABLED_LOGIN_JSON" "$DISABLED_CSRF_TOKEN"

SMOKE_DEPARTMENT="SMOKE-${SMOKE_RUN_ID}"
printf -v DEPARTMENT_JSON \
  '{"name":"%s","description":"Synthetic smoke-test department"}' \
  "$SMOKE_DEPARTMENT"
request 'Admin creates department' 201 POST "$BASE_URL/api/admin/departments" \
  "$ADMIN_COOKIES" "$DEPARTMENT_JSON" "$CSRF_TOKEN"
require_contains 'Admin creates department' "\"name\":\"$SMOKE_DEPARTMENT\""
DEPARTMENT_ID="$(json_number_field id)"

SMOKE_DOCTOR="Smoke Doctor ${SMOKE_RUN_ID}"
printf -v DOCTOR_JSON \
  '{"departmentId":%s,"name":"%s","title":"Test Doctor","specialty":"Synthetic smoke test"}' \
  "$DEPARTMENT_ID" "$SMOKE_DOCTOR"
request 'Admin creates doctor' 201 POST "$BASE_URL/api/admin/doctors" \
  "$ADMIN_COOKIES" "$DOCTOR_JSON" "$CSRF_TOKEN"
require_contains 'Admin creates doctor' "\"name\":\"$SMOKE_DOCTOR\""

request 'Admin-created department is listed' 200 GET \
  "$BASE_URL/api/departments" "$PATIENT_COOKIES"
require_contains 'Admin-created department is listed' "\"name\":\"$SMOKE_DEPARTMENT\""

request 'Admin-created doctor is listed' 200 GET \
  "$BASE_URL/api/doctors" "$PATIENT_COOKIES"
require_contains 'Admin-created doctor is listed' "\"name\":\"$SMOKE_DOCTOR\""

printf 'Foundation smoke test -> PASS\n'
