# Design

## 背景与约束

- Web 前端 `frontend/` 为 Vue 3 + Element Plus + Pinia + Vue Router + Vite，已裁剪为运营后台；`/` 重定向 `/admin`，`/login` 只允许 `ADMIN`。
- 买家端现有能力均为后端 API + 微信小程序（`miniprogram/`）。平台约束：单笔订单仅含一个商品、无购物车（GC-09）；手机号非唯一（M1 明确 `users.phone` 不设唯一约束）；dev 环境对微信登录/支付/退款均采用 mock 模式。
- 用户已确认：手机号 + 验证码（mock）、完整买家 Web 端、独立买家路由 `/buyer/*`。

## 关键决策

### D1 认证方式：手机号 + 验证码（dev mock）

- 端点：`POST /api/auth/sms-code`、`POST /api/auth/phone-login`，均在 `/api/auth/**` permitAll 下，**不要求 Idempotency-Key**（与 `login`/`wechat-login` 一致，避免短信发送/登录被幂等键阻塞）。
- `SmsProperties`：`app.sms.mock`（dev 默认 `true`，prod 默认 `false`）、`app.sms.mock-code`（默认 `123456`，必须 6 位数字）、`app.sms.code-ttl-seconds`（默认 300）、`app.sms.cooldown-seconds`（默认 60）。
- `SmsCodeService`（接口）+ `MockSmsCodeService`（`@ConditionalOnProperty app.sms.mock=true`）+ `UnconfiguredSmsCodeService`（mock=false 时抛 `503 SMS_NOT_CONFIGURED`）。内存 `ConcurrentHashMap<phone, CodeEntry>` 保存验证码/过期时间/上次发送时间（单实例 dev；生产需外部存储，列入 Non-Goals）。
- 冷却：发送成功记录时间，60 秒内重复发送抛 `429 SMS_CODE_RATE_LIMITED`；冷却判断优先于生成新码，不重置旧验证码。
- 校验：`consume(phone, code)` 原子校验格式/是否过期/是否匹配；成功即移除（一次性）；失败抛 `400 INVALID_SMS_CODE`（`fieldErrors.code`），不区分具体原因，避免枚举。
- 响应：`200 { expiresInSeconds, mockCode? }`，`mockCode` 仅 mock 模式返回（便于本地联调，页面提示条展示）；日志只打印 `maskPhone(phone)`，禁止打印验证码。
- 备选：固定验证码永久有效（不安全且无法测一次性/过期）→ 不采纳；引入 Redis/短信 SDK（超出范围、增加依赖）→ 不采纳。

### D2 账号解析：复用已有买家账号，缺失时自动建号

- 查询 `role=BUYER AND status != 'deleted' AND phone = ?`，按 `id` 升序取第一条（确定性；兼容 M1 非唯一约束）。
- 未找到：创建 `username = "web_" + sha256(phone).substring(0, 24)`、`nickname = "用户" + 手机号后 4 位`、`phone`、`role=BUYER`、`status=active`、`passwordHash=null`、`openid=null`；`DuplicateKeyException` 时回查 `username` 重试一次。
- 备选：新增手机号唯一约束或独立 Web 账号表 → 需迁移并会分裂同一自然人跨端订单，不采纳；用 `username` 做登录标识 → 用户要求手机号登录，不采纳。
- 账号状态：复用 `AuthService.issueForExisting` 的既有约定：`locked` → `423 ACCOUNT_LOCKED`，`deleted` → `401 ACCOUNT_DELETED`（与 `docs/specs/auth-api/spec.md` 一致，不另造状态码）。
- `AuthService.login` 保持仅 `ADMIN`；不改 `/api/auth/login` 契约与错误码。

### D3 配置与契约

- `IdempotencyFilter.EXCLUDED_PATHS` 增加 `/api/auth/sms-code`、`/api/auth/phone-login`。
- `OpenApiConfig`：`IDEMPOTENCY_EXCLUDED_PATHS` 增加两路径，更新 `API_DESCRIPTION` 文案，`AuthController` `@Tag` 描述更新；无需加入 `PUBLIC_POST_PATHS`（已有 `authentication` 豁免列表；若实现验证 `/v3/api-docs` 安全标注，按 `/auth/**` 现有规则处理）。
- 无需 schema 迁移：`users.phone`、`password_hash`、`role`、`status` 均已存在。
- 已有安全测试（`AuthStateGateFilterTest`/`OpenApiConfigTest`/`IdempotencyFilterTest` 等）补充新路径的公开 POST 行为覆盖，确认新端点不受 Bearer 与幂等键约束。

### D4 前端路由与守卫

- 新增 `/buyer` 路由树（懒加载），顶部独立买家布局 `BuyerLayout.vue`（Logo 回 `/buyer`、搜索入口、我的订单、我的退款、个人中心、昵称/退出登录；登录页不套布局）。
- meta：`public`（首页/详情，无需登录）、`requiresBuyer`（checkout/pay/orders/refunds/profile）、`buyerGuestOnly`（`/buyer/login`）。
- 守卫：`requiresBuyer` 且未认证 → `/buyer/login?redirect=...`；`ADMIN` 访问 `/buyer/**` → `/admin`；`BUYER` 访问 `/admin` 沿用现状（`requiresAdmin` 已将其登出并提示，避免破坏现有 E2E 断言）；`buyerGuestOnly` 且已登录买家 → `/buyer`。
- `useAuthStore` 增加 `isBuyer`、`loginWithPhone`、`sendSmsCode`、`logout` 复用于买家/运营（清理同一 localStorage key）；`resolveRedirect` 增加默认路径参数，买家端默认 `/buyer`。
- 防回归：`/`、`/login`、`/admin`、`/posts*` 行为不变。

### D5 买家端页面与复用接口

| 页面 | 路由 | 复用接口 |
|---|---|---|
| 登录 | `/buyer/login` | `POST /api/auth/sms-code`、`POST /api/auth/phone-login` |
| 首页 | `/buyer` | `GET /api/products`、`GET /api/categories` |
| 详情 | `/buyer/products/:id` | `GET /api/products/{id}` |
| 确认订单 | `/buyer/checkout?productId=` | `GET /api/addresses`、`POST /api/addresses`、`POST /api/orders`、`GET /api/products/{id}` |
| 收银台 | `/buyer/pay/:orderNo` | `GET /api/orders/{orderNo}`、`POST /api/orders/{orderNo}/pay`、`POST /api/orders/{orderNo}/cancel` |
| 我的订单 | `/buyer/orders` | `GET /api/orders?status=` |
| 订单详情 | `/buyer/orders/:orderNo` | `GET /api/orders/{orderNo}`、`POST .../confirm`、`POST .../cancel`、`POST .../refunds`、`GET /api/refunds/mine?orderNo=` |
| 我的退款 | `/buyer/refunds` | `GET /api/refunds/mine` |
| 个人中心 | `/buyer/profile` | `GET/PUT /api/users/me`、`GET/POST/PUT/DELETE /api/addresses` |

- `frontend/src/api/buyer.ts`：`fetchProducts`、`fetchProductDetail`、`fetchCategories`、`fetchAddresses`、`createAddress`、`updateAddress`、`deleteAddress`、`createOrder`、`fetchOrders`、`fetchOrder`、`payOrder`、`cancelOrder`、`confirmOrder`、`applyRefund`、`fetchMyRefunds`、`updateProfile`、`reportFunnelEvent`、`buildFunnelEventId`；`sendSmsCode`、`phoneLogin` 位于 `api/auth.ts`。所有写请求依赖 `http` 拦截器自动生成 `Idempotency-Key`（`/auth/*` 除外）。
- 结算手机号：`UserResponse.phone` 为脱敏值，不能预填完整号码；联系电话由买家每次填写（11 位，后端下单时绑定）。
- 漏斗埋点：登录后首页对当前页商品按 `productId` 去重上报 `PRODUCT_EXPOSURE`（`payload.position`），详情页每次进入上报一次 `PRODUCT_VIEW`；失败静默（沿用小程序 `utils/funnel.js` 语义）。
- 样式：复用 `--tb-*`、`tb-card`、`page-header`、`muted`、`pagination-wrap` 与 Element Plus；新增少量买家端样式到 `styles/main.css`；移动端 375px 单列、顶部导航折叠为图标/文字；不引入新依赖。
- 金额统一使用既有 `formatPrice`（分 → `¥x.xx`），时间使用 `formatDateTime`（`YYYY-MM-DD HH:mm`）。

### D6 测试与 TDD 例外

- 后端：先写失败测试（`SmsCodeServiceTest`、`AuthServicePhoneLoginTest`、`AuthControllerSmsTest` 或等价 MockMvc 测试；`OpenApiConfigTest`、`IdempotencyFilterTest` 增补）再实现；`cd backend && mvn test` 全绿。
- 前端：仓库无组件测试工具（根 Vitest 仅覆盖 todo），按项目先例以 Playwright E2E + `vue-tsc`/`eslint`/`npm run build` 作为验收；新增 `tests/e2e/BuyerWeb.spec.ts` 覆盖登录、浏览、下单支付、发货、退款、个人中心/地址关键路径，并在 `playwright.config.ts` 的 `testMatch` 中纳入 `['XiaoFanDianShang.spec.ts', 'BuyerWeb.spec.ts']`（保持既有 E2E 不受影响）。按团队纪律不自动运行浏览器 E2E，用户要求时再跑。
- 阶段门：`npm run check` 退出码 0（含 lint、typecheck、Vitest、build、OpenSpec 校验）。

### D7 文件落位

- 后端：`controller/AuthController.java`、`service/AuthService.java`、新增 `service/SmsCodeService.java`、`service/MockSmsCodeService.java`、`service/UnconfiguredSmsCodeService.java`、`config/SmsProperties.java`、`security/IdempotencyFilter.java`、`config/OpenApiConfig.java`、`resources/application.yml`；测试镜像在 `backend/src/test/java/**`。
- 前端：`src/router/index.ts`、`src/store/auth.ts`、`src/api/auth.ts`、`src/api/buyer.ts`（新）、`src/types/index.ts`、`src/utils/auth.ts`、`src/App.vue`、`src/styles/main.css`、`src/components/BuyerLayout.vue`（新）、`src/views/buyer/BuyerLoginView.vue`、`BuyerHomeView.vue`、`BuyerProductView.vue`、`BuyerCheckoutView.vue`、`BuyerPayView.vue`、`BuyerOrdersView.vue`、`BuyerOrderDetailView.vue`、`BuyerRefundsView.vue`、`BuyerProfileView.vue`（均为新文件）。
- 测试/文档：`tests/e2e/BuyerWeb.spec.ts`、`playwright.config.ts`、`README.md`、本 change。

## 未决问题

无。以下为已确定取舍：不支持购物车、不支持买家密码登录、不接真实短信商、不改手机号非唯一约束。
