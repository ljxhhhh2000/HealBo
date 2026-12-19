#!/usr/bin/env bash
# Destructive local restore. Requires a complete checksummed maintenance backup
# and exact RESTORE confirmation. This is not an online HA restore.
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
COMPOSE_FILE="$PROJECT_ROOT/infra/docker-compose.yml"
BACKUP_DIR="$PROJECT_ROOT/backups"
COMPOSE=(docker compose -f "$COMPOSE_FILE")
ARTIFACTS=(mysql.sql mongo.archive milvus-volume.tar.gz etcd-volume.tar.gz minio-volume.tar.gz)
VOLUMES=(healbo_healbo-milvus-data healbo_healbo-etcd-data healbo_healbo-minio-data)
VOLUME_IMAGE="${HEALBO_VOLUME_IMAGE:-alpine}"
restore_started=false

restart_stack() {
  printf 'Restarting the full Compose stack and waiting for health...\n'
  "${COMPOSE[@]}" up -d --wait --wait-timeout 300
}

on_exit() {
  local exit_code=$?
  trap - EXIT
  if [[ "$restore_started" == true ]]; then
    printf 'Attempting to restart the full stack after restore failure...\n' >&2
    if ! restart_stack; then
      printf 'Failed to restore the full stack to a healthy state.\n' >&2
      if ((exit_code == 0)); then
        exit_code=1
      fi
    fi
  fi
  exit "$exit_code"
}
trap on_exit EXIT

docker_path() {
  if command -v cygpath >/dev/null 2>&1; then
    cygpath -m "$1"
  else
    printf '%s\n' "$1"
  fi
}

for command in docker sha256sum tar; do
  if ! command -v "$command" >/dev/null 2>&1; then
    printf 'Required command not found: %s\n' "$command" >&2
    exit 1
  fi
done
"${COMPOSE[@]}" version >/dev/null
if ! docker image inspect "$VOLUME_IMAGE" >/dev/null 2>&1; then
  if [[ "$VOLUME_IMAGE" != 'alpine' ]]; then
    printf 'Volume tool image not found: %s\n' "$VOLUME_IMAGE" >&2
    exit 1
  fi
  VOLUME_IMAGE='docker.m.daocloud.io/library/alpine:latest'
  if ! docker image inspect "$VOLUME_IMAGE" >/dev/null 2>&1; then
    docker pull "$VOLUME_IMAGE" >&2
  fi
fi
for artifact in "${ARTIFACTS[@]}"; do
  if [[ ! -s "$BACKUP_DIR/$artifact" ]]; then
    printf 'Missing or empty backup artifact: %s\n' "$BACKUP_DIR/$artifact" >&2
    exit 1
  fi
done
if [[ ! -s "$BACKUP_DIR/SHA256SUMS" ]]; then
  printf 'Missing or empty checksum manifest: %s\n' "$BACKUP_DIR/SHA256SUMS" >&2
  exit 1
fi

# Accept exactly one well-formed SHA256SUMS entry for each expected artifact.
# No extra paths, duplicate entries, or malformed lines are allowed.
declare -A CHECKSUMS=()
checksum_count=0
checksum_pattern='^([0-9a-f]{64})  (.+)$'
while IFS= read -r line || [[ -n "$line" ]]; do
  if [[ ! "$line" =~ $checksum_pattern ]]; then
    printf 'Malformed SHA256SUMS entry: %s\n' "$line" >&2
    exit 1
  fi
  checksum="${BASH_REMATCH[1]}"
  artifact="${BASH_REMATCH[2]}"
  case "$artifact" in
    mysql.sql|mongo.archive|milvus-volume.tar.gz|etcd-volume.tar.gz|minio-volume.tar.gz) ;;
    *)
      printf 'Unexpected SHA256SUMS artifact: %s\n' "$artifact" >&2
      exit 1
      ;;
  esac
  if [[ -n "${CHECKSUMS[$artifact]+present}" ]]; then
    printf 'Duplicate SHA256SUMS artifact: %s\n' "$artifact" >&2
    exit 1
  fi
  CHECKSUMS["$artifact"]="$checksum"
  ((checksum_count += 1))
done < "$BACKUP_DIR/SHA256SUMS"
if ((checksum_count != ${#ARTIFACTS[@]})); then
  printf 'SHA256SUMS must contain exactly %d artifacts; found %d.\n' \
    "${#ARTIFACTS[@]}" "$checksum_count" >&2
  exit 1
fi
for artifact in "${ARTIFACTS[@]}"; do
  if [[ -z "${CHECKSUMS[$artifact]+present}" ]]; then
    printf 'SHA256SUMS is missing artifact: %s\n' "$artifact" >&2
    exit 1
  fi
done
(
  cd "$BACKUP_DIR"
  sha256sum --check --strict SHA256SUMS
)
for archive in milvus-volume.tar.gz etcd-volume.tar.gz minio-volume.tar.gz; do
  tar -tzf "$BACKUP_DIR/$archive" >/dev/null
done
if [[ ! -f "$PROJECT_ROOT/infra/verify-restored-local.sh" ]]; then
  printf 'Read-only restore verifier not found: %s\n' \
    "$PROJECT_ROOT/infra/verify-restored-local.sh" >&2
  exit 1
fi

printf 'WARNING: this overwrites local MySQL, MongoDB, Milvus, etcd, and MinIO data.\n' >&2
printf 'Backup directory: %s\n' "$BACKUP_DIR" >&2
printf 'Type RESTORE to continue: ' >&2
if ! IFS= read -r confirmation; then
  printf '\nRestore cancelled: confirmation was not provided.\n' >&2
  exit 1
fi
if [[ "$confirmation" != 'RESTORE' ]]; then
  printf 'Restore cancelled: expected exactly RESTORE.\n' >&2
  exit 1
fi

restore_started=true
printf 'Stopping application containers...\n'
"${COMPOSE[@]}" stop healbo-api healbo-web

printf 'Creating missing Compose containers and volumes...\n'
"${COMPOSE[@]}" create
for volume in "${VOLUMES[@]}"; do
  docker volume inspect "$volume" >/dev/null
done

printf 'Starting MySQL and MongoDB...\n'
"${COMPOSE[@]}" up -d --wait --wait-timeout 180 healbo-mysql healbo-mongo

printf 'Recreating MySQL healbo database and grants...\n'
# Use the database container's configured password, not a host-side CLI argument.
mysql_root() {
  "${COMPOSE[@]}" exec -T healbo-mysql sh -ec '
    export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"
    exec mysql -uroot "$@"
  ' sh "$@"
}
mysql_root --execute="SELECT 1" >/dev/null
mysql_app() {
  "${COMPOSE[@]}" exec -T healbo-mysql sh -ec '
    export MYSQL_PWD="$MYSQL_PASSWORD"
    exec mysql -uhealbo "$@"
  ' sh "$@"
}
mysql_app --execute="SELECT 1" >/dev/null
mysql_root --execute="DROP DATABASE IF EXISTS healbo; CREATE DATABASE healbo CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"

printf 'Restoring MySQL...\n'
mysql_app healbo < "$BACKUP_DIR/mysql.sql"

printf 'Dropping MongoDB healbo database...\n'
"${COMPOSE[@]}" exec -T healbo-mongo \
  mongosh --quiet --eval 'db.getSiblingDB("healbo").dropDatabase()'

printf 'Restoring MongoDB...\n'
"${COMPOSE[@]}" exec -T healbo-mongo \
  mongorestore --uri=mongodb://localhost:27017/healbo --archive \
  < "$BACKUP_DIR/mongo.archive"

printf 'Stopping Milvus, etcd, and MinIO...\n'
"${COMPOSE[@]}" stop healbo-milvus healbo-etcd healbo-minio

BACKUP_MOUNT="$(docker_path "$BACKUP_DIR")"
restore_volume() {
  local volume="$1"
  local archive="$2"
  printf 'Restoring %s volume...\n' "$volume"
  MSYS_NO_PATHCONV=1 docker run --rm \
    -v "$volume:/data" \
    -v "$BACKUP_MOUNT:/backup:ro" \
    "$VOLUME_IMAGE" sh -c 'find /data -mindepth 1 -maxdepth 1 -exec rm -rf {} \; && tar xzf "/backup/$1" -C /data' \
    sh "$archive"
}

restore_volume healbo_healbo-milvus-data milvus-volume.tar.gz
restore_volume healbo_healbo-etcd-data etcd-volume.tar.gz
restore_volume healbo_healbo-minio-data minio-volume.tar.gz

printf 'Starting the full Compose stack...\n'
"${COMPOSE[@]}" up -d --build --wait --wait-timeout 300
restore_started=false

printf 'Running post-restore verification...\n'
bash "$PROJECT_ROOT/infra/verify-restored-local.sh"

printf 'Restore complete.\n'
