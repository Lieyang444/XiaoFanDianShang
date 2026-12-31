import type { Clock } from './clock.js';
import type { IdGenerator } from './id-generator.js';
import { createAppError } from './errors.js';
import type { TodoRepository } from './repository.js';
import type {
  AppConfig,
  CreateTodoInput,
  StoredTodo,
  Todo,
  TodoListResponse,
  UpdateTodoInput,
} from './types.js';
import {
  isValidIdempotencyKey,
  validateCreateInput,
  validateListQuery,
  validateUpdateInput,
} from './validation.js';

export const CREATE_ROUTE = 'POST /api/todos';
export const DEFAULT_MAX_ID_ATTEMPTS = 3;

export interface Logger {
  info(entry: Record<string, unknown>): void;
  error(entry: Record<string, unknown>): void;
}

export interface TodoServiceOptions {
  repository: TodoRepository;
  clock: Clock;
  idGenerator: IdGenerator;
  config: AppConfig;
  beforeIdempotentCreate?: (key: string) => Promise<void>;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

export function toTodoView(record: StoredTodo): Todo {
  return {
    id: record.id,
    title: record.title,
    description: record.description,
    dueDate: record.dueDate,
    priority: record.priority,
    completed: record.completed,
    createdAt: new Date(record.createdAt).toISOString(),
    updatedAt: new Date(record.updatedAt).toISOString(),
    completedAt: record.completedAt === null ? null : new Date(record.completedAt).toISOString(),
  };
}

function createFingerprint(input: CreateTodoInput): string {
  return JSON.stringify({
    title: input.title,
    description: input.description,
    dueDate: input.dueDate,
    priority: input.priority,
  });
}

function waitWithTimeout(promise: Promise<void>, timeoutMs: number): Promise<'done' | 'timeout'> {
  return new Promise((resolve) => {
    let settled = false;
    const timer = setTimeout(() => {
      if (settled) return;
      settled = true;
      resolve('timeout');
    }, timeoutMs);
    if (typeof timer.unref === 'function') timer.unref();
    promise.then(() => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      resolve('done');
    });
  });
}

export class TodoService {
  private readonly repository: TodoRepository;
  private readonly clock: Clock;
  private readonly idGenerator: IdGenerator;
  private readonly config: AppConfig;
  private readonly beforeIdempotentCreate: ((key: string) => Promise<void>) | undefined;
  private readonly inflight = new Map<string, Promise<void>>();

  constructor(options: TodoServiceOptions) {
    this.repository = options.repository;
    this.clock = options.clock;
    this.idGenerator = options.idGenerator;
    this.config = options.config;
    this.beforeIdempotentCreate = options.beforeIdempotentCreate;
  }

  async create(ownerId: string, input: unknown, idempotencyKey?: string): Promise<Todo> {
    let validated: CreateTodoInput | undefined;
    let fieldErrors: Record<string, string> = {};
    if (!isRecord(input)) {
      fieldErrors._request = '请求体必须为 JSON 对象';
    } else {
      const result = validateCreateInput(input);
      if (result.ok) {
        validated = result.value;
      } else {
        fieldErrors = { ...result.fieldErrors };
      }
    }
    if (idempotencyKey !== undefined && !isValidIdempotencyKey(idempotencyKey)) {
      fieldErrors._request ??= 'Idempotency-Key 必须匹配 ^[A-Za-z0-9_-]{8,128}$';
    }
    if (Object.keys(fieldErrors).length > 0 || validated === undefined) {
      throw createAppError('INVALID_REQUEST', fieldErrors);
    }
    const inputValue = validated;
    const fingerprint = createFingerprint(inputValue);

    if (idempotencyKey === undefined) {
      return this.createUnkeyed(ownerId, inputValue, fingerprint);
    }

    const scope = `${ownerId}\u0000${idempotencyKey}`;
    for (;;) {
      const pending = this.inflight.get(scope);
      if (pending !== undefined) {
        const outcome = await waitWithTimeout(pending, this.config.idempotency.inProgressWaitMs);
        if (outcome === 'timeout') {
          throw createAppError('IDEMPOTENCY_IN_PROGRESS');
        }
        continue;
      }
      const replay = this.findReplay(ownerId, idempotencyKey, fingerprint);
      if (replay !== undefined) {
        return replay;
      }
      let release!: () => void;
      const gate = new Promise<void>((resolve) => {
        release = resolve;
      });
      this.inflight.set(scope, gate);
      try {
        if (this.beforeIdempotentCreate !== undefined) {
          await this.beforeIdempotentCreate(idempotencyKey);
        }
        return this.createUnkeyed(ownerId, inputValue, fingerprint, idempotencyKey);
      } finally {
        this.inflight.delete(scope);
        release();
      }
    }
  }

  list(ownerId: string, params: Array<[string, string]>): TodoListResponse {
    const validation = validateListQuery(params);
    if (!validation.ok) {
      throw createAppError('INVALID_REQUEST', validation.fieldErrors);
    }
    const { status, keyword, page, pageSize } = validation.value;
    const { items, total } = this.repository.list({ ownerId, status, keyword, page, pageSize });
    const totalPages = total === 0 ? 0 : Math.ceil(total / pageSize);
    return {
      items: items.map(toTodoView),
      page,
      pageSize,
      total,
      totalPages,
    };
  }

  get(ownerId: string, todoId: string): Todo {
    const record = this.repository.findById(ownerId, todoId);
    if (record === undefined) {
      throw createAppError('TODO_NOT_FOUND');
    }
    return toTodoView(record);
  }

  update(ownerId: string, todoId: string, input: unknown): Todo {
    if (!isRecord(input)) {
      throw createAppError('INVALID_REQUEST', { _request: '请求体必须为 JSON 对象' });
    }
    const validation = validateUpdateInput(input);
    if (!validation.ok) {
      throw createAppError('INVALID_REQUEST', validation.fieldErrors);
    }
    const patch: UpdateTodoInput = validation.value;
    const now = this.clock.now();
    return this.repository.runInTransaction(() => {
      const current = this.repository.findById(ownerId, todoId);
      if (current === undefined) {
        throw createAppError('TODO_NOT_FOUND');
      }
      const next: StoredTodo = { ...current };
      let changed = false;

      if (patch.title !== undefined && patch.title !== current.title) {
        next.title = patch.title;
        changed = true;
      }
      if (patch.description !== undefined && patch.description !== current.description) {
        next.description = patch.description;
        changed = true;
      }
      if (patch.dueDate !== undefined && patch.dueDate !== current.dueDate) {
        next.dueDate = patch.dueDate;
        changed = true;
      }
      if (patch.priority !== undefined && patch.priority !== current.priority) {
        next.priority = patch.priority;
        changed = true;
      }
      let completedTransition: boolean | undefined;
      if (patch.completed !== undefined && patch.completed !== current.completed) {
        completedTransition = patch.completed;
        next.completed = patch.completed;
        changed = true;
      }

      if (!changed) {
        return toTodoView(current);
      }
      const updatedAt = Math.max(now, current.updatedAt + 1);
      next.updatedAt = updatedAt;
      if (completedTransition === true) {
        next.completedAt = updatedAt;
      } else if (completedTransition === false) {
        next.completedAt = null;
      }
      if (!this.repository.updateTodo(next)) {
        throw createAppError('TODO_NOT_FOUND');
      }
      return toTodoView(next);
    });
  }

  remove(ownerId: string, todoId: string): void {
    this.repository.runInTransaction(() => {
      if (!this.repository.deleteTodo(ownerId, todoId)) {
        throw createAppError('TODO_NOT_FOUND');
      }
    });
  }

  private findReplay(ownerId: string, idempotencyKey: string, fingerprint: string): Todo | undefined {
    const stored = this.repository.findIdempotency(ownerId, CREATE_ROUTE, idempotencyKey);
    if (stored === undefined) return undefined;
    if (stored.expiresAt <= this.clock.now()) return undefined;
    if (stored.fingerprint !== fingerprint) {
      throw createAppError('IDEMPOTENCY_CONFLICT');
    }
    return JSON.parse(stored.responseBody) as Todo;
  }

  private createUnkeyed(
    ownerId: string,
    input: CreateTodoInput,
    fingerprint: string,
    idempotencyKey?: string,
  ): Todo {
    const now = this.clock.now();
    const outcome = this.repository.createTodoAtomically({
      ownerId,
      route: CREATE_ROUTE,
      input,
      now,
      generateId: () => this.idGenerator.next(),
      maxRecords: this.config.quota.maxRecords,
      maxIdAttempts: DEFAULT_MAX_ID_ATTEMPTS,
      fingerprint,
      ...(idempotencyKey !== undefined ? { idempotencyKey } : {}),
      ttlMs: this.config.idempotency.ttlMs,
      serialize: (record) => JSON.stringify(toTodoView(record)),
    });
    switch (outcome.status) {
      case 'created':
        return toTodoView(outcome.todo);
      case 'replayed':
        return JSON.parse(outcome.responseBody) as Todo;
      case 'quota_exceeded':
        throw createAppError('QUOTA_EXCEEDED');
      case 'idempotency_conflict':
        throw createAppError('IDEMPOTENCY_CONFLICT');
      case 'id_conflict':
        throw createAppError('INTERNAL_ERROR');
    }
  }
}
