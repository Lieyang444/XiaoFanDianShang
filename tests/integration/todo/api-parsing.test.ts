import { describe, expect, it } from 'vitest';
import {
  startTodoHarness,
  type HarnessOptions,
  type HttpResponse,
  type TodoHarness,
} from '../../fixtures/todo/app-harness.js';

async function withHarness(
  fn: (h: TodoHarness) => Promise<void>,
  options: HarnessOptions = {},
): Promise<void> {
  const harness = await startTodoHarness(options);
  try {
    await fn(harness);
  } finally {
    await harness.close();
  }
}

function expectErrorShape(res: HttpResponse, status: number, code: string): Record<string, unknown> {
  expect(res.status).toBe(status);
  expect(res.headers['content-type']).toBe('application/json; charset=utf-8');
  expect(res.headers['cache-control']).toBe('no-store');
  const parsed = res.body as { error: Record<string, unknown> };
  expect(Object.keys(parsed)).toEqual(['error']);
  expect(parsed.error.code).toBe(code);
  expect(typeof parsed.error.message).toBe('string');
  expect((parsed.error.message as string).length).toBeGreaterThan(0);
  return parsed.error;
}

async function createTodo(
  h: TodoHarness,
  owner: string,
  body: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const res = await h.request({ method: 'POST', path: '/api/todos', owner, body });
  expect(res.status, JSON.stringify(body)).toBe(201);
  return res.body as Record<string, unknown>;
}

async function listTotal(h: TodoHarness, owner = 'ownerA'): Promise<number> {
  const res = await h.request({ method: 'GET', path: '/api/todos', owner });
  expect(res.status).toBe(200);
  return (res.body as { total: number }).total;
}

async function getTodo(h: TodoHarness, owner: string, id: string): Promise<HttpResponse> {
  return h.request({ method: 'GET', path: `/api/todos/${id}`, owner });
}

const ONE_MEGABYTE = 1024 * 1024;

describe('E13 error precedence combinations', () => {
  it('E13: unauthenticated request with bad media type and 1MB body returns 401 before 415/413', async () => {
    await withHarness(async (h) => {
      const streamed = await h.requestStreaming({
        method: 'POST',
        path: '/api/todos',
        owner: null,
        headers: { 'Content-Type': 'text/plain' },
        totalBytes: ONE_MEGABYTE,
      });
      expectErrorShape(streamed, 401, 'UNAUTHENTICATED');

      const invalidQuery = await h.request({
        method: 'GET',
        path: '/api/todos?page=0',
        owner: 'invalid',
      });
      expectErrorShape(invalidQuery, 401, 'UNAUTHENTICATED');
      expect(await listTotal(h)).toBe(0);
    });
  });

  it('E13: cross-owner PATCH with bad media type, 1MB body and invalid JSON returns 404 TODO_NOT_FOUND first', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'SecretA', description: 'keep' });
      const snapshot = await getTodo(h, 'ownerA', String(a.id));
      const baseline = await getTodo(h, 'ownerB', String(a.id));
      expectErrorShape(baseline, 404, 'TODO_NOT_FOUND');

      const streamed = await h.requestStreaming({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerB',
        headers: { 'Content-Type': 'text/plain' },
        totalBytes: ONE_MEGABYTE,
      });
      expect(streamed.status).toBe(404);
      expect(streamed.body).toEqual(baseline.body);
      expectErrorShape(streamed, 404, 'TODO_NOT_FOUND');

      const longQuery = `x=${'a'.repeat(4095)}`;
      const withLongQuery = await h.requestStreaming({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}?${longQuery}`,
        owner: 'ownerB',
        headers: { 'Content-Type': 'text/plain' },
        totalBytes: 20000,
      });
      expect(withLongQuery.status).toBe(404);
      expect(withLongQuery.body).toEqual(baseline.body);

      const after = await getTodo(h, 'ownerA', String(a.id));
      expect(after.status).toBe(200);
      expect(after.body).toEqual(snapshot.body);
      expect(await listTotal(h, 'ownerA')).toBe(1);
      expect(await listTotal(h, 'ownerB')).toBe(0);
    });
  });

  it('E13: own PATCH applies 414 > 415 > 413 > 400 and reports _request before title', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'Own' });
      const id = String(a.id);
      const snapshot = await getTodo(h, 'ownerA', id);

      const longQuery = `x=${'a'.repeat(4095)}`;
      const uriTooLong = await h.requestStreaming({
        method: 'PATCH',
        path: `/api/todos/${id}?${longQuery}`,
        owner: 'ownerA',
        headers: { 'Content-Type': 'text/plain' },
        totalBytes: ONE_MEGABYTE,
      });
      const uriError = expectErrorShape(uriTooLong, 414, 'URI_TOO_LONG');
      expect(Object.keys(uriError).sort()).toEqual(['code', 'message']);
      expect((uriError as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();

      const postLongQuery = await h.requestStreaming({
        method: 'POST',
        path: `/api/todos?${longQuery}`,
        owner: 'ownerA',
        headers: { 'Content-Type': 'text/plain' },
        totalBytes: ONE_MEGABYTE,
      });
      expectErrorShape(postLongQuery, 414, 'URI_TOO_LONG');

      const badMedia = await h.requestStreaming({
        method: 'PATCH',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
        headers: { 'Content-Type': 'text/plain' },
        totalBytes: ONE_MEGABYTE,
      });
      const mediaError = expectErrorShape(badMedia, 415, 'UNSUPPORTED_MEDIA_TYPE');
      expect(Object.keys(mediaError).sort()).toEqual(['code', 'message']);
      expect((mediaError as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();

      const tooLarge = await h.request({
        method: 'PATCH',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
        rawBody: Buffer.alloc(16385, 0x78),
        headers: { 'Content-Type': 'application/json' },
      });
      expectErrorShape(tooLarge, 413, 'PAYLOAD_TOO_LARGE');

      const invalidJson = await h.request({
        method: 'PATCH',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
        rawBody: '{"title":',
        headers: { 'Content-Type': 'application/json' },
      });
      const requestError = expectErrorShape(invalidJson, 400, 'INVALID_REQUEST');
      const requestFields = requestError.fieldErrors as Record<string, string>;
      expect(Object.keys(requestFields)).toEqual(['_request']);
      expect(requestFields._request).toBeTruthy();

      const missingTitle = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { description: 'no title' },
      });
      const titleError = expectErrorShape(missingTitle, 400, 'INVALID_REQUEST');
      const titleFields = titleError.fieldErrors as Record<string, string>;
      expect(titleFields.title).toBeTruthy();
      expect(titleFields._request).toBeUndefined();

      const after = await getTodo(h, 'ownerA', id);
      expect(after.status).toBe(200);
      expect(after.body).toEqual(snapshot.body);
      expect(await listTotal(h, 'ownerA')).toBe(1);
    });
  });

  it('E13: rate limit 429 precedes identity-independent resource 404, media type, size and validation errors', async () => {
    await withHarness(
      async (h) => {
        const a = await createTodo(h, 'ownerA', { title: 'Seed' });
        const id = String(a.id);

        const invalidPost = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: '' },
        });
        expectErrorShape(invalidPost, 429, 'RATE_LIMITED');

        const missingResource = await h.request({
          method: 'PATCH',
          path: '/api/todos/missing-id-000000000001',
          owner: 'ownerA',
          rawBody: '{"title":"x"}',
          headers: { 'Content-Type': 'text/plain' },
        });
        expectErrorShape(missingResource, 429, 'RATE_LIMITED');

        const ownResource = await h.requestStreaming({
          method: 'PATCH',
          path: `/api/todos/${id}`,
          owner: 'ownerA',
          headers: { 'Content-Type': 'text/plain' },
          totalBytes: ONE_MEGABYTE,
        });
        expectErrorShape(ownResource, 429, 'RATE_LIMITED');

        const unauthenticated = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: null,
          body: { title: '' },
        });
        expectErrorShape(unauthenticated, 401, 'UNAUTHENTICATED');

        const detail = await getTodo(h, 'ownerA', id);
        expect(detail.status).toBe(200);
        expect(detail.body).toEqual(a);
      },
      { overrides: { rateLimit: { readPerMinute: 100, writePerMinute: 1 } } },
    );
  });

  it('E13: validation 400 precedes quota 409, while a valid create at quota returns 409 QUOTA_EXCEEDED', async () => {
    await withHarness(
      async (h) => {
        const seed = await createTodo(h, 'ownerA', { title: 'Seed' });

        const invalid = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: '' },
        });
        const invalidError = expectErrorShape(invalid, 400, 'INVALID_REQUEST');
        expect((invalidError.fieldErrors as Record<string, string>).title).toBeTruthy();

        const badMedia = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: '{"title":""}',
          headers: { 'Content-Type': 'text/plain' },
        });
        expectErrorShape(badMedia, 415, 'UNSUPPORTED_MEDIA_TYPE');

        const overQuota = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'new' },
        });
        const quotaError = expectErrorShape(overQuota, 409, 'QUOTA_EXCEEDED');
        expect(Object.keys(quotaError).sort()).toEqual(['code', 'message']);
        expect((quotaError as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();

        const listed = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
        expect(listed.status).toBe(200);
        expect((listed.body as { total: number; items: Array<{ id: string }> }).total).toBe(1);
        expect((listed.body as { items: Array<{ id: string }> }).items[0]?.id).toBe(seed.id);
      },
      { overrides: { quota: { maxRecords: 1 } } },
    );
  });

  it('E13: request validation 400 precedes idempotency conflict 409', async () => {
    await withHarness(async (h) => {
      const bound = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'bound' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      expect(bound.status).toBe(201);

      const invalid = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: '' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      const invalidError = expectErrorShape(invalid, 400, 'INVALID_REQUEST');
      expect((invalidError.fieldErrors as Record<string, string>).title).toBeTruthy();

      const conflict = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'different' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      expectErrorShape(conflict, 409, 'IDEMPOTENCY_CONFLICT');
      expect(await listTotal(h)).toBe(1);
    });
  });
});

describe('JSON parsing HTTP behavior for POST and PATCH (E6, E13)', () => {
  it('E6/E13: duplicate keys, deep nesting, BOM, invalid UTF-8 and malformed JSON return 400 _request on both POST and PATCH', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'Original', description: 'D' });
      const id = String(a.id);
      const snapshot = await getTodo(h, 'ownerA', id);

      const invalidBodies: Array<[string, Buffer]> = [
        ['duplicate top-level key', Buffer.from('{"title":"a","title":"b"}')],
        ['duplicate nested key', Buffer.from('{"title":"ok","description":"d","extra":{"a":1,"a":2}}')],
        ['depth 33', Buffer.from(`{"title":${'['.repeat(32)}0${']'.repeat(32)}}`)],
        ['UTF-8 BOM', Buffer.concat([Buffer.from([0xef, 0xbb, 0xbf]), Buffer.from('{"title":"ok"}')])],
        [
          'invalid UTF-8',
          Buffer.from([0x7b, 0x22, 0x74, 0x69, 0x74, 0x6c, 0x65, 0x22, 0x3a, 0x22, 0xff, 0x22, 0x7d]),
        ],
        ['trailing garbage', Buffer.from('{"title":"x"} {}')],
        ['non-object array', Buffer.from('[]')],
        ['scalar null', Buffer.from('null')],
        ['empty body', Buffer.from('')],
        ['malformed syntax', Buffer.from('{ "title": ')],
      ];

      for (const [label, body] of invalidBodies) {
        for (const endpoint of ['POST', 'PATCH'] as const) {
          const res = await h.request({
            method: endpoint,
            path: endpoint === 'POST' ? '/api/todos' : `/api/todos/${id}`,
            owner: 'ownerA',
            rawBody: body,
            headers: { 'Content-Type': 'application/json' },
          });
          const requestLabel = `${endpoint} ${label}`;
          expect(res.status, requestLabel).toBe(400);
          const error = expectErrorShape(res, 400, 'INVALID_REQUEST');
          const fieldErrors = error.fieldErrors as Record<string, string>;
          expect(fieldErrors._request, requestLabel).toBeTruthy();
          expect(fieldErrors.title, requestLabel).toBeUndefined();
        }
      }

      expect(await listTotal(h, 'ownerA')).toBe(1);
      const after = await getTodo(h, 'ownerA', id);
      expect(after.status).toBe(200);
      expect(after.body).toEqual(snapshot.body);
    });
  });

  it('E6/E13: nesting depth exactly 32 parses and fails field validation instead of _request', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'Original' });
      const id = String(a.id);
      const depth32 = `{"title":${'['.repeat(31)}0${']'.repeat(31)}}`;
      const patchRes = await h.request({
        method: 'PATCH',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
        rawBody: depth32,
        headers: { 'Content-Type': 'application/json' },
      });
      expect(patchRes.status).toBe(400);
      const error = expectErrorShape(patchRes, 400, 'INVALID_REQUEST');
      const fieldErrors = error.fieldErrors as Record<string, string>;
      expect(fieldErrors.title).toBeTruthy();
      expect(fieldErrors._request).toBeUndefined();

      const getAfter = await getTodo(h, 'ownerA', id);
      expect(getAfter.status).toBe(200);
      expect(getAfter.body).toEqual(a);

      const postRes = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody: depth32,
        headers: { 'Content-Type': 'application/json' },
      });
      expect(postRes.status).toBe(400);
      const postError = expectErrorShape(postRes, 400, 'INVALID_REQUEST');
      expect((postError.fieldErrors as Record<string, string>).title).toBeTruthy();
      expect((postError.fieldErrors as Record<string, string>)._request).toBeUndefined();
      expect(await listTotal(h, 'ownerA')).toBe(1);
    });
  });
});
