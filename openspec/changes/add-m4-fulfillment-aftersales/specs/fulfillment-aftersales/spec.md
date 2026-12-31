# fulfillment-aftersales Specification

## ADDED Requirements

### Requirement: 运营订单看板与详情（F4.1）

系统 MUST 提供 `GET /api/admin/orders`（ADMIN），返回统一成功封套 `{ "code": "OK", "message": "success", "data": { items, total, page, size } }`；`status` 缺省为 `PAID`、`ALL` 表示不筛选状态、其它非法值 MUST 返回 `400 INVALID_REQUEST` 且 `fieldErrors.status`；`page`/`size` 默认 1/20，`size > 50` MUST 钳制为 50，`page < 1` 或 `size < 1` MUST 返回 400 `fieldErrors`；结果 MUST 按 `created_at DESC, id DESC` 排序并脱敏收货手机号；保留 `abnormal` 异常筛选。系统 MUST 提供 `GET /api/admin/orders/{orderNo}` 查看单笔详情，不存在返回 `404 NOT_FOUND`。

#### Scenario: 默认返回待发货订单分页封套

- **WHEN** 运营请求 `GET /api/admin/orders` 且不传 `status`/`page`/`size`
- **THEN** 返回 `200`，封套 `data` 含 `items`、`total`、`page=1`、`size=20`，且仅包含 `status=PAID` 的订单并按 `createdAt DESC, id DESC` 排序

#### Scenario: ALL 与非法参数

- **WHEN** 运营请求 `GET /api/admin/orders?status=ALL&page=1&size=100`
- **THEN** 返回 `200`，不按状态筛选且响应 `data.size=50`、`page=1`
- **AND** 当 `status=UNKNOWN` 或 `page=0` 时返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指出 `status`/`page`

#### Scenario: 查看单笔订单详情

- **WHEN** 运营请求 `GET /api/admin/orders/{orderNo}` 且订单存在/不存在
- **THEN** 存在时返回 `200` 订单详情（含明细、收货信息脱敏与支付/退款摘要），不存在时返回 `404 NOT_FOUND`

### Requirement: 订单发货与幂等（F4.2）

系统 MUST 提供 `POST /api/admin/orders/{orderNo}/ship`（ADMIN + `Idempotency-Key`），请求体 `{ shippingCompany, shippingNo }` 均必填、去空白后长度 1–64，非法或未知字段 MUST 返回 `400 INVALID_REQUEST` 并给出 `fieldErrors` 且无副作用。仅 `PAID` 订单可条件更新为 `SHIPPED` 并写入 `shipping_company`、`shipping_no`、`shipped_at`；对已 `SHIPPED` 且物流信息完全相同的重复提交 MUST 幂等返回 `200`（不覆盖、不刷新 `shippedAt`、不重复写审计与事件）；物流不同或订单非 `PAID` MUST 返回 `409 INVALID_STATE_TRANSITION`。发货成功 MUST 在同一事务写入 `ORDER_SHIP` 审计与 `ORDER_SHIPPED:{orderNo}` 漏斗事件。

#### Scenario: 发货成功写入物流并留痕

- **WHEN** 运营对 `PAID` 订单提交 `{ "shippingCompany": " 顺丰 ", "shippingNo": " SF123 " }`
- **THEN** 返回 `200`，订单 `status=SHIPPED`、`shippingCompany=顺丰`、`shippingNo=SF123`、`shippedAt` 非空
- **AND** 写入一条 `ORDER_SHIP` 审计（targetType=`ORDER`、targetId=订单 id、before/after 状态与物流）与一条 `ORDER_SHIPPED:{orderNo}` 漏斗事件

#### Scenario: 相同物流幂等与不同物流冲突

- **WHEN** 对已 `SHIPPED` 且物流相同的订单重复调用发货
- **THEN** 返回 `200`，`shippedAt` 不变，不新增审计与漏斗事件
- **AND** 若提交不同物流或订单为 `PENDING_PAY` 等非 `PAID` 状态，返回 `409 INVALID_STATE_TRANSITION` 且订单不变

#### Scenario: 物流字段校验失败无副作用

- **WHEN** 运营提交空字符串、超长（>64）物流字段或包含未知字段
- **THEN** 返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指向 `shippingCompany`/`shippingNo`，订单保持原状态且不写审计/事件

### Requirement: 买家订单越权隔离（F4.3）

买家订单详情与子资源（支付、取消、确认收货、退款申请/列表）MUST 统一执行本人校验：订单不存在返回 `404 NOT_FOUND`，订单存在但 `user_id` 非当前登录用户 MUST 返回 `403 FORBIDDEN` 且响应不包含任何订单/支付/退款字段；同一订单仅本人可操作。

#### Scenario: 越权访问他人订单返回403

- **WHEN** 买家 B 请求买家 A 的 `GET /api/orders/{orderNo}`，或对其调用支付、取消、确认收货、退款申请/退款列表接口
- **THEN** 均返回 `403 FORBIDDEN`，响应仅含错误封套，不泄露订单号之外的任何订单字段
- **AND** 不存在的订单号返回 `404 NOT_FOUND`

### Requirement: 退款状态与申请（F4.4）

退款单 MUST 仅使用五态 `PENDING/REFUNDING/REFUNDED/REJECTED/FAILED`，同一订单最多一个活动退款（`PENDING/REFUNDING/FAILED`）并由生成列唯一约束兜底，`REFUNDED`/`REJECTED` 历史不阻止重新申请。买家申请 MUST 仅允许本人 `PAID`/`SHIPPED` 订单，校验 `reason` 1–255、`description` ≤1000，记录 `pre_refund_order_status` 并将订单条件更新为 `REFUNDING`；已有活动退款或状态不符 MUST 返回 `409`。

#### Scenario: 申请退款占用订单并记录申请前状态

- **WHEN** 买家对本人 `PAID`（或 `SHIPPED`）订单提交 `{ "reason": "不想要了", "description": "..." }`
- **THEN** 返回 `201`，退款单 `status=PENDING`、`amountCents=订单总额`、`preRefundOrderStatus=PAID`（或 `SHIPPED`）、`retryCount=0`，订单 `status=REFUNDING`
- **AND** 订单已有活动退款或非 `PAID/SHIPPED` 时返回 `409` 且不产生新退款单

### Requirement: 退款审核同意与结算（F4.4）

运营同意 `POST /api/admin/refunds/{refundNo}/approve` MUST 分两阶段：事务 A 条件更新 `PENDING→REFUNDING` 并写 `REFUND_APPROVE` 审计；事务 B 调用退款网关并回写结果。仅网关返回 `SUCCESS` 或微信回调成功 MUST 将退款单置 `REFUNDED`、订单置 `REFUNDED`、`payment.status=REFUNDED`；仅当 `pre_refund_order_status=PAID` 时 MUST 回补库存并写 `stock_log`（`reason=REFUND_APPROVED:{refundNo}`、`operator_id=NULL`），`SHIPPED` 不回补；重复结算 MUST 幂等。

#### Scenario: 同意退款成功结算并回补库存

- **WHEN** 运营对 `PENDING` 退款单调用同意且网关返回 `SUCCESS`
- **THEN** 返回 `200 RefundResponse`（`status=REFUNDED`、`wxRefundId`、`refundedAt` 非空），订单 `status=REFUNDED`、`payment.status=REFUNDED`
- **AND** `preRefundOrderStatus=PAID` 时按订单明细回补库存并写一条 `REFUND_APPROVED:{refundNo}` 的 `stock_log`（`operator_id=NULL`）；为 `SHIPPED` 时不回补
- **AND** 重复回调或重复结算幂等，不重复回补库存

### Requirement: 退款网关失败与人工重试（F4.4）

审核同意时网关失败或异常 MUST 保持退款单 `REFUNDING` 并记录 `fail_code`/`fail_reason`（缺配置为 `PAY_NOT_CONFIGURED`）、输出 `ALERT type=REFUND_FAILED`，接口仍返回 `200 RefundResponse` 而非 5xx。人工重试 `POST /api/admin/refunds/{refundNo}/retry` MUST 先调用网关查询：已 `SUCCESS` 则幂等结算；否则以同一 `out_refund_no=refundNo` 重新提交并回写结果，同时递增 `retry_count`；仅 `REFUNDING` 且存在失败原因或 `FAILED` 可重试，否则返回 `409`。

#### Scenario: 审核网关失败保持处理中并可重试

- **WHEN** 运营同意退款但网关返回失败（如 HTTP 500 或 `mock-refund-failure=true`）
- **THEN** 接口返回 `200 RefundResponse`（`status=REFUNDING`、`failCode`/`failReason` 非空），不返回 5xx，订单保持 `REFUNDING`，输出 `ALERT type=REFUND_FAILED`
- **AND** 运营重试时网关查询返回 `SUCCESS` 则直接幂等结算；查询未成功则以同一 `out_refund_no` 重提并按结果结算或继续保持失败可重试，`retryCount` 递增
- **AND** 对 `PENDING`、无失败原因的 `REFUNDING`、`REFUNDED`、`REJECTED` 调用重试返回 `409`，退款单不存在返回 `404`

### Requirement: 退款驳回与重新申请（F4.4）

运营驳回 `POST /api/admin/refunds/{refundNo}/reject` 请求体 `{ rejectReason }` MUST 必填去空白后 1–500，非法返回 `400 fieldErrors.rejectReason`；仅 `PENDING` 退款单可驳回，否则 `409`。驳回 MUST 将退款单置 `REJECTED` 并写 `reject_reason/operator_id/reviewed_at`，订单条件回滚 `REFUNDING→pre_refund_order_status`，并写 `REFUND_REJECT` 审计；历史记录 MUST 保留且买家可再次申请。

#### Scenario: 驳回退款回滚订单并允许重新申请

- **WHEN** 运营对 `PENDING` 退款单提交 `{ "rejectReason": " 超出售后时效 " }`
- **THEN** 返回 `200`，退款单 `status=REJECTED`、`rejectReason=超出售后时效`、`operatorId`/`reviewedAt` 非空，订单从 `REFUNDING` 回滚为 `preRefundOrderStatus`，写 `REFUND_REJECT` 审计
- **AND** 理由缺失/全空白/超过 500 或退款单非 `PENDING` 时返回 `400`/`409` 且无状态变化
- **AND** 买家可再次申请退款，历史 `REJECTED` 记录保留

### Requirement: 退款网关抽象与实现（F4.5）

系统 MUST 抽象 `RefundGateway`（申请与查询）并提供真实 `WechatRefundGateway` 与 dev/test `MockRefundGateway`：真实实现按 APIv3 调用退款申请/查询并将结果映射为 `SUCCESS`/`PROCESSING`/`FAILED`，配置缺失或异常 MUST 返回 `FAILED`（缺配置 `fail_code=PAY_NOT_CONFIGURED`）而不抛 5xx；mock 实现同步成功且 `refund_id` 以 `MOCK-` 开头，`app.pay.mock-refund-failure=true` 时返回失败。

#### Scenario: mock 退款成功与失败模拟

- **WHEN** dev 环境 `app.pay.mock=true` 且审核同意退款
- **THEN** 调用 mock 网关同步返回 `SUCCESS`，退款单 `wxRefundId` 以 `MOCK-` 开头并完成结算
- **AND** 当 `app.pay.mock-refund-failure=true` 时返回失败结果，退款单保持 `REFUNDING` 并记录 `failCode`/`failReason`

#### Scenario: 真实网关配置缺失

- **WHEN** `app.pay.mock=false` 且微信支付退款相关配置不完整
- **THEN** 网关返回失败结果 `failCode=PAY_NOT_CONFIGURED`，审核同意接口返回 `200 RefundResponse`（`status=REFUNDING`）且输出 `ALERT type=REFUND_FAILED`

### Requirement: 微信退款结果回调端点（F4.5）

系统 MUST 提供公开回调端点 `POST /api/refunds/wechat/notify`，无需 Bearer 与 `Idempotency-Key`，并在 Security/JWT/OpenAPI 中精确放行与免标注。回调 MUST 使用 `Wechatpay-*` 请求头完成平台验签与 AES-256-GCM 解密；验签失败、报文非法、解密失败、商户号或 appid 不符、缺少 `out_refund_no` MUST 返回 `401 { "code": "FAIL" }` 且不写库；内部异常返回 `500 { "code": "FAIL" }`；其余处理完成一律返回 `200 { "code": "SUCCESS", "message": "成功" }`。

#### Scenario: 回调验签失败返回401

- **WHEN** 微信请求回调端点但签名错误、报文非法或密文无法解密
- **THEN** 返回 `401` 且响应体 `code=FAIL`，不修改退款单、订单、支付或库存
- **AND** 该端点在 OpenAPI 中不标注 `bearerAuth` 与 `Idempotency-Key`，无令牌请求可到达控制器

#### Scenario: 内部异常返回500

- **WHEN** 验签解密通过但处理过程抛出未预期异常
- **THEN** 返回 `500` 且响应体 `code=FAIL`，便于微信重试

### Requirement: 退款回调事件处理（F4.5）

回调通过验签解密后 MUST 按 `out_refund_no` 定位退款单；退款单不存在 MUST 应答 `200` 且无副作用；`out_trade_no`、`amount.refund` 或 `amount.total` 与本地不一致 MUST 输出 `ALERT type=PAYMENT_ABNORMAL`（`reason=REFUND_NOTIFY_*`）并应答 `200` 而不篡改资金状态。`REFUND.SUCCESS`（或 `refund_status=SUCCESS`）MUST 幂等结算；`REFUND.ABNORMAL`/`REFUND.CLOSED` MUST 为 `REFUNDING`/`FAILED` 退款单记录失败并告警；其它事件应答 `200` 无副作用。

#### Scenario: 退款成功回调幂等结算

- **WHEN** 验签解密通过且商户、订单号、退款金额、订单总额均一致，事件为 `REFUND.SUCCESS`
- **THEN** 返回 `200 { "code": "SUCCESS", "message": "成功" }`，退款单置 `REFUNDED`（写 `wxRefundId`/`refundedAt`）、订单置 `REFUNDED`、`payment.status=REFUNDED`，并按 `pre_refund_order_status` 规则回补库存
- **AND** 重复投递同一成功通知幂等，不重复回补库存

#### Scenario: 退款异常或关闭回调记录失败

- **WHEN** 回调事件为 `REFUND.ABNORMAL` 或 `REFUND.CLOSED`（或对应状态）
- **THEN** 返回 `200 SUCCESS`，处于 `REFUNDING`/`FAILED` 的退款单保持 `REFUNDING` 并记录 `failCode`/`failReason`，输出 `ALERT type=REFUND_FAILED`，不置为 `REFUNDED`
- **AND** 金额、订单号或总额不一致时仅输出 `ALERT type=PAYMENT_ABNORMAL reason=REFUND_NOTIFY_*` 并返回 `200`，本地状态不变
