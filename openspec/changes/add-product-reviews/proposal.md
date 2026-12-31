# Proposal: 商品评价增强（图片、删除与权限）

## 背景

后端已有最小评价能力：`GET /api/products/{id}/reviews`、`GET /api/reviews/mine`、`POST /api/orders/{orderNo}/reviews`（仅 `COMPLETED` 订单、评分 1–5、文字选填、每订单一条），以及 `reviews` 表（`uk_reviews_order_item` 唯一约束）与商品详情 `ratingAvg`/`reviewCount` 汇总。但现状缺少：

1. 评价图片上传、存储与展示（缩略图预览）；
2. 买家删除自己的评价（以及删除权限与商家/他人越权的校验）；
3. 买家 Web 端的评价提交入口、商品详情评论列表、评分展示与「我的评价」页面；
4. 针对评价创建/删除/图片上传的完整自动化测试与 OpenAPI 契约描述。

## 目标

1. **提交评价**：已确认收货（订单状态 `COMPLETED`）且属于当前买家的订单可评价，评分必填 1–5 星，文字 0–500 字符，图片 0–6 张；同一订单已有评价时返回 `409 REVIEW_EXISTS`。
2. **图片**：新增评价图片上传 `POST /api/reviews/images`（multipart，JPEG/PNG/WebP，≤5MB，服务端校验魔数并随机命名存储于 `uploads/reviews/`），公开读取 `GET /api/files/reviews/{name}`；评价仅接受站内 `/api/files/reviews/` 图片地址。
3. **展示**：商品详情公开返回评论列表（评分、文字、图片、评价人昵称、时间、`userId`），评分与评价数随新增/删除实时重算；买家 Web 端商品详情页展示评分汇总星级、评论列表与图片缩略图（点击可大图预览）。
4. **删除与权限**：`DELETE /api/reviews/{id}` 仅评价作者本人可调用；他人或 `ADMIN` 返回 `403 FORBIDDEN`；评价不存在返回 `404 NOT_FOUND`；成功后 `204` 并同步删除图片记录与评分汇总。系统不提供任何运营/商家修改或删除评价的接口与入口。
5. **买家 Web 端闭环**：订单详情页在 `COMPLETED` 且未评价时提供「评价商品」弹窗（星级、文字、图片上传与缩略图、删除待上传图片）；已评价显示「已评价」；新增「我的评价」页 `/buyer/reviews`（列表、图片预览、删除本人评价）。

## 范围

- 后端：`ReviewController`、`ReviewService`、`ReviewMapper`、`Review` 实体、`ReviewRequest`/`ReviewResponse`、新增 `ReviewImageStorageService`、`FileController`、`SecurityConfig`、`JwtAuthenticationFilter`、`OpenApiConfig`、`schema.sql`（新增 `review_images` 表，兼容既有库，无需 ALTER）。
- 前端：`frontend/src/api/buyer.ts`、`frontend/src/types/index.ts`、`BuyerProductView.vue`、`BuyerOrderDetailView.vue`、新增 `BuyerReviewsView.vue`、`BuyerLayout.vue`（导航加入「我的评价」）、`router/index.ts`、`styles/main.css`。
- 测试与文档：后端单测/控制器/安全/OpenAPI 测试；`tests/e2e/BuyerWeb.spec.ts` 新增评价闭环用例（不自动运行）；`README.md`、OpenAPI 描述、本 change。

## 非目标

- 不提供评价修改、追评、商家回复、点赞、举报、审核/屏蔽后台。
- 不重写微信小程序页面（既有小程序评价列表保持兼容，新增字段向后兼容）。
- 不清理历史上传的孤儿图片（上传后未提交评价的文件），不引入对象存储/图片压缩。

## 关键假设（批准时请确认）

- “已完成的订单”按现有状态机指 `COMPLETED`（买家确认收货后）。
- 每个订单最多提交一条评价；删除评价后允许该订单重新评价（删除即解除唯一约束）；如需“删除后永久不可再评”请说明，将改为保留占位记录。
- 文字评价选填、图片选填（“提交文字评价及上传图片”理解为两项能力均支持，图片数量上限 6）。
- 本次交付后端 API + 买家 Web 端；运营后台无评价管理功能（也不得删除/修改）。

## 验收

- `cd backend && mvn test`、`cd frontend && npm run build`、根 `npm run check` 全部通过且退出码 0。
- 冒烟/手工走查：完成订单 → 提交 5 星评价含图片 → 商品详情显示评分汇总、评论与缩略图预览 → 我的评价删除 → 商品评分与评论数回落；他人/运营删除返回 403。
