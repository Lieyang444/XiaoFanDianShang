# Spec Delta

## Purpose

为单个用户提供私有 Todo 待办管理的 REST/JSON 契约，覆盖创建、查询、更新、删除、输入校验、幂等、并发、限流配额、安全基线与性能约束。

## ADDED Requirements

### Requirement: Todo 创建、默认值与不透明 ID

POST /api/todos SHALL 在当前所有者作用域创建待办，接受 camelCase 字段 title、description、dueDate、priority 并应用默认值 description=""、dueDate=null、priority="medium"、completed=false、completedAt=null，返回 201 Todo。服务端 MUST 去除首尾 White_Space 后保存；id MUST 由 CSPRNG 生成、至少 128 bit 熵、长度 22–64、匹配 ^[A-Za-z0-9_-]{22,64}$，全局唯一、不可变、不可预测、不按时间或序号单调；插入冲突最多重试 3 次，仍失败返回 500 且不得覆盖已有记录；已删除记录的 id MUST NOT 复用。响应 MUST NOT 包含 ownerId/userId 或内部字段。

#### Scenario: S1 创建待办：仅提供必填字段时应用默认值

- **WHEN** `ownerA` 提交 `POST /api/todos`，`Content-Type: application/json`，请求体为 `{ "title": "  买牛奶  " }`
- **THEN** 返回 `201`，响应体为完整 `Todo`：`title` 为 `"买牛奶"`（去除首尾空白），`description` 为 `""`，`dueDate` 为 `null`，`priority` 为 `"medium"`，`completed` 为 `false`，`completedAt` 为 `null`
- **AND** `id` 长度 22–64 且符合 `^[A-Za-z0-9_-]{22,64}$`（服务端生成、不可预测）；`createdAt` 与 `updatedAt` 为合法 UTC ISO 8601 时间且两者相等
- **AND** 使用同一所有者调用 `GET /api/todos/{todoId}` 返回 `200`，内容与创建响应一致
- **AND** 请求未提供任何所有者标识，记录归属由服务端身份上下文确定，响应不包含 `ownerId`/`userId`

#### Scenario: S2 创建待办：完整字段、Unicode 长度边界与重复标题

- **WHEN** `ownerA` 提交 `POST /api/todos`，`title` 为恰好 100 个 Unicode 码点（如 99 个 `"a"` + 1 个单码点 emoji `"😀"`，不含 Cc/Cf 字符）、`description` 为恰好 1000 个 Unicode 码点（如 999 个 `"字"` + 1 个 `"😀"`）、`dueDate` 为 `"2028-02-29"`、`priority` 为 `"high"`
- **THEN** 返回 `201`，响应体各字段与提交值一致，`completed` 为 `false`，`completedAt` 为 `null`，`createdAt` 与 `updatedAt` 相等
- **AND** 再次提交相同 `title`（其余字段省略）仍返回 `201`，生成不同的 `id`，两条记录均可通过详情接口查询，列表 `total` 增加 2

#### Scenario: S14 请求体大小上界：恰好 16384 字节可通过

- **WHEN** `ownerA` 提交 `POST /api/todos`，`Content-Type: application/json`，请求体为合法 JSON `{ "title": "边界可接受" }` 并在末尾追加空格，使整体 UTF-8 字节数恰好为 `16384`
- **THEN** 返回 `201`，成功创建待办，`title` 为 `"边界可接受"`
- **AND** `ownerA` 对已有待办 A 提交 `PATCH /api/todos/{A.id}`，同样构造恰好 `16384` 字节的合法 JSON 请求体（如 `{ "title": "边界更新" }` 加尾随空格）时返回 `200`，`title` 更新为 `"边界更新"`

### Requirement: 列表查询、过滤、排序与分页

GET /api/todos SHALL 仅返回当前所有者的待办，仅接受 status、keyword、page、pageSize 四个 camelCase 参数，默认 status="all"、page=1、pageSize=20。过滤顺序为所有者→status→keyword→分页；排序固定为 createdAt 降序、并列按 id 的 ASCII 字节序降序且区分大小写；totalPages=ceil(total/pageSize)（total=0 时为 0）；page 超过 totalPages 时返回 200 空 items 并回显分页字段。keyword 去除首尾 White_Space 后为空视为未过滤，非空按字面子串匹配 title 或 description，仅 ASCII 字母不区分大小写，非 ASCII 按码点精确匹配，不做 Unicode 规范化，% 与 _ 按普通字符处理。每个列表响应 MUST 自洽，不承诺跨请求分页快照。

#### Scenario: S3 空列表与私有统计范围

- **WHEN** `ownerA` 没有任何待办、`ownerB` 有 2 条待办，`ownerA` 请求 `GET /api/todos`
- **THEN** 返回 `200`，响应体为 `{ "items": [], "page": 1, "pageSize": 20, "total": 0, "totalPages": 0 }`
- **AND** 响应不包含 `ownerB` 的任何记录，`total` 与 `totalPages` 只统计 `ownerA` 的数据

#### Scenario: S4 列表分页、默认排序与并列排序

- **WHEN** `ownerA` 有 3 条待办：X（`createdAt` 最早）、Y 与 Z（`createdAt` 相同且按 ASCII 字节序 `Y.id < Z.id`），请求 `GET /api/todos`
- **THEN** 返回 `200`，`items` 顺序为 `[Z, Y, X]`（`createdAt` 降序；相同时按 `id` 的 ASCII 字节序降序、区分大小写），`page` 为 `1`，`pageSize` 为 `20`，`total` 为 `3`，`totalPages` 为 `1`
- **AND** 请求 `GET /api/todos?page=2&pageSize=2` 返回 `200`，`items` 为 `[X]`，`page` 为 `2`，`pageSize` 为 `2`，`total` 为 `3`，`totalPages` 为 `2`

#### Scenario: S5 分页越界返回空页

- **WHEN** `ownerA` 有 3 条待办，请求 `GET /api/todos?page=9&pageSize=2`
- **THEN** 返回 `200`，`items` 为 `[]`，`page` 为 `9`，`pageSize` 为 `2`，`total` 为 `3`，`totalPages` 为 `2`
- **AND** 不返回 `404` 或 `400`，不修改任何待办

#### Scenario: S6 列表过滤：状态、关键字与私有范围

前置夹具：`ownerA` 拥有 A（active，`title: "Buy Milk"`，`description: "from supermarket"`）、B（completed，`title: "读一本书"`，`description: "买牛奶后阅读"`）、C（active，`title: "100% done"`，`description: ""`）；`ownerB` 拥有 D（active，`title: "Buy Milk"`）。

- **WHEN** `ownerA` 请求 `GET /api/todos?status=active&keyword=buy`
- **THEN** 返回 `200`，`items` 仅含 A，`total` 为 `1`，`page` 为 `1`，`pageSize` 为 `20`，`totalPages` 为 `1`（排除已完成项 B、标题不含 buy 的 C 以及 `ownerB` 的 D）
- **AND** `ownerA` 请求 `GET /api/todos?status=all&keyword=牛奶` 时，`items` 仅含 B，`total` 为 `1`（关键字命中 `description`）
- **AND** `ownerA` 请求 `GET /api/todos?status=completed` 时，`items` 仅含 B，`total` 为 `1`
- **AND** `ownerA` 请求 `GET /api/todos?status=active` 时，`items` 包含 A 与 C，`total` 为 `2`，不包含 B 与 D

#### Scenario: S7 关键字过滤边界：空白、通配符字面量与大小写

沿用 S6 夹具：

- **WHEN** `ownerA` 请求 `GET /api/todos?keyword=%20%20%20`（原始值为 3 个空格）
- **THEN** 返回 `200`，空关键字视为未提供过滤，`items` 包含 `ownerA` 的全部 3 条待办，`total` 为 `3`
- **AND** 请求 `GET /api/todos?keyword=%25`（原始值为 `%`）时，`items` 仅含 C，`total` 为 `1`（`%` 按普通字符匹配，不作为通配符）
- **AND** 请求 `GET /api/todos?keyword=_` 时，`items` 为 `[]`，`total` 为 `0`（`_` 按普通字符匹配）
- **AND** 请求 `GET /api/todos?keyword=BUY` 时，`items` 仅含 A（ASCII 字母不区分大小写，且排除 `ownerB` 的 D）

#### Scenario: S17 查询参数上限边界

前置：`ownerA` 有 A（`title` 为恰好 50 个 `"k"`）、B（`title: "other"`）；`ownerB` 有 C（`title` 为 50 个 `"k"`）。

- **WHEN** `ownerA` 请求 `GET /api/todos?page=1000000&pageSize=100&keyword=<50 个 k>`
- **THEN** 返回 `200`，`page` 为 `1000000`，`pageSize` 为 `100`，`total` 为 `1`，`totalPages` 为 `1`，`items` 为 `[]`（页码合法但越界）
- **AND** 请求 `GET /api/todos?pageSize=100&keyword=<50 个 k>` 返回 `200`，`items` 为 `[A]`，`page` 为 `1`，`pageSize` 为 `100`，`total` 为 `1`，`totalPages` 为 `1`
- **AND** 请求 `GET /api/todos?page=1000000&pageSize=100` 返回 `200`，`page` 为 `1000000`，`pageSize` 为 `100`，`total` 为 `2`，`totalPages` 为 `1`，`items` 为 `[]`
- **AND** 构造原始查询串恰好为 `4096` UTF-8 字节（`keyword=` 后为 50 个 `"k"` 再加若干 `%20`，使 URL 解码并去除首尾空白后关键字仍为 50 个 `"k"`）时，返回 `200` 且 `items` 为 `[A]`、`total` 为 `1`

### Requirement: 详情与字段最小暴露

GET /api/todos/{todoId} SHALL 仅在 todoId 属于当前所有者时返回 200，响应体 MUST 恰好包含 id、title、description、dueDate、priority、completed、createdAt、updatedAt、completedAt 九个 camelCase 字段；成功与错误响应 MUST NOT 暴露 ownerId/userId 的值、内部存储字段或堆栈；所有响应 MUST 带 Cache-Control: no-store。

#### Scenario: S8 查看待办详情且不暴露内部字段

- **WHEN** `ownerA` 请求 `GET /api/todos/{A.id}`
- **THEN** 返回 `200`，响应体包含且仅包含 `id`、`title`、`description`、`dueDate`、`priority`、`completed`、`createdAt`、`updatedAt`、`completedAt` 九个字段，值与 A 一致
- **AND** 响应不包含 `ownerId`、`userId` 或任何存储内部字段，响应头包含 `Cache-Control: no-store`

### Requirement: 部分更新、完成状态与无变化幂等

PATCH /api/todos/{todoId} SHALL 仅修改请求中出现的 title、description、dueDate、priority、completed 字段；dueDate=null 清空日期，description 为空串或纯空白清空描述；completed 由 false→true 时将 completedAt 设为本次更新后的 updatedAt，true→false 时置为 null，未变化时保持。更新 MUST 原子，任一字段非法时全部不生效。归一化后字段与当前值完全相同的请求 SHALL 返回 200 当前记录且不刷新 updatedAt/completedAt；实际变更时 updatedAt MUST 等于 max(now, 旧值+1ms)，createdAt 与 id MUST 不可变；请求至少包含一个可更新字段，空对象 {} 返回 400。

#### Scenario: S9 部分更新字段并清空截止日期

前置：A 为 active，`title: "Buy Milk"`，`description: "2L"`，`dueDate: "2027-01-01"`，`priority: "medium"`，`completed: false`。

- **WHEN** `ownerA` 提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "title": "  Buy Oat Milk  ", "priority": "high", "dueDate": null }`
- **THEN** 返回 `200`：`title` 为 `"Buy Oat Milk"`，`priority` 为 `"high"`，`dueDate` 为 `null`；`description` 仍为 `"2L"`，`completed` 仍为 `false`，`completedAt` 仍为 `null`
- **AND** `id` 与 `createdAt` 不变，`updatedAt` 严格晚于更新前值（注入时钟固定或推进均可，由 3.3 单调规则保证）
- **AND** 随后请求 `GET /api/todos/{A.id}` 返回上述更新后的完整记录

#### Scenario: S10 标记完成与恢复未完成

前置：A 为 active，`completed: false`，`completedAt: null`。

- **WHEN** `ownerA` 提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "completed": true }`
- **THEN** 返回 `200`：`completed` 为 `true`，`completedAt` 等于本次更新后的 `updatedAt` 且不早于 `createdAt`、不晚于 `updatedAt`，`updatedAt` 严格晚于更新前值，其余字段不变
- **AND** 随后提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "completed": false }`
- **THEN** 返回 `200`：`completed` 恢复为 `false`，`completedAt` 恢复为 `null`，`title`、`description`、`dueDate`、`priority` 不变，`updatedAt` 再次严格晚于上一步值

#### Scenario: S11 内容无变化更新是幂等的

前置：A 为 active 且 `title: "Buy Milk"`；B 为 completed 且 `completedAt` 非空。

- **WHEN** `ownerA` 提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "title": "Buy Milk", "completed": false }`
- **THEN** 返回 `200`，响应体与更新前完全一致，`updatedAt` 不变，不产生错误
- **AND** `ownerA` 提交 `PATCH /api/todos/{B.id}`，请求体为 `{ "completed": true }` 时，返回 `200`，`completedAt` 与 `updatedAt` 均保持原值

#### Scenario: S18 历史日期、清空描述与关键字大小写边界

前置：`ownerA` 有 A（active，`title: "Read"`，`description: "ÄBC"`，`dueDate: "2027-01-01"`）。

- **WHEN** `ownerA` 提交 `POST /api/todos`，请求体为 `{ "title": "历史任务", "dueDate": "2020-01-01" }`
- **THEN** 返回 `201`，`dueDate` 保持为 `"2020-01-01"`（允许历史日期），列表 `total` 增加 1
- **AND** `ownerA` 提交 `PATCH /api/todos/{A.id}`，请求体为 `{ "description": " \t\n " }` 时返回 `200`，`description` 归一化为 `""`，`title` 与 `dueDate` 不变，`updatedAt` 严格晚于更新前值
- **AND** 请求 `GET /api/todos?keyword=read` 时 `items` 含 A（ASCII 字母不区分大小写）；请求 `GET /api/todos?keyword=äbc` 时 `items` 不含 A（非 ASCII 字母区分大小写、按码点精确匹配）；请求 `GET /api/todos?keyword=Äbc` 时 `items` 含 A（`Ä` 精确匹配、ASCII 的 `BC` 不区分大小写）

### Requirement: 硬删除

DELETE /api/todos/{todoId} SHALL 对当前所有者的活跃或已完成待办执行硬删除并返回 204 空响应体；删除后该 todoId 对 GET/PATCH/DELETE 均返回 404 TODO_NOT_FOUND，列表与 total 立即反映删除结果，重复删除返回 404。不得实现软删除、恢复或回收站。

#### Scenario: S12 删除活跃待办

- **WHEN** `ownerA` 对其活跃待办 A 提交 `DELETE /api/todos/{A.id}`
- **THEN** 返回 `204`，响应体为空
- **AND** 随后对 A 的 `GET`、`PATCH`、`DELETE` 请求均返回 `404` `TODO_NOT_FOUND`
- **AND** `ownerA` 的列表不再包含 A，`total` 相应减 1，其他待办不受影响

#### Scenario: S13 删除已完成待办

- **WHEN** `ownerA` 对其已完成待办 B 提交 `DELETE /api/todos/{B.id}`
- **THEN** 返回 `204`，响应体为空
- **AND** 随后对 B 的 `GET`、`PATCH`、`DELETE` 请求均返回 `404` `TODO_NOT_FOUND`
- **AND** `ownerA` 的 `GET /api/todos?status=completed` 结果不再包含 B，其他待办及其完成状态不受影响

### Requirement: 所有者私有隔离与统一 404

模块 MUST 仅以宿主注入的服务端认证上下文中的 ownerId 作为所有者作用域；请求体或查询参数出现 ownerId/userId MUST 返回 400 INVALID_REQUEST 并包含对应 fieldErrors，且不得改变所有者。跨所有者、不存在、已删除或格式不合法的 todoId 对 GET/PATCH/DELETE SHALL 返回解析后完全相同的 404 TODO_NOT_FOUND（固定 message、无 fieldErrors、无资源/所有者/存在性信息）；不因请求体、媒体类型或体积差异泄露资源存在性，且非 2xx 响应不得产生数据变更。

#### Scenario: E2 跨所有者、不存在、已删除或非法格式的 ID

前置：`ownerA` 拥有 A，`ownerB` 拥有 B。

- **WHEN** `ownerB` 使用 A 的 `id` 分别请求 `GET`、`PATCH`、`DELETE /api/todos/{A.id}`，或 `ownerA` 使用从未存在的 `id`、已删除待办的 `id`、以及不匹配 `todoId` 格式的字符串（如 `"bad id!"`、21 个字符、65 个字符）发起同样请求
- **THEN** 每个请求均返回 `404`，`error.code` 为 `"TODO_NOT_FOUND"`，不包含 `fieldErrors`
- **AND** 所有上述 404 响应的解析后 JSON 对象完全相同（结构、`code`、固定非空 `message` 一致，无 `fieldErrors`、无标题或所有者信息、无存在性/原因说明），`Content-Type` 均为 `application/json; charset=utf-8`
- **AND** `ownerB` 对 A 发送语法非法 JSON、错误 `Content-Type` 或实际超过 `16384` 字节请求体的 `PATCH` 请求时仍返回 `404`，不因请求校验差异泄露 A 的存在；提前返回 404 时未读取的请求体必须被有界排空或随后关闭连接
- **AND** A、B 及 `ownerA` 其他待办的所有字段（含 `updatedAt`、`completedAt`）保持不变，不创建新记录

#### Scenario: E3 客户端传入所有者字段被拒绝

- **WHEN** `ownerA` 在以下位置传入 `ownerId` 或 `userId`：`POST /api/todos` 请求体、`PATCH /api/todos/{A.id}` 请求体、`GET /api/todos` 查询参数、`GET`/`PATCH`/`DELETE /api/todos/{A.id}` 的查询参数
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors` 包含对应字段名（`ownerId` 或 `userId`）且值非空，说明该字段不受支持
- **AND** 不创建或修改任何数据，所有者仍为服务端身份上下文确定的 `ownerA`
- **AND** 成功响应中的 `Todo` 与列表响应不包含 `ownerId` 或 `userId`

### Requirement: 身份、路由与方法判定

路由按区分大小写、无尾随斜杠的精确模板匹配：未定义路径 SHALL 返回 404 ROUTE_NOT_FOUND；已定义路径的未支持方法 SHALL 返回 405 METHOD_NOT_ALLOWED 并带精确 Allow 头（/api/todos 为 GET, POST；/api/todos/{todoId} 为 GET, PATCH, DELETE），路由/方法判定先于身份且不访问存储。五个已定义操作 MUST 要求宿主注入的有效身份上下文；缺失、无效或失效时 SHALL 返回 401 UNAUTHENTICATED、无 fieldErrors、无数据读写，且优先于请求体、媒体类型、大小与限流错误。

#### Scenario: E1 未认证或身份无效

- **WHEN** 身份上下文缺失、无效或已失效的请求分别调用 `POST /api/todos`、`GET /api/todos`、`GET /api/todos/{todoId}`、`PATCH /api/todos/{todoId}`、`DELETE /api/todos/{todoId}`（未超过宿主未认证网关限流）
- **THEN** 五个入口均返回 `401`，响应体为 `ErrorResponse` 且 `error.code` 为 `"UNAUTHENTICATED"`，`error.message` 非空，不包含 `fieldErrors`
- **AND** 不读取或返回任何待办，不创建、修改或删除任何数据；即使请求同时带有错误请求体、错误 `Content-Type` 或超过 `16384` 字节的请求体，只要路由匹配，仍优先返回 `401`

#### Scenario: E19 未知路由与未支持方法

- **WHEN** 无论是否携带有效身份，请求 `GET /api/not-a-route`、`GET /api/todos/{A.id}/extra`、`GET /api/todos/`（尾随斜杠不自动重定向）；以及 `ownerA` 请求 `PUT /api/todos`、`DELETE /api/todos`、`POST /api/todos/{A.id}`、`PUT /api/todos/{A.id}`、`HEAD /api/todos`、`OPTIONS /api/todos`
- **THEN** 未匹配路径均返回 `404`，`error.code` 为 `"ROUTE_NOT_FOUND"`，不包含 `fieldErrors`，不访问待办数据
- **AND** 已匹配路径但方法不支持时返回 `405`，`error.code` 为 `"METHOD_NOT_ALLOWED"`，不包含 `fieldErrors`，响应头 `Allow` 对 `/api/todos` 为 `GET, POST`、对 `/api/todos/{todoId}` 为 `GET, PATCH, DELETE`，不修改数据

### Requirement: 字段校验与 PATCH 原子性

title 去除首尾 White_Space 后 MUST 为 1–100 个 Unicode 码点且不含任何 Unicode Cc/Cf；description MUST 为 0–1000 码点，仅允许 \n/\t 并禁止其他 Cc/Cf；dueDate MUST 为 YYYY-MM-DD 公历日期、年份 1000–9999（含闰年），空串非法；priority 仅限小写 low/medium/high；completed 仅限 JSON 布尔；存储与匹配不做 Unicode 规范化。创建时 MUST 拒绝 completed/id/时间字段；PATCH 仅接受五个可更新字段，空对象 {} 返回 400 且 fieldErrors._request 非空。校验失败 SHALL 返回 400 INVALID_REQUEST，汇总所有非法字段、合法字段不报错、整体不生效。

#### Scenario: E4 创建时标题非法

- **WHEN** `ownerA` 提交 `POST /api/todos`，`title` 分别为：缺失、`""`、`"   "`、全角空格 `"　　"`、101 个 Unicode 码点（如 100 个 `"a"` + `"😀"`）、数组/数字/布尔值、`null`、包含 `"\n"`、`"\r"`、`"\t"`、控制字符 `"\u0007"`、`"\u007f"`、C1 控制字符 `"\u0085"`、零宽空格 `"\u200b"`（Cf）、双向覆盖符 `"\u202e"`（Cf）、BOM `"\ufeff"`（Cf）
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors.title` 非空且说明原因
- **AND** 不创建任何待办，`ownerA` 的列表 `total` 保持不变

#### Scenario: E5 创建时可选项字段非法

- **WHEN** `ownerA` 提交合法 `title`，但分别携带以下非法字段：`description` 为 1001 个 Unicode 码点（如 1000 个 `"字"` + `"😀"`）、`description: null`、`description` 为数字/数组/布尔值、`description` 含 `"\u0000"`、`"\r"`、C1 控制字符 `"\u0085"` 或 Cf 字符 `"\u200b"`；`dueDate` 为 `"2026-02-30"`、`"2027-02-29"`、`"2026-2-3"`、`"0999-12-31"`、`"0000-01-01"`、`"10000-01-01"`、`"2026-01-01T00:00:00Z"`、`""`、`123`；`priority` 为 `"urgent"`、`"HIGH"`、`null`、`1`；`completed` 为 `true`
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors` 包含对应字段名（`description`、`dueDate`、`priority` 或 `completed`）
- **AND** 不创建任何待办，`ownerA` 的列表 `total` 保持不变
- **AND** 作为对照，以下输入校验通过并返回 `201`：`dueDate` 为 `null`、`"2028-02-29"`、`"1000-01-01"`、`"9999-12-31"`；`description` 为 `""`、`" \t\n "`（归一化为 `""`）、内部含 `\n`/`\t` 的文本；`priority` 为 `"low"`/`"medium"`/`"high"`

#### Scenario: E9 创建/更新包含只读字段、未知字段或 PATCH 为空

- **WHEN** `ownerA` 在 `POST /api/todos` 合法 `title` 之外分别携带 `id`、`createdAt`、`updatedAt`、`completedAt`、`completed`、`ownerId`、`userId`、`due_date`、`page_size`、`extraField`；或对已有待办 A 提交 `PATCH /api/todos/{A.id}`，请求体分别为 `{}`、`{ "id": "x" }`、`{ "createdAt": "2026-01-01T00:00:00.000Z" }`、`{ "updatedAt": "2026-01-01T00:00:00.000Z" }`、`{ "completedAt": "2026-01-01T00:00:00.000Z" }`、`{ "ownerId": "ownerB" }`、`{ "userId": "ownerB" }`、`{ "due_date": "2027-01-01" }`、`{ "page_size": 10 }`、`{ "extraField": 1 }`
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`；`{}` 的 `fieldErrors._request` 非空，其余请求的 `fieldErrors` 包含对应只读/禁止/未知字段名（`due_date`、`page_size` 按请求原样回显）
- **AND** 创建请求不新增待办；更新请求中 A 的所有字段保持不变，`updatedAt` 不刷新

#### Scenario: E10 PATCH 字段值非法且更新具有原子性

- **WHEN** `ownerA` 对已有待办 A 提交 `PATCH /api/todos/{A.id}`，请求体分别覆盖以下非法情况：`title` 为 `"合法标题"` 且 `priority` 为 `"urgent"`；`title` 为纯空白 `"   "`、101 个 Unicode 码点、`null`、数字、数组、布尔值、含换行/控制字符/Cf 字符；`description` 为 1001 个 Unicode 码点、`null`、数字、数组、布尔值、含 NUL/CR/C1/Cf 字符；`dueDate` 为 `"2026-02-30"`、`""`、`"0999-12-31"`、`"10000-01-01"`、数字；`priority` 为 `"HIGH"`、`"urgent"`、`null`、`1`；`completed` 为 `"true"`、`1`、`0`、`null`；以及多字段同时非法 `{ "title": "   ", "priority": "urgent", "dueDate": "2026-02-30" }`、混合未知与非法字段 `{ "due_date": "x", "priority": "urgent" }`
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors` 包含所有非法字段；合法字段不出现在错误字段中；三字段非法示例的解析后 `fieldErrors` 键集合恰为 `{ "title", "priority", "dueDate" }`；混合示例同时包含原样回显的 `due_date` 与规范字段 `priority`
- **AND** 所有字段都不生效（包括同一请求中合法的 `title`），A 的全部字段与 `updatedAt`、`completedAt` 保持不变

### Requirement: 请求体解析、媒体类型与大小边界

POST/PATCH 的 Content-Type 媒体类型与参数名不区分大小写，仅接受 application/json 与可选的单个 charset=utf-8（值不区分大小写、可带引号），缺失、其他类型、其他参数或其他 charset MUST 返回 415 UNSUPPORTED_MEDIA_TYPE；Content-Encoding 仅允许缺失或 identity，否则 415。实际接收请求体上限 16384 字节（恰 16384 可通过），超过 SHALL 返回 413 PAYLOAD_TOO_LARGE 并立即停止读取，不依赖 Content-Length，必须覆盖 chunked 与不实长度。请求体 MUST 为合法 UTF-8、无 BOM、无重复键、无尾随非空白字符、嵌套深度 ≤32 且顶层为对象，否则 400 INVALID_REQUEST 且 fieldErrors._request 非空。

#### Scenario: E6 请求体不是合法 JSON 对象或存在解析问题

- **WHEN** `ownerA` 以正确的 `Content-Type: application/json` 提交 `POST /api/todos` 或 `PATCH /api/todos/{A.id}`，请求体分别为：`{ "title": `（语法错误）、空请求体、`[]`、`"text"`、`null`、`123`、`true`、重复键 `{"title":"a","title":"b"}`、尾随垃圾 `{"title":"x"} {}`、UTF-8 BOM 开头的对象、非法 UTF-8 字节序列、嵌套深度超过 32 的 JSON（如 `{"title":[[[...]]]}`）
- **THEN** 每个请求均返回 `400`，`error.code` 为 `"INVALID_REQUEST"`，`fieldErrors._request` 非空，说明请求体必须是合法、规范且无重复键的 JSON 对象
- **AND** 不创建新待办；对已有待办 A 的全部字段（含 `updatedAt`、`completedAt`）保持不变

#### Scenario: E7 Content-Type 或 Content-Encoding 不受支持

- **WHEN** `ownerA` 提交 `POST /api/todos` 或 `PATCH /api/todos/{A.id}`，`Content-Type` 为 `text/plain`、`application/x-www-form-urlencoded`、缺失、`application/problem+json`、`application/json; charset=iso-8859-1`、`application/json; profile=x`，或 `Content-Type: application/json` 同时携带 `Content-Encoding: gzip`（或任何非 `identity` 编码）
- **THEN** 每个请求均返回 `415`，`error.code` 为 `"UNSUPPORTED_MEDIA_TYPE"`，`error.message` 非空，不包含 `fieldErrors`
- **AND** 不创建或修改任何数据
- **AND** 作为对照，`Content-Type` 为 `application/json`、`application/json; charset=utf-8`、`Application/JSON; Charset=UTF-8`（可带引号的 `charset="utf-8"`）且无 `Content-Encoding` 时视为合法

#### Scenario: E8 请求体超过大小上限

- **WHEN** `ownerA` 以 `Content-Type: application/json` 提交 `POST /api/todos` 或 `PATCH /api/todos/{A.id}`，实际请求体 UTF-8 字节数超过 `16384`，包括：恰好 `16385` 字节的合法 JSON（用尾随空格填充）、包含多字节中文/emoji 且字节数 `16385` 的请求体、无 `Content-Length` 的 chunked 请求体、`Content-Length` 与实际字节不符的请求体、以及 1MB 的流式请求体
- **THEN** 返回 `413`，`error.code` 为 `"PAYLOAD_TOO_LARGE"`，`error.message` 非空，不包含 `fieldErrors`
- **AND** 不创建新待办；对已有待办 A 的全部字段（含 `updatedAt`、`completedAt`）保持不变
- **AND** 服务端按实际接收字节计数，在累计超过 `16384` 字节后立即停止读取（最多再读取一个传输块），不得完整读取或缓冲 1MB 请求体；随后关闭连接或在有界字节内排空

### Requirement: 查询参数校验与查询串上限

GET /api/todos 仅定义 status、keyword、page、pageSize；page 解码后 MUST 匹配 ^[1-9][0-9]{0,6}$ 且 1–1000000，pageSize MUST 匹配 ^[1-9][0-9]{0,2}$ 且 1–100，keyword 去除首尾 White_Space 后非空时 1–50 码点；未知参数（含 dueDate、snake_case）、重复参数、status 非法值、超长 keyword、前导零/正号/空值、非法百分号编码/UTF-8 MUST 返回 400 INVALID_REQUEST 且不返回部分数据。原始查询串 UTF-8 字节数 >4096 SHALL 返回 414 URI_TOO_LONG；查询参数 >50 个 SHALL 返回 400 且 fieldErrors._request 非空；非法百分号编码/UTF-8 返回 400 且 _request 非空。

#### Scenario: E11 列表查询参数非法

- **WHEN** `ownerA` 请求 `GET /api/todos`，查询参数分别为：`status=done` 或 `status=ACTIVE`；`page=0`、`-1`、`1.5`、`abc`、`1000001`、`01`、`+1`、`""`、`%201`；`pageSize=0`、`101`、`abc`、`1.5`、`01`、`""`；`keyword` 去除首尾空白后为 51 个 Unicode 码点；未知参数 `userId=ownerB`、`ownerId=ownerB`、`page_size=10`、`sort=title`、`dueDate=2027-01-01`；重复参数 `page=1&page=2`；以及非法百分号编码/非法 UTF-8 的查询值（如 `keyword=%ZZ`、`keyword=%FF`）
- **THEN** 每个请求均按下列规则返回 `400` `INVALID_REQUEST`：已知字段非法、未知参数、`dueDate`、重复的 `page` 在 `fieldErrors` 中使用对应的规范字段名或请求原始名称（`status`、`page`、`pageSize`、`keyword`、`userId`、`ownerId`、`page_size`、`sort`、`dueDate`、`page`）；非法百分号编码/非法 UTF-8 的 `fieldErrors._request` 非空
- **AND** 不返回部分列表数据，不读取或修改任何待办
- **AND** 以下情况不是错误：`keyword` 缺失或去除首尾空白后为空（视为未过滤）；`page` 大于 `totalPages` 但为合法正整数（返回 `200` 空页）；`page`、`pageSize`、`keyword` 取到 3.6 规定的合法上限（见 S17）；`dueDate` 不是 `GET /api/todos` 的查询参数，出现即按未知参数返回 `400`

### Requirement: 字段错误聚合、上限与字段名安全

fieldErrors 中已定义字段 MUST 使用规范 camelCase 键；未知/只读/非法名称仅在其匹配 ^[A-Za-z_][A-Za-z0-9_]{0,63}$ 且不属于 __proto__、prototype、constructor 时按请求原样回显，否则不回显并设置非空 _request；服务端内部 MUST 使用 null-prototype 或 Map，禁止原型污染。一次请求 MUST 返回所有被发现的非法字段（受上限约束）；字段键最多 20 个，若存在 _request 总键数最多 21；非法字段超过 20 个时按字段键 ASCII 码点升序保留前 20 个并设置 _request 说明截断。其余整体请求错误（解析失败、非对象、PATCH 空对象、>50 查询参数、非法编码、不安全字段名）也使用 _request。

#### Scenario: E17 查询串上限、`fieldErrors` 上限与不安全字段名

- **WHEN** `ownerA` 请求 `GET /api/todos` 且原始查询串（`?` 之后、URL 解码前）UTF-8 字节数为 `4097`；或包含 51 个查询参数（如 `p01=1&...&p51=1`）
- **THEN** 前一种返回 `414` `URI_TOO_LONG`，`error.code` 为 `"URI_TOO_LONG"`，不包含 `fieldErrors`，不读取或修改待办；后一种返回 `400` `INVALID_REQUEST`，`fieldErrors._request` 非空，不逐个回显所有参数
- **AND** `ownerA` 提交 `POST /api/todos`，请求体含合法 `title` 与 25 个未知字段（`x01`–`x25`，均在 16384 字节内）时返回 `400`，`fieldErrors` 最多包含 20 个字段键（按字段键 ASCII 码点升序取前 20 个）并额外包含非空 `_request` 表示截断
- **AND** `ownerA` 提交 `POST /api/todos`，请求体含合法 `title` 与不安全字段名（`__proto__`、`prototype`、`constructor`、长度 65 的字段名、包含换行/控制字符的字段名）时返回 `400`，该不安全字段名不得出现在 `fieldErrors` 中，`fieldErrors._request` 非空；服务端内部不得发生原型污染，响应与日志不包含原始危险键

### Requirement: 错误判定顺序与统一错误响应

所有非 2xx 响应 SHALL 使用统一 ErrorResponse：顶层仅含 error，含非空 code、非空 message 与可选 fieldErrors；成功 JSON 使用 application/json; charset=utf-8，204 无响应体，405 带 Allow，429 带 Retry-After；所有响应带 Cache-Control: no-store。状态码/错误码 MUST 对应 3.8 表（400/401/404/405/409/413/414/415/429/500 及全部错误码）。判定顺序 MUST 为 路由→401→429→单资源 404→414→415→413→400→POST 幂等/配额 409→2xx；验证失败先于配额。所有 TODO_NOT_FOUND 原因使用同一固定 message，所有 INTERNAL_ERROR 原因使用同一通用固定 message；任何非 2xx 不得产生数据变更。

#### Scenario: E13 错误判定顺序与边界组合

- **WHEN** 依次构造以下组合：`ownerA` 无有效身份且 `POST` 携带错误 `Content-Type` 与 1MB 请求体；`ownerB` 对 A 的 `PATCH` 携带错误 `Content-Type`、1MB 请求体与非法 JSON；`ownerA` 对自有 A 的 `PATCH` 同时携带错误 `Content-Type`、1MB 请求体与非法 JSON；`ownerA` 对自有 A 的 `PATCH` 使用合法 `Content-Type` 且请求体为 `16385` 字节的非法 JSON；`ownerA` 对自有 A 的 `PATCH` 使用合法 `Content-Type`、小于 `16384` 字节的非法 JSON；`ownerA` 的 `POST` 使用合法 `Content-Type`、小体积 JSON 但缺少 `title`；`ownerA` 在已达到写限流时提交非法 `POST`；`ownerA` 在已达到配额时提交非法 `POST`（`title: ""`）
- **THEN** 上述请求依次返回：`401 UNAUTHENTICATED`；`404 TODO_NOT_FOUND`；`415 UNSUPPORTED_MEDIA_TYPE`；`413 PAYLOAD_TOO_LARGE`；`400 INVALID_REQUEST`（`fieldErrors._request` 非空）；`400 INVALID_REQUEST`（`fieldErrors.title` 非空）；`429 RATE_LIMITED`；`400 INVALID_REQUEST`（校验先于配额判定）
- **AND** 所有请求不产生数据变更；`404` 响应符合 E2 的统一响应要求；错误结构均符合 3.7/3.8

### Requirement: 路径解码、请求体与查询参数位置

路径 MUST 先按模板匹配，再对 todoId 分段做一次 UTF-8 百分号解码并按 ID 格式校验；非法百分号编码、非法 UTF-8、%2F、%5C 或其他不匹配格式的 todoId SHALL 返回 404 TODO_NOT_FOUND（不返回 400/405）。POST/PATCH/DELETE 的任意查询参数 MUST 按未知参数返回 400 INVALID_REQUEST 并包含对应安全字段键；GET/DELETE 携带的请求体 MUST 被忽略、不解析且不校验 Content-Type，不改变成功结果，但读取/丢弃必须有大小上限；空查询串（单独 ?）与无查询串等价。

#### Scenario: E18 路径解码、请求体位置与查询参数位置

- **WHEN** `ownerA` 以合法身份请求 `GET`、`PATCH`、`DELETE /api/todos/{segment}`，其中 `{segment}` 为 `%ZZ`、`%FF`、`%2F`、`%5C` 或一次解码后不匹配 ID 格式的其他编码段
- **THEN** 均返回 `404` `TODO_NOT_FOUND`（先按路径模板匹配，再解码一次，再按所有者作用域解析），不包含 `fieldErrors`，不创建、修改或删除数据，不因编码差异返回 `400`/`405`
- **AND** `ownerA` 在 `POST /api/todos?foo=bar`、`PATCH /api/todos/{A.id}?foo=bar`、`DELETE /api/todos/{A.id}?foo=bar`、`GET /api/todos/{A.id}?foo=bar` 中携带任意查询参数时，均返回 `400` `INVALID_REQUEST`，`fieldErrors.foo` 非空，且无数据变更
- **AND** `ownerA` 对 `GET /api/todos`、`GET /api/todos/{A.id}` 携带非空请求体（即使 `Content-Type` 不是 `application/json`）时忽略请求体，返回与无请求体时相同的 `200` 结果；对 `DELETE /api/todos/{A.id}` 携带非空请求体且不提供 `Content-Type` 时仍返回 `204` 并删除 A；空查询串（单独 `?`）与无查询串等价

### Requirement: POST 幂等键

POST /api/todos 可携带 Idempotency-Key（匹配 ^[A-Za-z0-9_-]{8,128}$；非法值返回 400 且 fieldErrors._request 非空、不绑定 key；其他方法忽略该头）。作用域为 (ownerId, POST /api/todos, key)，不同所有者同 key 独立；只有 201 成功创建绑定并保存完整响应 24 小时，过期视为新 key。指纹为校验并归一化后的请求体（应用默认值，JSON 键顺序不敏感）；相同指纹重放 SHALL 返回完全相同的 201 与响应体且不新增记录；不同指纹返回 409 IDEMPOTENCY_CONFLICT；同 key 并发最多创建一个请求，其余等待并返回相同响应，等待超过可配置有限上限返回 409 IDEMPOTENCY_IN_PROGRESS；已达配额时已绑定 key 的相同重放仍返回原 201。

#### Scenario: S16 `POST` 幂等键：重放、并发去重与过期

前置：`ownerA` 初始列表 `total` 为 `N`。

- **WHEN** `ownerA` 提交 `POST /api/todos`，携带 `Idempotency-Key: key-0001`，请求体为 `{ "title": "幂等任务" }`
- **THEN** 返回 `201` 响应 R1，`id` 为 `X`，列表 `total` 为 `N+1`
- **AND** 以同 key 重放相同请求体，以及语义等价请求体 `{ "title": "幂等任务", "description": "", "dueDate": null, "priority": "medium" }` 时，均返回 `201` 且响应体与 R1 完全一致（同一 `id`、`createdAt`、`updatedAt`），`total` 仍为 `N+1`、不新增记录
- **AND** 以新 key `key-0002` 并发发送 2 个相同请求体的 `POST` 时，仅新增 1 条记录（`total=N+2`）；所有 `201` 响应的 `id` 相同；其余响应要么是与该 `id` 相同的 `201`，要么是 `409 IDEMPOTENCY_IN_PROGRESS`，不得出现第二个不同 `id`
- **AND** 注入时钟前进 24 小时 1 秒后，`ownerA` 以 `key-0001` 再次提交相同请求体时，原绑定已过期，作为新请求创建新记录，返回 `201` 与新 `id`

#### Scenario: E14 `Idempotency-Key` 非法、冲突与处理中

- **WHEN** `ownerA` 提交 `POST /api/todos` 且 `Idempotency-Key` 分别为：短于 8 字符、长于 128 字符、包含空格/`!`/非 ASCII 字符
- **THEN** 每个请求返回 `400` `INVALID_REQUEST`，`fieldErrors._request` 非空，不创建记录，不绑定 key
- **AND** `ownerA` 使用 `key-0001` 成功创建 R1 后，以同 key 提交不同归一化请求体（如 `{ "title": "另一个任务" }`）时返回 `409` `IDEMPOTENCY_CONFLICT`，不包含 `fieldErrors`，不新增记录，原记录 R1 不变
- **AND** `ownerB` 使用相同 key `key-0001` 提交相同请求体时，因 key 作用域按所有者隔离，返回 `201` 并为其创建独立记录，不影响 `ownerA`
- **AND** 同 key 的首个请求仍在处理且超过配置的处理中等待上限时，后续同 key 请求返回 `409` `IDEMPOTENCY_IN_PROGRESS`，不包含 `fieldErrors`，不新增记录；首个请求成功后，后续重放返回与首个成功响应相同的 `201`

### Requirement: 并发原子性与线性化

同一记录的创建、更新、删除 MUST 以 (ownerId, id) 为条件原子执行（单语句或事务），同一请求字段修改、completed/completedAt/updatedAt 转换一起生效或回滚。并发写按提交顺序线性化：不同字段并发 PATCH 均保留；同字段以最后提交者为准（LWW），不返回冲突错误；无变化判定与状态转换基于提交前当前记录原子计算；completed 并发转换始终满足 completed=false⇒completedAt=null 与 completed=true⇒createdAt≤completedAt≤updatedAt；PATCH 与 DELETE 并发最终不存在记录且无部分状态；每个列表响应为自洽快照，不承诺跨请求分页一致；配额检查与插入原子，并发不超配额。

#### Scenario: S15 并发操作：不同字段不丢失、状态不撕裂

前置：`ownerA` 有 A1（`title: "Old"`、`priority: "low"`、`completed: false`）、A2（active）、A3（active）；记录各自初始 `updatedAt`。

- **WHEN** `ownerA` 并发提交 A1 的 `PATCH { "title": "并发标题" }` 与 `PATCH { "priority": "high" }`
- **THEN** 两个响应均为 `200`；A1 最终 `title` 为 `"并发标题"` 且 `priority` 为 `"high"`（不同字段并发不丢失），其他字段不变，`updatedAt` 严格晚于初始值
- **AND** 对 A2 并发提交 `PATCH { "completed": true }` 与 `PATCH { "completed": false }` 时，两个响应均为 `200`（无变化者按幂等返回）；最终状态满足：要么 `completed=false` 且 `completedAt=null`，要么 `completed=true` 且 `completedAt` 非空并满足 `createdAt <= completedAt <= updatedAt`；`updatedAt` 严格晚于初始值，不存在撕裂状态
- **AND** 对 A3 并发提交 `PATCH { "title": "待删除" }` 与 `DELETE /api/todos/{A3.id}` 时，`DELETE` 返回 `204`，`PATCH` 返回 `200` 或 `404 TODO_NOT_FOUND`；最终 A3 不存在，之后对 A3 的 `GET`/`PATCH`/`DELETE` 均返回 `404`，列表与 `total` 不包含 A3
- **AND** 在分页读取 A1 所属列表期间并发创建/删除记录（由测试屏障控制交错）时，每个列表响应的 `items`、`page`、`pageSize`、`total`、`totalPages` 相互自洽并符合当前过滤/分页公式；不要求跨请求的快照一致，所有请求结束后的下一次列表反映最终数据

### Requirement: 每所有者限流与配额

写桶（POST/PATCH/DELETE）默认 30 次/UTC 分钟，读桶（GET）默认 120 次/UTC 分钟；阈值 MUST 可配置为有限正整数，生产不得无限；固定窗口按 UTC 整分钟，所有已认证请求（含 400/404/409/413/415、幂等重放与成功请求）计入对应桶，429 拒绝不再计入；超限 SHALL 返回 429 RATE_LIMITED、无 fieldErrors、Retry-After 为 1–60 整数、无数据副作用；窗口重置后恢复；不同所有者互不影响。单所有者最多 10000 条待办（默认，可配置有限正整数），有效新建超限 SHALL 返回 409 QUOTA_EXCEEDED（无 fieldErrors、无新记录）；400 校验先于配额；删除释放配额；并发仅剩一个名额时仅一个成功；已绑定幂等键重放不受配额阻塞。宿主/网关 MUST 对未认证流量实施来源 IP 限流并记录部署基线。

#### Scenario: E15 每所有者限流

- **WHEN** 测试配置写限流为每 UTC 分钟 2 次、读限流为每 UTC 分钟 2 次；同一 UTC 分钟内，`ownerA` 先发送两次非法 `POST`（`title: ""`，均返回 `400`），再发送合法 `POST`；另在同一分钟发送两次 `GET /api/todos` 后再发送第三次 `GET /api/todos`
- **THEN** 第三次写请求返回 `429` `RATE_LIMITED`，`error.message` 非空，不包含 `fieldErrors`，响应头 `Retry-After` 为 `1–60` 的整数秒；第三次写请求不创建记录
- **AND** 第三次列表读请求同样返回 `429` `RATE_LIMITED`、不含 `fieldErrors`、`Retry-After` 为 `1–60`，不读取列表数据
- **AND** `ownerB` 在同一分钟的请求不受 `ownerA` 限流影响；`GET` 详情与 `GET` 列表共享读桶，`POST`/`PATCH`/`DELETE` 共享写桶；同一资源被 `404`/`400`/`415`/`413` 拒绝的请求也计入对应桶
- **AND** 注入时钟前进到下一个 UTC 分钟后，`ownerA` 的合法请求重新被处理（`POST` 返回 `201`，`GET` 返回 `200`）

#### Scenario: E16 单所有者配额上限

- **WHEN** 测试配置单所有者配额为 2；`ownerA` 有 2 条待办（A 活跃、B 已完成）；同一 UTC 分钟内先提交合法 `POST` 新待办（未达限流）、再提交非法 `POST`（`title: ""`）、随后删除 B 并再次提交合法 `POST`
- **THEN** 第一次合法 `POST` 返回 `409` `QUOTA_EXCEEDED`，不包含 `fieldErrors`，`total` 保持为 2；非法 `POST` 返回 `400`（校验先于配额）；删除 B 后合法 `POST` 返回 `201`，`total` 恢复为 2
- **AND** 当 `ownerA` 处于配额上限时，对已绑定 `Idempotency-Key` 的相同请求重放仍返回原 `201` 且不新增记录，不返回 `409`
- **AND** 当只剩 1 个配额名额时并发提交两个合法新 `POST`（不同 key 或均无 key），恰有一个返回 `201`、另一个返回 `409 QUOTA_EXCEEDED`，最终 `total` 不超过配额

### Requirement: 存储故障、500 与日志脱敏

未预期存储/服务器异常（含定位读取、计数、取数、详情读取、写入、提交、提交结果未知、ID 连续冲突失败）SHALL 返回 500 INTERNAL_ERROR、无 fieldErrors、统一通用 message，不泄露堆栈/SQL/表名/路径/ownerId/userId/title/description，不产生部分写入或脏数据，读取失败不得伪装为空列表/空详情；提交结果未知不得返回 2xx，相同幂等键重试最终至多产生一条已提交记录。服务端日志 MAY 记录 requestId、路由模板、方法、状态码、错误码与耗时，MUST NOT 记录请求体、title、description、ownerId/userId、Cookie、令牌或 Authorization 头。

#### Scenario: E12 未预期的服务器或存储异常

- **WHEN** 通过故障注入或测试替身分别模拟以下未预期失败：创建/更新/删除遇到存储写入或提交失败、所有权定位读取失败、分页计数查询失败、分页取数查询失败、详情读取失败、提交结果未知
- **THEN** 五个入口均返回 `500`，`error.code` 为 `"INTERNAL_ERROR"`，`error.message` 为统一的非空通用提示，不包含堆栈、SQL、表名、文件路径、`ownerId`/`userId`、`title`/`description`，不包含 `fieldErrors`
- **AND** 失败请求不产生部分写入或脏数据，已有待办保持原状；创建失败不新增记录；删除失败保留原记录；更新失败全部字段（含 `updatedAt`、`completedAt`）不变
- **AND** 读取失败时返回上述 `500` 错误，不伪装成 `200` 空列表或空详情
- **AND** 提交结果未知时服务端不得返回 `2xx`；携带相同 `Idempotency-Key` 的重试最终只能产生至多一条已提交记录（见 3.11）
- **AND** 服务端错误日志包含可关联的 `requestId`、路由模板、状态码与错误码，但不包含请求体、`title`、`description`、`ownerId`/`userId`、Cookie/令牌/Authorization 头；测试通过日志捕获验证脱敏

### Requirement: 安全与宿主集成基线

模块 MUST 只信任宿主在请求作用域注入的已认证身份上下文，不得从请求体、查询参数、路径、Cookie 内容或自定义头直接推导所有者；身份缺失/无效/失效按 401 处理。若宿主提供本地免登录模式，只能作为适配层策略、仅监听 loopback 并拒绝非回环来源，对模块仍表现为有效上下文，解析失败仍 401，且不得放宽所有权、限流或配额。若宿主使用 Cookie/Session 认证，MUST 对 POST/PATCH/DELETE 强制 CSRF 防护（Origin/Referer 或 CSRF Token）与 SameSite Cookie，跨站状态变更须在进入模块前被拒绝（403）且无副作用；CORS 启用时 MUST 使用显式来源白名单，禁止 * 与凭据组合。所有响应 Cache-Control: no-store，不输出所有者值或内部字段。

#### Scenario: B1 安全基线：响应不缓存、loopback 限制与身份缺失
- **WHEN** 本地免登录适配收到非回环来源请求，或身份解析器返回缺失/无效上下文，以及检查任意成功与错误 API 响应
- **THEN** 非回环请求与身份缺失/无效均按 `401 UNAUTHENTICATED` 处理且无任何数据读写；本地适配仅允许 loopback 来源且模块不存在未认证旁路
- **AND** 所有响应（含 `204` 与错误响应）包含 `Cache-Control: no-store`，不暴露 `ownerId`/`userId` 的值或内部存储字段；若宿主采用 Cookie/Session，跨站状态变更必须由宿主在进入模块前拒绝（`403`）且无副作用，CORS 不得将 `*` 与凭据组合

### Requirement: 持久化、索引与查询约束

数据 MUST 持久化并满足所有者作用域与不变量：id 为主键且使用二进制/区分大小写排序规则，ownerId 非空不可变，title/description 使用完整 Unicode 编码，dueDate 使用规范 YYYY-MM-DD 定长字符串（不依赖数据库 DATE 范围），并维持 completed 与 completedAt 不变量；幂等键记录与创建同事务绑定，已使用 id 注册表保证删除后的 id 不复用。必需索引至少覆盖 (ownerId, createdAt DESC, id DESC) 与 (ownerId, completed, createdAt DESC, id DESC)。所有业务查询 MUST 带 ownerId 条件并禁止 N+1；列表 total 计数使用所有者索引，偏移超过 total 时只计数并返回空页；不得在数据库外先读取再按所有者过滤。

#### Scenario: P1 10,000 条规模分页与查询约束
- **WHEN** 单所有者拥有 10,000 条待办并以 `pageSize=100` 遍历 `page=1..100`；以及 `ownerB` 有 10,000 条而 `ownerA` 仅 1 条时查询 `ownerA` 列表
- **THEN** 遍历结果恰为 10,000 条唯一 `id`，顺序符合 `createdAt` 降序、并列按 `id` ASCII 字节序降序，`total=10000`、`totalPages=100`，页间无重复/遗漏
- **AND** `ownerA` 列表查询计划使用所有者索引且不扫描 `ownerB` 的行；每次列表请求存储查询次数不超过 2 次（计数 + 取页，或窗口函数 1 次）且无按结果逐行查询（N+1）；`GET` 详情不超过 1 次存储查询；写操作为有界次数查询/事务（不随数据量增长）

### Requirement: 性能预算与超限保护

在技术设计记录的参考环境中，对单所有者 10,000 条数据集预热后每类请求执行 100 次，p95 延迟 MUST 满足：非 keyword 列表 ≤300ms、keyword 列表 ≤800ms、GET 详情/PATCH/DELETE ≤150ms、POST ≤200ms；不得出现跨所有者全表扫描、超时或 5xx。对 S15/S16/E16 并发场景各重复 100 轮 MUST 全部保持不变量，无重复 id、无超配额、无撕裂状态、无非预期 500。以 chunked 流发送 1MB 请求体时 SHALL 返回 413，服务端在累计读取超过 16384 字节后 MUST 立即停止读取（最多多读一个传输块），不得完整缓冲该请求体，并关闭连接或有界排空。

#### Scenario: P2 参考环境性能预算
- **WHEN** 在技术设计记录的参考环境（CPU、内存、数据库类型/版本、存储介质与进程配置）中，对单所有者 10,000 条数据集预热后，每类请求执行 100 次
- **THEN** 非 `keyword` 列表 p95 延迟 ≤300ms，`keyword` 列表 p95 延迟 ≤800ms，`GET` 详情/`PATCH`/`DELETE` p95 延迟 ≤150ms，`POST` p95 延迟 ≤200ms；无跨所有者全表扫描、超时或 5xx

#### Scenario: P3 并发与幂等压力
- **WHEN** 将 S15 并发、S16 幂等、E16 配额场景各重复执行 100 轮
- **THEN** 每轮均满足对应断言，无重复 `id`、无超配额、无撕裂状态、无非预期 500

#### Scenario: P4 超限请求体流式保护
- **WHEN** 以 chunked 流发送 1MB 请求体到 `POST`/`PATCH`
- **THEN** 返回 `413 PAYLOAD_TOO_LARGE`；测试流记录服务端在累计读取超过 16384 字节后即停止，实际读取量小于完整 1MB 且最多多读一个传输块，服务端未完整缓冲该请求体；连接随后关闭或在有界字节内排空
