import { describe, expect, it } from 'vitest';
import { AppError } from '../../../src/todo/errors.js';
import { loadConfig } from '../../../src/todo/config.js';
import { SqliteTodoRepository } from '../../../src/todo/repository.js';
import { TodoService } from '../../../src/todo/service.js';
import type { Clock } from '../../../src/todo/clock.js';
import type { IdGenerator } from '../../../src/todo/id-generator.js';
import type { Todo } from '../../../src/todo/types.js';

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

function makeIds(): IdGenerator {
  let counter = 0;
  return {
    next: () => {
      counter += 1;
      return `svc-id-${String(counter).padStart(16, '0')}`;
    },
  };
}

function makeService(overrides: { clock?: ReturnType<typeof makeClock>; ids?: IdGenerator } = {}) {
  const clock = overrides.clock ?? makeClock();
  const repository = new SqliteTodoRepository(':memory:');
  repository.initialize();
  const config = loadConfig({
    env: {} as NodeJS.ProcessEnv,
    overrides: { rateLimit: { readPerMinute: 100000, writePerMinute: 10000 }, quota: { maxRecords: 10000 } },
  });
  const service = new TodoService({
    repository,
    clock,
    idGenerator: overrides.ids ?? makeIds(),
    config,
  });
  return { service, repository, clock, config };
}

function expectAppError(fn: () => unknown, status: number, code: string): AppError {
  try {
    fn();
  } catch (error) {
    expect(error).toBeInstanceOf(AppError);
    const appError = error as AppError;
    expect(appError.status).toBe(status);
    expect(appError.code).toBe(code);
    return appError;
  }
  throw new Error('expected function to throw AppError');
}

const TD_FIELDS = ['completed', 'completedAt', 'createdAt', 'description', 'dueDate', 'id', 'priority', 'title', 'updatedAt'];

describe('todo service: create and get (S1, S2, S8, S18)', () => {
  it('S1 creates with defaults, trims title and returns consistent get', async () => {
    const { service, clock } = makeService();
    const created = await service.create('ownerA', { title: '  买牛奶  ' });
    expect(created.title).toBe('买牛奶');
    expect(created.description).toBe('');
    expect(created.dueDate).toBeNull();
    expect(created.priority).toBe('medium');
    expect(created.completed).toBe(false);
    expect(created.completedAt).toBeNull();
    expect(created.createdAt).toBe(new Date(clock.now()).toISOString());
    expect(created.updatedAt).toBe(created.createdAt);
    expect(created.id).toMatch(/^[A-Za-z0-9_-]{22,64}$/);
    const fetched = service.get('ownerA', created.id);
    expect(fetched).toEqual(created);
  });

  it('S8 returns exactly the nine Todo fields', async () => {
    const { service } = makeService();
    const created = await service.create('ownerA', { title: 't' });
    expect(Object.keys(service.get('ownerA', created.id)).sort()).toEqual(TD_FIELDS);
    expect(Object.keys(created).sort()).toEqual(TD_FIELDS);
  });

  it('S2 accepts unicode boundaries, full fields and duplicate titles', async () => {
    const { service } = makeService();
    const title = 'a'.repeat(99) + '😀';
    const description = '字'.repeat(999) + '😀';
    const first = await service.create('ownerA', {
      title,
      description,
      dueDate: '2028-02-29',
      priority: 'high',
    });
    expect(first.title).toBe(title);
    expect(first.description).toBe(description);
    expect(first.dueDate).toBe('2028-02-29');
    expect(first.priority).toBe('high');
    const second = await service.create('ownerA', { title });
    expect(second.id).not.toBe(first.id);
    expect(service.get('ownerA', second.id).title).toBe(title);
    const list = service.list('ownerA', []);
    expect(list.total).toBe(2);
  });

  it('S18 accepts historical dueDate and clears description via whitespace patch', async () => {
    const { service, clock } = makeService();
    const created = await service.create('ownerA', { title: '历史任务', dueDate: '2020-01-01' });
    expect(created.dueDate).toBe('2020-01-01');
    const seeded = await service.create('ownerA', {
      title: 'Read',
      description: 'ÄBC',
      dueDate: '2027-01-01',
    });
    expect(service.list('ownerA', [['keyword', 'read']]).items.map((i) => i.id)).toContain(seeded.id);
    expect(service.list('ownerA', [['keyword', 'äbc']]).items.map((i) => i.id)).not.toContain(seeded.id);
    expect(service.list('ownerA', [['keyword', 'Äbc']]).items.map((i) => i.id)).toContain(seeded.id);
    const before = service.get('ownerA', seeded.id).updatedAt;
    clock.advance(1000);
    const updated = service.update('ownerA', seeded.id, { description: ' \t\n ' });
    expect(updated.description).toBe('');
    expect(updated.title).toBe('Read');
    expect(updated.dueDate).toBe('2027-01-01');
    expect(updated.updatedAt > before).toBe(true);
  });

  it('creates with same timestamp for several records and keeps independent ids', async () => {
    const { service } = makeService();
    const a = await service.create('ownerA', { title: 'a' });
    const b = await service.create('ownerA', { title: 'b' });
    expect(a.id).not.toBe(b.id);
    expect(a.createdAt).toBe(b.createdAt);
  });
});

describe('todo service: list sorting, filtering and pagination (S3-S7, S17)', () => {
  async function seed() {
    const ctx = makeService();
    const { service, clock } = ctx;
    clock.set(1700000000000);
    const x = await service.create('ownerA', { title: 'X', description: 'first' });
    clock.set(1700000001000);
    const y = await service.create('ownerA', { title: 'Y' });
    const z = await service.create('ownerA', { title: 'Z' });
    const other = await service.create('ownerB', { title: 'B1' });
    return { ...ctx, x, y, z, other };
  }

  it('S3 returns empty list for owner with no todos and private totals', async () => {
    const { service } = makeService();
    await service.create('ownerB', { title: 'b1' });
    await service.create('ownerB', { title: 'b2' });
    const list = service.list('ownerA', []);
    expect(list).toEqual({ items: [], page: 1, pageSize: 20, total: 0, totalPages: 0 });
  });

  it('S4 sorts createdAt DESC then id DESC and paginates', async () => {
    const { service } = makeService();
    const clock = makeClock(1700000000000);
    const ctx = makeService({ clock });
    clock.set(1700000000000);
    const x = await ctx.service.create('ownerA', { title: 'X' });
    clock.set(1700000001000);
    const y = await ctx.service.create('ownerA', { title: 'Y' });
    const z = await ctx.service.create('ownerA', { title: 'Z' });
    expect(y.id < z.id).toBe(true);
    const list = ctx.service.list('ownerA', []);
    expect(list.items.map((i) => i.id)).toEqual([z.id, y.id, x.id]);
    expect(list).toMatchObject({ page: 1, pageSize: 20, total: 3, totalPages: 1 });
    const page2 = ctx.service.list('ownerA', [
      ['page', '2'],
      ['pageSize', '2'],
    ]);
    expect(page2.items.map((i) => i.id)).toEqual([x.id]);
    expect(page2).toMatchObject({ page: 2, pageSize: 2, total: 3, totalPages: 2 });
    expect(service).toBeDefined();
  });

  it('S5 out-of-range page returns empty items with echoed paging', async () => {
    const { service } = await seed();
    const result = await service.list('ownerA', [
      ['page', '9'],
      ['pageSize', '2'],
    ]);
    expect(result).toEqual({ items: [], page: 9, pageSize: 2, total: 3, totalPages: 2 });
  });

  it('S6 filters by status and keyword within owner scope', async () => {
    const { service, clock } = makeService();
    const a = await service.create('ownerA', { title: 'Buy Milk', description: 'from supermarket' });
    clock.advance(1000);
    const b = await service.create('ownerA', { title: '读一本书', description: '买牛奶后阅读' });
    service.update('ownerA', b.id, { completed: true });
    const c = await service.create('ownerA', { title: '100% done', description: '' });
    const d = await service.create('ownerB', { title: 'Buy Milk' });
    expect(d.id).toBeTruthy();

    const buyActive = service.list('ownerA', [
      ['status', 'active'],
      ['keyword', 'buy'],
    ]);
    expect(buyActive.items.map((i) => i.id)).toEqual([a.id]);
    expect(buyActive.total).toBe(1);

    const cjk = service.list('ownerA', [
      ['status', 'all'],
      ['keyword', '牛奶'],
    ]);
    expect(cjk.items.map((i) => i.id)).toEqual([b.id]);

    const completed = service.list('ownerA', [['status', 'completed']]);
    expect(completed.items.map((i) => i.id)).toEqual([b.id]);
    expect(completed.total).toBe(1);

    const active = service.list('ownerA', [['status', 'active']]);
    expect(active.items.map((i) => i.id).sort()).toEqual([a.id, c.id].sort());
    expect(active.total).toBe(2);
  });

  it('S7 handles blank keyword, literal wildcards and ASCII case folding', async () => {
    const { service, clock } = makeService();
    const a = await service.create('ownerA', { title: 'Buy Milk', description: 'from supermarket' });
    clock.advance(1000);
    const b = await service.create('ownerA', { title: '读一本书', description: '买牛奶后阅读' });
    service.update('ownerA', b.id, { completed: true });
    const c = await service.create('ownerA', { title: '100% done', description: '' });
    await service.create('ownerB', { title: 'Buy Milk' });

    expect(service.list('ownerA', [['keyword', '   ']]).total).toBe(3);
    expect(service.list('ownerA', [['keyword', '%']]).items.map((i) => i.id)).toEqual([c.id]);
    expect(service.list('ownerA', [['keyword', '_']]).items).toEqual([]);
    expect(service.list('ownerA', [['keyword', 'BUY']]).items.map((i) => i.id)).toEqual([a.id]);
  });

  it('S17 accepts upper bounds for page, pageSize and 50-codepoint keyword', async () => {
    const { service } = makeService();
    const longTitle = 'k'.repeat(50);
    const a = await service.create('ownerA', { title: longTitle });
    await service.create('ownerA', { title: 'other' });
    await service.create('ownerB', { title: longTitle });
    const first = service.list('ownerA', [
      ['page', '1000000'],
      ['pageSize', '100'],
      ['keyword', longTitle],
    ]);
    expect(first).toEqual({ items: [], page: 1000000, pageSize: 100, total: 1, totalPages: 1 });
    const second = service.list('ownerA', [
      ['pageSize', '100'],
      ['keyword', longTitle],
    ]);
    expect(second).toEqual({
      items: [expect.objectContaining({ id: a.id })],
      page: 1,
      pageSize: 100,
      total: 1,
      totalPages: 1,
    });
    const third = service.list('ownerA', [
      ['page', '1000000'],
      ['pageSize', '100'],
    ]);
    expect(third).toMatchObject({ page: 1000000, pageSize: 100, total: 2, totalPages: 1, items: [] });
  });

  it('rejects invalid list query params with 400', () => {
    const { service } = makeService();
    const error = expectAppError(
      () => service.list('ownerA', [['page', '0']]),
      400,
      'INVALID_REQUEST',
    );
    expect(error.fieldErrors?.page).toBeTruthy();
  });
});

describe('todo service: update semantics (S9, S10, S11)', () => {
  it('S9 partially updates fields, clears dueDate, bumps updatedAt monotonically', async () => {
    const clock = makeClock(1700000000000);
    const { service } = makeService({ clock });
    const created = await service.create('ownerA', {
      title: 'Buy Milk',
      description: '2L',
      dueDate: '2027-01-01',
      priority: 'medium',
    });
    clock.advance(5000);
    const updated = service.update('ownerA', created.id, {
      title: '  Buy Oat Milk  ',
      priority: 'high',
      dueDate: null,
    });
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
    expect(updated.updatedAt > created.updatedAt).toBe(true);
    expect(service.get('ownerA', created.id)).toEqual(updated);
  });

  it('S10 transitions completed state and keeps completedAt invariants', async () => {
    const clock = makeClock(1700000000000);
    const { service } = makeService({ clock });
    const created = await service.create('ownerA', { title: 'A', description: 'd', priority: 'low' });
    clock.advance(1000);
    const done = service.update('ownerA', created.id, { completed: true });
    expect(done.completed).toBe(true);
    expect(done.completedAt).toBe(done.updatedAt);
    expect(done.updatedAt > created.updatedAt).toBe(true);
    expect(done.createdAt <= (done.completedAt as string)).toBe(true);
    expect((done.completedAt as string) <= done.updatedAt).toBe(true);
    expect(done).toMatchObject({ title: 'A', description: 'd', priority: 'low', dueDate: null });

    clock.advance(1000);
    const undone = service.update('ownerA', created.id, { completed: false });
    expect(undone.completed).toBe(false);
    expect(undone.completedAt).toBeNull();
    expect(undone.updatedAt > done.updatedAt).toBe(true);
    expect(undone).toMatchObject({ title: 'A', description: 'd', priority: 'low', dueDate: null });
  });

  it('S11 treats no-change updates as idempotent without bumping updatedAt/completedAt', async () => {
    const clock = makeClock(1700000000000);
    const { service } = makeService({ clock });
    const a = await service.create('ownerA', { title: 'Buy Milk' });
    const b = await service.create('ownerA', { title: 'B' });
    clock.advance(1000);
    const bDone = service.update('ownerA', b.id, { completed: true });
    clock.advance(1000);
    const aSame = service.update('ownerA', a.id, { title: 'Buy Milk', completed: false });
    expect(aSame).toEqual(a);
    const bSame = service.update('ownerA', b.id, { completed: true });
    expect(bSame).toEqual(bDone);
  });

  it('keeps updatedAt strictly increasing even when the clock is fixed', async () => {
    const clock = makeClock(1700000000000);
    const { service } = makeService({ clock });
    const created = await service.create('ownerA', { title: 't' });
    const first = service.update('ownerA', created.id, { title: 't1' });
    const second = service.update('ownerA', created.id, { title: 't2' });
    const third = service.update('ownerA', created.id, { description: 'd' });
    expect(Date.parse(first.updatedAt)).toBeGreaterThan(Date.parse(created.updatedAt));
    expect(Date.parse(second.updatedAt)).toBeGreaterThan(Date.parse(first.updatedAt));
    expect(Date.parse(third.updatedAt)).toBeGreaterThan(Date.parse(second.updatedAt));
    expect(first.updatedAt).toBe(new Date(1700000000001).toISOString());
    expect(second.updatedAt).toBe(new Date(1700000000002).toISOString());
  });

  it('only applies fields present in the patch', async () => {
    const { service } = makeService();
    const created = await service.create('ownerA', {
      title: 'T',
      description: 'D',
      dueDate: '2028-01-01',
      priority: 'low',
    });
    const updated = service.update('ownerA', created.id, { priority: 'high' });
    expect(updated).toMatchObject({ title: 'T', description: 'D', dueDate: '2028-01-01', priority: 'high' });
  });
});

describe('todo service: delete (S12, S13)', () => {
  it('S12 hard-deletes active todo and hides it everywhere', async () => {
    const { service, clock } = makeService();
    const a = await service.create('ownerA', { title: 'A' });
    clock.advance(1000);
    const b = await service.create('ownerA', { title: 'B' });
    service.remove('ownerA', a.id);
    expect(service.list('ownerA', []).total).toBe(1);
    expect(service.list('ownerA', []).items.map((i) => i.id)).toEqual([b.id]);
    for (const action of [
      () => service.get('ownerA', a.id),
      () => service.update('ownerA', a.id, { title: 'x' }),
      () => service.remove('ownerA', a.id),
    ]) {
      expectAppError(action, 404, 'TODO_NOT_FOUND');
    }
  });

  it('S13 hard-deletes completed todo', async () => {
    const { service } = makeService();
    const b = await service.create('ownerA', { title: 'B' });
    service.update('ownerA', b.id, { completed: true });
    service.remove('ownerA', b.id);
    expect(service.list('ownerA', [['status', 'completed']]).total).toBe(0);
    expectAppError(() => service.get('ownerA', b.id), 404, 'TODO_NOT_FOUND');
  });
});

describe('todo service: owner isolation and validation side effects (E2, E4, E5, E9, E10)', () => {
  it('E2 hides other owners records with uniform 404 and does not mutate data', async () => {
    const { service } = makeService();
    const a = await service.create('ownerA', { title: 'A' });
    const b = await service.create('ownerB', { title: 'B' });
    const snapshotA = service.get('ownerA', a.id);
    const snapshotB = service.get('ownerB', b.id);
    for (const id of [a.id]) {
      expectAppError(() => service.get('ownerB', id), 404, 'TODO_NOT_FOUND');
      expectAppError(() => service.update('ownerB', id, { title: 'hack' }), 404, 'TODO_NOT_FOUND');
      expectAppError(() => service.remove('ownerB', id), 404, 'TODO_NOT_FOUND');
    }
    expectAppError(() => service.get('ownerA', 'bad id!'), 404, 'TODO_NOT_FOUND');
    expectAppError(() => service.get('ownerA', 'a'.repeat(21)), 404, 'TODO_NOT_FOUND');
    expectAppError(() => service.get('ownerA', 'a'.repeat(65)), 404, 'TODO_NOT_FOUND');
    expect(service.get('ownerA', a.id)).toEqual(snapshotA);
    expect(service.get('ownerB', b.id)).toEqual(snapshotB);
  });

  it('E4/E5 create validation failures return 400 and do not create records', async () => {
    const { service } = makeService();
    const valid = await service.create('ownerA', { title: 'ok' });
    const cases: Array<Record<string, unknown>> = [
      { title: '' },
      { title: '   ' },
      { title: '　　' },
      { title: 'a'.repeat(100) + '😀' },
      { title: 'a\nb' },
      { title: '\u200b' },
      { title: null },
      { title: 'ok', description: '字'.repeat(1000) + '😀' },
      { title: 'ok', description: null },
      { title: 'ok', description: 'a\u0000b' },
      { title: 'ok', dueDate: '2026-02-30' },
      { title: 'ok', dueDate: '2027-02-29' },
      { title: 'ok', dueDate: '0999-12-31' },
      { title: 'ok', dueDate: '' },
      { title: 'ok', priority: 'urgent' },
      { title: 'ok', priority: 'HIGH' },
      { title: 'ok', completed: true },
    ];
    for (const body of cases) {
      const error = await service.create('ownerA', body).catch((e: unknown) => e);
      expect(error).toBeInstanceOf(AppError);
      const appError = error as AppError;
      expect(appError.status).toBe(400);
      expect(appError.code).toBe('INVALID_REQUEST');
      expect(Object.keys(appError.fieldErrors ?? {}).length).toBeGreaterThan(0);
    }
    expect(service.list('ownerA', []).total).toBe(1);
    expect(service.get('ownerA', valid.id)).toEqual(valid);
  });

  it('E9 rejects read-only/unknown fields on create and PATCH and empty patch', async () => {
    const { service } = makeService();
    const a = await service.create('ownerA', { title: 'A' });
    const before = service.get('ownerA', a.id);
    const createError = await service.create('ownerA', { title: 'ok', id: 'x', completed: true }).catch((e: unknown) => e);
    expect(createError).toBeInstanceOf(AppError);
    expect((createError as AppError).fieldErrors?.id).toBeTruthy();
    expect((createError as AppError).fieldErrors?.completed).toBeTruthy();

    for (const body of [
      {},
      { id: 'x' },
      { createdAt: '2026-01-01T00:00:00.000Z' },
      { updatedAt: '2026-01-01T00:00:00.000Z' },
      { completedAt: '2026-01-01T00:00:00.000Z' },
      { ownerId: 'ownerB' },
      { userId: 'ownerB' },
      { due_date: '2027-01-01' },
      { page_size: 10 },
      { extraField: 1 },
    ]) {
      const error = expectAppError(() => service.update('ownerA', a.id, body), 400, 'INVALID_REQUEST');
      expect(Object.keys(error.fieldErrors ?? {}).length).toBeGreaterThan(0);
    }
    expect(service.get('ownerA', a.id)).toEqual(before);
    expect(service.list('ownerA', []).total).toBe(1);
  });

  it('E10 invalid patch is atomic and reports all invalid fields', async () => {
    const { service } = makeService();
    const a = await service.create('ownerA', { title: 'A', description: 'D', priority: 'low' });
    const before = service.get('ownerA', a.id);
    const error = expectAppError(
      () =>
        service.update('ownerA', a.id, {
          title: '合法标题',
          priority: 'urgent',
        }),
      400,
      'INVALID_REQUEST',
    );
    expect(Object.keys(error.fieldErrors ?? {})).toEqual(['priority']);
    expect(service.get('ownerA', a.id)).toEqual(before);

    const multi = expectAppError(
      () =>
        service.update('ownerA', a.id, {
          title: '   ',
          priority: 'urgent',
          dueDate: '2026-02-30',
        }),
      400,
      'INVALID_REQUEST',
    );
    expect(Object.keys(multi.fieldErrors ?? {}).sort()).toEqual(['dueDate', 'priority', 'title']);
    expect(service.get('ownerA', a.id)).toEqual(before);
  });

  it('rejects non-object input with 400 _request', async () => {
    const { service } = makeService();
    for (const input of [null, [], 'x', 1, true]) {
      const createError = await service.create('ownerA', input).catch((e: unknown) => e);
      expect(createError).toBeInstanceOf(AppError);
      expect((createError as AppError).fieldErrors?._request).toBeTruthy();
    }
    const a = await service.create('ownerA', { title: 'A' });
    const updateError = expectAppError(() => service.update('ownerA', a.id, null), 400, 'INVALID_REQUEST');
    expect(updateError.fieldErrors?._request).toBeTruthy();
  });

  it('maps exhausted id conflicts to 500 INTERNAL_ERROR without overwriting records', async () => {
    const clock = makeClock();
    const repository = new SqliteTodoRepository(':memory:');
    repository.initialize();
    const config = loadConfig({ env: {} as NodeJS.ProcessEnv });
    const fixedId = 'fixed-id-00000000000001';
    const firstService = new TodoService({
      repository,
      clock,
      idGenerator: { next: () => fixedId },
      config,
    });
    const created = await firstService.create('ownerA', { title: 'first' });
    expect(created.id).toBe(fixedId);
    const error = await firstService
      .create('ownerA', { title: 'second' })
      .catch((e: unknown) => e);
    expect(error).toBeInstanceOf(AppError);
    expect((error as AppError).status).toBe(500);
    expect((error as AppError).code).toBe('INTERNAL_ERROR');
    expect(firstService.get('ownerA', fixedId).title).toBe('first');
    expect(firstService.list('ownerA', []).total).toBe(1);
    repository.close();
  });

  it('keeps completed invariants after sequences of updates', async () => {
    const clock = makeClock(1700000000000);
    const { service } = makeService({ clock });
    const created = await service.create('ownerA', { title: 'inv' });
    let current: Todo = created;
    expect(current.completed).toBe(false);
    for (const completed of [true, false, true, true, false]) {
      clock.advance(10);
      current = service.update('ownerA', created.id, { completed });
      if (current.completed) {
        expect(current.completedAt).not.toBeNull();
        expect(Date.parse(current.createdAt)).toBeLessThanOrEqual(Date.parse(current.completedAt as string));
        expect(Date.parse(current.completedAt as string)).toBeLessThanOrEqual(Date.parse(current.updatedAt));
      } else {
        expect(current.completedAt).toBeNull();
      }
      expect(Date.parse(current.updatedAt)).toBeGreaterThanOrEqual(Date.parse(current.createdAt));
    }
  });
});
