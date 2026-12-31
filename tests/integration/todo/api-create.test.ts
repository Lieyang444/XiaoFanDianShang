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

function postTodo(
  h: TodoHarness,
  body: Record<string, unknown> | string | Buffer,
  options: { owner?: string | null; headers?: Record<string, string>; chunked?: boolean } = {},
): Promise<HttpResponse> {
  const isObject = typeof body === 'object' && !Buffer.isBuffer(body);
  return h.request({
    method: 'POST',
    path: '/api/todos',
    owner: options.owner === undefined ? 'ownerA' : options.owner,
    ...(isObject
      ? { body }
      : { rawBody: body as string | Buffer, headers: options.headers ?? { 'Content-Type': 'application/json' } }),
    ...(isObject && options.headers !== undefined ? { headers: options.headers } : {}),
    ...(options.chunked ? { chunked: true } : {}),
  });
}

async function listTotal(h: TodoHarness, owner = 'ownerA'): Promise<number> {
  const res = await h.request({ method: 'GET', path: '/api/todos', owner });
  expect(res.status).toBe(200);
  return (res.body as { total: number }).total;
}

function expectNoStore(res: HttpResponse): void {
  expect(res.headers['cache-control']).toBe('no-store');
}

const TODO_FIELDS = ['completed', 'completedAt', 'createdAt', 'description', 'dueDate', 'id', 'priority', 'title', 'updatedAt'];

function paddingJson(fields: Record<string, unknown>, targetBytes: number): Buffer {
  const base = JSON.stringify(fields);
  const baseBytes = Buffer.byteLength(base, 'utf8');
  if (baseBytes > targetBytes) throw new Error('base body exceeds target');
  return Buffer.from(base + ' '.repeat(targetBytes - baseBytes), 'utf8');
}

describe('POST /api/todos: creation (S1, S2, S14)', () => {
  it('S1 creates a todo with defaults and returns it consistently from GET detail', async () => {
    await withHarness(async (h) => {
      const res = await postTodo(h, { title: '  买牛奶  ' });
      expect(res.status).toBe(201);
      expect(res.headers['content-type']).toBe('application/json; charset=utf-8');
      expectNoStore(res);
      const todo = res.body as Record<string, unknown>;
      expect(Object.keys(todo).sort()).toEqual(TODO_FIELDS);
      expect(todo.title).toBe('买牛奶');
      expect(todo.description).toBe('');
      expect(todo.dueDate).toBeNull();
      expect(todo.priority).toBe('medium');
      expect(todo.completed).toBe(false);
      expect(todo.completedAt).toBeNull();
      expect(todo.id).toMatch(/^[A-Za-z0-9_-]{22,64}$/);
      expect(todo.createdAt).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/);
      expect(todo.createdAt).toBe(todo.updatedAt);
      expect(res.bodyText).not.toContain('ownerId');
      expect(res.bodyText).not.toContain('userId');

      const detail = await h.request({
        method: 'GET',
        path: `/api/todos/${String(todo.id)}`,
        owner: 'ownerA',
      });
      expect(detail.status).toBe(200);
      expect(detail.body).toEqual(todo);
      expectNoStore(detail);
    });
  });

  it('S2 accepts unicode boundaries, full fields and duplicate titles', async () => {
    await withHarness(async (h) => {
      const title = 'a'.repeat(99) + '😀';
      const description = '字'.repeat(999) + '😀';
      const first = await postTodo(h, {
        title,
        description,
        dueDate: '2028-02-29',
        priority: 'high',
      });
      expect(first.status).toBe(201);
      expect(first.body).toMatchObject({
        title,
        description,
        dueDate: '2028-02-29',
        priority: 'high',
        completed: false,
        completedAt: null,
      });
      const firstBody = first.body as { id: string; createdAt: string; updatedAt: string };
      expect(firstBody.createdAt).toBe(firstBody.updatedAt);

      const second = await postTodo(h, { title });
      expect(second.status).toBe(201);
      const secondBody = second.body as { id: string };
      expect(secondBody.id).not.toBe(firstBody.id);
      for (const id of [firstBody.id, secondBody.id]) {
        const detail = await h.request({ method: 'GET', path: `/api/todos/${id}`, owner: 'ownerA' });
        expect(detail.status).toBe(200);
      }
      expect(await listTotal(h)).toBe(2);
    });
  });

  it('S14 accepts a request body of exactly 16384 bytes', async () => {
    await withHarness(async (h) => {
      const body = paddingJson({ title: '边界可接受' }, 16384);
      const res = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody: body,
        headers: { 'Content-Type': 'application/json' },
      });
      expect(res.status).toBe(201);
      expect((res.body as { title: string }).title).toBe('边界可接受');
    });
  });

  it('returns Cache-Control no-store on successes, errors and 401', async () => {
    await withHarness(async (h) => {
      const created = await postTodo(h, { title: 'cache' });
      expectNoStore(created);
      const bad = await postTodo(h, { title: '' });
      expect(bad.status).toBe(400);
      expectNoStore(bad);
      const unauth = await postTodo(h, { title: 'x' }, { owner: null });
      expect(unauth.status).toBe(401);
      expectNoStore(unauth);
    });
  });

  it('default local-loopback auth accepts loopback requests and rejects missing identity', async () => {
    await withHarness(
      async (h) => {
        const created = await postTodo(h, { title: 'local' }, { owner: null });
        expect(created.status).toBe(201);
        const listed = await h.request({ method: 'GET', path: '/api/todos', owner: null });
        expect(listed.status).toBe(200);
        expect((listed.body as { total: number }).total).toBe(1);
      },
      { useDefaultAuth: true },
    );
    await withHarness(async (h) => {
      for (const owner of [null, 'invalid']) {
        const res = await postTodo(h, { title: 'x' }, { owner });
        expect(res.status).toBe(401);
        expect((res.body as { error: { code: string; message: string } }).error.code).toBe(
          'UNAUTHENTICATED',
        );
        expect((res.body as { error: { fieldErrors?: unknown } }).error.fieldErrors).toBeUndefined();
        expect((res.body as { error: { message: string } }).error.message.length).toBeGreaterThan(0);
      }
      expect(await listTotal(h)).toBe(0);
    });
  });
});

describe('POST /api/todos: validation errors (E4, E5, E9)', () => {
  it('E4 rejects invalid titles with 400 and creates nothing', async () => {
    await withHarness(async (h) => {
      const invalidBodies: Array<[string, Record<string, unknown>]> = [
        ['missing', { description: 'x' }],
        ['empty', { title: '' }],
        ['spaces', { title: '   ' }],
        ['ideographic spaces', { title: '　　' }],
        ['101 codepoints', { title: 'a'.repeat(100) + '😀' }],
        ['array', { title: ['x'] }],
        ['number', { title: 5 }],
        ['boolean', { title: true }],
        ['null', { title: null }],
        ['newline', { title: 'a\nb' }],
        ['cr', { title: 'a\rb' }],
        ['tab', { title: 'a\tb' }],
        ['bell', { title: '\u0007' }],
        ['del', { title: '\u007f' }],
        ['c1', { title: '\u0085' }],
        ['zwsp', { title: '\u200b' }],
        ['bidi', { title: '\u202e' }],
        ['bom', { title: '\ufeff' }],
      ];
      for (const [label, body] of invalidBodies) {
        const res = await postTodo(h, body);
        expect(res.status, label).toBe(400);
        const parsed = res.body as { error: { code: string; fieldErrors?: Record<string, string> } };
        expect(parsed.error.code, label).toBe('INVALID_REQUEST');
        expect(parsed.error.fieldErrors?.title, label).toBeTruthy();
        expectNoStore(res);
      }
      expect(await listTotal(h)).toBe(0);
    });
  });

  it('E5 rejects invalid optional fields and accepts valid control inputs', async () => {
    await withHarness(async (h) => {
      const invalid: Array<[Record<string, unknown>, string]> = [
        [{ title: 'ok', description: '字'.repeat(1000) + '😀' }, 'description'],
        [{ title: 'ok', description: null }, 'description'],
        [{ title: 'ok', description: 1 }, 'description'],
        [{ title: 'ok', description: [] }, 'description'],
        [{ title: 'ok', description: true }, 'description'],
        [{ title: 'ok', description: 'a\u0000b' }, 'description'],
        [{ title: 'ok', description: 'a\rb' }, 'description'],
        [{ title: 'ok', description: '\u0085' }, 'description'],
        [{ title: 'ok', description: '\u200b' }, 'description'],
        [{ title: 'ok', dueDate: '2026-02-30' }, 'dueDate'],
        [{ title: 'ok', dueDate: '2027-02-29' }, 'dueDate'],
        [{ title: 'ok', dueDate: '2026-2-3' }, 'dueDate'],
        [{ title: 'ok', dueDate: '0999-12-31' }, 'dueDate'],
        [{ title: 'ok', dueDate: '0000-01-01' }, 'dueDate'],
        [{ title: 'ok', dueDate: '10000-01-01' }, 'dueDate'],
        [{ title: 'ok', dueDate: '2026-01-01T00:00:00Z' }, 'dueDate'],
        [{ title: 'ok', dueDate: '' }, 'dueDate'],
        [{ title: 'ok', dueDate: 123 }, 'dueDate'],
        [{ title: 'ok', priority: 'urgent' }, 'priority'],
        [{ title: 'ok', priority: 'HIGH' }, 'priority'],
        [{ title: 'ok', priority: null }, 'priority'],
        [{ title: 'ok', priority: 1 }, 'priority'],
        [{ title: 'ok', completed: true }, 'completed'],
      ];
      for (const [body, field] of invalid) {
        const res = await postTodo(h, body);
        expect(res.status, `${field} ${JSON.stringify(body)}`).toBe(400);
        const parsed = res.body as { error: { code: string; fieldErrors?: Record<string, string> } };
        expect(parsed.error.code).toBe('INVALID_REQUEST');
        expect(parsed.error.fieldErrors?.[field], field).toBeTruthy();
      }
      expect(await listTotal(h)).toBe(0);

      const valid: Array<Record<string, unknown>> = [
        { title: 'ok', dueDate: null },
        { title: 'ok', dueDate: '2028-02-29' },
        { title: 'ok', dueDate: '1000-01-01' },
        { title: 'ok', dueDate: '9999-12-31' },
        { title: 'ok', description: '' },
        { title: 'ok', description: ' \t\n ' },
        { title: 'ok', description: 'line1\n\tline2' },
        { title: 'ok', priority: 'low' },
        { title: 'ok', priority: 'medium' },
        { title: 'ok', priority: 'high' },
      ];
      for (const body of valid) {
        const res = await postTodo(h, body);
        expect(res.status, JSON.stringify(body)).toBe(201);
      }
      const blank = await postTodo(h, { title: 'ok', description: ' \t\n ' });
      expect((blank.body as { description: string }).description).toBe('');
      expect(await listTotal(h)).toBe(valid.length + 1);
    });
  });

  it('E9 rejects read-only, forbidden and unknown fields on create', async () => {
    await withHarness(async (h) => {
      const cases: Array<[string, unknown]> = [
        ['id', 'x'],
        ['createdAt', '2026-01-01T00:00:00.000Z'],
        ['updatedAt', '2026-01-01T00:00:00.000Z'],
        ['completedAt', '2026-01-01T00:00:00.000Z'],
        ['completed', true],
        ['ownerId', 'ownerB'],
        ['userId', 'ownerB'],
        ['due_date', '2027-01-01'],
        ['page_size', 10],
        ['extraField', 1],
      ];
      for (const [field, value] of cases) {
        const res = await postTodo(h, { title: 'ok', [field]: value });
        expect(res.status, field).toBe(400);
        const parsed = res.body as { error: { code: string; fieldErrors?: Record<string, string> } };
        expect(parsed.error.code).toBe('INVALID_REQUEST');
        expect(parsed.error.fieldErrors?.[field], field).toBeTruthy();
      }
      expect(await listTotal(h)).toBe(0);
    });
  });
});

describe('POST /api/todos: body and media errors (E6, E7, E8, E13 partial)', () => {
  it('E6 rejects malformed, non-object, duplicate-key, BOM, invalid UTF-8 and deep JSON', async () => {
    await withHarness(async (h) => {
      const invalidBodies: Buffer[] = [
        Buffer.from('{ "title": '),
        Buffer.from(''),
        Buffer.from('[]'),
        Buffer.from('"text"'),
        Buffer.from('null'),
        Buffer.from('123'),
        Buffer.from('true'),
        Buffer.from('{"title":"a","title":"b"}'),
        Buffer.from('{"title":"x"} {}'),
        Buffer.concat([Buffer.from([0xef, 0xbb, 0xbf]), Buffer.from('{"title":"x"}')]),
        Buffer.from([0x7b, 0x22, 0x74, 0x69, 0x74, 0x6c, 0x65, 0x22, 0x3a, 0x22, 0xff, 0x22, 0x7d]),
        Buffer.from(`{"title":${'['.repeat(32)}0${']'.repeat(32)}}`),
      ];
      for (const body of invalidBodies) {
        const res = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: body,
          headers: { 'Content-Type': 'application/json' },
        });
        expect(res.status, body.toString('hex')).toBe(400);
        const parsed = res.body as { error: { code: string; fieldErrors?: Record<string, string> } };
        expect(parsed.error.code).toBe('INVALID_REQUEST');
        expect(parsed.error.fieldErrors?._request, body.toString('hex')).toBeTruthy();
        expectNoStore(res);
      }
      expect(await listTotal(h)).toBe(0);
    });
  });

  it('E7 rejects unsupported Content-Type and Content-Encoding with 415', async () => {
    await withHarness(async (h) => {
      const cases: Array<Record<string, string>> = [
        { 'Content-Type': 'text/plain' },
        { 'Content-Type': 'application/x-www-form-urlencoded' },
        { 'Content-Type': 'application/problem+json' },
        { 'Content-Type': 'application/json; charset=iso-8859-1' },
        { 'Content-Type': 'application/json; profile=x' },
        { 'Content-Type': 'application/json', 'Content-Encoding': 'gzip' },
        { 'Content-Type': 'application/json', 'Content-Encoding': 'br' },
      ];
      for (const headers of cases) {
        const res = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: '{"title":"x"}',
          headers,
        });
        expect(res.status, JSON.stringify(headers)).toBe(415);
        const parsed = res.body as { error: { code: string; message: string; fieldErrors?: unknown } };
        expect(parsed.error.code).toBe('UNSUPPORTED_MEDIA_TYPE');
        expect(parsed.error.message.length).toBeGreaterThan(0);
        expect(parsed.error.fieldErrors).toBeUndefined();
      }
      const missing = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody: '{"title":"x"}',
        headers: {},
      });
      expect(missing.status).toBe(415);
      expect(await listTotal(h)).toBe(0);

      for (const contentType of [
        'application/json',
        'application/json; charset=utf-8',
        'Application/JSON; Charset=UTF-8',
        'application/json; charset="utf-8"',
      ]) {
        const res = await h.request({
          method: 'POST',
          path: '/api/todos',
          owner: 'ownerA',
          rawBody: '{"title":"ok"}',
          headers: { 'Content-Type': contentType },
        });
        expect(res.status, contentType).toBe(201);
      }
    });
  });

  it('E8 rejects bodies over 16384 bytes with 413 and keeps data unchanged', async () => {
    await withHarness(async (h) => {
      const ascii = paddingJson({ title: 'x' }, 16385);
      const asciiRes = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody: ascii,
        headers: { 'Content-Type': 'application/json' },
      });
      expect(asciiRes.status).toBe(413);
      expect((asciiRes.body as { error: { code: string } }).error.code).toBe('PAYLOAD_TOO_LARGE');
      expect((asciiRes.body as { error: { fieldErrors?: unknown } }).error.fieldErrors).toBeUndefined();
      expectNoStore(asciiRes);

      const multibyte = paddingJson({ title: '中文😀标题' }, 16385);
      expect(multibyte.length).toBe(16385);
      const multibyteRes = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        rawBody: multibyte,
        headers: { 'Content-Type': 'application/json' },
      });
      expect(multibyteRes.status).toBe(413);

      const chunkedRes = await h.request({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        body: ascii,
        headers: { 'Content-Type': 'application/json' },
        chunked: true,
      });
      expect(chunkedRes.status).toBe(413);

      const streamRes = await h.requestStreaming({
        method: 'POST',
        path: '/api/todos',
        owner: 'ownerA',
        headers: { 'Content-Type': 'application/json' },
        totalBytes: 1024 * 1024,
      });
      expect(streamRes.status).toBe(413);
      expect((streamRes.body as { error: { code: string } }).error.code).toBe('PAYLOAD_TOO_LARGE');

      expect(await listTotal(h)).toBe(0);
    });
  });

  it('E13 partial: unauthenticated POST with bad media type and 1MB body returns 401', async () => {
    await withHarness(async (h) => {
      const res = await h.requestStreaming({
        method: 'POST',
        path: '/api/todos',
        owner: null,
        headers: { 'Content-Type': 'text/plain' },
        totalBytes: 1024 * 1024,
      });
      expect(res.status).toBe(401);
      expect((res.body as { error: { code: string } }).error.code).toBe('UNAUTHENTICATED');
      expect(await listTotal(h)).toBe(0);
    });
  });
});
