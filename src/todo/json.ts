export class JsonParseError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'JsonParseError';
  }
}

const MAX_DEPTH = 32;
const NUMBER_PATTERN = /^-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?/;
const HEX_PATTERN = /^[0-9a-fA-F]{4}$/;

type JsonValue = unknown;

class Parser {
  private pos = 0;

  constructor(private readonly text: string) {}

  parseDocument(): Record<string, unknown> {
    this.skipWhitespace();
    if (this.pos >= this.text.length) {
      throw new JsonParseError('JSON 内容为空');
    }
    if (this.peek() !== '{') {
      throw new JsonParseError('JSON 顶层必须为对象');
    }
    const value = this.parseObject(1);
    this.skipWhitespace();
    if (this.pos !== this.text.length) {
      throw new JsonParseError('JSON 末尾存在多余内容');
    }
    return value;
  }

  private peek(): string | undefined {
    return this.text[this.pos];
  }

  private skipWhitespace(): void {
    while (this.pos < this.text.length) {
      const ch = this.text[this.pos];
      if (ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r') {
        this.pos += 1;
      } else {
        break;
      }
    }
  }

  private parseValue(parentDepth: number): JsonValue {
    this.skipWhitespace();
    const ch = this.peek();
    if (ch === undefined) {
      throw new JsonParseError('JSON 值不完整');
    }
    if (ch === '{') return this.parseObject(parentDepth + 1);
    if (ch === '[') return this.parseArray(parentDepth + 1);
    if (ch === '"') return this.parseString();
    if (ch === 't') return this.parseLiteral('true', true);
    if (ch === 'f') return this.parseLiteral('false', false);
    if (ch === 'n') return this.parseLiteral('null', null);
    if (ch === '-' || (ch >= '0' && ch <= '9')) return this.parseNumber();
    throw new JsonParseError(`JSON 存在非法字符: ${JSON.stringify(ch)}`);
  }

  private parseObject(depth: number): Record<string, unknown> {
    if (depth > MAX_DEPTH) {
      throw new JsonParseError('JSON 嵌套深度超过上限');
    }
    this.pos += 1;
    const result: Record<string, unknown> = Object.create(null) as Record<string, unknown>;
    const keys = new Set<string>();
    this.skipWhitespace();
    if (this.peek() === '}') {
      this.pos += 1;
      return result;
    }
    for (;;) {
      this.skipWhitespace();
      if (this.peek() !== '"') {
        throw new JsonParseError('JSON 对象的键必须为字符串');
      }
      const key = this.parseString();
      if (keys.has(key)) {
        throw new JsonParseError('JSON 对象存在重复键');
      }
      keys.add(key);
      this.skipWhitespace();
      if (this.peek() !== ':') {
        throw new JsonParseError('JSON 对象缺少冒号');
      }
      this.pos += 1;
      const value = this.parseValue(depth);
      Object.defineProperty(result, key, {
        value,
        enumerable: true,
        writable: true,
        configurable: true,
      });
      this.skipWhitespace();
      const next = this.peek();
      if (next === ',') {
        this.pos += 1;
        continue;
      }
      if (next === '}') {
        this.pos += 1;
        return result;
      }
      throw new JsonParseError('JSON 对象格式不合法');
    }
  }

  private parseArray(depth: number): unknown[] {
    if (depth > MAX_DEPTH) {
      throw new JsonParseError('JSON 嵌套深度超过上限');
    }
    this.pos += 1;
    const result: unknown[] = [];
    this.skipWhitespace();
    if (this.peek() === ']') {
      this.pos += 1;
      return result;
    }
    for (;;) {
      result.push(this.parseValue(depth));
      this.skipWhitespace();
      const next = this.peek();
      if (next === ',') {
        this.pos += 1;
        continue;
      }
      if (next === ']') {
        this.pos += 1;
        return result;
      }
      throw new JsonParseError('JSON 数组格式不合法');
    }
  }

  private parseString(): string {
    if (this.peek() !== '"') {
      throw new JsonParseError('JSON 字符串格式不合法');
    }
    this.pos += 1;
    let out = '';
    for (;;) {
      if (this.pos >= this.text.length) {
        throw new JsonParseError('JSON 字符串未结束');
      }
      const ch = this.text[this.pos];
      if (ch === undefined) {
        throw new JsonParseError('JSON 字符串未结束');
      }
      if (ch === '"') {
        this.pos += 1;
        return out;
      }
      if (ch === '\\') {
        this.pos += 1;
        const escape = this.text[this.pos];
        if (escape === undefined) {
          throw new JsonParseError('JSON 转义不完整');
        }
        this.pos += 1;
        switch (escape) {
          case '"':
            out += '"';
            break;
          case '\\':
            out += '\\';
            break;
          case '/':
            out += '/';
            break;
          case 'b':
            out += '\b';
            break;
          case 'f':
            out += '\f';
            break;
          case 'n':
            out += '\n';
            break;
          case 'r':
            out += '\r';
            break;
          case 't':
            out += '\t';
            break;
          case 'u': {
            const hex = this.text.slice(this.pos, this.pos + 4);
            if (!HEX_PATTERN.test(hex)) {
              throw new JsonParseError('JSON Unicode 转义不合法');
            }
            out += String.fromCharCode(Number.parseInt(hex, 16));
            this.pos += 4;
            break;
          }
          default:
            throw new JsonParseError('JSON 转义字符不合法');
        }
        continue;
      }
      const code = ch.charCodeAt(0);
      if (code < 0x20) {
        throw new JsonParseError('JSON 字符串包含未转义的控制字符');
      }
      out += ch;
      this.pos += 1;
    }
  }

  private parseNumber(): number {
    const match = NUMBER_PATTERN.exec(this.text.slice(this.pos));
    if (!match) {
      throw new JsonParseError('JSON 数字格式不合法');
    }
    this.pos += match[0].length;
    return Number(match[0]);
  }

  private parseLiteral<T>(literal: string, value: T): T {
    if (this.text.slice(this.pos, this.pos + literal.length) !== literal) {
      throw new JsonParseError('JSON 常量不合法');
    }
    this.pos += literal.length;
    return value;
  }
}

export function parseJsonObject(text: string): Record<string, unknown> {
  return new Parser(text).parseDocument();
}
