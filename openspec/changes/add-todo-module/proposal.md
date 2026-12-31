# Proposal

## Why

Todo 模块是 XiaoFanDianShang 的首个可交付能力：为单个用户提供私有待办管理，同时首次落地真实应用技术栈、可运行服务与自动化质量门，验证 Harness + OpenSpec + Superpowers 的完整闭环。当前仓库只有初始化骨架与已批准的规格草稿 `docs/specs/todo-module.md`（v1.1），需要把它转为可实施、可验证的 OpenSpec change。

## What Changes

- 将已批准的 Todo 规格落为 `openspec/changes/add-todo-module` 的规格增量，覆盖 5 个 REST/JSON 入口及以下契约：单用户私有隔离、camelCase、统一错误结构与状态码、请求/查询解析边界、ID 生成、日期/Unicode/时钟规则、`POST` 幂等键、并发原子性、每所有者限流与配额、持久化索引、安全基线和性能门槛。
- 引入首个应用实现：Node.js + TypeScript 本地 API 服务，使用 Node 内置 HTTP 与 SQLite，按 `docs/project-structure.md` 将源码、测试、配置、资源分别放入 `src/`、`tests/`、`config/`、`resources/`；具体技术选型与文件边界见 `design.md`。
- 接入应用质量门：在根 `package.json` 增加 lint / typecheck / test / build / start 命令，改造 `scripts/check.mjs` 实际执行这些步骤并校验测试数大于 0、无跳过/失败，置 `APPLICATION_GATES_READY = true`。
- 回填工程文档与配置：更新 `harness/env.md`、`harness/commands.md`、`harness/feedback.md`、`docs/project-structure.md`、`README.md` 及 `.gitignore` 中运行时数据库文件忽略规则。
- 测试范围覆盖全部 `S1`–`S18`、`E1`–`E19` 场景分支、JSON Schema 契约、并发/幂等压力、性能基准与日志脱敏，并提供场景到测试的追踪矩阵。

## Capabilities

### New Capabilities

- `todo`: 单用户私有 Todo 待办模块的完整可观察行为契约，包括创建、列表、详情、更新、删除、错误与校验、幂等、并发、限流配额、安全与性能约束。

### Modified Capabilities

无。当前 `openspec/specs/` 为空，本 change 首次引入 `todo` 能力。

## Impact

- 新增：`src/todo/**`、`tests/unit/todo/**`、`tests/integration/todo/**`、`tests/fixtures/todo/**`、`config/default.json`、工具链根配置（`tsconfig*.json`、`vitest.config.*`、`eslint.config.*`）。
- 修改：根 `package.json` 与 `package-lock.json`、`scripts/check.mjs`、`harness/env.md`、`harness/commands.md`、`harness/feedback.md`、`docs/project-structure.md`、`README.md`、`.gitignore`。
- 依赖：运行时零第三方依赖（Node 内置 `node:http`、`node:sqlite`）；新增开发依赖 TypeScript、Vitest、ESLint、typescript-eslint、Ajv、`@types/node`。不新增全局依赖、不修改 CI 工作流（现有 `npm ci && npm run check` 直接复用）。
- 运行面：首次提供本地 HTTP 服务；默认仅监听 loopback，使用本地单用户适配；不改变任何生产部署或外部系统。

## Non-Goals

- 不实现前端页面、注册登录、多用户托管认证、共享协作、批量接口、软删除/回收站、全文检索、并发冲突版本（ETag）、附件、提醒、内容审核、容灾备份、可检索审计日志（详见规格 1.2）。
- 不实现 Todo 以外的电商业务，不根据项目名扩展范围。
- 不引入外部数据库/缓存/消息队列/容器/云服务，不改动部署目标与 CI 安全配置。
- 不在本 change 归档前写入规格之外的接口、字段、错误码或性能豁免。
