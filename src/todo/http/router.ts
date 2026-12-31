export type TodoOperation = 'create' | 'list' | 'get' | 'update' | 'remove';

export type RouteTemplate = '/api/todos' | '/api/todos/{todoId}';

export interface MatchedRoute {
  kind: 'matched';
  operation: TodoOperation;
  template: RouteTemplate;
  todoIdSegment?: string;
}

export type RouteResolution =
  | MatchedRoute
  | { kind: 'not_found' }
  | { kind: 'method_not_allowed'; allow: string; template: RouteTemplate };

const COLLECTION_PATH = '/api/todos';
const DETAIL_PREFIX = '/api/todos/';
const COLLECTION_ALLOW = 'GET, POST';
const DETAIL_ALLOW = 'GET, PATCH, DELETE';

export function matchRoute(method: string, path: string): RouteResolution {
  if (path === COLLECTION_PATH) {
    if (method === 'GET') {
      return { kind: 'matched', operation: 'list', template: '/api/todos' };
    }
    if (method === 'POST') {
      return { kind: 'matched', operation: 'create', template: '/api/todos' };
    }
    return { kind: 'method_not_allowed', allow: COLLECTION_ALLOW, template: '/api/todos' };
  }

  if (path.startsWith(DETAIL_PREFIX)) {
    const segment = path.slice(DETAIL_PREFIX.length);
    if (segment.length === 0 || segment.includes('/')) {
      return { kind: 'not_found' };
    }
    if (method === 'GET') {
      return {
        kind: 'matched',
        operation: 'get',
        template: '/api/todos/{todoId}',
        todoIdSegment: segment,
      };
    }
    if (method === 'PATCH') {
      return {
        kind: 'matched',
        operation: 'update',
        template: '/api/todos/{todoId}',
        todoIdSegment: segment,
      };
    }
    if (method === 'DELETE') {
      return {
        kind: 'matched',
        operation: 'remove',
        template: '/api/todos/{todoId}',
        todoIdSegment: segment,
      };
    }
    return {
      kind: 'method_not_allowed',
      allow: DETAIL_ALLOW,
      template: '/api/todos/{todoId}',
    };
  }

  return { kind: 'not_found' };
}
