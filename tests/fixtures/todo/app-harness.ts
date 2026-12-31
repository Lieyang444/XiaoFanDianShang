import http from 'node:http';
import type { AddressInfo } from 'node:net';
import { buildTodoApp, type TodoApp } from '../../../src/todo/app.js';
import type { OwnerResolver } from '../../../src/todo/auth.js';
import type { Clock } from '../../../src/todo/clock.js';
import { loadConfig } from '../../../src/todo/config.js';
import type { IdGenerator } from '../../../src/todo/id-generator.js';
import type { Logger } from '../../../src/todo/service.js';
import type { AppConfig, ConfigOverrides } from '../../../src/todo/types.js';

export interface FakeClock extends Clock {
  set(ms: number): void;
  advance(ms: number): void;
}

export function createFakeClock(start = 1700000000000): FakeClock {
  let current = start;
  return {
    now: () => current,
    set(ms: number) {
      current = ms;
    },
    advance(ms: number) {
      current += ms;
    },
  };
}

export function createSequentialIdGenerator(prefix = 'id'): IdGenerator {
  let counter = 0;
  return {
    next: () => {
      counter += 1;
      return `${prefix}-${String(counter).padStart(19, '0')}`;
    },
  };
}

export interface HttpResponse {
  status: number;
  headers: http.IncomingHttpHeaders;
  bodyText: string;
  rawBody: Buffer;
  body: unknown;
}

export interface RequestOptions {
  method?: string;
  path: string;
  owner?: string | null;
  headers?: Record<string, string>;
  body?: string | Buffer | Record<string, unknown> | null;
  rawBody?: Buffer | string;
  chunked?: boolean;
}

export interface StreamingRequestOptions {
  method: string;
  path: string;
  owner?: string | null;
  headers?: Record<string, string>;
  totalBytes: number;
  chunkSize?: number;
  delayMs?: number;
}

export interface HarnessOptions {
  overrides?: ConfigOverrides;
  config?: AppConfig;
  clock?: FakeClock;
  idGenerator?: IdGenerator;
  ownerResolver?: OwnerResolver;
  useDefaultAuth?: boolean;
  localOwnerId?: string;
  repository?: TodoApp['repository'];
  logger?: Logger;
  beforeIdempotentCreate?: (key: string) => Promise<void>;
  databasePath?: string;
}

export interface TodoHarness {
  app: TodoApp;
  port: number;
  clock: FakeClock;
  config: AppConfig;
  repository: TodoApp['repository'];
  logs: Array<{ level: 'info' | 'error'; entry: Record<string, unknown> }>;
  request(options: RequestOptions): Promise<HttpResponse>;
  requestStreaming(options: StreamingRequestOptions): Promise<HttpResponse>;
  close(): Promise<void>;
}

const TEST_OWNER_HEADER = 'x-test-owner';

export const defaultTestOwnerResolver: OwnerResolver = (req) => {
  const raw = req.headers[TEST_OWNER_HEADER];
  if (typeof raw !== 'string' || raw.length === 0 || raw === 'invalid') {
    return null;
  }
  return { ownerId: raw };
};

function headerExists(headers: Record<string, string>, name: string): boolean {
  const lower = name.toLowerCase();
  return Object.keys(headers).some((key) => key.toLowerCase() === lower);
}

function parseResponse(
  status: number,
  headers: http.IncomingHttpHeaders,
  chunks: Buffer[],
): HttpResponse {
  const rawBody = Buffer.concat(chunks);
  const bodyText = rawBody.toString('utf8');
  let body: unknown;
  const contentType = headers['content-type'];
  if (typeof contentType === 'string' && contentType.includes('application/json') && bodyText.length > 0) {
    try {
      body = JSON.parse(bodyText);
    } catch {
      body = undefined;
    }
  }
  return { status, headers, bodyText, rawBody, body };
}

export async function startTodoHarness(options: HarnessOptions = {}): Promise<TodoHarness> {
  const clock = options.clock ?? createFakeClock();
  const config =
    options.config ??
    loadConfig({
      env: {} as NodeJS.ProcessEnv,
      overrides: {
        rateLimit: { readPerMinute: 100000, writePerMinute: 10000 },
        ...options.overrides,
      },
    });
  const capturedLogs: Array<{ level: 'info' | 'error'; entry: Record<string, unknown> }> = [];
  const logger: Logger =
    options.logger ??
    {
      info(entry: Record<string, unknown>) {
        capturedLogs.push({ level: 'info', entry });
      },
      error(entry: Record<string, unknown>) {
        capturedLogs.push({ level: 'error', entry });
      },
    };

  const ownerResolver =
    options.ownerResolver ?? (options.useDefaultAuth ? undefined : defaultTestOwnerResolver);
  if (options.localOwnerId !== undefined) {
    config.auth.localOwnerId = options.localOwnerId;
  }

  const app = buildTodoApp({
    config,
    clock,
    ...(options.idGenerator !== undefined ? { idGenerator: options.idGenerator } : {}),
    ...(ownerResolver !== undefined ? { ownerResolver } : {}),
    ...(options.repository !== undefined ? { repository: options.repository } : {}),
    ...(options.databasePath !== undefined
      ? { databasePath: options.databasePath }
      : { databasePath: ':memory:' }),
    logger,
    ...(options.beforeIdempotentCreate !== undefined
      ? { beforeIdempotentCreate: options.beforeIdempotentCreate }
      : {}),
  });

  await new Promise<void>((resolve, reject) => {
    app.server.once('error', reject);
    app.server.listen(0, '127.0.0.1', () => resolve());
  });
  const port = (app.server.address() as AddressInfo).port;

  function baseHeaders(options: RequestOptions | StreamingRequestOptions): Record<string, string> {
    const headers: Record<string, string> = { ...(options.headers ?? {}) };
    const owner = options.owner === undefined ? 'ownerA' : options.owner;
    if (owner !== null && !headerExists(headers, TEST_OWNER_HEADER)) {
      headers[TEST_OWNER_HEADER] = owner;
    }
    return headers;
  }

  function request(requestOptions: RequestOptions): Promise<HttpResponse> {
    return new Promise((resolve, reject) => {
      const headers = baseHeaders(requestOptions);
      const method = requestOptions.method ?? 'GET';
      const raw = requestOptions.rawBody ?? requestOptions.body;
      let payload: Buffer | undefined;
      if (raw !== undefined && raw !== null) {
        if (typeof raw === 'string') {
          payload = Buffer.from(raw, 'utf8');
        } else if (Buffer.isBuffer(raw)) {
          payload = raw;
        } else {
          payload = Buffer.from(JSON.stringify(raw), 'utf8');
          if (!headerExists(headers, 'content-type')) {
            headers['Content-Type'] = 'application/json';
          }
        }
      }
      if (requestOptions.chunked) {
        headers['Transfer-Encoding'] = 'chunked';
      } else if (
        payload !== undefined ||
        method === 'POST' ||
        method === 'PATCH' ||
        method === 'PUT'
      ) {
        if (!headerExists(headers, 'content-length') && !headerExists(headers, 'transfer-encoding')) {
          headers['Content-Length'] = String(payload === undefined ? 0 : payload.length);
        }
      }
      const req = http.request(
        {
          host: '127.0.0.1',
          port,
          method,
          path: requestOptions.path,
          headers,
          agent: false,
        },
        (res) => {
          const chunks: Buffer[] = [];
          let settled = false;
          const finish = () => {
            if (settled) return;
            settled = true;
            resolve(parseResponse(res.statusCode ?? 0, res.headers, chunks));
          };
          res.on('data', (chunk: Buffer) => chunks.push(chunk));
          res.on('end', finish);
          res.on('close', finish);
        },
      );
      req.on('error', (error: NodeJS.ErrnoException) => {
        if (error.code === 'ECONNRESET' || error.code === 'EPIPE') return;
        reject(error);
      });
      if (requestOptions.chunked && payload !== undefined) {
        const step = 16384;
        for (let offset = 0; offset < payload.length; offset += step) {
          req.write(payload.subarray(offset, Math.min(offset + step, payload.length)));
        }
        req.end();
      } else if (payload !== undefined) {
        req.end(payload);
      } else {
        req.end();
      }
    });
  }

  function requestStreaming(streamOptions: StreamingRequestOptions): Promise<HttpResponse> {
    return new Promise((resolve, reject) => {
      const headers = baseHeaders(streamOptions);
      if (!headerExists(headers, 'transfer-encoding') && !headerExists(headers, 'content-length')) {
        headers['Transfer-Encoding'] = 'chunked';
      }
      let settled = false;
      let responseReceived = false;
      const timer: { handle?: ReturnType<typeof setInterval> } = {};
      const settleResolve = (value: HttpResponse) => {
        if (settled) return;
        settled = true;
        if (timer.handle !== undefined) clearInterval(timer.handle);
        resolve(value);
      };
      const settleReject = (error: Error) => {
        if (settled) return;
        settled = true;
        if (timer.handle !== undefined) clearInterval(timer.handle);
        reject(error);
      };
      const req = http.request(
        {
          host: '127.0.0.1',
          port,
          method: streamOptions.method,
          path: streamOptions.path,
          headers,
          agent: false,
        },
        (res) => {
          responseReceived = true;
          const chunks: Buffer[] = [];
          let done = false;
          const finish = () => {
            if (done) return;
            done = true;
            if (!req.destroyed) req.destroy();
            settleResolve(parseResponse(res.statusCode ?? 0, res.headers, chunks));
          };
          res.on('data', (chunk: Buffer) => chunks.push(chunk));
          res.on('end', finish);
          res.on('close', finish);
        },
      );
      req.on('error', () => {
        // 服务端提前响应后会关闭连接，客户端写入可能中断。
      });
      req.setTimeout(15000, () => {
        req.destroy();
        settleReject(new Error('streaming request timeout'));
      });
      const chunk = Buffer.alloc(streamOptions.chunkSize ?? 16384, 0x20);
      const delayMs = streamOptions.delayMs ?? 1;
      let sent = 0;
      timer.handle = setInterval(() => {
        if (settled) return;
        if (sent >= streamOptions.totalBytes) {
          if (timer.handle !== undefined) clearInterval(timer.handle);
          if (!req.destroyed) req.end();
          return;
        }
        sent += chunk.length;
        if (!req.destroyed) {
          try {
            req.write(chunk);
          } catch {
            // 连接已关闭。
          }
        }
      }, delayMs);
      req.on('close', () => {
        if (timer.handle !== undefined) clearInterval(timer.handle);
        if (responseReceived) return;
        setTimeout(() => {
          settleReject(new Error('streaming connection closed before response'));
        }, 50);
      });
    });
  }

  return {
    app,
    port,
    clock,
    config,
    repository: app.repository,
    logs: capturedLogs,
    request,
    requestStreaming,
    close: () => app.close(),
  };
}
