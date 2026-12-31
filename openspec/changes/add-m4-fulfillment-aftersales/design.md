# Design

## 1. 总体方案

按已批准 `docs/specs/m4-m5-fulfillment-aftersales-observability.md`（v0.2）Q1～Q8/Q15 实施，沿用 Spring Boot 3.1.0（Java 21、MyBatis 注解 Mapper、MySQL 8、Spring Security、JJWT）、Vue 3 + Element Plus 与原生小程序。实施顺序：OpenSpec change → 数据层 → 退款状态机/网关/回调 → 运营订单与发货/越权 → 客户端与文档 → 验证冒烟。

## 2. 数据层（Q1/Q3）

- `refunds` 状态五态 `PENDING/REFUNDING/REFUNDED/REJECTED/FAILED`；删除 `uk_refunds_order`；新增活动唯一约束生成列：
  `active_order_id BIGINT GENERATED ALWAYS AS (CASE WHEN status IN ('PENDING','REFUNDING','FAILED') THEN order_id ELSE NULL END) STORED` + `UNIQUE KEY uk_refunds_active_order (active_order_id)`（历史 `REFUNDED`/`REJECTED` 不占用，允许重新申请）。
- 新字段：`reject_reason VARCHAR(500)`、`operator_id BIGINT`、`reviewed_at DATETIME(3)`、`wx_refund_id VARCHAR(64)`、`fail_reason VARCHAR(255)`、`fail_code VARCHAR(64)`、`retry_count INT NOT NULL DEFAULT 0`、`pre_refund_order_status VARCHAR(16)`、`refunded_at DATETIME(3)`、`updated_at DATETIME(3)`。
- 迁移回填：`APPROVED → REFUNDED`（`refunded_at = reviewed_at` 或 `created_at`）；`pre_refund_order_status = CASE WHEN 关联订单 shipped_at IS NULL THEN 'PAID' ELSE 'SHIPPED' END`；历史 `PENDING` 保留。
- `orders` 增补管理列表查询索引（`(status, created_at, id)` 等）以支撑 Q5 分页排序；不改订单状态机。
- `refunds.order_id` 外键使用 `ON DELETE RESTRICT`：`order_id` 为生成列 `active_order_id` 的基列，MySQL 8 不允许对生成列基列的外键使用 `ON DELETE CASCADE`（否则建表报 `Cannot add foreign key constraint`）；订单删除不在业务流程内，不影响功能。

## 3. 订单看板、发货与越权（Q5/Q6/Q7）

- `GET /api/admin/orders`：统一封套 `{code:"OK",message:"success",data:{items,total,page,size}}`；`status` 缺省 `PAID`、`ALL` 不筛选、其它值必须为合法订单状态否则 400 `fieldErrors.status`；`page/size` 默认 1/20，`size > 50` 钳制为 50，`page<1`/`size<1` 400；排序 `created_at DESC, id DESC`；手机号脱敏；支持既有 `abnormal` 筛选。
- `GET /api/admin/orders/{orderNo}`：运营查看单笔详情（脱敏），不存在 404。
- `POST /api/admin/orders/{orderNo}/ship`：请求体 `ShipRequest{shippingCompany, shippingNo}` 均必填去空白 1–64，未知字段由 Jackson 配置拒绝（400 + `fieldErrors`）；仅 `PAID` 可条件更新 `status='SHIPPED', shipping_company=?, shipping_no=?, shipped_at=now`；已 `SHIPPED` 且物流相同幂等 200（不覆盖、不刷新 `shippedAt`、不重复审计/事件），物流不同或非 `PAID` 返回 `409 INVALID_STATE_TRANSITION`；成功同事务写 `ORDER_SHIP` 审计（before `{status:PAID}` / after `{status:SHIPPED, shippingCompany, shippingNo, shippedAt}`）与 `ORDER_SHIPPED:{orderNo}` 漏斗事件。
- 越权：买家订单详情及 `pay`/`cancel`/`confirm`/`refunds` 等子资源统一经 `requireOwnOrder`——订单不存在 404 `NOT_FOUND`，存在但 `userId` 不符 `403 FORBIDDEN`（「无权操作该订单」），不返回任何订单字段；`PaymentService.pay` 同步该规则。

## 4. 退款闭环（Q1～Q4）

- 申请 `POST /api/orders/{orderNo}/refunds`：本人订单校验 → `reason` 1–255、`description` ≤1000 → 若存在活动退款单或订单 `REFUNDING` 抛 409 → 仅 `PAID`/`SHIPPED` 可申请否则 409 → 生成 `REF...`（唯一冲突重试 3 次）→ 记录 `pre_refund_order_status = 订单当前状态`、`retry_count=0`、`updated_at=now`，订单条件更新 `markRefunding`（`PAID/SHIPPED → REFUNDING`）0 行则 409。
- 审核同意 `POST /api/admin/refunds/{refundNo}/approve`：阶段 A `@Transactional beginReview`（404；仅 `PENDING` 否则 409「该退款单已处理」；`reply` 默认「退款已原路退回」≤500；`markReviewing` 条件更新 `PENDING→REFUNDING`，写 `operator_id/reviewed_at`；写 `REFUND_APPROVE` 审计）；阶段 B 事务外 `executeGateway`：
  - `RefundGateway.refund(RefundCommand{refundNo, orderNo, refundAmountCents, totalAmountCents, reason, operatorId})`；
  - `SUCCESS` → `RefundSettlementService.markSuccess`；`PROCESSING` → `markProcessing(refundNo, wxRefundId)` 保持 `REFUNDING`；其它/异常 → `markFailed(refundNo, failCode, failReason, wxRefundId)` 保持 `REFUNDING` 并 `ALERT type=REFUND_FAILED`；
  - 网关任何失败返回 `200 RefundResponse`（`status=REFUNDING` + `failCode/failReason`），不抛 5xx。
- 结算 `RefundSettlementService.markSuccess(refundNo, wxRefundId)`（`@Transactional`）：已 `REFUNDED` 幂等 true；非 `REFUNDING/FAILED` 返回 false；`markRefunded` 条件更新 `REFUNDING/FAILED → REFUNDED`（写 `refunded_at`）；订单 `markRefunded` 置 `REFUNDED`；`payment` 置 `REFUNDED`；仅 `pre_refund_order_status = 'PAID'` 时按订单明细回补库存并写 `stock_log`（`reason = REFUND_APPROVED:{refundNo}`、`operator_id = NULL`），`SHIPPED` 不回补。
- 驳回 `POST /api/admin/refunds/{refundNo}/reject`：`{rejectReason}` 必填去空白 1–500，非法 400 `fieldErrors.rejectReason`；仅 `PENDING` 可驳回否则 409；`markRejected` 写 `reject_reason/operator_id/reviewed_at`；订单条件回滚 `REFUNDING → pre_refund_order_status`（`revertRefund`），0 行则 409；写 `REFUND_REJECT` 审计；历史保留允许重新申请。
- 人工重试 `POST /api/admin/refunds/{refundNo}/retry`：404 校验；仅 `REFUNDING && failReason != null` 或 `FAILED` 可重试，否则 409「当前退款单不可重试」；`retry_count + 1`；先 `gateway.query(refundNo)`：`SUCCESS` → 结算、`PROCESSING` → 记录处理中；否则以同一 `out_refund_no = refundNo` 调用 `gateway.refund` 并按结果结算/记录失败。
- 网关选择：`WxPayProperties.mock=true` → `MockRefundGateway`（`mockRefundFailure=true` 返回 `FAILED/MOCK_REFUND_FAILED`，否则同步 `SUCCESS` 且 `refund_id="MOCK-"+refundNo`）；否则 `WechatRefundGateway`（APIv3 `POST refund-url` / `GET refund-query-url`，请求体 `{out_trade_no, out_refund_no, reason?, notify_url, amount{refund,total,currency:CNY}}`；`SUCCESS/PROCESSING/ABNORMAL/CLOSED` 映射；配置缺失/异常返回 `FAILED` 不抛 5xx，缺配置 `fail_code=PAY_NOT_CONFIGURED` 并告警）。
- 回调 `POST /api/refunds/wechat/notify`（公开、免幂等键）：验签（`Wechatpay-*` 头）失败/报文非法/解密失败 → 401；商户号不符或 appid（非空时）不符 → 401；缺 `out_refund_no` → 401；退款单不存在 → 200；`out_trade_no` 不符 → 告警 `REFUND_NOTIFY_ORDER_MISMATCH` 并 200；`amount.refund` 不符 → `REFUND_NOTIFY_AMOUNT_MISMATCH` 并 200；`amount.total` 与订单总额不符 → `REFUND_NOTIFY_TOTAL_MISMATCH` 并 200；`REFUND.SUCCESS` 或 `refund_status=SUCCESS` → 幂等结算返回 200；`REFUND.ABNORMAL/CLOSED`（或状态 `ABNORMAL/CLOSED`）→ `markFailed` 并 200；其它事件 200 无副作用；内部异常 500。响应体 `{code:"SUCCESS"|"FAIL", message}`。

## 5. 配置与安全（Q8）

- `application.yml` 新增 `app.pay.refund-notify-url`（`WXPAY_REFUND_NOTIFY_URL`）、`app.pay.mock-refund-failure`（`PAY_MOCK_REFUND_FAILURE`，仅 dev）、`app.pay.wxpay.refund-url`/`refund-query-url`/`bill-url`（`WXPAY_REFUND_URL`/`WXPAY_REFUND_QUERY_URL`/`WXPAY_BILL_URL`）。
- `SecurityConfig` 精确放行 `POST /api/refunds/wechat/notify`；`JwtAuthenticationFilter.isPublicRequest` 对 POST 放行支付/退款回调；`OpenApiConfig` 将退款回调列入免幂等路径与 `PUBLIC_POST_PATHS`（不注入 bearer），其余写接口继续要求 `Idempotency-Key` 与 Bearer。

## 6. 替代方案与取舍

- 失败状态：不引入独立 `FAILED` 作为审核后失败终态，而是保持 `REFUNDING + fail_reason/fail_code`，使重试只需判断可重试条件且与人工重试/查询语义一致；`FAILED` 仅保留对历史/异常数据的兼容。
- 回调绑定：回调仅按 `out_refund_no = refundNo` 定位本地退款单，再校验订单号/金额/总额；任何不一致只告警并应答 200 以避免微信无意义重试，同时不篡改本地资金状态。
- 库存回补：仅依据 `pre_refund_order_status=PAID` 而非当前订单状态判断，避免审核/回调乱序导致 `SHIPPED` 退款误回补。
- 幂等性：活动退款由数据库唯一约束（生成列）兜底，应用层先查用于给出明确 409 文案；发货与驳回/回滚均使用条件更新保证并发安全。
