import type { ErrorCode, ErrorResponse } from './types.js';

export const TODO_NOT_FOUND_MESSAGE = '待办不存在';
export const INTERNAL_ERROR_MESSAGE = '服务暂时不可用';

const STATUS_BY_CODE: Record<ErrorCode, number> = {
  INVALID_REQUEST: 400,
  UNAUTHENTICATED: 401,
  TODO_NOT_FOUND: 404,
  ROUTE_NOT_FOUND: 404,
  METHOD_NOT_ALLOWED: 405,
  QUOTA_EXCEEDED: 409,
  IDEMPOTENCY_CONFLICT: 409,
  IDEMPOTENCY_IN_PROGRESS: 409,
  PAYLOAD_TOO_LARGE: 413,
  URI_TOO_LONG: 414,
  UNSUPPORTED_MEDIA_TYPE: 415,
  RATE_LIMITED: 429,
  INTERNAL_ERROR: 500,
};

const MESSAGE_BY_CODE: Record<ErrorCode, string> = {
  INVALID_REQUEST: '请求参数不合法',
  UNAUTHENTICATED: '未认证',
  TODO_NOT_FOUND: TODO_NOT_FOUND_MESSAGE,
  ROUTE_NOT_FOUND: '路由不存在',
  METHOD_NOT_ALLOWED: '不支持该请求方法',
  QUOTA_EXCEEDED: '待办数量已达上限',
  IDEMPOTENCY_CONFLICT: 'Idempotency-Key 已用于不同的请求',
  IDEMPOTENCY_IN_PROGRESS: '相同 Idempotency-Key 的请求正在处理中',
  PAYLOAD_TOO_LARGE: '请求体超过大小上限',
  URI_TOO_LONG: '查询字符串超过长度上限',
  UNSUPPORTED_MEDIA_TYPE: '不支持的媒体类型',
  RATE_LIMITED: '请求过于频繁',
  INTERNAL_ERROR: INTERNAL_ERROR_MESSAGE,
};

export interface AppErrorMeta {
  retryAfterSeconds?: number;
  allow?: string;
}

export class AppError extends Error {
  readonly status: number;
  readonly code: ErrorCode;
  readonly fieldErrors?: Record<string, string>;
  readonly retryAfterSeconds?: number;
  readonly allow?: string;

  constructor(
    status: number,
    code: ErrorCode,
    message: string,
    fieldErrors?: Record<string, string>,
    meta: AppErrorMeta = {},
  ) {
    super(message);
    this.name = 'AppError';
    this.status = status;
    this.code = code;
    if (fieldErrors !== undefined) {
      this.fieldErrors = fieldErrors;
    }
    if (meta.retryAfterSeconds !== undefined) {
      this.retryAfterSeconds = meta.retryAfterSeconds;
    }
    if (meta.allow !== undefined) {
      this.allow = meta.allow;
    }
  }
}

export function createAppError(
  code: ErrorCode,
  fieldErrors?: Record<string, string>,
  message?: string,
  meta?: AppErrorMeta,
): AppError {
  return new AppError(
    STATUS_BY_CODE[code],
    code,
    message ?? MESSAGE_BY_CODE[code],
    fieldErrors,
    meta,
  );
}

export function toErrorResponse(error: AppError): ErrorResponse {
  const body: ErrorResponse['error'] = {
    code: error.code,
    message: error.message,
  };
  if (error.fieldErrors !== undefined) {
    body.fieldErrors = error.fieldErrors;
  }
  return { error: body };
}
