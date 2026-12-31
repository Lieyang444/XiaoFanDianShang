# platform Specification

## ADDED Requirements

### Requirement: 双端形态、角色与业务范围

系统 MUST 仅提供微信小程序（买家）与 Web 管理后台（运营）两个终端；买家为微信用户并通过微信登录，运营为单一 `ADMIN` 角色账号密码登录；系统 MUST NOT 提供多商户/店铺/购物车/促销/优惠券/运费模板，单规格商品且单笔订单仅含 1 个商品。

#### Scenario: GC-09 单笔订单仅含一个商品且无购物车

- **WHEN** 买家调用 `POST /api/orders` 提交 `{ addressId, productId, quantity }`，或提交含 `cartItemIds`/多个商品字段的请求
- **THEN** 合法请求创建订单且 `items` 仅 1 条，`totalAmountCents = priceCents × quantity`
- **AND** 含多个商品或 `cartItemIds` 的请求返回 `400`；`/api/cart/**`、`/api/shops/**`、`/api/merchant/**` 返回 `404 ROUTE_NOT_FOUND`

#### Scenario: GC-14 角色与权限

- **WHEN** 买家访问 `/api/admin/**`，未登录访问受保护接口，运营访问 `/api/admin/**`
- **THEN** 买家返回 `403 FORBIDDEN`，未登录返回 `401 UNAUTHENTICATED`，运营正常访问
- **AND** `MERCHANT` 角色与卖家入口不再存在；`POST /api/auth/login` 仅 `ADMIN` 成功

#### Scenario: GC-15 买家微信登录

- **WHEN** 携带 `code` 调用 `POST /api/auth/wechat-login`，并以相同 `code` 重复登录
- **THEN** 首次返回 `200 { token, user }` 并创建 `BUYER` 账号，重复登录返回同一用户且不重复建号
- **AND** `/api/auth/register`、`/api/auth/verify-email` 返回 404；请求含未知字段返回 `400 INVALID_REQUEST`

#### Scenario: GC-16 管理后台 Web 端形态

- **WHEN** 访问 Web 前端根路径与旧买家/商家路由
- **THEN** 仅提供运营登录与后台管理页面（概览、用户、分类、商品、订单、退款单），根路径与旧路由重定向至后台或登录页
- **AND** 管理后台金额以元展示、订单状态文案与新状态机一致，写请求自动携带 `Idempotency-Key`

### Requirement: 金额与时间规范

所有金额字段 MUST 以整数分存储于数据库并作为整数传输，MUST NOT 使用浮点或小数运算；展示层按整数分格式化为元。所有时间 MUST 由服务端以 UTC+8 写入并序列化为带 `+08:00` 的 ISO 8601 字符串，MUST NOT 接受客户端时间字段。

#### Scenario: GC-01 金额以整数分存储与传输

- **WHEN** 运营通过 `POST /api/admin/products` 传入 `priceCents: 7900` 创建商品，随后查询商品与下单
- **THEN** 数据库 `products.price_cents=7900`，响应 `priceCents` 为 JSON 整数
- **AND** 订单 `totalAmountCents = 7900 × quantity`（整数），`order_items.price_cents=7900`；金额列均为 `BIGINT`

#### Scenario: GC-02 非法金额输入被拒绝

- **WHEN** 运营提交 `priceCents` 为 `79.00`、`"7900"`、`-1` 或溢出值创建/修改商品
- **THEN** 返回 `400 INVALID_REQUEST` 或 `400` 字段校验错误，`fieldErrors` 指出 `priceCents`
- **AND** 数据库不产生或修改商品

#### Scenario: GC-03 展示层格式化为元

- **WHEN** 管理后台商品/订单列表与小程序商品详情展示金额 `7900` 分
- **THEN** 展示为 `¥79.00`
- **AND** 前端金额格式化以整数分拆分元与分，不使用浮点乘除

#### Scenario: GC-04 服务端记录 UTC+8 ISO 8601 时间

- **WHEN** 买家下单并支付，查询订单、商品、用户与退款单响应
- **THEN** 所有时间字段形如 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`，响应时刻与服务端 UTC+8 时钟一致
- **AND** 请求体中出现 `createdAt`/`paidAt` 等时间字段时返回 `400 INVALID_REQUEST`

### Requirement: 幂等与单号规范

所有写接口（`POST`/`PUT`/`PATCH`/`DELETE`，两个登录入口除外）MUST 强制携带 `Idempotency-Key`；相同键同指纹 MUST 重放首次成功响应，不同指纹或并发 MUST 返回冲突。`order_no` 与 `refund_no` MUST 全局唯一且仅由服务端生成。

#### Scenario: GC-05 写接口幂等键必填与重放

- **WHEN** 买家携带 `Idempotency-Key: K1` 创建订单成功后以相同键与相同请求体重试
- **THEN** 第二次返回与首次相同的状态码与 `orderNo`，不产生第二笔订单且库存只扣减一次
- **AND** 缺少幂等键返回 `400 IDEMPOTENCY_KEY_REQUIRED`，非法键格式返回 `400 INVALID_IDEMPOTENCY_KEY`

#### Scenario: GC-06 幂等键冲突与隔离

- **WHEN** 同一用户使用同一 `Idempotency-Key` 提交不同请求体，或另一用户使用相同键
- **THEN** 同一用户同键不同请求体返回 `409 IDEMPOTENCY_KEY_REUSED`
- **AND** 不同用户的相同键相互隔离，互不影响

#### Scenario: GC-07 幂等键并发处理

- **WHEN** 同一用户对同一写接口同时发出两个相同 `Idempotency-Key` 的请求
- **THEN** 仅一个请求执行副作用，另一个返回首次成功响应或 `409 IDEMPOTENCY_IN_PROGRESS`
- **AND** 数据库副作用只发生一次

#### Scenario: GC-08 订单/退款单号全局唯一

- **WHEN** 并发创建多笔订单与退款单
- **THEN** 所有 `order_no`、`refund_no` 全局唯一且非空，数据库唯一约束生效
- **AND** 请求体中传入 `orderNo`/`refundNo` 作为未知字段返回 `400`

### Requirement: 订单与退款状态机

订单状态 MUST 仅为 `PENDING_PAY`、`PAID`、`SHIPPED`、`COMPLETED`、`CANCELLED`、`REFUNDING`、`REFUNDED` 且仅允许单向推进：`PENDING_PAY→PAID|CANCELLED`、`PAID→SHIPPED|REFUNDING`、`SHIPPED→COMPLETED|REFUNDING`、`REFUNDING→REFUNDED`；非法迁移 MUST 返回 `409 INVALID_STATE_TRANSITION`。退款单以 `refunds` 管理且仅运营可同意退款。

#### Scenario: GC-10 订单状态单向推进

- **WHEN** 买家支付 `PENDING_PAY` 订单、运营发货 `PAID` 订单、买家确认收货 `SHIPPED` 订单
- **THEN** 状态依次变为 `PAID`、`SHIPPED`、`COMPLETED`，并记录对应 `paid_at`/`shipped_at`/`completed_at`
- **AND** 对 `PAID` 再支付、对 `PENDING_PAY` 发货、对 `COMPLETED` 取消等非法迁移返回 `409 INVALID_STATE_TRANSITION`

#### Scenario: GC-11 取消订单仅限待支付

- **WHEN** 买家对 `PENDING_PAY` 订单调用取消，另对 `PAID`/`SHIPPED`/`COMPLETED` 订单调用取消
- **THEN** `PENDING_PAY` 订单变为 `CANCELLED` 并回补库存
- **AND** 其余状态返回 `409 INVALID_STATE_TRANSITION`，库存不变

#### Scenario: GC-12 退款仅由 PAID 或 SHIPPED 进入

- **WHEN** 买家分别对 `PENDING_PAY`、`PAID`、`SHIPPED`、`COMPLETED`、`CANCELLED`、`REFUNDING`、`REFUNDED` 订单申请退款
- **THEN** 仅 `PAID` 与 `SHIPPED` 成功进入 `REFUNDING` 并生成唯一 `refund_no`
- **AND** 其余状态返回 `409 INVALID_STATE_TRANSITION`；同一订单重复申请被拒绝

#### Scenario: GC-13 同意退款进入终态

- **WHEN** 运营对 `REFUNDING` 订单的退款单调用同意退款
- **THEN** 退款单变为 `APPROVED` 并记录 `processedAt`，订单变为 `REFUNDED` 并回补库存
- **AND** 对已处理退款单再次同意返回 `409 INVALID_STATE_TRANSITION`；`REFUNDED` 无后续迁移

#### Scenario: GC-17 管理后台可完成核心运营动作

- **WHEN** 运营在后台新增/编辑商品、上架/下架、查看订单并发货、同意退款
- **THEN** 各写操作携带幂等键成功执行，页面状态与数据库一致
- **AND** 重复提交同一操作不会产生重复副作用

#### Scenario: GC-18 汇总与文档一致

- **WHEN** 执行 `mvn test`、`frontend npm run build`、`npm run check` 与 Playwright E2E（运营后台 + API）
- **THEN** 全部通过，且 `README.md`、`docs/specs/auth-module.md` 与本规格一致
- **AND** 开发库重置为干净种子数据（运营账号 + 分类 + 单规格商品），无商家/购物车/多商户残留
