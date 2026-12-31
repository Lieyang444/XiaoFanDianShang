# Tasks

## 1. 数据层与基础配置

- [x] 1.1 重构 `backend/src/main/resources/schema.sql`：users.openid/角色/状态、products.price_cents、orders 新状态机与多时间列、order_items.price_cents、refunds、idempotency_records；删除 shops/cart_items/after_sales/verification_codes。验证：重置 `mall_dev` 后启动 dev 后端建表成功。
- [x] 1.2 重构 `DevDataInitializer` 种子数据（仅 admin 运营账号、8 分类、20 个单规格商品，价格以分存储）。验证：启动日志与数据库查询一致。
- [x] 1.3 新增 `Clock`（Asia/Shanghai）与 `JacksonConfig` LocalDateTime UTC+8 序列化；移除邮件依赖与配置。验证：时间序列化单元测试与 `mvn test`。

## 2. 后端领域与接口

- [x] 2.1 金额整数分：Product/Order/OrderItem/Refund 实体与 DTO、Mapper、ProductService、ProductController（minPriceCents/maxPriceCents）、AdminService 商品增改与统计。验证：后端编译与接口测试。
- [x] 2.2 订单状态机与单商品下单：OrderService/OrderMapper/OrderController/ReviewService 改为 orderNo 路由、`{addressId, productId, quantity}`、新状态常量与原子迁移。验证：状态机单元测试。
- [x] 2.3 退款：Refund 实体/DTO/Mapper/Service/Controller 与 Admin 退款查询/同意。验证：退款状态测试。
- [x] 2.4 认证：微信登录（mock/真实）、运营登录限 ADMIN、移除注册/邮箱验证/邮件类与 `email_unverified`；AuthRequestParser、JwtAuthenticationFilter、SecurityConfig 适配。验证：认证单元测试。
- [x] 2.5 幂等过滤器 `IdempotencyFilter` 与 `idempotency_records` 存取、错误输出；清理购物车/店铺/商家/售后旧代码与接口。验证：幂等单元测试与 404 冒烟。

## 3. 后端测试

- [x] 3.1 更新既有测试（Auth 系列、AdminServiceTest、AuthStateGateFilterTest 等），删除邮件投递测试。验证：`mvn test`。
- [x] 3.2 新增金额/时间/幂等/状态机/退款/微信登录测试覆盖 GC-01～GC-15。验证：`mvn test` 全绿。

## 4. Web 管理后台

- [x] 4.1 裁剪 `frontend/` 为运营后台：路由、App、store/auth、http 幂等头、types、format、api/admin；删除买家/商家页面与模块。验证：`frontend npm run build`。
- [x] 4.2 重写登录页与 `AdminView.vue`（概览、用户、分类、商品新增/编辑/上下架、订单发货、退款同意；分↔元整数转换）。验证：构建与 Playwright。

## 5. 微信小程序

- [x] 5.1 新增 `miniprogram/` 工程、请求与金额/时间工具、页面（首页、商品、确认订单、收银台、订单列表/详情、退款、地址、我的）与登录流程。验证：文件结构检查与 `node --check` 语法检查。

## 6. 文档、E2E 与验收

- [x] 6.1 更新 `README.md` 与 `docs/specs/auth-module.md`；OpenSpec 变更规格与任务一致。验证：`npm run openspec:validate`。
- [x] 6.2 重写 `tests/e2e/XiaoFanDianShang.spec.ts` 覆盖 GC-01～GC-18（运营后台 UI + API）。验证：`npm run test:e2e`。
- [x] 6.3 全量验收：重置 `mall_dev`，运行 `mvn test`、`frontend npm run build`、`npm run check`、`npm run test:e2e` 与接口冒烟，确认种子数据干净。验证：全部通过并记录证据。
