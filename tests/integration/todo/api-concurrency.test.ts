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

interface ListBody {
  items: Array<Record<string, unknown>>;
  page: number;
  pageSize: number;
  total: number;
  totalPages: number;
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

async function getTodo(
  h: TodoHarness,
  owner: string,
  id: string,
): Promise<HttpResponse> {
  return h.request({ method: 'GET', path: `/api/todos/${id}`, owner });
}

async function patchTodo(
  h: TodoHarness,
  owner: string,
  id: string,
  body: Record<string, unknown>,
): Promise<HttpResponse> {
  return h.request({ method: 'PATCH', path: `/api/todos/${id}`, owner, body });
}

function expectTimeInvariant(todo: Record<string, unknown>): void {
  expect(typeof todo.createdAt).toBe('string');
  expect(typeof todo.updatedAt).toBe('string');
  const createdAt = Date.parse(String(todo.createdAt));
  const updatedAt = Date.parse(String(todo.updatedAt));
  expect(updatedAt).toBeGreaterThanOrEqual(createdAt);
  if (todo.completed === true) {
    expect(typeof todo.completedAt).toBe('string');
    const completedAt = Date.parse(String(todo.completedAt));
    expect(completedAt).toBeGreaterThanOrEqual(createdAt);
    expect(completedAt).toBeLessThanOrEqual(updatedAt);
  } else {
    expect(todo.completed).toBe(false);
    expect(todo.completedAt).toBeNull();
  }
}

function expectSelfConsistentList(res: HttpResponse, expectedPage: number, expectedPageSize: number): number {
  expect(res.status).toBe(200);
  const body = res.body as ListBody;
  expect(body.page).toBe(expectedPage);
  expect(body.pageSize).toBe(expectedPageSize);
  expect(body.totalPages).toBe(body.total === 0 ? 0 : Math.ceil(body.total / expectedPageSize));
  const expectedItems = Math.max(0, Math.min(expectedPageSize, body.total - (expectedPage - 1) * expectedPageSize));
  expect(body.items.length).toBe(expectedItems);
  const ids = body.items.map((item) => String(item.id));
  expect(new Set(ids).size).toBe(ids.length);
  return body.total;
}

describe('S15 concurrent operations and linearization', () => {
  it('S15 keeps different-field updates, completion invariants, delete races and consistent list snapshots', async () => {
    await withHarness(
      async (h) => {
        const owner = 'ownerA';
        const a1 = await createTodo(h, owner, { title: 'Old', priority: 'low' });
        const a2 = await createTodo(h, owner, { title: 'A2' });
        const a3 = await createTodo(h, owner, { title: 'A3' });

        const [titleRes, priorityRes] = await Promise.all([
          patchTodo(h, owner, String(a1.id), { title: '并发标题' }),
          patchTodo(h, owner, String(a1.id), { priority: 'high' }),
        ]);
        expect(titleRes.status).toBe(200);
        expect(priorityRes.status).toBe(200);
        const a1Final = (await getTodo(h, owner, String(a1.id))).body as Record<string, unknown>;
        expect(a1Final).toMatchObject({
          id: a1.id,
          title: '并发标题',
          priority: 'high',
          description: '',
          dueDate: null,
          completed: false,
          completedAt: null,
          createdAt: a1.createdAt,
        });
        expect(Date.parse(String(a1Final.updatedAt))).toBeGreaterThan(Date.parse(String(a1.updatedAt)));

        const [doneRes, undoRes] = await Promise.all([
          patchTodo(h, owner, String(a2.id), { completed: true }),
          patchTodo(h, owner, String(a2.id), { completed: false }),
        ]);
        expect(doneRes.status).toBe(200);
        expect(undoRes.status).toBe(200);
        const a2Final = (await getTodo(h, owner, String(a2.id))).body as Record<string, unknown>;
        expectTimeInvariant(a2Final);
        expect(a2Final).toMatchObject({ id: a2.id, title: 'A2', description: '', dueDate: null, priority: 'medium' });
        expect(Date.parse(String(a2Final.updatedAt))).toBeGreaterThan(Date.parse(String(a2.updatedAt)));

        const [patchRace, deleteRace] = await Promise.all([
          patchTodo(h, owner, String(a3.id), { title: '待删除' }),
          h.request({ method: 'DELETE', path: `/api/todos/${String(a3.id)}`, owner }),
        ]);
        expect(deleteRace.status).toBe(204);
        expect(deleteRace.rawBody.length).toBe(0);
        if (patchRace.status === 404) {
          const error = (patchRace.body as { error: { code: string } }).error;
          expect(error.code).toBe('TODO_NOT_FOUND');
        } else {
          expect(patchRace.status).toBe(200);
          expect((patchRace.body as { title: string }).title).toBe('待删除');
        }
        for (const method of ['GET', 'PATCH', 'DELETE']) {
          const follow = await h.request({
            method,
            path: `/api/todos/${String(a3.id)}`,
            owner,
            ...(method === 'PATCH' ? { body: { title: 'x' } } : {}),
          });
          expect(follow.status, method).toBe(404);
          expect((follow.body as { error: { code: string } }).error.code, method).toBe('TODO_NOT_FOUND');
        }

        for (let round = 0; round < 10; round += 1) {
          const extra = await createTodo(h, owner, { title: `extra-${round}` });
          const [page1, page2, created, deleted] = await Promise.all([
            h.request({ method: 'GET', path: '/api/todos?page=1&pageSize=2', owner }),
            h.request({ method: 'GET', path: '/api/todos?page=2&pageSize=2', owner }),
            h.request({ method: 'POST', path: '/api/todos', owner, body: { title: `concurrent-${round}` } }),
            h.request({ method: 'DELETE', path: `/api/todos/${String(extra.id)}`, owner }),
          ]);
          expect(created.status).toBe(201);
          expect(deleted.status).toBe(204);
          expectSelfConsistentList(page1, 1, 2);
          expectSelfConsistentList(page2, 2, 2);
        }

        const finalList = await h.request({
          method: 'GET',
          path: '/api/todos?page=1&pageSize=100',
          owner,
        });
        const finalBody = finalList.body as ListBody;
        expect(finalList.status).toBe(200);
        expect(finalBody.total).toBe(12);
        expect(finalBody.totalPages).toBe(1);
        expect(finalBody.items.length).toBe(12);
        const finalIds = finalBody.items.map((item) => String(item.id));
        expect(new Set(finalIds).size).toBe(12);
        expect(finalIds).toContain(String(a1.id));
        expect(finalIds).toContain(String(a2.id));
        expect(finalIds).not.toContain(String(a3.id));
      },
      { idGenerator: createSequentialIdGenerator() },
    );
  });
});

describe('E16 concurrent quota', () => {
  it('E16 allows exactly one of two concurrent creates when only one quota slot remains', async () => {
    await withHarness(
      async (h) => {
        for (const variant of ['no-key', 'different-keys'] as const) {
          const owner = `owner-${variant}`;
          const seed = await createTodo(h, owner, { title: 'seed' });
          expect(seed.id).toBeTruthy();
          const [r1, r2] = await Promise.all([
            h.request({
              method: 'POST',
              path: '/api/todos',
              owner,
              body: { title: 'candidate-1' },
              ...(variant === 'different-keys'
                ? { headers: { 'Idempotency-Key': `e16-${variant}-keyA` } }
                : {}),
            }),
            h.request({
              method: 'POST',
              path: '/api/todos',
              owner,
              body: { title: 'candidate-2' },
              ...(variant === 'different-keys'
                ? { headers: { 'Idempotency-Key': `e16-${variant}-keyB` } }
                : {}),
            }),
          ]);
          const statuses = [r1.status, r2.status].sort((a, b) => a - b);
          expect(statuses, variant).toEqual([201, 409]);
          const success = r1.status === 201 ? r1 : r2;
          const rejected = r1.status === 409 ? r1 : r2;
          expect(success.headers['cache-control']).toBe('no-store');
          const error = rejected.body as { error: { code: string; fieldErrors?: unknown } };
          expect(error.error.code).toBe('QUOTA_EXCEEDED');
          expect(error.error.fieldErrors).toBeUndefined();
          expect(rejected.headers['cache-control']).toBe('no-store');

          const list = await h.request({
            method: 'GET',
            path: '/api/todos?page=1&pageSize=100',
            owner,
          });
          const body = list.body as ListBody;
          expect(list.status).toBe(200);
          expect(body.total).toBe(2);
          expect(body.items.length).toBe(2);
          const ids = body.items.map((item) => String(item.id));
          expect(new Set(ids).size).toBe(2);
          expect(ids).toContain(String(seed.id));
          expect(ids).toContain(String((success.body as { id: string }).id));
        }
      },
      {
        overrides: { quota: { maxRecords: 2 } },
        idGenerator: createSequentialIdGenerator(),
      },
    );
  });
});

describe('P3 concurrency and idempotency stress (100 rounds each)', () => {
  it('P3 repeats the S15 concurrency scenario 100 rounds without duplicate ids or torn state', async () => {
    await withHarness(
      async (h) => {
        for (let round = 0; round < 100; round += 1) {
          const owner = `s15-${round}`;
          const a1 = await createTodo(h, owner, { title: 'Old', priority: 'low' });
          const a2 = await createTodo(h, owner, { title: 'A2' });
          const a3 = await createTodo(h, owner, { title: 'A3' });
          const label = `round ${round}`;

          const [titleRes, priorityRes] = await Promise.all([
            patchTodo(h, owner, String(a1.id), { title: '并发标题' }),
            patchTodo(h, owner, String(a1.id), { priority: 'high' }),
          ]);
          expect(titleRes.status, label).toBe(200);
          expect(priorityRes.status, label).toBe(200);
          const a1Final = (await getTodo(h, owner, String(a1.id))).body as Record<string, unknown>;
          expect(a1Final.title, label).toBe('并发标题');
          expect(a1Final.priority, label).toBe('high');
          expect(Date.parse(String(a1Final.updatedAt)), label).toBeGreaterThan(Date.parse(String(a1.updatedAt)));

          const [doneRes, undoRes] = await Promise.all([
            patchTodo(h, owner, String(a2.id), { completed: true }),
            patchTodo(h, owner, String(a2.id), { completed: false }),
          ]);
          expect(doneRes.status, label).toBe(200);
          expect(undoRes.status, label).toBe(200);
          const a2Final = (await getTodo(h, owner, String(a2.id))).body as Record<string, unknown>;
          expectTimeInvariant(a2Final);
          expect(Date.parse(String(a2Final.updatedAt)), label).toBeGreaterThan(Date.parse(String(a2.updatedAt)));

          const [patchRace, deleteRace] = await Promise.all([
            patchTodo(h, owner, String(a3.id), { title: '待删除' }),
            h.request({ method: 'DELETE', path: `/api/todos/${String(a3.id)}`, owner }),
          ]);
          expect(deleteRace.status, label).toBe(204);
          if (patchRace.status === 404) {
            expect((patchRace.body as { error: { code: string } }).error.code, label).toBe('TODO_NOT_FOUND');
          } else {
            expect(patchRace.status, label).toBe(200);
          }
          const gone = await getTodo(h, owner, String(a3.id));
          expect(gone.status, label).toBe(404);

          const list = await h.request({ method: 'GET', path: '/api/todos?page=1&pageSize=20', owner });
          const body = list.body as ListBody;
          expect(list.status, label).toBe(200);
          expect(body.total, label).toBe(2);
          const ids = body.items.map((item) => String(item.id));
          expect(new Set(ids).size, label).toBe(2);
          expect(ids, label).toContain(String(a1.id));
          expect(ids, label).toContain(String(a2.id));
          expect(ids, label).not.toContain(String(a3.id));
          expect(new Set([String(a1.id), String(a2.id), String(a3.id)]).size, label).toBe(3);
        }
      },
      { idGenerator: createSequentialIdGenerator() },
    );
  }, 120000);

  it('P3 repeats the S16 idempotency scenario 100 rounds with no duplicates', async () => {
    await withHarness(
      async (h) => {
        const owner = 'ownerA';
        const seenIds = new Set<string>();
        let expectedTotal = 0;
        for (let round = 0; round < 100; round += 1) {
          const label = `round ${round}`;
          const keyA = `p3-r${round}-keyA`;
          const keyB = `p3-r${round}-keyB`;
          const title = `幂等-${round}`;

          const first = await h.request({
            method: 'POST',
            path: '/api/todos',
            owner,
            body: { title },
            headers: { 'Idempotency-Key': keyA },
          });
          expect(first.status, label).toBe(201);
          const firstBody = first.body as Record<string, unknown>;
          const firstId = String(firstBody.id);
          expect(seenIds.has(firstId), label).toBe(false);
          seenIds.add(firstId);
          expectedTotal += 1;

          const replay = await h.request({
            method: 'POST',
            path: '/api/todos',
            owner,
            body: { title },
            headers: { 'Idempotency-Key': keyA },
          });
          expect(replay.status, label).toBe(201);
          expect(replay.body, label).toEqual(firstBody);

          const equivalent = await h.request({
            method: 'POST',
            path: '/api/todos',
            owner,
            body: { title, description: '', dueDate: null, priority: 'medium' },
            headers: { 'Idempotency-Key': keyA },
          });
          expect(equivalent.status, label).toBe(201);
          expect(equivalent.body, label).toEqual(firstBody);

          const concurrentBody = { title: `并发-${round}` };
          const [c1, c2] = await Promise.all([
            h.request({
              method: 'POST',
              path: '/api/todos',
              owner,
              body: concurrentBody,
              headers: { 'Idempotency-Key': keyB },
            }),
            h.request({
              method: 'POST',
              path: '/api/todos',
              owner,
              body: concurrentBody,
              headers: { 'Idempotency-Key': keyB },
            }),
          ]);
          expect(c1.status, label).toBe(201);
          expect(c2.status, label).toBe(201);
          const id1 = String((c1.body as { id: string }).id);
          const id2 = String((c2.body as { id: string }).id);
          expect(id2, label).toBe(id1);
          expect(c2.body, label).toEqual(c1.body);
          expect(seenIds.has(id1), label).toBe(false);
          seenIds.add(id1);
          expectedTotal += 1;

          const list = await h.request({ method: 'GET', path: '/api/todos?page=1&pageSize=20', owner });
          expect(list.status, label).toBe(200);
          expect((list.body as ListBody).total, label).toBe(expectedTotal);
        }
        expect(seenIds.size).toBe(200);
      },
      { idGenerator: createSequentialIdGenerator() },
    );
  }, 120000);

  it('P3 repeats the E16 concurrent quota scenario 100 rounds without exceeding quota', async () => {
    await withHarness(
      async (h) => {
        for (let round = 0; round < 100; round += 1) {
          const owner = `e16-${round}`;
          const label = `round ${round}`;
          const seed = await createTodo(h, owner, { title: 'seed' });
          const withKeys = round % 2 === 1;
          const keyPrefix = `p3-e16-${round}`;
          const [r1, r2] = await Promise.all([
            h.request({
              method: 'POST',
              path: '/api/todos',
              owner,
              body: { title: 'candidate-1' },
              ...(withKeys ? { headers: { 'Idempotency-Key': `${keyPrefix}-keyA` } } : {}),
            }),
            h.request({
              method: 'POST',
              path: '/api/todos',
              owner,
              body: { title: 'candidate-2' },
              ...(withKeys ? { headers: { 'Idempotency-Key': `${keyPrefix}-keyB` } } : {}),
            }),
          ]);
          const statuses = [r1.status, r2.status].sort((a, b) => a - b);
          expect(statuses, `${label} withKeys=${String(withKeys)}`).toEqual([201, 409]);
          const rejected = r1.status === 409 ? r1 : r2;
          const error = rejected.body as { error: { code: string; fieldErrors?: unknown } };
          expect(error.error.code, label).toBe('QUOTA_EXCEEDED');
          expect(error.error.fieldErrors, label).toBeUndefined();

          const list = await h.request({ method: 'GET', path: '/api/todos?page=1&pageSize=20', owner });
          const body = list.body as ListBody;
          expect(list.status, label).toBe(200);
          expect(body.total, label).toBe(2);
          const ids = body.items.map((item) => String(item.id));
          expect(new Set(ids).size, label).toBe(2);
          expect(ids, label).toContain(String(seed.id));
          const winner = r1.status === 201 ? r1 : r2;
          expect(ids, label).toContain(String((winner.body as { id: string }).id));
        }
      },
      {
        overrides: { quota: { maxRecords: 2 } },
        idGenerator: createSequentialIdGenerator(),
      },
    );
  }, 120000);
});
