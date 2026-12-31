import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { AppConfig, ConfigOverrides } from './types.js';

export interface LoadConfigOptions {
  env?: NodeJS.ProcessEnv;
  configPath?: string;
  overrides?: ConfigOverrides;
}

const MODULE_DIR = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_CONFIG_PATH = path.resolve(MODULE_DIR, '..', '..', 'config', 'default.json');
const LOOPBACK_HOSTS = new Set(['127.0.0.1', '::1', 'localhost']);

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function requireInteger(value: unknown, name: string, min: number, max: number): number {
  if (typeof value !== 'number' || !Number.isInteger(value) || value < min || value > max) {
    throw new Error(`Invalid config: ${name} must be an integer between ${min} and ${max}`);
  }
  return value;
}

function requireNonEmptyString(value: unknown, name: string): string {
  if (typeof value !== 'string' || value.length === 0) {
    throw new Error(`Invalid config: ${name} must be a non-empty string`);
  }
  return value;
}

function mergeSection<T extends Record<string, unknown>>(
  base: unknown,
  overrides: unknown,
  name: string,
): T {
  if (isPlainObject(overrides)) {
    return { ...(isPlainObject(base) ? base : {}), ...overrides } as T;
  }
  if (!isPlainObject(base)) {
    throw new Error(`Invalid config: section ${name} must be an object`);
  }
  return { ...base } as T;
}

export function validateConfig(candidate: unknown): AppConfig {
  if (!isPlainObject(candidate)) {
    throw new Error('Invalid config: root must be an object');
  }
  const server = mergeSection<Record<string, unknown>>(candidate.server, undefined, 'server');
  const storage = mergeSection<Record<string, unknown>>(candidate.storage, undefined, 'storage');
  const auth = mergeSection<Record<string, unknown>>(candidate.auth, undefined, 'auth');
  const rateLimit = mergeSection<Record<string, unknown>>(candidate.rateLimit, undefined, 'rateLimit');
  const quota = mergeSection<Record<string, unknown>>(candidate.quota, undefined, 'quota');
  const idempotency = mergeSection<Record<string, unknown>>(
    candidate.idempotency,
    undefined,
    'idempotency',
  );

  const host = requireNonEmptyString(server.host, 'server.host');
  const port = requireInteger(server.port, 'server.port', 1, 65535);
  const databasePath = requireNonEmptyString(storage.databasePath, 'storage.databasePath');
  if (auth.mode !== 'local-loopback') {
    throw new Error('Invalid config: auth.mode only supports "local-loopback"');
  }
  const localOwnerId = requireNonEmptyString(auth.localOwnerId, 'auth.localOwnerId');
  if (!LOOPBACK_HOSTS.has(host.toLowerCase())) {
    throw new Error('Invalid config: local-loopback mode requires a loopback server.host');
  }
  const readPerMinute = requireInteger(rateLimit.readPerMinute, 'rateLimit.readPerMinute', 1, 100000);
  const writePerMinute = requireInteger(
    rateLimit.writePerMinute,
    'rateLimit.writePerMinute',
    1,
    10000,
  );
  const maxRecords = requireInteger(quota.maxRecords, 'quota.maxRecords', 1, 1000000);
  const ttlMs = requireInteger(idempotency.ttlMs, 'idempotency.ttlMs', 1, Number.MAX_SAFE_INTEGER);
  const inProgressWaitMs = requireInteger(
    idempotency.inProgressWaitMs,
    'idempotency.inProgressWaitMs',
    1,
    Number.MAX_SAFE_INTEGER,
  );

  return {
    server: { host, port },
    storage: { databasePath },
    auth: { mode: 'local-loopback', localOwnerId },
    rateLimit: { readPerMinute, writePerMinute },
    quota: { maxRecords },
    idempotency: { ttlMs, inProgressWaitMs },
  };
}

export function loadConfig(options: LoadConfigOptions = {}): AppConfig {
  const env = options.env ?? process.env;
  const configPath = options.configPath ?? DEFAULT_CONFIG_PATH;
  const raw = JSON.parse(readFileSync(configPath, 'utf8')) as unknown;
  if (!isPlainObject(raw)) {
    throw new Error('Invalid config: root must be an object');
  }

  const merged: Record<string, unknown> = { ...raw };
  if (env.HOST !== undefined) {
    merged.server = { ...(isPlainObject(raw.server) ? raw.server : {}), host: env.HOST };
  }
  if (env.PORT !== undefined) {
    const rawPort = env.PORT.trim();
    if (!/^[0-9]+$/.test(rawPort)) {
      throw new Error('Invalid config: PORT must be an integer between 1 and 65535');
    }
    merged.server = {
      ...(isPlainObject(merged.server) ? merged.server : {}),
      port: Number(rawPort),
    };
  }
  if (env.TODO_DATABASE_PATH !== undefined) {
    merged.storage = {
      ...(isPlainObject(raw.storage) ? raw.storage : {}),
      databasePath: env.TODO_DATABASE_PATH,
    };
  }

  const overrides = options.overrides;
  if (overrides) {
    const sections = ['server', 'storage', 'auth', 'rateLimit', 'quota', 'idempotency'] as const;
    for (const section of sections) {
      const override = overrides[section];
      if (override !== undefined) {
        merged[section] = { ...(isPlainObject(merged[section]) ? merged[section] : {}), ...override };
      }
    }
  }

  return validateConfig(merged);
}
