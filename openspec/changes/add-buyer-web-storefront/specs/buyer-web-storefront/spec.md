# buyer-web-storefront Specification

## ADDED Requirements

### Requirement: 买家端路由与访问控制

前端 MUST 新增独立买家路由：`/buyer/login`（访客登录页）、`/buyer`（商品首页）、`/buyer/products/:id`（商品详情）、`/buyer/checkout`（确认订单，必须携带 `productId` 查询参数）、`/buyer/pay/:orderNo`（收银台）、`/buyer/orders`、`/buyer/orders/:orderNo`、`/buyer/refunds`、`/buyer/profile`。商品首页与详情 MUST 公开可访问；确认订单、收银台、订单、退款与个人中心 MUST 要求 `BUYER` 登录，未登录重定向 `/buyer/login?redirect={原路径}`。运营账号访问 `/buyer/**` MUST 重定向 `/admin`。既有 `/login`、`/admin` 登录与守卫行为 MUST 保持不变。

#### Scenario: 未登录浏览公开页与下单被引导登录

- **WHEN** 未登录用户访问 `/buyer` 并进入某个商品详情，随后点击「立即购买」跳转 `/buyer/checkout?productId=13`
- **THEN** `/buyer` 与 `/buyer/products/13` 正常渲染商品内容，不跳转登录
- **AND** `/buyer/checkout?productId=13` 被重定向到 `/buyer/login?redirect=/buyer/checkout%3FproductId%3D13`

#### Scenario: 运营账号访问买家页被改道后台

- **WHEN** 已登录 `ADMIN` 账号访问 `/buyer` 或 `/buyer/orders`
- **THEN** 路由守卫重定向到 `/admin`，不渲染买家页面
- **AND** 已登录 `ADMIN` 访问 `/buyer/login` 同样重定向 `/admin`

#### Scenario: 买家登录后按 redirect 返回

- **WHEN** 买家在 `/buyer/login?redirect=/buyer/orders` 完成手机号验证码登录
- **THEN** 登录成功后跳转 `/buyer/orders`；`redirect` 缺失或指向站外/`/buyer/login` 时默认跳转 `/buyer`

### Requirement: 买家端登录页与认证状态

`/buyer/login` MUST 提供手机号（11 位大陆手机号）与 6 位验证码输入、获取验证码按钮（60 秒倒计时）与登录按钮。点击获取验证码 MUST 调用 `POST /api/auth/sms-code`；dev 环境响应含 `mockCode` 时页面 MUST 以提示条展示该验证码。登录 MUST 调用 `POST /api/auth/phone-login`，成功 MUST 持久化会话并提示成功；失败 MUST 将 `error.message` 与服务端 `fieldErrors.phone`/`fieldErrors.code` 映射到表单。买家端头部 MUST 显示当前昵称与「退出登录」，退出 MUST 清理会话并跳回 `/buyer`。

#### Scenario: 手机号验证码登录成功

- **WHEN** 买家在 `/buyer/login` 输入 `13800000000`，点击「获取验证码」，页面显示 mock 验证码后输入该验证码并点击「登录」
- **THEN** 依次发出 `POST /api/auth/sms-code` 与 `POST /api/auth/phone-login`，成功后跳转 `/buyer` 或 `redirect` 指定路径
- **AND** 头部显示买家昵称与「退出登录」，刷新页面后会话保持

#### Scenario: 登录校验与错误回显

- **WHEN** 买家输入非法手机号点击「获取验证码」，或提交错误验证码点击「登录」
- **THEN** 非法手机号在手机号字段下方展示校验文案且不发请求
- **AND** 错误验证码在验证码字段下方展示后端返回的字段错误，页面顶部展示整体错误信息，不跳转

### Requirement: 商品首页与详情浏览

买家首页 MUST 调用 `GET /api/products` 展示分页商品卡片（封面、标题、副标题、价格、售罄标记），支持关键词搜索、分类筛选（`GET /api/categories`）与分页切换；请求参数 MUST 使用 `keyword`/`categoryId`/`sort`/`page`/`size`。商品详情 MUST 调用 `GET /api/products/{id}` 展示封面、价格、库存/售罄、评分与评价数、描述与详情图；售罄或不存在时 MUST 展示对应状态并禁用「立即购买」。已登录买家在首页曝光与详情浏览时 MUST 上报漏斗事件 `PRODUCT_EXPOSURE`/`PRODUCT_VIEW`（同一页面内按商品去重、失败静默）。

#### Scenario: 搜索筛选与分页

- **WHEN** 买家在首页输入关键词点击搜索，选择某分类并把每页数量切换为 12 后翻到第 2 页
- **THEN** 依次请求 `GET /api/products?keyword=...&page=1&size=12` 与对应第 2 页请求，页面渲染对应商品卡片与售罄标记
- **AND** 无结果时展示空态，不展示错误弹窗

#### Scenario: 商品详情与售罄处理

- **WHEN** 买家打开有库存商品详情 `#13`，随后打开不存在的 `/buyer/products/999999`
- **THEN** `#13` 展示标题、价格、库存、详情图与「立即购买」按钮，点击后进入 `/buyer/checkout?productId=13`
- **AND** `/buyer/products/999999` 展示「商品不存在」空态与返回首页入口

#### Scenario: 已登录买家上报浏览漏斗

- **WHEN** 已登录买家打开首页并进入某商品详情
- **THEN** 首页对已曝光商品发送带 `Idempotency-Key` 的 `POST /api/funnel-events`（`eventType=PRODUCT_EXPOSURE`，含 `productId`），详情页发送 `PRODUCT_VIEW`
- **AND** 同一商品在同一列表页重复渲染不重复上报；未登录用户不上报

### Requirement: 确认订单与收银台

确认订单页 MUST 加载 `GET /api/addresses` 并允许选择地址或新增地址（收货人、手机号、省市区、详细地址、默认标记，调用 `POST /api/addresses`）。页面 MUST 展示商品摘要、数量（1 起且不超过库存）、履约联系电话（11 位，必填）与备注（选填），提交 MUST 调用 `POST /api/orders`（`addressId`、`productId`、`quantity`、`contactPhone`、`remark`）并跳转 `/buyer/pay/{orderNo}`。收银台 MUST 展示订单号、金额与支付截止时间，提供「微信支付」（`POST /api/orders/{orderNo}/pay`，`paymentMethod=WECHAT`）与「取消订单」（`POST /api/orders/{orderNo}/cancel`）；支付成功 MUST 跳转订单详情，取消成功 MUST 跳转订单列表。

#### Scenario: 从确认订单到支付闭环

- **WHEN** 买家在 `/buyer/checkout?productId=13` 选择默认地址、数量 1、联系电话 `13800001234`、备注 `尽快发货` 并提交，随后在收银台点击「微信支付」
- **THEN** 依次发出带 `Idempotency-Key` 的 `POST /api/orders`（请求体含 `addressId`/`productId`/`quantity`/`contactPhone`/`remark`）与 `POST /api/orders/{orderNo}/pay`
- **AND** 下单成功跳转 `/buyer/pay/{orderNo}`，支付成功提示并跳转 `/buyer/orders/{orderNo}`，订单状态展示「已支付待发货」

#### Scenario: 无地址与校验错误

- **WHEN** 买家没有任何收货地址时进入确认订单页，或提交非法联系电话
- **THEN** 地址区域展示空态并提供「新增地址」表单入口，不阻止页面渲染
- **AND** 非法联系电话在字段下方展示校验文案，不发下单请求；后端返回的 `fieldErrors` 同样回显到对应字段

### Requirement: 我的订单与订单详情

`/buyer/orders` MUST 调用 `GET /api/orders` 展示本人订单（订单号、商品标题、数量、金额、状态、下单时间、物流摘要）并支持按状态筛选；`/buyer/orders/{orderNo}` MUST 调用 `GET /api/orders/{orderNo}` 展示商品明细、金额、收货信息、支付信息、物流公司/单号/发货时间（已发货时）与本订单退款记录（`GET /api/refunds/mine?orderNo=`）。详情页 MUST 按状态提供操作：`PENDING_PAY` 显示去支付/取消订单，`PAID`/`SHIPPED` 显示申请退款，`SHIPPED` 显示确认收货（`POST /api/orders/{orderNo}/confirm`）。

#### Scenario: 订单详情展示物流与退款记录

- **WHEN** 买家订单已被运营发货且曾提交过退款，买家打开 `/buyer/orders/{orderNo}`
- **THEN** 页面展示状态「已发货」、物流公司、物流单号、发货时间与收货信息
- **AND** 页面展示该订单的退款记录，含退款单号、退款状态、退款金额、原因、驳回理由或失败原因（存在时）与相关时间

#### Scenario: 确认收货与取消订单

- **WHEN** 买家在已发货订单详情点击「确认收货」，或在待支付订单详情点击「取消订单」并确认
- **THEN** 分别调用带 `Idempotency-Key` 的 `POST /api/orders/{orderNo}/confirm` 与 `POST /api/orders/{orderNo}/cancel`
- **AND** 成功后刷新订单详情并展示最新状态（已完成 / 已取消），失败时展示后端错误信息

### Requirement: 退款申请与我的退款

订单详情页 MUST 允许对 `PAID`/`SHIPPED` 订单提交退款申请：原因（1–255 字符，必填）与说明（选填），调用 `POST /api/orders/{orderNo}/refunds`，成功后刷新展示新退款记录；后端返回 409/400 时 MUST 展示错误信息。`/buyer/refunds` MUST 调用 `GET /api/refunds/mine` 列出本人全部退款记录，展示五态（待审核/退款中/已退款/已驳回/退款失败）、金额、原因、说明、驳回理由、失败原因/失败码、微信退款单号与创建/审核/退款时间，并支持按状态筛选。

#### Scenario: 申请退款成功与驳回理由展示

- **WHEN** 买家对已支付订单提交退款原因「不想要了」与说明「临时有事」，运营驳回后买家打开 `/buyer/refunds`
- **THEN** 申请请求携带 `Idempotency-Key` 并返回 201，页面提示成功
- **AND** 退款列表展示该退款单状态「已驳回」与驳回理由文本，且按状态筛选「已驳回」时仍能查到

#### Scenario: 退款状态标签覆盖五态

- **WHEN** 买家打开 `/buyer/refunds` 且存在状态为 `PENDING`、`REFUNDED`、`REJECTED` 的退款记录
- **THEN** 页面分别显示「待审核」「已退款」「已驳回」标签，并展示金额（元，两位小数）与时间
- **AND** `REFUNDING` 显示「退款中」、`FAILED` 显示「退款失败」，`FAILED` 记录展示失败原因与失败码

### Requirement: 个人中心与地址管理

`/buyer/profile` MUST 展示买家昵称、脱敏手机号与头像，并支持修改昵称与手机号（`PUT /api/users/me`，成功后更新本地用户信息）；同时 MUST 展示收货地址列表并支持新增、编辑、删除与设为默认（`GET/POST/PUT/DELETE /api/addresses`），删除前 MUST 二次确认。所有写操作 MUST 由 `http` 层自动携带 `Idempotency-Key` 与 Bearer。

#### Scenario: 修改昵称与手机号

- **WHEN** 买家在个人中心把昵称改为「小明」、手机号改为 `13800009999` 并保存
- **THEN** 发出 `PUT /api/users/me`，成功后页面与头部昵称显示「小明」，手机号显示脱敏值 `138****9999`

#### Scenario: 地址增删改与默认地址

- **WHEN** 买家在个人中心新增地址「王小明 / 13800001234 / 浙江省 杭州市 西湖区 / 文三路 100 号」并设为默认，随后编辑详细地址，再删除另一地址并确认
- **THEN** 分别发出 `POST /api/addresses`、`PUT /api/addresses/{id}`、`DELETE /api/addresses/{id}`，每次请求均带 `Idempotency-Key`
- **AND** 列表刷新后显示最新地址与默认标记，删除确认前不发请求

### Requirement: 买家端样式与交互约定

买家端页面 MUST 复用仓库既有 Element Plus 组件与 `--tb-*` CSS 变量/卡片/分页样式，不引入新 npm 依赖或第二套组件库；布局 MUST 在 375px 与 1280px 宽度下可用（单列/多列自适应，无横向溢出）；金额 MUST 以元两位小数展示，时间 MUST 格式化为 `YYYY-MM-DD HH:mm`；请求加载与提交 MUST 有 loading 状态，失败 MUST 展示可理解的错误信息。

#### Scenario: 响应式布局与格式化

- **WHEN** 分别在 375px 与 1280px 视口打开 `/buyer` 与 `/buyer/orders`
- **THEN** 商品卡片与订单列表自适应换行，页面无横向滚动条，关键按钮可点击
- **AND** 金额显示为 `¥39.00` 形式、时间显示为 `YYYY-MM-DD HH:mm` 形式，空数据展示空态而非空白表格
