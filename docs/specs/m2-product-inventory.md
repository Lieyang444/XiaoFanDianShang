# M2 商品与库存模块 Spec

| 项目 | 内容 |
|---|---|
| 模块 | M2 商品与库存模块（商品列表与详情、后台商品管理、图片上传与管理、库存管理与预警、商品快照读取） |
| 文档版本 | v0.2（已批准并按推荐方案 Q1～Q10 实施） |
| 日期 | 2026-12-31 |
| 所属平台 | XiaoFanDianShang 双端电商平台（微信小程序买家 + Web 管理后台运营） |
| 上游约束 | `docs/specs/platform-conventions-migration.md`（全局约定 G-A～G-H）、`openspec/changes/refactor-platform-conventions/specs/platform/spec.md`（GC-01～GC-18） |
| 关联规格 | `docs/specs/m1-identity-user.md`（v0.1，已实施）、`docs/specs/auth-module.md`（v2.1，已实施）、`docs/specs/platform-conventions-migration.md` |
| 实施方式 | 已转为 OpenSpec change `openspec/changes/add-m2-product-inventory/` 实施，实施以 change 内的规格与任务为准 |

> 说明：本规格在既有平台约定、`auth-module.md` 与 M1 之上定义 M2 增量。未在本文件重述的通用规则（金额整数分、UTC+8 时间、写接口幂等键、错误响应契约 `{"error":{"code","message","fieldErrors"?}}`、双端角色、公开/鉴权路径）一律沿用平台规格。现有评价、分类（单级）、订单、退款能力不在 M2 变更范围，但需保持兼容。

---

## 1. 模块边界定义

### 1.1 In Scope（核心功能）

| 能力 | 说明 | 对应用户故事 / 验收 |
|---|---|---|
| 商品列表与详情展示 | 买家端在售商品分页列表（仅 `status = on`）、图文详情、价格与可售库存展示；库存为 0 显示「已售罄」且不可下单 | US-1 / F2.1 |
| 后台商品管理 | 新增、编辑、上下架、软删除（`status = off`）；校验标题非空、价格 > 0、库存 ≥ 0、主图已上传；保存后买家端即时生效 | US-2 / F2.2 |
| 图片上传与管理 | 运营上传主图与详情图（jpg/png/webp，单张 ≤ 5MB），返回公开可访问 URL；上传失败不改动既有商品图片，不产生半条记录 | US-2 / F2.3 |
| 库存管理与预警 | 运营调整可售库存（不得为负），写入只追加的 `stock_log`（前后值、差值、操作人、原因）；低于预警阈值（默认 5 件）时后台列表高亮提示 | US-3 / F2.4 |
| 商品快照读取 | 向订单模块提供商品 id、标题、单价、上架状态与可售库存；下单时写入订单明细快照，后续改价/下架不回溯历史订单 | US-1、US-2 / F2.5 |

### 1.2 Out of Scope

- 多规格 SKU、商品分类多级树（保留现有单级分类）、购物车、搜索与推荐算法（保留既有简单关键词/分类/价格筛选与排序参数，不做新搜索或推荐能力）。
- 商品评价、问答、收藏、销量排行：商品评价的图片上传、删除与权限校验已由 `openspec/changes/add-product-reviews/` 补齐（问答、收藏、销量排行仍不扩展；`sales` 字段沿用既有累加逻辑）。
- 批量导入导出、预售与秒杀、价格体系与促销引擎、优惠券、会员价、运费模板。
- 多商户/店铺体系（平台全局约定已移除）。
- `funnel_event` 埋点与转化漏斗（数据模型中仅弱关联，归后续分析模块，M2 不建表、不写入）。
- 商品审核流、定时上架、版本历史与操作审计（除 `stock_log` 外的通用审计）。
- 对象存储迁移本身（若采用云存储，仅定义存储抽象与契约，不包含迁移历史文件工具）。

### 1.3 角色与终端

| 角色 | 终端 | 本模块职责 |
|---|---|---|
| 买家 `BUYER`（可匿名浏览商品） | 微信小程序 | 浏览在售商品列表与图文详情、查看价格/库存与「已售罄」；售罄商品不可进入下单流程 |
| 运营 `ADMIN` | Web 管理后台 | 商品新增/编辑/上下架/软删除、主图与详情图上传、库存调整与低库存查看、查看商品快照相关展示 |

---

## 2. 核心用户故事

| 编号 | 角色 | 故事 | 验收映射 |
|---|---|---|---|
| US-1 | 买家 | As a 买家，I want to 浏览在售商品并查看图文详情、价格与库存，so that 判断该商品是否值得购买。 | F2.1、F2.5 |
| US-2 | 运营 | As a 运营，I want to 在后台快速上架、下架、改价和调整库存，so that 用最少人工维护 10–30 个 SKU。 | F2.2、F2.3、F2.5 |
| US-3 | 运营 | As a 运营，I want to 在库存偏低时收到提示，so that 及时补货并避免超卖客诉。 | F2.4 |

---

## 3. 验收标准（F2.1～F2.5）

> 验收术语：`WHEN` 触发条件，`THEN` 主响应，`AND` 必须同时满足的附加约束；每条验收标准映射至少一条可执行测试用例（见第 8 节）。

### F2.1 商品列表与详情

**验收原文**

- **WHEN** 买家进入商品列表页
- **THEN** 系统仅返回 `status = on` 的商品，按创建时间倒序分页展示主图、标题、价格与可售库存
- **AND** 库存为 0 的商品显示「已售罄」且不允许进入下单流程

**规格细则**

1. 列表接口：`GET /api/products`（公开，无需登录；携带无效 token 亦按公开接口放行）。
   - 查询参数沿用既有平台契约：`keyword`、`categoryId`、`minPriceCents`、`maxPriceCents`、`sort`、`page`（默认 1，≥1）、`size`（默认 12，1–100）；非法分页/价格区间返回 `400 INVALID_REQUEST`。
   - 仅返回 `status = 'on'` 的商品；`draft`（草稿）与 `off`（已下架/软删除）绝对不出现在列表。
   - 默认排序改为按创建时间倒序 `created_at DESC, id DESC`（满足 F2.1；既有 `sort=sales|price_asc|price_desc|newest` 仍兼容，非法/缺省回退默认排序，见 Q6）。
   - 分页响应结构保持 `PageResponse`：`{ items, total, page, size }`。
   - 列表项字段（买家视图）：`id`、`title`、`subtitle`、`coverUrl`、`priceCents`（整数分）、`stock`（可售库存）、`soldOut`（`stock === 0`）、`categoryId`、`categoryName`、`sales`、`createdAt`；不返回运营字段（`stockAlert`、`sortWeight`、`createdBy`、`updatedAt`）。
2. 详情接口：`GET /api/products/{id}`（公开）。
   - 商品不存在、或 `status` 为 `draft`/`off` 时统一返回 `404` + `{"error":{"code":"NOT_FOUND","message":"商品不存在或已下架"}}`，不泄露草稿/下架商品信息。
   - 响应结构保持 `{ "product": { ... }, "ratingAvg": number, "reviewCount": number }`；`product` 在列表项字段基础上增加 `detailImages`（`string[]`，图文详情图 URL 列表，可为空数组）与 `description`（可选文字详情，保留既有字段）。
   - 仍允许展示 `stock = 0` 的在售商品（用于展示「已售罄」状态），但必须标记 `soldOut: true`。
3. 价格与库存展示：
   - 金额遵循 GC-01～GC-03：存储与传输使用整数分 `priceCents`，展示层格式化为元（如 `7900` → `¥79.00`）；小程序与管理后台不得使用浮点运算。
   - 库存展示为可售库存 `stock`；不向买家展示预警阈值。
4. 「已售罄」与下单限制：
   - 买家端列表页与详情页对 `soldOut = true` 的商品展示醒目标识「已售罄」；详情页「立即购买」按钮禁用/置灰并提示「已售罄」，点击不进入确认订单页。
   - 确认订单页若商品在浏览后变为售罄，提交时服务端仍须拒绝：`POST /api/orders` 对 `status != 'on'` 或库存不足返回 `400 INVALID_REQUEST`（`fieldErrors.productId` 或 `fieldErrors.quantity`），不得创建订单、不得扣减库存；不新增专用错误码。
   - 取消订单/退款同意回补库存后，商品自动恢复可售（无需人工干预），前端重新请求即展示最新库存。
5. 详情图展示：小程序详情页按 `detailImages` 顺序纵向展示图文，主图使用 `coverUrl`；相对路径（`/api/files/products/...`）按请求基地址拼接展示，`https://` 绝对地址直接使用。

### F2.2 后台商品管理

**验收原文**

- **WHEN** 运营提交商品新增或编辑
- **THEN** 系统校验标题非空、价格 > 0、库存 ≥ 0、主图已上传后保存，并在买家端即时生效
- **AND** 商品下架后从买家端列表与详情中不可访问，但历史订单明细快照保持不变

**规格细则**

1. 权限与通用规则：`/api/admin/products/**` 仅 `ADMIN` 可访问（未登录 `401 UNAUTHENTICATED`，买家 `403 FORBIDDEN`）；所有写接口（`POST`/`PUT`/`DELETE`）必须携带 `Idempotency-Key`，幂等重放不得重复创建/修改/写日志。
2. 后台列表：`GET /api/admin/products?keyword=&status=`（ADMIN）。
   - `keyword` 对 `title`/`subtitle` 模糊匹配（沿用既有行为并覆盖新标题字段）；`status` 可选 `draft|on|off`，非法值返回 `400 INVALID_REQUEST`；不传返回全部状态；按 `updated_at DESC, id DESC` 或 `id DESC` 展示（实现 change 确认，列表不分页沿用既有后台契约）。
   - 响应为 `AdminProductResponse` 数组：`id`、`title`、`subtitle`、`description`、`coverUrl`、`detailImages`、`priceCents`、`stock`、`stockAlert`、`lowStock`（见 F2.4）、`status`、`sortWeight`、`categoryId`、`categoryName`、`sales`、`createdBy`、`createdAt`、`updatedAt`。
3. 新增商品：`POST /api/admin/products`（ADMIN，幂等键必填，成功 `201 AdminProductResponse`）。
   - 请求体：`{ "title": string, "subtitle"?: string, "description"?: string, "priceCents": number, "stock": number, "stockAlert"?: number, "coverUrl": string, "detailImages"?: string[], "categoryId"?: number, "status"?: "draft"|"on"|"off", "sortWeight"?: number }`。
   - 严格校验（未知字段、重复键、非 JSON、类型不符按平台约定 `400 INVALID_REQUEST`）：
     - `title`：字符串，去首尾空白后 1–128 字符，不得为空或纯空白；否则 `fieldErrors.title`。
     - `subtitle`：可选字符串，去空白后 ≤255 字符；`description`：可选字符串，≤1000 字符。
     - `priceCents`：整数且 **> 0**（F2.2 要求价格 > 0，与现状允许 0 不同，见 Q7）；必须为 JSON 整数，拒绝小数/字符串/负数/溢出（GC-01/GC-02）；否则 `fieldErrors.priceCents`。
     - `stock`：整数且 `0 ≤ stock ≤ 1_000_000`；否则 `fieldErrors.stock`。
     - `stockAlert`：可选整数，`0 ≤ stockAlert ≤ 999`，缺省 `5`（默认 5 件预警阈值）；`0` 表示不预警（见 F2.4）。
     - `coverUrl`：必填，去空白后非空且 ≤512 字符；必须为本站上传路径（以 `/api/files/products/` 开头且文件名合法）或合法 `https://`（云存储）URL；拒绝 `javascript:`、`data:`、`file:` 等协议；否则 `fieldErrors.coverUrl`（未上传主图即校验失败）。
     - `detailImages`：可选字符串数组，最多 9 张；每项均为合法图片 URL（规则同 `coverUrl`，长度 ≤512）；非数组或超限/非法项返回 `fieldErrors.detailImages`。
     - `categoryId`：可选；提供时分类必须存在，否则 `fieldErrors.categoryId`（沿用现有分类外键与删除置空规则）。
     - `status`：可选，枚举 `draft|on|off`；缺省见 Q3（推荐 `on`，保存后买家端即时可见，兼容现状默认上架）。非法值 `fieldErrors.status`。
     - `sortWeight`：可选整数（如 `-999999`～`999999`），缺省 `0`，仅后台排序/预留，不影响 F2.1 默认排序。
   - `createdBy` 为当前登录运营用户 id；`createdAt`/`updatedAt` 由服务端 `Clock(Asia/Shanghai)` 生成（GC-04），客户端传入一律拒绝。
   - 初始库存留痕（推荐，见 Q4）：若初始 `stock > 0`，同一事务写入 `stock_log`：`before_stock=0`、`after_stock=stock`、`delta=stock`、`operator_id=当前运营`、`reason="商品新建初始库存"`。
4. 编辑商品：`PUT /api/admin/products/{id}`（ADMIN，幂等键必填，成功 `200 AdminProductResponse`）。
   - 可编辑字段同新增（`title`、`subtitle`、`description`、`priceCents`、`stockAlert`、`coverUrl`、`detailImages`、`categoryId`、`status`、`sortWeight`），校验规则一致；`id` 不存在返回 `404 NOT_FOUND`。
   - **库存不通过编辑接口修改**：`stock` 字段不再作为 `PUT` 的可变字段（见 Q4）；请求体出现 `stock` 且与当前值不同（或任何显式 `stock`）返回 `400 INVALID_REQUEST`，`fieldErrors.stock` 提示使用库存调整接口；库存变更统一走 `POST /api/admin/products/{id}/stock`（F2.4）。
   - 更新为单条 `UPDATE`（同一事务），失败时不得产生字段部分写入；`updated_at` 服务端刷新；`created_by`、`created_at` 不可修改，客户端传入拒绝。
   - 对 `status = on` 商品的改价/改标题/改图保存成功后，买家端列表与详情即时生效（无服务端缓存）；已生成的订单明细快照不受影响（见 F2.5）。
5. 上下架：`POST /api/admin/products/{id}/status`（ADMIN，幂等键必填，成功 `200 AdminProductResponse`）。
   - 请求体：`{ "status": "draft" | "on" | "off" }`（替代现状整数 0/1；见 Q2）；未知字段/非法值 `400 INVALID_REQUEST`。
   - 状态机（状态值 `draft` 草稿、`on` 在售、`off` 下架/软删除）：
     - `draft → on`、`draft → off`、`on → off`、`off → on` 允许；
     - `on → draft` 及同状态重复变更按幂等处理（同状态直接返回 `200`，不视为非法）或返回 `409 INVALID_STATE_TRANSITION`（实现 change 明确其一；推荐同状态幂等返回 `200`，`on → draft` 返回 `409 INVALID_STATE_TRANSITION`）。
   - 下架（`on → off`）后：买家端列表不再返回、详情返回 `404 NOT_FOUND`；下单接口拒绝（`400 INVALID_REQUEST`，`fieldErrors.productId`）；历史订单明细与金额保持不变；商品记录、`stock_log` 均保留，可重新上架。
   - 上架（`→ on`）前须满足新增/编辑已保存的完整数据（标题、价格 > 0、主图等）；草稿保存时同样执行 F2.2 的字段校验。
6. 软删除：`DELETE /api/admin/products/{id}`（ADMIN，幂等键必填，成功 `204 No Content`）。
   - 软删除等价于将 `status` 置为 `off`（按验收数据模型「删除采用 status = off 软删除」），不做物理 `DELETE`，保留商品行、`stock_log`、订单明细快照；删除后买家端不可访问；重复删除返回 `204`（幂等）；不存在返回 `404 NOT_FOUND`。是否允许软删除后重新上架见 Q5。
7. Web 管理后台：
   - 商品管理页展示列表（主图缩略图、标题、副标题、价格、可售库存、预警阈值与低库存高亮、状态标签、操作）；低库存/售罄样式见 F2.4。
   - 新增/编辑表单：标题、副标题、文字详情、价格（元输入按字符串精确转为整数分，禁止浮点）、库存（仅新增时可填初始库存；编辑时展示当前库存并引导使用「调整库存」）、预警阈值、分类、主图与详情图上传控件、排序权重、状态；提交前做与后端一致的必填与格式校验，后端 `fieldErrors` 回显到对应字段。
   - 图片上传失败时保留表单中原有主图/详情图预览，不清空、不提交半成品；商品保存失败保留用户已填内容与已上传 URL。
   - 上下架、软删除、库存调整按钮均展示成功/失败消息并在成功后刷新列表；关键按钮提供稳定测试标识（如 `product-row-{id}`、`product-low-stock`、`product-stock-adjust`）。

### F2.3 图片上传

**验收原文**

- **WHEN** 运营上传商品图片
- **THEN** 系统校验格式为 jpg/png/webp、单张 ≤ 5MB，上传至云存储并返回公开访问 URL
- **AND** 上传失败时保留原有图片，不产生只写半条记录的脏数据

**规格细则**

1. 上传接口：`POST /api/admin/products/images`（ADMIN；写接口必须携带 `Idempotency-Key`；`multipart/form-data`，文件字段名 `file`）。
   - 格式校验：仅接受 `image/jpeg`、`image/png`、`image/webp`；同时校验 `Content-Type` 与文件头魔数（JPEG `FF D8 FF`、PNG `89 50 4E 47`、WebP `RIFF....WEBP`），两者不一致按非法处理；拒绝 SVG/GIF 等其他格式与空文件。
   - 大小限制：单张 ≤ 5MB（`5 * 1024 * 1024` 字节）；超过返回 `413 PAYLOAD_TOO_LARGE`；格式不符（声明类型不支持）返回 `415 UNSUPPORTED_MEDIA_TYPE`；魔数不匹配/空文件/字段缺失返回 `400 INVALID_REQUEST`（`fieldErrors.file`）。
   - 文件名由服务端随机生成（UUID + 扩展名），不使用客户端文件名；存储路径拒绝路径穿越；不提供目录枚举。
   - 成功返回 `201 { "url": "<公开可访问 URL>" }`。实现 change 可在需要时附加 `name`/`width`/`height` 等字段，但 `url` 必须存在。
   - 服务端全局 multipart 限制需同步提升（现状 `max-file-size: 2MB`、`max-request-size: 3MB`，不足以承载 5MB 商品图）；头像上传仍由业务层限制 2MB，不因全局限制提升而放宽。
   - 写接口幂等：同一 `Idempotency-Key` 重放返回首次 `201` 与相同 `url`，不重复落盘/覆盖文件。
2. 存储与公开读取：
   - 推荐存储方案（见 Q1）：沿用 M1 本地存储思路并抽象存储接口 `FileStorage`；开发环境落盘 `app.upload.dir/products/`（从 `backend/` 启动即 `backend/uploads/products/`，加入 `.gitignore`），生产通过 `APP_UPLOAD_DIR` 配置；若评审要求接入云存储（OSS/COS/S3 等），通过同一接口实现并返回公网 `https://` URL，上传/返回契约不变。
   - 公开读取：`GET /api/files/products/{name}`（公开只读，无需登录），返回图片内容与正确 `Content-Type`，建议 `Cache-Control: public, max-age=86400`（与头像一致）；`name` 必须匹配 `^[a-f0-9-]+\.(jpg|jpeg|png|webp)$`，非法或不存在返回 `404 NOT_FOUND`；非法 token 不影响公开读取。
   - 返回 `url` 若为本站相对路径（`/api/files/products/{name}`），Web 后台同源直接使用，小程序按 `BASE_URL` 拼接；若为云存储绝对 URL（`https://...`），两端直接使用。
3. 「主图已上传」校验与失败语义：
   - 商品新增/编辑保存时 `coverUrl` 必填且必须为合法上传结果（本站商品图片路径或合法 `https://` URL；见 F2.2）；详情图可选但每项必须合法。
   - 上传是独立接口，先上传得到 URL，再提交商品保存；上传失败不影响当前商品记录与表单中原有图片。
   - 上传成功但后续商品保存失败时：商品旧数据保持不变（不得先清空旧 `coverUrl` 再保存），不产生半条商品记录；已上传但未被引用的文件允许残留（不做业务脏数据），后续可由清理任务处理（不在 M2 验收范围）。
   - 编辑商品更换主图/详情图时，只有新 URL 通过校验并随商品保存成功后才替换旧引用；任何一步失败必须保留原图片引用不变（页面与数据库均一致）。
   - 保存商品与写 `stock_log`（如涉及）在同一数据库事务内，避免商品已改但日志/关联记录缺失。
4. 管理后台：
   - 主图单张上传、详情图支持逐张或批量上传并支持删除/调整顺序；上传中显示进度/禁用重复提交；上传成功立即显示预览与可复制 URL。
   - 后端返回的 `fieldErrors`/错误码中文提示展示在表单内；网络失败不破坏已有预览。
5. 买家端：列表展示 `coverUrl`（无主图时显示占位），详情页展示主图与 `detailImages`；图片地址非法/加载失败时降级为占位，不阻断页面。

### F2.4 库存管理与预警

**验收原文**

- **WHEN** 运营调整商品可售库存
- **THEN** 系统更新库存并写入 stock_log 记录变更前后值、操作人与原因
- **AND** 库存不得为负；低于预警阈值（默认 5 件）时在后台列表高亮提示

**规格细则**

1. 库存调整接口：`POST /api/admin/products/{id}/stock`（ADMIN；写接口必须携带 `Idempotency-Key`；成功 `200 AdminProductResponse`）。
   - 请求体：`{ "delta": number, "reason": string }`（见 Q4；未知字段拒绝）。
     - `delta`：非 0 整数（可正可负，如 `+10`/`-3`），绝对值与结果库存均受上限约束（库存上限 `1_000_000`）；非整数/0/缺失返回 `400 INVALID_REQUEST`，`fieldErrors.delta`。
     - `reason`：必填字符串，去首尾空白后 1–100 字符，不得为空或纯空白；否则 `fieldErrors.reason`（运营调整必须写明原因）。
   - 校验与并发：
     - 商品不存在返回 `404 NOT_FOUND`。
     - 调整后库存 = 当前库存 + `delta`，若 `< 0` 返回 `400 INVALID_REQUEST`，`fieldErrors.delta`「库存不能为负」；若 `> 1_000_000` 返回 `fieldErrors.delta`「库存过大」；任何失败均不得修改库存、不得写入 `stock_log`。
     - 并发安全：以数据库原子条件更新（如 `UPDATE products SET stock = stock + #{delta}, updated_at = ... WHERE id = #{id} AND stock + #{delta} >= 0 AND stock + #{delta} <= 1000000`）或行锁事务实现，禁止「先查后写」导致的丢失更新与负库存；受影响行数为 0 时重新判定原因并返回对应错误/冲突（冲突重试或 `409 CONFLICT`，不得产生负库存）。
   - 留痕：与库存更新同一事务插入 `stock_log`：`product_id`、`before_stock`、`after_stock`、`delta = after_stock - before_stock`、`operator_id = 当前运营用户 id`、`reason`（去空白后的值）、`created_at` 服务端 UTC+8 时间；`stock_log` 只追加，不提供修改/删除接口；幂等重放不重复写日志。
   - 响应：返回更新后的 `AdminProductResponse`（含最新 `stock`、`lowStock`）；允许 `delta` 为 0？不允许（0 无变更意义）。
2. 与订单流程的关系：
   - 既有下单扣库存、支付累加销量、取消订单回补库存、同意退款回补库存逻辑保持；并发超卖防护沿用 `decreaseStock` 条件更新。
   - 订单流程导致的库存变更是否写入 `stock_log` 见 Q4（推荐写入：`operator_id = NULL`，`reason` 使用 `ORDER_CREATE:{orderNo}`、`ORDER_CANCEL:{orderNo}`、`REFUND_APPROVED:{refundNo}` 等系统原因，保证全链路审计；如不纳入，则 `stock_log` 仅记录运营手工调整）。
3. 库存审计查询：`GET /api/admin/products/{id}/stock-logs`（ADMIN，只读；建议提供，便于后台核对留痕）：按 `created_at DESC, id DESC` 返回该商品库存变更记录 `id`、`productId`、`beforeStock`、`afterStock`、`delta`、`operatorId`、`operatorName`（可空）、`reason`、`createdAt`；商品不存在 `404 NOT_FOUND`。不提供公开访问。
4. 低库存预警：
   - 每个商品有 `stock_alert`（预警阈值，整数 0–999，默认 `5`，新增/编辑可设置）。
   - 判定规则（见 Q8 推荐）：**`lowStock = stock < stockAlert`**（阈值 5 时库存 0–4 预警，0 件同时展示「已售罄」；`stockAlert = 0` 时恒为不预警，用于关闭提醒）；`soldOut = stock === 0`。
   - 后台商品列表接口返回 `lowStock` 字段；Web 后台列表对 `lowStock = true` 的行高亮（如浅橙/浅红背景）并展示标签「库存偏低」；`stock = 0` 额外显示「已售罄」；提示内容包含当前库存与阈值，便于补货。
   - 预警仅作用于后台列表展示，不发送外部通知（短信/邮件/小程序订阅消息不在 M2 范围）；买家端只展示「已售罄」，不展示预警阈值。
   - 库存在调整、下单扣减、取消/退款回补后立即按最新值重新判定，无需定时任务。
5. 数据约束：`products.stock` 与 `stock_log.before_stock/after_stock` 均 `CHECK >= 0`；`stock_log` 满足 `after_stock - before_stock = delta`。

### F2.5 商品快照读取

**验收原文**

- **WHEN** 订单模块请求商品快照
- **THEN** 系统返回商品 id、标题、单价、上架状态与可售库存
- **AND** 快照写入订单明细后，后续商品改价或下架不回溯修改任何历史订单

**规格细则**

1. 快照接口（模块内服务契约，不新增公开 HTTP 接口）：提供只读服务（如 `ProductSnapshotService#getSnapshot(productId)`），返回 `ProductSnapshot`：
   - `id`、`title`、`priceCents`（整数分）、`status`（`draft|on|off`）、`stock`（可售库存）；可附加 `coverUrl` 供订单明细展示快照使用。
   - 每次下单实时读取数据库最新商品行（不使用过期缓存），商品不存在时返回 `null` 由订单模块转换为 `400 INVALID_REQUEST`/`fieldErrors.productId`。
2. 下单校验使用快照：
   - `status` 必须为 `on`，否则拒绝下单（`400 INVALID_REQUEST`，`fieldErrors.productId`「商品不存在或已下架」）；
   - 可售库存须满足 `quantity`（1–99），否则 `400 INVALID_REQUEST`，`fieldErrors.quantity`「库存不足」；实际扣减仍由原子条件更新兜底，防并发超卖。
3. 订单明细快照持久化（下单瞬间写入 `order_items`，不可变）：
   - `order_items` 保存 `product_id`、商品标题快照（`product_name`，取快照 `title`）、图片快照（`image_url`，取快照 `coverUrl`）、`price_cents`（取快照 `priceCents`）、`quantity`；`orders.total_amount_cents = priceCents × quantity`（`Math.multiplyExact`）。
   - 读取订单列表/详情、后台订单列表/发货、退款金额计算均使用 `order_items`/`orders` 已存快照，不联表读取 `products` 当前值。
   - 此后商品改价、改标题、改图、下架、软删除、库存调整，一律不回溯修改任何历史订单/订单明细/退款金额；历史订单展示保持下单时内容。
4. 实现约束：订单模块不得绕过快照服务直接依赖商品表可变字段；`OrderService` 既有下单/取消/退款逻辑与 M1 `contactPhone` 绑定、幂等重放规则保持不变（幂等重放不重复扣库存、不重复写快照）。
5. 回归验证：下单后修改商品价格/标题并下架，断言既有订单详情与后台订单展示不变；新下单使用新价格且下架商品不可下单。

---

## 4. 数据模型变更

### 4.1 目标表结构（与 M2 数据模型概要对齐）

| 表 | 字段 | 类型 / 约束 | 说明 |
|---|---|---|---|
| `products` | `id` | `BIGINT PK AUTO_INCREMENT` | 主键 |
| `products` | `title` | `VARCHAR(128) NOT NULL` | 商品标题（原 `name` 迁移） |
| `products` | `subtitle` | `VARCHAR(255) NOT NULL DEFAULT ''` | 副标题/卖点（新增） |
| `products` | `description` | `VARCHAR(1000) NOT NULL DEFAULT ''` | 文字详情（保留既有字段，可选） |
| `products` | `cover_url` | `VARCHAR(512) NOT NULL` | 主图 URL（原 `image_url` 迁移，保存时必填） |
| `products` | `detail_images` | `JSON NULL` | 详情图 URL 数组（字符串数组，最多 9 项） |
| `products` | `category_id` | `BIGINT NULL` | 单级分类（保留既有外键 `ON DELETE SET NULL`） |
| `products` | `price_cents` | `BIGINT NOT NULL CHECK (price_cents > 0)` | 单价（分，整数；对应 M2 数据模型 `price`） |
| `products` | `stock` | `INT NOT NULL DEFAULT 0 CHECK (stock >= 0)` | 可售库存（单规格、无 SKU） |
| `products` | `stock_alert` | `INT NOT NULL DEFAULT 5 CHECK (stock_alert >= 0)` | 低库存预警阈值，默认 5 件；0 表示不预警 |
| `products` | `status` | `VARCHAR(16) NOT NULL DEFAULT 'on'`，枚举 `draft`/`on`/`off` | 草稿 / 在售 / 下架（软删除）；原 `1/0` 迁移为 `on/off` |
| `products` | `sort_weight` | `INT NOT NULL DEFAULT 0` | 排序权重（预留，不改变 F2.1 默认按创建时间倒序） |
| `products` | `sales` | `INT NOT NULL DEFAULT 0` | 销量（既有字段保留，支付成功后累加） |
| `products` | `created_by` | `BIGINT NULL` | 创建运营用户 id（FK `users(id)`，`ON DELETE SET NULL`） |
| `products` | `created_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)` | 创建时间（UTC+8） |
| `products` | `updated_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)` | 更新时间（UTC+8，服务端维护） |
| `stock_log` | `id` | `BIGINT PK AUTO_INCREMENT` | 主键 |
| `stock_log` | `product_id` | `BIGINT NOT NULL` | 商品 id（FK `products(id)`，不级联删除） |
| `stock_log` | `before_stock` | `INT NOT NULL CHECK (before_stock >= 0)` | 变更前可售库存 |
| `stock_log` | `after_stock` | `INT NOT NULL CHECK (after_stock >= 0)` | 变更后可售库存 |
| `stock_log` | `delta` | `INT NOT NULL`，约束 `after_stock - before_stock = delta` | 变更差值（正为加、负为减） |
| `stock_log` | `operator_id` | `BIGINT NULL` | 操作运营 id（FK `users(id)`，`ON DELETE SET NULL`）；系统动作（如下单扣减）为 `NULL`（见 Q4） |
| `stock_log` | `reason` | `VARCHAR(255) NOT NULL` | 变更原因 |
| `stock_log` | `created_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)` | 记录时间（UTC+8），只追加 |

实体关系：`product 1 : N order_item`（`order_items.product_id` 保留快照字段，不设级联删除）；`product 1 : N stock_log`；`product 1 : N funnel_event`（弱关联，M2 不建表）。

### 4.2 现有字段迁移映射（见 Q2）

| 现状（`schema.sql`） | M2 目标 | 迁移说明 |
|---|---|---|
| `products.name VARCHAR(128)` | `title VARCHAR(128)` | 重命名/映射，种子数据同步 |
| `products.price_cents BIGINT`（允许 0） | `price_cents BIGINT CHECK (price_cents > 0)` | 约束收紧；存量 0 元商品需在迁移前清理或调整（种子均为 > 0） |
| `products.image_url VARCHAR(512) NULL` | `cover_url VARCHAR(512) NOT NULL` | 重命名；存量空值需补默认占位图/种子图后加非空约束 |
| `products.description` | `description`（保留） | 新增 `detail_images JSON` 承载图文详情图 |
| `products.status TINYINT`（1 上架/0 下架） | `status VARCHAR(16)`（`draft/on/off`） | 数据迁移 `1 → on`、`0 → off`；代码/JSON 同步切换，见 Q2 |
| `products.sales`、`category_id` | 保留 | 不变 |
| — | `subtitle`、`stock_alert`、`sort_weight`、`created_by`、`updated_at` | 新增列，默认值见 4.1 |
| — | `stock_log` 新表 | 新建表及索引 `idx_stock_log_product_created (product_id, created_at)` |

- 建表脚本：更新 `backend/src/main/resources/schema.sql`（dev 通过重置库重建并写入新种子：8 分类、20 个单规格在售商品，均含合法 `cover_url`/`price_cents > 0`/`status = on` 等）。
- 生产 DDL（`spring.sql.init.mode: never`）需手工执行并在发布说明记录：重命名列、回填非空、收紧约束、新增列与新表（具体 SQL 在实施 change 的 design/README 中给出）。
- API 字段变更（见 Q2）：`Product`/`AdminProductResponse` 使用目标字段名（`title`、`subtitle`、`description`、`coverUrl`、`detailImages`、`priceCents`、`stock`、`stockAlert`、`lowStock`、`status`、`sortWeight`、`categoryId`、`categoryName`、`sales`、`createdBy`、`createdAt`、`updatedAt`）；`image_url` 快照字段在 `order_items` 中保留（对应 `coverUrl` 快照，不改历史订单表结构）。

---

## 5. API 摘要（M2 新增与变更）

| 方法 | 路径 | 认证 | 幂等键 | 说明 |
|---|---|---|---|---|
| `GET` | `/api/products?keyword=&categoryId=&minPriceCents=&maxPriceCents=&sort=&page=&size=` | 公开 | — | 在售商品列表；仅 `status = on`；默认按创建时间倒序；含 `soldOut` |
| `GET` | `/api/products/{id}` | 公开 | — | 在售商品详情 `{ product, ratingAvg, reviewCount }`；含 `detailImages`；非 `on` 返回 404 `NOT_FOUND` |
| `GET` | `/api/admin/products?keyword=&status=` | ADMIN | — | 后台商品列表（含全部状态与 `lowStock`） |
| `POST` | `/api/admin/products` | ADMIN | 必填 | 新增商品，`201 AdminProductResponse`；校验标题/价格 > 0/库存 ≥ 0/主图已上传等 |
| `PUT` | `/api/admin/products/{id}` | ADMIN | 必填 | 编辑商品（不含库存修改），`200 AdminProductResponse` |
| `POST` | `/api/admin/products/{id}/status` | ADMIN | 必填 | 上下架/草稿状态变更 `{ status: "on"\|"off"\|"draft" }` |
| `DELETE` | `/api/admin/products/{id}` | ADMIN | 必填 | 软删除（`status = off`），`204` |
| `POST` | `/api/admin/products/images` | ADMIN | 必填 | 上传主图/详情图（`multipart/form-data`，字段 `file`，≤5MB，jpg/png/webp），`201 { url }` |
| `GET` | `/api/files/products/{name}` | 公开 | — | 读取商品图片；`Cache-Control: public, max-age=86400` |
| `POST` | `/api/admin/products/{id}/stock` | ADMIN | 必填 | 调整库存 `{ delta, reason }`，写 `stock_log`，返回 `AdminProductResponse` |
| `GET` | `/api/admin/products/{id}/stock-logs` | ADMIN | — | 查询商品库存变更留痕（只读） |

其他既有接口（分类、商品评价、订单、退款、用户）契约不变；`GET /api/products`、`GET /api/products/{id}`、`GET /api/admin/products` 的字段命名变更见 4.2/Q2；错误响应统一为 `{ "error": { "code", "message", "fieldErrors"? } }`，响应头 `Cache-Control: no-store`。

---

## 6. 错误码与错误契约（M2 涉及）

| HTTP | `error.code` | 触发条件 | `fieldErrors` |
|---|---|---|---|
| `400` | `INVALID_REQUEST` | 请求体非法、字段校验失败、未知字段、重复键、类型不符、非法分页/筛选参数 | `title`、`subtitle`、`description`、`priceCents`、`stock`、`stockAlert`、`coverUrl`、`detailImages`、`categoryId`、`status`、`sortWeight`、`delta`、`reason`、`file`、`productId`、`quantity`、`page`、`size` 等 |
| `400` | `IDEMPOTENCY_KEY_REQUIRED` | 写接口缺少 `Idempotency-Key` | — |
| `400` | `INVALID_IDEMPOTENCY_KEY` | 幂等键格式非法（`^[A-Za-z0-9._:-]{8,128}$`） | — |
| `401` | `UNAUTHENTICATED` | 令牌缺失、格式错误、签名无效、过期或用户不存在 | — |
| `401` | `ACCOUNT_DELETED` | 账号状态为 `deleted` | — |
| `403` | `FORBIDDEN` | 买家/非管理员访问 `/api/admin/**` | — |
| `404` | `NOT_FOUND` | 商品不存在或非 `on`（买家详情/下单）；后台商品不存在；图片文件不存在 | — |
| `409` | `INVALID_STATE_TRANSITION` | 非法状态迁移（如 `on → draft`） | — |
| `409` | `IDEMPOTENCY_KEY_REUSED` / `IDEMPOTENCY_IN_PROGRESS` | 幂等键冲突 / 首次请求处理中 | — |
| `409` | `CONFLICT` | 并发库存调整冲突重试仍失败（如需要） | — |
| `413` | `PAYLOAD_TOO_LARGE` | 商品图片超过 5MB（或请求体超过全局限制） | — |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | `Content-Type` 不支持或图片声明类型不是 jpg/png/webp | — |
| `423` | `ACCOUNT_LOCKED` | 账号状态为 `locked` | — |
| `500` | `INTERNAL_ERROR` | 未预期异常（通用消息，不含堆栈、SQL、服务器路径、敏感信息） | — |

`fieldErrors` 仅回显字段名与原因文本，不回显字段值；错误响应不得包含服务器磁盘路径、堆栈、客户端上传文件名。

---

## 7. 现状差距（基于当前仓库实现）

| 验收 | 现状 | 结论 / M2 需完成 |
|---|---|---|
| F2.1 商品列表与详情 | `GET /api/products` 仅返回 `status=1`，默认按 `sales DESC` 排序；返回 `Product` 实体字段 `name/description/priceCents/stock/sales/imageUrl/status(0/1)/createdAt/categoryName`，无 `subtitle`/`coverUrl`/`detailImages`/`soldOut`；`GET /api/products/{id}` 非上架返回 404，结构与评分/评价保留；小程序列表显示「库存 N」但无「已售罄」标识，详情 `buyNow` 仅依赖 `status===1 && stock>0`，按钮未禁用/无「已售罄」文案 | 字段迁移与新增 `subtitle`/`coverUrl`/`detailImages`/`soldOut`；默认排序改为 `created_at DESC, id DESC`；列表/详情/确认订单页增加「已售罄」展示与按钮禁用；`status` 改为 `on/draft/off` 后同步更新 `ProductService`、`ProductController` 返回 DTO 与小程序判断逻辑 |
| F2.2 后台商品管理 | 已有 `GET/POST/PUT /api/admin/products`、`POST /api/admin/products/{id}/status`（`status` 整数 0/1）；校验标题长度但不要求 `priceCents > 0`（允许 0）、不要求 `imageUrl` 非空；编辑接口直接覆盖 `stock` 且无审计；无软删除 `DELETE`；无 `created_by`/`updated_at`/`subtitle`/`detailImages`/`stock_alert`/`sort_weight`；`AdminView.vue` 以文本输入 `imageUrl`、库存直接编辑、无低库存高亮、无状态 `draft` | 迁移/新增字段与校验（标题非空、价格 > 0、库存 ≥ 0、主图必填且为上传结果、详情图数组）；状态机与软删除接口；编辑接口禁止直接改库存；`AdminView.vue` 增加图片上传控件、预警阈值、库存调整入口与低库存高亮、状态调整；同步更新 E2E/种子中对旧字段与 `status: 1/0` 的使用 |
| F2.3 图片上传 | 仅实现头像上传 `POST /api/users/me/avatar` 与 `GET /api/files/avatars/{name}`（2MB、jpeg/png/webp、魔数校验、UUID 命名、本地 `uploads/avatars/`）；`application.yml` multipart 限制为 2MB/3MB；无商品图片上传/读取接口与云存储 | 新增商品图片上传 `POST /api/admin/products/images` 与公开读取 `GET /api/files/products/{name}`（≤5MB、jpg/png/webp、魔数、UUID、独立目录/抽象存储）；提升 multipart 全局限制并保留头像 2MB 业务校验；后台表单改为上传并保留失败时原有图片与半条记录防护 |
| F2.4 库存管理与预警 | `products.stock` 仅由商品编辑、下单扣减、取消/退款回补直接更新；无 `stock_log` 表与留痕；无预警阈值与低库存标识；库存非负仅靠 `CHECK (stock >= 0)` 与原子扣减；无库存调整接口与日志查询 | 新增 `stock_log` 表（只追加）与 `stock_alert` 字段；新增 `POST /api/admin/products/{id}/stock`（`{ delta, reason }` 原子调整并写日志）与 `GET /api/admin/products/{id}/stock-logs`；计算 `lowStock` 并在后台列表高亮；下单/取消/退款回补按 Q4 决定是否同步写系统留痕 |
| F2.5 商品快照读取 | `OrderService` 直接调用 `productMapper.findById` 读取商品，校验 `status == 1` 与库存后写入 `order_items`（`product_name`、`image_url`、`price_cents`、`quantity`）；订单读取基于 `order_items` 快照，未联表商品（基本符合）；无显式快照服务接口与快照字段文档，`status` 改为 `on/draft/off` 需同步 | 抽象 `ProductSnapshotService` 返回 `{ id, title, priceCents, status, stock, coverUrl? }`；`OrderService` 改为经快照校验与取数，`order_items` 继续保存标题/图片/单价快照；补充「改价/下架不回溯历史订单」自动化测试；快照字段命名与 `status` 枚举同步 |

---

## 8. 验收映射与测试计划

> 全局约定 G-H：每条验收标准映射至少一条测试用例；下表随实施落为 OpenSpec change 的任务与测试。

| 验收 | 测试用例编号 | 层级 | 覆盖点 |
|---|---|---|---|
| F2.1 | TC-M2-01 | 后端单元 `ProductServiceTest` + API/Playwright | 仅返回 `status=on`；`draft`/`off` 不出现在列表且详情 404 `NOT_FOUND`；默认按 `created_at DESC, id DESC` 分页；响应含 `title`/`subtitle`/`coverUrl`/`priceCents`/`stock`/`soldOut`/`detailImages`，不含 `stockAlert`/`createdBy` 等运营字段 |
| F2.1 | TC-M2-02 | API/Playwright + 小程序静态/人工验收清单 | `stock = 0` 在售商品出现在列表与详情且 `soldOut = true`；列表/详情显示「已售罄」且按钮禁用；直接 `POST /api/orders` 购买售罄商品返回 `400 INVALID_REQUEST` 且无订单/无库存变更（覆盖客户端与浏览器 API 校验） |
| F2.2 | TC-M2-03 | 后端单元 `AdminServiceTest` / `ProductServiceTest` + API | 新增/编辑校验：标题空/超长、价格 0/负数/小数/字符串/溢出、库存负数/非整数、缺少或非法 `coverUrl`、`detailImages` 非数组/超 9 张/非法 URL、未知字段、客户端传时间/`createdBy` → `400 INVALID_REQUEST` 且有 `fieldErrors`，数据库不产生/不修改记录 |
| F2.2 | TC-M2-04 | API/Playwright | ADMIN 新增（`201`，含初始库存留痕如启用）、编辑、上下架（`on↔off`、`draft→on/off`、`on→draft` 409）、软删除 `DELETE`（`204`，`status=off`）；买家端 `GET /api/products`/详情/下单即时反映（上架可见、下架 404 且不可下单、重新上架恢复）；幂等重放不重复写 |
| F2.2 | TC-M2-05 | API/Playwright | 权限：未登录写/读 `/api/admin/products/**` 401，买家 403，运营 200；写接口缺 `Idempotency-Key` 400 `IDEMPOTENCY_KEY_REQUIRED` |
| F2.2 | TC-M2-06 | Web 后台人工验收清单 + 构建检查 | 商品管理页新增/编辑/上下架/软删除/库存调整/图片上传可用；`fieldErrors` 中文回显；主图/详情图上传失败保留原预览；金额输入元转整数分无浮点误差 |
| F2.3 | TC-M2-07 | 后端单元 `ProductImageStorageServiceTest` + API | 上传合法 jpg/png/webp（含 ≤5MB 边界）→ `201 { url }` 且 `GET /api/files/products/{name}` 公开返回正确 `Content-Type`/内容；>5MB → `413 PAYLOAD_TOO_LARGE`；声明类型非图片 → `415 UNSUPPORTED_MEDIA_TYPE`；魔数不符/空文件 → `400 INVALID_REQUEST`；非法文件名/路径穿越 → `404 NOT_FOUND`；同一幂等键重放返回同一 URL 不重复落盘；头像仍限制 2MB |
| F2.3 | TC-M2-08 | API/Playwright + 后台验收 | 未上传主图保存商品失败并保留旧记录；编辑换图上传失败后商品原 `coverUrl`/`detailImages` 不变；上传成功但保存商品校验失败不产生半条记录（字段全部不变）；上传接口响应不含服务器路径 |
| F2.4 | TC-M2-09 | 后端单元 `StockServiceTest` + API | `POST /api/admin/products/{id}/stock` 正常加减（`+10`/`-3`）更新库存并追加 `stock_log`（前后值、`delta`、操作人=当前运营、原因）；`delta=0`/非整数、原因为空/超长、扣减后为负、超过库存上限 → `400 INVALID_REQUEST` 且有 `fieldErrors`，库存与 `stock_log` 不变；不存在商品 404；幂等重放不重复扣减/不重复写日志 |
| F2.4 | TC-M2-10 | 并发/回归测试 + API | 并发两个 `-1` 调整仅一个成功或按行锁串行，库存不为负且 `stock_log` 前后值连续可核对；并发下单不超卖（沿用原子扣减）；`GET /api/admin/products/{id}/stock-logs` 只读返回留痕、买家/未登录不可访问；订单扣减/取消/退款回补按 Q4 结论断言是否写系统日志 |
| F2.4 | TC-M2-11 | 后端单元 + API + 后台验收 | `lowStock` 判定：默认阈值 5 时库存 0–4 为 true、5 为 false；`stockAlert=0` 恒不预警；可设置阈值后重新判定；`GET /api/admin/products` 返回 `lowStock`；后台列表低库存行高亮与「已售罄」标识；买家端不暴露阈值 |
| F2.5 | TC-M2-12 | 后端单元 `OrderServiceTest` + API/Playwright | 下单经快照服务校验 `status=on` 与库存并写入 `order_items` 标题/图片/单价快照；下单后改价、改标题、下架/软删除，历史订单详情与后台订单明细数值/文案不变；新订单使用新价格；售罄/下架/草稿商品不可下单且无库存/订单副作用 |
| 全量 | TC-M2-13 | 回归门禁 | `mvn test`、`frontend npm run build`、`npm run check`、`npm run test:e2e`（按验证纪律不自动跑浏览器 E2E，人工/授权后执行）全绿；`mall_dev` 重置为干净种子（1 管理员、8 分类、20 个在售商品、0 订单）；上传目录清理测试文件；文档与 E2E 选择器同步 |

测试数据隔离：自动化用例通过独立运营账号会话（`admin/admin123`）创建临时商品并使用独立随机标题/图片，测试结束将商品软删除为 `off` 或重置库清理；不修改种子 20 个商品的价格/库存（如需可用新建临时商品）；上传测试文件写入随机 UUID 并在测试后清理；不依赖历史订单数据。

---

## 9. 未决问题（含推荐默认方案，批准时确认）

| 编号 | 问题 | 推荐方案 | 备选 / 影响 |
|---|---|---|---|
| Q1 | 图片「云存储」如何落地？ | 沿用 M1 存储抽象：定义 `FileStorage` 接口，dev 落盘 `uploads/products/` + `GET /api/files/products/{name}` 公开读取，生产可通过 `APP_UPLOAD_DIR`/云存储适配器切换；接口只返回公开 URL，契约与验收不受实现影响 | 若必须接入云存储（阿里 OSS/腾讯 COS/AWS S3 等）：需在批准时提供厂商、Bucket/域名与凭证管理方案，增加外部依赖与部署配置；本地预签名/公网访问调试成本更高 |
| Q2 | 数据模型与 API 字段命名：M2 概要使用 `title`/`subtitle`/`cover_url`/`detail_images`/`price(分)`/`status(draft/on/off)`，现仓库为 `name`/`description`/`image_url`/`price_cents`/`status(1/0)`，如何兼容？ | **按 M2 目标命名迁移并同步更新所有端与测试**：DB/API 使用 `title`、`subtitle`、`description`（保留）、`coverUrl`、`detailImages`、`priceCents`（即 `price` 分，遵循平台 `Cents` 后缀与 GC-01）、`stockAlert`、`sortWeight`、`createdBy`、`updatedAt`、`status` 字符串枚举 `draft/on/off`；`schema.sql`、种子、Web 后台、小程序、既有后端单测与 E2E 全部同步；生产迁移脚本在实施 change 文档给出 | 兼容优先方案：保留旧字段名 `name`/`priceCents`/`imageUrl` 与 `status` 0/1，仅新增 `subtitle`/`detailImages`/`stockAlert`/`sortWeight`/`createdBy`/`updatedAt`，`draft` 用数值扩展或另行约定。改动面更小但长期与 M2 术语不一致；需在批准时二选一 |
| Q3 | 新增商品缺省状态是 `on` 还是 `draft`？ | 缺省 `on`（保存后买家端即时生效，兼容现有默认上架行为并满足 F2.2「保存后即时生效」）；允许显式传 `draft` 保存草稿（仅在后台可见，不进入买家列表/详情/下单） | 缺省 `draft` 更符合「先草稿再上架」审慎流程，但会让现有「新增即可见」的 E2E 与预期改变，运营需多点一次上架 |
| Q4 | 库存修改入口与 `stock_log` 覆盖范围 | ① `PUT /api/admin/products/{id}` 不允许修改 `stock`（显式传入即 `400` 并提示使用库存接口）；库存统一走 `POST /api/admin/products/{id}/stock`（`{ delta, reason }`）。② 订单流程导致的库存变化（下单扣减、取消/退款回补）也写 `stock_log`，`operator_id = NULL`，`reason` 为 `ORDER_CREATE:{orderNo}` 等系统原因；新建商品初始库存 > 0 也写初始日志 | ① 也可允许编辑接口携带 `stock` 并自动写日志（原因默认「商品编辑」），但审计原因不明确；② 仅记录运营手工调整（`stock_log` 更窄，订单变更仅能由订单表间接还原），需明确选择 |
| Q5 | 软删除与下架是否区分？删除后能否重新上架？ | 不区分：`DELETE` 等价于 `status = off`（数据模型「删除采用 status = off 软删除」），记录保留且允许后续 `off → on` 重新上架；若业务需禁止复活，需另加 `deleted_at` 或 `archived` 状态 | 若要求删除不可恢复：新增 `deleted` 状态（超出给定三态模型）或 `deleted_at` 字段，并增加 `off → deleted` 迁移与前端确认；需批准时确认 |
| Q6 | 买家列表默认排序与 `sort_weight` | 默认严格按 F2.1 `created_at DESC, id DESC`；保留既有 `sort=sales|price_asc|price_desc` 兼容；`sort_weight` 仅后台展示/预留，不参与买家默认排序 | 若希望 `sort_weight` 参与排序：默认改为 `sort_weight DESC, created_at DESC, id DESC`，与 F2.1 字面「按创建时间倒序」不完全一致，需确认 |
| Q7 | 价格是否严格 `> 0`？ | 按 F2.2 严格 `price_cents > 0`（`0` 元商品拒绝，`fieldErrors.priceCents`）；同步检查种子与既有测试中的 0 元用例 | 若需支持 0 元商品：校验改为 `>= 0`，但不符合 F2.2 原文；需确认 |
| Q8 | 低库存判定临界值与阈值 0 语义 | `lowStock = stock < stockAlert`（默认 5：0–4 为低库存，5 不预警）；`stockAlert = 0` 表示关闭该商品预警；`stock = 0` 同时展示「已售罄」并视为低库存 | 若采用 `stock <= stockAlert`：阈值 5 时库存 5 也预警，更保守；需在批准时确认 |
| Q9 | 详情图数量与既有文字详情 `description` 是否保留？ | `detailImages` 0–9 张（每张合法图片 URL）；保留 `description` 作为可选文字详情（与图文详情图共同展示，避免破坏既有数据与描述文案） | 若完全以图片替代文字：`description` 废弃并迁移清理；影响既有种子文案与 E2E |
| Q10 | 商品图片是否需要删除/引用计数与孤儿文件清理？ | M2 不做引用计数与自动清理；上传失败不落库/不改商品，保存失败保留旧图，孤儿文件允许存在并记录；预留清理任务后续迭代 | 若要求实时清理：需在上传事务外做引用计数与失败补偿，复杂度与误删风险上升 |

---

## 10. 非功能与安全要求

- **最小暴露与权限**：`/api/admin/products/**`、`/api/files/products/**` 外的商品写接口均需 `ADMIN`；买家/匿名仅可读取 `on` 商品与公开图片；错误响应不泄露服务器路径、堆栈、客户端文件名；日志不打印完整敏感信息（沿用平台日志规范）。
- **上传安全**：校验扩展名/声明 `Content-Type`/文件头魔数/大小；UUID 随机命名；读取文件名白名单正则并防路径穿越；不提供目录枚举；拒绝 SVG 等可执行脚本格式。
- **校验与原子性**：严格拒绝未知字段与重复键；客户端不得传入 `id`/`createdAt`/`updatedAt`/`createdBy`；价格整数分严格数值校验（拒绝小数/字符串/溢出，GC-01/02）；商品保存、库存调整与 `stock_log` 写入在事务内完成；失败不产生半条记录。
- **并发一致性**：库存调整与下单扣减均使用条件更新/行锁，保证库存不为负、不超卖、不丢失更新；`stock_log` 前后值连续可核对；幂等重放不重复写日志/不重复扣减。
- **快照不可变**：订单明细/金额/退款金额只读取下单快照，不因商品后续变更回溯；`order_items` 不设外键级联删除，软删除保留历史可见。
- **时间与金额**：服务端 `Clock(Asia/Shanghai)` 记录 UTC+8 ISO 8601（`+08:00`）；金额存储/传输整数分，展示格式化为元；不得在金额/库存计算中使用浮点。
- **可观测性与兼容性**：商品保存、图片上传、库存调整失败记录含错误码与业务 id 的结构化日志（不含敏感路径/凭证）；接口字段变更（Q2）为破坏性契约调整，须在一次实施 change 中同步 Web 后台、小程序、后端单测、E2E、种子与文档，并更新 `README.md` 与相关规格。

---

## 11. 实施阶段（批准后落为 OpenSpec change）

1. **数据层与配置**：`products` 字段迁移/扩展（`title`、`subtitle`、`detail_images`、`cover_url`、`price_cents > 0`、`stock_alert`、`status` 枚举、`sort_weight`、`created_by`、`updated_at`）；新建 `stock_log`；`FileStorage` 抽象与 `uploads/products/` 忽略规则；multipart 限制调整（5MB/6MB）；`schema.sql`、种子数据与生产 DDL 说明。
2. **后端商品与图片**：商品读写 DTO 与校验（标题、副标题、详情图、价格 > 0、主图必填、未知字段拒绝）；买家列表默认排序/售罄/详情过滤；后台列表/新增/编辑/状态机/软删除；`POST /api/admin/products/images` 与 `GET /api/files/products/{name}`（5MB、格式/魔数校验、公开读取）。
3. **后端库存与快照**：`POST /api/admin/products/{id}/stock`（原子调整 + `stock_log`）、`GET /api/admin/products/{id}/stock-logs`、`lowStock` 计算；`ProductSnapshotService` 与 `OrderService` 接入快照（`on` 校验、快照写入订单明细）；按 Q4 决定订单流程留痕；补充后端单元/契约测试。
4. **Web 管理后台**：商品管理页展示与表单（标题/副标题/文字详情、价格元↔分、主图/详情图上传与失败保留、预警阈值、状态、排序权重）；上下架、软删除、库存调整弹窗（`delta`/原因）与留痕查看；低库存/售罄高亮；`fieldErrors` 回显。
5. **小程序买家端**：首页列表与商品详情改用新字段（`title`/`subtitle`/`coverUrl`/`detailImages`/`priceCents`/`soldOut`），展示「已售罄」并禁用购买按钮；详情图文渲染；确认订单页售罄兜底提示；`request.js`/订单接口兼容新字段。
6. **测试与文档**：新增/更新后端单测（`ProductServiceTest`、`AdminServiceTest`、`StockServiceTest`、`ProductImageStorageServiceTest`、`OrderServiceTest`）与 E2E（GC-01/02/03/09/17 等商品字段与状态迁移、TC-M2-01～TC-M2-13）；更新 `README.md`、`docs/specs/platform-conventions-migration.md`（如需）与本规格变更记录；重置 `mall_dev` 干净种子。

---

## 12. 参考文档

- `docs/specs/platform-conventions-migration.md`：平台全局约定与目标形态
- `openspec/changes/refactor-platform-conventions/specs/platform/spec.md`：GC-01～GC-18 平台规格（金额、时间、幂等、订单、角色、管理后台）
- `docs/specs/m1-identity-user.md`：M1 身份与用户模块（上传目录/公开文件路径/手机号与错误契约基线）
- `docs/specs/auth-module.md`：认证、角色权限、幂等与安全边界
- `README.md`：现有接口清单、启动方式与运行约定

---

## 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v0.1 | 2026-12-31 | 首版草案：定义 M2 商品与库存边界、US-1～US-3、F2.1～F2.5 验收与规格细则、数据模型与迁移映射、API 摘要、错误码、现状差距、测试计划、未决问题 Q1～Q10、非功能安全要求与实施阶段 |
| v0.2 | 2026-12-31 | 评审通过并批准实施：确认采用第 9 节 Q1～Q10 全部推荐默认方案（`FileStorage` 抽象 + 本地 `uploads/products/` 公开读取；按 M2 字段迁移并同步全端与测试；新增默认 `on`；`PUT` 禁改 `stock`、库存统一 `POST /stock` 并全链路写 `stock_log`；软删除等价 `off` 可重新上架；默认 `created_at DESC, id DESC` 且 `sort_weight` 预留；`price_cents > 0`；`lowStock = stock < stockAlert` 且 `stockAlert = 0` 关闭预警；`detailImages` 0–9 张并保留 `description`；不做孤儿文件清理）；落地为 OpenSpec change `add-m2-product-inventory`，实现后端、Web 管理后台、小程序、E2E 与文档 |
