# env.md — 环境契约

> 唯一事实源：工具版本、路径、端口、环境变量。agent 不得凭记忆假设环境；发现实际与本文不符，先核实并修正本文，再继续。

## 初始化探测（2026-12-31）

| 项 | 值 | 验证命令 |
|---|---|---|
| 操作系统 | Windows 11 Pro；默认 shell 为 PowerShell，Git Bash 可用 | `[System.Environment]::OSVersion.VersionString` |
| Node.js | v26.15.1（项目要求 `>=22.20.0`） | `node --version` |
| npm | 11.21.3 | `npm --version` |
| Git | 2.56.1.windows.2 | `git --version` |
| OpenSpec CLI | 2.5.0，项目本地开发依赖，不依赖全局安装 | `npx openspec --version` |
| Python | 3.14.3，仅本机可用，当前脚手架不依赖 | `python --version` |

CI（`.github/workflows/ci.yml`）使用 Ubuntu + Node.js 24 执行同一验证入口。脚本必须保持跨平台。

## 应用技术栈（change add-todo-module 确定）

| 项 | 值 |
|---|---|
| 产品范围与用户 | 单用户私有 Todo 待办清单 REST/JSON API（`openspec/changes/add-todo-module/`），不实现登录与前端 |
| 应用语言 / 运行时 | Node.js `>=22.20.0` + TypeScript（严格模式、ESM、NodeNext）；CI 使用 Node.js 24，参考本机 Node.js v26.15.1 |
| HTTP / 存储 | 原生 `node:http`（无 Web 框架）；Node 内置 `node:sqlite` 同步 `DatabaseSync`；运行时零第三方依赖 |
| 应用端口与服务地址 | 默认监听 `127.0.0.1:3000`（`HOST` / `PORT` 可覆盖；`local-loopback` 模式拒绝非 loopback 主机） |
| 数据库路径 | 默认 `resources/data/todo.sqlite`（运行时生成，被 `.gitignore` 忽略）；测试使用 `:memory:`；`TODO_DATABASE_PATH` 可覆盖 |
| 应用环境变量 | `HOST`、`PORT`、`TODO_DATABASE_PATH`；配置默认值在 `config/default.json`；真实 `.env` 不入库 |
| 应用测试 / 构建 / 启动命令 | `npm run lint`、`npm run typecheck`、`npm run test`、`npm run build`、`npm start`（`node dist/todo/server.js`）；全部由 `npm run check` 第 5 节真实执行并校验测试计数 |
| 认证模式 | 默认 `auth.mode = "local-loopback"`、`localOwnerId = "local-owner"`，仅接受 `127.0.0.1` / `::1` / `::ffff:127.0.0.1` 来源；其他来源或解析失败返回 `401 UNAUTHENTICATED` |
| 生产宿主前置条件 | 本模块不实现多用户登录、Cookie 会话解析、CSRF 中间件、HTTPS 终止与公网部署；生产宿主必须提供真实认证、Cookie 会话下对 `POST`/`PATCH`/`DELETE` 的 CSRF 防护（Origin/Referer 或 CSRF Token）与 `SameSite` Cookie、显式 CORS 来源白名单（禁止 `*` 与凭据组合）、HTTPS，并仅监听非公网入口；未认证流量需由宿主/网关按来源 IP 限流并返回同一 `429 RATE_LIMITED` + `Retry-After` 契约 |

## 技术栈相关目录细节

- 源码 `src/todo/`，测试镜像 `tests/unit/todo/`、集成测试 `tests/integration/todo/`，夹具 `tests/fixtures/todo/`（含 `schemas/` 与 `scenario-traceability.md`）；详见 `docs/project-structure.md`。
- 运行数据库文件 `resources/data/*.sqlite*`、构建产物 `dist/`、`node_modules/.cache/` 均不入库。

## 使用约定

- 所有后续生成的文件统一保存在本仓库内，并遵循 `docs/project-structure.md` 的目录、命名与层级约定；工具链强制要求位于根目录的配置文件保留在仓库根。
- 命令统一从仓库根执行，不写入任何本机绝对路径；CI 与本地使用同一 `npm run check`。
- 需要新工具链或全局依赖时，先在所属 change 的 `design.md` 说明并获得批准；不擅自修改系统 PATH 或安装全局包。
- 本机事实变化后，在同一个 change 中更新本文件的探测日期、值与验证命令。
