import type { ServerResponse } from 'node:http';
import { describe, expect, it } from 'vitest';
import { AppError, createAppError } from '../../../../src/todo/errors.js';
import { sendError, sendJson, sendNoContent } from '../../../../src/todo/http/response.js';

interface FakeResponse {
  statusCode: number;
  headers: Record<string, string>;
  body: Buffer | undefined;
  ended: boolean;
  setHeader(name: string, value: string): void;
  end(chunk?: Buffer | string): void;
}

function fakeResponse(): FakeResponse & ServerResponse {
  const res: FakeResponse = {
    statusCode: 200,
    headers: {},
    body: undefined,
    ended: false,
    setHeader(name: string, value: string) {
      res.headers[name.toLowerCase()] = value;
    },
    end(chunk?: Buffer | string) {
      res.ended = true;
      if (chunk !== undefined) {
        res.body = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk);
      }
    },
  };
  return res as FakeResponse & ServerResponse;
}

describe('http response helpers', () => {
  it('sendJson writes JSON with utf-8 content type and no-store', () => {
    const res = fakeResponse();
    sendJson(res, 201, { id: 'x', title: '牛奶' });
    expect(res.statusCode).toBe(201);
    expect(res.headers['content-type']).toBe('application/json; charset=utf-8');
    expect(res.headers['cache-control']).toBe('no-store');
    expect(Number(res.headers['content-length'])).toBe(res.body?.length);
    expect(JSON.parse(res.body?.toString('utf8') ?? '')).toEqual({ id: 'x', title: '牛奶' });
    expect(res.ended).toBe(true);
  });

  it('sendNoContent writes 204 without body and with no-store', () => {
    const res = fakeResponse();
    sendNoContent(res);
    expect(res.statusCode).toBe(204);
    expect(res.headers['cache-control']).toBe('no-store');
    expect(res.body).toBeUndefined();
    expect(res.ended).toBe(true);
  });

  it('sendError outputs unified ErrorResponse with optional Retry-After and Allow headers', () => {
    const res = fakeResponse();
    sendError(res, new AppError(429, 'RATE_LIMITED', '请求过于频繁', undefined, { retryAfterSeconds: 42 }));
    expect(res.statusCode).toBe(429);
    expect(res.headers['retry-after']).toBe('42');
    expect(res.headers['cache-control']).toBe('no-store');
    expect(JSON.parse(res.body?.toString('utf8') ?? '')).toEqual({
      error: { code: 'RATE_LIMITED', message: '请求过于频繁' },
    });

    const res2 = fakeResponse();
    sendError(
      res2,
      new AppError(405, 'METHOD_NOT_ALLOWED', '不支持该请求方法', undefined, { allow: 'GET, POST' }),
    );
    expect(res2.statusCode).toBe(405);
    expect(res2.headers.allow).toBe('GET, POST');

    const res3 = fakeResponse();
    sendError(res3, createAppError('INVALID_REQUEST', { title: '必填' }));
    expect(res3.statusCode).toBe(400);
    expect(JSON.parse(res3.body?.toString('utf8') ?? '')).toEqual({
      error: { code: 'INVALID_REQUEST', message: '请求参数不合法', fieldErrors: { title: '必填' } },
    });
  });
});
