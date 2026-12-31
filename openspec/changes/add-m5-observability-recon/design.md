# Design

## 1. 总体方案

按已批准 `docs/specs/m4-m5-fulfillment-aftersales-observability.md`（v0.2）Q9～Q14/Q15 实施，沿用 Spring Boot 3.1.0 + MyBatis 注解 Mapper + MySQL 8、Vue 3 + Element Plus、原生小程序。实施顺序：OpenSpec change → 数据层/告警 → 漏斗/审计/概览/对账 → 客户端与文档 → 验证冒烟。

## 2. 数据层（Q9/Q12/Q13）

- `funnel_event`：`id PK`、`event_id VARCHAR(128) UNIQUE`、`user_id BIGINT NOT NULL`、`event_type VARCHAR(32) NOT NULL`、`order_no VARCHAR(64) NULL`、`product_id BIGINT NULL`、`payload JSON NULL`、`created_at DATETIME(3) NOT NULL`；索引 `(user_id)`、`(order_no)`、`(event_type, created_at, id)`。
- `recon_diff`：`id PK`、`biz_date DATE NOT NULL`、`transaction_id VARCHAR(64) NOT NULL`、`order_no VARCHAR(64) NULL`、`diff_type VARCHAR(16) NOT NULL CHECK IN ('LOCAL_ONLY','WX_ONLY','AMOUNT_MISMATCH')`、`local_amount_cents BIGINT NULL`、`wx_amount_cents BIGINT NULL`、`status VARCHAR(16) NOT NULL DEFAULT 'OPEN' CHECK IN ('OPEN','RESOLVED')`、`created_at`、`updated_at`；唯一键 `uk_recon_diff (biz_date, transaction_id, diff_type)`。
- `audit_log`：`id PK`、`operator_id BIGINT NULL`、`action VARCHAR(32) NOT NULL`、`target_type VARCHAR(16) NOT NULL`、`target_id BIGINT NOT NULL`、`before_value JSON NULL`、`after_value JSON NULL`、`created_at DATETIME(3) NOT NULL`；索引 `(created_at, id)`、`(action, created_at)`、`(target_type, target_id)`；`AuditLogMapper` 仅声明 `insert`/`findAdmin`/`countAdmin`，无任何 update/delete。

## 3. 漏斗事件（Q10）

- 客户端 `POST /api/funnel-events`（登录 + 幂等键）：`FunnelEventRequest{eventId, eventType, productId, payload}`；仅允许 `PRODUCT_EXPOSURE`/`PRODUCT_VIEW`（否则 `fieldErrors.eventType`）；`eventId` 去空白 1–64；`productId` 正且存在；`payload` 序列化后 ≤2048 字节；`findByEventId` 命中或 insert 抛 `DuplicateKeyException` 视为重复：`200` 返回已有事件，首次插入 `201`。
- 服务端事件同事务调用 `recordServerEvent(eventType, userId, orderNo, productId, createdAt)`：`event_id = eventType + ":" + orderNo`；存在跳过；`DuplicateKeyException` 忽略不阻断。触发点：下单成功 `ORDER_CREATED`；`PENDING_PAY→PAID` 正常确认 `PAY_SUCCESS`，且当 `countOtherPaidOrders(userId, orderId) > 0` 时同事务写 `REPURCHASE`；发货成功 `ORDER_SHIPPED`（productId 取首个明细）。
- 查询 `GET /api/admin/funnel-events`：`userId`/`orderNo`/`eventType`/`page`/`size`，非法枚举或正整数/分页 400 `fieldErrors`，`created_at ASC, id ASC`，分页封套 `PageResponse`。

## 4. 运营概览（Q11）

- `GET /api/admin/stats` 保留顶层 `userCount/productCount/orderCount/pendingRefundCount/totalSalesCents`，新增：
  - `today`/`last7Days`：`startAt`/`endAt`/`orderCount`/`paidOrderCount`/`paidGmvCents`/`payConversionRate`/`refundedOrderCount`/`refundRate`；
  - `abnormalOrderCount`/`openReconDiffCount`/`failedRefundCount`/`zeroStockProductCount`。
- 窗口以 `Clock`（Asia/Shanghai）计算：`today = [today 00:00, now]`、`last7Days = [(today-6) 00:00, now]`；下单数按 `orders.created_at` 全部状态；支付单数/GMV 按 `payment.paid_at`（`amount_cents` 求和 null→0）；退款单数 `refunds.status='REFUNDED' AND refunded_at`；`payConversionRate = paidOrderCount / orderCount`、`refundRate = refundedOrderCount / paidOrderCount`，4 位小数 `HALF_UP`，分母 ≤0 为 `0.0000`；实时 SQL 聚合；`failedRefundCount = (status='REFUNDING' AND fail_reason IS NOT NULL) OR status='FAILED'`；`zeroStockProductCount = status='on' AND stock=0`。

## 5. 支付对账（Q12）

- `PayBillGateway.fetchTradeBill(LocalDate)` 返回 `TradeBillRow(transactionId, orderNo, amountCents)`。`WechatPayBillGateway`：`GET {billUrl}?bill_date=yyyy-MM-dd&bill_type=ALL`（APIv3 签名）→ 解析 `download_url` → 下载（限 10MB）→ 校验 `hash_type`（SHA1/SHA256）与 `hash_value` → `PaymentBillCsvParser`（去 BOM、按表头列名定位、仅 `交易状态=SUCCESS` 且 `微信订单号` 非空、`BigDecimal.movePointRight(2).longValueExact()` 转分）；任何失败抛 `502 RECON_BILL_FETCH_FAILED`（配置缺失由外层转为该错误）。`MockPayBillGateway` 由本地 `payment`（`paid_at ∈ [bizDate, bizDate+1)`）生成账单行。
- `PaymentReconService.runForDate(bizDate)`：账单失败 → `ALERT type=RECON_FAILED`、不写差异、抛 `502 RECON_BILL_FETCH_FAILED`；本地集合 = `payment.paid_at ∈ [bizDate 00:00, bizDate+1 00:00)` 按 `transaction_id`；遍历本地与微信集合生成三类差异；`insertDiffIfAbsent` 先 `findByUnique` 已存在直接返回（保留原 `status`），insert `DuplicateKeyException` 视为并发已存在；仅新增差异时 `ALERT type=RECON_DIFF`；记录摘要日志并返回 `ReconRunResponse{bizDate, localCount, wechatCount, matchedCount, diffCount, localOnlyCount, wxOnlyCount, amountMismatchCount, durationMs, status=SUCCESS}`。
- `POST /api/admin/recon/run`：`ReconRunRequest{bizDate?}` 缺省昨日；格式非法或晚于昨日 → `400 fieldErrors.bizDate`。`GET /api/admin/recon/diffs`：筛选 `bizDate`/`status`/`diffType` 与分页（默认 1/20、上限 50 钳制），非法 400。`POST /api/admin/recon/diffs/{id}/resolve`：404 校验；非 `OPEN` 幂等返回；`markResolved` 条件 `OPEN→RESOLVED` 0 行回查返回。
- `PaymentReconScheduler`：`@Scheduled(cron="${app.recon.cron:0 0 5 * * *}", zone="Asia/Shanghai")`，对账 `LocalDate.now(clock).minusDays(1)`，异常捕获并记录 `RECON_SCHEDULED_FAILED`，不中断调度线程。
- 资金表只读：对账仅 `SELECT payment` 与 `INSERT/UPDATE recon_diff`，不修改 `payment`/`orders`/`refunds`。

## 6. 审计日志（Q13）

- `AuditService.record(operatorId, action, targetType, targetId, beforeValue, afterValue)`：Jackson 序列化 before/after，`created_at = LocalDateTime.now(clock)`，`auditLogMapper.insert`，依赖调用方 `@Transactional` 同事务；动作常量 6 个、对象类型 `PRODUCT/ORDER/REFUND`；只在业务实际发生状态/值变化时调用（改价/上下架/库存调整/发货/退款同意阶段 A/退款驳回），失败、幂等、无变化、新建商品初始库存不写。
- `GET /api/admin/audit-logs`：`action`/`targetType` 校验枚举，`targetId`/`operatorId` 正整数，`from`/`to` 支持 `LocalDateTime` 或带偏移 ISO 时间并转换至 Asia/Shanghai，`from > to` 错误；分页默认 1/20、上限 50 钳制；`created_at DESC, id DESC`；返回 `AuditLogResponse{..., operatorName, beforeValue/afterValue JsonNode}`。

## 7. 结构化告警（Q14）

- `AlertService` 单行日志：`ALERT type=PAYMENT_ABNORMAL reason= orderNo= transactionId= amountCents=`、`REFUND_FAILED`、`RECON_DIFF`、`RECON_FAILED`、`STOCK_ZERO`；字段经 `safe()` 去换行/制表符并截断 200 字符，缺失字段输出 `-`；不落新表、不引入外部告警平台，不输出密钥/证书/完整手机号/完整地址/token/原始敏感报文。
- `StockAlertService.alertIfZero`：仅 `beforeStock > 0 && afterStock == 0` 触发 `STOCK_ZERO`（下单扣减与库存调整路径），商品新建初始 0 不触发。

## 8. 替代方案与取舍

- 概览统计：采用实时 SQL 聚合而非预聚合表，保证强一致与实现简单；数据量增大时可后续替换为汇总任务。
- 对账写入：差异表唯一键兜底幂等，保留人工 `status` 不被重跑覆盖；账单获取失败不生成任何差异以免制造噪声。
- 审计存储：单表 JSON 前后值，避免为每类动作建表；只追加接口从 Mapper 层禁止修改/删除。
- 事件去重：客户端 `eventId` 与 `(biz_date, transaction_id, diff_type)` 均由数据库唯一约束保证并发安全，应用层查询仅用于友好返回。
