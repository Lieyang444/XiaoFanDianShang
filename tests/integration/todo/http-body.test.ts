import { EventEmitter } from 'node:events';
import http from 'node:http';
import type { AddressInfo } from 'node:net';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { JsonParseError, parseJsonObject } from '../../../src/todo/json.js';
import {
  MAX_BODY_BYTES,
  isSupportedContentEncoding,
  isSupportedContentType,
  readRequestBody,
  requestHasBody,
  validateBodyHeaders,
} from '../../../src/todo/http/body.js';
import { sendRawAndClose } from '../../../src/todo/http/response.js';

describe('http body: header validation', () => {
  const validTypes = [
    'application/json',
    'application/json; charset=utf-8',
    'Application/JSON; Charset=UTF-8',
    'application/json;charset="utf-8"',
    ' application/json ; charset = UTF-8 ',
  ];
  for (const header of validTypes) {
    it(`accepts content-type ${JSON.stringify(header)}`, () => {
      expect(isSupportedContentType(header)).toBe(true);
    });
  }

  const invalidTypes = [
    undefined,
    '',
    'text/plain',
    'application/x-www-form-urlencoded',
    'application/problem+json',
    'application/json; charset=iso-8859-1',
    'application/json; profile=x',
    'application/json; charset=utf-8; charset=utf-8',
    'application/json; charset="utf-8',
    'application/json; charset=utf-8; profile=x',
    'application/json;',
    'application/json; charset',
    'application/json; charset=',
    'application/json; charset="utf-8"x',
  ];
  for (const header of invalidTypes) {
    it(`rejects content-type ${JSON.stringify(header)}`, () => {
      expect(isSupportedContentType(header)).toBe(false);
    });
  }

  it('accepts missing or identity content-encoding only', () => {
    expect(isSupportedContentEncoding(undefined)).toBe(true);
    expect(isSupportedContentEncoding('identity')).toBe(true);
    expect(isSupportedContentEncoding(' Identity ')).toBe(true);
    expect(isSupportedContentEncoding('gzip')).toBe(false);
    expect(isSupportedContentEncoding('br')).toBe(false);
    expect(isSupportedContentEncoding('identity, gzip')).toBe(false);
    expect(isSupportedContentEncoding('')).toBe(false);
  });

  it('validates both headers together', () => {
    expect(validateBodyHeaders({ 'content-type': 'application/json' })).toBe(true);
    expect(
      validateBodyHeaders({ 'content-type': 'application/json', 'content-encoding': 'identity' }),
    ).toBe(true);
    expect(validateBodyHeaders({ 'content-type': 'application/json', 'content-encoding': 'gzip' })).toBe(
      false,
    );
    expect(validateBodyHeaders({ 'content-type': 'text/plain' })).toBe(false);
    expect(validateBodyHeaders({})).toBe(false);
  });

  it('detects whether a request carries a body', () => {
    const fake = (headers: Record<string, string>) =>
      ({ headers }) as unknown as http.IncomingMessage;
    expect(requestHasBody(fake({}))).toBe(false);
    expect(requestHasBody(fake({ 'content-length': '0' }))).toBe(false);
    expect(requestHasBody(fake({ 'content-length': '10' }))).toBe(true);
    expect(requestHasBody(fake({ 'transfer-encoding': 'chunked' }))).toBe(true);
  });
});

class FakeRequest extends EventEmitter {
  paused = 0;
  constructor() {
    super();
  }
  pause(): this {
    this.paused += 1;
    return this;
  }
}

function asRequest(fake: FakeRequest): http.IncomingMessage {
  return fake as unknown as http.IncomingMessage;
}

describe('http body: streaming limits (direct stream)', () => {
  it('accepts exactly 16384 bytes', async () => {
    const req = new FakeRequest();
    const promise = readRequestBody(asRequest(req), MAX_BODY_BYTES);
    req.emit('data', Buffer.alloc(8192, 0x20));
    req.emit('data', Buffer.alloc(8192, 0x20));
    req.emit('end');
    const result = await promise;
    expect(result.kind).toBe('complete');
    if (result.kind === 'complete') {
      expect(result.buffer.length).toBe(16384);
    }
  });

  it('stops reading immediately once bytes exceed 16384', async () => {
    const req = new FakeRequest();
    const promise = readRequestBody(asRequest(req), MAX_BODY_BYTES);
    let emitted = 0;
    for (let i = 0; i < 1024; i += 1) {
      emitted += 1;
      req.emit('data', Buffer.alloc(1024, 0x20));
      if (req.paused > 0) break;
    }
    const result = await promise;
    expect(result.kind).toBe('too_large');
    expect(req.paused).toBeGreaterThan(0);
    expect(emitted).toBe(17);
    expect(emitted * 1024).toBeLessThan(1024 * 1024);
  });

  it('does not trust Content-Length and counts actual bytes', async () => {
    const req = new FakeRequest();
    (req as unknown as { headers: Record<string, string> }).headers = { 'content-length': '10' };
    const promise = readRequestBody(asRequest(req), MAX_BODY_BYTES);
    req.emit('data', Buffer.alloc(16385, 0x20));
    const result = await promise;
    expect(result.kind).toBe('too_large');
  });

  it('resolves aborted when stream errors before end', async () => {
    const req = new FakeRequest();
    const promise = readRequestBody(asRequest(req), MAX_BODY_BYTES);
    req.emit('error', new Error('socket hang up'));
    const result = await promise;
    expect(result.kind).toBe('aborted');
  });
});

let server: http.Server;
let port = 0;

beforeAll(async () => {
  server = http.createServer(async (req, res) => {
    try {
      const method = req.method ?? 'GET';
      if (method === 'GET' || method === 'DELETE') {
        res.writeHead(method === 'DELETE' ? 204 : 200, {
          'cache-control': 'no-store',
          ...(method === 'GET' ? { 'content-type': 'application/json' } : {}),
          ...(requestHasBody(req) ? { connection: 'close' } : {}),
        });
        res.end(method === 'GET' ? '{"ignored":true}' : undefined);
        if (requestHasBody(req)) {
          res.on('finish', () => {
            req.socket.destroySoon();
          });
        }
        return;
      }
      if (!validateBodyHeaders(req.headers)) {
        res.writeHead(415, {
          'content-type': 'application/json',
          'cache-control': 'no-store',
          connection: 'close',
        });
        res.end('{"error":{"code":"UNSUPPORTED_MEDIA_TYPE","message":"不支持的媒体类型"}}');
        res.on('finish', () => req.socket.destroySoon());
        return;
      }
      const result = await readRequestBody(req, MAX_BODY_BYTES);
      if (result.kind === 'too_large') {
        sendRawAndClose(
          req,
          res,
          413,
          Buffer.from('{"error":{"code":"PAYLOAD_TOO_LARGE","message":"请求体超过大小上限"}}'),
        );
        return;
      }
      if (result.kind === 'aborted') {
        res.destroy();
        return;
      }
      try {
        const text = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(result.buffer);
        const parsed = parseJsonObject(text);
        res.writeHead(200, { 'content-type': 'application/json', 'cache-control': 'no-store' });
        res.end(JSON.stringify({ ok: true, size: result.buffer.length, keys: Object.keys(parsed) }));
      } catch (error) {
        if (error instanceof JsonParseError || error instanceof TypeError) {
          res.writeHead(400, { 'content-type': 'application/json', 'cache-control': 'no-store' });
          res.end(
            JSON.stringify({
              error: {
                code: 'INVALID_REQUEST',
                message: '请求参数不合法',
                fieldErrors: { _request: '请求体必须是合法且无重复键的 JSON 对象' },
              },
            }),
          );
          return;
        }
        throw error;
      }
    } catch {
      if (!res.headersSent) res.writeHead(500);
      res.end();
    }
  });
  await new Promise<void>((resolve) => {
    server.listen(0, '127.0.0.1', () => resolve());
  });
  port = (server.address() as AddressInfo).port;
});

afterAll(async () => {
  await new Promise<void>((resolve) => {
    server.close(() => resolve());
    server.closeIdleConnections?.();
    server.closeAllConnections?.();
  });
});

interface RawResponse {
  status: number;
  headers: http.IncomingHttpHeaders;
  body: string;
  complete: boolean;
}

function send(options: {
  method: string;
  headers?: Record<string, string>;
  chunks?: Buffer[];
  contentLength?: number;
  chunked?: boolean;
}): Promise<RawResponse> {
  return new Promise((resolve, reject) => {
    const headers: Record<string, string> = { ...(options.headers ?? {}) };
    let payload = Buffer.concat(options.chunks ?? []);
    if (!options.chunked) {
      headers['content-length'] = String(options.contentLength ?? payload.length);
    } else {
      headers['transfer-encoding'] = 'chunked';
    }
    const req = http.request(
      { host: '127.0.0.1', port, method: options.method, path: '/', headers, agent: false },
      (res) => {
        const chunks: Buffer[] = [];
        res.on('data', (chunk: Buffer) => chunks.push(chunk));
        res.on('end', () => {
          resolve({
            status: res.statusCode ?? 0,
            headers: res.headers,
            body: Buffer.concat(chunks).toString('utf8'),
            complete: true,
          });
        });
        res.on('error', () => {
          resolve({
            status: res.statusCode ?? 0,
            headers: res.headers,
            body: Buffer.concat(chunks).toString('utf8'),
            complete: false,
          });
        });
      },
    );
    req.on('error', (error) => {
      if (req.destroyed && payload.length === 0) reject(error);
      else if (!(error as NodeJS.ErrnoException).code?.includes('ECONNRESET')) reject(error);
    });
    if (options.chunks === undefined) {
      req.end();
      return;
    }
    let index = 0;
    const pump = () => {
      if (index >= options.chunks!.length) {
        req.end();
        return;
      }
      const chunk = options.chunks![index]!;
      index += 1;
      if (payload.length > 0) {
        payload = Buffer.alloc(0);
      }
      try {
        req.write(chunk, () => pump());
      } catch {
        // 服务端已关闭连接，忽略后续写入。
      }
    };
    pump();
  });
}

function jsonBodyWithSpaces(title: string, targetBytes: number): Buffer {
  const base = JSON.stringify({ title });
  const baseBytes = Buffer.byteLength(base, 'utf8');
  if (targetBytes < baseBytes) throw new Error('target too small');
  return Buffer.from(base + ' '.repeat(targetBytes - baseBytes), 'utf8');
}

describe('http body: HTTP integration (E6, E7, E8)', () => {
  it('E7 rejects unsupported Content-Type and Content-Encoding with 415', async () => {
    const cases: Array<Record<string, string>> = [
      { 'content-type': 'text/plain' },
      { 'content-type': 'application/x-www-form-urlencoded' },
      { 'content-type': 'application/problem+json' },
      { 'content-type': 'application/json; charset=iso-8859-1' },
      { 'content-type': 'application/json; profile=x' },
      { 'content-type': 'application/json', 'content-encoding': 'gzip' },
    ];
    for (const headers of cases) {
      const res = await send({ method: 'POST', headers, chunks: [Buffer.from('{"title":"x"}')] });
      expect(res.status).toBe(415);
      expect(JSON.parse(res.body).error.code).toBe('UNSUPPORTED_MEDIA_TYPE');
    }
    const missing = await send({ method: 'POST', headers: {}, chunks: [Buffer.from('{}')] });
    expect(missing.status).toBe(415);
  });

  it('E7 accepts supported Content-Type variants', async () => {
    for (const contentType of [
      'application/json',
      'application/json; charset=utf-8',
      'Application/JSON; Charset=UTF-8',
      'application/json; charset="utf-8"',
    ]) {
      const res = await send({
        method: 'POST',
        headers: { 'content-type': contentType },
        chunks: [Buffer.from('{"title":"ok"}')],
      });
      expect(res.status).toBe(200);
    }
  });

  it('S14 accepts exactly 16384 bytes of valid JSON', async () => {
    const body = jsonBodyWithSpaces('边界可接受', 16384);
    const res = await send({ method: 'POST', headers: { 'content-type': 'application/json' }, chunks: [body] });
    expect(res.status).toBe(200);
    expect(JSON.parse(res.body)).toEqual({ ok: true, size: 16384, keys: ['title'] });
  });

  it('E8 rejects 16385 ASCII bytes and 16385 multibyte bytes with 413', async () => {
    const ascii = jsonBodyWithSpaces('x', 16385);
    const res = await send({ method: 'POST', headers: { 'content-type': 'application/json' }, chunks: [ascii] });
    expect(res.status).toBe(413);
    expect(JSON.parse(res.body).error.code).toBe('PAYLOAD_TOO_LARGE');

    const chinese = jsonBodyWithSpaces('中文😀标题', 16385);
    expect(chinese.length).toBe(16385);
    const res2 = await send({ method: 'POST', headers: { 'content-type': 'application/json' }, chunks: [chinese] });
    expect(res2.status).toBe(413);
  });

  it('E8 rejects chunked 16385 bytes and missing Content-Length', async () => {
    const body = jsonBodyWithSpaces('chunked', 16385);
    const chunks: Buffer[] = [];
    for (let i = 0; i < body.length; i += 1000) {
      chunks.push(body.subarray(i, Math.min(i + 1000, body.length)));
    }
    const res = await send({ method: 'POST', headers: { 'content-type': 'application/json' }, chunks, chunked: true });
    expect(res.status).toBe(413);
  });

  it('E8 rejects a 1MB chunked stream with 413 without buffering it fully', async () => {
    const headers = { 'content-type': 'application/json' };
    const bodySize = 1024 * 1024;
    const result = await new Promise<{ status: number; body: string }>((resolve, reject) => {
      let settled = false;
      const timer: { handle?: ReturnType<typeof setInterval> } = {};
      let responseReceived = false;
      const settle = (action: () => void) => {
        if (settled) return;
        settled = true;
        if (timer.handle !== undefined) clearInterval(timer.handle);
        action();
      };
      const req = http.request(
        {
          host: '127.0.0.1',
          port,
          method: 'POST',
          path: '/',
          headers: { ...headers, 'transfer-encoding': 'chunked' },
          agent: false,
        },
        (res) => {
          responseReceived = true;
          const chunks: Buffer[] = [];
          let done = false;
          const finish = () => {
            if (done) return;
            done = true;
            settle(() => {
              if (!req.destroyed) req.destroy();
              resolve({
                status: res.statusCode ?? 0,
                body: Buffer.concat(chunks).toString('utf8'),
              });
            });
          };
          res.on('data', (chunk: Buffer) => chunks.push(chunk));
          res.on('end', finish);
          res.on('close', finish);
        },
      );
      req.on('error', () => {
        // 服务端 413 后会主动关闭连接，客户端写入可能中断。
      });
      req.setTimeout(10000, () => {
        req.destroy();
        settle(() => reject(new Error('client timeout')));
      });
      const chunk = Buffer.alloc(16384, 0x20);
      let sent = 0;
      timer.handle = setInterval(() => {
        if (settled) return;
        if (sent >= bodySize) {
          if (timer.handle !== undefined) clearInterval(timer.handle);
          if (!req.destroyed) req.end();
          return;
        }
        sent += chunk.length;
        if (!req.destroyed) {
          try {
            req.write(chunk);
          } catch {
            // 连接已关闭。
          }
        }
      }, 1);
      req.on('close', () => {
        if (timer.handle !== undefined) clearInterval(timer.handle);
        if (responseReceived) return;
        setTimeout(() => {
          settle(() => reject(new Error('connection closed before response')));
        }, 50);
      });
    });
    expect(result.status).toBe(413);
    expect(JSON.parse(result.body).error.code).toBe('PAYLOAD_TOO_LARGE');
  });

  it('E6 fails JSON decode/parse with 400 INVALID_REQUEST and _request', async () => {
    const invalidBodies: Buffer[] = [
      Buffer.from(''),
      Buffer.from('[]'),
      Buffer.from('"text"'),
      Buffer.from('null'),
      Buffer.from('123'),
      Buffer.from('{"title":"a","title":"b"}'),
      Buffer.from('{"title":"x"} {}'),
      Buffer.from([0xef, 0xbb, 0xbf, ...Buffer.from('{"title":"x"}')]),
      Buffer.from([0x7b, 0x22, 0x74, 0x69, 0x74, 0x6c, 0x65, 0x22, 0x3a, 0x22, 0xff, 0x22, 0x7d]),
      Buffer.from(`{"title":${'['.repeat(32)}0${']'.repeat(32)}}`),
    ];
    for (const body of invalidBodies) {
      const res = await send({
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        chunks: [body],
      });
      expect(res.status, body.toString('hex')).toBe(400);
      const parsed = JSON.parse(res.body);
      expect(parsed.error.code).toBe('INVALID_REQUEST');
      expect(parsed.error.fieldErrors._request).toBeTruthy();
    }
  });

  it('ignores GET and DELETE request bodies regardless of Content-Type', async () => {
    const getRes = await send({
      method: 'GET',
      headers: { 'content-type': 'text/plain' },
      chunks: [Buffer.from('not json')],
    });
    expect(getRes.status).toBe(200);
    expect(JSON.parse(getRes.body)).toEqual({ ignored: true });

    const deleteRes = await send({
      method: 'DELETE',
      headers: {},
      chunks: [Buffer.from('ignored body')],
    });
    expect(deleteRes.status).toBe(204);
  });
});
