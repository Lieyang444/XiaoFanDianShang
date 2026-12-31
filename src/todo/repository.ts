import { mkdirSync } from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import type {
  CreateTodoInput,
  IdempotencyRecord,
  StoredTodo,
  TodoPriority,
  TodoStatusFilter,
} from './types.js';
import { isValidTodoId } from './validation.js';

export interface ListFilter {
  ownerId: string;
  status: TodoStatusFilter;
  keyword: string | null;
  page: number;
  pageSize: number;
}

export interface ListResult {
  items: StoredTodo[];
  total: number;
}

export interface AtomicCreateParams {
  ownerId: string;
  route: string;
  input: CreateTodoInput;
  now: number;
  generateId: () => string;
  maxRecords: number;
  maxIdAttempts: number;
  fingerprint: string;
  idempotencyKey?: string;
  ttlMs: number;
  serialize: (todo: StoredTodo) => string;
}

export type AtomicCreateResult =
  | { status: 'created'; todo: StoredTodo; responseBody: string }
  | { status: 'replayed'; responseBody: string }
  | { status: 'quota_exceeded' }
  | { status: 'idempotency_conflict' }
  | { status: 'id_conflict' };

export interface TodoRepository {
  initialize(): void;
  close(): void;
  findById(ownerId: string, id: string): StoredTodo | undefined;
  list(filter: ListFilter): ListResult;
  countByOwner(ownerId: string): number;
  findIdempotency(ownerId: string, route: string, key: string): IdempotencyRecord | undefined;
  deleteIdempotency(ownerId: string, route: string, key: string): void;
  saveIdempotency(record: IdempotencyRecord): void;
  runInTransaction<T>(fn: () => T): T;
  reserveId(id: string): boolean;
  insertTodo(record: StoredTodo): void;
  updateTodo(record: StoredTodo): boolean;
  deleteTodo(ownerId: string, id: string): boolean;
  createTodoAtomically(params: AtomicCreateParams): AtomicCreateResult;
}

const SCHEMA_SQL = `
CREATE TABLE IF NOT EXISTS todos (
  id TEXT PRIMARY KEY COLLATE BINARY,
  ownerId TEXT NOT NULL,
  title TEXT NOT NULL,
  description TEXT NOT NULL,
  dueDate TEXT NULL CHECK (dueDate IS NULL OR length(dueDate) = 10),
  priority TEXT NOT NULL CHECK (priority IN ('low','medium','high')),
  completed INTEGER NOT NULL DEFAULT 0 CHECK (completed IN (0,1)),
  createdAt INTEGER NOT NULL,
  updatedAt INTEGER NOT NULL,
  completedAt INTEGER NULL,
  CHECK ((completed = 0 AND completedAt IS NULL) OR (completed = 1 AND completedAt IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS idx_todos_owner_created ON todos(ownerId, createdAt DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_todos_owner_completed_created ON todos(ownerId, completed, createdAt DESC, id DESC);

CREATE TABLE IF NOT EXISTS usedIds (id TEXT PRIMARY KEY COLLATE BINARY);
CREATE TABLE IF NOT EXISTS idempotencyKeys (
  ownerId TEXT NOT NULL,
  route TEXT NOT NULL,
  key TEXT NOT NULL,
  fingerprint TEXT NOT NULL,
  statusCode INTEGER NOT NULL,
  responseBody TEXT NOT NULL,
  createdAt INTEGER NOT NULL,
  expiresAt INTEGER NOT NULL,
  PRIMARY KEY (ownerId, route, key)
);
`;

const TODO_COLUMNS =
  'id, ownerId, title, description, dueDate, priority, completed, createdAt, updatedAt, completedAt';

interface TodoRow {
  id: string;
  ownerId: string;
  title: string;
  description: string;
  dueDate: string | null;
  priority: string;
  completed: number;
  createdAt: number;
  updatedAt: number;
  completedAt: number | null;
}

interface IdempotencyRow {
  ownerId: string;
  route: string;
  key: string;
  fingerprint: string;
  statusCode: number;
  responseBody: string;
  createdAt: number;
  expiresAt: number;
}

function rowToTodo(row: TodoRow): StoredTodo {
  return {
    id: row.id,
    ownerId: row.ownerId,
    title: row.title,
    description: row.description,
    dueDate: row.dueDate,
    priority: row.priority as TodoPriority,
    completed: Number(row.completed) === 1,
    createdAt: Number(row.createdAt),
    updatedAt: Number(row.updatedAt),
    completedAt: row.completedAt === null ? null : Number(row.completedAt),
  };
}

function escapeLike(value: string): string {
  return value.replace(/[\\%_]/g, (ch) => `\\${ch}`);
}

export class SqliteTodoRepository implements TodoRepository {
  private readonly db: DatabaseSync;

  constructor(location: string) {
    if (location !== ':memory:') {
      mkdirSync(path.dirname(location), { recursive: true });
    }
    this.db = new DatabaseSync(location);
  }

  initialize(): void {
    this.db.exec('PRAGMA busy_timeout = 5000;');
    this.db.exec('PRAGMA foreign_keys = ON;');
    this.db.exec('PRAGMA journal_mode = WAL;');
    this.db.exec(SCHEMA_SQL);
  }

  close(): void {
    this.db.close();
  }

  findById(ownerId: string, id: string): StoredTodo | undefined {
    const row = this.db
      .prepare(`SELECT ${TODO_COLUMNS} FROM todos WHERE ownerId = ? AND id = ?`)
      .get(ownerId, id) as unknown as TodoRow | undefined;
    return row === undefined ? undefined : rowToTodo(row);
  }

  list(filter: ListFilter): ListResult {
    const conditions: string[] = ['ownerId = ?'];
    const params: Array<string | number> = [filter.ownerId];
    if (filter.status === 'active') {
      conditions.push('completed = 0');
    } else if (filter.status === 'completed') {
      conditions.push('completed = 1');
    }
    if (filter.keyword !== null) {
      conditions.push("(title LIKE ? ESCAPE '\\' OR description LIKE ? ESCAPE '\\')");
      const pattern = `%${escapeLike(filter.keyword)}%`;
      params.push(pattern, pattern);
    }
    const where = conditions.join(' AND ');
    const countRow = this.db
      .prepare(`SELECT COUNT(*) AS cnt FROM todos WHERE ${where}`)
      .get(...params) as unknown as { cnt: number };
    const total = Number(countRow.cnt);
    const offset = (filter.page - 1) * filter.pageSize;
    if (offset >= total) {
      return { items: [], total };
    }
    const rows = this.db
      .prepare(
        `SELECT ${TODO_COLUMNS} FROM todos WHERE ${where} ORDER BY createdAt DESC, id DESC LIMIT ? OFFSET ?`,
      )
      .all(...params, filter.pageSize, offset) as unknown as TodoRow[];
    return { items: rows.map(rowToTodo), total };
  }

  countByOwner(ownerId: string): number {
    const row = this.db
      .prepare('SELECT COUNT(*) AS cnt FROM todos WHERE ownerId = ?')
      .get(ownerId) as unknown as { cnt: number };
    return Number(row.cnt);
  }

  findIdempotency(ownerId: string, route: string, key: string): IdempotencyRecord | undefined {
    const row = this.db
      .prepare(
        'SELECT ownerId, route, key, fingerprint, statusCode, responseBody, createdAt, expiresAt FROM idempotencyKeys WHERE ownerId = ? AND route = ? AND key = ?',
      )
      .get(ownerId, route, key) as unknown as IdempotencyRow | undefined;
    if (row === undefined) return undefined;
    return {
      ownerId: row.ownerId,
      route: row.route,
      key: row.key,
      fingerprint: row.fingerprint,
      statusCode: Number(row.statusCode),
      responseBody: row.responseBody,
      createdAt: Number(row.createdAt),
      expiresAt: Number(row.expiresAt),
    };
  }

  deleteIdempotency(ownerId: string, route: string, key: string): void {
    this.db
      .prepare('DELETE FROM idempotencyKeys WHERE ownerId = ? AND route = ? AND key = ?')
      .run(ownerId, route, key);
  }

  saveIdempotency(record: IdempotencyRecord): void {
    this.db
      .prepare(
        'INSERT INTO idempotencyKeys (ownerId, route, key, fingerprint, statusCode, responseBody, createdAt, expiresAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        record.ownerId,
        record.route,
        record.key,
        record.fingerprint,
        record.statusCode,
        record.responseBody,
        record.createdAt,
        record.expiresAt,
      );
  }

  runInTransaction<T>(fn: () => T): T {
    this.db.exec('BEGIN IMMEDIATE');
    try {
      const result = fn();
      this.db.exec('COMMIT');
      return result;
    } catch (error) {
      try {
        this.db.exec('ROLLBACK');
      } catch {
        // 保留原始错误。
      }
      throw error;
    }
  }

  reserveId(id: string): boolean {
    const result = this.db.prepare('INSERT OR IGNORE INTO usedIds (id) VALUES (?)').run(id);
    return Number(result.changes) > 0;
  }

  insertTodo(record: StoredTodo): void {
    this.db
      .prepare(
        'INSERT INTO todos (id, ownerId, title, description, dueDate, priority, completed, createdAt, updatedAt, completedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        record.id,
        record.ownerId,
        record.title,
        record.description,
        record.dueDate,
        record.priority,
        record.completed ? 1 : 0,
        record.createdAt,
        record.updatedAt,
        record.completedAt,
      );
  }

  updateTodo(record: StoredTodo): boolean {
    const result = this.db
      .prepare(
        'UPDATE todos SET title = ?, description = ?, dueDate = ?, priority = ?, completed = ?, updatedAt = ?, completedAt = ? WHERE ownerId = ? AND id = ?',
      )
      .run(
        record.title,
        record.description,
        record.dueDate,
        record.priority,
        record.completed ? 1 : 0,
        record.updatedAt,
        record.completedAt,
        record.ownerId,
        record.id,
      );
    return Number(result.changes) > 0;
  }

  deleteTodo(ownerId: string, id: string): boolean {
    const result = this.db
      .prepare('DELETE FROM todos WHERE ownerId = ? AND id = ?')
      .run(ownerId, id);
    return Number(result.changes) > 0;
  }

  createTodoAtomically(params: AtomicCreateParams): AtomicCreateResult {
    return this.runInTransaction<AtomicCreateResult>(() => {
      if (params.idempotencyKey !== undefined) {
        const existing = this.findIdempotency(
          params.ownerId,
          params.route,
          params.idempotencyKey,
        );
        if (existing !== undefined && existing.expiresAt > params.now) {
          if (existing.fingerprint !== params.fingerprint) {
            return { status: 'idempotency_conflict' };
          }
          return { status: 'replayed', responseBody: existing.responseBody };
        }
      }

      if (this.countByOwner(params.ownerId) >= params.maxRecords) {
        return { status: 'quota_exceeded' };
      }

      let chosenId: string | undefined;
      for (let attempt = 0; attempt < params.maxIdAttempts; attempt += 1) {
        const candidate = params.generateId();
        if (!isValidTodoId(candidate)) continue;
        if (this.reserveId(candidate)) {
          chosenId = candidate;
          break;
        }
      }
      if (chosenId === undefined) {
        return { status: 'id_conflict' };
      }

      const record: StoredTodo = {
        id: chosenId,
        ownerId: params.ownerId,
        title: params.input.title,
        description: params.input.description,
        dueDate: params.input.dueDate,
        priority: params.input.priority,
        completed: false,
        createdAt: params.now,
        updatedAt: params.now,
        completedAt: null,
      };
      this.insertTodo(record);
      const responseBody = params.serialize(record);
      if (params.idempotencyKey !== undefined) {
        this.deleteIdempotency(params.ownerId, params.route, params.idempotencyKey);
        this.saveIdempotency({
          ownerId: params.ownerId,
          route: params.route,
          key: params.idempotencyKey,
          fingerprint: params.fingerprint,
          statusCode: 201,
          responseBody,
          createdAt: params.now,
          expiresAt: params.now + params.ttlMs,
        });
      }
      return { status: 'created', todo: record, responseBody };
    });
  }
}
