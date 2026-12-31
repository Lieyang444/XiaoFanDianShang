# Auth 后端 API 设计 Spec 草案

| 项目 | 内容 |
|---|---|
| 模块 | Auth 后端 API（注册 / 登录 / Token 验证） |
| 文档版本 | v1.0（已批准） |
| 状态 | 已批准并纳入 OpenSpec change `add-auth-module`（无新增运行行为，补充契约测试与验收）；未决事项按第 10 节结论维持现状 |
| 对齐基线 | `docs/specs/auth-module.md`（v1.1，已批准）与 `openspec/changes/add-auth-module/`；后端现状见 `backend/src/main/java/com/xiaofandianshang/mall/{controller,service,security,dto}`；前端页面见 `frontend/src/views/{LoginView,RegisterView,VerifyEmailView}.vue` |
| 讨论范围 | 核心：`POST /api/auth/register`、`POST /api/auth/login`、Token 验证（`GET /api/users/me` 与受保护接口鉴权）；辅助：`POST /api/auth/verify-email`、`GET`/`PUT`/`DELETE /api/users/me` |
| 硬约束 | ① 所有响应、错误、日志禁止包含 `password_hash`/`password`/`salt`/`verification_code`；② 账号状态 `active`/`locked`/`deleted`/`email_unverified` 对应认证响应码 `200`/`423`/`401`/`403` |

> 本文档已获批准并纳入 OpenSpec change `add-auth-module` 的契约范围（`openspec/changes/add-auth-module/specs/auth/spec.md`）。核心接口、字段约束与错误处理策略均与现有后端实现对齐；本轮实施仅补充 Token 契约与请求边界测试，不改变已批准运行行为。第 10 节未决事项按「批准结论」处理：维持当前选择，限流/刷新令牌/登出吊销/验证码重发等如需引入须另开 change。

---

## 1. 背景：已有页面反推接口需求

### 1.1 现有页面与调用

| 页面/模块 | 现有字段或行为 | 对应后端需求 |
|---|---|---|
| `RegisterView.vue` | `username`、`password`、`confirmPassword`（仅前端比对）、`nickname`（选填）、`email`（选填，填写后需验证）；提交后 `email_unverified` 跳转验证页，否则自动登录 | `POST /api/auth/register`，返回 `AuthResponse(token, user)`；带邮箱时返回 `email_unverified` 并发送验证码 |
| `LoginView.vue` | `username`、`password`；登录成功按 `redirect` 跳转；返回 `EMAIL_UNVERIFIED` 时引导到验证页；其他错误展示统一 `message` | `POST /api/auth/login`；需要错误 `code` 供前端分支 |
| `VerifyEmailView.vue` | `username`（可由查询参数预填）、`code`；发送到 `/api/auth/verify-email`；成功后保存令牌并跳转 | `POST /api/auth/verify-email`，返回新的 `AuthResponse` |
| `http.ts` / `store/auth.ts` | 登录/注册/验证成功后保存 `mall_token` 与 `mall_user`；所有请求自动带 `Authorization: Bearer <token>`；受保护请求收到 `401` 时清除本地令牌并跳转 `/login?redirect=...` | Token 验证失败统一返回 `401` 且 `code=UNAUTHENTICATED`；响应格式需让前端稳定提取 `message`/`code` |
| 应用启动/刷新页面 | `store.refreshProfile()` 调用 `GET /api/users/me` 校验本地令牌并刷新用户信息 | `GET /api/users/me` 承担「Token 有效性验证 + 当前用户信息」职责 |
| 顶栏退出登录 | 仅清除本地存储，无服务端调用 | 明确的 Token 失效策略：客户端丢弃令牌；当前设计无服务端黑名单（见第 10 节讨论） |

### 1.2 已有哪些接口，还缺什么（讨论结论）

- **核心 3 组 API 已覆盖**：注册（`POST /api/auth/register`）、登录（`POST /api/auth/login`）、Token 验证（`GET /api/users/me` + 全局 Bearer 过滤器）。前端登录/注册页面不需要额外的专用接口即可闭环。
- **无需新增 `POST /api/auth/validate` 或 `POST /api/auth/refresh`**：
  - `GET /api/users/me` 已经同时完成令牌解析、账号状态检查与最小用户信息返回，若新增“仅校验”接口会形成两套鉴权语义与重复维护；
  - 当前 JWT 有效期 `24h`（`app.jwt.expiration-ms=86400000`），未实现刷新令牌与服务端会话；是否引入刷新令牌留给评审（见第 10 节）。
- **为支撑注册页的邮箱验证与注销，需要 `verify-email` 及 `GET/PUT/DELETE /api/users/me`**，本草案将这些列为辅助接口简要定义，核心详述前三组。

---

## 2. 接口总览

| 方法 | 路径 | 是否核心 | 鉴权要求 | 成功状态 | 成功响应 |
|---|---|---|---|---|---|
| `POST` | `/api/auth/register` | 核心 | 公开 | `201` | `AuthResponse` |
| `POST` | `/api/auth/login` | 核心 | 公开 | `200` | `AuthResponse` |
| `GET` | `/api/users/me` | 核心（Token 验证 + 当前用户） | `Authorization: Bearer <token>`（`active`） | `200` | `UserResponse` |
| `POST` | `/api/auth/verify-email` | 辅助（邮箱验证页） | 公开 | `200` | `AuthResponse` |
| `PUT` | `/api/users/me` | 辅助（资料页改昵称） | Bearer（`active`） | `200` | `UserResponse` |
| `DELETE` | `/api/users/me` | 辅助（账号注销） | Bearer（`active` 或 `email_unverified`） | `204` | 无响应体 |
| `POST` | `/api/admin/users/{userId}/status` | 辅助（后台锁定/解锁） | Bearer（`ADMIN` 且 `active`） | `200` | `AdminUserResponse`（字段同 `UserResponse`） |

路由匹配约定：路径区分大小写、精确匹配；未匹配 → `404 ROUTE_NOT_FOUND`；路径匹配但方法不支持 → `405 METHOD_NOT_ALLOWED` + `Allow` 头。

---

## 3. 通用约定

### 3.1 传输与解析

- 请求体与响应字段统一 **camelCase**；请求 JSON 中出现 `snake_case` 字段名按未知字段 `400` 处理。
- Auth 写入口仅接受 `Content-Type: application/json`（可选单一 `charset=utf-8`）；`Content-Encoding` 仅允许缺失或 `identity`；否则 `415 UNSUPPORTED_MEDIA_TYPE`。
- 请求体上限 `16384` 字节（按实际读取字节数，超限返回 `413 PAYLOAD_TOO_LARGE`）。
- 请求体必须是合法 UTF-8（不接受 BOM）、合法 RFC 8259 JSON、顶层对象、无重复键、无尾随内容、嵌套深度 ≤ 32；否则 `400 INVALID_REQUEST`，`fieldErrors._request` 非空。

### 3.2 响应与安全边界

- 成功与错误响应均为 `application/json; charset=utf-8`；所有响应带 `Cache-Control: no-store`；`204` 无响应体。
- 所有非 `2xx` 响应用统一结构：

```json
{
  "error": {
    "code": "ACCOUNT_LOCKED",
    "message": "账号已被锁定，请联系平台管理员",
    "fieldErrors": { "email": "邮箱格式不正确" }
  }
}
```

- **禁止字段**（成功、错误、管理员入口、日志均不得出现；键名小写化去下划线比较）：
  `password_hash`/`passwordHash`、`password`、`salt`/`passwordSalt`、`verification_code`/`verificationCode`、`email_verification_code`/`emailVerificationCode`。
  - **例外（字段校验标识）**：递归扫描禁止字段集合时，`error.fieldErrors` 对象本身的键名属于字段校验标识（可能回显 `password`、`password_hash`、`salt`、`verification_code` 等请求字段名，按 3.8 仅作为错误定位标识、不回显字段值），该对象键名不纳入禁止字段集合；但其值、字符串内容及 `fieldErrors` 之外的所有响应键名仍受禁止字段与脱敏约束。
- `UserResponse` 固定白名单 7 字段；`AuthResponse` 固定 2 字段；错误响应顶层仅含 `error`；不得直接序列化持久化实体。

### 3.3 数据结构

#### `UserResponse`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | integer | 用户 ID，正整数，不可变 |
| `username` | string | 去除首尾空白，`^[A-Za-z0-9_]{3,32}$`，唯一且区分大小写，不可变 |
| `nickname` | string | 去除首尾空白，1–32 个 Unicode 码点；注册缺省等于 `username` |
| `email` | string \| null | 邮箱；未提供为 `null` |
| `role` | `"USER" \| "MERCHANT" \| "ADMIN"` | 注册默认 `USER`，只读 |
| `status` | `"active" \| "locked" \| "deleted" \| "email_unverified"` | 账号状态，只读 |
| `createdAt` | string | UTC ISO 8601（`YYYY-MM-DDTHH:mm:ss.SSSZ`） |

#### `AuthResponse`

```json
{
  "token": "<JWT>",
  "user": { "id": 1, "username": "alice_01", "nickname": "爱丽丝", "email": null, "role": "USER", "status": "active", "createdAt": "2026-01-01T00:00:00.000Z" }
}
```

---

## 4. 核心接口一：注册 `POST /api/auth/register`

### 4.1 请求字段与约束

| 字段 | 类型 | 必填 | 约束 | 归一化 |
|---|---|---|---|---|
| `username` | string | 是 | 去除首尾空白后匹配 `^[A-Za-z0-9_]{3,32}$`；按精确字符唯一（区分大小写）；`deleted` 账号用户名仍占用 | strip |
| `password` | string | 是 | 长度 6–64 个 Unicode 码点；不做 trim、不截断；只用于 BCrypt 哈希，不回显 | 不处理 |
| `nickname` | string | 否 | 省略/`null`/去空白后为空 → 使用 `username`；否则去首尾空白后 1–32 个 Unicode 码点 | strip |
| `email` | string | 否 | 省略/`null` → 初始状态 `active`；提供时去空白后须为合法邮箱格式（本地部分@域名且域名含 `.`、总长 ≤254、不含空白与控制字符）→ 初始状态 `email_unverified` 并发送验证码 | strip |

- 未知字段、只读字段（`id`/`role`/`status`/`createdAt`/`password_hash` 等）一律 `400 INVALID_REQUEST`，并在 `fieldErrors` 回显该字段名。
- 前端 `confirmPassword` 属于页面级校验，不提交给后端。

### 4.2 处理流程

1. 严格解析请求体并校验全部字段，收集 `fieldErrors`；任一错误 → `400 INVALID_REQUEST`（不创建账号、不发码）。
2. 查询用户名是否已存在 → 已存在返回 `409 USERNAME_EXISTS`；并发注册相同用户名由数据库唯一约束兜底，恰好一个成功、另一个 `409`。
3. 密码 BCrypt 加盐哈希；固定 `role=USER`；按是否提供 `email` 设初始状态；写入 `users`（事务内）。
4. 若提供 `email`：生成 6 位 CSPRNG 验证码，存储 SHA-256 摘要（15 分钟有效），经 `VerificationCodeDelivery` 投递（`smtp` 真实发送或 dev `file` 写 `dev-mail/*.eml`）；投递失败返回 `500 INTERNAL_ERROR` 并回滚账号写入。
5. 返回 `201` + `AuthResponse`（新账号含 `email_unverified` 时前端跳转验证页）。

### 4.3 响应与错误

| 状态 | `error.code` | 场景 |
|---|---|---|
| `201` | — | 注册成功（`active` 或 `email_unverified`） |
| `400` | `INVALID_REQUEST` | 字段缺失/类型错误/约束不满足、非法 JSON/重复键/空体/非对象/超深、未知或只读字段（带 `fieldErrors`） |
| `409` | `USERNAME_EXISTS` | 用户名已存在（含 `deleted` 占用） |
| `413` | `PAYLOAD_TOO_LARGE` | 请求体超过 16384 字节 |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | 错误 `Content-Type` 或不受支持的 `Content-Encoding` |
| `500` | `INTERNAL_ERROR` | 存储异常或验证码邮件投递失败（通用消息，不含细节，事务回滚） |

`201` 与 `400` 示例：

```http
POST /api/auth/register
Content-Type: application/json

{ "username": "  alice_01  ", "password": "secret123", "nickname": "  爱丽丝  " }
```

```json
{
  "token": "eyJhbGciOiJIUzI1NiJ9...",
  "user": {
    "id": 6,
    "username": "alice_01",
    "nickname": "爱丽丝",
    "email": null,
    "role": "USER",
    "status": "active",
    "createdAt": "2026-01-01T00:00:00.000Z"
  }
}
```

```json
{
  "error": {
    "code": "INVALID_REQUEST",
    "message": "请求参数校验失败",
    "fieldErrors": {
      "username": "用户名需为 3-32 位字母、数字或下划线",
      "email": "邮箱格式不正确"
    }
  }
}
```

---

## 5. 核心接口二：登录 `POST /api/auth/login`

### 5.1 请求字段与约束

| 字段 | 类型 | 必填 | 约束 | 归一化 |
|---|---|---|---|---|
| `username` | string | 是 | 去除首尾空白后非空；按精确字符查询 | strip |
| `password` | string | 是 | 非空字符串；不 trim | 不处理 |

- 其他字段（如 `status`、`role`、`rememberMe`）一律 `400 INVALID_REQUEST`，不静默忽略；如后续需要「记住我」需另行评审。
- `username` 空白或 `password` 为空串均属字段校验失败（`400`），不是凭据失败。

### 5.2 认证与状态判定顺序（固定）

1. 请求体解析与字段校验 → 失败 `400 INVALID_REQUEST`（`fieldErrors.username`/`password`）。
2. 按 `username` 查询用户并校验密码：
   - 用户不存在、密码错误 → 统一 `401 INVALID_CREDENTIALS`，同一固定 `message`（不区分原因，防账号枚举）；
   - 此步先于状态判定：被锁定/未验证/已注销账号使用错误密码登录，仍返回 `401 INVALID_CREDENTIALS`，不泄露状态。
3. 凭据通过后按当前状态门禁：

| 账号状态 | HTTP | `error.code` | 是否签发 Token | 前端行为 |
|---|---|---|---|---|
| `active` | `200` | — | 是 | 保存令牌并跳转 `redirect` 或首页 |
| `locked` | `423` | `ACCOUNT_LOCKED` | 否 | 展示错误消息 |
| `deleted` | `401` | `ACCOUNT_DELETED` | 否 | 展示错误消息；注意这是状态响应而非令牌失效 |
| `email_unverified` | `403` | `EMAIL_UNVERIFIED` | 否 | 跳转 `/verify-email?username=...` |
| 其他未知值 | `500` | `INTERNAL_ERROR` | 否 | 统一错误提示（按数据损坏拒绝放行） |

4. 首次成功登录返回 `200 AuthResponse`；JWT 只包含最小声明（见第 6 节）。

### 5.3 示例

```http
POST /api/auth/login
Content-Type: application/json

{ "username": "demo", "password": "demo123" }
```

```json
{
  "token": "eyJhbGciOiJIUzI1NiJ9...",
  "user": { "id": 5, "username": "demo", "nickname": "体验买家", "email": null, "role": "USER", "status": "active", "createdAt": "2026-01-01T00:00:00.000Z" }
}
```

错误响应统一为第 3.2 节结构；`401 INVALID_CREDENTIALS`、`423 ACCOUNT_LOCKED`、`401 ACCOUNT_DELETED`、`403 EMAIL_UNVERIFIED` 均不返回 `fieldErrors`。

---

## 6. 核心接口三：Token 验证设计

### 6.1 Token 形态与生成

- 类型：无状态 Bearer Token（当前实现为 JWT，HS256 签名；`Authorization: Bearer <token>`）。
- 声明：`sub`=username、`uid`=用户 ID、`role`=角色、`iat` 签发时间、`exp` 过期时间；**不包含**密码/哈希/盐/验证码等敏感信息。
- 有效期：`app.jwt.expiration-ms`，默认 `86400000`（24 小时）；密钥 ≥32 字节，生产环境经 `JWT_SECRET` 注入。
- 签名校验使用服务端密钥，拒绝篡改、错误密钥、`alg:none` 以及已过期令牌。

### 6.2 Token 验证入口与统一语义

以现有设计，Token 验证不单设接口，统一由两类入口完成：

1. **页面启动/刷新时的显式验证**：`GET /api/users/me`。校验通过返回 `200 UserResponse`，前端据此刷新本地用户信息；失败时前端清除本地令牌。
2. **所有受保护接口的隐式验证**：`JwtAuthenticationFilter` 在进入控制器前完成「解析令牌 → 回查当前用户 → 状态门禁」，控制器无需重复校验。

判定顺序固定为：

`路由/方法校验（404/405） → 令牌解析（401 UNAUTHENTICATED） → 状态门禁（401/403/423/500） → 请求体解析与字段校验（400/415/413） → 业务处理`

### 6.3 验证结果矩阵（受保护接口 / `GET /api/users/me`）

| 场景 | HTTP | `error.code` | 说明 |
|---|---|---|---|
| 缺失 `Authorization`、非 `Bearer` 前缀、空令牌、随机/篡改/错误密钥/过期令牌 | `401` | `UNAUTHENTICATED` | 不读取或修改数据，不泄露解析失败原因（签名错/过期等） |
| 令牌有效，用户当前状态 `active` | `200` | — | 进入业务，`GET /api/users/me` 返回 `UserResponse` |
| 用户当前状态 `locked` | `423` | `ACCOUNT_LOCKED` | 锁定立即生效（旧令牌也受限）；管理员解锁后旧令牌恢复可用 |
| 用户当前状态 `deleted` | `401` | `ACCOUNT_DELETED` | 注销即时生效，旧令牌永久失效；不再返回用户资料 |
| 用户当前状态 `email_unverified` | `403` | `EMAIL_UNVERIFIED` | 允许的唯一受保护入口为 `DELETE /api/users/me`（自助注销），其余均拒绝 |
| 持久化状态为枚举外未知值 | `500` | `INTERNAL_ERROR` | 视为数据损坏，不放行 |
| `/api/admin/**` 且令牌非 `active` 状态 | `403` | `FORBIDDEN` | 后台入口对非正常状态统一 403；`active` 但非 `ADMIN` 角色也 `403 FORBIDDEN` |
| 令牌对应用户已不存在 | `401` | `UNAUTHENTICATED` | 无法建立身份 |

补充约定：

- **每次请求都回查数据库当前用户状态**，不依赖令牌签发时的状态快照（角色变更、锁定、注销立即生效）。
- `GET /api/users/me` 返回 `UserResponse`，不返回 `token`；响应头 `Cache-Control: no-store`。
- 公开接口不允许未认证旁路进入受保护逻辑；携带失效令牌访问公开接口按匿名处理（不阻断公开访问）。

### 6.4 前端配合约定（基于现有页面）

- `mall_token` 与 `mall_user` 存储令牌与用户快照；请求拦截器附加 `Authorization: Bearer <token>`。
- 响应拦截器对**非 `/auth/**` 请求**的 `401` 清除令牌并跳转 `/login?redirect=<current>`；`/auth/login` 的 `401 INVALID_CREDENTIALS` 仅提示错误、不误清登录页流程。
- 错误对象携带 `code` 与 `status`，使登录页能按 `EMAIL_UNVERIFIED` 引导 `/verify-email`，其他错误展示 `message`。
- 退出登录：前端清除 `mall_token` 与 `mall_user`；当前不调用服务端注销接口，令牌在过期前理论上仍有效（见第 10 节未决问题）。

---

## 7. 辅助接口（与现有页面/流程配套）

| 接口 | 请求字段与约束 | 成功响应 | 关键错误 |
|---|---|---|---|
| `POST /api/auth/verify-email` | `username`（string，strip 非空）、`code`（string，非空）；其他字段 `400` | `200 AuthResponse`（状态迁移为 `active`、旧验证码失效） | 字段非法 `400 INVALID_REQUEST`；验证码错误或用户不存在 `400 INVALID_VERIFICATION_CODE`；过期 `400 VERIFICATION_CODE_EXPIRED`；`locked` → `423 ACCOUNT_LOCKED`；`deleted` → `401 ACCOUNT_DELETED`；`active` 幂等 `200`；`500` 无部分写入 |
| `GET /api/users/me` | 无请求体 | `200 UserResponse` | 见 6.3 |
| `PUT /api/users/me` | 仅 `nickname`（string，strip 后 1–32 码点）；其他字段含 `status`/`role`/`email`/`username` 一律 `400` | `200 UserResponse` | `400 INVALID_REQUEST`（`fieldErrors.nickname`/未知字段）；状态门禁同上 |
| `DELETE /api/users/me` | 无请求体 | `204`（空体，迁移为 `deleted`，用户名永久占用） | `423`/`403`/`401` 按状态门禁 |
| `POST /api/admin/users/{userId}/status` | 仅 `status`（string，仅 `"active"`/`"locked"`；大小写与空白敏感） | `200`（字段同 `UserResponse`） | 非法值 `400 INVALID_REQUEST`（`fieldErrors.status`）；用户不存在 `404 USER_NOT_FOUND`；目标 `deleted` 或 `email_unverified→locked` `409 INVALID_STATE_TRANSITION`；非 ADMIN/非 active `403 FORBIDDEN`；未认证 `401 UNAUTHENTICATED` |

---

## 8. 字段约束汇总

| 字段 | 约束 | 非法示例 | 备注 |
|---|---|---|---|
| `username` | strip 后 `^[A-Za-z0-9_]{3,32}$`；唯一且区分大小写 | `ab`、33 位、带 `-`/中文/空格、非字符串 | 注册时归一化保存；`deleted` 仍占用 |
| `password` | string，6–64 个 Unicode 码点，不 trim | `12345`、65 位、数字/数组/空串 | 永不出现在响应/日志；BCrypt 哈希存储 |
| `nickname` | string，strip 后 1–32 个 Unicode 码点 | 纯空白（修改时）、33 位、非字符串 | 注册可省略（默认用户名） |
| `email` | string，strip 后长度 ≤254、无空白/控制字符、`本地部分@域名` 且域名含 `.` | `not-an-email`、`a@b`、`@example.com`、带空格、非字符串 | 注册可选；提供则初始 `email_unverified` |
| `code` | string，非空 | 空串、`null`、数字 | 服务端生成 6 位 CSPRNG，存 SHA-256 摘要，15 分钟有效，永不回显 |
| `status`（管理员） | string，精确为 `active` 或 `locked` | `deleted`、`LOCKED`、`locked `、数字 | 客户端不可在注册/登录/资料接口写状态 |
| 请求体 | UTF-8 无 BOM、合法 JSON 对象、无重复键、无尾随内容、深度 ≤32、≤16384 字节 | 数组、重复键、`{bad`、超限 | 失败 `fieldErrors._request` 或 `413` |

长度统一按 Unicode 码点计数（`codePointCount`），去除首尾空白使用 Unicode `strip` 语义。除密码与验证码外，其余字段校验/保存前均 strip。

---

## 9. 错误处理策略

### 9.1 原则

1. **单一错误契约**：所有非 `2xx` 返回 `{"error":{"code","message","fieldErrors"?}}`，HTTP 状态码与 `error.code` 双重表达；前端与测试以 `code` 为准，不依赖文案。
2. **可枚举与不可枚举分离**：
   - 字段错误、请求体/媒体类型错误：明确返回 `INVALID_REQUEST`/`UNSUPPORTED_MEDIA_TYPE`/`PAYLOAD_TOO_LARGE`，带 `fieldErrors`（最多 20 键；安全字段名校验，不合法键名回落到 `_request`；不回显提交值）。
   - 登录凭据失败：不区分「用户不存在」与「密码错误」，统一 `401 INVALID_CREDENTIALS` 与固定消息。
   - 验证码校验：用户不存在与验证码错误统一 `400 INVALID_VERIFICATION_CODE` 与固定消息。
3. **判定优先级明确**：路由/方法 → 令牌 → 状态门禁 → 请求体/字段 → 业务（凭据/验证码）。状态门禁先于请求体解析，使锁定/未验证/注销响应稳定可测；登录凭据校验先于状态判定，避免错误密码探测账号状态。
4. **失败无副作用**：字段错误不创建账号、不发送验证码；注册/验证/注销在事务内执行，邮件投递失败或存储异常整体回滚；失败响应不含有效令牌。
5. **脱敏与不泄露内部信息**：`message` 与 `fieldErrors` 不含堆栈、SQL、表名、路径、用户名/邮箱值、密码、哈希、盐、验证码、SMTP 细节；服务端日志不记录请求体、密码、验证码、令牌、`Authorization`；日志可带 `requestId`、路由模板、状态码、错误码。
6. **状态码语义**：`401` 表示身份未建立/令牌无效（`UNAUTHENTICATED`/`INVALID_CREDENTIALS`/`ACCOUNT_DELETED`）；`403` 表示已识别身份但被拒绝（`EMAIL_UNVERIFIED`/`FORBIDDEN`）；`423` 表示账号被锁定（`ACCOUNT_LOCKED`）；`409` 表示资源冲突或非法状态迁移；`400` 表示请求语义错误；`415`/`413` 表示传输层限制；`500` 表示未预期异常。

### 9.2 错误码清单（Auth 核心 + 配套）

| HTTP | `error.code` | 含义 | 携带 `fieldErrors` |
|---|---|---|---|
| `400` | `INVALID_REQUEST` | 请求体/字段/参数非法、未知/只读字段、非法状态值 | 是 |
| `400` | `INVALID_VERIFICATION_CODE` | 验证码错误或用户不存在 | 否 |
| `400` | `VERIFICATION_CODE_EXPIRED` | 验证码过期 | 否 |
| `401` | `UNAUTHENTICATED` | 令牌缺失/格式错误/篡改/过期/无法解析 | 否 |
| `401` | `INVALID_CREDENTIALS` | 用户名或密码错误（统一消息） | 否 |
| `401` | `ACCOUNT_DELETED` | 账号状态为 `deleted` | 否 |
| `403` | `EMAIL_UNVERIFIED` | 账号状态为 `email_unverified` | 否 |
| `403` | `FORBIDDEN` | 角色不足或后台入口令牌非 `active` | 否 |
| `404` | `USER_NOT_FOUND` | 管理员状态入口目标用户不存在 | 否 |
| `404` | `ROUTE_NOT_FOUND` | 路径未匹配任何路由 | 否 |
| `405` | `METHOD_NOT_ALLOWED` | 路径匹配但方法不支持（带 `Allow`） | 否 |
| `409` | `USERNAME_EXISTS` | 注册用户名已存在 | 否 |
| `409` | `INVALID_STATE_TRANSITION` | 对 `deleted` 账号变更状态或非法迁移 | 否 |
| `413` | `PAYLOAD_TOO_LARGE` | 请求体超过 16384 字节 | 否 |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | 媒体类型或内容编码不支持 | 否 |
| `423` | `ACCOUNT_LOCKED` | 账号状态为 `locked` | 否 |
| `500` | `INTERNAL_ERROR` | 未预期存储/服务器异常、持久化状态值非法、邮件投递失败 | 否 |

> 当前实现未做登录失败计数、验证码发送限流或接口限流（无 `429` 码）；若评审要求防暴力破解，可在后续 change 增加 `429 TOO_MANY_REQUESTS` 与 `Retry-After`。

---

## 10. 讨论与未决问题（供评审决策）

> **批准结论（v1.0）**：第 10 节各项均按「建议」列维持现状：复用 `GET /api/users/me` 做 Token 验证；JWT HS256 24h 且无刷新令牌；登出为客户端丢弃令牌（状态变更每次请求回查数据库即时生效）；登录与验证码发送限流、服务端登出吊销、邮箱唯一性、密码复杂度提升、`rememberMe`、验证码重发等未纳入本次批准范围，后续如需引入须另开 OpenSpec change 并同步更新注册/登录/验证页与安全边界测试。

| 议题 | 当前选择 | 备选与取舍 | 建议（已批准维持） |
|---|---|---|---|
| Token 验证入口 | 复用 `GET /api/users/me` + 全局过滤器 | 新增 `POST /api/auth/validate` 或 `/auth/check` | 维持复用；避免两套语义；若未来需要「只校验不取用户」，可由网关/前端复用 me 的 `200/401` |
| Token 形式与有效期 | JWT HS256，24h，无刷新令牌 | Opaque token + 服务端会话；JWT + Refresh Token | 当前电商个人站规模维持现状；若需「长期免登录」再评审 Refresh Token（需定义存储、轮换、吊销） |
| 登出与即时吊销 | 客户端丢弃令牌；账号状态变更即时生效（锁定/注销每次请求回查 DB） | 服务端黑名单/版本号 `tokenVersion` | 若安全要求「退出后旧令牌立即失效」，评审 `tokenVersion` 字段并在 JWT 中携带版本比对 |
| 状态门禁 | 每次请求回查数据库状态，不信任令牌内状态 | 仅令牌内 `role/status` 快照 + 短 TTL | 维持回查；管理员锁定/注销即时生效，优于性能微小收益 |
| 登录失败限流/验证码发送限流 | 未实现 | 按用户名/IP 计数、`429` + `Retry-After` | 上线公网前建议单独 change 增加限流；需先定义错误码与窗口策略 |
| 邮箱唯一性 | 未限制同一邮箱注册多账号 | 邮箱唯一约束 + `409 EMAIL_EXISTS` | 如后续支持邮箱找回密码/登录，需要唯一；当前仅用于验证，可维持非唯一 |
| 密码复杂度 | 仅长度 6–64 | 增加大小写/数字/符号规则或弱口令库 | 维持最小长度；如提高复杂度需同步修改注册/登录页校验与规格 |
| `rememberMe` / 刷新令牌 | 不支持，请求体出现即 `400` | 携带布尔字段并延长有效期 | 如前端增加「记住我」再评审字段与安全策略 |
| 管理员移动端/后台响应 | `AdminUserResponse` 字段与 `UserResponse` 对齐（含 `email`/`status` 四态） | 管理员列表额外返回更多字段 | 任何新增字段须先更新 3.3 白名单与安全扫描测试 |
| 邮箱验证页面重发验证码 | 当前 `/verify-email` 无重发入口 | 新增 `POST /api/auth/resend-verification` | 若重发纳入范围，须同时定义发送限流与防枚举响应，避免绕过安全边界 |

---

## 11. 验收场景示例（WHEN/THEN）

- **A1 注册（无邮箱）**
  - **WHEN** `POST /api/auth/register` `{ "username": "  alice_01  ", "password": "secret123", "nickname": "  爱丽丝  " }`
  - **THEN** `201`；响应仅含 `token` 与 `user` 7 字段，`username="alice_01"`、`nickname="爱丽丝"`、`email=null`、`role="USER"`、`status="active"`；`token` 调 `GET /api/users/me` 返回 `200`；响应不含任何禁止字段且带 `Cache-Control: no-store`。
- **A2 注册校验失败/重复用户名**
  - **WHEN** 同时缺少/非法多个字段，或用户名已存在
  - **THEN** 分别返回 `400 INVALID_REQUEST`（`fieldErrors` 包含全部非法字段）与 `409 USERNAME_EXISTS`；均不创建账号、不签发令牌。
- **A3 登录成功与不可枚举**
  - **WHEN** 使用正确密码、错误密码、不存在用户名分别登录
  - **THEN** 正确密码返回 `200 AuthResponse`（`user.status="active"`）；错误密码与不存在用户均返回 `401 INVALID_CREDENTIALS`，`code` 与固定 `message` 完全一致，不含令牌。
- **A4 登录状态门禁**
  - **WHEN** 分别使用 `locked`、`deleted`、`email_unverified` 账号的正确密码登录
  - **THEN** 依次返回 `423 ACCOUNT_LOCKED`、`401 ACCOUNT_DELETED`、`403 EMAIL_UNVERIFIED`；不签发令牌；若使用错误密码，仍统一 `401 INVALID_CREDENTIALS`。
- **A5 Token 缺失/无效/过期**
  - **WHEN** 不携带、携带非 `Bearer`、随机字符串、篡改、过期令牌调用 `GET /api/users/me`
  - **THEN** 均返回 `401 UNAUTHENTICATED`，不泄露解析原因，不返回用户资料。
- **A6 Token 验证与账号状态即时联动**
  - **WHEN** `active` 账号令牌有效时账号被管理员锁定/注销，再用旧令牌调用 `GET /api/users/me` 或 `PUT /api/users/me`
  - **THEN** 立即返回 `423 ACCOUNT_LOCKED` 或 `401 ACCOUNT_DELETED`，不修改数据；解锁后旧令牌恢复 `200`。
- **A7 请求体边界**
  - **WHEN** 向注册/登录入口提交非法 JSON、重复键、数组、未知字段、`text/plain`、`Content-Encoding: gzip`、17000 字节请求体
  - **THEN** 依次返回 `400 INVALID_REQUEST`（`fieldErrors._request` 或字段名）、`415 UNSUPPORTED_MEDIA_TYPE`、`413 PAYLOAD_TOO_LARGE`。
- **A8 安全边界扫描**
  - **WHEN** 收集注册/登录/me/错误响应（含 `400/401/403/409/413/415/423/500`）
  - **THEN** 递归扫描所有 JSON 键名（`error.fieldErrors` 对象本身的字段标识键除外，可回显 `password`/`password_hash` 等字段名）不命中 `password_hash`/`password`/`salt`/`verification_code` 及其驼峰/下划线变体；`fieldErrors` 的值与所有响应字符串值不含明文密码、验证码、哈希、盐或完整令牌。

---

## 12. 与现有实现对齐核对

| 设计项 | 现有实现位置 | 对齐状态 |
|---|---|---|
| 严格请求体解析与字段校验 | `service/AuthRequestParser.java` | 已实现，与第 3.1/4.1/5.1/8 节一致 |
| 注册/登录/邮箱验证状态码与错误码 | `service/AuthService.java`、`config/GlobalExceptionHandler.java` | 已实现，与第 4/5/6/9 节一致 |
| Token 解析与状态门禁、路由方法严格匹配 | `security/JwtAuthenticationFilter.java`、`security/ApiErrorWriter.java` | 已实现，与第 6 节一致 |
| 统一错误结构与敏感字段白名单 | `dto/ErrorResponse.java`、`dto/UserResponse.java`、`dto/AuthResponse.java` | 已实现，契约测试覆盖 |
| 前端错误码分支与 `/verify-email` 页面 | `api/http.ts`、`views/LoginView.vue`、`views/RegisterView.vue`、`views/VerifyEmailView.vue` | 已实现 |
| 待评审是否调整的项 | 第 10 节未决问题（限流、刷新令牌、登出吊销、邮箱唯一性等） | **未决**：若评审采纳，需另开/更新 OpenSpec change 后实施 |
