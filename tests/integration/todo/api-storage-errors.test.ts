import { describe, expect, it } from 'vitest';
import { INTERNAL_ERROR_MESSAGE } from '../../../src/todo/errors.js';
import {
  SqliteTodoRepository,
  type AtomicCreateParams,
  type AtomicCreateResult,
  type ListFilter,
  type ListResult,
  type TodoRepository,
} from '../../../src/todo/repository.js';
import type { IdempotencyRecord, StoredTodo } from '../../../src/todo/types.js';
import {
  startTodoHarness,
  type HarnessOptions,
  type HttpResponse,
  type TodoHarness,
} from '../../fixtures/todo/app-harness.js';

type FaultMethod =
  | 'findById'
  | 'list'
  | 'countByOwner'
  | 'findIdempotency'
  | 'deleteIdempotency'
  | 'saveIdempotency'
  | 'runInTransaction'
  | 'reserveId'
  | 'insertTodo'
  | 'updateTodo'
  | 'deleteTodo'
  | 'createTodoAtomically';

interface Fault {
  method: FaultMethod;
  error: Error;
  after?: boolean;
  remaining?: number;
}

interface FaultState {
  current: Fault | null;
}

function wrapRepository(real: TodoRepository, state: FaultState): TodoRepository {
  const consume = (method: FaultMethod, afterPhase: boolean): void => {
    const fault = state.current;
    if (fault === null || fault.method !== method) return;
    if ((fault.after === true) !== afterPhase) return;
    const remaining = fault.remaining ?? Number.POSITIVE_INFINITY;
    if (remaining <= 0) return;
    if (remaining !== Number.POSITIVE_INFINITY) {
      const next = remaining - 1;
      fault.remaining = next;
      if (next <= 0) state.current = null;
    }
    throw fault.error;
  };

  return {
    initialize(): void {
      real.initialize();
    },
    close(): void {
      real.close();
    },
    findById(ownerId: string, id: string): StoredTodo | undefined {
      consume('findById', false);
      return real.findById(ownerId, id);
    },
    list(filter: ListFilter): ListResult {
      consume('list', false);
      return real.list(filter);
    },
    countByOwner(ownerId: string): number {
      consume('countByOwner', false);
      return real.countByOwner(ownerId);
    },
    findIdempotency(ownerId: string, route: string, key: string): IdempotencyRecord | undefined {
      consume('findIdempotency', false);
      return real.findIdempotency(ownerId, route, key);
    },
    deleteIdempotency(ownerId: string, route: string, key: string): void {
      consume('deleteIdempotency', false);
      real.deleteIdempotency(ownerId, route, key);
    },
    saveIdempotency(record: IdempotencyRecord): void {
      consume('saveIdempotency', false);
      real.saveIdempotency(record);
    },
    runInTransaction<T>(fn: () => T): T {
      consume('runInTransaction', false);
      return real.runInTransaction(fn);
    },
    reserveId(id: string): boolean {
      consume('reserveId', false);
      return real.reserveId(id);
    },
    insertTodo(record: StoredTodo): void {
      consume('insertTodo', false);
      real.insertTodo(record);
    },
    updateTodo(record: StoredTodo): boolean {
      consume('updateTodo', false);
      const updated = real.updateTodo(record);
      consume('updateTodo', true);
      return updated;
    },
    deleteTodo(ownerId: string, id: string): boolean {
      consume('deleteTodo', false);
      const deleted = real.deleteTodo(ownerId, id);
      consume('deleteTodo', true);
      return deleted;
    },
    createTodoAtomically(params: AtomicCreateParams): AtomicCreateResult {
      consume('createTodoAtomically', false);
      const result = real.createTodoAtomically(params);
      consume('createTodoAtomically', true);
      return result;
    },
  };
}

async function withFaultHarness(
  fn: (h: TodoHarness, state: FaultState) => Promise<void>,
  options: HarnessOptions = {},
): Promise<void> {
  const real = new SqliteTodoRepository(':memory:');
  real.initialize();
  const state: FaultState = { current: null };
  const repository = wrapRepository(real, state);
  const harness = await startTodoHarness({ ...options, repository });
  try {
    await fn(harness, state);
  } finally {
    await harness.close();
  }
}

function expectGeneric500(res: HttpResponse): void {
  expect(res.status).toBe(500);
  expect(res.headers['content-type']).toBe('application/json; charset=utf-8');
  expect(res.headers['cache-control']).toBe('no-store');
  const parsed = res.body as { error: Record<string, unknown> };
  expect(Object.keys(parsed)).toEqual(['error']);
  expect(Object.keys(parsed.error).sort()).toEqual(['code', 'message']);
  expect(parsed.error.code).toBe('INTERNAL_ERROR');
  expect(parsed.error.message).toBe(INTERNAL_ERROR_MESSAGE);
  expect((parsed.error as { fieldErrors?: unknown }).fieldErrors).toBeUndefined();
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

async function listTotal(h: TodoHarness, owner = 'ownerA'): Promise<number> {
  const res = await h.request({ method: 'GET', path: '/api/todos', owner });
  expect(res.status).toBe(200);
  return (res.body as { total: number }).total;
}

async function getTodo(h: TodoHarness, owner: string, id: string): Promise<HttpResponse> {
  return h.request({ method: 'GET', path: `/api/todos/${id}`, owner });
}

describe('E12 storage and server failures return uniform 500 without dirty data', () => {
  it('E12 create write failure returns uniform 500, creates nothing and does not bind Idempotency-Key', async () => {
    await withFaultHarness(async (h, state) => {
      state.current = {
        method: 'createTodoAtomically',
        error: new Error(
          'SQLITE_IOERR: INSERT INTO todos failed ownerId=ownerA title=WriteFail path=C:\\data\\secret.sqlite',
        ),
      };
      const failed = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'WriteFail', description: 'desc-secret' },
        headers: { Cookie: 'session=SECRETCOOKIE', Authorization: 'Bearer SECRETTOKEN' },
      });
      expectGeneric500(failed);
      for (const secret of [
        'SQLITE',
        'INSERT INTO',
        'todos',
        'ownerA',
        'WriteFail',
        'desc-secret',
        'secret.sqlite',
        'SECRETCOOKIE',
        'SECRETTOKEN',
      ]) {
        expect(failed.bodyText).not.toContain(secret);
      }

      const keyedFailure = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'KeyFail' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      expectGeneric500(keyedFailure);

      state.current = null;
      expect(await listTotal(h)).toBe(0);

      const retry = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'KeyFail' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      expect(retry.status).toBe(201);
      const created = retry.body as Record<string, unknown>;
      const replay = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'KeyFail' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      expect(replay.status).toBe(201);
      expect(replay.body).toEqual(created);
      expect(await listTotal(h)).toBe(1);
    });
  });

  it('E12 update and delete write failures roll back leaving every field and timestamp unchanged', async () => {
    await withFaultHarness(async (h, state) => {
      const a = await createTodo(h, 'ownerA', {
        title: 'Original',
        description: 'Keep',
        dueDate: '2027-01-01',
        priority: 'low',
      });
      const id = String(a.id);
      const snapshot = await getTodo(h, 'ownerA', id);
      expect(snapshot.status).toBe(200);

      state.current = {
        method: 'updateTodo',
        after: true,
        error: new Error('SQLITE_FULL: UPDATE todos failed ownerId=ownerA title=Original'),
      };
      const failedUpdate = await h.request({
        method: 'PATCH',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
        body: { title: 'Changed', description: 'Changed', dueDate: null, priority: 'high' },
      });
      expectGeneric500(failedUpdate);
      expect(failedUpdate.bodyText).not.toContain('SQLITE');
      expect(failedUpdate.bodyText).not.toContain('ownerA');
      expect(failedUpdate.bodyText).not.toContain('Original');
      state.current = null;
      expect((await getTodo(h, 'ownerA', id)).body).toEqual(snapshot.body);

      state.current = {
        method: 'updateTodo',
        after: true,
        error: new Error('SQLITE_BUSY: UPDATE todos completed toggle failed ownerId=ownerA'),
      };
      const failedToggle = await h.request({
        method: 'PATCH',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
        body: { completed: true },
      });
      expectGeneric500(failedToggle);
      state.current = null;
      expect((await getTodo(h, 'ownerA', id)).body).toEqual(snapshot.body);

      state.current = {
        method: 'deleteTodo',
        after: true,
        error: new Error('SQLITE_IOERR: DELETE FROM todos failed ownerId=ownerA title=Original'),
      };
      const failedDelete = await h.request({
        method: 'DELETE',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
      });
      expectGeneric500(failedDelete);
      state.current = null;

      const after = await getTodo(h, 'ownerA', id);
      expect(after.status).toBe(200);
      expect(after.body).toEqual(snapshot.body);
      const list = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
      expect(list.status).toBe(200);
      expect((list.body as { total: number }).total).toBe(1);
      expect((list.body as { items: Array<Record<string, unknown>> }).items[0]).toEqual(snapshot.body);
    });
  });

  it('E12 detail read, locate read, list count and list page failures return 500 instead of empty data', async () => {
    await withFaultHarness(async (h, state) => {
      const a = await createTodo(h, 'ownerA', { title: 'Existing', description: 'D' });
      const id = String(a.id);

      state.current = {
        method: 'findById',
        error: new Error('SQLITE_CORRUPT: detail read failed ownerA Existing /secret/todo.sqlite'),
      };
      const detailFailed = await getTodo(h, 'ownerA', id);
      expectGeneric500(detailFailed);
      expect(detailFailed.bodyText).not.toContain('SQLITE');
      expect(detailFailed.bodyText).not.toContain('ownerA');
      expect(detailFailed.bodyText).not.toContain('Existing');
      expect(detailFailed.bodyText).not.toContain('secret');
      state.current = null;

      state.current = {
        method: 'list',
        error: new Error('SQLITE_ERROR: COUNT(*) query failed for ownerId=ownerA /secret/todo.sqlite'),
      };
      const listCountFailed = await h.request({
        method: 'GET',
        path: '/api/todos?page=1000000&pageSize=20',
        owner: 'ownerA',
      });
      expectGeneric500(listCountFailed);
      expect(listCountFailed.bodyText).not.toContain('COUNT');
      expect(listCountFailed.bodyText).not.toContain('ownerA');
      state.current = null;

      state.current = {
        method: 'list',
        error: new Error('SQLITE_ERROR: SELECT page query failed for ownerId=ownerA Existing'),
      };
      const listPageFailed = await h.request({
        method: 'GET',
        path: '/api/todos?page=1&pageSize=20',
        owner: 'ownerA',
      });
      expectGeneric500(listPageFailed);
      expect(listPageFailed.bodyText).not.toContain('SELECT');
      expect(listPageFailed.bodyText).not.toContain('ownerA');
      state.current = null;

      state.current = {
        method: 'findById',
        error: new Error('SQLITE_IOERR: locate read failed ownerId=ownerA'),
      };
      const patchLocateFailed = await h.request({
        method: 'PATCH',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
        body: { title: 'Changed' },
      });
      expectGeneric500(patchLocateFailed);
      const deleteLocateFailed = await h.request({
        method: 'DELETE',
        path: `/api/todos/${id}`,
        owner: 'ownerA',
      });
      expectGeneric500(deleteLocateFailed);
      state.current = null;

      const after = await getTodo(h, 'ownerA', id);
      expect(after.status).toBe(200);
      expect(after.body).toEqual(a);
      const list = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
      expect(list.status).toBe(200);
      expect((list.body as { total: number }).total).toBe(1);
      expect((list.body as { items: Array<Record<string, unknown>> }).items[0]).toEqual(a);
    });
  });

  it('E12 unknown commit outcome never returns 2xx and idempotent retries yield at most one committed record', async () => {
    await withFaultHarness(async (h, state) => {
      state.current = {
        method: 'createTodoAtomically',
        after: true,
        remaining: 1,
        error: new Error(
          'SQLITE_IOERR: commit result unknown ownerId=ownerA title=CommitUnknown /secret/todo.sqlite',
        ),
      };
      const unknown = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'CommitUnknown' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      expectGeneric500(unknown);
      expect(unknown.bodyText).not.toContain('CommitUnknown');
      expect(unknown.bodyText).not.toContain('ownerA');
      expect(state.current).toBeNull();

      const retry = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'CommitUnknown' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      expect(retry.status).toBe(201);
      const created = retry.body as Record<string, unknown>;
      expect(created.title).toBe('CommitUnknown');

      for (let attempt = 0; attempt < 2; attempt += 1) {
        const replay = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'CommitUnknown' },
          headers: { 'Idempotency-Key': 'key-0001' },
        });
        expect(replay.status).toBe(201);
        expect(replay.body).toEqual(created);
      }

      expect(await listTotal(h, 'ownerA')).toBe(1);
      const detail = await getTodo(h, 'ownerA', String(created.id));
      expect(detail.status).toBe(200);
      expect(detail.body).toEqual(created);
    });
  });

  it('E12 error logs include correlated requestId, route template, method, status, code and duration without sensitive data', async () => {
    await withFaultHarness(async (h, state) => {
      const a = await createTodo(h, 'ownerA', { title: 'LogTarget' });
      const id = String(a.id);
      const snapshot = await getTodo(h, 'ownerA', id);
      expect(snapshot.status).toBe(200);

      const secrets = [
        'TOP-SECRET-TITLE',
        'TOP-SECRET-DESC',
        'ownerA',
        'SECRETCOOKIE',
        'SECRETTOKEN',
        'secret.sqlite',
        'SQLITE',
        'INSERT INTO',
        'UPDATE todos',
        'DELETE FROM',
      ];
      const secretHeaders = {
        Cookie: 'session=SECRETCOOKIE',
        Authorization: 'Bearer SECRETTOKEN',
      };
      const leakMessage = (operation: string): Error =>
        new Error(
          `SQLITE_ERROR: ${operation} failed for ownerId=ownerA title=TOP-SECRET-TITLE description=TOP-SECRET-DESC path=/var/secret.sqlite`,
        );
      const responses: HttpResponse[] = [];

      state.current = { method: 'createTodoAtomically', error: leakMessage('INSERT INTO todos') };
      responses.push(
        await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'TOP-SECRET-TITLE', description: 'TOP-SECRET-DESC' },
          headers: secretHeaders,
        }),
      );
      state.current = null;

      state.current = { method: 'list', error: leakMessage('SELECT page query') };
      responses.push(
        await h.request({
          method: 'GET',
          path: '/api/todos',
          owner: 'ownerA',
          headers: secretHeaders,
        }),
      );
      state.current = null;

      state.current = { method: 'findById', error: leakMessage('detail read') };
      responses.push(
        await h.request({
          method: 'GET',
          path: `/api/todos/${id}`,
          owner: 'ownerA',
          headers: secretHeaders,
        }),
      );
      state.current = null;

      state.current = { method: 'updateTodo', after: true, error: leakMessage('UPDATE todos') };
      responses.push(
        await h.request({
          method: 'PATCH',
          path: `/api/todos/${id}`,
          owner: 'ownerA',
          body: { title: 'TOP-SECRET-TITLE', description: 'TOP-SECRET-DESC' },
          headers: secretHeaders,
        }),
      );
      state.current = null;

      state.current = { method: 'deleteTodo', after: true, error: leakMessage('DELETE FROM todos') };
      responses.push(
        await h.request({
          method: 'DELETE',
          path: `/api/todos/${id}`,
          owner: 'ownerA',
          headers: secretHeaders,
        }),
      );
      state.current = null;

      const baseline = responses[0];
      expect(baseline).toBeDefined();
      for (const res of responses) {
        expectGeneric500(res);
        expect(res.bodyText).toBe(baseline?.bodyText);
        for (const secret of secrets) {
          expect(res.bodyText).not.toContain(secret);
        }
      }

      expect(h.logs.length).toBe(responses.length);
      const expectedCalls: Array<{ method: string; route: string }> = [
        { method: 'POST', route: '/api/todos' },
        { method: 'GET', route: '/api/todos' },
        { method: 'GET', route: '/api/todos/{todoId}' },
        { method: 'PATCH', route: '/api/todos/{todoId}' },
        { method: 'DELETE', route: '/api/todos/{todoId}' },
      ];
      const requestIds = new Set<string>();
      for (let index = 0; index < h.logs.length; index += 1) {
        const log = h.logs[index];
        expect(log?.level).toBe('error');
        const entry = log?.entry as Record<string, unknown>;
        expect(Object.keys(entry).sort()).toEqual([
          'durationMs',
          'errorCode',
          'method',
          'requestId',
          'route',
          'status',
        ]);
        expect(typeof entry.requestId).toBe('string');
        expect((entry.requestId as string).length).toBeGreaterThan(0);
        requestIds.add(String(entry.requestId));
        expect(entry.route).toBe(expectedCalls[index]?.route);
        expect(entry.method).toBe(expectedCalls[index]?.method);
        expect(entry.status).toBe(500);
        expect(entry.errorCode).toBe('INTERNAL_ERROR');
        expect(typeof entry.durationMs).toBe('number');
        expect(entry.durationMs as number).toBeGreaterThanOrEqual(0);
        expect(entry.route).not.toContain(id);
        const serialized = JSON.stringify(entry);
        for (const secret of secrets) {
          expect(serialized).not.toContain(secret);
        }
        expect(serialized).not.toContain('Cookie');
        expect(serialized).not.toContain('Authorization');
      }
      expect(requestIds.size).toBe(responses.length);

      const after = await getTodo(h, 'ownerA', id);
      expect(after.status).toBe(200);
      expect(after.body).toEqual(snapshot.body);
      expect(await listTotal(h, 'ownerA')).toBe(1);
    });
  });
});
