import { describe, expect, it } from 'vitest';
import { loadConfig } from '../../../src/todo/config.js';

const noEnv = {} as NodeJS.ProcessEnv;

describe('todo config', () => {
  it('loads defaults from config/default.json', () => {
    const config = loadConfig({ env: noEnv });
    expect(config).toEqual({
      server: { host: '127.0.0.1', port: 3000 },
      storage: { databasePath: 'resources/data/todo.sqlite' },
      auth: { mode: 'local-loopback', localOwnerId: 'local-owner' },
      rateLimit: { readPerMinute: 120, writePerMinute: 30 },
      quota: { maxRecords: 10000 },
      idempotency: { ttlMs: 86400000, inProgressWaitMs: 2000 },
    });
  });

  it('applies HOST, PORT and TODO_DATABASE_PATH overrides', () => {
    const config = loadConfig({
      env: {
        HOST: '::1',
        PORT: '4321',
        TODO_DATABASE_PATH: 'resources/data/other.sqlite',
      } as NodeJS.ProcessEnv,
    });
    expect(config.server).toEqual({ host: '::1', port: 4321 });
    expect(config.storage.databasePath).toBe('resources/data/other.sqlite');
  });

  it('rejects invalid port values', () => {
    for (const port of ['0', '65536', 'abc', '3000.5', '-1', '']) {
      expect(() => loadConfig({ env: { PORT: port } as NodeJS.ProcessEnv })).toThrow(/port/i);
    }
  });

  it('rejects invalid rate limit, quota and idempotency ranges', () => {
    expect(() =>
      loadConfig({ env: noEnv, overrides: { rateLimit: { readPerMinute: 0 } } }),
    ).toThrow();
    expect(() =>
      loadConfig({ env: noEnv, overrides: { rateLimit: { writePerMinute: 10001 } } }),
    ).toThrow();
    expect(() =>
      loadConfig({ env: noEnv, overrides: { rateLimit: { readPerMinute: 1.5 } } }),
    ).toThrow();
    expect(() => loadConfig({ env: noEnv, overrides: { quota: { maxRecords: 0 } } })).toThrow();
    expect(() => loadConfig({ env: noEnv, overrides: { quota: { maxRecords: 1.2 } } })).toThrow();
    expect(() =>
      loadConfig({ env: noEnv, overrides: { idempotency: { ttlMs: 0 } } }),
    ).toThrow();
    expect(() =>
      loadConfig({ env: noEnv, overrides: { idempotency: { inProgressWaitMs: -5 } } }),
    ).toThrow();
  });

  it('rejects non-loopback host in local-loopback mode', () => {
    for (const host of ['0.0.0.0', '::', '192.168.1.10', 'example.com']) {
      expect(() => loadConfig({ env: { HOST: host } as NodeJS.ProcessEnv })).toThrow(/loopback/i);
    }
    expect(() => loadConfig({ env: { HOST: '' } as NodeJS.ProcessEnv })).toThrow();
  });

  it('accepts loopback hosts in local-loopback mode', () => {
    for (const host of ['127.0.0.1', '::1', 'localhost']) {
      expect(loadConfig({ env: { HOST: host } as NodeJS.ProcessEnv }).server.host).toBe(host);
    }
  });
});
