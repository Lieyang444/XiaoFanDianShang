import { describe, expect, it } from 'vitest';
import {
  AppError,
  INTERNAL_ERROR_MESSAGE,
  TODO_NOT_FOUND_MESSAGE,
  createAppError,
  toErrorResponse,
} from '../../../src/todo/errors.js';

describe('todo errors', () => {
  it('constructs AppError with status, code, message and optional fieldErrors', () => {
    const error = new AppError(400, 'INVALID_REQUEST', '请求参数不合法', { title: '必填' });
    expect(error).toBeInstanceOf(Error);
    expect(error.status).toBe(400);
    expect(error.code).toBe('INVALID_REQUEST');
    expect(error.message).toBe('请求参数不合法');
    expect(error.fieldErrors).toEqual({ title: '必填' });
  });

  it('keeps fixed messages for TODO_NOT_FOUND and INTERNAL_ERROR', () => {
    expect(TODO_NOT_FOUND_MESSAGE).toBe('待办不存在');
    expect(INTERNAL_ERROR_MESSAGE).toBe('服务暂时不可用');
    expect(createAppError('TODO_NOT_FOUND').message).toBe(TODO_NOT_FOUND_MESSAGE);
    expect(createAppError('INTERNAL_ERROR').message).toBe(INTERNAL_ERROR_MESSAGE);
  });

  it('maps error codes to required status codes', () => {
    const expected: Array<[Parameters<typeof createAppError>[0], number]> = [
      ['INVALID_REQUEST', 400],
      ['UNAUTHENTICATED', 401],
      ['TODO_NOT_FOUND', 404],
      ['ROUTE_NOT_FOUND', 404],
      ['METHOD_NOT_ALLOWED', 405],
      ['QUOTA_EXCEEDED', 409],
      ['IDEMPOTENCY_CONFLICT', 409],
      ['IDEMPOTENCY_IN_PROGRESS', 409],
      ['PAYLOAD_TOO_LARGE', 413],
      ['URI_TOO_LONG', 414],
      ['UNSUPPORTED_MEDIA_TYPE', 415],
      ['RATE_LIMITED', 429],
      ['INTERNAL_ERROR', 500],
    ];
    for (const [code, status] of expected) {
      const error = createAppError(code);
      expect(error.status).toBe(status);
      expect(error.code).toBe(code);
      expect(error.message.length).toBeGreaterThan(0);
    }
  });

  it('serializes ErrorResponse with optional fieldErrors only when present', () => {
    const withoutFields = toErrorResponse(createAppError('TODO_NOT_FOUND'));
    expect(Object.keys(withoutFields)).toEqual(['error']);
    expect(withoutFields.error.code).toBe('TODO_NOT_FOUND');
    expect('fieldErrors' in withoutFields.error).toBe(false);

    const withFields = toErrorResponse(
      createAppError('INVALID_REQUEST', { title: '标题不能为空', _request: '请求不合法' }),
    );
    expect(withFields.error.fieldErrors).toEqual({ title: '标题不能为空', _request: '请求不合法' });
  });
});
