# M4 履约与售后 + M5 数据观测与资金对账模块 Spec

| 项目 | 内容 |
|---|---|
| 模块 | M4 履约与售后模块（后台订单看板、发货、买家订单查询、退款申请与人工审核、微信退款执行） + M5 数据观测与资金对账模块（漏斗埋点、经营概览、每日支付对账、异常告警、审计日志） |
| 文档版本 | v0.2（已批准实施，事实源） |
| 日期 | 2026-12-31 |
| 所属平台 | XiaoFanDianShang 双端电商平台（微信小程序买家 + Web 管理后台运营） |
| 上游约束 | `docs/specs/platform-conventions-migration.md`（全局约定 G-A～G-H）、`openspec/changes/refactor-platform-conventions/specs/platform/spec.md`（GC-01～GC-18） |
| 关联规格 | `docs/specs/m3-order-payment.md`（v0.2，已实施）、`docs/specs/m2-product-inventory.md`（v0.2，已实施）、`docs/specs/m1-identity-user.md`（v0.1，已实施）、`docs/specs/auth-module.md`（v2.1，已实施）、`docs/specs/posts-module.md` |
| 实施方式 | 已批准 Q1～Q15 推荐方案（2026-12-31），按 Q15 拆为两个 OpenSpec change 依次实施：`add-m4-fulfillment-aftersales`（F4.1～F4.5）→ `add-m5-observability-recon`（F5.1～F5.4 + F5.A）；本文档 v0.2 为事实源 |

> 说明：本规格在既有平台约定、M1 身份/手机号、M2 商品/库存/留痕、M3 订单/支付/回调之上定义 M4 与 M5 增量。未在本文件重述的通用规则（金额整数分、UTC+8 时间、写接口幂等键、错误响应契约 `{"error":{"code","message","fieldErrors"?}}`、双端角色、公开/鉴权路径、OpenAPI 标注）一律沿用平台规格与既有模块。
>
> **对既有规格的覆盖声明（需评审确认后同步修订）**：
> 1. M4 要求退款支持「驳回」（填写驳回理由、驳回后买家可重新申请）与「一单多申请历史保留」，**废止** `docs/specs/platform-conventions-migration.md` D8 中「MVP 不提供驳回接口、每单仅一次退款（`uk_refunds_order`）」的规则，并扩展订单状态机新增 `REFUNDING → PAID | SHIPPED`（仅驳回回滚触发）。
> 2. M4 要求接入微信退款并规定「仅申请前为 `PAID`（未发货）的订单在退款成功时回补库存」，**取代**既有 GC-13「同意退款即 `APPROVED` 并一律回补库存」及 M3 Q7「不接入微信支付退款 API」的规则；GC-12/GC-13/GC-17/GC-18、`README.md`、E2E 与后端单测需在实施 change 内同步更新。
> 3. 微信支付退款、退款查询/回调、交易账单申请与解析等第三方接口细节，以实施时官方最新 APIv3 文档为准核对字段与状态枚举；本规格定义本地契约、一致性红线与验收口径。

---

## 1. 模块边界定义

### 1.1 M4 In Scope（核心功能）

- 后台订单看板：按状态筛选、分页查询、订单详情查看（默认 `PAID` 待发货）。
- 发货操作：填写物流公司与运单号，将订单推进至「已发货」（`SHIPPED`），记录物流字段与发货时间；重复提交同一物流信息幂等成功、不覆盖已有运单号。
- 买家端订单查询：订单列表、订单详情与发货信息展示；越权查询他人订单返回 `403` 且不泄露收货信息。
- 退款申请与人工审核：买家在 `PAID`/`SHIPPED` 订单提交申请，运营审核通过或驳回（填写驳回理由）；一单多申请历史保留，同时仅一条处理中；驳回后买家可重新申请。
- 微信退款执行：审核通过后调用微信支付 APIv3 退款接口，按微信结果回写退款/订单/支付流水状态；退款成功且申请前未发货（`PAID`）时回补库存；调用失败保持 `REFUNDING` 并记录失败原因，支持人工重试，禁止出现「本地已退款而微信未退款」。

### 1.2 M4 Out of Scope

- 自动发货、物流实时轨迹查询、多包裹拆单发货、修改已发货物流信息。
- 退款自动同意、部分退款/多次部分退款、退货地址管理与逆向物流、纠纷仲裁、平台介入、退款线下打款登记。
- 评价与晒单（保留 M1/M3 既有评价接口，不改造）、售后工单系统、换货/补发。
- 退款对账（微信退款账单与本地退款逐笔比对，列入后续迭代）、退款回调丢失时的强制人工对账工具（仅提供人工重试与按需查询）。

### 1.3 M5 In Scope（核心功能）

- 核心漏斗埋点：商品曝光（`PRODUCT_EXPOSURE`）、详情浏览（`PRODUCT_VIEW`）、下单（`ORDER_CREATED`）、支付成功（`PAY_SUCCESS`）、发货（`ORDER_SHIPPED`）、复购（`REPURCHASE`）六类事件；按 `user_id` / `order_no` 可串联，重复上报同一 `event_id` 不产生重复统计。
- 后台经营概览：当日及近 7 日订单数、支付 GMV、支付转化率（支付单数 / 下单数）、退款率；数据延迟不超过 5 分钟。
- 每日支付对账：定时拉取前一日微信支付账单，按 `transaction_id` 与本地 `payment` 表逐笔比对金额与状态/存在性；出现「本地有单微信无单」「金额不符」「微信有单本地无单」时生成 `recon_diff` 并告警，禁止自动修改资金数据。
- 异常告警：支付回调异常、对账差异、退款失败、库存归零四类异常告警（结构化日志 + 后台可见），不接入外部告警平台。
- 关键操作审计日志：改价、上下架、库存调整、发货、退款审核；记录操作人、操作对象、变更前后值与服务端时间；只追加，不提供修改与删除入口。

### 1.4 M5 Out of Scope

- 用户行为路径分析、A/B 实验、智能推荐、BI 自助分析、自定义报表。
- 实时数据大屏、财务凭证与自动结算、自动调账/自动补单/自动改资金数据。
- 独立告警平台/短信/邮件/IM 机器人接入、消息队列与流计算基础设施、预聚合数据仓库。
- 退款账单对账、通用配置审计、登录日志、日志长期归档与冷存储策略。

### 1.5 角色与终端

| 角色 | 终端 | M4 涉及动作 | M5 涉及动作 |
|---|---|---|---|
| 买家（`BUYER`） | 微信小程序 | 查看本人订单列表/详情与物流信息；对 `PAID`/`SHIPPED` 订单申请退款；查看退款记录与驳回理由 | 产生曝光/浏览事件（客户端上报）；下单/支付成功/复购/发货事件由服务端记录 |
| 运营（`ADMIN`） | Web 管理后台 | 订单看板（默认 `PAID`、筛选、分页、详情）、发货（物流公司 + 运单号）、退款单审核（通过/驳回/重试） | 查看经营概览（当日/近 7 日指标）、对账差异列表/手动触发对账/标记核对、查看审计日志、查看异常告警摘要 |
| 微信支付平台 | 服务端回调/API | 退款申请/查询/退款结果通知 | 支付账单文件下载（每日定时任务拉取） |
| 系统定时任务 | 后端进程 | —（退款无定时任务，按 F4.5 主流程；可选查询策略见 Q8） | 每日支付对账任务（默认 05:00 拉取前一日账单） |

### 1.6 与既有模块的边界

- **M3 订单与支付**：沿用订单状态机、`payment` 1:1 入账流水、`PayGateway`/`WechatPayGateway`/`MockPayGateway` 与 `WxPayProperties` 凭证体系、支付回调 `/api/payments/wechat/notify`、`PaymentConfirmationService` 异常标记（`abnormal_flag`/`abnormal_reason`）与超时关单；M4 复用 `JdkWechatPayHttpClient`、`WechatPaySignatureVerifier`、`WechatPayCrypto`、`WechatPayHttpClient` 能力实现退款 API 与退款回调，不改动支付回调与支付入账逻辑（仅新增支付成功/复购漏斗事件写入，见 F5.1）。
- **M2 商品与库存**：沿用 `stock_log` 留痕与 `increaseStock`/`decreaseStock` 条件更新；M4 仅对「申请退款前订单为 `PAID`（未发货）」的退款成功回补库存并写 `stock_log`（`reason=REFUND_APPROVED:{refundNo}`，沿用既有 reason 便于核对）；M5 审计日志与 `stock_log` 并存（`stock_log` 仍为库存流水事实源，`audit_log` 记录运营操作台账）；M5 库存归零告警在下单扣减与库存调整后库存变为 0 时触发。
- **M1 身份与手机号**：沿用 JWT 认证与 `users.openid` 与用户 1:1 关系；订单表不冗余 `openid`，M4「当前登录用户 openid 名下订单」等价于「当前 JWT 用户的 `user_id` 名下订单」；运营端响应 `receiverPhone` 继续脱敏（`PhoneUtils.maskPhone`），买家本人可见完整号码。
- **既有退款/发货实现**：当前 `POST /api/admin/orders/{orderNo}/ship` 不接收物流字段且非 `PAID` 一律 409、重复提交不幂等；当前 `refunds` 表为 `PENDING/APPROVED`、`uk_refunds_order` 每单仅一笔、无驳回/微信退款、同意即本地 `REFUNDED` 并一律回补库存。M4 按第 4～5 节改造并在同一 change 内同步前端、小程序、E2E、后端测试、OpenAPI 与文档。
- **文章（posts）模块**：无业务耦合；M4/M5 新增分页响应可沿用 `posts` 模块的 `{ "code": "OK", "message": "success", "data": ... }` 封套与 `PageResponse` 结构约定（见 Q5/Q11/Q12）。

---

## 2. 核心用户故事

- **US-1**：As a 运营，I want to 在后台查看待发货订单并填写物流单号与物流公司，so that 订单能按时交付给买家。
- **US-2**：As a 买家，I want to 随时查看订单状态与发货/物流信息，so that 明确知道商品何时发出、在哪查询。
- **US-3**：As a 买家，I want to 在商品有问题时发起退款申请并看到审核结果与驳回理由，so that 交易风险可控并愿意再次购买。
- **US-4**：As a 运营，I want to 审核退款并在微信退款失败时看到原因、可人工重试，so that 本地与微信资金状态一致、不出现错退/漏退。
- **US-5**：As a 产品经理，I want to 看到从浏览到支付的漏斗数据，so that 判断瓶颈在商品与流量，还是在支付链路。
- **US-6**：As a 运营，I want to 每日核对微信支付账单与本地订单，并在支付回调异常、对账差异、退款失败或库存归零时收到告警，so that 及早发现掉单、资金差异与履约风险，在客诉发生前介入处理。
- **US-7**：As a 运营/平台，I want to 关键操作留有只追加的审计日志，so that 改价、上下架、库存调整、发货与退款审核可追溯、不可篡改。

---

## 3. 验收标准（F4.1～F4.5、F5.1～F5.4，另附 F5.A 异常告警）

### F4.1 后台订单看板

**验收原文**

- WHEN 运营按订单状态筛选并查询
- THEN 系统返回对应状态的订单列表，含 order_no、下单时间、金额、收货信息（手机号脱敏）与发货状态
- AND 按创建时间倒序分页，默认筛选条件为 PAID（已支付待发货）

**规格细则**

1. 接口：`GET /api/admin/orders`（`ADMIN` 角色；GET 无需 `Idempotency-Key`），查询参数：
   - `status`：可选，缺省或空白时默认 `PAID`；允许 7 个订单状态（`PENDING_PAY/PAID/SHIPPED/COMPLETED/CANCELLED/REFUNDING/REFUNDED`）以及特殊值 `ALL`（返回全部状态，不按状态过滤）；非法值返回 `400 INVALID_REQUEST`（`message`「订单状态参数不正确」）。
   - `abnormal`：可选布尔（`true` 仅异常订单 / `false` 仅正常订单，缺省不筛选；保留 M3 语义）。
   - `page`：可选，缺省 `1`；必须为 ≥1 的整数；非法返回 `400 INVALID_REQUEST` + `fieldErrors.page`。
   - `size`：可选，缺省 `20`；必须为 1–50 的整数（>50 钳制为 50；非整数或 <1 返回 `400 INVALID_REQUEST` + `fieldErrors.size`）。
2. 排序与分页：`ORDER BY created_at DESC, id DESC`，`LIMIT/OFFSET` 分页；`total` 为满足筛选条件的订单总数；请求页码超出范围返回空 `items`（`total` 仍为真实总数），不报错。
3. 响应：采用统一成功封套（与 `posts` 模块一致）`OrderListResponse extends BaseResponse`：
   `{ "code": "OK", "message": "success", "data": { "items": [OrderResponse...], "total": 3, "page": 1, "size": 20 } }`。
   - 每个 `OrderResponse` 至少包含：`id`、`orderNo`、`status`、`totalAmountCents`、`createdAt`、`paidAt`、`shippedAt`、`completedAt`、`refundedAt`、`receiverName`、`receiverPhone`（**脱敏**，如 `138****0000`）、`receiverAddress`、`remark`、`paymentMethod`、`shippingCompany`、`shippingNo`、`abnormalFlag`/`abnormalReason`、`payment` 摘要、`items`（明细快照）。不返回 `rawCallback` 等原始报文。
4. 数据范围与权限：仅 `ADMIN` 可访问（匿名 `401`、非 ADMIN `403`）；筛选条件仅允许上述枚举，禁止通过参数拼接 SQL（使用 MyBatis 参数绑定）。
5. 订单详情：新增 `GET /api/admin/orders/{orderNo}`（`ADMIN`），返回单笔订单 `OrderResponse`（含物流、支付摘要、明细快照、异常标记）；订单不存在返回 `404 NOT_FOUND`「订单不存在」。退款申请历史通过 `GET /api/admin/refunds?orderNo={orderNo}` 查询（见 F4.4）。
6. 后台页面（Web 管理后台订单标签页）：默认筛选项为 `PAID`（已支付待发货），支持状态筛选（含「全部」）、异常筛选、分页器；列表展示订单号、下单时间、金额（元格式化）、收货人/脱敏手机号/收货地址、订单状态、支付方式、发货状态（物流公司与运单号）、异常标记；提供「查看」打开订单详情（含明细、物流、支付摘要、异常原因与退款记录），`PAID` 订单提供「发货」按钮。
7. 契约影响：`status` 缺省由「全部」改为 `PAID`、新增分页与封套为 M4 契约变更（见 Q5）；实施时同步更新前端管理后台、E2E、后端单测与 `README.md` 接口摘要。

#### Scenario: 默认筛选 PAID 并按创建时间倒序分页

- **WHEN** 运营调用 `GET /api/admin/orders`（不传 `status`），存在 3 笔 `PAID` 与 2 笔 `SHIPPED` 订单
- **THEN** 返回 `200` 封套 `{"code":"OK","message":"success","data":{"items":[...],"total":3,"page":1,"size":20}}`，`items` 全部为 `PAID` 且按 `createdAt DESC, id DESC` 排序，`receiverPhone` 已脱敏
- **AND** 传入 `status=ALL&page=2&size=2` 时返回全部状态订单第 2 页与正确 `total`；`status=UNKNOWN` 或 `page=0` 返回 `400 INVALID_REQUEST` 与对应 `fieldErrors`

#### Scenario: 运营查看订单详情与异常

- **WHEN** 运营调用 `GET /api/admin/orders/{orderNo}` 查询存在的订单与不存在的订单号
- **THEN** 存在时返回 `200` `OrderResponse`（含 `shippingCompany`/`shippingNo`/`shippedAt`、`payment` 摘要、`abnormalFlag`/`abnormalReason`、`items`），手机号脱敏
- **AND** 不存在时返回 `404 NOT_FOUND`「订单不存在」；匿名访问 `401`、买家 JWT 访问 `403`

### F4.2 发货

**验收原文**

- WHEN 运营对 PAID 状态订单提交物流公司与运单号
- THEN 系统将订单推进至 SHIPPED，记录 shipping_company、shipping_no、shipped_at，买家端同步可见
- AND 非 PAID 状态订单不可发货；重复提交同一订单发货时返回幂等成功，不覆盖已有物流单号

**规格细则**

1. 接口：`POST /api/admin/orders/{orderNo}/ship`（`ADMIN` + `Idempotency-Key`，沿用写接口幂等规则），请求体（JSON）：
   `{ "shippingCompany": "顺丰速运", "shippingNo": "SF1234567890" }`
   - `shippingCompany`、`shippingNo` 均**必填**，去首尾空白后长度 1–64 个字符（仅空白、缺失、超长均非法）；未知字段（含 `orderNo`/`status`/`shippedAt` 等）由 Jackson `FAIL_ON_UNKNOWN_PROPERTIES` 拒绝并返回 `400 INVALID_REQUEST`。
   - 校验失败返回 `400 INVALID_REQUEST`，`fieldErrors.shippingCompany` / `fieldErrors.shippingNo` 给出中文原因，无任何数据副作用。
2. 成功迁移（单事务）：条件更新
   `UPDATE orders SET status='SHIPPED', shipping_company=?, shipping_no=?, shipped_at=?, updated_at=? WHERE order_no=? AND status='PAID'`；
   影响行数为 1 时返回 `200 OrderResponse`（含 `shippingCompany`、`shippingNo`、`shippedAt`、`status=SHIPPED`）。`shipped_at` 取服务端 `Clock(Asia/Shanghai)` 当前时间。
3. 判定顺序与幂等语义（Q6）：
   - 订单不存在 → `404 NOT_FOUND`「订单不存在」；
   - 订单为 `SHIPPED` 且请求的 `shippingCompany`、`shippingNo`（trim 后）与库中已有值**完全一致** → 幂等成功返回 `200` 当前 `OrderResponse`（不覆盖物流字段、不刷新 `shipped_at`、不重复写审计/漏斗事件）；
   - 订单为 `SHIPPED` 但物流信息与已有值不同 → `409 INVALID_STATE_TRANSITION`「订单已发货，物流信息不可修改」，**不覆盖已有物流单号**；
   - 其他非 `PAID` 状态（`PENDING_PAY/CANCELLED/COMPLETED/REFUNDING/REFUNDED`）→ `409 INVALID_STATE_TRANSITION`「仅待发货订单可以发货」；
   - 并发发货：条件更新影响 0 行时按订单当前状态重新判定，已变为 `SHIPPED` 且物流信息一致返回 `200`，否则 `409`；
   - 相同 `Idempotency-Key` 重放由既有 `IdempotencyFilter` 返回首次成功响应；使用不同幂等键重复提交相同物流信息仍按上述幂等成功处理。
4. 买家端同步可见：`GET /api/orders/{orderNo}` 与订单列表返回 `shippingCompany`、`shippingNo`、`shippedAt`；小程序订单列表与订单详情展示物流公司、运单号与发货时间（仅在已发货及之后状态展示，空值不展示）；确认收货仍为 `SHIPPED → COMPLETED`（`completed_at`）。
5. 关联记录（M5）：发货成功同事务写入 `audit_log`（`ORDER_SHIP`，before/after 见 F5.4）与 `funnel_event`（`ORDER_SHIPPED:{orderNo}`，见 F5.1）；幂等重复不重复写入；业务失败审计与事件随事务回滚。
6. 后台页面：发货按钮打开弹窗填写物流公司（必填，≤64）与运单号（必填，≤64），提交中禁用/loading 防重复点击；成功后刷新订单列表/详情并提示；失败展示后端字段/整体错误。

#### Scenario: PAID 订单发货成功并同步买家端

- **WHEN** 运营携带 `Idempotency-Key` 调用 `POST /api/admin/orders/{orderNo}/ship` 提交 `{"shippingCompany":"顺丰速运","shippingNo":"SF1234567890"}`，订单当前为 `PAID`
- **THEN** 返回 `200`，订单 `status=SHIPPED`，`shippingCompany=顺丰速运`、`shippingNo=SF1234567890`、`shippedAt` 为服务端 UTC+8 时间
- **AND** 买家 `GET /api/orders/{orderNo}` 返回相同物流字段与 `status=SHIPPED`；同事务写入 `ORDER_SHIP` 审计与 `ORDER_SHIPPED:{orderNo}` 漏斗事件

#### Scenario: 非 PAID 状态与重复发货

- **WHEN** 运营对 `PENDING_PAY` 订单发货；随后对已 `SHIPPED` 订单用相同物流信息重复提交；再用不同物流单号提交
- **THEN** `PENDING_PAY` 返回 `409 INVALID_STATE_TRANSITION` 且不改状态/不写物流/不写审计；相同物流信息重复提交返回 `200` 当前订单且不覆盖 `shippingNo`/`shippedAt`、不重复写审计
- **AND** 不同物流单号返回 `409 INVALID_STATE_TRANSITION`「订单已发货，物流信息不可修改」，已有 `shippingCompany`/`shippingNo` 保持不变

### F4.3 买家端订单查询

**验收原文**

- WHEN 买家进入订单列表或订单详情
- THEN 系统仅返回当前登录用户 openid 名下订单及其物流信息
- AND 通过任意 order_no 越权查询他人订单时返回 403，不泄露任何收货信息

**规格细则**

1. 身份与归属：买家请求以 `Authorization: Bearer <token>` 认证（`JwtAuthenticationFilter` 加载用户并执行状态门禁）；「当前登录用户 openid 名下」等价于「订单 `user_id = principal.id`」（`users.openid` 唯一且与用户 1:1，订单表不冗余 openid）。
2. 列表 `GET /api/orders?status=`（登录买家）：仅返回 `user_id = 当前用户` 的订单；`status` 可选 7 状态（非法返回 `400`）；排序 `created_at DESC, id DESC`；每项为 `OrderResponse`（含 `shippingCompany`/`shippingNo`/`shippedAt`、明细快照、`payment` 摘要、`abnormalFlag`/`abnormalReason`）。不返回他人订单，不提供公开订单列表。
3. 详情 `GET /api/orders/{orderNo}`（登录买家）判定顺序（Q7）：
   - 订单不存在 → `404 NOT_FOUND`「订单不存在」；
   - 订单存在但 `user_id != principal.id` → `403 FORBIDDEN`「无权查看该订单」，响应体仅为统一错误封套 `{"error":{"code":"FORBIDDEN","message":"无权查看该订单"}}`，**不得包含**任何订单字段、收货姓名/手机号/地址、金额、物流或支付信息；
   - 本人订单 → `200 OrderResponse`（完整 `receiverPhone`、`receiverAddress`、`items`、`payment` 摘要、`shippingCompany`/`shippingNo`/`shippedAt`/`paidAt`/`completedAt`/`refundedAt`、`abnormalFlag`/`abnormalReason`）。
4. 子资源归属校验统一化（Q7）：`POST /api/orders/{orderNo}/pay`、`/cancel`、`/confirm`、`/refunds` 对「存在但非本人」的订单返回 `403 FORBIDDEN`（不存在仍 `404 NOT_FOUND`），避免通过子接口探测或操作他人订单；判定顺序：订单存在性（404）→ 归属（403）→ 状态/字段校验（409/400）。`GET /api/reviews/mine`、`GET /api/refunds/mine` 仅返回本人数据。
5. 展示要求（小程序）：
   - 订单列表展示订单号、商品快照、状态、金额、下单时间；`SHIPPED`/`COMPLETED` 订单可展示物流公司/运单号摘要；`REFUNDING`/`REFUNDED` 状态文案保持既有映射。
   - 订单详情展示订单状态、商品、收货信息、订单时间（下单/支付/发货/完成/取消/退款）、物流信息区块（`shippingCompany`、`shippingNo`、`shippedAt`，仅在有值时展示），以及该订单退款记录（申请状态、驳回理由/处理结果，来自 `GET /api/refunds/mine?orderNo=`）；申请退款入口仅 `PAID`/`SHIPPED` 且无处理中退款申请时可用（见 F4.4）。
6. 安全与隐私：买家本人可见自己的完整手机号与收货地址；他人订单响应不泄露任何字段；日志不得输出完整手机号与 token；`403` 不返回订单是否存在之外的任何收货信息（接受需求要求的 403 存在性语义，见 Q7）。

#### Scenario: 买家查看本人订单与物流信息

- **WHEN** 买家 A 调用 `GET /api/orders` 与 `GET /api/orders/{自己订单的orderNo}`
- **THEN** 列表仅包含 `userId` 为买家 A 的订单，详情返回完整收货信息、明细快照、支付摘要与发货后写入的 `shippingCompany`/`shippingNo`/`shippedAt`
- **AND** 小程序订单详情展示物流公司与运单号、发货时间，未发货订单不展示物流区块

#### Scenario: 越权查询他人订单返回 403 且不泄露信息

- **WHEN** 买家 B 使用自己的 Bearer token 调用 `GET /api/orders/{买家A的orderNo}`，或对买家 A 的订单调用 `/pay`、`/cancel`、`/confirm`、`/refunds`
- **THEN** 返回 `403 FORBIDDEN`，错误信息为「无权查看该订单」或对应 ACTION 的通用无权提示，响应体不包含 `receiverName`、`receiverPhone`、`receiverAddress`、金额、物流、支付或订单状态等任何订单字段
- **AND** 查询不存在的 `orderNo` 返回 `404 NOT_FOUND`；匿名请求返回 `401 UNAUTHENTICATED`

### F4.4 退款申请与审核

**验收原文**

- WHEN 买家对 PAID 或 SHIPPED 订单提交退款申请及原因
- THEN 系统创建 refund 记录（状态 pending），运营后台可见并可审核通过或驳回（填写驳回理由）
- AND 同一订单同时仅允许存在一条处理中的退款申请；驳回后买家可重新发起申请

**规格细则**

1. 买家申请 `POST /api/orders/{orderNo}/refunds`（登录买家 + `Idempotency-Key`），请求体 `{ "reason": "商品不合适", "description": "选填补充描述" }`：
   - 校验顺序：订单存在性（不存在 `404 NOT_FOUND`）→ 归属（非本人 `403 FORBIDDEN`）→ 参数校验（`400 INVALID_REQUEST` + `fieldErrors`）→ 订单状态与活动退款单检查（`409 INVALID_STATE_TRANSITION`）。
   - `reason` 去首尾空白后 1–255 字符；`description` 可空，去首尾空白后 ≤1000 字符；未知字段 `400`。
   - 仅申请前订单状态为 `PAID` 或 `SHIPPED` 可申请；其他状态（`PENDING_PAY/COMPLETED/CANCELLED/REFUNDING/REFUNDED`）返回 `409 INVALID_STATE_TRANSITION`「当前订单状态不支持申请退款」。
   - 同一订单同时仅允许存在一条「处理中/活动」退款申请：活动状态定义为 `PENDING`、`REFUNDING`、`FAILED`；若已存在活动退款单（或订单已处于 `REFUNDING`），返回 `409 INVALID_STATE_TRANSITION`（`message`「该订单已有处理中的退款申请」），不新建退款单、不改订单状态；已被驳回（`REJECTED`）或已退款（`REFUNDED`）的历史记录不占用活动名额（但 `REFUNDED` 订单本身已终态，不可再申请；`REJECTED` 后订单回滚到原状态，可重新申请）。
2. 申请成功（`201`，`RefundResponse`）单事务完成：
   - 生成全局唯一 `refund_no`：`REF` + `yyyyMMddHHmmssSSS` + 6 位随机数（冲突重试 3 次；不接受客户端传入）；
   - 创建 `refunds` 记录：`refund_no`、`order_id`、`order_no`、`user_id`（当前买家）、`amount_cents = orders.total_amount_cents`（MVP 仅全额退款）、`reason`、`description`、`status='PENDING'`、`pre_refund_order_status`（申请前订单状态 `PAID` 或 `SHIPPED`）、`created_at`（服务端时间）；
   - 条件更新订单状态：`UPDATE orders SET status='REFUNDING', updated_at=? WHERE order_no=? AND user_id=? AND status IN ('PAID','SHIPPED')`；影响行数为 0 时回滚并返回 `409 INVALID_STATE_TRANSITION`；
   - 数据库活动唯一约束 `uk_refunds_active_order`（见第 4 节）为最终防线；并发重复申请触发唯一冲突时返回 `409 INVALID_STATE_TRANSITION`（同文案），只保留一条活动退款单；
   - 幂等键重放（同 `Idempotency-Key` 同请求）返回首次 `201` 结果，不重复建单。
3. 运营退款单列表 `GET /api/admin/refunds?status=&orderNo=`（`ADMIN`）：`status` 可选 `PENDING/REFUNDING/REFUNDED/REJECTED/FAILED`（缺省全部；非法 `400`）；`orderNo` 可选精确过滤；按 `created_at DESC, id DESC` 返回 `List<RefundResponse>`（或按 Q5 封套统一，MVP 保留既有数组形态并在响应中新增字段）。`RefundResponse` 字段：`id`、`refundNo`、`orderId`、`orderNo`、`userId`、`username`、`amountCents`、`reason`、`description`、`status`、`reply`、`rejectReason`、`operatorId`、`reviewedAt`、`wxRefundId`、`failReason`、`failCode`、`retryCount`、`preRefundOrderStatus`、`refundedAt`、`createdAt`；不返回密钥/证书等敏感信息。
4. 审核通过 `POST /api/admin/refunds/{refundNo}/approve`（`ADMIN` + `Idempotency-Key`）：请求体可选（兼容旧结构 `{ "reply": "选填回复" }`，≤500 字符）；判定顺序：退款单不存在 `404 NOT_FOUND` → 状态非 `PENDING` `409 INVALID_STATE_TRANSITION`「该退款单已处理」 → 事务条件更新 `PENDING → REFUNDING`（写入 `operator_id`、`reviewed_at`、`reply`、清空 `fail_reason`/`fail_code`、`retry_count` 重置或递增规则见 F4.5）→ 提交后按 F4.5 调用微信退款并回写结果；并发审核仅一个成功，另一个 `409`。接口响应 `200 RefundResponse`（最终状态可能为 `REFUNDED`、`REFUNDING` 或 `FAILED`，详见 F4.5/ Q2、Q8）。
5. 审核驳回 `POST /api/admin/refunds/{refundNo}/reject`（`ADMIN` + `Idempotency-Key`），请求体 `{ "rejectReason": "不符合退款条件" }`：
   - `rejectReason` 必填，去首尾空白后 1–500 字符；缺失/空白/超长返回 `400 INVALID_REQUEST` + `fieldErrors.rejectReason`；未知字段 `400`；退款单不存在 `404`；状态非 `PENDING` 返回 `409 INVALID_STATE_TRANSITION`「该退款单已处理」。
   - 单事务：条件更新退款单 `UPDATE refunds SET status='REJECTED', reject_reason=?, operator_id=?, reviewed_at=?, updated_at=? WHERE refund_no=? AND status='PENDING'`（影响 0 行 → `409`）；条件更新订单回滚 `UPDATE orders SET status=<pre_refund_order_status>, updated_at=? WHERE order_no=? AND status='REFUNDING'`（影响 0 行 → 回滚并 `409 INVALID_STATE_TRANSITION` / `INTERNAL_ERROR`，按 Q4）；不改库存、不改 `payment`、不调用微信退款；响应 `200 RefundResponse`（`status=REJECTED`、`rejectReason`、`reviewedAt`、`operatorId`）。
   - 驳回后订单回到原状态（`PAID` 或 `SHIPPED`），买家可重新发起新的退款申请（生成新 `refund_no`，旧记录保留为历史）；订单状态机新增 `REFUNDING → PAID | SHIPPED`（仅驳回回滚触发），其余迁移仍单向（见 Q4 与 GC-12/13 修订）。
6. 一单多申请历史保留：移除 `uk_refunds_order` 唯一约束；`refunds` 与 `orders` 为 `1 : N`；活动唯一性改由生成列唯一索引约束（见第 4 节）；后台退款单页与买家退款记录均可查看同一订单的全部历史申请（按创建时间倒序）。
7. 关联记录（M5）：审核通过（`REFUND_APPROVE`）与驳回（`REFUND_REJECT`）同事务写 `audit_log`；通过后调用微信退款失败按 F4.5 记录失败原因并触发告警；重试过程与结果更新退款单字段。`GET /api/refunds/mine` 支持可选 `orderNo` 筛选，返回本人全部退款历史（含 `rejectReason`、`failReason` 等）。
8. 后台页面：退款单标签页支持状态筛选（待处理/退款中/已退款/已驳回/失败）、订单号筛选；列展示退款单号、订单号、买家、金额、原因/描述、状态、驳回理由/失败原因、申请/审核时间、操作；`PENDING` 行提供「同意退款」（可选回复）与「驳回」（弹出必填驳回理由）；`REFUNDING` 且存在失败原因的行提供「重试退款」；操作均带 loading 与幂等键（HTTP 封装自动生成），成功后刷新列表与统计。小程序退款记录与订单详情展示 `PENDING/REFUNDING/REFUNDED/REJECTED/FAILED` 文案与驳回理由/失败说明。

#### Scenario: 买家申请退款与同一订单活动唯一

- **WHEN** 买家对本人 `PAID`（或 `SHIPPED`）订单调用 `POST /api/orders/{orderNo}/refunds` 提交 `{ "reason": "商品有问题", "description": "屏幕有划痕" }`
- **THEN** 返回 `201` `RefundResponse`，`status=PENDING`、`amountCents` 等于订单金额、`preRefundOrderStatus` 为申请前状态（`PAID`/`SHIPPED`）、`refundNo` 以 `REF` 开头且唯一
- **AND** 订单状态变为 `REFUNDING`；对同一订单再次申请返回 `409 INVALID_STATE_TRANSITION`（处理中），不产生第二条活动退款单；对 `PENDING_PAY`/`COMPLETED`/`REFUNDED` 等订单申请返回 `409`

#### Scenario: 运营驳回退款后买家可重新申请

- **WHEN** 运营调用 `POST /api/admin/refunds/{refundNo}/reject` 提交 `{ "rejectReason": "超出售后时效" }`，随后买家再次对该订单发起退款申请
- **THEN** 驳回返回 `200`，退款单 `status=REJECTED`、`rejectReason=超出售后时效`、`reviewedAt` 与 `operatorId` 已记录；订单状态由 `REFUNDING` 回滚为申请前的 `PAID`（或 `SHIPPED`），库存、`payment` 与微信侧均无变化；驳回缺少理由返回 `400 INVALID_REQUEST` + `fieldErrors.rejectReason`
- **AND** 买家可再次申请成功（生成新的 `refundNo`），同一订单保留两条历史记录（`REJECTED` 与新的 `PENDING`），后台与 `GET /api/refunds/mine` 均可查看

### F4.5 退款执行

**验收原文**

- WHEN 运营审核通过退款申请
- THEN 系统调用微信退款接口，成功后将 refund 置为 refunded、订单置为 REFUNDED，若为 PAID 状态则回补商品库存
- AND 退款接口调用失败时保持 refunding 并记录失败原因，支持人工重试，不出现本地已退款而微信未退款的数据不一致

**规格细则**

1. 退款网关抽象（Q8）：定义 `RefundGateway` 接口：
   - `WechatRefundGateway`：调用微信支付 APIv3 申请退款 `POST {app.pay.wxpay.refund-url}`（默认 `https://api.mch.weixin.qq.com/v3/refund/domestic/refunds`），使用与 M3 相同的 APIv3 商户认证（`WECHATPAY2-SHA256-RSA2048`，商户私钥 RSA-SHA256 签名，复用 `JdkWechatPayHttpClient`、`WxPayProperties` 凭证加载与配置完整性校验），请求体：
     `{ "out_trade_no": orderNo, "out_refund_no": refundNo, "reason": "<reason 截断至 80 字符>", "notify_url": refundNotifyUrl, "amount": { "refund": refund.amount_cents, "total": order.total_amount_cents, "currency": "CNY" } }`；
     解析响应 `{ refund_id, out_refund_no, status, amount }`，`status` 允许 `SUCCESS`、`PROCESSING`、`ABNORMAL`、`CLOSED`（以官方文档当前枚举为准）；`out_refund_no` 使用 `refundNo` 保证微信侧幂等（同一退款单不会重复退款）。
   - `MockRefundGateway`（dev/测试，`app.pay.mock=true` 时启用）：不访问网络，返回 `refund_id` 以 `MOCK-` 开头且 `status=SUCCESS`，走同一终结逻辑（保证既有 GC-13/E2E「同意退款→已退款」兼容）；单测/验收通过测试替身模拟失败、处理中、异常等响应；可选 dev 配置 `app.pay.mock-refund-failure`（默认 false）用于验收失败与人工重试流程。
   - 配置扩展（Q8）：`app.pay.wxpay.refund-url`、`app.pay.wxpay.refund-query-url`（默认 `https://api.mch.weixin.qq.com/v3/refund/domestic/refunds/{out_refund_no}`）、`app.pay.refund-notify-url`（环境变量 `WXPAY_REFUND_NOTIFY_URL`，生产真实模式必填）；真实模式缺配置或凭证不完整时不得静默成功：按第 4 条失败路径处理（保持 `REFUNDING`、记录 `fail_code=PAY_NOT_CONFIGURED` / `fail_reason=微信退款未配置` 并告警）。
2. 审核通过后的执行流程（两阶段，避免远程调用占用数据库事务）：
   - **阶段 A（本地受理事务）**：条件更新退款单 `PENDING → REFUNDING`，写入 `operator_id`、`reviewed_at`、`reply`（可选）、清空 `fail_reason`/`fail_code`、`updated_at`，提交事务；同事务按 F5.4 写审核审计。若退款单非 `PENDING` 或更新影响 0 行 → `409 INVALID_STATE_TRANSITION`。此时订单保持 `REFUNDING`、`payment` 不变、库存不变。
   - **阶段 B（事务外调用网关）**：调用 `RefundGateway.refund(command)`，依据返回/异常按第 3 条回写。
3. 结果回写（全部为条件更新 + 单事务，幂等）：
   - **成功（`status=SUCCESS`）**：终结事务：
     1. `UPDATE refunds SET status='REFUNDED', wx_refund_id=?, refunded_at=?, updated_at=? WHERE refund_no=? AND status='REFUNDING'`（影响 0 行表示并发已终结/重复通知，幂等返回）；
     2. `UPDATE orders SET status='REFUNDED', refunded_at=?, updated_at=? WHERE order_no=? AND status='REFUNDING'`（影响 1 行时继续；影响 0 行需校验订单已是 `REFUNDED` 则幂等）；
     3. `UPDATE payment SET status='REFUNDED', updated_at=? WHERE order_no=?`（存在流水时；`payment` 无流水如异常单则跳过）；
     4. **库存回补仅当 `pre_refund_order_status = 'PAID'`（申请前未发货）**：逐条订单明细锁定商品快照（`lockSnapshot`）后 `increaseStock(productId, qty)` 并写 `stock_log`（`operator_id=NULL`、`reason=REFUND_APPROVED:{refundNo}`、`delta=+qty`、`before_stock`/`after_stock` 与锁定值一致）；`pre_refund_order_status = 'SHIPPED'` 时**不回补库存**（货已发出）；库存回补与退款终结同事务，且由「退款状态 `REFUNDING → REFUNDED` 条件更新成功」保证仅执行一次（重复通知/重试不会二次回补）；
     5. 退款成功不修改销量；不重复写审核审计（审核审计已在阶段 A 写入）。
   - **处理中（`status=PROCESSING`）**：保持 `REFUNDING`，写入 `wx_refund_id`、清空 `fail_reason`/`fail_code`、`updated_at`；等待微信退款结果通知（第 5 条）或人工重试/查询（第 4 条）；不得提前置 `REFUNDED`。
   - **失败（网络错误、超时、HTTP 非 2xx、响应非法、微信返回 `ABNORMAL`/`CLOSED` 或其他非 `SUCCESS` 状态、配置缺失）**：
     - 保持退款单 `status='REFUNDING'`，写入 `fail_reason`（摘要 ≤255 字符，不含密钥/证书/完整敏感信息）、`fail_code`（网关 HTTP 状态或错误码/微信状态）、`wx_refund_id`（若响应有）、`updated_at`；
     - **不修改订单状态（保持 `REFUNDING`）、不改 `payment`、不回补库存、不置 `REFUNDED`**；
     - 输出结构化失败告警（F5.A，`ALERT_REFUND_FAILED`）；
     - 审核接口返回 `200 RefundResponse`（`status=REFUNDING`、`failReason`、`failCode` 非空），便于后台展示失败原因与「重试退款」入口；不以 `5xx` 掩盖已持久化的审核结果（Q8）。
   - `FAILED` 状态语义（Q2）：本期默认按 F4.5 原文，所有调用失败均保持 `REFUNDING` + 失败原因；`FAILED` 预留给微信明确终态（如 `CLOSED`）或人工确认不可恢复的处理（若评审选择启用，则进入 `FAILED` 的退款仍可人工重试或线下处理，且仍占用活动唯一名额，见 Q2）。
   - **一致性红线（验收重点）**：任何路径都不得在未获微信确认 `SUCCESS` 时把本地退款单/订单/`payment` 置为 `REFUNDED` 或回补库存；微信确认成功后本地终结必须完成（若终结事务失败则告警并允许通过重试/查询补偿，不标记已退款）。
4. 人工重试 `POST /api/admin/refunds/{refundNo}/retry`（`ADMIN` + `Idempotency-Key`，无请求体或可选空对象）：
   - 仅当退款单为 `REFUNDING` 且存在 `fail_reason`（或按 Q2 启用时的 `FAILED`）时允许；否则 `409 INVALID_STATE_TRANSITION`「当前退款单不可重试」；退款单不存在 `404`。
   - 流程（Q8）：可先调用微信退款查询（`GET {refund-query-url}`，签名规则同 APIv3，`out_refund_no=refund_no`）：若查询返回 `SUCCESS` 则直接执行第 3 条成功终结；若 `PROCESSING` 则记录 `wx_refund_id` 并保持 `REFUNDING`；否则再调用申请退款接口（同 `out_refund_no` 幂等）；按第 3 条回写。`retry_count` 递增，`updated_at` 刷新；响应 `200 RefundResponse`。重试不创建新退款单号，不改变订单/库存/payment 直至微信确认成功。
5. 微信退款结果通知 `POST /api/refunds/wechat/notify`（新公开端点，Q8）：
   - 安全与协议沿用支付回调：仅 `POST` 精确路径匿名可达（`SecurityConfig` 放行、`JwtAuthenticationFilter.isPublicRequest` 识别、`IdempotencyFilter` 不要求 `Idempotency-Key`、`OpenApiConfig` 不注入 `bearerAuth` 与幂等头）；请求体为微信支付 APIv3 通知 JSON（`event_type`、`resource` 密文等）。
   - 处理顺序：校验 `Wechatpay-Timestamp`/`Wechatpay-Nonce`/`Wechatpay-Signature`/`Wechatpay-Serial`（复用 `WechatPaySignatureVerifier`，时间窗 ±5 分钟）→ `WechatPayCrypto.decryptResource` AES-256-GCM 解密 → 解析 `mchid`、`appid`、`out_trade_no`、`out_refund_no`、`refund_id`、`refund_status`、`amount`；校验商户号/应用/订单号/退款单号与本地一致、`amount.refund == refund.amount_cents`、`amount.total == order.total_amount_cents`（金额/商户不匹配不修改业务状态并记录告警）。
   - 事件处理：`REFUND.SUCCESS`（或解密结果 `refund_status=SUCCESS`）→ 按第 3 条成功终结（幂等，重复通知不重复回补库存/不改已终结记录）；`REFUND.ABNORMAL` / `REFUND.CLOSED` 或非成功状态 → 保持 `REFUNDING` 并记录失败原因/告警（或按 Q2 启用 `FAILED`）；无法识别/乱序的旧通知返回成功应答且不改数据。
   - 应答：完全成功/重复/乱序返回 `200 { "code": "SUCCESS", "message": "成功" }`；验签/解密/字段校验失败返回 `401 { "code": "FAIL", "message": "..." }`；内部异常返回 `500 { "code": "FAIL", "message": "..." }`（沿用 M3 支付回调应答体，不返回应用错误封套）。
6. 退款失败/成功后的可观测：后台退款单页、订单详情与 `GET /api/admin/refunds` 展示 `status`/`failReason`/`rejectReason`/`wxRefundId`/`retryCount`/`refundedAt`；买家退款记录展示退款进度与驳回理由（不展示内部失败码细节可展示通用说明）；失败告警纳入 F5.A 与经营概览告警摘要。
7. dev/mock 与测试：`app.pay.mock=true` 时 `MockRefundGateway` 同步成功，审核通过即 `REFUNDED`、订单 `REFUNDED`、`payment` `REFUNDED`、按 `pre_refund_order_status=PAID` 回补库存，保持 E2E/GC-13 兼容（GC-13 文案与库存口径更新为「未发货才回补」）；真实网关以 stub/测试证书单测覆盖成功/处理中/失败/异常/回调验签与解密/金额不符/重复通知。

#### Scenario: PAID 订单审核通过退款成功并回补库存

- **WHEN** 运营对申请前为 `PAID`（未发货）的 `REFUNDING` 订单退款单（`PENDING`）调用 `POST /api/admin/refunds/{refundNo}/approve`，网关返回 `status=SUCCESS`（dev mock 同）
- **THEN** 返回 `200`，退款单 `status=REFUNDED`、记录 `wxRefundId` 与 `refundedAt`；订单 `status=REFUNDED` 并写 `refundedAt`；`payment.status=REFUNDED`
- **AND** 商品库存回补（按订单明细数量）并写 `stock_log`（`reason=REFUND_APPROVED:{refundNo}`、`delta=+qty`、`operator_id=NULL`），库存回补仅一次；审核审计 `REFUND_APPROVE` 已记录

#### Scenario: SHIPPED 订单退款成功不回补库存

- **WHEN** 退款单对应订单申请前为 `SHIPPED`（已发货），运营审核通过且微信返回 `SUCCESS`
- **THEN** 返回 `200`，退款单 `REFUNDED`、订单 `REFUNDED`、`payment.status=REFUNDED`
- **AND** 不调用 `increaseStock`、不新增 `stock_log`（库存不变）

#### Scenario: 微信退款失败保持 refunding 且可人工重试

- **WHEN** 运营审核通过后 `RefundGateway` 调用失败（超时/HTTP 5xx/返回 `PROCESSING`/`ABNORMAL` 等），或微信侧稍后返回 `REFUND.SUCCESS`
- **THEN** 失败时接口返回 `200` 且退款单保持 `REFUNDING`、`failReason`/`failCode` 被记录，订单保持 `REFUNDING`、`payment` 不变、库存不变、未回补 `stock_log`，并输出 `ALERT_REFUND_FAILED` 告警；不出现本地 `REFUNDED`
- **AND** 运营调用 `POST /api/admin/refunds/{refundNo}/retry`（或收到 `REFUND.SUCCESS` 通知）后成功终结为 `REFUNDED` 并按申请前状态决定是否回补库存；重复 `REFUND.SUCCESS` 通知返回 `200 SUCCESS` 且不重复回补库存、不重复修改状态

### F5.1 漏斗埋点

**验收原文**

- WHEN 买家完成曝光、详情浏览、下单、支付成功、发货或复购中的任一动作
- THEN 系统写入 funnel_event，包含 event_id、user_id、event_type、order_no（如适用）与服务端时间戳
- AND 事件可按 user_id / order_no 串联成完整漏斗，重复上报同一 event_id 不产生重复统计

**规格细则**

1. 事件类型（`event_type` 枚举 6 类，严格校验，大小写敏感）：

   | event_type | 含义 | 触发方式 | 关键关联字段 |
   |---|---|---|---|
   | `PRODUCT_EXPOSURE` | 商品曝光（商品列表/首页商品条目展示） | 客户端（小程序）上报 | `user_id`、`product_id`、`payload`（如列表上下文/位置/关键词，非敏感） |
   | `PRODUCT_VIEW` | 详情浏览（进入商品详情页并加载成功） | 客户端（小程序）上报 | `user_id`、`product_id`、`payload`（可选来源列表信息） |
   | `ORDER_CREATED` | 下单成功 | 服务端（`OrderService.create` 成功，同事务） | `user_id`、`order_no`、`product_id` |
   | `PAY_SUCCESS` | 支付成功（正常 `PENDING_PAY → PAID`） | 服务端（`PaymentConfirmationService.confirm` 推进 `PAID` 成功，同事务） | `user_id`、`order_no`、`product_id` |
   | `ORDER_SHIPPED` | 运营发货成功（首次 `PAID → SHIPPED`） | 服务端（F4.2 发货成功，同事务） | `user_id`（订单买家）、`order_no`、`product_id` |
   | `REPURCHASE` | 复购（支付成功且该用户此前已有其他已支付订单） | 服务端（支付成功同事务，与 `PAY_SUCCESS` 同时写入） | `user_id`、`order_no`、`product_id` |

2. 表 `funnel_event`（见第 4 节）：字段 `event_id`（唯一幂等键）、`user_id`、`event_type`、`order_no`（可空）、`product_id`（可空）、`payload`（JSON 可空）、`created_at`（服务端 `Clock(Asia/Shanghai)` 时间戳，**不接受客户端时间字段**；请求体出现 `createdAt` 等未知字段返回 `400`）。
3. 客户端上报接口 `POST /api/funnel-events`（登录买家 + `Idempotency-Key`，按平台写接口规则；匿名 `401`）：
   - 请求体 `{ "eventId": "<1-64 字符非空白>", "eventType": "PRODUCT_EXPOSURE" | "PRODUCT_VIEW", "productId": 123, "payload": { ... } }`；未知字段 `400`；`eventId` 建议 UUID；`productId` 必填正整数且对应商品存在（否则 `400 INVALID_REQUEST` + `fieldErrors.productId`「商品不存在」）；`payload` 可选，序列化后 ≤2048 字节，仅保存非敏感数据（不得含手机号/地址/token 等）。
   - 仅允许客户端上报 `PRODUCT_EXPOSURE`、`PRODUCT_VIEW`；其余 4 类仅服务端写入，客户端上报返回 `400 INVALID_REQUEST` + `fieldErrors.eventType`（防止伪造下单/支付结果）。
   - `user_id` 取当前登录主体 `principal.id`（忽略/拒绝客户端传入的 `user_id` 字段）；`order_no` 置空；`created_at` 取服务端当前时间。
   - 幂等：`event_id` 为全局唯一键；同一 `event_id` 重复上报（无论 `Idempotency-Key` 是否相同）不产生新记录、不重复统计；首次写入返回 `201` 事件摘要（`eventId`、`eventType`、`productId`、`createdAt`），重复幂等返回 `200` 已存在事件摘要（`duplicate: true` 可选）。
4. 服务端事件写入（`FunnelEventService.recordServerEvent`）：
   - 与业务写入同一数据库事务：`OrderService.create` 成功时写 `ORDER_CREATED:{orderNo}`；`PaymentConfirmationService.confirm` 正常推进 `PAID` 时写 `PAY_SUCCESS:{orderNo}`（异常场景 `PAID_AFTER_CANCELLED`/`PAYMENT_MISMATCH` 不计支付成功事件；如评审希望记录异常，使用独立告警而非 PAY_SUCCESS）；F4.2 发货成功时写 `ORDER_SHIPPED:{orderNo}`；满足复购条件时同时写 `REPURCHASE:{orderNo}`（与 `PAY_SUCCESS` 同事务）。
   - 确定性 `event_id`（≤64 字符）：`ORDER_CREATED:{orderNo}`、`PAY_SUCCESS:{orderNo}`、`ORDER_SHIPPED:{orderNo}`、`REPURCHASE:{orderNo}`；插入冲突（`DuplicateKeyException`，如重放/并发/重复发货幂等）视为已记录并忽略，不阻断业务；事件写入失败不得导致业务数据与事件不一致（同事务回滚或按当前设计告警，见 Q10）。
   - 事件字段：`user_id` 为订单所属买家，`order_no` 为订单号，`product_id` 为订单明细商品（单商品 MVP），`payload` 记录必要上下文（如 `orderNo`、`productTitle` 可选、`amountCents` 可选；不含 PII）。
   - **复购判定口径（Q10）**：支付成功时，若同一 `user_id` 存在**其他**已支付订单（`orders` 中 `user_id = 当前买家 AND paid_at IS NOT NULL AND id <> 当前订单 id`），则写入 `REPURCHASE:{orderNo}`；仅当次支付成功触发一次；退款后再次购买仍按此口径判定（不退化为首次购买）；实现需在推进当前订单 `PAID` 前后保持判定稳定（建议在 `markPaidByPayment` 之前查询历史已支付订单，或推进后排除当前订单 id 且 `paid_at IS NOT NULL`）。
5. 串联与查询接口 `GET /api/admin/funnel-events?userId=&orderNo=&eventType=&page=&size=`（`ADMIN`，GET 无需幂等键）：
   - 筛选：`userId`、`orderNo`（精确）、`eventType`（6 类枚举，非法 `400`）；分页 `page` 默认 1、`size` 默认 20（上限 50，非法 `400` + `fieldErrors`）。
   - 响应沿用封套：`{ "code":"OK","message":"success","data": { "items": [ { "id","eventId","userId","eventType","orderNo","productId","payload","createdAt" } ], "total","page","size" } }`；默认按 `created_at ASC, id ASC`（便于按时间串联漏斗；或提供 `order=desc` 可选，见 Q10）。
   - 事件可按 `user_id` 与 `order_no` 串联：例如同一 `orderNo` 下依次存在 `ORDER_CREATED` → `PAY_SUCCESS` →（若复购）`REPURCHASE` → `ORDER_SHIPPED`；同一 `userId` 下可关联 `PRODUCT_EXPOSURE`/`PRODUCT_VIEW` 与后续订单事件。
6. 客户端埋点（小程序）：
   - 首页/商品列表：对实际展示（进入可视区域/页面渲染）的商品条目上报 `PRODUCT_EXPOSURE`，同一页面实例内同一商品仅上报一次；生成 UUID 作为 `eventId`，重试复用同一 `eventId`。
   - 商品详情页：加载成功后上报一次 `PRODUCT_VIEW`（含 `productId`；同一详情页实例一次）。
   - 仅对已登录买家上报（无 token 或未登录时不发送，保证事件必有 `user_id`）；上报失败静默忽略（不弹窗、不阻断浏览/下单），失败重试不改变用户操作；不引入第三方埋点 SDK。
   - `ORDER_CREATED`/`PAY_SUCCESS`/`REPURCHASE`/`ORDER_SHIPPED` 由服务端写入，小程序不重复上报。

#### Scenario: 客户端曝光与详情浏览上报幂等

- **WHEN** 已登录买家在小程序商品详情页上报 `POST /api/funnel-events` `{ "eventId": "e-1", "eventType": "PRODUCT_VIEW", "productId": 7 }`，随后因网络重试再次上报相同 `eventId`
- **THEN** 首次返回 `201`，写入一条 `funnel_event`（`user_id` 为当前买家、`event_type=PRODUCT_VIEW`、`product_id=7`、`order_no=NULL`、`created_at` 为服务端时间）；重复上报返回 `200` 且仍只有一条记录、统计不重复
- **AND** 未登录上报返回 `401`；上报 `ORDER_CREATED`/`PAY_SUCCESS` 返回 `400 INVALID_REQUEST` + `fieldErrors.eventType`；`productId` 不存在返回 `400` + `fieldErrors.productId`

#### Scenario: 服务端事件串联完整漏斗与复购

- **WHEN** 买家 A 首次下单 `ORD1` 并支付成功，运营对 `ORD1` 发货；之后买家 A 再次下单 `ORD2` 并支付成功
- **THEN** `ORD1` 依次写入 `ORDER_CREATED:ORD1`、`PAY_SUCCESS:ORD1`、`ORDER_SHIPPED:ORD1`（无 `REPURCHASE:ORD1`）；`ORD2` 写入 `ORDER_CREATED:ORD2`、`PAY_SUCCESS:ORD2` 与 `REPURCHASE:ORD2`
- **AND** `GET /api/admin/funnel-events?orderNo=ORD2` 可按时间串联出下单/支付成功/复购事件；重复回调或重复发货不产生重复事件；业务失败回滚时不留下对应事件

### F5.2 经营概览

**验收原文**

- WHEN 运营打开经营概览页
- THEN 系统展示当日与近 7 日订单数、支付 GMV、支付转化率（支付单数 / 下单数）及退款率
- AND 指标口径与本文定义一致，数据延迟不超过 5 分钟

**规格细则**

1. 接口：扩展 `GET /api/admin/stats`（`ADMIN`，GET 无幂等键），保留既有顶层字段 `userCount`、`productCount`、`orderCount`、`pendingRefundCount`、`totalSalesCents` 以保持兼容，新增：
   - `today` 与 `last7Days` 两个对象，结构相同 `OverviewMetrics`：
     ```json
     {
       "startAt": "2026-12-31T00:00:00.000+08:00",
       "endAt": "2026-12-31T17:30:00.000+08:00",
       "orderCount": 10,
       "paidOrderCount": 6,
       "paidGmvCents": 168800,
       "payConversionRate": 0.6000,
       "refundedOrderCount": 1,
       "refundRate": 0.1667
     }
     ```
   - 告警摘要（M5，F5.A）：`abnormalOrderCount`、`openReconDiffCount`、`failedRefundCount`、`zeroStockProductCount`（均可选字段，随概览返回或单独摘要对象，见 Q11/Q14）。
2. 时间窗口（服务端 `Clock(Asia/Shanghai)`，返回 UTC+8 ISO 8601 带 `+08:00`）：
   - `today`：`startAt = 当日 00:00:00.000`，`endAt = 本次查询时刻`（当日 00:00 起至今）；
   - `last7Days`：`startAt = 当日 - 6 个自然日 00:00:00.000`，`endAt = 本次查询时刻`（含当日共 7 个自然日，按自然日切分而非滚动 168 小时）。
   - 数据延迟：指标由数据库实时聚合计算（无需缓存中间件）；若后续加缓存，缓存有效期不超过 5 分钟；本次实现实时计算，延迟满足 ≤5 分钟。
3. 指标口径（金额全部为整数分，禁止浮点计算与存储）：
   - `orderCount`（下单数） = 窗口内创建的订单数：`orders.created_at ∈ [startAt, endAt]`，全部状态（含 `CANCELLED`/`PENDING_PAY`）。
   - `paidOrderCount`（支付单数） = 窗口内支付成功的订单数：`orders.paid_at IS NOT NULL AND orders.paid_at ∈ [startAt, endAt]`（不因后续退款而剔除；`REFUNDED` 订单仍计入支付单数）。
   - `paidGmvCents`（支付 GMV） = 上述 `paid_at` 在窗口内的订单 `total_amount_cents` 之和（整数分 `Long`；无数据为 `0`）。
   - `payConversionRate`（支付转化率） = `paidOrderCount / orderCount`；`orderCount = 0` 时为 `0`；以数字返回（非百分号字符串），四舍五入 `HALF_UP` 保留 4 位小数（如 `0.6000`）；同时返回分子 `paidOrderCount` 与分母 `orderCount` 供核对。
   - `refundedOrderCount`（退款成功单数） = 窗口内退款成功的退款单数：`refunds.status='REFUNDED' AND refunds.refunded_at ∈ [startAt, endAt]`（同一订单多次申请仅成功记录计入；MVP 每单最多一条成功退款）。
   - `refundRate`（退款率） = `refundedOrderCount / paidOrderCount`；`paidOrderCount = 0` 时为 `0`；数字返回，`HALF_UP` 保留 4 位小数。口径按事件发生时间各自落窗（分子按退款成功时间、分母按支付时间），不要求同一订单同窗，页面 tooltip 说明口径。
   - 既有顶层 `totalSalesCents` 保持 M3 语义（`PAID/SHIPPED/COMPLETED` 订单金额之和）不变；`pendingRefundCount` 保持 `refunds.status='PENDING'` 数量；新增告警摘要口径：`abnormalOrderCount` = `orders.abnormal_flag=1` 数量；`openReconDiffCount` = `recon_diff.status='OPEN'` 数量；`failedRefundCount` = `refunds.status='REFUNDING' AND fail_reason IS NOT NULL`（若启用 `FAILED` 则再加上 `status='FAILED'`）数量；`zeroStockProductCount` = `products.status='on' AND stock=0` 数量（或全部商品 stock=0，按 Q11 确认）。
4. 前端数据概览页（Web 管理后台）：新增「当日」「近 7 日」分组指标卡片，展示订单数、支付 GMV（`formatPrice` 展示元）、支付转化率（展示层将小数转为百分比，如 `60.00%`，仅展示层运算）、退款率（同），并显示窗口时间范围/口径说明（tooltip 或副标题）；保留既有用户数/商品数/订单数/待处理退款数/总销售额卡片；告警摘要卡片或提示（异常订单、待核对差异、退款失败、库存归零）并可跳转对应标签页；提供刷新按钮，打开/刷新时拉取最新数据；错误展示与重试沿用既有模式。
5. 性能与一致性：聚合 SQL 使用窗口条件与索引（`orders.paid_at` 可加索引或复用 `idx_orders_status`/`idx_payment_paid`；`refunds.refunded_at`/`created_at` 索引；新增索引写入第 4 节）；统计不修改任何业务数据；不做跨天缓存错位（每次按请求时刻计算窗口）。

#### Scenario: 当日与近 7 日指标口径正确

- **WHEN** 运营调用 `GET /api/admin/stats`，库中存在当日创建 4 单（其中 3 单已支付、1 单待支付）、昨日创建并已支付 2 单、当日退款成功 1 单
- **THEN** `today.orderCount=4`、`today.paidOrderCount=3`、`today.paidGmvCents` 等于当日已支付订单金额之和、`today.payConversionRate=0.7500`、`today.refundedOrderCount=1`、`today.refundRate=0.3333`（4 位小数 HALF_UP）
- **AND** `last7Days` 的统计窗口覆盖今日及前 6 个自然日（包含昨日已支付 2 单），`startAt`/`endAt` 带 `+08:00`；无订单/无支付时对应比率为 `0` 且不出现除零异常

#### Scenario: 经营概览页展示格式化指标

- **WHEN** 运营打开 Web 管理后台数据概览页并刷新
- **THEN** 页面展示当日与近 7 日订单数、支付 GMV（按整数分格式化为元）、支付转化率与退款率（展示层转百分比）、窗口说明与既有概览卡片
- **AND** 接口失败时展示错误提示并可重试；数据与 `GET /api/admin/stats` 返回一致

### F5.3 每日支付对账

**验收原文**

- WHEN 每日定时任务拉取前一日微信支付账单
- THEN 系统按 transaction_id 与本地 payment 表逐笔比对金额与状态，并输出对账结果
- AND 出现「本地有单微信无单」「金额不符」「微信有单本地无单」时生成 recon_diff 记录并触发告警，禁止自动修改资金数据

**规格细则**

1. 账单网关抽象（Q12）：定义 `PayBillGateway`（`fetchTradeBill(LocalDate bizDate)` 返回解析后的账单行集合）：
   - 生产 `WechatPayBillGateway`：调用微信支付 APIv3 申请交易账单 `GET /v3/bill/tradebill?bill_date=yyyy-MM-dd&bill_type=ALL`（签名方式同 APIv3 商户认证，复用 `WxPayProperties` 凭证与 `WechatPayHttpClient`；`HttpClient` 需扩展支持 GET 方法或新增方法）；响应 `{ hash_type, hash_value, download_url }` 中的 `download_url` 为临时下载地址，下载账单文件；必须校验下载内容的哈希与 `hash_value` 一致（算法按 `hash_type`，如 SHA1），不一致视为账单获取失败并告警，不生成差异；响应/下载报文解析与字段以微信官方当前文档为准；仅取 `交易状态=SUCCESS` 且 `微信订单号`（`transaction_id`）非空的支付交易行（非 SUCCESS 的退款/撤销行不参与本期支付对账）；账单可能为空（当日无交易）需正常返回空集合。
   - 解析要求：按 CSV 表头列名解析（不依赖固定列序号）；编码以微信账单实际编码为准（实施时核对，通常为 UTF-8/带 BOM，若含 GBK 则按实际解码）；账单金额列以「元」为单位的小数/整数字符串（如 `88.00`、`299`），**必须使用 `BigDecimal` 精确解析并转换为整数分（`movePointRight(2).longValueExact()`）**，禁止 `double`/`float` 运算；取「订单金额」作为该笔支付交易金额（分）；`微信订单号` 作为 `transaction_id`，`商户订单号` 作为 `order_no` 展示；忽略空行/表头/汇总行并按微信账单文件结构识别；文件大小设上限并流式解析，避免内存溢出。
   - `MockPayBillGateway`（dev/测试，`app.pay.mock=true` 时启用）：不访问微信网络，默认依据本地 `payment` 表生成同结构账单行（使对账通过）；单元测试/验收用测试替身注入「缺失交易（本地有微信无）」「多余交易（微信有本地无）」「金额不一致」场景。
2. 对账任务 `PaymentReconService.runForDate(LocalDate bizDate)`：
   - 本地集合：`payment` 表中 `paid_at ∈ [bizDate 00:00:00.000, bizDate+1 00:00:00.000)`（Asia/Shanghai，按自然日）的记录，按 `transaction_id` 建索引（包含全部状态 `SUCCESS/REFUNDED/EXCEPTION`；`REFUNDED` 流水仍对应原支付交易存在与金额；`EXCEPTION` 本地异常流水如微信账单无对应交易，将产生 `LOCAL_ONLY` 差异，如实反映供人工核对）。
   - 微信集合：账单行按 `transaction_id` 建索引，金额取账单「订单金额」分。
   - 逐笔比对（以 `transaction_id` 为主键）：
     - 本地有、微信无 → `diff_type='LOCAL_ONLY'`，`local_amount_cents=payment.amount_cents`，`wx_amount_cents=NULL`，`order_no=payment.order_no`；
     - 微信有、本地无 → `diff_type='WX_ONLY'`，`local_amount_cents=NULL`，`wx_amount_cents=账单订单金额分`，`order_no=账单商户订单号（可空）`；
     - 双方都有但 `local_amount_cents != wx_amount_cents` → `diff_type='AMOUNT_MISMATCH'`，`local_amount_cents=payment.amount_cents`，`wx_amount_cents=账单订单金额分`，`order_no=payment.order_no`；
     - 双方都有且金额一致 → 视为一致，不写差异。
     - 状态比对口径：本地 `SUCCESS`/`REFUNDED` 对应微信支付成功（微信交易账单以支付交易为准，退款不改变原交易存在与金额）；本期仅按存在性与金额比对，不产生状态类 diff_type；`EXCEPTION` 流水按前述规则参与存在性比对。
   - **结果输出**：返回对账汇总 `{ bizDate, localCount, wechatCount, matchedCount, diffCount, localOnlyCount, wxOnlyCount, amountMismatchCount, durationMs, status }`，并写入结构化日志 `RECON_RESULT ...`；差异明细持久化至 `recon_diff`。
   - **禁止修改资金数据（验收红线）**：对账流程只读 `payment`、`orders`、`refunds` 等表，只允许插入/保留 `recon_diff` 记录；**严禁**因对账结果更新 `payment`/`orders`/`refunds`/库存/销量/用户余额等任何资金或业务数据；差异仅由人工核对处理（页面仅能标记差异状态，不改资金表）。
   - **失败处理**：账单拉取/下载/哈希校验/解析失败时，不生成任何 `recon_diff`（禁止以空账单制造虚假 `WX_ONLY`），记录结构化告警 `ALERT_RECON_FAILED`（F5.A），返回失败结果；定时任务记录日志等待人工重跑；手动触发接口返回错误（如 `502`/`503` 或 `500` + 统一错误封套，按 Q12；推荐 `502 RECON_BILL_FETCH_FAILED` 或沿用 `502` 错误码，见错误码表）。
   - **幂等与重跑（Q12）**：`recon_diff` 唯一键 `(biz_date, transaction_id, diff_type)`；同一 `biz_date` 重复执行对已存在差异不重复插入（忽略/保留既有记录与 `status`），对新出现的差异插入；已一致/已人工处理的历史差异不自动删除、不自动修改（保持审计痕迹）；账单行缺少 `transaction_id` 时跳过并告警，不写 `recon_diff`。并发/多实例执行由唯一键与只读比对保证不产生资金副作用。
3. 定时调度：`@Scheduled(cron = "${app.recon.cron:0 0 5 * * *}", zone = "Asia/Shanghai")`（默认每日 05:00，`MallApplication` 已启用 `@EnableScheduling`）执行 `PaymentReconService.runForDate(LocalDate.now(clock).minusDays(1))`（Asia/Shanghai 前一日）；单笔/单日任务异常捕获后记录 `ALERT_RECON_FAILED`，不抛出导致调度线程中断；不引入消息队列/分布式调度平台，多实例依靠幂等唯一键与只读比对保证安全（允许重复执行，不产生重复记录或资金修改）。
4. 告警：每次对账发现的新差异（或本次存在差异）触发结构化告警 `ALERT_RECON_DIFF`（F5.A），运营后台概览展示 `openReconDiffCount`。
5. 管理与后台：
   - 手动触发 `POST /api/admin/recon/run`（`ADMIN` + `Idempotency-Key`），请求体可选 `{ "bizDate": "yyyy-MM-dd" }`；缺省为昨日（Asia/Shanghai）；`bizDate` 必须为合法日期且 ≤ 昨日（当天账单未出/未完整，返回 `400 INVALID_REQUEST` + `fieldErrors.bizDate`）；返回对账汇总；同日期重复触发幂等（结果与既有差异不重复）。
   - 差异列表 `GET /api/admin/recon/diffs?bizDate=&status=&diffType=&page=&size=`（`ADMIN`，分页封套，字段 `id`、`bizDate`、`transactionId`、`orderNo`、`diffType`、`localAmountCents`、`wxAmountCents`、`status`、`createdAt`；`diffType` 仅 `LOCAL_ONLY/WX_ONLY/AMOUNT_MISMATCH`；`status` 仅 `OPEN/RESOLVED`；非法参数 `400` + `fieldErrors`）。
   - 人工核对标记 `POST /api/admin/recon/diffs/{id}/resolve`（`ADMIN` + `Idempotency-Key`）：仅将 `status` 由 `OPEN` 置为 `RESOLVED`（幂等；已 `RESOLVED` 再次调用返回 `200` 当前记录；不存在 `404`）；**不修改任何资金/订单/支付数据**；是否新增 `resolved_at` 等字段见 Q12。
   - Web 后台新增「对账差异」标签页：日期筛选（默认昨日）、差异类型/状态筛选、分页列表（金额用 `formatPrice` 展示）、「手动对账」（日期选择，默认昨日）按钮与结果提示、差异行「标记已核对」操作（仅标记，不提供改资金入口）、刷新；`OPEN` 数量在概览告警摘要展示。

#### Scenario: 每日对账识别三类差异且不修改资金数据

- **WHEN** `bizDate=2026-12-30` 本地 `payment` 存在 A（金额 `8800`，微信账单缺失）、B（金额 `8800`，微信账单 `8900`）、C（金额 `29900`，微信账单一致），微信账单存在 D（`19900`，本地无流水）
- **THEN** 对账生成 3 条 `recon_diff`：`LOCAL_ONLY`（A，`local_amount_cents=8800`）、`AMOUNT_MISMATCH`（B，`local_amount_cents=8800`、`wx_amount_cents=8900`）、`WX_ONLY`（D，`wx_amount_cents=19900`），C 不生成差异；每条差异触发 `ALERT_RECON_DIFF` 告警
- **AND** 对账前后 `payment`、`orders`、`refunds`、库存与销量完全不变；同一 `bizDate` 再次运行不产生重复 `recon_diff`，已 `RESOLVED` 记录保持；明细金额由账单「元」精确转为整数分（无浮点误差）

#### Scenario: 账单获取失败不伪造差异且可人工重跑

- **WHEN** 定时任务或运营手动触发对账时微信账单拉取/下载哈希校验/解析失败
- **THEN** 不插入任何 `recon_diff`，输出 `ALERT_RECON_FAILED` 告警，手动触发返回明确错误；已有历史差异保持不变
- **AND** 账单恢复后重新触发同一 `bizDate` 对账成功并生成/保留正确差异集合，资金数据始终未被修改

### F5.4 审计日志

**验收原文**

- WHEN 运营执行改价、上下架、库存调整、发货或退款审核
- THEN 系统记录操作人、操作对象、变更前后值与服务端时间
- AND 审计日志只追加，不提供修改与删除入口

**规格细则**

1. 表 `audit_log`（见第 4 节）：`id`、`operator_id`（操作人 `users.id`）、`action`、`target_type`、`target_id`、`before_value`（JSON）、`after_value`（JSON）、`created_at`（服务端 `Clock(Asia/Shanghai)` 时间）；`action`、`target_type`、`target_id` 与 before/after 至少记录本次变更的关键字段，禁止存储完整手机号/地址/密钥/证书/原始回调报文等敏感信息。
2. 动作枚举与记录规则（`action` / `target_type` / `target_id` / `before_value` / `after_value`）：

   | action | 触发接口/动作 | target_type | target_id | before_value 示例 | after_value 示例 | 备注 |
   |---|---|---|---|---|---|---|
   | `PRODUCT_PRICE_CHANGE` | 运营编辑商品 `PUT /api/admin/products/{id}` 且 `priceCents` 实际变化 | `PRODUCT` | `products.id` | `{"priceCents": 29900}` | `{"priceCents": 25900}` | 价格未变化不记录；与状态变化同时发生时分别记录两条 |
   | `PRODUCT_STATUS_CHANGE` | 上下架/状态变更：`POST /api/admin/products/{id}/status`；`PUT /api/admin/products/{id}` 中 `status` 实际变化；软删除 `DELETE /api/admin/products/{id}`（等价 `off`） | `PRODUCT` | `products.id` | `{"status": "on"}` | `{"status": "off"}` | 同状态幂等调用不记录；软删除 after 可附 `{"status":"off","softDeleted":true}` |
   | `STOCK_ADJUST` | 运营库存调整 `POST /api/admin/products/{id}/stock` | `PRODUCT` | `products.id` | `{"stock": 120}` | `{"stock": 140, "delta": 20, "reason": "补货"}` | `operator_id` 为当前运营；与 `stock_log` 并存；新建商品初始库存不记（见 Q13） |
   | `ORDER_SHIP` | F4.2 发货成功（首次 `PAID → SHIPPED`） | `ORDER` | `orders.id` | `{"status":"PAID"}` | `{"status":"SHIPPED","shippingCompany":"顺丰速运","shippingNo":"SF1234567890","shippedAt":"..."}` | 幂等重复发货/冲突不记录；操作人为当前运营 |
   | `REFUND_APPROVE` | F4.4/F4.5 审核通过 `POST /api/admin/refunds/{refundNo}/approve`（阶段 A） | `REFUND` | `refunds.id` | `{"status":"PENDING","refundNo":"..."}` | `{"status":"REFUNDING","refundNo":"...","orderNo":"...","reply":"..."}` | 审核通过进入退款执行；实际退款成功/失败结果在退款单字段与告警中体现（如评审要求 approve 后记录最终结果，见 Q13） |
   | `REFUND_REJECT` | F4.4 审核驳回 `POST /api/admin/refunds/{refundNo}/reject` | `REFUND` | `refunds.id` | `{"status":"PENDING","refundNo":"..."}` | `{"status":"REJECTED","refundNo":"...","orderNo":"...","rejectReason":"..."}` | 操作人为当前运营；无审核动作不记录 |

   - 所有审计写入与对应业务变更在**同一数据库事务**内完成：业务成功且实际发生变化才写，业务校验失败/状态未变/幂等重放不写；业务回滚时审计一并回滚；审计插入失败导致业务失败（不得静默丢失审计）。
   - `operator_id` 取自 `@AuthenticationPrincipal UserPrincipal.id`；服务端时间统一由 `Clock` 生成；`before_value`/`after_value` 以合法 JSON 存储（无变更字段可为 `null` 或最小 JSON，但不得为空对象误导）。
   - 不允许客户端传入操作人、时间或审计字段（未知字段 `400`）；不提供修改已生成审计记录的接口。
3. 只追加约束：
   - `AuditLogMapper` 仅提供 `insert` 与查询方法，不提供任何 `UPDATE`/`DELETE` SQL；`AuditService`/Controller 不提供修改、删除、批量清理接口；Web 后台不提供编辑/删除按钮。
   - 不提供 `PUT/PATCH/DELETE /api/admin/audit-logs/**` 路由；任何未经批准的调用返回 `404 ROUTE_NOT_FOUND` 或 `405 METHOD_NOT_ALLOWED`。
   - 生产部署说明建议应用数据库账号对 `audit_log` 仅授予 `INSERT`/`SELECT` 权限（最小权限，见实施阶段文档）；MVP 应用层保证无写改删路径。
4. 查询接口 `GET /api/admin/audit-logs?action=&targetType=&targetId=&operatorId=&from=&to=&page=&size=`（`ADMIN`，GET 无幂等键）：
   - 筛选均可选：`action`（合法动作枚举或未知返回空集？建议非法枚举 `400 INVALID_REQUEST` + `fieldErrors.action`，或允许精确匹配；推荐校验枚举）、`targetType`（`PRODUCT/ORDER/REFUND`）、`targetId`（正整数）、`operatorId`（正整数）、`from`/`to`（时间范围，按 Asia/Shanghai 解析，格式非法或 `from > to` 返回 `400` + `fieldErrors.from/to`）。
   - 分页 `page` 默认 1、`size` 默认 20（上限 50，非法 `400` + `fieldErrors`）；排序 `created_at DESC, id DESC`。
   - 响应封套 `{ "code":"OK","message":"success","data": { "items": [ { "id","operatorId","operatorName","action","targetType","targetId","beforeValue","afterValue","createdAt" } ], "total","page","size" } }`；`operatorName` 为操作人用户名/昵称（只读联表，可空但 `operator_id` 必填）。
5. Web 管理后台新增「审计日志」标签页：筛选动作/对象类型/对象 ID/操作人/时间范围、分页表格展示操作人、动作、对象类型与 ID、变更前后值（JSON 格式化可展开/折叠）、时间；只读无编辑/删除入口；空态/错误态/loading 沿用既有模式。
6. 关联：M4 发货与退款审核、M2 商品编辑/状态/库存调整均须在实施 M5 时接入本审计钩子（拆分实施顺序见 Q15）；`stock_log` 继续独立保留，不替代审计日志。

#### Scenario: 关键运营操作写入审计且同事务原子

- **WHEN** 运营修改商品价格（`29900 → 25900`）、下架商品、调整库存（`120 → 140`）、对 `PAID` 订单发货、审核通过一笔退款申请
- **THEN** 分别写入 5 条 `audit_log`：`PRODUCT_PRICE_CHANGE`、`PRODUCT_STATUS_CHANGE`、`STOCK_ADJUST`、`ORDER_SHIP`、`REFUND_APPROVE`，每条包含正确 `operator_id`、`target_type`/`target_id`、`before_value`/`after_value` 与服务端 `created_at`
- **AND** 若某次业务操作失败/校验不通过，则不产生对应审计记录；仅修改标题（未改价/未改状态）不产生价格/状态审计；相同请求幂等重放不重复写审计

#### Scenario: 审计日志只追加且可筛选查询

- **WHEN** 运营调用 `GET /api/admin/audit-logs?action=ORDER_SHIP&page=1&size=20`，并尝试调用 `PUT`/`DELETE` 审计日志路由或删除审计记录
- **THEN** 查询返回匹配的审计记录封套（含前后值与操作人），按时间倒序分页；审计 Mapper 无 update/delete 实现，无任何修改/删除接口，尝试路由不被支持
- **AND** 非 ADMIN 访问审计接口返回 `401`/`403`；非法筛选/分页参数返回 `400 INVALID_REQUEST` + `fieldErrors`

### F5.A 异常告警（In Scope 补充，无独立验收原文）

**规格细则**

1. 统一告警通道 `AlertService`：默认实现输出结构化单行日志（`ERROR` 或 `WARN` 级别，前缀 `ALERT `，键值对包含 `type`、`refundNo`/`orderNo`/`transactionId`/`productId`/`bizDate`、`code`/`reason`、金额等必要上下文；**不包含**密钥、证书、完整手机号、完整收货地址、原始敏感报文）；不接入外部告警平台（Out of Scope），生产可通过日志采集平台基于 `ALERT` 前缀配置告警规则；如需持久化告警中心见 Q14。
2. 四类告警事件：
   - **支付回调异常**（`PAYMENT_ABNORMAL`）：复用并统一 M3 既有异常点——回调验签/解密/商户不匹配（`WechatPayNotifyService`）、金额/商户不一致/本地异常流水（`PaymentConfirmationService.recordAnomaly` / `PAYMENT_MISMATCH`）、关单后迟到支付（`PAID_AFTER_CANCELLED`）、`transaction_id`/订单幂等冲突（`PAYMENT_IDEMPOTENCY_CONFLICT`/`PAYMENT_DUPLICATE_TRANSACTION`）、回调内部错误；在保留既有日志的同时通过 `AlertService` 输出统一告警（或在既有日志中补充 `ALERT type=PAYMENT_ABNORMAL`，确保可被统一检索；不改变支付回调应答与入账幂等逻辑）。
   - **对账差异**（`RECON_DIFF`）：F5.3 每个新差异/本次存在差异时输出（含 `bizDate`、`transactionId`、`orderNo`、`diffType`、本地/微信金额分、差异条数）；重跑同一日期不因已存在差异重复刷屏（按新产生差异或按日运行汇总一次，见 Q12）。
   - **退款失败**（`REFUND_FAILED`）：F4.5 阶段 B 调用失败/微信非成功状态/回调 `ABNORMAL`/`CLOSED`/配置缺失时输出（含 `refundNo`、`orderNo`、`failCode`、`failReason` 摘要）；每次失败/重试失败记录一次。
   - **库存归零**（`STOCK_ZERO`）：商品库存由 `> 0` 变为 `= 0` 时输出（覆盖下单扣减 `decreaseStock` 与运营库存调整 `adjustStock` 导致归零的场景，含 `productId`、`beforeStock`、`afterStock`、`orderNo`/`operatorId`（如适用））；库存从 0 补货后再归零可再次触发；初始库存即为 0 的新建商品是否触发见 Q14（推荐不触发或仅创建告警按评审）。
3. 后台可见性：经营概览返回告警摘要（`abnormalOrderCount`、`openReconDiffCount`、`failedRefundCount`、`zeroStockProductCount`）；后台既有「异常订单」筛选、新增「对账差异」列表、退款单失败状态筛选与商品列表低库存/售罄标记（`stock=0` 高亮）共同构成运营可见入口；告警不自动修改任何业务或资金数据（对账/退款失败均只记录与提示，由人工处理）。
4. 幂等与降噪：同一事件重复回调/重复通知按既有去重逻辑（如支付回调唯一约束、退款重复成功通知不重复告警）；`AlertService` 本身不做跨请求聚合/限流（Out of scope），但相同请求重放不应重复产生业务告警。

#### Scenario: 退款失败与库存归零触发告警

- **WHEN** 退款调用网关失败保持 `REFUNDING` 并记录失败原因；或某商品库存由 2 被下单扣减为 0（或运营调整库存为 0）
- **THEN** 系统输出 `ALERT type=REFUND_FAILED ...`（含 `refundNo`/`orderNo`/`failReason`）与 `ALERT type=STOCK_ZERO ...`（含 `productId`/`beforeStock`/`afterStock`/`orderNo` 或 `operatorId`）结构化日志，不包含敏感信息
- **AND** 经营概览/后台列表可看到 `failedRefundCount`/`zeroStockProductCount` 及对应失败退款/售罄商品；告警不修改订单、退款、支付、库存数据

---

## 4. 数据模型变更

> 金额遵循平台整数分 `*_cents` 约定；时间沿用 `DATETIME(3)` + 服务端 `Clock(Asia/Shanghai)`；以下为目标结构（"关键字段"按 M4/M5 数据模型概要映射并补齐实现必需字段），最终以实施 change 的 `schema.sql` 与生产 DDL 说明为准。

### 4.1 orders（复用 M3，无新列；M4/M5 补齐使用与索引）

| 列 | 类型/约束 | M4/M5 说明 |
|---|---|---|
| `shipping_company` | `VARCHAR(64) NULL` | M3 已预留，M4 发货写入（必填校验后去空白 ≤64） |
| `shipping_no` | `VARCHAR(64) NULL` | M3 已预留，M4 发货写入（去空白 ≤64），已发货后不可覆盖 |
| `shipped_at` | `DATETIME(3) NULL` | M3 已有，M4 发货成功写入服务端时间；用于买家/后台展示与物流判断 |
| `completed_at` | `DATETIME(3) NULL` | M3 已有，确认收货写入；M4 不改变规则 |
| `status` | `VARCHAR(32)` CHECK 7 态 | 状态机扩展：新增 `REFUNDING → PAID \| SHIPPED`（仅退款驳回回滚）；其余迁移不变（需同步 GC-12/13） |
| `refunded_at` | `DATETIME(3) NULL` | 仅退款微信确认成功后写入（不在申请/驳回/失败时写入） |

索引建议（M4 看板默认 `PAID` 倒序分页与 M5 概览统计）：新增 `KEY idx_orders_status_created (status, created_at)`；`KEY idx_orders_paid_at (paid_at)`（或按实际查询计划评估，M5 概览统计）；原 `idx_orders_status`、`idx_orders_user_created` 保留。

### 4.2 refunds（M4 改造，M3 现状基础上扩展/迁移）

**目标表结构**

| 列 | 类型/约束 | 说明 |
|---|---|---|
| `id` | `BIGINT PK AUTO_INCREMENT` | 保留 |
| `refund_no` | `VARCHAR(64) NOT NULL UNIQUE` | 保留（`REF` + 时间 + 随机，`out_refund_no` 复用） |
| `order_id` | `BIGINT NOT NULL`，FK `orders(id)` | **删除原 `uk_refunds_order` 唯一约束**，允许一单多申请历史（改为普通索引 `idx_refunds_order`） |
| `order_no` | `VARCHAR(64) NOT NULL` | 保留 |
| `user_id` | `BIGINT NOT NULL`，FK `users(id)` | 保留（申请买家） |
| `amount_cents` | `BIGINT NOT NULL CHECK (amount_cents >= 0)` | 对应概要 `amount`（分）；`= orders.total_amount_cents`（全额退款） |
| `reason` | `VARCHAR(255) NOT NULL` | 保留（去空白 1–255） |
| `description` | `VARCHAR(1000) NOT NULL DEFAULT ''` | 保留（≤1000） |
| `status` | `VARCHAR(16) NOT NULL DEFAULT 'PENDING'`，CHECK `IN ('PENDING','REFUNDING','REFUNDED','REJECTED','FAILED')` | 对应概要 `pending/approved/rejected/refunded/failed` 并补充 F4.5 `refunding`；大写约定与 `orders`/`products` 一致（见 Q1）；`approved` 语义并入 `REFUNDING`（审核通过进入执行），`FAILED` 语义见 Q2 |
| `reply` | `VARCHAR(500) NULL` | 保留：审核通过可选回复（兼容旧接口） |
| `reject_reason` | `VARCHAR(500) NULL` | 新增：驳回理由（驳回时必填 1–500） |
| `operator_id` | `BIGINT NULL`，FK `users(id)` | 新增：审核操作人（对应概要 `operator_id`） |
| `reviewed_at` | `DATETIME(3) NULL` | 新增：审核时间（**由现 `processed_at` 重命名/迁移**，API `processedAt` → `reviewedAt`） |
| `wx_refund_id` | `VARCHAR(64) NULL` | 新增：微信退款单号（`refund_id`，异步回调/查询取得） |
| `fail_reason` | `VARCHAR(255) NULL` | 新增：退款执行失败原因摘要（不含敏感信息） |
| `fail_code` | `VARCHAR(64) NULL` | 新增：失败码（HTTP 状态/微信状态/配置错误码，如 `PAY_NOT_CONFIGURED`/`ABNORMAL`/`CLOSED`） |
| `retry_count` | `INT NOT NULL DEFAULT 0` | 新增：人工/自动重试次数（便于排查与限流，见 Q2/Q8） |
| `pre_refund_order_status` | `VARCHAR(16) NULL`，CHECK `IN ('PAID','SHIPPED')` | 新增：申请前订单状态；用于退款成功是否回补库存（仅 `PAID`）与驳回回滚目标状态 |
| `refunded_at` | `DATETIME(3) NULL` | 新增：退款确认成功时间（仅微信确认 `SUCCESS` 后写入；经营概览退款率按此时间落窗） |
| `created_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)` | 保留 |
| `updated_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)` | 新增：更新时间 |
| `active_order_id` | `BIGINT GENERATED ALWAYS AS (CASE WHEN status IN ('PENDING','REFUNDING','FAILED') THEN order_id ELSE NULL END) STORED` | 新增生成列：活动退款单占位；**唯一约束 `uk_refunds_active_order (active_order_id)`**（MySQL 唯一索引允许多个 NULL，故同一订单可有多条 `REJECTED`/`REFUNDED` 历史，同时在 `PENDING/REFUNDING/FAILED` 中至多一条；见 Q1/Q4/Q9） |

索引：`UNIQUE uk_refunds_refund_no (refund_no)`、`UNIQUE uk_refunds_active_order (active_order_id)`、`KEY idx_refunds_order (order_id)`、`KEY idx_refunds_order_no (order_no)`、`KEY idx_refunds_user (user_id)`、`KEY idx_refunds_status (status)`、`KEY idx_refunds_refunded_at (refunded_at)`（M5 概览退款率）。

**迁移映射（生产手工 DDL 与 dev 重建，见 4.7）**

| M4 概要 | 现仓库 | 目标 | 迁移说明 |
|---|---|---|---|
| `refund.status` `pending/approved/rejected/refunded/failed` | `PENDING/APPROVED` | `PENDING/REFUNDING/REFUNDED/REJECTED/FAILED` | 统一大写；旧 `PENDING` 保留 `PENDING`（回填 `pre_refund_order_status`：按 `orders.shipped_at IS NULL → PAID ELSE SHIPPED`）；旧 `APPROVED` 迁移为 `REFUNDED` 且 `refunded_at = processed_at`（生产环境需人工核对历史退款是否已线下/原路退回，见 Q1/Q9） |
| `refund.amount`（分） | `amount_cents` | `amount_cents` | 保留 `*_cents` 命名 |
| `refund.reject_reason` | 无 | `reject_reason VARCHAR(500)` | 新增 |
| `refund.wx_refund_id` | 无 | `wx_refund_id VARCHAR(64)` | 新增 |
| `refund.operator_id` | 无（仅 `reply`） | `operator_id BIGINT` | 新增；历史行可为 NULL（升级后新审核必有） |
| `refund.reviewed_at` | `processed_at` | `reviewed_at` | 重命名并同步 API `processedAt → reviewedAt`（前端/小程序/E2E 同步） |
| `refund.created_at` | `created_at` | `created_at` | 保留 |
| 一单多申请 | `uk_refunds_order UNIQUE(order_id)` | 删除唯一约束，新增生成列 `active_order_id` + 唯一索引 | 见 Q1/Q4/Q9；MySQL 8 生成列语法以 8.0 版本支持为准 |
| `pre_refund_order_status`/`fail_reason`/`fail_code`/`retry_count`/`refunded_at`/`updated_at` | 无 | 新增 | 新字段；历史行 `pre_refund_order_status` 按订单 `shipped_at` 推断回填 |

### 4.3 funnel_event（新建，M5）

| 列 | 类型/约束 | 说明 |
|---|---|---|
| `id` | `BIGINT PK AUTO_INCREMENT` | 主键 |
| `event_id` | `VARCHAR(64) NOT NULL UNIQUE` | 幂等键（客户端 UUID / 服务端确定性 `${EVENT_TYPE}:{orderNo}`） |
| `user_id` | `BIGINT NOT NULL` | 买家用户 ID（服务端取登录主体/订单买家）；弱关联 `users`，不设级联外键（保留历史统计） |
| `event_type` | `VARCHAR(32) NOT NULL`，CHECK `IN ('PRODUCT_EXPOSURE','PRODUCT_VIEW','ORDER_CREATED','PAY_SUCCESS','ORDER_SHIPPED','REPURCHASE')` | 六类事件（大小写敏感） |
| `order_no` | `VARCHAR(64) NULL` | 订单号（如适用；下单/支付/发货/复购必填） |
| `product_id` | `BIGINT NULL` | 商品 ID（曝光/浏览必填；订单事件取订单明细商品） |
| `payload` | `JSON NULL` | 非敏感上下文（≤2KB，客户端上报限制；不得含 PII/密钥/token） |
| `created_at` | `DATETIME(3) NOT NULL` | 服务端时间（`Clock`，不接受客户端时间） |

索引：`UNIQUE uk_funnel_event_event_id (event_id)`、`KEY idx_funnel_user_created (user_id, created_at)`、`KEY idx_funnel_order (order_no)`、`KEY idx_funnel_type_created (event_type, created_at)`、`KEY idx_funnel_product_created (product_id, created_at)`。不设强外键（与 M2 说明「弱关联 user/order」一致）。

### 4.4 recon_diff（新建，M5）

| 列 | 类型/约束 | 说明 |
|---|---|---|
| `id` | `BIGINT PK AUTO_INCREMENT` | 主键 |
| `biz_date` | `DATE NOT NULL` | 对账业务日期（Asia/Shanghai 自然日，对应账单 `bill_date`） |
| `transaction_id` | `VARCHAR(64) NOT NULL` | 微信支付交易号（比对主键之一） |
| `order_no` | `VARCHAR(64) NULL` | 订单号（本地流水/账单商户订单号，可空） |
| `diff_type` | `VARCHAR(24) NOT NULL`，CHECK `IN ('LOCAL_ONLY','WX_ONLY','AMOUNT_MISMATCH')` | 本地有单微信无单 / 微信有单本地无单 / 金额不符 |
| `local_amount_cents` | `BIGINT NULL`，CHECK (`local_amount_cents IS NULL OR local_amount_cents >= 0`) | 本地 `payment.amount_cents`；`WX_ONLY` 为 NULL |
| `wx_amount_cents` | `BIGINT NULL`，CHECK (`wx_amount_cents IS NULL OR wx_amount_cents >= 0`) | 微信账单订单金额（元精确转分）；`LOCAL_ONLY` 为 NULL |
| `status` | `VARCHAR(16) NOT NULL DEFAULT 'OPEN'`，CHECK `IN ('OPEN','RESOLVED')` | `OPEN` 待人工核对 / `RESOLVED` 已人工核对（仅标记，不改资金数据） |
| `created_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)` | 首次发现时间 |
| `updated_at` | `DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)` | 更新时间（可选但推荐，便于核对标记审计） |

索引：`UNIQUE uk_recon_diff (biz_date, transaction_id, diff_type)`（重跑幂等）、`KEY idx_recon_biz_status (biz_date, status)`、`KEY idx_recon_order (order_no)`、`KEY idx_recon_tx (transaction_id)`。仅记录差异，不对 `payment`/`orders`/`refunds` 建立写关联。

### 4.5 audit_log（新建，M5）

| 列 | 类型/约束 | 说明 |
|---|---|---|
| `id` | `BIGINT PK AUTO_INCREMENT` | 主键 |
| `operator_id` | `BIGINT NOT NULL`，FK `users(id)` | 操作人（运营 `ADMIN` 账号；逻辑删除不会物理删用户，外键保护审计完整性） |
| `action` | `VARCHAR(64) NOT NULL` | 动作枚举：`PRODUCT_PRICE_CHANGE`、`PRODUCT_STATUS_CHANGE`、`STOCK_ADJUST`、`ORDER_SHIP`、`REFUND_APPROVE`、`REFUND_REJECT`（CHECK 或应用层校验，实施时可加 CHECK 约束） |
| `target_type` | `VARCHAR(32) NOT NULL`，CHECK `IN ('PRODUCT','ORDER','REFUND')` | 操作对象类型 |
| `target_id` | `BIGINT NOT NULL` | 操作对象主键（`products.id`/`orders.id`/`refunds.id`） |
| `before_value` | `JSON NULL` | 变更前关键字段 JSON（不含敏感信息） |
| `after_value` | `JSON NULL` | 变更后关键字段 JSON（不含敏感信息） |
| `created_at` | `DATETIME(3) NOT NULL` | 服务端时间（`Clock`） |

索引：`KEY idx_audit_created (created_at)`、`KEY idx_audit_target (target_type, target_id)`、`KEY idx_audit_operator (operator_id)`、`KEY idx_audit_action (action)`。`audit_log` 只追加：应用层无 UPDATE/DELETE 实现，无修改/删除 API。

### 4.6 实体关系

- `user 1 : N order`；`order 1 : N refund`（M4 起一单多申请，历史保留；同时仅一条 `PENDING/REFUNDING/FAILED` 活动退款单，由 `uk_refunds_active_order` 保证）；`refund N : 1 operator(user)`（`operator_id` 可空，新审核必填）；`refund 1 : 1 payment`（通过 `order_no` 关联，退款成功联动 `payment.status=REFUNDED`）。
- `funnel_event` 通过 `user_id` / `order_no` / `product_id` 弱关联 `users` / `orders` / `products`，不设外键；`recon_diff` 通过 `order_no`/`transaction_id` 弱关联 `orders`/`payment`；`audit_log` 独立（`operator_id` 关联 `users`，`target_type + target_id` 弱指向业务对象）。

### 4.7 生产 DDL 与回填说明（实施时同步 `schema.sql` 与 README）

- dev 环境由 `schema.sql` 的 `CREATE TABLE IF NOT EXISTS` 与迁移语句维护，开发库重置后自动建表（重置前确认无保留数据；旧 `mall_dev` 兼容策略见 README）。
- 生产环境（`spring.sql.init.mode: never`，需手工执行，实施 change 的 README 给出完整可执行 SQL 与回滚注意事项）：
  1. `refunds`：删除 `uk_refunds_order`；新增 `reject_reason`、`operator_id`、`wx_refund_id`、`fail_reason`、`fail_code`、`retry_count`、`pre_refund_order_status`、`refunded_at`、`updated_at`、生成列 `active_order_id` 与唯一索引 `uk_refunds_active_order`；`CHANGE COLUMN processed_at reviewed_at DATETIME(3) NULL`；更新 CHECK 与状态数据迁移（旧 `APPROVED → REFUNDED`、回填 `refunded_at`/`pre_refund_order_status`/`updated_at`）；旧数据核对说明（历史 `APPROVED` 未实际调用微信退款，生产升级需人工核对已退款交易）。
  2. `orders`：无需新列（`shipping_company`/`shipping_no`/`shipped_at`/`completed_at` 已存在）；按需增加 `idx_orders_status_created`、`idx_orders_paid_at` 索引；无关订单状态机扩展以应用层 + CHECK 同步（CHECK 仍为 7 态，无需改枚举）。
  3. 新建 `funnel_event`、`recon_diff`、`audit_log`（定义见 4.3～4.5，含唯一键/索引/CHECK/外键）。
  4. 生产新增环境变量：`WXPAY_REFUND_NOTIFY_URL`（真实微信退款回调地址，HTTPS；未配置真实模式退款失败保持 `REFUNDING` 并告警）；可选 `app.pay.wxpay.refund-url`、`refund-query-url`、`app.recon.cron`、`app.pay.mock-refund-failure`（仅 dev）。
  5. 权限建议：应用数据库账号对 `audit_log` 仅授予 `INSERT`/`SELECT`；`recon_diff` 仅需 `SELECT`/`INSERT`/`UPDATE(status)`（不授予删除权限）。

---

## 5. API 摘要（M4/M5 新增与变更）

| 方法 | 路径 | 认证/幂等 | 说明 |
|---|---|---|---|
| `GET` | `/api/admin/orders`（变更） | ADMIN | F4.1 后台订单看板：`status` 缺省 `PAID`（`ALL` 全部）、`abnormal`、`page`/`size`（默认 1/20、上限 50）；按 `createdAt DESC, id DESC` 分页；返回封套 `{code,message,data:{items,total,page,size}}`；`receiverPhone` 脱敏；金额整数分 |
| `GET` | `/api/admin/orders/{orderNo}`（新增） | ADMIN | F4.1 订单详情：返回 `OrderResponse`；不存在 `404 NOT_FOUND` |
| `POST` | `/api/admin/orders/{orderNo}/ship`（变更） | ADMIN + `Idempotency-Key` | F4.2 发货：请求体 `{shippingCompany, shippingNo}`（均 1–64 非空白、未知字段 400）；`PAID → SHIPPED` 写 `shipping_company`/`shipping_no`/`shipped_at`；相同物流重复提交幂等 `200` 不覆盖，不同物流或非 PAID `409 INVALID_STATE_TRANSITION` |
| `GET` | `/api/orders`、`GET /api/orders/{orderNo}`（变更） | 登录买家 | F4.3 仅本人订单与物流字段；详情不存在 `404`、他人订单 `403 FORBIDDEN` 且不泄露任何信息 |
| `POST` | `/api/orders/{orderNo}/pay`、`/cancel`、`/confirm`、`/refunds`（变更归属） | 登录买家 + `Idempotency-Key` | F4.3/F4.4 对他人订单统一 `403 FORBIDDEN`（不存在 `404`）；业务规则保持 |
| `POST` | `/api/orders/{orderNo}/refunds`（变更） | 登录买家 + `Idempotency-Key` | F4.4 申请退款：仅 `PAID`/`SHIPPED`；`201 RefundResponse`（`PENDING`，记录 `preRefundOrderStatus`）；订单进入 `REFUNDING`；活动退款唯一冲突 `409 INVALID_STATE_TRANSITION`；驳回后可重新申请、历史保留 |
| `GET` | `/api/refunds/mine`（变更） | 登录买家 | 本人退款历史，支持可选 `orderNo` 过滤；返回新增字段 `status`（5 态）、`rejectReason`、`reviewedAt`、`failReason`、`refundedAt` 等 |
| `GET` | `/api/admin/refunds`（变更） | ADMIN | 状态筛选扩展为 `PENDING/REFUNDING/REFUNDED/REJECTED/FAILED`，新增 `orderNo` 精确过滤；返回新增字段 |
| `POST` | `/api/admin/refunds/{refundNo}/approve`（变更） | ADMIN + `Idempotency-Key` | F4.4/F4.5 审核通过：仅 `PENDING`；可选 `{reply?}`；进入 `REFUNDING` 并调用微信退款（mock 同步成功）；返回 `200 RefundResponse`（`REFUNDED`/`REFUNDING`/`FAILED`，失败含 `failReason`/`failCode`，不返回 5xx 掩盖已受理） |
| `POST` | `/api/admin/refunds/{refundNo}/reject`（新增） | ADMIN + `Idempotency-Key` | F4.4 驳回：请求体 `{rejectReason}` 必填 1–500；仅 `PENDING`；退款单 `REJECTED`、订单回滚 `REFUNDING → preRefundOrderStatus`；不改库存/支付/微信；`200 RefundResponse` |
| `POST` | `/api/admin/refunds/{refundNo}/retry`（新增） | ADMIN + `Idempotency-Key` | F4.5 人工重试：仅 `REFUNDING` 且存在失败原因（或按 Q2 的 `FAILED`）；先查询/再提交同一 `outRefundNo=refundNo`；成功按终结逻辑更新（仅 PAID 回补库存），失败仍保持 `REFUNDING` 并更新原因；`200 RefundResponse` |
| `POST` | `/api/refunds/wechat/notify`（新增，公开） | 匿名（微信验签，无 Bearer、无 `Idempotency-Key`） | F4.5 微信退款结果通知：验签 + AES-256-GCM 解密 + 商户/应用/订单/退款单/金额校验；`REFUND.SUCCESS` 幂等终结，`ABNORMAL`/`CLOSED` 保持 `REFUNDING` 记录失败原因并告警；应答 `200 {code:"SUCCESS",message:"成功"}` / `401 FAIL` / `500 FAIL` |
| `POST` | `/api/funnel-events`（新增） | 登录买家 + `Idempotency-Key` | F5.1 客户端上报 `{eventId, eventType, productId, payload?}`；仅允许 `PRODUCT_EXPOSURE`/`PRODUCT_VIEW`；`event_id` 唯一幂等（首次 `201`，重复 `200`）；服务端写 `user_id`/`created_at` |
| `GET` | `/api/admin/funnel-events`（新增） | ADMIN | F5.1 事件查询/串联：`userId`/`orderNo`/`eventType` 筛选 + 分页封套；按时间正序展示轨迹 |
| `GET` | `/api/admin/stats`（变更） | ADMIN | F5.2 保留原字段，新增 `today`/`last7Days` 指标对象与告警摘要（`abnormalOrderCount`/`openReconDiffCount`/`failedRefundCount`/`zeroStockProductCount`）；实时聚合，延迟 ≤5 分钟 |
| `POST` | `/api/admin/recon/run`（新增） | ADMIN + `Idempotency-Key` | F5.3 手动触发对账：可选 `{bizDate}`（默认昨日，≤昨日，非法 `400` + `fieldErrors.bizDate`）；返回对账汇总；同日期幂等；禁止改资金数据 |
| `GET` | `/api/admin/recon/diffs`（新增） | ADMIN | F5.3 差异列表：`bizDate`/`status`/`diffType`/`page`/`size` 筛选分页封套；字段 `id`、`bizDate`、`transactionId`、`orderNo`、`diffType`、`localAmountCents`、`wxAmountCents`、`status`、`createdAt` |
| `POST` | `/api/admin/recon/diffs/{id}/resolve`（新增） | ADMIN + `Idempotency-Key` | F5.3 人工标记已核对：`OPEN → RESOLVED`（幂等），不改任何资金/业务数据 |
| `GET` | `/api/admin/audit-logs`（新增） | ADMIN | F5.4 审计查询：`action`/`targetType`/`targetId`/`operatorId`/`from`/`to`/`page`/`size` 筛选分页封套；只读，无修改/删除接口 |
| `GET` | `/api/admin/orders?abnormal=true`、`/api/admin/payments` 等既有接口 | ADMIN | 保留；作为告警/异常订单人工核对入口（`payment.status=EXCEPTION`、`orders.abnormal_flag=1`） |

**错误码与错误契约（M4/M5 涉及）**

- 沿用统一错误响应 `{ "error": { "code", "message", "fieldErrors"? } }` 与既有错误码：`INVALID_REQUEST`、`UNAUTHENTICATED`、`FORBIDDEN`、`NOT_FOUND`、`INVALID_STATE_TRANSITION`、`IDEMPOTENCY_KEY_REQUIRED`、`INVALID_IDEMPOTENCY_KEY`、`IDEMPOTENCY_KEY_REUSED`、`IDEMPOTENCY_IN_PROGRESS`、`INTERNAL_ERROR`、`PAY_NOT_CONFIGURED`（微信配置缺失，退款失败时记录为 `fail_code` 而非直接 5xx）、`PAY_GATEWAY_ERROR`（支付网关，M4 退款网关失败按 F4.5 以 `fail_reason`/`fail_code` 记录，不抛 5xx 掩盖已受理审核）。
- M4/M5 新增业务错误码（建议）：
  - `502 RECON_BILL_FETCH_FAILED`：对账账单拉取/下载/哈希校验/解析失败（手动触发返回；定时任务记录告警）；备选 `503 RECON_BILL_NOT_READY`（账单未生成时）见 Q12；
  - 退款接口的微信失败不新增错误码，使用退款单 `fail_code`/`fail_reason` + `200 REFUNDING` 响应；如评审选择 approve 失败返回 `502`，则使用 `502 REFUND_GATEWAY_ERROR` 并在响应前已持久化 `REFUNDING`/失败原因（见 Q8）。
- 微信回调应答体继续使用微信规范 `{ "code": "SUCCESS"|"FAIL", "message": "..." }`（支付回调与退款回调一致，不返回应用错误封套）。
- 字段级错误键：
  - 发货：`shippingCompany`、`shippingNo`；
  - 退款驳回：`rejectReason`；退款申请：`reason`、`description`；
  - 订单看板/分页：`status`、`page`、`size`、`abnormal`；
  - 漏斗上报：`eventId`、`eventType`、`productId`、`payload`；
  - 对账：`bizDate`、`status`、`diffType`、`page`、`size`；
  - 审计查询：`action`、`targetType`、`targetId`、`operatorId`、`from`、`to`、`page`、`size`；
  - 非法状态/不可重试/活动退款冲突统一 `409 INVALID_STATE_TRANSITION` 并给出中文 `message`（不新增大量细碎错误码，见 Q1/Q2/Q4）。

---

## 6. 现状差距（基于当前仓库实现）

| 能力 | 现状 | M4/M5 目标/差距 |
|---|---|---|
| 后台订单看板 | `GET /api/admin/orders?status=&abnormal=` 返回全量数组，无分页、无缺省 `PAID`、无订单详情端点；`AdminView.vue` 订单标签页支持状态/异常筛选与列表，无分页器、无详情展开、发货仅确认弹窗 | 分页封套 + 默认 `PAID` + `page`/`size` + 倒序；新增详情端点与后台详情展示/分页器/默认筛选；同步 E2E 与单测（Q5） |
| 发货 | `POST /api/admin/orders/{orderNo}/ship` 无请求体，只做 `markShipped`（写 `shipped_at`），不写 `shipping_company`/`shipping_no`；非 `PAID` 一律 `409`，重复发货不幂等；后台无物流录入弹窗；小程序仅显示 `shippedAt` 时间行，不展示物流公司/运单号 | 新增请求体校验、写入物流字段、相同物流重复幂等 `200`/不同 `409`、审计与漏斗事件；后台发货弹窗；小程序物流展示（F4.2、Q6） |
| 买家订单查询 | `OrderMapper.findByOrderNoAndUser` 对不存在与非本人都返回 `null` → `404`；子资源（pay/cancel/confirm/refunds）同样 `404`；列表仅本人；`OrderResponse` 已含物流字段但小程序未展示完整物流 | 区分 `404`（不存在）与 `403`（他人订单）且不泄露字段；扩展子资源归属校验；小程序物流与退款记录展示（F4.3、Q7） |
| 退款申请与审核 | `refunds` 表仅 `PENDING/APPROVED`、`UNIQUE(order_id)` 每单仅一笔、无驳回接口与 `reject_reason`/`operator_id`/`reviewed_at`/`wx_refund_id`/`fail_reason`/`pre_refund_order_status`/`refunded_at`；`RefundProcessRequest` 仅 `reply`；`approve` 直接本地 `markApproved` + 订单 `REFUNDED` + 补库存（对所有申请前状态一律补，含 `SHIPPED`）+ `payment=REFUNDED`；无微信退款调用/回调；后台退款页仅「同意退款」；小程序退款仅展示 `reply/processedAt` | 状态机扩展为 5 态，支持驳回（必填理由）+ 订单回滚 + 重新申请 + 一单多申请历史 + 活动唯一生成列；`approve` 接入微信退款执行与失败重试；仅 `PAID` 回补库存；新增字段与响应/后台/小程序/单测/E2E/GC 文档同步（F4.4/F4.5、Q1～Q4、Q8、Q9） |
| 微信退款执行 | 无 `RefundGateway`、无微信退款 API/查询/通知、无 `WXPAY_REFUND_NOTIFY_URL`、无 mock 退款网关；M3 Q7 明确未接退款 API | 新增 `RefundGateway`/`WechatRefundGateway`/`MockRefundGateway`、配置、退款回调公开端点与安全放行、人工重试、失败告警与幂等终结；单测替身覆盖失败/处理中/验签/幂等（F4.5、Q8、Q2） |
| 漏斗埋点 | 无 `funnel_event` 表/接口/服务；M2 明确埋点归后续模块；小程序首页/详情无埋点上报；服务端下单/支付/发货无事件写入 | 新建表/服务/上报/查询接口；服务端同事务写 `ORDER_CREATED`/`PAY_SUCCESS`/`ORDER_SHIPPED`/`REPURCHASE`；小程序上报曝光/浏览；复购判定；幂等去重（F5.1、Q10） |
| 经营概览 | `GET /api/admin/stats` 仅 `userCount`/`productCount`/`orderCount`/`pendingRefundCount`/`totalSalesCents`；`AdminView.vue` 数据概览仅 5 张统计卡；无窗口/ GMV/转化率/退款率/告警摘要 | 扩展 `stats` 新增当日/近 7 日指标对象与告警摘要；实时聚合 SQL；后台新增指标卡与入口/tooltip；单测覆盖口径与边界（F5.2、Q11） |
| 每日支付对账 | 无账单网关、无对账任务/调度、无 `recon_diff` 表与后台页面；支付异常仅日志 | 新增 `PayBillGateway`（微信 APIv3 账单 + mock）、解析元→分精确转换、定时/手动对账、三类差异落库/告警/重跑幂等/禁止改资金、人工标记与后台页签（F5.3、Q12） |
| 审计日志 | 无 `audit_log`；商品编辑/状态/库存调整、发货、退款审核均无操作审计（仅 `stock_log` 覆盖库存流水） | 新建 `audit_log` 与只追加写入/查询；接入 6 类动作钩子（同事务）；后台审计页签只读；无改删入口（F5.4、Q13） |
| 异常告警 | 仅 `PaymentConfirmationService`/`WechatPayNotifyService` 中 `log.error/warn`，无统一告警通道；退款失败/库存归零/对账差异无告警 | 新增 `AlertService` 结构化告警日志（支付回调异常/对账差异/退款失败/库存归零）与后台告警摘要/列表可见；不改资金数据（F5.A、Q14） |
| 测试与文档 | 现有 `RefundServiceTest` 断言 `APPROVED`、一律补库存、依赖旧构造器；E2E 依赖旧发货/退款/订单列表数组与 `processedAt`；`AdminStatsResponse` 仅 5 字段；README/GC 文档为 M3 口径 | M4/M5 实施时同步改造后端单测/契约测试/OpenApiConfigTest/AuthStateGateFilterTest、前端 `AdminView.vue`/`types`/`api`、小程序页面与 `format`、E2E、`README.md`、GC-12/13/17/18 与生产 DDL 说明；全部验证后清理 dev 数据 |

---

## 7. 验收映射与测试计划

| 编号 | 场景 | 验证方式 |
|---|---|---|
| TC-M4-01 | 后台看板默认 `PAID`、倒序分页、脱敏、`ALL`/异常筛选、非法参数 | `OrderServiceTest`/`AdminServiceTest` + 接口冒烟 |
| TC-M4-02 | 订单详情端点存在/不存在/权限（401/403/404） | 单测 + 冒烟 |
| TC-M4-03 | 发货成功写 `shippingCompany`/`shippingNo`/`shippedAt`/状态，买家可见 | `OrderServiceTest` + 冒烟 |
| TC-M4-04 | 发货参数校验（缺失/空白/超长/未知字段）、非 `PAID` 409、相同物流幂等 200、不同物流 409 不覆盖、并发幂等 | `OrderServiceTest`（含并发/条件更新 0 行）+ 冒烟 |
| TC-M4-05 | 发货幂等键重放与 `IdempotencyFilter` 兼容 | 现有 `IdempotencyFilterTest` + 冒烟 |
| TC-M4-06 | 买家列表仅本人、详情返回本人完整信息与物流字段 | `OrderServiceTest` + 冒烟 |
| TC-M4-07 | 他人订单详情/子资源返回 403 且响应体无任何订单字段；不存在 404；匿名 401 | `OrderServiceTest` + 契约断言 + 冒烟 |
| TC-M4-08 | 退款申请（PAID/SHIPPED）成功建单/订单 `REFUNDING`/记录 `preRefundOrderStatus`；非法状态/重复活动申请 409；并发仅一条活动退款 | `RefundServiceTest` + 冒烟 |
| TC-M4-09 | 退款驳回写理由/状态 `REJECTED`/订单回滚/可重新申请/历史保留/活动唯一生成列 | `RefundServiceTest` + 冒烟 + mysql 唯一约束验证 |
| TC-M4-10 | 审核通过（mock 成功，PAID）→ 退款 `REFUNDED`/订单 `REFUNDED`/`payment` `REFUNDED`/库存回补与 `stock_log` 仅一次 | `RefundServiceTest` + `RefundExecutionServiceTest` + 冒烟 |
| TC-M4-11 | SHIPPED 订单退款成功不回补库存、不写 `stock_log` | 单测 + 冒烟 |
| TC-M4-12 | 网关失败（超时/5xx/非法响应/ABNORMAL/CLOSED/配置缺失）→ 保持 `REFUNDING` + `fail_reason`/`fail_code` + 告警，订单/库存/payment 不变、不置 `REFUNDED` | 网关替身单测 + 冒烟（mock 失败钩子） |
| TC-M4-13 | 人工重试（先查询/再提交同 `outRefundNo`）成功终结；重复重试/重复成功通知不二次回补；`FAILED` 语义按 Q2 | `RefundExecutionServiceTest` + 回调/重试单测 + 冒烟 |
| TC-M4-14 | 退款回调验签/时间戳/解密/商户/订单/退款单/金额校验与 200/401/500 应答；幂等/乱序 | `WechatRefundNotifyServiceTest`（固定测试密钥/证书/密文） |
| TC-M4-15 | 后台退款页（同意/驳回/重试/新字段/失败原因）与小程序物流/退款展示；GC-12/13/17、E2E 同步 | `frontend npm run build` + 手动/更新后的 E2E（按纪律不自动执行浏览器 E2E）+ 文档核对 |
| TC-M4-16 | `schema.sql` 迁移/生成列/索引、生产 DDL 文档、退款回调公开路径安全放行、OpenAPI 标注（无 Bearer/幂等键）、README 一致 | `mvn test`（含 `OpenApiConfigTest`/`AuthStateGateFilterTest` 新增用例）+ `/v3/api-docs` 冒烟 + `npm run check` |
| TC-M5-01 | 客户端曝光/浏览上报（登录、仅两类型、`user_id` 服务端取、重复 `eventId` 幂等 201/200、非法 productId/eventType/payload 400） | `FunnelEventServiceTest` + 冒烟 |
| TC-M5-02 | 服务端事件同事务（下单/支付成功/发货/复购）、失败回滚不落事件、确定性 `event_id` 去重、复购口径（首单无/二单有/重复回调不重复） | `FunnelEventServiceTest` + `OrderServiceTest`/`PaymentConfirmationServiceTest` 扩展 + 冒烟 |
| TC-M5-03 | 事件按 `userId`/`orderNo` 串联与分页封套、权限 | 单测 + 冒烟 |
| TC-M5-04 | 经营概览当日/近 7 日指标、窗口边界（自然日）、GMV、转化率、退款率、分母 0、4 位小数、告警摘要 | `AdminOverviewServiceTest`（固定 Clock）+ 冒烟 |
| TC-M5-05 | 后台概览指标卡展示/格式化/窗口说明/错误重试 | `frontend npm run build` + 手动/更新后的 E2E 清单 |
| TC-M5-06 | 对账三类差异与一致、账单金额元→分精确解析（BigDecimal）、空账单 | `PaymentBillParserTest`（固定 CSV 样例）+ `PaymentReconServiceTest` + 冒烟（mock 账单替身） |
| TC-M5-07 | 对账不修改资金数据、唯一键重跑幂等、人工 resolve 仅改差异状态、拉取/哈希失败告警且不产生差异 | `PaymentReconServiceTest` + mysql 验证 + 冒烟 |
| TC-M5-08 | 定时任务配置与手动触发（默认昨日、日期校验、ADMIN/幂等键、重复触发幂等） | `PaymentReconSchedulerTest`/服务单测 + 冒烟 |
| TC-M5-09 | 审计钩子（改价/上下架/库存调整/发货/退款审核）记录正确且同事务原子、无变化不记、幂等不重复 | `AuditServiceTest` + 各既有服务测试扩展 + 冒烟 |
| TC-M5-10 | 审计只追加（无 update/delete Mapper/接口/按钮）与查询筛选/分页/权限 | 单测 + 代码检索 + 冒烟 |
| TC-M5-11 | 统一告警（支付回调异常/对账差异/退款失败/库存归零）结构化日志字段与概览告警摘要；不含敏感信息 | `AlertServiceTest`（捕获日志或替身）+ 触发场景冒烟 + 日志检查 |
| TC-M5-12 | 后台新增标签页（对账差异/审计日志/告警摘要）与小程序埋点不阻断 UI；OpenAPI 标注、README/GC 文档一致；`mvn test`/`frontend build`/`npm run check`/冒烟/数据清理 | 全量门禁 + 文档核对 |

> 持久验证纪律：`mvn test`、`frontend npm run build`、根 `npm run check`、MySQL/curl 冒烟为门禁；浏览器 E2E 仅在用户明确要求时执行（不自动运行）。无真实微信支付商户号/沙箱环境时，微信退款/账单以 `RefundGateway`/`PayBillGateway` 测试替身与 dev mock 模式验收，并在 change 的 `design.md` 记录替代验证；dev 冒烟后清理测试买家/订单/退款/事件/审计/对账记录，恢复干净种子数据（1 运营账号/8 分类/20 商品）。

---

## 8. 未决问题（Q1～Q15，批准时确认；含推荐默认方案）

| 编号 | 问题 | 推荐方案 | 备选 / 影响 |
|---|---|---|---|
| Q1 | 退款状态枚举、大小写与历史数据迁移（M4 概要小写 `pending/approved/rejected/refunded/failed`，F4.5 又要求 `refunding`；现仓库为 `PENDING/APPROVED`） | 统一大写五态 `PENDING`（待审核）/ `REFUNDING`（审核通过、退款执行中，可重试）/ `REFUNDED`（微信确认成功）/ `REJECTED`（已驳回）/ `FAILED`（微信明确终态/人工确认，按 Q2 是否启用）；`approved` 语义并入 `REFUNDING`；旧 `PENDING` 保留并回填 `pre_refund_order_status`（`shipped_at IS NULL → PAID`，否则 `SHIPPED`）；旧 `APPROVED` 迁移为 `REFUNDED` 并 `refunded_at = reviewed_at`，生产升级文档注明「历史 APPROVED 未真实调用微信退款，需人工核对」；删除 `uk_refunds_order`，活动唯一约束用生成列 `active_order_id`（`status IN ('PENDING','REFUNDING','FAILED')`）唯一索引（MySQL 8 生成列允许多 NULL） | 备选 A：改为小写状态值以字面对齐概要——需同步改造实体/Mapper/前端/小程序/测试/E2E/GC 与错误提示，且与 orders/products 大写风格不一致；备选 B：保留 `APPROVED` 作为终态之一——无法清晰表达「审核通过但微信退款失败仍在处理中」，与 F4.5 失败保持 `refunding` 冲突；备选 C：活动唯一性仅靠应用层/行锁——并发下可能产生双活动退款单，不推荐；旧 `APPROVED` 也可保留为历史终态别名，但增加前后端分支 |
| Q2 | 退款失败/异常状态与人工重试语义（F4.5 要求失败保持 `refunding` 并记录原因、支持人工重试；概要又列出 `failed`） | 主路径严格按 F4.5：所有网关调用失败/超时/5xx/响应非法/配置缺失/微信返回 `ABNORMAL`/`CLOSED` 均保持 `REFUNDING` + `fail_reason`/`fail_code`/`wx_refund_id`（如有）并告警，支持 `POST /api/admin/refunds/{refundNo}/retry`；重试优先查询微信退款状态（若已 `SUCCESS` 直接终结，避免重复提交），否则以同一 `out_refund_no=refund_no` 重提（微信幂等）；未获 `SUCCESS` 绝不置 `REFUNDED`/回补库存/改 `payment`；`FAILED` 仅预留在 schema 与 active 约束中，本期不自动进入（若评审要求启用：仅微信 `CLOSED` 或明确业务拒绝时置 `FAILED`，记录原因，仍可人工重试/线下处理，占用活动名额）；`approve` 失败返回 `200 RefundResponse`（`status=REFUNDING` + `failReason`）而非 `5xx`，避免前端误判审核未生效 | 备选 A：失败即置 `FAILED` 并要求重新发起新退款单——与 F4.5「保持 refunding」不一致且重试需新 `refund_no`（微信侧需确认是否允许新单，存在重复退款风险）；备选 B：`approve` 失败返回 `502` + 已持久化 `REFUNDING`——语义更符合网关错误，但客户端需特殊处理「审核已生效」且幂等重放会返回首次 502，不推荐；备选 C：增加定时任务自动查询/重试 `PROCESSING`/失败单（本规格列为可选优化，建议后续迭代或作为轻量补偿任务由评审追加，避免扩大范围） |
| Q3 | 退款成功回补库存口径（现实现一律回补，M4 要求「若为 PAID 状态则回补库存」） | 以申请前订单状态 `pre_refund_order_status` 判定：申请前为 `PAID`（未发货）→ 退款成功时回补库存并写 `stock_log`（`reason=REFUND_APPROVED:{refundNo}`、`operator_id=NULL`）；申请前为 `SHIPPED`（已发货）→ 不回补库存、不写 `stock_log`；驳回不涉及库存；同步修订 GC-13/M3 文档/后端单测/E2E（`SHIPPED` 退款不再回补库存）；历史 `PENDING`/`REFUNDING` 数据按 `orders.shipped_at IS NULL → PAID` 否则 `SHIPPED` 回填；回补仅一次由 `refund REFUNDING→REFUNDED` 条件更新保证 | 备选 A：维持一律回补——与 F4.5 明确要求的「若为 PAID 状态」矛盾，且已发货退款回补库存会造成库存虚增；备选 B：增加 `restock_required` 布尔列替代/补充 `pre_refund_order_status`——可行但冗余，驳回回滚仍需目标订单状态，故推荐 `pre_refund_order_status` |
| Q4 | 退款驳回与订单状态机扩展（D8 明确未提供驳回接口、G-G 仅单向推进） | 新增 `POST /api/admin/refunds/{refundNo}/reject`（驳回理由必填 1–500），仅 `PENDING` 可驳回；退款单 `REJECTED`，订单条件更新 `REFUNDING → pre_refund_order_status`（`PAID` 或 `SHIPPED`）回滚；状态机扩展 `REFUNDING → PAID \| SHIPPED`（仅驳回回滚，其他迁移仍单向）；驳回后买家可重新申请、一单多申请历史保留；活动唯一由生成列 + 服务校验 + 唯一冲突转 409 三重保障；修订 GC-12/GC-13/GC-17/GC-18 与平台 D8 文档 | 备选 A：不扩展订单状态而新增 `REFUND_REJECTED` 订单状态——引入第 8 个订单状态，偏离平台 7 态与前端/小程序状态映射，不推荐；备选 B：驳回后订单保持 `REFUNDING` 仅允许买家再次申请覆盖旧单——订单长期滞留退款中且无法发货/确认收货，违反 F4.4 驳回后可重新申请与正常交易的预期；备选 C：仅支持一次驳回后不可再申请——直接违反 F4.4「驳回后买家可重新发起申请」 |
| Q5 | 后台订单看板分页封套、缺省 `PAID` 与详情接口（破坏性变更） | `GET /api/admin/orders` 改为封套 `{code:"OK",message:"success",data:{items,total,page,size}}`（沿用 posts 模块 `BaseResponse`/`PageResponse`），`status` 缺省 `PAID`、`ALL` 查全部，`page`/`size` 默认 1/20、上限 50，倒序 `created_at DESC, id DESC`；新增 `GET /api/admin/orders/{orderNo}` 详情；同 change 更新 `AdminView.vue`（默认筛选 `PAID`、分页器、详情/物流展示）、后端测试、E2E、README/OpenAPI | 备选 A：API 保持返回数组、仅前端默认筛选 `PAID` 与前端分页——改动小但与 F4.1「按创建时间倒序分页」及海量数据不符，无法得到 `total`；备选 B：新增 `/api/admin/orders/page` 分页端点并保留旧接口——维护两套接口、文档复杂，不推荐；备选 C：缺省不传 `status` 返回全部、仅前端默认 `PAID`——与 F4.1「默认筛选条件为 PAID」在系统层面不一致；若评审重视现有 E2E 兼容性，可考虑接口缺省 `ALL` + 前端缺省 `PAID`，但需明确记录偏差 |
| Q6 | 发货请求体、校验与幂等语义 | `POST /api/admin/orders/{orderNo}/ship` 请求体 `{shippingCompany, shippingNo}`，均必填去空白 1–64，未知字段 400 + `fieldErrors`；`PAID → SHIPPED` 条件更新写三字段；相同物流重复提交返回 `200` 当前订单不覆盖/不刷新 `shippedAt`/不重复审计，不同物流或非 `PAID` 返回 `409 INVALID_STATE_TRANSITION`；不提供已发货后修改物流接口；后台弹窗录入、小程序展示 | 备选 A：已发货后允许修改物流单号（如填错重输）——M4 Out of Scope「不修改已发货物流信息」且会破坏幂等/审计语义，如需支持另开 change + 审计；备选 B：重复提交不同物流信息也返回幂等成功并覆盖——违反「不覆盖已有物流单号」与一致性；备选 C：物流公司限定枚举（顺丰/中通等）——当前 MVP 不做枚举管理，保留自由文本 1–64（如需枚举另列配置） |
| Q7 | 买家越权访问返回 403 的范围与 404 区分（现有实现统一 404） | 订单存在但非当前用户 → `403 FORBIDDEN`（详情与 `pay/cancel/confirm/refunds` 子资源统一），订单不存在 → `404 NOT_FOUND`；响应仅统一错误封套、不包含任何订单字段；身份按 JWT `user_id`（`users.openid` 1:1 映射）；接受 `403` 暴露订单号存在性以严格满足 F4.3 原文，并在安全说明记录该取舍 | 备选 A：继续统一 404（避免订单号枚举侧信道）——不满足 F4.3「返回 403」验收原文；备选 B：仅详情返回 403、子资源保持 404——行为不一致，且子资源同样属于越权访问；备选 C：订单号改为不可枚举随机值——订单号生成规则由平台 GC-08 规定（`ORD`+时间+随机 6 位），本 change 不改变单号格式 |
| Q8 | 微信退款 API 接入、回调端点、配置与 `approve` 失败返回形态 | 定义 `RefundGateway`（`WechatRefundGateway` 申请退款 + 可选查询，复用 M3 签名/证书/HTTP 客户端；`MockRefundGateway` dev 成功兼容 E2E）；`out_refund_no=refund_no` 幂等；`approve` 采用两阶段（先 `PENDING→REFUNDING` 提交，再事务外调用网关，成功仅凭微信 `SUCCESS` 终结，失败保持 `REFUNDING` + `fail_reason`/`fail_code` 并返回 `200 RefundResponse`）；新增公开回调 `POST /api/refunds/wechat/notify`（验签 + AES-GCM 解密，事件 `REFUND.SUCCESS`/`REFUND.ABNORMAL`/`REFUND.CLOSED`，`200 {code:SUCCESS}`/`401 FAIL`/`500 FAIL`）；新增配置 `app.pay.wxpay.refund-url`、`refund-query-url`、`app.pay.refund-notify-url`（`WXPAY_REFUND_NOTIFY_URL`，真实模式必填）；新增 `POST /api/admin/refunds/{refundNo}/retry`（先查询、未成功再同单号重提）；回调路径在 `SecurityConfig`/`JwtAuthenticationFilter`/`OpenApiConfig` 按支付回调方式放行/排除幂等/不标 Bearer；`app.pay.mock=true` 时 mock 同步成功 | 备选 A：`approve` 失败直接返回 `502` + 已持久化 `REFUNDING`/失败原因——对调用方语义更直接但需前端/测试适配且幂等重放返回首次 502，用户体验不如 200 + 失败原因+重试按钮；备选 B：仅靠同步响应不接异步回调/查询（拒绝 `PROCESSING` 场景）——微信退款可能异步成功，会出现本地长期 `REFUNDING` 与资金不一致，不推荐；备选 C：接入真实退款沙箱联调——需商户号/沙箱凭证与公网 HTTPS `notify_url`，无凭证环境以 mock + 测试替身验收；备选 D：增加定时查询任务自动补偿 `REFUNDING/PROCESSING`——更可靠但扩大范围，列为后续迭代（当前手动重试 + 回调 + 可选查询已满足 F4.5） |
| Q9 | 退款表改造、活动唯一约束实现与生产迁移风险 | 按第 4.2 节迁移：删除 `uk_refunds_order`，新增 `active_order_id` 生成列（`CASE WHEN status IN ('PENDING','REFUNDING','FAILED') THEN order_id ELSE NULL END`）与唯一索引 `uk_refunds_active_order`；新增字段如 4.2；`processed_at` 重命名为 `reviewed_at` 并同步 API `processedAt → reviewedAt`；dev 重置库重建，生产手工 DDL + 回填（旧 `APPROVED → REFUNDED`、`refunded_at=reviewed_at`、`pre_refund_order_status` 按 `shipped_at` 推断）+ 人工核对历史 `APPROVED` 退款说明；MySQL 8 生成列/唯一索引语法按实际版本验证 | 备选 A：保留 `processed_at` 并新增 `reviewed_at` 双字段——冗余且易不一致，不推荐；备选 B：为活动唯一新增普通列 `active_flag` 由应用维护并建唯一索引 `(order_id, active_flag)`（非活动置 NULL）——可行但需应用维护两列，生成列更不易出错；备选 C：不删除 `uk_refunds_order`，驳回时删除/归档旧退款单——破坏「历史保留」且丢审计，不推荐；生产旧 `APPROVED` 若不能确认已实际退款，可改为保留 `APPROVED` 只读历史或人工核对后标记，需部署方确认 |
| Q10 | 漏斗事件上报边界、服务端事件原子性、复购口径与查询排序 | 客户端仅允许上报 `PRODUCT_EXPOSURE`/`PRODUCT_VIEW`（登录买家 + 平台幂等键；`eventId` 全局唯一，重复 201/200 幂等）；`ORDER_CREATED`/`PAY_SUCCESS`/`ORDER_SHIPPED`/`REPURCHASE` 由服务端在业务同事务写确定性 `event_id`（`{TYPE}:{orderNo}`，唯一冲突忽略不阻断业务，业务回滚事件回滚）；复购口径：支付成功时同一 `user_id` 存在其他已支付订单（`orders.user_id=当前买家 AND paid_at IS NOT NULL AND id <> 当前订单 id`）→ 写 `REPURCHASE:{orderNo}`（与 `PAY_SUCCESS` 同事务）；`GET /api/admin/funnel-events` 默认按 `created_at ASC, id ASC` 串联（可选 `order=desc`）；小程序已登录时才上报曝光/浏览、同页面同商品去重、失败静默不阻断；不引入第三方 SDK | 备选 A：全部事件由客户端上报——可伪造下单/支付成功事件，数据不可信；备选 B：曝光/浏览由服务端接口推断上报——无法真实反映曝光/浏览，不推荐；备选 C：复购定义为「同一用户第 2 次及以上支付成功」——不依赖历史订单存在性查询但需按用户计数（窗口/全量口径边界），推荐历史已支付订单存在性口径更直观可测；备选 D：事件异步写入（事件表失败不影响业务）——可能出现业务成功无事件，违反 F5.1「完成动作即写入」；若评审接受最终一致可改异步并记录补偿，不推荐 |
| Q11 | 经营概览指标口径、返回形态与展示 | 扩展 `GET /api/admin/stats`，保留旧顶层字段并新增 `today`/`last7Days`（`startAt`/`endAt`/`orderCount`/`paidOrderCount`/`paidGmvCents`/`payConversionRate`/`refundedOrderCount`/`refundRate`）与告警摘要字段；窗口按 Asia/Shanghai 自然日：当日 `[00:00, now]`、近 7 日 `[today-6 00:00, now]`；下单数全部状态按 `created_at`；支付单数/ GMV 按 `paid_at`（不剔除后续退款）；退款成功单数按 `refunds.status='REFUNDED' AND refunded_at`；比率数字型 4 位小数 HALF_UP，分母 0 时为 0；实时 SQL 聚合无缓存；前端按元/百分比展示并展示窗口与口径 tooltip；告警摘要 `zeroStockProductCount` 口径待评审：推荐 `status='on' AND stock=0`（在售售罄商品） | 备选 A：独立 `GET /api/admin/overview` 端点——接口更清晰但需维护统计页两套请求/兼容旧 `stats`，不推荐；备选 B：支付转化率/退款率返回字符串百分比（如 `"60.00%"`）或百分比数值（`60.00`）——展示方便但契约不精确、前端/测试需解析，推荐数字小数 + 前端转换；备选 C：近 7 日按滚动 168 小时而非自然日——与「当日」口径不一致且报表难核对，推荐自然日；备选 D：GMV 按退款后净额（扣除退款）——与「支付 GMV」通常口径（支付成功金额）不同且需额外定义时点，当前定义退款率单独反映退款，推荐按支付 GMV |
| Q12 | 每日对账调度、账单网关/mock、解析、差异类型/状态与重跑策略 | 定义 `PayBillGateway`（生产 `WechatPayBillGateway` 调用 APIv3 交易账单申请/下载并校验哈希，dev `MockPayBillGateway` 由本地 `payment` 生成账单，测试用替身注入差异）；`@Scheduled(cron="${app.recon.cron:0 0 5 * * *}", zone="Asia/Shanghai")` 默认 05:00 对账前一日（Asia/Shanghai）；手动 `POST /api/admin/recon/run` 默认昨日、仅允许 ≤昨日、同日期幂等；本地集合 `payment.paid_at ∈ [bizDate 00:00, bizDate+1 00:00)`；账单按 `交易状态=SUCCESS` 且 `transaction_id` 非空行参与，金额「元」字符串以 `BigDecimal` 精确转整数分；三类差异 `LOCAL_ONLY`/`WX_ONLY`/`AMOUNT_MISMATCH`（状态不单独产出 diff_type，一律按存在性+金额比对）；唯一键 `(biz_date, transaction_id, diff_type)` 保证重跑幂等，已存在差异保留既有 `status` 不删除；`status` 为 `OPEN/RESOLVED`，提供 `POST /api/admin/recon/diffs/{id}/resolve` 仅标记（可选增加 `resolved_at`/`resolved_by` 字段，建议保留审计追溯）；账单失败返回 `502 RECON_BILL_FETCH_FAILED`（或 `503 RECON_BILL_NOT_READY`）不生成差异；对账只读资金表，仅写 `recon_diff`；差异每笔触发 `ALERT_RECON_DIFF`、失败触发 `ALERT_RECON_FAILED` | 备选 A：定时任务使用 cron 表达式可配置默认 02:00/05:00——时间可调，推荐 05:00 避开微信账单生成延迟；若账单未就绪，可增加重试间隔或 `503 RECON_BILL_NOT_READY` 提示稍后重跑；备选 B：账单解析直接按固定列序号/使用 double——脆弱且违反整数分规范，不推荐；备选 C：增加 `STATUS_MISMATCH` 第四类差异（本地状态与微信交易状态不一致）——可增强但对账范围/微信退款行处理复杂，当前按存在性+金额（M5 原文三类）已满足，可后续迭代；备选 D：不设人工 resolve 接口、`status` 仅展示——无法跟踪人工核对进度，推荐提供最小标记接口且不触碰资金数据；备选 E：对账失败时自动按空账单生成 `WX_ONLY`——会产生大量虚假差异，明确禁止 |
| Q13 | 审计日志落地细节（钩子范围、动作拆分、软删除/初始库存、只追加实现） | 按 4.5 建表与 5 类/6 个 action；钩子：`PRODUCT_PRICE_CHANGE`（编辑价格实际变化）、`PRODUCT_STATUS_CHANGE`（状态接口 + 编辑中状态变化 + 软删除等价 `off`）、`STOCK_ADJUST`（`POST /api/admin/products/{id}/stock`，含 before/after/delta/reason）、`ORDER_SHIP`（F4.2 首次发货成功）、`REFUND_APPROVE`/`REFUND_REJECT`（审核动作，阶段 A 写入）；同一业务事务内写入，业务失败/校验失败/同值幂等不写；新建商品初始库存、登录、支付流水查询等不纳入本期；`audit_log` 只追加（Mapper 仅 insert/query、无 update/delete SQL 与接口、无后台编辑/删除按钮），只读查询接口支持筛选/分页/时间范围；生产建议应用 DB 账号仅授予 INSERT/SELECT；`approve` 审计记录审核动作（`PENDING → REFUNDING`），退款执行结果在退款单/告警体现，不另记结果审计（如需记录最终 `REFUNDED`/失败结果可评审追加 `REFUND_EXECUTED` 动作） | 备选 A：将 `REFUND_APPROVE` 审计延迟到微信退款终结时写入最终结果——若退款 `PROCESSING` 或失败，审核动作已发生却无审计记录，不推荐；备选 B：新增 `REFUND_EXECUTED`/`REFUND_RETRY` 审计——追溯更完整但超出原文列举动作，可作为后续扩展；备选 C：通用 `PRODUCT_UPDATE` 一条代替改价/状态拆分——不满足「改价、上下架」独立可筛选动作的直观性，推荐拆分；备选 D：审计表使用触发器/数据库账号权限强制只追加——MySQL 触发器与运维复杂度高，MVP 应用层 + 推荐账号权限足够；如评审需要持久化操作人名称快照可加 `operator_name` 冗余列（推荐联表查询 `operator_id` 即可） |
| Q14 | 统一告警落地方式（结构化日志 vs 新增持久化表）、库存归零口径与概览摘要 | 新增 `AlertService` 默认输出结构化 `ALERT type=... key=value` 单行日志（不落新表、不接外部平台），四类告警：`PAYMENT_ABNORMAL`（统一 M3 既有支付异常日志点）、`RECON_DIFF`（对账差异）、`REFUND_FAILED`（F4.5 失败）、`STOCK_ZERO`（下单扣减/库存调整使库存由 >0 变 0，含商品/前后值/来源上下文）；经营概览新增告警摘要计数（`abnormalOrderCount`/`openReconDiffCount`/`failedRefundCount`/`zeroStockProductCount`，其中 `zeroStockProductCount` 推荐口径为 `status='on' AND stock=0`）；后台通过既有异常订单筛选、对账差异、退款单失败状态、商品售罄高亮可见；告警不修改任何业务/资金数据；新建商品初始库存为 0 不触发库存归零告警（无「由 >0 变 0」迁移），如评审需要可加创建告警 | 备选 A：新增 `alert_record` 表并在后台做「告警中心」——可列表/标记已读/统计持久化，但超出 M5 数据模型概要（未列该表），增加表与前后端页面范围；若用户故事要求后台告警收件箱可按此扩展；备选 B：接入企业微信/邮件/短信 Webhook——M5 Out of Scope（不接外部告警平台），且需凭证与网络依赖，不推荐；备选 C：`zeroStockProductCount` 统计全部商品（含下架）——运营关注在售售罄商品，推荐 `status='on'`，阈值预警继续沿用 M2 `stockAlert`/`lowStock`；备选 D：同一退款失败每次重试都告警——有助于排障但可能重复，建议记录每次失败日志并保留告警，页面按失败原因展示 |
| Q15 | OpenSpec 实施拆分与 change 依赖关系 | 拆分为两个 change 依次实施：`add-m4-fulfillment-aftersales`（F4.1～F4.5，退款表/网关/回调/后台与小程序改造、GC 修订）→ `add-m5-observability-recon`（F5.1～F5.4 + F5.A，新表/事件/概览/对账/审计/告警，并在 M4 与 M2 既有服务接入审计/事件/告警钩子）；或评审同意合并为单 change `add-m4-m5-fulfillment-observability`（范围大、单次验证与评审成本高，不推荐）；本文档先保持 v0.1 草案，批准 Q1～Q15 后更新为 v0.2 并按选定方式创建 OpenSpec change 产物（proposal/design/tasks/specs）与生产 DDL 说明 | 备选 A：单 change 一次交付 M4+M5——审计/漏斗/告警会横跨 M4 发货/退款与 M2 商品改动，合并后 review 面过大且不易分阶段验收；备选 B：先做 M5 再做 M4——M5 审计需挂载发货与退款审核动作、退款失败告警依赖微信退款执行，顺序颠倒会导致返工，不推荐；实施时若选择两个 change，M4 change 可先落地 `fail_reason` 等字段与失败结构化日志，M5 再统一 `AlertService` 与审计/漏斗钩子（M4 design 中记录衔接点） |

---

## 9. 非功能与安全要求

- **金额与时间**：所有金额存储/传输为整数分（`*_cents`）；微信账单金额以字符串「元」用 `BigDecimal` 精确转分，禁止浮点；时间统一服务端 `Clock(Asia/Shanghai)` 记录 UTC+8，响应 ISO 8601 带 `+08:00`，不接受客户端传入时间字段；经营概览窗口按 Asia/Shanghai 自然日计算并返回窗口起止时间。
- **幂等与并发**：写接口沿用 `Idempotency-Key` 必填与重放语义；`refund_no`/`order_no` 全局唯一；活动退款单由生成列唯一索引 + 条件更新保证并发唯一；发货、退款审核/驳回/重试、退款回调均使用带原状态条件的原子 SQL 与幂等判定；`funnel_event.event_id` 唯一去重；`recon_diff` 唯一键保证重跑幂等；重复回调/通知/重试不产生重复副作用（不重复回补库存、不重复写审计/事件、不重复告警刷屏）。
- **一致性与可追溯（红线）**：退款仅在微信确认 `SUCCESS`（同步响应/异步通知/查询）后本地终结；失败保持 `REFUNDING` 并记录原因，不出现「本地已退款而微信未退款」；退款成功终态（退款单/订单/`payment`/库存回补/`stock_log`）在同事务内完成且仅一次；发货物流字段写入与审计/事件同事务；对账只读资金表、只写 `recon_diff` 与告警，严禁自动修改任何资金/订单/支付/退款/库存数据；审计日志只追加，无修改删除入口。
- **安全与隐私**：买家订单接口严格归属校验（越权 `403` 且不泄露任何字段、不存在 `404`）；运营接口仅 `ADMIN`；退款回调 `/api/refunds/wechat/notify` 仅精确 `POST` 放行且必须验签、时间窗、平台证书序列号校验与 AES-256-GCM 解密，校验商户号/应用/订单/退款单/金额；`WXPAY_*` 凭证仅来自环境变量，不落库、不进日志/响应/`fail_reason`；运营端 `receiverPhone` 继续脱敏；审计 `before_value`/`after_value`、漏斗 `payload`、对账日志与告警日志不得包含完整手机号、完整收货地址、密钥、证书、token、原始敏感回调报文；`funnel_event` 客户端上报限制类型/长度/大小并禁止伪造用户 ID；`recon_diff`/账单解析防路径/大小/格式异常；日志规范遵循既有不打印敏感信息纪律。
- **观测与告警**：统一 `AlertService` 输出可检索的结构化 `ALERT` 日志（支付回调异常、对账差异、退款失败、库存归零），业务表字段保留失败原因（`fail_reason`/`fail_code`）与差异记录供人工核对；后台概览提供告警摘要与跳转入口；不引入外部告警平台。
- **兼容性与文档**：M4/M5 涉及契约变更（后台订单分页/默认 `PAID`/封套与详情、发货请求体、退款状态/字段/驳回/重试/微信执行、买家越权 `403`）须在同一实施 change 内同步更新后端单测/契约测试、Web 管理后台、小程序、E2E、OpenAPI 注解与 `/v3/api-docs` 冒烟、`README.md`（接口/配置/生产 DDL 与回填/环境变量/最小权限建议）、GC-12/13/17/18 与平台 D8 文档、本文档 v0.2；`/api/**` 既有鉴权、幂等与错误契约规则保持不变；微信 APIv3 字段/签名/回调事件与账单文件格式实施时按官方最新文档核对。
- **性能**：后台订单看板分页走索引 `(status, created_at)`；经营概览实时聚合限定窗口与必要索引（`paid_at`/`refunded_at`/`created_at` 等），单次查询不扫全表大字段；事件与审计写入同事务且为单行插入，不显著增加下单/支付/发货延迟；对账按日批量解析流式处理并限制文件大小；不引入消息队列、缓存中间件或外部调度平台（Out of Scope）。

---

## 10. 实施阶段（批准后按 Q15 落为 OpenSpec change；以下为建议顺序）

### 阶段 A：M4 履约与售后（建议 change `add-m4-fulfillment-aftersales`）

1. **数据层与迁移（Q1、Q9）**：`schema.sql` 改造 `refunds`（删 `uk_refunds_order`、新增列与生成列/唯一索引/索引、状态数据迁移/回填）、`orders` 索引；实体/Mapper/DTO 更新（`RefundResponse` 新字段、`refundedAt`/`reviewedAt` 等）；配置扩展 `WXPAY_REFUND_NOTIFY_URL`、`refund-url`、`refund-query-url`、`app.pay.mock-refund-failure`；记录生产 DDL 与回填说明。
2. **后台订单看板与详情（F4.1、Q5）**：`GET /api/admin/orders` 分页/缺省 `PAID`/封套/详情端点；`OrderService`/Mapper 查询与参数校验；后端单测更新；Web 管理后台订单标签页默认筛选/分页器/详情与发货弹窗；E2E 同步。
3. **发货（F4.2、Q6）**：`ShipRequest` 校验、条件更新写 `shipping_company`/`shipping_no`/`shipped_at`、相同物流幂等 200/不同物流 409；小程序订单列表/详情物流展示；预埋 M5 审计/漏斗事件衔接点（若 M4 先实施，可在 M5 接入；或按评审决定 M4 是否先写日志）。
4. **买家订单查询归属（F4.3、Q7）**：`OrderService`/`RefundService` 等区分不存在 404 与他人 403（详情与 `pay/cancel/confirm/refunds` 子资源）；响应不泄露校验；单测与冒烟；小程序订单详情物流/退款记录展示与状态文案。
5. **退款申请/审核/驳回（F4.4、Q3、Q4）**：`RefundService` 改造（申请校验/活动唯一/`pre_refund_order_status`/订单条件更新、驳回接口与订单回滚、列表筛选/新字段、`RefundResponse` 扩展）；生成列唯一约束与并发处理测试；Web 管理后台退款页（筛选/字段/同意/驳回弹窗/重试入口）；小程序退款记录与订单详情展示驳回理由/新状态。
6. **微信退款执行与回调（F4.5、Q2、Q8）**：`RefundGateway`/`WechatRefundGateway`/`MockRefundGateway`、`RefundExecutionService`（两阶段、成功终结事务与库存口径、失败保持 `REFUNDING`+原因、人工重试、`retry_count`）、`WechatRefundNotifyController`/`WechatRefundNotifyService`（`/api/refunds/wechat/notify` 验签解密/事件/幂等/应答）；安全/JWT/幂等过滤器/OpenAPI 放行与排除；单测（网关替身、回调验签/解密/金额/幂等、重试、库存口径）、dev mock 冒烟与真实模式配置校验。
7. **文档与验收（F4 收尾）**：更新 GC-12/13/17/18、平台 D8/`README.md`（接口/配置/生产 DDL/环境变量）、OpenAPI 注解、本文档变更记录（v0.2 或拆分记录）；执行 `mvn test`、`frontend npm run build`、`npm run check`、curl/mysql 冒烟（含越权 403、发货幂等、退款成功/失败/驳回/重试、库存回补口径）并清理 dev 数据；浏览器 E2E 仅在用户明确要求时执行。

### 阶段 B：M5 数据观测与资金对账（建议 change `add-m5-observability-recon`）

1. **数据层（Q10、Q12、Q13）**：`schema.sql` 新建 `funnel_event`、`recon_diff`、`audit_log` 及其约束/索引；实体/Mapper/DTO；生产 DDL 与 README 说明。
2. **漏斗埋点（F5.1、Q10）**：`FunnelEventService`、客户端上报 `POST /api/funnel-events`（类型/校验/幂等/封套）与查询 `GET /api/admin/funnel-events`；服务端事件接入 `OrderService.create`（`ORDER_CREATED`）、`PaymentConfirmationService.confirm`（`PAY_SUCCESS`/`REPURCHASE`）、发货（`ORDER_SHIPPED`）；小程序首页/详情上报曝光/浏览（UUID、去重、静默失败、仅登录）；单测（同事务回滚、确定性 ID 去重、复购口径、客户端校验）与冒烟。
3. **经营概览（F5.2、Q11）**：`AdminService`/新增聚合查询扩展 `GET /api/admin/stats`（`today`/`last7Days` 指标对象与告警摘要、窗口/口径/4 位小数/分母 0/告警计数）；`AdminView.vue` 数据概览新增指标卡、窗口说明/tooltip 与告警摘要/跳转；固定 Clock 单测覆盖自然日边界与口径；前端构建与冒烟。
4. **审计日志（F5.4、Q13）**：`AuditLog` 实体/Mapper（仅 insert/query）/Service/查询接口 `GET /api/admin/audit-logs`；钩子接入商品价格/状态变更与软删除、库存调整、发货、退款审核（同事务、仅实际变更）；Web 管理后台审计日志只读标签页；单测（动作与前后值、原子性、无变化/幂等不记、无 update/delete）与冒烟。
5. **每日支付对账（F5.3、Q12）**：`PayBillGateway`/`WechatPayBillGateway`（交易账单申请/下载/哈希校验/CSV 解析 `BigDecimal` 元→分）/`MockPayBillGateway`；`PaymentReconService`（本地/微信集合比对、三类差异、唯一键重跑幂等、只读资金表、失败不伪造差异、汇总输出）；`PaymentReconScheduler`（默认 05:00 前一日，`app.recon.cron`）；`POST /api/admin/recon/run`、`GET /api/admin/recon/diffs`、`POST /api/admin/recon/diffs/{id}/resolve`；Web 管理后台「对账差异」标签页（日期/类型/状态筛选、分页、手动对账、标记已核对、`OPEN` 摘要）；单测（解析样例、三类差异、一致、空账单、失败、重跑幂等、不改资金）与冒烟。
6. **统一异常告警（F5.A、Q14）**：`AlertService` 结构化日志（四类告警）接入支付回调异常点（统一 M3 既有日志）、退款失败、对账差异/失败、库存归零（下单扣减与库存调整）；概览告警摘要计数完善；单测（告警触发字段/不含敏感信息）与触发冒烟/日志检查。
7. **文档与验收（M5 收尾）**：更新 `README.md`（接口/表/配置/环境变量/生产 DDL/告警日志约定）、OpenAPI 注解与 `/v3/api-docs` 冒烟、GC/平台文档相关口径；执行 `mvn test`、`frontend npm run build`、`npm run check`、curl/mysql 冒烟（漏斗幂等与串联、概览口径、对账差异与资金不变、审计只追加、告警日志）并清理 dev 数据；浏览器 E2E 仅在用户明确要求时执行。

---

## 11. 参考文档

- `docs/specs/platform-conventions-migration.md`：平台全局约定与目标形态（含 D7 订单状态机、D8 退款模型、D10/D11 客户端约定；D8 相关退款驳回/每单一次规则由本规格覆盖）
- `openspec/changes/refactor-platform-conventions/specs/platform/spec.md`：GC-01～GC-18 平台规格（GC-12/13/17/18 需随 M4 修订）
- `docs/specs/m3-order-payment.md`：M3 订单与支付模块（订单/支付流水/回调/超时关单/异常标记；Q7 退款不接微信 API 由 M4 覆盖）
- `docs/specs/m2-product-inventory.md`：M2 商品与库存模块（`stock_log`、库存原子更新、商品状态与审计边界）
- `docs/specs/m1-identity-user.md`：M1 身份与用户模块（手机号校验与脱敏、买家身份/openid）
- `docs/specs/auth-module.md`：认证、角色权限、幂等与安全边界
- `docs/specs/posts-module.md`：既有统一响应封套 `{code,message,data}` 与 `PageResponse` 约定参考
- `README.md`：现有接口清单、配置、生产 DDL 与启动约定
- 微信支付 APIv3 官方文档（实施时以最新版本核对）：申请退款、查询单笔退款、退款结果通知（回调验签与解密）、下载交易账单、APIv3 签名与证书规范
- MySQL 8 文档：`GENERATED ALWAYS AS ... STORED` 生成列与唯一索引对 `NULL` 的处理

---

## 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v0.2 | 2026-12-31 | 批准 Q1～Q15 推荐方案并进入实施：拆分为 `openspec/changes/add-m4-fulfillment-aftersales` 与 `openspec/changes/add-m5-observability-recon`；同步实现后端数据层/服务/接口/回调/对账/审计/告警与测试（233 个单测）、Web 管理后台与小程序、README；`mvn test`、`npm run build`、`npm run check`、`openspec validate --all --strict` 通过 |
| v0.1 | 2026-12-31 | 首版草案：定义 M4 履约与售后 + M5 数据观测与资金对账模块边界（In/Out Scope、角色终端、与既有模块边界及覆盖声明）、US-1～US-7、F4.1～F4.5 与 F5.1～F5.4 验收原文与规格细则、F5.A 异常告警补充、目标数据模型（`orders` 索引、`refunds` 改造与生成列活动唯一约束、`funnel_event`、`recon_diff`、`audit_log`）与迁移映射、API 摘要与错误码、现状差距、TC-M4-01～TC-M4-16 与 TC-M5-01～TC-M5-12 测试计划、未决问题 Q1～Q15（含推荐默认方案与备选）、非功能与安全要求、分阶段实施建议与参考文档 |
