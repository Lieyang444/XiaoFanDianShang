import type {
  CreateTodoInput,
  ListQuery,
  TodoPriority,
  TodoStatusFilter,
  UpdateTodoInput,
} from './types.js';

export type ValidationResult<T> =
  | { ok: true; value: T }
  | { ok: false; fieldErrors: Record<string, string> };

const SAFE_FIELD_NAME = /^[A-Za-z_][A-Za-z0-9_]{0,63}$/;
const FORBIDDEN_FIELD_NAMES = new Set(['__proto__', 'prototype', 'constructor']);
const CONTROL_OR_FORMAT = /[\p{Cc}\p{Cf}]/u;
const WHITE_SPACE_TRIM = /^\p{White_Space}+|\p{White_Space}+$/gu;
const DATE_PATTERN = /^([0-9]{4})-([0-9]{2})-([0-9]{2})$/;
const PAGE_PATTERN = /^[1-9][0-9]{0,6}$/;
const PAGE_SIZE_PATTERN = /^[1-9][0-9]{0,2}$/;
const TODO_ID_PATTERN = /^[A-Za-z0-9_-]{22,64}$/;
const IDEMPOTENCY_KEY_PATTERN = /^[A-Za-z0-9_-]{8,128}$/;
const PRIORITIES: readonly TodoPriority[] = ['low', 'medium', 'high'];
const STATUS_FILTERS: readonly TodoStatusFilter[] = ['all', 'active', 'completed'];
const MAX_FIELD_ERROR_KEYS = 20;

const CREATE_FIELDS = ['title', 'description', 'dueDate', 'priority'] as const;
const UPDATE_FIELDS = ['title', 'description', 'dueDate', 'priority', 'completed'] as const;
const LIST_QUERY_FIELDS = ['status', 'keyword', 'page', 'pageSize'] as const;

export function isSafeFieldName(name: string): boolean {
  return SAFE_FIELD_NAME.test(name) && !FORBIDDEN_FIELD_NAMES.has(name);
}

export function trimWhiteSpace(value: string): string {
  return value.replace(WHITE_SPACE_TRIM, '');
}

export function codePointLength(value: string): number {
  let count = 0;
  for (const _char of value) count += 1;
  return count;
}

export function isValidTodoId(id: string): boolean {
  return TODO_ID_PATTERN.test(id);
}

export function isValidIdempotencyKey(key: string): boolean {
  return IDEMPOTENCY_KEY_PATTERN.test(key);
}

export class FieldErrorCollector {
  private readonly errors = new Map<string, string>();
  private requestError: string | undefined;

  add(field: string, message: string): void {
    if (!isSafeFieldName(field)) {
      this.addRequest('请求包含不受支持的字段名');
      return;
    }
    if (!this.errors.has(field)) {
      this.errors.set(field, message);
    }
  }

  addRequest(message: string): void {
    if (this.requestError === undefined) {
      this.requestError = message;
    }
  }

  hasErrors(): boolean {
    return this.errors.size > 0 || this.requestError !== undefined;
  }

  toFieldErrors(): Record<string, string> {
    const sorted = [...this.errors.entries()].sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0));
    const truncated = sorted.length > MAX_FIELD_ERROR_KEYS;
    const kept = sorted.slice(0, MAX_FIELD_ERROR_KEYS);
    const result: Record<string, string> = {};
    for (const [key, message] of kept) {
      result[key] = message;
    }
    let requestError = this.requestError;
    if (truncated) {
      requestError ??= '存在过多非法字段，仅返回前 20 个字段错误';
    }
    if (requestError !== undefined) {
      result._request = requestError;
    }
    return result;
  }
}

function hasOwn(target: Record<string, unknown>, key: string): boolean {
  return Object.prototype.hasOwnProperty.call(target, key);
}

function normalizeTitle(raw: unknown, collector: FieldErrorCollector, name = 'title'): string | undefined {
  if (typeof raw !== 'string') {
    collector.add(name, '标题必须为字符串');
    return undefined;
  }
  if (CONTROL_OR_FORMAT.test(raw)) {
    collector.add(name, '标题不能包含控制字符或格式字符');
    return undefined;
  }
  const normalized = trimWhiteSpace(raw);
  const length = codePointLength(normalized);
  if (length < 1 || length > 100) {
    collector.add(name, '标题去除首尾空白后长度必须为 1–100 个字符');
    return undefined;
  }
  return normalized;
}

function normalizeDescription(
  raw: unknown,
  collector: FieldErrorCollector,
  name = 'description',
): string | undefined {
  if (typeof raw !== 'string') {
    collector.add(name, '描述必须为字符串');
    return undefined;
  }
  const withoutAllowed = raw.replace(/[\n\t]/g, '');
  if (CONTROL_OR_FORMAT.test(withoutAllowed)) {
    collector.add(name, '描述不能包含除换行与制表符外的控制字符或格式字符');
    return undefined;
  }
  const normalized = trimWhiteSpace(raw);
  const length = codePointLength(normalized);
  if (length > 1000) {
    collector.add(name, '描述去除首尾空白后长度必须为 0–1000 个字符');
    return undefined;
  }
  return normalized;
}

function isLeapYear(year: number): boolean {
  return year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0);
}

function daysInMonth(year: number, month: number): number {
  const days = [31, isLeapYear(year) ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
  return days[month - 1] ?? 0;
}

export function isValidDueDate(value: string): boolean {
  const match = DATE_PATTERN.exec(value);
  if (!match) return false;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  if (year < 1000 || year > 9999) return false;
  if (month < 1 || month > 12) return false;
  if (day < 1 || day > daysInMonth(year, month)) return false;
  return true;
}

function normalizeDueDate(
  raw: unknown,
  collector: FieldErrorCollector,
  name = 'dueDate',
): string | null | undefined {
  if (raw === null) return null;
  if (typeof raw !== 'string' || !isValidDueDate(raw)) {
    collector.add(name, '截止日期必须为 YYYY-MM-DD 格式的合法日期（年份 1000–9999）或 null');
    return undefined;
  }
  return raw;
}

function normalizePriority(
  raw: unknown,
  collector: FieldErrorCollector,
  name = 'priority',
): TodoPriority | undefined {
  if (typeof raw !== 'string' || !PRIORITIES.includes(raw as TodoPriority)) {
    collector.add(name, '优先级必须为 low、medium 或 high');
    return undefined;
  }
  return raw as TodoPriority;
}

function normalizeCompleted(
  raw: unknown,
  collector: FieldErrorCollector,
  name = 'completed',
): boolean | undefined {
  if (typeof raw !== 'boolean') {
    collector.add(name, '完成状态必须为布尔值');
    return undefined;
  }
  return raw;
}

function addUnsupportedFields(
  input: Record<string, unknown>,
  allowed: readonly string[],
  collector: FieldErrorCollector,
): void {
  const allowedSet = new Set(allowed);
  for (const key of Object.keys(input)) {
    if (allowedSet.has(key)) continue;
    if (key === 'ownerId' || key === 'userId') {
      collector.add(key, '不允许在请求中指定所有者字段');
    } else {
      collector.add(key, '不支持的字段');
    }
  }
}

export function validateCreateInput(input: Record<string, unknown>): ValidationResult<CreateTodoInput> {
  const collector = new FieldErrorCollector();
  addUnsupportedFields(input, CREATE_FIELDS, collector);

  const title = hasOwn(input, 'title') ? normalizeTitle(input.title, collector) : undefined;
  if (!hasOwn(input, 'title')) {
    collector.add('title', '标题为必填字段');
  }
  const description = hasOwn(input, 'description')
    ? normalizeDescription(input.description, collector)
    : '';
  const dueDate = hasOwn(input, 'dueDate') ? normalizeDueDate(input.dueDate, collector) : null;
  const priority = hasOwn(input, 'priority')
    ? normalizePriority(input.priority, collector)
    : 'medium';

  if (
    collector.hasErrors() ||
    title === undefined ||
    description === undefined ||
    dueDate === undefined ||
    priority === undefined
  ) {
    return { ok: false, fieldErrors: collector.toFieldErrors() };
  }
  return { ok: true, value: { title, description, dueDate, priority } };
}

export function validateUpdateInput(input: Record<string, unknown>): ValidationResult<UpdateTodoInput> {
  const collector = new FieldErrorCollector();
  addUnsupportedFields(input, UPDATE_FIELDS, collector);

  const keys = Object.keys(input);
  if (keys.length === 0) {
    collector.addRequest('PATCH 请求体不能为空对象，至少需要提供一个可更新字段');
  }

  const value: UpdateTodoInput = {};
  if (hasOwn(input, 'title')) {
    const title = normalizeTitle(input.title, collector);
    if (title !== undefined) value.title = title;
  }
  if (hasOwn(input, 'description')) {
    const description = normalizeDescription(input.description, collector);
    if (description !== undefined) value.description = description;
  }
  if (hasOwn(input, 'dueDate')) {
    const dueDate = normalizeDueDate(input.dueDate, collector);
    if (dueDate !== undefined) value.dueDate = dueDate;
  }
  if (hasOwn(input, 'priority')) {
    const priority = normalizePriority(input.priority, collector);
    if (priority !== undefined) value.priority = priority;
  }
  if (hasOwn(input, 'completed')) {
    const completed = normalizeCompleted(input.completed, collector);
    if (completed !== undefined) value.completed = completed;
  }

  if (collector.hasErrors()) {
    return { ok: false, fieldErrors: collector.toFieldErrors() };
  }
  return { ok: true, value };
}

export function addUnknownQueryErrors(
  collector: FieldErrorCollector,
  params: Array<[string, string]>,
): void {
  for (const [name] of params) {
    if (name === 'ownerId' || name === 'userId') {
      collector.add(name, '不允许在查询参数中指定所有者字段');
    } else {
      collector.add(name, '不支持的查询参数');
    }
  }
}

export function validateListQuery(
  params: Array<[string, string]>,
): ValidationResult<ListQuery> {
  const collector = new FieldErrorCollector();
  const counts = new Map<string, number>();
  for (const [name] of params) {
    counts.set(name, (counts.get(name) ?? 0) + 1);
  }

  let status: TodoStatusFilter = 'all';
  let keyword: string | null = null;
  let page = 1;
  let pageSize = 20;
  const knownSet = new Set<string>(LIST_QUERY_FIELDS);

  for (const [name, rawValue] of params) {
    if (!knownSet.has(name)) {
      if (name === 'ownerId' || name === 'userId') {
        collector.add(name, '不允许在查询参数中指定所有者字段');
      } else {
        collector.add(name, '不支持的查询参数');
      }
      continue;
    }
    if ((counts.get(name) ?? 0) > 1) {
      collector.add(name, '查询参数不能重复出现');
      continue;
    }
    if (name === 'status') {
      if (!STATUS_FILTERS.includes(rawValue as TodoStatusFilter)) {
        collector.add('status', '状态过滤必须为 all、active 或 completed');
      } else {
        status = rawValue as TodoStatusFilter;
      }
    } else if (name === 'keyword') {
      const normalized = trimWhiteSpace(rawValue);
      if (normalized.length === 0) {
        keyword = null;
      } else if (codePointLength(normalized) > 50) {
        collector.add('keyword', '关键字去除首尾空白后长度必须为 1–50 个字符');
      } else {
        keyword = normalized;
      }
    } else if (name === 'page') {
      if (!PAGE_PATTERN.test(rawValue) || Number(rawValue) > 1000000) {
        collector.add('page', '页码必须为 1–1000000 的整数');
      } else {
        page = Number(rawValue);
      }
    } else if (name === 'pageSize') {
      if (!PAGE_SIZE_PATTERN.test(rawValue) || Number(rawValue) > 100) {
        collector.add('pageSize', '每页条数必须为 1–100 的整数');
      } else {
        pageSize = Number(rawValue);
      }
    }
  }

  if (collector.hasErrors()) {
    return { ok: false, fieldErrors: collector.toFieldErrors() };
  }
  return { ok: true, value: { status, keyword, page, pageSize } };
}
