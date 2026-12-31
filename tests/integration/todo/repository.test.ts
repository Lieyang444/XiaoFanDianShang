import { existsSync, mkdirSync, rmSync } from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { afterEach, describe, expect, it } from 'vitest';
import { SqliteTodoRepository } from '../../../src/todo/repository.js';
import type { StoredTodo } from '../../../src/todo/types.js';

const DATA_DIR = path.resolve(process.cwd(), 'resources', 'data');
const createdFiles: string[] = [];

function tempDbPath(label: string): string {
  mkdirSync(DATA_DIR, { recursive: true });
  const file = path.join(DATA_DIR, `repo-test-${label}-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}.sqlite`);
  createdFiles.push(file);
  return file;
}

function cleanupFile(file: string): void {
  for (const suffix of ['', '-wal', '-shm', '-journal']) {
    const target = `${file}${suffix}`;
    if (existsSync(target)) rmSync(target, { force: true });
  }
}

function makeRecord(overrides: Partial<StoredTodo> & { id: string; ownerId?: string }): StoredTodo {
  return {
    ownerId: overrides.ownerId ?? 'ownerA',
    title: overrides.title ?? 'title',
    description: overrides.description ?? '',
    dueDate: overrides.dueDate ?? null,
    priority: overrides.priority ?? 'medium',
    completed: overrides.completed ?? false,
    createdAt: overrides.createdAt ?? 1000,
    updatedAt: overrides.updatedAt ?? overrides.createdAt ?? 1000,
    completedAt: overrides.completedAt ?? null,
    ...overrides,
  };
}

afterEach(() => {
  while (createdFiles.length > 0) {
    const file = createdFiles.pop();
    if (file) cleanupFile(file);
  }
});

describe('todo repository: schema and persistence', () => {
  it('creates required tables and indexes in sqlite_master (file database)', () => {
    const dbPath = tempDbPath('schema');
    const repo = new SqliteTodoRepository(dbPath);
    repo.initialize();
    const inspector = new DatabaseSync(dbPath);
    try {
      const rows = inspector
        .prepare("SELECT type, name, sql FROM sqlite_master WHERE type IN ('table', 'index')")
        .all() as Array<{ type: string; name: string; sql: string | null }>;
      const names = rows.map((row) => row.name).sort();
      expect(names).toEqual(
        expect.arrayContaining([
          'todos',
          'usedIds',
          'idempotencyKeys',
          'idx_todos_owner_created',
          'idx_todos_owner_completed_created',
        ]),
      );
      const tableSql = rows.find((row) => row.name === 'todos')?.sql ?? '';
      expect(tableSql).toMatch(/COLLATE BINARY/);
      expect(tableSql).toMatch(/CHECK/);
      const indexSql = rows.find((row) => row.name === 'idx_todos_owner_created')?.sql ?? '';
      expect(indexSql).toMatch(/ownerId,\s*createdAt DESC,\s*id DESC/);
      const statusIndexSql =
        rows.find((row) => row.name === 'idx_todos_owner_completed_created')?.sql ?? '';
      expect(statusIndexSql).toMatch(/ownerId,\s*completed,\s*createdAt DESC,\s*id DESC/);
    } finally {
      inspector.close();
    }
    repo.close();
  });

  it('re-initializes idempotently on an existing file database', () => {
    const dbPath = tempDbPath('reinit');
    const first = new SqliteTodoRepository(dbPath);
    first.initialize();
    first.close();
    const second = new SqliteTodoRepository(dbPath);
    second.initialize();
    expect(second.countByOwner('ownerA')).toBe(0);
    second.close();
  });

  it('supports in-memory databases', () => {
    const repo = new SqliteTodoRepository(':memory:');
    repo.initialize();
    expect(repo.countByOwner('ownerA')).toBe(0);
    repo.close();
  });
});

describe('todo repository: CRUD and owner isolation', () => {
  it('finds, updates and deletes records scoped by ownerId', () => {
    const repo = new SqliteTodoRepository(':memory:');
    repo.initialize();
    repo.insertTodo(makeRecord({ id: 'id-a', ownerId: 'ownerA', title: 'A' }));
    repo.insertTodo(makeRecord({ id: 'id-b', ownerId: 'ownerB', title: 'B' }));
    expect(repo.findById('ownerA', 'id-a')?.title).toBe('A');
    expect(repo.findById('ownerB', 'id-a')).toBeUndefined();
    expect(repo.findById('ownerA', 'id-b')).toBeUndefined();
    expect(repo.countByOwner('ownerA')).toBe(1);
    expect(repo.countByOwner('ownerB')).toBe(1);

    const updated = { ...makeRecord({ id: 'id-a' }), title: 'A2', completed: true, completedAt: 2000, updatedAt: 2000 };
    expect(repo.updateTodo(updated)).toBe(true);
    expect(repo.updateTodo({ ...updated, ownerId: 'ownerB' })).toBe(false);
    expect(repo.findById('ownerA', 'id-a')).toMatchObject({
      title: 'A2',
      completed: true,
      completedAt: 2000,
      updatedAt: 2000,
    });

    expect(repo.deleteTodo('ownerB', 'id-a')).toBe(false);
    expect(repo.deleteTodo('ownerA', 'id-a')).toBe(true);
    expect(repo.findById('ownerA', 'id-a')).toBeUndefined();
    expect(repo.deleteTodo('ownerA', 'id-a')).toBe(false);
    repo.close();
  });
});

describe('todo repository: list filtering, sorting and pagination', () => {
  function setup(): SqliteTodoRepository {
    const repo = new SqliteTodoRepository(':memory:');
    repo.initialize();
    return repo;
  }

  it('filters by owner and status and sorts createdAt DESC then id DESC (binary)', () => {
    const repo = setup();
    const base = 1000;
    const ids = ['a', 'A', 'Z', '_', '-'].map((ch) => ch + 'x'.repeat(21));
    ids.forEach((id, index) => {
      repo.insertTodo(makeRecord({ id, ownerId: 'ownerA', createdAt: base, title: `t${index}` }));
    });
    repo.insertTodo(makeRecord({ id: 'old' + 'x'.repeat(19), ownerId: 'ownerA', createdAt: base - 1 }));
    repo.insertTodo(makeRecord({ id: 'b' + 'x'.repeat(21), ownerId: 'ownerB', createdAt: base }));

    const page = repo.list({
      ownerId: 'ownerA',
      status: 'all',
      keyword: null,
      page: 1,
      pageSize: 20,
    });
    expect(page.total).toBe(6);
    expect(page.items.map((item) => item.id.slice(0, 1))).toEqual(['a', '_', 'Z', 'A', '-', 'o']);

    repo.insertTodo(
      makeRecord({ id: 'done' + 'x'.repeat(18), ownerId: 'ownerA', createdAt: base + 1, completed: true, completedAt: base + 1 }),
    );
    const active = repo.list({ ownerId: 'ownerA', status: 'active', keyword: null, page: 1, pageSize: 20 });
    expect(active.total).toBe(6);
    expect(active.items.every((item) => !item.completed)).toBe(true);
    const completed = repo.list({ ownerId: 'ownerA', status: 'completed', keyword: null, page: 1, pageSize: 20 });
    expect(completed.total).toBe(1);
    expect(completed.items[0]?.id.startsWith('done')).toBe(true);
    repo.close();
  });

  it('paginates without duplicates or gaps across tie boundaries and handles out-of-range pages', () => {
    const repo = setup();
    for (let i = 0; i < 25; i += 1) {
      repo.insertTodo(
        makeRecord({
          id: `${String(i).padStart(2, '0')}${'y'.repeat(20)}`,
          ownerId: 'ownerA',
          createdAt: 5000 + Math.floor(i / 2),
        }),
      );
    }
    const seen: string[] = [];
    for (let page = 1; page <= 3; page += 1) {
      const result = repo.list({ ownerId: 'ownerA', status: 'all', keyword: null, page, pageSize: 10 });
      expect(result.total).toBe(25);
      expect(result.items.length).toBe(page < 3 ? 10 : 5);
      seen.push(...result.items.map((item) => item.id));
    }
    expect(new Set(seen).size).toBe(25);
    for (let i = 1; i < seen.length; i += 1) {
      const prev = repo.findById('ownerA', seen[i - 1] as string);
      const curr = repo.findById('ownerA', seen[i] as string);
      expect(prev && curr).toBeTruthy();
      if (prev && curr) {
        expect(prev.createdAt > curr.createdAt || (prev.createdAt === curr.createdAt && prev.id > curr.id)).toBe(true);
      }
    }
    const beyond = repo.list({ ownerId: 'ownerA', status: 'all', keyword: null, page: 4, pageSize: 10 });
    expect(beyond).toEqual({ items: [], total: 25 });
    repo.close();
  });

  it('matches keywords literally with ASCII-only case folding', () => {
    const repo = setup();
    repo.insertTodo(makeRecord({ id: 'id1', ownerId: 'ownerA', title: 'Buy Milk', description: 'from supermarket' }));
    repo.insertTodo(makeRecord({ id: 'id2', ownerId: 'ownerA', title: '读一本书', description: '买牛奶后阅读' }));
    repo.insertTodo(makeRecord({ id: 'id3', ownerId: 'ownerA', title: '100% done', description: '' }));
    repo.insertTodo(makeRecord({ id: 'id4', ownerId: 'ownerA', title: 'a_b', description: '' }));
    repo.insertTodo(makeRecord({ id: 'id5', ownerId: 'ownerA', title: 'ÄBC', description: 'back\\slash' }));
    repo.insertTodo(makeRecord({ id: 'id6', ownerId: 'ownerB', title: 'Buy Milk', description: '' }));

    const search = (keyword: string) =>
      repo.list({ ownerId: 'ownerA', status: 'all', keyword, page: 1, pageSize: 20 });

    expect(search('buy').items.map((item) => item.id)).toEqual(['id1']);
    expect(search('BUY').items.map((item) => item.id)).toEqual(['id1']);
    expect(search('牛奶').items.map((item) => item.id)).toEqual(['id2']);
    expect(search('%').items.map((item) => item.id)).toEqual(['id3']);
    expect(search('_').items.map((item) => item.id)).toEqual(['id4']);
    expect(search('äbc').items).toEqual([]);
    expect(search('Äbc').items.map((item) => item.id)).toEqual(['id5']);
    expect(search('ÄBC').items.map((item) => item.id)).toEqual(['id5']);
    expect(search('back\\slash').items.map((item) => item.id)).toEqual(['id5']);
    expect(search('done').total).toBe(1);
    repo.close();
  });
});

describe('todo repository: usedIds, idempotency and transactions', () => {
  it('keeps used ids reserved after hard delete', () => {
    const repo = new SqliteTodoRepository(':memory:');
    repo.initialize();
    expect(repo.reserveId('used-id-0000000000001')).toBe(true);
    expect(repo.reserveId('used-id-0000000000001')).toBe(false);
    repo.insertTodo(makeRecord({ id: 'used-id-0000000000001' }));
    expect(repo.deleteTodo('ownerA', 'used-id-0000000000001')).toBe(true);
    expect(repo.reserveId('used-id-0000000000001')).toBe(false);
    repo.close();
  });

  it('reads, writes and deletes idempotency records', () => {
    const repo = new SqliteTodoRepository(':memory:');
    repo.initialize();
    const now = 10000;
    repo.saveIdempotency({
      ownerId: 'ownerA',
      route: 'POST /api/todos',
      key: 'key-0001',
      fingerprint: 'fp',
      statusCode: 201,
      responseBody: '{"id":"x"}',
      createdAt: now,
      expiresAt: now + 86400000,
    });
    expect(repo.findIdempotency('ownerA', 'POST /api/todos', 'key-0001')?.responseBody).toBe('{"id":"x"}');
    expect(repo.findIdempotency('ownerB', 'POST /api/todos', 'key-0001')).toBeUndefined();
    expect(() =>
      repo.saveIdempotency({
        ownerId: 'ownerA',
        route: 'POST /api/todos',
        key: 'key-0001',
        fingerprint: 'fp2',
        statusCode: 201,
        responseBody: '{}',
        createdAt: now,
        expiresAt: now,
      }),
    ).toThrow();
    repo.deleteIdempotency('ownerA', 'POST /api/todos', 'key-0001');
    expect(repo.findIdempotency('ownerA', 'POST /api/todos', 'key-0001')).toBeUndefined();
    repo.close();
  });

  it('rolls back all writes when a transaction throws', () => {
    const repo = new SqliteTodoRepository(':memory:');
    repo.initialize();
    expect(() =>
      repo.runInTransaction(() => {
        repo.insertTodo(makeRecord({ id: 'rollback-id-000000000001' }));
        repo.saveIdempotency({
          ownerId: 'ownerA',
          route: 'POST /api/todos',
          key: 'key-roll',
          fingerprint: 'fp',
          statusCode: 201,
          responseBody: '{}',
          createdAt: 1,
          expiresAt: 2,
        });
        throw new Error('boom');
      }),
    ).toThrow('boom');
    expect(repo.countByOwner('ownerA')).toBe(0);
    expect(repo.findIdempotency('ownerA', 'POST /api/todos', 'key-roll')).toBeUndefined();
    repo.close();
  });
});
