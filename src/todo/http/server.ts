import { randomUUID } from 'node:crypto';
import http from 'node:http';
import type { IncomingMessage, ServerResponse } from 'node:http';
import type { OwnerResolver } from '../auth.js';
import type { Clock } from '../clock.js';
import { AppError, createAppError } from '../errors.js';
import { parseJsonObject, JsonParseError } from '../json.js';
import type { RateLimiter } from '../rate-limiter.js';
import type { TodoRepository } from '../repository.js';
import { toTodoView, type Logger, type TodoService } from '../service.js';
import type { AppConfig } from '../types.js';
import {
  FieldErrorCollector,
  addUnknownQueryErrors,
  isValidIdempotencyKey,
  isValidTodoId,
  validateCreateInput,
  validateListQuery,
  validateUpdateInput,
} from '../validation.js';
import {
  MAX_BODY_BYTES,
  readRequestBody,
  requestHasBody,
  validateBodyHeaders,
} from './body.js';
import {
  MAX_QUERY_BYTES,
  QueryParseError,
  decodePathSegment,
  parseQueryParams,
  queryByteLength,
  splitUrl,
} from './query.js';
import {
  sendError,
  sendJson,
  sendNoContent,
  sendRawErrorAndClose,
  sendRawJsonAndClose,
  sendRawNoContentAndClose,
} from './response.js';
import { matchRoute, type MatchedRoute } from './router.js';

export interface TodoHttpServerDeps {
  service: TodoService;
  repository: TodoRepository;
  ownerResolver: OwnerResolver;
  rateLimiter: RateLimiter;
  logger: Logger;
  clock: Clock;
  config: AppConfig;
}

function mergeFieldErrors(
  collector: FieldErrorCollector,
  fieldErrors: Record<string, string>,
): void {
  for (const [key, message] of Object.entries(fieldErrors)) {
    if (key === '_request') {
      collector.addRequest(message);
    } else {
      collector.add(key, message);
    }
  }
}

function decodeBuffer(buffer: Buffer): string | undefined {
  try {
    return new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(buffer);
  } catch {
    return undefined;
  }
}

function readIdempotencyKey(req: IncomingMessage): {
  key?: string;
  invalid: boolean;
} {
  const raw = req.headers['idempotency-key'];
  if (raw === undefined) return { invalid: false };
  if (typeof raw !== 'string' || !isValidIdempotencyKey(raw)) {
    return { invalid: true };
  }
  return { key: raw, invalid: false };
}

async function handleRequest(
  deps: TodoHttpServerDeps,
  req: IncomingMessage,
  res: ServerResponse,
): Promise<void> {
  const requestId = randomUUID();
  const startedAt = Date.now();
  const method = req.method ?? '';
  let routeTemplate = 'unmatched';
  let bodyComplete = !(method === 'POST' || method === 'PATCH');
  let rawClose =
    !(method === 'POST' || method === 'PATCH') && requestHasBody(req);

  const respondError = (error: AppError): void => {
    if (rawClose) {
      sendRawErrorAndClose(req, res, error, method === 'HEAD');
    } else {
      sendError(res, error);
    }
  };

  try {
    const { path, rawQuery } = splitUrl(req.url ?? '/');
    const resolution = matchRoute(method, path);
    if (resolution.kind === 'not_found') {
      throw createAppError('ROUTE_NOT_FOUND');
    }
    if (resolution.kind === 'method_not_allowed') {
      throw createAppError('METHOD_NOT_ALLOWED', undefined, undefined, {
        allow: resolution.allow,
      });
    }
    const route: MatchedRoute = resolution;
    routeTemplate = route.template;
    const operation = route.operation;

    // 2. 身份
    const owner = deps.ownerResolver(req);
    if (owner === null) {
      throw createAppError('UNAUTHENTICATED');
    }

    // 3. 每所有者限流
    const rateDecision = deps.rateLimiter.check(
      owner.ownerId,
      method === 'GET' ? 'read' : 'write',
    );
    if (!rateDecision.allowed) {
      throw createAppError('RATE_LIMITED', undefined, undefined, {
        retryAfterSeconds: rateDecision.retryAfterSeconds,
      });
    }

    // 4. 单资源定位（先于查询串、Content-Type、请求体读取与字段校验）
    let todoId: string | undefined;
    let existingRecord: ReturnType<TodoRepository['findById']> | undefined;
    if (operation === 'get' || operation === 'update' || operation === 'remove') {
      const decoded = decodePathSegment(route.todoIdSegment ?? '');
      if (decoded === null || !isValidTodoId(decoded)) {
        throw createAppError('TODO_NOT_FOUND');
      }
      todoId = decoded;
      existingRecord = deps.repository.findById(owner.ownerId, decoded);
      if (existingRecord === undefined) {
        throw createAppError('TODO_NOT_FOUND');
      }
    }

    // 5. 查询串长度上限
    if (queryByteLength(rawQuery) > MAX_QUERY_BYTES) {
      throw createAppError('URI_TOO_LONG');
    }

    // 6-7. 媒体类型、请求体大小（仅 POST / PATCH）
    let bodyBuffer: Buffer | undefined;
    if (operation === 'create' || operation === 'update') {
      if (!validateBodyHeaders(req.headers)) {
        throw createAppError('UNSUPPORTED_MEDIA_TYPE');
      }
      const bodyResult = await readRequestBody(req, MAX_BODY_BYTES);
      if (bodyResult.kind === 'aborted') {
        req.destroy();
        return;
      }
      if (bodyResult.kind === 'too_large') {
        throw createAppError('PAYLOAD_TOO_LARGE');
      }
      bodyComplete = true;
      bodyBuffer = bodyResult.buffer;
    }

    // 8. 语义校验
    const collector = new FieldErrorCollector();

    let params: Array<[string, string]> = [];
    let queryParseFailed = false;
    if (rawQuery.length > 0) {
      try {
        params = parseQueryParams(rawQuery);
      } catch (error) {
        if (error instanceof QueryParseError) {
          collector.addRequest(
            error.kind === 'too_many_params' ? '查询参数个数超过 50' : '查询参数编码不合法',
          );
          queryParseFailed = true;
        } else {
          throw error;
        }
      }
    }

    if (!queryParseFailed) {
      if (operation === 'list') {
        const validation = validateListQuery(params);
        if (!validation.ok) {
          mergeFieldErrors(collector, validation.fieldErrors);
        }
      } else if (params.length > 0) {
        addUnknownQueryErrors(collector, params);
      }
    }

    let parsedBody: Record<string, unknown> | undefined;
    if (bodyBuffer !== undefined) {
      const text = decodeBuffer(bodyBuffer);
      if (text === undefined) {
        collector.addRequest('请求体必须是合法 UTF-8 编码的 JSON 对象');
      } else {
        try {
          parsedBody = parseJsonObject(text);
        } catch (error) {
          if (error instanceof JsonParseError) {
            collector.addRequest('请求体必须是合法、规范且无重复键的 JSON 对象');
          } else {
            throw error;
          }
        }
      }
    }

    let idempotencyKey: string | undefined;
    if (operation === 'create') {
      const parsedKey = readIdempotencyKey(req);
      if (parsedKey.invalid) {
        collector.addRequest('Idempotency-Key 必须匹配 ^[A-Za-z0-9_-]{8,128}$');
      } else {
        idempotencyKey = parsedKey.key;
      }
    }

    if (parsedBody !== undefined) {
      if (operation === 'create') {
        const validation = validateCreateInput(parsedBody);
        if (!validation.ok) mergeFieldErrors(collector, validation.fieldErrors);
      } else if (operation === 'update') {
        const validation = validateUpdateInput(parsedBody);
        if (!validation.ok) mergeFieldErrors(collector, validation.fieldErrors);
      }
    }

    if (collector.hasErrors()) {
      throw createAppError('INVALID_REQUEST', collector.toFieldErrors());
    }

    // 9. 分发
    switch (operation) {
      case 'create': {
        const todo = await deps.service.create(owner.ownerId, parsedBody, idempotencyKey);
        sendJson(res, 201, todo);
        return;
      }
      case 'list': {
        const list = deps.service.list(owner.ownerId, params);
        if (rawClose) {
          sendRawJsonAndClose(req, res, 200, list);
        } else {
          sendJson(res, 200, list);
        }
        return;
      }
      case 'get': {
        const todo = toTodoView(existingRecord as NonNullable<typeof existingRecord>);
        if (rawClose) {
          sendRawJsonAndClose(req, res, 200, todo);
        } else {
          sendJson(res, 200, todo);
        }
        return;
      }
      case 'update': {
        const todo = deps.service.update(owner.ownerId, todoId as string, parsedBody);
        sendJson(res, 200, todo);
        return;
      }
      case 'remove': {
        deps.service.remove(owner.ownerId, todoId as string);
        if (rawClose) {
          sendRawNoContentAndClose(req, res);
        } else {
          sendNoContent(res);
        }
        return;
      }
    }
  } catch (error) {
    if (!bodyComplete) {
      rawClose = true;
    }
    let appError: AppError;
    if (error instanceof AppError) {
      appError = error;
    } else {
      appError = createAppError('INTERNAL_ERROR');
    }
    if (appError.status >= 500) {
      deps.logger.error({
        requestId,
        route: routeTemplate,
        method,
        status: appError.status,
        errorCode: appError.code,
        durationMs: Date.now() - startedAt,
      });
    }
    if (res.headersSent || res.writableEnded) {
      if (!req.socket.destroyed) req.socket.destroy();
      return;
    }
    respondError(appError);
  }
}

export function createTodoHttpServer(deps: TodoHttpServerDeps): http.Server {
  return http.createServer((req, res) => {
    void handleRequest(deps, req, res).catch(() => {
      try {
        deps.logger.error({
          requestId: 'unhandled',
          route: 'unmatched',
          method: req.method ?? '',
          status: 500,
          errorCode: 'INTERNAL_ERROR',
          durationMs: 0,
        });
      } catch {
        // 忽略日志失败。
      }
      if (!res.headersSent) {
        try {
          sendError(res, createAppError('INTERNAL_ERROR'));
        } catch {
          // 忽略响应失败。
        }
      }
      if (!req.socket.destroyed) req.socket.destroy();
    });
  });
}
