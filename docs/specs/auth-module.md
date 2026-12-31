# Auth 用户认证与账号状态模块 Spec

| 项目 | 内容 |
|---|---|
| 模块 | Auth 用户认证、账号状态机与安全边界（双端平台版） |
| 文档版本 | v2.1（v2.0 平台约定改造 + Web 管理后台登录联通；以 `openspec/changes/refactor-platform-conventions/specs/platform/spec.md`、`docs/specs/platform-conventions-migration.md` 与 `openspec/changes/complete-admin-auth-integration/specs/admin-auth/spec.md` 为准） |
| 状态 | 已批准并实施（OpenSpec change `refactor-platform-conventions`、`complete-admin-auth-integration`） |
| 接口风格 | REST/JSON 逻辑契约 |
| 适用范围 | 运营（Web 管理后台，`ADMIN`）与买家（微信小程序，`BUYER`）两类角色 |

> v2.0 变更摘要：移除买家注册、邮箱验证码、邮件通道与 `email_unverified` 状态；移除 `MERCHANT` 角色与 `USER` 角色；新增买家微信登录 `POST /api/auth/wechat-login`（dev 支持 mock）；运营登录 `POST /api/auth/login` 仅 `ADMIN` 可成功；时间统一为服务端 UTC+8 ISO 8601（`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`）；所有写接口（两个登录入口除外）强制携带 `Idempotency-Key`。

## 1. 模块边界

### 1.1 包含的功能

| 能力 | 说明 | 入口 |
|---|---|---|
| 运营登录 | 账号密码登录，仅 `ADMIN` 可成功；否则 `403 FORBIDDEN`；凭据错误或账号不存在统一 `401 INVALID_CREDENTIALS` | `POST /api/auth/login` |
| 买家微信登录 | `{ code, nickname?, avatarUrl? }`：dev `app.wechat.mock=true` 用 `mock_` + SHA-256(code) 前 32 位稳定映射 openid；生产调用微信 `jscode2session`，失败或 `errcode != 0` 返回 `502 WECHAT_LOGIN_FAILED` 且不建用户；`users.openid` 唯一，重复登录复用同一账号并在携带昵称/头像时更新档案，新买家自动创建为 `BUYER`/`active`，默认昵称「微信用户」+ 4 位 | `POST /api/auth/wechat-login` |
| 查询当前用户 | 返回 `UserResponse` 白名单字段（含 `avatarUrl`、脱敏 `phone`） | `GET /api/users/me` |
| 修改当前用户资料 | `{ nickname?, avatarUrl?, phone? }` 至少一个字段；昵称 1–32 码点；`avatarUrl` 可为 `null`/空串清除或合法 `http(s)`/`/api/files/avatars/`；`phone` 为 11 位大陆手机号 | `PUT /api/users/me` |
| 上传头像 | `multipart/form-data` 字段 `file`，≤2MB，仅 jpeg/png/webp 且校验魔数，UUID 命名；返回 `UserResponse` | `POST /api/users/me/avatar` |
| 读取头像 | 公开只读，`name` 白名单 `^[a-f0-9-]+\.(jpg|jpeg|png|webp)$`，防路径穿越 | `GET /api/files/avatars/{name}` |
| 注销当前账号 | `active` → `deleted`（终态，不可恢复）；M1 保留不扩展、不纳入 M1 验收 | `DELETE /api/users/me` |
| 令牌鉴权 | `Authorization: Bearer <token>`，HS256；每次请求从数据库加载用户并执行状态门禁 | 受保护接口 |
| 账号状态机 | 三态 `active`/`locked`/`deleted` | 全部入口 |
| 运营锁定/解锁 | `POST /api/admin/users/{id}/status` 提交 `{"status":"active"|"locked"}`；`deleted` 终态返回 `409 INVALID_STATE_TRANSITION` | `ADMIN` |
| 安全边界 | 响应白名单、禁止 `password_hash`/`salt` 等敏感字段、错误与日志脱敏、BCrypt 密码存储 | 全部入口 |
| 输入校验与错误契约 | 严格 JSON（未知字段、重复键、非法 JSON 拒绝）、统一 `ErrorResponse` 与 `fieldErrors` | 全部入口 |

### 1.2 不包含的功能（Non-Goals）

- 买家注册、邮箱验证码、SMTP/文件邮件投递、`email_unverified` 状态（已删除）。
- `MERCHANT` 角色、多商户、店铺、商家后台（已删除）。
- 短信/推送验证码、找回密码、修改密码、刷新令牌（Refresh Token）、令牌吊销列表。
- 权限分级（MVP 运营为单一 `ADMIN` 角色）。
- 原生 App 或独立 H5 终端。

## 2. 角色与账号状态

| 角色 | 说明 | 登录方式 |
|---|---|---|
| `BUYER` | 买家（微信用户），小程序端使用 | 微信登录 |
| `ADMIN` | 运营（后台管理员），Web 管理后台使用 | 账号密码登录 |

| 状态值 | 语义 | 认证响应 | 错误码 |
|---|---|---|---|
| `active` | 正常可用 | `200` | — |
| `locked` | 已锁定（运营可解锁） | `423` | `ACCOUNT_LOCKED` |
| `deleted` | 已注销（终态，不可逆） | `401` | `ACCOUNT_DELETED` |

迁移：`active → locked`、`locked → active`（运营）、`active → deleted`（本人注销）；`deleted` 无任何离开路径。`users.role` 仅允许 `BUYER`/`ADMIN`，`users.status` 仅允许 `active`/`locked`/`deleted`。

## 3. 接口契约

| 方法 | 路径 | 鉴权 | 成功状态 | 成功响应体 |
|---|---|---|---|---|
| `POST` | `/api/auth/login` | 公开 | `200` | `AuthResponse`（仅 `ADMIN`） |
| `POST` | `/api/auth/wechat-login` | 公开 | `200` | `AuthResponse` |
| `GET` | `/api/users/me` | Bearer（`active`） | `200` | `UserResponse` |
| `PUT` | `/api/users/me` | Bearer（`active`） | `200` | `UserResponse` |
| `POST` | `/api/users/me/avatar` | Bearer（`active`） | `200` | `UserResponse` |
| `GET` | `/api/files/avatars/{name}` | 公开 | `200` | 图片二进制（`Cache-Control: public, max-age=86400`） |
| `DELETE` | `/api/users/me` | Bearer（`active`） | `204` | 无响应体 |
| `POST` | `/api/admin/users/{id}/status` | Bearer（`ADMIN`） | `200` | `AdminUserResponse` |

已移除入口：`POST /api/auth/register`、`POST /api/auth/verify-email`（访问返回 `404 ROUTE_NOT_FOUND`）。

### 3.1 请求体

- `POST /api/auth/login`：`{ "username": string, "password": string }`；未知字段/缺失/空白返回 `400 INVALID_REQUEST`。
- `POST /api/auth/wechat-login`：`{ "code": string（非空，≤128）, "nickname"?: string（去空后 ≤32 码点）, "avatarUrl"?: string（合法 http(s) URL 或 `/api/files/avatars/` 路径，≤512） }`；未知字段返回 `400 INVALID_REQUEST`。
- `PUT /api/users/me`：`{ "nickname"?: string, "avatarUrl"?: string | null, "phone"?: string }`，至少一个字段；昵称去首尾空白后 1–32 码点；`avatarUrl` 传 `null`/空串清除，拒绝 `javascript:`/`data:`；`phone` 需匹配 `^1[3-9]\d{9}$`（`fieldErrors.phone`）。
- `POST /api/users/me/avatar`：`multipart/form-data` 字段 `file`；超限 `413 PAYLOAD_TOO_LARGE`，类型不符 `415 UNSUPPORTED_MEDIA_TYPE`，魔数不符/空文件 `400 INVALID_REQUEST`；失败不写盘不改档案。
- 说明（M1 增量，详 `docs/specs/m1-identity-user.md` 与 `openspec/changes/add-m1-identity-user/`）：下单 `POST /api/orders` 增加必填 `contactPhone` 并绑定 `users.phone` 与 `orders.receiver_phone`；运营接口 `phone`/`receiverPhone` 脱敏，买家本人订单详情保留完整号码。
- `POST /api/admin/users/{id}/status`：`{ "status": "active" | "locked" }`；其他值（含 `deleted`、`email_unverified`）返回 `400 INVALID_REQUEST` 且 `fieldErrors.status` 非空。
- 请求体解析：`Content-Type: application/json`；实际请求体上限 16384 字节（`413 PAYLOAD_TOO_LARGE`）；仅接受 UTF-8 无 BOM、合法 JSON 对象、无重复键、无尾随 token、嵌套 ≤32 层；未知字段（含 `createdAt`、`cartItemIds`、`orderNo`、`refundNo` 等）返回 `400 INVALID_REQUEST` 并在 `fieldErrors.<字段>` 指出字段名。

### 3.2 响应结构

- `UserResponse`：`id`、`username`、`nickname`、`email`、`role`、`status`、`createdAt`。
- `AuthResponse`：`token`、`user`。
- `AdminUserResponse`：同 `UserResponse` 字段集合。
- `ErrorResponse`：`{ "error": { "code": string, "message": string, "fieldErrors"?: Record<string,string> } }`，顶层仅含 `error`。
- 时间字段（如 `createdAt`）由服务端以 `Clock(Asia/Shanghai)` 生成并序列化为 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`，客户端不可写。
- 所有响应带 `Cache-Control: no-store`。

### 3.3 错误码

| HTTP | `error.code` | 触发条件 |
|---|---|---|
| `400` | `INVALID_REQUEST` | 请求体非法/字段缺失/类型或格式错误/未知字段；`fieldErrors` 指出字段 |
| `400` | `IDEMPOTENCY_KEY_REQUIRED` | 写接口缺少 `Idempotency-Key` |
| `400` | `INVALID_IDEMPOTENCY_KEY` | 幂等键不符合 `^[A-Za-z0-9._:-]{8,128}$` |
| `401` | `INVALID_CREDENTIALS` | 登录用户名不存在或密码错误（统一响应，不泄露账号是否存在） |
| `401` | `UNAUTHENTICATED` | 令牌缺失、格式错误、签名无效或已过期 |
| `401` | `ACCOUNT_DELETED` | 账号状态为 `deleted` |
| `403` | `FORBIDDEN` | 已认证但角色不足（非 `ADMIN` 访问 `/api/admin/**`，或非 `ADMIN` 账号提交 `POST /api/auth/login`） |
| `409` | `IDEMPOTENCY_KEY_REUSED` | 同一作用域相同幂等键但请求指纹不同 |
| `409` | `IDEMPOTENCY_IN_PROGRESS` | 相同幂等键的首次请求仍在处理中 |
| `409` | `INVALID_STATE_TRANSITION` | 对 `deleted` 账号尝试状态变更；订单/退款非法状态迁移 |
| `404` | `USER_NOT_FOUND` / `ROUTE_NOT_FOUND` | 管理员状态入口用户不存在 / 路径未匹配 |
| `405` | `METHOD_NOT_ALLOWED` | 路径匹配但方法不支持（带 `Allow` 头） |
| `413` | `PAYLOAD_TOO_LARGE` | 请求体超过 16384 字节 |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | `Content-Type` 或 `Content-Encoding` 不受支持 |
| `423` | `ACCOUNT_LOCKED` | 账号状态为 `locked` |
| `502` | `WECHAT_LOGIN_FAILED` | 生产环境调用微信 `jscode2session` 失败 |
| `500` | `INTERNAL_ERROR` | 未预期服务器异常（通用消息，不含堆栈/SQL/敏感字段） |

## 4. 幂等（全局约定）

- 除 `/api/auth/login`、`/api/auth/wechat-login` 外，所有已认证写接口（`POST`/`PUT`/`PATCH`/`DELETE`）必须携带 `Idempotency-Key`。
- 作用域：`(actor_type, actor_id, method, route_key=path, idempotency_key)`；指纹：`sha256(method + "\n" + path + "\n" + query + "\n" + sha256(body))`。
- 相同键同指纹：首次成功（2xx）后重放相同状态码与响应体；处理中返回 `409 IDEMPOTENCY_IN_PROGRESS`；不同指纹返回 `409 IDEMPOTENCY_KEY_REUSED`；不同用户相同键相互隔离。
- 非 2xx 响应或异常会删除占位记录，允许使用相同键重试；记录保留 24 小时。

## 5. 安全边界

- 所有响应、错误与日志禁止包含 `password_hash`、`password`、`salt` 等敏感字段；`UserResponse` 显式字段映射，禁止直接序列化持久化实体。
- 密码使用 BCrypt 存储；JWT 使用 HS256 签名，密钥至少 32 字节（dev 有默认值，生产由 `JWT_SECRET` 注入）。
- `fieldErrors` 仅回显字段名与原因文本，不回显字段值。
- 公开路径：`POST /api/auth/login`、`POST /api/auth/wechat-login`、`GET /api/products/**`、`GET /api/categories/**`、`GET /api/files/avatars/**`；`/api/admin/**` 需要 `ADMIN`；其余业务接口需要已认证的 `active` 账号。

## 6. Web 管理后台登录接入

- 登录：`POST /api/auth/login`（仅 `username`/`password`）；其余注册/邮箱验证页面与接口不提供（`/register`、`/verify-email` 前端重定向 `/login`，`POST /api/auth/register` 返回 `404 ROUTE_NOT_FOUND`）。
- 会话校验：进入受保护页面前调用 `GET /api/users/me`（Bearer），校验失败或 401 时清理本地 `mall_token` / `mall_user` 并跳转 `/login?redirect=<原路径>&reason=expired`；非 `ADMIN` 清理会话并提示拒绝。
- 错误提示：按 `error.code` 映射为登录页内联提示（`INVALID_CREDENTIALS` / `FORBIDDEN` / `ACCOUNT_LOCKED` / `ACCOUNT_DELETED`），`fieldErrors` 回显字段，修改输入即清除。
- 详细规格见 `openspec/changes/complete-admin-auth-integration/specs/admin-auth/spec.md`。

## 7. 验收映射

| 场景（platform spec） | 覆盖方式 |
|---|---|
| GC-14 角色与权限 | `AuthServiceTest`、`AuthStateGateFilterTest`、HTTP 冒烟、E2E |
| GC-15 买家微信登录 | `AuthServiceTest`（mock 登录建号/复用/锁定/注销）、`AuthRequestParserTest`、HTTP 冒烟 |
| GC-05/06/07 幂等 | `IdempotencyFilterTest`、HTTP 冒烟、E2E |
| GC-01～GC-04 金额与时间 | `JacksonConfigTest`、`ProductServiceTest`、`OrderServiceTest`、`RefundServiceTest`、HTTP 冒烟、E2E |

完整验收条目见 `openspec/changes/refactor-platform-conventions/specs/platform/spec.md`（GC-01～GC-18）；M1 身份与用户模块验收 F1.1～F1.4 见 `openspec/changes/add-m1-identity-user/specs/identity/spec.md`；Web 管理后台登录联通验收见 `openspec/changes/complete-admin-auth-integration/specs/admin-auth/spec.md`。
