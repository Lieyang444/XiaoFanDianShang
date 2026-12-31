# order-payment Specification

## ADDED Requirements

### Requirement: 立即下单与商品快照（F3.1）

系统 MUST 提供 `POST /api/orders`（登录买家 + `Idempotency-Key`），校验收货信息、商品 `status=on`、库存 ≥ 数量与金额不溢出，生成唯一 `order_no`、`status=PENDING_PAY`、`expires_at = created_at + 30 分钟`（可配置）与 `receiver_name`/`receiver_phone`/`receiver_address`/`remark` 快照，并在 `order_items` 写入 `product_title`/`image_url`/`unit_price_cents`/`qty`/`subtotal_cents`（下单瞬间快照）。校验失败 MUST 返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指向字段，且无任何副作用（不建单、不扣库存、不写 `stock_log`）。

#### Scenario: 下单成功并写入商品快照

- **WHEN** 买家携带 `Idempotency-Key` 提交 `{ addressId, productId, quantity: 2, contactPhone, remark: "尽快发货" }`，商品在售且库存充足、单价 8800 分
- **THEN** 返回 `201`，订单 `status=PENDING_PAY`、`totalAmountCents=17600`、`expiresAt = createdAt + 30 分钟`、`remark="尽快发货"`、`orderNo` 唯一
- **AND** 明细含 `productTitle`、`unitPriceCents=8800`、`qty=2`、`subtotalCents=17600`，库存减 2 并写入 `stock_log`（`ORDER_CREATE:{orderNo}`、`delta=-2`、`operator_id=NULL`）

#### Scenario: 下架、库存不足或收货信息缺失时拒绝下单

- **WHEN** 买家对非在售商品下单、数量超过库存，或地址不存在/不属于本人、手机号非法、`remark` 超长
- **THEN** 返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指出 `productId`/`quantity`/`addressId`/`contactPhone`/`remark`
- **AND** 不生成订单与明细、不扣减库存、不写 `stock_log`

### Requirement: 库存条件扣减与防超卖（F3.2）

库存扣减 MUST 使用数据库条件更新 `UPDATE products SET stock = stock - qty WHERE id = ? AND status = 'on' AND stock >= qty` 并与建单处于同一事务；受影响行数为 0 时 MUST 回滚并返回 `400 INVALID_REQUEST`（`fieldErrors.quantity`「库存不足」）。并发购买时成功订单总件数 MUST 不超过初始库存且库存不得为负，系统 MUST NOT 使用先查后扣或应用层锁替代条件更新。

#### Scenario: 并发购买不超卖

- **WHEN** 商品库存为 5，多个买家并发提交每单 1-2 件的购买请求且总需求大于 5
- **THEN** `products.stock` 终值等于 `5 - 成功订单总件数` 且 ≥ 0，成功订单总件数 ≤ 5
- **AND** 失败请求返回「库存不足」且不生成订单/留痕，`stock_log` 前后值与差值连续自洽

### Requirement: 发起微信支付（F3.3）

系统 MUST 提供 `POST /api/orders/{orderNo}/pay`（登录买家本人 + `Idempotency-Key`），对 `PENDING_PAY` 且未过期订单以 `out_trade_no = order_no` 调用 `PayGateway` 发起微信支付并返回 `{ order, payParams }`（含 `appId`、`timeStamp`、`nonceStr`、`packageValue=prepay_id=...`、`signType`、`paySign`）。非 `PENDING_PAY` 订单 MUST 返回 `409 INVALID_STATE_TRANSITION`。dev 默认 `app.pay.mock=true` 使用 mock 网关并经内部回调逻辑同步推进 `PAID`；生产 MUST 使用真实 APIv3 JSAPI 且订单保持 `PENDING_PAY` 待回调。

#### Scenario: 发起支付返回收银台参数

- **WHEN** 买家对本人未过期的 `PENDING_PAY` 订单提交 `{ paymentMethod: "WECHAT" }`
- **THEN** 返回 `200` 含 `order` 与 `payParams`（`appId`、`timeStamp`、`nonceStr`、`packageValue` 以 `prepay_id=` 开头、`signType`、`paySign`）
- **AND** 真实模式下订单保持 `PENDING_PAY` 且无 `payment` 记录；dev mock 模式下订单推进为 `PAID` 并写入一条 `payment`

### Requirement: 过期支付限制与重复点击幂等（F3.3）

订单 `expiresAt <= now` 时系统 MUST 禁止发起新支付并返回 `409 ORDER_EXPIRED`，同时惰性关闭订单（置 `CANCELLED`、回补库存并写 `ORDER_TIMEOUT:{orderNo}` 留痕）。同一未过期 `PENDING_PAY` 订单重复点击支付 MUST 复用同一 `out_trade_no=order_no`，不产生重复扣款与重复 `payment` 流水。订单支付成功后再次调用 MUST 返回 `409 INVALID_STATE_TRANSITION`。

#### Scenario: 过期订单禁止支付且重复点击不重复扣款

- **WHEN** 买家对 `expiresAt <= now` 的 `PENDING_PAY` 订单调用 `POST /api/orders/{orderNo}/pay`，或对同一未过期订单多次调用
- **THEN** 过期订单返回 `409 ORDER_EXPIRED`、不调用支付网关，订单被置为 `CANCELLED`、库存回补并写 `ORDER_TIMEOUT:{orderNo}` 留痕
- **AND** 未过期订单多次调用复用同一 `out_trade_no=orderNo`，`payment` 表至多一条成功流水且只入账一次

### Requirement: 支付成功回调验签与幂等入账（F3.4）

系统 MUST 提供公开端点 `POST /api/payments/wechat/notify`（无需 Bearer 与 `Idempotency-Key`）。回调 MUST 校验 `Wechatpay-Timestamp`（±5 分钟）、`Wechatpay-Nonce`、`Wechatpay-Serial` 与 `Wechatpay-Signature` 平台证书签名并 AES-256-GCM 解密 `resource`，校验 `trade_state=SUCCESS`、`mchid`/`appid`、`out_trade_no`、`amount.total == total_amount_cents`、币种 `CNY`。验签/解密失败 MUST 返回 `401 {code:FAIL}` 且不写库。通过后 MUST 以 `transaction_id` 唯一约束写入 `payment`（含 `raw_callback`），条件更新订单 `PENDING_PAY→PAID` 并累计销量一次，返回 `200 {code:SUCCESS}`。

#### Scenario: 验签通过的回调幂等落库并推进订单

- **WHEN** 微信支付成功回调验签解密通过，`out_trade_no` 对应 `PENDING_PAY` 订单且金额一致、`transaction_id` 首次出现
- **THEN** 写入一条 `payment`（`transactionId`、`amountCents`、`payChannel=WECHAT`、`status=SUCCESS`、`paidAt`、`rawCallback`），订单变为 `PAID` 并写 `paidAt`，销量累计一次
- **AND** 返回 `200 { "code": "SUCCESS", "message": "成功" }`，不扣减库存

#### Scenario: 重复、乱序与非法回调的幂等应答

- **WHEN** 相同 `transaction_id` 成功回调再次到达、非成功/旧状态通知到达，或签名/解密/商户校验失败的回调到达
- **THEN** 重复成功回调与乱序通知返回 `200 {code:SUCCESS}`，`payment` 仍只有一条、订单状态与销量不变
- **AND** 验签/解密/商户校验失败返回 `401 {code:FAIL}` 且不写 `payment`、不改订单

### Requirement: 超时关单与库存释放（F3.5）

后端 MUST 启用定时任务周期性扫描 `status='PENDING_PAY' AND expires_at <= now` 的订单（默认间隔 60 秒、每批 100 单，可配置），逐单条件更新为 `CANCELLED` 并在同一事务内回补库存、写入系统 `stock_log`（`operatorId=NULL`、`reason=ORDER_TIMEOUT:{orderNo}`、`delta=+qty`）。重复扫描、多实例与买家主动取消 MUST 互斥且幂等，不得重复取消或重复回补。

#### Scenario: 超时订单自动取消并释放库存

- **WHEN** 订单创建超过 30 分钟仍为 `PENDING_PAY`，定时任务扫描到期订单
- **THEN** 订单状态变为 `CANCELLED` 并写入 `cancelledAt`，对应商品库存增加 `qty`
- **AND** 写入 `stock_log`（`reason=ORDER_TIMEOUT:{orderNo}`、`operatorId=NULL`、`delta=+qty`），重复执行不重复取消或回补

### Requirement: 关单与支付竞态异常告警（F3.5）

当超时关单与支付成功回调发生竞态时，系统 MUST 以微信支付结果为准且禁止静默丢单：回调 MUST 保留唯一 `payment` 流水并返回成功应答；若订单已 `CANCELLED`，MUST 将订单标记 `abnormal_flag=1`、`abnormal_reason='PAID_AFTER_CANCELLED'`（保持 `CANCELLED` 状态）并输出结构化 `ERROR` 告警日志，不得重复扣减库存或允许重复发货；若订单已 `PAID`，定时任务条件更新 MUST 影响 0 行且不回补库存。

#### Scenario: 关单后收到支付成功回调

- **WHEN** 定时任务已取消订单并释放库存后，收到该订单的支付成功回调
- **THEN** 回调写入 `payment` 流水并返回 `200 {code:SUCCESS}`，订单保持 `CANCELLED` 且 `abnormalFlag=true`、`abnormalReason=PAID_AFTER_CANCELLED`
- **AND** 输出含 `orderNo`/`transactionId` 的 ERROR 告警日志，不回补/重复扣减库存、不允许重复发货

### Requirement: 运营支付流水与订单核对（US-3）

系统 MUST 提供 `GET /api/admin/payments`（ADMIN，无幂等键）支持按 `orderNo`、`transactionId`、`status` 筛选并返回 `id`/`orderId`/`orderNo`/`transactionId`/`amountCents`/`payChannel`/`status`/`paidAt`/`createdAt`（不返回 `rawCallback` 原报文）；`GET /api/admin/orders` MUST 返回 `abnormalFlag`、`abnormalReason`、`expiresAt`、`remark`、`receiverAddress`、`payment` 摘要并支持 `abnormal=true` 过滤异常订单；买家订单详情 MUST 返回 `payment` 摘要（`transactionId`/`payChannel`/`status`/`paidAt`，可空）。退款同意时若存在支付流水 MUST 将 `payment.status` 更新为 `REFUNDED`。

#### Scenario: 运营按流水核对支付与异常订单

- **WHEN** 支付成功后运营调用 `GET /api/admin/payments?orderNo=...` 与 `GET /api/admin/orders?abnormal=true`
- **THEN** 返回对应唯一流水（`transactionId`、`amountCents`、`payChannel`、`status`、`paidAt`）且不含 `rawCallback`
- **AND** 买家或匿名访问 `GET /api/admin/payments` 分别返回 `403`/`401`，异常订单在 `abnormal=true` 结果中可见

### Requirement: M3 命名迁移与回调安全兼容

订单与明细字段 MUST 按 M3 命名迁移并同步全端与测试：`orders.receiver_address`（API `receiverAddress`）、`orders.remark`/`expires_at`/`updated_at`/`shipping_company`/`shipping_no`/`abnormal_flag`/`abnormal_reason`、`order_items.product_title`/`unit_price_cents`/`qty`/`subtotal_cents`（API `productTitle`/`unitPriceCents`/`qty`/`subtotalCents`），金额字段保留 `*_cents` 后缀。回调端点 MUST 保持公开且不要求 `Idempotency-Key`，并 MUST NOT 改变其他 `/api/**` 既有鉴权与幂等规则。

#### Scenario: 字段迁移与既有安全规则不变

- **WHEN** 匿名请求 `POST /api/payments/wechat/notify` 与 `GET /api/admin/products`，或查看订单响应与 OpenAPI 文档
- **THEN** 回调端点可匿名到达业务处理（不返回 `401 UNAUTHENTICATED` 或 `IDEMPOTENCY_KEY_REQUIRED`），`GET /api/admin/products` 仍返回 `401 UNAUTHENTICATED`
- **AND** 订单响应字段为 `receiverAddress`/`productTitle`/`unitPriceCents`/`qty`/`subtotalCents`/`expiresAt`/`remark`/`abnormalFlag`，OpenAPI 中回调端点不标注 `bearerAuth` 与 `Idempotency-Key`
