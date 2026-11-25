#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
COMPOSE_FILE="$PROJECT_ROOT/infra/docker-compose.yml"
BACKUP_DIR="$PROJECT_ROOT/backups"
COMPOSE=(docker compose -f "$COMPOSE_FILE")
ARTIFACTS=(mysql.sql mongo.archive milvus-volume.tar.gz etcd-volume.tar.gz minio-volume.tar.gz)
VOLUMES=(healbo_healbo-milvus-data healbo_healbo-etcd-data healbo_healbo-minio-data)
VOLUME_IMAGE="${HEALBO_VOLUME_IMAGE:-alpine}"

on_error() {
  local exit_code=$?
  printf 'Restore failed with exit code %d. The stack or data may be partially restored.\n' \
    "$exit_code" >&2
  exit "$exit_code"
}
trap on_error ERR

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
for archive in milvus-volume.tar.gz etcd-volume.tar.gz minio-volume.tar.gz; do
  tar -tzf "$BACKUP_DIR/$archive" >/dev/null
done
if [[ -f "$BACKUP_DIR/SHA256SUMS" ]]; then
  (
    cd "$BACKUP_DIR"
    sha256sum -c SHA256SUMS
  )
else
  printf 'Warning: SHA256SUMS is absent; archive integrity checksums cannot be verified.\n' >&2
fi
for volume in "${VOLUMES[@]}"; do
  docker volume inspect "$volume" >/dev/null
done
if [[ ! -f "$PROJECT_ROOT/infra/smoke-test.sh" ]]; then
  printf 'Smoke test not found: %s\n' "$PROJECT_ROOT/infra/smoke-test.sh" >&2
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

printf 'Stopping application containers...\n'
"${COMPOSE[@]}" stop healbo-api healbo-web

printf 'Starting MySQL and MongoDB...\n'
"${COMPOSE[@]}" up -d --wait --wait-timeout 180 healbo-mysql healbo-mongo

printf 'Restoring MySQL...\n'
"${COMPOSE[@]}" exec -T healbo-mysql \
  mysql -uhealbo -phealbo_local_only healbo < "$BACKUP_DIR/mysql.sql"

printf 'Restoring MongoDB...\n'
"${COMPOSE[@]}" exec -T healbo-mongo \
  mongorestore --uri=mongodb://localhost:27017/healbo --drop --archive \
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

printf 'Running foundation smoke test...\n'
bash "$PROJECT_ROOT/infra/smoke-test.sh"

printf 'Restore complete.\n'
