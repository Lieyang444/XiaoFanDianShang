# Proposal

## Why

平台当前买家端只有微信小程序（`miniprogram/`），`frontend/` 已裁剪为运营后台：`/` 重定向 `/admin`，`/login` 只接受 `ADMIN` 账号，买家没有网页入口。用户明确提出「添加一个用户也可以通过网页的形式登录电商平台」，并已确认三项关键选择：

- 买家网页登录方式：**手机号 + 验证码**（dev 环境沿用仓库既有 mock 模式，不接真实短信通道）；
- 范围：**完整买家 Web 端**（不含购物车，遵循平台「单笔订单仅含一个商品、无购物车」约束）；
- 页面结构：**独立买家路由** `/buyer/*`，`/login` 与 `/admin` 保持运营后台不变。

M1 规格（`docs/specs/m1-identity-user.md`）把「手机号验证码登录」列为范围外，本 change 补齐买家网页登录能力与买家网页商城。

## What Changes

- 后端认证（`buyer-web-auth`）：
  - `POST /api/auth/sms-code` `{phone}`：校验 11 位大陆手机号，dev mock 模式固定验证码（默认 `123456`）、6 位数字不变；60 秒发送冷却，验证码 5 分钟有效且一次性；mock 模式响应附带 `mockCode` 便于本地联调；生产未配置短信通道返回 `503 SMS_NOT_CONFIGURED`（不抛 5xx 堆栈）。
  - `POST /api/auth/phone-login` `{phone, code}`：校验验证码后按手机号解析买家账号（复用已有 `BUYER` 账号，不存在则自动创建），返回既有 `AuthResponse`（JWT + 用户信息）；锁定/注销账号分别返回 `403 ACCOUNT_LOCKED` / `ACCOUNT_DELETED`；不返回完整手机号等敏感字段。
  - 既有 `POST /api/auth/login` 保持仅 `ADMIN` 可登录；两个新端点加入幂等过滤器与 OpenAPI 排除列表，并纳入 `OpenApiConfig` 公开 POST 断言。
- 前端买家端（`buyer-web-storefront`）：
  - 路由 `/buyer/login`、`/buyer`（首页/搜索/分类/分页）、`/buyer/products/:id`、`/buyer/checkout`（含 `productId` 查询参数）、`/buyer/pay/:orderNo`、`/buyer/orders`、`/buyer/orders/:orderNo`、`/buyer/refunds`、`/buyer/profile`；商品浏览公开，其余页面需要 `BUYER` 登录；运营账号访问买家页重定向 `/admin`。
  - 新增 `frontend/src/api/buyer.ts`、买家布局与页面组件；复用 `http` 拦截器（Bearer、写接口自动 `Idempotency-Key`、统一错误封套）与 `parseResponse`。
  - 买家端页面上报 `PRODUCT_EXPOSURE` / `PRODUCT_VIEW` 漏斗事件（登录后、失败静默）。
- 测试与文档：后端补 `SmsCodeService`、`AuthService.phoneLogin`、`AuthController`、`IdempotencyFilter`、`OpenApiConfig` 单测；新增 Playwright `tests/e2e/BuyerWeb.spec.ts` 并在 `playwright.config.ts` 的 `testMatch` 中纳入（不自动运行）；更新 `README.md` 与 OpenAPI 描述。

## Capabilities

### New Capabilities

- `buyer-web-auth`: 买家手机号验证码发送与验证码登录、按手机号复用/自动创建买家账号、账号状态与角色边界、公开路径与幂等/OpenAPI 配置。
- `buyer-web-storefront`: 买家 Web 端独立路由与访问控制、商品浏览与漏斗埋点、地址与下单支付、订单与售后（物流与退款五态）、个人中心、样式与交互约定。

### Modified Capabilities

无（既有 `/api/auth/login`、`/api/admin/**`、运营后台页面与小程序行为保持不变）。

## Impact

- 后端：`controller/AuthController.java`、`service/AuthService.java`、新增 `service/SmsCodeService.java` + `service/MockSmsCodeService.java`（或同文件策略接口实现）+ `config/SmsProperties.java`、`security/IdempotencyFilter.java`、`config/OpenApiConfig.java`、`resources/application.yml` / `application-dev.yml` / `application-test.yml`（如存在）、对应单测。
- 前端：`frontend/src/router/index.ts`、`store/auth.ts`、`api/auth.ts`、`utils/auth.ts`、`types/index.ts`、`App.vue`、`styles/main.css`；新增 `api/buyer.ts`、`views/buyer/*`、买家布局组件。
- 测试：`backend/src/test/**`、新增 `tests/e2e/BuyerWeb.spec.ts`、`playwright.config.ts`。
- 文档：`README.md`、本 change 产物；`docs/specs/m1-identity-user.md` 仅追加已实现说明（不改变既有约束）。
- 依赖：不新增 npm / Maven 依赖。

## Non-Goals

不实现购物车与多商品订单、卖家端、买家密码注册/登录/找回密码、真实短信服务商接入、第三方 OAuth、小程序与 Web 代码共享、商品评价/收藏/评论、物流轨迹查询、发票；不改动运营后台 `/admin`、`/login` 与小程序既有页面；不改 M1 的手机号非唯一约束、脱敏规则与既有订单/退款契约；不自动执行浏览器 E2E。
