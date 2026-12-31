# Proposal

## Why

已批准的规格草稿 `docs/specs/auth-module.md`（v1.0）定义了电商平台 Auth 模块的目标行为，但当前实现与规格存在差异：`users.status` 仅为 `1/0`，禁用账号登录返回 `403`，令牌过滤器对非正常状态一律退化为未认证 `401`，响应为扁平 `ErrorResponse`，`UserResponse` 缺少 `status`/`email`，且没有邮箱验证、自助注销与严格请求体校验。需要把规格转为本 change 并实施。

## What Changes

- 将 `docs/specs/auth-module.md` 转为 `specs/auth/spec.md` 增量规格，覆盖注册、登录、邮箱验证、`/users/me` 查询/修改/注销、管理员锁定/解锁与令牌鉴权。
- 落地安全边界：统一响应白名单，所有响应、错误、字段错误与日志禁止出现 `password_hash`/`password`/`salt`/`verification_code` 等敏感字段；密码保持 BCrypt 慢哈希，验证码仅存不可逆摘要并经受控投递通道发送。
- 落地账号状态机：`active`/`locked`/`deleted`/`email_unverified` 分别对应认证响应码 `200`/`423`/`401`/`403`；固定判定顺序与迁移规则，`deleted` 为终态且用户名永久占用。
- 统一错误契约为 `{ "error": { "code", "message", "fieldErrors"? } }`，同步更新 `GlobalExceptionHandler`、`SecurityConfig`、前端 `http.ts` 与 E2E 断言。
- 后端实现严格 JSON 请求体解析（媒体类型 `415`、体限 `16384` 字节 `413`、重复键/未知字段 `400`）、`/api/auth/verify-email`、`DELETE /api/users/me`、验证码表与管理员状态入口 `active/locked` 迁移语义。
- 前端适配：用户类型与管理员用户管理改用四态枚举，错误消息读取新结构；保持既有淘宝风格页面与 E2E 流程可用。
- 真实邮件通道：新增 `spring-boot-starter-mail` 与 `SmtpVerificationCodeDelivery`（标准 SMTP，`spring.mail.*`/`MAIL_*` 配置）；开发环境默认 `file` 模式将验证码邮件写入后端外部目录 `dev-mail/*.eml`（不写日志/响应），开发者从文件读取验证码。
- 前端邮箱验证：注册页新增可选邮箱；新增 `/verify-email` 验证页面（用户名+验证码）；登录返回 `EMAIL_UNVERIFIED` 时引导到验证页；验证成功后持久化令牌并跳转。
- 新增 JUnit 测试与 JSON Schema 契约文件，覆盖状态机、判定顺序、错误结构、敏感字段递归扫描、SMTP/开发文件投递与前端构建。
- 吸收已批准的 `docs/specs/auth-api/spec.md`（v1.0）：明确注册、登录与 Token 验证（`GET /api/users/me` + 全局过滤器）为核心 API 契约，固化字段约束、错误处理策略、Token 声明（HS256、24h、拒绝 `alg:none`）与未决事项结论；无新增运行行为，补充对应契约测试。

## Capabilities

### New Capabilities

- `auth`: 用户认证、账号状态机、安全边界与错误契约的完整可观察行为。

### Modified Capabilities

无（`openspec/specs/` 目前为空；本 change 新增 `auth` 能力）。

## Impact

- 后端：`backend/src/main/java/com/xiaofandianshang/mall/{controller,service,security,config,dto,entity,repository}` 中与 auth / user / admin 状态相关的类；`backend/src/main/resources/schema.sql`、`application.yml`；`backend/src/test/java/...`。
- 前端：`frontend/src/{api,store,types,views}` 中 auth / http / admin 相关文件。
- 工程与文档：`tests/e2e/XiaoFanDianShang.spec.ts` 中 WT-43 文案断言；`README.md` 权限与状态说明。
- 数据库：`users` 表列名与状态枚举调整、新增 `verification_codes` 表；开发库 `mall_dev` 需重置后重新写入种子数据。
- 依赖：不新增运行时依赖；测试仅使用既有 `spring-boot-starter-test`（JUnit 5 + Mockito + Jackson）。

## Non-Goals

不实现验证码重发与发送限流、找回密码、修改密码、刷新令牌、第三方登录、多因素认证；不接入特定邮件服务商专有 SDK（仅使用标准 SMTP 与开发环境文件投递）；不修改商品/店铺/订单等其他模块的既有业务语义（仅共享统一错误格式与认证状态门禁）。
