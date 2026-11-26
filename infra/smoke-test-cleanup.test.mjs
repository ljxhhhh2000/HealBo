import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { mkdtemp, rm, writeFile, chmod } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { delimiter, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const repository = fileURLToPath(new URL('../', import.meta.url));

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
        username: request.headers.cookie?.includes('admin01') ? 'admin01' : 'patient01',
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
printf '%s' '{"chatCompletionCount":0,"embeddingCount":0,"sensitiveInputDetectionCount":0}'
`, { mode: 0o755 });
    await chmod(dockerShim, 0o755);

    const result = await new Promise((resolve, reject) => {
      const child = spawn('bash', ['infra/smoke-test.sh'], {
        cwd: repository,
        env: {
          ...process.env,
          PATH: `${temporary}${delimiter}${process.env.PATH}`,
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
