# Tasks

## 1. OpenSpec 产物与规格

- [x] 1.1 创建 `openspec/changes/add-m4-fulfillment-aftersales/`（proposal、specs/fulfillment-aftersales/spec.md、design、tasks）并更新 `docs/specs/m4-m5-fulfillment-aftersales-observability.md` 至 v0.2（记录已批准 Q1～Q15 与变更记录）。验证：`npm run openspec:validate`。

## 2. 数据层与配置

- [x] 2.1 `backend/src/main/resources/schema.sql`：`refunds` 五态、删除 `uk_refunds_order`、生成列 `active_order_id` + `uk_refunds_active_order`、新字段、`orders` 看板索引；同步 `entity/Refund`、`repository/RefundMapper`、`repository/OrderMapper`（`findAdminPage`/`countAdmin`/`markRefunding`/`markRefunded`/`revertRefund`/`markShippedWithLogistics` 等）。验证：`mvn -q test-compile`。
- [x] 2.2 `WxPayProperties`/`application.yml` 增加 `refund-notify-url`、`mock-refund-failure`、`wxpay.refund-url`/`refund-query-url`/`bill-url` 与 `app.recon.cron`；同步 `application-dev.yml`/`application-prod.yml` 说明。验证：`mvn -q test-compile`。

## 3. 运营订单、发货与越权（F4.1/F4.2/F4.3）

- [x] 3.1 `OrderService.adminPage`/`getAdminOrder` 改为统一分页封套（缺省 `PAID`、`ALL`、上限 50 钳制、`created_at DESC, id DESC`）；`AdminController` 新增 `GET /api/admin/orders/{orderNo}`。验证：`mvn -q test -Dtest=OrderServiceTest`。
- [x] 3.2 `OrderService.shipOrder` + `ShipRequest` + `OrderMapper.markShippedWithLogistics`：物流校验、幂等相同物流、不同物流/非 `PAID` 409、同事务写 `ORDER_SHIP` 审计与 `ORDER_SHIPPED` 漏斗事件。验证：`mvn -q test -Dtest=OrderServiceTest`。
- [x] 3.3 买家越权统一：`OrderService`（详情/取消/确认收货/退款申请）、`PaymentService.pay` 对非本人订单返回 `403 FORBIDDEN`、不存在 `404`。验证：`mvn -q test -Dtest=OrderServiceTest,PaymentServiceTest`。

## 4. 退款闭环与微信退款（F4.4/F4.5）

- [x] 4.1 新增 `RefundGateway`/`MockRefundGateway`/`WechatRefundGateway`（申请/查询/签名/失败映射/配置缺失 `PAY_NOT_CONFIGURED`）。验证：`mvn -q test -Dtest=WechatRefundGatewayTest`。
- [x] 4.2 重写 `RefundService`：五态申请（活动单唯一、`pre_refund_order_status`、订单 `REFUNDING`）、`approve` 两阶段、`reject`、`retry`（先查后同 `out_refund_no` 重提）、`listMine(orderNo)`、`listAll(status, orderNo)`；新增 `RefundStateService`（阶段 A 审核/驳回/失败/重试计数 + 审计 + 告警）与 `RefundSettlementService`（成功结算：退款/订单/`payment` `REFUNDED`、仅 `PAID` 回补库存并写 `stock_log`）。验证：`mvn -q test -Dtest=RefundServiceTest,RefundStateServiceTest,RefundSettlementServiceTest`。
- [x] 4.3 新增 `WechatRefundNotifyService` 与 `WechatRefundNotifyController`（`POST /api/refunds/wechat/notify`：验签/AES-GCM 解密/商户/订单/金额校验、`REFUND.SUCCESS/ABNORMAL/CLOSED`、幂等应答 200/401/500）；`SecurityConfig`/`JwtAuthenticationFilter`/`OpenApiConfig` 放行与文档排除。验证：`mvn -q test -Dtest=WechatRefundNotifyServiceTest,AuthStateGateFilterTest,OpenApiConfigTest`。
- [x] 4.4 `RefundController`/`AdminController` 端点接入（`reject`/`retry`/`listAll`/`listMine(orderNo)`）与 DTO（`ShipRequest`/`OrderListResponse`/`RefundRejectRequest`/`RefundResponse` 21 字段）。验证：`mvn -q test`。

## 5. 客户端与文档

- [x] 5.1 Web 管理后台：`frontend/src/types/index.ts`、`frontend/src/api/admin.ts`、`frontend/src/utils/format.ts`、`frontend/src/views/AdminView.vue`（订单默认待发货/ALL/分页/详情/发货弹窗；退款五态/驳回/重试）。验证：`cd frontend && npm run build`。
- [x] 5.2 小程序：`pages/orders`、`pages/order-detail`、`pages/refunds` 展示物流与退款五态/驳回理由/失败原因，`utils/format.js` 同步。验证：`node --check`。
- [x] 5.3 文档：更新 `README.md`（M4 接口/配置/生产 DDL 与回填/mock 退款失败与回调说明）与规格变更记录。验证：`npm run openspec:validate`。

## 6. 验证与冒烟

- [x] 6.1 `cd backend && mvn test` 全绿（含 `pom.xml` surefire `-Dnet.bytebuddy.experimental=true` 以兼容高版本 JDK）。验证：退出码与测试统计。
- [x] 6.2 重置 `mall_dev`、重启 dev 后端并 curl/mysql 冒烟：`/api/admin/orders` 默认 PAID 分页封套、详情、发货幂等/409、越权 403、退款申请/驳回/重申请/approve mock 成功、`mock-refund-failure` 失败与 retry 成功、退款回调 401/200、`/v3/api-docs`；清理数据恢复干净种子。验证：curl 输出与 mysql 直查。
