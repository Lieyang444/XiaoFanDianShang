# XiaoFanDianShang

XiaoFanDianShang 仓库当前包含以下内容：

1. **双端电商平台（`backend/` + `frontend/` + `miniprogram/`）**：遵循全局平台约定 `docs/specs/platform-conventions-migration.md` 与 OpenSpec 规格 `openspec/changes/refactor-platform-conventions/specs/platform/spec.md`（GC-01～GC-18）。
   - 终端：**微信小程序（买家）** + **Web 管理后台（运营）**，不提供原生 App 或独立 H5。
   - 角色：买家（微信用户，`BUYER`）与运营（后台管理员，`ADMIN`，MVP 单人单角色，不做权限分级）。
   - 业务：单规格商品、无购物车、无促销与优惠券、无运费模板、无多商户，单笔订单仅含 1 个商品。
   - 金额：所有金额以整数「分」存储与传输（`BIGINT` / `Long`），禁止浮点运算，展示层按整数分格式化为元。
   - 时间：服务端统一记录 UTC+8，响应序列化为带 `+08:00` 的 ISO 8601（`yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`），不接受客户端时间字段。
   - 幂等：所有写接口（两个登录入口除外）必须携带 `Idempotency-Key`，支持重放、冲突检测与并发保护；`order_no` / `refund_no` 全局唯一且由服务端生成。
   - 订单状态机：`PENDING_PAY → PAID → SHIPPED → COMPLETED`，旁路 `CANCELLED`、`REFUNDING`、`REFUNDED`，仅允许单向推进；退款可由 `PAID` 或 `SHIPPED` 进入。
2. **AI Coding 工程流程与既有 Todo 模块**：以 Harness + OpenSpec + Superpowers 初始化的流程文件（`AGENTS.md`、`harness/`、`openspec/`、`skills/` 等），以及早期实现的单用户私有 Todo REST/JSON API（`src/todo/`、`tests/`、`docs/specs/todo-module.md`）。

**所有后续生成的文件统一保存在本仓库内**，目录与命名约定见 `docs/project-structure.md`。

## 电商平台（双端）

### 项目结构

```text
XiaoFanDianShang/
├── backend/                          # Spring Boot 3.1.0 + Java 21 + MyBatis + MySQL + Spring Security + JWT
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/xiaofandianshang/mall/
│       │   ├── MallApplication.java
│       │   ├── entity/               # User、Category、Product、UserAddress、Order、OrderItem、Review、Refund、IdempotencyRecord
│       │   ├── dto/                  # 请求/响应记录（金额均为 *Cents 整数字段）
│       │   ├── repository/           # MyBatis Mapper（注解 SQL，状态迁移带原状态条件）
│       │   ├── service/              # Auth/Product/Order/Refund/Review/Address/Category/Admin Service
│       │   ├── controller/           # Auth/User/Product/Category/Address/Order/Refund/Review/Admin Controller
│       │   ├── config/               # SecurityConfig、TimeConfig(Clock Asia/Shanghai)、JacksonConfig、GlobalExceptionHandler、DevDataInitializer 等
│       │   └── security/             # JwtTokenProvider、JwtAuthenticationFilter、IdempotencyFilter、ApiErrorWriter 等
│       ├── main/resources/
│       │   ├── application.yml       # 公共配置，默认 dev profile
│       │   ├── application-dev.yml   # 本地 MySQL + 自动建表 + 微信 mock 登录
│       │   ├── application-prod.yml  # 全部通过环境变量注入，不自动执行 SQL
│       │   └── schema.sql            # users / categories / products / user_addresses / orders / order_items / reviews / refunds / idempotency_records
│       └── test/java/...             # 金额/时间/幂等/状态机/退款/微信登录/认证单元与契约测试
├── frontend/                         # Web 运营管理后台（Vue 3 + TypeScript + Vite + Element Plus + Pinia + Axios）
│   └── src/
│       ├── api/                      # http.ts（自动附加 Idempotency-Key）、auth.ts、admin.ts、categories.ts
│       ├── store/auth.ts             # 运营登录态（ADMIN）
│       ├── router/index.ts           # 仅 /login 与 /admin，根路径与旧路由重定向
│       ├── types/、utils/format.ts   # 新类型、整数分↔元转换与状态文案
│       └── views/                    # LoginView.vue、AdminView.vue（概览/用户/分类/商品/订单/退款单）
└── miniprogram/                      # 原生微信小程序（买家端）
    ├── project.config.json / app.js / app.json / app.wxss
    ├── utils/request.js              # baseUrl、Bearer、Idempotency-Key、401 跳登录、错误解析
    ├── utils/format.js               # 整数分→元、UTC+8 时间格式化、状态文案
    └── pages/                        # index、product、checkout、cashier、orders、order-detail、refunds、address、profile
```

根目录的 `.gitignore` 已覆盖 `backend/target/`、`frontend/node_modules/`、`frontend/dist/` 等构建产物；根 `eslint.config.mjs` 忽略 `backend/**`、`frontend/**`、`miniprogram/**`，各子项目独立构建。

### 后端（Spring Boot 3.1.0 + Java 21）

依赖：`spring-boot-starter-web`、`spring-boot-starter-security`、`mybatis-spring-boot-starter`（3.0.3）、`mysql-connector-j`、`jjwt`（0.11.5，api/impl/jackson）、`lombok`、`spring-boot-starter-test`。

- **认证与角色**：
  - `POST /api/auth/login`：运营账号密码登录，仅 `ADMIN` 可成功（非运营账号返回 `403 FORBIDDEN`；凭据错误统一 `401 INVALID_CREDENTIALS`）。
  - `POST /api/auth/wechat-login`：买家微信登录 `{ "code": "...", "nickname"?: "...", "avatarUrl"?: "..." }`；`app.wechat.mock=true`（dev 默认）时以 `mock_` + `SHA-256(code)` 前 32 位生成稳定 openid，生产环境（`WECHAT_APPID`/`WECHAT_SECRET`）调用微信 `jscode2session`，失败或 `errcode != 0` 返回 `502 WECHAT_LOGIN_FAILED` 且不建用户。`users.openid` 唯一，重复登录复用同一 `BUYER` 账号，携带昵称/头像时更新档案；新买家默认昵称「微信用户」+ 4 位，头像默认 `null`。
  - 不再提供买家注册、邮箱验证码与邮件通道，`email_unverified` 状态与 `MERCHANT` 角色已移除。
  - `GET`/`PUT`/`DELETE /api/users/me` 查询、更新资料（`{ nickname?, avatarUrl?, phone? }`，至少一个字段，`avatarUrl` 可传 `null` 清除）、注销账号（M1 保留不扩展）；`POST /api/users/me/avatar` 上传头像（multipart 字段 `file`，≤2MB，jpeg/png/webp，校验魔数，UUID 命名，`413 PAYLOAD_TOO_LARGE`/`415 UNSUPPORTED_MEDIA_TYPE`/`400 INVALID_REQUEST`）；`GET /api/files/avatars/{name}` 公开只读。
  - **手机号绑定与脱敏（M1）**：手机号统一校验 `^1[3-9]\d{9}$`（地址、资料、下单）；`POST /api/orders` 请求体为 `{ addressId, productId, quantity, contactPhone }`，校验通过后在同一流程更新 `users.phone` 与订单 `orders.receiver_phone` 快照；`PhoneUtils.maskPhone` 将 11 位号码脱敏为 `138****0000`，运营接口（`/api/admin/users`、`/api/admin/orders` 含发货）与 `UserResponse.phone` 返回脱敏值，买家本人 `GET /api/orders/{orderNo}` 保留完整 `receiverPhone`，日志不输出完整手机号与 `code`/`session_key`（dev 将 `com.xiaofandianshang.mall.repository` 日志级别设为 `INFO`，避免 MyBatis SQL 参数日志打印完整手机号）。
  - JWT 使用 HS256 签名（`Authorization: Bearer <token>`），`JwtAuthenticationFilter` 每次请求从数据库加载用户并执行状态门禁。
  - **账号状态机**：`active` → `200`，`locked` → `423 ACCOUNT_LOCKED`，`deleted` → `401 ACCOUNT_DELETED`；运营通过 `POST /api/admin/users/{id}/status` 提交 `{"status":"active"|"locked"}` 锁定/解锁，`deleted` 为不可逆终态。
  - **安全边界**：所有响应、错误与日志禁止包含 `password_hash`/`password`/`salt` 等敏感字段。
  - 公开：`POST /api/auth/login`、`POST /api/auth/wechat-login`、`GET /api/products/**`、`GET /api/categories/**`、`GET /api/files/avatars/**`；`ADMIN`：`/api/admin/**`；其余 `/api/users/**`、`/api/addresses/**`、`/api/orders/**`、`/api/refunds/**`、`/api/reviews/**` 需要登录。
- **金额**：`products.price_cents`、`orders.total_amount_cents`、`order_items.price_cents`、`refunds.amount_cents` 均为 `BIGINT` 分；Java 使用 `Long`/`long` 与 `Math.multiplyExact`；Jackson 拒绝小数与字符串到整数金额的强制转换；查询参数使用 `minPriceCents` / `maxPriceCents`。
- **时间**：`Clock` 为 `Clock.system(ZoneId.of("Asia/Shanghai"))`（`TimeConfig`），`JacksonConfig` 将 `LocalDateTime` 序列化为 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`；请求体出现 `createdAt` 等未知时间字段返回 `400 INVALID_REQUEST`。dev JDBC 使用 `connectionTimeZone=+08:00&forceConnectionTimeZoneToSession=true`。
- **幂等**：`IdempotencyFilter` 拦截 `/api/**` 中已认证的 `POST/PUT/PATCH/DELETE`（两个登录入口除外）：缺少 `Idempotency-Key` 返回 `400 IDEMPOTENCY_KEY_REQUIRED`，格式不符合 `^[A-Za-z0-9._:-]{8,128}$` 返回 `400 INVALID_IDEMPOTENCY_KEY`；作用域 `(actor_type, actor_id, method, route_key, idempotency_key)`，指纹为 `sha256(method + path + query + sha256(body))`；相同键同指纹重放首次 2xx 状态码与响应体，不同指纹返回 `409 IDEMPOTENCY_KEY_REUSED`，处理中返回 `409 IDEMPOTENCY_IN_PROGRESS`；非 2xx 响应删除占位记录允许重试；记录保留 24 小时。
- **订单状态机**：`PENDING_PAY → PAID → SHIPPED → COMPLETED`，旁路 `CANCELLED`（仅 `PENDING_PAY`，回补库存）、`REFUNDING`（仅 `PAID`/`SHIPPED`）、`REFUNDED`（运营同意退款后回补库存）；非法迁移返回 `409 INVALID_STATE_TRANSITION`。支付方式仅 `WECHAT`（模拟支付）。下单请求 `{ addressId, productId, quantity, contactPhone }`（`quantity` 1–99，`contactPhone` 必填 11 位大陆手机号），单笔订单仅 1 条 `order_items`；幂等重放不重复更新档案或扣减库存。单号由服务端生成：`ORD`/`REF` + `yyyyMMddHHmmssSSS` + 6 位随机数，插入冲突重试 3 次，数据库唯一约束兜底。
- **退款**：`refunds` 表以 `refund_no` 唯一、`order_id` 唯一管理；买家 `POST /api/orders/{orderNo}/refunds` 仅 `PAID`/`SHIPPED` 可申请，运营 `POST /api/admin/refunds/{refundNo}/approve` 同意后订单进入 `REFUNDED` 并回补库存，不提供驳回路径。
- **多环境配置**：`application.yml` 中 `spring.profiles.active: ${SPRING_PROFILES_ACTIVE:dev}`。
  - `dev`：连接 `jdbc:mysql://localhost:3306/mall_dev`（默认 `root/123456`，可用 `DB_USERNAME`/`DB_PASSWORD`/`DB_URL` 覆盖），启动时执行 `schema.sql`；`DevDataInitializer` 在 `categories` 为空时写入种子数据（运营账号 `admin/admin123`、8 个分类、20 个单规格商品，价格以分存储），`app.wechat.mock=true`。
  - `prod`：`DB_URL`、`DB_USERNAME`、`DB_PASSWORD`、`JWT_SECRET` 必须由环境变量提供；`WECHAT_APPID`/`WECHAT_SECRET` 用于真实微信登录，`WECHAT_MOCK` 默认 `false`；`CORS_ALLOWED_ORIGINS` 可选（默认 `https://your-domain.example.com`）；`APP_UPLOAD_DIR` 可选（默认运行目录下 `uploads`，从 `backend/` 启动即 `backend/uploads`，头像落盘于其下 `avatars/`，已 gitignore）；`spring.sql.init.mode: never`。
  - **生产 DDL 变更（M1，需手工执行）**：`ALTER TABLE users ADD COLUMN avatar_url VARCHAR(512) NULL, ADD COLUMN phone VARCHAR(20) NULL;`
  - **multipart 限制**：`spring.servlet.multipart.max-file-size=2MB`、`max-request-size=3MB`。

#### 开发种子账号

| 账号 | 密码 | 角色 | 说明 |
|---|---|---|---|
| `admin` | `admin123` | `ADMIN` | 运营后台管理员（用户、分类、商品、订单发货、退款同意） |

买家账号不预置，通过小程序 `wx.login` → `POST /api/auth/wechat-login` 自动创建；dev 环境可用任意 `code` 通过 mock 登录（同一 `code` 映射同一买家）。

> M1 在 `users` 表新增 `avatar_url`、`phone` 列；dev 库重置后由 `schema.sql` 自动重建。旧版本 `mall_dev` 库表结构不兼容时，请先重置数据库（`DROP DATABASE mall_dev; CREATE DATABASE mall_dev DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;`）再启动后端重新建表并写入种子数据。

#### API 摘要

| 方法 | 路径 | 认证 | 说明 |
|---|---|---|---|
| `POST` | `/api/auth/login` | 否 | 运营账号密码登录，返回 `{ token, user }`（仅 `ADMIN`） |
| `POST` | `/api/auth/wechat-login` | 否 | 买家微信登录 `{ code, nickname?, avatarUrl? }`，返回 `{ token, user }` |
| `GET` / `PUT` / `DELETE` | `/api/users/me` | 是 | 当前用户信息（含 `avatarUrl`、脱敏 `phone`）/ 更新资料 `{ nickname?, avatarUrl?, phone? }` / 注销账号（204） |
| `POST` | `/api/users/me/avatar` | 是 | 上传头像（multipart 字段 `file`，≤2MB，jpeg/png/webp），返回 `UserResponse` |
| `GET` | `/api/files/avatars/{name}` | 否 | 读取头像文件（公开只读，防路径穿越） |
| `GET` | `/api/categories` | 否 | 分类列表 |
| `GET` | `/api/products?keyword=&categoryId=&minPriceCents=&maxPriceCents=&sort=&page=1&size=12` | 否 | 上架商品搜索/筛选/排序分页 |
| `GET` | `/api/products/{id}` | 否 | 商品详情（`{ product, ratingAvg, reviewCount }`） |
| `GET` / `POST` / `PUT` / `DELETE` | `/api/addresses`、`/api/addresses/{id}` | 是 | 收货地址列表与增改删 |
| `POST` | `/api/orders` | 是 | 下单 `{ addressId, productId, quantity, contactPhone }`（201，单商品，同步绑定 `users.phone` 与订单快照） |
| `GET` | `/api/orders?status=`、`/api/orders/{orderNo}` | 是 | 本人订单列表（可按状态过滤）/ 详情 |
| `POST` | `/api/orders/{orderNo}/pay`、`/cancel`、`/confirm` | 是 | 支付 `{ paymentMethod: "WECHAT" }` / 取消（仅待支付，回补库存）/ 确认收货（仅已发货） |
| `GET` | `/api/products/{productId}/reviews`、`/api/reviews/mine` | 否 / 是 | 商品评价列表 / 我的评价 |
| `POST` | `/api/orders/{orderNo}/reviews` | 是 | 评价订单商品 `{ rating, content }`（仅已完成订单） |
| `POST` / `GET` | `/api/orders/{orderNo}/refunds`、`/api/refunds/mine` | 是 | 申请退款 `{ reason, description }`（201，仅 `PAID`/`SHIPPED`）/ 我的退款记录 |
| `GET` | `/api/admin/stats` | ADMIN | 概览：`userCount`、`productCount`、`orderCount`、`pendingRefundCount`、`totalSalesCents` |
| `GET` / `POST` | `/api/admin/users`、`/api/admin/users/{id}/status` | ADMIN | 用户列表（`phone` 为脱敏值）/ 锁定或解锁（`status` 取 `active`/`locked`） |
| `GET` / `POST` / `PUT` / `DELETE` | `/api/admin/categories`、`/api/admin/categories/{id}` | ADMIN | 分类增改删查 |
| `GET` / `POST` / `PUT` / `POST` | `/api/admin/products`、`/api/admin/products/{id}`、`/api/admin/products/{id}/status` | ADMIN | 商品列表 / 新增（201）/ 编辑 / 上下架 |
| `GET` / `POST` | `/api/admin/orders`、`/api/admin/orders/{orderNo}/ship` | ADMIN | 订单查询（可按状态过滤，`receiverPhone` 为脱敏值）/ 发货（仅 `PAID`） |
| `GET` / `POST` | `/api/admin/refunds`、`/api/admin/refunds/{refundNo}/approve` | ADMIN | 退款单列表 / 同意退款（`REFUNDING → REFUNDED` 并回补库存） |

旧接口 `/api/auth/register`、`/api/auth/verify-email`、`/api/cart/**`、`/api/shops/**`、`/api/merchant/**`、`/api/after-sales/**` 已移除，访问返回 `404 ROUTE_NOT_FOUND`。

错误响应统一为 `{ "error": { "code", "message", "fieldErrors"? } }`，由 `GlobalExceptionHandler`、`SecurityConfig` 与 `JwtAuthenticationFilter` 输出；响应头带 `Cache-Control: no-store`。错误码包括 `INVALID_REQUEST`、`INVALID_CREDENTIALS`、`UNAUTHENTICATED`、`ACCOUNT_LOCKED`、`ACCOUNT_DELETED`、`WECHAT_LOGIN_FAILED`、`FORBIDDEN`、`USER_NOT_FOUND`、`INVALID_STATE_TRANSITION`、`IDEMPOTENCY_KEY_REQUIRED`、`INVALID_IDEMPOTENCY_KEY`、`IDEMPOTENCY_KEY_REUSED`、`IDEMPOTENCY_IN_PROGRESS`、`ROUTE_NOT_FOUND`、`METHOD_NOT_ALLOWED`、`UNSUPPORTED_MEDIA_TYPE`、`PAYLOAD_TOO_LARGE`、`INTERNAL_ERROR`。

#### 启动后端

前置：JDK 21+、Maven 3.9+、MySQL 8（dev 模式会自动创建 `mall_dev` 库，账号默认 `root/123456`，可通过 `DB_USERNAME`/`DB_PASSWORD`/`DB_URL` 覆盖）。

```bash
cd backend
mvn spring-boot:run                 # 默认 dev profile，http://localhost:8080
mvn test                            # 运行后端单元/契约测试（不依赖数据库）
```

生产环境示例：

```bash
cd backend
mvn -DskipTests package
SPRING_PROFILES_ACTIVE=prod DB_URL=jdbc:mysql://db-host:3306/mall DB_USERNAME=mall DB_PASSWORD=*** JWT_SECRET=<至少32字节> WECHAT_APPID=*** WECHAT_SECRET=*** java -jar target/mall-backend-0.0.1-SNAPSHOT.jar
```

Windows PowerShell 下用 `$env:SPRING_PROFILES_ACTIVE="prod"` 等方式设置环境变量。

### Web 管理后台（Vue 3 + TypeScript + Vite）

依赖：`vue`、`vue-router`、`pinia`、`element-plus`、`axios`；开发依赖：`vite`、`@vitejs/plugin-vue`、`typescript`、`vue-tsc`、`@types/node`。

- **形态**：仅保留运营登录页 `/login` 与后台管理页 `/admin`，根路径与旧买家/商家路由（`/cart`、`/orders`、`/seller` 等）统一重定向到 `/admin`（未登录时守卫再重定向到 `/login`）。
- **页面**：登录页（运营账号密码）；后台管理（标签页：数据概览、用户管理、分类管理、商品管理、订单管理、退款单），支持商品新增/编辑（元 ↔ 整数分转换，禁止浮点）、上下架、订单筛选与发货、退款同意、用户锁定/解锁。
- **金额与时间**：`utils/format.ts` 的 `formatPrice(cents)` 以整数分拆分元与分输出 `¥79.00`，`yuanToCents` / `centsToYuanInput` 仅做字符串/整数运算；状态文案与新状态机一致（`PENDING_PAY` 待支付、`PAID` 已支付待发货、`SHIPPED` 已发货、`COMPLETED` 已完成、`CANCELLED` 已取消、`REFUNDING` 退款中、`REFUNDED` 已退款）。
- **幂等**：`api/http.ts` 为写请求自动生成并附加 `Idempotency-Key`（两个登录入口除外），同一请求配置重试时复用已有键。
- **登录与错误提示**：登录页提交前校验账号/密码非空（失败不发请求），仅向 `POST /api/auth/login` 发送 `{ username, password }`（去首尾空白）；错误映射为内联提示（`data-testid="login-error"`）：`INVALID_CREDENTIALS`「用户名或密码错误」、`FORBIDDEN`「仅运营账号可登录管理后台」、`ACCOUNT_LOCKED`「账号已被锁定，请联系平台管理员」、`ACCOUNT_DELETED`「账号已注销」；`fieldErrors` 回显到对应字段，修改输入即清除错误；成功后持久化 `mall_token` / `mall_user` 并跳转安全 `redirect`（仅站内路径，非法值回退 `/admin`）。已登录 `ADMIN` 访问 `/login` 重定向 `/admin`；`/register`、`/verify-email` 等旧路由重定向 `/login`。
- **会话校验与过期重定向**：路由守卫对需要登录的页面异步调用 `GET /api/users/me` 校验会话（同一页面生命周期仅首次），失败则清理 `mall_token` 与 `mall_user` 并跳转 `/login?redirect=<原路径>&reason=expired`，登录页展示 `data-testid="login-expired-notice"`「登录已过期，请重新登录」；非 `ADMIN` 会话清理并提示「仅运营账号可访问管理后台」。非登录接口返回 401 同样清理会话并带 `redirect` 与 `reason=expired` 跳转。
- **退出登录**：顶栏展示当前运营昵称/账号（`data-testid="header-user"`）与「退出登录」按钮（`data-testid="logout-btn"`），退出后清理会话、提示「已退出登录」并跳转 `/login`。
- **路由守卫**：`/admin` 需要已登录的 `ADMIN` 账号；已登录访问 `/login` 跳转 `/admin`。

#### 启动前端

前置：Node.js ≥ 22.20.0、npm。

```bash
cd frontend
npm install
npm run dev          # http://localhost:5173（/api 代理到 http://localhost:8080）
npm run build        # vue-tsc --noEmit && vite build
npm run preview      # 预览构建产物
```

### 微信小程序（买家端，原生 WXML/WXSS/JS）

`miniprogram/` 为原生微信小程序工程（不引入跨端框架），在微信开发者工具中导入该目录即可预览，`project.config.json` 已关闭域名校验（`urlCheck: false`），本地默认请求 `http://localhost:8080`（真机调试时改为局域网地址，修改 `utils/request.js` 的 `BASE_URL` 或 `app.js` 的 `globalData.baseUrl`）。

- **请求与幂等**：`utils/request.js` 自动附加 `Authorization: Bearer <token>`，所有写接口自动携带 `Idempotency-Key`（两个登录入口除外）；收到 401（非登录接口）时清除会话并**单飞静默重新登录**（`wx.login` → `POST /api/auth/wechat-login`），成功后复用原 `Idempotency-Key` 重试原请求一次；静默登录失败或重试仍 401 时不再自动重试，跳转「我的」页并提示（`ACCOUNT_LOCKED`/`ACCOUNT_DELETED`/`WECHAT_LOGIN_FAILED`）。统一解析 `{ error: { code, message, fieldErrors } }`。
- **金额与时间**：`utils/format.js` 以整数分拆分元与分（`formatPrice`），时间按服务端 `+08:00` 时间戳直接展示（不做本地时区换算）。
- **页面**：首页/搜索、商品详情、确认订单（「履约联系电话」输入并随下单提交 `contactPhone`）、收银台、订单列表、订单详情（支付/取消/确认收货/申请退款/评价）、退款记录、收货地址（11 位大陆手机号校验）、我的（`wx.login` → `POST /api/auth/wechat-login` 登录/退出；展示头像/昵称/脱敏手机号，支持编辑资料 `chooseAvatar` 上传头像与昵称保存，可跳过不阻断）。

### 电商平台快速开始

1. 启动本地 MySQL（确认 `root` 密码或设置 `DB_USERNAME` / `DB_PASSWORD`）。
2. `cd backend && mvn spring-boot:run`，首次启动自动建表并写入种子数据（`admin/admin123`、8 分类、20 商品）。
3. 另开终端 `cd frontend && npm install && npm run dev`，浏览器访问 `http://localhost:5173`，使用 `admin / admin123` 登录运营后台。
4. 微信开发者工具导入 `miniprogram/` 预览买家端，使用任意 `code` 通过 dev mock 微信登录。

### E2E 测试（Playwright）

- 测试文件：`tests/e2e/XiaoFanDianShang.spec.ts`，覆盖平台规格的 GC-01～GC-18 场景（运营后台 UI + API，测试开头以 `WHEN/THEN` 注释标注对应验收场景）；配置文件：`playwright.config.ts`。
- 约束：测试地址默认 `http://localhost:5173`（可用 `E2E_BASE_URL` 覆盖）；`desktop` 项目 1280×720、`mobile` 项目 375×667；单测试超时 30 秒；`beforeEach` 统一导航；失败时保留 Playwright 失败截图、trace 与 HTML 报告（`playwright-report/`）。
- 前置：MySQL 已启动并写入 dev 种子数据；后端（8080）与前端（5173）均在运行。测试通过 `/api` 以随机买家 `code` 创建独立买家、地址、订单与退款单，不依赖历史数据（运营账号 `admin/admin123` 为种子账号）。小程序端以 API 自动化测试覆盖，不在 Playwright 中驱动微信开发者工具。

```bash
npm run test:e2e           # 桌面端 + 移动端全量执行
npm run test:e2e:desktop   # 仅桌面端 1280×720
npm run test:e2e:mobile    # 仅移动端 375×667
```

## AI Coding 工程流程

仓库同时保留了 AI Coding 的三层工程流程，与电商平台代码互不影响：

| 层 | 回答的问题 | 落点 |
|---|---|---|
| **Harness（约束层）** | AI 如何在可靠的环境里工作与验证？ | `AGENTS.md`、`harness/`、`scripts/`、`.github/workflows/` |
| **OpenSpec（规格层）** | 到底要建什么，怎样才算完成？ | `openspec/`、`.agents/skills/openspec-*` |
| **Superpowers（方法层）** | 从想法到交付应该怎样一步步做？ | `skills/`、`.agents/skills/`、`.codebuddy/skills/` |

- 流程与技能目录：`harness/`（环境契约、命令面、反馈映射、护栏）、`skills/`（方法层正文，唯一事实源）、`docs/workflow.md`、`docs/project-structure.md`。
- OpenSpec：`npm run openspec -- list` 查看 change；`npm run openspec:validate` 严格校验；平台改造规格见 `openspec/changes/refactor-platform-conventions/`。
- `npm run check` 是根工具链（Todo 模块）的唯一「绿」标准：结构/技能一致性 + OpenSpec 校验 + 根应用的 lint / typecheck / vitest / build。

## Todo API（既有模块）

单用户私有 Todo 待办清单 REST/JSON API，源码在 `src/todo/`，测试在 `tests/`，规格见 `docs/specs/todo-module.md`（v1.1）与 `openspec/changes/add-todo-module/`：

- 接口：`POST /api/todos`（201）、`GET /api/todos`（支持 `status`/`keyword`/`page`/`pageSize`）、`GET`/`PATCH`/`DELETE /api/todos/{todoId}`；
- 本地认证：默认 `local-loopback`，仅接受来自 loopback 的请求并映射为 `local-owner`；生产宿主需自行提供真实身份认证、CSRF 防护、HTTPS 与限流；
- 存储：`node:sqlite`，运行时数据库 `resources/data/todo.sqlite` 已被 `.gitignore` 忽略。

```bash
npm install
npm run check        # 根工具链唯一验证入口（不包含 backend/frontend）
npm run build        # 编译 Todo API 到 dist/
npm start            # 启动 Todo API，默认 http://127.0.0.1:3000
```

| 根命令 | 作用 |
|---|---|
| `npm run check` | 目录与技能一致性 + OpenSpec 严格校验 + lint + typecheck + 全部测试 + build |
| `npm run lint` / `npm run typecheck` | ESLint / TypeScript 严格检查（仅根工具链，已忽略 `backend/**`、`frontend/**`） |
| `npm run test` | 运行 `tests/**/*.test.ts` 全部 Vitest 测试 |
| `npm run skills:sync` | 修改 `skills/` 后同步项目技能副本 |
| `npm run openspec -- list` | 查看进行中的 change |
| `npm run openspec:validate` | 只跑 OpenSpec 严格校验 |

## 来源与许可

- OpenSpec 工作流与配置结构来自 [Fission-AI/OpenSpec](https://github.com/Fission-AI/OpenSpec)（MIT），以 `@fission-ai/openspec@2.5.0` 官方 CLI 初始化。
- 项目技能改写自 [obra/superpowers](https://github.com/obra/superpowers)（MIT, Copyright © 2025 Jesse Vincent），许可全文见 `skills/UPSTREAM-LICENSE.md`。
- Harness 层为本项目自定义的工程约束，不是上述两个项目的官方组成部分。
