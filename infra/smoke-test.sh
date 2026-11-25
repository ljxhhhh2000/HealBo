#!/usr/bin/env bash
set -euo pipefail

curl --fail http://localhost:8080/actuator/health
curl --fail http://localhost:5173/
curl --fail http://localhost:5173/api/actuator/health
