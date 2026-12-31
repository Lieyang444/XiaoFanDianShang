# Tasks

## 1. OpenSpec 产物

- [x] 1.1 创建 `openspec/changes/add-m5-observability-recon/`（proposal、specs/observability-recon/spec.md、design、tasks）。验证：`npm run openspec:validate`。

## 2. 数据层与告警

- [x] 2.1 `schema.sql` 新建 `funnel_event`、`recon_diff`、`audit_log`；实体与 Mapper：`FunnelEvent`/`FunnelEventMapper`、`ReconDiff`/`ReconDiffMapper`、`AuditLog`/`AuditLogMapper`（仅 insert/查询）、扩展 `OrderMapper`（区间计数/支付 GMV/异常订单/其他已支付订单）、`PaymentMapper`（`findByPaidAtRange`）、`ProductMapper`（`countZeroStockOn`）。验证：`mvn -q test-compile`。
- [x] 2.2 `AlertService`（`PAYMENT_ABNORMAL`/`REFUND_FAILED`/`RECON_FAILED`/`RECON_DIFF`/`STOCK_ZERO` 单行日志与脱敏截断）与 `StockAlertService`（仅库存由 >0 变 0 触发）；接入 `PaymentConfirmationService`、`WechatPayNotifyService`、`OrderService`、`ProductService` 与退款服务。验证：`mvn -q test -Dtest=OrderServiceTest,ProductServiceTest,PaymentConfirmationServiceTest,WechatPayNotifyServiceTest`。

## 3. 漏斗事件、审计与概览（F5.1/F5.2/F5.4）

- [x] 3.1 `FunnelEventService` + `FunnelEventController`（`POST /api/funnel-events` 校验/幂等/201/200、`recordServerEvent`、`GET /api/admin/funnel-events`）；接入 `OrderService.create`（`ORDER_CREATED`）、`PaymentConfirmationService`（`PAY_SUCCESS`/`REPURCHASE`）、`OrderService.shipOrder`（`ORDER_SHIPPED`）。验证：`mvn -q test -Dtest=FunnelEventServiceTest,OrderServiceTest,PaymentConfirmationServiceTest`。
- [x] 3.2 `AuditService` 与 `AuditLogQueryService`；接入 `ProductService`（改价/上下架/软删除/库存调整）、`OrderService.shipOrder`、`RefundStateService.beginReview/reject`；`AdminController` 新增 `GET /api/admin/audit-logs`。验证：`mvn -q test -Dtest=AuditLogServiceTest,ProductServiceTest,OrderServiceTest,RefundStateServiceTest`。
- [x] 3.3 `AdminService.stats` 扩展为 `today`/`last7Days` 窗口指标 + 异常计数（`AdminStatsResponse` 新结构），`AdminServiceTest` 覆盖窗口边界、比率舍入与分母 0。验证：`mvn -q test -Dtest=AdminServiceTest`。

## 4. 支付对账（F5.3）

- [x] 4.1 `PayBillGateway`/`MockPayBillGateway`/`WechatPayBillGateway`/`PaymentBillCsvParser`（申请、下载、哈希校验、表头解析、元转分、仅 SUCCESS、失败 502）。验证：`mvn -q test -Dtest=PaymentBillCsvParserTest`。
- [x] 4.2 `PaymentReconService`（三类差异、幂等保留状态、告警、账单失败不写差异、手动参数校验、差异列表/解决、只读资金表）+ `PaymentReconScheduler`（`@Scheduled` 默认 05:00 Asia/Shanghai 对账昨日、异常隔离）+ `AdminController` 对账接口；`OpenApiConfig`/`SecurityConfig` 保护新端点并放行回调；测试 `PaymentReconServiceTest`/`PaymentReconSchedulerTest`。验证：`mvn -q test`。

## 5. 客户端、文档与验证

- [x] 5.1 Web 管理后台：`types/index.ts`、`api/admin.ts`、`AdminView.vue` 概览新指标卡与告警摘要、漏斗事件/对账差异/审计日志只读视图。验证：`cd frontend && npm run build`。
- [x] 5.2 小程序：首页曝光/详情浏览埋点（已登录、UUID `eventId`、失败静默）与格式化更新。验证：`node --check`。
- [x] 5.3 更新 `README.md`（M5 接口、配置、生产 DDL/最小权限、告警日志、定时任务）与规格文档变更记录。验证：`npm run openspec:validate`。
- [x] 5.4 全量验证与冒烟：`cd backend && mvn test`、`cd frontend && npm run build`、根 `npm run check`；dev 重置后 curl/mysql 冒烟 `/api/funnel-events` 幂等与服务端事件、`/api/admin/funnel-events`、`/api/admin/stats`、`/api/admin/recon/run`+diffs+resolve（重跑幂等）、`/api/admin/audit-logs`、`ALERT` 日志格式与 `/v3/api-docs`；清理数据恢复干净种子。验证：命令退出码、脚本输出与 mysql 直查。
