# Tasks

## 1. OpenSpec 产物

- [x] 1.1 创建 `openspec/changes/add-m2-product-inventory/`（proposal、specs/product-inventory/spec.md、design、tasks）并通过严格校验。验证：`npm run openspec:validate`。

## 2. 数据层与配置

- [x] 2.1 更新 `backend/src/main/resources/schema.sql`：`products` 迁移为 M2 字段（`title`/`subtitle`/`description`/`cover_url`/`detail_images`/`price_cents > 0`/`stock`/`stock_alert`/`status draft/on/off`/`sort_weight`/`sales`/`created_by`/`created_at`/`updated_at`），新增 `stock_log` 表与索引/约束。验证：重置 `mall_dev` 重启 dev 后端后 `SHOW COLUMNS FROM products`、`DESCRIBE stock_log` 与新列一致。
- [x] 2.2 更新 `application.yml` multipart 限制为 `5MB`/`6MB`；更新 `DevDataInitializer` 种子为 M2 字段（20 件 `status=on`、`coverUrl`、`detailImages`、`stockAlert=5`、`createdBy=admin` 等）。验证：重启 dev 后 `products` 20 条、`status=on` 20 条、`price_cents > 0`。

## 3. 后端商品、图片与库存（F2.1～F2.4）

- [x] 3.1 更新 `Product` 实体与 `ProductMapper`（M2 列、`detailImagesJson`、`findByIdForUpdate`、`updateStock`、`updateStatus`、`decreaseStock`/`increaseStock` 更新时间与 `status='on'`、默认/后台排序、关键词覆盖 title/subtitle）。更新 `ReviewMapper` 的 `p.name`/`p.image_url` 为 `p.title`/`p.cover_url`。验证：`mvn -q test-compile`。
- [x] 3.2 新增/更新 DTO：`ProductSaveRequest`（M2 字段）、`AdminProductResponse`、`ProductResponse`、`ProductDetailView`、`ProductDetailResponse`、`ProductStatusRequest`（删除未用 `StatusRequest`）、`StockAdjustRequest`、`StockLogResponse`、`ProductImageUploadResponse`、`ProductSnapshot`、`StockLog` 实体与 `StockLogMapper`。验证：`mvn -q test-compile`。
- [x] 3.3 重写 `ProductService`：买家列表/详情（仅 `on`、`soldOut`、默认创建时间倒序、非 `on` 详情 404）、后台列表（`lowStock`）、新增/编辑校验（标题、副标题、`priceCents > 0`、库存、`stockAlert`、`sortWeight`、`coverUrl`/`detailImages` 合法 URL 与最多 9 张、分类存在、状态枚举、未知字段拒绝）、编辑禁止修改 `stock`、状态机与软删除、创建初始库存写 `stock_log`；`AdminService`/`AdminController`/`ProductController` 改为返回新 DTO 并传递运营 id；`ProductController` 返回 `ProductResponse`/新详情结构。验证：`mvn -q test -Dtest=ProductServiceTest,AdminServiceTest`。
- [x] 3.4 新增 `FileStorage` 接口、`LocalFileStorage`、`ProductImageStorageService`（≤5MB、jpeg/png/webp、Content-Type + 魔数、UUID、`uploads/products/`、读取白名单与路径穿越防护、`FileStorage` 可切换云存储）；`AdminController` 新增 `POST /api/admin/products/images`（201 `{ url }`）；`FileController` 新增 `GET /api/files/products/{name}`（公开 `Cache-Control: public, max-age=86400`）；`SecurityConfig` 与 `JwtAuthenticationFilter` 公开 `/api/files/products/**`。验证：`mvn -q test -Dtest=ProductImageStorageServiceTest`。
- [x] 3.5 库存调整与留痕：`ProductService.adjustStock`（`{ delta, reason }` 校验、行锁原子调整、不得为负/超上限、写 `stock_log`）、`listStockLogs`；`AdminService`/`AdminController` 新增 `POST /api/admin/products/{id}/stock`、`GET /api/admin/products/{id}/stock-logs`；补 `ProductServiceTest` 库存用例。验证：`mvn -q test -Dtest=ProductServiceTest`。

## 4. 后端商品快照与订单库存联动（F2.5/F2.4）

- [x] 4.1 新增 `ProductSnapshotService`（`getSnapshot`/`lockSnapshot` 返回 id/title/priceCents/status/stock/coverUrl）；`OrderService` 改为经快照校验 `status=on` 与库存、订单明细写标题/图片/单价快照、下单扣减写系统 `stock_log`（`ORDER_CREATE:{orderNo}`）、取消回补写 `ORDER_CANCEL:{orderNo}`；`RefundService.approve` 回补写 `REFUND_APPROVED:{refundNo}`。更新 `OrderServiceTest`/新增 `ProductSnapshotServiceTest`/`RefundServiceTest`（先红后绿，覆盖售罄/下架拒绝、快照不可变、库存日志前后值）。验证：`mvn -q test -Dtest=OrderServiceTest,RefundServiceTest,ProductSnapshotServiceTest`。
- [x] 4.2 更新 `JacksonConfigTest`（M2 字段、未知字段拒绝）与其余受影响后端单测。验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test` 全绿。

## 5. Web 管理后台与小程序

- [x] 5.1 更新 `frontend/src/types/index.ts`、`frontend/src/api/admin.ts`（M2 Product 类型、 `ProductCreatePayload`/`ProductUpdatePayload`、`fetchAdminProducts(status)`、`deleteProduct`、`uploadProductImage`、`adjustProductStock`、`fetchProductStockLogs`、状态字符串）。验证：`cd frontend && npm run type-check`。
- [x] 5.2 更新 `frontend/src/views/AdminView.vue`：商品列表 M2 字段、低库存/售罄高亮、状态草稿/上架/下架、软删除、库存调整弹窗与留痕查看、主图/详情图上传（失败保留原图、详情图删除/排序）、表单校验与 `fieldErrors` 回显、编辑不提交 `stock`。验证：`cd frontend && npm run build`。
- [x] 5.3 更新小程序 `pages/index/**`、`pages/product/**`、`pages/checkout/**`：新字段展示、图文详情图、售罄标识与禁用购买、确认订单售罄兜底（相对图片路径补 `BASE_URL`）。验证：`node --check miniprogram/pages/index/index.js miniprogram/pages/product/product.js miniprogram/pages/checkout/checkout.js`。

## 6. 测试、文档与验收

- [x] 6.1 更新 `tests/e2e/XiaoFanDianShang.spec.ts` 商品类型/请求体/断言（`title`/`coverUrl`/`status` 等）与后台 UI 用例（上传主图、新表单字段、状态与下架文本兼容）。验证：`npm run check`（tsc/eslint/openspec）。
- [x] 6.2 更新 `README.md`（M2 商品字段与接口、图片上传、库存调整/留痕/预警、快照、生产 DDL、种子）与 `docs/specs/m2-product-inventory.md` 变更记录；勾选本 tasks。验证：`npm run openspec:validate`。
- [x] 6.3 全量验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test`、`cd frontend && npm run build`、根 `npm run check`；重置 `mall_dev` 并重启 dev 后端，经 Vite 代理做 HTTP 冒烟（商品列表/详情/售罄、图片上传/读取与失败校验、新增/编辑/上下架/软删除、库存调整/留痕/低库存、下单/取消/退款与快照不变），清理临时数据与上传文件恢复干净种子。验证：命令退出码、curl/mysql 输出。
