#!/usr/bin/env bash
set -euo pipefail

MAX_ATTEMPTS="${SMOKE_MAX_ATTEMPTS:-30}"
RETRY_DELAY_SECONDS="${SMOKE_RETRY_DELAY_SECONDS:-2}"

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

  for ((attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)); do
    if response="$(curl --fail --silent --show-error --connect-timeout 2 --max-time 5 "$url")" &&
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

check_endpoint 'API health' 'http://localhost:8080/actuator/health' '"status":"UP"'
check_endpoint 'Web' 'http://localhost:5173/'
check_endpoint 'Proxied API health' 'http://localhost:5173/api/actuator/health' '"status":"UP"'
