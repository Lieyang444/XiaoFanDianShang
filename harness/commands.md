# commands.md — 统一命令面

> Agent 只通过这些稳定入口执行动作。命令语义不随技术栈变化而改变；应用栈的 lint / test / build 后续并入 `npm run check`，不另造并列的「绿」标准。

## 当前命令

| 命令 | 语义 | 何时使用 |
|---|---|---|
| `npm install` | 安装工程工具链与应用工具依赖（OpenSpec、TypeScript、Vitest、ESLint、Ajv 等），幂等 | 首次拉仓、依赖变更后 |
| `npm ci` | 按 `package-lock.json` 干净安装（CI 使用） | 复现环境、CI |
| `npm run check` | **唯一「绿」标准**：仓库与目录骨架 + 技能一致性 + OpenSpec 严格校验 + 归档任务完成检查 + 应用质量门（真实执行 lint / typecheck / test / build 并校验测试计数 >0、失败 0、跳过 0） | 每个任务验证通过后、阶段完成前、归档前后 |
| `npm run lint` | `eslint .`（ESLint flat config + typescript-eslint 推荐规则） | 快速检查代码风格与静态问题 |
| `npm run typecheck` | `tsc --noEmit -p tsconfig.json`（覆盖 `src/`、`tests/`、`vitest.config.ts`） | 类型检查 |
| `npm run test` | `vitest run`（node 环境、串行执行文件、30s 超时） | 运行全部单元/集成测试；可用 `npx vitest run <文件>` 定向执行 |
| `npm run build` | `tsc -p tsconfig.build.json`（输出 `dist/`，不入库） | 构建可启动产物 |
| `npm start` | `node dist/todo/server.js`（默认监听 `127.0.0.1:3000`；数据库 `resources/data/todo.sqlite`；`SIGINT`/`SIGTERM` 优雅关闭） | 本机启动 Todo API（需先 `npm run build`） |
| `npm run skills:sync` | 将 `skills/<name>/` 同步到 `.agents/skills/<name>/` 与 `.codebuddy/skills/<name>/` | 新增、修改或删除项目技能后 |
| `npm run openspec -- <参数>` | 调用项目本地 OpenSpec 2.5.0 CLI | 所有 OpenSpec 操作 |
| `npm run openspec:validate` | 仅运行 `openspec validate --all --strict --no-interactive` | 快速检查规格产物 |
| `npm run openspec:update` | 刷新 OpenSpec 官方工作流技能 | 升级 `@fission-ai/openspec` 后；执行前看 diff，执行后 `npm run check` |

## OpenSpec 常用动作

```bash
npm run openspec -- list                         # 进行中的 change
npm run openspec -- list --specs                 # 已归档的能力
npm run openspec -- show <change-id>             # 查看某个 change
npm run openspec -- new change <change-id>       # 只建目录；内容按 /openspec-propose 生成
npm run openspec -- validate <change-id> --strict --no-interactive
npm run openspec -- archive <change-id>          # 归档；优先通过 /openspec-archive-change 执行并核对结果
```

在 CodeBuddy 对话中优先使用官方技能：`/openspec-explore`、`/openspec-propose`、`/openspec-apply-change`、`/openspec-update-change`、`/openspec-sync-specs`、`/openspec-archive-change`。

## 应用质量门说明

- `scripts/check.mjs` 第 5 节已接入真实 `lint` / `typecheck` / `test` / `build`（本地 JS 入口经 `process.execPath` 跨平台执行），并读取 Vitest JSON 报告（`node_modules/.cache/todo-vitest-report.json`）确认 `numTotalTests > 0`、`numFailedTests === 0`、`numPendingTests === 0`、`numTodoTests === 0`、`numPassedTests === numTotalTests`；任一失败、跳过或 0 测试都会非零退出。
- 应用运行说明：默认监听 `127.0.0.1:3000`，数据库默认 `resources/data/todo.sqlite`（运行时生成，被忽略），环境变量 `HOST`、`PORT`、`TODO_DATABASE_PATH` 可覆盖；`auth.mode` 仅支持 `local-loopback`（默认所有者 `local-owner`）。
- 不得在文档中虚构不存在的命令，也不得手敲一段未沉淀进脚本的等价检查来代替 `npm run check`。

## 脚本规则

- 幂等、非交互、跨平台（Node.js ESM），失败必须非零退出并输出可定位原因。
- 规范化数据源只有一个：Superpowers 方法技能正文在 `skills/`，禁止直接编辑 `.agents/skills/<项目技能>/` 或 `.codebuddy/skills/<项目技能>/`；OpenSpec 官方技能由 CLI 管理，禁止手改。
- 新增命令 = 先更新本文件，再实现脚本。
