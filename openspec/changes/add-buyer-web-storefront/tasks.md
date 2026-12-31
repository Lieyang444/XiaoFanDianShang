# Tasks

## 1. 后端认证：发送验证码与手机号登录（TDD）

- [x] 1.1 先写失败测试 `backend/src/test/java/com/xiaofandianshang/mall/service/SmsCodeServiceTest.java`：覆盖 11 位手机号校验（非法抛 `400 INVALID_REQUEST` + `fieldErrors.phone`）、mock 模式生成 6 位码且默认 `123456`、5 分钟过期、一次性消费、60 秒冷却返回 `429 SMS_CODE_RATE_LIMITED`、`app.sms.mock=false` 时抛 `503 SMS_NOT_CONFIGURED`、日志不输出完整手机号；运行 `cd backend && mvn -q -Dtest=SmsCodeServiceTest test` 确认因缺实现失败。
- [x] 1.2 实现 `config/SmsProperties.java`（`app.sms.mock/mock-code/code-ttl-seconds/cooldown-seconds`，默认 `false/123456/300/60`；dev 配置 `application-dev.yml` 设 `mock: true`）、`service/SmsCodeService.java`（接口与结果记录，如 `SendResult(int expiresInSeconds, String mockCode)`）、`service/MockSmsCodeService.java`（内存存储、原子校验、时钟注入）、`service/UnconfiguredSmsCodeService.java`；运行 `cd backend && mvn -q -Dtest=SmsCodeServiceTest test` 通过。
- [x] 1.3 先写失败测试 `backend/src/test/java/com/xiaofandianshang/mall/service/AuthServicePhoneLoginTest.java`：新手机号自动建号（`role=BUYER`、`status=active`、`username` 以 `web_` 开头、`nickname=用户+后4位`、`passwordHash=null`、`phone` 绑定）；已有绑定手机号买家复用同 `id`；多个同手机号买家取最小 `id`；验证码错误/已使用抛 `400 INVALID_SMS_CODE`（`fieldErrors.code`）且不签发 JWT；`locked`/`deleted` 分别抛 `423 ACCOUNT_LOCKED`/`401 ACCOUNT_DELETED`；`UserResponse.phone` 脱敏、响应无 `openid`/`passwordHash`；`UserMapper` 补充 `findBuyersByPhone`/`findByUsername` 等所需方法。
- [x] 1.4 在 `service/AuthService.java` 实现 `phoneLogin(PhoneLoginRequest)`（复用 `issueForExisting` 状态检查与 `buildAuthResponse`，处理建号竞态 `DuplicateKeyException`），新增 DTO `SmsCodeRequest`/`PhoneLoginRequest`/`SmsCodeResponse`；运行 `cd backend && mvn -q -Dtest=AuthServicePhoneLoginTest test` 通过。

## 2. 后端端点、安全与 OpenAPI 契约

- [x] 2.1 在 `controller/AuthController.java` 增加 `POST /api/auth/sms-code` 与 `POST /api/auth/phone-login`（公开、无幂等键），更新 `@Tag` 说明；`AuthRequestParser`（或等价解析器）支持两个新请求体并保持未知字段/类型错误返回 `400 INVALID_REQUEST`。
- [x] 2.2 先写失败测试（MockMvc 或直接控制器测试）验证：两新端点匿名可访问且不需要 `Idempotency-Key`；`/api/auth/login` 对买家仍返回 `403 FORBIDDEN`；买家登录得到的 JWT 访问 `/api/admin/orders` 返回 `403 FORBIDDEN`、访问 `/api/users/me` 返回 `200`。
- [x] 2.3 更新 `security/IdempotencyFilter.java` 的 `EXCLUDED_PATHS` 与 `config/OpenApiConfig.java` 的 `IDEMPOTENCY_EXCLUDED_PATHS`、API 描述文案；在 `OpenApiConfigTest` 与 `IdempotencyFilterTest` 增加断言：两个新端点无 `bearerAuth`、无 `Idempotency-Key` 必填，且带 Bearer 不携带幂等键调用不被 `IDEMPOTENCY_KEY_REQUIRED` 拒绝；运行 `cd backend && mvn -q -Dtest=OpenApiConfigTest,IdempotencyFilterTest,AuthControllerSmsTest test` 通过。
- [x] 2.4 运行 `cd backend && mvn test`，确认全部测试通过且无跳过/失败。

## 3. 前端认证基础与路由

- [x] 3.1 扩展 `frontend/src/types/index.ts`：`SmsCodeResponse`、`PhoneLoginPayload`、`FunnelEventType`、`Product`/`ProductDetail`/`Category`/`Address`/`Order`/`Refund` 等买家端复用类型（复用既有定义时不重复声明）；扩展 `frontend/src/api/auth.ts`：`sendSmsCode`、`phoneLogin`；新增 `frontend/src/api/buyer.ts` 覆盖商品、分类、地址、订单、支付、退款、资料与漏斗上报（写请求依赖 `http` 自动 `Idempotency-Key`）。
- [x] 3.2 扩展 `frontend/src/store/auth.ts`：`isBuyer`、`sendSmsCode`、`loginWithPhone`（成功后 `persist`）并导出；`frontend/src/utils/auth.ts` 的 `resolveRedirect` 支持传入默认路径，新增买家端错误文案映射（`INVALID_SMS_CODE`、`SMS_CODE_RATE_LIMITED`、`SMS_NOT_CONFIGURED`、`ACCOUNT_LOCKED`、`ACCOUNT_DELETED`）。
- [x] 3.3 在 `frontend/src/router/index.ts` 注册 `/buyer/login` 与 `/buyer` 子路由（`/buyer`、`/buyer/products/:id`、`/buyer/checkout`、`/buyer/pay/:orderNo`、`/buyer/orders`、`/buyer/orders/:orderNo`、`/buyer/refunds`、`/buyer/profile`），实现守卫：`requiresBuyer` 未登录跳 `/buyer/login?redirect=...`；`ADMIN` 访问任意 `/buyer/**` 跳 `/admin`；已登录买家访问 `/buyer/login` 跳 `/buyer`；`/login`、`/admin`、`/posts*` 行为不变；`npm run typecheck` 通过。
- [x] 3.4 在 `frontend/src/api/http.ts` 的 401 处理与 `setUnauthorizedHandler` 中确认买家端未登录/过期跳转 `/buyer/login`（保留运营端跳 `/login` 的现有行为，按当前路径前缀分流）；`npm run typecheck` 通过。

## 4. 买家端布局与登录页

- [x] 4.1 新增 `frontend/src/components/BuyerLayout.vue`：顶部导航（Logo → `/buyer`、我的订单、我的退款、个人中心、昵称与退出登录；未登录显示「登录」入口），内容插槽 `router-view`；`frontend/src/App.vue` 在 `/buyer*` 路由隐藏运营后台头部；`frontend/src/styles/main.css` 增加买家端基础布局与响应式样式（375px 单列无横向溢出）。
- [x] 4.2 新增 `frontend/src/views/buyer/BuyerLoginView.vue`：手机号（11 位校验）与 6 位验证码输入、获取验证码按钮（60 秒倒计时、调用 `POST /api/auth/sms-code`、mock 响应以提示条展示 `mockCode`）、登录（调用 `POST /api/auth/phone-login`）、字段错误与整体错误回显、成功后按 `redirect` 跳转；带 `data-testid`：`buyer-login-phone`、`buyer-login-code`、`buyer-login-send-code`、`buyer-login-submit`、`buyer-login-error`、`buyer-login-mock-code`。
- [x] 4.3 在 `frontend` 运行 `npm run type-check` 与根 `npm run lint`，确认无错误。

## 5. 买家端商品浏览与埋点

- [x] 5.1 新增 `frontend/src/views/buyer/BuyerHomeView.vue`：关键词搜索、分类筛选（`GET /api/categories`）、分页（`/api/products?keyword&categoryId&page&size`）、商品卡片（封面、标题、副标题、`formatPrice`、售罄标签）、空态/加载态；已登录买家对当前页曝光商品按 `productId` 去重上报 `PRODUCT_EXPOSURE`（`reportFunnelEvent`，失败静默）。
- [x] 5.2 新增 `frontend/src/views/buyer/BuyerProductView.vue`：调用 `GET /api/products/{id}` 展示封面、标题、副标题、价格、库存/售罄、评分与评价数、描述与详情图；售罄或 404 时展示对应状态并禁用购买；已登录买家上报一次 `PRODUCT_VIEW`；「立即购买」跳 `/buyer/checkout?productId={id}`（未登录则由 `requiresBuyer` 守卫引导登录）。
- [x] 5.3 `cd frontend && npm run build` 通过且 `npm run typecheck` 无错误。

## 6. 确认订单、收银台与订单

- [x] 6.1 新增 `frontend/src/views/buyer/BuyerCheckoutView.vue`：读取 `productId` 查询参数并加载商品详情；加载地址列表、选择默认地址、内联新增地址（收货人/手机号/省市区/详细地址/默认）；数量输入（1..库存）、履约联系电话（11 位校验，不预填脱敏值）、备注；提交 `POST /api/orders` 成功后跳 `/buyer/pay/{orderNo}`；回显 `fieldErrors`；`data-testid`：`buyer-checkout-submit`、`buyer-checkout-phone`、`buyer-checkout-qty`、`buyer-address-add`。
- [x] 6.2 新增 `frontend/src/views/buyer/BuyerPayView.vue`：加载 `GET /api/orders/{orderNo}` 展示订单号、金额与 `expiresAt`；「微信支付」调用 `POST /api/orders/{orderNo}/pay`（`{paymentMethod:'WECHAT'}`），成功提示并跳 `/buyer/orders/{orderNo}`；「取消订单」二次确认后调用 `POST /api/orders/{orderNo}/cancel`，成功跳 `/buyer/orders`；非 `PENDING_PAY` 订单展示当前状态并提供查看订单入口；`data-testid`：`buyer-pay-submit`、`buyer-pay-cancel`。
- [x] 6.3 新增 `frontend/src/views/buyer/BuyerOrdersView.vue`：调用 `GET /api/orders`（支持 `status` 筛选）展示订单卡片（订单号、商品标题、数量、金额、状态标签、下单时间、物流摘要），空态与加载态；点击进入详情。
- [x] 6.4 新增 `frontend/src/views/buyer/BuyerOrderDetailView.vue`：展示明细、金额、收货信息、支付信息、物流（公司/单号/发货时间）与本订单退款记录（`GET /api/refunds/mine?orderNo=`）；按状态提供去支付、取消订单、确认收货、申请退款入口及二次确认；操作成功后刷新订单与退款记录，失败展示后端错误；`data-testid`：`buyer-order-status`、`buyer-order-shipping`、`buyer-order-confirm`、`buyer-order-cancel`、`buyer-refund-apply`。

## 7. 退款、个人中心与地址

- [x] 7.1 在 `BuyerOrderDetailView.vue` 增加申请退款表单/弹窗：原因（1–255 必填）、说明（选填），调用 `POST /api/orders/{orderNo}/refunds`；提交成功提示并刷新退款记录；`409`/`400` 展示错误文案；`data-testid`：`buyer-refund-reason`、`buyer-refund-desc`、`buyer-refund-submit`。
- [x] 7.2 新增 `frontend/src/views/buyer/BuyerRefundsView.vue`：调用 `GET /api/refunds/mine`，展示退款单号、五态标签（待审核/退款中/已退款/已驳回/退款失败）、金额、原因、说明、驳回理由、失败原因/失败码、微信退款单号与创建/审核/退款时间，支持按状态筛选与空态；`data-testid`：`buyer-refunds-table`、`buyer-refund-status-{refundNo}`。
- [x] 7.3 新增 `frontend/src/views/buyer/BuyerProfileView.vue`：展示昵称/脱敏手机号/头像，编辑昵称与手机号（`PUT /api/users/me`，成功后更新 auth store）；地址列表与新增/编辑/删除（删除二次确认）及默认标记（`/api/addresses` CRUD）；写操作由 `http` 自动携带幂等键；失败回显 `fieldErrors`。
- [x] 7.4 `cd frontend && npm run build` 通过，根 `npm run check` 退出码 0。

## 8. 文档、E2E 契约与阶段门收尾

- [x] 8.1 新增 `tests/e2e/BuyerWeb.spec.ts`（desktop + mobile 项目复用）：覆盖未登录浏览商品与跳转登录、手机号 mock 验证码登录与退出、下单支付（含 `Idempotency-Key` 请求断言）、运营发货后买家详情看到物流、申请退款与驳回/退款记录展示、个人中心改昵称与地址增删；在 `playwright.config.ts` 的 `testMatch` 中加入 `BuyerWeb.spec.ts`（不改变既有 `XiaoFanDianShang.spec.ts` 行为）；运行 `npm run typecheck` 与 `npm run lint` 通过（不自动运行 E2E）。
- [x] 8.2 更新 `README.md`：买家端 Web 入口（`/buyer/login`）与功能说明、开发环境 mock 验证码说明（`123456`）、`SMS_MOCK`/`SMS_MOCK_CODE` 环境变量、API 摘要新增 `/api/auth/sms-code`、`/api/auth/phone-login`、公开路径说明；在 `docs/specs/m1-identity-user.md` 范围外说明处追加「已由 add-buyer-web-storefront 补齐网页手机验证码登录」注记（不改既有约束）。
- [x] 8.3 最终验证：`cd backend && mvn test` 全绿；`cd frontend && npm run build` 通过；根 `npm run check` 退出码 0 且 OpenSpec `openspec validate --all --strict` 包含本 change 全部通过；逐条核对本文件任务并在实现完成后勾选。
