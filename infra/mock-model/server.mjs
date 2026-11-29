import { createServer } from 'node:http';
import { pathToFileURL } from 'node:url';
import { createChatCompletion, createEmbeddingResponse } from './model.mjs';

const MAX_BODY_BYTES = 1_048_576;
const PHONE_PATTERN = /(?<!\d)1[3-9]\d{9}(?!\d)/;
const ID_PATTERN = /(?<!\d)\d{17}[\dXx](?!\d)/;

function containsSensitiveInput(value) {
  const pending = [value];
  while (pending.length > 0) {
    const current = pending.pop();
    if (typeof current === 'string') {
      if (PHONE_PATTERN.test(current) || ID_PATTERN.test(current)) {
        return true;
      }
    } else if (current && typeof current === 'object') {
      for (const nested of Object.values(current)) {
        pending.push(nested);
      }
    }
  }
  return false;
}

function sendJson(response, status, body) {
  const payload = JSON.stringify(body);
  response.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'content-length': Buffer.byteLength(payload),
    'cache-control': 'no-store',
    'x-content-type-options': 'nosniff'
  });
  response.end(payload);
}

function sendError(response, status, message, type = 'invalid_request_error') {
  sendJson(response, status, { error: { message, type, code: null } });
}

async function readJson(request) {
  const chunks = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) {
      throw new Error('Request body exceeds 1 MiB');
    }
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}

export function createMockModelServer() {
  const stats = {
    chatCompletionCount: 0,
    embeddingCount: 0,
    sensitiveInputDetectionCount: 0
  };
  return createServer(async (request, response) => {
    try {
      const pathname = new URL(request.url, 'http://localhost').pathname;
      if (request.method === 'GET' && pathname === '/__stats') {
        sendJson(response, 200, stats);
        return;
      }
      if (request.method === 'GET' && pathname === '/health') {
        sendJson(response, 200, { status: 'ok', synthetic: true });
        return;
      }
      if (pathname !== '/v1/embeddings' && pathname !== '/v1/chat/completions') {
        sendError(response, 404, 'Route not found', 'not_found');
        return;
      }
      if (request.method !== 'POST') {
        sendError(response, 405, 'Method not allowed', 'method_not_allowed');
        return;
      }
      if (!request.headers['content-type']?.toLowerCase().includes('application/json')) {
        sendError(response, 415, 'Content-Type must be application/json', 'unsupported_media_type');
        return;
      }
      const body = await readJson(request);
      if (containsSensitiveInput(body)) {
        stats.sensitiveInputDetectionCount += 1;
      }
      if (pathname === '/v1/embeddings') {
        const result = createEmbeddingResponse(body);
        stats.embeddingCount += 1;
        sendJson(response, 200, result);
        return;
      }
      if (body.stream === true) {
        sendError(response, 400, 'Streaming is not supported by the local synthetic mock');
        return;
      }
      const completion = createChatCompletion(body);
      stats.chatCompletionCount += 1;
      sendJson(response, 200, completion);
    } catch (error) {
      if (error instanceof SyntaxError) {
        sendError(response, 400, 'Malformed JSON request body');
      } else if (error instanceof TypeError) {
        sendError(response, 400, error.message);
      } else {
        sendError(response, 413, 'Request could not be processed');
      }
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const host = process.env.HOST ?? '127.0.0.1';
  const port = Number(process.env.PORT ?? 3000);
  const server = createMockModelServer();
  server.listen(port, host, () => {
    console.log(`Healbo synthetic mock model listening on http://${host}:${port}`);
  });
}
