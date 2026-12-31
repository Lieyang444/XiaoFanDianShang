import { describe, expect, it } from 'vitest';
import { JsonParseError, parseJsonObject } from '../../../src/todo/json.js';

describe('strict JSON parser', () => {
  it('parses valid objects with nested structures and unicode escapes', () => {
    const parsed = parseJsonObject(
      ' { "title": "a\\u00e9\\uD83D\\uDE00", "n": -12.5e2, "ok": true, "no": false, "nil": null, "arr": [1, {"x": "y"}] } ',
    );
    expect(parsed.title).toBe('aé😀');
    expect(parsed.n).toBe(-1250);
    expect(parsed.ok).toBe(true);
    expect(parsed.no).toBe(false);
    expect(parsed.nil).toBeNull();
    expect(parsed.arr).toEqual([1, { x: 'y' }]);
    expect(Object.keys(parsed)).toEqual(['title', 'n', 'ok', 'no', 'nil', 'arr']);
  });

  it('keeps __proto__ as an own data key without prototype pollution', () => {
    const parsed = parseJsonObject('{"__proto__":{"polluted":true},"title":"x"}');
    expect(Object.getOwnPropertyDescriptor(parsed, '__proto__')?.value).toEqual({ polluted: true });
    expect(({} as Record<string, unknown>).polluted).toBeUndefined();
    expect(Object.getPrototypeOf(parsed)).toBeNull();
  });

  it('rejects duplicate keys at any object nesting level', () => {
    expect(() => parseJsonObject('{"title":"a","title":"b"}')).toThrow(JsonParseError);
    expect(() => parseJsonObject('{"a":{"x":1,"x":2}}')).toThrow(JsonParseError);
    expect(() => parseJsonObject('{"a":[{"y":1,"y":2}]}')).toThrow(JsonParseError);
  });

  it('accepts nesting depth 32 and rejects depth 33', () => {
    const depth32 = `{"a":${'['.repeat(31)}0${']'.repeat(31)}}`;
    expect(() => parseJsonObject(depth32)).not.toThrow();
    const depth33 = `{"a":${'['.repeat(32)}0${']'.repeat(32)}}`;
    expect(() => parseJsonObject(depth33)).toThrow(JsonParseError);
    const objDepth32 = `{"a":${'{"a":'.repeat(31)}1${'}'.repeat(31)}}`;
    expect(() => parseJsonObject(objDepth32)).not.toThrow();
    const objDepth33 = `{"a":${'{"a":'.repeat(32)}1${'}'.repeat(32)}}`;
    expect(() => parseJsonObject(objDepth33)).toThrow(JsonParseError);
  });

  it('rejects trailing garbage, BOM, empty input and non-object top-level values', () => {
    const invalid = [
      '',
      '   ',
      '{"title":"x"} {}',
      '{"title":"x"}x',
      '\ufeff{"title":"x"}',
      '[]',
      '[{"title":"x"}]',
      '"text"',
      'null',
      '123',
      'true',
      '{"title":',
      '{"title":"x",}',
      '{"title":}',
      '{title:"x"}',
      "{'title':'x'}",
      '{"title":"x"',
    ];
    for (const input of invalid) {
      expect(() => parseJsonObject(input), JSON.stringify(input)).toThrow(JsonParseError);
    }
  });

  it('rejects invalid strings, escapes, numbers and control characters', () => {
    const invalid = [
      '{"a":"\\x"}',
      '{"a":"\\u12"}',
      '{"a":"\\u12G4"}',
      '{"a":"line\nbreak"}',
      '{"a":"tab\t"}',
      '{"a":01}',
      '{"a":1.}',
      '{"a":.5}',
      '{"a":+1}',
      '{"a":-}',
      '{"a":NaN}',
      '{"a":Infinity}',
      '{"a":1e}',
      '{"a":tru}',
      '{"a":undefined}',
    ];
    for (const input of invalid) {
      expect(() => parseJsonObject(input), JSON.stringify(input)).toThrow(JsonParseError);
    }
  });
});
