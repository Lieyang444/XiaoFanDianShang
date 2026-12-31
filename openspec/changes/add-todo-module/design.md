# Design

## Context

动机与范围见 `proposal.md`，行为契约见 `specs/todo/spec.md` 与已批准的 `docs/specs/todo-module.md`（v1.1）。当前仓库只有工程工具链与空骨架：`package.json` 仅含 OpenSpec 2.5.0，`src/`、`tests/`、`config/`、`resources/` 只有占位文件，`scripts/check.mjs` 的应用质量门仍为 `APPLICATION_GATES_READY = false`。本 change 是首个实现型 change，需要同时确定应用技术栈、目录细节、验证命令与质量门，并严格实现单用户私有 Todo 模块的完整接口契约。

环境事实（见 `harness/env.md`）：本机 Windows 11、Node.js v26.15.1、npm 11.21.3；CI 为 Ubuntu + Node.js 24。仓库要求 Node.js `>=22.20.0`。已有 GitHub Actions 只执行 `npm ci` 与 `npm run check`，不修改工作流即可复用新质量门。

## Goals / Non-Goals

**Goals:**

- 选定首个应用技术栈与可运行本地服务，全部文件按 `docs/project-structure.md` 落位，不产生仓库外文件。
- 精确实现规格中的判定顺序、流式请求体上限、严格 JSON/查询解析、原子更新/删除/配额/幂等、SQLite 索引与性能门槛。
- 让时间、所有者身份、ID 生成、限流阈值、配额、幂等等待上限和慢创建测试点可注入，以支撑全部 `S1`–`S18`、`E1`–`E19` 与性能场景的可重复测试。
- 把真实 lint / typecheck / test / build 接入 `scripts/check.mjs`，测试数为 0、跳过或失败时必须非零退出。

**Non-Goals:**

- 不实现登录注册、多用户托管认证、Cookie 会话解析、生产级 CSRF 中间件、HTTPS 终止或公网部署配置；本次运行宿主固定为 loopback 本地单用户适配，生产宿主基线写入部署文档作为前置条件。
- 不支持多实例/多进程共享限流或幂等状态，不引入 Redis、外置数据库、消息队列或容器。
- 不实现前端、Todo 之外的业务，不引入 ORM/Web 框架，不改变已批准规格的行为、错误码或性能预算。

## Decisions

### 1. 运行时与语言：Node.js + TypeScript（ESM）

- 使用 TypeScript 严格模式（`strict`、`noUncheckedIndexedAccess`、`exactOptionalPropertyTypes` 视兼容性开启），`module: NodeNext`、`target: ES2023`，根 `package.json` 保持 `"type": "module"` 与 `engines.node >=22.20.0`。
- Node 26（本机）与 Node 24（CI）均提供无标志可用的内置 `node:sqlite` 与 `node:http`。运行时第三方依赖为零，减少安装面与原生编译风险。
- 备选：纯 JavaScript（缺少编译期类型与 build 门禁）；Python/Java（引入新运行时与更重工具链，偏离现有 Node 工程）。均不采用。

### 2. HTTP：直接使用 `node:http`，不用 Web 框架

规格要求严格的判定顺序：路由/方法 → 401 → 429 → 单资源 404 → 414 → 415 → 413 → 400 → 409 → 2xx；并要求跨所有者 404 在读取请求体之前发生、流式 16384 字节上限、`GET`/`DELETE` 忽略请求体、严格重复键/深度 JSON、精确 `Allow`/`Retry-After` 头、错误消息一致。使用框架的默认路由、体解析器与错误处理会引入隐式行为并需要多层钩子对抗；直接基于 `node:http` 实现少量明确的路由与解析逻辑更可控、运行时零依赖。

备选：Fastify（生态成熟，但默认 JSON 解析、生命周期/体解析顺序与 `bodyLimit` 错误格式需要大量定制）、Express（同样存在默认中间件与解析顺序问题）。均不采用。

### 3. 存储：Node 内置 `node:sqlite` 的同步 `DatabaseSync`

- 使用 SQLite 文件数据库，默认路径 `resources/data/todo.sqlite`（运行时生成、由 `.gitignore` 忽略）；测试使用 `:memory:`。启动参数：`journal_mode = WAL`（文件库）、`foreign_keys = ON`、`busy_timeout = 5000`。
- 同步 API 在单 Node 进程内天然串行化每个数据库调用；所有写操作使用 `BEGIN IMMEDIATE` 事务，既满足单进程并发请求的线性化，也为同库多连接预留互斥。
- 备选：`better-sqlite3`（需要原生二进制，Node 26/Windows 与 CI 存在编译兼容风险）；JSON 文件（无事务与索引，无法满足并发/性能）；PostgreSQL/MySQL（需外部服务，超出范围）。均不采用。

**逻辑 Schema（SQLite，内部列名保持 camelCase）：**

```sql
CREATE TABLE todos (
  id TEXT PRIMARY KEY COLLATE BINARY,
  ownerId TEXT NOT NULL,
  title TEXT NOT NULL,
  description TEXT NOT NULL,
  dueDate TEXT NULL CHECK (dueDate IS NULL OR length(dueDate) = 10),
  priority TEXT NOT NULL CHECK (priority IN ('low','medium','high')),
  completed INTEGER NOT NULL DEFAULT 0 CHECK (completed IN (0,1)),
  createdAt INTEGER NOT NULL,
  updatedAt INTEGER NOT NULL,
  completedAt INTEGER NULL,
  CHECK ((completed = 0 AND completedAt IS NULL) OR (completed = 1 AND completedAt IS NOT NULL))
);
CREATE INDEX idx_todos_owner_created ON todos(ownerId, createdAt DESC, id DESC);
CREATE INDEX idx_todos_owner_completed_created ON todos(ownerId, completed, createdAt DESC, id DESC);

CREATE TABLE usedIds (id TEXT PRIMARY KEY COLLATE BINARY);
CREATE TABLE idempotencyKeys (
  ownerId TEXT NOT NULL,
  route TEXT NOT NULL,
  key TEXT NOT NULL,
  fingerprint TEXT NOT NULL,
  statusCode INTEGER NOT NULL,
  responseBody TEXT NOT NULL,
  createdAt INTEGER NOT NULL,
  expiresAt INTEGER NOT NULL,
  PRIMARY KEY (ownerId, route, key)
);
```

- 时间以 UTC epoch 毫秒整数存储，响应时用 `new Date(ms).toISOString()` 输出；`updatedAt` 由服务层按 `Math.max(nowMs, oldUpdatedAt + 1)` 计算，`completedAt` 在 `false→true` 取同一新值。
- `usedIds` 在创建事务内先 `INSERT OR IGNORE` 占位，再写 `todos`；删除 `todos` 不删注册项，保证已删除 ID 永不复用。生成器连续 3 次返回已占用 ID 时抛错映射为 `500 INTERNAL_ERROR`，事务回滚且不覆盖旧行。
- `idempotencyKeys` 保存首次 `201` 响应 JSON 与过期时间（`createdAt + 86400000`）；键查找、配额计数、`usedIds`、记录插入在同一事务内完成。幂等键过期后视为新 key。
- 关键词：`title LIKE ? ESCAPE '\' OR description LIKE ? ESCAPE '\'`，先转义 `\`、`%`、`_`；SQLite 内置 `LIKE` 仅 ASCII 大小写不敏感、非 ASCII 精确匹配，符合规格；所有者/状态过滤与排序走上述索引；先执行 count，若 `(page-1)*pageSize >= total` 直接返回空页。列表固定为 1 次 count + 1 次取页查询（不超过 2 次），无 N+1。

### 4. 应用结构与关键接口

所有源码位于 `src/todo/`，测试镜像到 `tests/`，运行配置在 `config/`，运行时数据在 `resources/data/`（不入库）：

| 路径 | 单一职责 |
|---|---|
| `src/todo/types.ts` | `Todo`、`TodoPriority`、`CreateTodoInput`、`UpdateTodoInput`、`ListQuery`、`TodoListResponse`、`ErrorCode`、`ErrorResponse`、`OwnerContext`、`AppConfig` 等类型 |
| `src/todo/config.ts` | 读取 `config/default.json` 与 `HOST`/`PORT`/`TODO_DATABASE_PATH` 环境变量，校验有限阈值、端口、本地模式必须 loopback |
| `src/todo/clock.ts` | `Clock { now(): number }` 与 `systemClock` |
| `src/todo/id-generator.ts` | `IdGenerator { next(): string }`；默认 `randomBytes(16).toString('base64url')`（22 字符、128 bit 熵） |
| `src/todo/errors.ts` | `AppError`（status/code/message/fieldErrors）及 `toErrorResponse` |
| `src/todo/json.ts` | 严格 RFC 8259 解析器：检测重复键、嵌套深度 >32、尾随内容，顶层必须为对象 |
| `src/todo/validation.ts` | 去首尾 White_Space、Cc/Cf 检查、字段归一化/校验、日期 1000–9999、`fieldErrors` 聚合/安全键/20+`_request` 上限、查询参数语义校验 |
| `src/todo/rate-limiter.ts` | 按所有者的读/写固定 UTC 分钟桶、可注入时钟、`Retry-After` 计算、配置校验 |
| `src/todo/repository.ts` | 建表/索引、CRUD、列表 count/取页、事务封装、配额/ID 注册/幂等记录读写 |
| `src/todo/service.ts` | 业务规则：所有者作用域、无变化判断、状态转换、单调时间、幂等协调（含测试用慢创建门）、配额与 ID 冲突重试 |
| `src/todo/auth.ts` | `OwnerResolver` 接口与 `local-loopback` 适配器（仅 loopback 返回本地所有者，否则返回 `null`） |
| `src/todo/http/query.ts` | 从原始 URL 提取路径/查询串，强制 4096 字节与 50 参数上限，严格百分号解码（`+` 为字面量），不接受框架自动解码 |
| `src/todo/http/body.ts` | `Content-Type`/`Content-Encoding` 严格解析；流式读取并执行 16384 字节上限；提前响应/忽略请求体的有界排空或关闭连接 |
| `src/todo/http/router.ts` | 精确路径模板匹配（无尾随斜杠）、未定义路径 404、未支持方法 405 + `Allow` |
| `src/todo/http/response.ts` | 写 JSON/204、`Cache-Control: no-store`、`Allow`/`Retry-After`、统一错误输出 |
| `src/todo/http/server.ts` | 请求管线：路由 → 认证 → 限流 → 404 → 414 → 415 → 413 → 400 → 409 → 2xx，调用 service |
| `src/todo/app.ts` | 组合根 `buildTodoApp(options?)`：可注入 clock、idGenerator、ownerResolver、rateLimiter、config、慢创建门，返回 `{ server, repository, close }` |
| `src/todo/server.ts` | 启动入口：加载配置、创建 app、监听地址、SIGINT/SIGTERM 关闭数据库 |

核心接口签名：

```ts
interface TodoService {
  create(ownerId: string, input: unknown, idempotencyKey?: string): Promise<Todo>;
  list(ownerId: string, queryParams: Array<[string, string]>): TodoListResponse;
  get(ownerId: string, todoId: string): Todo;
  update(ownerId: string, todoId: string, input: unknown): Todo;
  remove(ownerId: string, todoId: string): void;
}

type OwnerResolver = (req: IncomingMessage) => OwnerContext | null;
interface OwnerContext { ownerId: string; }
interface Logger { info(entry: Record<string, unknown>): void; error(entry: Record<string, unknown>): void; }

interface BuildTodoAppOptions {
  config?: AppConfig;
  clock?: Clock;
  idGenerator?: IdGenerator;
  ownerResolver?: OwnerResolver;
  repository?: TodoRepository; // 测试可注入带故障/记录能力的替身；默认使用 databasePath 创建
  logger?: Logger; // 默认写 stdout/stderr；测试捕获脱敏断言
  databasePath?: string; // 默认使用 config.storage.databasePath；测试传 ':memory:'
  beforeIdempotentCreate?: (key: string) => Promise<void>; // 仅测试注入，用于确定性触发 IDEMPOTENCY_IN_PROGRESS
}
```

- 请求管线严格按 3.9 顺序执行：`router` 先匹配路径/方法；`server` 在读取请求体前完成身份、限流、单资源定位（`service`/repository 查询）；随后检查原始查询串 4096 字节上限；`PATCH`/`POST` 由 `body.ts` 先校验 `Content-Type`/`Content-Encoding`（415）再流式读取（413），再调用 `json.ts` 与 `validation.ts`（400）；`GET`/`DELETE` 忽略请求体；最后 `service` 执行幂等/配额/原子写。
- 任何在完整读取请求体前返回的错误（401/429/404/414/415 等）以及 `GET`/`DELETE` 携带的请求体：响应写入 `Connection: close`，停止继续读取；已到达的有限数据最多丢弃一个传输块后就关闭套接字（`req.destroy()` 放在响应 `finish` 之后，确保客户端收到状态码），不得完整缓冲。
- 流式请求体读取在累计超过 `16384` 字节时立即停止监听数据并返回 `413`；`Content-Length` 仅作参考，不作为判定依据。
- 查询字符串解析在原始 `req.url` 上完成：先取 `?` 之后原始字节计算 UTF-8 字节数（超限 414），再按 `&` 统计参数数（>50 返回 `_request`），最后逐个严格解码（`decodeURIComponent` 失败或非法 UTF-8 返回 `_request`）；`+` 不转换为空格。

### 5. 校验、幂等、限流与异常实现要点

- **字段校验**：`title`/`description` 先在原始输入上检查 `\p{Cc}|\p{Cf}`（`description` 额外白名单 `\n`、`\t`），再去除首尾 Unicode White_Space（实现为显式 White_Space 字符集正则），最后按 `Array.from(s).length` 计码点；不做任何 NFC/NFD 规范化。日期用严格正则 + `Date.UTC` 反向校验处理 1000–9999 与闰年；`dueDate` 存 10 字符定长字符串。
- **fieldErrors**：所有校验错误先收集到 `Map<string,string>`；仅安全键（`^[A-Za-z_][A-Za-z0-9_]{0,63}$` 且非 `__proto__`/`prototype`/`constructor`）可回显；输出时按 ASCII 码点升序排序取前 20 个字段键，必要时附加 `_request`（总键数最多 21）。JSON 响应用普通对象从 `Map` 构造（`Object.fromEntries`），不在原型上赋值。
- **幂等键**：`service.create` 以 `${ownerId}\0${key}` 为键。先校验 key 格式；在内存 `inflight` Map 登记首个请求并执行创建（可选 `await beforeIdempotentCreate?.(key)`），成功后事务写入 `todos`、`usedIds`、`idempotencyKeys`。并发同 key 请求发现 `inflight` 时等待其完成或超时：完成则读取已存记录返回相同 `201` 响应体；若首个请求失败（未绑定 key）则等待者重新尝试；超时返回 `409 IDEMPOTENCY_IN_PROGRESS`。已存在未过期记录时按规范化指纹比较：相同重放，不同 `409 IDEMPOTENCY_CONFLICT`。指纹为规范化 `POST` 请求体（应用默认值）键按字典序的 JSON 字符串。其他方法忽略 `Idempotency-Key`。
- **配额**：创建事务内 `SELECT COUNT(*) FROM todos WHERE ownerId = ?`（走所有者索引）；达到 `quota.maxRecords` 返回 `409 QUOTA_EXCEEDED`；校验先于配额；删除释放计数；幂等重放先于配额查询，不因配额阻塞。并发安全由同步事务 + `BEGIN IMMEDIATE` 保证。
- **更新/删除**：`service.update` 先按 `(ownerId,id)` 查询并校验输入，再进入 `BEGIN IMMEDIATE` 事务重新读取当前行、比较归一化值、计算新 `updatedAt`/`completedAt`、仅更新请求字段；无变化直接提交返回当前记录。`PATCH` 与 `DELETE` 均在事务内以 `(ownerId,id)` 定位，删除先提交则后续更新 404，更新先提交则更新成功后被删除。`updatedAt` 存储 epoch ms，单调 `max(now, old+1)`。
- **错误映射**：`AppError` 携带 status/code/message/fieldErrors；`401`/`404 TODO_NOT_FOUND`/`404 ROUTE_NOT_FOUND`/`405`/`409`/`413`/`414`/`415`/`429`/`500` 均由集中映射生成；`TODO_NOT_FOUND` 固定文案 `"待办不存在"`，`INTERNAL_ERROR` 固定文案 `"服务暂时不可用"`；`500` 原始错误只写脱敏日志（`requestId`、路由模板、方法、状态、错误码、耗时；不含请求体/标题/描述/所有者/Cookie/令牌），响应不含内部细节。
- **认证与安全**：默认 `auth.mode = "local-loopback"`，`auth.localOwnerId = "local-owner"`；`auth.ts` 检查 `req.socket.remoteAddress` 为 `127.0.0.1`、`::1`、`::ffff:127.0.0.1` 才返回上下文，否则 `null` → 401；配置加载时拒绝本地模式绑定非 loopback 主机。测试注入自定义 `ownerResolver` 模拟 `ownerA`/`ownerB`/缺失身份。所有响应带 `Cache-Control: no-store`；`204` 不写响应体；生产多用户认证/Cookie CSRF/CORS/HTTPS 不在本次实现，作为宿主部署前置条件记录到 `harness/env.md` 与 `README.md`。
- **限流**：`RateLimiter` 在内存 `Map` 记录固定 UTC 分钟窗口内的读/写计数；bucket 为 `Math.floor(now / 60000)`；检查时若计数 `>= limit` 返回拒绝且 `Retry-After = Math.max(1, Math.ceil((60000 - (now % 60000)) / 1000))`，否则计数 +1。`POST`/`PATCH`/`DELETE` 用写桶，`GET` 用读桶；配置必须为 `1–10000`（写）/`1–100000`（读）的正整数；不提供无限开关。未认证流量网关 IP 限流不在本进程实现（本地仅 loopback），作为部署基线文档记录。

### 6. 配置与运行

`config/default.json`：

```json
{
  "server": { "host": "127.0.0.1", "port": 3000 },
  "storage": { "databasePath": "resources/data/todo.sqlite" },
  "auth": { "mode": "local-loopback", "localOwnerId": "local-owner" },
  "rateLimit": { "readPerMinute": 120, "writePerMinute": 30 },
  "quota": { "maxRecords": 10000 },
  "idempotency": { "ttlMs": 86400000, "inProgressWaitMs": 2000 }
}
```

- 环境变量覆盖：`HOST`、`PORT`、`TODO_DATABASE_PATH`；`config.ts` 校验端口 `1–65535`、限流/配额/幂等数值范围为正整数/有限正毫秒、`auth.mode` 仅支持 `local-loopback` 且 host 必须为 loopback 地址。任何越界在启动前抛错并非零退出。
- 启动：`npm run build && npm start`；默认监听 `127.0.0.1:3000`；`SIGINT`/`SIGTERM` 关闭 HTTP server 与数据库连接。运行数据库文件 `resources/data/todo.sqlite*` 加入 `.gitignore`，不提交。

### 7. 质量门、测试组织与工具链

- 根 devDependencies 新增：`typescript`、`vitest`、`eslint`、`@eslint/js`、`typescript-eslint`、`ajv`、`@types/node`（与 CI Node 24 对齐）。不添加运行时依赖，不引入未使用的覆盖率工具。
- 根配置文件：`tsconfig.json`（typecheck 覆盖 `src`/`tests`/`vitest.config.ts` 等）、`tsconfig.build.json`（仅 `src`，输出 `dist/`，source map 关闭/按需）、`eslint.config.mjs`（ESLint 9 flat config + typescript-eslint 推荐规则，忽略 `dist/`、`node_modules/`、OpenSpec/技能目录）、`vitest.config.ts`（`environment: 'node'`、`fileParallelism: false` 保证 10k 性能与并发测试稳定、`testTimeout: 30000`）。
- `package.json` scripts：
  - `lint`: `eslint .`
  - `typecheck`: `tsc --noEmit -p tsconfig.json`
  - `test`: `vitest run`
  - `build`: `tsc -p tsconfig.build.json`
  - `start`: `node dist/todo/server.js`
- `scripts/check.mjs` 第 5 节改造：仅当 `APPLICATION_GATES_READY` 为 `true` 时执行 `npm run lint`、`npm run typecheck`、`npm run test`（调用本地 Vitest 并以 JSON reporter 输出到 `node_modules/.cache/todo-vitest-report.json`，解析 `numTotalTests > 0`、`numFailedTests === 0`、`numPendingTests === 0`、`numPassedTests === numTotalTests`）、`npm run build`；任一步失败或计数不满足时 fail。`APPLICATION_GATES_READY` 在首个实现任务中与真实门禁同时切换为 `true`。保持跨平台：通过 `process.execPath` 调用 JS 入口或 `npm.cmd`/`npm` 按平台选择，不依赖 bash。脚本仍保持先运行既有 1–4 节检查。
- 测试文件（按 `docs/project-structure.md`，`tests/unit/todo/` 镜像 `src/todo/`，集成测试在 `tests/integration/todo/`，夹具在 `tests/fixtures/todo/`）：
  - 单元：`validation.test.ts`、`json.test.ts`、`clock.test.ts`（或合并到 id/clock 测试）、`id-generator.test.ts`、`rate-limiter.test.ts`、`config.test.ts`、`auth.test.ts`、`errors.test.ts`。
  - 集成：`api-create.test.ts`（S1、S2、S14、E4、E5、E9 创建部分）、`api-list.test.ts`（S3–S7、S17、S18 列表分支、E11、E17 查询部分）、`api-detail-update-delete.test.ts`（S8–S13、S18 更新分支、E9 更新部分、E10、E18 路径/体位置）、`api-security.test.ts`（E1、E2、E3、E19、B1）、`api-parsing.test.ts`（E6、E7、E8、E13、P4）、`api-idempotency.test.ts`（S16、E14）、`api-concurrency.test.ts`（S15、P3、E16 并发分支）、`api-limits.test.ts`（E15、E16、E17 上限/不安全字段）、`api-storage-errors.test.ts`（E12 故障注入与日志捕获）、`api-contract.test.ts`（JSON Schema 契约与 camelCase/结构断言）、`api-performance.test.ts`（P1、P2，10,000 条基准）。
  - 夹具：`tests/fixtures/todo/app-harness.ts`（在 `127.0.0.1:0` 启动真实 HTTP server、内存 SQLite、可控时钟/ID/ownerResolver/慢创建门、请求辅助函数、`close()`）；`tests/fixtures/todo/schemas/{todo,todo-list,error,create-todo-request,update-todo-request}.schema.json`；`tests/fixtures/todo/scenario-traceability.md`（S1–S18、E1–E19、B1、P1–P4 到测试 ID 的追踪矩阵）。
  - 所有测试名称包含场景编号/分支标识；断言状态码、`error.code`、解析后的 `fieldErrors` 精确键集、`Allow`/`Retry-After`、JSON Schema、以及数据库/列表 `total` 无副作用快照。`api-performance.test.ts` 使用 `:memory:` 数据库与真实 HTTP 请求，预热后 100 次测量 p95；测试环境参数记录在验收报告与技术文档中。

### 8. 文档与工程面更新

- `harness/env.md`：回填应用 Node/TS/SQLite 技术栈、端口 `3000`、环境变量、测试/构建/启动命令、参考环境；登记本地 loopback 认证模式与生产宿主 CSRF/CORS/HTTPS 前置条件。
- `harness/commands.md`：登记 `lint`、`typecheck`、`test`、`build`、`start` 及 `npm run check` 的门禁行为。
- `harness/feedback.md`：补充接口/数据/页面/配置失败时的验证映射（本 change 以接口/数据映射为主）。
- `docs/project-structure.md`：补充 TypeScript 扩展名、`dist/` 忽略、测试 `.test.ts` 命名、`tests/fixtures/todo` 契约 schema 与追踪矩阵位置。
- `README.md`：更新项目现状、启动/检查命令、Todo 模块契约入口。
- `.gitignore`：忽略 `dist/`、`resources/data/*.sqlite*`、`node_modules/.cache/`。

## Risks / Trade-offs

- [Node `node:sqlite` 在部分 Node 版本仍标记实验性] → 项目/CI 已固定 Node 24 与 26 且无需标志；若出现 ExperimentalWarning 不影响功能；后续升级作为独立 change 验证。
- [手写 HTTP 解析与流式体限制存在实现缺陷风险] → 用严格 JSON/查询/Content-Type 单元测试、`E1`–`E19` 集成矩阵与 1MB chunked 流测试覆盖；所有路由/判定顺序由集中管线保证。
- [内存限流与幂等 in-flight Map 仅单进程有效] → 部署边界固定为单进程本地 SQLite；未来多实例需新 change 引入共享存储，不静默改变语义。
- [本地 loopback 认证不含生产登录/CSRF/HTTPS] → 明确为部署前置条件写入文档；模块以 `OwnerResolver` 解耦，生产宿主接入时实现认证适配器并另开 change 验证 4.1.7 条件项。
- [CI 性能预算受共享 Runner 波动影响] → 性能测试串行执行、使用预热与 `:memory:` SQLite、记录参考环境；若仍失败，按 systematic-debugging 分析，不以放宽规格阈值绕过。
- [SQLite `LIKE` 语义依赖默认设置] → 测试显式验证 ASCII 大小写不敏感、非 ASCII 精确、`%`/`_`/`+` 字面匹配；不启用会改变语义的 `case_sensitive_like` 或区域排序规则。
- [幂等处理中 409 在生产单进程同步事务下极少发生] → 通过 `beforeIdempotentCreate` 测试注入口确定性验证 `IDEMPOTENCY_IN_PROGRESS` 与等待超时分支；生产路径不加人工延迟。

## Migration Plan

- 全新应用，无历史数据迁移。实施按 `tasks.md` 从工具链/配置与质量门开始，逐项 TDD 实现并运行 `npm run check`；全部任务完成后运行性能与契约测试，归档前再次运行 `npm run check`。
- 部署/运行：`npm install` → `npm run build` → `npm start`；首次启动自动建表（`CREATE TABLE IF NOT EXISTS`/`CREATE INDEX IF NOT EXISTS`），数据库文件位于 `resources/data/` 且不入库。
- 回滚：本 change 未归档前丢弃工作区改动即可；归档后如回退，删除 `dist/` 与运行时 SQLite 文件，并 revert 对应提交；由于无既有规格与数据，无需数据回滚脚本。运行服务收到 SIGINT/SIGTERM 后关闭 HTTP 与数据库连接。

## Open Questions

无。所有影响实现的技术选型、端口默认值（`127.0.0.1:3000`）、存储、限流/配额默认值、幂等 TTL/等待上限均在本设计明确，待 change 批准后实施；生产多用户认证与公网部署明确列为后续 change/部署前置条件。
