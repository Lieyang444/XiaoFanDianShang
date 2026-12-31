# Design

## 1. 总体方案

按已批准 `docs/specs/m2-product-inventory.md`（v0.1）与推荐默认方案 Q1～Q10 实施。技术栈沿用 Spring Boot 3.1.0（Java 21、MyBatis、MySQL 8、Spring Security、JJWT）与 Vue 3 + TypeScript + Element Plus；小程序沿用原生 WXML/WXSS/JS。实施顺序：OpenSpec change → 数据层与配置 → 后端商品/图片/库存/快照 → Web 后台 → 小程序 → 测试与文档。

## 2. 数据层与配置

### 2.1 表结构

- `products`：`title VARCHAR(128) NOT NULL`、`subtitle VARCHAR(255) NOT NULL DEFAULT ''`、`description VARCHAR(1000) NOT NULL DEFAULT ''`（保留）、`cover_url VARCHAR(512) NOT NULL`、`detail_images JSON NULL`、`category_id BIGINT NULL`、`price_cents BIGINT NOT NULL CHECK (price_cents > 0)`、`stock INT NOT NULL DEFAULT 0 CHECK (stock >= 0)`、`stock_alert INT NOT NULL DEFAULT 5 CHECK (stock_alert >= 0)`、`status VARCHAR(16) NOT NULL DEFAULT 'on'`（CHECK `draft/on/off`）、`sort_weight INT NOT NULL DEFAULT 0`、`sales INT NOT NULL DEFAULT 0`、`created_by BIGINT NULL`（FK users ON DELETE SET NULL）、`created_at`、`updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)`。索引 `idx_products_status_created (status, created_at)`、`idx_products_category (category_id)`，保留分类外键。
- `stock_log`：`id`、`product_id`、`before_stock`、`after_stock`、`delta`、`operator_id`（NULL 允许系统动作）、`reason VARCHAR(255)`、`created_at`，CHECK `before_stock >= 0`、`after_stock >= 0`、`after_stock - before_stock = delta`，索引 `idx_stock_log_product_created (product_id, created_at)`，外键 `product_id → products(id)`（不级联删除）、`operator_id → users(id) ON DELETE SET NULL`。
- 备选：保留旧列 `name`/`image_url` + 兼容别名。取舍：按已批准 Q2 统一迁移到 M2 字段并同步更新所有端与测试，避免长期双字段歧义；迁移成本由本 change 一次性承担。
- 生产 DDL 在 README 记录；dev 通过 `schema.sql` 重建（重置 `mall_dev` 并重新写入种子）。
- 种子（`DevDataInitializer`）：20 件在售商品全部改为新字段（`title`、`subtitle=""`、`coverUrl=https://picsum.photos/seed/{seed}/600/600`、`detailImages` 2 张 picsum、`priceCents > 0`、`stockAlert=5`、`status="on"`、`createdBy=admin.id`、`createdAt=updatedAt=now`）。

### 2.2 配置

- `application.yml`：`spring.servlet.multipart.max-file-size: 5MB`、`max-request-size: 6MB`；头像 2MB 仍由 `AvatarStorageService` 业务层限制；`app.upload.dir` 复用 `APP_UPLOAD_DIR`。
- `.gitignore` 已忽略 `backend/uploads/` 与 `uploads/`，无需调整。
- `FileStorage` 抽象：定义 `service/FileStorage` 接口（`store(category, bytes, extension)`、`load(category, name)`、`deleteQuietly(category, url)`）与 `service/LocalFileStorage` 实现（基于 `app.upload.dir/{category}`，UUID 命名，公开前缀 `/api/files/{category}/`，文件名白名单正则与路径穿越防护）；`ProductImageStorageService` 负责格式/大小/魔数校验后调用 `FileStorage`，`FileController` 增加 `GET /api/files/products/{name}`。头像保持既有 `AvatarStorageService` 行为不变，避免扩大迁移面。

## 3. 后端商品与图片

- `Product` 实体字段与 Mapper：`detail_images` 以 JSON 字符串列映射为 `detailImagesJson`，服务层用注入的 Jackson `ObjectMapper` 序列化/解析 `List<String>`；`COLUMNS`/insert/update 同步新列；新增 `findByIdForUpdate`（`SELECT ... FOR UPDATE`）、`updateStock(id, stock, updatedAt)`、更新后的 `updateStatus(id, status, updatedAt)`、`decreaseStock` 增加 `status = 'on'` 与 `updated_at`、`increaseStock` 增加 `updated_at`；买家分页默认 `ORDER BY p.created_at DESC, p.id DESC`（显式 `sort=sales|price_asc|price_desc` 仍兼容，`newest`/缺省走默认）；后台 `adminList` 支持状态枚举并默认 `updated_at DESC, id DESC`。
- DTO：
  - `ProductSaveRequest(title, subtitle, description, priceCents, stock, stockAlert, coverUrl, detailImages, categoryId, status, sortWeight)`；Jackson 全局拒绝未知字段/浮点与字符串转整数（`JacksonConfig` 已开启）。
  - `AdminProductResponse`（含 `lowStock`、`stockAlert`、`sortWeight`、`createdBy`、`createdAt`、`updatedAt` 等）；`ProductResponse`（买家列表字段，不含运营字段）；`ProductDetailView`（买家详情含 `description`/`detailImages`）；`ProductDetailResponse(ProductDetailView product, Double ratingAvg, long reviewCount)`。
  - `ProductImageUploadResponse(String url)`、`StockAdjustRequest(Integer delta, String reason)`、`StockLogResponse`、`ProductStatusRequest(String status)`（替代原整数 `StatusRequest`，后者无其他引用后删除）。
- 校验：`title` 去空白 1–128；`subtitle` ≤255；`description` ≤1000；`priceCents` 非空整数 `> 0`（严格按 Q7）；`stock` 整数 `0..1_000_000`（仅新增必填；编辑接口若请求体出现非 null `stock` 返回 400 `fieldErrors.stock`「库存请通过库存调整接口修改」）；`stockAlert` 0–999 缺省 5（编辑缺省保留原值）；`sortWeight` -999999..999999 缺省 0（编辑缺省保留原值）；`coverUrl` 必填 ≤512 且为 `/api/files/products/{uuid}.{ext}` 或 `https://` 合法 URL，拒绝 `javascript:`/`data:` 等；`detailImages` 可选数组 ≤9 项、每项合法 URL；`categoryId` 提供时须存在；`status` 枚举 `draft|on|off`（缺省/新增默认 `on`，Q3）；`createdAt`/`updatedAt`/`createdBy` 等未知字段由 Jackson 拒绝；`id` 不存在返回 `404 NOT_FOUND`。
- 状态机：`draft→on/off`、`on→off`、`off→on`、同状态幂等返回 `200`；`on→draft`、`off→draft` 返回 `409 INVALID_STATE_TRANSITION`。`DELETE /api/admin/products/{id}` 调用同一状态变更置 `off`，返回 `204`，不存在 `404`。
- 图片上传：`POST /api/admin/products/images`（`@RequestPart(value="file", required=false)`），`ProductImageStorageService` 校验大小 ≤5MB（`413 PAYLOAD_TOO_LARGE`）、声明类型（`415 UNSUPPORTED_MEDIA_TYPE`）、空文件/魔数不符（`400 INVALID_REQUEST`，`fieldErrors.file`），成功后返回 `201 { url }`；失败不落盘、不改商品记录。`GlobalExceptionHandler` 已处理 `MaxUploadSizeExceededException`/multipart 异常。
- 公开路径：`SecurityConfig` 与 `JwtAuthenticationFilter.isPublicRequest` 增加 `GET /api/files/products/**`；`FileController` 返回 `/api/files/products/{name}` 并设置 `Cache-Control: public, max-age=86400`。

## 4. 后端库存、留痕与快照

- `StockLog` 实体 + `StockLogMapper`（`insert`、`findByProductId` 联表 `users` 取 `operator_name`）。
- `ProductSnapshotService`：`getSnapshot(id)`（`findById`）与 `lockSnapshot(id)`（`findByIdForUpdate`，用于订单事务内保证前后库存一致），返回 `ProductSnapshot(id, title, priceCents, status, stock, coverUrl)`；`OrderService` 注入该服务，下单校验 `status=on`、`quantity <= stock`、`Math.multiplyExact` 计算金额；订单号生成与插入后扣减库存（`decreaseStock` 仍条件更新 `status='on' AND stock >= quantity` 兜底），`order_items` 写入快照 `title/coverUrl/priceCents/quantity`；扣减成功写 `stock_log`（`operator_id=NULL`、`reason="ORDER_CREATE:{orderNo}"`、前后值取自锁定快照）；下单失败抛异常由 `@Transactional` 回滚订单与库存。
- 取消（`OrderService.cancel`）与退款同意（`RefundService.approve`）在事务内对每个订单明细锁定商品快照、回补库存并写系统 `stock_log`（`ORDER_CANCEL:{orderNo}` / `REFUND_APPROVED:{refundNo}`）；支付累计销量不变。
- 运营库存调整：`ProductService.adjustStock(adminId, productId, request)` `@Transactional`：`delta` 非 0 整数、`reason` 去空白 1–100；`findByIdForUpdate` 锁定行；计算 `after = before + delta`，越界（`<0` 或 `>1_000_000`）返回 `400` `fieldErrors.delta`；`updateStock` 后插入 `stock_log`（`operator_id=adminId`、原因去空白）；同幂等键重放由 `IdempotencyFilter` 拦截不重复执行。新建初始库存 > 0 时同一事务写 `stock_log`（`before=0`、`after=stock`、`delta=stock`、`operator_id=adminId`、`reason="商品新建初始库存"`）。
- 低库存：`lowStock = stock != null && stockAlert != null && stock < stockAlert`（`stockAlert=0` 恒 false），仅运营响应返回；`soldOut = stock != null && stock == 0`。
- `AdminService` 商品相关方法委托 `ProductService`，`AdminController` 传递 `@AuthenticationPrincipal UserPrincipal` 获取操作运营 id；新增 `DELETE /api/admin/products/{id}`、`POST /api/admin/products/{id}/stock`、`GET /api/admin/products/{id}/stock-logs`、`POST /api/admin/products/images`。

## 5. Web 管理后台与小程序

- 前端 `types/index.ts` 增加 `ProductStatus`、M2 `Product`/`ProductCreatePayload`/`ProductUpdatePayload`、`StockLog`；`api/admin.ts` 增加 `uploadProductImage`（`FormData`，30s 超时）、`adjustProductStock`、`fetchProductStockLogs`、`deleteProduct`，`updateProductStatus` 使用字符串状态。
- `AdminView.vue` 商品管理页：筛选状态改 `draft/on/off`；表格展示主图/标题/副标题/价格/库存（低库存与售罄高亮 `row-class-name` + `data-testid="product-low-stock-{id}"`）/预警阈值/状态标签；操作含编辑、上架/下架、删除（软删除确认）、库存调整（弹窗 `delta` + `reason`）与库存留痕（弹窗列表）。新增/编辑表单：标题、副标题、描述、价格（元→整数分校验 `> 0`）、库存（仅新增可填初始库存，编辑只读展示并引导使用库存调整）、预警阈值、排序权重、分类、主图上传（`el-upload` `http-request` 调 `uploadProductImage`，失败保留原 URL）、详情图上传/删除/排序（≤9 张）、状态单选 `draft/on/off`；保存时编辑 payload 不含 `stock`；`fieldErrors` 中文回显。
- 小程序：
  - `pages/index`：`item.coverUrl`/`item.title`/`item.subtitle`，`item.soldOut` 显示「已售罄」标签，库存显示售罄或 `库存 N`。
  - `pages/product`：解析相对图片路径（`BASE_URL + url`）；主图 `coverUrl`、标题/副标题、`detailImages` 循环展示；`soldOut` 显示「已售罄」并禁用购买按钮；`buyNow` 校验 `status !== 'on'` 或 `soldOut` 时提示并不跳转。
  - `pages/checkout`：商品信息使用新字段；售罄/非在售时显示提示并禁用提交，`submitOrder` 兜底校验。
  - 订单详情/列表使用订单明细快照字段（`productName`/`imageUrl`），无需改动。

## 6. 测试与验证

- 后端按 TDD 更新/新增单测：`ProductServiceTest`（新增校验、默认状态、初始库存日志、低库存、快照/详情、状态机、软删除、库存调整与日志、编辑拒绝 stock）、`ProductSnapshotServiceTest`、`OrderServiceTest`（快照校验/订单明细快照/库存日志/取消回补日志/售罄拒绝）、`RefundServiceTest`（退款回补日志）、`ProductImageStorageServiceTest`（临时目录、5MB/类型/魔数/命名/读取）、`JacksonConfigTest`（新字段与未知字段）。
- 小程序沿用已批准替代验证：`node --check` 语法检查 + 后端 API 自动化 + 人工验收清单（无微信开发者工具自动化环境）。
- E2E `tests/e2e/XiaoFanDianShang.spec.ts` 同步类型/请求体/断言（`title`/`coverUrl`/`status: 'on'` 等）；按持久验证纪律不自动运行浏览器 E2E，以 `mvn test`、`frontend npm run build`、根 `npm run check`、Vite 代理 curl 冒烟与 mysql 直查作为门禁证据。
- 冒烟后清理临时测试商品与上传文件，重置 `mall_dev` 保持干净种子（1 管理员、8 分类、20 在售商品、0 订单、0 stock_log）。

## 7. TDD 例外说明

- 无。所有后端行为均有对应单元测试或 API 冒烟；前端无单测框架（既有约束），以 `vue-tsc`/`vite build` 与 API 冒烟覆盖，E2E 类型随 `npm run check` 校验；小程序以 `node --check` 与人工清单覆盖。
