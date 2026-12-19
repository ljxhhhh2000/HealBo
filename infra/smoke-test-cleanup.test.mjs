import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { mkdtemp, rm, writeFile, chmod } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { delimiter, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const repository = fileURLToPath(new URL('../', import.meta.url));

test('restore invokes only the dedicated read-only verifier, never acceptance smoke', async () => {
  const { readFile } = await import('node:fs/promises');
  const restore = await readFile(join(repository, 'scripts/restore-local.sh'), 'utf8');
  assert.match(restore, /bash "\$PROJECT_ROOT\/infra\/verify-restored-local\.sh"/);
  assert.doesNotMatch(restore, /bash "\$PROJECT_ROOT\/infra\/smoke-test\.sh"/);
});

for (const login of [false,true]) test('restore checks with login=' + login, async () => {
  const requests = [];
  const server = createServer(async (request, response) => {
    const url = new URL(request.url, 'http://localhost');
    requests.push({ method: request.method, path: url.pathname });
    const chunks = [];
    for await (const chunk of request) chunks.push(chunk);
    const body = Buffer.concat(chunks).toString('utf8');
    const send = (value) => {
      response.writeHead(200, { 'content-type': 'application/json' });
      response.end(JSON.stringify(value));
    };
    if (url.pathname.endsWith('/actuator/health')) return send({ status: 'UP' });
    if (url.pathname === '/api/auth/csrf') return send({ token: 'csrf-token' });
    if (url.pathname === '/api/auth/login') {
      response.setHeader('set-cookie', `session=${JSON.parse(body).username}; Path=/`);
      return send({ username: JSON.parse(body).username });
    }
    if (url.pathname === '/api/me') return send({ id: 'u1', username: 'patient01', roles: ['PATIENT'] });
    if (url.pathname === '/api/departments') return send([{ id: 3, name: '内科', active: true }]);
    if (url.pathname === '/api/doctors') return send([{ id: 7, departmentId: 3, name: '医生', active: true }]);
    if (url.pathname === '/') return send({ ok: true });
    if (url.pathname === '/api/schedules' || url.pathname.startsWith('/api/schedules/') || url.pathname === '/api/admin/schedules') {
      return send([]);
    }
    if (['/api/admin/accounts', '/api/admin/knowledge', '/api/admin/handoff-tickets', '/api/admin/audit'].includes(url.pathname)) {
      return send([]);
    }
    response.writeHead(404);
    response.end();
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  try {
    const port = server.address().port;
    const result = await new Promise((resolve, reject) => {
      const child = spawn('bash', ['infra/verify-restored-local.sh'], {
        cwd: repository,
        env: {
          ...process.env,
          HEALBO_VERIFY_LOGIN: login ? '1' : '0',
          HEALBO_BOOTSTRAP_ADMIN_EMAIL: 'admin01@example.invalid',
          HEALBO_BOOTSTRAP_ADMIN_PASSWORD: 'Example!1',
          HEALBO_DEMO_PATIENT_USERNAME: 'patient01@example.invalid',
          HEALBO_DEMO_PATIENT_PASSWORD: 'Example!2',
          HEALBO_BASE_URL: `http://127.0.0.1:${port}`,
          HEALBO_API_URL: `http://127.0.0.1:${port}`,
          HEALBO_VERIFY_DATE: '2026-11-26',
          VERIFY_MAX_ATTEMPTS: '1',
          VERIFY_RETRY_DELAY_SECONDS: '0'
        },
        stdio: ['ignore', 'pipe', 'pipe']
      });
      let stdout = '';
      let stderr = '';
      child.stdout.on('data', (chunk) => { stdout += chunk; });
      child.stderr.on('data', (chunk) => { stderr += chunk; });
      child.on('error', reject);
      child.on('close', (status) => resolve({ status, stdout, stderr }));
    });
    assert.equal(result.status, 0, `${result.stdout}\n${result.stderr}`);
    if (!login) {
      assert.ok(requests.length >= 3)
      assert.ok(requests.every(item => item.method === 'GET'))
      return
    }
    const mutations = requests.filter((item) => item.method !== 'GET' && item.path !== '/api/auth/login');
    assert.deepEqual(mutations, []);
    assert.equal(requests.filter((item) => item.path === '/api/auth/login').length, 2);
    assert.ok(requests.some((item) => item.path === '/api/admin/audit'));
    assert.match(result.stdout, /no acceptance mutations performed/);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test('EXIT cleanup finds a synthetic upload by source prefix when its response has no id', async () => {
  const temporary = await mkdtemp(join(tmpdir(), 'healbo-smoke-cleanup-'));
  const archived = [];
  let syntheticSource;
  const server = createServer(async (request, response) => {
    const url = new URL(request.url, 'http://localhost');
    const chunks = [];
    for await (const chunk of request) chunks.push(chunk);
    const body = Buffer.concat(chunks).toString('utf8');
    const send = (status, value, contentType = 'application/json') => {
      const payload = contentType === 'application/json' ? JSON.stringify(value) : value;
      response.writeHead(status, { 'content-type': contentType });
      response.end(payload);
    };

    if (url.pathname === '/actuator/health' || url.pathname === '/api/actuator/health') {
      return send(200, { status: 'UP' });
    }
    if (url.pathname === '/healthz') return send(200, 'OK', 'text/plain');
    if (url.pathname === '/') return send(200, 'ok', 'text/plain');
    if (url.pathname === '/api/auth/csrf') return send(200, { token: 'csrf-token' });
    if (url.pathname === '/api/auth/login') {
      const username = JSON.parse(body).username;
      response.setHeader('set-cookie', `session=${username}; Path=/`);
      return send(200, { username });
    }
    if (url.pathname === '/api/me') {
      return send(200, {
        username: request.headers.cookie?.includes('admin01') ? 'admin01@example.invalid' : 'patient01@example.invalid',
        roles: [request.headers.cookie?.includes('admin01') ? 'ADMIN' : 'PATIENT']
      });
    }
    if (url.pathname === '/api/admin/knowledge' && request.method === 'POST') {
      syntheticSource = body.match(/filename="([^"]+\.md)"/)?.[1];
      assert.ok(syntheticSource);
      // Simulate a successful upload whose response cannot be parsed for an id.
      return send(201, { status: 'DRAFT' });
    }
    if (url.pathname === '/api/admin/knowledge' && request.method === 'GET') {
      return send(200, [
        { id: 99, sourceName: 'unrelated.md', status: 'DRAFT' },
        { id: 42, sourceName: syntheticSource, status: 'DRAFT' }
      ]);
    }
    if (/^\/api\/admin\/knowledge\/\d+\/archive$/.test(url.pathname)) {
      archived.push(Number(url.pathname.split('/')[4]));
      return send(200, { id: archived.at(-1), status: 'ARCHIVED' });
    }
    return send(404, { error: 'Unexpected test route' });
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));

  try {
    const port = server.address().port;
    const realCurl = spawnSync('bash', ['-c', 'type -P curl'], { encoding: 'utf8' });
    assert.equal(realCurl.status, 0, realCurl.stderr);
    const curlShim = join(temporary, 'curl');
    await writeFile(curlShim, `#!/usr/bin/env bash
exec "${realCurl.stdout.trim()}" \\
  --connect-to "localhost:8080:127.0.0.1:${port}" \\
  --connect-to "localhost:9091:127.0.0.1:${port}" \\
  "$@"
`, { mode: 0o755 });
    await chmod(curlShim, 0o755);
    const dockerShim = join(temporary, 'docker');
    await writeFile(dockerShim, `#!/usr/bin/env bash
if [[ "$*" == *"healbo-milvus:9091"* ]]; then
  printf '%s' 'OK'
else
  printf '%s' '{"chatCompletionCount":0,"embeddingCount":0,"sensitiveInputDetectionCount":0}'
fi
`, { mode: 0o755 });
    await chmod(dockerShim, 0o755);

    const result = await new Promise((resolve, reject) => {
      const child = spawn('bash', ['-c', 'export PATH="$1:$PATH"; exec bash infra/smoke-test.sh', 'bash', temporary.replaceAll('\\', '/')], {
        cwd: repository,
        env: {
          ...process.env,
          PATH: `${temporary}${delimiter}${process.env.PATH}`,
          HEALBO_API_URL: `http://127.0.0.1:${port}`,
          HEALBO_BOOTSTRAP_ADMIN_EMAIL: 'admin01@example.invalid',
          HEALBO_BOOTSTRAP_ADMIN_PASSWORD: 'Example!1',
          HEALBO_DEMO_PATIENT_USERNAME: 'patient01@example.invalid',
          HEALBO_DEMO_PATIENT_PASSWORD: 'Example!2',
          HEALBO_BASE_URL: `http://127.0.0.1:${port}`,
          SMOKE_MAX_ATTEMPTS: '1',
          SMOKE_RETRY_DELAY_SECONDS: '0'
        },
        stdio: ['ignore', 'pipe', 'pipe']
      });
      let stdout = '';
      let stderr = '';
      child.stdout.on('data', (chunk) => { stdout += chunk; });
      child.stderr.on('data', (chunk) => { stderr += chunk; });
      child.on('error', reject);
      child.on('close', (status) => resolve({ status, stdout, stderr }));
    });

    assert.equal(result.status, 1, `${result.stdout}\n${result.stderr}`);
    assert.match(result.stderr, /Could not read JSON number field id/);
    assert.match(syntheticSource, /^healbo-smoke-\d+-\d+\.md$/);
    assert.deepEqual(archived, [42]);
  } finally {
    await new Promise((resolve) => server.close(resolve));
    await rm(temporary, { recursive: true, force: true });
  }
});
