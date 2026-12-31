import { describe, expect, it } from 'vitest';
import {
  QueryParseError,
  decodePathSegment,
  parseQueryParams,
  queryByteLength,
  splitUrl,
} from '../../../../src/todo/http/query.js';

describe('http query: splitUrl', () => {
  it('splits path and raw query without decoding', () => {
    expect(splitUrl('/api/todos')).toEqual({ path: '/api/todos', rawQuery: '' });
    expect(splitUrl('/api/todos?')).toEqual({ path: '/api/todos', rawQuery: '' });
    expect(splitUrl('/api/todos?page=1&keyword=%E7%89%9B%E5%A5%B6')).toEqual({
      path: '/api/todos',
      rawQuery: 'page=1&keyword=%E7%89%9B%E5%A5%B6',
    });
    expect(splitUrl('/api/todos?keyword=a?b')).toEqual({ path: '/api/todos', rawQuery: 'keyword=a?b' });
  });
});

describe('http query: byte length', () => {
  it('computes UTF-8 byte length of raw query', () => {
    expect(queryByteLength('keyword=' + 'k'.repeat(50))).toBe(58);
    expect(queryByteLength('keyword=' + '%E7%89%9B')).toBe(17);
    expect(queryByteLength('keyword=牛奶')).toBe(Buffer.byteLength('keyword=牛奶', 'utf8'));
    expect(queryByteLength('')).toBe(0);
  });
});

describe('http query: parseQueryParams', () => {
  it('parses pairs and keeps plus as a literal character', () => {
    expect(parseQueryParams('a=1&b=two&c=')).toEqual([
      ['a', '1'],
      ['b', 'two'],
      ['c', ''],
    ]);
    expect(parseQueryParams('page=%2B1&keyword=a+b')).toEqual([
      ['page', '+1'],
      ['keyword', 'a+b'],
    ]);
    expect(parseQueryParams('flag')).toEqual([['flag', '']]);
    expect(parseQueryParams('')).toEqual([]);
  });

  it('decodes percent-encoded UTF-8 once', () => {
    expect(parseQueryParams('keyword=%E7%89%9B%E5%A5%B6&keyword=%25')).toEqual([
      ['keyword', '牛奶'],
      ['keyword', '%'],
    ]);
  });

  it('accepts 50 params and rejects 51 params', () => {
    const fifty = Array.from({ length: 50 }, (_, i) => `p${i}=1`).join('&');
    expect(parseQueryParams(fifty)).toHaveLength(50);
    const fiftyOne = Array.from({ length: 51 }, (_, i) => `p${i}=1`).join('&');
    try {
      parseQueryParams(fiftyOne);
      throw new Error('expected QueryParseError');
    } catch (error) {
      expect(error).toBeInstanceOf(QueryParseError);
      expect((error as QueryParseError).kind).toBe('too_many_params');
    }
  });

  it('rejects invalid percent encodings and invalid UTF-8', () => {
    for (const raw of ['keyword=%ZZ', 'keyword=%FF', 'keyword=%', 'keyword=%E7%89', '%=%']) {
      try {
        parseQueryParams(raw);
        throw new Error('expected QueryParseError');
      } catch (error) {
        expect(error).toBeInstanceOf(QueryParseError);
        expect((error as QueryParseError).kind).toBe('invalid_encoding');
      }
    }
  });
});

describe('http query: decodePathSegment', () => {
  it('decodes valid percent-encoding once', () => {
    expect(decodePathSegment('abc')).toBe('abc');
    expect(decodePathSegment('a%2Db')).toBe('a-b');
    expect(decodePathSegment('%E7%89%9B')).toBe('牛');
  });

  it('returns null on invalid encoding or invalid UTF-8', () => {
    expect(decodePathSegment('%ZZ')).toBeNull();
    expect(decodePathSegment('%FF')).toBeNull();
    expect(decodePathSegment('%')).toBeNull();
  });
});
