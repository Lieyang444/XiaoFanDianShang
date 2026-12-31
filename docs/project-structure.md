# project-structure.md — 项目目录与文件约定

> 本文件是目录结构与文件命名的事实源。**所有后续生成的代码、配置、测试、脚本、文档与资源都必须保存在 `XiaoFanDianShang/` 仓库内**，不得写到父目录、相邻项目或工作区外。产品范围为单用户私有 Todo API，技术栈为 Node.js + TypeScript（ESM）+ 原生 `node:http` + 内置 `node:sqlite`（见 `harness/env.md` 与 `openspec/changes/add-todo-module/design.md`）。

## 当前骨架

```text
XiaoFanDianShang/
├── AGENTS.md                     # AI 代理唯一入口
├── README.md
├── openspec/                     # 规格层：config.yaml、specs/、changes/（archive/）
├── harness/                      # 约束层：env、commands、feedback、guardrails
├── skills/                       # 方法层正文；同步到 .agents/ 与 .codebuddy/
├── scripts/                      # 工程自动化脚本（check、skills:sync 等）
├── docs/                         # 项目文档（workflow、project-structure、specs/ 等；详细规则见本文件）
├── src/                          # 应用源代码（当前仅 README，未写业务代码）
├── tests/                        # 自动化测试与测试数据
│   ├── unit/                     # 单元测试，镜像 src/ 的领域路径
│   ├── integration/              # 跨模块、接口、存储等集成测试
│   ├── e2e/                      # 关键用户旅程的端到端测试
│   └── fixtures/                 # 测试专用数据、快照与替身资源
├── config/                       # 应用运行配置与配置模板（不放密钥）
├── resources/                    # 运行时非代码资源
│   ├── static/                   # 图片、字体、图标等静态资源
│   ├── templates/                # 邮件、页面、消息等模板
│   └── data/                     # 种子数据、静态字典、参考数据
├── .agents/skills/               # 跨代理技能：官方 OpenSpec + 项目技能副本
├── .codebuddy/skills/            # CodeBuddy 技能：官方 OpenSpec + 项目技能副本
└── .github/workflows/            # CI
```

`src/`、`tests/`、`config/`、`resources/` 当前承载 change add-todo-module 的 Todo 模块实现；没有经用户批准的 OpenSpec change 时，不得在这些目录写入新的应用代码、测试、配置或资源。

## 文件放置规则

| 内容 | 位置 | 约定 |
|---|---|---|
| 应用源代码 | `src/<domain>/...` | 按业务领域组织；与同一领域一起变化的代码放在一起；只有多个领域真正复用时才提取共享模块 |
| 单元测试 | `tests/unit/<domain>/...` | 镜像 `src/` 相对路径，例如 `src/order/pricing.ts` → `tests/unit/order/pricing.test.ts` |
| 集成测试 | `tests/integration/...` | 覆盖模块协作、接口契约、数据读写与迁移等；子目录按被测领域命名 |
| 端到端测试 | `tests/e2e/...` | 只覆盖关键用户旅程；是否自动执行以 change 与 `harness/feedback.md` 为准 |
| 测试数据 | `tests/fixtures/...` | 仅测试使用的样本、快照、替身；不要混入生产数据或真实凭据 |
| 应用配置 | `config/...` | 环境无关的默认配置或模板；环境差异通过环境变量或 `config/<purpose>.<env>.<ext>` 表达，密钥不入库 |
| 工具链根配置 | 仓库根目录 | `package.json`、`tsconfig.json`、构建/测试/格式化等工具**强制要求位于根**的配置保留在根，不强行挪进 `config/` |
| 运行时资源 | `resources/static`、`resources/templates`、`resources/data` | 仅放应用运行时使用的非代码文件；文档插图放 `docs/assets/`，测试数据放 `tests/fixtures/` |
| 自动化脚本 | `scripts/...` | 开发、构建、校验、同步等工具脚本，不放应用运行时代码 |
| 规格与流程 | `openspec/`、`harness/`、`skills/`、`docs/` | 各目录继续遵循各自 README 与 `AGENTS.md` |
| 待评审功能 Spec 草稿 | `docs/specs/<module>.md` | 用户评审前暂存于此，不直接写入 `openspec/specs/`；批准后转为 OpenSpec change 的规格增量，实施以 OpenSpec 产物为准 |

### 技术栈相关文件的处理

- 当前技术栈为 TypeScript（ESM、严格模式、`NodeNext`）：源码使用 `.ts`，相对导入写 `.js` 扩展名；源码位于 `src/<domain>/*.ts`，HTTP 传输层位于 `src/<domain>/http/*.ts`；编译产物输出 `dist/`（已忽略，不入库）。
- 测试使用 Vitest，命名统一为 `<被测对象>.test.ts`：单元测试镜像 `src/` 到 `tests/unit/<domain>/...`，集成测试位于 `tests/integration/<domain>/...`；测试夹具、JSON Schema 契约文件（`tests/fixtures/todo/schemas/*.schema.json`）与场景追踪矩阵（`tests/fixtures/todo/scenario-traceability.md`）放在 `tests/fixtures/todo/`。
- 工具要求放在根目录的配置文件（`package.json`、`package-lock.json`、`tsconfig.json`、`tsconfig.build.json`、`eslint.config.mjs`、`vitest.config.ts`）留在仓库根，不为了「看起来整齐」而移动。
- 运行配置默认值位于 `config/default.json`；运行时生成的 SQLite 文件位于 `resources/data/*.sqlite*`，由 `.gitignore` 忽略，不得入库。
- 若后续 change 决定前后端分离或多包仓库，允许在仓库内采用 `apps/<app-name>/...` 或 `packages/<package-name>/...`；内部仍按源码、测试、配置、资源分离，并在同一 change 中更新本文件与 `scripts/check.mjs`。无论结构如何，全部内容仍位于本仓库内。

## 命名约定

- 目录与文件名使用小写 `kebab-case`，语义完整、一个概念一个名称；禁止空格、中文文件名和含义不明的缩写。
- 语言或生态有强制惯例时从其惯例（如 `package.json`、`Dockerfile`、类/组件文件的生态命名），但同一模块内保持统一。
- 测试文件名使用 `<被测对象>.test.<扩展名>` 或 `<被测对象>.spec.<扩展名>`，同一技术栈只选一种并保持一致。
- 配置模板与示例使用明确后缀（如 `.example`、`.template`），不得与真实环境配置同名。
- 禁止使用 `misc/`、`temp/`、`new/`、`common/`、`utils/` 等模糊目录堆放无归属文件；共享模块必须有清晰名称与明确职责，且只在真正复用时创建。

## 层级与边界

- 层级按业务领域和职责划分，避免无意义的多层套娃；默认不超过 4 层，超过时在 `design.md` 说明必要性。
- 依赖方向保持单向：`src/` 不依赖 `tests/`、`scripts/` 或临时文件；共享模块被领域引用，而不是反向依赖具体领域。
- 源码、测试、配置、资源各归其位；不要把一个类型的文件放进另一个目录「暂存」。
- 生成物与依赖（`node_modules/`、`dist/`、`build/`、`coverage/`、日志等）不入库，保持在 `.gitignore` 中；临时实验文件用完即删或放系统临时目录，不留在仓库。
- 应用文件进入 `src/`、`tests/`、`config/`、`resources/` 时，必须在同一个 change 中把所选技术栈的 lint / test / build 接入 `scripts/check.mjs` 并把 `APPLICATION_GATES_READY` 设为 `true`；否则 `npm run check` 会失败。

## 新增文件前的检查

1. 当前 change 是否已获批准，且这个文件属于批准范围？
2. 是否放在上表指定的目录？若是测试，是否镜像了源码路径？
3. 名称是否表达真实职责、符合命名约定、没有与现有文件重复？
4. 是否引入了重复代码、无必要层级、未批准依赖或真实密钥？
5. 验证命令是否已运行并留下证据？
