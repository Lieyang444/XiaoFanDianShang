# Spec Delta

## Purpose

为电商平台 Auth 模块提供注册、登录、邮箱验证激活、当前用户查询/修改/注销、管理员锁定/解锁、令牌鉴权、四态账号状态机、安全边界与统一错误契约。完整场景矩阵见已批准规格 `docs/specs/auth-module.md`（v1.0）。

## ADDED Requirements

### Requirement: 安全边界：响应与日志禁止敏感字段

所有认证相关 Response（成功、错误、管理员入口、字段错误、`500`）MUST 使用显式白名单字段映射生成，顶级与嵌套键名（小写化并去除下划线后比较）MUST NOT 包含 `password_hash`、`password`、`salt`、`password_salt`、`verification_code`、`email_verification_code` 或等价字段；响应字符串值、错误消息与服务端日志 MUST NOT 泄露明文密码、验证码明文、密码哈希/盐值或完整令牌。密码 MUST 以带盐慢哈希存储；验证码 MUST 以不可逆摘要存储且仅经受控投递通道发送。

#### Scenario: E12 全部响应递归扫描无禁止字段

- **WHEN** 遍历注册、登录、邮箱验证、查询/修改/注销当前用户、管理员状态入口的成功与错误响应
- **THEN** `UserResponse` 恰好包含 `id`、`username`、`nickname`、`email`、`role`、`status`、`createdAt`，`AuthResponse` 恰好包含 `token`、`user`，`ErrorResponse` 顶层仅包含 `error`
- **AND** 递归扫描所有响应键名（`error.fieldErrors` 对象本身的校验字段标识键除外，按错误契约仅回显字段名且不回显字段值）均不命中禁止字段清单，错误消息与 `fieldErrors` 值不含堆栈、SQL、密码、验证码、盐值或哈希值

#### Scenario: S11 验证码不可见

- **WHEN** 客户端提交带邮箱的注册请求并完成验证流程
- **THEN** 所有响应（注册 `201`、`403 EMAIL_UNVERIFIED`、验证成功/失败）与应用日志均不包含验证码明文或 `verification_code` 字段
- **AND** 验证码仅由测试注入的投递适配器捕获，持久化中为不可逆摘要

### Requirement: 用户状态机与状态响应码

用户状态 MUST 为 `active`、`locked`、`deleted`、`email_unverified` 四态枚举；以该账号身份认证或访问时，状态 MUST 映射到 HTTP 响应码 `200`、`423`、`401`、`403`，并返回错误码 `ACCOUNT_LOCKED`、`ACCOUNT_DELETED`、`EMAIL_UNVERIFIED`。状态只能由服务端依据迁移表变更，客户端提交的 `status` MUST 被拒绝；`deleted` 为不可逆终态且用户名永久占用。

#### Scenario: S4 locked 状态返回 423 且可解锁恢复

- **WHEN** 管理员将 `active` 账号置为 `locked` 后，该账号使用正确密码登录或携带旧令牌访问 `GET /api/users/me`、`PUT /api/users/me`、`DELETE /api/users/me`
- **THEN** 每次响应均为 `423`，`error.code` 为 `ACCOUNT_LOCKED`，不签发令牌且不修改数据
- **AND** 使用错误密码登录仍返回 `401 INVALID_CREDENTIALS`；管理员解锁为 `active` 后登录与旧令牌访问恢复 `200`

#### Scenario: S5 deleted 状态返回 401 且终态不可逆

- **WHEN** `active` 账号调用 `DELETE /api/users/me` 后，再使用正确密码登录、携带旧令牌访问或由管理员尝试恢复
- **THEN** 注销返回 `204` 空响应体；后续登录与受保护访问均返回 `401 ACCOUNT_DELETED`
- **AND** 管理员变更状态返回 `409 INVALID_STATE_TRANSITION`；相同用户名重新注册返回 `409 USERNAME_EXISTS` 且账号保持 `deleted`

#### Scenario: S3/S6 email_unverified 状态返回 403 且验证后激活

- **WHEN** 客户端以带 `email` 的请求注册账号（初始状态 `email_unverified`），随后使用错误验证码、过期验证码或正确验证码调用 `POST /api/auth/verify-email`
- **THEN** 登录与受保护访问均返回 `403 EMAIL_UNVERIFIED`，允许自助注销为 `deleted`
- **AND** 错误验证码或不存在用户返回 `400 INVALID_VERIFICATION_CODE`，过期返回 `400 VERIFICATION_CODE_EXPIRED`，正确验证码返回 `200 AuthResponse` 且状态迁移为 `active`
- **AND** 对 `locked` 账号提交验证码校验返回 `423 ACCOUNT_LOCKED`，状态不变

#### Scenario: S7/E7/E11 迁移表与非法迁移

- **WHEN** 管理员状态入口提交 `status` 为 `active`、`locked`、`email_unverified`、`deleted`、缺失或非字符串，且目标账号覆盖四种状态
- **THEN** 仅 `active` 与 `locked` 为合法目标值，其余返回 `400 INVALID_REQUEST` 且 `fieldErrors.status` 非空
- **AND** `active↔locked` 合法，`email_unverified→active` 合法，`locked→deleted` 与对 `deleted` 的任何状态变更返回 `409 INVALID_STATE_TRANSITION`，对 `locked` 目标 `locked`、`active` 目标 `active` 为幂等 `200`

### Requirement: 注册、登录与邮箱验证契约

`POST /api/auth/register` SHALL 校验字段后返回 `201 AuthResponse`，未提供 `email` 时状态为 `active`，提供时状态为 `email_unverified` 并投递验证码；`POST /api/auth/login` MUST 先校验字段（`400`）再核验凭据（统一 `401 INVALID_CREDENTIALS`，不区分用户不存在与密码错误）最后执行状态门禁；`POST /api/auth/verify-email` MUST 按字段（`400`）→ 状态门禁 → 验证码比对顺序处理。

#### Scenario: S1 注册成功（无邮箱）

- **WHEN** 客户端提交 `POST /api/auth/register`，`username` 为 `"  alice_01  "`、`password` 为 `"secret123"`、`nickname` 为 `"  爱丽丝  "`
- **THEN** 返回 `201`，`user.username` 为 `"alice_01"`、`nickname` 为 `"爱丽丝"`、`email` 为 `null`、`role` 为 `"USER"`、`status` 为 `"active"`
- **AND** 返回的 `token` 调用 `GET /api/users/me` 返回 `200` 且用户一致

#### Scenario: S2 登录成功与凭据失败不可枚举

- **WHEN** `active` 账号分别以正确密码、错误密码、不存在的用户名调用 `POST /api/auth/login`
- **THEN** 正确密码返回 `200 AuthResponse`（`user.status` 为 `active`）
- **AND** 错误密码与不存在用户均返回 `401 INVALID_CREDENTIALS`，两响应 `code` 与固定 `message` 完全一致且不含令牌

#### Scenario: S10/E1/E2/E3 字段边界与唯一性

- **WHEN** 客户端提交非法用户名（2/33 字符或非法字符）、非法密码（5/65 码点或非字符串）、非法昵称（33 码点）或非法邮箱，或登录字段缺失/空白，或重复用户名注册
- **THEN** 字段非法返回 `400 INVALID_REQUEST`，`fieldErrors` 精确包含全部非法字段，不产生账号或令牌
- **AND** 边界合法值（用户名 3/32 字符、密码 6/64 码点）返回 `201`；重复用户名返回 `409 USERNAME_EXISTS`

### Requirement: 当前用户查询、资料修改与注销

`GET /api/users/me` SHALL 返回 `200 UserResponse`；`PUT /api/users/me` SHALL 仅接受 `nickname` 并去除首尾空白后校验 1–32 个 Unicode 码点；`DELETE /api/users/me` SHALL 将 `active` 或 `email_unverified` 账号迁移为 `deleted` 并返回 `204`。

#### Scenario: S8/S9 查询与修改昵称

- **WHEN** `active` 用户使用有效令牌调用 `GET /api/users/me`，再提交 `PUT /api/users/me` 且 `nickname` 为 `"  新昵称  "`
- **THEN** 查询响应 `200` 且恰好包含白名单七字段；修改返回 `200`，`nickname` 为 `"新昵称"`，后续查询一致
- **AND** 纯空白或 33 码点昵称返回 `400 INVALID_REQUEST` 且 `fieldErrors.nickname` 非空；重复提交相同昵称返回 `200` 且结果一致

#### Scenario: S5 注销成功

- **WHEN** `active` 用户使用有效令牌调用 `DELETE /api/users/me`
- **THEN** 返回 `204` 无响应体，账号状态变为 `deleted`

### Requirement: 令牌鉴权与判定顺序

受保护入口 MUST 校验 `Authorization: Bearer <token>`，缺失、格式错误、篡改、错误密钥、过期或无法解析均返回 `401 UNAUTHENTICATED`；判定顺序 MUST 为路由（`404 ROUTE_NOT_FOUND`/`405 METHOD_NOT_ALLOWED` + `Allow`）→ 令牌（`401 UNAUTHENTICATED`）→ 状态门禁（`401 ACCOUNT_DELETED`/`423 ACCOUNT_LOCKED`/`403 EMAIL_UNVERIFIED`）→ 请求体解析与字段校验（`400`/`415`/`413`）→ 业务处理；非 `ADMIN` 调用 `/api/admin/**` 返回 `403 FORBIDDEN`。

#### Scenario: E5 无效令牌

- **WHEN** 客户端分别携带缺失、非 `Bearer ` 前缀、空令牌、随机字符串、篡改签名、错误密钥与过期令牌调用 `GET /api/users/me`
- **THEN** 均返回 `401 UNAUTHENTICATED` 且响应不泄露令牌解析失败原因、不读取或修改数据

#### Scenario: E6 非管理员访问管理员状态入口

- **WHEN** 未认证调用者、普通用户、商家与非 `active` 状态令牌调用 `POST /api/admin/users/{userId}/status`
- **THEN** 未认证返回 `401 UNAUTHENTICATED`；其余返回 `403 FORBIDDEN`（不使用状态机错误码），且不改变目标账号状态

#### Scenario: E8/E9 判定顺序与路由方法错误

- **WHEN** 构造未认证/各非 `active` 状态/`active` 状态携带非法请求体的 `PUT /api/users/me`，以及未知路径与已匹配路径的错误方法请求
- **THEN** 依次返回 `401 UNAUTHENTICATED`、`423 ACCOUNT_LOCKED`、`403 EMAIL_UNVERIFIED`、`401 ACCOUNT_DELETED`、`400 INVALID_REQUEST`
- **AND** 未知路径返回 `404 ROUTE_NOT_FOUND`，方法不支持返回 `405 METHOD_NOT_ALLOWED` 且 `Allow` 头准确

### Requirement: 请求体严格解析与统一错误契约

认证写入口 MUST 仅接受 `application/json`（可选 `charset=utf-8`）、`Content-Encoding` 缺失或 `identity`，否则返回 `415 UNSUPPORTED_MEDIA_TYPE`；请求体超过 `16384` 字节 MUST 返回 `413 PAYLOAD_TOO_LARGE`；非法 JSON、空体、非对象、重复键、非法 UTF-8/BOM、嵌套超 32 层、未知字段与只读字段 MUST 返回 `400 INVALID_REQUEST`（非法体写入 `fieldErrors._request`）；所有非 `2xx` 响应 MUST 为 `{"error":{"code","message","fieldErrors"?}}` 且带 `Cache-Control: no-store`。

#### Scenario: E4 非法请求体与媒体类型

- **WHEN** 向认证写入口提交语法非法 JSON、空请求体、数组、重复键、错误 `Content-Type`、非 `identity` 的 `Content-Encoding` 或超过 `16384` 字节的请求体
- **THEN** 按规则返回 `400 INVALID_REQUEST`（`fieldErrors._request` 非空）、`415 UNSUPPORTED_MEDIA_TYPE` 或 `413 PAYLOAD_TOO_LARGE`
- **AND** 未知字段或只读字段（如 `status`、`role`、`password_hash`）返回 `400 INVALID_REQUEST` 并在 `fieldErrors` 中标识对应字段名，不修改数据

#### Scenario: E10 未预期异常统一 500

- **WHEN** 认证入口发生未预期的存储或服务器异常
- **THEN** 返回 `500`，`error.code` 为 `INTERNAL_ERROR`，`error.message` 为通用非空提示且不含 `fieldErrors`、堆栈、SQL 或敏感字段
- **AND** 失败请求不产生部分写入，日志脱敏且不含密码、验证码、令牌、`Authorization`、`password_hash`、`salt`


### Requirement: 真实邮件通道、开发环境外部取码与前端邮箱验证页

`app.mail.mode=smtp` 时验证码 MUST 通过标准 SMTP 作为真实邮件发送至注册邮箱，发送失败 MUST 返回统一 `500 INTERNAL_ERROR` 且注册事务回滚不留下账号；`app.mail.mode=file`（开发环境默认）时 MUST 将完整邮件写入外部目录 `dev-mail/*.eml`（默认后端运行目录），开发者 MUST 能从该文件读取验证码且任一 API 响应与应用日志仍不得包含验证码明文。前端 MUST 提供 `/verify-email` 页面（用户名 + 验证码），注册页 SHALL 支持可选邮箱并在注册后状态为 `email_unverified` 时引导至验证页，登录返回 `EMAIL_UNVERIFIED` 时 SHALL 引导至验证页，验证成功 MUST 持久化新令牌与 `active` 用户并跳转。

#### Scenario: M1 SMTP 真实投递与失败回滚

- **WHEN** 在 `app.mail.mode=smtp` 下提交带 `email` 的注册请求，并分别连接可用 SMTP 与不可用 SMTP
- **THEN** 可用 SMTP 收到包含 6 位验证码的 UTF-8 邮件（收件人为注册邮箱、主题包含「邮箱验证码」），`201` 响应与日志不包含验证码明文
- **AND** SMTP 发送失败时返回 `500 INTERNAL_ERROR`，错误消息不含 SMTP 细节或验证码，注册账号不落库（事务回滚）

#### Scenario: M2 开发环境 file 模式外部取码并验证成功

- **WHEN** 在 dev profile 默认 `file` 模式下提交带 `email` 的注册请求（`email_unverified`），随后从 `dev-mail/` 下最新 `.eml` 文件读取验证码并调用 `POST /api/auth/verify-email`
- **THEN** 注册 `201` 响应、错误响应与服务端日志均不包含验证码明文；外部 `.eml` 文件包含 `To`、主题与验证码
- **AND** 使用从外部文件读取的验证码调用验证接口返回 `200 AuthResponse` 且用户状态为 `active`

#### Scenario: M3 前端注册与登录引导至邮箱验证页

- **WHEN** 用户在注册页填写可选邮箱并提交，或未验证账号在登录页登录返回 `EMAIL_UNVERIFIED`
- **THEN** 注册页在收到 `email_unverified` 用户后跳转 `/verify-email` 并带上用户名与邮箱提示；登录页在收到 `EMAIL_UNVERIFIED` 时跳转 `/verify-email` 并提示邮箱尚未验证
- **AND** `/verify-email` 页面提交正确用户名与验证码后保存令牌并把用户状态更新为 `active`，跳转首页或原始 `redirect` 路径；页面提供返回登录与注册入口及开发环境 `dev-mail/` 取码提示


### Requirement: 核心 Auth API 入口与 Token 验证契约（auth-api v1.0）

核心后端 API MUST 提供 `POST /api/auth/register`（`201 AuthResponse`）与 `POST /api/auth/login`（`200 AuthResponse`）；Token 验证 MUST 复用 `GET /api/users/me`（显式验证并返回白名单 `UserResponse`）并配合受保护接口的 Bearer 过滤器，MUST NOT 新增独立的 validate/refresh/logout 服务端入口。每次认证 MUST 回查数据库当前账号状态。

#### Scenario: A6 令牌验证与账号状态即时联动

- **WHEN** `active` 账号的令牌有效期间被管理员锁定或账号被注销，随后使用旧令牌调用 `GET /api/users/me` 或 `PUT /api/users/me`
- **THEN** 立即返回 `423 ACCOUNT_LOCKED` 或 `401 ACCOUNT_DELETED`，不修改数据；解锁后旧令牌恢复 `200`
- **AND** 每个请求都回查数据库当前用户状态，不信任令牌签发时的状态快照；未知状态值按 `500 INTERNAL_ERROR` 拒绝放行

### Requirement: Token 声明、有效期与拒绝场景（auth-api v1.0）

Token MUST 为服务端密钥签名的 HS256 JWT，声明 MUST 包含 `sub`（username）、`uid`（用户 ID）、`role`、`iat`、`exp`，默认有效期 24 小时（`app.jwt.expiration-ms=86400000`）。刷新令牌、服务端登出吊销、登录/验证码限流、邮箱唯一性、密码复杂度、`rememberMe`、验证码重发本次 MUST 维持现状。

#### Scenario: A5 Token 缺失、无效、过期与 alg:none

- **WHEN** 不携带 `Authorization`、非 `Bearer` 前缀、空令牌、随机字符串、篡改签名、错误密钥、已过期或 `alg:none` 无签名令牌调用 `GET /api/users/me`
- **THEN** 均返回 `401 UNAUTHENTICATED`，不泄露解析失败原因，不返回用户资料；令牌对应账号不存在时同样按 `401 UNAUTHENTICATED` 处理
- **AND** 携带无效令牌访问公开接口（如 `GET /api/products`）按匿名处理，不阻断公开访问

### Requirement: 核心入口字段约束与错误响应安全边界（auth-api v1.0）

核心入口 MUST 严格校验请求体字段、JSON 结构与媒体类型，错误 MUST 统一为 `{"error":{"code","message","fieldErrors"?}}` 且所有响应带 `Cache-Control: no-store`；响应 MUST NOT 泄露敏感字段键与值，仅 `error.fieldErrors` 对象本身的校验字段标识键例外。

#### Scenario: A7/A8 核心入口字段约束、错误结构与安全扫描

- **WHEN** 向注册/登录入口提交未知字段（如 `rememberMe`、`role`、`status`）、`snake_case` 字段、非法字段值、非法 JSON/重复键/数组/`text/plain`/gzip 编码/超限请求体，或收集核心入口全部成功与错误响应
- **THEN** 分别返回 `400 INVALID_REQUEST`（`fieldErrors`）、`415 UNSUPPORTED_MEDIA_TYPE`、`413 PAYLOAD_TOO_LARGE`；错误响应顶层仅含 `error` 且 `error.code` 符合规格错误码表，响应带 `Cache-Control: no-store`
- **AND** 所有响应递归扫描（`error.fieldErrors` 的校验字段标识键除外）均不包含 `password_hash`/`password`/`salt`/`verification_code` 及其驼峰/下划线变体，`fieldErrors` 值与错误消息不含明文密码、验证码、哈希、盐或完整令牌
