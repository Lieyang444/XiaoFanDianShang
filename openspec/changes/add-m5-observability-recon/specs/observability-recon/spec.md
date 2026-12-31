# observability-recon Specification

## ADDED Requirements

### Requirement: 客户端漏斗事件上报（F5.1）

系统 MUST 提供 `POST /api/funnel-events`（登录买家 + `Idempotency-Key`），请求体 `{ eventId, eventType, productId, payload? }`：`eventId` 去空白后 1–64 字符，`eventType` 仅允许 `PRODUCT_EXPOSURE`/`PRODUCT_VIEW`（其余 MUST 返回 `400 INVALID_REQUEST` 且 `fieldErrors.eventType`），`productId` 为正整数且商品存在，`payload` 序列化后 ≤2048 字节，非法字段 MUST 返回 `400` 且 `fieldErrors` 指出字段。`event_id` MUST 全局唯一：首次上报返回 `201`，重复 `eventId` 返回 `200` 与已有事件且不新增记录。

#### Scenario: 客户端事件幂等上报

- **WHEN** 已登录买家提交 `{ "eventId": "uuid-1", "eventType": "PRODUCT_VIEW", "productId": 7 }`
- **THEN** 首次返回 `201` 与事件记录（含 `userId`、`createdAt`），再次提交相同 `eventId` 返回 `200` 且返回同一条记录，不新增行
- **AND** 提交 `eventType=ORDER_CREATED`、`productId` 不存在、`payload` 超过 2048 字节或 `eventId` 为空/超 64 字符时返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指向字段

### Requirement: 服务端业务事件写入（F5.1）

下单、支付成功、发货等业务 MUST 在同一事务内写入确定性漏斗事件：`ORDER_CREATED:{orderNo}`、`PAY_SUCCESS:{orderNo}`、`ORDER_SHIPPED:{orderNo}`，支付成功时若同一用户存在其他已支付订单 MUST 同时写 `REPURCHASE:{orderNo}`；事件须记录 `userId`、`orderNo`、`productId` 与创建时间。事件键已存在或并发唯一冲突 MUST 幂等忽略，不得阻断下单、支付或发货业务。

#### Scenario: 服务端业务事件同事务写入且不阻断

- **WHEN** 买家下单成功、支付确认成功（`PENDING_PAY→PAID`）或运营发货成功
- **THEN** 同一事务写入对应 `event_id`（`ORDER_CREATED:{orderNo}` / `PAY_SUCCESS:{orderNo}` / `ORDER_SHIPPED:{orderNo}` 及符合条件的 `REPURCHASE:{orderNo}`），`order_no` 与 `product_id` 正确
- **AND** 事件键已存在或并发唯一冲突时忽略，不影响下单/支付/发货结果

### Requirement: 漏斗事件运营查询（F5.1）

系统 MUST 提供 `GET /api/admin/funnel-events`（ADMIN），支持 `userId`、`orderNo`、`eventType`、`page`、`size` 筛选并返回统一分页封套，排序 MUST 为 `created_at ASC, id ASC`，`size` 超过 50 钳制为 50。`eventType` 非合法枚举、`userId<=0`、`page<1` 或 `size<1` MUST 返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指出字段。

#### Scenario: 运营查询漏斗事件

- **WHEN** 运营请求 `GET /api/admin/funnel-events?userId=1&eventType=PAY_SUCCESS&page=1&size=100`
- **THEN** 返回 `200` 分页封套（`size` 钳制为 50），按 `createdAt ASC, id ASC` 排序
- **AND** `eventType` 非法、`userId<=0`、`page<1` 或 `size<1` 时返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指出字段

### Requirement: 概览窗口定义（F5.2）

`GET /api/admin/stats`（ADMIN）MUST 保留顶层 `userCount`、`productCount`、`orderCount`、`pendingRefundCount`、`totalSalesCents`，并新增 `today` 与 `last7Days` 两个窗口对象（各含 `startAt`、`endAt`）。窗口 MUST 按 Asia/Shanghai 自然日计算：`today=[今日 00:00, now]`、`last7Days=[今日-6 日 00:00, now]`。

#### Scenario: 今日与近7日窗口边界

- **WHEN** 运营请求 `GET /api/admin/stats`，当前时间为 Asia/Shanghai 2026-12-31 13:45
- **THEN** `today.startAt=2026-12-31T00:00:00`、`today.endAt=2026-12-31T13:45:00`，`last7Days.startAt=2026-12-25T00:00:00`、`last7Days.endAt=2026-12-31T13:45:00`

### Requirement: 概览窗口聚合口径（F5.2）

窗口对象 MUST 包含 `orderCount`、`paidOrderCount`、`paidGmvCents`、`payConversionRate`、`refundedOrderCount`、`refundRate`。下单数按 `orders.created_at` 统计全部状态；支付单数与 GMV 按 `payment.paid_at` 求和 `amount_cents`；退款单数按 `refunds.status='REFUNDED' AND refunded_at`；实现 MUST 为实时 SQL 聚合。

#### Scenario: 窗口聚合指标

- **WHEN** 窗口内存在不同状态的订单、支付流水与已退款退款单
- **THEN** `orderCount` 统计窗口内全部状态订单，`paidOrderCount`/`paidGmvCents` 仅统计 `paid_at` 落入窗口的支付，`refundedOrderCount` 仅统计 `refunded_at` 落入窗口且状态 `REFUNDED` 的退款
- **AND** 窗口外的记录不被计入对应窗口

### Requirement: 概览比率与告警计数（F5.2）

概览中的 `payConversionRate = paidOrderCount / orderCount`、`refundRate = refundedOrderCount / paidOrderCount` MUST 以 4 位小数 `HALF_UP` 计算，分母为 0 时为 `0.0000`。响应 MUST 包含 `abnormalOrderCount`、`openReconDiffCount`、`failedRefundCount`、`zeroStockProductCount`（`status='on' AND stock=0`）；`failedRefundCount` MUST 统计 `(status='REFUNDING' AND fail_reason IS NOT NULL) OR status='FAILED'`。

#### Scenario: 分母为零与告警计数

- **WHEN** 窗口内无下单或支付记录，且存在异常订单、未解决对账差异、失败退款与零库存在售商品
- **THEN** 比率为 `0.0000` 而非报错或 NaN
- **AND** `abnormalOrderCount`、`openReconDiffCount`、`failedRefundCount`、`zeroStockProductCount` 准确反映当前计数

### Requirement: 交易账单获取与解析（F5.3）

系统 MUST 提供 `PayBillGateway` 账单获取抽象：真实实现 `WechatPayBillGateway` 按 APIv3 申请并下载交易账单、校验文件哈希、按表头解析 CSV（仅保留 `交易状态=SUCCESS` 且 `微信订单号` 非空的行，金额从元精确转分）；dev/test 使用 `MockPayBillGateway` 由本地 `payment` 生成账单行。账单获取、校验或解析失败 MUST 告警 `RECON_FAILED` 且不生成任何差异。

#### Scenario: 账单 CSV 解析与失败告警

- **WHEN** 微信账单 CSV 含非 `SUCCESS` 行、空交易号行与多种元金额格式
- **THEN** 解析仅保留 `SUCCESS` 且 `transactionId` 非空的行，金额以整数分精确输出且不依赖固定列序
- **AND** 账单获取失败、哈希校验失败或表头缺失时输出 `ALERT type=RECON_FAILED` 且不写入任何 `recon_diff`

### Requirement: 对账差异生成与幂等（F5.3）

对账 MUST 将本地集合（`payment.paid_at ∈ [bizDate 00:00, bizDate+1 00:00)`）与微信账单按 `transaction_id` 比对，生成 `LOCAL_ONLY`、`WX_ONLY`、`AMOUNT_MISMATCH` 差异并以 `(biz_date, transaction_id, diff_type)` 唯一键写入 `recon_diff`（`status=OPEN`）。重跑 MUST 幂等：不重复插入、不覆盖已有 `status`、不对已存在差异重复告警；仅新增差异时输出 `ALERT type=RECON_DIFF`；对账 MUST 只读资金表，仅写 `recon_diff`。账单失败 MUST 返回 `502 RECON_BILL_FETCH_FAILED`。

#### Scenario: 对账识别三类差异并告警

- **WHEN** 对账日本地有交易 `WX-1/WX-2/WX-4`，微信账单有 `WX-1/WX-3/WX-4`，其中 `WX-4` 金额与本地不一致
- **THEN** 返回 `200` 摘要 `{ bizDate, localCount:3, wechatCount:3, matchedCount:1, diffCount:3, localOnlyCount:1, wxOnlyCount:1, amountMismatchCount:1, status:"SUCCESS" }`
- **AND** 分别写入 `LOCAL_ONLY`（`WX-2`）、`AMOUNT_MISMATCH`（`WX-4`，含本地与微信金额）、`WX_ONLY`（`WX-3`）差异且 `status=OPEN`，每类新增差异输出一条 `ALERT type=RECON_DIFF`

#### Scenario: 重跑幂等保留已解决状态

- **WHEN** 对同一 `bizDate` 再次执行对账且历史差异已有人工标记 `RESOLVED`
- **THEN** 不重复插入差异、不覆盖 `RESOLVED` 状态、不对已存在差异重复告警，接口仍返回一致的三类差异计数

#### Scenario: 账单失败不写差异

- **WHEN** 微信账单获取失败（接口错误、哈希校验失败或配置缺失）
- **THEN** 输出 `ALERT type=RECON_FAILED`，不插入任何 `recon_diff`，手动接口返回 `502 RECON_BILL_FETCH_FAILED`

### Requirement: 对账调度与手动触发（F5.3）

系统 MUST 提供定时对账任务：默认 cron `0 0 5 * * *`、时区 `Asia/Shanghai`、可通过 `app.recon.cron` 配置，每次对账前一日，异常 MUST 记录失败日志且不中断调度线程。运营接口 `POST /api/admin/recon/run` MUST 支持可选请求体 `{ bizDate }`：缺省为昨日，格式非法或晚于昨日 MUST 返回 `400 INVALID_REQUEST` 且 `fieldErrors.bizDate`；对账失败返回 `502 RECON_BILL_FETCH_FAILED`。

#### Scenario: 手动对账参数校验与默认日期

- **WHEN** 运营调用 `POST /api/admin/recon/run` 传入 `bizDate=2026/12/30` 或晚于昨日的日期
- **THEN** 返回 `400 INVALID_REQUEST` 且 `fieldErrors.bizDate` 非空；不传 `bizDate` 时默认对账昨日
- **AND** 定时任务在 05:00（Asia/Shanghai）对账前一日，异常被捕获并记录日志而不影响后续调度

### Requirement: 对账差异查询与解决（F5.3）

系统 MUST 提供 `GET /api/admin/recon/diffs`（ADMIN），支持 `bizDate`、`status`、`diffType`、`page`、`size` 筛选并返回统一分页封套（默认 1/20、`size` 上限 50 钳制），非法枚举或分页参数 MUST 返回 `400 fieldErrors`。系统 MUST 提供 `POST /api/admin/recon/diffs/{id}/resolve`：不存在返回 `404 NOT_FOUND`，仅将 `OPEN` 条件更新为 `RESOLVED`，对已 `RESOLVED` 的重复调用 MUST 幂等返回 `200`。

#### Scenario: 差异查询与人工解决幂等

- **WHEN** 运营查询 `GET /api/admin/recon/diffs?bizDate=2026-12-30&status=OPEN&diffType=LOCAL_ONLY&page=1&size=999`
- **THEN** 返回 `200` 分页封套且 `size=50`
- **AND** 调用 `POST /api/admin/recon/diffs/{id}/resolve` 将 `OPEN` 差异置为 `RESOLVED`，对已 `RESOLVED` 重复调用幂等返回 `200`，不存在返回 `404 NOT_FOUND`

### Requirement: 审计动作记录范围（F5.4）

系统 MUST 记录以下运营动作审计：`PRODUCT_PRICE_CHANGE`、`PRODUCT_STATUS_CHANGE`、`STOCK_ADJUST`、`ORDER_SHIP`、`REFUND_APPROVE`（审核同意阶段 A）、`REFUND_REJECT`，对象类型为 `PRODUCT`/`ORDER`/`REFUND`，包含操作人、动作、对象类型与 ID、before/after JSON 与 `created_at`。审计 MUST 与业务在同一事务写入，仅在实际发生变化时写入；失败、幂等重复、无变化及新建商品初始库存 MUST NOT 写审计。`audit_log` MUST 只追加，不提供任何修改/删除接口或 Mapper 方法。

#### Scenario: 关键业务动作写入审计

- **WHEN** 运营修改商品价格/状态、调整库存、发货成功、同意退款（阶段 A）或驳回退款
- **THEN** 在业务表变更的同一事务中插入一条 `audit_log`，`action`/`targetType`/`targetId`/`operatorId`/`beforeValue`/`afterValue`/`createdAt` 正确
- **AND** 业务失败、重复提交相同值/相同物流、新建商品初始库存均不新增审计

### Requirement: 审计日志查询与校验（F5.4）

系统 MUST 提供 `GET /api/admin/audit-logs`（ADMIN），支持 `action`、`targetType`、`targetId`、`operatorId`、`from`、`to`、`page`、`size` 分页查询，默认 `created_at DESC, id DESC`，返回含操作人用户名与 JSON 前后值；`from`/`to` MUST 支持 `LocalDateTime` 或带偏移 ISO 时间并换算为 Asia/Shanghai。非法动作/对象类型、非正整数 ID、非法时间、`from > to` 或非法分页 MUST 返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指出字段。

#### Scenario: 审计日志分页查询与校验

- **WHEN** 运营请求 `GET /api/admin/audit-logs?action=ORDER_SHIP&targetType=ORDER&targetId=10&from=2026-12-30T00:00:00&to=2026-12-31T00:00:00`
- **THEN** 返回 `200` 分页封套，`items` 含 `operatorName` 与解析后的 `beforeValue`/`afterValue`，按 `createdAt DESC, id DESC` 排序
- **AND** `action`/`targetType` 非法、`targetId<=0`、`from/to` 非 ISO 时间或 `from>to`、分页非法时返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指出对应字段

### Requirement: 结构化告警日志（F5.A）

系统 MUST 通过统一告警服务输出单行结构化日志 `ALERT type=... key=value`（不落新表、不接外部告警平台），覆盖：`PAYMENT_ABNORMAL`、`REFUND_FAILED`、`RECON_FAILED`、`RECON_DIFF`、`STOCK_ZERO`（商品库存由 >0 变为 0，覆盖下单扣减与库存调整；新建商品初始库存为 0 MUST NOT 触发）。告警字段 MUST 去除换行与制表符并截断超长内容，缺失值输出 `-`，日志 MUST NOT 包含密钥、证书、完整手机号、完整地址、token 或原始敏感报文。

#### Scenario: 支付/退款/对账/库存告警输出

- **WHEN** 发生支付回调金额不一致、退款网关返回失败、账单获取失败、新增对账差异或商品库存被扣减/调整为 0
- **THEN** 服务端日志输出对应 `ALERT type=<TYPE>` 的单行记录，包含定位所需的业务键（如 `orderNo`、`refundNo`、`transactionId`、`bizDate`、`productId` 等）
- **AND** 新建初始库存为 0 的商品不输出 `STOCK_ZERO`；库存从 0 调整/扣减不重复输出；日志不含密钥/证书/完整手机号/完整地址/token/原始敏感报文
