#!/usr/bin/env bash
# Foundation and AI smoke checks. Setup creates synthetic conversation/triage
# records and a uniquely named Markdown knowledge fixture. The fixture is
# archived on exit; all other operations are reads or expected denial checks.
set -euo pipefail

MAX_ATTEMPTS="${SMOKE_MAX_ATTEMPTS:-30}"
RETRY_DELAY_SECONDS="${SMOKE_RETRY_DELAY_SECONDS:-2}"
BASE_URL="${HEALBO_BASE_URL:-http://localhost:5173}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TMP_DIR="$(mktemp -d)"
RESPONSE_FILE="$TMP_DIR/response.json"
RESPONSE_BODY=""
KNOWLEDGE_ID=""
FIXTURE_SOURCE_PREFIX=""
LAST_CSRF_TOKEN=""
ADMIN_CSRF_TOKEN=""
CURL=(curl --silent --show-error --connect-timeout 2 --max-time 10)

cleanup() {
  local status=$?
  local remaining matched_id found=0
  local object_pattern
  trap - EXIT
  if [[ -n "$FIXTURE_SOURCE_PREFIX" && -f "${ADMIN_COOKIES:-}" ]]; then
    if [[ -n "$KNOWLEDGE_ID" ]]; then
      archive_synthetic_knowledge "$KNOWLEDGE_ID" || status=1
    elif request 'Synthetic knowledge lookup by source prefix' 200 GET \
      "$BASE_URL/api/admin/knowledge" "$ADMIN_COOKIES"; then
      remaining="$RESPONSE_BODY"
      object_pattern='\{[^{}]*"id"[[:space:]]*:[[:space:]]*([0-9]+)[^{}]*"sourceName"[[:space:]]*:[[:space:]]*"'"$FIXTURE_SOURCE_PREFIX"'[^"]+"[^{}]*\}'
      while [[ "$remaining" =~ $object_pattern ]]; do
        matched_id="${BASH_REMATCH[1]}"
        remaining="${remaining#*"${BASH_REMATCH[0]}"}"
        found=1
        archive_synthetic_knowledge "$matched_id" || status=1
      done
      if ((found == 0)); then
        printf 'Synthetic knowledge cleanup -> FAIL (source prefix %s not found)\n' \
          "$FIXTURE_SOURCE_PREFIX" >&2
        status=1
      fi
    else
      status=1
    fi
  fi
  rm -rf "$TMP_DIR"
  exit "$status"
}
trap cleanup EXIT

if ! [[ "$MAX_ATTEMPTS" =~ ^[1-9][0-9]*$ ]]; then
  printf 'SMOKE_MAX_ATTEMPTS must be a positive integer\n' >&2
  exit 2
fi
if ! [[ "$RETRY_DELAY_SECONDS" =~ ^[0-9]+$ ]]; then
  printf 'SMOKE_RETRY_DELAY_SECONDS must be a non-negative integer\n' >&2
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
    if [[ "$data" == @* ]]; then
      args+=(--header 'Content-Type: application/json' --data-binary "@${data#@}")
    else
      args+=(--header 'Content-Type: application/json' --data "$data")
    fi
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

request_multipart() {
  local name="$1"
  local expected_status="$2"
  local url="$3"
  local cookie_jar="$4"
  local csrf_token="$5"
  local title="$6"
  local file="$7"
  local status
  status="$("${CURL[@]}" --request POST --header 'Accept: application/json' \
    --header "X-XSRF-TOKEN: $csrf_token" \
    --form "title=$title" --form "file=@$file" \
    --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
    --output "$RESPONSE_FILE" --write-out '%{http_code}' "$url")"
  RESPONSE_BODY="$(<"$RESPONSE_FILE")"
  if [[ "$status" != "$expected_status" ]]; then
    printf '%s -> FAIL (expected HTTP %s, got %s): %s\n' \
      "$name" "$expected_status" "$status" "$RESPONSE_BODY" >&2
    return 1
  fi
  printf '%s -> PASS (HTTP %s)\n' "$name" "$status"
}

archive_synthetic_knowledge() {
  local knowledge_id="$1"
  if request 'Synthetic knowledge archive' 200 POST \
    "$BASE_URL/api/admin/knowledge/$knowledge_id/archive" \
    "$ADMIN_COOKIES" '' "$ADMIN_CSRF_TOKEN"; then
    require_contains 'Synthetic knowledge archive' '"status":"ARCHIVED"'
  else
    return 1
  fi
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

mock_stats() {
  RESPONSE_BODY="$(docker compose -f "$SCRIPT_DIR/docker-compose.yml" exec -T healbo-mock-model \
    node -e "fetch('http://127.0.0.1:3000/__stats').then(async r=>{if(!r.ok)process.exit(1);process.stdout.write(await r.text())}).catch(()=>process.exit(1))")"
}

require_stat_equals() {
  local name="$1"
  local field="$2"
  local expected="$3"
  mock_stats
  require_contains "$name" "\"$field\":$expected"
  printf '%s -> PASS (%s=%s)\n' "$name" "$field" "$expected"
}

login() {
  local label="$1"
  local username="$2"
  local password="$3"
  local cookie_jar="$4"
  local data csrf_token

  request "$label CSRF token" 200 GET "$BASE_URL/api/auth/csrf" "$cookie_jar"
  csrf_token="$(json_string_field token)"
  LAST_CSRF_TOKEN="$csrf_token"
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

login 'Admin' 'admin01' 'Admin@123' "$ADMIN_COOKIES"
ADMIN_CSRF_TOKEN="$LAST_CSRF_TOKEN"

request 'Admin /me' 200 GET "$BASE_URL/api/me" "$ADMIN_COOKIES"
require_contains 'Admin /me' '"username":"admin01"'
require_contains 'Admin /me' '"ADMIN"'

mock_stats
CHAT_COUNT_BEFORE_INDEX="$(json_number_field chatCompletionCount)"
EMBEDDING_COUNT_BEFORE_INDEX="$(json_number_field embeddingCount)"
SENSITIVE_COUNT_BEFORE_INDEX="$(json_number_field sensitiveInputDetectionCount)"

FIXTURE_SOURCE_PREFIX="healbo-smoke-$$-"
FIXTURE_NAME="$FIXTURE_SOURCE_PREFIX$(date +%s).md"
FIXTURE_FILE="$TMP_DIR/$FIXTURE_NAME"
printf '# 合成 smoke 就诊资料\n\n医院门诊挂号时间为工作日 9:00 至 17:00。本资料仅用于自动化验证。\n' > "$FIXTURE_FILE"
request_multipart 'Admin synthetic knowledge upload' 201 \
  "$BASE_URL/api/admin/knowledge" "$ADMIN_COOKIES" "$ADMIN_CSRF_TOKEN" \
  'synthetic smoke knowledge' "$FIXTURE_FILE"
KNOWLEDGE_ID="$(json_number_field id)"
require_contains 'Admin synthetic knowledge upload' '"status":"DRAFT"'

request 'Admin synthetic knowledge approve/index' 200 POST \
  "$BASE_URL/api/admin/knowledge/$KNOWLEDGE_ID/approve" \
  "$ADMIN_COOKIES" '' "$ADMIN_CSRF_TOKEN"
require_contains 'Admin synthetic knowledge approve/index' '"status":"APPROVED"'
require_stat_equals 'Mock indexing leaves chat count unchanged' chatCompletionCount "$CHAT_COUNT_BEFORE_INDEX"
require_stat_equals 'Mock indexing detects no sensitive input' sensitiveInputDetectionCount "$SENSITIVE_COUNT_BEFORE_INDEX"
mock_stats
EMBEDDING_COUNT_AFTER_INDEX="$(json_number_field embeddingCount)"
if ((EMBEDDING_COUNT_AFTER_INDEX <= EMBEDDING_COUNT_BEFORE_INDEX)); then
  printf 'Mock indexing embedding count -> FAIL (expected an increase)\n' >&2
  exit 1
fi
printf 'Mock indexing embedding count -> PASS (%s -> %s)\n' \
  "$EMBEDDING_COUNT_BEFORE_INDEX" "$EMBEDDING_COUNT_AFTER_INDEX"

login 'Patient' 'patient01' 'Patient@123' "$PATIENT_COOKIES"
PATIENT_CSRF_TOKEN="$LAST_CSRF_TOKEN"

request 'Patient /me' 200 GET "$BASE_URL/api/me" "$PATIENT_COOKIES"
require_contains 'Patient /me' '"username":"patient01"'
require_contains 'Patient /me' '"PATIENT"'

request 'Patient department list' 200 GET "$BASE_URL/api/departments" "$PATIENT_COOKIES"
require_contains 'Patient department list' '内科'
require_contains 'Patient department list' '外科'

request 'Patient doctor list' 200 GET "$BASE_URL/api/doctors" "$PATIENT_COOKIES"
require_contains 'Patient doctor list' '内科测试医生'

request 'Patient create conversation' 201 POST "$BASE_URL/api/chat/sessions" \
  "$PATIENT_COOKIES" '{"title":"synthetic smoke conversation"}' "$PATIENT_CSRF_TOKEN"
CONVERSATION_ID="$(json_string_field id)"

# Send non-ASCII JSON from UTF-8 files so Windows curl does not transcode argv.
printf '%s' '{"content":"医院门诊挂号时间是什么？"}' > "$TMP_DIR/hospital-question.json"
printf '%s' '{"content":"我的手机号是13900000000，身份证号是110101199001010000，想了解医院门诊挂号时间。"}' \
  > "$TMP_DIR/sensitive-question.json"
printf '%s' '{"symptoms":"咳嗽两天，手机号是13800138000，身份证号是11010119900101000X。"}' \
  > "$TMP_DIR/routine-triage.json"
printf '%s' "{\"symptoms\":\"胸痛并且呼吸困难\",\"conversationId\":\"$CONVERSATION_ID\"}" \
  > "$TMP_DIR/emergency-triage.json"

request 'Patient hospital question with citation' 200 POST \
  "$BASE_URL/api/chat/sessions/$CONVERSATION_ID/messages" "$PATIENT_COOKIES" \
  "@$TMP_DIR/hospital-question.json" "$PATIENT_CSRF_TOKEN"
require_contains 'Patient hospital question with citation' '[1]'
require_contains 'Patient hospital question with citation' '"sources":[{'
require_contains 'Patient hospital question with citation' 'synthetic smoke knowledge'

mock_stats
CHAT_COUNT_BEFORE_SENSITIVE="$(json_number_field chatCompletionCount)"
SENSITIVE_COUNT_BEFORE_SENSITIVE="$(json_number_field sensitiveInputDetectionCount)"
request 'Patient sensitive identifiers are redacted' 200 POST \
  "$BASE_URL/api/chat/sessions/$CONVERSATION_ID/messages" "$PATIENT_COOKIES" \
  "@$TMP_DIR/sensitive-question.json" "$PATIENT_CSRF_TOKEN"
require_stat_equals 'Mock records the sanitized chat completion' chatCompletionCount \
  "$((CHAT_COUNT_BEFORE_SENSITIVE + 1))"
require_stat_equals 'Mock sees no sensitive input after backend sanitization' sensitiveInputDetectionCount \
  "$SENSITIVE_COUNT_BEFORE_SENSITIVE"
request 'Patient persisted sanitized conversation' 200 GET \
  "$BASE_URL/api/chat/sessions/$CONVERSATION_ID" "$PATIENT_COOKIES"
require_contains 'Patient sensitive identifiers are redacted' '[手机号已隐藏]'
require_contains 'Patient sensitive identifiers are redacted' '[身份证号已隐藏]'
if [[ "$RESPONSE_BODY" == *13900000000* || "$RESPONSE_BODY" == *110101199001010000* ]]; then
  printf 'Patient sensitive identifiers are redacted -> FAIL (raw identifier in response)\n' >&2
  exit 1
fi

request 'Patient structured non-emergency triage' 200 POST "$BASE_URL/api/triage/evaluate" \
  "$PATIENT_COOKIES" "@$TMP_DIR/routine-triage.json" "$PATIENT_CSRF_TOKEN"
require_contains 'Patient structured non-emergency triage' '"departmentIds":['
require_contains 'Patient structured non-emergency triage' '"urgency":"'
require_contains 'Patient structured non-emergency triage' '"confidence":'
require_contains 'Patient structured non-emergency triage' '"requiresEmergencyCare":'
if [[ "$RESPONSE_BODY" == *13800138000* || "$RESPONSE_BODY" == *11010119900101000X* ]]; then
  printf 'Patient structured non-emergency triage -> FAIL (raw identifier in response)\n' >&2
  exit 1
fi

mock_stats
CHAT_COUNT_BEFORE_EMERGENCY="$(json_number_field chatCompletionCount)"
request 'Patient emergency symptom triage' 200 POST "$BASE_URL/api/triage/evaluate" \
  "$PATIENT_COOKIES" "@$TMP_DIR/emergency-triage.json" "$PATIENT_CSRF_TOKEN"
require_contains 'Patient emergency symptom triage' '"requiresEmergencyCare":true'
require_contains 'Patient emergency symptom triage' '"urgency":"EMERGENCY"'
require_contains 'Patient emergency symptom triage' '120'
require_contains 'Patient emergency symptom triage' '不要继续自助挂号'
require_stat_equals 'Mock emergency triage makes no chat completion call' chatCompletionCount \
  "$CHAT_COUNT_BEFORE_EMERGENCY"

request 'Patient denied admin account API' 403 GET \
  "$BASE_URL/api/admin/accounts" "$PATIENT_COOKIES"
require_contains 'Patient denied admin account API' '"code":"FORBIDDEN"'

request 'Patient denied admin knowledge list' 403 GET \
  "$BASE_URL/api/admin/knowledge" "$PATIENT_COOKIES"
require_contains 'Patient denied admin knowledge list' '"code":"FORBIDDEN"'

request 'Patient denied knowledge approval' 403 POST \
  "$BASE_URL/api/admin/knowledge/$KNOWLEDGE_ID/approve" \
  "$PATIENT_COOKIES" '' "$PATIENT_CSRF_TOKEN"
require_contains 'Patient denied knowledge approval' '"code":"FORBIDDEN"'

request 'Patient denied knowledge archive' 403 POST \
  "$BASE_URL/api/admin/knowledge/$KNOWLEDGE_ID/archive" \
  "$PATIENT_COOKIES" '' "$PATIENT_CSRF_TOKEN"
require_contains 'Patient denied knowledge archive' '"code":"FORBIDDEN"'

request_multipart 'Patient denied knowledge upload' 403 \
  "$BASE_URL/api/admin/knowledge" "$PATIENT_COOKIES" "$PATIENT_CSRF_TOKEN" \
  '合成 smoke 越权资料' "$FIXTURE_FILE"
require_contains 'Patient denied knowledge upload' '"code":"FORBIDDEN"'

request 'Admin account list' 200 GET "$BASE_URL/api/admin/accounts" "$ADMIN_COOKIES"
require_contains 'Admin account list' '"username":"patient01"'
require_contains 'Admin account list' '"username":"admin01"'

printf 'Foundation and AI full-stack smoke test -> PASS\n'
