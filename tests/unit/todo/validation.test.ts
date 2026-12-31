import { describe, expect, it } from 'vitest';
import {
  FieldErrorCollector,
  addUnknownQueryErrors,
  isValidIdempotencyKey,
  isValidTodoId,
  validateCreateInput,
  validateListQuery,
  validateUpdateInput,
} from '../../../src/todo/validation.js';

function createWith(body: Record<string, unknown>) {
  return validateCreateInput(body);
}

describe('todo validation: create title', () => {
  const validTitle = ['a'.repeat(99) + '😀', '买牛奶', '  trim me  ', 'x'.repeat(100)];
  for (const title of validTitle) {
    it(`accepts valid title length ${[...title].length}`, () => {
      const result = createWith({ title });
      expect(result.ok).toBe(true);
      if (result.ok) {
        expect(result.value.title).toBe(title.trim());
      }
    });
  }

  const invalidTitles: Array<[string, unknown]> = [
    ['missing', undefined],
    ['empty', ''],
    ['spaces', '   '],
    ['ideographic-space', '　　'],
    ['101 codepoints', 'a'.repeat(100) + '😀'],
    ['array', ['x']],
    ['number', 5],
    ['boolean', true],
    ['null', null],
    ['newline', 'a\nb'],
    ['cr', 'a\rb'],
    ['tab', 'a\tb'],
    ['bell', '\u0007'],
    ['del', '\u007f'],
    ['c1', '\u0085'],
    ['zwsp', '\u200b'],
    ['bidi', '\u202e'],
    ['bom', '\ufeff'],
  ];
  for (const [label, title] of invalidTitles) {
    it(`rejects invalid title: ${label}`, () => {
      const body: Record<string, unknown> = {};
      if (title !== undefined) body.title = title;
      const result = createWith(body);
      expect(result.ok).toBe(false);
      if (!result.ok) {
        expect(result.fieldErrors.title).toBeTruthy();
      }
    });
  }
});

describe('todo validation: create optional fields', () => {
  it('defaults and normalization', () => {
    const result = createWith({ title: '  task  ' });
    expect(result).toEqual({
      ok: true,
      value: { title: 'task', description: '', dueDate: null, priority: 'medium' },
    });
  });

  it('accepts 1000 codepoint description and internal newline/tab', () => {
    const description = '字'.repeat(999) + '😀';
    const result = createWith({ title: 't', description });
    expect(result.ok && result.value.description).toBe(description);
    const withWhitespace = createWith({ title: 't', description: ' line1\n\tline2 ' });
    expect(withWhitespace.ok && withWhitespace.value.description).toBe('line1\n\tline2');
    const blank = createWith({ title: 't', description: ' \t\n ' });
    expect(blank.ok && blank.value.description).toBe('');
  });

  const invalidDescriptions: Array<[string, unknown]> = [
    ['1001 codepoints', '字'.repeat(1000) + '😀'],
    ['null', null],
    ['number', 1],
    ['array', []],
    ['boolean', false],
    ['nul', 'a\u0000b'],
    ['cr', 'a\rb'],
    ['c1', '\u0085'],
    ['cf', '\u200b'],
  ];
  for (const [label, description] of invalidDescriptions) {
    it(`rejects invalid description: ${label}`, () => {
      const result = createWith({ title: 't', description });
      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.fieldErrors.description).toBeTruthy();
    });
  }

  const validDates = [
    null,
    '2028-02-29',
    '2000-02-29',
    '1000-01-01',
    '9999-12-31',
    '2020-01-01',
    '2026-12-31',
  ];
  for (const dueDate of validDates) {
    it(`accepts valid dueDate ${String(dueDate)}`, () => {
      const result = createWith({ title: 't', dueDate });
      expect(result.ok).toBe(true);
      if (result.ok) expect(result.value.dueDate).toBe(dueDate);
    });
  }

  const invalidDates: Array<[string, unknown]> = [
    ['2026-02-30', '2026-02-30'],
    ['2027-02-29', '2027-02-29'],
    ['1900-02-29', '1900-02-29'],
    ['2026-2-3', '2026-2-3'],
    ['0999-12-31', '0999-12-31'],
    ['0000-01-01', '0000-01-01'],
    ['10000-01-01', '10000-01-01'],
    ['datetime', '2026-01-01T00:00:00Z'],
    ['empty string', ''],
    ['number', 123],
    ['month 13', '2026-13-01'],
    ['day 00', '2026-01-00'],
  ];
  for (const [label, dueDate] of invalidDates) {
    it(`rejects invalid dueDate: ${label}`, () => {
      const result = createWith({ title: 't', dueDate });
      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.fieldErrors.dueDate).toBeTruthy();
    });
  }

  const validPriorities = ['low', 'medium', 'high'];
  for (const priority of validPriorities) {
    it(`accepts priority ${priority}`, () => {
      const result = createWith({ title: 't', priority });
      expect(result.ok && result.value.priority).toBe(priority);
    });
  }
  const invalidPriorities: Array<[string, unknown]> = [
    ['urgent', 'urgent'],
    ['HIGH', 'HIGH'],
    ['null', null],
    ['number', 1],
  ];
  for (const [label, priority] of invalidPriorities) {
    it(`rejects priority ${label}`, () => {
      const result = createWith({ title: 't', priority });
      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.fieldErrors.priority).toBeTruthy();
    });
  }
});

describe('todo validation: read-only, unknown and atomic patch', () => {
  const createRejected: Array<[string, unknown]> = [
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
  for (const [field, value] of createRejected) {
    it(`create rejects field ${field} and echoes it`, () => {
      const result = createWith({ title: 't', [field]: value });
      expect(result.ok).toBe(false);
      if (!result.ok) {
        expect(result.fieldErrors[field]).toBeTruthy();
      }
    });
  }

  it('create still requires title', () => {
    const result = createWith({ description: 'x' });
    expect(result.ok).toBe(false);
    if (!result.ok) expect(result.fieldErrors.title).toBeTruthy();
  });

  it('patch rejects empty object with _request', () => {
    const result = validateUpdateInput({});
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(Object.keys(result.fieldErrors)).toEqual(['_request']);
      expect(result.fieldErrors._request).toBeTruthy();
    }
  });

  const patchRejected: Array<[string, unknown]> = [
    ['id', 'x'],
    ['createdAt', '2026-01-01T00:00:00.000Z'],
    ['updatedAt', '2026-01-01T00:00:00.000Z'],
    ['completedAt', '2026-01-01T00:00:00.000Z'],
    ['ownerId', 'ownerB'],
    ['userId', 'ownerB'],
    ['due_date', '2027-01-01'],
    ['page_size', 10],
    ['extraField', 1],
  ];
  for (const [field, value] of patchRejected) {
    it(`patch rejects field ${field} and echoes it`, () => {
      const result = validateUpdateInput({ [field]: value });
      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.fieldErrors[field]).toBeTruthy();
    });
  }

  it('patch validates all field values and aggregates errors', () => {
    const result = validateUpdateInput({
      title: '   ',
      priority: 'urgent',
      dueDate: '2026-02-30',
    });
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(Object.keys(result.fieldErrors).sort()).toEqual(['dueDate', 'priority', 'title']);
    }
  });

  it('patch aggregates unknown and invalid fields together', () => {
    const result = validateUpdateInput({ due_date: 'x', priority: 'urgent' });
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(Object.keys(result.fieldErrors).sort()).toEqual(['due_date', 'priority']);
    }
  });

  const patchBadValues: Array<[string, unknown]> = [
    ['title space', { title: '   ' }],
    ['title 101', { title: 'a'.repeat(101) }],
    ['title null', { title: null }],
    ['title number', { title: 1 }],
    ['title array', { title: [] }],
    ['title bool', { title: true }],
    ['title newline', { title: 'a\nb' }],
    ['title cf', { title: '\u200b' }],
    ['description 1001', { description: 'a'.repeat(1001) }],
    ['description null', { description: null }],
    ['description number', { description: 1 }],
    ['description array', { description: [] }],
    ['description bool', { description: true }],
    ['description nul', { description: 'a\u0000' }],
    ['description cr', { description: 'a\r' }],
    ['dueDate invalid', { dueDate: '2026-02-30' }],
    ['dueDate empty', { dueDate: '' }],
    ['dueDate number', { dueDate: 1 }],
    ['priority HIGH', { priority: 'HIGH' }],
    ['priority urgent', { priority: 'urgent' }],
    ['priority null', { priority: null }],
    ['priority number', { priority: 1 }],
    ['completed string', { completed: 'true' }],
    ['completed 1', { completed: 1 }],
    ['completed 0', { completed: 0 }],
    ['completed null', { completed: null }],
  ];
  for (const [label, body] of patchBadValues) {
    it(`patch rejects bad value: ${label}`, () => {
      const result = validateUpdateInput(body as Record<string, unknown>);
      expect(result.ok).toBe(false);
    });
  }

  it('patch accepts valid fields and keeps only provided keys', () => {
    const result = validateUpdateInput({ title: '  new  ', dueDate: null, completed: true });
    expect(result).toEqual({
      ok: true,
      value: { title: 'new', dueDate: null, completed: true },
    });
  });
});

describe('todo validation: fieldErrors safety and limits', () => {
  it('never echoes unsafe field names and sets _request', () => {
    const unsafeNames = ['__proto__', 'prototype', 'constructor', 'a'.repeat(65), 'a\nb', 'bad name'];
    for (const name of unsafeNames) {
      const body: Record<string, unknown> = { title: 'ok' };
      Object.defineProperty(body, name, { value: 1, enumerable: true });
      const result = validateCreateInput(body);
      expect(result.ok).toBe(false);
      if (!result.ok) {
        expect(Object.prototype.hasOwnProperty.call(result.fieldErrors, name)).toBe(false);
        expect(result.fieldErrors._request).toBeTruthy();
        expect(Object.keys(result.fieldErrors).length).toBe(1);
      }
    }
  });

  it('truncates more than 20 field errors to first 20 ASCII-ordered keys plus _request', () => {
    const body: Record<string, unknown> = { title: 'ok' };
    for (let i = 1; i <= 25; i += 1) {
      body[`x${String(i).padStart(2, '0')}`] = i;
    }
    const result = validateCreateInput(body);
    expect(result.ok).toBe(false);
    if (!result.ok) {
      const keys = Object.keys(result.fieldErrors);
      expect(keys.length).toBe(21);
      expect(keys).toEqual([...Array.from({ length: 20 }, (_, i) => `x${String(i + 1).padStart(2, '0')}`), '_request']);
      expect(result.fieldErrors._request).toBeTruthy();
    }
  });

  it('collector keeps safe field names and orders by ASCII', () => {
    const collector = new FieldErrorCollector();
    collector.add('b', 'b');
    collector.add('A', 'A');
    collector.add('a', 'a');
    expect(Object.keys(collector.toFieldErrors())).toEqual(['A', 'a', 'b']);
    expect(collector.hasErrors()).toBe(true);
  });
});

describe('todo validation: list query params', () => {
  it('applies defaults for empty params', () => {
    expect(validateListQuery([])).toEqual({
      ok: true,
      value: { status: 'all', keyword: null, page: 1, pageSize: 20 },
    });
  });

  it('accepts boundary values', () => {
    const result = validateListQuery([
      ['status', 'completed'],
      ['keyword', 'k'.repeat(50)],
      ['page', '1000000'],
      ['pageSize', '100'],
    ]);
    expect(result).toEqual({
      ok: true,
      value: { status: 'completed', keyword: 'k'.repeat(50), page: 1000000, pageSize: 100 },
    });
    const blank = validateListQuery([['keyword', '   ']]);
    expect(blank.ok && blank.value.keyword).toBeNull();
  });

  const invalidCases: Array<[string, Array<[string, string]>, string]> = [
    ['status done', [['status', 'done']], 'status'],
    ['status ACTIVE', [['status', 'ACTIVE']], 'status'],
    ['page 0', [['page', '0']], 'page'],
    ['page -1', [['page', '-1']], 'page'],
    ['page 1.5', [['page', '1.5']], 'page'],
    ['page abc', [['page', 'abc']], 'page'],
    ['page 1000001', [['page', '1000001']], 'page'],
    ['page 01', [['page', '01']], 'page'],
    ['page +1', [['page', '+1']], 'page'],
    ['page empty', [['page', '']], 'page'],
    ['page space1', [['page', ' 1']], 'page'],
    ['pageSize 0', [['pageSize', '0']], 'pageSize'],
    ['pageSize 101', [['pageSize', '101']], 'pageSize'],
    ['pageSize abc', [['pageSize', 'abc']], 'pageSize'],
    ['pageSize 1.5', [['pageSize', '1.5']], 'pageSize'],
    ['pageSize 01', [['pageSize', '01']], 'pageSize'],
    ['pageSize empty', [['pageSize', '']], 'pageSize'],
    ['keyword 51', [['keyword', 'k'.repeat(51)]], 'keyword'],
    ['unknown userId', [['userId', 'ownerB']], 'userId'],
    ['unknown ownerId', [['ownerId', 'ownerB']], 'ownerId'],
    ['unknown page_size', [['page_size', '10']], 'page_size'],
    ['unknown sort', [['sort', 'title']], 'sort'],
    ['unknown dueDate', [['dueDate', '2027-01-01']], 'dueDate'],
    ['duplicate page', [['page', '1'], ['page', '2']], 'page'],
    ['duplicate status', [['status', 'all'], ['status', 'active']], 'status'],
  ];
  for (const [label, params, field] of invalidCases) {
    it(`rejects invalid list query: ${label}`, () => {
      const result = validateListQuery(params);
      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.fieldErrors[field]).toBeTruthy();
    });
  }

  it('routes unsafe query names to _request', () => {
    const collector = new FieldErrorCollector();
    addUnknownQueryErrors(collector, [
      ['__proto__', 'x'],
      ['foo', 'bar'],
    ]);
    expect(collector.hasErrors()).toBe(true);
    const errors = collector.toFieldErrors();
    expect(errors.foo).toBeTruthy();
    expect(errors._request).toBeTruthy();
    expect(Object.prototype.hasOwnProperty.call(errors, '__proto__')).toBe(false);
  });
});

describe('todo validation: id and idempotency key formats', () => {
  it('validates todoId format', () => {
    expect(isValidTodoId('a'.repeat(22))).toBe(true);
    expect(isValidTodoId('A-Z_0'.padEnd(64, 'a'))).toBe(true);
    expect(isValidTodoId('a'.repeat(21))).toBe(false);
    expect(isValidTodoId('a'.repeat(65))).toBe(false);
    expect(isValidTodoId('bad id!')).toBe(false);
    expect(isValidTodoId('a/b')).toBe(false);
    expect(isValidTodoId('')).toBe(false);
  });

  it('validates Idempotency-Key format', () => {
    expect(isValidIdempotencyKey('key-0001')).toBe(true);
    expect(isValidIdempotencyKey('a'.repeat(128))).toBe(true);
    expect(isValidIdempotencyKey('a'.repeat(8))).toBe(true);
    expect(isValidIdempotencyKey('short')).toBe(false);
    expect(isValidIdempotencyKey('a'.repeat(129))).toBe(false);
    expect(isValidIdempotencyKey('has space')).toBe(false);
    expect(isValidIdempotencyKey('bad!key!!')).toBe(false);
    expect(isValidIdempotencyKey('ключ-0001')).toBe(false);
  });
});
