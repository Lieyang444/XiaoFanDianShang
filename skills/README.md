# skills/ — 可组合的工作方法库

> 改写自 [obra/superpowers](https://github.com/obra/superpowers)（MIT）。技能是**强制工作流，不是建议**：执行对应阶段动作前，先读取并遵守相应 `SKILL.md`。许可全文见 `UPSTREAM-LICENSE.md`。

## 格式约定

- 每个技能一个目录，目录名与 frontmatter 的 `name` 一致（kebab-case），正文在 `SKILL.md`。
- `description` 必须写清**何时触发**（「当……时必须使用」），而不只是功能简介；它决定技能能否在正确时机被加载。
- 正文采用「核心原则 → 可执行流程 → 与 OpenSpec / Harness 的接口 → 红旗与反模式 → 完成标准」，短于上游全文，但保留其不可协商的纪律。
- 原文为英文；本仓库按中文协作场景改写，并去掉对 Superpowers 插件专属工具、hooks 与 `docs/superpowers/plans/` 的依赖。实施计划统一落在 OpenSpec 的 `design.md` 与 `tasks.md`，涉及文件必须位于本仓库并遵循 `docs/project-structure.md`。

## 技能索引

| 技能 | 何时必须使用 | 核心产出 |
|---|---|---|
| `using-superpowers` | 会话开始、开始新任务、或不确定该用哪个技能时 | 正确的技能选择与加载顺序 |
| `brainstorming` | 新功能、新组件、新接口、改行为或任何需求模糊的创造性工作之前 | 经用户认可的问题定义与方案 |
| `writing-plans` | 方向已批准，需要落成可执行的设计与任务之前 | `design.md` 与 `tasks.md`（不写业务代码） |
| `executing-plans` | 按已批准的 `tasks.md` 实施时 | 逐项完成、逐项验证的实现 |
| `test-driven-development` | 写任何有行为的应用代码或修 bug 之前 | 红 → 绿 → 重构循环 |
| `systematic-debugging` | 任何 bug、测试失败、构建失败或异常行为 | 根因说明、最小修复、回归测试 |
| `requesting-code-review` | 完成一组任务、合并或归档之前 | 对照规格与 diff 的审查结论 |
| `receiving-code-review` | 收到审查意见、准备照做之前 | 经技术核实的逐条处置 |
| `verification-before-completion` | 宣布任何任务完成、已修复或通过之前 | 新鲜命令输出与诚实结论 |

## 工作流顺序

```text
using-superpowers
  → brainstorming
  → [OpenSpec: 批准 proposal / specs / design / tasks]
  → writing-plans（产物即计划）
  → executing-plans + test-driven-development（循环）
  → systematic-debugging（失败时插入）
  → requesting-code-review → receiving-code-review（如有反馈）
  → verification-before-completion
  → [OpenSpec: archive]
```

## 与 OpenSpec 官方技能的分工

- **官方 `openspec-*` 技能**（`.agents/skills/` 与 `.codebuddy/skills/openspec-*`，由 OpenSpec CLI 生成）：负责 OpenSpec 产物怎么建、怎么改、怎么应用与归档。不要手改。
- **本项目技能**（`skills/`）：负责思考、计划、编码、调试、审查与验证的方法纪律。不重复实现 OpenSpec CLI 的动作。
- 两者在同一阶段配合使用，例如实现阶段：`/openspec-apply-change <change-id>` + `executing-plans` + `test-driven-development`。若两者冲突，以用户已批准的 OpenSpec 产物与 `AGENTS.md` 硬规则为准。

## 如何被代理发现

`skills/` 是唯一正文源，但代理扫描的是技能目录。执行 `npm run skills:sync` 后，脚本会把每个技能复制到：

- `.agents/skills/<name>/`（跨代理共享目录，与官方 `openspec-*` 技能并存）
- `.codebuddy/skills/<name>/`（CodeBuddy 项目级目录，与官方 `openspec-*` 技能并存）

这两个目录中的项目技能副本包含 `.project-skill.json` 标记，属于生成物，**不要直接编辑**。`npm run check` 会逐字节校验它们与 `skills/` 一致；修改技能后未同步会直接失败。若使用其他代理（如 Cursor、Claude Code），按该工具的约定把 `.agents/skills/` 中的项目技能接入即可，无需复制正文。

技能在会话启动时扫描；新增或修改 `description` 后，重新打开会话或重载 IDE 窗口才会刷新已注册的技能列表。

## 维护规则

- 新增技能：在 `skills/<name>/SKILL.md` 写好正文与 frontmatter，把技能加入本索引和 `AGENTS.md` 的路由表，然后运行 `npm run skills:sync`。
- 删除技能：删除 `skills/<name>/`，运行 `npm run skills:sync`（脚本只清理带 `.project-skill.json` 标记且已无正文源的副本），并更新索引与路由。
- 触发不灵：先改 `description` 的触发条件；流程正文只保留一处，禁止在 `.agents/` 或 `.codebuddy/` 中直接修流程。
- 升级 OpenSpec CLI 后运行 `npm run openspec:update` 只会刷新官方技能，不应影响带标记的项目技能副本；之后运行 `npm run check` 复核。
