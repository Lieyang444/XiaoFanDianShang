# Proposal

## Why

用户已批准 `docs/specs/m4-m5-fulfillment-aftersales-observability.md`（v0.2）及 Q9～Q15。当前缺少数据观测与资金对账能力：没有行为漏斗事件上报、运营概览仅含累计值而无当日/近 7 日转化与退款率、无每日微信账单对账与差异处理、关键运营操作（商品改价/上下架、库存调整、发货、退款审核/驳回）无审计留痕，异常（支付异常、退款失败、对账失败/差异、库存归零）缺少统一结构化告警日志。需一次性补齐并同步数据层、服务、接口、测试与文档。

## What Changes

- 数据层：新建 `funnel_event`（`event_id` 唯一、`user_id`/`event_type`/`order_no`/`product_id`/`payload JSON`/`created_at`、查询索引）、`recon_diff`（唯一 `(biz_date, transaction_id, diff_type)`、`status`、`local_amount_cents`/`wx_amount_cents`、时间）、`audit_log`（只追加、拒绝任何 update/delete 的 Mapper）；同步实体/Mapper/生产 DDL 与最小权限说明。
- 漏斗事件（F5.1）：`POST /api/funnel-events`（登录买家 + `Idempotency-Key`）仅允许 `PRODUCT_EXPOSURE`/`PRODUCT_VIEW`，校验 `eventId` 1–64、`productId` 存在、`payload` ≤2048 字节，`event_id` 全局唯一，首次 `201`、重复 `200`；服务端业务事务内写入确定性事件 `ORDER_CREATED:{orderNo}`、`PAY_SUCCESS:{orderNo}`、`ORDER_SHIPPED:{orderNo}`、`REPURCHASE:{orderNo}`（支付时存在同用户其它已支付订单），重复键忽略不阻断；`GET /api/admin/funnel-events` 按 `userId`/`orderNo`/`eventType` 分页（`created_at ASC, id ASC`）。
- 运营数据概览（F5.2）：扩展 `GET /api/admin/stats` 保留顶层累计字段，新增 `today`/`last7Days` 窗口指标 `{startAt,endAt,orderCount,paidOrderCount,paidGmvCents,payConversionRate,refundedOrderCount,refundRate}`（Asia/Shanghai 自然日、下单按 `created_at` 全部状态、支付单数/GMV 按 `paid_at`、退款单数按 `refunded_at`；比率 4 位小数 `HALF_UP`，分母 0 为 0；实时 SQL 聚合）与 `abnormalOrderCount`/`openReconDiffCount`/`failedRefundCount`/`zeroStockProductCount`。
- 支付对账（F5.3）：`PayBillGateway` + `WechatPayBillGateway`（APIv3 交易账单申请/下载/哈希校验/CSV 表头解析，仅 `SUCCESS` 且 `transaction_id` 非空，金额元转分）与 dev `MockPayBillGateway`；`PaymentReconService` 按本地 `paid_at` 自然日集合与微信账单比对生成 `LOCAL_ONLY`/`WX_ONLY`/`AMOUNT_MISMATCH` 差异，唯一键重跑幂等且已存在保留 `status`，只读资金表仅写 `recon_diff`；定时任务 `@Scheduled(cron="${app.recon.cron:0 0 5 * * *}", zone="Asia/Shanghai")` 对账前一日；运营接口 `POST /api/admin/recon/run`（可选 `bizDate` 默认昨日、不晚于昨日、非法 400 `fieldErrors.bizDate`；账单失败 `502 RECON_BILL_FETCH_FAILED` 且不生成差异）、`GET /api/admin/recon/diffs`、`POST /api/admin/recon/diffs/{id}/resolve`（仅 `OPEN→RESOLVED` 幂等）。
- 审计日志（F5.4）：`AuditService` 与调用方业务同事务追加 `PRODUCT_PRICE_CHANGE`/`PRODUCT_STATUS_CHANGE`/`STOCK_ADJUST`/`ORDER_SHIP`/`REFUND_APPROVE`/`REFUND_REJECT`（失败、无变化、幂等不写；不记录新建商品初始库存）；`GET /api/admin/audit-logs` 支持 `action`/`targetType`/`targetId`/`operatorId`/`from`/`to`/`page`/`size` 分页（`created_at DESC, id DESC`），非法参数 400 `fieldErrors`。
- 告警（F5.A）：`AlertService` 统一输出单行结构化日志 `ALERT type=... key=value`（不落新表）：`PAYMENT_ABNORMAL`、`REFUND_FAILED`、`RECON_FAILED`、`RECON_DIFF`、`STOCK_ZERO`（仅库存由 >0 变 0，新建初始 0 不触发）；日志脱敏（无密钥/证书/完整手机号/完整地址/token/原始敏感报文）。
- 客户端与文档：`AdminService.stats` 新结构与前端概览卡片、新增「对账差异」「审计日志」只读标签页；小程序首页/详情页接入客户端埋点；更新 README、规格变更记录与测试。

## Capabilities

### New Capabilities

- `observability-recon`: M5 数据观测与资金对账——漏斗事件（F5.1）、运营概览（F5.2）、支付对账与差异处理（F5.3）、审计日志（F5.4）、结构化告警（F5.A）。

### Modified Capabilities

无（既有订单/商品/退款能力保持；`AdminService.stats` 仅向后兼容扩展字段）。

## Impact

- 后端：`schema.sql`、新增 `entity/{FunnelEvent,ReconDiff,AuditLog}` 与 `repository/{FunnelEventMapper,ReconDiffMapper,AuditLogMapper}`、`repository/{OrderMapper,PaymentMapper,ProductMapper}` 扩展、新增 `service/{FunnelEventService,AlertService,StockAlertService,AuditService,AuditLogQueryService,PayBillGateway,MockPayBillGateway,WechatPayBillGateway,PaymentBillCsvParser,PaymentReconService}`、`scheduler/PaymentReconScheduler`、`service/AdminService`、`controller/{FunnelEventController,AdminController}`、`config/{OpenApiConfig,SecurityConfig}`、DTO、测试。
- 前端：`frontend/src/types/index.ts`、`frontend/src/api/admin.ts`、`frontend/src/views/AdminView.vue`。
- 小程序：首页/商品详情埋点与 `utils/format.js`。
- 测试与文档：`README.md`、`docs/specs/m4-m5-fulfillment-aftersales-observability.md`、本 change 产物。
- 数据库：`mall_dev` 需重置重建；生产需新建 `funnel_event`/`recon_diff`/`audit_log` 表并按最小权限授予应用账号（资金表只读，仅 `recon_diff` 可写）。
- 契约变更：`GET /api/admin/stats` 新增字段；新增 `/api/funnel-events`、`/api/admin/funnel-events`、`/api/admin/recon/*`、`/api/admin/audit-logs`。

## Non-Goals

不引入消息队列/Redis/数仓/OLAP；不做实时大屏与复杂漏斗可视化分析；不接入外部告警平台（仅结构化日志）；不支持手工调整对账金额或修改资金表；不自动下载/轮换微信平台证书；不实现按商品/渠道维度的多维对账报表。
