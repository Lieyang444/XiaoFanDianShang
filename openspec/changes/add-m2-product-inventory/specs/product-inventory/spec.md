# product-inventory Specification

## ADDED Requirements

### Requirement: 买家商品列表（F2.1）

系统 MUST 提供公开 `GET /api/products`，仅返回 `status = on` 的商品，默认按 `created_at DESC, id DESC` 分页。列表项 MUST 包含 `id`、`title`、`subtitle`、`coverUrl`、`priceCents`、`stock`、`soldOut`、`categoryId`、`categoryName`、`sales`、`createdAt`，MUST NOT 包含 `stockAlert`/`sortWeight`/`createdBy`/`updatedAt` 等运营字段。

#### Scenario: 列表仅返回在售商品并按创建时间倒序分页

- **WHEN** 买家调用 `GET /api/products?page=1&size=12`，库中存在 `on`、`draft`、`off` 三种状态商品
- **THEN** 响应仅包含 `status=on` 的商品，`items` 按 `created_at DESC, id DESC` 排序并包含 `title`/`subtitle`/`coverUrl`/`priceCents`/`stock`/`soldOut`
- **AND** `draft` 与 `off` 商品不出现，响应字段不含 `stockAlert`/`sortWeight`/`createdBy`/`updatedAt`

#### Scenario: 筛选与分页参数校验

- **WHEN** 买家传入非法 `page`/`size`（如 `page=0`、`size=101`）或 `minPriceCents > maxPriceCents`
- **THEN** 返回 `400 INVALID_REQUEST`
- **AND** 合法 `keyword`、`categoryId`、`minPriceCents`、`maxPriceCents` 与兼容 `sort=sales|price_asc|price_desc` 仍生效

### Requirement: 买家商品详情与售罄限制（F2.1）

系统 MUST 提供公开 `GET /api/products/{id}`，仅返回 `status = on` 商品；响应 MUST 为 `{ product, ratingAvg, reviewCount }`，`product` 含 `description` 与 `detailImages` 数组。非 `on` 或不存在 MUST 返回 `404 NOT_FOUND`。库存为 0 MUST 标记 `soldOut=true`，且订单接口 MUST 拒绝下单。

#### Scenario: 非在售商品详情不可访问

- **WHEN** 买家请求 `GET /api/products/{id}`，该商品为 `draft`、`off` 或不存在
- **THEN** 返回 `404` 且 `error.code=NOT_FOUND`

#### Scenario: 库存为 0 显示已售罄且不可下单

- **WHEN** 买家浏览 `status=on` 且 `stock=0` 的商品详情并尝试 `POST /api/orders` 购买
- **THEN** 列表与详情返回 `soldOut=true`，`POST /api/orders` 返回 `400 INVALID_REQUEST`（`fieldErrors.quantity`）
- **AND** 不创建订单、不扣减库存

### Requirement: 后台商品新增与编辑（F2.2）

`/api/admin/products` 新增与 `/api/admin/products/{id}` 编辑 MUST 仅允许 `ADMIN` 且写接口携带 `Idempotency-Key`。系统 MUST 校验 `title`（去空白 1–128）、`priceCents`（整数且 > 0）、`stock`（整数 ≥ 0）、`coverUrl`（必填且合法图片 URL）、`detailImages`（≤9 项且每项合法）、`stockAlert`（0–999，缺省 5）与 `status`（`draft`/`on`/`off`，缺省 `on`）。非法字段 MUST 返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指出字段。编辑 MUST NOT 修改 `stock`。

#### Scenario: 运营新增与编辑商品校验并即时生效

- **WHEN** 运营携带 `Idempotency-Key` 调用 `POST /api/admin/products` 提交合法 `{ title, subtitle, description, priceCents, stock, stockAlert, coverUrl, detailImages, categoryId, status }`
- **THEN** 返回 `201 AdminProductResponse`（含 `lowStock`、`createdBy`、`createdAt`、`updatedAt`），买家端 `GET /api/products` 立即可见
- **AND** 运营调用 `PUT /api/admin/products/{id}` 修改价格后，新订单按下单时新价格计算，历史订单明细保持不变

#### Scenario: 非法字段与编辑修改库存被拒绝

- **WHEN** 运营提交空标题、`priceCents=0`、小数或字符串 `priceCents`、负库存、缺少或非法 `coverUrl`、超过 9 张或非法 `detailImages`、未知字段 `createdAt`，或在 `PUT` 中显式传 `stock`
- **THEN** 返回 `400 INVALID_REQUEST`，`fieldErrors` 指出 `title`/`priceCents`/`stock`/`coverUrl`/`detailImages`/`createdAt` 等字段
- **AND** 数据库不产生或修改商品记录

### Requirement: 后台商品状态机与软删除（F2.2）

系统 MUST 支持状态 `draft`、`on`、`off`；`POST /api/admin/products/{id}/status` MUST 允许 `draft→on/off`、`on→off`、`off→on`，同状态幂等返回 `200`，`on→draft` 与 `off→draft` MUST 返回 `409 INVALID_STATE_TRANSITION`。`DELETE /api/admin/products/{id}` MUST 将状态置为 `off` 并返回 `204`，不得物理删除。下架后买家端立即不可访问，历史订单明细快照 MUST 保持不变。

#### Scenario: 下架、软删除与重新上架

- **WHEN** 运营将 `on` 商品下架或调用 `DELETE /api/admin/products/{id}`，随后再调用状态接口将其上架
- **THEN** 下架/软删除返回 `200`/`204` 且 `status=off`，买家列表不再返回、详情返回 `404 NOT_FOUND`、下单返回 `400`
- **AND** 重新上架后恢复买家可见，历史订单明细不变

#### Scenario: 非法状态迁移被拒绝

- **WHEN** 运营对 `on` 或 `off` 商品提交 `{ "status": "draft" }`
- **THEN** 返回 `409 INVALID_STATE_TRANSITION`
- **AND** 商品状态保持不变

### Requirement: 后台商品权限与幂等（F2.2）

`/api/admin/products/**` MUST 仅允许 `ADMIN` 访问；未登录 MUST 返回 `401 UNAUTHENTICATED`，买家 MUST 返回 `403 FORBIDDEN`。写接口缺少 `Idempotency-Key` MUST 返回 `400 IDEMPOTENCY_KEY_REQUIRED`；相同幂等键重放 MUST 返回首次响应且不重复写入。

#### Scenario: 权限与幂等键校验

- **WHEN** 未登录或买家访问 `/api/admin/products/**`，或运营写接口缺少 `Idempotency-Key`
- **THEN** 未登录返回 `401 UNAUTHENTICATED`、买家返回 `403 FORBIDDEN`、缺少幂等键返回 `400 IDEMPOTENCY_KEY_REQUIRED`

#### Scenario: 相同幂等键重放新增请求

- **WHEN** 运营以相同 `Idempotency-Key` 两次提交相同的 `POST /api/admin/products`
- **THEN** 两次返回相同状态码与响应体，数据库仅新增 1 条商品记录

### Requirement: 商品图片上传（F2.3）

系统 MUST 提供 `POST /api/admin/products/images`（ADMIN、`Idempotency-Key` 必填、`multipart/form-data` 字段 `file`），仅接受 `image/jpeg`、`image/png`、`image/webp` 且单张 ≤5MB，MUST 同时校验声明 `Content-Type` 与文件魔数，并以服务端 UUID 命名存储；成功 MUST 返回 `201 { url }`。类型不符 MUST 返回 `415 UNSUPPORTED_MEDIA_TYPE`，超限 MUST 返回 `413 PAYLOAD_TOO_LARGE`，空文件或魔数不符 MUST 返回 `400 INVALID_REQUEST`。

#### Scenario: 上传合法图片

- **WHEN** 运营携带 `Idempotency-Key` 上传合法 jpeg/png/webp 且 ≤5MB 的商品图片
- **THEN** 返回 `201 { url }`，`url` 形如 `/api/files/products/{uuid}.{ext}`
- **AND** 相同幂等键重放返回同一 `url`，不重复落盘

#### Scenario: 图片类型与大小校验

- **WHEN** 运营上传超过 5MB 文件、声明非图片类型、魔数不符或空文件
- **THEN** 分别返回 `413 PAYLOAD_TOO_LARGE`、`415 UNSUPPORTED_MEDIA_TYPE`、`400 INVALID_REQUEST`（`fieldErrors.file`）
- **AND** 不写入文件、不修改任何商品记录

### Requirement: 商品图片公开读取与失败保留（F2.3）

系统 MUST 提供公开只读 `GET /api/files/products/{name}`，`name` MUST 匹配 `^[a-f0-9-]+\.(jpg|jpeg|png|webp)$`，返回正确 `Content-Type` 与 `Cache-Control: public, max-age=86400`；非法名或不存在 MUST 返回 `404 NOT_FOUND`。图片上传或商品保存失败时 MUST 保留商品原有图片引用且不产生半条商品记录。

#### Scenario: 匿名读取商品图片

- **WHEN** 匿名请求 `GET /api/files/products/{name}` 且文件存在
- **THEN** 返回 `200`、图片内容、正确 `Content-Type` 与 `Cache-Control: public, max-age=86400`

#### Scenario: 非法文件名与上传失败保留原图

- **WHEN** 请求含路径穿越或非法文件名，或运营编辑商品时新图上传失败
- **THEN** 非法文件名返回 `404 NOT_FOUND`
- **AND** 商品原 `coverUrl`/`detailImages` 保持不变

### Requirement: 库存调整与留痕（F2.4）

系统 MUST 提供 `POST /api/admin/products/{id}/stock`（ADMIN、`Idempotency-Key` 必填），请求体仅接受 `{ delta, reason }`。`delta` MUST 为非 0 整数，`reason` MUST 去空白后 1–100 字符；库存调整 MUST 原子并保证不为负，且同一事务写入只追加 `stock_log`（前后值、`delta`、当前运营 id、原因、时间）。调整后库存为负或超上限 MUST 返回 `400 INVALID_REQUEST`（`fieldErrors.delta`）。

#### Scenario: 运营调整库存并写入留痕

- **WHEN** 运营携带 `Idempotency-Key` 调用 `POST /api/admin/products/{id}/stock` 提交 `{ "delta": -3, "reason": "盘亏修正" }`
- **THEN** 返回 `200 AdminProductResponse`，库存减少 3，`stock_log` 新增 `before_stock`、`after_stock`、`delta=-3`、`operator_id=运营 id`、`reason="盘亏修正"`
- **AND** `GET /api/admin/products/{id}/stock-logs` 可查询该记录，相同幂等键重放不重复扣减或写日志

#### Scenario: 库存不得为负与参数校验

- **WHEN** 运营提交 `delta=0`、非整数、`reason` 为空或超过 100 字符，或提交导致调整后库存为负的 `delta`
- **THEN** 返回 `400 INVALID_REQUEST`，`fieldErrors` 指出 `delta` 或 `reason`
- **AND** 库存与 `stock_log` 均不改变

### Requirement: 系统库存变更留痕（F2.4）

商品新建初始库存 > 0、下单扣减、取消订单回补与同意退款回补 MUST 在同一事务写入 `stock_log`；系统动作 `operator_id` MUST 为 `NULL` 且 `reason` MUST 包含对应单号（`ORDER_CREATE:{orderNo}`/`ORDER_CANCEL:{orderNo}`/`REFUND_APPROVED:{refundNo}`）。`GET /api/admin/products/{id}/stock-logs` MUST 仅允许 `ADMIN` 访问。

#### Scenario: 下单、取消与退款产生系统库存日志

- **WHEN** 买家下单、运营/买家取消待支付订单、运营同意退款
- **THEN** 每次库存变化均写入对应 `stock_log`，前后值连续且 `delta` 等于差值
- **AND** 未登录或买家访问库存日志接口返回 `401`/`403`

### Requirement: 低库存预警（F2.4）

系统 MUST 为每个商品维护 `stock_alert` 阈值（默认 5，0 表示关闭预警）。运营商品列表 MUST 返回 `lowStock`，判定规则为 `stock < stockAlert`。买家商品响应 MUST 返回 `soldOut = (stock == 0)` 且 MUST NOT 暴露 `stockAlert`。

#### Scenario: 低库存预警判定与阈值

- **WHEN** 商品 `stockAlert=5` 且库存分别为 4 与 5；或 `stockAlert=0` 且 `stock=0`
- **THEN** 库存 4 时 `lowStock=true`，库存 5 时 `lowStock=false`；`stockAlert=0` 时恒为 `lowStock=false`
- **AND** 库存 0 时买家响应 `soldOut=true` 且后台列表标记低库存

### Requirement: 商品快照读取与订单明细快照（F2.5）

系统 MUST 提供模块内只读快照服务返回商品 `{ id, title, priceCents, status, stock, coverUrl }`。下单 MUST 经快照校验 `status=on` 与库存，并将 `title`、`coverUrl`、`priceCents`、`quantity` 写入 `order_items` 快照，金额 MUST 按快照单价 × 数量以整数分计算。后续改价、改标题、下架或软删除 MUST NOT 修改历史订单明细与金额。

#### Scenario: 下单写入快照且后续改价下架不回溯

- **WHEN** 买家下单后，运营修改商品标题/价格并将商品下架或软删除
- **THEN** 既有订单详情与后台订单明细的 `productName`/`priceCents`/订单金额保持不变
- **AND** 新订单按最新价格计算，下架商品下单返回 `400 INVALID_REQUEST`

#### Scenario: 非在售或库存不足商品不可下单

- **WHEN** 商品为 `draft`、`off` 或库存不足时买家调用 `POST /api/orders`
- **THEN** 返回 `400 INVALID_REQUEST`（`fieldErrors.productId` 或 `quantity`）
- **AND** 不创建订单、不扣减库存、不写 `stock_log`

### Requirement: 数据模型与回归一致性（F2.2/F2.4）

`products` MUST 使用 M2 字段并满足 `price_cents > 0`、`stock >= 0`；`stock_log` MUST 只追加并满足 `after_stock - before_stock = delta`。订单支付/取消/退款状态机、金额整数分、UTC+8 时间、幂等键与 M1 微信登录/手机号脱敏 MUST 保持既有行为。

#### Scenario: 迁移后既有流程回归通过

- **WHEN** 执行后端全量单测、前端构建与根检查，并通过 API 完成登录、上传图片、创建商品、调整库存、下单、支付、取消与退款
- **THEN** 既有验收（金额整数分、UTC+8 时间、幂等键、订单状态机、手机号脱敏）继续通过
- **AND** 下单、取消、退款产生对应系统 `stock_log` 且库存前后值连续、无负库存
