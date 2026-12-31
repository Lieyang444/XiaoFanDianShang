import { describe, expect, it } from 'vitest';
import { AppError } from '../../../src/todo/errors.js';
import { loadConfig } from '../../../src/todo/config.js';
import { SqliteTodoRepository } from '../../../src/todo/repository.js';
import { TodoService } from '../../../src/todo/service.js';
import type { Clock } from '../../../src/todo/clock.js';
import type { IdGenerator } from '../../../src/todo/id-generator.js';
import type { ConfigOverrides } from '../../../src/todo/types.js';

function makeClock(start = 1700000000000): Clock & { set(ms: number): void; advance(ms: number): void } {
  let current = start;
  return {
    now: () => current,
    set(ms: number) {
      current = ms;
    },
    advance(ms: number) {
      current += ms;
    },
  };
}

function makeIds(prefix = 'idem'): IdGenerator {
  let counter = 0;
  return {
    next: () => {
      counter += 1;
      return `${prefix}-${String(counter).padStart(18, '0')}`;
    },
  };
}

function makeService(options: {
  clock?: ReturnType<typeof makeClock>;
  ids?: IdGenerator;
  overrides?: ConfigOverrides;
  beforeIdempotentCreate?: (key: string) => Promise<void>;
  repository?: SqliteTodoRepository;
} = {}) {
  const clock = options.clock ?? makeClock();
  const repository = options.repository ?? new SqliteTodoRepository(':memory:');
  if (options.repository === undefined) repository.initialize();
  const config = loadConfig({
    env: {} as NodeJS.ProcessEnv,
    overrides: {
      rateLimit: { readPerMinute: 100000, writePerMinute: 10000 },
      ...options.overrides,
    },
  });
  const service = new TodoService({
    repository,
    clock,
    idGenerator: options.ids ?? makeIds(),
    config,
    ...(options.beforeIdempotentCreate !== undefined
      ? { beforeIdempotentCreate: options.beforeIdempotentCreate }
      : {}),
  });
  return { service, repository, clock, config };
}

async function rejectsWith(fn: () => Promise<unknown>): Promise<AppError> {
  try {
    await fn();
  } catch (error) {
    expect(error).toBeInstanceOf(AppError);
    return error as AppError;
  }
  throw new Error('expected promise to reject with AppError');
}

describe('todo service: POST idempotency (S16)', () => {
  it('S16 replays identical and semantically equivalent requests without new records', async () => {
    const { service } = makeService();
    const r1 = await service.create('ownerA', { title: '幂等任务' }, 'key-0001');
    expect(service.list('ownerA', []).total).toBe(1);

    const replay1 = await service.create('ownerA', { title: '幂等任务' }, 'key-0001');
    expect(replay1).toEqual(r1);
    expect(service.list('ownerA', []).total).toBe(1);

    const equivalent = await service.create(
      'ownerA',
      { title: '幂等任务', description: '', dueDate: null, priority: 'medium' },
      'key-0001',
    );
    expect(equivalent).toEqual(r1);
    expect(service.list('ownerA', []).total).toBe(1);
  });

  it('S16 concurrent requests with the same new key create exactly one record', async () => {
    const { service } = makeService();
    const before = await service.create('ownerA', { title: 'seed' }, 'key-0001');
    expect(before.id).toBeTruthy();
    const [one, two] = await Promise.all([
      service.create('ownerA', { title: '幂等任务' }, 'key-0002'),
      service.create('ownerA', { title: '幂等任务' }, 'key-0002'),
    ]);
    expect(one.id).toBe(two.id);
    expect(service.list('ownerA', []).total).toBe(2);
  });

  it('S16 expires the binding after 24h + 1s and creates a new record', async () => {
    const clock = makeClock();
    const { service } = makeService({ clock });
    const r1 = await service.create('ownerA', { title: '幂等任务' }, 'key-0001');
    expect(service.list('ownerA', []).total).toBe(1);
    clock.advance(86400000 + 1000);
    const r2 = await service.create('ownerA', { title: '幂等任务' }, 'key-0001');
    expect(r2.id).not.toBe(r1.id);
    expect(r2.createdAt).not.toBe(r1.createdAt);
    expect(service.list('ownerA', []).total).toBe(2);
  });
});

describe('todo service: idempotency failures and scoping (E14)', () => {
  it('E14 rejects invalid Idempotency-Key values with 400 and does not bind keys', async () => {
    const { service, repository } = makeService();
    const invalidKeys = ['short', 'a'.repeat(129), 'has space', 'bad!key!!', 'ключ-00001'];
    for (const key of invalidKeys) {
      const error = await rejectsWith(() => service.create('ownerA', { title: 't' }, key));
      expect(error.status).toBe(400);
      expect(error.code).toBe('INVALID_REQUEST');
      expect(error.fieldErrors?._request).toBeTruthy();
    }
    expect(service.list('ownerA', []).total).toBe(0);
    expect(repository.findIdempotency('ownerA', 'POST /api/todos', 'short')).toBeUndefined();
  });

  it('E14 returns 409 IDEMPOTENCY_CONFLICT for a different normalized payload', async () => {
    const { service } = makeService();
    const r1 = await service.create('ownerA', { title: '幂等任务' }, 'key-0001');
    const error = await rejectsWith(() =>
      service.create('ownerA', { title: '另一个任务' }, 'key-0001'),
    );
    expect(error.status).toBe(409);
    expect(error.code).toBe('IDEMPOTENCY_CONFLICT');
    expect(error.fieldErrors).toBeUndefined();
    expect(service.list('ownerA', []).total).toBe(1);
    expect(service.get('ownerA', r1.id)).toEqual(r1);
  });

  it('E14 scopes keys per owner so ownerB can reuse the same key independently', async () => {
    const { service } = makeService();
    const a = await service.create('ownerA', { title: '幂等任务' }, 'key-0001');
    const b = await service.create('ownerB', { title: '幂等任务' }, 'key-0001');
    expect(b.id).not.toBe(a.id);
    expect(service.list('ownerA', []).total).toBe(1);
    expect(service.list('ownerB', []).total).toBe(1);
    expect(service.get('ownerA', a.id)).toEqual(a);
    expect(service.get('ownerB', b.id)).toEqual(b);
  });

  it('E14 returns 409 IDEMPOTENCY_IN_PROGRESS on wait timeout, then replays after success', async () => {
    let release!: () => void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    let hookCalls = 0;
    const { service } = makeService({
      overrides: { idempotency: { inProgressWaitMs: 50, ttlMs: 86400000 } },
      beforeIdempotentCreate: async () => {
        hookCalls += 1;
        if (hookCalls === 1) await gate;
      },
    });
    const firstPromise = service.create('ownerA', { title: '慢任务' }, 'key-slow');
    const second = await rejectsWith(() =>
      service.create('ownerA', { title: '慢任务' }, 'key-slow'),
    );
    expect(second.status).toBe(409);
    expect(second.code).toBe('IDEMPOTENCY_IN_PROGRESS');
    expect(second.fieldErrors).toBeUndefined();
    expect(service.list('ownerA', []).total).toBe(0);

    release();
    const first = await firstPromise;
    expect(service.list('ownerA', []).total).toBe(1);
    const replay = await service.create('ownerA', { title: '慢任务' }, 'key-slow');
    expect(replay).toEqual(first);
    expect(service.list('ownerA', []).total).toBe(1);
  });

  it('does not bind the key when creation fails and allows a successful retry', async () => {
    const repository = new SqliteTodoRepository(':memory:');
    repository.initialize();
    const original = repository.saveIdempotency.bind(repository);
    let failures = 1;
    repository.saveIdempotency = (record) => {
      if (failures > 0) {
        failures -= 1;
        throw new Error('storage write failed');
      }
      original(record);
    };
    const { service } = makeService({ repository, overrides: { quota: { maxRecords: 10 } } });
    await expect(service.create('ownerA', { title: '重试任务' }, 'key-retry-1')).rejects.toThrow(
      'storage write failed',
    );
    expect(repository.findIdempotency('ownerA', 'POST /api/todos', 'key-retry-1')).toBeUndefined();
    expect(service.list('ownerA', []).total).toBe(0);
    const retried = await service.create('ownerA', { title: '重试任务' }, 'key-retry-1');
    expect(retried.title).toBe('重试任务');
    expect(service.list('ownerA', []).total).toBe(1);
    const replay = await service.create('ownerA', { title: '重试任务' }, 'key-retry-1');
    expect(replay).toEqual(retried);
    expect(service.list('ownerA', []).total).toBe(1);
  });
});

describe('todo service: quota boundaries with idempotency (E16)', () => {
  it('E16 enforces quota, validates before quota, releases on delete and replays at quota', async () => {
    const { service } = makeService({ overrides: { quota: { maxRecords: 2 } } });
    const a = await service.create('ownerA', { title: 'A' }, 'key-keep-1');
    const b = await service.create('ownerA', { title: 'B' });
    service.update('ownerA', b.id, { completed: true });
    expect(service.list('ownerA', []).total).toBe(2);

    const quotaError = await rejectsWith(() => service.create('ownerA', { title: 'new' }));
    expect(quotaError.status).toBe(409);
    expect(quotaError.code).toBe('QUOTA_EXCEEDED');
    expect(quotaError.fieldErrors).toBeUndefined();
    expect(service.list('ownerA', []).total).toBe(2);

    const validationError = await service.create('ownerA', { title: '' }).catch((e: unknown) => e);
    expect(validationError).toBeInstanceOf(AppError);
    expect((validationError as AppError).status).toBe(400);
    expect((validationError as AppError).code).toBe('INVALID_REQUEST');

    const replayAtQuota = await service.create('ownerA', { title: 'A' }, 'key-keep-1');
    expect(replayAtQuota).toEqual(a);
    expect(service.list('ownerA', []).total).toBe(2);

    service.remove('ownerA', b.id);
    const created = await service.create('ownerA', { title: 'new' });
    expect(created.id).not.toBe(a.id);
    expect(service.list('ownerA', []).total).toBe(2);
  });

  it('E16 allows only one of two concurrent creates when one quota slot remains', async () => {
    const { service } = makeService({ overrides: { quota: { maxRecords: 2 } } });
    await service.create('ownerA', { title: 'seed' });
    const results = await Promise.allSettled([
      service.create('ownerA', { title: 'one' }),
      service.create('ownerA', { title: 'two' }),
    ]);
    const fulfilled = results.filter((result) => result.status === 'fulfilled');
    const rejected = results.filter((result) => result.status === 'rejected');
    expect(fulfilled).toHaveLength(1);
    expect(rejected).toHaveLength(1);
    const reason = (rejected[0] as PromiseRejectedResult).reason as AppError;
    expect(reason).toBeInstanceOf(AppError);
    expect(reason.status).toBe(409);
    expect(reason.code).toBe('QUOTA_EXCEEDED');
    expect(service.list('ownerA', []).total).toBe(2);
  });

  it('E16 keeps quota isolated per owner', async () => {
    const { service } = makeService({ overrides: { quota: { maxRecords: 1 } } });
    await service.create('ownerA', { title: 'A' });
    await expect(service.create('ownerA', { title: 'A2' })).rejects.toMatchObject({
      code: 'QUOTA_EXCEEDED',
    });
    const b = await service.create('ownerB', { title: 'B' });
    expect(b.title).toBe('B');
    expect(service.list('ownerB', []).total).toBe(1);
  });
});
