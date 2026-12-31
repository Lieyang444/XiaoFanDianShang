# Proposal

## Why

用户已批准 `docs/specs/m2-product-inventory.md`（v0.1）及其推荐默认方案 Q1～Q10：M2 商品与库存模块要求买家端仅展示 `status = on` 的在售商品并按创建时间倒序分页（含图文详情、价格、可售库存与「已售罄」不可下单）；运营后台支持商品新增/编辑/上下架/软删除与主图/详情图上传（jpg/png/webp，单张 ≤5MB，失败不破坏既有数据）；库存调整必须留痕（`stock_log` 只追加，前后值/差值/操作人/原因）且不得为负，低库存（默认阈值 5 件）后台高亮；订单模块通过商品快照读取商品 id/标题/单价/上架状态/可售库存，历史订单明细不因改价或下架回溯变化。当前实现使用 `name`/`image_url`/`description`/`status(0/1)` 旧字段、价格允许 0、无图文详情与预警阈值、无 `stock_log`、无商品图片上传接口、编辑接口可直接覆盖库存、无软删除，需一次性迁移并补齐能力。

## What Changes

- 数据层：`products` 迁移为 `title`、`subtitle`、`description`（保留）、`cover_url`、`detail_images`（JSON）、`price_cents > 0`、`stock`、`stock_alert`（默认 5）、`status`（`draft`/`on`/`off`）、`sort_weight`、`sales`、`created_by`、`created_at`、`updated_at`，保留 `category_id`；新增只追加表 `stock_log`；更新 `schema.sql`、开发种子与生产 DDL 说明；multipart 全局限制提升至 5MB/6MB（头像仍业务限制 2MB）。
- 后端商品与图片：`Product` 实体/Mapper/服务/控制器改用 M2 字段并区分买家响应（`ProductResponse`/详情含 `detailImages`、`soldOut`）与运营响应（`AdminProductResponse` 含 `stockAlert`/`lowStock`/`sortWeight`/`createdBy`/`updatedAt`）；默认排序改为 `created_at DESC, id DESC`；新增公开商品图片上传 `POST /api/admin/products/images`（≤5MB、jpeg/png/webp、魔数校验、UUID 命名、`FileStorage` 抽象落盘 `uploads/products/`）与公开读取 `GET /api/files/products/{name}`；新增软删除 `DELETE /api/admin/products/{id}`（`status=off`）；状态机 `draft→on/off`、`on↔off`、`on→draft` 返回 `409 INVALID_STATE_TRANSITION`；编辑接口禁止直接修改 `stock`；新增 `POST /api/admin/products/{id}/stock`（`{ delta, reason }` 行锁原子调整并写 `stock_log`）与 `GET /api/admin/products/{id}/stock-logs`；低库存按 `stock < stockAlert` 计算，`stockAlert=0` 关闭预警。
- 后端订单快照与库存联动：新增 `ProductSnapshotService` 提供 `{ id, title, priceCents, status, stock, coverUrl }`，`OrderService` 改为经快照校验 `status=on`、库存并写入 `order_items` 标题/图片/单价快照；下单扣减、取消/退款回补库存同步写系统 `stock_log`（`operator_id=NULL`，原因含单号）；历史订单查询不联表商品当前值。
- Web 管理后台：商品列表与表单改用 M2 字段；主图/详情图上传与失败保留原图；新增预警阈值、排序权重、草稿/上架/下架状态、软删除、库存调整弹窗与库存留痕查看；低库存/售罄行高亮提示；`fieldErrors` 回显。
- 小程序买家端：列表与详情改用 `title`/`subtitle`/`coverUrl`/`detailImages`/`priceCents`/`soldOut`，展示「已售罄」并禁用购买按钮；确认订单页展示售罄提示并阻止提交。
- 测试与文档：更新既有后端单测（`ProductServiceTest`、`AdminServiceTest`、`OrderServiceTest`、`RefundServiceTest`、`JacksonConfigTest`）、E2E 类型与用例；新增商品图片存储、库存调整留痕、快照不可变等测试；更新 `README.md` 与 `docs/specs/m2-product-inventory.md` 变更记录。

## Capabilities

### New Capabilities

- `product-inventory`: M2 商品与库存能力——在售商品列表与详情（F2.1）、后台商品管理（F2.2）、商品图片上传与公开读取（F2.3）、库存调整/留痕/低库存预警（F2.4）、商品快照读取（F2.5）。

### Modified Capabilities

无（`platform` 与 `identity` 既有规格保持；商品字段、状态与价格校验的契约变更按已批准 `docs/specs/m2-product-inventory.md` Q2/Q7 覆盖并同步更新受影响测试与文档）。

## Impact

- 后端：`backend/src/main/java/com/xiaofandianshang/mall/**`（entity、repository、dto、service、controller、config、security）、`backend/src/main/resources/schema.sql`、`application.yml`、`backend/src/test/**`。
- 前端：`frontend/src/types/index.ts`、`frontend/src/api/admin.ts`、`frontend/src/views/AdminView.vue`。
- 小程序：`miniprogram/pages/index/**`、`miniprogram/pages/product/**`、`miniprogram/pages/checkout/**`。
- 测试与文档：`tests/e2e/XiaoFanDianShang.spec.ts`、`README.md`、`docs/specs/m2-product-inventory.md`、本 change 产物。
- 数据库：`mall_dev` 需重置重建（dev，schema 与种子已更新）；生产需手工执行字段迁移与建表 DDL（在 design 与 README 记录）。
- 契约变更：商品 API 字段重命名/新增与 `status` 枚举由 `0/1` 改为 `draft/on/off`（`priceCents > 0`、`coverUrl` 必填），Web 后台、小程序、单测与 E2E 同步更新。

## Non-Goals

不实现多规格 SKU、分类多级树、购物车、搜索/推荐算法、商品评价/问答/收藏/销量排行扩展、批量导入导出、预售/秒杀/促销引擎、多商户；不建 `funnel_event` 表；不做商品审核流与通用操作审计；不接入真实云存储厂商（以 `FileStorage` 抽象与本地存储落地，接口契约预留）；不做图片引用计数与孤儿文件清理；不扩展评价/分类/订单/退款既有业务规则。
