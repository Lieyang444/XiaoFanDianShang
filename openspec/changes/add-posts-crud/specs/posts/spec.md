# posts Specification

## ADDED Requirements

### Requirement: 文章读写 CRUD 与公开可见性

系统 MUST 提供 `GET /api/posts`、`GET /api/posts/{id}`（公开，仅返回 `status=published` 的文章）、`POST /api/posts`、`PUT /api/posts/{id}`、`DELETE /api/posts/{id}`（需登录且仅作者本人可修改或删除）。公开列表按 `createdAt DESC, id DESC` 排序，`page` 从 1 起、`size` 缺省 20、超过 50 时钳制为 50。草稿与不存在文章的详情统一返回 `404 NOT_FOUND`。创建成功返回 `201`，删除成功返回 `204` 空体，其余成功返回 `200`。

#### Scenario: 公开列表只返回已发布文章

- **WHEN** 游客调用 `GET /api/posts`，库中同时存在已发布与草稿文章
- **THEN** 返回 `200`，响应为 `{code:"OK", message:"success", data:{items,total,page,size}}` 封套，`total` 仅统计已发布文章且 `items` 不含草稿
- **AND** 默认 `page=1`、`size=20`，`size=999` 被钳制为 `50`，`page=0`、`size=0` 或非整数返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指向 `page`/`size`

#### Scenario: 草稿与不存在文章详情同形

- **WHEN** 调用方请求 `GET /api/posts/{id}`，目标为草稿文章或不存在的文章
- **THEN** 返回 `404 NOT_FOUND`，`message` 均为「文章不存在」
- **AND** 已发布文章返回 `200` 与 `{code:"OK", message:"success", data:{id,authorId,title,content,coverImage,tags,status,createdAt,updatedAt}}`，响应中不出现 Entity

#### Scenario: 创建文章默认草稿并绑定作者

- **WHEN** 已登录用户携带 `Idempotency-Key` 提交 `POST /api/posts`，请求体为 `{"title":"标题","content":"# Markdown 正文"}`
- **THEN** 返回 `201`，`data.authorId` 等于当前登录用户 ID、`data.status` 为 `draft`、`data.tags` 为 `[]`，响应使用 `BaseResponse` 封套
- **AND** 请求体中传入 `authorId` 等白名单外字段返回 `400 INVALID_REQUEST`，`fieldErrors` 指向该字段

#### Scenario: 更新与删除仅限作者

- **WHEN** 作者本人或其他已登录用户调用 `PUT /api/posts/{id}` 或 `DELETE /api/posts/{id}`
- **THEN** 作者本人更新返回 `200` 与更新后的文章，删除返回 `204` 空体且记录被物理删除
- **AND** 非作者返回 `403 FORBIDDEN` 且数据零变化；目标不存在返回 `404 NOT_FOUND`

### Requirement: 文章字段与校验契约

`PostEntity` MUST 继承 `BaseEntity`（`id`/`createdAt`/`updatedAt`），业务字段为 `authorId`、`title`、`content`（Markdown）、`coverImage`、`tags`（数据库 JSON 列）、`status`（`draft|published`）。标题去空白后 1–200 字符；正文必填非空白且不超过 100000 字符；封面可选且必须为 `https://` 地址（不超过 500 字符）；`tags` 为字符串数组（最多 20 个、每个 1–50 字符）；`status` 缺省 `draft` 且仅允许 `draft`/`published`。校验失败 MUST 返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指向对应字段，且不产生任何副作用。

#### Scenario: 字段非法时拒绝且无副作用

- **WHEN** 创建或更新文章时 `title` 缺失/全空白/超过 200 字符、`content` 缺失/全空白、`coverImage` 非 `https://`、`tags` 超过 20 个或包含空标签/超长标签、`status` 非 `draft`/`published`
- **THEN** 返回 `400 INVALID_REQUEST`，`fieldErrors` 键为对应字段名
- **AND** 不插入或更新任何文章记录

#### Scenario: 更新保留省略状态并替换可选字段

- **WHEN** 作者更新文章且请求体省略 `status`、`coverImage` 与 `tags`
- **THEN** 返回 `200`，`status` 保持原值、`coverImage` 为 `null`、`tags` 为 `[]`、`updatedAt` 刷新而 `createdAt` 不变
- **AND** 创建时显式传入 `status:"published"` 与合法 `tags` 返回 `201`，`tags` 以 JSON 数组落库并原样返回

### Requirement: 文章写入的 JWT 认证与幂等

`POST`/`PUT`/`DELETE /api/posts/**` MUST 要求有效 `Authorization: Bearer <token>`（由现有 `JwtAuthenticationFilter` 提取并认证，作者 ID 取自认证主体 `UserPrincipal.id`）；缺失或无效令牌 MUST 返回 `401 UNAUTHENTICATED`。写接口 MUST 遵循平台幂等规则（`Idempotency-Key` 必填）。公开读接口 MUST 无需令牌即可访问。

#### Scenario: 未登录写操作被拒绝

- **WHEN** 未携带 `Authorization` 或携带无效令牌调用 `POST /api/posts`、`PUT /api/posts/{id}`、`DELETE /api/posts/{id}`
- **THEN** 返回 `401 UNAUTHENTICATED`
- **AND** 不创建、不修改、不删除任何文章

#### Scenario: 公开读无需认证且写接口需要幂等键

- **WHEN** 匿名调用 `GET /api/posts` 或 `GET /api/posts/{id}`，或已登录用户不带 `Idempotency-Key` 调用 `POST /api/posts`
- **THEN** 公开读返回 `200`
- **AND** 缺少 `Idempotency-Key` 的写请求返回 `400 IDEMPOTENCY_KEY_REQUIRED`；OpenAPI 中写接口标注 `bearerAuth` 与必填 `Idempotency-Key`，公开读不标注
