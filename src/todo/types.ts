export type TodoPriority = 'low' | 'medium' | 'high';

export type TodoStatusFilter = 'all' | 'active' | 'completed';

export interface Todo {
  id: string;
  title: string;
  description: string;
  dueDate: string | null;
  priority: TodoPriority;
  completed: boolean;
  createdAt: string;
  updatedAt: string;
  completedAt: string | null;
}

export interface StoredTodo {
  id: string;
  ownerId: string;
  title: string;
  description: string;
  dueDate: string | null;
  priority: TodoPriority;
  completed: boolean;
  createdAt: number;
  updatedAt: number;
  completedAt: number | null;
}

export interface CreateTodoInput {
  title: string;
  description: string;
  dueDate: string | null;
  priority: TodoPriority;
}

export interface UpdateTodoInput {
  title?: string;
  description?: string;
  dueDate?: string | null;
  priority?: TodoPriority;
  completed?: boolean;
}

export interface ListQuery {
  status: TodoStatusFilter;
  keyword: string | null;
  page: number;
  pageSize: number;
}

export interface TodoListResponse {
  items: Todo[];
  page: number;
  pageSize: number;
  total: number;
  totalPages: number;
}

export type ErrorCode =
  | 'INVALID_REQUEST'
  | 'UNAUTHENTICATED'
  | 'TODO_NOT_FOUND'
  | 'ROUTE_NOT_FOUND'
  | 'METHOD_NOT_ALLOWED'
  | 'QUOTA_EXCEEDED'
  | 'IDEMPOTENCY_CONFLICT'
  | 'IDEMPOTENCY_IN_PROGRESS'
  | 'PAYLOAD_TOO_LARGE'
  | 'URI_TOO_LONG'
  | 'UNSUPPORTED_MEDIA_TYPE'
  | 'RATE_LIMITED'
  | 'INTERNAL_ERROR';

export interface ErrorResponse {
  error: {
    code: ErrorCode;
    message: string;
    fieldErrors?: Record<string, string>;
  };
}

export interface OwnerContext {
  ownerId: string;
}

export interface AppConfig {
  server: { host: string; port: number };
  storage: { databasePath: string };
  auth: { mode: 'local-loopback'; localOwnerId: string };
  rateLimit: { readPerMinute: number; writePerMinute: number };
  quota: { maxRecords: number };
  idempotency: { ttlMs: number; inProgressWaitMs: number };
}

export interface ConfigOverrides {
  server?: Partial<AppConfig['server']>;
  storage?: Partial<AppConfig['storage']>;
  auth?: Partial<AppConfig['auth']>;
  rateLimit?: Partial<AppConfig['rateLimit']>;
  quota?: Partial<AppConfig['quota']>;
  idempotency?: Partial<AppConfig['idempotency']>;
}

export interface IdempotencyRecord {
  ownerId: string;
  route: string;
  key: string;
  fingerprint: string;
  statusCode: number;
  responseBody: string;
  createdAt: number;
  expiresAt: number;
}
