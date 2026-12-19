#!/usr/bin/env bash
# Foundation, AI, and booking smoke checks. Setup creates only synthetic data:
# conversation/triage records, a uniquely named Markdown knowledge fixture, a
# future schedule, an appointment, and a temporary second patient. Knowledge is
# archived, appointments are cancelled, and the temporary patient is disabled
# on exit. The API has no schedule deletion endpoint, so the future synthetic
# schedule remains available after its capacity is released.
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
SYNTHETIC_APPOINTMENT_ID=""
SYNTHETIC_APPOINTMENT_CANCELLED=0
SYNTHETIC_PATIENT_ID=""
SYNTHETIC_PATIENT_DISABLED=0
CURL=(curl --silent --show-error --connect-timeout 2 --max-time 10)

cleanup_synthetic_booking() {
  local status="$1"
  if [[ "$SYNTHETIC_APPOINTMENT_CANCELLED" == 0 && -n "$SYNTHETIC_APPOINTMENT_ID" \
    && -f "${PATIENT_COOKIES:-}" ]]; then
    if request 'Synthetic appointment cleanup cancellation' 200 POST \
      "$BASE_URL/api/me/appointments/$SYNTHETIC_APPOINTMENT_ID/cancel" \
      "$PATIENT_COOKIES" '' "$PATIENT_CSRF_TOKEN" "healbo-smoke-cleanup-$$"; then
      require_contains 'Synthetic appointment cleanup cancellation' '"status":"CANCELLED"' || status=1
    else
      status=1
    fi
  fi
  if [[ "$SYNTHETIC_PATIENT_DISABLED" == 0 && -n "$SYNTHETIC_PATIENT_ID" \
    && -f "${ADMIN_COOKIES:-}" ]]; then
    if request 'Synthetic patient cleanup disable' 200 POST \
      "$BASE_URL/api/admin/accounts/$SYNTHETIC_PATIENT_ID/disable" \
      "$ADMIN_COOKIES" '' "$ADMIN_CSRF_TOKEN"; then
      require_contains 'Synthetic patient cleanup disable' '"enabled":false' || status=1
    else
      status=1
    fi
  fi
  return "$status"
}

cleanup() {
  local status=$?
  local remaining matched_id found=0
  local object_pattern
  trap - EXIT
  cleanup_synthetic_booking "$status" || status=1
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
  local idempotency_key="${8:-}"
  local status
  local -a args=(--request "$method" --header 'Accept: application/json'
    --output "$RESPONSE_FILE" --write-out '%{http_code}')

  if [[ -n "$cookie_jar" ]]; then
    args+=(--cookie "$cookie_jar" --cookie-jar "$cookie_jar")
  fi
  if [[ -n "$csrf_token" ]]; then
    args+=(--header "X-XSRF-TOKEN: $csrf_token")
  fi
  if [[ -n "$idempotency_key" ]]; then
    args+=(--header "Idempotency-Key: $idempotency_key")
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

json_array_field_by_match() {
  local match_field="$1"
  local match_value="$2"
  local result_field="$3"
  node -e '
    const fs = require("node:fs");
    const [file, field, value, resultField] = process.argv.slice(1);
    const rows = JSON.parse(fs.readFileSync(file, "utf8"));
    if (!Array.isArray(rows)) throw new Error("Expected a JSON array");
    const row = rows.find((item) => String(item[field]) === value);
    if (!row || row[resultField] === undefined) {
      throw new Error(`No ${resultField} for ${field}=${value}`);
    }
    process.stdout.write(String(row[resultField]));
  ' "$RESPONSE_FILE" "$match_field" "$match_value" "$result_field"
}

require_schedule_booked_count() {
  local name="$1"
  local schedule_id="$2"
  local expected="$3"
  local actual
  actual="$(json_array_field_by_match id "$schedule_id" bookedCount)"
  if [[ "$actual" != "$expected" ]]; then
    printf '%s -> FAIL (expected bookedCount=%s, got %s)\n' \
      "$name" "$expected" "$actual" >&2
    return 1
  fi
  printf '%s -> PASS (bookedCount=%s)\n' "$name" "$actual"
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
  local action="${5:-login}"
  local data csrf_token

  request "$label CSRF token" 200 GET "$BASE_URL/api/auth/csrf" "$cookie_jar"
  csrf_token="$(json_string_field token)"
  LAST_CSRF_TOKEN="$csrf_token"
  data="$(node -e 'process.stdout.write(JSON.stringify({username:process.argv[1],password:process.argv[2]}))' -- "$username" "$password")"
  request "$label login" 200 POST "$BASE_URL/api/auth/$action" \
    "$cookie_jar" "$data" "$csrf_token"
  require_contains "$label login" "\"username\":\"$username\""
}

check_milvus_health() {
  local attempt response
  for ((attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)); do
    if response="$(docker compose -f "$SCRIPT_DIR/docker-compose.yml" exec -T healbo-mock-model \
      node -e "fetch('http://healbo-milvus:9091/healthz').then(async r=>{if(!r.ok)process.exit(1);process.stdout.write(await r.text())}).catch(()=>process.exit(1))")" \
      && [[ "$response" == 'OK' ]]; then
      printf 'Milvus internal health -> PASS (attempt %d/%d)\n' "$attempt" "$MAX_ATTEMPTS"
      return 0
    fi
    if ((attempt < MAX_ATTEMPTS)); then
      sleep "$RETRY_DELAY_SECONDS"
    fi
  done
  printf 'Milvus internal health -> FAIL after %d attempts\n' "$MAX_ATTEMPTS" >&2
  return 1
}

check_endpoint 'API health' "${HEALBO_API_URL:-http://localhost:8080}/actuator/health" '"status":"UP"'
check_endpoint 'Web' "$BASE_URL/"
check_endpoint 'Proxied API health' "$BASE_URL/api/actuator/health" '"status":"UP"'
check_milvus_health

PATIENT_COOKIES="$TMP_DIR/patient.cookies"
ADMIN_COOKIES="$TMP_DIR/admin.cookies"

ADMIN_EMAIL="${HEALBO_BOOTSTRAP_ADMIN_EMAIL:?Set the test administrator email}"
ADMIN_PASSWORD="${HEALBO_BOOTSTRAP_ADMIN_PASSWORD:?Set the test administrator password}"
login 'Admin' "$ADMIN_EMAIL" "$ADMIN_PASSWORD" "$ADMIN_COOKIES"
ADMIN_CSRF_TOKEN="$LAST_CSRF_TOKEN"

request 'Admin /me' 200 GET "$BASE_URL/api/me" "$ADMIN_COOKIES"
require_contains 'Admin /me' "\"username\":\"$ADMIN_EMAIL\""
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

PATIENT_EMAIL="smoke-$$-$(date +%s)@example.invalid"
login 'Patient' "$PATIENT_EMAIL" 'Patient!123' "$PATIENT_COOKIES" register
PATIENT_CSRF_TOKEN="$LAST_CSRF_TOKEN"

request 'Patient /me' 200 GET "$BASE_URL/api/me" "$PATIENT_COOKIES"
require_contains 'Patient /me' "\"username\":\"$PATIENT_EMAIL\""
require_contains 'Patient /me' '"PATIENT"'
PATIENT_ID="$(json_string_field id)"

request 'Patient department list' 200 GET "$BASE_URL/api/departments" "$PATIENT_COOKIES"
require_contains 'Patient department list' '内科'
require_contains 'Patient department list' '外科'
BOOKING_DEPARTMENT_ID="$(json_array_field_by_match name '风湿免疫科' id)"

request 'Patient doctor list' 200 GET "$BASE_URL/api/doctors" "$PATIENT_COOKIES"
require_contains 'Patient doctor list' '内科测试医生'
BOOKING_DOCTOR_ID="$(json_array_field_by_match departmentId "$BOOKING_DEPARTMENT_ID" id)"

request 'Patient create conversation' 201 POST "$BASE_URL/api/chat/sessions" \
  "$PATIENT_COOKIES" '{"title":"synthetic smoke conversation"}' "$PATIENT_CSRF_TOKEN"
CONVERSATION_ID="$(json_string_field id)"

# Send non-ASCII JSON from UTF-8 files so Windows curl does not transcode argv.
printf '%s' '{"content":"医院门诊挂号时间为工作日 9:00 至 17:00吗？"}' > "$TMP_DIR/hospital-question.json"
printf '%s' '{"content":"我的手机号是13900000000，身份证号是110101199001010000，医院门诊挂号时间为工作日 9:00 至 17:00吗？"}' \
  > "$TMP_DIR/sensitive-question.json"
printf '%s' '{"content":"本院医保异地报销安排是什么"}' > "$TMP_DIR/unknown-policy-question.json"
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
CHAT_COUNT_BEFORE_UNKNOWN_POLICY="$(json_number_field chatCompletionCount)"
request 'Patient unknown policy question refuses without context' 200 POST \
  "$BASE_URL/api/chat/sessions/$CONVERSATION_ID/messages" "$PATIENT_COOKIES" \
  "@$TMP_DIR/unknown-policy-question.json" "$PATIENT_CSRF_TOKEN"
require_contains 'Patient unknown policy question refuses without context' '暂时查不到本院医保报销信息'
require_contains 'Patient unknown policy question refuses without context' '"sources":[]'
require_stat_equals 'Unknown policy question makes no chat completion call' chatCompletionCount \
  "$CHAT_COUNT_BEFORE_UNKNOWN_POLICY"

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

# Booking smoke uses a uniquely timed future schedule on seeded synthetic data.
BOOKING_WORK_DATE="$(date -u -d "+$((30 + $$ % 300)) days" +%F)"
BOOKING_START_MINUTE="$(( ($$ + $(date +%s)) % 60 ))"
printf -v BOOKING_START_TIME '09:%02d' "$BOOKING_START_MINUTE"
printf -v BOOKING_END_TIME '10:%02d' "$BOOKING_START_MINUTE"
printf '{"doctorId":%s,"workDate":"%s","startTime":"%s","endTime":"%s","capacity":2}' \
  "$BOOKING_DOCTOR_ID" "$BOOKING_WORK_DATE" "$BOOKING_START_TIME" "$BOOKING_END_TIME" \
  > "$TMP_DIR/booking-schedule.json"
request 'Admin synthetic booking schedule create' 201 POST \
  "$BASE_URL/api/admin/schedules" "$ADMIN_COOKIES" "@$TMP_DIR/booking-schedule.json" \
  "$ADMIN_CSRF_TOKEN"
BOOKING_SCHEDULE_ID="$(json_number_field id)"
require_contains 'Admin synthetic booking schedule create' '"status":"OPEN"'

request 'Patient bookable schedule includes synthetic fixture' 200 GET \
  "$BASE_URL/api/schedules/by-department?departmentId=$BOOKING_DEPARTMENT_ID&date=$BOOKING_WORK_DATE" \
  "$PATIENT_COOKIES"
require_contains 'Patient bookable schedule includes synthetic fixture' "\"id\":$BOOKING_SCHEDULE_ID"
require_schedule_booked_count 'Synthetic schedule starts empty' "$BOOKING_SCHEDULE_ID" 0

request 'Patient appointment preview' 200 POST \
  "$BASE_URL/api/appointments/preview?scheduleId=$BOOKING_SCHEDULE_ID" \
  "$PATIENT_COOKIES" '' "$PATIENT_CSRF_TOKEN"
require_contains 'Patient appointment preview' "\"scheduleId\":$BOOKING_SCHEDULE_ID"
require_contains 'Patient appointment preview' "\"patientId\":\"$PATIENT_ID\""
PREVIEW_TOKEN="$(json_string_field previewToken)"

request 'Patient schedule after preview remains unreserved' 200 GET \
  "$BASE_URL/api/schedules/by-department?departmentId=$BOOKING_DEPARTMENT_ID&date=$BOOKING_WORK_DATE" \
  "$PATIENT_COOKIES"
require_schedule_booked_count 'Preview does not reserve capacity' "$BOOKING_SCHEDULE_ID" 0

printf '{"previewToken":"%s"}' "$PREVIEW_TOKEN" > "$TMP_DIR/booking-create.json"
BOOKING_CREATE_KEY="healbo-smoke-create-$$-$(date +%s)"
request 'Patient confirmed appointment create' 200 POST \
  "$BASE_URL/api/me/appointments" "$PATIENT_COOKIES" "@$TMP_DIR/booking-create.json" \
  "$PATIENT_CSRF_TOKEN" "$BOOKING_CREATE_KEY"
require_contains 'Patient confirmed appointment create' '"status":"CONFIRMED"'
SYNTHETIC_APPOINTMENT_ID="$(json_number_field id)"
APPOINTMENT_NUMBER="$(json_string_field appointmentNo)"
if [[ ! "$APPOINTMENT_NUMBER" =~ ^HB[0-9]{8} ]]; then
  printf 'Patient confirmed appointment create -> FAIL (invalid appointment number %s)\n' \
    "$APPOINTMENT_NUMBER" >&2
  exit 1
fi

request 'Patient duplicate idempotent appointment create' 200 POST \
  "$BASE_URL/api/me/appointments" "$PATIENT_COOKIES" "@$TMP_DIR/booking-create.json" \
  "$PATIENT_CSRF_TOKEN" "$BOOKING_CREATE_KEY"
require_contains 'Patient duplicate idempotent appointment create' '"status":"CONFIRMED"'
DUPLICATE_APPOINTMENT_ID="$(json_number_field id)"
DUPLICATE_APPOINTMENT_NUMBER="$(json_string_field appointmentNo)"
if [[ "$DUPLICATE_APPOINTMENT_ID" != "$SYNTHETIC_APPOINTMENT_ID" \
  || "$DUPLICATE_APPOINTMENT_NUMBER" != "$APPOINTMENT_NUMBER" ]]; then
  printf 'Patient duplicate idempotent appointment create -> FAIL (appointment identity changed)\n' >&2
  exit 1
fi
printf 'Patient duplicate idempotent appointment create -> PASS (same %s)\n' "$APPOINTMENT_NUMBER"

request 'Patient schedule after creation counts one booking' 200 GET \
  "$BASE_URL/api/schedules/by-department?departmentId=$BOOKING_DEPARTMENT_ID&date=$BOOKING_WORK_DATE" \
  "$PATIENT_COOKIES"
require_schedule_booked_count 'Creation reserves exactly one slot' "$BOOKING_SCHEDULE_ID" 1

OTHER_PATIENT_USERNAME="smoke-patient-b-$$-$(date +%s)@example.invalid"
OTHER_PATIENT_PASSWORD='Smoke!12345'
printf '{"username":"%s","password":"%s","role":"PATIENT"}' \
  "$OTHER_PATIENT_USERNAME" "$OTHER_PATIENT_PASSWORD" > "$TMP_DIR/booking-patient-b.json"
request 'Admin synthetic patient B create' 201 POST \
  "$BASE_URL/api/admin/accounts" "$ADMIN_COOKIES" "@$TMP_DIR/booking-patient-b.json" \
  "$ADMIN_CSRF_TOKEN"
SYNTHETIC_PATIENT_ID="$(json_string_field id)"
require_contains 'Admin synthetic patient B create' '"enabled":true'

OTHER_PATIENT_COOKIES="$TMP_DIR/patient-b.cookies"
login 'Patient B' "$OTHER_PATIENT_USERNAME" "$OTHER_PATIENT_PASSWORD" "$OTHER_PATIENT_COOKIES"
OTHER_PATIENT_CSRF_TOKEN="$LAST_CSRF_TOKEN"

request 'Patient B denied patient A appointment detail' 404 GET \
  "$BASE_URL/api/me/appointments/$SYNTHETIC_APPOINTMENT_ID" "$OTHER_PATIENT_COOKIES"
request 'Patient B denied patient A appointment cancellation' 404 POST \
  "$BASE_URL/api/me/appointments/$SYNTHETIC_APPOINTMENT_ID/cancel" \
  "$OTHER_PATIENT_COOKIES" '' "$OTHER_PATIENT_CSRF_TOKEN" "healbo-smoke-denied-$$"

request 'Patient A appointment remains confirmed after denied access' 200 GET \
  "$BASE_URL/api/me/appointments/$SYNTHETIC_APPOINTMENT_ID" "$PATIENT_COOKIES"
require_contains 'Patient A appointment remains confirmed after denied access' '"status":"CONFIRMED"'

BOOKING_CANCEL_KEY="healbo-smoke-cancel-$$-$(date +%s)"
request 'Patient appointment cancellation' 200 POST \
  "$BASE_URL/api/me/appointments/$SYNTHETIC_APPOINTMENT_ID/cancel" \
  "$PATIENT_COOKIES" '' "$PATIENT_CSRF_TOKEN" "$BOOKING_CANCEL_KEY"
require_contains 'Patient appointment cancellation' '"status":"CANCELLED"'
require_contains 'Patient appointment cancellation' '"cancelledAt":"'
SYNTHETIC_APPOINTMENT_CANCELLED=1

request 'Patient schedule after cancellation releases capacity' 200 GET \
  "$BASE_URL/api/schedules/by-department?departmentId=$BOOKING_DEPARTMENT_ID&date=$BOOKING_WORK_DATE" \
  "$PATIENT_COOKIES"
require_schedule_booked_count 'Cancellation releases exactly one slot' "$BOOKING_SCHEDULE_ID" 0

mock_stats
CHAT_COUNT_BEFORE_EMERGENCY="$(json_number_field chatCompletionCount)"
request 'Patient B emergency symptom triage' 200 POST "$BASE_URL/api/triage/evaluate" \
  "$OTHER_PATIENT_COOKIES" "@$TMP_DIR/emergency-triage.json" "$OTHER_PATIENT_CSRF_TOKEN"
require_contains 'Patient B emergency symptom triage' '"requiresEmergencyCare":true'
require_contains 'Patient B emergency symptom triage' '"urgency":"EMERGENCY"'
require_contains 'Patient B emergency symptom triage' '120'
require_contains 'Patient B emergency symptom triage' '不要继续自助挂号'
require_stat_equals 'Mock emergency triage makes no chat completion call' chatCompletionCount \
  "$CHAT_COUNT_BEFORE_EMERGENCY"
request 'Patient B emergency hold blocks new booking preview' 409 POST \
  "$BASE_URL/api/appointments/preview?scheduleId=$BOOKING_SCHEDULE_ID" \
  "$OTHER_PATIENT_COOKIES" '' "$OTHER_PATIENT_CSRF_TOKEN"
require_contains 'Patient B emergency hold blocks new booking preview' '"code":"EMERGENCY_CARE_REQUIRED"'

request 'Admin synthetic patient B disable' 200 POST \
  "$BASE_URL/api/admin/accounts/$SYNTHETIC_PATIENT_ID/disable" \
  "$ADMIN_COOKIES" '' "$ADMIN_CSRF_TOKEN"
require_contains 'Admin synthetic patient B disable' '"enabled":false'
SYNTHETIC_PATIENT_DISABLED=1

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
require_contains 'Admin account list' "\"username\":\"$PATIENT_EMAIL\""
require_contains 'Admin account list' "\"username\":\"$ADMIN_EMAIL\""

request 'Admin audit records booking success' 200 GET \
  "$BASE_URL/api/admin/audit?action=APPOINTMENT_CREATE" "$ADMIN_COOKIES"
require_contains 'Admin audit records booking success' '"action":"APPOINTMENT_CREATE"'
require_contains 'Admin audit records booking success' '"result":"SUCCESS"'
if [[ "$RESPONSE_BODY" == *13900000000* || "$RESPONSE_BODY" == *110101199001010000* ]]; then
  printf 'Admin audit records booking success -> FAIL (direct identifier in response)\n' >&2
  exit 1
fi

printf 'Foundation, AI, and booking full-stack smoke test -> PASS\n'
