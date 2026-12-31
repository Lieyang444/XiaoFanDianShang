---
name: using-superpowers
description: "在会话开始、开始任何新任务、或不确定该用哪个技能时必须使用；先检查并加载适用技能，再回答、提问或执行动作。"
---

# Using Superpowers

## 核心原则

- 技能是**强制工作流**，不是参考阅读。执行对应阶段动作前，先读取并遵守它的正文。
- 只要有 1% 的可能某个技能适用于当前任务，就先加载它；发现不适用再说明理由并退出，而不是先凭习惯行动。
- 流程技能优先于实现技能：先确定「怎么做这件事」，再进入具体编码或工具操作。
- 优先级：用户当前明确的指示 > `AGENTS.md` 硬规则 > 本技能系统 > 模型默认习惯。用户不能授权违反安全与护栏的行为。

## 每次任务开始前

1. 判断当前处于什么阶段：澄清、规划、实现、调试、审查、验证还是归档。
2. 按下表找到适用技能，直接读取 `skills/<name>/SKILL.md`（或同步副本 `.agents/skills/<name>/SKILL.md`）。不要凭记忆使用旧版流程。
3. 用一句话声明正在使用的技能与目的，例如：「先用 `brainstorming` 澄清需求，不开始写代码。」
4. 技能要求清单时，按项推进，不跳步；任务跨越多个阶段时，按「流程技能 → 实现技能」顺序加载。
5. 若任务涉及 OpenSpec 产物，同时加载对应的官方 `openspec-*` 工作流技能，例如 `/openspec-propose`、`/openspec-apply-change`。

## 快速路由

| 任务信号 | 先加载 |
|---|---|
| 新功能、新组件、改行为、想法模糊 | `brainstorming` |
| 方向已定，需要拆设计或任务 | `writing-plans` |
| 按已批准 tasks 实施 | `executing-plans` + `test-driven-development` |
| 任何 bug、测试或构建失败、异常 | `systematic-debugging` |
| 完成阶段工作、准备合并或归档 | `requesting-code-review` |
| 收到审查意见 | `receiving-code-review` |
| 想宣布完成、已修复、通过 | `verification-before-completion` |

同时适用多个技能时，先加载流程技能，再加载领域实现技能；例如修 bug 先 `systematic-debugging`，写修复时再 `test-driven-development`。

## 与 OpenSpec / Harness 的接口

- OpenSpec 官方技能负责产物动作（explore / propose / apply / update / sync / archive）；本系统负责思考与工程动作的纪律。两者不互相替代。
- 任何「完成」声明都必须通过 `verification-before-completion`，并以 `npm run check` 或 change 指定的验证结果为依据。
- 所有新文件必须保存在本仓库内并遵循 `docs/project-structure.md`；发现计划要在仓库外生成文件，先停下来纠正。
- 技能和 `AGENTS.md` 冲突时停下来向用户说明；若确属技能不适用，说明原因后改用正确流程，不要静默忽略。

## 红旗（出现即停）

| 想法 | 现实 |
|---|---|
| 「这问题很简单，不用看技能」 | 简单问题也是任务；先检查触发条件。 |
| 「我先读代码/先改一点再查技能」 | 技能检查在动作之前。 |
| 「我记得这个技能的内容」 | 技能会更新；读当前正文。 |
| 「流程太重了，跳过吧」 | 跳过流程正是失败模式；确需例外须用户明确同意。 |
| 「我先把所有技能都读一遍」 | 只加载当前阶段真正适用的，避免上下文膨胀。 |

## 完成标准

已识别当前阶段与适用技能，已读取对应正文，并按流程技能优先的顺序开始工作；若判断不适用，已记录理由。
