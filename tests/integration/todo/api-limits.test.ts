import { describe, expect, it } from 'vitest';
import {
  createSequentialIdGenerator,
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

const MINUTE_START = 1700000040000;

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

function expectRetryAfter(res: HttpResponse): number {
  const raw = res.headers['retry-after'];
  expect(typeof raw).toBe('string');
  expect(raw).toMatch(/^[0-9]+$/);
  const value = Number(raw);
  expect(Number.isInteger(value)).toBe(true);
  expect(value).toBeGreaterThanOrEqual(1);
  expect(value).toBeLessThanOrEqual(60);
  return value;
}

async function listTotal(h: TodoHarness, owner = 'ownerA'): Promise<number> {
  const res = await h.request({ method: 'GET', path: '/api/todos', owner });
  expect(res.status).toBe(200);
  return (res.body as { total: number }).total;
}

describe('E15 per-owner rate limiting at HTTP layer', () => {
  it('E15 returns 429 with Retry-After after read/write thresholds, isolates owners and resets next minute', async () => {
    await withHarness(
      async (h) => {
        h.clock.set(MINUTE_START);

        const bad1 = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: '' },
        });
        expectErrorShape(bad1, 400, 'INVALID_REQUEST');
        const bad2 = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: '   ' },
        });
        expectErrorShape(bad2, 400, 'INVALID_REQUEST');

        const limitedWrite = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'third write' },
        });
        const writeError = expectErrorShape(limitedWrite, 429, 'RATE_LIMITED');
        expect(Object.keys(writeError).sort()).toEqual(['code', 'message']);
        expect((writeError as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();
        expect(expectRetryAfter(limitedWrite)).toBe(60);

        const read1 = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
        expect(read1.status).toBe(200);
        const read2 = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
        expect(read2.status).toBe(200);
        const limitedRead = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
        const readError = expectErrorShape(limitedRead, 429, 'RATE_LIMITED');
        expect(Object.keys(readError).sort()).toEqual(['code', 'message']);
        expect((readError as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();
        expect(expectRetryAfter(limitedRead)).toBe(60);
        expect((read2.body as { total: number }).total).toBe(0);

        const otherWrite = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerB',
          body: { title: 'B' },
        });
        expect(otherWrite.status).toBe(201);
        const otherRead = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerB' });
        expect(otherRead.status).toBe(200);
        expect((otherRead.body as { total: number }).total).toBe(1);

        h.clock.advance(60000);
        const resetWrite = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'next minute' },
        });
        expect(resetWrite.status).toBe(201);
        const resetRead = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
        expect(resetRead.status).toBe(200);
        expect((resetRead.body as { total: number }).total).toBe(1);
        expect(await listTotal(h, 'ownerA')).toBe(1);
      },
      {
        overrides: { rateLimit: { readPerMinute: 2, writePerMinute: 2 } },
        idGenerator: createSequentialIdGenerator(),
      },
    );
  });

  it('E15 computes Retry-After as a rounded-up integer second for a partial minute', async () => {
    await withHarness(
      async (h) => {
        h.clock.set(MINUTE_START + 20500);
        const first = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'ok' },
        });
        expect(first.status).toBe(201);
        const limited = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'second' },
        });
        expectErrorShape(limited, 429, 'RATE_LIMITED');
        expect(expectRetryAfter(limited)).toBe(40);
      },
      { overrides: { rateLimit: { readPerMinute: 100, writePerMinute: 1 } } },
    );

    await withHarness(
      async (h) => {
        h.clock.set(MINUTE_START + 59500);
        const first = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'ok' },
        });
        expect(first.status).toBe(201);
        const limited = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'second' },
        });
        expectErrorShape(limited, 429, 'RATE_LIMITED');
        expect(expectRetryAfter(limited)).toBe(1);
      },
      { overrides: { rateLimit: { readPerMinute: 100, writePerMinute: 1 } } },
    );
  });

  it('E15 shares buckets across reads and writes and counts 400/404/413/415 toward the write bucket', async () => {
    await withHarness(
      async (h) => {
        const created = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'A' },
        });
        expect(created.status).toBe(201);
        const id = String((created.body as { id: string }).id);
        const d1 = await h.request({ method: 'GET', path: `/api/todos/${id}`, owner: 'ownerA' });
        expect(d1.status).toBe(200);
        const l1 = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
        expect(l1.status).toBe(200);
        const d2 = await h.request({ method: 'GET', path: `/api/todos/${id}`, owner: 'ownerA' });
        expectErrorShape(d2, 429, 'RATE_LIMITED');
        expectRetryAfter(d2);
      },
      {
        overrides: { rateLimit: { readPerMinute: 2, writePerMinute: 100 } },
        idGenerator: createSequentialIdGenerator(),
      },
    );

    await withHarness(
      async (h) => {
        h.clock.set(MINUTE_START);
        const notFound = await h.request({
          method: 'PATCH',
          path: '/api/todos/missing-id-000000000001',
          owner: 'ownerA',
          body: { title: 'x' },
        });
        expectErrorShape(notFound, 404, 'TODO_NOT_FOUND');
        const unsupported = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: '{"title":"x"}',
          headers: { 'Content-Type': 'text/plain' },
        });
        expectErrorShape(unsupported, 415, 'UNSUPPORTED_MEDIA_TYPE');
        const limited = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'valid but limited' },
        });
        expectErrorShape(limited, 429, 'RATE_LIMITED');
        expectRetryAfter(limited);
        expect(await listTotal(h, 'ownerA')).toBe(0);
      },
      { overrides: { rateLimit: { readPerMinute: 100, writePerMinute: 2 } } },
    );

    await withHarness(
      async (h) => {
        const created = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'A' },
        });
        expect(created.status).toBe(201);
        const id = String((created.body as { id: string }).id);
        const tooLarge = await h.request({
          method: 'PATCH',
          path: `/api/todos/${id}`,
          owner: 'ownerA',
          rawBody: Buffer.alloc(16385, 0x20),
          headers: { 'Content-Type': 'application/json' },
        });
        expectErrorShape(tooLarge, 413, 'PAYLOAD_TOO_LARGE');
        const invalid = await h.request({
          method: 'PATCH',
          path: `/api/todos/${id}`,
          owner: 'ownerA',
          body: { title: '' },
        });
        expectErrorShape(invalid, 400, 'INVALID_REQUEST');
        const limited = await h.request({
          method: 'DELETE',
          path: `/api/todos/${id}`,
          owner: 'ownerA',
        });
        expectErrorShape(limited, 429, 'RATE_LIMITED');
        const stillThere = await h.request({
          method: 'GET',
          path: `/api/todos/${id}`,
          owner: 'ownerA',
        });
        expect(stillThere.status).toBe(200);
      },
      {
        overrides: { rateLimit: { readPerMinute: 100, writePerMinute: 3 } },
        idGenerator: createSequentialIdGenerator(),
      },
    );
  });
});

describe('E16 per-owner quota at HTTP layer', () => {
  it('E16 enforces quota, validates before quota, frees quota on delete and replays bound keys', async () => {
    await withHarness(
      async (h) => {
        const a = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'A' },
        });
        expect(a.status).toBe(201);
        const b = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'B' },
        });
        expect(b.status).toBe(201);
        const bId = String((b.body as { id: string }).id);
        const done = await h.request({
          method: 'PATCH',
          path: `/api/todos/${bId}`,
          owner: 'ownerA',
          body: { completed: true },
        });
        expect(done.status).toBe(200);

        const overQuota = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'C' },
        });
        const quotaError = expectErrorShape(overQuota, 409, 'QUOTA_EXCEEDED');
        expect(Object.keys(quotaError).sort()).toEqual(['code', 'message']);
        expect((quotaError as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();
        expect(await listTotal(h, 'ownerA')).toBe(2);

        const invalidFirst = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: '' },
        });
        expectErrorShape(invalidFirst, 400, 'INVALID_REQUEST');
        expect(await listTotal(h, 'ownerA')).toBe(2);

        const del = await h.request({ method: 'DELETE', path: `/api/todos/${bId}`, owner: 'ownerA' });
        expect(del.status).toBe(204);
        const afterDelete = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'D' },
        });
        expect(afterDelete.status).toBe(201);
        expect(await listTotal(h, 'ownerA')).toBe(2);

        const otherOwner = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerB',
          body: { title: 'E' },
        });
        expect(otherOwner.status).toBe(201);
      },
      {
        overrides: { quota: { maxRecords: 2 } },
        idGenerator: createSequentialIdGenerator(),
      },
    );
  });

  it('E16 allows bound Idempotency-Key replays while at quota and rejects new keys with 409', async () => {
    await withHarness(
      async (h) => {
        const a = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'A' },
        });
        expect(a.status).toBe(201);
        const b = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'B' },
          headers: { 'Idempotency-Key': 'key-0001' },
        });
        expect(b.status).toBe(201);
        const bBody = b.body as Record<string, unknown>;
        expect(await listTotal(h, 'ownerA')).toBe(2);

        const replay = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'B', description: '', dueDate: null, priority: 'medium' },
          headers: { 'Idempotency-Key': 'key-0001' },
        });
        expect(replay.status).toBe(201);
        expect(replay.body).toEqual(bBody);
        expect(await listTotal(h, 'ownerA')).toBe(2);

        const newKey = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'C' },
          headers: { 'Idempotency-Key': 'key-0002' },
        });
        expectErrorShape(newKey, 409, 'QUOTA_EXCEEDED');
        expect(await listTotal(h, 'ownerA')).toBe(2);

        const conflictSameKey = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'different' },
          headers: { 'Idempotency-Key': 'key-0001' },
        });
        expectErrorShape(conflictSameKey, 409, 'IDEMPOTENCY_CONFLICT');
        expect(await listTotal(h, 'ownerA')).toBe(2);
      },
      { overrides: { quota: { maxRecords: 2 } } },
    );
  });
});

describe('E17 query length, fieldErrors truncation and unsafe field names', () => {
  it('E17 rejects 4097-byte query strings with 414 and more than 50 params with 400 _request', async () => {
    await withHarness(async (h) => {
      const tooLong = await h.request({
        method: 'GET',
        path: `/api/todos?keyword=${'k'.repeat(4089)}`,
        owner: 'ownerA',
      });
      expect(tooLong.status).toBe(414);
      const longError = expectErrorShape(tooLong, 414, 'URI_TOO_LONG');
      expect(Object.keys(longError).sort()).toEqual(['code', 'message']);
      expect((longError as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();

      const params = Array.from(
        { length: 51 },
        (_, index) => `p${String(index + 1).padStart(2, '0')}=1`,
      ).join('&');
      const tooMany = await h.request({
        method: 'GET',
        path: `/api/todos?${params}`,
        owner: 'ownerA',
      });
      const manyError = expectErrorShape(tooMany, 400, 'INVALID_REQUEST');
      const fieldErrors = manyError.fieldErrors as Record<string, string>;
      expect(Object.keys(fieldErrors)).toEqual(['_request']);
      expect(fieldErrors._request).toBeTruthy();
    });
  });

  it('E17 truncates more than 20 unknown fields to the first 20 ASCII-sorted keys plus _request', async () => {
    await withHarness(async (h) => {
      const body: Record<string, unknown> = { title: 'ok' };
      for (let i = 1; i <= 25; i += 1) {
        body[`x${String(i).padStart(2, '0')}`] = i;
      }
      const res = await h.request({ method: 'POST', path: '/api/todos', owner: 'ownerA', body });
      const error = expectErrorShape(res, 400, 'INVALID_REQUEST');
      const fieldErrors = error.fieldErrors as Record<string, string>;
      const expectedKeys = [
        '_request',
        ...Array.from({ length: 20 }, (_, i) => `x${String(i + 1).padStart(2, '0')}`),
      ];
      expect(Object.keys(fieldErrors).sort()).toEqual([...expectedKeys].sort());
      expect(fieldErrors._request).toBeTruthy();
      for (const key of expectedKeys.slice(1)) {
        expect(fieldErrors[key], key).toBeTruthy();
      }
      expect(await listTotal(h)).toBe(0);
    });
  });

  it('E17 refuses to echo unsafe field names and does not pollute prototypes', async () => {
    await withHarness(async (h) => {
      const longName = 'a'.repeat(65);
      const raw =
        `{"title":"ok","__proto__":{"polluted":true},"prototype":"p","constructor":"c",` +
        `"${longName}":"long","bad\\nkey":"nl","bad\\u0007key":"ctrl"}`;
      const res = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody: raw,
        headers: { 'Content-Type': 'application/json' },
      });
      const error = expectErrorShape(res, 400, 'INVALID_REQUEST');
      const fieldErrors = error.fieldErrors as Record<string, string>;
      const keys = Object.keys(fieldErrors);
      expect(keys).toEqual(['_request']);
      expect(fieldErrors._request).toBeTruthy();
      expect(res.bodyText).not.toContain('__proto__');
      expect(res.bodyText).not.toContain('prototype');
      expect(res.bodyText).not.toContain('constructor');
      expect(res.bodyText).not.toContain(longName);
      expect(res.bodyText).not.toContain('polluted');
      expect(({} as Record<string, unknown>).polluted).toBeUndefined();
      expect(Object.getOwnPropertyNames(Object.prototype)).not.toContain('polluted');

      const queryRes = await h.request({
        method: 'GET',
        path: '/api/todos?__proto__=x&constructor=y',
        owner: 'ownerA',
      });
      const queryError = expectErrorShape(queryRes, 400, 'INVALID_REQUEST');
      const queryFields = queryError.fieldErrors as Record<string, string>;
      expect(Object.keys(queryFields)).toEqual(['_request']);
      expect(queryRes.bodyText).not.toContain('__proto__');
      expect(await listTotal(h)).toBe(0);
    });
  });
});
