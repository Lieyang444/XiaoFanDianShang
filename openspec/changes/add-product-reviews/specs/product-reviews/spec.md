# product-reviews Specification

## ADDED Requirements

### Requirement: 评价提交与订单约束

买家 MUST 仅能对本人名下且状态为 `COMPLETED` 的订单提交评价；每条订单最多存在一条评价。请求 MUST 包含 1–5 的整数评分，可选包含 0–500 字符文字与 0–6 张站内评价图片地址（`/api/files/reviews/{uuid}.{jpg|jpeg|png|webp}`）。提交 MUST 调用 `POST /api/orders/{orderNo}/reviews`（需登录与 `Idempotency-Key`），成功返回 `201` 与含 `userId`、`images` 的评价对象。

#### Scenario: 完成订单提交评价成功

- **WHEN** 买家的订单处于 `COMPLETED` 且尚未评价，提交 `{ rating: 5, content: "质量很好" }`
- **THEN** 接口返回 `201`，响应含 `rating=5`、`content="质量很好"`、当前买家 `userId` 与 `images=[]`
- **AND** 该订单随后再次提交评价返回 `409 REVIEW_EXISTS`

#### Scenario: 非完成订单与非法入参被拒绝

- **WHEN** 买家对 `PAID` 或 `SHIPPED` 订单提交评价，或提交缺失/超界评分、超 500 字文字、超过 6 张或非站内图片地址
- **THEN** 非 `COMPLETED` 订单返回 `400 INVALID_REQUEST` 且不写入评价
- **AND** 评分/文字/图片非法分别返回 `400 INVALID_REQUEST` 与 `fieldErrors.rating`/`fieldErrors.content`/`fieldErrors.images`

#### Scenario: 非本人订单不可评价

- **WHEN** 买家或运营账号对不属于自己的订单号提交评价
- **THEN** 接口返回 `404 NOT_FOUND`，不泄露订单信息且不创建评价

### Requirement: 评价图片上传与公开读取

登录用户 MUST 可通过 `POST /api/reviews/images`（multipart 字段 `file`，需 `Idempotency-Key`）上传 JPEG/PNG/WebP 图片，单张不超过 5MB；服务端 MUST 校验声明类型与文件魔数并写入 `uploads/reviews/`，返回 `201 { url }`。上传后的图片 MUST 可通过 `GET /api/files/reviews/{name}` 匿名读取且拒绝路径穿越。

#### Scenario: 上传合法图片并公开读取

- **WHEN** 买家上传一张合法 PNG（≤5MB）到 `POST /api/reviews/images`
- **THEN** 返回 `201`，`url` 形如 `/api/files/reviews/{uuid}.png`
- **AND** 匿名访问该 `url` 返回 `200` 且 `Content-Type` 为 `image/png`

#### Scenario: 非法文件被拒绝

- **WHEN** 用户上传缺失文件、超过 5MB 文件、GIF 等不支持类型或声明类型与魔数不符的文件
- **THEN** 分别返回 `400 INVALID_REQUEST`（`fieldErrors.file`）、`413 PAYLOAD_TOO_LARGE`、`415 UNSUPPORTED_MEDIA_TYPE`、`400 INVALID_REQUEST`（`fieldErrors.file`）
- **AND** 服务端不保留任何已写入磁盘的非法文件

### Requirement: 评价列表与评分展示

`GET /api/products/{productId}/reviews` MUST 公开返回该商品评价列表（按 `id` 倒序，最多 100 条），每条 MUST 包含 `id`、`userId`、`productId`、`productName`、`productImageUrl`、`rating`、`content`、`nickname`、`images`（按创建顺序）与 `createdAt`。商品详情 `ratingAvg` 与 `reviewCount` MUST 随评价新增与删除实时重算。

#### Scenario: 商品详情展示评分与评论

- **WHEN** 某商品存在一条 5 星带 2 张图片的评价，买家打开商品详情与评论列表
- **THEN** 商品详情 `ratingAvg=5.0`、`reviewCount=1`
- **AND** 评论列表返回该评价的星级、文字、昵称、时间与长度为 2 的 `images` 数组，图片地址可通过 `/api/files/reviews/...` 访问

### Requirement: 评价删除与权限校验

`DELETE /api/reviews/{id}` MUST 仅允许评价作者本人调用（需登录与 `Idempotency-Key`），成功返回 `204`；非作者（包括 `ADMIN`/商家账号）MUST 返回 `403 FORBIDDEN`；评价不存在 MUST 返回 `404 NOT_FOUND`。系统 MUST NOT 提供运营/商家修改或删除评价的任何接口。删除成功后 MUST 移除评价及其图片记录、清理图片文件，商品评分与评价数 MUST 重新计算。

#### Scenario: 本人删除评价并回退评分

- **WHEN** 买家删除自己的评价
- **THEN** 返回 `204`，该评价从商品评论列表与个人评价列表消失
- **AND** 商品详情 `reviewCount` 减少、`ratingAvg` 仅按剩余评价计算；再次删除同一评价返回 `404 NOT_FOUND`

#### Scenario: 越权删除被拒绝

- **WHEN** 其他买家或运营 `ADMIN` 账号调用 `DELETE /api/reviews/{id}` 删除不属于自己的评价
- **THEN** 返回 `403 FORBIDDEN`，评价与图片保持不变
- **AND** 运营后台不存在评价修改/删除入口或 `/api/admin/reviews` 接口

### Requirement: 买家 Web 端评价交互

买家 Web 端商品详情页 MUST 展示评分汇总星级、评论列表（昵称、星级、时间、文字与图片缩略图，点击缩略图可大图预览）及空态；本人评价 MUST 显示删除按钮，删除前二次确认，成功后刷新评论与评分汇总。订单详情页 MUST 在 `COMPLETED` 且未评价时提供「评价商品」弹窗：星级必填（1–5）、文字 0–500 字、图片最多 6 张（自定义上传接口、可删除缩略图）、错误回显；提交成功后订单显示「已评价」。新增 `/buyer/reviews`「我的评价」页 MUST 列出本人评价并支持图片预览与删除本人评价，需 `BUYER` 登录访问。

#### Scenario: 提交带图评价并在商品详情查看与删除

- **WHEN** 买家确认收货后在订单详情点击「评价商品」，选择 5 星、填写「质量很好」、上传 1 张图片并提交
- **THEN** 前端发出带 `Idempotency-Key` 的图片上传与 `POST /api/orders/{orderNo}/reviews` 请求，成功后订单显示「已评价」
- **AND** 商品详情评论区展示该评价、5 星与缩略图，点击缩略图可预览大图；本人可见删除按钮，确认删除后评论消失且评分汇总刷新

#### Scenario: 非本人评价不显示删除按钮且越权删除失败

- **WHEN** 未登录用户或其他买家浏览商品详情，任务栏或页面中不存在对他人评价的删除入口
- **THEN** 仅评价本人（`review.userId === 当前登录买家 id`）显示删除按钮
- **AND** 若直接调用 `DELETE /api/reviews/{id}` 删除他人评价，后端返回 `403 FORBIDDEN`
