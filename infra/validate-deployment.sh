#!/usr/bin/env bash
# Validate the documented Compose deployment path before publishing any port.
set -Eeuo pipefail

API_BIND_ADDRESS="${API_BIND_ADDRESS:-127.0.0.1}"
WEB_BIND_ADDRESS="${WEB_BIND_ADDRESS:-127.0.0.1}"

is_loopback() {
  local address="${1,,}"
  [[ "$address" == "127.0.0.1" || "$address" == "localhost" || "$address" == "::1" ]]
}

if is_loopback "$API_BIND_ADDRESS" && is_loopback "$WEB_BIND_ADDRESS"; then
  printf 'Loopback-only configuration validated. Demo defaults are for local use only.\n'
  exit 0
fi

required=(
  MYSQL_ROOT_PASSWORD MYSQL_PASSWORD MINIO_ROOT_USER MINIO_ROOT_PASSWORD
  BOOKING_PREVIEW_SECRET AI_API_KEY
)
defaults=(
  root_local_only healbo_local_only minioadmin minioadmin
  local-preview-secret-change-me local-test-key
)
if [[ "${HEALBO_DEMO_SEED_ACCOUNTS:-true}" != "false" ]]; then
  required+=(HEALBO_DEMO_PATIENT_PASSWORD HEALBO_DEMO_ADMIN_PASSWORD)
  defaults+=(Patient@123 Admin@123)
fi

missing=()
for index in "${!required[@]}"; do
  name="${required[$index]}"
  value="${!name-}"
  if [[ -z "$value" || "$value" == "${defaults[$index]}" ]]; then
    missing+=("$name")
  fi
done

if ((${#missing[@]} > 0)); then
  printf 'Non-loopback publication rejected: explicit secret overrides are required for: %s\n' \
    "${missing[*]}" >&2
  printf 'Set HEALBO_DEMO_SEED_ACCOUNTS=false to disable seeded demo accounts.\n' >&2
  exit 2
fi

printf 'Non-loopback configuration validated with explicit secret overrides.\n'
