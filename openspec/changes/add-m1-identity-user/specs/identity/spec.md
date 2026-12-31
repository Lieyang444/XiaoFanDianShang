# identity Specification

## ADDED Requirements

### Requirement: 微信授权登录（F1.1）

系统 MUST 提供公开接口 `POST /api/auth/wechat-login`，请求体仅接受 `code`（必填非空 ≤128）、可选 `nickname`（≤32 码点）与可选 `avatarUrl`（`http(s)://` 或 `/api/files/avatars/` 开头，≤512），未知字段返回 `400 INVALID_REQUEST`。成功 MUST 返回 `200 { token, user }`，`token` 为 HS256 JWT（默认 24h）。响应 MUST NOT 包含 `openid`/`password_hash`，日志 MUST NOT 输出 `code`/`session_key`。

#### Scenario: 首次微信登录创建买家并签发登录态

- **WHEN** 买家调用 `POST /api/auth/wechat-login` 提交 `{ "code": "<随机 code>", "nickname": "小明" }`
- **THEN** 返回 `200 { token, user }`，`user.role=BUYER`、`user.status=active`、`user.nickname="小明"`，`token` 为可验证 JWT
- **AND** 响应不含 `openid`/`password_hash`，`/api/admin/users` 中该用户仅有 1 条记录

#### Scenario: 请求体校验

- **WHEN** 请求缺少 `code`、`code` 为空或超过 128 字符、`avatarUrl` 为 `javascript:` 协议，或包含未知字段 `openid`
- **THEN** 返回 `400 INVALID_REQUEST`
- **AND** `fieldErrors` 指出 `code`/`avatarUrl`/`openid`

### Requirement: 身份唯一性与账号状态门禁（F1.1）

同一 `openid` MUST 只存在一条用户记录；已有用户登录 MUST 复用原 `id`/`username`/`role`，请求携带 `nickname`/`avatarUrl` 时 MUST 更新档案。并发首次登录冲突时 MUST 重查并复用同一用户。`locked` MUST 返回 `423 ACCOUNT_LOCKED`，`deleted` MUST 返回 `401 ACCOUNT_DELETED`。

#### Scenario: 同一 openid 重复登录幂等复用并更新档案

- **WHEN** 以相同 `code` 第二次登录并携带新的 `nickname` 或 `avatarUrl`
- **THEN** 返回同一用户 `id` 与 `username`，不新增用户记录
- **AND** 用户档案更新为请求携带的最新值并体现在响应中

#### Scenario: 并发首次登录只产生一个用户

- **WHEN** 两个并发请求以同一 `openid` 首次登录，插入发生唯一键冲突
- **THEN** 冲突方重新查询并复用已创建用户，返回 `200` 同一用户
- **AND** 系统中仅存在一条该 `openid` 用户记录

#### Scenario: 锁定或注销用户不能登录

- **WHEN** `locked` 或 `deleted` 用户调用 `POST /api/auth/wechat-login`
- **THEN** `locked` 返回 `423 ACCOUNT_LOCKED`，`deleted` 返回 `401 ACCOUNT_DELETED`
- **AND** 不签发新 token

### Requirement: 生产换取 openid 失败处理（F1.1）

`app.wechat.mock=false` 时系统 MUST 调用微信 `jscode2session`；网络失败、非 200、`errcode != 0` 或缺少 `openid` MUST 返回 `502 WECHAT_LOGIN_FAILED` 且不得创建用户。

#### Scenario: 微信 jscode2session 失败不建用户

- **WHEN** `app.wechat.mock=false` 下微信接口返回非 200、`errcode != 0` 或缺少 `openid`
- **THEN** 返回 `502 WECHAT_LOGIN_FAILED` 统一错误契约
- **AND** 不创建用户，日志不含 `code`/`session_key`

### Requirement: 用户档案更新（F1.2）

`PUT /api/users/me` MUST 要求登录与 `Idempotency-Key`，请求体至少包含 `nickname`、`avatarUrl`、`phone` 之一，未提供字段保持不变。`nickname` MUST 去空白后 1–32 码点；`avatarUrl` MUST 为 `null`/空串（清除）或合法 `http(s)://`/`/api/files/avatars/` 路径（≤512），拒绝 `javascript:`/`data:`。拒绝授权时 MUST 使用默认档案且不阻断主流程。

#### Scenario: 更新昵称与头像

- **WHEN** 买家携带 `Idempotency-Key` 调用 `PUT /api/users/me` 提交 `{ "nickname": " 新昵称 ", "avatarUrl": "https://example.com/a.png" }`
- **THEN** 返回 `200 UserResponse`，`nickname="新昵称"`、`avatarUrl="https://example.com/a.png"`，响应头 `Cache-Control: no-store`
- **AND** 未提供的 `phone` 保持不变，相同幂等键重放不重复写入

#### Scenario: 清空头像与字段校验

- **WHEN** 买家提交 `{ "avatarUrl": null }`，或 `{ "nickname": "" }`、`{ "avatarUrl": "javascript:alert(1)" }`、`{ "foo": "bar" }`、空对象
- **THEN** `avatarUrl=null` 清空头像并返回 `200`
- **AND** 其余非法请求返回 `400 INVALID_REQUEST`，`fieldErrors` 指出对应字段或 `_request`

#### Scenario: 拒绝授权不阻断主流程

- **WHEN** 买家仅使用 `code` 登录（不提供 `nickname`/`avatarUrl`）后浏览商品列表/详情并下单
- **THEN** 用户获得默认昵称与 `avatarUrl=null`，商品列表/详情匿名或登录均可访问，下单流程可完成
- **AND** 小程序「我的」页展示默认头像占位，不弹出阻断提示

### Requirement: 头像上传与公开读取（F1.2）

`POST /api/users/me/avatar` MUST 要求登录与 `Idempotency-Key`，接受 `multipart/form-data` 字段 `file`，仅 `image/jpeg`、`image/png`、`image/webp` 且 ≤2MB，校验文件魔数并以服务端 UUID 命名存储。`GET /api/files/avatars/{name}` MUST 公开只读并拒绝路径穿越。

#### Scenario: 上传头像并公开读取

- **WHEN** 买家携带 `Idempotency-Key` 上传合法 jpeg/png/webp 图片（≤2MB）
- **THEN** 返回 `200 UserResponse`，`avatarUrl` 形如 `/api/files/avatars/{uuid}.{ext}` 且已更新档案
- **AND** 匿名 `GET /api/files/avatars/{name}` 返回 `200` 图片内容与 `Cache-Control`，非法或路径穿越文件名返回 `404`/`400`

#### Scenario: 上传非法文件被拒绝且无副作用

- **WHEN** 上传超过 2MB 文件、伪造 Content-Type 的非图片文件或类型不在白名单的文件
- **THEN** 分别返回 `413 PAYLOAD_TOO_LARGE`、`400 INVALID_REQUEST`、`415 UNSUPPORTED_MEDIA_TYPE`
- **AND** 不写入磁盘、不修改用户 `avatarUrl`

### Requirement: 手机号格式校验（F1.3）

系统 MUST 以 `^1[3-9]\d{9}$`（去首尾空白后）校验中国大陆手机号，并统一用于收货地址、`PUT /api/users/me` 的 `phone` 与下单接口 `contactPhone`。非法时 MUST 返回 `400 INVALID_REQUEST` 且指出对应字段。

#### Scenario: 地址与资料手机号统一校验

- **WHEN** 买家创建/修改收货地址或在 `PUT /api/users/me` 提交非法手机号
- **THEN** 地址接口返回 `400 INVALID_REQUEST`，资料接口返回 `400` 且 `fieldErrors.phone`
- **AND** 合法 11 位大陆手机号通过并保存

#### Scenario: 下单非法手机号被拒绝且无副作用

- **WHEN** 买家提交 `contactPhone` 为 10 位数字、非 `1[3-9]` 开头、含空格或字母、空值或缺失
- **THEN** 返回 `400 INVALID_REQUEST`，`fieldErrors` 包含 `contactPhone`
- **AND** 不创建订单、不扣减库存、不修改 `users.phone`

### Requirement: 下单绑定手机号（F1.3）

`POST /api/orders` 请求体 MUST 为 `{ addressId, productId, quantity, contactPhone }`，`contactPhone` 必填（Q1 批准方案）。校验通过后 MUST 在同一流程内更新 `users.phone = contactPhone` 并将订单 `receiver_phone` 快照为 `contactPhone`；幂等重放 MUST NOT 重复更新或重复扣减库存。

#### Scenario: 下单提交手机号绑定用户与订单快照

- **WHEN** 买家携带 `Idempotency-Key` 调用 `POST /api/orders` 提交 `{ addressId, productId, quantity: 1, contactPhone: "13912345678" }`
- **THEN** 返回 `201 OrderResponse`，订单 `receiverPhone="13912345678"`，`receiverName`/`shippingAddress` 来自所选地址
- **AND** 数据库中 `users.phone="13912345678"`，新号码覆盖旧值；相同幂等键重放返回同一订单且无重复副作用

### Requirement: 手机号脱敏（F1.3）

系统 MUST 提供 `maskPhone`：11 位号码保留前 3 后 4、中间 `****`，未绑定返回 `null`。运营接口 `AdminUserResponse.phone` 与 `/api/admin/orders`（含发货响应）MUST 返回脱敏值；买家本人 `UserResponse.phone` MUST 脱敏，`GET /api/orders/{orderNo}` MUST 返回完整 `receiverPhone`。应用日志 MUST NOT 输出完整手机号。

#### Scenario: 运营接口与买家接口手机号脱敏

- **WHEN** 运营调用 `GET /api/admin/users`、`GET /api/admin/orders`，买家调用 `GET /api/orders/{orderNo}` 与 `GET /api/users/me`
- **THEN** 运营接口中 `phone`/`receiverPhone` 为 `139****5678` 形态，不含完整 11 位号码
- **AND** 买家本人订单详情 `receiverPhone` 为完整号码，`GET /api/users/me` 的 `phone` 为脱敏值或 `null`；日志不出现 11 位完整手机号

### Requirement: 登录态与接口鉴权（F1.4）

系统 MUST 以 HS256 JWT（默认 24h，服务端时钟）签发登录态。受保护接口在缺少/非法/过期令牌或用户不存在时 MUST 返回 `401 {"error":{"code":"UNAUTHENTICATED","message":"未登录或登录已过期"}}`。未登录用户 MUST 可访问商品列表/详情/评价/分类与头像读取；订单、地址、退款、评价「我的」、用户资料 MUST 需登录；`/api/admin/**` MUST 仅 `ADMIN`；他人数据 MUST 返回 `404`。

#### Scenario: 未登录或过期令牌访问受保护接口

- **WHEN** 无 `Authorization`、非法令牌或过期令牌访问 `GET /api/orders`、`GET /api/orders/{orderNo}`、`GET /api/refunds/mine`
- **THEN** 统一返回 `401 UNAUTHENTICATED` 与统一错误契约
- **AND** 同一令牌形态访问 `GET /api/products`、`GET /api/products/{id}`、`GET /api/categories` 仍返回 `200`

#### Scenario: 角色与账号状态门禁

- **WHEN** 买家访问 `/api/admin/**`，未登录访问 `/api/admin/**`，`locked`/`deleted` 用户访问受保护接口
- **THEN** 买家返回 `403 FORBIDDEN`，未登录返回 `401 UNAUTHENTICATED`，`locked` 返回 `423 ACCOUNT_LOCKED`，`deleted` 返回 `401 ACCOUNT_DELETED`
- **AND** `ADMIN` 访问 `/api/admin/**` 返回 `200`

### Requirement: 小程序 401 静默重新登录（F1.4）

小程序收到 `401`（非登录接口）时 MUST 清除本地会话并触发一次单飞静默重新登录（`wx.login` → `POST /api/auth/wechat-login`），成功后 MUST 使用原请求相同 `Idempotency-Key` 重试原请求一次；静默登录失败或重试仍 401 时 MUST 不再自动重试，跳转「我的」页并提示。

#### Scenario: 小程序 401 单飞静默重新登录并重试一次

- **WHEN** 多个并发业务请求收到 `401 UNAUTHENTICATED`（非登录接口）
- **THEN** 客户端仅触发一次 `wx.login` + `POST /api/auth/wechat-login`，保存新会话后用原请求相同 `Idempotency-Key` 各重试一次
- **AND** 重试成功后返回业务结果；重试仍为 401 时不循环重试，跳转「我的」页并提示

#### Scenario: 静默重新登录失败回退手动授权

- **WHEN** 静默重新登录返回 `423 ACCOUNT_LOCKED`、`401 ACCOUNT_DELETED`、`502 WECHAT_LOGIN_FAILED` 或网络异常
- **THEN** 清除本地会话、不再自动重试、跳转「我的」页并展示对应提示
- **AND** 不因登录失败清空公开页面已展示的商品数据
