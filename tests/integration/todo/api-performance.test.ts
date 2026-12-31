import os from 'node:os';
import { performance } from 'node:perf_hooks';
import { DatabaseSync } from 'node:sqlite';
import { describe, expect, it } from 'vitest';
import type { TodoRepository } from '../../../src/todo/repository.js';
import type { StoredTodo, TodoPriority } from '../../../src/todo/types.js';
import {
  createSequentialIdGenerator,
  startTodoHarness,
  type HttpResponse,
  type TodoHarness,
} from '../../fixtures/todo/app-harness.js';

const DATASET_SIZE = 10000;
const BASE_TIME = 1700000000000;
const PREFIX = 'perf-';
const PREFIX_B = 'perfb-';
const PREFIX_A = 'perfa-';
const PREFIX_P2 = 'perf2-';

function seedId(prefix: string, index: number): string {
  return `${prefix}${String(index).padStart(18, '0')}`;
}

function seedRecord(ownerId: string, prefix: string, index: number): StoredTodo {
  const createdAt = BASE_TIME + Math.floor(index / 3) * 1000;
  let title: string;
  let description: string;
  switch (index % 6) {
    case 0:
      title = `alpha task ${index}`;
      description = `plain ascii description ${index}`;
      break;
    case 1:
      title = `中文任务 ${index}`;
      description = `包含中文描述 ${index}`;
      break;
    case 2:
      title = `emoji 😀 ${index}`;
      description = `表情😀内容 ${index}`;
      break;
    case 3:
      title = `100% done ${index}`;
      description = `percent % literal ${index}`;
      break;
    case 4:
      title = `under_score ${index}`;
      description = `snake_case ${index}`;
      break;
    default:
      title = `MiXeD Case ${index}`;
      description = `Keyword Target ${index} 中文 😀 100% under_score`;
      break;
  }
  const completed = index % 4 === 0;
  const updatedAt = completed ? createdAt + 500 : createdAt;
  const priorities: TodoPriority[] = ['low', 'medium', 'high'];
  const priority = priorities[index % 3] ?? 'medium';
  const dueDate = index % 5 === 0 ? `2027-01-0${(index % 9) + 1}` : null;
  return {
    id: seedId(prefix, index),
    ownerId,
    title,
    description,
    dueDate,
    priority,
    completed,
    createdAt,
    updatedAt,
    completedAt: completed ? updatedAt : null,
  };
}

function seedDataset(
  repository: TodoRepository,
  ownerId: string,
  count: number,
  prefix: string,
): void {
  repository.runInTransaction(() => {
    for (let index = 0; index < count; index += 1) {
      repository.insertTodo(seedRecord(ownerId, prefix, index));
    }
  });
}

function getInternalDb(h: TodoHarness): DatabaseSync {
  return (h.repository as unknown as { db: DatabaseSync }).db;
}

function countPreparedQueries(h: TodoHarness): { reset(): void; total(): number } {
  const db = getInternalDb(h);
  const originalPrepare = db.prepare.bind(db);
  let count = 0;
  const mutable = db as unknown as {
    prepare: (sql: string) => ReturnType<DatabaseSync['prepare']>;
  };
  mutable.prepare = (sql: string) => {
    count += 1;
    return originalPrepare(sql);
  };
  return {
    reset(): void {
      count = 0;
    },
    total(): number {
      return count;
    },
  };
}

function envReport(): Record<string, unknown> {
  return {
    node: process.version,
    platform: process.platform,
    arch: process.arch,
    cpu: os.cpus()[0]?.model ?? 'unknown',
    cpuCount: os.cpus().length,
    totalMemoryMb: Math.round(os.totalmem() / (1024 * 1024)),
    database: 'node:sqlite in-memory',
  };
}

function percentile95(durations: number[]): number {
  const sorted = [...durations].sort((a, b) => a - b);
  const index = Math.max(0, Math.ceil(sorted.length * 0.95) - 1);
  return sorted[index] ?? 0;
}

async function measureRequests(
  count: number,
  run: (index: number) => Promise<void>,
): Promise<{ p95Ms: number; maxMs: number; durations: number[] }> {
  const durations: number[] = [];
  for (let index = 0; index < count; index += 1) {
    const start = performance.now();
    await run(index);
    durations.push(performance.now() - start);
  }
  return {
    p95Ms: percentile95(durations),
    maxMs: Math.max(...durations),
    durations,
  };
}

async function expectOk(h: TodoHarness, options: Parameters<TodoHarness['request']>[0]): Promise<HttpResponse> {
  const res = await h.request(options);
  expect(res.status).toBeLessThan(500);
  return res;
}

describe('P1 10,000-row pagination and query constraints', () => {
  it('P1 paginates 10,000 todos with stable order, totalPages 100 and at most 2 queries per list', async () => {
    const h = await startTodoHarness();
    try {
      seedDataset(h.repository, 'ownerA', DATASET_SIZE, PREFIX);
      const prepared = countPreparedQueries(h);
      const expectedIds: string[] = [];
      for (let index = DATASET_SIZE - 1; index >= 0; index -= 1) {
        expectedIds.push(seedId(PREFIX, index));
      }
      const collected: string[] = [];
      let totalPreparedForTraversal = 0;
      let maxPreparedPerRequest = 0;
      for (let page = 1; page <= 100; page += 1) {
        prepared.reset();
        const res = await h.request({
          method: 'GET',
          path: `/api/todos?page=${page}&pageSize=100`,
          owner: 'ownerA',
        });
        const queriesForPage = prepared.total();
        totalPreparedForTraversal += queriesForPage;
        maxPreparedPerRequest = Math.max(maxPreparedPerRequest, queriesForPage);
        expect(res.status, `page ${page}`).toBe(200);
        expect(queriesForPage, `page ${page} queries`).toBeLessThanOrEqual(2);
        expect(queriesForPage, `page ${page} queries`).toBeGreaterThanOrEqual(1);
        const body = res.body as {
          items: Array<{ id: string }>;
          page: number;
          pageSize: number;
          total: number;
          totalPages: number;
        };
        expect(body.page, `page ${page}`).toBe(page);
        expect(body.pageSize, `page ${page}`).toBe(100);
        expect(body.total, `page ${page}`).toBe(DATASET_SIZE);
        expect(body.totalPages, `page ${page}`).toBe(100);
        expect(body.items.length, `page ${page}`).toBe(100);
        collected.push(...body.items.map((item) => item.id));
      }
      expect(collected.length).toBe(DATASET_SIZE);
      expect(new Set(collected).size).toBe(DATASET_SIZE);
      expect(collected).toEqual(expectedIds);
      expect(totalPreparedForTraversal).toBeLessThanOrEqual(200);
      expect(maxPreparedPerRequest).toBeLessThanOrEqual(2);
      console.info(
        '[P1] pagination report',
        JSON.stringify({
          datasetSize: DATASET_SIZE,
          pages: 100,
          totalPreparedQueries: totalPreparedForTraversal,
          maxPreparedQueriesPerListRequest: maxPreparedPerRequest,
        }),
      );
    } finally {
      await h.close();
    }
  }, 120000);

  it('P1 uses the owner index for a one-row owner beside a 10,000-row owner with at most 2 list and 1 detail query', async () => {
    const h = await startTodoHarness();
    try {
      seedDataset(h.repository, 'ownerB', DATASET_SIZE, PREFIX_B);
      seedDataset(h.repository, 'ownerA', 1, PREFIX_A);
      const ownerAId = seedId(PREFIX_A, 0);
      const db = getInternalDb(h);
      const pagePlan = db
        .prepare(
          'EXPLAIN QUERY PLAN SELECT id, ownerId, title, description, dueDate, priority, completed, createdAt, updatedAt, completedAt FROM todos WHERE ownerId = ? ORDER BY createdAt DESC, id DESC LIMIT ? OFFSET ?',
        )
        .all('ownerA', 100, 0) as Array<{ detail: string }>;
      const pagePlanText = pagePlan.map((row) => row.detail).join(' | ');
      expect(pagePlanText).toMatch(/USING (?:COVERING )?INDEX idx_todos_owner_created/);
      expect(pagePlanText).not.toMatch(/\bSCAN todos\b/);
      expect(pagePlanText).not.toContain('ownerB');

      const countPlan = db
        .prepare('EXPLAIN QUERY PLAN SELECT COUNT(*) AS cnt FROM todos WHERE ownerId = ?')
        .all('ownerA') as Array<{ detail: string }>;
      const countPlanText = countPlan.map((row) => row.detail).join(' | ');
      expect(countPlanText).toMatch(/idx_todos_owner_(?:completed_)?created/);
      expect(countPlanText).not.toMatch(/\bSCAN todos\b/);

      const prepared = countPreparedQueries(h);
      prepared.reset();
      const listRes = await h.request({
        method: 'GET',
        path: '/api/todos?page=1&pageSize=20',
        owner: 'ownerA',
      });
      const listQueries = prepared.total();
      expect(listRes.status).toBe(200);
      expect(listQueries).toBeLessThanOrEqual(2);
      expect(listQueries).toBeGreaterThanOrEqual(1);
      const listBody = listRes.body as {
        items: Array<Record<string, unknown>>;
        total: number;
        totalPages: number;
      };
      expect(listBody.total).toBe(1);
      expect(listBody.totalPages).toBe(1);
      expect(listBody.items.length).toBe(1);
      expect(listBody.items[0]?.id).toBe(ownerAId);
      expect(listRes.bodyText).not.toContain(seedId(PREFIX_B, DATASET_SIZE - 1));

      prepared.reset();
      const detailRes = await h.request({
        method: 'GET',
        path: `/api/todos/${ownerAId}`,
        owner: 'ownerA',
      });
      const detailQueries = prepared.total();
      expect(detailRes.status).toBe(200);
      expect(detailQueries).toBeLessThanOrEqual(1);
      expect(detailQueries).toBeGreaterThanOrEqual(1);
      expect((detailRes.body as { id: string }).id).toBe(ownerAId);
      expect(detailRes.bodyText).not.toContain('ownerB');

      const sqliteVersion = (db.prepare('SELECT sqlite_version() AS version').get() as { version: string })
        .version;
      console.info(
        '[P1] owner isolation report',
        JSON.stringify({
          ownerARows: 1,
          ownerBRows: DATASET_SIZE,
          pagePlan: pagePlanText,
          countPlan: countPlanText,
          listPreparedQueries: listQueries,
          detailPreparedQueries: detailQueries,
          sqliteVersion,
        }),
      );
    } finally {
      await h.close();
    }
  }, 120000);
});

describe('P2 reference-environment performance budgets', () => {
  it('P2 meets p95 budgets after warmup at 10,000 rows for lists, keyword lists, detail, patch, delete and create', async () => {
    const h = await startTodoHarness({ idGenerator: createSequentialIdGenerator() });
    try {
      h.clock.set(BASE_TIME + 20_000_000);
      seedDataset(h.repository, 'perfOwner', DATASET_SIZE, PREFIX_P2);
      const owner = 'perfOwner';

      // 预热各类请求，避免首次准备的语句与连接抖动计入分位数。
      for (let index = 0; index < 10; index += 1) {
        await expectOk(h, { method: 'GET', path: '/api/todos?page=1&pageSize=20', owner });
        await expectOk(h, { method: 'GET', path: '/api/todos?keyword=MiXeD', owner });
        await expectOk(h, { method: 'GET', path: `/api/todos/${seedId(PREFIX_P2, index)}`, owner });
        await expectOk(h, {
          method: 'PATCH',
          path: `/api/todos/${seedId(PREFIX_P2, 10 + index)}`,
          owner,
          body: { title: `warm-patch-${index}`, priority: index % 2 === 0 ? 'high' : 'low' },
        });
        await expectOk(h, {
          method: 'DELETE',
          path: `/api/todos/${seedId(PREFIX_P2, 20 + index)}`,
          owner,
        });
        await expectOk(h, {
          method: 'POST',
          path: '/api/todos',
          owner,
          body: { title: `warm-create-${index}`, description: 'warmup' },
        });
      }

      const listMeasure = await measureRequests(100, async () => {
        const res = await expectOk(h, { method: 'GET', path: '/api/todos?page=1&pageSize=20', owner });
        expect(res.status).toBe(200);
        expect((res.body as { items: unknown[] }).items.length).toBe(20);
      });

      const keywordMeasure = await measureRequests(100, async () => {
        const res = await expectOk(h, { method: 'GET', path: '/api/todos?keyword=MiXeD', owner });
        expect(res.status).toBe(200);
        expect((res.body as { total: number }).total).toBeGreaterThan(0);
      });

      const detailMeasure = await measureRequests(100, async (index) => {
        const res = await expectOk(h, {
          method: 'GET',
          path: `/api/todos/${seedId(PREFIX_P2, 300 + index)}`,
          owner,
        });
        expect(res.status).toBe(200);
      });

      const patchMeasure = await measureRequests(100, async (index) => {
        const res = await expectOk(h, {
          method: 'PATCH',
          path: `/api/todos/${seedId(PREFIX_P2, 100 + index)}`,
          owner,
          body: { title: `perf-patch-${index}`, priority: index % 2 === 0 ? 'high' : 'low' },
        });
        expect(res.status).toBe(200);
        expect((res.body as { title: string }).title).toBe(`perf-patch-${index}`);
      });

      const deleteMeasure = await measureRequests(100, async (index) => {
        const res = await expectOk(h, {
          method: 'DELETE',
          path: `/api/todos/${seedId(PREFIX_P2, 200 + index)}`,
          owner,
        });
        expect(res.status).toBe(204);
      });

      const createdIds = new Set<string>();
      const createMeasure = await measureRequests(100, async (index) => {
        const res = await expectOk(h, {
          method: 'POST',
          path: '/api/todos',
          owner,
          body: {
            title: `perf-create-${index}`,
            description: 'created during performance run',
            dueDate: '2027-12-31',
            priority: 'medium',
          },
        });
        expect(res.status).toBe(201);
        createdIds.add(String((res.body as { id: string }).id));
      });
      expect(createdIds.size).toBe(100);

      expect(listMeasure.p95Ms).toBeLessThanOrEqual(300);
      expect(keywordMeasure.p95Ms).toBeLessThanOrEqual(800);
      expect(detailMeasure.p95Ms).toBeLessThanOrEqual(150);
      expect(patchMeasure.p95Ms).toBeLessThanOrEqual(150);
      expect(deleteMeasure.p95Ms).toBeLessThanOrEqual(150);
      expect(createMeasure.p95Ms).toBeLessThanOrEqual(200);

      console.info(
        '[P2] performance report',
        JSON.stringify({
          env: envReport(),
          datasetSize: DATASET_SIZE,
          requestsPerClass: 100,
          p95Ms: {
            list: Number(listMeasure.p95Ms.toFixed(3)),
            keywordList: Number(keywordMeasure.p95Ms.toFixed(3)),
            detail: Number(detailMeasure.p95Ms.toFixed(3)),
            patch: Number(patchMeasure.p95Ms.toFixed(3)),
            delete: Number(deleteMeasure.p95Ms.toFixed(3)),
            create: Number(createMeasure.p95Ms.toFixed(3)),
          },
          budgetMs: {
            list: 300,
            keywordList: 800,
            detail: 150,
            patch: 150,
            delete: 150,
            create: 200,
          },
        }),
      );
    } finally {
      await h.close();
    }
  }, 120000);
});
