# Proposal

## Why

用户已批准 `docs/specs/m4-m5-fulfillment-aftersales-observability.md`（v0.2）及推荐默认方案 Q1～Q15。M3 已提供订单、支付与超时关单，但履约与售后仍缺失：运营订单列表仍为旧数组且无分页/默认待发货视图、无订单详情与发货录入（物流写 `shipping_company`/`shipping_no`）、买家订单子资源未统一「非本人 403」、退款仅旧 `PENDING/APPROVED/REJECTED` 状态且同意即终结（无真实网关失败/重试/回调、`uk_refunds_order` 阻止重新申请、无驳回理由）。需一次性补齐 M4 履约与售后闭环，并同步后端、Web 后台、小程序与文档。

## What Changes

- 数据层：`refunds` 迁移为五态 `PENDING/REFUNDING/REFUNDED/REJECTED/FAILED`，删除 `uk_refunds_order`，新增 `reject_reason`、`operator_id`、`reviewed_at`、`wx_refund_id`、`fail_reason`、`fail_code`、`retry_count`、`pre_refund_order_status`、`refunded_at`、`updated_at` 与生成列 `active_order_id` + 唯一约束 `uk_refunds_active_order`（仅 `PENDING/REFUNDING/FAILED` 占用活动单）；旧 `APPROVED→REFUNDED` 回填、`pre_refund_order_status` 按 `shipped_at IS NULL` 回填 `PAID`/`SHIPPED`；同步实体/Mapper/DTO/测试与生产 DDL 文档。
- 运营订单看板：`GET /api/admin/orders` 统一成功封套 `{code,message,data:{items,total,page,size}}`，`status` 缺省 `PAID`、`ALL` 全部、非法 400；分页默认 1/20、上限 50（>50 钳制）；`created_at DESC, id DESC`；新增 `GET /api/admin/orders/{orderNo}`。
- 发货：`POST /api/admin/orders/{orderNo}/ship` 请求体 `{shippingCompany, shippingNo}` 均必填去空白 1–64、未知字段 400，`PAID→SHIPPED` 条件更新写物流，相同物流重复提交幂等 200 且不覆盖/不刷新 `shippedAt`/不重复审计，不同物流或非 `PAID` 返回 `409 INVALID_STATE_TRANSITION`；成功同事务写 `ORDER_SHIP` 审计与 `ORDER_SHIPPED` 漏斗事件。
- 买家越权隔离：订单详情及 `pay`/`cancel`/`confirm`/`refunds` 等子资源对「存在但非本人」统一 `403 FORBIDDEN` 且不泄露字段，不存在 `404 NOT_FOUND`。
- 退款闭环：买家申请仅 `PAID/SHIPPED`、活动退款唯一（否则 409）、记录 `pre_refund_order_status` 并条件置订单 `REFUNDING`；运营审核同意两阶段（事务内 `PENDING→REFUNDING` + `REFUND_APPROVE` 审计，事务外调网关并回写结果）；新增驳回 `POST /api/admin/refunds/{refundNo}/reject`（理由必填 1–500，`PENDING→REJECTED` 并回滚订单至申请前状态 + `REFUND_REJECT` 审计，可重新申请）；失败保持 `REFUNDING` + `fail_reason`/`fail_code` 并告警，人工重试 `POST .../retry` 先查后以同一 `out_refund_no` 重提，仅微信 `SUCCESS` 才置 `REFUNDED`/订单 `REFUNDED`/`payment.status=REFUNDED`；仅 `pre_refund_order_status=PAID` 且退款成功时回补库存并写 `stock_log`（`REFUND_APPROVED:{refundNo}`、`operator_id=NULL`），`SHIPPED` 不回补；`GET /api/refunds/mine` 支持 `orderNo` 筛选、`GET /api/admin/refunds` 支持五态与 `orderNo` 筛选。
- 微信退款网关与回调：`RefundGateway` 抽象；`WechatRefundGateway` 调 APIv3 退款申请/查询（缺失配置返回 `PAY_NOT_CONFIGURED` 不抛 5xx）；dev `MockRefundGateway` 同步成功（`refund_id` 以 `MOCK-` 开头）、`app.pay.mock-refund-failure=true` 可模拟失败；新增公开回调 `POST /api/refunds/wechat/notify`（精确 POST 放行、免幂等键、验签 + AES-256-GCM 解密、校验商户/应用/订单/退款单/金额/总额、`REFUND.SUCCESS`/`REFUND.ABNORMAL`/`REFUND.CLOSED` 幂等终结或记录失败、应答 `200 {code:SUCCESS}`/`401 {code:FAIL}`/`500 {code:FAIL}`），同步 Security/JWT 过滤器/OpenAPI 文档。
- 客户端与文档：Web 管理后台订单列表（默认待发货、分页、详情、发货弹窗）、退款列表（五态、驳回、重试）；小程序订单详情/列表与退款页展示物流与退款新状态/驳回理由；更新 README、规格文档变更记录与测试。

## Capabilities

### New Capabilities

- `fulfillment-aftersales`: M4 履约与售后——运营订单看板与详情（F4.1）、发货与物流幂等（F4.2）、买家越权隔离（F4.3）、退款申请与审核/驳回/重试闭环（F4.4）、微信退款网关与结果回调（F4.5）。

### Modified Capabilities

无（既有订单、支付、商品能力保持；`refunds` 表结构与退款状态机按已批准规格 Q1～Q8/Q15 覆盖并同步全端测试与文档）。

## Impact

- 后端：`schema.sql`、`entity/Refund`、`repository/{RefundMapper,OrderMapper}`、新增/重写 `service/{RefundGateway,MockRefundGateway,WechatRefundGateway,RefundSettlementService,RefundStateService,RefundService,WechatRefundNotifyService}`、`service/OrderService`、`dto/*`、`controller/{AdminController,RefundController,WechatRefundNotifyController}`、`config/{WxPayProperties,SecurityConfig,OpenApiConfig}`、`security/JwtAuthenticationFilter`、`application.yml`、测试。
- 前端：`frontend/src/types/index.ts`、`frontend/src/api/admin.ts`、`frontend/src/utils/format.ts`、`frontend/src/views/AdminView.vue`。
- 小程序：`miniprogram/pages/{orders,order-detail,refunds}/**`、`miniprogram/utils/format.js`。
- 测试与文档：`README.md`、`docs/specs/m4-m5-fulfillment-aftersales-observability.md`、本 change 产物。
- 数据库：`mall_dev` 需重置重建（dev）；生产需手工迁移 `refunds` 表并回填（design 与 README 记录）。
- 契约变更：`GET /api/admin/orders` 封装为统一分页封套；退款响应扩展 21 字段与五态；新增发货、订单详情、退款驳回/重试、微信退款回调端点。

## Non-Goals

不接入真实物流轨迹/电子面单/运费计算；不实现换货/维修/仅退款部分退/多次部分退款；不做退款自动重试队列与人工介入工单；不引入消息队列/Redis；不改变既有支付流程与商品/分类业务规则；不扩展未在规格内的新接口。
