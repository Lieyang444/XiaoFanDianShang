import { describe, expect, it } from 'vitest';
import {
  startTodoHarness,
  type HarnessOptions,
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
): Promise<Record<string, unknown>> {
  const res = await h.request({ method: 'GET', path: `/api/todos/${id}`, owner });
  expect(res.status).toBe(200);
  return res.body as Record<string, unknown>;
}

function expectNoStore(res: { headers: Record<string, unknown> }): void {
  expect(res.headers['cache-control']).toBe('no-store');
}

const NINE_FIELDS = ['completed', 'completedAt', 'createdAt', 'description', 'dueDate', 'id', 'priority', 'title', 'updatedAt'];

function paddingJson(fields: Record<string, unknown>, targetBytes: number): Buffer {
  const base = JSON.stringify(fields);
  const baseBytes = Buffer.byteLength(base, 'utf8');
  if (baseBytes > targetBytes) throw new Error('base body exceeds target');
  return Buffer.from(base + ' '.repeat(targetBytes - baseBytes), 'utf8');
}

describe('Todo detail and update (S8, S9, S10, S11, S14 patch, S18 patch)', () => {
  it('S8 returns exactly nine fields with no-store', async () => {
    await withHarness(async (h) => {
      const created = await createTodo(h, 'ownerA', { title: 'A', description: 'd' });
      const res = await h.request({ method: 'GET', path: `/api/todos/${String(created.id)}`, owner: 'ownerA' });
      expect(res.status).toBe(200);
      expect(res.headers['content-type']).toBe('application/json; charset=utf-8');
      expectNoStore(res);
      const todo = res.body as Record<string, unknown>;
      expect(Object.keys(todo).sort()).toEqual(NINE_FIELDS);
      expect(todo).toEqual(created);
      expect(res.bodyText).not.toContain('ownerId');
      expect(res.bodyText).not.toContain('userId');
    });
  });

  it('S9 partially updates fields and clears dueDate', async () => {
    await withHarness(async (h) => {
      const created = await createTodo(h, 'ownerA', {
        title: 'Buy Milk',
        description: '2L',
        dueDate: '2027-01-01',
        priority: 'medium',
      });
      h.clock.advance(5000);
      const res = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(created.id)}`,
        owner: 'ownerA',
        body: { title: '  Buy Oat Milk  ', priority: 'high', dueDate: null },
      });
      expect(res.status).toBe(200);
      expectNoStore(res);
      const updated = res.body as Record<string, unknown>;
      expect(updated).toMatchObject({
        id: created.id,
        title: 'Buy Oat Milk',
        priority: 'high',
        dueDate: null,
        description: '2L',
        completed: false,
        completedAt: null,
        createdAt: created.createdAt,
      });
      expect(Date.parse(String(updated.updatedAt))).toBeGreaterThan(Date.parse(String(created.updatedAt)));
      expect(await getTodo(h, 'ownerA', String(created.id))).toEqual(updated);
    });
  });

  it('S10 marks completed and restores active with completedAt invariants', async () => {
    await withHarness(async (h) => {
      const created = await createTodo(h, 'ownerA', { title: 'A' });
      expect(created.completed).toBe(false);
      h.clock.advance(1000);
      const doneRes = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(created.id)}`,
        owner: 'ownerA',
        body: { completed: true },
      });
      expect(doneRes.status).toBe(200);
      const done = doneRes.body as Record<string, unknown>;
      expect(done.completed).toBe(true);
      expect(done.completedAt).toBe(done.updatedAt);
      expect(Date.parse(String(done.completedAt))).toBeGreaterThanOrEqual(Date.parse(String(done.createdAt)));
      expect(Date.parse(String(done.completedAt))).toBeLessThanOrEqual(Date.parse(String(done.updatedAt)));
      expect(Date.parse(String(done.updatedAt))).toBeGreaterThan(Date.parse(String(created.updatedAt)));
      expect(done).toMatchObject({ title: 'A', description: '', dueDate: null, priority: 'medium' });

      h.clock.advance(1000);
      const undoneRes = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(created.id)}`,
        owner: 'ownerA',
        body: { completed: false },
      });
      expect(undoneRes.status).toBe(200);
      const undone = undoneRes.body as Record<string, unknown>;
      expect(undone.completed).toBe(false);
      expect(undone.completedAt).toBeNull();
      expect(Date.parse(String(undone.updatedAt))).toBeGreaterThan(Date.parse(String(done.updatedAt)));
      expect(undone).toMatchObject({ title: 'A', description: '', dueDate: null, priority: 'medium' });
    });
  });

  it('S11 no-change PATCH returns identical record without refreshing timestamps', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'Buy Milk' });
      const b = await createTodo(h, 'ownerA', { title: 'B' });
      h.clock.advance(500);
      const bDoneRes = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(b.id)}`,
        owner: 'ownerA',
        body: { completed: true },
      });
      const bDone = bDoneRes.body as Record<string, unknown>;
      h.clock.advance(500);
      const aRes = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
        body: { title: 'Buy Milk', completed: false },
      });
      expect(aRes.status).toBe(200);
      expect(aRes.body).toEqual(a);
      const bRes = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(b.id)}`,
        owner: 'ownerA',
        body: { completed: true },
      });
      expect(bRes.status).toBe(200);
      expect(bRes.body).toEqual(bDone);
    });
  });

  it('S14 accepts a PATCH body of exactly 16384 bytes', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'old' });
      const body = paddingJson({ title: '边界更新' }, 16384);
      const res = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
        rawBody: body,
        headers: { 'Content-Type': 'application/json' },
      });
      expect(res.status).toBe(200);
      expect((res.body as { title: string }).title).toBe('边界更新');
    });
  });

  it('S18 accepts historical dueDate on create and clears description via whitespace patch', async () => {
    await withHarness(async (h) => {
      const historical = await createTodo(h, 'ownerA', { title: '历史任务', dueDate: '2020-01-01' });
      expect(historical.dueDate).toBe('2020-01-01');
      const a = await createTodo(h, 'ownerA', {
        title: 'Read',
        description: 'ÄBC',
        dueDate: '2027-01-01',
      });
      h.clock.advance(1000);
      const res = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
        body: { description: ' \t\n ' },
      });
      expect(res.status).toBe(200);
      const updated = res.body as Record<string, unknown>;
      expect(updated.description).toBe('');
      expect(updated.title).toBe('Read');
      expect(updated.dueDate).toBe('2027-01-01');
      expect(Date.parse(String(updated.updatedAt))).toBeGreaterThan(Date.parse(String(a.updatedAt)));
    });
  });
});

describe('Todo deletion (S12, S13)', () => {
  it('S12 hard-deletes an active todo and returns 204 with empty body', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'A' });
      const b = await createTodo(h, 'ownerA', { title: 'B' });
      const res = await h.request({ method: 'DELETE', path: `/api/todos/${String(a.id)}`, owner: 'ownerA' });
      expect(res.status).toBe(204);
      expect(res.rawBody.length).toBe(0);
      expectNoStore(res);

      for (const method of ['GET', 'PATCH', 'DELETE']) {
        const follow = await h.request({
          method,
          path: `/api/todos/${String(a.id)}`,
          owner: 'ownerA',
          ...(method === 'PATCH' ? { body: { title: 'x' } } : {}),
        });
        expect(follow.status, method).toBe(404);
        const parsed = follow.body as { error: { code: string } };
        expect(parsed.error.code).toBe('TODO_NOT_FOUND');
      }
      const list = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
      const listBody = list.body as { items: Array<{ id: string }>; total: number };
      expect(listBody.total).toBe(1);
      expect(listBody.items.map((item) => item.id)).toEqual([b.id]);
    });
  });

  it('S13 hard-deletes a completed todo', async () => {
    await withHarness(async (h) => {
      const b = await createTodo(h, 'ownerA', { title: 'B' });
      await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(b.id)}`,
        owner: 'ownerA',
        body: { completed: true },
      });
      const del = await h.request({ method: 'DELETE', path: `/api/todos/${String(b.id)}`, owner: 'ownerA' });
      expect(del.status).toBe(204);
      expect(del.rawBody.length).toBe(0);
      const follow = await h.request({ method: 'GET', path: `/api/todos/${String(b.id)}`, owner: 'ownerA' });
      expect(follow.status).toBe(404);
      const list = await h.request({ method: 'GET', path: '/api/todos?status=completed', owner: 'ownerA' });
      expect((list.body as { total: number }).total).toBe(0);
    });
  });
});

describe('Todo PATCH validation and atomicity (E9, E10)', () => {
  it('E9 rejects read-only/unknown fields and empty PATCH without side effects', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'A', description: 'D', priority: 'low' });
      const cases: Array<[Record<string, unknown>, string]> = [
        [{}, '_request'],
        [{ id: 'x' }, 'id'],
        [{ createdAt: '2026-01-01T00:00:00.000Z' }, 'createdAt'],
        [{ updatedAt: '2026-01-01T00:00:00.000Z' }, 'updatedAt'],
        [{ completedAt: '2026-01-01T00:00:00.000Z' }, 'completedAt'],
        [{ ownerId: 'ownerB' }, 'ownerId'],
        [{ userId: 'ownerB' }, 'userId'],
        [{ due_date: '2027-01-01' }, 'due_date'],
        [{ page_size: 10 }, 'page_size'],
        [{ extraField: 1 }, 'extraField'],
      ];
      for (const [body, field] of cases) {
        const res = await h.request({
          method: 'PATCH',
          path: `/api/todos/${String(a.id)}`,
          owner: 'ownerA',
          body,
        });
        expect(res.status, JSON.stringify(body)).toBe(400);
        const parsed = res.body as { error: { code: string; fieldErrors?: Record<string, string> } };
        expect(parsed.error.code).toBe('INVALID_REQUEST');
        expect(parsed.error.fieldErrors?.[field], JSON.stringify(body)).toBeTruthy();
      }
      expect(await getTodo(h, 'ownerA', String(a.id))).toEqual(a);
    });
  });

  it('E10 rejects invalid PATCH fields atomically and reports all invalid fields', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', {
        title: 'A',
        description: 'D',
        dueDate: '2027-01-01',
        priority: 'low',
      });
      const invalidBodies: Array<[Record<string, unknown>, string[]]> = [
        [{ title: '合法标题', priority: 'urgent' }, ['priority']],
        [{ title: '   ' }, ['title']],
        [{ title: 'a'.repeat(101) }, ['title']],
        [{ title: null }, ['title']],
        [{ title: 1 }, ['title']],
        [{ title: [] }, ['title']],
        [{ title: true }, ['title']],
        [{ title: 'a\nb' }, ['title']],
        [{ title: '\u0007' }, ['title']],
        [{ title: '\u200b' }, ['title']],
        [{ description: '字'.repeat(1001) }, ['description']],
        [{ description: null }, ['description']],
        [{ description: 1 }, ['description']],
        [{ description: [] }, ['description']],
        [{ description: true }, ['description']],
        [{ description: 'a\u0000' }, ['description']],
        [{ description: 'a\r' }, ['description']],
        [{ description: '\u0085' }, ['description']],
        [{ description: '\u200b' }, ['description']],
        [{ dueDate: '2026-02-30' }, ['dueDate']],
        [{ dueDate: '' }, ['dueDate']],
        [{ dueDate: '0999-12-31' }, ['dueDate']],
        [{ dueDate: '10000-01-01' }, ['dueDate']],
        [{ dueDate: 1 }, ['dueDate']],
        [{ priority: 'HIGH' }, ['priority']],
        [{ priority: 'urgent' }, ['priority']],
        [{ priority: null }, ['priority']],
        [{ priority: 1 }, ['priority']],
        [{ completed: 'true' }, ['completed']],
        [{ completed: 1 }, ['completed']],
        [{ completed: 0 }, ['completed']],
        [{ completed: null }, ['completed']],
        [
          { title: '   ', priority: 'urgent', dueDate: '2026-02-30' },
          ['title', 'priority', 'dueDate'],
        ],
        [{ due_date: 'x', priority: 'urgent' }, ['due_date', 'priority']],
      ];
      for (const [body, expectedFields] of invalidBodies) {
        const res = await h.request({
          method: 'PATCH',
          path: `/api/todos/${String(a.id)}`,
          owner: 'ownerA',
          body,
        });
        expect(res.status, JSON.stringify(body)).toBe(400);
        const parsed = res.body as { error: { code: string; fieldErrors?: Record<string, string> } };
        expect(parsed.error.code).toBe('INVALID_REQUEST');
        const keys = Object.keys(parsed.error.fieldErrors ?? {});
        for (const field of expectedFields) {
          expect(keys, JSON.stringify(body)).toContain(field);
        }
        if (expectedFields.length === 1 && expectedFields[0] !== 'due_date') {
          expect(Object.keys(parsed.error.fieldErrors ?? {}).sort(), JSON.stringify(body)).toEqual(
            expectedFields,
          );
        }
      }
      expect(await getTodo(h, 'ownerA', String(a.id))).toEqual(a);
    });
  });
});

describe('Todo path decoding and parameter locations (E18)', () => {
  it('E18 returns uniform 404 TODO_NOT_FOUND for invalid encoded todoId segments', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'A' });
      const segments = [
        '%ZZ',
        '%FF',
        '%2F',
        '%5C',
        'bad%20id!',
        'a'.repeat(21),
        'a'.repeat(65),
      ];
      let baseline: unknown;
      for (const method of ['GET', 'PATCH', 'DELETE']) {
        for (const segment of segments) {
          const res = await h.request({
            method,
            path: `/api/todos/${segment}`,
            owner: 'ownerA',
            ...(method === 'PATCH' ? { body: { title: 'x' } } : {}),
          });
          expect(res.status, `${method} ${segment}`).toBe(404);
          const parsed = res.body as { error: { code: string; message: string; fieldErrors?: unknown } };
          expect(parsed.error.code).toBe('TODO_NOT_FOUND');
          expect(parsed.error.message.length).toBeGreaterThan(0);
          expect(parsed.error.fieldErrors).toBeUndefined();
          expect(res.headers['content-type']).toBe('application/json; charset=utf-8');
          if (baseline === undefined) baseline = parsed;
          expect(parsed).toEqual(baseline);
        }
      }
      expect(await getTodo(h, 'ownerA', String(a.id))).toEqual(a);
    });
  });

  it('E18 rejects any query parameter on non-list endpoints with 400 and no data change', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'A' });
      const requests: Array<{ method: string; path: string; body?: Record<string, unknown> }> = [
        { method: 'POST', path: '/api/todos?foo=bar', body: { title: 'new' } },
        { method: 'PATCH', path: `/api/todos/${String(a.id)}?foo=bar`, body: { title: 'changed' } },
        { method: 'DELETE', path: `/api/todos/${String(a.id)}?foo=bar` },
        { method: 'GET', path: `/api/todos/${String(a.id)}?foo=bar` },
      ];
      for (const item of requests) {
        const res = await h.request({
          method: item.method,
          path: item.path,
          owner: 'ownerA',
          ...(item.body !== undefined ? { body: item.body } : {}),
        });
        expect(res.status, `${item.method} ${item.path}`).toBe(400);
        const parsed = res.body as { error: { code: string; fieldErrors?: Record<string, string> } };
        expect(parsed.error.code).toBe('INVALID_REQUEST');
        expect(parsed.error.fieldErrors?.foo, `${item.method} ${item.path}`).toBeTruthy();
      }
      const list = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
      expect((list.body as { total: number }).total).toBe(1);
      expect(await getTodo(h, 'ownerA', String(a.id))).toEqual(a);
    });
  });

  it('E18 ignores GET/DELETE request bodies and treats empty query like no query', async () => {
    await withHarness(async (h) => {
      const a = await createTodo(h, 'ownerA', { title: 'A' });

      const listNoBody = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
      const listWithBody = await h.request({
        method: 'GET',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody: 'not json at all',
        headers: { 'Content-Type': 'text/plain' },
      });
      expect(listWithBody.status).toBe(200);
      expect(listWithBody.body).toEqual(listNoBody.body);

      const detailNoBody = await h.request({
        method: 'GET',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
      });
      const detailWithBody = await h.request({
        method: 'GET',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
        rawBody: 'ignored body',
        headers: { 'Content-Type': 'text/plain' },
      });
      expect(detailWithBody.status).toBe(200);
      expect(detailWithBody.body).toEqual(detailNoBody.body);

      const emptyQuery = await h.request({
        method: 'GET',
        path: `/api/todos/${String(a.id)}?`,
        owner: 'ownerA',
      });
      expect(emptyQuery.status).toBe(200);
      expect(emptyQuery.body).toEqual(detailNoBody.body);

      const del = await h.request({
        method: 'DELETE',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
        rawBody: 'delete body without content type',
      });
      expect(del.status).toBe(204);
      expect(del.rawBody.length).toBe(0);
      const follow = await h.request({
        method: 'GET',
        path: `/api/todos/${String(a.id)}`,
        owner: 'ownerA',
      });
      expect(follow.status).toBe(404);
    });
  });
});
