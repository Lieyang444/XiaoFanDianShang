# Design

## 1. 总体方案

按已批准规格 `docs/specs/platform-conventions-migration.md` 实施，分五层：数据层 → 后端领域与安全层 → Web 管理后台 → 微信小程序 → 测试与文档。技术栈延续现有 Spring Boot 3.1.0（Java 21、MyBatis、MySQL 8、Spring Security、JWT）与 Vue 3 + TypeScript + Element Plus；小程序采用原生 WXML/WXSS/JS，不引入跨端框架。

## 2. 数据层决策

- 金额全部采用 `BIGINT` 分：`products.price_cents`、`orders.total_amount_cents`、`order_items.price_cents`、`refunds.amount_cents`；Java 使用 `Long`/`long`，禁止 `BigDecimal` 参与金额。
- 时间列使用 `DATETIME(3)` 存 UTC+8 本地时刻；应用通过注入的 `Clock.system(ZoneId.of("Asia/Shanghai"))` 生成时间，所有响应经自定义 Jackson 序列化器输出 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`；请求解析不接受客户端时间。
- 订单保留 1 行 `order_items`（由服务层强制单商品），便于评价与历史快照；状态列增加 CHECK 约束，初始 `PENDING_PAY`。
- 退款改用 `refunds` 表（`refund_no` 唯一、`order_id` 唯一），不提供驳回路径以遵守单向推进。
- 幂等采用 `idempotency_records` 表，唯一键 `(actor_type, actor_id, method, route_key, idempotency_key)`，保存请求指纹与成功响应快照（24h）。选择过滤器而非逐接口改造，保证所有写接口覆盖一致。

## 3. 认证决策

- 运营后台登录保留 `POST /api/auth/login`，仅 `ADMIN` 可成功；种子仅保留 `admin/admin123` 与买家通过微信登录自动创建。
- 买家登录新增 `POST /api/auth/wechat-login`：`app.wechat.mock=true`（dev）用 `mock_` + SHA-256(code) 稳定映射 openid；生产调用微信 `jscode2session`。`users.openid` 唯一，重复登录复用账号。
- 删除买家注册/邮箱验证/邮件通道与 `email_unverified` 状态；`users.role` 仅 `BUYER`/`ADMIN`。

## 4. 幂等过滤器

`IdempotencyFilter` 位于 `JwtAuthenticationFilter` 之后、授权之前：仅拦截 `/api/**` 的 `POST/PUT/PATCH/DELETE`（排除 `/api/auth/login`、`/api/auth/wechat-login`）且已认证请求。读取请求体缓存并计算 SHA-256 指纹；先插入占位记录（`response_status=0`），`DuplicateKeyException` 时比较指纹决定重放、`409 IDEMPOTENCY_KEY_REUSED` 或 `409 IDEMPOTENCY_IN_PROGRESS`；链执行后仅缓存 2xx 响应，其他删除占位记录允许重试。响应体通过包装器捕获。

## 5. 状态机与单号

- 状态常量与迁移表集中在 `OrderService`：`PENDING_PAY→PAID/CANCELLED`、`PAID→SHIPPED/REFUNDING`、`SHIPPED→COMPLETED/REFUNDING`、`REFUNDING→REFUNDED`；Mapper 使用带原状态条件的原子 `UPDATE ... WHERE order_no = ? AND status = ?`，影响 0 行返回 `409 INVALID_STATE_TRANSITION`。
- `order_no`/`refund_no` 服务端生成（`ORD`/`REF` + 时间戳 + 随机数），DB 唯一约束；插入冲突最多重试 3 次。
- 退款申请仅 PAID/SHIPPED；同意退款时订单 `REFUNDING→REFUNDED` 并回补库存；不提供驳回接口。

## 6. 前端与小程序

- `frontend/` 仅保留运营后台路由 `/login`、`/admin`，使用 Element Plus 重写 `AdminView.vue` 为概览/用户/分类/商品/订单/退款标签页；金额展示统一 `formatPriceCents`；Axios 写请求自动附加 `Idempotency-Key`。
- `miniprogram/` 原生小程序：`utils/request.js` 封装 baseUrl、Bearer、幂等键与错误处理；页面覆盖首页/搜索、商品详情、确认订单、收银台、订单列表/详情、退款记录、地址与我的。
- 小程序无法在无微信开发者工具环境自动化 UI 测试，以 API 自动化测试、管理端 Playwright 与手动验收清单验证（已在批准规格第 6 节 Q9 说明）。

## 7. 验证方式

- 后端：`mvn test`（单元/契约测试覆盖金额、时间、幂等、状态机、退款、认证与接口冒烟）；dev 后端启动并做 HTTP 冒烟。
- 前端：`frontend npm run build`。
- 根工具链：`npm run check`（含 OpenSpec 严格校验）。
- E2E：改写 `tests/e2e/XiaoFanDianShang.spec.ts` 为面向运营后台 + API 的 GC-01～GC-18 场景，`npm run test:e2e`。
- 验收前重置 `mall_dev` 并确认种子数据仅含运营账号、分类与单规格商品。
