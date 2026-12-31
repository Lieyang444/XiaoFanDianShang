# 电商平台 MVP · P0 模块规格说明（Spec v1.0）

> 文档定位：可直接交付研发与测试执行的最小可行规格。所有 P0 模块共同构成「陌生人完成一次真实支付并收到货」的闭环，不含任何放大工具。
> 配套技术栈：微信小程序（原生）+ 微信云开发 CloudBase（云函数 / 云数据库 / 云存储）+ Vue 3 管理后台 + 微信支付 JSAPI。

---

## 0. 模块清单与优先级

### 0.1 P0 模块（本次开发范围，21 人日内）

| 编号 | 模块 | 核心职责 | 建议工期 | 前置依赖 |
|---|---|---|---|---|
| M1 | 身份与用户 | 微信授权登录、用户档案、登录态鉴权 | 3 天 | 无 |
| M2 | 商品与库存 | 商品展示、后台商品管理、图片与库存 | 5 天 | M1 |
| M3 | 订单与支付 | 下单、防超卖、微信支付、回调幂等、超时关单 | 7 天 | M1、M2 |
| M4 | 履约与售后 | 订单看板、发货、订单查询、退款闭环 | 4 天 | M3 |
| M5 | 数据观测与资金对账 | 漏斗埋点、经营概览、日对账、异常告警、审计 | 2 天（并行） | M2–M4 |

### 0.2 非 P0 模块（明确延后）

| 优先级 | 模块 | 延后原因 |
|---|---|---|
| P1 | 商品评价、地址簿、多规格 SKU、搜索、优惠券、物流轨迹、经营看板增强 | 闭环验证通过后再用于提升转化与复购 |
| P2 | 多商户入驻、自动分账、会员与积分、分销裂变、开放 API | 属于规模化能力，早期引入会制造双边冷启动与合规成本 |

### 0.3 全局约定（适用于所有模块）

1. **终端范围**：微信小程序（买家）+ Web 管理后台（运营）。不做原生 App、不做独立 H5。
2. **角色定义**：`买家`（微信用户）、`运营`（后台管理员，MVP 阶段单人单角色，不做权限分级）。
3. **业务约束**：单规格商品、无购物车、无促销与优惠券、无运费模板、无多商户、单笔订单仅含 1 个商品。
4. **金额规范**：所有金额字段以「分」为单位存储为整数，禁止浮点运算；展示层格式化为元。
5. **时间规范**：服务端统一记录 `UTC+8` ISO 8601 时间戳，禁止信任客户端时间。
6. **幂等规范**：所有写接口必须支持幂等；订单号 `order_no`、退款单号 `refund_no` 全局唯一。
7. **订单状态机**：`PENDING_PAY`（待支付）→ `PAID`（已支付待发货）→ `SHIPPED`（已发货）→ `COMPLETED`（已完成）；旁路状态 `CANCELLED`（已取消）、`REFUNDING`（退款中）、`REFUNDED`（已退款）。状态仅允许单向推进，退款状态可由 `PAID` 或 `SHIPPED` 进入。
8. **验收术语**：`WHEN` 为触发条件，`THEN` 为主响应，`AND` 为必须同时满足的附加约束；每条验收标准均可映射为一条测试用例。

---

## M1 身份与用户模块

### 1. 模块边界定义

**In Scope（核心功能）**
1. 微信授权登录：通过 `wx.login` 获取 code，服务端换取 `openid` 并建立/识别用户身份。
2. 用户档案建立与更新：昵称、头像的授权获取与更新。
3. 手机号绑定：在下单环节收集并绑定履约联系电话。
4. 登录态签发与接口鉴权：签发会话令牌，维护过期与失效校验。
5. 身份唯一性保障：同一 `openid` 幂等建档，不产生重复账号。

**Out of Scope**
- 手机号验证码登录、账号密码体系、多端账号合并与账号注销
- 会员等级、积分、用户标签与画像体系
- 用户数据导出与隐私合规自助中心（按监管要求另行评估）

### 2. 核心用户故事

- As a 买家，I want to 使用微信一键登录，so that 无需注册账号与密码即可进入商城。
- As a 买家，I want to 维护昵称和联系电话，so that 商家能够准确联系我完成履约。
- As a 运营，I want to 唯一识别每个下单用户，so that 可以准确统计复购率并处理售后纠纷。

### 3. 验收标准

**F1.1 微信授权登录**
```text
WHEN 买家在小程序点击「微信登录」并同意授权
THEN 服务端以 code 换取 openid，创建或返回已有用户记录并签发登录态
AND 同一 openid 在任意次数重复登录后，系统中仍仅存在一条用户记录
```

**F1.2 用户档案更新**
```text
WHEN 买家授权昵称与头像
THEN 系统更新用户档案，并在「我的」页面即时展示
AND 用户拒绝授权昵称头像时，仍可完整浏览商品与下单，不阻断主流程
```

**F1.3 手机号绑定**
```text
WHEN 买家在下单页提交 11 位中国大陆手机号
THEN 系统校验格式通过后绑定至当前用户及本次订单的收货联系字段
AND 后台列表与日志中手机号默认脱敏展示（中间 4 位掩码）
```

**F1.4 登录态与接口鉴权**
```text
WHEN 登录态过期后用户调用订单、退款等需鉴权接口
THEN 系统返回统一鉴权失败错误码，小程序重新发起授权流程
AND 未登录用户可访问商品列表与详情，不可访问订单列表、订单详情与退款接口
```

### 4. 数据模型概要

| 实体 | 关键字段 | 说明 |
|---|---|---|
| `user` | `id` (PK)、`openid` (UNIQUE)、`unionid` (nullable)、`nickname`、`avatar_url`、`phone`、`status`、`created_at`、`updated_at` | 以 `openid` 为业务唯一键；`unionid` 预留 |
| `session`（可选，云开发可用平台登录态替代） | `user_id`、`token`、`expires_at`、`created_at` | 仅自建后端时需要 |

**实体关系**：`user` 1 : N `order`（一个用户可产生多笔订单）；`user` 1 : N `funnel_event`。

---

## M2 商品与库存模块

### 1. 模块边界定义

**In Scope（核心功能）**
1. 商品列表与详情展示：买家端在售商品分页列表、图文详情、价格与可售库存展示。
2. 后台商品管理：新增、编辑、上下架、软删除。
3. 图片上传与管理：主图与详情图上传至云存储并返回可访问 URL。
4. 库存管理与预警：可售库存调整、变更留痕、低库存提示。
5. 商品快照读取：向订单模块提供下单瞬间的标题、单价与上架状态。

**Out of Scope**
- 多规格 SKU、商品分类多级树、购物车、搜索与推荐算法
- 商品评价、问答、收藏、销量排行
- 批量导入导出、预售与秒杀、价格体系与促销引擎

### 2. 核心用户故事

- As a 买家，I want to 浏览在售商品并查看图文详情、价格与库存，so that 判断该商品是否值得购买。
- As a 运营，I want to 在后台快速上架、下架、改价和调整库存，so that 用最少人工维护 10–30 个 SKU。
- As a 运营，I want to 在库存偏低时收到提示，so that 及时补货并避免超卖客诉。

### 3. 验收标准

**F2.1 商品列表与详情**
```text
WHEN 买家进入商品列表页
THEN 系统仅返回 status = on 的商品，按创建时间倒序分页展示主图、标题、价格与可售库存
AND 库存为 0 的商品显示「已售罄」且不允许进入下单流程
```

**F2.2 后台商品管理**
```text
WHEN 运营提交商品新增或编辑
THEN 系统校验标题非空、价格 > 0、库存 ≥ 0、主图已上传后保存，并在买家端即时生效
AND 商品下架后从买家端列表与详情中不可访问，但历史订单明细快照保持不变
```

**F2.3 图片上传**
```text
WHEN 运营上传商品图片
THEN 系统校验格式为 jpg/png/webp、单张 ≤ 5MB，上传至云存储并返回公开访问 URL
AND 上传失败时保留原有图片，不产生只写半条记录的脏数据
```

**F2.4 库存管理与预警**
```text
WHEN 运营调整商品可售库存
THEN 系统更新库存并写入 stock_log 记录变更前后值、操作人与原因
AND 库存不得为负；低于预警阈值（默认 5 件）时在后台列表高亮提示
```

**F2.5 商品快照读取**
```text
WHEN 订单模块请求商品快照
THEN 系统返回商品 id、标题、单价、上架状态与可售库存
AND 快照写入订单明细后，后续商品改价或下架不回溯修改任何历史订单
```

### 4. 数据模型概要

| 实体 | 关键字段 | 说明 |
|---|---|---|
| `product` | `id` (PK)、`title`、`subtitle`、`cover_url`、`detail_images` (JSON)、`price` (分)、`stock`、`stock_alert`、`status` (`draft`/`on`/`off`)、`sort_weight`、`created_by`、`created_at`、`updated_at` | 单规格、单价格；删除采用 `status = off` 软删除 |
| `stock_log` | `id`、`product_id`、`before_stock`、`after_stock`、`delta`、`operator_id`、`reason`、`created_at` | 库存变更审计，只追加 |

**实体关系**：`product` 1 : N `order_item`；`product` 1 : N `stock_log`；`product` 1 : N `funnel_event`（弱关联）。

---

## M3 订单与支付模块

### 1. 模块边界定义

**In Scope（核心功能）**
1. 单商品立即下单：校验商品状态、库存与收货信息，生成订单与商品快照。
2. 库存原子扣减与防超卖：数据库条件更新 + 事务。
3. 微信支付发起：JSAPI 下单并调起收银台。
4. 支付回调处理：签名校验、幂等落库、订单状态推进。
5. 超时未支付自动关单与库存释放：30 分钟定时扫描。

**Out of Scope**
- 购物车、合并下单、订单拆单、运费模板
- 优惠券、折扣、积分抵扣、分期支付、多支付渠道
- 预售/订金、自动分账、发票开具

### 2. 核心用户故事

- As a 买家，I want to 确认商品、数量与收货信息后直接微信支付，so that 以最短路径完成购买。
- As a 买家，I want to 超时未支付时订单自动取消，so that 不会产生误付或长期占用库存。
- As a 运营，I want to 每笔支付都有唯一流水且可逐笔核对，so that 资金与订单可追溯、不会重复发货。

### 3. 验收标准

**F3.1 立即下单**
```text
WHEN 买家选择商品、数量与收货信息并点击「提交订单」
THEN 系统校验商品上架状态、库存 ≥ 数量、收货信息完整，生成唯一 order_no 与 PENDING_PAY 订单，并写入商品标题与单价快照
AND 商品已下架、库存不足或收货信息缺失时拒绝创建订单，并返回明确失败原因
```

**F3.2 库存原子扣减**
```text
WHEN 多个买家并发购买同一商品，且剩余库存小于并发总需求
THEN 系统执行条件更新 UPDATE product SET stock = stock - n WHERE id = ? AND stock >= n AND status = 'on'
AND 仅扣减成功的请求生成订单，受影响行数为 0 的请求返回「库存不足」，任何情况下不产生超卖
```

**F3.3 发起支付**
```text
WHEN 买家在 PENDING_PAY 订单点击「立即支付」
THEN 系统调用微信支付 JSAPI 获取 prepay_id 并调起微信收银台
AND 同一订单重复点击支付不产生重复扣款，且订单 expires_at 已过期时禁止发起新支付
```

**F3.4 支付回调**
```text
WHEN 微信支付回调通知支付成功
THEN 系统验签通过后以 transaction_id 唯一约束写入 payment 表，将订单由 PENDING_PAY 推进至 PAID
AND 重复回调、乱序回调均返回成功应答且不改变订单状态、不重复扣减库存
```

**F3.5 超时关单**
```text
WHEN 订单创建后满 30 分钟仍处于 PENDING_PAY
THEN 定时任务将订单置为 CANCELLED 并释放预占库存
AND 若关单与支付成功回调发生竞态，系统以微信支付结果为准、标记异常订单并触发告警，禁止静默丢单
```

### 4. 数据模型概要

| 实体 | 关键字段 | 说明 |
|---|---|---|
| `order` | `id` (PK)、`order_no` (UNIQUE)、`user_id`、`total_amount` (分)、`status`、`receiver_name`、`receiver_phone`、`receiver_address`、`remark`、`shipping_company`、`shipping_no`、`shipped_at`、`paid_at`、`expires_at`、`created_at`、`updated_at` | 收货信息内嵌于订单，MVP 不做独立地址簿；物流字段由 M4 写入 |
| `order_item` | `id`、`order_id`、`product_id`、`product_title`、`unit_price` (分)、`qty`、`subtotal` | 标题与单价为下单瞬间快照 |
| `payment` | `id`、`order_no`、`transaction_id` (UNIQUE)、`amount` (分)、`pay_channel`、`status`、`paid_at`、`raw_callback` (JSON) | 保留原始回调报文用于对账与排障 |

**实体关系**：`user` 1 : N `order`；`order` 1 : N `order_item`；`product` 1 : N `order_item`；`order` 1 : 1 `payment`（MVP 业务约束，由幂等保证）。

---

## M4 履约与售后模块

### 1. 模块边界定义

**In Scope（核心功能）**
1. 后台订单看板：按状态筛选、分页查询、订单详情查看。
2. 发货操作：填写物流公司与运单号，将订单推进至「已发货」。
3. 买家端订单查询：订单列表、订单详情与发货信息展示。
4. 退款申请与人工审核：买家提交申请，运营通过或驳回。
5. 微信退款执行：调用官方退款接口并回写退款状态，未发货退款回补库存。

**Out of Scope**
- 自动发货、物流实时轨迹查询、多包裹拆单发货
- 退款自动同意、退货地址管理与逆向物流、纠纷仲裁
- 评价与晒单、售后工单系统

### 2. 核心用户故事

- As a 运营，I want to 在后台查看待发货订单并填写物流单号，so that 订单能按时交付给买家。
- As a 买家，I want to 随时查看订单状态与发货信息，so that 明确知道商品何时发出。
- As a 买家，I want to 在商品有问题时发起退款申请，so that 交易风险可控并愿意再次购买。

### 3. 验收标准

**F4.1 后台订单看板**
```text
WHEN 运营按订单状态筛选并查询
THEN 系统返回对应状态的订单列表，含 order_no、下单时间、金额、收货信息（手机号脱敏）与发货状态
AND 按创建时间倒序分页，默认筛选条件为 PAID（已支付待发货）
```

**F4.2 发货**
```text
WHEN 运营对 PAID 状态订单提交物流公司与运单号
THEN 系统将订单推进至 SHIPPED，记录 shipping_company、shipping_no、shipped_at，买家端同步可见
AND 非 PAID 状态订单不可发货；重复提交同一订单发货时返回幂等成功，不覆盖已有物流单号
```

**F4.3 买家端订单查询**
```text
WHEN 买家进入订单列表或订单详情
THEN 系统仅返回当前登录用户 openid 名下订单及其物流信息
AND 通过任意 order_no 越权查询他人订单时返回 403，不泄露任何收货信息
```

**F4.4 退款申请与审核**
```text
WHEN 买家对 PAID 或 SHIPPED 订单提交退款申请及原因
THEN 系统创建 refund 记录（状态 pending），运营后台可见并可审核通过或驳回（填写驳回理由）
AND 同一订单同时仅允许存在一条处理中的退款申请；驳回后买家可重新发起申请
```

**F4.5 退款执行**
```text
WHEN 运营审核通过退款申请
THEN 系统调用微信退款接口，成功后将 refund 置为 refunded、订单置为 REFUNDED，若为 PAID 状态则回补商品库存
AND 退款接口调用失败时保持 refunding 并记录失败原因，支持人工重试，不出现本地已退款而微信未退款的数据不一致
```

### 4. 数据模型概要

| 实体 | 关键字段 | 说明 |
|---|---|---|
| `order`（复用 M3） | 增加 `shipping_company`、`shipping_no`、`shipped_at`、`completed_at` | 物流信息内嵌，MVP 不支持多包裹 |
| `refund` | `id`、`refund_no` (UNIQUE)、`order_id`、`order_no`、`amount` (分)、`reason`、`status` (`pending`/`approved`/`rejected`/`refunded`/`failed`)、`wx_refund_id`、`operator_id`、`reject_reason`、`reviewed_at`、`created_at` | 一单多申请历史保留，同时仅一条处理中 |

**实体关系**：`order` 1 : N `refund`；`refund` N : 1 运营操作人（后台账号，MVP 单角色可仅存 `operator_id`）。

---

## M5 数据观测与资金对账模块

### 1. 模块边界定义

**In Scope（核心功能）**
1. 核心漏斗埋点：商品曝光、详情浏览、下单、支付成功、发货、复购六类事件。
2. 后台经营概览：当日及近 7 日订单数、支付 GMV、支付转化率、退款率。
3. 每日支付对账：微信支付账单与本地 `payment` 表按 `transaction_id` 逐笔比对。
4. 异常告警：支付回调异常、对账差异、退款失败、库存归零。
5. 关键操作审计日志：上下架、改价、库存调整、发货、退款审核。

**Out of Scope**
- 用户行为路径分析、A/B 实验、智能推荐、BI 自助分析
- 实时数据大屏、自定义报表、财务凭证与自动结算

### 2. 核心用户故事

- As a 产品经理，I want to 看到从浏览到支付的漏斗数据，so that 判断瓶颈在商品与流量，还是在支付链路。
- As a 运营，I want to 每日核对微信支付账单与本地订单，so that 及早发现掉单与资金差异。
- As a 运营，I want to 在支付回调异常或退款失败时收到告警，so that 在客诉发生前介入处理。

### 3. 验收标准

**F5.1 漏斗埋点**
```text
WHEN 买家完成曝光、详情浏览、下单、支付成功、发货或复购中的任一动作
THEN 系统写入 funnel_event，包含 event_id、user_id、event_type、order_no（如适用）与服务端时间戳
AND 事件可按 user_id / order_no 串联成完整漏斗，重复上报同一 event_id 不产生重复统计
```

**F5.2 经营概览**
```text
WHEN 运营打开经营概览页
THEN 系统展示当日与近 7 日订单数、支付 GMV、支付转化率（支付单数 / 下单数）及退款率
AND 指标口径与本文定义一致，数据延迟不超过 5 分钟
```

**F5.3 每日支付对账**
```text
WHEN 每日定时任务拉取前一日微信支付账单
THEN 系统按 transaction_id 与本地 payment 表逐笔比对金额与状态，并输出对账结果
AND 出现「本地有单微信无单」「金额不符」「微信有单本地无单」时生成 recon_diff 记录并触发告警，禁止自动修改资金数据
```

**F5.4 审计日志**
```text
WHEN 运营执行改价、上下架、库存调整、发货或退款审核
THEN 系统记录操作人、操作对象、变更前后值与服务端时间
AND 审计日志只追加，不提供修改与删除入口
```

### 4. 数据模型概要

| 实体 | 关键字段 | 说明 |
|---|---|---|
| `funnel_event` | `id`、`event_id` (UNIQUE 幂等键)、`user_id`、`event_type`、`order_no`、`product_id`、`payload` (JSON)、`created_at` | 以服务端时间为准 |
| `recon_diff` | `id`、`biz_date`、`transaction_id`、`order_no`、`diff_type`、`local_amount`、`wx_amount`、`status`、`created_at` | 差异记录仅供人工核对 |
| `audit_log` | `id`、`operator_id`、`action`、`target_type`、`target_id`、`before_value` (JSON)、`after_value` (JSON)、`created_at` | 只追加 |

**实体关系**：`funnel_event` 通过 `user_id` / `order_no` 弱关联 `user` 与 `order`；`recon_diff` 通过 `order_no` 关联 `order`；`audit_log` 独立。

---

## 附：全局实体关系（ER）

```mermaid
erDiagram
    USER ||--o{ ORDER : places
    ORDER ||--|{ ORDER_ITEM : contains
    PRODUCT ||--o{ ORDER_ITEM : referenced_by
    PRODUCT ||--o{ STOCK_LOG : tracks
    ORDER ||--o| PAYMENT : settled_by
    ORDER ||--o{ REFUND : may_have
    USER ||--o{ FUNNEL_EVENT : generates
    ORDER ||--o{ RECON_DIFF : reconciled_by
```

---

## 附：交付与验收节奏

| 里程碑 | 交付内容 | 出口条件 |
|---|---|---|
| D3 | M1 完成 | 微信登录与鉴权联调通过，openid 幂等 |
| D8 | M2 完成 | 10–30 个 SKU 可上架，库存预警生效 |
| D15 | M3 完成 | 完整支付回调链路通过，并发压测无超卖 |
| D19 | M4 完成 | 发货与退款闭环通过，越权访问拦截 |
| D21 | M5 完成并灰度 | 20–50 名种子用户完成真实支付，日对账零未解释差异 |

**阶段出口门槛**：20 单真实支付、非熟人占比过半、支付转化率 ≥ 5%、准时履约 ≥ 95%、退款率 < 5%。未达标时先换品类或人群，不得通过追加功能掩盖需求问题。
