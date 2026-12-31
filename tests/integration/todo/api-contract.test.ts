import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Ajv, type ValidateFunction } from 'ajv';
import { describe, expect, it } from 'vitest';
import { SqliteTodoRepository, type TodoRepository } from '../../../src/todo/repository.js';
import {
  startTodoHarness,
  type HarnessOptions,
  type HttpResponse,
  type TodoHarness,
} from '../../fixtures/todo/app-harness.js';

const SCHEMAS_DIR = fileURLToPath(new URL('../../fixtures/todo/schemas/', import.meta.url));
const TODO_ID = 'https://xiaofandianshang.test/schemas/todo.schema.json';
const TODO_LIST_ID = 'https://xiaofandianshang.test/schemas/todo-list.schema.json';
const ERROR_ID = 'https://xiaofandianshang.test/schemas/error.schema.json';
const CREATE_REQUEST_ID = 'https://xiaofandianshang.test/schemas/create-todo-request.schema.json';
const UPDATE_REQUEST_ID = 'https://xiaofandianshang.test/schemas/update-todo-request.schema.json';

const SCHEMA_FILES = [
  'todo.schema.json',
  'todo-list.schema.json',
  'error.schema.json',
  'create-todo-request.schema.json',
  'update-todo-request.schema.json',
];

function loadSchema(fileName: string): Record<string, unknown> {
  return JSON.parse(readFileSync(path.join(SCHEMAS_DIR, fileName), 'utf8')) as Record<string, unknown>;
}

const ajv = new Ajv({ allErrors: true, strict: true });
for (const fileName of SCHEMA_FILES) {
  ajv.addSchema(loadSchema(fileName));
}

function validatorFor(id: string): ValidateFunction {
  const validate = ajv.getSchema(id);
  if (validate === undefined) throw new Error(`schema not registered: ${id}`);
  return validate;
}

const validateTodo = validatorFor(TODO_ID);
const validateTodoList = validatorFor(TODO_LIST_ID);
const validateError = validatorFor(ERROR_ID);
const validateCreateRequest = validatorFor(CREATE_REQUEST_ID);
const validateUpdateRequest = validatorFor(UPDATE_REQUEST_ID);

function assertValid(validate: ValidateFunction, data: unknown, label: string): void {
  const ok = validate(data);
  if (!ok) {
    throw new Error(`${label}: ${ajv.errorsText(validate.errors)}`);
  }
  expect(ok, label).toBe(true);
}

function assertInvalid(validate: ValidateFunction, data: unknown, label: string): void {
  expect(validate(data), label).toBe(false);
}

const NINE_FIELDS = [
  'completed',
  'completedAt',
  'createdAt',
  'description',
  'dueDate',
  'id',
  'priority',
  'title',
  'updatedAt',
];
const LIST_FIELDS = ['items', 'page', 'pageSize', 'total', 'totalPages'];
const SAFE_FIELD_NAME = /^[A-Za-z_][A-Za-z0-9_]{0,63}$/;
const FORBIDDEN_FIELD_NAMES = new Set(['__proto__', 'prototype', 'constructor']);
const CANONICAL_FIELDS = [
  'title',
  'description',
  'dueDate',
  'priority',
  'completed',
  'status',
  'keyword',
  'page',
  'pageSize',
  'ownerId',
  'userId',
];

function assertCamelCaseResponse(value: unknown, label: string): void {
  if (Array.isArray(value)) {
    value.forEach((item, index) => assertCamelCaseResponse(item, `${label}[${index}]`));
    return;
  }
  if (value === null || typeof value !== 'object') return;
  for (const [key, child] of Object.entries(value as Record<string, unknown>)) {
    if (key === 'fieldErrors') {
      expect(child !== null && typeof child === 'object' && !Array.isArray(child), label).toBe(true);
      for (const [fieldKey, message] of Object.entries(child as Record<string, unknown>)) {
        expect(SAFE_FIELD_NAME.test(fieldKey) && !FORBIDDEN_FIELD_NAMES.has(fieldKey), `${label}.fieldErrors.${fieldKey}`).toBe(
          true,
        );
        expect(typeof message, `${label}.fieldErrors.${fieldKey}`).toBe('string');
        expect((message as string).length, `${label}.fieldErrors.${fieldKey}`).toBeGreaterThan(0);
      }
      continue;
    }
    expect(key, `${label}.${key} camelCase`).toMatch(/^[a-z][A-Za-z0-9]*$/);
    assertCamelCaseResponse(child, `${label}.${key}`);
  }
}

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

function throwingListRepository(): TodoRepository {
  const real = new SqliteTodoRepository(':memory:');
  real.initialize();
  return new Proxy(real, {
    get(target, property, receiver): unknown {
      if (property === 'list') {
        return () => {
          throw new Error('boom: simulated storage failure');
        };
      }
      const value: unknown = Reflect.get(target, property, receiver);
      if (typeof value === 'function') {
        return (value as (...args: unknown[]) => unknown).bind(target);
      }
      return value;
    },
  });
}

interface CollectedError {
  label: string;
  res: HttpResponse;
  allowedFields?: string[];
}

const ALL_ERROR_CODES = [
  'INVALID_REQUEST',
  'UNAUTHENTICATED',
  'TODO_NOT_FOUND',
  'ROUTE_NOT_FOUND',
  'METHOD_NOT_ALLOWED',
  'QUOTA_EXCEEDED',
  'IDEMPOTENCY_CONFLICT',
  'IDEMPOTENCY_IN_PROGRESS',
  'PAYLOAD_TOO_LARGE',
  'URI_TOO_LONG',
  'UNSUPPORTED_MEDIA_TYPE',
  'RATE_LIMITED',
  'INTERNAL_ERROR',
];

let release!: () => void;
let enteredResolve!: () => void;
const entered = new Promise<void>((resolve) => {
  enteredResolve = resolve;
});
const gate = new Promise<void>((resolve) => {
  release = resolve;
});

describe('Todo JSON Schema contracts', () => {
  it('validates all success responses against Todo and TodoListResponse schemas with exact fields and camelCase', async () => {
    await withHarness(async (h) => {
      const created = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: {
          title: '契约测试',
          description: '描述',
          dueDate: '2027-01-01',
          priority: 'high',
        },
      });
      expect(created.status).toBe(201);
      assertValid(validateTodo, created.body, 'POST 201 Todo');
      assertCamelCaseResponse(created.body, 'POST 201');
      expect(Object.keys(created.body as Record<string, unknown>).sort()).toEqual(NINE_FIELDS);
      const createdTodo = created.body as Record<string, unknown>;

      const list = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' });
      expect(list.status).toBe(200);
      assertValid(validateTodoList, list.body, 'GET list');
      assertCamelCaseResponse(list.body, 'GET list');
      expect(Object.keys(list.body as Record<string, unknown>).sort()).toEqual(LIST_FIELDS);
      const listBody = list.body as { items: unknown[] };
      expect(listBody.items.length).toBe(1);
      assertValid(validateTodo, listBody.items[0], 'GET list item');

      const emptyList = await h.request({ method: 'GET', path: '/api/todos', owner: 'ownerB' });
      expect(emptyList.status).toBe(200);
      assertValid(validateTodoList, emptyList.body, 'GET empty list');
      expect(emptyList.body).toEqual({ items: [], page: 1, pageSize: 20, total: 0, totalPages: 0 });

      const detail = await h.request({
        method: 'GET',
        path: `/api/todos/${String(createdTodo.id)}`,
        owner: 'ownerA',
      });
      expect(detail.status).toBe(200);
      assertValid(validateTodo, detail.body, 'GET detail');
      assertCamelCaseResponse(detail.body, 'GET detail');

      const updated = await h.request({
        method: 'PATCH',
        path: `/api/todos/${String(createdTodo.id)}`,
        owner: 'ownerA',
        body: { title: '更新后的标题', completed: true, dueDate: null },
      });
      expect(updated.status).toBe(200);
      assertValid(validateTodo, updated.body, 'PATCH 200 Todo');
      assertCamelCaseResponse(updated.body, 'PATCH 200');
      expect((updated.body as { completed: boolean }).completed).toBe(true);
      expect(typeof (updated.body as { completedAt: unknown }).completedAt).toBe('string');

      const deleted = await h.request({
        method: 'DELETE',
        path: `/api/todos/${String(createdTodo.id)}`,
        owner: 'ownerA',
      });
      expect(deleted.status).toBe(204);
      expect(deleted.rawBody.length).toBe(0);
      expect(deleted.headers['cache-control']).toBe('no-store');

      expect(validateTodo({ ...createdTodo, ownerId: 'ownerA' })).toBe(false);
      const missingField: Record<string, unknown> = { ...createdTodo };
      delete missingField.completedAt;
      expect(validateTodo(missingField)).toBe(false);
      expect(validateTodoList({ ...(list.body as Record<string, unknown>), extra: true })).toBe(false);
      expect(validateTodoList({ ...(list.body as Record<string, unknown>), items: [{ ...createdTodo, userId: 'x' }] })).toBe(
        false,
      );
    });
  });

  it('validates every error status and error code against the ErrorResponse schema', async () => {
    const collected: CollectedError[] = [];

    await withHarness(async (h) => {
      const invalidBody = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: {
          title: '',
          description: 1,
          dueDate: 'bad',
          priority: 'urgent',
          completed: true,
          ownerId: 'ownerB',
          userId: 'ownerB',
          due_date: '2027-01-01',
          page_size: 10,
          extraField: 1,
        },
      });
      collected.push({
        label: '400 body validation with safe raw keys',
        res: invalidBody,
        allowedFields: [...CANONICAL_FIELDS, 'due_date', 'page_size', 'extraField'],
      });

      const invalidQuery = await h.request({
        method: 'GET',
        path: '/api/todos?sort=title&status=done&page=0',
        owner: 'ownerA',
      });
      collected.push({
        label: '400 query validation with safe raw key sort',
        res: invalidQuery,
        allowedFields: [...CANONICAL_FIELDS, 'sort'],
      });

      const unsafeBody = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody:
          `{"title":"ok","__proto__":1,"prototype":2,"constructor":3,"${'a'.repeat(65)}":4}`,
        headers: { 'Content-Type': 'application/json' },
      });
      collected.push({
        label: '400 unsafe field names are not echoed',
        res: unsafeBody,
        allowedFields: ['_request'],
      });

      collected.push({
        label: '401 unauthenticated',
        res: await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: null,
          body: { title: 'x' },
        }),
      });
      collected.push({
        label: '404 TODO_NOT_FOUND',
        res: await h.request({
          method: 'GET',
          path: '/api/todos/missing-id-000000000001',
          owner: 'ownerA',
        }),
      });
      collected.push({
        label: '404 ROUTE_NOT_FOUND',
        res: await h.request({ method: 'GET', path: '/api/not-a-route', owner: 'ownerA' }),
      });
      collected.push({
        label: '405 METHOD_NOT_ALLOWED',
        res: await h.request({ method: 'PUT', path: '/api/todos', owner: 'ownerA' }),
      });

      const bound = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: { title: 'bound' },
        headers: { 'Idempotency-Key': 'key-0001' },
      });
      expect(bound.status).toBe(201);
      collected.push({
        label: '409 IDEMPOTENCY_CONFLICT',
        res: await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'different' },
          headers: { 'Idempotency-Key': 'key-0001' },
        }),
      });

      collected.push({
        label: '413 PAYLOAD_TOO_LARGE',
        res: await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: Buffer.alloc(16385, 0x20),
          headers: { 'Content-Type': 'application/json' },
        }),
      });
      collected.push({
        label: '414 URI_TOO_LONG',
        res: await h.request({
          method: 'GET',
          path: `/api/todos?keyword=${'k'.repeat(4089)}`,
          owner: 'ownerA',
        }),
      });
      collected.push({
        label: '415 UNSUPPORTED_MEDIA_TYPE',
        res: await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: '{"title":"x"}',
          headers: { 'Content-Type': 'text/plain' },
        }),
      });
    });

    await withHarness(
      async (h) => {
        const seed = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'seed' },
        });
        expect(seed.status).toBe(201);
        collected.push({
          label: '409 QUOTA_EXCEEDED',
          res: await h.request({
            method: 'POST',
            path: '/api/todos',
            owner: 'ownerA',
            body: { title: 'over quota' },
          }),
        });
      },
      { overrides: { quota: { maxRecords: 1 } } },
    );

    await withHarness(
      async (h) => {
        const seed = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'seed' },
        });
        expect(seed.status).toBe(201);
        collected.push({
          label: '429 RATE_LIMITED',
          res: await h.request({
            method: 'POST',
            path: '/api/todos',
            owner: 'ownerA',
            body: { title: 'limited' },
          }),
        });
      },
      { overrides: { rateLimit: { readPerMinute: 100, writePerMinute: 1 } } },
    );

    await withHarness(
      async (h) => {
        const first = h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          body: { title: 'slow' },
          headers: { 'Idempotency-Key': 'key-0003' },
        });
        await entered;
        let waiting: HttpResponse | undefined;
        try {
          waiting = await h.request({
            method: 'POST',
            path: '/api/todos',
            owner: 'ownerA',
            body: { title: 'slow' },
            headers: { 'Idempotency-Key': 'key-0003' },
          });
        } finally {
          release();
        }
        const firstRes = await first;
        expect(firstRes.status).toBe(201);
        expect(waiting).toBeDefined();
        collected.push({
          label: '409 IDEMPOTENCY_IN_PROGRESS',
          res: waiting ?? firstRes,
        });
      },
      {
        overrides: { idempotency: { ttlMs: 86400000, inProgressWaitMs: 50 } },
        beforeIdempotentCreate: async () => {
          enteredResolve();
          await gate;
        },
      },
    );

    const h500 = await startTodoHarness({ repository: throwingListRepository() });
    try {
      collected.push({
        label: '500 INTERNAL_ERROR',
        res: await h500.request({ method: 'GET', path: '/api/todos', owner: 'ownerA' }),
      });
    } finally {
      await h500.close();
    }

    const seenCodes = new Set<string>();
    for (const item of collected) {
      const { res, label } = item;
      expect(res.status, label).toBeGreaterThanOrEqual(400);
      expect(res.headers['content-type'], label).toBe('application/json; charset=utf-8');
      expect(res.headers['cache-control'], label).toBe('no-store');
      assertValid(validateError, res.body, label);
      const body = res.body as {
        error: { code: string; message: string; fieldErrors?: Record<string, string> };
      };
      expect(Object.keys(body), label).toEqual(['error']);
      for (const key of Object.keys(body.error)) {
        expect(['code', 'message', 'fieldErrors'], `${label} error key ${key}`).toContain(key);
      }
      expect((body.error.message as string).length, label).toBeGreaterThan(0);
      assertCamelCaseResponse(body, label);

      const fieldErrors = body.error.fieldErrors;
      if (item.allowedFields === undefined) {
        expect(fieldErrors, `${label} should not contain fieldErrors`).toBeUndefined();
      } else {
        expect(fieldErrors, `${label} should contain fieldErrors`).toBeDefined();
        const keys = Object.keys(fieldErrors ?? {});
        expect(keys.length, label).toBeGreaterThan(0);
        for (const key of keys) {
          expect(
            SAFE_FIELD_NAME.test(key) && !FORBIDDEN_FIELD_NAMES.has(key),
            `${label} field key ${key}`,
          ).toBe(true);
          expect(item.allowedFields, `${label} field key ${key}`).toContain(key);
          expect(fieldErrors?.[key]?.length, `${label} field message ${key}`).toBeGreaterThan(0);
        }
      }
      seenCodes.add(body.error.code);
    }
    expect([...seenCodes].sort()).toEqual([...ALL_ERROR_CODES].sort());

    const unsafeItem = collected.find((item) => item.label === '400 unsafe field names are not echoed');
    expect(unsafeItem).toBeDefined();
    expect(Object.keys((unsafeItem?.res.body as { error: { fieldErrors: object } }).error.fieldErrors)).toEqual([
      '_request',
    ]);

    expect(
      validateError({
        error: {
          code: 'INVALID_REQUEST',
          message: 'x',
          fieldErrors: JSON.parse('{"__proto__":"x"}') as Record<string, string>,
        },
      }),
    ).toBe(false);
    expect(
      validateError({
        error: {
          code: 'INVALID_REQUEST',
          message: 'x',
          fieldErrors: { [`${'a'.repeat(65)}`]: 'x' },
        },
      }),
    ).toBe(false);
    expect(validateError({ error: { code: 'INVALID_REQUEST', message: 'x', extra: 1 } })).toBe(false);
    expect(validateError({ error: { code: 'NOPE', message: 'x' } })).toBe(false);
    expect(validateError({ error: { code: 'INVALID_REQUEST', message: '' } })).toBe(false);
    expect(validateError({ error: { code: 'INVALID_REQUEST', message: 'x' }, extra: true })).toBe(false);
  });

  it('validates request fixtures against create and update schemas with camelCase naming', () => {
    const validCreates: Array<Record<string, unknown>> = [
      { title: 'x' },
      { title: '完整字段', description: '描述', dueDate: '2027-01-01', priority: 'high' },
      { title: '空描述日期', description: '', dueDate: null, priority: 'medium' },
    ];
    for (const body of validCreates) {
      assertValid(validateCreateRequest, body, `create request ${JSON.stringify(body)}`);
      for (const key of Object.keys(body)) {
        expect(key, `create request key ${key}`).toMatch(/^[a-z][A-Za-z0-9]*$/);
      }
    }

    const validUpdates: Array<Record<string, unknown>> = [
      { title: 'x' },
      { description: 'd' },
      { dueDate: null },
      { dueDate: '2027-01-01' },
      { priority: 'low' },
      { completed: true },
      { title: 'x', description: '', dueDate: null, priority: 'high', completed: false },
    ];
    for (const body of validUpdates) {
      assertValid(validateUpdateRequest, body, `update request ${JSON.stringify(body)}`);
      for (const key of Object.keys(body)) {
        expect(key, `update request key ${key}`).toMatch(/^[a-z][A-Za-z0-9]*$/);
      }
    }

    const invalidCreates: Array<Record<string, unknown>> = [
      {},
      { description: 'missing title' },
      { title: '' },
      { title: 1 },
      { title: null },
      { title: 'ok', ownerId: 'ownerB' },
      { title: 'ok', userId: 'ownerB' },
      { title: 'ok', due_date: '2027-01-01' },
      { title: 'ok', completed: false },
      { title: 'ok', priority: 'urgent' },
      { title: 'ok', dueDate: '2027-1-1' },
    ];
    for (const body of invalidCreates) {
      assertInvalid(validateCreateRequest, body, `invalid create request ${JSON.stringify(body)}`);
    }

    const invalidUpdates: Array<Record<string, unknown>> = [
      {},
      { id: 'x' },
      { createdAt: '2026-01-01T00:00:00.000Z' },
      { ownerId: 'ownerB' },
      { userId: 'ownerB' },
      { title: null },
      { title: 1 },
      { description: null },
      { priority: 'HIGH' },
      { completed: 'true' },
      { completed: 1 },
      { due_date: '2027-01-01' },
      { extraField: 1 },
    ];
    for (const body of invalidUpdates) {
      assertInvalid(validateUpdateRequest, body, `invalid update request ${JSON.stringify(body)}`);
    }
  });

  it('maps every scenario S1-S18, E1-E19, B1 and P1-P4 to existing searchable tests without gaps', () => {
    const tracePath = fileURLToPath(new URL('../../fixtures/todo/scenario-traceability.md', import.meta.url));
    const root = fileURLToPath(new URL('../../../', import.meta.url));
    const content = readFileSync(tracePath, 'utf8');
    const rows = new Map<string, Array<{ file: string; name: string }>>();

    for (const line of content.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed.startsWith('|')) continue;
      const cells = trimmed.split('|').map((cell) => cell.trim());
      const id = cells[1] ?? '';
      if (!/^(?:S\d+|E\d+|B1|P\d+)$/.test(id)) continue;
      const mappingCell = cells[3] ?? '';
      const entries = mappingCell
        .split('<br>')
        .map((entry) => entry.trim())
        .filter((entry) => entry.length > 0);
      const parsed = entries.map((entry) => {
        const match = /^`([^`]+)`\s*›\s*`([^`]+)`$/.exec(entry);
        expect(match, `traceability entry ${id}: ${entry}`).not.toBeNull();
        return { file: match?.[1] ?? '', name: match?.[2] ?? '' };
      });
      expect(rows.has(id), `duplicate traceability row ${id}`).toBe(false);
      rows.set(id, parsed);
    }

    const required: string[] = [];
    for (let index = 1; index <= 18; index += 1) required.push(`S${index}`);
    for (let index = 1; index <= 19; index += 1) required.push(`E${index}`);
    required.push('B1');
    for (let index = 1; index <= 4; index += 1) required.push(`P${index}`);

    expect([...rows.keys()].sort()).toEqual([...required].sort());

    const fileCache = new Map<string, string>();
    for (const [id, entries] of rows) {
      expect(entries.length, `scenario ${id} has mappings`).toBeGreaterThan(0);
      for (const entry of entries) {
        expect(entry.file, `${id} file extension`).toMatch(/^tests\/.*\.test\.ts$/);
        const absolute = path.resolve(root, entry.file);
        expect(existsSync(absolute), `${id} file ${entry.file}`).toBe(true);
        let text = fileCache.get(absolute);
        if (text === undefined) {
          text = readFileSync(absolute, 'utf8');
          fileCache.set(absolute, text);
        }
        expect(text.includes(`'${entry.name}'`), `${id} test "${entry.name}" not found in ${entry.file}`).toBe(true);
      }
    }
  });
});
