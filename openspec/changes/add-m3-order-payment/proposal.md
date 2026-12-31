# Proposal

## Why

用户已批准 `docs/specs/m3-order-payment.md`（v0.1）及推荐默认方案 Q1～Q10。当前后端已具备单商品下单、商品快照、条件扣减库存、`stock_log` 留痕、订单 7 状态与模拟支付（`POST /api/orders/{orderNo}/pay` 直接置 `PAID`），但缺少：微信支付 JSAPI 发起与收银台参数、真实支付回调（验签/解密/`payment` 流水/幂等入账）、30 分钟超时自动关单与库存释放、关单与支付回调竞态的异常标记与告警、运营支付流水核对能力；订单字段也不满足 M3 数据模型（`receiver_address`/`remark`/`expires_at`/`shipping_company`/`shipping_no`/异常标记，明细 `product_title`/`unit_price_cents`/`qty`/`subtotal_cents`）。需一次性补齐并同步全端、测试与文档。

## What Changes

- 数据层：`orders` 将 `shipping_address` 迁移为 `receiver_address`，新增 `remark`、`expires_at`、`shipping_company`、`shipping_no`、`updated_at`、`abnormal_flag`、`abnormal_reason` 与 `(status, expires_at)` 索引；`order_items` 迁移 `product_title`/`unit_price_cents`/`qty` 并新增 `subtotal_cents`；新建 `payment` 表（`order_no` 唯一、`transaction_id` 唯一、`amount_cents`、`pay_channel`、`status`、`paid_at`、`raw_callback` JSON）；同步实体/Mapper/DTO、单测、Web 后台、小程序、E2E、OpenAPI 文档与 README/生产 DDL。
- 立即下单与防超卖：`POST /api/orders` 增加可选 `remark`，生成 `expires_at = created_at + 30 分钟`，明细写入标题/单价/数量/小计快照；保留行锁快照 + 条件更新 `UPDATE products SET stock = stock - ? WHERE id=? AND status='on' AND stock >= ?` 与 `ORDER_CREATE` 留痕，补并发防超卖测试。
- 支付网关与发起支付：定义 `PayGateway`，提供 `WechatPayGateway`（APIv3 JSAPI 下单 + RSA-SHA256 签名 + 配置校验）与 `MockPayGateway`（dev 默认，同步走内部回调成功）；`POST /api/orders/{orderNo}/pay` 返回 `{ order, payParams }`，校验本人/`PENDING_PAY`/未过期（过期 `409 ORDER_EXPIRED` 并惰性关单），`out_trade_no=order_no` 防重复扣款；新增 `app.order.*`、`app.pay.*`、`app.wxpay.*` 配置。
- 支付回调与流水：新增公开端点 `POST /api/payments/wechat/notify`（验签、时间戳窗口、证书序列号、AES-256-GCM 解密、商户/应用/订单/金额/币种校验），以 `transaction_id` 唯一约束落 `payment`，条件更新 `PENDING_PAY→PAID` 并累计销量一次；重复/乱序回调返回成功应答且不改状态；金额不一致等记录异常流水并告警；回调路径在 Security/JWT/OpenAPI 中放行与文档化。
- 超时关单与竞态：启用 `@EnableScheduling`，新增 `OrderTimeoutScheduler` 按可配置间隔批量扫描 `PENDING_PAY AND expires_at <= now`，条件取消并同事务回补库存与 `ORDER_TIMEOUT:{orderNo}` 留痕；竞态时保留 `payment`、标记 `abnormal_flag`/`abnormal_reason`（`PAID_AFTER_CANCELLED` 等）、输出结构化 ERROR 告警日志，禁止静默丢单。
- 运营支付核对与适配：新增 `GET /api/admin/payments`（ADMIN，筛选 `orderNo`/`transactionId`/`status`）与 `GET /api/admin/orders?abnormal=` 异常筛选；退款同意时将 `payment.status` 更新为 `REFUNDED`（不接入微信退款 API）；同步 Web 管理后台（订单字段、异常标记/筛选、支付流水）、小程序（新字段、备注/过期展示、真实模式 `wx.requestPayment` + 结果查询、dev mock 兼容）与 OpenAPI/README/规格变更记录。

## Capabilities

### New Capabilities

- `order-payment`: M3 订单与支付能力——立即下单与快照（F3.1）、库存条件扣减防超卖（F3.2）、微信支付发起（F3.3）、支付回调验签与幂等入账（F3.4）、超时关单与库存释放（F3.5）、关单与支付竞态异常告警、运营支付流水核对（US-3）及订单/明细字段命名迁移。

### Modified Capabilities

无（既有 `platform`、`product-inventory` 等规格保持；订单字段命名与 `/pay` 响应扩展按已批准 `docs/specs/m3-order-payment.md` Q2/Q4 覆盖并同步更新受影响测试与文档）。

## Impact

- 后端：`backend/src/main/java/com/xiaofandianshang/mall/**`（entity、repository、dto、service、controller、config、security、scheduler）、`backend/src/main/resources/schema.sql`、`application.yml`、`application-dev.yml`、`application-prod.yml`、`backend/src/test/**`、`backend/pom.xml`（如需测试依赖）。
- 前端：`frontend/src/types/index.ts`、`frontend/src/api/admin.ts`、`frontend/src/views/AdminView.vue`。
- 小程序：`miniprogram/pages/cashier/**`、`pages/checkout/**`、`pages/orders/**`、`pages/order-detail/**`、`pages/reviews/**`（字段与支付流程）。
- 测试与文档：`tests/e2e/XiaoFanDianShang.spec.ts`、`README.md`、`docs/specs/m3-order-payment.md`、本 change 产物。
- 数据库：`mall_dev` 需重置重建（dev）；生产需手工 DDL 与 `expires_at`/`subtotal_cents` 回填（design 与 README 记录）。
- 契约变更：订单/明细字段重命名（`receiverAddress`、`productTitle`、`unitPriceCents`、`qty`、`subtotalCents`）、新增 `expiresAt`/`remark`/`abnormal*`/`payment`，`/pay` 返回 `{ order, payParams }`；全端与测试同步。

## Non-Goals

不实现购物车、合并下单/拆单、运费模板、优惠券/折扣/积分/分期、多支付渠道、预售订金、自动分账、发票；不接入微信支付退款 API；不改造物流发货录入（物流列 M4 写入）；不引入消息队列/Redis 延迟队列/独立告警平台/平台证书自动下载轮换；不扩展商品、分类、退款、评价既有业务规则；不改变既有 `/api/**` 鉴权与幂等规则。
