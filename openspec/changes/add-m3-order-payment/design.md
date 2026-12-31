# Design

## 1. 总体方案

按已批准 `docs/specs/m3-order-payment.md`（v0.1）及推荐默认方案 Q1～Q10 实施，技术栈沿用 Spring Boot 3.1.0（Java 21、MyBatis、MySQL 8、Spring Security、JJWT）、Vue 3 + TypeScript + Element Plus 与原生微信小程序。实施顺序：OpenSpec change → 数据层与配置 → 下单/字段迁移 → 支付网关与发起支付 → 回调与流水 → 超时关单与竞态 → 客户端/测试/文档。

## 2. 数据层与配置

### 2.1 表结构（Q2）

- `orders`：`shipping_address` 重命名为 `receiver_address VARCHAR(512) NOT NULL`；新增 `remark VARCHAR(255) NULL`、`expires_at DATETIME(3) NOT NULL`、`shipping_company VARCHAR(64) NULL`、`shipping_no VARCHAR(64) NULL`、`updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)`、`abnormal_flag TINYINT NOT NULL DEFAULT 0`、`abnormal_reason VARCHAR(255) NULL`；新增索引 `idx_orders_status_expires (status, expires_at)`；其余列与 CHECK/外键保留。
- `order_items`：`product_name` → `product_title VARCHAR(128) NOT NULL`、`price_cents` → `unit_price_cents BIGINT NOT NULL`、`quantity` → `qty INT NOT NULL`；新增 `subtotal_cents BIGINT NOT NULL CHECK (subtotal_cents >= 0)`；新增索引 `idx_order_items_product (product_id)`。
- 新建 `payment`：
  - `id BIGINT PK AUTO_INCREMENT`、`order_id BIGINT NOT NULL`（FK orders(id) ON DELETE CASCADE）、`order_no VARCHAR(64) NOT NULL`、`transaction_id VARCHAR(64) NOT NULL`、`amount_cents BIGINT NOT NULL CHECK (> 0)`、`pay_channel VARCHAR(32) NOT NULL DEFAULT 'WECHAT' CHECK IN ('WECHAT')`、`status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS' CHECK IN ('SUCCESS','EXCEPTION','REFUNDED')`、`paid_at DATETIME(3) NOT NULL`、`raw_callback JSON NULL`、`created_at`、`updated_at`；
  - 唯一约束 `uk_payment_order_no (order_no)`（订单 1:1 支付，Q6）、`uk_payment_transaction_id (transaction_id)`（回调幂等硬约束，F3.4）；索引 `idx_payment_order (order_id)`、`idx_payment_paid (paid_at)`。
- dev 重置 `mall_dev` 由 `schema.sql` 重建；生产 DDL（含 `expires_at` 回填 `created_at + INTERVAL 30 MINUTE`、`subtotal_cents = unit_price_cents * qty`、`product_title`/`unit_price_cents`/`qty` RENAME、`payment` 建表）在 README 记录。
- 种子数据（`DevDataInitializer`）无订单，不需改动；既有测试/夹具同步新字段名。

### 2.2 配置项（Q1/Q8）

- `application.yml` 增加：
  ```yaml
  app:
    order:
      expire-minutes: ${ORDER_EXPIRE_MINUTES:30}
      close-scan-interval-ms: ${ORDER_CLOSE_SCAN_INTERVAL_MS:60000}
      close-batch-size: ${ORDER_CLOSE_BATCH_SIZE:100}
    pay:
      mock: ${PAY_MOCK:false}
      notify-url: ${WXPAY_NOTIFY_URL:}
      wxpay:
        appid: ${WXPAY_APPID:}
        mchid: ${WXPAY_MCHID:}
        api-v3-key: ${WXPAY_API_V3_KEY:}
        cert-serial: ${WXPAY_CERT_SERIAL:}
        private-key-path: ${WXPAY_PRIVATE_KEY_PATH:}
        platform-cert-path: ${WXPAY_PLATFORM_CERT_PATH:}
        platform-serial: ${WXPAY_PLATFORM_SERIAL:}
        jsapi-url: ${WXPAY_JSAPI_URL:https://api.mch.weixin.qq.com/v3/pay/transactions/jsapi}
  ```
- `application-dev.yml`：`app.pay.mock: ${PAY_MOCK:true}`（dev 默认 mock，仍可覆盖为真实）；`application-prod.yml`：`app.pay.mock: ${PAY_MOCK:false}`，微信支付参数全部经环境变量注入。
- 配置属性类：`OrderProperties`（`@ConfigurationProperties("app.order")`）、`WxPayProperties`（`@ConfigurationProperties("app.pay")` 内部或独立类），`MallApplication` 增加 `@EnableScheduling` 与 `@ConfigurationPropertiesScan`（或在配置类显式 `@EnableConfigurationProperties`）。
- 凭证安全：私钥/平台证书仅从文件路径读取，不进代码库/日志/接口响应；启动时真实模式（mock=false）在发起支付/回调时惰性校验配置完整性，缺失抛 `503 PAY_NOT_CONFIGURED`。

## 3. 下单与字段迁移（F3.1/F3.2）

- 实体/Mapper：`Order` 增加 `receiverAddress`、`remark`、`expiresAt`、`shippingCompany`、`shippingNo`、`updatedAt`、`abnormalFlag`（Integer）、`abnormalReason`；`OrderItem` 改名 `productTitle`、`unitPriceCents`、`qty`、`subtotalCents`。`OrderMapper` COLUMNS/insert 同步；新增：
  - `markPaidByPayment(orderNo, paymentMethod, now)`：`UPDATE orders SET status='PAID', payment_method=?, paid_at=?, updated_at=? WHERE order_no=? AND status='PENDING_PAY'`；
  - `markCancelledByTimeout(orderNo, now)`：条件 `status='PENDING_PAY'`；
  - `markAbnormal(orderNo, reason, now)`：`UPDATE orders SET abnormal_flag=1, abnormal_reason=?, updated_at=? WHERE order_no=?`；
  - `findExpiredPending(now, limit)`：`SELECT ... WHERE status='PENDING_PAY' AND expires_at <= #{now} ORDER BY expires_at ASC, id ASC LIMIT #{limit}`；
  - `findAll(status, abnormal)` 增加 `abnormal` 过滤（`abnormal=true` 时 `AND abnormal_flag = 1`，false 时 `= 0`）。
- `OrderService.create`：校验 `remark`（去空白 ≤255，可为空）；`expiresAt = now.plusMinutes(orderProperties.getExpireMinutes())`；插入订单与明细（`subtotalCents = unitPriceCents * qty` 使用 `Math.multiplyExact`；总额同样整数分计算）；保留 `findByIdForUpdate` 快照校验 + `decreaseStock` 条件更新 + `stock_log ORDER_CREATE`；返回新 `OrderResponse`。
- `OrderService.cancel`：使用 `markCancelled`（保留 userId 条件），回补库存 `ORDER_CANCEL`；与超时关单互斥依赖条件更新。
- `OrderItemResponse` 字段改为 `id, productId, productTitle, imageUrl, unitPriceCents, qty, subtotalCents, reviewed`；`OrderResponse` 字段为 `id, orderNo, userId, username, totalAmountCents, status, receiverAddress, receiverName, receiverPhone, remark, expiresAt, shippingCompany, shippingNo, abnormalFlag, abnormalReason, paymentMethod, createdAt, paidAt, shippedAt, completedAt, cancelledAt, refundedAt, payment, items`（`payment` 为 `PaymentSummary(transactionId, payChannel, status, paidAt)` 可空，通过 `PaymentMapper.findByOrderIds` 批量装配）。
- `RefundService`/`ReviewService`/`AdminService` 适配字段改名；`RefundService.approve` 后调用 `paymentMapper.updateStatusByOrderNo(orderNo, "REFUNDED", now)`（无流水时 0 行忽略，Q7）。

## 4. 支付网关与发起支付（F3.3，Q1/Q4）

- `PayGateway` 接口：`PayParams prepay(PayPrepayCommand command)`；`PayPrepayCommand(orderNo, amountCents, description, openid, appId)`；`PayParams(appId, timeStamp, nonceStr, packageValue, signType, paySign)`。
- `WechatPayGateway`（`@Component`，`app.pay.mock=false` 时使用）：懒加载校验 `WxPayProperties`（appid/mchid/apiV3Key/certSerial/privateKeyPath/notifyUrl）；构造 APIv3 JSAPI 请求 `{ appid, mchid, description, out_trade_no: orderNo, notify_url, amount: { total: amountCents, currency: "CNY" }, payer: { openid } }`，Authorization 头 `WECHATPAY2-SHA256-RSA2048 mchid=...,nonce_str=...,signature=...,timestamp=...,serial_no=...`（私钥 RSA-SHA256 签名 `method\nurl_path\ntimestamp\nnonce\nbody\n`），HTTP 使用 JDK `java.net.http.HttpClient`（可注入/接口 `WechatPayHttpClient` 便于测试）；非 2xx 抛 `502 PAY_GATEWAY_ERROR`；成功后用商户私钥生成 `payParams`（签名串 `appId\ntimeStamp\nnonceStr\nprepay_id=...\n`）。
- `MockPayGateway`（dev mock）：不访问网络，返回形如 `MP` 前缀的模拟 `payParams`（`paySign="mock-sign"`），由 `PaymentService` 走内部确认逻辑同步成功。
- `OrderController.pay` 委托 `PaymentService.pay(userId, orderNo, paymentMethod)`（移除 `OrderService.pay` 直接置 PAID 的实现）：
  1. 校验本人订单（`findByOrderNoAndUser`，不存在 404）；状态非 `PENDING_PAY` → `409 INVALID_STATE_TRANSITION`；渠道非空且非 `WECHAT` → `400 fieldErrors.paymentMethod`；
  2. 若 `now >= expiresAt`：调用 `OrderTimeoutService.closeExpiredOrder(orderNo, now)`（事务方法，条件取消 + 回补库存 + `ORDER_TIMEOUT` 留痕）并抛 `409 ORDER_EXPIRED`；
  3. 调用 `PayGateway.prepay`（配置缺失抛 `503 PAY_NOT_CONFIGURED`，网关异常 `502 PAY_GATEWAY_ERROR`）；
  4. mock 模式：生成 `MOCK-{orderNo}-{uuid8}` 作为 `transactionId`，调用 `PaymentConfirmationService.confirm(...)` 同步入账（与真实回调同代码路径），返回 `PayResponse(order, payParams)`（订单已 `PAID`）；
  5. 真实模式：返回 `PayResponse(order(PENDING_PAY), payParams)`，不写 `payment`；
  6. `out_trade_no=orderNo` 保证重复点击不重复扣款（Q6）；`payment` 仅在确认成功/异常时写入。

## 5. 支付回调、流水与异常（F3.4/F3.5，Q5/Q9/Q10）

- `WechatPayNotifyController`：`POST /api/payments/wechat/notify`（`produces = application/json`），接收 headers（`Wechatpay-Timestamp`、`Wechatpay-Nonce`、`Wechatpay-Signature`、`Wechatpay-Serial`）与原始 body 字符串；响应直接为微信规范 JSON `{code, message}`（HTTP 200/401/500），不使用统一 `ErrorResponse`。
- `WechatPaySignatureVerifier`（纯组件，可单测）：校验时间戳窗口 ±5 分钟（`Clock`）；校验平台证书序列号（配置 `platformSerial` 与请求 `Wechatpay-Serial` 一致，证书从 `platform-cert-path` 加载 X.509 公钥）；验签串 `timestamp + "\n" + nonce + "\n" + body + "\n"` 使用 `SHA256withRSA`；失败返回 false。
- `WechatPayCrypto.decryptResource(apiV3Key, nonce, associatedData, ciphertextBase64)`：`AES/GCM/NoPadding`（GCMParameterSpec 128）解密为 UTF-8 JSON 字符串；单元测试使用 JDK `KeyPairGenerator`（RSA）与 AES 随机密钥做签验与加解密闭环。
- `WechatPayNotifyService.handleNotify(headers, body)`：
  1. 解析/校验头，调用 verifier（mock 模式与配置缺失时回调不参与 dev mock 流程；若 mock=true 且收到回调，因未配置平台证书返回 401 并记录日志）；验签/解密失败 → `401 {code:"FAIL",message:"验签失败"}`。
  2. 解析解密 JSON：`event_type` 非 `TRANSACTION.SUCCESS` 或 `trade_state != SUCCESS` → `200 SUCCESS`（乱序/非成功不改状态）。
  3. 校验 `mchid`、`appid` 与配置一致；不一致 → `401 {code:"FAIL"}`（记录 ERROR 告警，不写库）。
  4. 查询订单 `out_trade_no`：不存在 → 记录 ERROR 告警，返回 `200 SUCCESS`（微信侧无意义重试，避免重复推送；同时告警）；
  5. 金额 `amount.total` 与 `orders.total_amount_cents` 不等或币种非 `CNY`：调用 `PaymentConfirmationService.recordAnomaly(orderNo, transactionId, amountCents, rawCallback, "PAYMENT_MISMATCH")`（写 `payment` `status='EXCEPTION'` + 订单 `abnormal_flag=1`/`abnormal_reason='PAYMENT_MISMATCH'` + ERROR 告警，若 `transaction_id`/`order_no` 冲突按幂等返回）→ 返回 `200 SUCCESS`（已留痕，停止无意义重试）。
  6. 正常金额一致：调用 `PaymentConfirmationService.confirm(orderId/orderNo, transactionId, amountCents, paidAt, rawCallback)`，返回 `200 SUCCESS`。
  7. 内部异常（DB 等）→ `500 {code:"FAIL",message:"系统繁忙"}`，由微信重试（处理幂等）。
- `PaymentConfirmationService`（`@Service`）：
  - `@Transactional confirm(ConfirmPaymentCommand command)`：
    - 先查 `paymentMapper.findByTransactionId(transactionId)`：存在则校验 `orderNo` 一致后直接返回（重复回调幂等，不写库不改状态）；不一致记录 ERROR 告警并返回；
    - 查订单（`findByOrderNo`）；若 `PAID`（已有支付但不同 transaction_id 异常情况）→ DUPLICATE/冲突：尝试落 `payment` 失败则按 `uk_payment_order_no` 冲突标记异常并告警；
    - 若 `CANCELLED`：插入 `payment`（`status='SUCCESS'`，捕获 `DuplicateKeyException` 按已存在处理），调用 `orderMapper.markAbnormal(orderNo, "PAID_AFTER_CANCELLED", now)`，输出结构化 ERROR 告警（含 orderNo/transactionId/amount），**保持订单 `CANCELLED`**，不回补/扣减库存，返回成功（F3.5）；
    - 若 `PENDING_PAY`：插入 `payment`（唯一约束兜底，捕获 `DuplicateKeyException` 后查询已有并返回幂等成功）；`markPaidByPayment(orderNo, "WECHAT", paidAt/now, now)` 影响 0 行（并发被取消/已支付）→ 若订单此时 `CANCELLED` 走异常标记并告警，否则按幂等处理；影响 1 行 → 对明细调用 `productMapper.increaseSales(productId, qty)`（每笔成功支付一次）；返回成功；
    - `recordAnomaly(...)`：插入 `payment`（`status='EXCEPTION'`、`paid_at=now`、`raw_callback`），更新订单 `abnormal_flag=1`/`abnormal_reason`，输出 ERROR 日志；唯一键冲突则幂等返回已有。
- `PaymentMapper`：`insert`、`findByTransactionId`、`findByOrderNo`、`findByOrderIds`（`IN` 批量，联表订单摘要用）、`findAdmin(orderNo, transactionId, status)`（动态 `<script>` 条件，`ORDER BY p.paid_at DESC, p.id DESC`）、`updateStatusByOrderNo(orderNo, status, now)`。
- `raw_callback` 限制：应用层序列化后的原始报文字符串超过 64KB 时截断为前 64KB 并记录 WARN（保证字段不超 MySQL JSON 限制/日志不膨胀），正常报文原样 JSON 存储；响应与列表不暴露 `rawCallback`。
- 安全/OpenAPI（Q10）：`SecurityConfig` 放行 `POST /api/payments/wechat/notify`（`requestMatchers(HttpMethod.POST, "/api/payments/wechat/notify").permitAll()`）；`JwtAuthenticationFilter.isPublicRequest` 增加该精确路径（任意方法？仅 POST 该路径返回 true，避免误放行同前缀其他路径）；`IdempotencyFilter` 仅拦截已认证用户请求，匿名回调天然跳过；`OpenApiConfig` 的 `IDEMPOTENCY_EXCLUDED_PATHS` 增加 `/api/payments/wechat/notify`，受保护前缀不含 `/api/payments` 故不标注 `bearerAuth`；回调控制器 `@Operation` 说明验签与应答格式；`AdminController GET /api/admin/payments` 由 customizer 自动加 `bearerAuth`（GET 无幂等键）。
- 运营流水与异常列表：`AdminController` 新增 `GET /api/admin/payments`（参数 `orderNo`、`transactionId`、`status`；`status` 非法返回 `400`）；`AdminController.listOrders` 增加 `abnormal` 可选 Boolean 并透传 `OrderService.adminList(status, abnormal)`；`OrderService` 装配 `payment` 摘要与异常字段。

## 6. 超时关单与竞态（F3.5，Q8）

- `OrderTimeoutService`：`@Transactional closeExpiredOrder(orderNo, now)`：`orderMapper.markCancelledByTimeout(orderNo, now)` 影响 1 时遍历明细 `lockSnapshot` → `increaseStock` → `stockLogMapper.insert(reason="ORDER_TIMEOUT:"+orderNo, operatorId=null, delta=+qty, before/after)`；影响 0 返回 false。
- `OrderTimeoutScheduler`：`@Scheduled(fixedDelayString = "${app.order.close-scan-interval-ms:60000}")` 调用 `OrderTimeoutService.scanExpired()`：`LocalDateTime now = LocalDateTime.now(clock)`，`findExpiredPending(now, batchSize)` 循环逐单调用 `closeExpiredOrder`（独立事务，单笔异常 catch 记录 ERROR 不影响其他），全部幂等/多实例安全。
- 竞态：回调与定时任务各自条件更新 `orders`（`WHERE status='PENDING_PAY'`），数据库行锁保证只有一个成功；回调失败/被取消时按 §5 异常路径保留 `payment` 并标记 `abnormal_flag` 告警；已支付后定时任务影响 0 行不取消、不回补。
- 延迟关单/惰性过期：`PaymentService.pay` 检测过期时调用 `OrderTimeoutService.closeExpiredOrder` 并返回 `ORDER_EXPIRED`；定时任务仍按间隔清理。

## 7. 客户端与测试适配

- Web 管理后台：`types/index.ts` 更新 `Order`/`OrderItem` 字段（`receiverAddress`、`remark`、`expiresAt`、`shippingCompany`、`shippingNo`、`abnormalFlag`、`abnormalReason`、`productTitle`、`unitPriceCents`、`qty`、`subtotalCents`、`payment`）并新增 `Payment` 类型；`api/admin.ts` 增加 `fetchAdminPayments(params)`、`fetchAdminOrders(status, abnormal?)`；`AdminView.vue` 订单列表展示收货地址新字段、异常 tag 与异常筛选、支付流水新标签页（表格列：支付时间、订单号、交易号、金额、渠道、状态）并保持既有发货/退款/用户/分类/商品功能。
- 小程序：
  - 字段同步：`order-detail`、`orders`、`checkout`（商品行与字段）、`review`相关（如引用 `productName`）改为 `productTitle`/`unitPriceCents`/`qty`/`subtotalCents`；`checkout` 支持 `remark` 输入并展示 `expiresAt` 过期提示（`确认订单` -> 下单 payload 增加 `remark`）；`order-detail` 展示异常提示（如 `abnormalFlag`）与备注、支付信息。
  - 收银台 `cashier`：调用 `POST /api/orders/{orderNo}/pay` 取得 `{ order, payParams }`；若返回订单已 `PAID`（dev mock）则直接成功提示并跳转；否则调用 `wx.requestPayment({ timeStamp, nonceStr, package: packageValue, signType, paySign })`（`appId` 由 `payParams.appId` 提供，`package` 为 `packageValue`），支付成功后轮询 `GET /api/orders/{orderNo}`（如每 1.5 秒最多 10 次）直到 `PAID`/终态并跳转；用户取消支付提示「已取消支付」并保持在收银台便于重试；失败按统一 toast 处理。
- TDD 与测试：
  - 先红后绿更新 `OrderServiceTest`（新字段、`remark`、`expiresAt`、`subtotalCents`、条件扣减失败回滚、取消回补、快照不变）；新增 `PaymentServiceTest`（mock 网关同步成功、真实网关保持 `PENDING_PAY`、重复点击同 `out_trade_no` 不加流水、过期 `409 ORDER_EXPIRED` 惰性关单、状态冲突）、`PaymentConfirmationServiceTest`（成功入账、重复 `transaction_id` 幂等、订单已取消标记 `PAID_AFTER_CANCELLED`、金额异常 `PAYMENT_MISMATCH`、销量仅一次）、`OrderTimeoutSchedulerTest`（扫描到期、条件取消、回补库存与 `ORDER_TIMEOUT` 留痕、重复扫描幂等、不存在/已支付跳过）、`WechatPayNotifyServiceTest`（用生成 RSA 密钥/AES 密钥构造加密回调验证验签/解密/乱序/非成功/商户不符/金额不符/成功应答）、`WechatPayGatewayTest`（请求体/签名串/响应解析，HTTP 客户端替身）、`OpenApiConfigTest`（回调端点无 `bearerAuth`/无 `Idempotency-Key`）与 `OpenApiConfigTest` 现有用例保持通过。
  - 更新 `RefundServiceTest`（`qty`/`unitPriceCents`、退款同意置 `payment` `REFUNDED`）、`ReviewService`/`JacksonConfigTest`（如涉及）、`OrderServiceTest` 与 `AdminServiceTest`（新字段）。
  - TDD 例外：真实微信支付网络调用无法在本地/CI 执行，采用 `PayGateway`/`WechatPayHttpClient` 替身与 `WechatPayNotifyServiceTest` 的本地密钥闭环验证；dev 验收用 `MockPayGateway` + HTTP 冒烟；不测试真实商户扣款。真实平台证书由运维配置路径提供，单测用 JDK 生成 RSA 密钥对验证签名逻辑，X.509 证书解析路径以加载失败/成功分支的最小测试覆盖。
  - E2E 与文档：更新 `tests/e2e/XiaoFanDianShang.spec.ts` 字段名、`payApi` 解析 `{ order, payParams }`、订单请求 `remark`、断言 `receiverAddress`/`productTitle`/`unitPriceCents`/`qty`/`subtotalCents`，保持 dev mock 下 `/pay` 同步 `PAID` 使既有用例通过；更新 OpenAPI 注解与 `/v3/api-docs` 冒烟；更新 `README.md`（M3 接口、配置、生产 DDL/回填、回调地址/验签/证书、mock 说明）与 `docs/specs/m3-order-payment.md` 变更记录；重置 `mall_dev` 干净种子并清理上传/临时数据。

## 8. 文件落位

- 新增（后端）：`entity/Payment.java`、`repository/PaymentMapper.java`、`dto/PayResponse.java`、`dto/PayParamsResponse.java`、`dto/PaymentResponse.java`、`dto/PaymentSummary.java`、`dto/ConfirmPaymentCommand.java`、`service/PayGateway.java`、`service/WechatPayGateway.java`、`service/MockPayGateway.java`、`service/PaymentService.java`、`service/PaymentConfirmationService.java`、`service/WechatPayNotifyService.java`、`service/WechatPayCrypto.java`、`service/WechatPaySignatureVerifier.java`、`service/OrderTimeoutService.java`、`scheduler/OrderTimeoutScheduler.java`、`controller/WechatPayNotifyController.java`、`config/OrderProperties.java`、`config/WxPayProperties.java`；对应 `backend/src/test/java/...` 单测。
- 修改（后端）：`schema.sql`、`application*.yml`、`MallApplication.java`、`config/OpenApiConfig.java`、`config/SecurityConfig.java`、`security/JwtAuthenticationFilter.java`、`controller/OrderController.java`、`controller/AdminController.java`、`service/OrderService.java`、`service/RefundService.java`、`repository/OrderMapper.java`、`repository/OrderItemMapper.java`、`entity/Order.java`、`entity/OrderItem.java`、`dto/OrderResponse.java`、`dto/OrderItemResponse.java`、`dto/OrderCreateRequest.java`（`remark`）及相关单测。
- 修改（前端/小程序/E2E/文档）：`frontend/src/types/index.ts`、`frontend/src/api/admin.ts`、`frontend/src/views/AdminView.vue`、`miniprogram/pages/{cashier,checkout,orders,order-detail}/**`、`tests/e2e/XiaoFanDianShang.spec.ts`、`README.md`、`docs/specs/m3-order-payment.md`。
- 仅本仓库内文件，不新增根目录工具配置文件。
