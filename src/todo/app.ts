import http from 'node:http';
import { createLocalLoopbackOwnerResolver, type OwnerResolver } from './auth.js';
import { systemClock, type Clock } from './clock.js';
import { loadConfig } from './config.js';
import { createTodoHttpServer } from './http/server.js';
import { defaultIdGenerator, type IdGenerator } from './id-generator.js';
import { RateLimiter } from './rate-limiter.js';
import { SqliteTodoRepository, type TodoRepository } from './repository.js';
import { TodoService, type Logger } from './service.js';
import type { AppConfig } from './types.js';

export interface BuildTodoAppOptions {
  config?: AppConfig;
  clock?: Clock;
  idGenerator?: IdGenerator;
  ownerResolver?: OwnerResolver;
  repository?: TodoRepository;
  logger?: Logger;
  databasePath?: string;
  beforeIdempotentCreate?: (key: string) => Promise<void>;
}

export interface TodoApp {
  server: http.Server;
  repository: TodoRepository;
  config: AppConfig;
  close(): Promise<void>;
}

export function createDefaultLogger(): Logger {
  return {
    info(entry: Record<string, unknown>): void {
      process.stdout.write(`${JSON.stringify(entry)}\n`);
    },
    error(entry: Record<string, unknown>): void {
      process.stderr.write(`${JSON.stringify(entry)}\n`);
    },
  };
}

export function buildTodoApp(options: BuildTodoAppOptions = {}): TodoApp {
  const config = options.config ?? loadConfig();
  const clock = options.clock ?? systemClock;
  const idGenerator = options.idGenerator ?? defaultIdGenerator;
  const ownerResolver =
    options.ownerResolver ?? createLocalLoopbackOwnerResolver(config.auth.localOwnerId);
  const logger = options.logger ?? createDefaultLogger();
  const databasePath = options.databasePath ?? config.storage.databasePath;

  let repository = options.repository;
  if (repository === undefined) {
    repository = new SqliteTodoRepository(databasePath);
    repository.initialize();
  }
  const rateLimiter = new RateLimiter({
    readPerMinute: config.rateLimit.readPerMinute,
    writePerMinute: config.rateLimit.writePerMinute,
    clock,
  });
  const service = new TodoService({
    repository,
    clock,
    idGenerator,
    config,
    ...(options.beforeIdempotentCreate !== undefined
      ? { beforeIdempotentCreate: options.beforeIdempotentCreate }
      : {}),
  });
  const server = createTodoHttpServer({
    service,
    repository,
    ownerResolver,
    rateLimiter,
    logger,
    clock,
    config,
  });

  let closed = false;
  const close = async (): Promise<void> => {
    if (closed) return;
    closed = true;
    await new Promise<void>((resolve) => {
      if (!server.listening) {
        resolve();
        return;
      }
      server.close(() => resolve());
      server.closeIdleConnections?.();
      server.closeAllConnections?.();
    });
    repository.close();
  };

  return { server, repository, config, close };
}
