# Tasks

## 1. 后端评价图片存储与接口（TDD）

- [x] 1.1 先写失败测试 `backend/src/test/java/com/xiaofandianshang/mall/service/ReviewImageStorageServiceTest.java`：合法 PNG 存储返回 `/api/files/reviews/{uuid}.png`、缺失文件 `400 + fieldErrors.file`、超过 5MB `413 PAYLOAD_TOO_LARGE`、非图片类型 `415 UNSUPPORTED_MEDIA_TYPE`、魔数不符 `400`、`load` 非法文件名/路径穿越 `404`、`deleteQuietly` 删除文件。
- [x] 1.2 实现 `service/ReviewImageStorageService.java`（仿 `AvatarStorageService`，存储目录 `app.upload.dir/reviews/`，白名单读取、魔数校验）、`dto/ReviewImageUploadResponse.java`；在 `controller/ReviewController.java` 增加 `POST /api/reviews/images`（multipart `file`，`201 { url }`）与 `DELETE /api/reviews/{id}`（`204`）；在 `controller/FileController.java` 增加 `GET /api/files/reviews/{name}`。
- [x] 1.3 更新 `config/SecurityConfig.java`（GET `/api/files/reviews/**` permitAll）、`security/JwtAuthenticationFilter.java`（GET 公开白名单加入 `/api/files/reviews`）、`config/OpenApiConfig.java`（`PUBLIC_GET_PREFIXES`、API 描述说明评价图片上传、删除仅作者）；运行 `mvn -q -Dtest=ReviewImageStorageServiceTest test` 通过。

## 2. 后端评价提交校验、图片与删除权限（TDD）

- [x] 2.1 在 `backend/src/main/resources/schema.sql` 新增 `review_images` 表（`review_id` 外键级联、`url`、`sort_order`、索引）；扩展 `entity/Review.java`、`repository/ReviewMapper.java`（`findById`、`deleteById`、`insertImage`、`findImagesByReviewIds`）、`dto/ReviewRequest.java`（`images`）、`dto/ReviewResponse.java`（`userId`、`images`）。
- [x] 2.2 先写失败测试 `backend/src/test/java/com/xiaofandianshang/mall/service/ReviewServiceTest.java`：非 `COMPLETED` 订单 `400`；他人/不存在订单 `404`；评分缺失/超界 `400 + fieldErrors.rating`；文字超 500 `400 + fieldErrors.content`；图片超 6 张或站外/非法地址 `400 + fieldErrors.images`；重复评价（含 `DuplicateKeyException`）`409 REVIEW_EXISTS`；成功创建写入 `review_images` 并返回 `images`/`userId`；列表按商品/用户批量装配图片（`sort_order` 顺序）；删除不存在 `404`、非本人（含 ADMIN）`403 FORBIDDEN`、本人删除调用 `deleteById` 并清理图片文件且 `review_images` 随外键级联。
- [x] 2.3 实现 `service/ReviewService.java`：创建校验与 `@Transactional`、图片地址白名单正则、`REVIEW_EXISTS` 冲突码、`listByProduct/listMine` 批量装配图片、`delete(userId, reviewId)` 权限校验与图片清理；运行 `mvn -q -Dtest=ReviewServiceTest test` 通过。
- [x] 2.4 补充控制器/契约测试：`ReviewControllerTest`（或等价 MockMvc）覆盖上传接口参数、删除 `204`/`403`/`404`、创建响应含 `images`；更新 `AuthStateGateFilterTest`（GET `/api/files/reviews/...` 公开、`DELETE /api/reviews/1` 需认证）、`IdempotencyFilterTest`（`/api/reviews/images` 仍需幂等键）、`OpenApiConfigTest`（新端点路径与公开/受保护标注）；运行 `cd backend && mvn test` 全绿。

## 3. 后端回归与冒烟

- [x] 3.1 `cd backend && mvn test` 全绿；`mvn -q -DskipTests package` 重新打包并重启 dev 后端；脚本冒烟覆盖：完成订单提交含图评价 `201`、重复 `409 REVIEW_EXISTS`、非完成订单 `400`、商品列表含 `userId`/`images`、上传类型错误 `415`、管理员删除 `403`、他人删除 `403`、本人删除 `204` 后商品评分/评论数回落、`GET /api/files/reviews/...` 匿名可读。

## 4. 买家 Web 端评价界面

- [x] 4.1 扩展 `frontend/src/types/index.ts`（`Review`、`ReviewPayload`、`ReviewImageUploadResponse`）与 `frontend/src/api/buyer.ts`（`fetchProductReviews`、`createReview`、`deleteReview`、`uploadReviewImage`）。
- [x] 4.2 改造 `frontend/src/views/buyer/BuyerProductView.vue`：评分汇总星级展示、评论列表（昵称/星级/时间/内容/图片缩略图 `el-image` 大图预览）、空态、本人评价删除按钮（二次确认、成功刷新列表与评分汇总、失败提示），保留既有 `buyer-product-*` testid。
- [x] 4.3 改造 `frontend/src/views/buyer/BuyerOrderDetailView.vue`：`COMPLETED` 且未评价显示「评价商品」弹窗（`el-rate` 必填、文字 0–500、`el-upload` 最多 6 张图片自定义上传与删除、`fieldErrors`/错误回显、提交成功刷新订单显示「已评价」）；已评价展示「已评价」。
- [x] 4.4 新增 `frontend/src/views/buyer/BuyerReviewsView.vue`（我的评价：列表、缩略图预览、删除本人评价、空态），`router/index.ts` 注册 `/buyer/reviews`（`requiresBuyer`），`BuyerLayout.vue` 导航新增「我的评价」；`styles/main.css` 增加评价样式与 375px 移动端适配；`cd frontend && npm run type-check && npm run lint` 通过。

## 5. E2E 契约、文档与阶段门

- [x] 5.1 在 `tests/e2e/BuyerWeb.spec.ts` 新增评价闭环用例：下单支付→运营发货→买家确认收货→打开评价弹窗（星级、文字、上传 PNG 图片）提交→订单显示已评价→商品详情展示评分汇总、评论与图片缩略图预览→运营 `DELETE /api/reviews/{id}` 返回 403→买家在「我的评价」删除→商品详情评论消失且评分/评论数回落；`npm run lint`、`npm run typecheck` 通过（不自动运行 E2E）。
- [x] 5.2 更新 `README.md`（评价接口 `POST /api/reviews/images`、`DELETE /api/reviews/{id}`、`GET /api/files/reviews/{name}`、提交请求 `images` 字段、公开路径与权限说明、买家 Web 端评价入口与我的评价页）；补充 `docs/specs/m2-product-inventory.md` 评价说明指向本 change（若已有评价描述则同步）。
- [x] 5.3 最终验证：`cd backend && mvn test` 全绿；`cd frontend && npm run build` 通过；根 `npm run check` 退出码 0 且 OpenSpec 校验包含 `add-product-reviews`；内置浏览器走查商品详情评论区、评价弹窗、图片预览与删除流程并勾选本文件任务。
