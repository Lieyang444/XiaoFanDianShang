# Tasks

## 1. OpenSpec 产物

- [x] 1.1 创建 `openspec/changes/add-m3-order-payment/`（proposal、specs/order-payment/spec.md、design、tasks）并通过严格校验。验证：`npm run openspec:validate`。

## 2. 数据层与配置

- [x] 2.1 更新 `backend/src/main/resources/schema.sql`：`orders` 字段迁移（`receiver_address`、`remark`、`expires_at`、`shipping_company`、`shipping_no`、`updated_at`、`abnormal_flag`/`abnormal_reason`、索引 `(status, expires_at)`）、`order_items` 字段迁移（`product_title`、`unit_price_cents`、`qty`、`subtotal_cents`、`idx_order_items_product`）、新建 `payment` 表（唯一 `order_no`/`transaction_id`、金额/状态/渠道 CHECK、外键与索引）。验证：重置 `mall_dev` 重启 dev 后 `DESCRIBE orders/order_items/payment` 与规格一致。
- [x] 2.2 更新实体/Mapper/DTO 字段命名与新字段：`Order`、`OrderItem`、`OrderMapper`（新列、`markPaidByPayment`、`markCancelledByTimeout`、`markAbnormal`、`findExpiredPending`、`findAll(status, abnormal)`）、`OrderItemMapper`、`OrderResponse`、`OrderItemResponse`、`Payment`/`PaymentMapper`；同步 `RefundService`/`ReviewService` 等引用。验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test-compile`。
- [x] 2.3 配置：`OrderProperties`/`WxPayProperties`、`application.yml`/`application-dev.yml`/`application-prod.yml` 的 `app.order.*`、`app.pay.*`、`app.wxpay.*`；`MallApplication` 启用 `@EnableScheduling` 与配置属性扫描。验证：`mvn -q test-compile`。

## 3. 下单、防超卖与字段迁移（F3.1/F3.2）

- [x] 3.1 `OrderService.create` 增加 `remark` 校验、`expiresAt`、`subtotalCents`、新字段快照与返回；`OrderService.cancel`/`adminList` 适配；`OrderCreateRequest` 增加 `remark`；`OrderResponse` 装配 `payment` 摘要与异常字段（先用空 payment 查询占位）。先更新 `OrderServiceTest`（红→绿）覆盖下单校验/`expiresAt`/小计/条件扣减失败回滚/取消回补/幂等。验证：`mvn -q test -Dtest=OrderServiceTest`。
- [x] 3.2 更新 `RefundServiceTest`/`Review` 相关测试与 `AdminServiceTest` 等受影响单测（字段改名、退款同意更新 `payment` `REFUNDED` 将在第 4 步实现后验证）。验证：`mvn -q test`（临时跳过新增支付测试前全绿）。

## 4. 支付网关与发起支付（F3.3）

- [x] 4.1 新增 `PayGateway`/`PayParams`/`PayPrepayCommand`、`WechatPayGateway`（APIv3 JSAPI 请求构造、Authorization/商户签名、HttpClient/替身、`payParams` 签名）、`MockPayGateway`；`PaymentService.pay` 与 `OrderController.pay` 改为返回 `{ order, payParams }`，过期 `409 ORDER_EXPIRED` + 惰性关单，状态校验/渠道校验。先写 `PaymentServiceTest` 与 `WechatPayGatewayTest`（红→绿）。验证：`mvn -q test -Dtest=PaymentServiceTest,WechatPayGatewayTest`。
- [x] 4.2 `OrderTimeoutService`（`closeExpiredOrder` 条件取消 + 回补库存 + `ORDER_TIMEOUT` 留痕）供 `PaymentService` 与调度器复用；先写 `OrderTimeoutServiceTest`（红→绿）。验证：`mvn -q test -Dtest=OrderTimeoutServiceTest`。

## 5. 支付回调、流水与超时任务（F3.4/F3.5）

- [x] 5.1 新增 `PaymentConfirmationService`（`confirm` 成功入账/重复幂等/已取消 `PAID_AFTER_CANCELLED` 异常告警/销量一次，`recordAnomaly` 金额异常 `PAYMENT_MISMATCH`）与 `PaymentMapper` 查询/更新；先写 `PaymentConfirmationServiceTest`（红→绿）。验证：`mvn -q test -Dtest=PaymentConfirmationServiceTest`。
- [x] 5.2 新增 `WechatPayCrypto`、`WechatPaySignatureVerifier`、`WechatPayNotifyService`、`WechatPayNotifyController`（`POST /api/payments/wechat/notify`，验签/解密/商户/应用/金额/币种校验、重复/乱序/非成功、`raw_callback` 限长、响应 200/401/500）；先写 `WechatPayNotifyServiceTest`（JDK 生成 RSA 密钥与 AES-GCM 密文闭环，红→绿）。验证：`mvn -q test -Dtest=WechatPayNotifyServiceTest`。
- [x] 5.3 `OrderTimeoutScheduler` 定时扫描批量到期订单（逐单独立事务、单笔异常隔离、重复/多实例幂等）；先写 `OrderTimeoutSchedulerTest`（红→绿）。验证：`mvn -q test -Dtest=OrderTimeoutSchedulerTest`。
- [x] 5.4 安全与文档兼容：`SecurityConfig` 放行回调端点，`JwtAuthenticationFilter.isPublicRequest` 放行回调路径，`OpenApiConfig` 排除回调的 `Idempotency-Key` 并补注释；更新 `OpenApiConfigTest` 断言回调端点无 `bearerAuth`/无幂等键；`AdminController` 新增 `GET /api/admin/payments`、`listOrders` 支持 `abnormal`；`RefundService.approve` 置 `payment` `REFUNDED`；更新 `RefundServiceTest`。验证：`mvn -q test`。

## 6. 客户端、测试与文档

- [x] 6.1 Web 管理后台：更新 `frontend/src/types/index.ts`、`frontend/src/api/admin.ts`、`frontend/src/views/AdminView.vue`（订单新字段、异常标记/筛选、支付流水标签页与列表、保留既有功能）。验证：`cd frontend && npm run build`。
- [x] 6.2 小程序：更新 `miniprogram/pages/{cashier,checkout,orders,order-detail}/**`（字段改名、`remark` 与 `expiresAt` 展示、真实模式 `wx.requestPayment` + 轮询、dev mock 兼容）。验证：`node --check` 相关 js。
- [x] 6.3 E2E 同步：更新 `tests/e2e/XiaoFanDianShang.spec.ts`（订单/明细字段、`payApi` 解析 `{order,payParams}`、下单 `remark`、断言新字段），确保 `npm run check` 通过（浏览器 E2E 按纪律不自动执行）。验证：`npm run check`。
- [x] 6.4 文档与 OpenAPI：更新 `README.md`（M3 接口、配置、生产 DDL/回填、回调与 mock 说明）与 `docs/specs/m3-order-payment.md` 变更记录；勾选本 tasks。验证：`npm run openspec:validate`。
- [x] 6.5 全量验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test`、`cd frontend && npm run build`、根 `npm run check`；重置 `mall_dev` 并重启 dev 后端（mock 支付），curl/脚本冒烟：下单（含 `remark`/`expiresAt`/`subtotalCents`/`ORDER_CREATE` 留痕）、并发/库存不足防超卖、发起支付（返回 `payParams`、mock 同步 `PAID`、重复点击不重复流水、过期 `409 ORDER_EXPIRED`）、回调端点匿名可达且无幂等键（非法签名返回 `401 FAIL`，或 mock 模式下验签失败应答）、运营支付流水/异常筛选权限、超时关单（秒级配置或直接 SQL 造过期订单触发任务，库存回补 `ORDER_TIMEOUT`）、取消/退款 `payment` 状态与既有订单快照；清理临时数据并恢复干净种子（1 用户、8 分类、20 商品、0 订单、0 `payment`、0 `stock_log`）；同时冒烟 `/v3/api-docs` 新端点与回调标注。验证：命令退出码、脚本输出与 mysql 直查。
