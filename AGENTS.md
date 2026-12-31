# AGENTS.md — AI 代理唯一入口

任何进入 XiaoFanDianShang 的 AI 编码代理，先按以下顺序阅读，再开始动作：

1. 本文件 — 硬规则、阅读顺序、阶段路由；
2. `openspec/config.yaml` — 项目上下文与 OpenSpec 产物规则；
3. `harness/` — 环境契约、命令面、反馈回路、护栏；
4. `skills/README.md` — 项目技能索引；**执行阶段性动作前，先读对应 `skills/<name>/SKILL.md`**；
5. `docs/workflow.md` — 端到端流程与人工闸门；
6. `docs/project-structure.md` — 目录边界、命名规范与文件放置规则；生成任何新文件前必须遵守。

当前项目是初始化骨架：业务目标与应用技术栈尚未确定。除用户明确要求外，不要从项目名推测业务或提前选型。`src/`、`tests/`、`config/`、`resources/` 已预置空骨架，但未获批准 change 前不得写入应用文件。

## 硬规则（不可协商）

1. **先批准，再写业务代码。** 没有经用户确认的 `openspec/changes/<change-id>/`（至少含 `proposal.md`、可验证的 `specs/` 或合法的 `skip_specs` 声明、`tasks.md`；涉及技术决策时必须含 `design.md`），不得在 `src/`、`tests/`、`config/`、`resources/` 写入应用代码、测试、配置或资源（结构说明 README 与 `.gitkeep` 除外）。探索、只读调研、起草案不受限。
2. **先加载技能，再执行阶段动作。** 若有 1% 可能适用某技能，就先读它；流程技能优先于实现习惯。用户在当前对话中的明确指示优先于技能默认流程。
3. **完成 = 新鲜证据。** 宣布「完成、已修复、通过」前，必须实际运行对应验证命令（阶段门为 `npm run check`），并阅读输出与退出码。不得用「应该」「看起来」代替结果。
4. **TDD。** 新增或修改有行为的代码，先写一个因正确原因失败的测试，再写最小实现使其通过，最后重构。例外只限于无行为变化的文档、样式微调、生成代码或用户批准的探索性 spike，且必须在 change 的 `design.md` 说明替代验证。
5. **OpenSpec 是唯一计划源。** 同一时间只推进一个 change；`design.md` 与 `tasks.md` 就是实施计划，不另建平行计划文件。实现与计划冲突时，先更新 OpenSpec 产物并告知用户，不静默偏离。
6. **最小改动，YAGNI。** 只改当前 change 范围内的内容；顺手重构、升级依赖、新增抽象或扩大范围都要另开 change 或先征得同意。
7. **护栏优先。** `harness/guardrails.md` 中需批准的操作，先停下来问用户；永远禁止的操作不得以任何理由绕过。
8. **对未决问题保持诚实。** 产品定位、技术栈、端口、数据库、部署目标等未记录的事实就是未决问题，先问或写成待批准方案，不编造。
9. **不要自行提交或推送。** 除非用户明确要求；若要求提交，遵守 `harness/guardrails.md` 的提交纪律。
10. **文件统一放在本仓库并遵循结构。** 所有后续生成的代码、配置、测试、资源、脚本与文档必须保存在 `XiaoFanDianShang/` 仓库内的对应目录，遵循 `docs/project-structure.md`；不得写到父目录、相邻项目、系统目录或工作区外，也不得随手堆在仓库根目录或 `misc/`、`temp/` 等模糊目录。

## 动作 → 技能路由

| 所处阶段 / 触发信号 | 先读技能 | OpenSpec 工作流 |
|---|---|---|
| 会话开始、不确定用哪个技能、多个技能冲突 | `skills/using-superpowers/` | — |
| 新想法、新功能、改行为、需求模糊 | `skills/brainstorming/` | `/openspec-explore` |
| 方向已清楚，需要澄清并落成规格 | `skills/brainstorming/` | `/openspec-propose`、`/openspec-update-change` |
| 规格已批准，拆解设计与可执行任务 | `skills/writing-plans/` | `/openspec-propose`、`/openspec-update-change` |
| 按已批准 tasks 实现 | `skills/executing-plans/` + `skills/test-driven-development/` | `/openspec-apply-change` |
| 任何 bug、测试失败、异常行为 | `skills/systematic-debugging/` | 必要时更新 change 产物 |
| 收到审查意见 | `skills/receiving-code-review/` | 必要时 `/openspec-update-change` |
| 任务完成、合并或归档前 | `skills/requesting-code-review/` | — |
| 宣布任何工作完成前 | `skills/verification-before-completion/` | — |
| 需求已全部实现并验证，准备收尾 | `skills/verification-before-completion/` | `/openspec-archive-change` |

OpenSpec 官方工作流技能位于 `.agents/skills/openspec-*`（CodeBuddy 同时可从 `.codebuddy/skills/` 发现）。项目方法技能的唯一正文在 `skills/`，代理实际加载的是由 `npm run skills:sync` 同步出的副本。

## 生命周期速查

```text
想法
  → [brainstorming] 澄清意图、比较方案、批准设计
  → [OpenSpec propose] 生成 changes/<change-id>/{proposal,specs,design,tasks}
  → ★ 人工闸门：用户批准 proposal + specs +（必要的）design + tasks ★
  → [executing-plans + TDD] 按 tasks.md 逐项实现，逐项验证
  → [systematic-debugging] 仅在失败或异常时插入
  → [requesting-code-review] 对照场景与 diff 自检
  → [verification-before-completion] npm run check 全绿 + 逐条验收证据
  → [OpenSpec archive] specs 合入 openspec/specs/，change 移入 archive/
  → 下一轮以 openspec/specs/ 为事实源
```

## 命令面

```bash
npm install                  # 安装工程工具依赖（幂等）
npm run check                # 唯一「绿」的标准；详见 harness/commands.md
npm run openspec -- list     # 查看进行中的 change
npm run skills:sync          # 修改 skills/ 后同步代理技能副本
```

OpenSpec CLI 的完整动作见 `harness/commands.md`；不要手写绕过脚本的等价检查。

## 定义的「完成」

- [ ] 用户已批准当前 change，且实现未超出批准范围；
- [ ] `tasks.md` 中所有追踪项均已勾选，每项有验证证据；
- [ ] 每个新增/修改的 Requirement Scenario 有自动化测试，或有 `design.md` 批准的验收方式；
- [ ] 所有新增/修改文件均位于本仓库规定目录，命名与层级符合 `docs/project-structure.md`，未在仓库外生成项目文件；
- [ ] `npm run check` 退出码为 0，输出中无失败、无「0 tests」假绿；
- [ ] 已按 `skills/requesting-code-review/` 自检 diff，并如实报告已知限制；
- [ ] 需要归档时，已通过 `/openspec-archive-change` 更新 `openspec/specs/` 并再次运行 `npm run check`。
