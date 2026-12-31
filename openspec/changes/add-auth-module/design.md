# Design

## Context

行为契约见 `docs/specs/auth-module.md` 与本 change 的 `specs/auth/spec.md`。现状为 Spring Boot 3.1 + MyBatis + MySQL 8（`mall_dev`）+ Spring Security 无状态 JWT，前端 Vue 3 + Pinia + Element Plus。批准范围包含后端契约改造、前端兼容适配与自动化测试；不新增应用级依赖。

## Goals / Non-Goals

**Goals**

- 用四态字符串枚举替换 `users.status` 的 `1/0`，并让登录、令牌鉴权、验证激活、修改资料、注销与管理员状态入口共享同一状态判定语义。
- 从结构上（DTO 白名单）杜绝敏感字段进入任何响应，错误与日志统一脱敏。
- 对 auth 相关写入口做严格请求体解析，满足统一错误结构与 `fieldErrors` 契约。
- 保持既有前端页面、E2E 与种子账号流程可用。

**Non-Goals**

- 不实现验证码重发与发送限流、密码找回、第三方邮件服务商 SDK；邮件仅使用标准 SMTP 与开发环境文件投递。
- 不引入 JSON Schema 校验库；契约测试用 Jackson 对比 schema 文件声明的字段集合与实际序列化结果。

## Decisions

### 1. 状态表示与迁移

- `users.status` 改为 `VARCHAR(32) NOT NULL DEFAULT 'active'`，应用内以 `UserStatus` 常量（`active`/`locked`/`deleted`/`email_unverified`）表达；未知持久值按规格返回 `500 INTERNAL_ERROR`，不放行。
- 注册未提供 `email` 初始为 `active`，提供 `email` 初始为 `email_unverified`；验证成功（`POST /api/auth/verify-email`）或管理员直接激活迁移为 `active`；管理员仅可设置 `active`/`locked`；`deleted` 由本人注销触发且不可逆。
- 令牌过滤器在解析签名与过期后回查用户当前状态：受保护接口按 `deleted→401 ACCOUNT_DELETED`、`locked→423 ACCOUNT_LOCKED`、`email_unverified→403 EMAIL_UNVERIFIED`（仅允许 `DELETE /api/users/me`）输出；`/api/admin/**` 对非 `active` 令牌统一 `403 FORBIDDEN`，再由角色规则判定。

### 2. 统一错误契约

- `ErrorResponse(ErrorBody error)`，`ErrorBody(code, message, fieldErrors)`，`fieldErrors` 为空时省略。
- `BusinessException` 增加 `code` 与 `fieldErrors`；既有工厂方法默认映射：400→`INVALID_REQUEST`、401→`UNAUTHENTICATED`、403→`FORBIDDEN`、404→`NOT_FOUND`、409→`CONFLICT`，auth 相关显式指定规格错误码。
- `GlobalExceptionHandler` 处理 `NoHandlerFoundException`（`404 ROUTE_NOT_FOUND`）、`HttpRequestMethodNotSupportedException`（`405 METHOD_NOT_ALLOWED` + `Allow`）、`HttpMediaTypeNotSupportedException`（`415`）、参数类型错误（`400 INVALID_REQUEST`）与未预期异常（`500 INTERNAL_ERROR`）。
- 前端 `http.ts` 读取 `error.response?.data?.error?.message`，向后兼容旧 `message`。
- 影响范围：所有模块错误响应结构统一为嵌套格式；前端与 E2E 同步适配。

### 3. 严格请求体解析（backend/auth）

- 新增 `AuthRequestParser`：校验 `Content-Encoding`、`Content-Type`、流式读取 `16384` 字节上限、严格 UTF-8（拒 BOM/非法编码）、Jackson 重复键检测（`STRICT_DUPLICATE_DETECTION` + `FAIL_ON_TRAILING_TOKENS`）、顶层对象、嵌套深度 ≤32；错误分别为 `415`/`413`/`400`。
- 字段校验生成有序 `fieldErrors`（安全键名、最多 20 键），未知与只读字段一律 `400`；校验通过后构造不可变请求记录交给 `AuthService`。

### 4. 持久化

- `users`：`password` 列更名为 `password_hash`（实体字段 `passwordHash`），新增 `email VARCHAR(254) NULL`，`status` 改为四态字符串。
- 新增 `verification_codes(id, user_id, code_hash, expires_at, used, created_at)`，验证码 6 位 CSPRNG、SHA-256 摘要存储、15 分钟过期；通过 `VerificationCodeDelivery` 接口投递（默认空实现，测试注入捕获替身），不写日志、不进入响应。
- 开发库通过删除并重建 `mall_dev` 使 `schema.sql` 生效（无历史数据需保留）；`DevDataInitializer` 写入 `status='active'`。

### 5. 邮件通道与开发外部取码

- 新增依赖 `spring-boot-starter-mail`（Boot 3.1.0 管理版本），通过 `spring.mail.*`（`MAIL_HOST`/`MAIL_PORT`/`MAIL_USERNAME`/`MAIL_PASSWORD`/`MAIL_SMTP_AUTH`/`MAIL_STARTTLS`）配置标准 SMTP。
- `app.mail.mode` 选择投递实现：`smtp` 使用 `SmtpVerificationCodeDelivery`（`JavaMailSender` 发送 UTF-8 文本邮件，发送失败记录不含敏感信息的告警并抛出统一 `500 INTERNAL_ERROR`，注册事务回滚）；`file` 使用 `DevFileVerificationCodeDelivery`（将完整 `.eml` 写入 `app.mail.dev-dir`，默认相对后端运行目录的 `dev-mail/`，已加入 `.gitignore`）。开发 profile 默认 `file`，可通过 `MAIL_MODE=smtp` + `MAIL_HOST` 切换真实 SMTP；生产 profile 默认 `smtp`。
- 两种实现均不在应用日志或 API 响应中输出验证码；开发环境从外部 `dev-mail/*.eml` 文件读取验证码，符合规格安全边界与“外部获取”要求。
- 前端新增 `VerifyEmailView.vue` 与 `/verify-email` 路由；`RegisterView` 增加可选邮箱并在 `email_unverified` 时跳转验证页；`LoginView` 根据 `ApiRequestError.code === 'EMAIL_UNVERIFIED'` 引导至验证页；`http.ts` 在错误对象上附加 `code`/`status`。

### 6. 测试与验证

- 新增后端 JUnit 测试（纯单元 + Mockito，不启动 Spring 容器、不依赖 MySQL）：`AuthRequestParserTest`、`AuthServiceTest`、`AuthStateGateFilterTest`、`AdminServiceTest`、`ErrorResponseContractTest`（含 `backend/src/test/resources/auth/schemas/*.schema.json` 字段集合对比与递归敏感字段扫描）。
- 运行验证：`mvn test`（`JAVA_HOME=D:\Java\jdk-25`）、`frontend npm run build`、根 `npm run check`；启动后端对 MySQL 开发库做接口冒烟验证（含 dev 模式从 `dev-mail/*.eml` 外部读取验证码完成验证接口，以及本机临时 SMTP 接收端验证 `smtp` 模式）。
- 投递测试：`VerificationCodeDeliveryTest` 覆盖 dev 文件 `.eml` 写入与外部可读、目录不可写时统一 `500`、SMTP 真实 `MimeMessage` 组装（收件人/主题/正文验证码）与发送失败脱敏。
- TDD 说明：本 change 规格已逐条明确输入输出，采用先写 JUnit 测试再实现核心类；对纯配置/映射改动（列更名、前端文案适配）以构建、`mvn test` 与接口冒烟作为替代验证。

### 7. 已批准 API 设计草案落地（auth-api v1.0）

- `docs/specs/auth-api/spec.md`（v1.0）批准后，与现有实现逐项核对：注册/登录/Token 验证（复用 `GET /api/users/me`，不新增 validate/refresh 接口）、字段约束、统一错误策略与页面配合约定均已实现，无需行为改动。
- 未决事项按草案第 10 节建议维持现状：无刷新令牌、无服务端登出吊销、无限流、邮箱不唯一、密码仅长度约束、无 `rememberMe`、无验证码重发；后续如需引入须另开 change。
- 本轮补充契约测试：`alg:none` 无签名令牌拒绝、令牌对应用户不存在时按未认证处理、公开接口携带无效令牌按匿名处理、管理员入口 `active` 非管理员角色令牌放行至角色规则、登录未知字段 `rememberMe` 拒绝、注册邮件投递失败异常传播。
- 验证中发现规格自相矛盾：字段校验错误响应需要 `fieldErrors.password` 定位非法字段（E1），而递归禁止字段扫描（E12）禁止出现 `password` 键。经澄清：`error.fieldErrors` 对象自身的键是校验字段标识（只回显字段名、绝不回显字段值），不纳入禁止字段集合；其余所有键名、`fieldErrors` 值与字符串内容仍严格扫描，详见 `docs/specs/auth-api/spec.md` 3.2 例外说明。

## Risks

- 全局错误结构变化影响其他模块前端提示：`http.ts` 已兼容读取，构建与 E2E 用例同步检查。
- 开发库旧表结构不兼容：必须重置 `mall_dev` 后再启动验证，README 记录该要求。
