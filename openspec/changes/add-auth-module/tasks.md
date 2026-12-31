# Tasks

## 1. OpenSpec 与文档

- [x] 1.1 将 `docs/specs/auth-module.md` 转为 `openspec/changes/add-auth-module` 产物（proposal、specs/auth/spec.md、design、tasks）并通过 `npm run openspec:validate`。验证：`npm run openspec:validate` 退出码 0。
- [x] 1.2 更新 `docs/specs/auth-module.md` 状态为已批准并指向 change；更新 `README.md` 中账号状态、错误格式、管理员禁用/启用与新表说明。验证：文档审阅一致。

## 2. 后端数据与基础设施

- [x] 2.1 更新 `schema.sql`（`users` 增加 `email`、`password_hash`、四态 `status`；新增 `verification_codes`）与 `application.yml`（`throw-exception-if-no-handler-found`、关闭静态资源映射）；更新 `User` 实体、`UserMapper`、`DevDataInitializer`。验证：`mvn -q -DskipTests compile` 通过。
- [x] 2.2 统一错误契约：`ErrorResponse` 改为 `{error:{code,message,fieldErrors?}}`；`BusinessException` 增加 `code`/`fieldErrors`；`GlobalExceptionHandler` 与 `SecurityConfig` 错误输出适配并补齐 404/405/415 处理；新增 `AuthRequestParser` 严格解析与字段校验。验证：`mvn test` 中 `AuthRequestParserTest`、`ErrorResponseContractTest` 通过。
- [x] 2.3 重写认证状态门禁：`JwtAuthenticationFilter` 按当前用户状态输出 401/403/423/500 或放行，设置 `Cache-Control: no-store`；更新 `CustomUserDetailsService`、`UserPrincipal`、`UserResponse`（增加 `email`/`status`）。验证：`AuthStateGateFilterTest` 通过。
- [x] 2.4 实现认证业务：`AuthService` 注册/登录/验证激活/资料修改/注销，`AuthController` 新增 `verify-email`，`UserController` 新增 `DELETE /users/me`，`VerificationCodeMapper` 与 `VerificationCodeDelivery`；`AdminService`/`AdminController` 用户状态入口仅接受 `active`/`locked` 并按迁移表处理，`AdminUserResponse` 对齐白名单字段。验证：`AuthServiceTest`、`AdminServiceTest` 通过。

## 3. 前端与 E2E 适配

- [x] 3.1 更新 `frontend/src/api/http.ts` 错误消息读取；`types` 中 `User`/`AdminUser` 增加 `email`/`status` 四态字符串；`AdminView.vue` 用户状态展示与切换改为 `active`/`locked`。验证：`frontend npm run build` 退出码 0。
- [x] 3.2 更新 `tests/e2e/XiaoFanDianShang.spec.ts` 中 WT-43 的禁用登录文案断言为「账号已被锁定」。验证：根 `npm run lint` 通过。

## 4. 验证与收尾

- [x] 4.1 运行后端单元测试：`JAVA_HOME=D:\Java\jdk-25 mvn test`（含 schema 字段契约与敏感字段递归扫描）。验证：全部测试通过，退出码 0。
- [x] 4.2 重置 `mall_dev` 并启动后端 + 前端，使用临时脚本对注册（无邮箱/带邮箱）、登录四态响应码、`/users/me`、修改昵称、注销、管理员锁定/解锁、401/403/404/405/409/413/415/423 与响应敏感字段扫描做接口冒烟，并清理临时脚本/验证运行。验证：冒烟全部通过，响应无禁止字段。
- [x] 4.3 运行 `npm run check` 与 `npm run openspec:validate`，核对全部任务与规格场景证据。验证：退出码均为 0。


## 5. 真实邮件通道与前端邮箱验证页（增量批准）

- [x] 5.1 接入真实 SMTP 邮件通道：`backend/pom.xml` 增加 `spring-boot-starter-mail`；`application.yml`/`application-dev.yml`/`application-prod.yml` 增加 `spring.mail.*` 与 `app.mail.*` 配置；新增 `MailProperties`、`SmtpVerificationCodeDelivery`，移除 `NoopVerificationCodeDelivery`。验证：`mvn test` 中 `VerificationCodeDeliveryTest` 通过。
- [x] 5.2 开发环境外部取码：新增 `DevFileVerificationCodeDelivery`（dev 默认 `file` 模式，验证码邮件写入 `dev-mail/*.eml`，不写日志/响应）；`.gitignore` 忽略 `backend/dev-mail/`。验证：`VerificationCodeDeliveryTest` 通过，dev 环境接口冒烟可从外部文件读取验证码。
- [x] 5.3 前端邮箱验证：新增 `VerifyEmailView.vue` 与 `/verify-email` 路由；`RegisterView` 可选邮箱并在 `email_unverified` 时跳转验证页；`LoginView` 按 `EMAIL_UNVERIFIED` 错误码跳转验证页；`http.ts` 错误附带 `code`/`status`；`api/auth.ts` 与 `store/auth.ts` 增加 `verifyEmail`。验证：`frontend npm run build` 退出码 0。
- [x] 5.4 文档与验证更新：更新 `README.md`、`docs/specs/auth-module.md` 与 change 产物；运行 `mvn test`、`frontend npm run build`、`npm run check` 及 dev/SMTP 模式接口冒烟。验证：全部通过。


## 6. auth-api 设计草案批准落地（无新增运行行为）

- [x] 6.1 固化已批准的 `docs/specs/auth-api/spec.md` 为 v1.0，纳入本 change 的 proposal、design 与 specs/auth/spec.md 增量（核心入口、Token 声明/验证复用 `GET /api/users/me`、错误策略、未决事项维持现状）。验证：`npm run openspec:validate` 退出码 0。
- [x] 6.2 补充核心 API 契约测试：`JwtTokenProviderTest` 覆盖 `alg:none` 拒绝；`AuthStateGateFilterTest` 覆盖令牌对应用户不存在、公开接口携带无效令牌匿名处理、管理员入口 `active` 非管理员令牌放行至角色规则；`AuthRequestParserTest` 覆盖登录/验证/资料入口未知字段（如 `rememberMe`）；`AuthServiceTest` 覆盖注册邮件投递失败异常传播。验证：`mvn test` 全部通过。
- [x] 6.3 全量验收：运行 `mvn test`、`frontend npm run build`、`npm run check`，并对核心注册/登录/Token 验证做接口冒烟（缺失/无效/错误密钥/`alg:none`/用户不存在令牌 401、锁定 423、未知字段 400、未知路径/方法 404/405、敏感字段扫描），确认与 `docs/specs/auth-api/spec.md` 第 11 节 A1–A8 一致且开发库保持干净种子数据。验证：全部通过并记录证据。
