import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';
import { test } from 'node:test';

const repository = fileURLToPath(new URL('../', import.meta.url));
const compose = 'infra/docker-compose.yml';

function composeConfig(args = [], env = {}) {
  const result = spawnSync('docker', ['compose', '-f', compose, ...args, 'config', '--format', 'json'], {
    cwd: repository,
    env: { ...process.env, ...env },
    encoding: 'utf8'
  });
  assert.equal(result.status, 0, result.stderr);
  return JSON.parse(result.stdout);
}

function validate(env) {
  const cleanEnv = { ...process.env };
  for (const name of [
    'MYSQL_ROOT_PASSWORD', 'MYSQL_PASSWORD', 'MINIO_ROOT_USER', 'MINIO_ROOT_PASSWORD', 'BOOKING_PREVIEW_SECRET',
    'AI_API_KEY'
  ]) delete cleanEnv[name];
  return spawnSync('bash', ['infra/validate-deployment.sh'], {
    cwd: repository,
    env: { ...cleanEnv, ...env },
    encoding: 'utf8'
  });
}

test('default API and web publications are loopback-only and Milvus is internal', () => {
  const config = composeConfig();
  const api = config.services['healbo-api'].ports.find(port => port.target === 8080);
  const web = config.services['healbo-web'].ports.find(port => port.target === 80);
  assert.equal(api.host_ip, '127.0.0.1');
  assert.equal(web.host_ip, '127.0.0.1');
  assert.equal(config.services['healbo-milvus'].ports, undefined);
});

test('non-loopback publication fails without explicit secret overrides', () => {
  const result = validate({ API_BIND_ADDRESS: '0.0.0.0' });
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /explicit secret overrides are required/i);
});

test('non-loopback publication accepts explicit non-default secret overrides', () => {
  const result = validate({
    API_BIND_ADDRESS: '0.0.0.0',
    MYSQL_ROOT_PASSWORD: 'test-root-secret-1',
    MYSQL_PASSWORD: 'test-mysql-secret-1',
    MINIO_ROOT_USER: 'test-minio-user',
    MINIO_ROOT_PASSWORD: 'test-minio-secret-1',
    BOOKING_PREVIEW_SECRET: 'test-preview-secret-1',
    AI_API_KEY: 'test-ai-secret-1'
  });
  assert.equal(result.status, 0, result.stderr);
});

test('backup and restore scripts use configured database credentials', async () => {
  const { readFile } = await import('node:fs/promises');
  const backup = await readFile(join(repository, 'scripts/backup-local.sh'), 'utf8');
  const restore = await readFile(join(repository, 'scripts/restore-local.sh'), 'utf8');
  assert.match(backup, /MYSQL_PWD="\$\{MYSQL_PASSWORD:-healbo_local_only\}"/);
  assert.doesNotMatch(restore, /MYSQL_ROOT_PWD=/);
  assert.match(restore, /export MYSQL_PWD="\$MYSQL_ROOT_PASSWORD"/);
  assert.ok(restore.indexOf('mysql_root --execute="SELECT 1"') < restore.indexOf('DROP DATABASE'));
  assert.match(restore, /export MYSQL_PWD="\$MYSQL_PASSWORD"/);
  assert.match(restore, /mysql_app healbo < "\$BACKUP_DIR\/mysql.sql"/);
  assert.ok(restore.indexOf('mysql_app --execute="SELECT 1"') > 0);
  assert.ok(restore.indexOf('mysql_app --execute="SELECT 1"') < restore.indexOf('DROP DATABASE'));
  assert.doesNotMatch(backup, /mysqldump[^\n]*-phealbo_local_only/);
  assert.doesNotMatch(restore, /mysql[^\n]*-p(?:root_local_only|healbo_local_only)/);
});

test('Milvus host publication is an explicit loopback-only local override', () => {
  const config = composeConfig(['-f', 'infra/docker-compose.milvus-local.yml']);
  assert.deepEqual(config.services['healbo-milvus'].ports.map(port => port.host_ip),
    ['127.0.0.1', '127.0.0.1']);
});
