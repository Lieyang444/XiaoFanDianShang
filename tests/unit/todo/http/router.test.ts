import { describe, expect, it } from 'vitest';
import { matchRoute } from '../../../../src/todo/http/router.js';

describe('http router', () => {
  it('matches the five defined method/path pairs', () => {
    expect(matchRoute('GET', '/api/todos')).toMatchObject({
      kind: 'matched',
      operation: 'list',
      template: '/api/todos',
    });
    expect(matchRoute('POST', '/api/todos')).toMatchObject({
      kind: 'matched',
      operation: 'create',
      template: '/api/todos',
    });
    expect(matchRoute('GET', '/api/todos/abc123')).toMatchObject({
      kind: 'matched',
      operation: 'get',
      template: '/api/todos/{todoId}',
      todoIdSegment: 'abc123',
    });
    expect(matchRoute('PATCH', '/api/todos/abc123')).toMatchObject({
      kind: 'matched',
      operation: 'update',
      todoIdSegment: 'abc123',
    });
    expect(matchRoute('DELETE', '/api/todos/abc123')).toMatchObject({
      kind: 'matched',
      operation: 'remove',
      todoIdSegment: 'abc123',
    });
  });

  it('returns not_found for unknown paths, case changes and trailing slashes', () => {
    for (const [method, path] of [
      ['GET', '/api/not-a-route'],
      ['GET', '/api/todos/abc/extra'],
      ['GET', '/api/todos/'],
      ['GET', '/API/todos'],
      ['GET', '/api/todos//abc'],
      ['GET', '/'],
      ['GET', '/api/todosabc'],
    ] as Array<[string, string]>) {
      expect(matchRoute(method, path)).toEqual({ kind: 'not_found' });
    }
  });

  it('returns 405 with exact Allow header for unsupported methods on defined paths', () => {
    for (const method of ['PUT', 'DELETE', 'PATCH', 'HEAD', 'OPTIONS']) {
      expect(matchRoute(method, '/api/todos')).toEqual({
        kind: 'method_not_allowed',
        allow: 'GET, POST',
        template: '/api/todos',
      });
    }
    for (const method of ['POST', 'PUT', 'HEAD', 'OPTIONS', 'DELETE ']) {
      expect(matchRoute(method, '/api/todos/abc')).toEqual({
        kind: 'method_not_allowed',
        allow: 'GET, PATCH, DELETE',
        template: '/api/todos/{todoId}',
      });
    }
  });
});
