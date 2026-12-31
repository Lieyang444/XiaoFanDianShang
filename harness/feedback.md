# feedback.md — 反馈回路

> 原则：每类改动都有一条固定的「跑什么 → 看什么」路径，反馈越快越靠近改动点越好。Agent 不允许用「看起来没问题」替代任何一条。

## 改动 → 验证映射

| 改动类型 | 立即验证 | 阶段门 | 需要人确认什么 |
|---|---|---|---|
| 文档 / harness / skills | `npm run check` | — | 描述与真实现状一致；技能副本已同步 |
| 目录结构 / 文件落位 / 命名 | `npm run check`，并按 `docs/project-structure.md` 核对路径 | `npm run check` | 是否全部位于本仓库对应目录；命名清晰；没有源码、测试、配置、资源混放或未批准应用文件 |
| OpenSpec 产物（proposal / spec / design / tasks） | `npm run openspec:validate`，或 `npm run check` 一次完成 | `npm run check` | Requirement 是否可验收、Scenario 是否覆盖失败分支、范围是否超出 |
| 应用逻辑（Todo 领域/服务） | 相关单元/集成测试（红→绿）：`npx vitest run tests/unit/todo/...`、`npx vitest run tests/integration/todo/service*.test.ts` | `npm run check` | 真实调用或可观察行为 |
| 接口 / 数据模型 / 数据库迁移 | HTTP 集成测试（`tests/integration/todo/api-*.test.ts`）、JSON Schema 契约测试与 `repository*.test.ts`；建表使用 `CREATE TABLE/INDEX IF NOT EXISTS` 可重复执行 | `npm run check` | 契约字段/状态码/错误码、无副作用快照、回滚方式 |
| 页面 / 交互 | 本 change 不含前端；不适用 | `npm run check` | — |
| 配置 / 环境变量 | `tests/unit/todo/config.test.ts` + `npm run build && npm start` 短时启动验证 | `npm run check` | `config/default.json` 与 `harness/env.md` 同步，无密钥入库 |
| 修 bug | **先复现测试并看到它失败** | `npm run check` | 红→绿两次证据、根因说明 |
| 归档 change | 逐条核对 Scenario 证据 + 官方归档技能 | `npm run check` | 归档后的 `openspec/specs/` 是否准确描述已交付行为 |

## 应用验证入口（change add-todo-module）

- 快速：`npx vitest run <测试文件>`（秒级）；类型 `npm run typecheck`；静态 `npm run lint`。
- 阶段门：`npm run check`（包含 lint / typecheck / 全量 Vitest / build 与测试计数校验）。
- 运行基线：`npm run build && npm start`，默认 `127.0.0.1:3000`，`SIGINT` 优雅关闭；运行时生成 `resources/data/todo.sqlite`（不入库）。
- 场景覆盖：`tests/fixtures/todo/scenario-traceability.md` 映射 S1–S18、E1–E19、B1、P1–P4 到具体测试。

## 反馈速度分层

1. 秒级：单文件/单条测试、`npm run openspec:validate`；
2. 分钟级：`npm run check` 全量；
3. 十分钟级：启动真实服务或端到端路径，仅在里程碑或 change 要求时使用。

## 证据要求

- 汇报时给出实际执行的命令、退出码与关键输出原文（失败断言不要转述成结论）。
- 测试数为 0、全部跳过、或因前置依赖未安装而被静默跳过，都视为红灯，不得报告为通过。
- 只有 `RESULT: PASS` 且无 `[FAIL]` 才是当前脚本的绿灯。
- 同一失败连续两次修正无进展，停止盲改，回到 `skills/systematic-debugging/` 并告知用户。
