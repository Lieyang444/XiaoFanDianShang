# 平台全局约定改造规格（XiaoFanDianShang）

- 版本：v0.1（待评审草案）
- 日期：2026-12-31
- 适用仓库：`XiaoFanDianShang`
- 输入约束：用户提供的「全局约定（适用于所有模块）」（本文第 1 节为准）

## 1. 全局约定（不可协商）

| 编号 | 类别 | 约定 |
|---|---|---|
| G-A | 终端范围 | 微信小程序（买家）+ Web 管理后台（运营）；不做原生 App、不做独立 H5 |
| G-B | 角色定义 | 买家（微信用户）、运营（后台管理员，MVP 阶段单人单角色，不做权限分级） |
| G-C | 业务约束 | 单规格商品；无购物车；无促销与优惠券；无运费模板；无多商户；单笔订单仅含 1 个商品 |
| G-D | 金额规范 | 所有金额字段以「分」为单位存储为整数，禁止浮点运算；展示层格式化为元 |
| G-E | 时间规范 | 服务端统一记录 UTC+8 ISO 8601 时间戳；禁止信任客户端时间 |
| G-F | 幂等规范 | 所有写接口必须支持幂等；`order_no`、`refund_no` 全局唯一 |
| G-G | 订单状态机 | `PENDING_PAY`（待支付）→ `PAID`（已支付待发货）→ `SHIPPED`（已发货）→ `COMPLETED`（已完成）；旁路状态 `CANCELLED`（已取消）、`REFUNDING`（退款中）、`REFUNDED`（已退款）；状态仅允许单向推进；退款状态可由 `PAID` 或 `SHIPPED` 进入 |
| G-H | 验收术语 | `WHEN` 触发条件、`THEN` 主响应、`AND` 必须同时满足的附加约束；每条验收标准映射为一条测试用例 |

## 2. 现状差距（基于当前代码）

| 约定 | 现状 | 结论 |
|---|---|---|
| G-A 终端 | `frontend/` 是 Vue 3 淘宝式 Web 买家 + 卖家 + 后台一体端；仓库无微信小程序目录；`tests/e2e/XiaoFanDianShang.spec.ts` 的 50 个场景面向 Web 买家端 | 需新建 `miniprogram/`，`frontend/` 裁为运营后台 |
| G-B 角色 | `users.role` 有 `USER`/`MERCHANT`/`ADMIN`；存在 `/api/merchant/**`、店铺开店与卖家中心；买家以用户名+密码/邮箱验证码登录 | 删除 `MERCHANT`、店铺与卖家中心；买家改为微信登录；运营保留后台账号密码登录 |
| G-C 业务 | 有 `cart_items` 与购物车/结算流程；有多商户 `shops` 与 `products.shop_id`；下单按多个购物车条目生成多行 `order_items`；无促销/优惠券/运费模板/多规格 | 删除购物车与店铺体系；下单改为「直接购买单个商品」；保留分类、商品、地址、评价；单规格现状保留 |
| G-D 金额 | `products.price DECIMAL(10,2)`、`orders.total_amount DECIMAL(12,2)`、`order_items.price DECIMAL(10,2)`，Java `BigDecimal`，前端 `Number(...).toFixed(2)` | 全部改为整数分 `*_cents BIGINT` + Java `long` + 前端整数格式化 |
| G-E 时间 | 全部 `LocalDateTime`，依赖 JVM/DB 本地时区，序列化为无时区 ISO 字符串（如 `2026-12-31T13:45:00`） | 统一 UTC+8 带偏移 ISO 8601（`+08:00`），服务端时钟写入，请求拒绝客户端时间 |
| G-F 幂等 | 写接口无幂等键机制；仅 `orders.order_no` 唯一；`after_sales` 无 `refund_no` | 所有写接口接入 `Idempotency-Key`；新增 `refunds.refund_no` 唯一约束 |
| G-G 状态机 | 订单初始状态为 `PENDING`（非 `PENDING_PAY`）；`after_sales` 允许 `COMPLETED` 订单申请；售后拒绝会把订单恢复为申请前状态（双向回退）；无统一迁移矩阵 | 重写状态常量与迁移校验，严格按 G-G 单向推进 |

## 3. 目标形态

```text
XiaoFanDianShang/
├── backend/          # Spring Boot 单体 API（买家小程序与运营后台共用）
├── frontend/         # Vue 3 Web 管理后台（仅运营登录与运营页面）
├── miniprogram/      # 微信小程序（买家，原生 WXML/WXSS/JS）
├── tests/e2e/        # Playwright 验收（面向 Web 管理后台 + API）
├── docs/specs/       # 规格文档
└── openspec/         # 流程与 change
```

关键设计决策如下（带「推荐」的为待批准默认方案）。

### D1 终端与目录（推荐）

- 新建 `miniprogram/`：微信原生小程序工程（`project.config.json`、`app.json`、`app.js`、`app.wxss`、`pages/`、`utils/`），不引入 uni-app/Taro 等跨端框架（YAGNI，避免出现独立 H5）。
- `frontend/` 仅保留运营 Web 后台：登录页 + 后台管理页（数据概览、用户管理、分类管理、商品管理、订单管理、退款单管理）。
- 删除 `frontend/` 中全部买家/商家页面、路由与 API 模块：`HomeView`、`SearchView`、`ProductDetailView`、`ShopView`、`CartView`、`CheckoutView`、`CashierView`、`OrderListView`、`OrderDetailView`、`ProfileView`、`SellerCenterView`、`RegisterView`、`VerifyEmailView`、`AppHeader` 买家导航、`MobileTabBar`、`store/cart.ts`、`api/cart.ts`、`api/shops.ts`、`api/merchant.ts`、`api/addresses.ts`、`api/orders.ts`（买家侧）、`api/afterSales.ts`、`api/products.ts`、`api/categories.ts`、`api/reviews.ts`（后台改用 `api/admin.ts`）。

### D2 身份与认证（推荐）

- 运营：保留 `POST /api/auth/login`（`username` + `password`），仅 `ADMIN` 角色允许登录后台并访问 `/api/admin/**`；不提供管理员注册入口，MVP 通过种子账号/初始化脚本提供单个运营账号 `admin/admin123`（dev）。
- 买家：新增 `POST /api/auth/wechat-login`，入参 `{ "code": "..." }`；返回 `{ token, user }`。
  - `app.wechat.mock=true`（dev 默认）：不请求微信服务器，将 `code` 稳定映射为 `openid`（便于本地/自动化测试）。
  - `app.wechat.mock=false`（prod 默认）：使用 `WECHAT_APPID`/`WECHAT_SECRET` 调用微信 `jscode2session` 换取 `openid`，失败返回 `502 WECHAT_LOGIN_FAILED`。
  - `users` 新增 `openid VARCHAR(64) NULL UNIQUE`；首次登录自动创建买家账号（`role=BUYER`，`status=active`，可带可选 `nickname`）；后续登录复用同一账号。
- 删除买家账号密码注册/邮箱验证链路：移除 `POST /api/auth/register`、`POST /api/auth/verify-email`、`verification_codes` 表、邮件通道配置与 `DevFileVerificationCodeDelivery`/`SmtpVerificationCodeDelivery` 及相关依赖；`docs/specs/auth-module.md` 与 `openspec/changes/add-auth-module/` 同步更新为「运营账密登录 + 买家微信登录」。
- `users.status` 保留 `active`/`locked`/`deleted` 三态（移除不再可达的 `email_unverified`）；状态门禁沿用现有响应码（`locked`→423、`deleted`→401）。
- `users.role` 仅 `BUYER` / `ADMIN`（原 `USER`→`BUYER`，删除 `MERCHANT`）。

### D3 单规格商品与运营后台（推荐）

- 商品保持单规格；`products` 删除 `shop_id`，`price` 改为 `price_cents BIGINT NOT NULL`（`CHECK (price_cents >= 0)`）；保留 `stock`、`sales`、`status`、`category_id`。
- 运营后台新增商品管理能力：`POST /api/admin/products`（`201`）、`PUT /api/admin/products/{id}`（`200`），请求体 `{ name, description, priceCents, stock, imageUrl, categoryId, status }`；既有 `POST /api/admin/products/{id}/status` 保留（改由幂等键约束）。
- 商品查询 `minPrice`/`maxPrice` 改为 `minPriceCents`/`maxPriceCents`；商品响应字段 `priceCents`。
- 删除 `shops` 表、`ShopMapper`/`ShopService`/`ShopController`、`MerchantController`/`MerchantService`、`/api/shops/**`、`/api/merchant/**`；`products` 响应移除 `shopId`/`shopName`；`AdminStatsResponse` 移除 `shopCount`，`totalSales` 改为 `totalSalesCents`。

### D4 金额规范（推荐）

- 数据库：所有金额列为 `BIGINT NOT NULL`，列名以 `_cents` 结尾：`products.price_cents`、`orders.total_amount_cents`、`order_items.price_cents`、`refunds.amount_cents`。
- Java：金额一律 `long`/`Long`，禁止 `BigDecimal`/`double`/`float`；金额计算只允许整数乘法/加减，使用 `Math.multiplyExact`、`Math.addExact` 防溢出，溢出返回 `400 INVALID_REQUEST`。
- API：金额字段统一带 `Cents` 后缀（`priceCents`、`totalAmountCents`、`amountCents`、`totalSalesCents`、`minPriceCents`、`maxPriceCents`），JSON 必须为整数值；非整数（含 `79.00`、字符串、负数）按字段校验返回 `400 INVALID_REQUEST` 与 `fieldErrors`。
- 前端：`formatPrice(cents)` 用整数拆分元/分格式化 `¥79.00`；商品表单输入元时以字符串解析转为整数分，禁止浮点乘除。
- 订单金额恒等式：`total_amount_cents = price_cents × quantity`（无运费、无优惠）。

### D5 时间规范（推荐）

- 服务端统一注入 `Clock`（`ZoneId.of("Asia/Shanghai")`），所有记录时间（`created_at`/`paid_at`/`shipped_at`/`completed_at`/`cancelled_at`/`refunded_at`/`processed_at`）由服务端写入，禁止读取请求体中的时间字段；请求出现未知/只读时间字段统一 `400 INVALID_REQUEST`。
- 数据库保留 `DATETIME(3)` 存储 UTC+8 时刻；JDBC 连接固定会话时区 `Asia/Shanghai`。
- 所有响应时间字段序列化为 UTC+8 ISO 8601 带偏移：`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`（如 `2026-12-31T13:45:00.123+08:00`）；JWT `iat`/`exp` 仍为 Unix 秒，不受影响。
- 管理后台与小程序展示层可格式化为 `yyyy-MM-dd HH:mm:ss`，但不再截取无时区字符串。

### D6 幂等规范（推荐）

- 所有写接口（`POST`/`PUT`/`PATCH`/`DELETE`，除 `POST /api/auth/login` 与 `POST /api/auth/wechat-login` 这两个无业务写入的认证入口；`wechat-login` 本身按 `openid` 唯一天然幂等，重复请求返回同一账号）必须携带 `Idempotency-Key` 请求头。
  - 缺失或格式非法（长度 8–128，仅 `[A-Za-z0-9._:-]`）→ `400 IDEMPOTENCY_KEY_REQUIRED` / `INVALID_IDEMPOTENCY_KEY`。
  - 作用域：`actor`（认证身份：管理员 id 或买家 id）+ `HTTP 方法` + 路由模式 + `Idempotency-Key` 唯一。
  - 保存请求指纹（方法 + 路径 + 规范化请求体 SHA-256）、响应状态与响应体；保留 24 小时。
  - 同键 + 同指纹且首次已成功（2xx）：直接重放首次状态码与响应体（含响应头），不重复执行副作用。
  - 同键 + 不同指纹：`409 IDEMPOTENCY_KEY_REUSED`。
  - 同键并发处理中：`409 IDEMPOTENCY_IN_PROGRESS`。
  - 首次失败（4xx/5xx）：不缓存结果，允许同键重试；服务端异常回滚不留下幂等成功记录。
- 新增表 `idempotency_records`：`id`、`actor_type`（BUYER/ADMIN）、`actor_id`、`method`、`route_key`、`idempotency_key`、`request_hash`、`response_status`、`response_body MEDIUMTEXT`、`created_at`、`expires_at`，唯一键 `(actor_type, actor_id, method, route_key, idempotency_key)`。
- `order_no`、`refund_no` 由服务端生成并加数据库唯一约束；生成后插入冲突时自动重试（最多 3 次），最终仍冲突返回 `500 INTERNAL_ERROR`；不接受客户端传入订单号/退款单号（未知字段 `400`）。
- 前端管理端与小程序：`http` 封装在写请求自动生成 UUID 作为 `Idempotency-Key`，同一次用户动作的重试复用同一键；提交按钮 loading 防重复点击。

### D7 订单状态机（推荐）

状态常量（数据库 `orders.status` + CHECK 约束）：

| 状态 | 含义 | 允许迁移到 | 触发角色 / 动作 |
|---|---|---|---|
| `PENDING_PAY` | 待支付 | `PAID`、`CANCELLED` | 买家支付 / 买家取消 |
| `PAID` | 已支付待发货 | `SHIPPED`、`REFUNDING` | 运营发货 / 买家申请退款 |
| `SHIPPED` | 已发货 | `COMPLETED`、`REFUNDING` | 买家确认收货 / 买家申请退款 |
| `COMPLETED` | 已完成（终态） | 无 | — |
| `CANCELLED` | 已取消（终态） | 无 | — |
| `REFUNDING` | 退款中 | `REFUNDED` | 运营同意退款 |
| `REFUNDED` | 已退款（终态） | 无 | — |

- 迁移只允许按上表单向推进；对不允许的迁移返回 `409 INVALID_STATE_TRANSITION`（例：对 `PAID` 再次支付、对 `PENDING_PAY` 发货、对 `COMPLETED` 申请退款、对 `CANCELLED` 支付/发货/退款）。
- 状态更新必须采用带原状态条件的原子 SQL（`UPDATE ... WHERE order_no = ? AND status = ?`），影响行数为 0 时按冲突处理；允许并发请求只有一个成功。
- 支付：模拟支付保留（`paymentMethod` 仅允许 `WECHAT`，MVP 不接真实微信支付；`app.payment.mock=true`）；取消仅 `PENDING_PAY` 可执行并回补库存；支付成功后累加销量。
- 退款申请仅允许 `PAID`/`SHIPPED` 进入 `REFUNDING`；同一订单同一时刻最多存在 1 个处理中的退款单。

### D8 退款模型（推荐）

- 以新表 `refunds` 取代 `after_sales`：`id`、`refund_no`（唯一）、`order_id`（唯一索引 `uk_refunds_order`，MVP 每单仅一次退款）、`order_no`、`user_id`、`amount_cents`（= `orders.total_amount_cents`，仅全额退款）、`reason`、`description`、`status`（`PENDING`/`APPROVED`/`REJECTED` 仅作退款单自身状态，订单状态以 G-G 为准）、`reply`、`created_at`、`processed_at`。
- 买家：`POST /api/orders/{orderNo}/refunds`（`201`）创建退款单并使订单进入 `REFUNDING`；`GET /api/refunds/mine` 查询本人退款单；支持按 `orderNo` 查退款单（`GET /api/orders/{orderNo}` 内查询）。
- 运营：`GET /api/admin/refunds?status=`、`POST /api/admin/refunds/{refundNo}/approve`；同意后订单 `REFUNDING → REFUNDED`，退款单 `PENDING → APPROVED`，回补库存并记录 `processed_at`。
- **驳回语义（未决，采用推荐方案）**：由于 G-G 要求状态仅单向推进且未定义 `REFUNDING` 的回退或 `REFUND_REJECTED`，MVP 不提供「驳回退款」接口（`/reject` 下线）。若必须支持驳回，需先修订全局状态机并由用户批准；草案默认仅保留同意路径。

### D9 订单模型与 API（推荐）

- 单笔订单仅含 1 个商品：`POST /api/orders` 请求体改为 `{ addressId, productId, quantity }`（`quantity` 为 1–99 的整数；不提供多商品数组与 `cartItemIds`，出现未知字段 `400`）。下单校验商品上架与库存，原子扣减库存，生成 `order_no`，创建唯一 1 行 `order_items`；删除购物车写入逻辑与 `cart_items` 表。
- 外部接口以单号定位订单：`GET /api/orders/{orderNo}`、`POST /api/orders/{orderNo}/pay`、`/cancel`、`/confirm`、`/refunds`；管理端 `GET /api/admin/orders`、`POST /api/admin/orders/{orderNo}/ship`。响应同时保留 `orderNo`；内部自增 `id` 仍返回但不再用于路由。
- 订单响应字段：`orderNo`、`status`、`totalAmountCents`、`receiverName`、`receiverPhone`、`shippingAddress`、`paymentMethod`、`createdAt`、`paidAt`、`shippedAt`、`completedAt`、`cancelledAt`、`refundedAt`、`items`（1 条：`productId`、`productName`、`imageUrl`、`priceCents`、`quantity`、`reviewed`）。
- 订单状态筛选参数使用新状态值（`PENDING_PAY` 等）；旧值返回 `400`。
- 删除接口：`/api/cart/**`、`/api/shops/**`、`/api/merchant/**`、`/api/orders/{id}/after-sales`、`/api/after-sales/mine`、`/api/admin/after-sales/**`、`/api/admin/shops/**`（访问返回 `404 ROUTE_NOT_FOUND`）。
- 保留：`/api/categories`、`/api/products/**`、`/api/reviews/**`、`/api/addresses/**`、`/api/users/me`、`/api/admin/users/**`、`/api/admin/categories/**`。

### D10 管理后台前端改造（推荐）

- 登录页仅支持运营账密登录；登录成功进入 `/admin`，非 `ADMIN` 登录返回 `403 FORBIDDEN`。
- 后台页面：数据概览（用户数、商品数、订单数、待处理退款数、总销售额 `totalSalesCents`）、用户管理（锁定/解锁，仅展示/操作买家与管理员）、分类管理、商品管理（列表、新增、编辑、上下架、金额用分）、订单管理（状态筛选使用新状态、发货）、退款单管理（列表、同意退款）。
- 状态文案按新状态机：`PENDING_PAY` 待支付、`PAID` 已支付待发货、`SHIPPED` 已发货、`COMPLETED` 已完成、`CANCELLED` 已取消、`REFUNDING` 退款中、`REFUNDED` 已退款。
- 删除路由与页面：`/`（买家首页）、`/search`、`/products/:id`、`/shops/:id`、`/register`、`/verify-email`、`/cart`、`/checkout`、`/pay/:id`、`/orders/**`、`/profile`、`/seller`；根路径重定向 `/admin` 或 `/login`。

### D11 微信小程序（买家）改造（推荐）

- 页面：`首页`（分类 + 商品列表/搜索）、`商品详情`（单规格、数量、立即购买）、`确认订单`（选择/新增收货地址、金额展示元、提交带幂等键）、`收银台`（模拟微信支付）、`订单列表`（全部/待支付/待发货/待收货/已完成/退款中）、`订单详情`（取消、确认收货、申请退款）、`我的`（微信登录、收货地址管理、退款记录）。
- `utils/request.js` 统一：`baseURL` 可配置、`Authorization: Bearer`、写请求自动带 `Idempotency-Key`、统一错误结构解析与 `401` 跳登录。
- 登录流程：`wx.login` 获取 `code` → `POST /api/auth/wechat-login` → 保存 token/user；开发时在 `project.config.json` 配置 dev 请求域名/不校验合法域名。
- 展示：金额以分计算并格式化为元；时间按 `+08:00` 解析展示。
- 小程序端不做自动化 UI 测试环境依赖，验收以 API 契约测试 + 管理后台 Playwright + 小程序手动验收清单为准（见第 6 节）。

### D12 种子数据与开发库（推荐）

- 重置 `mall_dev`（旧表结构不兼容，不提供旧库数据迁移脚本；如后续需要保留旧数据另行提出）。
- 种子数据：8 分类、20 个单规格商品（价格以分存储）、1 个运营账号 `admin/admin123`、1 个演示买家账号 `demo/demo123`（无 openid，或由 dev `wechat-login` 自动创建买家）。移除商家账号与店铺种子数据。

## 4. API 摘要（改造后）

| 方法 | 路径 | 认证 | 幂等键 | 说明 |
|---|---|---|---|---|
| POST | `/api/auth/login` | 否 | 否 | 运营账密登录（仅 ADMIN） |
| POST | `/api/auth/wechat-login` | 否 | 否（按 openid 天然幂等） | 买家微信登录 `{ code, nickname? }` |
| GET/PUT/DELETE | `/api/users/me` | 买家/运营 | PUT/DELETE 需要 | 当前用户 / 改昵称 / 注销（deleted） |
| GET | `/api/categories`、`/api/products`、`/api/products/{id}`、`/api/products/{id}/reviews` | 否 | — | 分类、商品（`minPriceCents`/`maxPriceCents`）、评价 |
| GET/POST/PUT/DELETE | `/api/addresses`、`/api/addresses/{id}` | 买家 | 写需要 | 收货地址 |
| POST | `/api/orders` | 买家 | 必须 | 下单 `{ addressId, productId, quantity }`（单商品） |
| GET | `/api/orders`、`/api/orders/{orderNo}` | 买家 | — | 本人订单列表（状态筛选）/详情 |
| POST | `/api/orders/{orderNo}/pay`、`/cancel`、`/confirm` | 买家 | 必须 | 支付/取消/确认收货 |
| POST/GET | `/api/orders/{orderNo}/refunds`、`/api/refunds/mine` | 买家 | POST 必须 | 申请退款/我的退款单 |
| GET/POST | `/api/reviews/mine`、`/api/orders/{orderNo}/reviews` | 买家 | 写必须 | 评价（已完成订单） |
| GET | `/api/admin/stats` | 运营 | — | 概览（无 shopCount，`totalSalesCents`） |
| GET/POST | `/api/admin/users`、`/api/admin/users/{id}/status` | 运营 | POST 必须 | 用户列表/锁定解锁 |
| GET/POST/PUT/DELETE | `/api/admin/categories`、`/api/admin/categories/{id}` | 运营 | 写必须 | 分类管理 |
| GET/POST/PUT | `/api/admin/products`、`/api/admin/products/{id}`、`/api/admin/products/{id}/status` | 运营 | 写必须 | 商品管理（金额 `priceCents`） |
| GET/POST | `/api/admin/orders`、`/api/admin/orders/{orderNo}/ship` | 运营 | POST 必须 | 订单查询/发货 |
| GET/POST | `/api/admin/refunds`、`/api/admin/refunds/{refundNo}/approve` | 运营 | POST 必须 | 退款单查询/同意退款 |

统一错误结构保持 `{ "error": { "code", "message", "fieldErrors"? } }`；新增错误码：`IDEMPOTENCY_KEY_REQUIRED`、`INVALID_IDEMPOTENCY_KEY`、`IDEMPOTENCY_KEY_REUSED`、`IDEMPOTENCY_IN_PROGRESS`、`INVALID_STATE_TRANSITION`、`WECHAT_LOGIN_FAILED`。

## 5. 验收场景（每条映射一条测试用例）

> 编号 `GC-xx` 对应自动化测试名或手动验收项；`WHEN/THEN/AND` 术语遵循 G-H。

### GC-01 金额以整数分存储与传输
- **WHEN** 运营通过 `POST /api/admin/products` 传入 `priceCents: 7900` 创建商品，随后查询商品与下单
- **THEN** 数据库 `products.price_cents=7900`，响应 `priceCents=7900`（JSON 整数，非字符串/非小数）
- **AND** 订单 `totalAmountCents = 7900 × quantity`（整数），`order_items.price_cents=7900`；金额列均为 `BIGINT`

### GC-02 非法金额输入被拒绝
- **WHEN** 运营提交 `priceCents` 为 `79.00`、`"7900"`、`-1` 或超大溢出值创建/修改商品
- **THEN** 返回 `400 INVALID_REQUEST`，`fieldErrors` 指出 `priceCents`
- **AND** 数据库不产生/不修改商品

### GC-03 展示层格式化为元
- **WHEN** 管理后台商品/订单列表与小程序商品详情展示金额 `7900` 分
- **THEN** 展示为 `¥79.00`
- **AND** 展示格式化不使用浮点乘除（以整数分拆分元与分）

### GC-04 服务端记录 UTC+8 ISO 8601 时间
- **WHEN** 买家下单并支付，查询订单、退款单、商品与用户响应
- **THEN** 所有时间字段形如 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`，数据库记录值与响应时刻一致（UTC+8）
- **AND** 时间由服务端时钟写入，请求体中出现 `createdAt`/`paidAt` 等字段时返回 `400 INVALID_REQUEST`

### GC-05 写接口幂等键必填与重放
- **WHEN** 买家创建订单携带 `Idempotency-Key: K1` 提交成功后，以相同 `K1` 与相同请求体重试
- **THEN** 第二次请求返回与首次相同的状态码与 `orderNo`，不产生第二笔订单，库存只扣减一次
- **AND** 缺少 `Idempotency-Key` 返回 `400 IDEMPOTENCY_KEY_REQUIRED`，非法键格式返回 `400 INVALID_IDEMPOTENCY_KEY`

### GC-06 幂等键冲突与隔离
- **WHEN** 使用同一 `Idempotency-Key` 但不同请求体再次调用写接口，或另一用户使用相同键
- **THEN** 同一用户同键不同请求体返回 `409 IDEMPOTENCY_KEY_REUSED`
- **AND** 不同用户的相同键相互隔离，互不影响；所有写接口均受此规则约束

### GC-07 幂等键并发处理
- **WHEN** 同一用户对同一写接口同时发出两个相同 `Idempotency-Key` 的请求
- **THEN** 仅一个请求执行副作用，另一个返回首次成功的重放结果或 `409 IDEMPOTENCY_IN_PROGRESS`
- **AND** 数据库副作用只发生一次

### GC-08 订单/退款单号全局唯一
- **WHEN** 并发创建多笔订单与退款单
- **THEN** 所有 `order_no`、`refund_no` 全局唯一且非空，数据库唯一约束生效
- **AND** 请求体中传入 `orderNo`/`refundNo` 被作为未知字段拒绝（`400`）

### GC-09 单笔订单仅含一个商品且无购物车
- **WHEN** 买家调用 `POST /api/orders`，请求体包含 `productId`、`quantity` 与多个商品字段/`cartItemIds`
- **THEN** 合法请求创建订单且 `items` 仅 1 条，`totalAmountCents = priceCents × quantity`
- **AND** 含多个商品或 `cartItemIds` 的请求返回 `400`；`/api/cart/**`、`/api/shops/**`、`/api/merchant/**` 返回 `404 ROUTE_NOT_FOUND`

### GC-10 订单状态单向推进
- **WHEN** 买家支付 `PENDING_PAY` 订单、运营发货 `PAID` 订单、买家确认收货 `SHIPPED` 订单
- **THEN** 状态依次变为 `PAID`、`SHIPPED`、`COMPLETED`，并记录对应 `paid_at`/`shipped_at`/`completed_at`
- **AND** 对 `PAID` 再支付、对 `PENDING_PAY` 发货、对 `COMPLETED` 取消等非法迁移返回 `409 INVALID_STATE_TRANSITION`

### GC-11 取消订单仅限待支付
- **WHEN** 买家对 `PENDING_PAY` 订单调用取消，另对 `PAID`/`SHIPPED`/`COMPLETED` 订单调用取消
- **THEN** `PENDING_PAY` 订单变为 `CANCELLED` 并回补库存
- **AND** 其余状态返回 `409 INVALID_STATE_TRANSITION`，库存不变

### GC-12 退款仅由 PAID 或 SHIPPED 进入
- **WHEN** 买家分别对 `PENDING_PAY`、`PAID`、`SHIPPED`、`COMPLETED`、`CANCELLED`、`REFUNDING`、`REFUNDED` 订单申请退款
- **THEN** 仅 `PAID` 与 `SHIPPED` 成功进入 `REFUNDING` 并生成唯一 `refund_no`
- **AND** 其余状态返回 `409 INVALID_STATE_TRANSITION`；同一订单已有处理中退款单时重复申请被拒绝

### GC-13 同意退款进入终态
- **WHEN** 运营对 `REFUNDING` 订单的退款单调用同意退款
- **THEN** 退款单变为 `APPROVED` 并记录 `processed_at`，订单变为 `REFUNDED` 并回补库存
- **AND** 对已处理退款单再次同意返回 `409 INVALID_STATE_TRANSITION`；`REFUNDED` 无任何后续状态迁移

### GC-14 角色与权限
- **WHEN** 买家（微信登录）访问 `/api/admin/**`，未登录访问受保护接口，运营访问 `/api/admin/**`
- **THEN** 买家返回 `403 FORBIDDEN`，未登录返回 `401 UNAUTHENTICATED`，运营正常访问
- **AND** `MERCHANT` 角色与卖家入口不再存在；运营账密登录仅 `ADMIN` 成功

### GC-15 买家微信登录
- **WHEN** 小程序携带 `code` 调用 `POST /api/auth/wechat-login`，同一 `code`/`openid` 重复登录
- **THEN** 首次返回 `200 { token, user }` 并创建 `BUYER` 账号，重复登录返回同一用户不重复建号
- **AND** `users` 不存在密码注册/邮箱验证入口（`/api/auth/register`、`/api/auth/verify-email` 返回 404）

### GC-16 管理后台 Web 端形态
- **WHEN** 访问 Web 前端根路径与旧买家/商家路由
- **THEN** 仅提供运营登录与后台管理页面（概览、用户、分类、商品、订单、退款单）
- **AND** 购物车、结算、个人中心、卖家中心等买家页面与 `/api/cart/**`、`/api/merchant/**`、`/api/shops/**` 均不可用；后台金额以元展示、状态文案与新状态机一致

### GC-17 管理后台可完成核心运营动作
- **WHEN** 运营在后台新增/编辑商品、上架/下架、查看订单并发货、同意退款
- **THEN** 各写操作携带幂等键成功执行，页面状态与数据库一致
- **AND** 重复提交同一操作不会产生重复副作用（幂等重放）

### GC-18 汇总与文档一致
- **WHEN** 执行 `mvn test`、`frontend npm run build`、`npm run check` 与 Playwright E2E（运营后台 + API）
- **THEN** 全部通过，且 `README.md`、`docs/specs/auth-module.md`、OpenSpec 变更与本规格一致
- **AND** 开发库重置为干净种子数据（运营账号 + 分类 + 单规格商品），无商家/购物车/多商户残留

## 6. 未决问题（已给推荐方案）

| 编号 | 问题 | 推荐方案 | 需确认 |
|---|---|---|---|
| Q1 | 退款驳回语义（G-G 无回退/驳回状态） | MVP 不提供驳回，仅运营同意退款；如需驳回另行修订状态机 | 是 |
| Q2 | 买家密码注册/邮箱验证是否保留 | 移除（买家仅微信登录，运营仅账密登录）；同时移除邮件通道与 `verification_codes` | 是 |
| Q3 | 微信登录真实对接 | dev 用 `app.wechat.mock=true`（code 稳定映射 openid），prod 用 `WECHAT_APPID`/`WECHAT_SECRET` 调 `jscode2session` | 是 |
| Q4 | 支付是否接真实微信支付 | MVP 保持模拟支付（仅 `WECHAT` 方式），`app.payment.mock=true` | 是 |
| Q5 | 评价功能去留 | 保留（绑定单商品订单的 `order_items`，仅已完成订单可评价） | 是 |
| Q6 | 订单数量上限 | 1–99 整数（可配置）；超出返回 `400` | 是 |
| Q7 | 幂等键是否对全网关接口强制 | 除两个登录入口外，所有 `POST`/`PUT`/`PATCH`/`DELETE` 域接口强制；保留 24h | 是 |
| Q8 | 旧数据迁移 | 开发库 `mall_dev` 直接重置，不写旧数据迁移脚本 | 是 |
| Q9 | 小程序自动化验证方式 | API 契约测试 + 管理端 Playwright + 小程序手动验收清单（不引入微信开发者工具 CI 依赖） | 是 |

## 7. 实施阶段（批准后落为 OpenSpec change 并执行）

1. 后端数据层：`schema.sql` 重构（`users.openid`、`products.price_cents`、`orders` 新状态与金额列、`order_items.price_cents`、`refunds`、`idempotency_records`；移除 `shops`/`cart_items`/`after_sales`/`verification_codes`）+ `DevDataInitializer` 种子数据重构。
2. 后端领域与服务：金额/时间基础配置（`Clock` + Jackson 序列化 + JDBC 会话时区）、状态机与原子迁移、微信登录、退款服务、幂等 Filter、移除购物车/店铺/商家/邮件与旧注册验证接口、管理端商品 CRUD。
3. 后端测试：更新既有 Auth 测试与契约测试；新增 GC-01～GC-15 对应单元/集成测试。
4. Web 后台前端：裁剪为运营端，更新类型/API/金额格式化/状态映射/管理页面，补充 GC-03、GC-16、GC-17 对应 E2E。
5. 微信小程序：新建 `miniprogram/` 并实现买家页面与请求封装。
6. 验收：重置开发库、运行后端测试/前端构建/`npm run check`/Playwright E2E，更新 README 与相关规格文档，归档 change。
