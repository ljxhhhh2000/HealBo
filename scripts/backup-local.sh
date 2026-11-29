#!/usr/bin/env bash
# Local maintenance-window backup only; this is not an online HA snapshot.
# Application writers are stopped before logical dumps, and every backing
# service is stopped before filesystem volumes are archived. The full stack is
# restarted and health-checked on both success and failure.
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
COMPOSE_FILE="$PROJECT_ROOT/infra/docker-compose.yml"
BACKUP_DIR="$PROJECT_ROOT/backups"
COMPOSE=(docker compose -f "$COMPOSE_FILE")
ARTIFACTS=(mysql.sql mongo.archive milvus-volume.tar.gz etcd-volume.tar.gz minio-volume.tar.gz)
VOLUMES=(healbo_healbo-milvus-data healbo_healbo-etcd-data healbo_healbo-minio-data)
VOLUME_IMAGE="${HEALBO_VOLUME_IMAGE:-alpine}"

docker_path() {
  if command -v cygpath >/dev/null 2>&1; then
    cygpath -m "$1"
  else
    printf '%s\n' "$1"
  fi
}

for command in docker sha256sum tar grep; do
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
for volume in "${VOLUMES[@]}"; do
  docker volume inspect "$volume" >/dev/null
done

mkdir -p "$BACKUP_DIR"
STAGING_DIR="$(mktemp -d "$BACKUP_DIR/.staging.XXXXXX")"
BACKUP_MOUNT="$(docker_path "$STAGING_DIR")"
maintenance_started=false

restart_stack() {
  printf 'Restarting the full Compose stack and waiting for health...\n'
  "${COMPOSE[@]}" up -d --wait --wait-timeout 300
}

on_exit() {
  local exit_code=$?
  trap - EXIT
  if [[ "$maintenance_started" == true ]]; then
    if ! restart_stack; then
      printf 'Failed to restore the full stack to a healthy state.\n' >&2
      if ((exit_code == 0)); then
        exit_code=1
      fi
    fi
  fi
  rm -rf -- "$STAGING_DIR" || true
  exit "$exit_code"
}
trap on_exit EXIT

printf 'Local maintenance backup: application and infrastructure will be temporarily stopped.\n'
printf 'This is not an online HA snapshot.\n'
maintenance_started=true
printf 'Stopping API and Web writers...\n'
"${COMPOSE[@]}" stop healbo-api healbo-web

printf 'Backing up MySQL...\n'
"${COMPOSE[@]}" exec -T -e MYSQL_PWD="${MYSQL_PASSWORD:-healbo_local_only}" healbo-mysql \
  mysqldump -uhealbo --no-tablespaces \
  --single-transaction --quick healbo > "$STAGING_DIR/mysql.sql"
if ! grep -q '^-- Dump completed on' "$STAGING_DIR/mysql.sql"; then
  printf 'MySQL dump did not complete; refusing to publish the backup.\n' >&2
  exit 1
fi

printf 'Backing up MongoDB...\n'
"${COMPOSE[@]}" exec -T healbo-mongo \
  mongodump --uri=mongodb://localhost:27017/healbo --archive > "$STAGING_DIR/mongo.archive"

printf 'Stopping MySQL, MongoDB, Milvus, etcd, and MinIO before volume archiving...\n'
"${COMPOSE[@]}" stop healbo-milvus healbo-etcd healbo-minio healbo-mongo healbo-mysql

printf 'Backing up Milvus volume...\n'
MSYS_NO_PATHCONV=1 docker run --rm \
  -v healbo_healbo-milvus-data:/data \
  -v "$BACKUP_MOUNT:/backup" \
  "$VOLUME_IMAGE" tar czf /backup/milvus-volume.tar.gz -C /data .

printf 'Backing up etcd volume...\n'
MSYS_NO_PATHCONV=1 docker run --rm \
  -v healbo_healbo-etcd-data:/data \
  -v "$BACKUP_MOUNT:/backup" \
  "$VOLUME_IMAGE" tar czf /backup/etcd-volume.tar.gz -C /data .

printf 'Backing up MinIO volume...\n'
MSYS_NO_PATHCONV=1 docker run --rm \
  -v healbo_healbo-minio-data:/data \
  -v "$BACKUP_MOUNT:/backup" \
  "$VOLUME_IMAGE" tar czf /backup/minio-volume.tar.gz -C /data .

for artifact in "${ARTIFACTS[@]}"; do
  if [[ ! -s "$STAGING_DIR/$artifact" ]]; then
    printf 'Backup artifact is empty: %s\n' "$artifact" >&2
    exit 1
  fi
done
for archive in milvus-volume.tar.gz etcd-volume.tar.gz minio-volume.tar.gz; do
  tar -tzf "$STAGING_DIR/$archive" >/dev/null
done

(
  cd "$STAGING_DIR"
  sha256sum "${ARTIFACTS[@]}" > SHA256SUMS
)

restart_stack
maintenance_started=false

for artifact in "${ARTIFACTS[@]}" SHA256SUMS; do
  mv -f -- "$STAGING_DIR/$artifact" "$BACKUP_DIR/$artifact"
done
chmod 600 "$BACKUP_DIR/mysql.sql" "$BACKUP_DIR/mongo.archive" \
  "$BACKUP_DIR/milvus-volume.tar.gz" "$BACKUP_DIR/etcd-volume.tar.gz" \
  "$BACKUP_DIR/minio-volume.tar.gz" "$BACKUP_DIR/SHA256SUMS"

printf 'Backup complete: %s\n' "$BACKUP_DIR"
for artifact in "${ARTIFACTS[@]}" SHA256SUMS; do
  du -h "$BACKUP_DIR/$artifact"
done
