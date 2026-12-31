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

function postWithKey(
  h: TodoHarness,
  owner: string,
  key: string | undefined,
  body: Record<string, unknown>,
): Promise<HttpResponse> {
  return h.request({
    method: 'POST',
    path: '/api/todos',
    owner,
    body,
    ...(key !== undefined ? { headers: { 'Idempotency-Key': key } } : {}),
  });
}

async function listTotal(h: TodoHarness, owner = 'ownerA'): Promise<number> {
  const res = await h.request({ method: 'GET', path: '/api/todos', owner });
  expect(res.status).toBe(200);
  return (res.body as { total: number }).total;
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

describe('POST /api/todos Idempotency-Key: replay and expiry (S16)', () => {
  it('S16 replays identical and semantically equivalent requests with the exact same 201 body', async () => {
    await withHarness(async (h) => {
      const r1 = await postWithKey(h, 'ownerA', 'key-0001', { title: '幂等任务' });
      expect(r1.status).toBe(201);
      expect(r1.headers['cache-control']).toBe('no-store');
      const todo1 = r1.body as Record<string, unknown>;
      expect(todo1.id).toBeTruthy();
      expect(await listTotal(h)).toBe(1);

      const replaySame = await postWithKey(h, 'ownerA', 'key-0001', { title: '幂等任务' });
      expect(replaySame.status).toBe(201);
      expect(replaySame.body).toEqual(todo1);
      expect(replaySame.bodyText).toBe(r1.bodyText);
      expect(await listTotal(h)).toBe(1);

      const equivalentOrder = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody: JSON.stringify({
          priority: 'medium',
          dueDate: null,
          description: '',
          title: '幂等任务',
        }),
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': 'key-0001' },
      });
      expect(equivalentOrder.status).toBe(201);
      expect(equivalentOrder.body).toEqual(todo1);
      expect(await listTotal(h)).toBe(1);

      h.clock.advance(86400000 + 1000);
      const expired = await postWithKey(h, 'ownerA', 'key-0001', { title: '幂等任务' });
      expect(expired.status).toBe(201);
      const todo2 = expired.body as Record<string, unknown>;
      expect(todo2.id).not.toBe(todo1.id);
      expect(todo2.createdAt).not.toBe(todo1.createdAt);
      expect(await listTotal(h)).toBe(2);
    });
  });
});

describe('POST /api/todos Idempotency-Key: failures, scoping and concurrency (E14)', () => {
  it('E14 rejects invalid keys with 400 _request and creates nothing', async () => {
    await withHarness(async (h) => {
      const invalidKeys = ['short', 'a'.repeat(7), 'a'.repeat(129), 'has space', 'bad!key!!'];
      for (const key of invalidKeys) {
        const res = await postWithKey(h, 'ownerA', key, { title: 'x' });
        expect(res.status, key).toBe(400);
        const error = expectErrorShape(res, 400, 'INVALID_REQUEST');
        const fieldErrors = error.fieldErrors as Record<string, string> | undefined;
        expect(fieldErrors?._request, key).toBeTruthy();
        expect(Object.keys(fieldErrors ?? {})).toEqual(['_request']);
      }
      expect(await listTotal(h)).toBe(0);
    });
  });

  it('E14 returns 409 IDEMPOTENCY_CONFLICT for a reused key with a different body', async () => {
    await withHarness(async (h) => {
      const original = await postWithKey(h, 'ownerA', 'key-0001', { title: '幂等任务' });
      expect(original.status).toBe(201);
      const originalBody = original.body as Record<string, unknown>;

      const conflict = await postWithKey(h, 'ownerA', 'key-0001', { title: '另一个任务' });
      const error = expectErrorShape(conflict, 409, 'IDEMPOTENCY_CONFLICT');
      expect(Object.keys(error).sort()).toEqual(['code', 'message']);
      expect((error as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();
      expect(await listTotal(h)).toBe(1);

      const detail = await h.request({
        method: 'GET',
        path: `/api/todos/${String(originalBody.id)}`,
        owner: 'ownerA',
      });
      expect(detail.status).toBe(200);
      expect(detail.body).toEqual(originalBody);
    });
  });

  it('E14 scopes keys per owner and ignores the header on other methods', async () => {
    await withHarness(async (h) => {
      const a = await postWithKey(h, 'ownerA', 'key-0001', { title: 'R1' });
      expect(a.status).toBe(201);
      const aBody = a.body as Record<string, unknown>;

      const b = await postWithKey(h, 'ownerB', 'key-0001', { title: 'R1' });
      expect(b.status).toBe(201);
      const bBody = b.body as Record<string, unknown>;
      expect(bBody.id).not.toBe(aBody.id);
      expect(await listTotal(h, 'ownerA')).toBe(1);
      expect(await listTotal(h, 'ownerB')).toBe(1);

      const bReplay = await postWithKey(h, 'ownerB', 'key-0001', { title: 'R1' });
      expect(bReplay.status).toBe(201);
      expect(bReplay.body).toEqual(bBody);

      const patchIgnored = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(aBody.id)}`,
        owner: 'ownerA',
        body: { title: 'patched' },
        headers: { 'Idempotency-Key': 'bad key!' },
      });
      expect(patchIgnored.status).toBe(200);

      const listIgnored = await h.request({
        method: 'GET',
        path: '/api/todos',
        owner: 'ownerA',
        headers: { 'Idempotency-Key': 'bad key!' },
      });
      expect(listIgnored.status).toBe(200);

      const deleteIgnored = await h.request({
        method: 'DELETE',
        path: `/api/todos/${String(aBody.id)}`,
        owner: 'ownerA',
        headers: { 'Idempotency-Key': 'bad key!' },
      });
      expect(deleteIgnored.status).toBe(204);
      expect(await listTotal(h, 'ownerA')).toBe(0);
      expect(await listTotal(h, 'ownerB')).toBe(1);
    });
  });

  it('E14 linearizes concurrent requests with the same key into one record', async () => {
    let release!: () => void;
    let enteredResolve!: () => void;
    const entered = new Promise<void>((resolve) => {
      enteredResolve = resolve;
    });
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    let calls = 0;

    await withHarness(
      async (h) => {
        const first = postWithKey(h, 'ownerA', 'key-0002', { title: '并发幂等' });
        await entered;
        const second = postWithKey(h, 'ownerA', 'key-0002', { title: '并发幂等' });
        release();
        const [r1, r2] = await Promise.all([first, second]);
        expect(r1.status).toBe(201);
        expect(r2.status).toBe(201);
        const body1 = r1.body as Record<string, unknown>;
        const body2 = r2.body as Record<string, unknown>;
        expect(body2.id).toBe(body1.id);
        expect(r2.body).toEqual(r1.body);
        expect(calls).toBe(1);
        expect(await listTotal(h)).toBe(1);
      },
      {
        beforeIdempotentCreate: async () => {
          calls += 1;
          if (calls === 1) {
            enteredResolve();
            await gate;
          }
        },
      },
    );
  });

  it('E14 returns 409 IDEMPOTENCY_IN_PROGRESS when waiting times out, then replays success', async () => {
    let release!: () => void;
    let enteredResolve!: () => void;
    const entered = new Promise<void>((resolve) => {
      enteredResolve = resolve;
    });
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    let calls = 0;

    await withHarness(
      async (h) => {
        const first = postWithKey(h, 'ownerA', 'key-0003', { title: '慢创建' });
        await entered;
        const waiting = await postWithKey(h, 'ownerA', 'key-0003', { title: '慢创建' });
        const error = expectErrorShape(waiting, 409, 'IDEMPOTENCY_IN_PROGRESS');
        expect(Object.keys(error).sort()).toEqual(['code', 'message']);
        expect((error as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();
        expect(await listTotal(h)).toBe(0);

        release();
        const created = await first;
        expect(created.status).toBe(201);
        const createdBody = created.body as Record<string, unknown>;
        expect(await listTotal(h)).toBe(1);

        const replay = await postWithKey(h, 'ownerA', 'key-0003', { title: '慢创建' });
        expect(replay.status).toBe(201);
        expect(replay.body).toEqual(createdBody);
        expect(await listTotal(h)).toBe(1);
      },
      {
        overrides: { idempotency: { ttlMs: 86400000, inProgressWaitMs: 50 } },
        beforeIdempotentCreate: async () => {
          calls += 1;
          if (calls === 1) {
            enteredResolve();
            await gate;
          }
        },
      },
    );
  });
});
