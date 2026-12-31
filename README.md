# XiaoFanDianShang

XiaoFanDianShang 仓库当前包含以下内容：

1. **双端电商平台（`backend/` + `frontend/` + `miniprogram/`）**：遵循全局平台约定 `docs/specs/platform-conventions-migration.md` 与 OpenSpec 规格 `openspec/changes/refactor-platform-conventions/specs/platform/spec.md`（GC-01～GC-18）。
   - 终端：**微信小程序（买家）** + **买家 Web 端（`/buyer/*`）** + **Web 管理后台（运营，`/admin`）**，不提供原生 App。
   - 角色：买家（微信用户或手机号验证码用户，`BUYER`）与运营（后台管理员，`ADMIN`，MVP 单人单角色，不做权限分级）。
   - 业务：单规格商品、无购物车、无促销与优惠券、无运费模板、无多商户，单笔订单仅含 1 个商品。
   - 金额：所有金额以整数「分」存储与传输（`BIGINT` / `Long`），禁止浮点运算，展示层按整数分格式化为元。
   - 时间：服务端统一记录 UTC+8，响应序列化为带 `+08:00` 的 ISO 8601（`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`），不接受客户端时间字段。
   - 幂等：所有写接口（登录/发送验证码/支付与退款回调除外）必须携带 `Idempotency-Key`，支持重放、冲突检测与并发保护；`order_no` / `refund_no` 全局唯一且由服务端生成。
   - 订单状态机：`PENDING_PAY → PAID → SHIPPED → COMPLETED`，旁路 `CANCELLED`、`REFUNDING`、`REFUNDED`，仅允许单向推进；退款可由 `PAID` 或 `SHIPPED` 进入。
2. **AI Coding 工程流程与既有 Todo 模块**：以 Harness + OpenSpec + Superpowers 初始化的流程文件（`AGENTS.md`、`harness/`、`openspec/`、`skills/` 等），以及早期实现的单用户私有 Todo REST/JSON API（`src/todo/`、`tests/`、`docs/specs/todo-module.md`）。

**所有后续生成的文件统一保存在本仓库内**，目录与命名约定见 `docs/project-structure.md`。

## 电商平台（双端）

### 项目结构

```text
XiaoFanDianShang/
├── backend/                          # Spring Boot 3.1.0 + Java 21 + MyBatis + MySQL + Spring Security + JWT
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/xiaofandianshang/mall/
│       │   ├── MallApplication.java
│       │   ├── entity/               # User、Category、Product、StockLog、UserAddress、Order、OrderItem、Payment、Review、Refund、IdempotencyRecord
│       │   ├── dto/                  # 请求/响应记录（金额均为 *Cents 整数字段）
│       │   ├── repository/           # MyBatis Mapper（注解 SQL，状态迁移带原状态条件）
│       │   ├── service/              # Auth/Product/Order/Refund/Review/Address/Category/Admin/FileStorage/ProductSnapshot/Payment/PaymentConfirmation/OrderTimeout Service 与 PayGateway
│       │   ├── scheduler/            # OrderTimeoutScheduler（超时关单定时扫描）
│       │   ├── controller/           # Auth/User/Product/Category/Address/Order/Refund/Review/Admin/WechatPayNotify Controller
│       │   ├── config/               # SecurityConfig、TimeConfig(Clock Asia/Shanghai)、JacksonConfig、GlobalExceptionHandler、DevDataInitializer、OrderProperties、WxPayProperties 等
│       │   └── security/             # JwtTokenProvider、JwtAuthenticationFilter、IdempotencyFilter、ApiErrorWriter 等
│       ├── main/resources/
│       │   ├── application.yml       # 公共配置，默认 dev profile
│       │   ├── application-dev.yml   # 本地 MySQL + 自动建表 + 微信 mock 登录 + mock 支付
│       │   ├── application-prod.yml  # 全部通过环境变量注入，不自动执行 SQL
│       │   └── schema.sql            # users / categories / products / stock_log / user_addresses / orders / order_items / payment / reviews / review_images / refunds / idempotency_records
│       └── test/java/...             # 金额/时间/幂等/状态机/退款/微信登录/认证单元与契约测试
├── frontend/                         # Web 运营管理后台（Vue 3 + TypeScript + Vite + Element Plus + Pinia + Axios）
│   └── src/
│       ├── api/                      # http.ts（自动附加 Idempotency-Key）、posts.ts（ApiResponse + parseResponse）、auth.ts、admin.ts、categories.ts
│       ├── components/               # MarkdownEditor.vue（包装 md-editor-v3 的 MdEditor）
│       ├── store/auth.ts             # 登录态（运营 ADMIN 与买家 BUYER）
│       ├── router/index.ts           # /login、/admin、/buyer/*、/posts、/posts/create（需登录）、/posts/:id
│       ├── types/、utils/format.ts   # 新类型、整数分↔元转换与状态文案
│       └── views/                    # LoginView.vue、AdminView.vue、PostListView.vue、PostDetailView.vue、PostEditorView.vue
└── miniprogram/                      # 原生微信小程序（买家端）
    ├── project.config.json / app.js / app.json / app.wxss
    ├── utils/request.js              # baseUrl、Bearer、Idempotency-Key、401 跳登录、错误解析
    ├── utils/format.js               # 整数分→元、UTC+8 时间格式化、状态文案
    └── pages/                        # index、product、checkout、cashier、orders、order-detail、refunds、address、profile
```

根目录的 `.gitignore` 已覆盖 `backend/target/`、`frontend/node_modules/`、`frontend/dist/` 等构建产物；根 `eslint.config.mjs` 忽略 `backend/**`、`frontend/**`、`miniprogram/**`，各子项目独立构建。

### 后端（Spring Boot 3.1.0 + Java 21）

依赖：`spring-boot-starter-web`、`spring-boot-starter-security`、`mybatis-spring-boot-starter`（3.0.3）、`mysql-connector-j`、`jjwt`（0.11.5，api/impl/jackson）、`springdoc-openapi-starter-webmvc-ui`（2.2.0，OpenAPI 文档）、`lombok`、`spring-boot-starter-test`。

- **认证与角色**：
  - `POST /api/auth/login`：运营账号密码登录，仅 `ADMIN` 可成功（非运营账号返回 `403 FORBIDDEN`；凭据错误统一 `401 INVALID_CREDENTIALS`）。
  - `POST /api/auth/wechat-login`：买家微信登录 `{ "code": "...", "nickname"?: "...", "avatarUrl"?: "..." }`；`app.wechat.mock=true`（dev 默认）时以 `mock_` + `SHA-256(code)` 前 32 位生成稳定 openid，生产环境（`WECHAT_APPID`/`WECHAT_SECRET`）调用微信 `jscode2session`，失败或 `errcode != 0` 返回 `502 WECHAT_LOGIN_FAILED` 且不建用户。`users.openid` 唯一，重复登录复用同一 `BUYER` 账号，携带昵称/头像时更新档案；新买家默认昵称「微信用户」+ 4 位，头像默认 `null`。
  - `POST /api/auth/sms-code`：买家网页登录发送验证码 `{ "phone": "13800000000" }`（去空白后 11 位大陆手机号，非法 `400 INVALID_REQUEST` + `fieldErrors.phone`）；同手机号 60 秒冷却（`429 SMS_CODE_RATE_LIMITED`），验证码 6 位、有效期 300 秒且一次性；`app.sms.mock=true`（dev 默认）不真发短信，返回 `{ expiresInSeconds, mockCode }`（`mockCode` 默认 `123456`，可用 `SMS_MOCK_CODE` 覆盖），`app.sms.mock=false` 且未接入真实短信通道时返回 `503 SMS_NOT_CONFIGURED`；日志只输出脱敏手机号。
  - `POST /api/auth/phone-login`：买家手机号验证码登录 `{ "phone", "code" }`；验证码错误/过期/已使用统一 `400 INVALID_SMS_CODE`（`fieldErrors.code`）；按 `role=BUYER` 且 `phone` 匹配、`id` 最小且非注销账号复用，仅存在已注销账号返回 `401 ACCOUNT_DELETED`，无账号时自动创建 `BUYER`（`username=web_<sha256(phone) 前 24 位>`、昵称 `用户` + 手机号后 4 位、无密码、绑定手机号）；`locked` 返回 `423 ACCOUNT_LOCKED`；成功后返回既有 `AuthResponse`（`UserResponse.phone` 为脱敏值）。
  - 不再提供买家注册、邮箱验证码与邮件通道，`email_unverified` 状态与 `MERCHANT` 角色已移除。
  - `GET`/`PUT`/`DELETE /api/users/me` 查询、更新资料（`{ nickname?, avatarUrl?, phone? }`，至少一个字段，`avatarUrl` 可传 `null` 清除）、注销账号（M1 保留不扩展）；`POST /api/users/me/avatar` 上传头像（multipart 字段 `file`，≤2MB，jpeg/png/webp，校验魔数，UUID 命名，`413 PAYLOAD_TOO_LARGE`/`415 UNSUPPORTED_MEDIA_TYPE`/`400 INVALID_REQUEST`）；`GET /api/files/avatars/{name}` 公开只读。
  - **手机号绑定与脱敏（M1）**：手机号统一校验 `^1[3-9]\d{9}$`（地址、资料、下单）；`POST /api/orders` 请求体为 `{ addressId, productId, quantity, contactPhone }`，校验通过后在同一流程更新 `users.phone` 与订单 `orders.receiver_phone` 快照；`PhoneUtils.maskPhone` 将 11 位号码脱敏为 `138****0000`，运营接口（`/api/admin/users`、`/api/admin/orders` 含发货）与 `UserResponse.phone` 返回脱敏值，买家本人 `GET /api/orders/{orderNo}` 保留完整 `receiverPhone`，日志不输出完整手机号与 `code`/`session_key`（dev 将 `com.xiaofandianshang.mall.repository` 日志级别设为 `INFO`，避免 MyBatis SQL 参数日志打印完整手机号）。
  - JWT 使用 HS256 签名（`Authorization: Bearer <token>`），`JwtAuthenticationFilter` 每次请求从数据库加载用户并执行状态门禁。
  - **账号状态机**：`active` → `200`，`locked` → `423 ACCOUNT_LOCKED`，`deleted` → `401 ACCOUNT_DELETED`；运营通过 `POST /api/admin/users/{id}/status` 提交 `{"status":"active"|"locked"}` 锁定/解锁，`deleted` 为不可逆终态。
  - **安全边界**：所有响应、错误与日志禁止包含 `password_hash`/`password`/`salt` 等敏感字段。
  - 公开：`POST /api/auth/login`、`POST /api/auth/wechat-login`、`POST /api/auth/sms-code`、`POST /api/auth/phone-login`、`POST /api/payments/wechat/notify`、`POST /api/refunds/wechat/notify`（支付/退款回调，验签鉴权，无幂等键）、`GET /api/products/**`、`GET /api/categories/**`、`GET /api/files/avatars/**`、`GET /api/files/products/**`、`GET /api/files/reviews/**`、`GET /api/posts/**`；`ADMIN`：`/api/admin/**`；其余 `/api/users/**`、`/api/addresses/**`、`/api/orders/**`、`/api/refunds/**`、`/api/reviews/**`、`/api/funnel-events`、`/api/posts/**` 需要登录（写接口仍需 `Idempotency-Key`）。
- **金额**：`products.price_cents`、`orders.total_amount_cents`、`order_items.unit_price_cents`/`subtotal_cents`、`payment.amount_cents`、`refunds.amount_cents` 均为 `BIGINT` 分；Java 使用 `Long`/`long` 与 `Math.multiplyExact`；Jackson 拒绝小数与字符串到整数金额的强制转换；查询参数使用 `minPriceCents` / `maxPriceCents`。
- **时间**：`Clock` 为 `Clock.system(ZoneId.of("Asia/Shanghai"))`（`TimeConfig`），`JacksonConfig` 将 `LocalDateTime` 序列化为 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`；请求体出现 `createdAt` 等未知时间字段返回 `400 INVALID_REQUEST`。dev JDBC 使用 `connectionTimeZone=+08:00&forceConnectionTimeZoneToSession=true`。
- **幂等**：`IdempotencyFilter` 拦截 `/api/**` 中已认证的 `POST/PUT/PATCH/DELETE`（`POST /api/auth/login`、`POST /api/auth/wechat-login`、`POST /api/auth/sms-code`、`POST /api/auth/phone-login` 与微信支付回调 `POST /api/payments/wechat/notify` 除外）：缺少 `Idempotency-Key` 返回 `400 IDEMPOTENCY_KEY_REQUIRED`，格式不符合 `^[A-Za-z0-9._:-]{8,128}$` 返回 `400 INVALID_IDEMPOTENCY_KEY`；作用域 `(actor_type, actor_id, method, route_key, idempotency_key)`，指纹为 `sha256(method + path + query + sha256(body))`；相同键同指纹重放首次 2xx 状态码与响应体，不同指纹返回 `409 IDEMPOTENCY_KEY_REUSED`，处理中返回 `409 IDEMPOTENCY_IN_PROGRESS`；非 2xx 响应删除占位记录允许重试；记录保留 24 小时。
- **订单状态机**：`PENDING_PAY → PAID → SHIPPED → COMPLETED`，旁路 `CANCELLED`（仅 `PENDING_PAY`，买家取消或超时关单，回补库存）、`REFUNDING`（仅 `PAID`/`SHIPPED`，申请退款占用）、`REFUNDED`（退款成功后终结，仅申请前为 `PAID` 时回补库存）；退款驳回时 `REFUNDING → PAID|SHIPPED`（回滚至申请前状态）；非法迁移返回 `409 INVALID_STATE_TRANSITION`。支付方式仅 `WECHAT`；`PENDING_PAY → PAID` 仅由支付成功回调（dev mock 支付走同一确认逻辑）推进。下单请求 `{ addressId, productId, quantity, contactPhone, remark? }`（`quantity` 1–99，`contactPhone` 必填 11 位大陆手机号，`remark` 去首尾空白后 ≤255），单笔订单仅 1 条 `order_items`；幂等重放不重复更新档案或扣减库存。单号由服务端生成：`ORD`/`REF` + `yyyyMMddHHmmssSSS` + 6 位随机数，插入冲突重试 3 次，数据库唯一约束兜底。
- **订单与支付（M3）**：规格见 `docs/specs/m3-order-payment.md`（v0.2）与 `openspec/changes/add-m3-order-payment/`。
  - 字段语义迁移：`orders.receiver_address`（原 `shipping_address`，API `receiverAddress`），新增 `remark`、`expires_at`（下单即 `now + app.order.expire-minutes`，默认 30 分钟）、`shipping_company`/`shipping_no`（M4 预留）、`abnormal_flag`/`abnormal_reason`、`updated_at`；`order_items.product_title`/`unit_price_cents`/`qty`/`subtotal_cents`（原 `product_name`/`price_cents`/`quantity`），`subtotal_cents = unit_price_cents × qty`；`OrderResponse` 含 `payment` 摘要（`transactionId`/`payChannel`/`status`/`paidAt`，无流水为 `null`）与 `abnormalFlag`（布尔）/`abnormalReason`。
  - 库存防超卖：下单条件扣减 `stock >= quantity` 并在同一事务写 `stock_log`（`ORDER_CREATE:{orderNo}`），条件更新 `decreaseStock` 返回 0 行时抛 `400 INVALID_REQUEST`（`fieldErrors.quantity` 库存不足）并回滚；取消/超时关单回补库存并留痕（`ORDER_CANCEL:{orderNo}`、`ORDER_TIMEOUT:{orderNo}`），退款同意回补（`REFUND_APPROVED:{refundNo}`）。
  - 发起支付 `POST /api/orders/{orderNo}/pay`（`{ paymentMethod: "WECHAT" }`，返回 `{ order, payParams }`）：校验本人订单、`PENDING_PAY` 状态（否则 `409 INVALID_STATE_TRANSITION`）、渠道仅 `WECHAT`；`now >= expires_at` 时惰性关单（条件取消 + 回补库存 + `ORDER_TIMEOUT` 留痕）并返回 `409 ORDER_EXPIRED`。`PayGateway` 接口下：`app.pay.mock=true`（dev 默认，`PAY_MOCK` 可覆盖）使用 `MockPayGateway`，不访问网络，同一请求内走 `PaymentConfirmationService.confirm` 入账并推进 `PAID`（`transactionId` 以 `MOCK-` 开头），返回的 `payParams` 可直接用于联调；`app.pay.mock=false`（prod 默认）使用 `WechatPayGateway` 调用微信支付 APIv3 JSAPI 下单（请求体 `appid`/`mchid`/`description`/`out_trade_no`/`notify_url`/`amount.total`/`payer.openid`，`Authorization: WECHATPAY2-SHA256-RSA2048` 商户私钥签名，`payParams.paySign` 为 `SHA256withRSA(appId\ntimeStamp\nnonceStr\npackageValue\n)`），订单保持 `PENDING_PAY` 待回调推进；配置缺失返回 `503 PAY_NOT_CONFIGURED`，网关异常/失败返回 `502 PAY_GATEWAY_ERROR`。
  - `payment` 流水表（`order_no`、`transaction_id` 双唯一，1 订单 1 条入账流水，`status`: `SUCCESS`/`EXCEPTION`/`REFUNDED`，`raw_callback` 限 64KB 超限存截断摘要）；`PaymentConfirmationService.confirm` 成功入账并条件推进 `PENDING_PAY → PAID`、累计销量，重复回调按 `transaction_id`/`order_no` 幂等；订单已 `CANCELLED` 的迟到支付保留 `CANCELLED` 并置 `abnormal_flag=1`/`abnormal_reason='PAID_AFTER_CANCELLED'` 告警；金额/币种不一致时写入 `EXCEPTION` 流水并置 `abnormal_reason='PAYMENT_MISMATCH'` 告警；运营同意退款时将对应 `payment.status` 置 `REFUNDED`。
  - 支付回调 `POST /api/payments/wechat/notify`（匿名可达、无幂等键要求）：校验 `Wechatpay-Timestamp`/`Wechatpay-Nonce`/`Wechatpay-Signature`/`Wechatpay-Serial`（时间戳 ±5 分钟、序列号与 `app.pay.wxpay.platform-serial` 一致、平台证书 RSA-SHA256 验签）、AES-256-GCM 解密 `resource`、校验 `event_type=TRANSACTION.SUCCESS`/`trade_state=SUCCESS`/`mchid`/`appid`/`out_trade_no`/金额/币种 `CNY`；成功/重复/乱序/非成功事件返回 `200 {"code":"SUCCESS","message":"成功"}`，验签/解密/商户信息错误返回 `401 {"code":"FAIL",...}`，内部异常 `500`。
  - 超时关单：`OrderTimeoutScheduler` 按 `app.order.close-scan-interval-ms`（默认 60000）固定延迟扫描 `status='PENDING_PAY' AND expires_at <= now`（每批 `app.order.close-batch-size`，默认 100），逐单独立事务条件取消 + 回补库存 + `ORDER_TIMEOUT` 留痕，单笔失败隔离，条件更新保证重复/多实例幂等。
- **退款（M4）**：`refunds` 五态 `PENDING/REFUNDING/REFUNDED/REJECTED/FAILED`；删除 `uk_refunds_order`，以生成列 `active_order_id`（仅 `PENDING/REFUNDING/FAILED` 非空）+ `uk_refunds_active_order` 保证同订单仅一个活动退款，`REFUNDED`/`REJECTED` 历史保留可重新申请；记录 `pre_refund_order_status`、`reject_reason`、`operator_id`、`reviewed_at`、`wx_refund_id`、`fail_reason`、`fail_code`、`retry_count`、`refunded_at`、`updated_at`。买家申请 `POST /api/orders/{orderNo}/refunds` 仅本人 `PAID`/`SHIPPED` 订单、`reason` 1–255、`description` ≤1000，订单条件置 `REFUNDING`。运营同意 `POST /api/admin/refunds/{refundNo}/approve` 两阶段：事务 A `PENDING→REFUNDING` + `REFUND_APPROVE` 审计，事务外调用 `RefundGateway`（dev `MockRefundGateway` 同步成功 `MOCK-` 前缀，`app.pay.mock-refund-failure=true` 可模拟失败；生产 `WechatRefundGateway` 调 APIv3 退款申请/查询）；失败保持 `REFUNDING` + 失败原因并告警、返回 `200 RefundResponse`（不抛 5xx）。仅网关 `SUCCESS` 或微信回调成功才置 `REFUNDED`、订单 `REFUNDED`、`payment.status=REFUNDED`，且仅 `pre_refund_order_status=PAID` 回补库存并写 `stock_log`（`REFUND_APPROVED:{refundNo}`）。驳回 `POST /api/admin/refunds/{refundNo}/reject`（`{ rejectReason }` 必填 1–500，仅 `PENDING`）置 `REJECTED`、订单回滚并写 `REFUND_REJECT` 审计。重试 `POST /api/admin/refunds/{refundNo}/retry` 仅 `REFUNDING` 有失败原因或 `FAILED`，先查后以同一 `out_refund_no` 重提。公开回调 `POST /api/refunds/wechat/notify`（验签 + AES-256-GCM 解密，校验商户/应用/订单号/退款金额/订单总额，`REFUND.SUCCESS`/`REFUND.ABNORMAL`/`REFUND.CLOSED`，应答 200/401/500）。买家订单详情与取消/确认/退款/支付等子资源对非本人统一 `403 FORBIDDEN`（不存在 404）。
- **商品与库存（M2）**：规格见 `docs/specs/m2-product-inventory.md` 与 `openspec/changes/add-m2-product-inventory/`。
  - `products` 字段：`title`（必填 1–128）、`subtitle`（≤255）、`description`（≤1000）、`cover_url`（必填，`/api/files/products/{name}` 站内路径或 `https://` 图片 URL）、`detail_images`（JSON 数组，0–9 张详情图）、`price_cents`（整数分，必须 > 0）、`stock`（≥0）、`stock_alert`（0–999，默认 5，0 关闭预警）、`status`（`draft`/`on`/`off`，新增默认 `on`）、`sort_weight`（预留）、`sales`、`created_by`、`created_at`、`updated_at`；`lowStock = stock != null && stockAlert != null && stock < stockAlert`，买家端 `soldOut = stock == 0`。
  - 状态机：`draft → on/off`、`on → off`、`off → on`（软删除等价 `status=off`，可重新上架）；非法迁移返回 `409 INVALID_STATE_TRANSITION`；买家列表/详情仅返回 `status=on` 商品（非 `on` 详情 `404 NOT_FOUND`），默认排序 `created_at DESC, id DESC`。
  - 编辑（`PUT /api/admin/products/{id}`）禁止修改 `stock`（显式传入返回 `400 INVALID_REQUEST` 且 `fieldErrors.stock`）；库存统一通过 `POST /api/admin/products/{id}/stock`（`{ delta, reason }`，`delta` 非 0 整数，调整后不得为负或超过 1000000）以行锁原子调整，并写入 `stock_log`；订单下单扣减、取消回补、超时关单回补、退款同意回补与新建商品初始库存同样写入 `stock_log`（系统动作 `operator_id=NULL`，`reason` 为 `ORDER_CREATE:{orderNo}`、`ORDER_CANCEL:{orderNo}`、`ORDER_TIMEOUT:{orderNo}`、`REFUND_APPROVED:{refundNo}`）。
  - 图片：`POST /api/admin/products/images`（multipart 字段 `file`，≤5MB，jpeg/png/webp，校验 Content-Type 与魔数，UUID 命名落盘 `uploads/products/`），返回 `{ url }`；`GET /api/files/products/{name}` 公开只读（`Cache-Control: public, max-age=86400`，白名单文件名防路径穿越）；`FileStorage` 接口抽象存储，便于后续切换云存储。
  - 快照：`OrderService` 经 `ProductSnapshotProvider` 读取商品并锁定行，校验 `status=on` 与库存后将 `title`/`coverUrl`/`priceCents` 写入订单明细；之后商品改价、改名、下架不影响已生成订单。
- **文章（posts）**：规格见 `docs/specs/posts-module.md` 与 `openspec/changes/add-posts-crud/`。
  - 分层：`PostController` → `PostService` → `PostMapper`（MyBatis 注解）；`entity/PostEntity extends entity/BaseEntity`（`id`/`createdAt`/`updatedAt`），业务字段 `authorId`/`title`/`content`（Markdown）/`coverImage`/`tags`（数据库 JSON 列，实体存 JSON 字符串，服务层经 Jackson 转 `List<String>`）/`status`（`draft|published`）；DTO `PostDto` 与 Entity 分离，响应 `PostResponse` / `PostListResponse` 继承 `dto/BaseResponse`，封套为 `{ "code": "OK", "message": "success", "data": ... }`，不返回 Entity。
  - 读公开：`GET /api/posts` 仅返回 `status=published`（按 `createdAt DESC, id DESC`，`page` 默认 1、`size` 默认 20、超过 50 钳制为 50，非法分页返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指向 `page`/`size`）；`GET /api/posts/{id}` 对草稿与不存在统一 `404 NOT_FOUND`「文章不存在」。
  - 写需登录：`POST /api/posts`（201）、`PUT /api/posts/{id}`（200）、`DELETE /api/posts/{id}`（204 空体），均由 `JwtAuthenticationFilter` 提取并认证 `Authorization: Bearer <token>`，`authorId` 取自 `@AuthenticationPrincipal UserPrincipal.id`，写接口沿用 `Idempotency-Key` 必填规则；非作者更新/删除返回 `403 FORBIDDEN`，更新判定序为字段校验 → 404 → 403。
  - 校验：`title` 去空白 1–200 字符；`content` 非空白且 ≤100000 字符；`coverImage` 可选但非空必须为 `https://` 有效地址（≤500 字符）；`tags` 最多 20 个、每个 trim 后 1–50 字符；`status` 仅 `draft`/`published`，创建缺省 `draft`，更新省略/空白保持原值，`coverImage`/`tags` 省略即清空；校验失败返回 `400 INVALID_REQUEST` + `fieldErrors` 且无副作用。
  - 数据表：`posts`（`author_id` 外键 `users(id) ON DELETE CASCADE`、`title`、`content MEDIUMTEXT`、`cover_image`、`tags JSON`、`status` CHECK、`created_at`/`updated_at`、索引 `(status, created_at)` 与 `(author_id)`）；dev 启动时由 `schema.sql` 的 `CREATE TABLE IF NOT EXISTS` 自动创建。
- **多环境配置**：`application.yml` 中 `spring.profiles.active: ${SPRING_PROFILES_ACTIVE:dev}`。
  - `dev`：连接 `jdbc:mysql://localhost:3306/mall_dev`（默认 `root/123456`，可用 `DB_USERNAME`/`DB_PASSWORD`/`DB_URL` 覆盖），启动时执行 `schema.sql`；`DevDataInitializer` 在 `categories` 为空时写入种子数据（运营账号 `admin/admin123`、8 个分类、20 个 `status=on` 的 M2 单规格商品：`title`/`subtitle`/`description`/`coverUrl`/`detailImages`/`stockAlert=5`/`createdBy=admin`，价格以分存储），`app.wechat.mock=true`，`app.pay.mock=true`（`PAY_MOCK` 可覆盖），`app.sms.mock=true`（`SMS_MOCK` 可覆盖，验证码默认 `123456`）；`app.order.expire-minutes=30`、`close-scan-interval-ms=60000`、`close-batch-size=100`。
  - `prod`：`DB_URL`、`DB_USERNAME`、`DB_PASSWORD`、`JWT_SECRET` 必须由环境变量提供；`WECHAT_APPID`/`WECHAT_SECRET` 用于真实微信登录，`WECHAT_MOCK` 默认 `false`；支付默认 `PAY_MOCK=false`，真实微信支付需提供 `WXPAY_APPID`（若与登录同一小程序可与 `WECHAT_APPID` 相同）、`WXPAY_MCHID`、`WXPAY_API_V3_KEY`（32 字节 APIv3 密钥）、`WXPAY_CERT_SERIAL`（商户证书序列号）、`WXPAY_PRIVATE_KEY_PATH`（商户私钥 PKCS#8 PEM 文件路径）、`WXPAY_PLATFORM_CERT_PATH`（微信支付平台证书 PEM 文件路径）、`WXPAY_PLATFORM_SERIAL`（平台证书序列号）、`WXPAY_NOTIFY_URL`（公网 HTTPS 回调地址 `https://<域名>/api/payments/wechat/notify`）、`WXPAY_REFUND_NOTIFY_URL`（退款回调 `https://<域名>/api/refunds/wechat/notify`），可选 `WXPAY_JSAPI_URL`、`WXPAY_REFUND_URL`（默认 `https://api.mch.weixin.qq.com/v3/refund/domestic/refunds`）、`WXPAY_REFUND_QUERY_URL`（默认 `.../refunds/{refundNo}`）、`WXPAY_BILL_URL`（默认 `https://api.mch.weixin.qq.com/v3/bill/tradebill`）；`PAY_MOCK_REFUND_FAILURE=true`（仅 dev/测试）可让 mock 退款返回失败；缺失任一配置时发起支付返回 `503 PAY_NOT_CONFIGURED`、退款失败保持 `REFUNDING` 且 `fail_code=PAY_NOT_CONFIGURED` 并告警；`SMS_MOCK` 默认 `false`（生产无真实短信通道时 `POST /api/auth/sms-code` 返回 `503 SMS_NOT_CONFIGURED`），`SMS_MOCK_CODE`/`SMS_CODE_TTL_SECONDS`/`SMS_COOLDOWN_SECONDS` 可覆盖验证码 mock 配置；`RECON_CRON` 可覆盖每日对账 cron（默认 `0 0 5 * * *`，Asia/Shanghai）；凭证仅来自环境变量，不落库不入日志；`ORDER_EXPIRE_MINUTES`/`ORDER_CLOSE_SCAN_INTERVAL_MS`/`ORDER_CLOSE_BATCH_SIZE` 可覆盖超时关单配置；`CORS_ALLOWED_ORIGINS` 可选（默认 `https://your-domain.example.com`）；`APP_UPLOAD_DIR` 可选（默认运行目录下 `uploads`，从 `backend/` 启动即 `backend/uploads`，头像与商品图分别落盘于 `avatars/`、`products/`，已 gitignore）；`spring.sql.init.mode: never`。
  - **生产 DDL 变更（M1，需手工执行）**：`ALTER TABLE users ADD COLUMN avatar_url VARCHAR(512) NULL, ADD COLUMN phone VARCHAR(20) NULL;`
  - **生产 DDL 变更（M2，需手工执行，`products` 迁移与 `stock_log` 新建）**：参考 `docs/specs/m2-product-inventory.md` 第 4.1 节迁移映射：`products` 将 `name` 重命名为 `title` 新增 `subtitle`、`description`、`cover_url`（回填旧 `image_url` 后删除 `image_url`）、`detail_images JSON NULL`、`price_cents`（由旧 `price_cents` 或分转换回填并加 `CHECK (price_cents > 0)`）、保留 `stock`/`sales`、新增 `stock_alert INT NOT NULL DEFAULT 5`、`status` 由数值迁移为 `draft/on/off` 并加 `CHECK`、`sort_weight INT NOT NULL DEFAULT 0`、`created_by BIGINT NULL`、`updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)`，索引 `(status, created_at)` 与 `category_id`；新建 `stock_log (id, product_id, before_stock, after_stock, delta, operator_id NULL, reason, created_at)` 及 `CHECK (before_stock >= 0)`、`CHECK (after_stock >= 0)`、`CHECK (after_stock - before_stock = delta)` 与索引 `(product_id, created_at)`。
  - **生产 DDL 变更与回填（M3，需手工执行）**：`orders` 列重命名并新增字段：`ALTER TABLE orders RENAME COLUMN shipping_address TO receiver_address, ADD COLUMN remark VARCHAR(255) NULL, ADD COLUMN expires_at DATETIME(3) NULL, ADD COLUMN shipping_company VARCHAR(64) NULL, ADD COLUMN shipping_no VARCHAR(64) NULL, ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), ADD COLUMN abnormal_flag TINYINT NOT NULL DEFAULT 0, ADD COLUMN abnormal_reason VARCHAR(255) NULL, ADD CONSTRAINT chk_orders_abnormal_flag CHECK (abnormal_flag IN (0, 1));`；历史订单回填 `UPDATE orders SET expires_at = created_at + INTERVAL 30 MINUTE WHERE expires_at IS NULL;` 后将 `expires_at` 置为 `NOT NULL` 并建索引 `CREATE INDEX idx_orders_status_expires ON orders (status, expires_at);`（历史已不再 `PENDING_PAY` 的订单可把 `expires_at` 回填为 `created_at`，避免超时扫描误伤）；`order_items`：`ALTER TABLE order_items CHANGE COLUMN product_name product_title VARCHAR(128) NOT NULL, CHANGE COLUMN price_cents unit_price_cents BIGINT NOT NULL, CHANGE COLUMN quantity qty INT NOT NULL, ADD COLUMN image_url VARCHAR(512) NULL, ADD COLUMN subtotal_cents BIGINT NOT NULL DEFAULT 0, ADD CONSTRAINT chk_order_items_qty CHECK (qty > 0), ADD CONSTRAINT chk_order_items_subtotal CHECK (subtotal_cents >= 0);`，回填 `UPDATE order_items SET subtotal_cents = unit_price_cents * qty;` 并建索引 `CREATE INDEX idx_order_items_product ON order_items (product_id);`；新建 `payment` 表：`id BIGINT PRIMARY KEY AUTO_INCREMENT`、`order_id BIGINT NOT NULL`、`order_no VARCHAR(64) NOT NULL`、`transaction_id VARCHAR(64) NOT NULL`、`amount_cents BIGINT NOT NULL`（`CHECK (amount_cents > 0)`）、`pay_channel VARCHAR(16) NOT NULL`（`CHECK (pay_channel IN ('WECHAT'))`）、`status VARCHAR(16) NOT NULL`（`CHECK (status IN ('SUCCESS','EXCEPTION','REFUNDED'))`）、`paid_at DATETIME(3) NULL`、`raw_callback JSON NULL`、`created_at`/`updated_at`，唯一 `uk_payment_order_no (order_no)` 与 `uk_payment_transaction_id (transaction_id)`，索引 `idx_payment_order (order_id)`、`idx_payment_paid (paid_at)`，外键 `payment.order_id → orders.id ON DELETE CASCADE`；完整定义以 `backend/src/main/resources/schema.sql` 为准。
  - **生产 DDL 变更与回填（M4，需手工执行）**：`refunds` 状态迁移 `ALTER TABLE refunds MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','REFUNDING','REFUNDED','REJECTED','FAILED'));` 并 `UPDATE refunds SET status='REFUNDED', refunded_at=COALESCE(reviewed_at, created_at) WHERE status='APPROVED';`；删除 `uk_refunds_order`（`ALTER TABLE refunds DROP INDEX uk_refunds_order;`）；新增字段 `reject_reason VARCHAR(500) NULL`、`operator_id BIGINT NULL`、`reviewed_at DATETIME(3) NULL`、`wx_refund_id VARCHAR(64) NULL`、`fail_reason VARCHAR(255) NULL`、`fail_code VARCHAR(64) NULL`、`retry_count INT NOT NULL DEFAULT 0`、`pre_refund_order_status VARCHAR(16) NULL`、`refunded_at DATETIME(3) NULL`、`updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)`；回填 `UPDATE refunds r JOIN orders o ON o.id = r.order_id SET r.pre_refund_order_status = CASE WHEN o.shipped_at IS NULL THEN 'PAID' ELSE 'SHIPPED' END WHERE r.pre_refund_order_status IS NULL;`；新增生成列与活动唯一约束 `ALTER TABLE refunds ADD COLUMN active_order_id BIGINT GENERATED ALWAYS AS (CASE WHEN status IN ('PENDING','REFUNDING','FAILED') THEN order_id ELSE NULL END) STORED, ADD UNIQUE KEY uk_refunds_active_order (active_order_id);`；`orders` 增补看板查询索引 `idx_orders_status_created (status, created_at, id)`；`refunds.order_id` 外键使用 `ON DELETE RESTRICT`（`order_id` 参与生成列计算，MySQL 不允许对该基列使用 `ON DELETE CASCADE`）。完整定义以 `backend/src/main/resources/schema.sql` 为准。
  - **生产 DDL 变更（M5，需手工执行）**：新建 `funnel_event`（`event_id VARCHAR(128) UNIQUE`、`user_id`、`event_type`、`order_no`、`product_id`、`payload JSON`、`created_at` 及查询索引）、`recon_diff`（唯一 `uk_recon_diff (biz_date, transaction_id, diff_type)`、`diff_type` 约束 `LOCAL_ONLY/WX_ONLY/AMOUNT_MISMATCH`、`status` 约束 `OPEN/RESOLVED`、本地/微信金额、时间字段）、`audit_log`（`operator_id`、`action`、`target_type`、`target_id`、`before_value JSON`、`after_value JSON`、`created_at` 及索引，应用仅追加）。最小权限建议：对账与审计只读资金/业务表，应用账号对 `audit_log` 仅需 `INSERT/SELECT`（不授予 UPDATE/DELETE），对 `recon_diff` 仅需 `SELECT/INSERT/UPDATE`。完整定义以 `backend/src/main/resources/schema.sql` 为准。
  - **M5 告警日志约定**：统一单行结构化日志 `ALERT type=<TYPE> key=value`（不落新表、不接外部平台），类型 `PAYMENT_ABNORMAL`、`REFUND_FAILED`、`RECON_FAILED`、`RECON_DIFF`、`STOCK_ZERO`（库存由 >0 变 0 触发，新建初始 0 不触发）；字段去换行并截断，缺失输出 `-`，不输出密钥/证书/完整手机号/完整地址/token/原始敏感报文。
  - **生产 DDL 变更（posts，需手工执行）**：新建 `posts` 表（`id`、`author_id` 外键 `users(id) ON DELETE CASCADE`、`title VARCHAR(200)`、`content MEDIUMTEXT`、`cover_image VARCHAR(500) NULL`、`tags JSON`、`status VARCHAR(16) DEFAULT 'draft'` 且 `CHECK (status IN ('draft','published'))`、`created_at`/`updated_at DATETIME(3)`、索引 `idx_posts_status_created (status, created_at)` 与 `idx_posts_author (author_id)`）；完整定义以 `backend/src/main/resources/schema.sql` 为准。
  - **multipart 限制**：`spring.servlet.multipart.max-file-size=5MB`、`max-request-size=6MB`（头像上传仍由业务层限制 2MB）。

#### 开发种子账号

| 账号 | 密码 | 角色 | 说明 |
|---|---|---|---|
| `admin` | `admin123` | `ADMIN` | 运营后台管理员（用户、分类、商品、订单发货、退款同意） |

买家账号不预置，通过小程序 `wx.login` → `POST /api/auth/wechat-login` 或买家 Web 端手机号验证码 `POST /api/auth/phone-login` 自动创建；dev 环境微信登录可用任意 `code` 通过 mock 登录（同一 `code` 映射同一买家），手机验证码固定为 `123456`（`SMS_MOCK_CODE` 可覆盖），登录接口响应中回传 `mockCode` 便于本地联调。

> M1 在 `users` 表新增 `avatar_url`、`phone` 列；M2 将 `products` 迁移为 M2 字段并新增 `stock_log` 表；M3 将 `orders`/`order_items` 迁移为 M3 字段（`receiver_address`/`remark`/`expires_at`/`product_title`/`unit_price_cents`/`qty`/`subtotal_cents` 等）并新增 `payment` 表；dev 库重置后由 `schema.sql` 自动重建。旧版本 `mall_dev` 库表结构不兼容时，请先重置数据库（`DROP DATABASE mall_dev; CREATE DATABASE mall_dev DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;`）再启动后端重新建表并写入种子数据。

#### API 摘要

| 方法 | 路径 | 认证 | 说明 |
|---|---|---|---|
| `POST` | `/api/auth/login` | 否 | 运营账号密码登录，返回 `{ token, user }`（仅 `ADMIN`） |
| `POST` | `/api/auth/wechat-login` | 否 | 买家微信登录 `{ code, nickname?, avatarUrl? }`，返回 `{ token, user }` |
| `POST` | `/api/auth/sms-code` | 否 | 买家网页登录发送验证码 `{ phone }`，返回 `{ expiresInSeconds, mockCode? }`（mock 模式附带固定验证码，60 秒冷却） |
| `POST` | `/api/auth/phone-login` | 否 | 买家手机号验证码登录 `{ phone, code }`，按手机号复用或自动创建 `BUYER`，返回 `{ token, user }` |
| `GET` / `PUT` / `DELETE` | `/api/users/me` | 是 | 当前用户信息（含 `avatarUrl`、脱敏 `phone`）/ 更新资料 `{ nickname?, avatarUrl?, phone? }` / 注销账号（204） |
| `POST` | `/api/users/me/avatar` | 是 | 上传头像（multipart 字段 `file`，≤2MB，jpeg/png/webp），返回 `UserResponse` |
| `GET` | `/api/files/avatars/{name}` | 否 | 读取头像文件（公开只读，防路径穿越） |
| `GET` | `/api/files/products/{name}` | 否 | 读取商品图片文件（公开只读，`Cache-Control: public, max-age=86400`，防路径穿越） |
| `GET` | `/api/files/reviews/{name}` | 否 | 读取评价图片文件（公开只读，`Cache-Control: public, max-age=86400`，防路径穿越） |
| `GET` | `/api/categories` | 否 | 分类列表 |
| `GET` | `/api/products?keyword=&categoryId=&minPriceCents=&maxPriceCents=&sort=&page=1&size=12` | 否 | 上架（`status=on`）商品搜索/筛选/排序分页，返回 `ProductResponse`（`title`/`subtitle`/`coverUrl`/`priceCents`/`stock`/`soldOut`/`sales` 等） |
| `GET` | `/api/products/{id}` | 否 | 在售商品详情（`{ product, ratingAvg, reviewCount }`，`product` 含 `description`/`detailImages`/`soldOut`；非 `on` 返回 404） |
| `GET` / `POST` / `PUT` / `DELETE` | `/api/posts`、`/api/posts/{id}` | GET 否 / 写是（`Idempotency-Key` 必填） | 文章列表（仅 `published`，`page`/`size`，返回 `{code,message,data:{items,total,page,size}}`）/ 详情（草稿或不存在 404）/ 创建（201，`authorId` 取登录主体，`status` 缺省 `draft`）/ 全量更新 / 删除（204，仅作者本人；非作者 403） |
| `GET` / `POST` / `PUT` / `DELETE` | `/api/addresses`、`/api/addresses/{id}` | 是 | 收货地址列表与增改删 |
| `POST` | `/api/orders` | 是 | 下单 `{ addressId, productId, quantity, contactPhone, remark? }`（201，单商品，同步绑定 `users.phone` 与订单快照，写入 `receiverAddress`/`remark`/`expiresAt` 与明细 `productTitle`/`unitPriceCents`/`qty`/`subtotalCents`） |
| `GET` | `/api/orders?status=`、`/api/orders/{orderNo}` | 是 | 本人订单列表（可按状态过滤）/ 详情（含 `payment` 摘要与 `abnormalFlag`/`abnormalReason`） |
| `POST` | `/api/orders/{orderNo}/pay`、`/cancel`、`/confirm` | 是 | 发起微信支付 `{ paymentMethod: "WECHAT" }` 返回 `{ order, payParams }`（`payParams`: `appId`/`timeStamp`/`nonceStr`/`packageValue`/`signType`/`paySign`；mock 模式同步 `PAID`，真实模式订单保持 `PENDING_PAY`，过期 `409 ORDER_EXPIRED`）/ 取消（仅待支付，回补库存）/ 确认收货（仅已发货） |
| `POST` | `/api/payments/wechat/notify` | 否（回调验签，无幂等键） | 微信支付 APIv3 支付结果回调：验签、AES-256-GCM 解密、商户/应用/金额/币种校验、幂等入账并推进订单；成功 `200 {code:"SUCCESS",message:"成功"}`，验签/解密失败 `401 {code:"FAIL",...}` |
| `GET` | `/api/products/{productId}/reviews`、`/api/reviews/mine` | 否 / 是 | 商品评价列表（含 `userId`、`images`）/ 我的评价 |
| `POST` | `/api/orders/{orderNo}/reviews` | 是 | 评价订单商品 `{ rating, content?, images? }`（仅本人已完成订单；评分 1–5、文字 0–500、图片 0–6 张站内地址；每订单一条，重复 `409 REVIEW_EXISTS`） |
| `POST` | `/api/reviews/images` | 是 | 上传评价图片（multipart `file`，≤5MB，jpeg/png/webp 魔数校验），201 `{ url }` |
| `DELETE` | `/api/reviews/{id}` | 是 | 删除评价（仅作者本人，204；他人/运营 `403 FORBIDDEN`，不存在 `404 NOT_FOUND`；运营后台无评价修改/删除能力） |
| `POST` / `GET` | `/api/orders/{orderNo}/refunds`、`/api/refunds/mine?orderNo=` | 是 | 申请退款 `{ reason, description }`（201，仅本人 `PAID`/`SHIPPED`，活动退款唯一，订单置 `REFUNDING`）/ 我的退款记录（含五态、驳回理由、失败原因、退款进度，可按订单号筛选） |
| `POST` | `/api/refunds/wechat/notify` | 否（回调验签，无幂等键） | 微信退款结果通知：验签 + AES-256-GCM 解密，校验商户/应用/订单/金额，`REFUND.SUCCESS` 幂等结算，`ABNORMAL/CLOSED` 记录失败，应答 `200 {code:"SUCCESS"}` / `401`/`500 {code:"FAIL"}` |
| `POST` | `/api/funnel-events` | 是 | 客户端漏斗事件 `{ eventId, eventType, productId, payload? }`（仅 `PRODUCT_EXPOSURE`/`PRODUCT_VIEW`，`eventId` 1–64 全局唯一，首次 201、重复 200） |
| `GET` | `/api/admin/stats` | ADMIN | 概览：累计 `userCount`/`productCount`/`orderCount`/`pendingRefundCount`/`totalSalesCents`，`today`/`last7Days` 窗口指标（下单数、支付单数、支付 GMV、支付转化率、退款单数、退款率），以及 `abnormalOrderCount`/`openReconDiffCount`/`failedRefundCount`/`zeroStockProductCount` |
| `GET` / `POST` | `/api/admin/users`、`/api/admin/users/{id}/status` | ADMIN | 用户列表（`phone` 为脱敏值）/ 锁定或解锁（`status` 取 `active`/`locked`） |
| `GET` / `POST` / `PUT` / `DELETE` | `/api/admin/categories`、`/api/admin/categories/{id}` | ADMIN | 分类增改删查 |
| `GET` / `POST` / `PUT` / `DELETE` | `/api/admin/products`、`/api/admin/products/{id}`、`/api/admin/products/{id}/status` | ADMIN | 商品列表（支持 `keyword`、`status`，返回含 `lowStock` 的 `AdminProductResponse`）/ 新增（201，请求体含 M2 字段与初始库存）/ 编辑（禁止传 `stock`）/ 状态变更 `{ status }`（`draft`/`on`/`off`，非法迁移 409）/ 软删除（`DELETE`，等价 `status=off`，204） |
| `POST` / `GET` | `/api/admin/products/images`、`/api/admin/products/{id}/stock`、`/api/admin/products/{id}/stock-logs` | ADMIN | 上传商品图片（multipart `file`，201 `{ url }`）/ 库存调整 `{ delta, reason }`（写 `stock_log`）/ 库存留痕列表 |
| `GET` | `/api/admin/orders?status=&abnormal=&page=&size=`、`/api/admin/orders/{orderNo}` | ADMIN | 订单看板分页封套 `{code,message,data:{items,total,page,size}}`（`status` 缺省 `PAID`、`ALL` 全部、非法 400；默认 1/20、`size` 上限 50；`created_at DESC, id DESC`；`abnormal=true/false`；`receiverPhone` 脱敏）/ 订单详情（不存在 404） |
| `POST` | `/api/admin/orders/{orderNo}/ship` | ADMIN | 发货 `{ shippingCompany, shippingNo }`（去空白 1–64；仅 `PAID`；相同物流重复提交幂等 200 不覆盖 `shippedAt`/不重复审计；不同物流或非 `PAID` 409；写 `ORDER_SHIP` 审计与 `ORDER_SHIPPED` 事件） |
| `GET` | `/api/admin/payments?orderNo=&transactionId=&status=` | ADMIN | 支付流水查询（可按订单号/交易号/状态 `SUCCESS`/`EXCEPTION`/`REFUNDED` 筛选，不返回 `rawCallback`） |
| `GET` / `POST` | `/api/admin/refunds?status=&orderNo=`、`/api/admin/refunds/{refundNo}/approve`、`/reject`、`/retry` | ADMIN | 退款单列表（五态与订单号筛选）/ 同意退款（两阶段：`PENDING→REFUNDING` + 审计，调网关后回写；失败保持 `REFUNDING` 并返回失败原因）/ 驳回 `{ rejectReason }`（必填 1–500，仅 `PENDING`，订单回滚 + 审计）/ 重试（仅 `REFUNDING` 有失败原因或 `FAILED`，先查后同 `out_refund_no` 重提） |
| `GET` | `/api/admin/funnel-events?userId=&orderNo=&eventType=&page=&size=` | ADMIN | 漏斗事件分页查询（分页封套，`created_at ASC, id ASC`，`size` 上限 50） |
| `POST` / `GET` | `/api/admin/recon/run`、`/api/admin/recon/diffs?bizDate=&status=&diffType=&page=&size=`、`/api/admin/recon/diffs/{id}/resolve` | ADMIN | 手动触发对账（可选 `{ bizDate }` 默认昨日、不晚于昨日；账单失败 `502 RECON_BILL_FETCH_FAILED` 且不写差异；只读资金表仅写 `recon_diff`）/ 对账差异分页查询 / 标记已核对（`OPEN→RESOLVED` 幂等） |
| `GET` | `/api/admin/audit-logs?action=&targetType=&targetId=&operatorId=&from=&to=&page=&size=` | ADMIN | 审计日志只读分页查询（`created_at DESC, id DESC`，含操作人用户名与前后 JSON 值；非法枚举/时间/分页 400 `fieldErrors`；无修改/删除接口） |

旧接口 `/api/auth/register`、`/api/auth/verify-email`、`/api/cart/**`、`/api/shops/**`、`/api/merchant/**`、`/api/after-sales/**` 已移除，访问返回 `404 ROUTE_NOT_FOUND`。

#### OpenAPI 接口文档

- dev 环境默认开启（`springdoc-openapi` 2.2.0）：接口文档 `GET http://localhost:8080/v3/api-docs`（OpenAPI 3 JSON），Swagger UI `http://localhost:8080/swagger-ui.html`（或 `/swagger-ui/index.html`）。
- 环境开关：`springdoc.api-docs.enabled` 与 `springdoc.swagger-ui.enabled` 由环境变量 `OPENAPI_ENABLED` 控制；基础配置缺省 `false`（prod 默认关闭，关闭时访问文档端点返回 `404 ROUTE_NOT_FOUND`），`dev` profile 默认覆盖为 `true`（`OPENAPI_ENABLED=false` 可关闭，其他环境 `OPENAPI_ENABLED=true` 可开启）。
- 文档说明：`OpenApiConfig` 定义标题/版本/描述（整数分金额、UTC+8 时间、统一错误契约 `{ "error": { "code", "message", "fieldErrors"? } }`、`bearerAuth` 与幂等约定）、`bearerAuth`（HTTP Bearer JWT）安全方案与 `ApiError` 错误模型；`OperationCustomizer` 自动为 `/api/admin/**` 及需登录买家接口标注 `bearerAuth`，为全部写接口（除 `POST /api/auth/login`、`POST /api/auth/wechat-login`、`POST /api/auth/sms-code`、`POST /api/auth/phone-login`、`POST /api/payments/wechat/notify` 与 `POST /api/refunds/wechat/notify` 外）自动添加必填 `Idempotency-Key` 请求头参数，登录与回调端点不标注 `bearerAuth` 也不要求幂等键；`/api/funnel-events` 标注 `bearerAuth` 与幂等键。
- 文档端点（`GET /v3/api-docs/**`、`/swagger-ui/**`、`/swagger-ui.html`）允许匿名访问且不要求 `Idempotency-Key`，不影响 `/api/**` 既有鉴权与幂等规则；Swagger UI 可在右上角 Authorize 填入 Bearer token 调试需登录接口。
- 不生成前端/小程序 TypeScript 类型或客户端 SDK，也不引入 OpenAPI 契约测试；接口契约仍以既有 `docs/specs/*.md` 与 `openspec/` 为主，OpenAPI 文档随控制器/DTO 注解与 Bean 定义自动同步。

错误响应统一为 `{ "error": { "code", "message", "fieldErrors"? } }`，由 `GlobalExceptionHandler`、`SecurityConfig` 与 `JwtAuthenticationFilter` 输出；响应头带 `Cache-Control: no-store`。错误码包括 `INVALID_REQUEST`、`INVALID_CREDENTIALS`、`UNAUTHENTICATED`、`ACCOUNT_LOCKED`、`ACCOUNT_DELETED`、`WECHAT_LOGIN_FAILED`、`FORBIDDEN`、`USER_NOT_FOUND`、`INVALID_STATE_TRANSITION`、`ORDER_EXPIRED`、`PAY_NOT_CONFIGURED`、`PAY_GATEWAY_ERROR`、`IDEMPOTENCY_KEY_REQUIRED`、`INVALID_IDEMPOTENCY_KEY`、`IDEMPOTENCY_KEY_REUSED`、`IDEMPOTENCY_IN_PROGRESS`、`ROUTE_NOT_FOUND`、`METHOD_NOT_ALLOWED`、`UNSUPPORTED_MEDIA_TYPE`、`PAYLOAD_TOO_LARGE`、`INTERNAL_ERROR`。

#### 启动后端

前置：JDK 21+、Maven 3.9+、MySQL 8（dev 模式会自动创建 `mall_dev` 库，账号默认 `root/123456`，可通过 `DB_USERNAME`/`DB_PASSWORD`/`DB_URL` 覆盖）。

```bash
cd backend
mvn spring-boot:run                 # 默认 dev profile，http://localhost:8080
mvn test                            # 运行后端单元/契约测试（不依赖数据库）
```

生产环境示例：

```bash
cd backend
mvn -DskipTests package
SPRING_PROFILES_ACTIVE=prod DB_URL=jdbc:mysql://db-host:3306/mall DB_USERNAME=mall DB_PASSWORD=*** JWT_SECRET=<至少32字节> WECHAT_APPID=*** WECHAT_SECRET=*** java -jar target/mall-backend-0.0.1-SNAPSHOT.jar
```

Windows PowerShell 下用 `$env:SPRING_PROFILES_ACTIVE="prod"` 等方式设置环境变量。

### Web 管理后台（Vue 3 + TypeScript + Vite）

依赖：`vue`、`vue-router`、`pinia`、`element-plus`、`axios`、`md-editor-v3`；开发依赖：`vite`、`@vitejs/plugin-vue`、`typescript`、`vue-tsc`、`@types/node`。

- **形态**：运营登录页 `/login`、后台管理页 `/admin`、买家端登录页 `/buyer/login` 与买家端页面 `/buyer/*`、公开文章页 `/posts` 与 `/posts/:id`、发布页 `/posts/create`（需已登录运营）；根路径与旧买家/商家路由（`/cart`、`/orders`、`/seller` 等）统一重定向到 `/admin`（未登录时守卫再重定向到 `/login`）。
- **文章（posts）**：规格见 `docs/specs/posts-module.md` 与 `openspec/changes/add-posts-frontend/`。
  - 路由与访问控制：`/posts`（公开列表，分页 `page`/`size=20`，空态/错误重试/写文章入口）、`/posts/:id`（公开详情，`MdPreview` 渲染 Markdown，`404` 展示「文章不存在」并可返回列表，页面标题取文章标题）、`/posts/create`（`meta.requiresAuth`，未登录由既有守卫重定向 `/login?redirect=/posts/create`）。
  - 发布表单：标题（去空白 1–200）、Markdown 正文（`MarkdownEditor.vue` 包装 `md-editor-v3` 的 `MdEditor`，带工具栏、中文界面、`github` 预览主题）、封面图 URL（选填，必须 `https://` 开头且 ≤500）、标签（`el-input-tag`，最多 20 个、每个 ≤50 字符）；提交 `POST /api/posts`（`status: "published"`，`coverImage` 为空传 `null`），成功提示并跳转 `/posts/{id}`，客户端错误与后端 `fieldErrors` 回显到字段。
  - API 封装：`api/http.ts` 新增 `parseResponse<T>`（`ApiResponse<T>` 的 `{code, message, data}` 封套，`code !== "OK"` 抛错），`api/posts.ts` 提供 `fetchPosts`/`fetchPost`/`createPost`，复用 axios 实例自动附加 Bearer 与写请求 `Idempotency-Key`。
  - 样式与安全：复用 `--tb-*` 变量与 Element Plus 组件；正文由 `MdPreview` 安全渲染（原生 HTML 默认关闭，不使用 `v-html`）；封面仅渲染 `https://` 地址；顶栏提供「文章」「后台」导航，未登录访问公开文章页展示精简头部与「运营登录」入口。
- **页面**：登录页（运营账号密码）；后台管理（标签页：数据概览、用户管理、分类管理、商品管理、订单管理、支付流水、退款单、漏斗事件、对账差异、审计日志），支持商品新增/编辑（元 ↔ 整数分转换，禁止浮点；M2 字段与状态 `草稿/上架/下架`、主图与详情图上传/删除/排序、低库存与售罄高亮、库存调整弹窗与留痕查看、软删除、错误 `fieldErrors` 回显；编辑不提交 `stock`）、上下架、订单看板（默认待发货 `PAID`、支持 `ALL`/状态/异常筛选、分页器、订单详情弹窗、发货弹窗填写物流公司/单号并展示物流字段）、订单展开查看明细快照/收货地址/备注/过期时间/支付摘要/异常原因、支付流水筛选（订单号/交易号/状态）与列表、退款单五态筛选/订单号筛选、同意/驳回/重试与失败原因/驳回理由展示、漏斗事件只读查询、对账差异查询/执行对账/标记已核对、审计日志只读查询、数据概览窗口指标与告警计数、用户锁定/解锁。
- **金额与时间**：`utils/format.ts` 的 `formatPrice(cents)` 以整数分拆分元与分输出 `¥79.00`，`yuanToCents` / `centsToYuanInput` 仅做字符串/整数运算；状态文案与新状态机一致（`PENDING_PAY` 待支付、`PAID` 已支付待发货、`SHIPPED` 已发货、`COMPLETED` 已完成、`CANCELLED` 已取消、`REFUNDING` 退款中、`REFUNDED` 已退款）；支付流水状态文案：`SUCCESS` 已入账、`EXCEPTION` 异常、`REFUNDED` 已退款。
- **幂等**：`api/http.ts` 为写请求自动生成并附加 `Idempotency-Key`（两个登录入口除外），同一请求配置重试时复用已有键。
- **登录与错误提示**：登录页提交前校验账号/密码非空（失败不发请求），仅向 `POST /api/auth/login` 发送 `{ username, password }`（去首尾空白）；错误映射为内联提示（`data-testid="login-error"`）：`INVALID_CREDENTIALS`「用户名或密码错误」、`FORBIDDEN`「仅运营账号可登录管理后台」、`ACCOUNT_LOCKED`「账号已被锁定，请联系平台管理员」、`ACCOUNT_DELETED`「账号已注销」；`fieldErrors` 回显到对应字段，修改输入即清除错误；成功后持久化 `mall_token` / `mall_user` 并跳转安全 `redirect`（仅站内路径，非法值回退 `/admin`）。已登录 `ADMIN` 访问 `/login` 重定向 `/admin`；`/register`、`/verify-email` 等旧路由重定向 `/login`。
- **会话校验与过期重定向**：路由守卫对需要登录的页面异步调用 `GET /api/users/me` 校验会话（同一页面生命周期仅首次），失败则清理 `mall_token` 与 `mall_user` 并跳转 `/login?redirect=<原路径>&reason=expired`，登录页展示 `data-testid="login-expired-notice"`「登录已过期，请重新登录」；非 `ADMIN` 会话清理并提示「仅运营账号可访问管理后台」。非登录接口返回 401 同样清理会话并带 `redirect` 与 `reason=expired` 跳转。
- **退出登录**：顶栏展示当前运营昵称/账号（`data-testid="header-user"`）与「退出登录」按钮（`data-testid="logout-btn"`），退出后清理会话、提示「已退出登录」并跳转 `/login`。
- **路由守卫**：`/admin` 需要已登录的 `ADMIN` 账号；已登录访问 `/login` 跳转 `/admin`。
- **买家 Web 端（`/buyer/*`，规格见 `openspec/changes/add-buyer-web-storefront/`、`openspec/changes/redesign-buyer-home-taobao/` 与 `openspec/changes/add-product-reviews/`）**：
  - 路由：`/buyer/login`（手机号 + 6 位验证码登录，60 秒倒计时，mock 模式提示条展示 `mockCode`）、`/buyer`（淘宝风格首页：顶部品牌搜索区含分类下拉/关键词/搜索按钮与热搜词、左侧分类侧栏点击筛选并高亮、中部 3 张本地 SVG 促销 Banner 每 4 秒自动轮播（悬停暂停、圆点手动切换）、右侧买家家信息卡、下方排序 Tab 与 4 列商品大图网格、分页、售罄/热销标记；封面加载失败自动回退到按分类映射的本地 SVG 兜底图，位于 `frontend/public/images/buyer/`）、`/buyer/products/:id`（详情：封面/价格/库存/评分汇总星级/详情图、评论区列表：昵称、星级、时间、文字、图片缩略图点击大图预览、本人评价删除（二次确认）、空态，售罄禁用购买）、`/buyer/checkout?productId=`（选择或新增收货地址、数量、履约联系电话、备注，客户端与服务端 `fieldErrors` 回显）、`/buyer/pay/:orderNo`（收银台：微信支付 mock、取消订单）、`/buyer/orders`（按状态筛选）、`/buyer/orders/:orderNo`（明细、收货与支付信息、物流公司/单号/发货时间、确认收货/取消/申请退款、该订单退款记录；已完成且未评价时「评价商品」弹窗：星级 1–5 必填、文字 0–500、图片最多 6 张上传与删除缩略图、错误回显；已评价显示「已评价」）、`/buyer/refunds`（五态标签、驳回理由、失败原因/失败码、微信退款单号与各时间）、`/buyer/reviews`（我的评价：列表、图片预览、删除本人评价）、`/buyer/profile`（修改昵称/手机号、地址增删改与设为默认）。
  - 访问控制：商品首页与详情公开；确认订单、收银台、订单、退款、我的评价、个人中心需要 `BUYER` 登录，未登录重定向 `/buyer/login?redirect=<原路径>`；已登录 `ADMIN` 访问任意 `/buyer/**` 重定向 `/admin`；买家端 401 清理会话并跳 `/buyer/login`；`/login`、`/admin`、`/posts*` 行为不变。评价删除仅作者本人可见并可调用，非本人不显示删除按钮且后端返回 `403 FORBIDDEN`。
  - 数据与埋点：复用买家 API（`products`/`categories`/`addresses`/`orders`/`refunds`/`users/me`/`funnel-events`），API 封装在 `api/buyer.ts`；写请求由 `http` 自动携带 `Idempotency-Key`；已登录买家在首页对当前页曝光商品按 `productId` 去重上报 `PRODUCT_EXPOSURE`、详情页上报 `PRODUCT_VIEW`，失败静默。
  - 样式：复用 Element Plus 与 `--tb-*` 变量，买家端头部/卡片/首页淘宝风格布局/信息行/响应式样式见 `styles/main.css`（≤768px 移动端首页侧栏横向滚动、商品 2 列、无横向溢出，排序切换为下拉）。

#### 启动前端

前置：Node.js ≥ 22.20.0、npm。

```bash
cd frontend
npm install
npm run dev          # http://localhost:5173（/api 代理到 http://localhost:8080）
npm run build        # vue-tsc --noEmit && vite build
npm run preview      # 预览构建产物
```

### 微信小程序（买家端，原生 WXML/WXSS/JS）

`miniprogram/` 为原生微信小程序工程（不引入跨端框架），在微信开发者工具中导入该目录即可预览，`project.config.json` 已关闭域名校验（`urlCheck: false`），本地默认请求 `http://localhost:8080`（真机调试时改为局域网地址，修改 `utils/request.js` 的 `BASE_URL` 或 `app.js` 的 `globalData.baseUrl`）。

- **请求与幂等**：`utils/request.js` 自动附加 `Authorization: Bearer <token>`，所有写接口自动携带 `Idempotency-Key`（两个登录入口除外）；收到 401（非登录接口）时清除会话并**单飞静默重新登录**（`wx.login` → `POST /api/auth/wechat-login`），成功后复用原 `Idempotency-Key` 重试原请求一次；静默登录失败或重试仍 401 时不再自动重试，跳转「我的」页并提示（`ACCOUNT_LOCKED`/`ACCOUNT_DELETED`/`WECHAT_LOGIN_FAILED`）。统一解析 `{ error: { code, message, fieldErrors } }`。
- **金额与时间**：`utils/format.js` 以整数分拆分元与分（`formatPrice`），时间按服务端 `+08:00` 时间戳直接展示（不做本地时区换算）。
- **页面**：首页/搜索（`title`/`subtitle`/`coverUrl`，售罄显示「已售罄」）、商品详情（图文 `description` 与 `detailImages`，售罄禁用购买按钮）、确认订单（「履约联系电话」输入并随下单提交 `contactPhone`；「订单备注（选填）」输入并随下单提交 `remark`，≤255；展示 30 分钟支付有效期提示；售罄提示并禁用提交）、收银台（展示支付截止 `expiresAt`；dev mock 模式 `POST /api/orders/{orderNo}/pay` 同步返回 `PAID` 直接进入订单详情；真实模式取 `payParams` 调用 `wx.requestPayment`，取消/失败留在收银台并提示，支付成功后轮询 `GET /api/orders/{orderNo}` 确认结果）、订单列表（明细展示 `productTitle`/`qty`，异常订单展示「异常」标记）、订单详情（`productTitle`/`unitPriceCents`/`qty`/`subtotalCents`、`receiverAddress`、`remark`、`expiresAt`、`payment` 摘要、`abnormalFlag`/`abnormalReason`、物流公司/单号与发货时间、该订单退款记录含五态/驳回理由/失败原因；支付/取消/确认收货/申请退款/评价）、退款记录（五态、驳回理由、失败原因与微信退款单号、审核/退款时间）、收货地址（11 位大陆手机号校验）、我的（`wx.login` → `POST /api/auth/wechat-login` 登录/退出；展示头像/昵称/脱敏手机号，支持编辑资料 `chooseAvatar` 上传头像与昵称保存，可跳过不阻断）；相对图片路径（`/api/files/...`）统一经 `utils/request.js` 的 `resolveImageUrl` 拼接 `BASE_URL`。

- **行为埋点（M5）**：`utils/funnel.js` 在已登录时上报 `POST /api/funnel-events`（首页商品曝光 `PRODUCT_EXPOSURE`、商品详情浏览 `PRODUCT_VIEW`，每次生成唯一 `eventId`，同页面内曝光按商品去重，请求失败静默不阻塞页面，未登录不上报）。

### 电商平台快速开始

1. 启动本地 MySQL（确认 `root` 密码或设置 `DB_USERNAME` / `DB_PASSWORD`）。
2. `cd backend && mvn spring-boot:run`，首次启动自动建表并写入种子数据（`admin/admin123`、8 分类、20 商品）。
3. 另开终端 `cd frontend && npm install && npm run dev`，浏览器访问 `http://localhost:5173`，使用 `admin / admin123` 登录运营后台；买家端入口为 `http://localhost:5173/buyer/login`，输入任意 11 位大陆手机号并点击「获取验证码」，页面会显示 dev mock 验证码 `123456`，输入后登录。
4. 微信开发者工具导入 `miniprogram/` 预览小程序买家端，使用任意 `code` 通过 dev mock 微信登录。

### E2E 测试（Playwright）

- 测试文件：`tests/e2e/XiaoFanDianShang.spec.ts`，覆盖平台规格的 GC-01～GC-18 场景（运营后台 UI + API，测试开头以 `WHEN/THEN` 注释标注对应验收场景）；`tests/e2e/BuyerWeb.spec.ts`，覆盖买家 Web 端（公开浏览与登录跳转、手机号 mock 验证码登录/退出、下单支付、运营发货后物流展示、申请退款与驳回/同意后的退款记录、个人中心改昵称与地址增删、完成订单提交带图评价→商品详情评分/评论/图片预览→运营删除 403→我的评价删除与评分回落）；配置文件：`playwright.config.ts`（`testMatch` 同时包含两份 spec）。
- 约束：测试地址默认 `http://localhost:5173`（可用 `E2E_BASE_URL` 覆盖）；`desktop` 项目 1280×720、`mobile` 项目 375×667；单测试超时 30 秒；`beforeEach` 统一导航；失败时保留 Playwright 失败截图、trace 与 HTML 报告（`playwright-report/`）。
- 前置：MySQL 已启动并写入 dev 种子数据；后端（8080）与前端（5173）均在运行。测试通过 `/api` 以随机买家 `code` 创建独立买家、地址、订单与退款单，不依赖历史数据（运营账号 `admin/admin123` 为种子账号）。商品请求体按 M2 字段（`title`/`subtitle`/`description`/`coverUrl`/`detailImages`/`priceCents`/`stock`/`stockAlert`/`categoryId`/`status`/`sortWeight`）构造，GC-17 通过隐藏文件输入上传主图。订单/明细按 M3 字段断言（`receiverAddress`/`remark`/`expiresAt`/`productTitle`/`unitPriceCents`/`qty`/`subtotalCents`，`/pay` 返回 `{ order, payParams }` 且 dev mock 模式下同步 `PAID` 并写入 `MOCK-` 前缀交易号）。小程序端以 API 自动化测试覆盖，不在 Playwright 中驱动微信开发者工具。

```bash
npm run test:e2e           # 桌面端 + 移动端全量执行
npm run test:e2e:desktop   # 仅桌面端 1280×720
npm run test:e2e:mobile    # 仅移动端 375×667
```

## AI Coding 工程流程

仓库同时保留了 AI Coding 的三层工程流程，与电商平台代码互不影响：

| 层 | 回答的问题 | 落点 |
|---|---|---|
| **Harness（约束层）** | AI 如何在可靠的环境里工作与验证？ | `AGENTS.md`、`harness/`、`scripts/`、`.github/workflows/` |
| **OpenSpec（规格层）** | 到底要建什么，怎样才算完成？ | `openspec/`、`.agents/skills/openspec-*` |
| **Superpowers（方法层）** | 从想法到交付应该怎样一步步做？ | `skills/`、`.agents/skills/`、`.codebuddy/skills/` |

- 流程与技能目录：`harness/`（环境契约、命令面、反馈映射、护栏）、`skills/`（方法层正文，唯一事实源）、`docs/workflow.md`、`docs/project-structure.md`。
- OpenSpec：`npm run openspec -- list` 查看 change；`npm run openspec:validate` 严格校验；平台改造规格见 `openspec/changes/refactor-platform-conventions/`。
- `npm run check` 是根工具链（Todo 模块）的唯一「绿」标准：结构/技能一致性 + OpenSpec 校验 + 根应用的 lint / typecheck / vitest / build。

## Todo API（既有模块）

单用户私有 Todo 待办清单 REST/JSON API，源码在 `src/todo/`，测试在 `tests/`，规格见 `docs/specs/todo-module.md`（v1.1）与 `openspec/changes/add-todo-module/`：

- 接口：`POST /api/todos`（201）、`GET /api/todos`（支持 `status`/`keyword`/`page`/`pageSize`）、`GET`/`PATCH`/`DELETE /api/todos/{todoId}`；
- 本地认证：默认 `local-loopback`，仅接受来自 loopback 的请求并映射为 `local-owner`；生产宿主需自行提供真实身份认证、CSRF 防护、HTTPS 与限流；
- 存储：`node:sqlite`，运行时数据库 `resources/data/todo.sqlite` 已被 `.gitignore` 忽略。

```bash
npm install
npm run check        # 根工具链唯一验证入口（不包含 backend/frontend）
npm run build        # 编译 Todo API 到 dist/
npm start            # 启动 Todo API，默认 http://127.0.0.1:3000
```

| 根命令 | 作用 |
|---|---|
| `npm run check` | 目录与技能一致性 + OpenSpec 严格校验 + lint + typecheck + 全部测试 + build |
| `npm run lint` / `npm run typecheck` | ESLint / TypeScript 严格检查（仅根工具链，已忽略 `backend/**`、`frontend/**`） |
| `npm run test` | 运行 `tests/**/*.test.ts` 全部 Vitest 测试 |
| `npm run skills:sync` | 修改 `skills/` 后同步项目技能副本 |
| `npm run openspec -- list` | 查看进行中的 change |
| `npm run openspec:validate` | 只跑 OpenSpec 严格校验 |

## 来源与许可

- OpenSpec 工作流与配置结构来自 [Fission-AI/OpenSpec](https://github.com/Fission-AI/OpenSpec)（MIT），以 `@fission-ai/openspec@2.5.0` 官方 CLI 初始化。
- 项目技能改写自 [obra/superpowers](https://github.com/obra/superpowers)（MIT, Copyright © 2025 Jesse Vincent），许可全文见 `skills/UPSTREAM-LICENSE.md`。
- Harness 层为本项目自定义的工程约束，不是上述两个项目的官方组成部分。
