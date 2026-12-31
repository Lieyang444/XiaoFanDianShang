import { describe, expect, it } from 'vitest';
import { SqliteTodoRepository } from '../../../src/todo/repository.js';
import type { CreateTodoInput, StoredTodo } from '../../../src/todo/types.js';

const input: CreateTodoInput = {
  title: 'task',
  description: '',
  dueDate: null,
  priority: 'medium',
};

const ROUTE = 'POST /api/todos';

function makeRepo(): SqliteTodoRepository {
  const repo = new SqliteTodoRepository(':memory:');
  repo.initialize();
  return repo;
}

function makeSeq(ids: string[]): () => string {
  let index = 0;
  return () => ids[Math.min(index++, ids.length - 1)] as string;
}

function toTodoJson(record: StoredTodo): string {
  return JSON.stringify({ id: record.id, title: record.title });
}

describe('todo repository: atomic create flow', () => {
  it('retries on the first id conflict and succeeds with a new id', () => {
    const repo = makeRepo();
    repo.reserveId('existing-id-0000000001');
    repo.insertTodo({
      id: 'existing-id-0000000001',
      ownerId: 'ownerA',
      title: 'old',
      description: '',
      dueDate: null,
      priority: 'medium',
      completed: false,
      createdAt: 1,
      updatedAt: 1,
      completedAt: null,
    });

    const result = repo.createTodoAtomically({
      ownerId: 'ownerA',
      route: ROUTE,
      input,
      now: 5000,
      generateId: makeSeq(['existing-id-0000000001', 'fresh-id-0000000000001']),
      maxRecords: 100,
      maxIdAttempts: 3,
      fingerprint: 'fp',
      ttlMs: 86400000,
      serialize: toTodoJson,
    });
    expect(result.status).toBe('created');
    if (result.status === 'created') {
      expect(result.todo.id).toBe('fresh-id-0000000000001');
      expect(result.todo.createdAt).toBe(5000);
      expect(result.todo.updatedAt).toBe(5000);
      expect(result.responseBody).toContain('fresh-id-0000000000001');
    }
    expect(repo.countByOwner('ownerA')).toBe(2);
    expect(repo.findById('ownerA', 'existing-id-0000000001')?.title).toBe('old');
    repo.close();
  });

  it('fails with id_conflict after 3 consecutive conflicts and never overwrites existing records', () => {
    const repo = makeRepo();
    repo.reserveId('existing-id-0000000001');
    repo.insertTodo({
      id: 'existing-id-0000000001',
      ownerId: 'ownerA',
      title: 'keep',
      description: '',
      dueDate: null,
      priority: 'medium',
      completed: false,
      createdAt: 1,
      updatedAt: 1,
      completedAt: null,
    });
    let calls = 0;
    const generateId = () => {
      calls += 1;
      return 'existing-id-0000000001';
    };
    const result = repo.createTodoAtomically({
      ownerId: 'ownerA',
      route: ROUTE,
      input,
      now: 5000,
      generateId,
      maxRecords: 100,
      maxIdAttempts: 3,
      fingerprint: 'fp',
      ttlMs: 86400000,
      serialize: toTodoJson,
    });
    expect(result).toEqual({ status: 'id_conflict' });
    expect(calls).toBe(3);
    expect(repo.countByOwner('ownerA')).toBe(1);
    expect(repo.findById('ownerA', 'existing-id-0000000001')?.title).toBe('keep');
    repo.close();
  });

  it('rejects reusing the id of a deleted record', () => {
    const repo = makeRepo();
    const first = repo.createTodoAtomically({
      ownerId: 'ownerA',
      route: ROUTE,
      input,
      now: 1000,
      generateId: () => 'reusable-id-00000000001',
      maxRecords: 100,
      maxIdAttempts: 3,
      fingerprint: 'fp',
      ttlMs: 86400000,
      serialize: toTodoJson,
    });
    expect(first.status).toBe('created');
    expect(repo.deleteTodo('ownerA', 'reusable-id-00000000001')).toBe(true);

    const second = repo.createTodoAtomically({
      ownerId: 'ownerA',
      route: ROUTE,
      input,
      now: 2000,
      generateId: makeSeq(['reusable-id-00000000001', 'second-id-000000000001']),
      maxRecords: 100,
      maxIdAttempts: 3,
      fingerprint: 'fp',
      ttlMs: 86400000,
      serialize: toTodoJson,
    });
    expect(second.status).toBe('created');
    if (second.status === 'created') {
      expect(second.todo.id).toBe('second-id-000000000001');
    }
    repo.close();
  });

  it('enforces quota atomically and releases quota on delete', () => {
    const repo = makeRepo();
    const create = (id: string, now: number, maxRecords = 2) =>
      repo.createTodoAtomically({
        ownerId: 'ownerA',
        route: ROUTE,
        input,
        now,
        generateId: () => id,
        maxRecords,
        maxIdAttempts: 3,
        fingerprint: 'fp',
        ttlMs: 86400000,
        serialize: toTodoJson,
      });
    expect(create('quota-id-0000000000001', 1000).status).toBe('created');
    expect(create('quota-id-0000000000002', 1001).status).toBe('created');
    expect(create('quota-id-0000000000003', 1002)).toEqual({ status: 'quota_exceeded' });
    expect(repo.countByOwner('ownerA')).toBe(2);
    expect(repo.deleteTodo('ownerA', 'quota-id-0000000000001')).toBe(true);
    expect(create('quota-id-0000000000003', 1003).status).toBe('created');
    expect(repo.countByOwner('ownerA')).toBe(2);
    repo.close();
  });

  it('binds idempotency record in the same transaction, replays, conflicts and expires', () => {
    const repo = makeRepo();
    const params = {
      ownerId: 'ownerA',
      route: ROUTE,
      input,
      now: 10000,
      generateId: () => 'idem-id-00000000000001',
      maxRecords: 2,
      maxIdAttempts: 3,
      fingerprint: 'fp-1',
      idempotencyKey: 'key-0001',
      ttlMs: 1000,
      serialize: toTodoJson,
    };
    const created = repo.createTodoAtomically(params);
    expect(created.status).toBe('created');
    const stored = repo.findIdempotency('ownerA', ROUTE, 'key-0001');
    expect(stored?.statusCode).toBe(201);
    expect(stored?.expiresAt).toBe(11000);

    const replay = repo.createTodoAtomically({
      ...params,
      now: 10500,
      generateId: () => 'should-not-be-used-0001',
    });
    expect(replay.status).toBe('replayed');
    if (replay.status === 'replayed' && created.status === 'created') {
      expect(replay.responseBody).toBe(created.responseBody);
    }
    expect(repo.countByOwner('ownerA')).toBe(1);

    const conflict = repo.createTodoAtomically({
      ...params,
      now: 10500,
      fingerprint: 'fp-2',
    });
    expect(conflict).toEqual({ status: 'idempotency_conflict' });
    expect(repo.countByOwner('ownerA')).toBe(1);

    const expired = repo.createTodoAtomically({
      ...params,
      now: 12000,
      generateId: () => 'idem-id-00000000000002',
    });
    expect(expired.status).toBe('created');
    if (expired.status === 'created') {
      expect(expired.todo.id).toBe('idem-id-00000000000002');
    }
    expect(repo.countByOwner('ownerA')).toBe(2);
    expect(repo.findIdempotency('ownerA', ROUTE, 'key-0001')?.fingerprint).toBe('fp-1');
    repo.close();
  });

  it('replays a bound key even when quota is already reached', () => {
    const repo = makeRepo();
    const params = {
      ownerId: 'ownerA',
      route: ROUTE,
      input,
      now: 1000,
      generateId: () => 'idem-quota-00000000001',
      maxRecords: 1,
      maxIdAttempts: 3,
      fingerprint: 'fp',
      idempotencyKey: 'key-quota-1',
      ttlMs: 86400000,
      serialize: toTodoJson,
    };
    expect(repo.createTodoAtomically(params).status).toBe('created');
    const replay = repo.createTodoAtomically({
      ...params,
      now: 1500,
      generateId: () => 'another-id-000000000001',
    });
    expect(replay.status).toBe('replayed');
    expect(repo.countByOwner('ownerA')).toBe(1);
    repo.close();
  });

  it('rolls back todos, usedIds and idempotency record together when saving idempotency fails', () => {
    const repo = makeRepo();
    const original = repo.saveIdempotency.bind(repo);
    repo.saveIdempotency = () => {
      throw new Error('storage write failed');
    };
    expect(() =>
      repo.createTodoAtomically({
        ownerId: 'ownerA',
        route: ROUTE,
        input,
        now: 1000,
        generateId: () => 'rollback-create-00000001',
        maxRecords: 10,
        maxIdAttempts: 3,
        fingerprint: 'fp',
        idempotencyKey: 'key-rollback',
        ttlMs: 86400000,
        serialize: toTodoJson,
      }),
    ).toThrow('storage write failed');
    expect(repo.countByOwner('ownerA')).toBe(0);
    expect(repo.findIdempotency('ownerA', ROUTE, 'key-rollback')).toBeUndefined();
    expect(repo.reserveId('rollback-create-00000001')).toBe(true);

    repo.saveIdempotency = original;
    const retry = repo.createTodoAtomically({
      ownerId: 'ownerA',
      route: ROUTE,
      input,
      now: 1000,
      generateId: () => 'rollback-create-00000002',
      maxRecords: 10,
      maxIdAttempts: 3,
      fingerprint: 'fp',
      idempotencyKey: 'key-rollback',
      ttlMs: 86400000,
      serialize: toTodoJson,
    });
    expect(retry.status).toBe('created');
    repo.close();
  });
});
