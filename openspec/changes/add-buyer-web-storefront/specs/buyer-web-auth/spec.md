# buyer-web-auth Specification

## ADDED Requirements

### Requirement: 发送买家登录验证码

后端 MUST 提供公开接口 `POST /api/auth/sms-code`，请求体 `{ "phone": string }`，不要求 `Authorization` 与 `Idempotency-Key`。手机号去空白后 MUST 匹配 `^1[3-9]\d{9}$`，非法返回 `400 INVALID_REQUEST` 且 `fieldErrors.phone` 说明原因。同一手机号 60 秒内重复请求 MUST 返回 `429 SMS_CODE_RATE_LIMITED`。dev mock 模式下 MUST 生成 6 位验证码（默认固定 `123456`，可由 `app.sms.mock-code` 覆盖），有效期 5 分钟且一次性；响应 `200 { "expiresInSeconds": 300, "mockCode": "123456" }`，`mockCode` 仅在 mock 模式返回。日志 MUST 只输出脱敏手机号，禁止输出验证码。

#### Scenario: 发送验证码并返回 mock 验证码

- **WHEN** 客户端在 dev 环境调用 `POST /api/auth/sms-code`，请求体 `{"phone":"13800000000"}`
- **THEN** 返回 `200` 与 `{"expiresInSeconds":300,"mockCode":"123456"}`，响应头不要求幂等键与 Bearer
- **AND** 应用日志不含完整手机号，仅含 `138****0000`

#### Scenario: 手机号非法与发送冷却

- **WHEN** 客户端提交 `phone="12345"`，随后 60 秒内对合法手机号再次请求 `POST /api/auth/sms-code`
- **THEN** 非法手机号返回 `400 INVALID_REQUEST` 且 `error.fieldErrors.phone` 非空
- **AND** 冷却期内重复请求返回 `429 SMS_CODE_RATE_LIMITED`，不重置验证码有效期

#### Scenario: 生产环境未配置短信通道

- **WHEN** 服务以 `app.sms.mock=false` 运行且未配置真实短信实现时调用 `POST /api/auth/sms-code`（合法手机号）
- **THEN** 返回 `503 SMS_NOT_CONFIGURED`，错误封套为 `{"error":{"code":"SMS_NOT_CONFIGURED","message":"..."}}`，不产生 5xx 堆栈

### Requirement: 买家手机号验证码登录

后端 MUST 提供公开接口 `POST /api/auth/phone-login`，请求体 `{ "phone": string, "code": string }`，不要求 `Authorization` 与 `Idempotency-Key`。验证码错误、过期或已使用 MUST 返回 `400 INVALID_SMS_CODE`（`fieldErrors.code`），不得区分具体原因。校验通过后 MUST 按手机号解析买家账号：优先复用 `role=BUYER` 且 `status != 'deleted'` 且 `phone` 匹配、`id` 最小的账号；不存在时 MUST 自动创建 `role=BUYER`、`status=active`、已绑定该手机号、无密码的买家账号（用户名以 `web_` 开头且唯一，昵称 `用户` + 手机号后 4 位）。成功后 MUST 返回既有 `AuthResponse`（JWT + `UserResponse`），且 `UserResponse.phone` 为脱敏值、不包含 `openid`、`passwordHash`。

#### Scenario: 新手机号登录自动创建买家账号

- **WHEN** 客户端先调用 `POST /api/auth/sms-code {"phone":"13912345678"}`，再调用 `POST /api/auth/phone-login {"phone":"13912345678","code":"123456"}`
- **THEN** 返回 `200`，`user.role` 为 `BUYER`、`user.phone` 为 `139****5678`、`user.nickname` 为 `用户5678`，响应包含可用 JWT
- **AND** 后续同一手机号再次登录返回同一 `user.id`，不重复建号

#### Scenario: 已有绑定手机号的买家复用账号

- **WHEN** 已存在通过微信登录并绑定 `13800000000` 的 `BUYER` 账号，该手机号通过验证码调用 `POST /api/auth/phone-login`
- **THEN** 返回 `200` 且 `user.id` 与该已有买家一致，不创建新账号

#### Scenario: 验证码错误或复用被拒绝

- **WHEN** 客户端调用 `POST /api/auth/phone-login` 提交错误验证码，或在验证码已使用后重放同一验证码
- **THEN** 返回 `400 INVALID_SMS_CODE`，`error.fieldErrors.code` 非空，不签发 JWT
- **AND** 请求体手机号缺失或格式非法时返回 `400 INVALID_REQUEST` 且 `error.fieldErrors.phone` 非空

### Requirement: 账号状态与角色边界

验证码校验通过但账号 `status=locked` MUST 按既有账号状态约定返回 `423 ACCOUNT_LOCKED`；`status=deleted` MUST 返回 `401 ACCOUNT_DELETED`。既有 `POST /api/auth/login` MUST 继续只允许 `ADMIN` 账号成功登录，`BUYER` 密码登录仍返回 `403 FORBIDDEN`。买家登录签发的 JWT MUST 能访问买家接口（`/api/users/**`、`/api/addresses/**`、`/api/orders/**`、`/api/refunds/**`、`/api/funnel-events`），访问 `/api/admin/**` MUST 返回 `403 FORBIDDEN`。

#### Scenario: 锁定与注销账号拒绝登录

- **WHEN** 手机号对应买家账号状态为 `locked` 或 `deleted`，客户端用有效验证码调用 `POST /api/auth/phone-login`
- **THEN** 分别返回 `423 ACCOUNT_LOCKED` 或 `401 ACCOUNT_DELETED`，不签发 JWT

#### Scenario: 角色隔离保持不变

- **WHEN** 买家通过手机号验证码登录成功并获得 JWT，随后访问 `/api/admin/orders` 与调用 `POST /api/auth/login` 提交买家用户名密码
- **THEN** `/api/admin/orders` 返回 `403 FORBIDDEN`，`/api/auth/login` 返回 `403 FORBIDDEN`（仅运营账号可登录管理后台）

### Requirement: 认证端点的幂等与 OpenAPI 契约

`POST /api/auth/sms-code` 与 `POST /api/auth/phone-login` MUST 列入幂等过滤器与 OpenAPI 的写接口排除清单，携带或不携带 `Idempotency-Key` 均可正常处理；OpenAPI `/v3/api-docs` MUST 将二者标记为无需 Bearer 鉴权、无需 `Idempotency-Key`，并在 API 描述中列出。`AuthController` 的登录说明 MUST 更新为运营密码登录与买家手机验证码/微信登录。

#### Scenario: OpenAPI 与过滤器一致

- **WHEN** 读取 `/v3/api-docs` 中 `/api/auth/sms-code` 与 `/api/auth/phone-login` 两个 POST 操作
- **THEN** 两个操作均无 `bearerAuth` 安全要求，且不出现 `Idempotency-Key` 必填参数
- **AND** 携带有效 Bearer 的买家或运营账号不携带 `Idempotency-Key` 调用这两个端点均不返回 `400 IDEMPOTENCY_KEY_REQUIRED`
