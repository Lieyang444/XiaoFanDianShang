# Design: 商品评价增强（图片、删除与权限）

## D1 数据模型

现有 `reviews` 表保持不变（`order_item_id` 唯一约束即“每订单一条”），仅修改 `reviews` 相关查询列；新增独立表以兼容已存在数据库（`schema.sql` 每次 dev 启动执行，避免 `ALTER TABLE` 不可移植）：

```sql
CREATE TABLE IF NOT EXISTS review_images (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    review_id BIGINT NOT NULL,
    url VARCHAR(512) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    CONSTRAINT fk_review_images_review FOREIGN KEY (review_id) REFERENCES reviews (id) ON DELETE CASCADE,
    KEY idx_review_images_review (review_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
```

- `Review` 实体增加 `List<String> images`（非持久化联表字段，由 Service 装配），`Review.storage` 查询仍走 `reviews` 表。
- `ReviewMapper` 新增：`insertImage(reviewId, url, sortOrder)`、`findImagesByReviewIds(List<Long>)`（批量 `WHERE review_id IN (...)`）、`deleteImagesByReviewId(reviewId)`（FK 级联删除亦可，显式删除便于单测）、`findById(id)`（含 userId 等原始字段）、`deleteById(id)`。
- 删除先查归属（`findById`），再 `deleteById`；`review_images` 随 FK 级联删除。图片文件使用 `ReviewImageStorageService.deleteQuietly` 尽力清理。

## D2 接口契约

### 评价提交 `POST /api/orders/{orderNo}/reviews`（扩展）

- 需 `BUYER` 登录 + `Idempotency-Key`（沿用平台写接口约定）。
- 请求体 `{ rating: 1..5, content?: 0..500, images?: string[] }`。
- 校验顺序：
  1. 订单不属于当前用户/不存在 → `404 NOT_FOUND`（不泄露他人订单）；
  2. 订单状态非 `COMPLETED` → `400 INVALID_REQUEST`（message「订单完成后才可以评价」）；
  3. 评分缺失或非 1–5 整数 → `400 INVALID_REQUEST` + `fieldErrors.rating`；
  4. 文字 trim 后长度 > 500 → `400 INVALID_REQUEST` + `fieldErrors.content`；
  5. 图片数量 > 6 → `400 INVALID_REQUEST` + `fieldErrors.images`；任一地址不匹配 `^/api/files/reviews/[a-f0-9-]+\.(jpg|jpeg|png|webp)$` → `400 INVALID_REQUEST` 该字段「图片地址无效」；
  6. 已存在该订单评价（含并发插入触发 `DuplicateKeyException`）→ `409 REVIEW_EXISTS`（message「该订单已评价」）。
- 成功 `201` 返回 `ReviewResponse`（含 `images`、`userId`）。插入评价与 `review_images` 在同一事务（`@Transactional`）。
- 兼容既有调用：不传 `images` 视为空列表；原有文字/评分语义不变。

### 评价图片上传 `POST /api/reviews/images`（新增）

- 需登录（买家 Web 端使用 `BUYER`）+ `Idempotency-Key`；multipart 字段 `file`。
- 校验同头像上传：文件缺失 → `400 INVALID_REQUEST` + `fieldErrors.file`；>5MB → `413 PAYLOAD_TOO_LARGE`；非 JPEG/PNG/WebP → `415 UNSUPPORTED_MEDIA_TYPE`；魔数与声明类型不符 → `400 INVALID_REQUEST` + `fieldErrors.file`。
- 存储：`ReviewImageStorageService`（结构仿 `AvatarStorageService`），写入 `app.upload.dir/reviews/{uuid}.{jpg|png|webp}`；返回 `201 { url: "/api/files/reviews/{uuid}.{ext}" }`。
- 公开读取：`GET /api/files/reviews/{name}` 加入 `FileController`（白名单文件名防路径穿越，`Cache-Control: public, max-age=86400`）；`SecurityConfig` GET permitAll、`JwtAuthenticationFilter.isPublicRequest` 与 `OpenApiConfig.PUBLIC_GET_PREFIXES` 同步加入 `/api/files/reviews`。

### 评价列表 `GET /api/products/{productId}/reviews`（扩展响应）

- 公开接口，返回 `ReviewResponse[]`，新增 `userId` 与 `images: string[]`（按 `sort_order` 升序）；按 `id DESC` 最多 100 条（沿用现状）。
- 评分汇总仍由 `ProductService` 调用 `ReviewMapper.avgRating/countByProductId` 实时计算，删除后自动回落。

### 删除评价 `DELETE /api/reviews/{id}`（新增）

- 需登录 + `Idempotency-Key`，成功 `204`。
- 逻辑：`findById(id)` 不存在 → `404 NOT_FOUND`；`review.userId != principal.id` → `403 FORBIDDEN`（运营 `ADMIN` 或他人均命中此分支，不因角色放行）；通过后删除图片记录与评价、清理图片文件。
- 不新增任何 `/api/admin/reviews` 或修改评价端点；OpenAPI 明确说明仅作者可删除、商家/运营不可修改或删除。

## D3 安全与过滤器

- `SecurityConfig` 已有 `"/api/reviews/**".authenticated()` 覆盖新端点；方法级归属校验在 Service 完成。
- `JwtAuthenticationFilter.isPublicRequest` 的 GET 白名单增加 `/api/files/reviews`；`/api/reviews/images` 为写接口需 Bearer + 幂等键。
- `IdempotencyFilter` 无需排除新路径（multipart 已支持指纹与重放）；`OpenApiConfig` 更新 `PUBLIC_GET_PREFIXES`、`API_DESCRIPTION` 与 `BEARER_PROTECTED_PREFIXES`（`/api/reviews` 已在列）。

## D4 前端（买家 Web 端）

- 类型：`Review { id, orderId, userId, productId, productName, productImageUrl, rating, content, nickname, images: string[], createdAt }`、`ReviewPayload { rating; content; images }`、`ReviewImageUploadResponse { url }`。
- `api/buyer.ts` 新增：`fetchProductReviews(productId)`、`createReview(orderNo, payload)`、`deleteReview(id)`、`uploadReviewImage(file)`（FormData，超时 30s；`http` 自动加幂等键与 Bearer）。
- **商品详情页 `BuyerProductView.vue`**：
  - 评分汇总：`el-rate` 只读展示平均分（保留「评分：4.8（12 条评价）」文案与 testid），无评价时显示「暂无评分」。
  - 评论区 `buyer-review-section`：标题「商品评价（N）」、空态 `buyer-reviews-empty`、列表项 `buyer-review-item-{id}`：头像/昵称首字、昵称、`el-rate` 只读星级（`buyer-review-rating-{id}`）、时间（`formatDateTime`）、内容、图片缩略图（`el-image` 72×72，`preview-src-list` 点击大图预览，`data-testid="buyer-review-image-{reviewId}-{index}"`）。
  - 本人评价（`review.userId === auth.user?.id`）显示「删除评价」按钮 `buyer-review-delete-{id}`，二次确认后调用删除，成功刷新评论列表与商品详情汇总；失败 `ElMessage.error`；非本人/未登录不显示删除按钮。
- **订单详情页 `BuyerOrderDetailView.vue`**：`COMPLETED` 且 `item.reviewed === false` 显示「评价商品」按钮 `buyer-review-open`，打开弹窗 `buyer-review-dialog`：`el-rate`（必填 1–5，`buyer-review-rating-input`）、`el-input type=textarea`（0–500，`buyer-review-content-input`，显示字数）、图片上传 `el-upload`（`list-type=picture-card`，accept 图片，最多 6 张，自定义上传调用 `uploadReviewImage`，缩略图可删除，`buyer-review-upload`）；提交 `buyer-review-submit` 调用 `createReview`，成功提示并刷新订单（显示「已评价」）；`fieldErrors`（rating/content/images）与整体错误回显 `buyer-review-error`；上传失败提示且不加入列表。
- **我的评价页 `/buyer/reviews`**（新增 `BuyerReviewsView.vue`）：`fetchMyReviews`（`GET /api/reviews/mine`）列表展示商品图/名、星级、内容、图片缩略图预览、时间与「删除评价」（二次确认），空态 `buyer-reviews-empty`；路由 `requiresBuyer`，`BuyerLayout.vue` 导航新增「我的评价」（`data-testid="buyer-nav-reviews"`）。
- **样式**：`main.css` 新增 `buyer-review-*` / `review-*` 样式，移动端 375px 缩略图换行、弹窗宽度自适应且无横向溢出。

## D5 测试策略

- 后端 TDD：
  - `ReviewServiceTest`（mock Mapper/Clock）：未完成订单拒绝、非本人订单 404、评分/文字/图片非法 fieldErrors、图片超 6 张、站外图片拒绝、重复评价 409（含 `DuplicateKeyException`）、成功插入并返回 images/userId、删除非本人/运营 403、不存在 404、本人删除成功（调用 deleteById 与文件清理、事务内）、列表批量装配图片且顺序稳定。
  - `ReviewImageStorageServiceTest`：合法 PNG 存储并返回 URL、缺失/过大/类型不符/魔数不符错误、`load` 路径穿越拒绝、`deleteQuietly`。
  - `ReviewControllerTest`（MockMvc standalone 或既有模式）：匿名列表 200、匿名上传/提交/删除 401 由安全链覆盖（放 `AuthStateGateFilterTest` 或新增过滤测试）、响应字段含 images/userId。
  - 更新 `OpenApiConfigTest`（新端点路径/属性、上传/图片 GET 公开）、`IdempotencyFilterTest`（`/api/reviews/images` 仍需幂等键）、`AuthStateGateFilterTest`（GET `/api/files/reviews/...` 公开，DELETE `/api/reviews/{id}` 需认证）。
- 前端验收（遵循既有例外）：`npm run type-check`、`npm run lint`、`npm run build`、`npm run check`；在 `tests/e2e/BuyerWeb.spec.ts` 新增评价闭环用例（下单→支付→运营发货→买家确认收货→提交带图评价→商品详情展示评分/评论/图片→管理员删除返回 403→买家删除本人评价→评分回落）；按团队纪律不自动运行 E2E。
- 不新增前端单测框架（仓库无组件测试工具）。

## D6 文件落位

- 后端新增：`service/ReviewImageStorageService.java`、`dto/ReviewImageUploadResponse.java`、`dto/ReviewCreateResult?`（不需要额外 DTO，沿用 `ReviewResponse`）；测试 `ReviewServiceTest`、`ReviewImageStorageServiceTest`。
- 后端修改：`controller/ReviewController.java`、`controller/FileController.java`、`service/ReviewService.java`、`repository/ReviewMapper.java`、`entity/Review.java`、`dto/ReviewRequest.java`、`dto/ReviewResponse.java`、`config/SecurityConfig.java`、`security/JwtAuthenticationFilter.java`、`config/OpenApiConfig.java`、`resources/schema.sql`。
- 前端修改：`api/buyer.ts`、`types/index.ts`、`views/buyer/BuyerProductView.vue`、`views/buyer/BuyerOrderDetailView.vue`、`components/BuyerLayout.vue`、`router/index.ts`、`styles/main.css`；新增 `views/buyer/BuyerReviewsView.vue`。
- 文档/测试：`tests/e2e/BuyerWeb.spec.ts`、`README.md`、本 change。
