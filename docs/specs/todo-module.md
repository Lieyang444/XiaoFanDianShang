# Todo 待办清单模块 Spec

| 项目 | 内容 |
|---|---|
| 模块 | Todo 待办清单 |
| 文档版本 | v1.1（评审修订，待批准） |
| 状态 | 草稿，尚未批准实现；评审通过后转为 OpenSpec change `add-todo-module` |
| 接口风格 | REST/JSON 逻辑契约，不绑定语言、框架、数据库与鉴权实现 |
| 硬约束 | 仅支持单用户私有；前后端字段统一 camelCase；异常路径必须完整覆盖；全部入口必须限流并受配额约束 |

> 本文档暂存于 `docs/specs/` 供评审，不代表已交付能力。评审批准后由 OpenSpec change 落为 `specs/todo/spec.md` 增量规格并进入实现；在 change 获批前不写业务代码。
>
> **实施与变更前提**：实施前必须通过 OpenSpec change `add-todo-module` 将本规格转为获批的 `specs/todo/spec.md` 与实施任务。若实现中必须调整字段、约束、状态码、错误码、限流/配额默认值或边界，必须先更新本规格并重新完成评审批准，在 change 中记录评审结论与规格差异，再修改代码。
>
> **单用户私有**：每条待办只属于唯一所有者（`ownerId` 仅由服务端身份上下文注入）；模块不提供共享、协作、公开访问或所有者转移。模块不实现登录，但五个入口都要求在宿主注入的有效认证身份上下文中执行，不存在未认证旁路；详细基线见 3.10。
>
> **v1.1 修订摘要**：按评审意见补充身份与 CSRF/CORS 基线、限流与配额（429/409）、POST 幂等键、并发原子语义、持久化索引与性能门槛、请求体与查询解析边界、`fieldErrors` 上限与错误优先级、ID 不可预测性、Unicode/日期/毫秒时钟边界，以及可量化验收与性能基准。

---

## 1. 模块边界

### 1.1 包含的功能

| 能力 | 说明 | 入口 |
|---|---|---|
| 创建待办 | 为当前所有者创建一条待办，支持标题、描述、截止日期、优先级和可选 `Idempotency-Key` | `POST /api/todos` |
| 查询待办列表 | 仅返回当前所有者的待办；支持状态过滤、关键字搜索、分页与稳定排序 | `GET /api/todos` |
| 查看待办详情 | 按 `todoId` 查看当前所有者的一条待办 | `GET /api/todos/{todoId}` |
| 更新待办 | 部分更新标题、描述、截止日期、优先级、完成状态；支持清空截止日期 | `PATCH /api/todos/{todoId}` |
| 删除待办 | 对当前所有者的待办执行硬删除，活跃与已完成待办均可删除 | `DELETE /api/todos/{todoId}` |
| 私有性隔离 | 所有读写、统计与删除均以当前所有者为作用域；不可见资源统一返回 404 | 全部入口 |
| 输入校验与错误契约 | 字段归一化、长度/字符/日期校验、请求解析边界、未知/只读字段拒绝、统一错误结构与 `fieldErrors` 上限 | 全部入口 |
| 限流与配额 | 每所有者读/写限流、单所有者最大记录数，超限返回 429/409 | 全部入口 |
| 幂等与并发安全 | POST 幂等键；单记录原子更新与删除；并发下不丢字段、不产生撕裂状态 | `POST`/`PATCH`/`DELETE` |
| 安全基线 | 宿主认证上下文注入、CSRF/CORS 基线、响应不缓存、错误与日志脱敏 | 全部入口 |

### 1.2 不包含的功能（Non-Goals）

- 用户注册、登录、令牌签发与刷新、密码找回；模块只消费宿主注入的已认证身份上下文，不实现本地免登录旁路；本地单用户模式只能按 3.10 由宿主适配层提供身份上下文。
- 多用户共享清单、协作、指派、成员权限、评论、公开链接、所有者转移。
- 子任务、标签/分类/项目、提醒与通知、重复任务、附件、置顶、手动拖拽排序。
- 批量创建/更新/删除、导入导出、回收站、软删除、恢复、历史版本或可检索审计日志。
- 全文检索、模糊匹配、拼音搜索、分词与相关度排序；本模块只做字面子串匹配，不建全文索引。
- 并发冲突检测、版本号/ETag、离线同步；不向客户端提供冲突错误；并发语义固定为 3.11 的字段级原子执行与同字段 LWW。
- 验证码、内容安全审核、跨地域容灾与备份（限流与配额已纳入本模块范围）。
- 前端页面、样式与交互实现；本规格只约束接口契约与可观察行为。

---

## 2. 核心场景

> 编号 `S*` 为正常/边界路径，`E*` 为异常路径。每个场景使用 **WHEN / THEN / AND** 描述；每个 WHEN 分支及每个枚举值都必须映射为可执行自动化断言（见 4.5）。
>
> 前置夹具中的 `ownerA`、`ownerB` 代表测试宿主注入服务端身份上下文的两个不同所有者；调用方不能通过请求字段指定所有者。测试必须注入可控的 UTC 毫秒时钟；限流阈值、单所有者配额、幂等键处理中等待上限必须可配置（测试可调小以验证限流/配额，生产不得设为无限）。限流窗口按 UTC 分钟对齐。字符串长度按 Unicode 码点计算。`Idempotency-Key`、`Retry-After`、`Allow` 为 HTTP 头，不属于 JSON 字段。场景中的测试夹具可按 3.9/3.11 调低限流或配额；除专门验证限流/配额的子用例外，其他功能场景的测试配置必须把限流阈值设为不低于该场景请求总数（或将窗口推进/使用独立所有者），避免 `429` 干扰功能断言。

### 2.1 正常与边界路径

#### S1 创建待办：仅提供必填字段时应用默认值

- **WHEN** `ownerA` 提交 `POST /api/todos`，`Content-Type: application/json`，请求体为 `{ "title": "  买牛奶  " }`
- **THEN** 返回 `201`，响应体为完整 `Todo`：`title` 为 `"买牛奶"`（去除首尾空白），`description` 为 `""`，`dueDate` 为 `null`，`priority` 为 `"medium"`，`completed` 为 `false`，`completedAt` 为 `null`
- **AND** `id` 长度 22–64 且符合 `^[A-Za-z0-9_-]{22,64}$`（服务端生成、不可预测）；`createdAt` 与 `updatedAt` 为合法 UTC ISO 8601 时间且两者相等
- **AND** 使用同一所有者调用 `GET /api/todos/{todoId}` 返回 `200`，内容与创建响应一致
- **AND** 请求未提供任何所有者标识，记录归属由服务端身份上下文确定，响应不包含 `ownerId`/`userId`

#### S2 创建待办：完整字段、Unicode 长度边界与重复标题

- **WHEN** `ownerA` 提交 `POST /api/todos`，`title` 为恰好 100 个 Unicode 码点（如 99 个 `"a"` + 1 个单码点 emoji `"😀"`，不含 Cc/Cf 字符）、`description` 为恰好 1000 个 Unicode 码点（如 999 个 `"字"` + 1 个 `"😀"`）、`dueDate` 为 `"2028-02-29"`、`priority` 为 `"high"`
- **THEN** 返回 `201`，响应体各字段与提交值一致，`completed` 为 `false`，`completedAt` 为 `null`，`createdAt` 与 `updatedAt` 相等
- **AND** 再次提交相同 `title`（其余字段省略）仍返回 `201`，生成不同的 `id`，两条记录均可通过详情接口查询，列表 `total` 增加 2

#### S3 空列表与私有统计范围

- **WHEN** `ownerA` 没有任何待办、`ownerB` 有 2 条待办，`ownerA` 请求 `GET /api/todos`
- **THEN** 返回 `200`，响应体为 `{ "items": [], "page": 1, "pageSize": 20, "total": 0, "totalPages": 0 }`
- **AND** 响应不包含 `ownerB` 的任何记录，`total` 与 `totalPages` 只统计 `ownerA` 的数据

#### S4 列表分页、默认排序与并列排序

- **WHEN** `ownerA` 有 3 条待办：X（`createdAt` 最早）、Y 与 Z（`createdAt` 相同且按 ASCII 字节序 `Y.id < Z.id`），请求 `GET /api/todos`
- **THEN** 返回 `200`，`items` 顺序为 `[Z, Y, X]`（`createdAt` 降序；相同时按 `id` 的 ASCII 字节序降序、区分大小写），`page` 为 `1`，`pageSize` 为 `20`，`total` 为 `3`，`totalPages` 为 `1`
- **AND** 请求 `GET /api/todos?page=2&pageSize=2` 返回 `200`，`items` 为 `[X]`，`page` 为 `2`，`pageSize` 为 `2`，`total` 为 `3`，`totalPages` 为 `2`

#### S5 分页越界返回空页

- **WHEN** `ownerA` 有 3 条待办，请求 `GET /api/todos?page=9&pageSize=2`
- **THEN** 返回 `200`，`items` 为 `[]`，`page` 为 `9`，`pageSize` 为 `2`，`total` 为 `3`，`totalPages` 为 `2`
- **AND** 不返回 `404` 或 `400`，不修改任何待办

#### S6 列表过滤：状态、关键字与私有范围

前置夹具：`ownerA` 拥有 A（active，`title: "Buy Milk"`，`description: "from supermarket"`）、B（completed，`title: "读一本书"`，`description: "买牛奶后阅读"`）、C（active，`title: "100% done"`，`description: ""`）；`ownerB` 拥有 D（active，`title: "Buy Milk"`）。

- **WHEN** `ownerA` 请求 `GET /api/todos?status=active&keyword=buy`
- **THEN** 返回 `200`，`items` 仅含 A，`total` 为 `1`，`page` 为 `1`，`pageSize` 为 `20`，`totalPages` 为 `1`（排除已完成项 B、标题不含 buy 的 C 以及 `ownerB` 的 D）
- **AND** `ownerA` 请求 `GET /api/todos?status=all&keyword=牛奶` 时，`items` 仅含 B，`total` 为 `1`（关键字命中 `description`）
- **AND** `ownerA` 请求 `GET /api/todos?status=completed` 时，`items` 仅含 B，`total` 为 `1`
- **AND** `ownerA` 请求 `GET /api/todos?status=active` 时，`items` 包含 A 与 C，`total` 为 `2`，不包含 B 与 D

#### S7 关键字过滤边界：空白、通配符字面量与大小写

沿用 S6 夹具：

- **WHEN** `ownerA` 请求 `GET /api/todos?keyword=%20%20%20`（原始值为 3 个空格）
- **THEN** 返回 `200`，空关键字视为未提供过滤，`items` 包含 `ownerA` 的全部 3 条待办，`total` 为 `3`
- **AND** 请求 `GET /api/todos?keyword=%25`（原始值为 `%`）时，`items` 仅含 C，`total` 为 `1`（`%` 按普通字符匹配，不作为通配符）
- **AND** 请求 `GET /api/todos?keyword=_` 时，`items` 为 `[]`，`total` 为 `0`（`_` 按普通字符匹配）
- **AND** 请求 `GET /api/todos?keyword=BUY` 时，`items` 仅含 A（ASCII 字母不区分大小写，且排除 `ownerB` 的 D）

#### S8 查看待办详情且不暴露内部字段

- **WHEN** `ownerA` 请求 `GET /api/todos/{A.id}`
- **THEN** 返回 `200`，响应体包含且仅包含 `id`、`title`、`description`、`dueDate`、`priority`、`completed`、`createdAt`、`updatedAt`、`completedAt` 九个字段，值与 A 一致
- **AND** 响应不包含 `ownerId`、`userId` 或任何存储内部字段，响应头包含 `Cache-Control: no-store`

#### S9 部分更新字段并清空截止日期

前置：A 为 active，`title: "Buy Milk"`，`description: "2L"`，`dueDate: "2027-01-01"`，`priority: "medium"`，`completed: false`。

- **WHEN** `ownerA` 提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "title": "  Buy Oat Milk  ", "priority": "high", "dueDate": null }`
- **THEN** 返回 `200`：`title` 为 `"Buy Oat Milk"`，`priority` 为 `"high"`，`dueDate` 为 `null`；`description` 仍为 `"2L"`，`completed` 仍为 `false`，`completedAt` 仍为 `null`
- **AND** `id` 与 `createdAt` 不变，`updatedAt` 严格晚于更新前值（注入时钟固定或推进均可，由 3.3 单调规则保证）
- **AND** 随后请求 `GET /api/todos/{A.id}` 返回上述更新后的完整记录

#### S10 标记完成与恢复未完成

前置：A 为 active，`completed: false`，`completedAt: null`。

- **WHEN** `ownerA` 提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "completed": true }`
- **THEN** 返回 `200`：`completed` 为 `true`，`completedAt` 等于本次更新后的 `updatedAt` 且不早于 `createdAt`、不晚于 `updatedAt`，`updatedAt` 严格晚于更新前值，其余字段不变
- **AND** 随后提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "completed": false }`
- **THEN** 返回 `200`：`completed` 恢复为 `false`，`completedAt` 恢复为 `null`，`title`、`description`、`dueDate`、`priority` 不变，`updatedAt` 再次严格晚于上一步值

#### S11 内容无变化更新是幂等的

前置：A 为 active 且 `title: "Buy Milk"`；B 为 completed 且 `completedAt` 非空。

- **WHEN** `ownerA` 提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "title": "Buy Milk", "completed": false }`
- **THEN** 返回 `200`，响应体与更新前完全一致，`updatedAt` 不变，不产生错误
- **AND** `ownerA` 提交 `PATCH /api/todos/{B.id}`，请求体为 `{ "completed": true }` 时，返回 `200`，`completedAt` 与 `updatedAt` 均保持原值

#### S12 删除活跃待办

- **WHEN** `ownerA` 对其活跃待办 A 提交 `DELETE /api/todos/{A.id}`
- **THEN** 返回 `204`，响应体为空
- **AND** 随后对 A 的 `GET`、`PATCH`、`DELETE` 请求均返回 `404` `TODO_NOT_FOUND`
- **AND** `ownerA` 的列表不再包含 A，`total` 相应减 1，其他待办不受影响

#### S13 删除已完成待办

- **WHEN** `ownerA` 对其已完成待办 B 提交 `DELETE /api/todos/{B.id}`
- **THEN** 返回 `204`，响应体为空
- **AND** 随后对 B 的 `GET`、`PATCH`、`DELETE` 请求均返回 `404` `TODO_NOT_FOUND`
- **AND** `ownerA` 的 `GET /api/todos?status=completed` 结果不再包含 B，其他待办及其完成状态不受影响

#### S14 请求体大小上界：恰好 16384 字节可通过

- **WHEN** `ownerA` 提交 `POST /api/todos`，`Content-Type: application/json`，请求体为合法 JSON `{ "title": "边界可接受" }` 并在末尾追加空格，使整体 UTF-8 字节数恰好为 `16384`
- **THEN** 返回 `201`，成功创建待办，`title` 为 `"边界可接受"`
- **AND** `ownerA` 对已有待办 A 提交 `PATCH /api/todos/{A.id}`，同样构造恰好 `16384` 字节的合法 JSON 请求体（如 `{ "title": "边界更新" }` 加尾随空格）时返回 `200`，`title` 更新为 `"边界更新"`

#### S15 并发操作：不同字段不丢失、状态不撕裂

前置：`ownerA` 有 A1（`title: "Old"`、`priority: "low"`、`completed: false`）、A2（active）、A3（active）；记录各自初始 `updatedAt`。

- **WHEN** `ownerA` 并发提交 A1 的 `PATCH { "title": "并发标题" }` 与 `PATCH { "priority": "high" }`
- **THEN** 两个响应均为 `200`；A1 最终 `title` 为 `"并发标题"` 且 `priority` 为 `"high"`（不同字段并发不丢失），其他字段不变，`updatedAt` 严格晚于初始值
- **AND** 对 A2 并发提交 `PATCH { "completed": true }` 与 `PATCH { "completed": false }` 时，两个响应均为 `200`（无变化者按幂等返回）；最终状态满足：要么 `completed=false` 且 `completedAt=null`，要么 `completed=true` 且 `completedAt` 非空并满足 `createdAt <= completedAt <= updatedAt`；`updatedAt` 严格晚于初始值，不存在撕裂状态
- **AND** 对 A3 并发提交 `PATCH { "title": "待删除" }` 与 `DELETE /api/todos/{A3.id}` 时，`DELETE` 返回 `204`，`PATCH` 返回 `200` 或 `404 TODO_NOT_FOUND`；最终 A3 不存在，之后对 A3 的 `GET`/`PATCH`/`DELETE` 均返回 `404`，列表与 `total` 不包含 A3
- **AND** 在分页读取 A1 所属列表期间并发创建/删除记录（由测试屏障控制交错）时，每个列表响应的 `items`、`page`、`pageSize`、`total`、`totalPages` 相互自洽并符合当前过滤/分页公式；不要求跨请求的快照一致，所有请求结束后的下一次列表反映最终数据

#### S16 `POST` 幂等键：重放、并发去重与过期

前置：`ownerA` 初始列表 `total` 为 `N`。

- **WHEN** `ownerA` 提交 `POST /api/todos`，携带 `Idempotency-Key: key-0001`，请求体为 `{ "title": "幂等任务" }`
- **THEN** 返回 `201` 响应 R1，`id` 为 `X`，列表 `total` 为 `N+1`
- **AND** 以同 key 重放相同请求体，以及语义等价请求体 `{ "title": "幂等任务", "description": "", "dueDate": null, "priority": "medium" }` 时，均返回 `201` 且响应体与 R1 完全一致（同一 `id`、`createdAt`、`updatedAt`），`total` 仍为 `N+1`、不新增记录
- **AND** 以新 key `key-0002` 并发发送 2 个相同请求体的 `POST` 时，仅新增 1 条记录（`total=N+2`）；所有 `201` 响应的 `id` 相同；其余响应要么是与该 `id` 相同的 `201`，要么是 `409 IDEMPOTENCY_IN_PROGRESS`，不得出现第二个不同 `id`
- **AND** 注入时钟前进 24 小时 1 秒后，`ownerA` 以 `key-0001` 再次提交相同请求体时，原绑定已过期，作为新请求创建新记录，返回 `201` 与新 `id`

#### S17 查询参数上限边界

前置：`ownerA` 有 A（`title` 为恰好 50 个 `"k"`）、B（`title: "other"`）；`ownerB` 有 C（`title` 为 50 个 `"k"`）。

- **WHEN** `ownerA` 请求 `GET /api/todos?page=1000000&pageSize=100&keyword=<50 个 k>`
- **THEN** 返回 `200`，`page` 为 `1000000`，`pageSize` 为 `100`，`total` 为 `1`，`totalPages` 为 `1`，`items` 为 `[]`（页码合法但越界）
- **AND** 请求 `GET /api/todos?pageSize=100&keyword=<50 个 k>` 返回 `200`，`items` 为 `[A]`，`page` 为 `1`，`pageSize` 为 `100`，`total` 为 `1`，`totalPages` 为 `1`
- **AND** 请求 `GET /api/todos?page=1000000&pageSize=100` 返回 `200`，`page` 为 `1000000`，`pageSize` 为 `100`，`total` 为 `2`，`totalPages` 为 `1`，`items` 为 `[]`
- **AND** 构造原始查询串恰好为 `4096` UTF-8 字节（`keyword=` 后为 50 个 `"k"` 再加若干 `%20`，使 URL 解码并去除首尾空白后关键字仍为 50 个 `"k"`）时，返回 `200` 且 `items` 为 `[A]`、`total` 为 `1`

#### S18 历史日期、清空描述与关键字大小写边界

前置：`ownerA` 有 A（active，`title: "Read"`，`description: "ÄBC"`，`dueDate: "2027-01-01"`）。

- **WHEN** `ownerA` 提交 `POST /api/todos`，请求体为 `{ "title": "历史任务", "dueDate": "2020-01-01" }`
- **THEN** 返回 `201`，`dueDate` 保持为 `"2020-01-01"`（允许历史日期），列表 `total` 增加 1
- **AND** `ownerA` 提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "description": " \t\n " }` 时返回 `200`，`description` 归一化为 `""`，`title` 与 `dueDate` 不变，`updatedAt` 严格晚于更新前值
- **AND** 请求 `GET /api/todos?keyword=read` 时 `items` 含 A（ASCII 字母不区分大小写）；请求 `GET /api/todos?keyword=äbc` 时 `items` 不含 A（非 ASCII 字母区分大小写、按码点精确匹配）；请求 `GET /api/todos?keyword=Äbc` 时 `items` 含 A（`Ä` 精确匹配、ASCII 的 `BC` 不区分大小写）

### 2.2 异常路径

#### E1 未认证或身份无效

- **WHEN** 身份上下文缺失、无效或已失效的请求分别调用 `POST /api/todos`、`GET /api/todos`、`GET /api/todos/{todoId}`、`PATCH /api/todos/{todoId}`、`DELETE /api/todos/{todoId}`（未超过宿主未认证网关限流）
- **THEN** 五个入口均返回 `401`，响应体为 `ErrorResponse` 且 `error.code` 为 `"UNAUTHENTICATED"`，`error.message` 非空，不包含 `fieldErrors`
- **AND** 不读取或返回任何待办，不创建、修改或删除任何数据；即使请求同时带有错误请求体、错误 `Content-Type` 或超过 `16384` 字节的请求体，只要路由匹配，仍优先返回 `401`

#### E2 跨所有者、不存在、已删除或非法格式的 ID

前置：`ownerA` 拥有 A，`ownerB` 拥有 B。

- **WHEN** `ownerB` 使用 A 的 `id` 分别请求 `GET`、`PATCH`、`DELETE /api/todos/{A.id}`，或 `ownerA` 使用从未存在的 `id`、已删除待办的 `id`、以及不匹配 `todoId` 格式的字符串（如 `"bad id!"`、21 个字符、65 个字符）发起同样请求
- **THEN** 每个请求均返回 `404`，`error.code` 为 `"TODO_NOT_FOUND"`，不包含 `fieldErrors`
- **AND** 所有上述 404 响应的解析后 JSON 对象完全相同（结构、`code`、固定非空 `message` 一致，无 `fieldErrors`、无标题或所有者信息、无存在性/原因说明），`Content-Type` 均为 `application/json; charset=utf-8`
- **AND** `ownerB` 对 A 发送语法非法 JSON、错误 `Content-Type` 或实际超过 `16384` 字节请求体的 `PATCH` 请求时仍返回 `404`，不因请求校验差异泄露 A 的存在；提前返回 404 时未读取的请求体必须被有界排空或随后关闭连接
- **AND** A、B 及 `ownerA` 其他待办的所有字段（含 `updatedAt`、`completedAt`）保持不变，不创建新记录

#### E3 客户端传入所有者字段被拒绝

- **WHEN** `ownerA` 在以下位置传入 `ownerId` 或 `userId`：`POST /api/todos` 请求体、`PATCH /api/todos/{A.id}` 请求体、`GET /api/todos` 查询参数、`GET`/`PATCH`/`DELETE /api/todos/{A.id}` 的查询参数
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors` 包含对应字段名（`ownerId` 或 `userId`）且值非空，说明该字段不受支持
- **AND** 不创建或修改任何数据，所有者仍为服务端身份上下文确定的 `ownerA`
- **AND** 成功响应中的 `Todo` 与列表响应不包含 `ownerId` 或 `userId`

#### E4 创建时标题非法

- **WHEN** `ownerA` 提交 `POST /api/todos`，`title` 分别为：缺失、`""`、`"   "`、全角空格 `"　　"`、101 个 Unicode 码点（如 100 个 `"a"` + `"😀"`）、数组/数字/布尔值、`null`、包含 `"\n"`、`"\r"`、`"\t"`、控制字符 `"\u0007"`、`"\u007f"`、C1 控制字符 `"\u0085"`、零宽空格 `"\u200b"`（Cf）、双向覆盖符 `"\u202e"`（Cf）、BOM `"\ufeff"`（Cf）
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors.title` 非空且说明原因
- **AND** 不创建任何待办，`ownerA` 的列表 `total` 保持不变

#### E5 创建时可选项字段非法

- **WHEN** `ownerA` 提交合法 `title`，但分别携带以下非法字段：`description` 为 1001 个 Unicode 码点（如 1000 个 `"字"` + `"😀"`）、`description: null`、`description` 为数字/数组/布尔值、`description` 含 `"\u0000"`、`"\r"`、C1 控制字符 `"\u0085"` 或 Cf 字符 `"\u200b"`；`dueDate` 为 `"2026-02-30"`、`"2027-02-29"`、`"2026-2-3"`、`"0999-12-31"`、`"0000-01-01"`、`"10000-01-01"`、`"2026-01-01T00:00:00Z"`、`""`、`123`；`priority` 为 `"urgent"`、`"HIGH"`、`null`、`1`；`completed` 为 `true`
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors` 包含对应字段名（`description`、`dueDate`、`priority` 或 `completed`）
- **AND** 不创建任何待办，`ownerA` 的列表 `total` 保持不变
- **AND** 作为对照，以下输入校验通过并返回 `201`：`dueDate` 为 `null`、`"2028-02-29"`、`"1000-01-01"`、`"9999-12-31"`；`description` 为 `""`、`" \t\n "`（归一化为 `""`）、内部含 `\n`/`\t` 的文本；`priority` 为 `"low"`/`"medium"`/`"high"`

#### E6 请求体不是合法 JSON 对象或存在解析问题

- **WHEN** `ownerA` 以正确的 `Content-Type: application/json` 提交 `POST /api/todos` 或 `PATCH /api/todos/{A.id}`，请求体分别为：`{ "title": `（语法错误）、空请求体、`[]`、`"text"`、`null`、`123`、`true`、重复键 `{"title":"a","title":"b"}`、尾随垃圾 `{"title":"x"} {}`、UTF-8 BOM 开头的对象、非法 UTF-8 字节序列、嵌套深度超过 32 的 JSON（如 `{"title":[[[...]]]}`）
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors._request` 非空，说明请求体必须是合法、规范且无重复键的 JSON 对象
- **AND** 不创建新待办；对已有待办 A 的全部字段（含 `updatedAt`、`completedAt`）保持不变

#### E7 Content-Type 或 Content-Encoding 不受支持

- **WHEN** `ownerA` 提交 `POST /api/todos` 或 `PATCH /api/todos/{A.id}`，`Content-Type` 为 `text/plain`、`application/x-www-form-urlencoded`、缺失、`application/problem+json`、`application/json; charset=iso-8859-1`、`application/json; profile=x`，或 `Content-Type: application/json` 同时携带 `Content-Encoding: gzip`（或任何非 `identity` 编码）
- **THEN** 每个请求均返回 `415`，`error.code` 为 `"UNSUPPORTED_MEDIA_TYPE"`，`error.message` 非空，不包含 `fieldErrors`
- **AND** 不创建或修改任何数据
- **AND** 作为对照，`Content-Type` 为 `application/json`、`application/json; charset=utf-8`、`Application/JSON; Charset=UTF-8`（可带引号的 `charset="utf-8"`）且无 `Content-Encoding` 时视为合法

#### E8 请求体超过大小上限

- **WHEN** `ownerA` 以 `Content-Type: application/json` 提交 `POST /api/todos` 或 `PATCH /api/todos/{A.id}`，实际请求体 UTF-8 字节数超过 `16384`，包括：恰好 `16385` 字节的合法 JSON（用尾随空格填充）、包含多字节中文/emoji 且字节数 `16385` 的请求体、无 `Content-Length` 的 chunked 请求体、`Content-Length` 与实际字节不符的请求体、以及 1MB 的流式请求体
- **THEN** 返回 `413`，`error.code` 为 `"PAYLOAD_TOO_LARGE"`，`error.message` 非空，不包含 `fieldErrors`
- **AND** 不创建新待办；对已有待办 A 的全部字段（含 `updatedAt`、`completedAt`）保持不变
- **AND** 服务端按实际接收字节计数，在累计超过 `16384` 字节后立即停止读取（最多再读取一个传输块），不得完整读取或缓冲 1MB 请求体；随后关闭连接或在有界字节内排空

#### E9 创建/更新包含只读字段、未知字段或 PATCH 为空

- **WHEN** `ownerA` 在 `POST /api/todos` 合法 `title` 之外分别携带 `id`、`createdAt`、`updatedAt`、`completedAt`、`completed`、`ownerId`、`userId`、`due_date`、`page_size`、`extraField`；或对已有待办 A 提交 `PATCH /api/todos/{A.id}`，请求体分别为 `{}`、`{ "id": "x" }`、`{ "createdAt": "2026-01-01T00:00:00.000Z" }`、`{ "updatedAt": "2026-01-01T00:00:00.000Z" }`、`{ "completedAt": "2026-01-01T00:00:00.000Z" }`、`{ "ownerId": "ownerB" }`、`{ "userId": "ownerB" }`、`{ "due_date": "2027-01-01" }`、`{ "page_size": 10 }`、`{ "extraField": 1 }`
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`；`{}` 的 `fieldErrors._request` 非空，其余请求的 `fieldErrors` 包含对应只读/禁止/未知字段名（`due_date`、`page_size` 按请求原样回显）
- **AND** 创建请求不新增待办；更新请求中 A 的所有字段保持不变，`updatedAt` 不刷新

#### E10 PATCH 字段值非法且更新具有原子性

- **WHEN** `ownerA` 对已有待办 A 提交 `PATCH /api/todos/{A.id}`，请求体分别覆盖以下非法情况：`title` 为 `"合法标题"` 且 `priority` 为 `"urgent"`；`title` 为纯空白 `"   "`、101 个 Unicode 码点、`null`、数字、数组、布尔值、含换行/控制字符/Cf 字符；`description` 为 1001 个 Unicode 码点、`null`、数字、数组、布尔值、含 NUL/CR/C1/Cf 字符；`dueDate` 为 `"2026-02-30"`、`""`、`"0999-12-31"`、`"10000-01-01"`、数字；`priority` 为 `"HIGH"`、`"urgent"`、`null`、`1`；`completed` 为 `"true"`、`1`、`0`、`null`；以及多字段同时非法 `{ "title": "   ", "priority": "urgent", "dueDate": "2026-02-30" }`、混合未知与非法字段 `{ "due_date": "x", "priority": "urgent" }`
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors` 包含所有非法字段；合法字段不出现在错误字段中；三字段非法示例的解析后 `fieldErrors` 键集合恰为 `{ "title", "priority", "dueDate" }`；混合示例同时包含原样回显的 `due_date` 与规范字段 `priority`
- **AND** 所有字段都不生效（包括同一请求中合法的 `title`），A 的全部字段与 `updatedAt`、`completedAt` 保持不变

#### E11 列表查询参数非法

- **WHEN** `ownerA` 请求 `GET /api/todos`，查询参数分别为：`status=done` 或 `status=ACTIVE`；`page=0`、`-1`、`1.5`、`abc`、`1000001`、`01`、`+1`、`""`、`%201`；`pageSize=0`、`101`、`abc`、`1.5`、`01`、`""`；`keyword` 去除首尾空白后为 51 个 Unicode 码点；未知参数 `userId=ownerB`、`ownerId=ownerB`、`page_size=10`、`sort=title`、`dueDate=2027-01-01`；重复参数 `page=1&page=2`；以及非法百分号编码/非法 UTF-8 的查询值（如 `keyword=%ZZ`、`keyword=%FF`）
- **THEN** 每个请求均按下列规则返回 `400` `INVALID_REQUEST`：已知字段非法、未知参数、`dueDate`、重复的 `page` 在 `fieldErrors` 中使用对应的规范字段名或请求原始名称（`status`、`page`、`pageSize`、`keyword`、`userId`、`ownerId`、`page_size`、`sort`、`dueDate`、`page`）；非法百分号编码/非法 UTF-8 的 `fieldErrors._request` 非空
- **AND** 不返回部分列表数据，不读取或修改任何待办
- **AND** 以下情况不是错误：`keyword` 缺失或去除首尾空白后为空（视为未过滤）；`page` 大于 `totalPages` 但为合法正整数（返回 `200` 空页）；`page`、`pageSize`、`keyword` 取到 3.6 规定的合法上限（见 S17）；`dueDate` 不是 `GET /api/todos` 的查询参数，出现即按未知参数返回 `400`

#### E12 未预期的服务器或存储异常

- **WHEN** 通过故障注入或测试替身分别模拟以下未预期失败：创建/更新/删除遇到存储写入或提交失败、所有权定位读取失败、分页计数查询失败、分页取数查询失败、详情读取失败、提交结果未知
- **THEN** 五个入口均返回 `500`，`error.code` 为 `"INTERNAL_ERROR"`，`error.message` 为统一的非空通用提示，不包含堆栈、SQL、表名、文件路径、`ownerId`/`userId`、`title`/`description`，不包含 `fieldErrors`
- **AND** 失败请求不产生部分写入或脏数据，已有待办保持原状；创建失败不新增记录；删除失败保留原记录；更新失败全部字段（含 `updatedAt`、`completedAt`）不变
- **AND** 读取失败时返回上述 `500` 错误，不伪装成 `200` 空列表或空详情
- **AND** 提交结果未知时服务端不得返回 `2xx`；携带相同 `Idempotency-Key` 的重试最终只能产生至多一条已提交记录（见 3.11）
- **AND** 服务端错误日志包含可关联的 `requestId`、路由模板、状态码与错误码，但不包含请求体、`title`、`description`、`ownerId`/`userId`、Cookie/令牌/Authorization 头；测试通过日志捕获验证脱敏

#### E13 错误判定顺序与边界组合

- **WHEN** 依次构造以下组合：`ownerA` 无有效身份且 `POST` 携带错误 `Content-Type` 与 1MB 请求体；`ownerB` 对 A 的 `PATCH` 携带错误 `Content-Type`、1MB 请求体与非法 JSON；`ownerA` 对自有 A 的 `PATCH` 同时携带错误 `Content-Type`、1MB 请求体与非法 JSON；`ownerA` 对自有 A 的 `PATCH` 使用合法 `Content-Type` 且请求体为 `16385` 字节的非法 JSON；`ownerA` 对自有 A 的 `PATCH` 使用合法 `Content-Type`、小于 `16384` 字节的非法 JSON；`ownerA` 的 `POST` 使用合法 `Content-Type`、小体积 JSON 但缺少 `title`；`ownerA` 在已达到写限流时提交非法 `POST`；`ownerA` 在已达到配额时提交非法 `POST`（`title: ""`）
- **THEN** 上述请求依次返回：`401 UNAUTHENTICATED`；`404 TODO_NOT_FOUND`；`415 UNSUPPORTED_MEDIA_TYPE`；`413 PAYLOAD_TOO_LARGE`；`400 INVALID_REQUEST`（`fieldErrors._request` 非空）；`400 INVALID_REQUEST`（`fieldErrors.title` 非空）；`429 RATE_LIMITED`；`400 INVALID_REQUEST`（校验先于配额判定）
- **AND** 所有请求不产生数据变更；`404` 响应符合 E2 的统一响应要求；错误结构均符合 3.7/3.8

#### E14 `Idempotency-Key` 非法、冲突与处理中

- **WHEN** `ownerA` 提交 `POST /api/todos` 且 `Idempotency-Key` 分别为：短于 8 字符、长于 128 字符、包含空格/`!`/非 ASCII 字符
- **THEN** 每个请求返回 `400` `INVALID_REQUEST`，`fieldErrors._request` 非空，不创建记录，不绑定 key
- **AND** `ownerA` 使用 `key-0001` 成功创建 R1 后，以同 key 提交不同归一化请求体（如 `{ "title": "另一个任务" }`）时返回 `409` `IDEMPOTENCY_CONFLICT`，不包含 `fieldErrors`，不新增记录，原记录 R1 不变
- **AND** `ownerB` 使用相同 key `key-0001` 提交相同请求体时，因 key 作用域按所有者隔离，返回 `201` 并为其创建独立记录，不影响 `ownerA`
- **AND** 同 key 的首个请求仍在处理且超过配置的处理中等待上限时，后续同 key 请求返回 `409` `IDEMPOTENCY_IN_PROGRESS`，不包含 `fieldErrors`，不新增记录；首个请求成功后，后续重放返回与首个成功响应相同的 `201`

#### E15 每所有者限流

- **WHEN** 测试配置写限流为每 UTC 分钟 2 次、读限流为每 UTC 分钟 2 次；同一 UTC 分钟内，`ownerA` 先发送两次非法 `POST`（`title: ""`，均返回 `400`），再发送合法 `POST`；另在同一分钟发送两次 `GET /api/todos` 后再发送第三次 `GET /api/todos`
- **THEN** 第三次写请求返回 `429` `RATE_LIMITED`，`error.message` 非空，不包含 `fieldErrors`，响应头 `Retry-After` 为 `1–60` 的整数秒；第三次写请求不创建记录
- **AND** 第三次列表读请求同样返回 `429` `RATE_LIMITED`、不含 `fieldErrors`、`Retry-After` 为 `1–60`，不读取列表数据
- **AND** `ownerB` 在同一分钟的请求不受 `ownerA` 限流影响；`GET` 详情与 `GET` 列表共享读桶，`POST`/`PATCH`/`DELETE` 共享写桶；同一资源被 `404`/`400`/`415`/`413` 拒绝的请求也计入对应桶
- **AND** 注入时钟前进到下一个 UTC 分钟后，`ownerA` 的合法请求重新被处理（`POST` 返回 `201`，`GET` 返回 `200`）

#### E16 单所有者配额上限

- **WHEN** 测试配置单所有者配额为 2；`ownerA` 有 2 条待办（A 活跃、B 已完成）；同一 UTC 分钟内先提交合法 `POST` 新待办（未达限流）、再提交非法 `POST`（`title: ""`）、随后删除 B 并再次提交合法 `POST`
- **THEN** 第一次合法 `POST` 返回 `409` `QUOTA_EXCEEDED`，不包含 `fieldErrors`，`total` 保持为 2；非法 `POST` 返回 `400`（校验先于配额）；删除 B 后合法 `POST` 返回 `201`，`total` 恢复为 2
- **AND** 当 `ownerA` 处于配额上限时，对已绑定 `Idempotency-Key` 的相同请求重放仍返回原 `201` 且不新增记录，不返回 `409`
- **AND** 当只剩 1 个配额名额时并发提交两个合法新 `POST`（不同 key 或均无 key），恰有一个返回 `201`、另一个返回 `409 QUOTA_EXCEEDED`，最终 `total` 不超过配额

#### E17 查询串上限、`fieldErrors` 上限与不安全字段名

- **WHEN** `ownerA` 请求 `GET /api/todos` 且原始查询串（`?` 之后、URL 解码前）UTF-8 字节数为 `4097`；或包含 51 个查询参数（如 `p01=1&...&p51=1`）
- **THEN** 前一种返回 `414` `URI_TOO_LONG`，`error.code` 为 `"URI_TOO_LONG"`，不包含 `fieldErrors`，不读取或修改待办；后一种返回 `400` `INVALID_REQUEST`，`fieldErrors._request` 非空，不逐个回显所有参数
- **AND** `ownerA` 提交 `POST /api/todos`，请求体含合法 `title` 与 25 个未知字段（`x01`–`x25`，均在 16384 字节内）时返回 `400`，`fieldErrors` 最多包含 20 个字段键（按字段键 ASCII 码点升序取前 20 个）并额外包含非空 `_request` 表示截断
- **AND** `ownerA` 提交 `POST /api/todos`，请求体含合法 `title` 与不安全字段名（`__proto__`、`prototype`、`constructor`、长度 65 的字段名、包含换行/控制字符的字段名）时返回 `400`，该不安全字段名不得出现在 `fieldErrors` 中，`fieldErrors._request` 非空；服务端内部不得发生原型污染，响应与日志不包含原始危险键

#### E18 路径解码、请求体位置与查询参数位置

- **WHEN** `ownerA` 以合法身份请求 `GET`、`PATCH`、`DELETE /api/todos/{segment}`，其中 `{segment}` 为 `%ZZ`、`%FF`、`%2F`、`%5C` 或一次解码后不匹配 ID 格式的其他编码段
- **THEN** 均返回 `404` `TODO_NOT_FOUND`（先按路径模板匹配，再解码一次，再按所有者作用域解析），不包含 `fieldErrors`，不创建、修改或删除数据，不因编码差异返回 `400`/`405`
- **AND** `ownerA` 在 `POST /api/todos?foo=bar`、`PATCH /api/todos/{A.id}?foo=bar`、`DELETE /api/todos/{A.id}?foo=bar`、`GET /api/todos/{A.id}?foo=bar` 中携带任意查询参数时，均返回 `400` `INVALID_REQUEST`，`fieldErrors.foo` 非空，且无数据变更
- **AND** `ownerA` 对 `GET /api/todos`、`GET /api/todos/{A.id}` 携带非空请求体（即使 `Content-Type` 不是 `application/json`）时忽略请求体，返回与无请求体时相同的 `200` 结果；对 `DELETE /api/todos/{A.id}` 携带非空请求体且不提供 `Content-Type` 时仍返回 `204` 并删除 A；空查询串（单独 `?`）与无查询串等价

#### E19 未知路由与未支持方法

- **WHEN** 无论是否携带有效身份，请求 `GET /api/not-a-route`、`GET /api/todos/{A.id}/extra`、`GET /api/todos/`（尾随斜杠不自动重定向）；以及 `ownerA` 请求 `PUT /api/todos`、`DELETE /api/todos`、`POST /api/todos/{A.id}`、`PUT /api/todos/{A.id}`、`HEAD /api/todos`、`OPTIONS /api/todos`
- **THEN** 未匹配路径均返回 `404`，`error.code` 为 `"ROUTE_NOT_FOUND"`，不包含 `fieldErrors`，不访问待办数据
- **AND** 已匹配路径但方法不支持时返回 `405`，`error.code` 为 `"METHOD_NOT_ALLOWED"`，不包含 `fieldErrors`，响应头 `Allow` 对 `/api/todos` 为 `GET, POST`、对 `/api/todos/{todoId}` 为 `GET, PATCH, DELETE`，不修改数据

---

## 3. 数据结构

### 3.1 通用约定

- **命名**：所有请求体字段、查询参数、路径参数、响应字段、错误字段均使用小写开头的 **camelCase**，例如 `dueDate`、`pageSize`、`totalPages`、`completedAt`、`fieldErrors`、`todoId`；不使用 `snake_case` 别名。错误码值（如 `TODO_NOT_FOUND`）和枚举值（如 `"completed"`）不属于字段名。HTTP 头 `Idempotency-Key`、`Retry-After`、`Allow` 按 HTTP 约定命名，不属于 JSON 字段，不适用 camelCase 规则。
- **字符串长度与 Unicode**：长度一律按 Unicode 码点计数（去除首尾 White_Space 后），不按 UTF-8 字节或 UTF-16 代码单元计数；首尾空白按 Unicode White_Space 去除。禁止字符（`Cc`/`Cf`，`description` 的 `\n`/`\t` 白名单除外）规则在去除首尾 White_Space 之前对原始输入检查，因此首尾的换行/制表符/控制字符也不能借归一化绕过。**不做任何 Unicode 规范化**（不执行 NFC、NFD、NFKC、NFKD），按码点原样保存与匹配；字符集限制见 3.3。
- **请求体解析（`POST`/`PATCH`）**：
  - `Content-Type`：媒体类型与参数名不区分大小写，仅接受 `application/json`；允许且仅允许一个可选的 `charset` 参数，其值不区分大小写且必须为 `utf-8`（可带双引号）；缺失、其他媒体类型、重复 `charset`、其他参数或其他 charset → `415 UNSUPPORTED_MEDIA_TYPE`。
  - `Content-Encoding`：仅允许缺失或 `identity`（不区分大小写）；其他值或组合 → `415 UNSUPPORTED_MEDIA_TYPE`，服务端不执行解压。
  - 请求体大小：按实际接收的字节流（传输编码解码后）计数，上限 `16384` 字节（含恰好 `16384`）；超过即返回 `413` 并立即停止读取，不依赖 `Content-Length`，必须正确处理缺失/不实 `Content-Length` 与 chunked 传输；未读取完的请求体按 3.9 排空或关闭连接。
  - 编码与 JSON：请求体必须是合法 UTF-8（BOM `U+FEFF` 不接受）、合法 RFC 8259 JSON、顶层为对象，且不得有重复键、尾随非空白字符或超过 32 层的嵌套；违反任一项 → `400 INVALID_REQUEST` 且 `fieldErrors._request` 非空，不进入字段校验。
  - `POST`/`PATCH` 请求体中的未知字段、只读字段、`snake_case` 字段、`ownerId`/`userId` 一律返回 `400 INVALID_REQUEST`，不静默忽略；`GET`/`DELETE` 不解析请求体，携带时按 3.9 忽略；服务端/网关对任何未读取请求体的丢弃或排空必须设置大小上限，不得无限缓冲。
- **查询串解析（`GET /api/todos` 及各入口的查询参数检查）**：原始查询串（`?` 之后、URL 解码前）UTF-8 字节数上限 `4096`，超过 → `414 URI_TOO_LONG`；按 `&` 分隔的参数个数上限 `50`，超过 → `400 INVALID_REQUEST` 且 `fieldErrors._request` 非空；参数名与值按 RFC 3986 百分号解码一次，`+` 按字面 `+` 处理（不等于空格）；非法百分号转义或解码后非 UTF-8 → `400 INVALID_REQUEST` 且 `fieldErrors._request` 非空。
- **时间**：服务端必须使用可注入的 UTC 毫秒时钟。`createdAt`、`updatedAt`、`completedAt` 为服务端生成的 UTC ISO 8601 字符串，格式 `YYYY-MM-DDTHH:mm:ss.SSSZ`（如 `2026-12-31T10:00:00.000Z`）；客户端不可写入。实际状态变化时 `updatedAt = max(now, 旧 updatedAt + 1ms)`（保证严格递增）；无变化时保持不变。`dueDate` 是仅日期字符串 `YYYY-MM-DD`，不做时区换算。
- **ID**：`id` 为服务端使用密码学安全随机数（CSPRNG）生成的不透明字符串，至少 128 bit 熵（如 UUIDv4 或 16 字节随机数的 base64url 编码），长度 22–64，匹配 `^[A-Za-z0-9_-]{22,64}$`，全局唯一、URL 安全、不可变、不可预测且不按时间/序号单调；不使用自增整数。插入发生 ID 冲突时重试（最多 3 次），仍失败返回 `500 INTERNAL_ERROR` 且不得覆盖已有记录；已删除记录的 ID 永不复用。路径参数 `todoId` 按 3.9 路由分段后解码一次再校验格式；格式不合法、解码失败、不存在、已删除或不属于当前所有者的 `todoId` 均按 `404 TODO_NOT_FOUND` 处理。`id` 的排序比较采用 ASCII 字节序、区分大小写。
- **内部所有者字段**：持久化记录含内部字段 `ownerId`（camelCase），用于强制单用户私有隔离；`ownerId` 仅由服务端身份上下文写入，不出现在任何成功响应、列表响应或错误响应中（因请求非法携带 `ownerId` 时仅将其作为 `fieldErrors` 字段名回显）。
- **响应格式**：JSON 响应 `Content-Type: application/json; charset=utf-8`；`DELETE` 成功时 `204` 且无响应体。所有响应（含错误响应与 `204`）必须包含 `Cache-Control: no-store`。所有非 `2xx` 响应均使用统一的 `ErrorResponse`；`429` 必须带 `Retry-After`，`405` 必须带 `Allow`。

### 3.2 接口总览

| 方法 | 路径 | 用途 | 成功状态 | 成功响应体 | 所有者要求 |
|---|---|---|---|---|---|
| `POST` | `/api/todos` | 创建待办（可带 `Idempotency-Key`） | `201` | `Todo` | 当前所有者 |
| `GET` | `/api/todos` | 查询当前所有者的待办列表 | `200` | `TodoListResponse` | 当前所有者 |
| `GET` | `/api/todos/{todoId}` | 查看单条待办 | `200` | `Todo` | 仅当前所有者的记录 |
| `PATCH` | `/api/todos/{todoId}` | 部分更新待办 | `200` | `Todo` | 仅当前所有者的记录 |
| `DELETE` | `/api/todos/{todoId}` | 硬删除待办 | `204` | 无响应体 | 仅当前所有者的记录 |

> 路径中的 `/api` 前缀可由宿主统一替换，但替换必须整体一致，不得改变资源相对路径、方法语义、字段名、状态码与错误码。
>
> 路由按区分大小写、无尾随斜杠的精确模板匹配：未匹配任何模板 → `404 ROUTE_NOT_FOUND`；路径匹配但方法不在上表 → `405 METHOD_NOT_ALLOWED` + `Allow`。路由/方法判定先于身份校验，且不访问存储；只有上表五个方法+路径组合进入身份、限流及其他校验。

### 3.3 Todo 响应对象

| 字段 | 类型 | 可空 | 约束与说明 |
|---|---|---|---|
| `id` | `string` | 否 | 服务端生成，长度 22–64，匹配 `^[A-Za-z0-9_-]{22,64}$`；CSPRNG、全局唯一、URL 安全、不可预测、不可变；客户端只读 |
| `title` | `string` | 否 | 去除首尾 White_Space 后的纯文本；长度 1–100 个 Unicode 码点；不得包含任何 Unicode `Cc` 或 `Cf` 类别字符（包括 `\r`、`\n`、`\t`、U+007F、C1 控制字符、零宽空格、双向覆盖符等）；不做 Unicode 规范化 |
| `description` | `string` | 否 | 去除首尾 White_Space 后的纯文本；长度 0–1000 个 Unicode 码点；仅允许 `\n`（U+000A）与 `\t`（U+0009）两个控制字符，不得包含其他 Unicode `Cc` 或任何 `Cf` 字符；不做 Unicode 规范化；缺省为 `""` |
| `dueDate` | `string \| null` | 是 | 合法公历日期，严格格式 `YYYY-MM-DD`，年份 `1000–9999`（含闰年校验）；仅表示日期，允许历史日期；存储语义为定长字符串，不做时区换算；缺省为 `null` |
| `priority` | `"low" \| "medium" \| "high"` | 否 | 小写枚举，区分大小写；缺省为 `"medium"` |
| `completed` | `boolean` | 否 | `true` 表示已完成，`false` 表示未完成；创建时固定为 `false`，只能通过 `PATCH` 修改 |
| `createdAt` | `string` | 否 | UTC ISO 8601 时间，服务端生成，不可变；创建时与 `updatedAt` 相等 |
| `updatedAt` | `string` | 否 | UTC ISO 8601 时间，服务端生成；仅在实际状态变化时刷新为 `max(now, 旧值 + 1ms)`，严格晚于旧值；无变化更新时保持原值 |
| `completedAt` | `string \| null` | 是 | 未完成时为 `null`；`completed` 由 `false` 变为 `true` 时设为本次更新后的 `updatedAt`；由 `true` 变为 `false` 时重置为 `null`；`completed` 未变化时保持不变 |

**派生与不变量**

- 成功返回的 `Todo` 恰好包含上表九个字段，不包含 `ownerId`、`userId` 或其他内部字段。
- `completed === false` 时 `completedAt === null`；`completed === true` 时 `completedAt` 为合法时间且满足 `createdAt <= completedAt <= updatedAt`。
- `updatedAt >= createdAt`；`id` 与 `createdAt` 创建后不可变；实际状态变化时 `updatedAt` 严格大于变化前值。
- 同一条待办的 `title` 不要求唯一，允许重复标题。

### 3.4 CreateTodoRequest（`POST /api/todos`）

`Content-Type: application/json`（按 3.1 规则），UTF-8，实际请求体最大 `16384` 字节，顶层必须为无重复键的 JSON 对象。可选请求头 `Idempotency-Key` 规则见 3.11。

| 字段 | 类型 | 必填 | 约束与语义 |
|---|---|---|---|
| `title` | `string` | 是 | 去除首尾 White_Space 后长度 1–100 个 Unicode 码点；不得为 `null`、空白或非字符串；不得包含任何 Unicode `Cc`/`Cf` 字符；不做 Unicode 规范化；服务端保存归一化后的值 |
| `description` | `string` | 否 | 缺省为 `""`；去除首尾 White_Space 后长度 0–1000 个 Unicode 码点；`null` 非法；仅允许 `\n`、`\t`，禁止其他 `Cc` 与全部 `Cf`；纯空白归一化为 `""`；不做规范化 |
| `dueDate` | `string \| null` | 否 | 省略或 `null` 均保存为 `null`；提供时必须为严格 `YYYY-MM-DD` 合法公历日期，年份 `1000–9999`；空字符串 `""` 非法 |
| `priority` | `"low" \| "medium" \| "high"` | 否 | 缺省 `"medium"`；必须为小写枚举字符串，`null`、大小写不符或其他值非法 |

- 除上表四个字段外，其他字段（包括 `id`、`completed`、`createdAt`、`updatedAt`、`completedAt`、`ownerId`、`userId`、`snake_case` 字段）一律视为不支持的字段 → `400 INVALID_REQUEST`。
- `completed` 不能由创建请求指定；服务端始终初始化为 `false`、`completedAt` 初始化为 `null`。
- 返回 `201` 时 `createdAt = updatedAt = now`（注入时钟）。

### 3.5 UpdateTodoRequest（`PATCH /api/todos/{todoId}`）

`Content-Type: application/json`（按 3.1 规则），UTF-8，实际请求体最大 `16384` 字节，顶层必须为无重复键的 JSON 对象。所有字段可选，但**至少提供一个可更新字段**；未提供的字段保持不变。

| 字段 | 类型 | 可空 | 约束与语义 |
|---|---|---|---|
| `title` | `string` | 否 | 规则同 3.4；提供时归一化后必须为 1–100 码点，并更新 `title` |
| `description` | `string` | 否 | 规则同 3.4；提供 `""` 或纯空白表示清空描述，`null` 非法 |
| `dueDate` | `string \| null` | 是 | 省略表示不变；`null` 表示清空为 `null`；字符串必须为严格 `YYYY-MM-DD`、年份 `1000–9999` 的合法公历日期 |
| `priority` | `"low" \| "medium" \| "high"` | 否 | 提供时必须为合法小写枚举，`null` 非法 |
| `completed` | `boolean` | 否 | 提供时必须为 JSON 布尔值；`"true"`、`1`、`0`、`null` 均非法；状态转换规则见 3.3 与 3.11 |

- 可更新字段集合严格限定为上表五项；`id`、`createdAt`、`updatedAt`、`completedAt`、`ownerId`、`userId` 及其他未知字段一律拒绝 → `400 INVALID_REQUEST`，对应字段写入 `fieldErrors`。
- 请求体为 `{}`（没有可更新字段）→ `400 INVALID_REQUEST`，`fieldErrors._request` 非空；仅包含只读/未知字段的非空对象逐个字段报错（不要求 `_request` 非空）。
- 更新具有原子性：任一字段校验失败则整个请求不生效，所有字段（含 `updatedAt`）保持请求前状态。
- 幂等性：若请求体归一化后的所有字段都与当前值相同（包括 `completed` 与当前值相同），返回 `200` 和当前记录，`updatedAt`、`completedAt` 不变；判定必须与写入在同一原子操作内完成（见 3.11）。

### 3.6 列表查询参数（`GET /api/todos`）

| 参数 | 类型 | 必填 | 默认值 | 约束与语义 |
|---|---|---|---|---|
| `status` | `"all" \| "active" \| "completed"` | 否 | `"all"` | 区分大小写；`active` 等价于 `completed=false`，`completed` 等价于 `completed=true`；其他值（如 `done`、`ACTIVE`）→ `400 INVALID_REQUEST` |
| `keyword` | `string` | 否 | 无过滤 | 按 3.1 解码（`+` 为字面 `+`）并去除首尾 White_Space；空白视为未提供；非空时长度 1–50 个 Unicode 码点；按字面子串匹配 `title` 或 `description`；仅对 ASCII 字母 `A–Z`/`a–z` 不区分大小写，非 ASCII 字符按码点精确匹配；不做 Unicode 规范化；`%`、`_` 按普通字符处理，不作为通配符；超长 → `400` |
| `page` | `integer` | 否 | `1` | 解码后必须匹配 `^[1-9][0-9]{0,6}$` 且值为 `1–1000000`；空值、`0`、负数、小数、前导零（如 `01`）、正号（如 `+1`）、空白、非数字、超范围 → `400 INVALID_REQUEST` |
| `pageSize` | `integer` | 否 | `20` | 解码后必须匹配 `^[1-9][0-9]{0,2}$` 且值为 `1–100`；空值、`0`、负数、小数、前导零、正号、空白、非数字、超范围 → `400 INVALID_REQUEST` |

- 查询参数名严格为上述四个 camelCase 名称；其他参数（如 `userId`、`ownerId`、`page_size`、`sort`、`dueDate`）→ `400 INVALID_REQUEST`，`fieldErrors` 使用实际收到的安全原始参数名（不安全名称按 3.7 处理）。
- 同名查询参数最多出现一次；重复出现（如 `page=1&page=2`）→ `400 INVALID_REQUEST`，已知参数在 `fieldErrors.<规范名>` 报错，未知参数按 3.7 规则报错。
- 查询串整体限制：原始字节数 `>4096` → `414 URI_TOO_LONG`；参数个数 `>50` → `400 INVALID_REQUEST` 且仅保证 `fieldErrors._request` 非空；非法百分号转义或解码后非 UTF-8 → `400 INVALID_REQUEST` 且 `fieldErrors._request` 非空。

**过滤、排序与分页规则**

1. 先按当前所有者作用域过滤，再依次应用 `status`、`keyword`，最后分页；`total` 为过滤后、分页前的当前所有者记录数。每个响应内的 `items`、`total`、`totalPages` 必须相互自洽（单请求快照）；不承诺跨请求分页快照稳定。
2. 排序固定为 `createdAt` 降序；`createdAt` 相同时按 `id` 的 ASCII 字节序降序、区分大小写（`-` 0x2D、`_` 0x5F、`A–Z`、`a–z`）；不提供客户端自定义排序。
3. `totalPages = ceil(total / pageSize)`，`total === 0` 时 `totalPages === 0`。
4. `page` 大于 `totalPages` 时仍返回 `200`，`items` 为 `[]`，其余分页字段按请求与过滤结果回显；若 `(page - 1) * pageSize >= total`，在完成计数后直接返回空页，不执行大偏移分页查询。
5. `keyword` 的大小写折叠仅作用于 ASCII 字母；存储与匹配均不进行 Unicode 规范化；`%`、`_` 必须通过转义或等价字面匹配实现，不得解释为 SQL 通配符。

### 3.7 响应结构

#### TodoListResponse（`GET /api/todos` 成功响应）

| 字段 | 类型 | 可空 | 约束与说明 |
|---|---|---|---|
| `items` | `Todo[]` | 否 | 当前页的待办数组，元素结构见 3.3；无结果时为 `[]` |
| `page` | `integer` | 否 | 回显生效的页码，默认 `1` |
| `pageSize` | `integer` | 否 | 回显生效的每页条数，默认 `20` |
| `total` | `integer` | 否 | 当前所有者满足过滤条件的总记录数，`>= 0` |
| `totalPages` | `integer` | 否 | `ceil(total / pageSize)`，`total === 0` 时为 `0` |

#### ErrorResponse（所有非 `2xx` 响应）

```json
{
  "error": {
    "code": "INVALID_REQUEST",
    "message": "请求参数不合法",
    "fieldErrors": {
      "title": "标题去除首尾空白后长度必须为 1–100 个字符"
    }
  }
}
```

| 字段 | 类型 | 必填 | 约束与说明 |
|---|---|---|---|
| `error` | `object` | 是 | 错误容器，响应顶层仅包含该字段 |
| `error.code` | `ErrorCode` 枚举字符串 | 是 | 见 3.8；前端与测试以该值为准，不依赖 `message` 文案 |
| `error.message` | `string` | 是 | 非空、面向用户的错误说明；不得包含堆栈、SQL、表名、文件路径、`ownerId`/`userId` 或敏感内部信息。所有 `TODO_NOT_FOUND` 原因必须使用同一个固定文案；所有 `INTERNAL_ERROR` 原因必须使用同一个通用固定文案 |
| `error.fieldErrors` | `Record<string, string>` | 否 | 字段级错误映射，见下方规则；无字段错误时省略该属性 |

**`fieldErrors` 规则**

- 已定义字段使用规范 camelCase 名称作为键（如 `title`、`dueDate`、`pageSize`）；合法的未知/只读/非法名称按请求原样回显（如 `due_date`、`page_size`、`extraField`），仅用于标识非法输入，不构成受支持字段。
- 原始字段名仅在其匹配 `^[A-Za-z_][A-Za-z0-9_]{0,63}$` 且不属于 `{ "__proto__", "prototype", "constructor" }` 时回显；不满足时不写入 `fieldErrors`，改为设置 `fieldErrors._request` 非空。服务端内部使用 null-prototype 对象或 Map 收集错误，禁止原型污染。
- 每个值必须为非空字符串；同一请求的所有非法字段都必须被发现并返回（受下方上限约束）；测试可通过解析后的对象比较键集合，JSON 键顺序不作要求。
- 字段键最多 20 个；存在不安全字段名、非法编码、参数个数超限、截断或其他整体请求问题时，额外允许一个 `_request` 键（因此总键数最多 21）。非法字段键超过 20 个时，按字段键 ASCII 码点升序保留前 20 个，并设置非空 `_request` 说明存在省略；测试可据此计算精确预期集合。
- 整体请求错误使用 `_request`：请求体无法解析、不是对象、为空请求体、重复键、非法 UTF-8/BOM/嵌套超限/尾随垃圾、PATCH 空对象 `{}`、查询串参数个数超过 50、非法百分号编码或非法 UTF-8、存在不安全字段名或字段错误截断。`_request` 可与字段键同时出现。
- `UNAUTHENTICATED`、`TODO_NOT_FOUND`、`ROUTE_NOT_FOUND`、`QUOTA_EXCEEDED`、`IDEMPOTENCY_CONFLICT`、`IDEMPOTENCY_IN_PROGRESS`、`PAYLOAD_TOO_LARGE`、`URI_TOO_LONG`、`UNSUPPORTED_MEDIA_TYPE`、`METHOD_NOT_ALLOWED`、`RATE_LIMITED`、`INTERNAL_ERROR` 不返回 `fieldErrors`。

### 3.8 状态码与错误码

| HTTP 状态码 | `error.code` | 触发条件 | 是否包含 `fieldErrors` |
|---|---|---|---|
| `400` | `INVALID_REQUEST` | 非法/非对象/重复键/非法编码 JSON；字段缺失、类型错误、约束不满足；未知字段、`ownerId`/`userId`、只读字段；非法/未知/重复查询参数；PATCH 空对象；非法 `Idempotency-Key` 值 | 是 |
| `401` | `UNAUTHENTICATED` | 身份上下文缺失、无效或失效 | 否 |
| `404` | `TODO_NOT_FOUND` | `todoId` 格式不合法/解码失败、不存在、已删除或不属于当前所有者（含跨所有者访问） | 否 |
| `404` | `ROUTE_NOT_FOUND` | 请求路径不匹配任何已定义路由模板 | 否 |
| `405` | `METHOD_NOT_ALLOWED` | 路径匹配但方法未定义；必须带 `Allow` 头 | 否 |
| `409` | `QUOTA_EXCEEDED` | 有效的新建请求将超过单所有者记录数上限 | 否 |
| `409` | `IDEMPOTENCY_CONFLICT` | 同所有者同路由同 `Idempotency-Key` 对应不同归一化请求体 | 否 |
| `409` | `IDEMPOTENCY_IN_PROGRESS` | 同 key 首个请求仍在处理且等待超过配置上限 | 否 |
| `413` | `PAYLOAD_TOO_LARGE` | `POST`/`PATCH` 实际请求体字节数超过 `16384` | 否 |
| `414` | `URI_TOO_LONG` | 原始查询串 UTF-8 字节数超过 `4096`（身份/单资源定位之后判定） | 否 |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | `POST`/`PATCH` 的 `Content-Type` 不符合 3.1，或 `Content-Encoding` 不受支持 | 否 |
| `429` | `RATE_LIMITED` | 超过每所有者读/写限流；必须带 `Retry-After` | 否 |
| `500` | `INTERNAL_ERROR` | 未预期的服务器或存储异常（含 ID 连续碰撞重试失败） | 否 |

### 3.9 请求判定顺序、限流与配额

**判定顺序**

1. **路由匹配**：按 3.2 模板匹配路径与方法。未定义路径 → `404 ROUTE_NOT_FOUND`；已定义路径但方法不支持 → `405 METHOD_NOT_ALLOWED` + `Allow`。此步不要求身份、不访问存储。
2. **身份**：对五个已定义操作校验宿主身份上下文；缺失/无效/失效 → `401 UNAUTHENTICATED`（优先于之后所有校验）。
3. **每所有者限流**：按当前所有者与读/写桶判定；超限 → `429 RATE_LIMITED` + `Retry-After`，不访问数据、不修改数据。限流判定先于单资源 404 与请求体校验。
4. **单资源定位**（`GET`/`PATCH`/`DELETE /api/todos/{todoId}`）：按 `(ownerId, todoId)` 查询，`todoId` 非法/不存在/已删除/不属于当前所有者 → `404 TODO_NOT_FOUND`；此步先于查询串校验、`Content-Type`、请求体读取与字段校验。
5. **查询串上限**：原始查询串 UTF-8 字节数 `>4096` → `414 URI_TOO_LONG`（身份、限流及单资源定位之后）。
6. **媒体类型与大小**（仅 `POST`/`PATCH`）：`Content-Type`/`Content-Encoding` 不合规 → `415`；实际请求体超过 `16384` 字节 → `413`（先 `415` 后 `413`）。
7. **语义校验**：查询参数（`GET /api/todos` 的过滤参数、其他入口的任意查询参数）、`POST`/`PATCH` 请求体解析与字段校验、PATCH 空对象、`Idempotency-Key` 格式校验等 → `400 INVALID_REQUEST`，按 3.7 汇总全部错误并应用上限；不产生数据变更。`GET`/`DELETE` 忽略请求体。
8. **`POST` 幂等与配额**：校验通过后依次执行幂等键查找/冲突判定（`409 IDEMPOTENCY_CONFLICT` / `409 IDEMPOTENCY_IN_PROGRESS` 或重放原 `201`）与配额判定（`409 QUOTA_EXCEEDED`），再原子创建（见 3.11/3.12）。
9. **PATCH/DELETE**：在单记录原子操作中完成无变化判定、状态转换、写入与删除；无额外冲突状态码。

各入口的有效顺序归纳：`POST` 为 路由 → 401 → 429 → 414 → 415 → 413 → 400 → 幂等/配额 409 → 201；`GET /api/todos` 为 路由 → 401 → 429 → 414 → 400 → 200；`GET/PATCH/DELETE /api/todos/{todoId}` 为 路由 → 401 → 429 → 404(TODO) → 414 →（PATCH 为 415 → 413）→ 400 → 200/204。

**限流**

- 按所有者分桶：写桶覆盖 `POST`/`PATCH`/`DELETE`，默认 `30` 次/所有者/UTC 分钟；读桶覆盖 `GET` 列表与详情，默认 `120` 次/所有者/UTC 分钟。
- 采用固定窗口，窗口为 UTC 整分钟 `[hh:mm:00.000, hh:mm:59.999]`；同一所有者的所有已认证请求（包括 `400`/`404`/`409`/`413`/`415`/幂等重放及成功请求）均计入对应桶；被 `429` 拒绝的请求不再计入。读/写桶独立，超限响应不得有数据副作用。
- `Retry-After` 为到下一个 UTC 整分钟的向上取整秒数，整数 `1–60`。
- 阈值必须可配置为有限正整数（建议配置范围：写 `1–10000`、读 `1–100000`）；生产不得关闭或设为无限，测试可调小以验证。宿主/网关必须对未认证流量按来源 IP 实施限流（建议默认 `300` 次/分钟，且使用相同的 `429 RATE_LIMITED` 结构与 `Retry-After` 契约），该配置作为部署基线记录。

**配额**

- 单个所有者最多保留 `10000` 条待办（活跃 + 已完成；硬删除后不计入），该上限可配置为有限正整数（`1–1000000`），生产不得无限；默认 `10000` 用于 4.6 性能基准。
- 有效的新建请求在计数达到上限时返回 `409 QUOTA_EXCEEDED`（`fieldErrors` 省略）；字段/请求校验 `400` 先于配额判定；删除可释放名额；已绑定 `Idempotency-Key` 的重放不新建记录，不受配额阻塞。
- 配额检查与插入必须原子，保证并发新建不会超过上限（见 3.11/3.12）。

**原子性**

- 任何非 `2xx` 响应都不得产生数据变更；更新/删除失败时原记录及其版本字段保持不变；错误响应本身不得触发缓存（`Cache-Control: no-store`）。
- 任何在读取完整请求体前返回的响应（包括 `401`/`429`/`404`/`414`/`415` 等），若请求体尚未读取完，服务端必须在有界字节内排空或随后关闭连接，不得完整缓冲该请求体；`GET`/`DELETE` 携带的请求体同样忽略且读取/丢弃必须有上限。

### 3.10 安全、身份、CSRF 与日志基线

- **身份来源**：模块只信任宿主在请求作用域注入的已认证身份上下文，并据此解析 `ownerId`；不得从请求体、查询参数、路径、Cookie 内容或自定义头直接推导所有者。无法解析、无效或已失效的身份上下文一律按 `401 UNAUTHENTICATED` 处理。
- **本地单用户模式**：若宿主提供本地免登录模式，只能作为宿主适配层的身份解析策略，且服务仅监听 loopback 并拒绝非回环来源；对模块而言仍必须表现为有效身份上下文，适配失败/无上下文仍按 `401` 处理。该模式不得放宽任何所有权、校验、限流或配额规则；非回环部署必须启用真实认证与 HTTPS。
- **CSRF 与 CORS**：若宿主使用 Cookie/Session 认证，宿主必须对 `POST`/`PATCH`/`DELETE` 强制 CSRF 防护（校验 `Origin`/`Referer` 或要求 CSRF Token）并设置 `SameSite` Cookie；跨站状态变更请求必须在进入模块前被宿主拒绝（`403`）且无副作用。启用跨域时 CORS 必须使用显式来源白名单，禁止 `Access-Control-Allow-Origin: *` 与凭据组合。模块不签发令牌；这些要求作为宿主集成验收项（见 4.1.7）。
- **响应与错误最小化**：所有响应 `Cache-Control: no-store`；任何成功或错误响应均不得包含 `ownerId`/`userId` 的值、内部存储字段、堆栈、SQL、表名、文件路径或令牌；`TODO_NOT_FOUND` 的各类原因使用同一固定响应；`500` 不透露内部原因。
- **日志**：服务端日志可记录 `requestId`、路由模板、方法、状态码、`error.code` 与耗时；不得记录请求体、`title`、`description`、`ownerId`/`userId`、Cookie、令牌或 `Authorization` 头；错误日志同样遵守脱敏要求。

### 3.11 并发、幂等与原子性

- **单记录原子性**：每条记录的创建、更新、删除在存储层以 `(ownerId, id)` 为条件原子执行（单语句或事务），同一请求内的字段修改、`completed`/`completedAt`/`updatedAt` 转换一起生效或一起回滚。不得用无条件的读-改-写覆盖整条记录。
- **并发语义**：同一记录的并发写按存储提交顺序线性化；不同字段的并发 `PATCH` 都必须保留（只更新请求中出现的字段）；同一字段并发更新时最后提交者生效（LWW），不返回并发冲突错误；无变化判定与状态转换必须在同一原子操作内基于提交前的当前记录计算；`updatedAt` 按 3.3 单调规则严格递增，保证并发/同毫秒变更可观察。
- **删除竞争**：`PATCH` 与 `DELETE` 并发时，删除先提交则 `PATCH` 返回 `404 TODO_NOT_FOUND`；更新先提交则 `PATCH` 返回 `200` 后记录被删除；最终记录均不存在，不得留下部分字段或半删除状态。
- **列表一致性**：每个列表请求返回一致的请求内快照（`items`、`total`、`totalPages`、分页字段相互自洽）；不承诺跨请求分页快照或游标稳定性；期间发生并发创建/删除时，客户端应重新从第 1 页读取以获得一致视图。
- **配额原子性**：配额检查（当前所有者记录数）与插入必须在同一事务/串行化范围内完成，保证并发新建不超配额。
- **`POST` 幂等键**：
  - 可选请求头 `Idempotency-Key`；仅在 `POST /api/todos` 识别；提供时必须匹配 `^[A-Za-z0-9_-]{8,128}$`，否则 `400 INVALID_REQUEST` 且 `fieldErrors._request` 非空，不创建记录、不绑定 key；其他方法忽略该头。
  - 作用域为 `(ownerId, POST /api/todos, Idempotency-Key)`，不同所有者可使用相同 key 互不影响；只有返回 `201` 的成功创建会绑定 key 并保存完整响应，保存时长自首次成功响应起 `24` 小时，过期后视为新 key；失败响应不绑定 key。
  - 指纹为“校验并归一化后的 `POST` 请求体”（应用默认值：`description: ""`、`dueDate: null`、`priority: "medium"`；JSON 键顺序与语义等价输入视为相同）。绑定存在时：相同指纹返回与首次完全相同的 `201` 状态与响应体，不新增记录；不同指纹返回 `409 IDEMPOTENCY_CONFLICT`，不新增记录、不改变原记录。
  - 相同 key 并发到达时，最多一个请求执行创建；其余请求等待首个请求结果并返回相同的首次响应，若超过可配置的处理中等待上限则返回 `409 IDEMPOTENCY_IN_PROGRESS`，不新增记录；等待上限必须为有限正毫秒数且可配置用于测试。已达配额时，已绑定 key 的相同指纹重放仍返回首次 `201`，不受配额阻塞。
  - 幂等记录与创建操作必须原子绑定：不得出现“记录已创建但 key 未绑定”或“key 已绑定但响应对应的记录不存在”的状态；提交结果未知时重试按上述规则最终至多产生一条记录。

### 3.12 持久化、索引与性能约束

本节定义逻辑持久化契约（具体数据库/类型由技术设计落地，但必须满足以下约束）：

| 逻辑字段 | 约束 |
|---|---|
| `id` | 主键/唯一，非空，ASCII 22–64，二进制或等价区分大小写排序规则，创建后不可变 |
| `ownerId` | 非空、不可变，参与所有读写查询的所有者过滤 |
| `title` | 非空，最多 100 个 Unicode 码点（utf8mb4 或等价完整 Unicode 编码），应用层执行 Cc/Cf 校验 |
| `description` | 非空，默认 `""`，最多 1000 个 Unicode 码点，应用层执行控制字符校验 |
| `dueDate` | 可空，规范 `YYYY-MM-DD` 定长字符串（`CHAR(10)` 或等价），不依赖数据库 `DATE` 类型范围 |
| `priority` | 非空，仅允许 `low`/`medium`/`high` 且由应用与存储约束保证 |
| `completed` | 非空布尔，默认 `false` |
| `createdAt`/`updatedAt` | 非空，UTC 毫秒精度时间，`updatedAt` 按 3.3 单调递增 |
| `completedAt` | 可空；`completed=false` 时为空，`completed=true` 时非空且满足 `createdAt <= completedAt <= updatedAt` |

- **必需索引**：至少建立 `(ownerId, createdAt DESC, id DESC)` 与 `(ownerId, completed, createdAt DESC, id DESC)` 两个复合索引；主键/唯一索引 `id` 使用区分大小写的二进制排序规则。索引列顺序必须支持默认列表与状态过滤列表的排序，不得在查询后过滤其他所有者的数据。
- **查询约束**：所有业务查询必须带 `ownerId = 当前所有者` 条件，禁止先读取再在应用层按所有者过滤；列表请求的存储查询次数不超过 2 次（一次计数 + 一次取页，使用窗口函数可为 1 次），且不得出现按行二次查询（N+1）；详情读取不超过 1 次存储查询；`keyword` 匹配在所有者范围内执行，`%`/`_` 按字面处理，ASCII 大小写折叠不得借助会把非 ASCII 字符折叠的大小写规则或非二进制排序规则（必要时在应用层按码点过滤）；列表 `total` 计数使用所有者索引，`(page - 1) * pageSize >= total` 时只计数并返回空页，不执行大偏移取数。
- **幂等键存储**：持久化至少包含所有者、路由、`Idempotency-Key`、请求指纹、首次响应状态与响应体、创建/过期时间；`(ownerId, route, key)` 唯一，创建记录与写入幂等记录在同一事务内完成；过期记录可按策略清理，清理不得影响已存在待办。
- **ID 冲突**：插入遇到主键/唯一键冲突时重试生成新 ID（最多 3 次），重试仍失败返回 `500 INTERNAL_ERROR` 且不覆盖已有记录；不得使用 `ON CONFLICT DO UPDATE` 等覆盖写。
- **配额一致性**：计数与插入的并发安全由事务隔离/约束或等价串行化机制保证，配额以所有待办记录总数计。

---

## 4. 验收标准

> 所有条目均为验收门槛，全部勾选并通过自动化验证后，Todo 模块才可视为完成。括号中的 `S*` / `E*` 对应第 2 节场景编号；未列编号的条目也必须有对应自动化测试。

### 4.1 模块边界与单用户私有

- [ ] **4.1.1** 仅实现 3.2 节列出的 5 个方法+路径入口，每个入口要求有效所有者身份，不提供公开、共享或批量入口；未知路径返回 `404 ROUTE_NOT_FOUND`，已定义路径的未支持方法返回 `405 METHOD_NOT_ALLOWED` + 准确 `Allow` 头（`E19`）。
- [ ] **4.1.2** 所有新增、查询、列表统计、更新、删除均限定在服务端身份确定的当前所有者范围内；`S3`、`S6` 中 `ownerB` 的数据不会出现在 `ownerA` 的结果或统计中。
- [ ] **4.1.3** 跨所有者、不存在、已删除或格式不合法的 `todoId` 对 `GET`/`PATCH`/`DELETE` 均返回相同的 `404 TODO_NOT_FOUND`，解析后的完整响应对象一致，不泄露资源存在性、标题或所有者，原数据不变（`E2`、`S12`、`S13`）。
- [ ] **4.1.4** `POST`/`PATCH` 请求体或五个入口的查询参数中出现 `ownerId` 或 `userId` 一律返回 `400 INVALID_REQUEST` 并包含对应 `fieldErrors`；成功响应不含所有者字段（`E3`、`E9`、`S8`）。
- [ ] **4.1.5** 身份缺失、无效或失效时，5 个入口均返回 `401 UNAUTHENTICATED` 且无任何读写副作用；错误请求体/`Content-Type`/大小不改变 401 优先级（`E1`、`E13`）。
- [ ] **4.1.6** 删除为硬删除，活跃与已完成待办均可删除；删除后列表、统计与详情立即不可见，重复访问已删除记录返回 `404`；不存在软删除、恢复、批量或额外路由（`S12`、`S13`、`E19`）。
- [ ] **4.1.7** 安全基线可验证：所有者只来自宿主认证上下文；若实现本地免登录适配，则仅监听 loopback 且身份解析失败仍返回 `401`；所有响应带 `Cache-Control: no-store` 且不含所有者值/内部字段；若宿主使用 Cookie 会话，集成测试验证缺少 CSRF 凭据的跨站状态变更被宿主拒绝（`403`）且无副作用，CORS 不使用 `*` 与凭据组合（`E1`、`E3`、`S8`）。

### 4.2 camelCase 契约与数据结构

- [ ] **4.2.1** 3.3–3.7 规定的请求体字段、查询参数、路径参数、成功/错误响应字段均为 camelCase；`pageSize`、`totalPages`、`dueDate`、`priority`、`completedAt`、`fieldErrors`、`todoId` 拼写与第 3 节完全一致；成功响应不出现任何 `snake_case` 字段；HTTP 头名称按 HTTP 约定且不当作 JSON 字段校验。
- [ ] **4.2.2** 未知字段或 `snake_case` 别名（如 `page_size`、`due_date`）不被静默忽略，返回 `400 INVALID_REQUEST`，安全的原始字段名在 `fieldErrors` 中回显（`E9`、`E11`、`E17`）；该回显键仅标识非法输入。
- [ ] **4.2.3** 成功返回的 `Todo` 恰好包含 3.3 节九个字段；默认值、可空性与类型正确：`description` 缺省 `""`、`dueDate` 缺省 `null`、`priority` 缺省 `"medium"`、`completed` 缺省 `false`、`completedAt` 缺省 `null`，时间为 UTC ISO 8601 格式 `YYYY-MM-DDTHH:mm:ss.SSSZ`，`dueDate` 为合法 `YYYY-MM-DD`（`S1`、`S2`、`S8`、`S18`）。
- [ ] **4.2.4** 标题与描述按 Unicode 码点计数并在存储前去除首尾 White_Space：`title` 1–100、`description` 0–1000；100/1000 个码点（指定 99 个 `a` + `😀`、999 个 `字` + `😀`）可通过，101/1001 拒绝；标题纯空白、仅零宽字符、含 Cc/Cf（`\n`、`\r`、`\t`、U+0007、U+007F、U+0085、U+200B、U+202E、FEFF）均被拒绝；描述内部 `\n`/`\t` 可通过，NUL/CR/C1/Cf 被拒绝；存储与匹配不做 NFC/NFD/NFKC 规范化，NFC/NFD 等价输入不视为同一字符串（`S2`、`S18`、`E4`、`E5`、`E10`）。
- [ ] **4.2.5** `dueDate` 严格校验公历日期与闰年、年份范围 `1000–9999`：`"2028-02-29"`、`"1000-01-01"`、`"9999-12-31"`、过去日期 `"2020-01-01"` 合法；`"2026-02-30"`、`"2027-02-29"`、`"2026-2-3"`、`"0999-12-31"`、`"0000-01-01"`、`"10000-01-01"`、带时间部分或空串非法；`null` 仅用于省略或清空（`S2`、`S9`、`S18`、`E5`、`E10`）。
- [ ] **4.2.6** `priority` 仅接受小写 `"low"`、`"medium"`、`"high"`；`"HIGH"`、`"urgent"`、`null`、数字非法；`dueDate`、`priority`、`completed` 的错误类型均被拒绝（`E5`、`E10`）。
- [ ] **4.2.7** 创建时传入 `completed`、`id` 或时间字段被拒绝；`PATCH` 仅接受 `title`、`description`、`dueDate`、`priority`、`completed`，`{}` 返回 `400` 且 `fieldErrors._request` 非空，只读/未知字段均返回 `400` 且不修改记录（`E5`、`E9`）。
- [ ] **4.2.8** 列表响应严格包含 `items`、`page`、`pageSize`、`total`、`totalPages`，分页字段类型为整数并回显生效值；`totalPages = ceil(total / pageSize)`，`total=0` 时为 `0`；接受 `page=1000000`、`pageSize=100` 边界（`S3`、`S4`、`S5`、`S17`）。
- [ ] **4.2.9** 错误响应统一为 `{ "error": { "code", "message", "fieldErrors"? } }`，顶层仅含 `error`；状态码/错误码严格符合 3.8 表，无字段错误时省略 `fieldErrors`；`429` 带 `Retry-After`、`405` 带 `Allow`、`204` 无响应体；所有 `TODO_NOT_FOUND` 文案与所有 `INTERNAL_ERROR` 文案分别为同一固定文本（`E1`–`E19`、`S9`–`S18`）。
- [ ] **4.2.10** `fieldErrors` 上限与安全规则：字段键最多 20 个、含 `_request` 总键数最多 21；超过 20 个非法字段时按 ASCII 升序保留前 20 个并带非空 `_request`；不安全字段名（`__proto__`/`prototype`/`constructor`/超长/含控制字符）不回显且 `_request` 非空；服务端无原型污染，日志不含原始危险键（`E10`、`E17`）。
- [ ] **4.2.11** ID 使用 CSPRNG 且至少 128 bit 熵，长度 22–64、匹配 `^[A-Za-z0-9_-]{22,64}$`、全局唯一、不可预测、不可变；测试通过可注入 ID 生成器模拟连续冲突：首次冲突重试成功后正常创建，连续 3 次冲突返回 `500` 且不覆盖已有记录；删除后的 ID 不复用（`S1`、`S15`、`S16`、`E2`、`E12`）。

### 4.3 行为语义、排序、幂等与并发

- [ ] **4.3.1** 列表默认 `status=all`、`page=1`、`pageSize=20`，先应用当前所有者与 `status`、`keyword` 过滤，再分页；`total` 为过滤后、分页前的记录数（`S3`、`S4`、`S6`）。
- [ ] **4.3.2** 排序固定为 `createdAt` 降序，并列时按 `id` 的 ASCII 字节序降序且区分大小写；测试覆盖 `id` 含 `a`、`A`、`_`、`-`、`Z` 的并列排序、超过 20 条数据的默认分页、并列跨越页边界不重不漏（`S4`、4.6.3）。
- [ ] **4.3.3** `page > totalPages` 返回 `200` 空 `items` 并回显分页字段，不返回 `404`/`400`（`S5`、`S17`）。
- [ ] **4.3.4** `keyword` 去除首尾空白后为空视为未过滤；非空时按字面子串匹配 `title` 或 `description`，仅 ASCII 字母不区分大小写、非 ASCII 字符按码点精确匹配，不做 Unicode 规范化，`%`、`_`、`+` 按字面处理而非通配符（`S6`、`S7`、`S18`、`E11`）。
- [ ] **4.3.5** `PATCH` 为部分更新：仅修改请求中出现的字段，未出现字段保持不变；`dueDate: null` 清空截止日期；`description: ""` 或纯空白清空描述；响应返回更新后的完整 `Todo`（`S9`、`S18`）。
- [ ] **4.3.6** 完成状态流转正确：`false → true` 时 `completedAt` 等于本次更新后的 `updatedAt`；`true → false` 时将 `completedAt` 置为 `null`；始终满足 `createdAt <= completedAt <= updatedAt`（`S10`、`S15`）。
- [ ] **4.3.7** 无实际变化的 `PATCH`（内容相同或 `completed` 相同）返回 `200` 且 `updatedAt`、`completedAt` 均不变化；实际发生字段变化时 `updatedAt` 按 `max(now, 旧值+1ms)` 严格递增，包含注入时钟固定时的同毫秒连续更新测试；`id` 与 `createdAt` 永不变（`S9`、`S10`、`S11`、`S15`）。
- [ ] **4.3.8** 删除成功返回 `204` 且响应体为空；删除后列表、统计与详情立即可见删除结果；重复删除返回 `404`（`S12`、`S13`、`E2`）。
- [ ] **4.3.9** 并发原子性：不同字段并发 `PATCH` 均保留；同字段并发更新最终为某一完整提交值且无部分字段；并发完成/恢复始终保持不变量；并发 `PATCH` 与 `DELETE` 最终无记录且响应符合 `200/404` + `204`；分页读取期间并发写入的每个列表响应自洽；并发新建不超配额（`S15`、`E16`；重复压力测试见 4.6.3）。
- [ ] **4.3.10** `POST` 幂等键：格式校验、按 `(ownerId, route, key)` 作用域隔离、仅成功 `201` 绑定、24 小时过期；归一化等价请求重放返回完全相同的 `201` 响应且不新增记录；不同指纹冲突返回 `409 IDEMPOTENCY_CONFLICT`；并发同 key 最多创建一条，等待超时返回 `409 IDEMPOTENCY_IN_PROGRESS`；其他所有者使用相同 key 互不影响（`S16`、`E14`）。

### 4.4 异常路径、边界与防护

- [ ] **4.4.1** 标题非法（缺失、空串、纯空白、全角空格、101 码点、非字符串、`null`、换行/控制/C1/Cf 字符）全部返回 `400`，`fieldErrors.title` 非空且无记录创建（`E4`）。
- [ ] **4.4.2** 可选字段非法（描述超长/`null`/错误类型/含 NUL/CR/C1/Cf、非法日期含年份越界与空串、非法优先级、创建时 `completed`）全部返回 `400`，`fieldErrors` 包含对应字段且无记录创建；合法日期边界与纯空白描述等对照输入返回 `201`（`E5`）。
- [ ] **4.4.3** 非法 JSON、空请求体、数组/字符串/数字/布尔/`null` 请求体、重复 JSON 键、尾随垃圾、UTF-8 BOM、非法 UTF-8、嵌套深度超过 32 均返回 `400 INVALID_REQUEST` 且 `fieldErrors._request` 非空，无数据变更（`E6`）。
- [ ] **4.4.4** `POST`/`PATCH` 的媒体类型与请求体边界：正确/错误 `Content-Type` 参数组合与 `Content-Encoding` 返回 `415`；恰好 `16384` 字节合法请求返回 `201`/`200`；恰好 `16385` 字节（含多字节字符、chunked、缺失或不实 `Content-Length`、1MB 流式请求体）返回 `413`；判定顺序严格满足 401→429→(404)→414→415→413→400→409 的优先级矩阵（`S14`、`E7`、`E8`、`E13`）。
- [ ] **4.4.5** `PATCH` 字段值非法时返回 `400` 并返回所有非法字段（受 20 键上限约束）；合法字段不出现在 `fieldErrors`；三字段混合示例键集合精确为 `{title, priority, dueDate}`；未知字段与已知非法字段混合时同时包含原始键与规范键；请求整体不生效，A 所有字段（含 `updatedAt`、`completedAt`）不变（`E10`、`E17`）。
- [ ] **4.4.6** 列表查询参数非法（`status`、`page`、`pageSize` 含前导零/正号/空值、超长 `keyword`、未知参数含 `dueDate`、重复参数、非法百分号编码/UTF-8）返回相应 `400`，`fieldErrors` 键符合规则，不返回部分数据；原始查询串 `4096` 字节合法请求通过、`4097` 字节返回 `414 URI_TOO_LONG`；`50` 个参数可通过、`51` 个参数返回 `400` 且 `_request` 非空；合法上限 `page=1000000`、`pageSize=100`、50 码点 `keyword` 通过（`S17`、`E11`、`E17`）。
- [ ] **4.4.7** 跨所有者访问与不存在/已删除/非法格式资源返回完全一致的 `404`（解析后的完整 JSON 对象相同、`Content-Type` 相同、无 `fieldErrors`）；跨所有者同时携带非法请求体/错误媒体类型/超限体积时仍返回 `404`，提前返回时有界排空或关闭连接；未知路由返回 `404 ROUTE_NOT_FOUND`，未支持方法返回 `405 METHOD_NOT_ALLOWED` + 精确 `Allow`（`E2`、`E13`、`E19`）。
- [ ] **4.4.8** 未预期的服务器或存储异常（覆盖所有权读取、计数、取数、详情读取、写入、提交、提交结果未知等注入点）返回 `500 INTERNAL_ERROR`，统一通用消息且不含堆栈、SQL、表名、路径、所有者或标题/描述信息，不产生部分写入；读取失败不伪装为空列表/空详情；应用日志经捕获验证含 `requestId` 且不含请求体、`title`/`description`、`ownerId`/`userId`、Cookie/令牌（`E12`）。
- [ ] **4.4.9** 限流：每所有者读/写分桶，默认写 30 次/分钟、读 120 次/分钟且可配置为有限正整数；固定 UTC 分钟窗口；所有已认证请求（含失败请求与幂等重放）计入对应桶；超限返回 `429 RATE_LIMITED`、无 `fieldErrors`、`Retry-After` 为 1–60 整数、无数据副作用；下一分钟窗口重置；不同所有者互不影响；部署基线记录宿主未认证 IP 限流配置（`E15`）。
- [ ] **4.4.10** 配额：默认单所有者最多 10000 条（可配置为有限正整数）；有效新建超限返回 `409 QUOTA_EXCEEDED`、无 `fieldErrors`、无新记录；`400` 校验先于配额；删除释放配额；并发仅剩 1 个名额时仅 1 个请求成功；已达配额时已绑定 `Idempotency-Key` 的相同重放仍返回原 `201`（`E16`）。
- [ ] **4.4.11** 路径与请求体位置：非法百分号编码/非法 UTF-8/`%2F`/`%5C` 的 `todoId` 返回 `404 TODO_NOT_FOUND`；`POST`/`PATCH`/`DELETE` 携带任意查询参数返回 `400` 且无数据变更；`GET`/`DELETE` 携带非空请求体且（对 `DELETE`）不提供 `Content-Type` 时忽略请求体并保持正常语义；空查询串与无查询串等价（`E18`）。

### 4.5 验证、契约与交付

- [ ] **4.5.1** 建立“场景条目→测试 ID”追踪矩阵：第 2 节 `S1`–`S18`、`E1`–`E19` 的每个 WHEN 分支、每条 THEN/AND 规则以及每个枚举输入值至少对应一个断言，测试名称包含场景编号与分支标识；参数化测试逐值执行；验收时矩阵无遗漏项、无跳过/仅运行标记（`.skip`/`.only` 等），测试数为正。
- [ ] **4.5.2** 异常与边界测试真实执行并统一断言：HTTP 状态码、解析后的 `error.code`、解析后的 `fieldErrors` 精确键集合（截断场景按 3.7 规则计算前 20 键加 `_request`）、`Retry-After`（整数 1–60）、`Allow` 精确值、响应 JSON Schema、以及无副作用快照（成功/失败后相关记录全部字段含 `updatedAt`/`completedAt` 与列表 `total` 不变或按预期变化）；`404` 各类原因比较完整解析对象与 `Content-Type`；`message` 仅断言非空及同类原因相等，不依赖具体文案；0 测试、被跳过或仅断言文案不算通过。
- [ ] **4.5.3** 为 `Todo`、`TodoListResponse`、`ErrorResponse` 及 `CreateTodoRequest`/`UpdateTodoRequest`/列表查询参数建立 JSON Schema 契约测试（文件位置遵循 `docs/project-structure.md`），校验所有成功与错误响应：`additionalProperties: false`、所有键递归 camelCase（`fieldErrors` 显式例外：规范字段名、`_request` 或与本次请求对应的安全原始键）、`Todo` 恰好 9 字段、列表恰好 5 字段、`ErrorResponse` 顶层仅 `error`；不匹配任何额外字段即失败（`S1`–`S18`、`E1`–`E19`）。
- [ ] **4.5.4** 所有源码、测试、配置与资源位于本仓库规定目录（`src/`、`tests/`、`config/`、`resources/` 等，遵循 `docs/project-structure.md`）；所选技术栈的 lint、类型检查（如有）、单元/集成测试、build 已真实接入 `scripts/check.mjs`；只有实际执行这些步骤后才可置 `APPLICATION_GATES_READY = true`；任一 lint/类型/测试/build 失败、测试数为 0、存在跳过/仅运行测试或缺少 Todo 场景映射测试时 `npm run check` 必须返回非 0；验收时 `npm run check` 退出码为 0 且 CI 通过，生成并归档 JUnit/JSON 测试报告（执行数 > 0、失败 0、跳过 0）。
- [ ] **4.5.5** 验收证据包完整：`npm run check` 退出码 0 日志、测试报告（执行/失败/跳过数）、场景追踪矩阵完成表、JSON Schema 契约测试结果、4.6 性能基准报告（含参考环境与原始数据）、日志脱敏捕获结果、安全基线与部署配置记录（认证模式、是否 Cookie 会话及 CSRF/CORS 配置、限流/配额配置、未认证 IP 限流、HTTPS 部署条件）；实施前完成 OpenSpec change `add-todo-module` 审批记录与规格版本一致性核对。

### 4.6 性能与规模验收

- [ ] **4.6.1** 基准数据集：单所有者 `10000` 条待办（达到默认配额，内容混合 ASCII、CJK、单码点 emoji 及 `%`/`_` 字符）。列表请求（含任意过滤/分页/`keyword`）的存储查询次数不超过 2 次且不存在按结果逐行查询（N+1），`total` 计数使用所有者索引；`GET` 详情不超过 1 次存储查询；写操作使用有界次数查询/事务（不随数据量增长）；当 `ownerB` 有 10000 条而 `ownerA` 有 1 条时，`ownerA` 的列表查询计划必须使用所有者索引，不扫描 `ownerB` 的行。
- [ ] **4.6.2** 参考环境中（技术设计与基准报告记录 CPU、内存、数据库类型/版本、存储介质与进程配置），对上述 10000 条数据集预热后每类请求执行 100 次：非 `keyword` 列表 p95 延迟 ≤ 300ms；`keyword` 列表 p95 延迟 ≤ 800ms；`GET` 详情、`PATCH`、`DELETE` p95 延迟 ≤ 150ms；`POST` p95 延迟 ≤ 200ms；任何请求不得出现跨所有者全表扫描、超时或 5xx。
- [ ] **4.6.3** 规模分页与并发压力：对 `ownerA` 的 10000 条待办使用 `pageSize=100` 遍历 `page=1..100`，拼接结果恰为 10000 条且 `id` 唯一、顺序与排序规则完全一致，`total=10000`、`totalPages=100`，页间无重复/遗漏；`S15`、`S16`、`E16` 的并发场景各重复 100 轮全部满足断言，无重复 `id`、无超配额、无撕裂状态、无并发导致的非预期 500。
- [ ] **4.6.4** 超限请求体保护：以 chunked 流发送 1MB 请求体到 `POST`/`PATCH`，返回 `413 PAYLOAD_TOO_LARGE`；测试流记录服务端累计读取量在超过 `16384` 字节后即停止，实际读取量小于完整 1MB 且最多多读一个传输块，服务端未完整缓冲该请求体；连接随后关闭或在有界字节内排空，无内存溢出或超时。
