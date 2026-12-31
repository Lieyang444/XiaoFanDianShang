import type { IncomingMessage } from 'node:http';
import { describe, expect, it } from 'vitest';
import { createLocalLoopbackOwnerResolver } from '../../../src/todo/auth.js';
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

async function createTodo(
  h: TodoHarness,
  owner: string | null,
  body: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const res = await h.request({ method: 'POST', path: '/api/todos', owner, body });
  expect(res.status, JSON.stringify(body)).toBe(201);
  return res.body as Record<string, unknown>;
}

async function listTotal(h: TodoHarness, owner: string | null = 'ownerA'): Promise<number> {
  const res = await h.request({ method: 'GET', path: '/api/todos', owner });
  expect(res.status).toBe(200);
  return (res.body as { total: number }).total;
}

function expectNoStore(res: HttpResponse): void {
  expect(res.headers['cache-control']).toBe('no-store');
}

function expectErrorShape(res: HttpResponse, status: number, code: string): Record<string, unknown> {
  expect(res.status).toBe(status);
  expect(res.headers['content-type']).toBe('application/json; charset=utf-8');
  expectNoStore(res);
  const parsed = res.body as { error: Record<string, unknown> };
  expect(Object.keys(parsed)).toEqual(['error']);
  expect(parsed.error.code).toBe(code);
  expect(typeof parsed.error.message).toBe('string');
  expect((parsed.error.message as string).length).toBeGreaterThan(0);
  return parsed.error;
}

const MISSING_ID = 'missing-id-000000000001';
const INVALID_SEGMENTS = ['bad%20id!', 'a'.repeat(21), 'a'.repeat(65)];

describe('E1 unauthenticated or invalid identity takes precedence', () => {
  it('E1: all five endpoints return the same 401 UNAUTHENTICATED without data changes', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'SecretA', description: 'private' });
      const id = String(a.id);
      for (const owner of [null, 'invalid'] as const) {
        const requests: Array<{ method: string; path: string; body?: Record<string, unknown> }> = [
          { method: 'POST', path: '/api/todos', body: { title: 'created-by-anonymous' } },
          { method: 'GET', path: '/api/todos' },
          { method: 'GET', path: `/api/todos/${id}` },
          { method: 'PATCH', path: `/api/todos/${id}`, body: { title: 'hijacked' } },
          { method: 'DELETE', path: `/api/todos/${id}` },
        ];
        for (const item of requests) {
          const res = await h.request({
            method: item.method,
            path: item.path,
            owner,
            ...(item.body !== undefined ? { body: item.body } : {}),
          });
          const error = expectErrorShape(res, 401, 'UNAUTHENTICATED');
          expect(Object.keys(error).sort(), `${item.method} ${item.path}`).toEqual(['code', 'message']);
          expect(res.bodyText).not.toContain('SecretA');
          expect(res.bodyText).not.toContain('ownerA');
        }
      }
      const detail = await h.request({ method: 'GET', path: `/api/todos/${id}`, owner: 'ownerA' });
      expect(detail.status).toBe(200);
      expect(detail.body).toEqual(a);
      expect(await listTotal(h)).toBe(1);
    });
  });

  it('E1: 401 precedes invalid query, unsupported media type, malformed JSON and oversized bodies', async () => {
    await withHarness(async (h) => {
      const invalidQuery = await h.request({
        method: 'GET',
        path: '/api/todos?page=0&status=done',
        owner: null,
      });
      expectErrorShape(invalidQuery, 401, 'UNAUTHENTICATED');
      expect((invalidQuery.body as { error: { fieldErrors?: unknown } }).error.fieldErrors).toBeUndefined();

      const longQuery = await h.request({
        method: 'GET',
        path: `/api/todos?keyword=${'k'.repeat(3000)}`,
        owner: null,
      });
      expectErrorShape(longQuery, 401, 'UNAUTHENTICATED');

      const badMediaAndJson = await h.request({
        method: 'PATCH',
        path: `/api/todos/${MISSING_ID}`,
        owner: null,
        rawBody: '{not json',
        headers: { 'Content-Type': 'text/plain' },
      });
      expectErrorShape(badMediaAndJson, 401, 'UNAUTHENTICATED');

      const postBad = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'invalid',
        rawBody: '{"title":',
        headers: { 'Content-Type': 'text/plain' },
      });
      expectErrorShape(postBad, 401, 'UNAUTHENTICATED');

      const streamed = await h.requestStreaming({
        method: 'PATCH',
        path: `/api/todos/${MISSING_ID}`,
        owner: null,
        headers: { 'Content-Type': 'text/plain' },
        totalBytes: 1024 * 1024,
      });
      expectErrorShape(streamed, 401, 'UNAUTHENTICATED');

      expect(await listTotal(h)).toBe(0);
    });
  });
});

describe('E2 uniform 404 for cross-owner, missing, deleted and invalid ids', () => {
  it('E2: every access variant returns an identical TODO_NOT_FOUND body without leaking data', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'SecretA', description: 'only-ownerA' });
      const b = await createTodo(h, 'ownerB', { title: 'SecretB' });
      const doomed = await createTodo(h, 'ownerA', { title: 'Doomed' });
      const deleted = await h.request({
        method: 'DELETE',
        path: `/api/todos/${String(doomed.id)}`,
        owner: 'ownerA',
      });
      expect(deleted.status).toBe(204);

      const baselineRes = await h.request({
        method: 'GET',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerB',
      });
      const baseline = expectErrorShape(baselineRes, 404, 'TODO_NOT_FOUND');
      expect(Object.keys(baseline).sort()).toEqual(['code', 'message']);
      expect(baselineRes.bodyText).not.toContain('SecretA');
      expect(baselineRes.bodyText).not.toContain('SecretB');
      expect(baselineRes.bodyText).not.toContain('ownerA');
      expect(baselineRes.bodyText).not.toContain('ownerB');

      const variants: Array<{ method: string; path: string; owner: string; body?: Record<string, unknown> }> = [];
      for (const method of ['GET', 'PATCH', 'DELETE']) {
        variants.push({
          method,
          path: `/api/todos/${String(a.id)}`,
          owner: 'ownerB',
          ...(method === 'PATCH' ? { body: { title: 'hijack' } } : {}),
        });
        variants.push({
          method,
          path: `/api/todos/${MISSING_ID}`,
          owner: 'ownerA',
          ...(method === 'PATCH' ? { body: { title: 'x' } } : {}),
        });
        variants.push({
          method,
          path: `/api/todos/${String(doomed.id)}`,
          owner: 'ownerA',
          ...(method === 'PATCH' ? { body: { title: 'x' } } : {}),
        });
        for (const segment of INVALID_SEGMENTS) {
          variants.push({
            method,
            path: `/api/todos/${segment}`,
            owner: 'ownerA',
            ...(method === 'PATCH' ? { body: { title: 'x' } } : {}),
          });
        }
      }

      for (const variant of variants) {
        const res = await h.request({
          method: variant.method,
          path: variant.path,
          owner: variant.owner,
          ...(variant.body !== undefined ? { body: variant.body } : {}),
        });
        const label = `${variant.owner} ${variant.method} ${variant.path}`;
        expect(res.status, label).toBe(404);
        expect(res.headers['content-type'], label).toBe('application/json; charset=utf-8');
        expectNoStore(res);
        expect(res.body, label).toEqual(baselineRes.body);
        expect((res.body as { error: { fieldErrors?: unknown } }).error.fieldErrors, label).toBeUndefined();
        expect(res.headers.allow, label).toBeUndefined();
      }

      const aAfter = await h.request({ method: 'GET', path: `/api/todos/${String(a.id)}`, owner: 'ownerA' });
      expect(aAfter.status).toBe(200);
      expect(aAfter.body).toEqual(a);
      const bAfter = await h.request({ method: 'GET', path: `/api/todos/${String(b.id)}`, owner: 'ownerB' });
      expect(bAfter.status).toBe(200);
      expect(bAfter.body).toEqual(b);
      expect(await listTotal(h, 'ownerA')).toBe(1);
      expect(await listTotal(h, 'ownerB')).toBe(1);
    });
  });

  it('E2: PATCH existence is not leaked by invalid JSON, unsupported media type or oversized body', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'SecretA', description: 'keep' });
      h.clock.advance(5000);
      await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
        body: { completed: true },
      });
      const snapshot = await h.request({
        method: 'GET',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
      });
      expect(snapshot.status).toBe(200);
      expect((snapshot.body as { completed: boolean }).completed).toBe(true);

      const baselineRes = await h.request({
        method: 'GET',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerB',
      });
      const baseline = expectErrorShape(baselineRes, 404, 'TODO_NOT_FOUND');

      const invalidJson = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerB',
        rawBody: '{"title":',
        headers: { 'Content-Type': 'application/json' },
      });
      expect(invalidJson.status).toBe(404);
      expect(invalidJson.body).toEqual(baselineRes.body);

      const badMediaType = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerB',
        rawBody: '{"title":"hijack"}',
        headers: { 'Content-Type': 'text/plain' },
      });
      expect(badMediaType.status).toBe(404);
      expect(badMediaType.body).toEqual(baselineRes.body);

      const oversized = await h.requestStreaming({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerB',
        headers: { 'Content-Type': 'application/json' },
        totalBytes: 20000,
      });
      expect(oversized.status).toBe(404);
      expect(oversized.body).toEqual(baselineRes.body);
      expectNoStore(oversized);
      expect(Object.keys(baseline).sort()).toEqual(['code', 'message']);

      const after = await h.request({
        method: 'GET',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
      });
      expect(after.status).toBe(200);
      expect(after.body).toEqual(snapshot.body);
      expect(await listTotal(h, 'ownerA')).toBe(1);
      expect(await listTotal(h, 'ownerB')).toBe(0);
    });
  });
});

describe('E3 ownerId/userId are rejected in every entry point', () => {
  it('E3: rejects ownerId/userId in bodies and query strings without changing ownership or data', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'Original', description: 'D', priority: 'low' });
      const id = String(a.id);

      const cases: Array<{ method: string; path: string; body?: Record<string, unknown>; field: string }> = [];
      for (const field of ['ownerId', 'userId']) {
        cases.push({ method: 'POST', path: '/api/todos', body: { title: 'new', [field]: 'ownerB' }, field });
        cases.push({
          method: 'PATCH',
          path: `/api/todos/${id}`,
          body: { title: 'changed', [field]: 'ownerB' },
          field,
        });
        cases.push({ method: 'GET', path: `/api/todos?${field}=ownerB`, field });
        cases.push({ method: 'GET', path: `/api/todos/${id}?${field}=ownerB`, field });
        cases.push({
          method: 'PATCH',
          path: `/api/todos/${id}?${field}=ownerB`,
          body: { title: 'changed' },
          field,
        });
        cases.push({ method: 'DELETE', path: `/api/todos/${id}?${field}=ownerB`, field });
      }

      for (const item of cases) {
        const res = await h.request({
          method: item.method,
          path: item.path,
          owner: 'ownerA',
          ...(item.body !== undefined ? { body: item.body } : {}),
        });
        const label = `${item.method} ${item.path}`;
        expect(res.status, label).toBe(400);
        const error = expectErrorShape(res, 400, 'INVALID_REQUEST');
        const fieldErrors = error.fieldErrors as Record<string, string> | undefined;
        expect(fieldErrors?.[item.field], label).toBeTruthy();
      }

      const detail = await h.request({ method: 'GET', path: `/api/todos/${id}`, owner: 'ownerA' });
      expect(detail.status).toBe(200);
      expect(detail.body).toEqual(a);
      expect(await listTotal(h, 'ownerA')).toBe(1);
      expect(await listTotal(h, 'ownerB')).toBe(0);

      for (const res of [
        detail,
        await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' }),
        await h.request({ method: 'PATCH', path: `/api/todos/${id}`, owner: 'ownerA', body: { priority: 'high' } }),
      ]) {
        expect(res.bodyText).not.toContain('ownerId');
        expect(res.bodyText).not.toContain('userId');
        expect(res.bodyText).not.toContain('ownerA');
        expect(res.bodyText).not.toContain('ownerB');
      }
    });
  });
});

describe('E19 unknown routes and unsupported methods', () => {
  it('E19: unknown paths return 404 ROUTE_NOT_FOUND with or without valid identity', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'RouteTarget' });
      const paths = ['/api/not-a-route', `/api/todos/${String(a.id)}/extra`, '/api/todos/', '/API/todos', '/api/todos//'];
      for (const owner of ['ownerA', null] as const) {
        for (const path of paths) {
          const res = await h.request({ method: 'GET', path, owner });
          const error = expectErrorShape(res, 404, 'ROUTE_NOT_FOUND');
          expect(Object.keys(error).sort(), `${String(owner)} ${path}`).toEqual(['code', 'message']);
          expect((error as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();
          expect(res.headers.allow).toBeUndefined();
        }
      }
      const detail = await h.request({ method: 'GET', path: `/api/todos/${String(a.id)}`, owner: 'ownerA' });
      expect(detail.body).toEqual(a);
      expect(await listTotal(h)).toBe(1);
    });
  });

  it('E19: unsupported methods return 405 METHOD_NOT_ALLOWED with exact Allow headers', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'MethodTarget' });
      const id = String(a.id);
      const cases: Array<{ method: string; path: string; allow: string }> = [
        { method: 'PUT', path: '/api/todos', allow: 'GET, POST' },
        { method: 'DELETE', path: '/api/todos', allow: 'GET, POST' },
        { method: 'HEAD', path: '/api/todos', allow: 'GET, POST' },
        { method: 'OPTIONS', path: '/api/todos', allow: 'GET, POST' },
        { method: 'POST', path: `/api/todos/${id}`, allow: 'GET, PATCH, DELETE' },
        { method: 'PUT', path: `/api/todos/${id}`, allow: 'GET, PATCH, DELETE' },
      ];
      for (const owner of ['ownerA', null] as const) {
        for (const item of cases) {
          const res = await h.request({ method: item.method, path: item.path, owner });
          const label = `${String(owner)} ${item.method} ${item.path}`;
          expect(res.status, label).toBe(405);
          expect(res.headers.allow, label).toBe(item.allow);
          expect(res.headers['cache-control'], label).toBe('no-store');
          if (item.method === 'HEAD') {
            expect(res.rawBody.length, label).toBe(0);
            continue;
          }
          const error = expectErrorShape(res, 405, 'METHOD_NOT_ALLOWED');
          expect(Object.keys(error).sort(), label).toEqual(['code', 'message']);
          expect((error as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();
        }
      }
      const detail = await h.request({ method: 'GET', path: `/api/todos/${id}`, owner: 'ownerA' });
      expect(detail.status).toBe(200);
      expect(detail.body).toEqual(a);
      expect(await listTotal(h)).toBe(1);
    });
  });
});

describe('B1 security baseline: no-store, loopback restriction and identity', () => {
  it('B1: success and error responses all carry no-store and never expose owners or internal fields', async () => {
    await withHarness(async (h) => {
      const created = await createTodo(h, 'ownerA', { title: 'Baseline' });
      const id = String(created.id);
      const responses: HttpResponse[] = [];
      responses.push(
        await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' }),
        await h.request({ method: 'GET', path: `/api/todos/${id}`, owner: 'ownerA' }),
        await h.request({ method: 'PATCH', path: `/api/todos/${id}`, owner: 'ownerA', body: { title: 'Updated' } }),
      );
      const del = await h.request({ method: 'DELETE', path: `/api/todos/${id}`, owner: 'ownerA' });
      expect(del.status).toBe(204);
      expect(del.rawBody.length).toBe(0);
      responses.push(del);
      responses.push(
        await h.request({ method: 'POST', path: '/api/todos', owner: 'ownerA', body: { title: '' } }),
        await h.request({ method: 'POST', path: '/api/todos', owner: null, body: { title: 'x' } }),
        await h.request({ method: 'GET', path: `/api/todos/${MISSING_ID}`, owner: 'ownerA' }),
        await h.request({ method: 'PUT', path: '/api/todos', owner: 'ownerA' }),
        await h.request({ method: 'GET', path: '/api/does-not-exist', owner: 'ownerA' }),
        await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: '{"title":"x"}',
          headers: { 'Content-Type': 'text/plain' },
        }),
        await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: Buffer.alloc(16385, 0x20),
          headers: { 'Content-Type': 'application/json' },
        }),
        await h.request({ method: 'GET', path: `/api/todos?keyword=${'k'.repeat(4097)}`, owner: 'ownerA' }),
      );

      for (const res of responses) {
        expectNoStore(res);
        expect(res.bodyText).not.toContain('ownerId');
        expect(res.bodyText).not.toContain('userId');
        expect(res.bodyText).not.toContain('ownerA');
        expect(res.bodyText).not.toContain('ownerB');
        expect(res.bodyText).not.toContain('storedTodo');
      }
      expect(responses[0]?.status).toBe(200);
      expect(responses[3]?.status).toBe(204);
      expect(responses[4]?.status).toBe(400);
      expect(responses[5]?.status).toBe(401);
      expect(responses[6]?.status).toBe(404);
      expect(responses[7]?.status).toBe(405);
      expect(responses[8]?.status).toBe(404);
      expect(responses[9]?.status).toBe(415);
      expect(responses[10]?.status).toBe(413);
      expect(responses[11]?.status).toBe(414);
    });
  });

  it('B1: default local-loopback mode treats loopback as local owner and ignores spoofed headers', async () => {
    await withHarness(
      async (h) => {
        const created = await createTodo(h, null, { title: 'Local' });
        expect(created.id).toBeTruthy();
        const listed = await h.request({ method: 'GET', path: '/api/todos', owner: null });
        expect(listed.status).toBe(200);
        expect((listed.body as { total: number }).total).toBe(1);

        const spoofed = await h.request({
          method: 'GET',
          path: `/api/todos/${String(created.id)}`,
          owner: null,
          headers: { 'x-test-owner': 'ownerB' },
        });
        expect(spoofed.status).toBe(200);
        expect(spoofed.body).toEqual(created);
        expect(spoofed.bodyText).not.toContain('local-owner');

        const spoofedWrite = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: null,
          headers: { 'x-test-owner': 'ownerB' },
          body: { title: 'StillLocal' },
        });
        expect(spoofedWrite.status).toBe(201);
        expect(await listTotal(h, null)).toBe(2);
      },
      { useDefaultAuth: true, localOwnerId: 'local-owner' },
    );
  });

  it('B1: non-loopback remote address is rejected with 401 across all endpoints and writes nothing', async () => {
    const loopbackResolver = createLocalLoopbackOwnerResolver('local-owner');
    let rejectAsNonLoopback = true;
    await withHarness(
      async (h) => {
        const id = MISSING_ID;
        const attempts: Array<{ method: string; path: string; body?: Record<string, unknown> }> = [
          { method: 'POST', path: '/api/todos', body: { title: 'remote' } },
          { method: 'GET', path: '/api/todos' },
          { method: 'GET', path: `/api/todos/${id}` },
          { method: 'PATCH', path: `/api/todos/${id}`, body: { title: 'remote' } },
          { method: 'DELETE', path: `/api/todos/${id}` },
        ];
        for (const item of attempts) {
          const res = await h.request({
            method: item.method,
            path: item.path,
            owner: null,
            ...(item.body !== undefined ? { body: item.body } : {}),
          });
          expectErrorShape(res, 401, 'UNAUTHENTICATED');
        }

        rejectAsNonLoopback = false;
        const listed = await h.request({ method: 'GET', path: '/api/todos', owner: null });
        expect(listed.status).toBe(200);
        expect((listed.body as { total: number }).total).toBe(0);
      },
      {
        ownerResolver: (req) => {
          if (!rejectAsNonLoopback) return loopbackResolver(req);
          const remoteRequest = { socket: { remoteAddress: '192.168.1.10' } } as unknown as IncomingMessage;
          return loopbackResolver(remoteRequest);
        },
      },
    );
  });
});
