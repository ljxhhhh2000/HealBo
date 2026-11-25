#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR/../backend"
RUN_AI_EVALUATION=true ./mvnw verify -Dtest=AiEvaluationIT -Dapi.version=1.44 -Dryuk.disabled=true "$@"
