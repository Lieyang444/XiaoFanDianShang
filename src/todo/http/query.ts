export const MAX_QUERY_BYTES = 4096;
export const MAX_QUERY_PARAMS = 50;

export interface SplitUrl {
  path: string;
  rawQuery: string;
}

export type QueryParseErrorKind = 'too_many_params' | 'invalid_encoding';

export class QueryParseError extends Error {
  readonly kind: QueryParseErrorKind;

  constructor(kind: QueryParseErrorKind, message: string) {
    super(message);
    this.name = 'QueryParseError';
    this.kind = kind;
  }
}

export function splitUrl(url: string): SplitUrl {
  const questionIndex = url.indexOf('?');
  if (questionIndex === -1) {
    return { path: url, rawQuery: '' };
  }
  return {
    path: url.slice(0, questionIndex),
    rawQuery: url.slice(questionIndex + 1),
  };
}

export function queryByteLength(rawQuery: string): number {
  return Buffer.byteLength(rawQuery, 'utf8');
}

export function decodePathSegment(segment: string): string | null {
  try {
    return decodeURIComponent(segment);
  } catch {
    return null;
  }
}

export function parseQueryParams(rawQuery: string): Array<[string, string]> {
  if (rawQuery === '') return [];
  const segments = rawQuery.split('&');
  if (segments.length > MAX_QUERY_PARAMS) {
    throw new QueryParseError('too_many_params', '查询参数个数超过上限');
  }
  const params: Array<[string, string]> = [];
  for (const segment of segments) {
    const eqIndex = segment.indexOf('=');
    const rawName = eqIndex === -1 ? segment : segment.slice(0, eqIndex);
    const rawValue = eqIndex === -1 ? '' : segment.slice(eqIndex + 1);
    let name: string;
    let value: string;
    try {
      name = decodeURIComponent(rawName);
      value = decodeURIComponent(rawValue);
    } catch {
      throw new QueryParseError('invalid_encoding', '查询参数编码不合法');
    }
    params.push([name, value]);
  }
  return params;
}
