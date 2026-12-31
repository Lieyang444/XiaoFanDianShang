# Proposal

## Why

用户批准的 `docs/specs/platform-conventions-migration.md`（v0.1）要求把现有 XiaoFanDianShang 从「多商户 + 购物车 + Web 买家端」改造为符合全局约定的「微信小程序（买家）+ Web 管理后台（运营）」单商户电商：金额只用整数分、时间由服务端记录 UTC+8 ISO 8601、所有写接口幂等、订单状态严格单向推进、退款仅由 PAID/SHIPPED 进入。当前实现与这些硬约束存在系统性差异（DECIMAL 金额、无时区时间、`PENDING` 状态、售后可回退状态、无退款单号、无小程序、多商户/购物车残留）。

## What Changes

- 后端重构数据层与领域：`users.openid`、`products.price_cents`、`orders` 新状态机与 `*_cents` 金额列、`order_items.price_cents`、`refunds`（唯一 `refund_no`）、`idempotency_records`；删除 `shops`/`cart_items`/`after_sales`/`verification_codes`。
- 后端：金额整数分、UTC+8 ISO 8601 时间序列化、`Idempotency-Key` 幂等过滤器、订单状态单向迁移、单商品直接下单（`productId` + `quantity`）、退款单申请/同意、运营微信登录（买家）与账密登录（仅 ADMIN）、管理端商品增改、移除购物车/店铺/商家/售后/邮箱注册验证与邮件通道。
- Web 前端裁剪为运营后台：仅登录、概览、用户、分类、商品（含新增/编辑）、订单（发货）、退款单（同意）；删除全部买家/商家页面与 API。
- 新增 `miniprogram/` 原生微信小程序买家端：首页/搜索、商品详情、确认订单、收银台、订单列表/详情、退款记录、地址、我的/微信登录。
- 更新 Playwright E2E 与管理端/API 测试、README 与认证规格文档。

## Capabilities

### New Capabilities

- `platform`: 全局约定（终端形态、角色、金额、时间、幂等、状态机、双端改造）的可观察行为。

### Modified Capabilities

无（`openspec/specs/` 目前为空；本 change 新增 `platform` 能力）。

## Impact

- 后端：`backend/src/main/java/com/xiaofandianshang/mall/**`、`backend/src/main/resources/schema.sql`、`application*.yml`、`pom.xml`（移除 `spring-boot-starter-mail`）、`backend/src/test/**`。
- 前端：`frontend/src/**` 裁剪为运营后台。
- 小程序：新增 `miniprogram/**`。
- 测试与文档：`tests/e2e/XiaoFanDianShang.spec.ts`、`README.md`、`docs/specs/auth-module.md`、本 change 规格与任务。
- 数据库：`mall_dev` 结构不兼容，需重置后由 dev 种子数据重新初始化。

## Non-Goals

不接入真实微信支付、不实现退款驳回（需另行修订状态机）、不做原生 App/独立 H5、不做权限分级与多运营账号、不做旧数据迁移脚本、不引入跨端小程序框架、不实现订单超时自动取消。
