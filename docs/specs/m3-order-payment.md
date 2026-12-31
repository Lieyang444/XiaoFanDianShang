# M3 订单与支付模块 Spec

| 项目 | 内容 |
|---|---|
| 模块 | M3 订单与支付模块（立即下单、库存原子扣减与防超卖、微信支付发起、支付回调、超时关单与库存释放） |
| 文档版本 | v0.2（已批准并实施） |
| 日期 | 2026-12-31 |
| 所属平台 | XiaoFanDianShang 双端电商平台（微信小程序买家 + Web 管理后台运营） |
| 上游约束 | `docs/specs/platform-conventions-migration.md`（全局约定 G-A～G-H）、`openspec/changes/refactor-platform-conventions/specs/platform/spec.md`（GC-01～GC-18） |
| 关联规格 | `docs/specs/m1-identity-user.md`（v0.1，已实施）、`docs/specs/m2-product-inventory.md`（v0.2，已实施）、`docs/specs/auth-module.md`（v2.1，已实施） |
| 实施方式 | 已按 Q1～Q10 推荐方案批准，以 OpenSpec change `openspec/changes/add-m3-order-payment/` 实施 |

> 说明：本规格在既有平台约定、M1 身份/手机号/地址与 M2 商品/库存/快照之上定义 M3 增量。未在本文件重述的通用规则（金额整数分、UTC+8 时间、写接口幂等键、错误响应契约 `{"error":{"code","message","fieldErrors"?}}`、双端角色、公开/鉴权路径、OpenAPI 文档）一律沿用平台规格与既有模块。现有分类、商品、退款、评价、发货能力不在 M3 变更范围，但需保持兼容。

---

## 1. 模块边界定义

### 1.1 In Scope（核心功能）

- 单商品立即下单：校验商品状态、库存与收货信息，生成订单与商品快照。
- 库存原子扣减与防超卖：数据库条件更新 + 事务。
- 微信支付发起：JSAPI 下单并调起收银台。
- 支付回调处理：签名校验、幂等落库、订单状态推进。
- 超时未支付自动关单与库存释放：30 分钟定时扫描。

### 1.2 Out of Scope

- 购物车、合并下单、订单拆单、运费模板。
- 优惠券、折扣、积分抵扣、分期支付、多支付渠道。
- 预售/订金、自动分账、发票开具。
- 多商户/分账、订单审核、消息队列/延迟队列基础设施、独立告警平台接入。
- 物流公司/运单号录入与发货流程改造（物流字段由 M4 写入，M3 仅预留列）。
- 微信支付退款 API 接入（既有退款规则保留，见 Q7）。
- 商品改价、SKU 多规格、库存批次、发票、评价与退款规则扩展。

### 1.3 角色与终端

| 角色 | 终端 | M3 涉及动作 |
|---|---|---|
| 买家（`BUYER`） | 微信小程序 | 提交订单（立即下单）、收银台发起微信支付、取消待支付订单、查看订单支付结果 |
| 运营（`ADMIN`） | Web 管理后台 | 查看订单、核对支付流水（`payment`）、查看异常订单告警标记 |
| 微信支付平台 | 服务端回调 | 支付结果通知（验签、解密、幂等落库、推进订单） |
| 系统定时任务 | 后端进程 | 扫描 `PENDING_PAY` 且 `expires_at <= now` 的订单，超时关单并释放预占库存 |

### 1.4 与既有模块的边界

- **M2 商品与库存**：下单读取商品快照（`ProductSnapshotProvider.lockSnapshot`），校验 `status=on` 与 `stock >= quantity`，按 `priceCents` 计算金额；库存扣减使用条件更新，库存变化写入 `stock_log`（`ORDER_CREATE:{orderNo}`、`ORDER_CANCEL:{orderNo}`、`REFUND_APPROVED:{refundNo}`，M3 新增 `ORDER_TIMEOUT:{orderNo}`）。商品改价/改名/下架不影响已生成订单快照。
- **M1 身份与地址**：沿用 `addressId + contactPhone` 获取收货信息并冗余快照到订单（`receiver_name`/`receiver_phone`/`receiver_address`），沿用手机号校验与脱敏；`POST /api/orders` 成功后将 `contactPhone` 同步绑定至 `users.phone`。地址簿仅作为收货信息录入来源，订单不依赖地址簿行存续（见 Q3）。
- **既有订单状态机**：`PENDING_PAY → PAID → SHIPPED → COMPLETED`，旁路 `CANCELLED`、`REFUNDING`、`REFUNDED`，仅允许单向推进。M3 只改变 `PENDING_PAY → PAID` 的触发方式（由支付回调/开发 mock 支付推进）与 `PENDING_PAY → CANCELLED` 的来源（买家取消、超时关单），其余迁移规则不变。
- **既有退款/评价/发货**：保留现有接口与行为；M3 不改造退款资金流与发货物流录入。

---

## 2. 核心用户故事

- **US-1**：As a 买家，I want to 确认商品、数量与收货信息后直接微信支付，so that 以最短路径完成购买。
- **US-2**：As a 买家，I want to 超时未支付时订单自动取消，so that 不会产生误付或长期占用库存。
- **US-3**：As a 运营，I want to 每笔支付都有唯一流水且可逐笔核对，so that 资金与订单可追溯、不会重复发货。

---

## 3. 验收标准（F3.1～F3.5）

### F3.1 立即下单

**验收原文**

- WHEN 买家选择商品、数量与收货信息并点击「提交订单」
- THEN 系统校验商品上架状态、库存 ≥ 数量、收货信息完整，生成唯一 order_no 与 PENDING_PAY 订单，并写入商品标题与单价快照
- AND 商品已下架、库存不足或收货信息缺失时拒绝创建订单，并返回明确失败原因

**规格细则**

1. 接口沿用 `POST /api/orders`（登录买家 + `Idempotency-Key`），请求体 `{ addressId, productId, quantity, contactPhone, remark? }`（`remark` 为 M3 新增可选项，≤255 字符；收货信息来源见 Q3）。
2. 校验顺序与字段错误（`400 INVALID_REQUEST` + `fieldErrors`）：
   - `addressId` 缺失或不属于当前用户 → `fieldErrors.addressId`；
   - `contactPhone` 不是 11 位中国大陆手机号（`^1[3-9]\d{9}$`）→ `fieldErrors.contactPhone`；
   - `productId` 缺失、不存在或 `status != on` → `fieldErrors.productId`「商品不存在或已下架」；
   - `quantity` 非整数或不在 1–99 → `fieldErrors.quantity`；
   - 库存不足（售罄或 `quantity > stock`）→ `fieldErrors.quantity`「库存不足」；
   - 金额溢出（`Math.multiplyExact` 失败）→ `fieldErrors.quantity`「订单金额超出上限」。
   - 任一校验失败不得写入订单、订单明细、库存扣减与 `stock_log`。
3. 成功创建（`201 OrderResponse`）：
   - `order_no` 由服务端生成（`ORD` + `yyyyMMddHHmmssSSS` + 6 位随机数），全局唯一，插入冲突重试 3 次；
   - `status = PENDING_PAY`；`total_amount_cents = product.price_cents × quantity`（整数分，禁止浮点）；
   - `receiver_name`/`receiver_phone`/`receiver_address` 为下单瞬间收货信息快照；`remark` 可空；
   - `expires_at = created_at + 30 分钟`（`app.order.expire-minutes` 可配置，默认 30，写入数据库；响应返回 `expiresAt`）；
   - `order_items` 写入商品快照：`product_id`、`product_title`（下单瞬间商品标题）、`image_url`（下单瞬间主图）、`unit_price_cents`（下单瞬间单价）、`qty`、`subtotal_cents = unit_price_cents × qty`；M3 只支持 1 条明细，但表结构保持 1:N 兼容；
   - 同一事务内完成：锁定商品快照 → 插入订单 → 条件扣减库存（受影响行数 0 则回滚并返回库存不足）→ 写入 `stock_log`（`operator_id=NULL`、`reason=ORDER_CREATE:{orderNo}`、`delta=-quantity`、前后值取自锁定快照）→ 插入订单明细 → 更新 `users.phone`（如有变更）；
   - 幂等重放（相同 `Idempotency-Key` 与相同请求指纹）返回首次 201 结果，不重复建单、不重复扣减库存、不重复写日志（沿用 `IdempotencyFilter`）。
4. 买家端 `GET /api/orders/{orderNo}` / 列表须返回 `expiresAt`、`remark`、`receiverAddress`（命名迁移见 Q2）、明细快照字段，历史订单明细不随商品后续变更回溯。

#### Scenario: 立即下单成功并写入商品快照

- **WHEN** 买家携带 `Idempotency-Key` 调用 `POST /api/orders`，提交 `{ addressId, productId, quantity: 2, contactPhone, remark }`，商品 `status=on`、库存 ≥ 2、单价 `8800` 分
- **THEN** 返回 `201`，订单 `status=PENDING_PAY`、`totalAmountCents=17600`、`expiresAt = createdAt + 30 分钟`，`order_no` 唯一
- **AND** `order_items` 含 `product_title`、`unit_price_cents=8800`、`qty=2`、`subtotal_cents=17600`，商品库存原子减 2 并写入 `stock_log`（`ORDER_CREATE:{orderNo}`、`delta=-2`、`operator_id=NULL`）

#### Scenario: 下架、库存不足或收货信息缺失时拒绝下单

- **WHEN** 买家对 `status=off`/`draft` 或不存在的商品下单，或 `quantity` 大于当前库存，或缺少地址/手机号/地址不属于本人
- **THEN** 返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指向 `productId`/`quantity`/`addressId`/`contactPhone`
- **AND** 不产生订单、订单明细、库存扣减与 `stock_log` 副作用

### F3.2 库存原子扣减

**验收原文**

- WHEN 多个买家并发购买同一商品，且剩余库存小于并发总需求
- THEN 系统执行条件更新 UPDATE product SET stock = stock - n WHERE id = ? AND stock >= n AND status = 'on'
- AND 仅扣减成功的请求生成订单，受影响行数为 0 的请求返回「库存不足」，任何情况下不产生超卖

**规格细则**

1. 库存扣减必须使用数据库条件更新（单条 SQL，原子且不受应用层锁影响）：`UPDATE products SET stock = stock - #{quantity}, updated_at = #{now} WHERE id = #{id} AND status = 'on' AND stock >= #{quantity}`，受影响行数 `0` 时抛业务异常回滚事务并返回 `400 INVALID_REQUEST`（`fieldErrors.quantity`「库存不足」）。
2. 下单事务内先锁定商品快照（`findByIdForUpdate`）校验状态/价格/库存并计算金额与留痕前后值，再执行条件更新作最终防超卖兜底；任何一步失败整个事务回滚，不允许丢弃订单而保留库存扣减，也不允许生成订单而未扣库存。
3. 并发约束：同一商品并发 N 个请求，成功创建订单数 ≤ 初始库存（按件数），`stock` 终值不为负，`stock_log` 中 `before_stock/after_stock/delta` 连续可核对，且不出现同一订单重复扣减或重复留痕。
4. 下单扣减的 `stock_log` 为系统动作：`operator_id=NULL`，`reason=ORDER_CREATE:{orderNo}`；幂等重放不新增日志。
5. 不允许用「先查库存再无条件扣减」「应用层 `synchronized` 替代数据库条件更新」等方式实现；数据库约束 `stock >= 0` 作为最后防线。

#### Scenario: 并发购买不超卖

- **WHEN** 商品初始库存为 5，多个买家并发提交购买该商品（每单 2 件或 1 件）且总需求大于 5
- **THEN** 所有请求结束后 `products.stock` 等于 `5 - 成功订单总件数` 且 ≥ 0，成功订单总件数 ≤ 5
- **AND** 失败请求返回 `400 INVALID_REQUEST`（`fieldErrors.quantity`「库存不足」），不生成订单、不写 `ORDER_CREATE` 留痕
- **AND** 成功订单各自的 `stock_log` 前后值与数量自洽，无负库存与丢失更新

#### Scenario: 商品在下单瞬间被下架或售罄

- **WHEN** 买家提交订单时商品已被运营下架（`status=off`）或库存已被其他订单扣至不足
- **THEN** 条件更新受影响行数为 0 或前置校验拒绝，返回 `400 INVALID_REQUEST` 与明确字段错误
- **AND** 事务回滚，已插入的订单与明细不落库，库存不变更

### F3.3 发起支付

**验收原文**

- WHEN 买家在 PENDING_PAY 订单点击「立即支付」
- THEN 系统调用微信支付 JSAPI 获取 prepay_id 并调起微信收银台
- AND 同一订单重复点击支付不产生重复扣款，且订单 expires_at 已过期时禁止发起新支付

**规格细则**

1. 接口：`POST /api/orders/{orderNo}/pay`（登录买家本人 + `Idempotency-Key`，请求体 `{ paymentMethod: "WECHAT" }`，缺省 `WECHAT`，其他渠道 `400 INVALID_REQUEST`）。
2. 校验：订单不存在或非本人 → `404 NOT_FOUND`；订单状态非 `PENDING_PAY` → `409 INVALID_STATE_TRANSITION`；`now >= expires_at` → 禁止发起支付，返回 `409 ORDER_EXPIRED`（并触发惰性关单：条件取消 + 回补库存 + `stock_log` `ORDER_TIMEOUT:{orderNo}`，见 Q4）。
3. 微信支付发起（APIv3 JSAPI）：
   - 以 `order_no` 作为 `out_trade_no`（全局唯一，保证同一订单不会重复扣款），金额为 `total_amount_cents`，商品描述为快照标题（截断/转义），`payer.openid` 取当前买家 openid，`notify_url` 取配置的支付回调地址；
   - 调用微信支付 JSAPI 下单接口获取 `prepay_id`，服务端生成小程序调起收银台参数并返回：
     `{ order: OrderResponse, payParams: { appId, timeStamp, nonceStr, packageValue: "prepay_id=...", signType: "RSA", paySign } }`（字段命名见 Q4）；签名为商户私钥 RSA-SHA256；
   - 小程序收银台使用 `wx.requestPayment(payParams)` 调起微信收银台；同时保留 `paymentMethod` 字段与现有 `order` 返回结构兼容。
4. 同一订单重复点击支付：
   - 不重复创建支付流水（`payment` 仅在支付成功/异常入账时由回调写入）；
   - 复用同一 `out_trade_no` 重新获取 `prepay_id` 或返回仍有效的既有支付参数，不产生重复扣款；
   - 订单已为 `PAID` 或更高状态时再次调用 `pay` 返回 `409 INVALID_STATE_TRANSITION`（沿用既有状态机）。
5. 开发/测试环境（`app.pay.mock=true`，dev 默认）使用 `PayGateway` mock 实现：不访问真实微信支付网络，返回模拟 `payParams`，并在同一请求内走与真实回调相同的内部回调处理逻辑将订单推进至 `PAID`（写入模拟 `transaction_id` 与 `payment` 行、加销量），以保持现有本地流程与 E2E 行为；生产环境（`app.pay.mock=false`）必须调用真实微信支付 JSAPI，且订单保持 `PENDING_PAY` 直到收到支付回调。
6. 支付发起失败（微信侧网络/配置/验签错误）：返回 `502 PAY_GATEWAY_ERROR`（未配置凭证时 `503 PAY_NOT_CONFIGURED`），订单保持 `PENDING_PAY`，不写 `payment` 与销量。

#### Scenario: 待支付订单发起微信支付返回收银台参数

- **WHEN** 买家对本人 `PENDING_PAY` 且未过期的订单调用 `POST /api/orders/{orderNo}/pay`（`paymentMethod=WECHAT`）
- **THEN** 返回 `200`，包含订单信息与 `payParams`（`timeStamp`、`nonceStr`、`packageValue=prepay_id=...`、`signType`、`paySign`、`appId`），`out_trade_no` 等于 `order_no`
- **AND** 真实模式下订单仍为 `PENDING_PAY` 且 `payment` 表尚无记录；dev mock 模式下订单推进为 `PAID` 并写入 `payment` 流水

#### Scenario: 重复点击支付不重复扣款且过期订单禁止支付

- **WHEN** 买家对同一 `PENDING_PAY` 订单多次调用 `POST /api/orders/{orderNo}/pay`，且订单 `expires_at` 未到
- **THEN** 每次均使用同一 `out_trade_no=order_no`，`payment` 表至多一条成功流水，支付成功回调只入账一次
- **AND** 当订单 `expires_at <= now` 时调用 `pay` 返回 `409 ORDER_EXPIRED`，订单不发起微信支付请求，已有 `PENDING_PAY` 被置为 `CANCELLED` 且库存回补

### F3.4 支付回调

**验收原文**

- WHEN 微信支付回调通知支付成功
- THEN 系统验签通过后以 transaction_id 唯一约束写入 payment 表，将订单由 PENDING_PAY 推进至 PAID
- AND 重复回调、乱序回调均返回成功应答且不改变订单状态、不重复扣减库存

**规格细则**

1. 回调接口：`POST /api/payments/wechat/notify`（微信支付服务器调用，公开访问；不走 Bearer 鉴权、不要求 `Idempotency-Key`），请求体为微信支付 APIv3 通知 JSON：
   `{ id, create_time, event_type: "TRANSACTION.SUCCESS", resource_type, resource: { algorithm, ciphertext, associated_data, nonce, original_type } }`。
2. 安全校验（全部通过方可入账）：
   - 校验请求头 `Wechatpay-Timestamp`、`Wechatpay-Nonce`、`Wechatpay-Signature`、`Wechatpay-Serial`；时间戳偏差超过 5 分钟视为无效；用微信支付平台证书公钥按 `timestamp\nnonce\nbody\n` 验签；证书/序列号不匹配拒绝；
   - 使用 APIv3 密钥按 AES-256-GCM 解密 `resource` 得到支付结果明文；
   - 校验解密结果 `trade_state == SUCCESS`、`mchid`/`appid` 与配置一致、`amount.total` 等于订单 `total_amount_cents` 且币种为 CNY；金额/商户/应用不一致不得推进订单，标记异常并告警（见 F3.5）；
   - 任何验签/解密/字段校验失败：不写库，返回 `401` 与 `{ "code": "FAIL", "message": "..." }`（不泄露密钥/证书/堆栈/客户端输入；仅内部日志记录结构化告警）。
3. 入账与幂等（单事务）：
   - 以 `transaction_id` 唯一约束写入 `payment` 表：`order_id`、`order_no`、`transaction_id`、`amount_cents`、`pay_channel='WECHAT'`、`status='SUCCESS'`、`paid_at`（微信 `success_time` 或服务端当前 UTC+8 时间）、`raw_callback`（原始回调报文 JSON，超长按上限截断保护并记录日志）；
   - 以条件更新推进订单：`UPDATE orders SET status='PAID', paid_at=?, payment_method='WECHAT', updated_at=? WHERE order_no=? AND status='PENDING_PAY'`；影响行数 1 时累计商品销量（`increaseSales`，每笔成功支付仅一次）；影响行数 0 时按订单当前状态分情况处理（已 `PAID`/更后状态视为重复回调；`CANCELLED` 视为竞态异常，见 F3.5）；
   - 重复回调（相同 `transaction_id` 已存在）：校验已有流水与订单状态一致后，返回微信成功应答 `200 { "code": "SUCCESS", "message": "成功" }`，不修改订单、不重复加销量、不重复扣减库存（扣减在 M3 下单阶段完成，回调不再动库存）；
   - 乱序回调（同一订单的重复/失败/非成功状态通知）：非 `TRANSACTION.SUCCESS` 或非目标订单状态的旧通知返回成功应答且不改状态；
   - 内部数据库/临时异常返回 `500 { "code": "FAIL", "message": "..." }`，由微信支付按策略重试（处理必须幂等）。
4. 回调处理完成后，买家 `GET /api/orders/{orderNo}` 返回 `status=PAID`、`paidAt`、`payment`（至少含 `transactionId`、`payChannel`、`paidAt`、`status`）；运营可通过支付流水查询接口核对（见 US-3）。
5. `payment` 流水唯一约束：`UNIQUE(order_no)`（MVP 订单 1:1 支付）与 `UNIQUE(transaction_id)` 均为数据库硬约束；任何代码路径不得绕过。

#### Scenario: 验签通过的回调幂等落库并推进订单

- **WHEN** 微信支付回调 `POST /api/payments/wechat/notify` 验签与解密通过，`out_trade_no` 对应一笔 `PENDING_PAY` 订单，`amount.total` 与订单金额一致，`transaction_id` 首次出现
- **THEN** 写入一条 `payment`（`transaction_id` 唯一、`amount_cents` 等于订单金额、`status=SUCCESS`、`raw_callback` 保留原始报文）
- **AND** 订单由 `PENDING_PAY` 更新为 `PAID` 并写入 `paid_at`，商品销量累计一次
- **AND** 返回 `200 { "code": "SUCCESS", "message": "成功" }`；不扣减库存（库存已在下单时扣减）

#### Scenario: 重复回调、乱序回调与验签失败

- **WHEN** 相同 `transaction_id` 的成功回调再次到达，或同一订单的非成功/旧状态通知到达，或签名/解密失败的回调到达
- **THEN** 重复成功回调返回 `200 SUCCESS`，`payment` 仍只有一条、订单保持 `PAID`、销量不重复增加、库存不变
- **AND** 乱序/非成功通知返回成功应答且不改变订单状态；验签或解密失败返回 `401 { "code": "FAIL", ... }` 且不写 `payment`、不改订单

### F3.5 超时关单

**验收原文**

- WHEN 订单创建后满 30 分钟仍处于 PENDING_PAY
- THEN 定时任务将订单置为 CANCELLED 并释放预占库存
- AND 若关单与支付成功回调发生竞态，系统以微信支付结果为准、标记异常订单并触发告警，禁止静默丢单

**规格细则**

1. `expires_at`：下单时 `expires_at = created_at + app.order.expire-minutes`（默认 30 分钟），写入订单并在响应返回；已支付/已取消订单保留原 `expires_at` 供追溯。
2. 定时任务：后端启用 `@EnableScheduling`，`OrderTimeoutScheduler` 以固定间隔扫描（`app.order.close-scan-interval-ms`，默认 60000ms；可通过配置调整为秒级便于验收），每次最多处理 `app.order.close-batch-size`（默认 100）单：
   - 查询条件：`status='PENDING_PAY' AND expires_at <= now`；
   - 逐单执行条件更新：`UPDATE orders SET status='CANCELLED', cancelled_at=?, updated_at=? WHERE order_no=? AND status='PENDING_PAY'`，影响行数 0 表示已被其他路径处理（支付回调/用户取消/其他实例），跳过；
   - 影响行数 1 时在同一事务内按订单明细回补库存（`increaseStock`）并写系统 `stock_log`（`operator_id=NULL`、`reason=ORDER_TIMEOUT:{orderNo}`、`delta=+qty`、前后值取锁定快照）；
   - 单笔失败不影响批内其他订单；任务处理幂等，重复扫描不重复取消、不重复回补库存；多实例部署下条件更新保证只有一处成功。
3. 竞态（关单与支付成功回调同时发生）：
   - 以微信支付结果为准：若支付回调先成功推进 `PAID`，定时任务条件更新影响 0 行，不取消订单、不回补库存；
   - 若定时任务先成功取消并释放库存，随后收到支付成功回调：回调仍必须落库 `payment`（`transaction_id` 唯一、`raw_callback` 保留），并将订单标记为异常（`abnormal_flag=1`、`abnormal_reason='PAID_AFTER_CANCELLED'`，按 Q5 方案），订单状态按 Q5 决策处理（推荐保持 `CANCELLED` 或转 `PAID` 待人工，见 Q5），**禁止**静默丢弃支付结果或允许重复发货；
   - 触发告警：写入结构化 `ERROR` 日志（含 `orderNo`、`transactionId`、金额、异常原因，不含密钥/完整敏感信息），并在运营后台订单列表以异常标记展示；不引入外部告警平台（预留扩展点）。
4. 买家主动取消仍走 `POST /api/orders/{orderNo}/cancel`（仅 `PENDING_PAY`，回补库存 `ORDER_CANCEL:{orderNo}`），与超时关单互斥且均幂等；已支付订单不可取消。
5. 过期未支付的订单在未扫描前，发起支付按 F3.3 返回 `409 ORDER_EXPIRED` 并可惰性执行关单；订单列表/详情展示 `expiresAt` 与状态，不提供前端倒计时强依赖。

#### Scenario: 超时订单被自动取消并释放库存

- **WHEN** 订单创建已超过 30 分钟且仍为 `PENDING_PAY`，定时任务扫描到期
- **THEN** 订单条件更新为 `CANCELLED` 并写入 `cancelled_at`，对应商品库存回补
- **AND** 写入一条系统 `stock_log`（`reason=ORDER_TIMEOUT:{orderNo}`、`operator_id=NULL`、`delta=+qty`）
- **AND** 定时任务重复执行不会重复取消或重复回补库存

#### Scenario: 关单与支付回调竞态以支付结果为准并告警

- **WHEN** 定时任务已把订单置为 `CANCELLED` 并释放库存后，收到该订单的微信支付成功回调；或支付回调先推进 `PAID` 后定时任务扫描到该订单
- **THEN** 回调仍写入唯一 `payment` 流水并返回成功应答，订单被标记异常（`abnormal_flag=1`、`abnormal_reason=PAID_AFTER_CANCELLED`）并输出告警日志，不静默丢单、不允许重复发货
- **AND** 若 `PAID` 先成立，定时任务条件更新影响 0 行，订单保持 `PAID`、库存不回补、不改状态

---

## 4. 数据模型变更

### 4.1 目标表结构（与 M3 数据模型概要对齐，金额遵循平台整数分 `*_cents` 约定，见 Q2）

**orders**（在现有基础上扩展/迁移）

| 列 | 类型/约束 | 说明 |
|---|---|---|
| `id` | `BIGINT PK AUTO_INCREMENT` | 保留 |
| `order_no` | `VARCHAR(64) NOT NULL UNIQUE` | 服务端生成 `ORD...`，保留 |
| `user_id` | `BIGINT NOT NULL`，FK users | 保留 |
| `total_amount_cents` | `BIGINT NOT NULL CHECK (>= 0)` | 对应概要 `total_amount`（整数分），保留 |
| `status` | `VARCHAR(32) NOT NULL`，CHECK 7 态 | `PENDING_PAY/PAID/SHIPPED/COMPLETED/CANCELLED/REFUNDING/REFUNDED`，保留 |
| `receiver_name` | `VARCHAR(64) NOT NULL DEFAULT ''` | 下单快照，保留 |
| `receiver_phone` | `VARCHAR(32) NOT NULL DEFAULT ''` | 下单快照（完整号码仅买家本人可见、运营响应脱敏），保留 |
| `receiver_address` | `VARCHAR(512) NOT NULL` | 由现 `shipping_address` 迁移重命名（见 Q2） |
| `remark` | `VARCHAR(255) NULL` | 新增，买家备注 |
| `payment_method` | `VARCHAR(32) NULL` | 保留（`WECHAT`） |
| `expires_at` | `DATETIME(3) NOT NULL` | 新增，`created_at + 30 分钟`；索引配合定时扫描 |
| `shipping_company` | `VARCHAR(64) NULL` | 新增（M4 写入，M3 仅预留） |
| `shipping_no` | `VARCHAR(64) NULL` | 新增（M4 写入，M3 仅预留） |
| `shipped_at` | `DATETIME(3) NULL` | 已存在（运营发货写入） |
| `abnormal_flag` | `TINYINT NOT NULL DEFAULT 0` | 新增，竞态等异常订单标记（见 Q5） |
| `abnormal_reason` | `VARCHAR(255) NULL` | 新增，异常原因枚举/说明（如 `PAID_AFTER_CANCELLED`） |
| `created_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)` | 保留 |
| `paid_at` / `completed_at` / `cancelled_at` / `refunded_at` | `DATETIME(3) NULL` | 保留 |
| `updated_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)` | 新增 |

索引：`UNIQUE uk_orders_order_no (order_no)`、`KEY idx_orders_user_created (user_id, created_at)`、`KEY idx_orders_status (status)`、新增 `KEY idx_orders_status_expires (status, expires_at)`（超时扫描）。

**order_items**（在现有基础上迁移命名，见 Q2）

| 列 | 类型/约束 | 说明 |
|---|---|---|
| `id` | `BIGINT PK AUTO_INCREMENT` | 保留 |
| `order_id` | `BIGINT NOT NULL`，FK orders `ON DELETE CASCADE` | 保留 |
| `product_id` | `BIGINT NOT NULL` | 保留（不设 FK 级联，软删除保留历史） |
| `product_title` | `VARCHAR(128) NOT NULL` | 由现 `product_name` 重命名，下单瞬间标题快照 |
| `image_url` | `VARCHAR(512) NULL` | 保留，下单瞬间主图快照 |
| `unit_price_cents` | `BIGINT NOT NULL CHECK (>= 0)` | 由现 `price_cents` 重命名，下单瞬间单价快照 |
| `qty` | `INT NOT NULL CHECK (> 0)` | 由现 `quantity` 重命名，购买数量 |
| `subtotal_cents` | `BIGINT NOT NULL CHECK (>= 0)` | 新增，`unit_price_cents × qty` |

索引：`KEY idx_order_items_order (order_id)`、`KEY idx_order_items_product (product_id)`（按需）。

**payment**（新建）

| 列 | 类型/约束 | 说明 |
|---|---|---|
| `id` | `BIGINT PK AUTO_INCREMENT` | 主键 |
| `order_id` | `BIGINT NOT NULL`，FK orders(id) | 关联订单 |
| `order_no` | `VARCHAR(64) NOT NULL UNIQUE` | 对应概要 `order_no`；MVP 订单 1:1 支付（`UNIQUE` 保证） |
| `transaction_id` | `VARCHAR(64) NOT NULL UNIQUE` | 微信支付交易号，唯一约束幂等落库（见 F3.4） |
| `amount_cents` | `BIGINT NOT NULL CHECK (> 0)` | 对应概要 `amount`（整数分），须等于订单 `total_amount_cents` |
| `pay_channel` | `VARCHAR(32) NOT NULL DEFAULT 'WECHAT'` | 支付渠道，CHECK `IN ('WECHAT')` |
| `status` | `VARCHAR(16) NOT NULL DEFAULT 'SUCCESS'` | `SUCCESS`（资金已入账）/`REFUNDED`（退款联动预留）/`EXCEPTION`（金额不符等异常，可选，见 Q5） |
| `paid_at` | `DATETIME(3) NOT NULL` | 支付成功时间（微信 `success_time` 或服务端 UTC+8 时间） |
| `raw_callback` | `JSON NULL` | 原始回调报文（截断保护，仅用于对账与排障，不对外暴露给买家） |
| `created_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)` | 创建时间 |
| `updated_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)` | 更新时间 |

索引：`UNIQUE uk_payment_order_no (order_no)`、`UNIQUE uk_payment_transaction_id (transaction_id)`、`KEY idx_payment_order (order_id)`、`KEY idx_payment_paid (paid_at)`。

实体关系：`user 1 : N order`；`order 1 : N order_item`；`product 1 : N order_item`；`order 1 : 1 payment`（MVP 业务约束，由幂等与 `UNIQUE(order_no)` 保证）。

### 4.2 现有字段迁移映射（见 Q2）

| M3 概要 | 现仓库 | 目标（推荐） | 迁移说明 |
|---|---|---|---|
| `order.total_amount`（分） | `orders.total_amount_cents` | `orders.total_amount_cents` | 保留平台 `*_cents` 命名，语义等价 |
| `order.receiver_address` | `orders.shipping_address` | `orders.receiver_address` | 重命名并同步 API `shippingAddress` → `receiverAddress` |
| `order.remark` / `expires_at` / `updated_at` | 无 | 新增 | `expires_at` 生产迁移回填 `created_at + INTERVAL 30 MINUTE` |
| `order.shipping_company` / `shipping_no` | 无 | 新增（NULL） | M3 不写入，由 M4 使用 |
| order 异常标记 | 无 | `abnormal_flag` / `abnormal_reason` | 见 Q5 |
| `order_item.product_title` | `order_items.product_name` | `order_items.product_title` | 重命名并同步 API `productName` → `productTitle`（或保留兼容别名，见 Q2） |
| `order_item.unit_price`（分） | `order_items.price_cents` | `order_items.unit_price_cents` | 重命名并同步 API `priceCents` → `unitPriceCents` |
| `order_item.qty` | `order_items.quantity` | `order_items.qty` | 重命名并同步 API `quantity` → `qty` |
| `order_item.subtotal`（分） | 无 | `order_items.subtotal_cents` | 新增；历史订单回填 `unit_price_cents * qty` |
| `payment.*` | 无 | 新建 `payment` 表 | 生产手工 DDL，dev 由 `schema.sql` 重建 |
| `payment.amount`（分） | 无 | `payment.amount_cents` | 遵循 `*_cents` 约定 |
| `payment.raw_callback` | 无 | `payment.raw_callback JSON` | 保留原始报文，应用层限制大小 |

> 命名迁移需同步更新：`schema.sql`、实体/Mapper/DTO、`OrderService`/`RefundService`/`ReviewService`/`AdminService`、后端单测、Web 管理后台（订单列表/详情字段与列）、小程序（订单列表/详情/收银台/评价）、E2E、OpenAPI 注解与文档、`README.md`、本规格。若评审倾向最小改动，可按 Q2 备选保留旧字段名并在响应中文档化别名。

---

## 5. API 摘要（M3 新增与变更）

| 方法 | 路径 | 认证/幂等 | 说明 |
|---|---|---|---|
| `POST` | `/api/orders` | 登录买家 + 幂等键 | 立即下单（F3.1/F3.2）：校验商品上架/库存/收货信息/备注；生成唯一 `order_no`、`PENDING_PAY`、`expires_at`、商品快照；条件扣减库存并写 `ORDER_CREATE` 留痕；返回 201 `OrderResponse`（含 `expiresAt`、`remark`、`receiverAddress`、明细快照） |
| `GET` | `/api/orders`、`/api/orders/{orderNo}` | 登录买家 | 订单列表/详情：返回 `expiresAt`、`remark`、`abnormal`（买家侧仅展示是否异常或状态文案）、`payment` 摘要（`transactionId`/`paidAt`/`payChannel`/`status`，可空）、明细快照 |
| `POST` | `/api/orders/{orderNo}/pay` | 登录买家 + 幂等键 | 发起微信支付（F3.3）：校验本人/PENDING_PAY/未过期（过期 `409 ORDER_EXPIRED` 并惰性关单）；调用 JSAPI 获取 `prepay_id`，返回 `{ order, payParams }`；重复点击复用 `out_trade_no=order_no` 不重复扣款；dev mock 走内部回调同步成功 |
| `POST` | `/api/payments/wechat/notify` | 公开（微信验签，无 Bearer/幂等键） | 微信支付回调（F3.4）：验签/解密/金额与商户校验；`transaction_id` 唯一落 `payment`；`PENDING_PAY→PAID` 条件更新并累计销量；重复/乱序幂等返回成功应答；竞态/金额异常标记并告警（F3.5） |
| `GET` | `/api/admin/payments`（新增，Q10） | ADMIN（无幂等键） | 支付流水查询（US-3）：可按 `orderNo`、`transactionId`、`status`、`paidAt` 范围筛选；返回 `id`、`orderNo`、`transactionId`、`amountCents`、`payChannel`、`status`、`paidAt`、`createdAt`（`rawCallback` 默认不返回或仅详情返回）；可按订单号精确核对 |
| `GET` | `/api/admin/orders`（变更） | ADMIN | 订单列表新增筛选/展示：`abnormal` 异常标记、`expiresAt`、`remark`、`receiverAddress`、`paymentMethod`、物流预留字段；可支持 `abnormal=true` 过滤异常订单（见 Q5） |
| `POST` | `/api/orders/{orderNo}/cancel` | 登录买家 + 幂等键 | 保持：仅 `PENDING_PAY` 可取消，回补库存并写 `ORDER_CANCEL:{orderNo}`；与 `ORDER_TIMEOUT` 互斥幂等 |
| `POST` | `/api/orders/{orderNo}/confirm`、`/api/admin/orders/{orderNo}/ship`、退款/评价接口 | 保持 | M3 不改造业务规则；发货物流字段由 M4 填充 |

**错误码与错误契约（M3 涉及）**

- 沿用统一响应 `{ "error": { "code", "message", "fieldErrors"? } }` 与错误码：`INVALID_REQUEST`、`UNAUTHENTICATED`、`FORBIDDEN`、`NOT_FOUND`、`INVALID_STATE_TRANSITION`、`IDEMPOTENCY_KEY_REQUIRED`、`INVALID_IDEMPOTENCY_KEY`、`IDEMPOTENCY_KEY_REUSED`、`IDEMPOTENCY_IN_PROGRESS`、`INTERNAL_ERROR`。
- M3 新增业务错误码（建议）：
  - `409 ORDER_EXPIRED`：订单 `expires_at <= now`，禁止发起支付（触发/等待关单，`message`「订单已过期」）；
  - `502 PAY_GATEWAY_ERROR`：微信支付网关调用失败（网络/返回非成功/签名构造失败）；
  - `503 PAY_NOT_CONFIGURED`：生产环境缺少微信支付配置（`appid`/`mchid`/证书/APIv3 密钥/回调地址）；
  - 回调接口使用微信支付规定的应答体 `{ "code": "SUCCESS"|"FAIL", "message": "..." }`：成功/重复/乱序 `200 SUCCESS`，验签/解密/字段校验失败 `401 FAIL`，内部异常 `500 FAIL`（不返回应用统一错误结构，避免微信解析失败）。
- 下单字段错误键：`addressId`、`contactPhone`、`productId`、`quantity`、`remark`（超长）；支付错误：`paymentMethod`（非 `WECHAT`）等。

---

## 6. 现状差距（基于 M3 实施前的仓库实现）

| 能力 | 现状 | M3 目标/差距 |
|---|---|---|
| 单商品立即下单与快照 | 已实现 `POST /api/orders`（`addressId/productId/quantity/contactPhone`），锁商品快照、写 `order_items` 标题/图片/单价快照、`Math.multiplyExact` 计算总额、同步绑定手机号 | 新增 `remark`、`expires_at`、`updated_at`、异常标记列；字段命名按 Q2 迁移（`receiver_address`、`product_title`、`unit_price_cents`、`qty`、`subtotal_cents`）；响应返回 `expiresAt` 等新字段 |
| 库存原子扣减与防超卖 | 已实现 `ProductMapper.decreaseStock` 条件更新（`status='on' AND stock >= quantity`）+ 事务 + 行锁快照 + `stock_log`（`ORDER_CREATE`）；有单元测试（mock） | 保持实现并新增并发/集成测试验证（真实 MySQL 或多线程）与「受影响行数 0 回滚」用例；补充 F3.2 验收证据 |
| 微信支付发起 | 无微信支付集成；`POST /api/orders/{orderNo}/pay` 直接 `markPaid` 置 `PAID`（模拟支付）并累加销量 | 新增 `PayGateway` 抽象（真实 APIv3 JSAPI 实现 + dev mock 实现）、配置项与 `payParams` 返回；`pay` 不再直接置 `PAID`（mock 模式走内部回调）；过期校验与 `409 ORDER_EXPIRED`；`payment` 1:1 与重复点击防重复扣款 |
| 支付回调 | 无回调端点、无验签/解密、无 `payment` 表、无 `transaction_id` 唯一约束 | 新增 `payment` 表与 `PaymentMapper`、回调接口、平台证书验签、AES-GCM 解密、金额/商户校验、幂等入账、重复/乱序应答、内部异常重试语义 |
| 超时关单 | 无 `expires_at`、无定时任务（`MallApplication` 未启用 `@EnableScheduling`）、仅买家手动取消 | 新增 `expires_at`、`@EnableScheduling` + `OrderTimeoutScheduler`、批量条件关单、`ORDER_TIMEOUT` 库存回补留痕、可配置扫描间隔/批量大小；多实例/重复执行幂等 |
| 竞态与异常告警 | 无 | 新增 `abnormal_flag`/`abnormal_reason`、`PAID_AFTER_CANCELLED` 异常标记、结构化 ERROR 告警日志、运营端展示/过滤；`payment` 仍保留支付流水 |
| 运营支付流水核对（US-3） | 无 `payment` 表与运营支付查询接口；运营仅能看订单列表 | 新增 `GET /api/admin/payments` 与订单异常/支付信息展示；`payment` 唯一流水可逐笔核对 |
| 既有支付相关的测试 | `OrderServiceTest` 覆盖 mock `markPaid` 直接支付、付款后销量、退款回补；E2E GC-10/GC-11 等依赖 `/pay` 后立即 `PAID` | 更新单测为 `PayGateway`/`PaymentService` 抽象（保留 dev mock 路径使 E2E 仍成立）；新增回调验签/幂等、过期关单、竞态异常、并发扣减测试；同步 E2E 与 OpenAPI 文档 |
| 订单视图/前端/小程序 | 使用 `productName`、`priceCents`、`quantity`、`shippingAddress`；收银台 `pay` 直接调用后提示支付成功并跳转 | 按 Q2 结论同步类型、文案与字段；收银台在真实模式需 `wx.requestPayment(payParams)` 并在支付完成后轮询/查询订单状态；dev mock 保持兼容行为 |

---

## 7. 验收映射与测试计划

| 编号 | 场景 | 验证方式 |
|---|---|---|
| TC-M3-01 | 下单成功：状态/`order_no` 唯一/`expiresAt`/金额/快照字段/`ORDER_CREATE` 日志 | `OrderServiceTest` + 接口冒烟 |
| TC-M3-02 | 下架/售罄/库存不足/收货信息缺失拒绝且无副作用 | `OrderServiceTest` + 冒烟 |
| TC-M3-03 | 并发防超卖：条件更新影响 0 行回滚、库存不为负、日志连续 | 多线程服务测试或 MySQL 集成测试 + 并发冒烟脚本 |
| TC-M3-04 | 同 `Idempotency-Key` 重放不重复建单/扣库存/写日志 | 现有 `IdempotencyFilterTest` + 冒烟 |
| TC-M3-05 | 发起支付返回 `payParams`、`out_trade_no=orderNo`、真实模式订单保持 `PENDING_PAY` | `PaymentServiceTest` + mock 冒烟 |
| TC-M3-06 | 重复点击支付不重复扣款/不重复 `payment`；过期返回 `409 ORDER_EXPIRED` 并关闭订单 | `PaymentServiceTest` + 冒烟 |
| TC-M3-07 | 回调验签失败/解密失败/金额或商户不一致拒绝（401/异常标记） | `WechatPayNotifyServiceTest`（固定测试密钥/证书替身） |
| TC-M3-08 | 回调成功写入唯一 `payment`、订单 `PENDING_PAY→PAID`、销量仅一次 | `WechatPayNotifyServiceTest` + 冒烟 |
| TC-M3-09 | 重复回调/乱序回调返回成功且不改状态、不重复销量/库存 | 同上 |
| TC-M3-10 | 超时关单：`expires_at <= now` 条件取消、回补库存、`ORDER_TIMEOUT` 日志、重复扫描幂等 | `OrderTimeoutSchedulerTest` + 冒烟（配置秒级过期） |
| TC-M3-11 | 竞态：关单后支付回调 → 保留 `payment`、标记异常并告警；支付回调后关单 → 不取消 | `WechatPayNotifyServiceTest` / 并发测试 + 冒烟 |
| TC-M3-12 | dev mock 支付同步成功且 `GET /api/orders/{orderNo}` 返回 `PAID` 与 `payment`；既有 E2E GC-10～GC-13 兼容 | `OrderServiceTest` + 现有 E2E（按纪律手动执行时） |
| TC-M3-13 | 支付流水查询与内容核对（ADMIN 可查、买家/匿名 401/403；重复 transaction_id 唯一） | 冒烟 + 单测 |
| TC-M3-14 | 命名迁移后 Web 后台/小程序/E2E/OpenAPI 文档一致，无旧字段残留 | `npm run check`、`frontend build`、`mvn test`、`/v3/api-docs` 冒烟、`grep` 检查 |

> 持久验证纪律：`mvn test`、`frontend build`、`npm run check`、数据库/curl 冒烟为门禁；浏览器 E2E 仅在用户明确要求时执行。无真实微信支付沙箱/商户号环境时，真实网关调用以 `PayGateway` 接口替身/测试证书单元测试覆盖，dev 以 mock 模式验收，并在 change 的 `design.md` 记录替代验证。

---

## 8. 未决问题（Q1～Q10 已确认，按推荐方案批准并实施）

| 编号 | 问题 | 推荐方案 | 备选 / 影响 |
|---|---|---|---|
| Q1 | 微信支付如何落地（真实/沙箱/本地 mock）与凭证管理？ | 定义 `PayGateway` 接口：`WechatPayGateway` 实现微信支付 APIv3 JSAPI（下单、RSA 签名、回调验签与 AES-256-GCM 解密）；dev 默认 `app.pay.mock=true` 使用 `MockPayGateway`（不访问网络、走同一内部回调处理逻辑），prod 默认 `false` 必须配置真实参数并校验配置完整性（缺失返回 `503 PAY_NOT_CONFIGURED`）。凭证全部由环境变量注入：`WXPAY_APPID`（复用/独立于登录 `WECHAT_APPID`，需确认是否同一小程序）、`WXPAY_MCHID`、`WXPAY_API_V3_KEY`、`WXPAY_CERT_SERIAL`、`WXPAY_PRIVATE_KEY`（PKCS#8/PEM 路径或内容）、`WXPAY_PLATFORM_CERT`（或平台证书下载/序列号校验策略）、`WXPAY_NOTIFY_URL`；密钥/证书不落库不入日志 | 若必须接入真实沙箱联调：需提供商户号/沙箱或正式 APIv3 凭证、证书、可公网访问的 `notify_url`；无凭证环境只能用 mock + 单测替身验收。若平台证书采用自动下载，需实现证书轮换缓存与网络依赖，复杂度更高 |
| Q2 | 字段命名与类型：M3 概要使用 `total_amount`/`unit_price`/`amount`（分）与 `product_title`/`qty`/`subtotal`/`receiver_address`，现仓库为 `*_cents`、`product_name`/`price_cents`/`quantity`/`shipping_address`，如何统一？ | 按 M2 先例**语义迁移到 M3 目标命名，金额字段保留平台 `*_cents` 前缀**：`orders` 保留 `total_amount_cents`，`shipping_address` 重命名为 `receiver_address`（API `receiverAddress`）；`order_items` 重命名为 `product_title`/`unit_price_cents`/`qty` 并新增 `subtotal_cents`（API `productTitle`/`unitPriceCents`/`qty`/`subtotalCents`）；`payment.amount_cents` 对应概要 `amount`；`schema.sql`、迁移脚本、Web 后台、小程序、后端单测、E2E、OpenAPI 与本规格同步更新；接口破坏性字段变更在本 change 内一次完成 | 最小改动方案：保留 `shipping_address`/`product_name`/`price_cents`/`quantity` 与 API 旧名，仅新增 `remark`/`expires_at`/`subtotal_cents`/`payment` 等字段并在文档标注映射；改动面小、与 M3 术语长期不一致。若需兼容旧客户端：可返回旧字段别名（额外响应字段），但需维护双字段与测试 |
| Q3 | 收货信息入口：M3 模型说「收货信息内嵌于订单，MVP 不做独立地址簿」，但 M1 已实现地址簿与 `addressId + contactPhone` | **保留现有地址簿接口作为录入便利，下单请求保持 `{ addressId, productId, quantity, contactPhone, remark? }`**；订单落库时冗余内嵌 `receiver_name`/`receiver_phone`/`receiver_address` 快照（与 M3「收货信息内嵌于订单」一致），不依赖地址簿后续存续；不删除地址簿或迁移历史地址 | 若严格按「无地址簿」：下单请求改为直接传 `{ receiverName, receiverPhone, receiverAddress, remark?, productId, quantity }`（或同时支持），需改造小程序确认订单页、E2E、后端校验与 M1 地址模块定位；地址簿可保留为可选前置工具，但本 change 需明确弃用或并存策略 |
| Q4 | 支付接口形态、dev mock 行为与过期处理 | **扩展现有 `POST /api/orders/{orderNo}/pay`**：返回 `{ order, payParams }`（真实模式订单保持 `PENDING_PAY` 待回调；dev mock 模式在同一请求内模拟成功回调推进 `PAID`，保持现有 E2E/小程序行为）；请求体保持 `{ paymentMethod: "WECHAT" }`；`out_trade_no = order_no` 防重复扣款；`now >= expires_at` 返回 `409 ORDER_EXPIRED` 并惰性执行关单/回补库存；小程序收银台在真实模式调用 `wx.requestPayment(payParams)` 后查询订单状态 | 备选：新增 `POST /api/payments/prepay`（返回 `payParams`）而旧 `/pay` 仅保留 dev mock/兼容，接口更清晰但需并行维护两套入口与 E2E/文档；或真实模式下 `/pay` 也同步等待回调（长轮询/阻塞，不推荐） |
| Q5 | 关单与支付回调竞态的异常标记与订单状态 | 新增 `orders.abnormal_flag TINYINT DEFAULT 0` 与 `abnormal_reason VARCHAR(255)`；回调先入账 `payment`（`transaction_id` 唯一、保留 `raw_callback`），若订单已 `CANCELLED` 则置 `abnormal_flag=1`、`abnormal_reason='PAID_AFTER_CANCELLED'`，**订单状态保留 `CANCELLED` 并等待人工/后续流程处理退款或补发**（禁止自动改 `PAID` 造成重复发货风险），同时输出结构化 `ERROR` 告警日志；运营订单列表展示异常标记并支持 `abnormal=true` 筛选；金额/商户不一致时置 `abnormal_reason='PAYMENT_MISMATCH'`（`payment.status='EXCEPTION'`）并告警 | 备选 A：将订单重新推进为 `PAID` 并标记异常（以微信结果为准直接可发货/退款，但需处理已回补库存导致超卖与运营误发货风险）；备选 B：独立 `order_anomaly` 表 + 告警任务（可扩展但增加表与层级，YAGNI）；告警渠道可选后续接入企业微信/邮件 |
| Q6 | `payment` 1:1 约束与预支付/尝试记录 | `payment` **只记录入账结果**（支付成功回调/异常入账时写入），以 `UNIQUE(order_no)` 与 `UNIQUE(transaction_id)` 保证订单 1:1 与回调幂等；`prepay` 重复调用不创建 `payment` 行，也不写每笔预下单尝试；不建 `payment_attempt` 表 | 若需每次预下单/关单/失败尝试审计：新增 `payment_attempt`（`out_trade_no`、`prepay_id`、请求响应摘要、状态、时间），与 `payment` 分离；增加写入与留存策略，可作为后续迭代 |
| Q7 | 退款与 `payment` 流水的联动 | M3 **不接入微信支付退款 API**，保留现有退款申请/运营同意（回补库存、写 `REFUND_APPROVED` 日志）行为不变；运营同意退款时将对应 `payment.status` 由 `SUCCESS` 更新为 `REFUNDED`（若存在流水；Mock 模式同样适用），便于 US-3 核对；不改变退款接口与状态机 | 若需 M3 同步实现微信原路退款：需增加 `POST /api/orders/{orderNo}/refunds` 调用微信退款 API、退款回调/查询、`refunds` 表关联 `refund_id` 与状态回写、失败重试；显著超出 M3 Out-of-Scope 边界 |
| Q8 | 超时关单扫描策略与多实例安全 | Spring `@Scheduled(fixedDelayString="${app.order.close-scan-interval-ms:60000}")` + `@EnableScheduling`，每批 `app.order.close-batch-size`（默认 100）查询 `status='PENDING_PAY' AND expires_at <= now`，逐单条件更新 + 同事务回补库存与 `ORDER_TIMEOUT` 留痕；条件更新保证多实例/重复扫描幂等；`app.order.expire-minutes` 默认 30；不引入 Redis 延迟队列/消息队列/独立调度中心 | 备选：延迟消息/定时任务平台/Redis ZSet 精确到秒关单，实时性更好但引入外部中间件与一致性复杂度；若多实例且希望单实例执行可加 ShedLock 等分布式锁（当前条件更新已足够避免双关单/双回补，仅可能重复查询） |
| Q9 | 回调验签、金额校验与原始报文处理细节 | 严格按微信支付 APIv3：校验时间戳窗口（±5 分钟）与 `Wechatpay-Signature`（平台证书 RSA-SHA256），校验 `Wechatpay-Serial` 与本地平台证书匹配；AES-256-GCM 解密 `resource`；校验 `trade_state=SUCCESS`、`mchid`/`appid`、`out_trade_no` 存在且金额 `amount.total == orders.total_amount_cents`、币种 `CNY`；成功/重复/乱序返回 `200 {code:SUCCESS,message:成功}`，验签/解密失败 `401 {code:FAIL,message:...}`，内部异常 `500 {code:FAIL,message:...}`；`raw_callback` 保存原始 JSON（应用层限制 ≤64KB，超限截断并记录告警）；日志不输出 APIv3 密钥、私钥、完整敏感信息 | 若采用微信支付平台证书自动下载/轮换：需定时刷新与双证书并存校验，增加网络依赖；若简化：只支持手动配置平台证书并由运维在轮换时更新（推荐 M3 采用手动/配置注入 + 启动校验，自动轮换留后续迭代） |
| Q10 | 回调端点路径、鉴权/幂等/OpenAPI 兼容与运营支付查询接口 | 回调路径采用 **`/api/payments/wechat/notify`**：在 `SecurityConfig` 与 `JwtAuthenticationFilter.isPublicRequest` 放行（仅 POST 该精确路径，GET/其他方法仍按既有规则处理或 404/405），`IdempotencyFilter` 不要求也不需要 `Idempotency-Key`（回调非买家 JWT 请求，过滤器天然不处理，但需确认无 Bearer 时放行）；`OpenApiConfig` 对该路径不注入 `bearerAuth`/`Idempotency-Key`；新增 `GET /api/admin/payments`（ADMIN、无幂等键、支持 `orderNo`/`transactionId`/`status` 筛选，列表不返回 `rawCallback`，可提供按 `id` 或 `transactionId` 的详情返回脱敏摘要）；运营订单接口增加 `abnormal` 字段与 `abnormal=true` 筛选 | 备选：回调路径放 `/internal/payments/wechat/notify`（非 `/api`，减少过滤器例外但与现有 `/api/**` 文档/网关约定不一致，需额外公开路径配置）；支付流水查询可分页/导出 CSV（当前 MVP 列表足够，数据量大后再加分页） |

---

## 9. 非功能与安全要求

- **金额与时间**：所有金额存储/传输为整数分（`*_cents`），下单计算使用 `Math.multiplyExact` 且禁止浮点；时间统一服务端 `Clock(Asia/Shanghai)` 记录 UTC+8，响应 ISO 8601 带 `+08:00`，不接受客户端传入时间字段。
- **支付安全**：回调必须完成签名验证、时间戳窗口、平台证书序列号校验与 AES-256-GCM 解密后才允许入账；`mchid`/`appid`/`out_trade_no`/金额/币种必须与本地订单严格一致；验签失败不写库、不泄露密钥/证书/堆栈/客户端输入；`WXPAY_*` 凭证仅来自环境变量，不进代码库/数据库/日志；私钥文件权限最小化；生产 `notify_url` 必须 HTTPS。
- **幂等与并发**：下单幂等重放不重复扣库存/写日志；支付发起重复点击不重复扣款；回调以 `transaction_id` 唯一约束幂等、重复/乱序安全；超时关单与取消、支付回调通过条件更新互斥；`payment` 唯一约束为最终防线；任何失败路径不得留下半条订单/库存/流水记录。
- **一致性与可追溯**：`stock_log` 对下单、取消、超时、退款全部留痕且前后值连续；`payment.raw_callback` 保留原始回调报文用于对账；异常订单（竞态迟到支付、金额/商户不一致）必须被标记并告警，禁止静默丢单或重复发货；运营可逐笔核对支付流水。
- **观测与日志**：支付发起失败、验签失败、入账冲突、超时关单、竞态异常使用结构化日志（含 `orderNo`/`transactionId`/错误码，不含密钥与完整敏感信息）；沿用仓库日志规范，不打印完整 `contactPhone` 以外的敏感凭证。
- **兼容性与文档**：命名迁移（Q2）与 `/pay` 响应扩展（Q4）为契约变更，须在一次实施 change 中同步后端、Web 后台、小程序、E2E、OpenAPI 文档、`README.md`、本规格与生产 DDL 说明；`/api/**` 既有鉴权、幂等与错误契约规则保持不变。

---

## 10. 实施阶段（已按序实施，任务清单见 `openspec/changes/add-m3-order-payment/tasks.md`）

1. **数据层与配置**：`schema.sql` 迁移 `orders`（`receiver_address`、`remark`、`expires_at`、`shipping_company`、`shipping_no`、`updated_at`、`abnormal_flag`、`abnormal_reason`、索引 `(status, expires_at)`）、`order_items`（`product_title`、`unit_price_cents`、`qty`、`subtotal_cents`、索引）；新建 `payment` 表与唯一约束；实体/Mapper/DTO 同步；`application.yml`/`application-dev.yml`/`application-prod.yml` 增加 `app.order.expire-minutes`、`close-scan-interval-ms`、`close-batch-size`、`app.pay.*`（`mock`、`notify-url` 等）与 `wxpay.*` 配置；`MallApplication` 启用 `@EnableScheduling`；记录生产 DDL 与回填。
2. **下单与防超卖增强**：`OrderService.create` 增加 `remark`、`expires_at`、`subtotal_cents` 与命名迁移，保持条件扣减与 `stock_log`；`OrderResponse`/`OrderItemResponse`/`ProductSnapshot` 等 DTO 与查询联表更新；补 `OrderServiceTest` 下单校验、过期时间、快照与留痕用例。
3. **支付网关与发起支付（F3.3）**：定义 `PayGateway`/`PayParams`/`PayResponse` 与配置属性；实现 `WechatPayGateway`（APIv3 JSAPI 下单 + RSA-SHA256 签名 + 证书/私钥加载校验）与 `MockPayGateway`（dev 默认，内部走回调处理）；`OrderService.pay` 改为校验订单/过期（`409 ORDER_EXPIRED` + 惰性关单）→ 调用网关 → 返回 `{ order, payParams }`；mock 模式同步成功；补 `PaymentServiceTest`/`WechatPayGatewayTest`（HTTP 客户端替身）。
4. **支付回调与流水（F3.4）**：新建 `Payment` 实体/`PaymentMapper`/`PaymentService`/`WechatPayNotifyService`/`WechatPayNotifyController`（`POST /api/payments/wechat/notify`）；实现验签、时间戳/序列号校验、AES-256-GCM 解密、商户/应用/订单/金额校验、`payment` 唯一落库、`PENDING_PAY→PAID` 条件更新与销量累计、重复/乱序幂等应答、冲突/异常标记与告警；`PaymentController`/`AdminController` 新增 `GET /api/admin/payments`；`SecurityConfig`/`JwtAuthenticationFilter`/`OpenApiConfig` 放行与标注回调路径；补回调相关单测（固定测试密钥/证书/密文）。
5. **超时关单与竞态（F3.5）**：实现 `OrderTimeoutScheduler`（`@Scheduled` 固定延迟 + 批量条件扫描 + 逐单条件取消 + 同事务回补库存并写 `ORDER_TIMEOUT:{orderNo}` 留痕 + 单笔失败隔离 + 并发/多实例幂等）；竞态时回调保留 `payment`、标记 `abnormal_flag`/`abnormal_reason`、输出告警日志、运营订单列表展示与 `abnormal=true` 筛选；补 `OrderTimeoutSchedulerTest` 与竞态用例。
6. **客户端、测试与文档**：同步 Web 管理后台（订单列表/详情字段与列、支付流水页/展示、异常标记与筛选、运费/物流预留列不填）、小程序（确认订单备注/`expiresAt`、收银台 `wx.requestPayment(payParams)` + 支付结果轮询/查询、订单字段命名、过期提示）、后端全部受影响单测与 E2E（类型/请求体/断言/支付 mock 兼容）、OpenAPI 注解与 `/v3/api-docs` 冒烟；更新 `README.md`（M3 接口/配置/生产 DDL/回填/回调地址与验签说明）、`docs/specs/m3-order-payment.md` 变更记录；重置 `mall_dev` 干净种子并完成 curl/mysql 冒烟与清理。

---

## 11. 参考文档

- `docs/specs/platform-conventions-migration.md`：平台全局约定与目标形态
- `openspec/changes/refactor-platform-conventions/specs/platform/spec.md`：GC-01～GC-18 平台规格（金额、时间、幂等、订单、角色、管理后台）
- `docs/specs/m1-identity-user.md`：M1 身份与用户模块（地址簿、手机号校验与脱敏、上传与公开路径基线）
- `docs/specs/m2-product-inventory.md`：M2 商品与库存模块（商品快照、库存原子扣减、`stock_log` 留痕、低库存/售罄）
- `docs/specs/auth-module.md`：认证、角色权限、幂等与安全边界
- 微信支付 APIv3 文档：JSAPI 下单、调起支付签名、支付结果通知验签与解密（实施时按官方最新文档核对字段与证书策略）
- `README.md`：现有接口清单、启动方式与运行约定

---

## 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v0.1 | 2026-12-31 | 首版草案：定义 M3 订单与支付模块边界（In/Out Scope）、US-1～US-3、F3.1～F3.5 验收原文与规格细则、目标数据模型与迁移映射（`orders`/`order_items`/`payment`）、API 摘要与错误码、现状差距、TC-M3-01～TC-M3-14 测试计划、未决问题 Q1～Q10 与推荐默认方案、非功能安全要求与实施阶段 |
| v0.2 | 2026-12-31 | 已批准并实施：确认 Q1～Q10 推荐方案（`PayGateway` + `WechatPayGateway`/`MockPayGateway`；字段语义迁移 `receiver_address`/`product_title`/`unit_price_cents`/`qty`/`subtotal_cents`；`/pay` 返回 `{ order, payParams }` 且 dev mock 同步 `PAID`；`abnormal_flag`/`abnormal_reason` 异常标记；`payment` 1:1 入账流水；退款同意置 `payment.status=REFUNDED`；`@Scheduled` 超时关单；回调验签/解密/金额校验；回调端点 `/api/payments/wechat/notify` 与 `GET /api/admin/payments`）。落地内容：`schema.sql` 与实体/Mapper/DTO 迁移、`OrderService`/`RefundService` 改造、`PaymentService`/`PaymentConfirmationService`/`OrderTimeoutService`/`OrderTimeoutScheduler`、`WechatPayGateway`/`MockPayGateway`/`WechatPayNotifyController`/`WechatPayNotifyService`/`WechatPayCrypto`/`WechatPaySignatureVerifier`、安全/JWT/幂等/OpenAPI 放行回调、`AdminController` 支付流水与异常筛选、后端全部单测（含新增支付/回调/超时/网关测试）、Web 管理后台（订单新字段/异常标记与筛选/支付流水标签页）、小程序（备注/过期时间/字段改名/`wx.requestPayment` + 轮询/mock 兼容）、E2E 同步与 `README.md` 接口/配置/生产 DDL 文档 |
