# workflow.md — 端到端流程（一句话需求 → 归档）

三层在同一个循环里各司其职。流程是迭代的，不是瀑布：任何阶段发现理解有误，都回到上游修改产物，再继续。

```text
用户一句话需求
   │
   ▼
[Superpowers] skills/brainstorming           澄清意图、比较方案、回放确认
[OpenSpec]    /openspec-explore              只读调研，不写业务代码
   │  设计获用户认可
   ▼
[Superpowers] skills/writing-plans           拆出文件边界、接口、测试与验证方式
[OpenSpec]    /openspec-propose <change-id>  生成 changes/<id>/{proposal,specs,design,tasks}
   │
   ▼
★ 人工闸门：用户明确批准 proposal + specs +（必要的）design + tasks ★
   │  未批准不得在 src/、tests/、config/、resources/ 写入应用文件，也不得安装应用依赖
   ▼
[Superpowers] skills/executing-plans + skills/test-driven-development
[OpenSpec]    /openspec-apply-change <change-id>
   │  每次一个任务：先失败测试 → 最小实现 → 通过 → 重构 → 勾选
   │  失败或异常 → skills/systematic-debugging（四阶段根因分析）
   ▼
[Harness]     npm run check                     结构 + 技能一致性 + OpenSpec 严格校验 + 应用门禁
   │
   ▼
[Superpowers] skills/requesting-code-review     按 Scenario 对验 + 审查 diff
[Superpowers] skills/verification-before-completion  新鲜命令输出作为唯一证据
   │  所有 tasks 完成、验证通过、用户接受结果
   ▼
[OpenSpec]    /openspec-archive-change <change-id>
              规格合入 openspec/specs/，change 移入 openspec/changes/archive/YYYY-MM-DD-<id>/
   │
   ▼
npm run check 再跑一次 → openspec/specs/ 成为下一轮唯一事实源
```

## 当前起点：首个 change 建议做什么

初始化骨架不预设产品范围和技术栈。建议首个 change 先回答：

1. **产品**：XiaoFanDianShang 为谁解决什么问题？第一个完整用户旅程是什么？明确哪些不做？
2. **技术**：语言、框架、存储、部署边界、测试/构建/lint 命令分别是什么？为什么不是备选方案？
3. **质量门**：如何把所选栈的 lint / test / build 接入 `scripts/check.mjs`，并保证测试数大于 0？
4. **环境登记**：回填 `harness/env.md`、`harness/commands.md`、`harness/feedback.md`。
5. **目录落位**：所有新增文件必须位于本仓库并按 `docs/project-structure.md` 放入 `src/`、`tests/`、`config/`、`resources/` 等对应目录；若采用多应用或多包结构，在同一 change 中更新结构文档与 `scripts/check.mjs`。

这些是建议的探索提纲，不是既定需求；最终以用户确认并归档的 `openspec/specs/` 为准。

## 阶段说明

### 1. 探索与澄清（不写代码）

- 方法技能：`skills/brainstorming/`；官方工作流：`/openspec-explore`。
- 先读仓库已有事实，再问真正会改变结果的问题；一次只问一个关键问题，能自行决定的小事直接给出建议与理由。
- 方案不止一个时，给出 2–3 个真实取舍并推荐其一，不把提问变成审问。
- 产出是更清晰的想法与经用户认可的方向；explore 阶段默认不创建产物。本阶段禁止写应用代码。

### 2. 提案、规格与计划

- 方法技能：`skills/writing-plans/`；官方工作流：`/openspec-propose <change-id>`（已有 change 修订用 `/openspec-update-change <change-id>`）。
- 一个 change 一个目录：`openspec/changes/<change-id>/`。

| 产物 | 作用 | 要点 |
|---|---|---|
| `proposal.md` | 为什么做、改什么、影响谁 | 1–2 页；写清 Non-Goals；列出 New / Modified Capabilities |
| `specs/<capability>/spec.md` | 可验收的行为增量 | `ADDED/MODIFIED/REMOVED/RENAMED Requirements`；`### Requirement:` + 至少一个 `#### Scenario:`（WHEN/THEN） |
| `design.md` | 技术决策与取舍 | 涉及技术选择、新依赖、数据模型、安全、性能、TDD 例外时必须写；首次选型必须写 |
| `tasks.md` | 唯一实施计划 | `- [ ] X.Y` 复选框；每项标出验证方式；测试与实现同组；按依赖排序 |

- 纯文档、工具或无行为变化的改动可依 OpenSpec 规则声明 `skip_specs`，不得为通过校验编造需求。
- 完成后先自检：每个 Capability 都有对应 delta 文件？每个 Scenario 都能写成测试或可观察验收？任务是否夹带范围外内容？

### 3. 人工审批闸门

- 用户审阅并明确批准后才进入实现；审阅顺序建议 `proposal.md` → 规格 `specs/` → `tasks.md` → `design.md`。
- 修改建议直接改产物或让 agent 用 `/openspec-update-change` 修订，再重新确认。
- 未获批准不得在 `src/`、`tests/`、`config/`、`resources/` 写入应用代码、测试、配置或资源，也不得安装应用依赖；目录骨架与 README / `.gitkeep` 不属于应用内容。

### 4. 逐项实现

- 方法技能：`skills/executing-plans/` + `skills/test-driven-development/`；官方工作流：`/openspec-apply-change <change-id>`。
- 从第一个未勾选任务继续；所有新增或修改的源码、测试、配置、资源必须保存在本仓库对应目录并遵循 `docs/project-structure.md`，不在仓库外生成项目文件，不把源码、测试、配置、资源混放。
- 任务内先让测试因正确原因失败（RED），再写最小实现（GREEN），最后在测试保护下重构（REFACTOR）。
- 应用文件进入 `src/`、`tests/`、`config/`、`resources/` 时，必须同时把所选技术栈的 lint / test / build 接入 `scripts/check.mjs` 并将 `APPLICATION_GATES_READY` 设为 `true`；否则 `npm run check` 会失败。
- 每完成一项即验证并勾选；不批量写完再统一测，不提前勾选。
- 计划有误：停止实现，按 `/openspec-update-change` 更新产物并告知用户，经确认后继续。
- 测试失败、行为异常：加载 `skills/systematic-debugging/`，禁止猜测式乱改。

### 5. 审查与完成前验证

- `skills/requesting-code-review/`：逐条核对 Scenario 与测试证据，检查 diff 是否只包含当前 change 内容；有子代理可发起独立审查，主代理必须复核发现。
- `skills/verification-before-completion/`：最后一次改动后重新运行验证；阶段门 `npm run check` 必须通过；汇报实际命令、退出码与关键输出，如实列出未做或受限项。
- `skills/receiving-code-review/`：收到意见先核对技术事实，再决定采纳、解释或提出替代方案。

### 6. 归档与下一轮

- 所有任务完成且验证通过后，用 `/openspec-archive-change <change-id>` 归档。
- 归档会把 delta 合入 `openspec/specs/` 并把 change 移入 `openspec/changes/archive/`；归档后核对规格文本并再次运行 `npm run check`。
- `openspec/specs/` 成为下一轮的事实源。新的发现另开 change，不在已归档范围内偷偷追加。

## 三层职责边界

| 阶段 | OpenSpec 负责 | Superpowers 负责 | Harness 负责 |
|---|---|---|---|
| 想清楚 | 把需求落成 Requirement / Scenario | 提问、澄清、方案取舍 | 以 `env.md` 的约束为事实 |
| 拆计划 | 规定产物结构与 delta 格式 | 拆文件、接口、测试与验证步骤 | 每项任务绑定可执行命令 |
| 实现 | 保持产物与实现同步 | TDD、逐项执行、系统化调试 | 稳定命令面与可复现环境 |
| 验证 | Scenario 作为验收清单 | 审查、新鲜证据、诚实汇报 | `check` 脚本 + 反馈映射 + CI |
| 收尾 | 归档并更新主规格 | 完成前闸门 | 护栏约束提交与危险操作 |

## 为什么组合三者

- 只有 OpenSpec：规格清楚，但执行可能跳步、不测或假完成 → 用 Superpowers 约束过程动作。
- 只有 Superpowers：流程严谨，但可能做完无法运行或验收失真 → 用 Harness 提供环境事实与真实反馈。
- 只有 Harness：跑得快、检查全，但方向可能一开始就错 → 用 OpenSpec 先对齐目标。

## 应停下并询问的情况

- 需求或验收标准存在会改变实现的歧义，且仓库无法回答；
- 实现需要超出已批准范围、增加未批准依赖、改变接口或数据；
- 计划中的假设被证据推翻，或连续两次修复仍未解决同一失败；
- 触发 `harness/guardrails.md` 中任何需批准的操作。
