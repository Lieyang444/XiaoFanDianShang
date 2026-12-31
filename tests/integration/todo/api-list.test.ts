import { describe, expect, it } from 'vitest';
import {
  createSequentialIdGenerator,
  startTodoHarness,
  type HarnessOptions,
  type TodoHarness,
} from '../../fixtures/todo/app-harness.js';
import type { StoredTodo } from '../../../src/todo/types.js';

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

async function postTodo(
  h: TodoHarness,
  owner: string,
  body: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const res = await h.request({ method: 'POST', path: '/api/todos', owner, body });
  expect(res.status, JSON.stringify(body)).toBe(201);
  return res.body as Record<string, unknown>;
}

async function patchTodo(
  h: TodoHarness,
  owner: string,
  id: string,
  body: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const res = await h.request({ method: 'PATCH', path: `/api/todos/${id}`, owner, body });
  expect(res.status).toBe(200);
  return res.body as Record<string, unknown>;
}

interface ListBody {
  items: Array<Record<string, unknown>>;
  page: number;
  pageSize: number;
  total: number;
  totalPages: number;
}

async function getList(h: TodoHarness, path: string, owner = 'ownerA') {
  const res = await h.request({ method: 'GET', path, owner });
  return { res, body: res.body as ListBody };
}

function expectListShape(body: ListBody): void {
  expect(Object.keys(body).sort()).toEqual(['items', 'page', 'pageSize', 'total', 'totalPages']);
}

describe('GET /api/todos: listing behavior (S3, S4, S5, S17, S18)', () => {
  it('S3 returns an empty private list with defaults', async () => {
    await withHarness(async (h) => {
      await postTodo(h, 'ownerB', { title: 'B1' });
      await postTodo(h, 'ownerB', { title: 'B2' });
      const { res, body } = await getList(h, '/api/todos');
      expect(res.status).toBe(200);
      expect(body).toEqual({ items: [], page: 1, pageSize: 20, total: 0, totalPages: 0 });
      expectListShape(body);
      expect(res.headers['cache-control']).toBe('no-store');
      expect(res.headers['content-type']).toBe('application/json; charset=utf-8');
    });
  });

  it('S4 sorts by createdAt DESC then id DESC and paginates', async () => {
    await withHarness(
      async (h) => {
        h.clock.set(1700000000000);
        const x = await postTodo(h, 'ownerA', { title: 'X' });
        h.clock.set(1700000001000);
        const y = await postTodo(h, 'ownerA', { title: 'Y' });
        const z = await postTodo(h, 'ownerA', { title: 'Z' });
        expect(String(y.id) < String(z.id)).toBe(true);

        const { body } = await getList(h, '/api/todos');
        expect(body.items.map((item) => item.id)).toEqual([z.id, y.id, x.id]);
        expect(body).toMatchObject({ page: 1, pageSize: 20, total: 3, totalPages: 1 });

        const page2 = await getList(h, '/api/todos?page=2&pageSize=2');
        expect(page2.res.status).toBe(200);
        expect(page2.body.items.map((item) => item.id)).toEqual([x.id]);
        expect(page2.body).toMatchObject({ page: 2, pageSize: 2, total: 3, totalPages: 2 });
      },
      { idGenerator: createSequentialIdGenerator() },
    );
  });

  it('S4 tie-breaks equal createdAt by id ASCII byte order descending (case sensitive)', async () => {
    await withHarness(async (h) => {
      const createdAt = 1700000000000;
      const ids = ['a', 'A', 'Z', '_', '-'].map((ch) => ch + 'x'.repeat(21));
      h.repository.runInTransaction(() => {
        ids.forEach((id) => {
          const record: StoredTodo = {
            id,
            ownerId: 'ownerA',
            title: `t-${id[0]}`,
            description: '',
            dueDate: null,
            priority: 'medium',
            completed: false,
            createdAt,
            updatedAt: createdAt,
            completedAt: null,
          };
          h.repository.insertTodo(record);
        });
      });
      const { body } = await getList(h, '/api/todos');
      expect(body.total).toBe(5);
      expect(body.items.map((item) => String(item.id)[0])).toEqual(['a', '_', 'Z', 'A', '-']);
    });
  });

  it('S5 returns an empty page for out-of-range page numbers', async () => {
    await withHarness(async (h) => {
      h.clock.set(1700000000000);
      await postTodo(h, 'ownerA', { title: 'X' });
      h.clock.set(1700000001000);
      await postTodo(h, 'ownerA', { title: 'Y' });
      const { res, body } = await getList(h, '/api/todos?page=9&pageSize=2');
      expect(res.status).toBe(200);
      expect(body).toEqual({ items: [], page: 9, pageSize: 2, total: 2, totalPages: 1 });
    });
  });

  it('S17 accepts upper-bound paging and 50-codepoint keyword, and raw query of exactly 4096 bytes', async () => {
    await withHarness(async (h) => {
      h.clock.set(1700000000000);
      const longTitle = 'k'.repeat(50);
      const a = await postTodo(h, 'ownerA', { title: longTitle });
      h.clock.set(1700000001000);
      await postTodo(h, 'ownerA', { title: 'other' });
      await postTodo(h, 'ownerB', { title: longTitle });

      const beyond = await getList(
        h,
        `/api/todos?page=1000000&pageSize=100&keyword=${longTitle}`,
      );
      expect(beyond.res.status).toBe(200);
      expect(beyond.body).toEqual({
        items: [],
        page: 1000000,
        pageSize: 100,
        total: 1,
        totalPages: 1,
      });

      const matched = await getList(
        h,
        `/api/todos?pageSize=100&keyword=${longTitle}`,
      );
      expect(matched.res.status).toBe(200);
      expect(matched.body.items.map((item) => item.id)).toEqual([a.id]);
      expect(matched.body).toMatchObject({ page: 1, pageSize: 100, total: 1, totalPages: 1 });

      const allBeyond = await getList(h, '/api/todos?page=1000000&pageSize=100');
      expect(allBeyond.res.status).toBe(200);
      expect(allBeyond.body).toMatchObject({
        page: 1000000,
        pageSize: 100,
        total: 2,
        totalPages: 1,
        items: [],
      });

      const prefix = 'page=1&pageSize=2&keyword=';
      const padding = '%20'.repeat((4096 - prefix.length - 50) / 3);
      const rawQuery = `${prefix}${longTitle}${padding}`;
      expect(Buffer.byteLength(rawQuery, 'utf8')).toBe(4096);
      const boundary = await getList(h, `/api/todos?${rawQuery}`);
      expect(boundary.res.status).toBe(200);
      expect(boundary.body.items.map((item) => item.id)).toEqual([a.id]);
      expect(boundary.body.total).toBe(1);

      const tooLong = await getList(h, `/api/todos?${rawQuery}a`);
      expect(tooLong.res.status).toBe(414);
      expect((tooLong.res.body as { error: { code: string; fieldErrors?: unknown } }).error.code).toBe(
        'URI_TOO_LONG',
      );
      expect(
        (tooLong.res.body as { error: { fieldErrors?: unknown } }).error.fieldErrors,
      ).toBeUndefined();
    });
  });

  it('S18 lists keyword matches with ASCII-only case folding and exact non-ASCII matching', async () => {
    await withHarness(async (h) => {
      const a = await postTodo(h, 'ownerA', {
        title: 'Read',
        description: 'ÄBC',
        dueDate: '2027-01-01',
      });
      const read = await getList(h, '/api/todos?keyword=read');
      expect(read.body.items.map((item) => item.id)).toContain(a.id);
      const lower = await getList(h, '/api/todos?keyword=%C3%A4bc');
      expect(lower.body.items.map((item) => item.id)).not.toContain(a.id);
      const upper = await getList(h, '/api/todos?keyword=%C3%84bc');
      expect(upper.body.items.map((item) => item.id)).toContain(a.id);
    });
  });
});

describe('GET /api/todos: filters and keyword boundaries (S6, S7)', () => {
  async function seed(h: TodoHarness) {
    h.clock.set(1700000000000);
    const a = await postTodo(h, 'ownerA', { title: 'Buy Milk', description: 'from supermarket' });
    h.clock.set(1700000001000);
    const b = await postTodo(h, 'ownerA', { title: '读一本书', description: '买牛奶后阅读' });
    await patchTodo(h, 'ownerA', String(b.id), { completed: true });
    h.clock.set(1700000002000);
    const c = await postTodo(h, 'ownerA', { title: '100% done', description: '' });
    await postTodo(h, 'ownerB', { title: 'Buy Milk' });
    return { a, b, c };
  }

  it('S6 filters by owner, status and keyword', async () => {
    await withHarness(async (h) => {
      const { a, b, c } = await seed(h);
      const buy = await getList(h, '/api/todos?status=active&keyword=buy');
      expect(buy.body.items.map((item) => item.id)).toEqual([a.id]);
      expect(buy.body).toMatchObject({ total: 1, page: 1, pageSize: 20, totalPages: 1 });

      const milk = await getList(h, '/api/todos?status=all&keyword=%E7%89%9B%E5%A5%B6');
      expect(milk.body.items.map((item) => item.id)).toEqual([b.id]);
      expect(milk.body.total).toBe(1);

      const completed = await getList(h, '/api/todos?status=completed');
      expect(completed.body.items.map((item) => item.id)).toEqual([b.id]);
      expect(completed.body.total).toBe(1);

      const active = await getList(h, '/api/todos?status=active');
      expect(active.body.items.map((item) => item.id).sort()).toEqual([a.id, c.id].sort());
      expect(active.body.total).toBe(2);
    });
  });

  it('S7 handles blank keyword, literal wildcards and ASCII case folding', async () => {
    await withHarness(async (h) => {
      const { a, c } = await seed(h);
      const blank = await getList(h, '/api/todos?keyword=%20%20%20');
      expect(blank.res.status).toBe(200);
      expect(blank.body.total).toBe(3);

      const percent = await getList(h, '/api/todos?keyword=%25');
      expect(percent.body.items.map((item) => item.id)).toEqual([c.id]);
      expect(percent.body.total).toBe(1);

      const underscore = await getList(h, '/api/todos?keyword=_');
      expect(underscore.body.items).toEqual([]);
      expect(underscore.body.total).toBe(0);

      const upper = await getList(h, '/api/todos?keyword=BUY');
      expect(upper.body.items.map((item) => item.id)).toEqual([a.id]);
      expect(upper.body.total).toBe(1);
    });
  });
});

describe('GET /api/todos: invalid query params (E11, E17 query limits)', () => {
  it('E11 rejects invalid known, unknown, duplicate and encoded query params', async () => {
    await withHarness(async (h) => {
      await postTodo(h, 'ownerA', { title: 'seed' });
      const cases: Array<[string, string]> = [
        ['/api/todos?status=done', 'status'],
        ['/api/todos?status=ACTIVE', 'status'],
        ['/api/todos?page=0', 'page'],
        ['/api/todos?page=-1', 'page'],
        ['/api/todos?page=1.5', 'page'],
        ['/api/todos?page=abc', 'page'],
        ['/api/todos?page=1000001', 'page'],
        ['/api/todos?page=01', 'page'],
        ['/api/todos?page=%2B1', 'page'],
        ['/api/todos?page=', 'page'],
        ['/api/todos?page=%201', 'page'],
        ['/api/todos?pageSize=0', 'pageSize'],
        ['/api/todos?pageSize=101', 'pageSize'],
        ['/api/todos?pageSize=abc', 'pageSize'],
        ['/api/todos?pageSize=1.5', 'pageSize'],
        ['/api/todos?pageSize=01', 'pageSize'],
        ['/api/todos?pageSize=', 'pageSize'],
        [`/api/todos?keyword=${'k'.repeat(51)}`, 'keyword'],
        ['/api/todos?userId=ownerB', 'userId'],
        ['/api/todos?ownerId=ownerB', 'ownerId'],
        ['/api/todos?page_size=10', 'page_size'],
        ['/api/todos?sort=title', 'sort'],
        ['/api/todos?dueDate=2027-01-01', 'dueDate'],
        ['/api/todos?page=1&page=2', 'page'],
        ['/api/todos?keyword=%ZZ', '_request'],
        ['/api/todos?keyword=%FF', '_request'],
      ];
      for (const [path, field] of cases) {
        const { res, body } = await getList(h, path);
        expect(res.status, path).toBe(400);
        const parsed = res.body as { error: { code: string; fieldErrors?: Record<string, string> } };
        expect(parsed.error.code, path).toBe('INVALID_REQUEST');
        expect(parsed.error.fieldErrors?.[field], path).toBeTruthy();
        expect(body).toBeDefined();
        expectNoStore(res);
      }
      expect((await getList(h, '/api/todos')).body.total).toBe(1);
    });
  });

  it('E17 accepts 50 params at parser level and rejects 51 params with only _request', async () => {
    await withHarness(async (h) => {
      await postTodo(h, 'ownerA', { title: 'seed' });
      const fifty = Array.from({ length: 50 }, (_, i) => `p${String(i + 1).padStart(2, '0')}=1`).join('&');
      const res50 = await getList(h, `/api/todos?${fifty}`);
      expect(res50.res.status).toBe(400);
      const error50 = (res50.res.body as { error: { code: string; fieldErrors: Record<string, string> } }).error;
      expect(error50.code).toBe('INVALID_REQUEST');
      expect(Object.keys(error50.fieldErrors).sort()).toEqual([
        '_request',
        ...Array.from({ length: 20 }, (_, i) => `p${String(i + 1).padStart(2, '0')}`),
      ]);

      const fiftyOne = Array.from({ length: 51 }, (_, i) => `p${String(i + 1).padStart(2, '0')}=1`).join('&');
      const res51 = await getList(h, `/api/todos?${fiftyOne}`);
      expect(res51.res.status).toBe(400);
      const error51 = (res51.res.body as { error: { code: string; fieldErrors: Record<string, string> } }).error;
      expect(error51.code).toBe('INVALID_REQUEST');
      expect(Object.keys(error51.fieldErrors)).toEqual(['_request']);
      expect(error51.fieldErrors._request).toBeTruthy();
    });
  });

  it('E17 rejects 4097-byte raw query with 414 and empty query equals no query', async () => {
    await withHarness(async (h) => {
      await postTodo(h, 'ownerA', { title: 'seed' });
      const prefix = 'page=1&pageSize=2&keyword=';
      const padding = '%20'.repeat((4096 - prefix.length - 50) / 3);
      const raw4096 = `${prefix}${'k'.repeat(50)}${padding}`;
      const raw4097 = `${raw4096}a`;
      expect(Buffer.byteLength(raw4096, 'utf8')).toBe(4096);
      expect(Buffer.byteLength(raw4097, 'utf8')).toBe(4097);
      const tooLong = await getList(h, `/api/todos?${raw4097}`);
      expect(tooLong.res.status).toBe(414);
      expect((tooLong.res.body as { error: { code: string } }).error.code).toBe('URI_TOO_LONG');

      const empty = await getList(h, '/api/todos?');
      const normal = await getList(h, '/api/todos');
      expect(empty.res.status).toBe(200);
      expect(empty.body).toEqual(normal.body);
    });
  });
});

function expectNoStore(res: { headers: Record<string, unknown> }): void {
  expect(res.headers['cache-control']).toBe('no-store');
}
