# M1 身份与用户模块 Spec

| 项目 | 内容 |
|---|---|
| 模块 | M1 身份与用户模块（微信授权登录、用户档案、手机号绑定、登录态与接口鉴权） |
| 文档版本 | v0.1（待评审草案） |
| 日期 | 2026-12-31 |
| 所属平台 | XiaoFanDianShang 双端电商平台（微信小程序买家 + Web 管理后台运营） |
| 上游约束 | `docs/specs/platform-conventions-migration.md`（全局约定 G-A～G-H）、`openspec/changes/refactor-platform-conventions/specs/platform/spec.md`（GC-01～GC-18） |
| 关联规格 | `docs/specs/auth-module.md`（v2.0，运营登录/账号状态机/幂等/安全边界） |
| 实施方式 | 待评审批准后转为 OpenSpec change 实施，实施以 change 内的规格与任务为准 |

> 说明：本规格在既有平台约定与 `auth-module.md` 之上定义 M1 增量。未在本文件重述的通用规则（金额整数分、UTC+8 时间、写接口幂等键、错误响应契约 `{"error":{"code","message","fieldErrors"?}}`、双端角色）一律沿用平台规格。

---

## 1. 模块边界定义

### 1.1 In Scope（核心功能）

| 能力 | 说明 | 对应用户故事 / 验收 |
|---|---|---|
| 微信授权登录 | 通过 `wx.login` 获取 `code`，服务端以 `code` 换取 `openid` 并建立/识别用户身份；签发会话令牌 | US-1 / F1.1 |
| 用户档案建立与更新 | 昵称、头像的授权获取与更新；未授权时使用默认档案不阻断主流程 | US-2 / F1.2 |
| 手机号绑定 | 在下单环节收集并绑定 11 位中国大陆手机号至当前用户档案与本次订单履约联系字段；后台列表与日志脱敏 | US-2、US-3 / F1.3 |
| 登录态签发与接口鉴权 | 签发 JWT 会话令牌，维护过期与失效校验；统一鉴权失败错误码与小程序重新授权流程 | US-1 / F1.4 |
| 身份唯一性保障 | 同一 `openid` 任意次数登录均幂等复用同一用户记录，不产生重复账号 | US-1、US-3 / F1.1 |

### 1.2 Out of Scope

- 手机号验证码登录、买家账号密码体系（运营后台账号密码登录属于 `auth-module.md`，不在 M1 变更范围；其中网页端手机号验证码登录已由后续变更 `add-buyer-web-storefront` 补齐，见 `openspec/changes/add-buyer-web-storefront/`）。
- 多端账号合并与账号注销（注：当前后端存在 `DELETE /api/users/me`，处置见第 9 节 Q6）。
- 会员等级、积分、用户标签与画像体系。
- 用户数据导出与隐私合规自助中心（按监管要求另行评估）。
- 多因子认证、刷新令牌（Refresh Token）、令牌吊销黑名单、异地登录提醒。
- 运营后台的权限分级与账号管理扩展（保留现有 `ADMIN` 单人单角色与用户锁定/解锁）。

### 1.3 角色与终端

| 角色 | 终端 | 登录方式 | 本模块职责 |
|---|---|---|---|
| 买家 `BUYER` | 微信小程序 | 微信授权登录（`code` → `openid`） | 建档、维护昵称/头像/手机号、下单时绑定手机号 |
| 运营 `ADMIN` | Web 管理后台 | 账号密码（见 `auth-module.md`） | 查看脱敏后的用户/订单手机号；不参与买家微信登录 |

---

## 2. 核心用户故事

| 编号 | 角色 | 故事 | 验收映射 |
|---|---|---|---|
| US-1 | 买家 | As a 买家，I want to 使用微信一键登录，so that 无需注册账号与密码即可进入商城。 | F1.1、F1.4 |
| US-2 | 买家 | As a 买家，I want to 维护昵称和联系电话，so that 商家能够准确联系我完成履约。 | F1.2、F1.3 |
| US-3 | 运营 | As a 运营，I want to 唯一识别每个下单用户，so that 可以准确统计复购率并处理售后纠纷。 | F1.1、F1.3 |

---

## 3. 验收标准（F1.1～F1.4）

> 验收术语：`WHEN` 触发条件，`THEN` 主响应，`AND` 必须同时满足的附加约束；每条验收标准映射至少一条可执行测试用例（见第 8 节）。

### F1.1 微信授权登录

**验收原文**

- **WHEN** 买家在小程序点击「微信登录」并同意授权
- **THEN** 服务端以 `code` 换取 `openid`，创建或返回已有用户记录并签发登录态
- **AND** 同一 `openid` 在任意次数重复登录后，系统中仍仅存在一条用户记录

**规格细则**

1. 接口：`POST /api/auth/wechat-login`，公开访问（无需 `Authorization`），按全局约定排除在写接口幂等键强制范围之外（两个登录入口除外），但登录本身必须按 `openid` 幂等。
2. 请求体：`{ "code": string（必填，非空，≤128 字符）, "nickname"?: string（可选，≤32 码点）, "avatarUrl"?: string（可选，合法 http(s) URL 或本站头像相对路径，≤512 字符） }`；未知字段、重复键、非 JSON、类型不符返回 `400 INVALID_REQUEST` 且 `fieldErrors` 指出字段。
3. `openid` 获取：
   - `app.wechat.mock=true`（dev 默认）：`openid = "mock_" + sha256(code)` 前 32 位，稳定映射便于本地与自动化测试。
   - `app.wechat.mock=false`（prod 默认）：调用微信 `jscode2session`（`WECHAT_APPID` / `WECHAT_SECRET`），换取 `openid`；网络失败、微信返回 `errcode != 0`、缺少 `openid` 时返回 `502 WECHAT_LOGIN_FAILED`，不得据此创建用户。
   - 服务端禁止记录 `code`、`session_key` 明文到日志或响应；`openid` 仅存于数据库，任何 API 响应不得返回 `openid`。
4. 建档与复用：
   - `users.openid` 唯一；首次登录创建 `BUYER` / `active` 用户，`username` 由服务端生成（`wx_` + `sha256(openid)` 前 24 位，不含敏感信息），昵称为请求 `nickname` 或默认「微信用户」+ 4 位随机字符，头像为请求 `avatarUrl` 或 `null`。
   - 已存在同 `openid` 用户：直接复用同一用户记录（不修改已有 `username`、`id`、`role`），若请求携带 `nickname`/`avatarUrl` 则更新档案；账号状态按 `auth-module.md` 门禁：`active` 返回 `200`，`locked` 返回 `423 ACCOUNT_LOCKED`，`deleted` 返回 `401 ACCOUNT_DELETED`。
   - 并发首次登录：依赖 `openid` 唯一约束，插入冲突时重新查询并返回同一用户，不得产生重复记录。
5. 响应：`200 { "token": string, "user": UserResponse }`；`token` 为 HS256 JWT，载荷含 `sub`（username）、`uid`、`role`、`iat`、`exp`，默认有效期 24 小时（`app.jwt.expiration-ms`）。
6. 登录不要求授权昵称/头像：仅 `wx.login` 的 `code` 即可完成登录；用户拒绝昵称/头像授权时使用默认档案，仍可浏览商品与下单。

### F1.2 用户档案更新

**验收原文**

- **WHEN** 买家授权昵称与头像
- **THEN** 系统更新用户档案，并在「我的」页面即时展示
- **AND** 用户拒绝授权昵称头像时，仍可完整浏览商品与下单，不阻断主流程

**规格细则**

1. 资料更新接口：`PUT /api/users/me`（需登录，写接口必须携带 `Idempotency-Key`）。
   - 请求体：`{ "nickname"?: string, "avatarUrl"?: string | null }`，至少提供其中一个字段；未提供的字段保持不变。
   - `nickname`：字符串，去首尾空白后 1–32 码点，不得为 `null` 或纯空白；非法返回 `400 INVALID_REQUEST`、`fieldErrors.nickname`。
   - `avatarUrl`：可为 `null`/空串（清除头像）或合法 `http(s)://` URL、或以 `/api/files/avatars/` 开头的本站头像相对路径，长度 ≤512；拒绝 `javascript:`、`data:` 等非法协议；非法返回 `400 INVALID_REQUEST`、`fieldErrors.avatarUrl`。
   - 响应：`200 UserResponse`（含更新后的 `nickname`、`avatarUrl`），并带 `Cache-Control: no-store`。
2. 头像上传接口：`POST /api/users/me/avatar`（需登录，写接口必须携带 `Idempotency-Key`）。
   - 请求：`multipart/form-data`，文件字段 `file`；仅接受 `image/jpeg`、`image/png`、`image/webp`；文件大小 ≤2MB；服务端校验文件头魔数；文件名由服务端随机生成（UUID + 扩展名），不使用客户端文件名。
   - 超限返回 `413 PAYLOAD_TOO_LARGE`，类型不符返回 `415 UNSUPPORTED_MEDIA_TYPE`，校验失败返回 `400 INVALID_REQUEST`，均不得写入磁盘或修改用户档案。
   - 成功：`200 UserResponse`（`avatarUrl` 形如 `/api/files/avatars/{uuid}.{ext}`），直接更新当前用户档案。
   - 读取：`GET /api/files/avatars/{name}` 公开只读（无需登录），返回对应图片与 `Cache-Control`；`name` 必须匹配 `^[a-f0-9-]+\.(jpg|jpeg|png|webp)$`，拒绝路径穿越。
   - 存储：开发环境写入 `backend/uploads/avatars/`（加入 `.gitignore`），生产通过 `app.upload.dir` 配置；后续可无缝替换为对象存储，响应契约不变。
3. 小程序端行为：
   - 「我的」页展示头像（无头像显示默认占位图）与昵称；提供「编辑资料」入口，使用微信头像选择能力（`button open-type="chooseAvatar"`）与昵称输入（`<input type="nickname">`）；保存后即时刷新页面展示。
   - 昵称/头像授权均为用户显式操作，可跳过；跳过或拒绝授权时不弹出阻断提示、不强制跳转，首页、商品详情、确认订单、支付等主流程仍可完成。
   - 退出登录与登录失败不得清空本地已展示的商品数据；未登录可浏览商品列表与详情。
4. 档案展示：`UserResponse` 与 `AdminUserResponse` 增加 `avatarUrl`（可空）与 `phone`（脱敏，见 F1.3）；不返回 `password_hash`、`openid`、`salt` 等字段。

### F1.3 手机号绑定

**验收原文**

- **WHEN** 买家在下单页提交 11 位中国大陆手机号
- **THEN** 系统校验格式通过后绑定至当前用户及本次订单的收货联系字段
- **AND** 后台列表与日志中手机号默认脱敏展示（中间 4 位掩码）

**规格细则**

1. 手机号格式：去首尾空白后必须匹配 `^1[3-9]\d{9}$`（11 位中国大陆手机号）；非法返回 `400 INVALID_REQUEST`，`fieldErrors.contactPhone`（下单接口）或 `fieldErrors.phone`（资料接口）。
2. 下单页与下单接口：
   - 确认订单页展示「履约联系电话」输入框，默认预填当前用户已绑定手机号（若有）；用户可修改；客户端做同样的 11 位格式校验，但服务端必须再次校验。
   - `POST /api/orders` 请求体扩展为 `{ addressId, productId, quantity, contactPhone }`（写接口必须携带 `Idempotency-Key`，保持既有单商品、`quantity` 1–99、金额整数分等规则）。
   - 服务端校验通过后，在同一事务/流程内：
     - 更新当前用户档案 `users.phone = contactPhone`（最新提交覆盖旧值；同一手机号可被多个用户使用，不设唯一约束）；
     - 订单快照 `orders.receiver_phone = contactPhone`（即本次订单的收货联系字段；`receiverName` 与 `shippingAddress` 继续来自所选收货地址）；
     - 库存扣减、订单金额计算、单号生成、幂等重放沿用既有规则；幂等重放不得重复更新档案或重复扣减库存。
   - 地址管理与下单页的电话输入使用同一格式校验规则（见第 9 节 Q7）。
3. 手机号资料接口（可选能力，供「我的」页展示/修改绑定手机号）：`PUT /api/users/me` 允许携带 `"phone": string`（11 位大陆手机号），更新 `users.phone`；与下单流程共享同一校验与脱敏规则。是否提供独立「手机号绑定」接口由批准时确认（默认复用 `PUT /api/users/me`）。
4. 脱敏规则：
   - 定义统一函数 `maskPhone(phone)`：11 位号码保留前 3 位与后 4 位，中间 4 位替换为 `****`，例如 `13800000000` → `138****0000`；未绑定返回 `null`。
   - 运营后台接口：`AdminUserResponse.phone`、`/api/admin/orders`（列表与详情）中的 `receiverPhone` 一律返回脱敏值；Web 管理后台页面不展示完整手机号。
   - 买家本人：`UserResponse.phone` 返回脱敏值；买家本人订单详情 `/api/orders/{orderNo}` 的 `receiverPhone` 返回完整号码（仅本人鉴权可见，便于核对收货信息）。
   - 日志：服务端任意日志（应用日志、异常日志、请求/响应日志、SQL 参数日志）禁止输出完整手机号；必须输出时使用 `maskPhone` 结果；禁止记录 `code`、`session_key`。
   - 数据库存储：MVP 明文存储 `users.phone` 与 `orders.receiver_phone`（仅限当前用户与本人订单快照）；加密存储与字段级审计列为后续安全增强，不阻塞 M1 验收。
5. 既有数据兼容：历史订单 `receiver_phone` 保持原值；旧用户 `users.phone` 为空时展示「未绑定」；运营后台对历史订单同样按脱敏规则输出。

### F1.4 登录态与接口鉴权

**验收原文**

- **WHEN** 登录态过期后用户调用订单、退款等需鉴权接口
- **THEN** 系统返回统一鉴权失败错误码，小程序重新发起授权流程
- **AND** 未登录用户可访问商品列表与详情，不可访问订单列表、订单详情与退款接口

**规格细则**

1. 令牌与过期：
   - JWT HS256，默认有效期 24 小时（`app.jwt.expiration-ms: 86400000`），过期校验以服务端时钟为准；客户端不参与过期判断。
   - 以下情况统一返回 `401` + `{"error":{"code":"UNAUTHENTICATED","message":"未登录或登录已过期"}}`：缺少 `Authorization` 头、非 `Bearer` 格式、签名无效、令牌过期、令牌对应账号不存在。
   - 账号状态门禁按 `auth-module.md`：`locked` → `423 ACCOUNT_LOCKED`，`deleted` → `401 ACCOUNT_DELETED`。
2. 访问控制矩阵：

| 接口 | 未登录 | 已登录买家 `BUYER` | 运营 `ADMIN`/非管理员 |
|---|---|---|---|
| `POST /api/auth/wechat-login`、`POST /api/auth/login` | 允许（公开） | 允许 | 允许 |
| `GET /api/products`、`GET /api/products/{id}`、`GET /api/products/{id}/reviews`、`GET /api/categories`、`GET /api/files/avatars/{name}` | 允许（首页/搜索/详情/分类/头像可匿名访问） | 允许 | 允许 |
| `GET/PUT /api/users/me`、`POST /api/users/me/avatar` | `401 UNAUTHENTICATED` | 允许 | 买家可访问本人；`/api/admin/**` 需 `ADMIN` |
| `GET /api/addresses`、`POST/PUT/DELETE /api/addresses/**` | `401 UNAUTHENTICATED` | 允许 | — |
| `GET/POST /api/orders`、`GET /api/orders/{orderNo}`、`POST /api/orders/{orderNo}/pay|cancel|confirm|refunds|reviews` | `401 UNAUTHENTICATED` | 允许（仅本人数据） | — |
| `GET /api/refunds/mine`、`GET /api/reviews/mine` | `401 UNAUTHENTICATED` | 允许（仅本人数据） | — |
| `/api/admin/**` | `401 UNAUTHENTICATED` | `403 FORBIDDEN` | 仅 `ADMIN` 允许 |

   - 他人订单/退款/地址按既有规则返回 `404`（不泄露是否存在），不得返回他人数据。
3. 小程序「重新发起授权流程」：
   - `miniprogram/utils/request.js` 收到 `401`（非登录接口）时清除本地 token 与 user，并触发一次**静默重新登录**：调用 `wx.login` 获取新 `code` → `POST /api/auth/wechat-login` → 保存新会话 → 使用**原请求相同的 `Idempotency-Key`** 重试原请求一次。
   - 同一时刻多个 401 响应只触发一次重新登录（单飞合并），其余请求等待同一登录结果后重试；重试仅一次，避免死循环。
   - 静默重新登录失败（网络异常、`WECHAT_LOGIN_FAILED`、账号被锁定/注销 `423`/`401 ACCOUNT_LOCKED|ACCOUNT_DELETED`）时，不再自动重试，跳转「我的」页并提示用户手动授权登录；`ACCOUNT_LOCKED`/`ACCOUNT_DELETED` 展示对应提示。
   - 401 发生于鉴权过滤器阶段（幂等占位记录尚未创建），因此带原幂等键重试不会误触发 `IDEMPOTENCY_KEY_IN_PROGRESS`/`IDEMPOTENCY_KEY_REUSED`。
   - 登录成功后回到原操作路径（如订单详情/收银台）；未登录用户停留在公开页面（首页、商品详情）时不强制登录。
4. 客户端需要未登录也能访问商品列表与详情：首页、商品详情、分类请求不携带或携带无效 token 均返回公开数据（携带无效 token 时公开 GET 接口应忽略 token 或返回 200，不因无效 token 拒绝公开资源；实现上以公开白名单为准）。

---

## 4. 数据模型变更

| 表 | 变更 | 说明 |
|---|---|---|
| `users` | 新增 `avatar_url VARCHAR(512) NULL` | 头像地址（本站 `/api/files/avatars/...` 或外部 http(s) URL）；默认 `NULL` |
| `users` | 新增 `phone VARCHAR(20) NULL` | 已绑定履约手机号（11 位大陆手机号明文，非唯一）；默认 `NULL` |
| `users` | 保留 `openid VARCHAR(64) NULL UNIQUE`、`nickname`、`role`（`BUYER`/`ADMIN`）、`status`（`active`/`locked`/`deleted`） | 不变 |
| `orders` | 复用 `receiver_phone` 作为本次订单履约联系电话快照 | 不下单时修改历史订单；买家本人接口返回完整、运营接口脱敏 |
| 文件存储 | 新增 `uploads/avatars/`（dev，已 gitignore）与 `app.upload.dir` 配置 | 仅存头像文件，随机文件名，不做用户公开目录列举 |

- 建表脚本：更新 `backend/src/main/resources/schema.sql` 的 `users` 定义；dev 通过重置库重建。生产 DDL（`spring.sql.init.mode: never`）需手工执行：
  `ALTER TABLE users ADD COLUMN avatar_url VARCHAR(512) NULL, ADD COLUMN phone VARCHAR(20) NULL;`
- 新增响应字段（向后兼容）：`UserResponse` / `AdminUserResponse` 增加 `avatarUrl`、`phone`（脱敏或 `null`）。

---

## 5. API 摘要（M1 新增与变更）

| 方法 | 路径 | 认证 | 幂等键 | 说明 |
|---|---|---|---|---|
| `POST` | `/api/auth/wechat-login` | 公开 | 不需要（登录入口豁免） | 微信登录；请求 `{ code, nickname?, avatarUrl? }`；响应 `200 { token, user }`；按 `openid` 幂等建档 |
| `GET` | `/api/users/me` | Bearer | — | 当前用户档案（含 `avatarUrl`、脱敏 `phone`） |
| `PUT` | `/api/users/me` | Bearer | 必填 | 更新档案 `{ nickname?, avatarUrl?, phone? }`，至少一个字段；返回 `UserResponse` |
| `POST` | `/api/users/me/avatar` | Bearer | 必填 | 头像上传（`multipart/form-data`，字段 `file`，≤2MB，jpeg/png/webp）；返回 `UserResponse` |
| `GET` | `/api/files/avatars/{name}` | 公开 | — | 读取头像文件；`cache` 建议 `public, max-age=86400` |
| `POST` | `/api/orders` | Bearer | 必填 | 请求体扩展 `contactPhone`（11 位大陆手机号）；校验后绑定 `users.phone` 与 `orders.receiver_phone`；其余不变 |
| `GET` | `/api/admin/users`、`/api/admin/orders`、`/api/admin/orders/{orderNo}`（如有） | ADMIN | — | 手机号字段返回 `maskPhone` 脱敏值；`avatarUrl` 返回档案头像 |
| `DELETE` | `/api/users/me` | Bearer | 必填 | 现状保留，不纳入 M1 验收范围（见 Q6） |

其他既有接口（商品、分类、地址、支付/取消/确认、评价、退款、运营后台）契约不变；错误响应统一为 `{ "error": { "code", "message", "fieldErrors"? } }`，响应头 `Cache-Control: no-store`。

---

## 6. 错误码与错误契约（M1 涉及）

| HTTP | `error.code` | 触发条件 | `fieldErrors` |
|---|---|---|---|
| `400` | `INVALID_REQUEST` | 请求体非法、字段校验失败、未知字段（含客户端传入时间/单号/openid 等） | `code`、`nickname`、`avatarUrl`、`phone`、`contactPhone`、`addressId`、`productId`、`quantity` 等 |
| `400` | `IDEMPOTENCY_KEY_REQUIRED` | 写接口缺少 `Idempotency-Key` | — |
| `400` | `INVALID_IDEMPOTENCY_KEY` | 幂等键格式非法（`^[A-Za-z0-9._:-]{8,128}$`） | — |
| `401` | `UNAUTHENTICATED` | 令牌缺失、格式错误、签名无效、过期或用户不存在（**统一鉴权失败错误码**） | — |
| `401` | `ACCOUNT_DELETED` | 账号状态为 `deleted` | — |
| `403` | `FORBIDDEN` | 买家访问 `/api/admin/**`；非 `ADMIN` 使用运营登录 | — |
| `409` | `INVALID_STATE_TRANSITION` | 对 `deleted` 账号尝试状态变更；订单/退款非法迁移 | — |
| `409` | `IDEMPOTENCY_KEY_REUSED` / `IDEMPOTENCY_IN_PROGRESS` | 幂等键冲突 / 首次请求处理中 | — |
| `413` | `PAYLOAD_TOO_LARGE` | 请求体或头像文件超过限制（JSON 16KB / 头像 2MB） | — |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | `Content-Type` 不支持或头像类型不符 | — |
| `423` | `ACCOUNT_LOCKED` | 账号状态为 `locked` | — |
| `502` | `WECHAT_LOGIN_FAILED` | 生产环境调用微信 `jscode2session` 失败或返回错误 | — |
| `500` | `INTERNAL_ERROR` | 未预期异常（通用消息，不含敏感信息与堆栈） | — |

`fieldErrors` 仅回显字段名与原因文本，不回显字段值；错误响应不得包含手机号完整值、`openid`、`code`、`session_key`、`password_hash`。

---

## 7. 现状差距（基于当前仓库实现）

| 验收 | 现状 | 结论 / M1 需完成 |
|---|---|---|
| F1.1 微信授权登录 | 已实现 `POST /api/auth/wechat-login`（mock/生产 `jscode2session`、`openid` 唯一、默认昵称、`users.openid` 唯一约束、重复登录复用）；已有 `AuthServiceTest` / `AuthRequestParserTest` | 补齐 `avatarUrl` 可选入参及校验；补充并发首次登录幂等测试与生产 `WECHAT_LOGIN_FAILED` 契约测试；确保 `openid` 不出现在响应 |
| F1.2 用户档案更新 | `PUT /api/users/me` 目前仅支持 `nickname`；`users` 无 `avatar_url`；无头像上传与静态读取接口；`UserResponse`/`AdminUserResponse` 无 `avatarUrl`；小程序「我的」页无资料编辑与头像展示 | 扩展 `PUT /api/users/me` 支持 `avatarUrl`；新增 `POST /api/users/me/avatar` 与 `GET /api/files/avatars/{name}`；小程序「我的」页增加头像/昵称编辑与默认占位，验证拒绝授权不阻断主流程 |
| F1.3 手机号绑定 | `users` 无 `phone`；`POST /api/orders` 无 `contactPhone`，订单 `receiver_phone` 取自 `address.phone`；`AddressService` 电话校验为宽松正则 `^[0-9+\- ]{6,20}$`；`/api/admin/orders` 与 `AdminView.vue` 展示完整 `receiverPhone`；`AdminUserResponse` 无 `phone`；日志无统一脱敏函数 | 新增 `users.phone` 与脱敏函数；下单请求增加必填 `contactPhone` 并绑定用户档案与订单快照；统一手机号校验为 `^1[3-9]\d{9}$`；运营接口与页面脱敏；日志脱敏；小程序确认订单页增加手机号输入（预填已绑定号码） |
| F1.4 登录态与接口鉴权 | JWT 默认 24h 过期；`401 UNAUTHENTICATED` 统一输出；公开 GET 商品/分类/评价，受保护接口需登录；`/api/admin/**` 需 `ADMIN`；买家 403、未登录 401 已覆盖；小程序 `request.js` 401 时清会话并跳转「我的」页 | 小程序 401 增加单飞静默 `wx.login` 重新登录并复用原幂等键重试一次，失败回退手动登录；明确公开接口忽略无效 token；补充短过期令牌/过期后访问订单与退款的自动化测试 |

---

## 8. 验收映射与测试计划

> 全局约定 G-H：每条验收标准映射至少一条测试用例；下表随实施落为 OpenSpec change 的任务与测试。

| 验收 | 测试用例编号 | 层级 | 覆盖点 |
|---|---|---|---|
| F1.1 | TC-M1-01 | 后端单元 `AuthServiceTest` / `AuthRequestParserTest` | mock 登录建档、同 `code` 复用同用户、并发插入冲突复用、非法 `code`/未知字段 400、`locked` 423、`deleted` 401、默认昵称与头像 |
| F1.1 | TC-M1-02 | API/Playwright（沿用 GC-15 并扩展） | 首次 `200 { token, user }`；重复登录同 `id`/`username` 且 `admin/users` 仅 1 条；响应不含 `openid`/`password_hash`；`GET /api/auth/...` 旧接口 404 |
| F1.1 | TC-M1-03 | 后端单元（mock 微信客户端） | `mock=false` 下 `jscode2session` 失败/返回 `errcode` → `502 WECHAT_LOGIN_FAILED` 且不建用户；日志不含 `code`/`session_key` |
| F1.2 | TC-M1-04 | API/Playwright | `PUT /api/users/me` 更新昵称/头像/清空头像；空昵称、超长、非法协议、未知字段 400；幂等重放不重复写 |
| F1.2 | TC-M1-05 | API/Playwright | 上传合法 jpeg/png/webp → 200 更新 `avatarUrl` 且 `GET /api/files/avatars/{name}` 可公开读取；超大 413、非图片 415、非法文件名 404/400 |
| F1.2 | TC-M1-06 | 小程序人工验收清单 + 静态检查 | 「我的」页展示默认头像/昵称，编辑后即时更新；跳过/拒绝授权昵称头像后商品浏览、下单、支付流程完整可用 |
| F1.3 | TC-M1-07 | API/Playwright | 下单携带合法 `contactPhone` → 200/201 且 `users.phone` 更新、订单 `receiverPhone` 快照为该号码；同订单幂等重放不重复副作用 |
| F1.3 | TC-M1-08 | API/Playwright | 非法 `contactPhone`（10 位、非 `1[3-9]` 开头、含空格/字母、空值）→ 400 `INVALID_REQUEST` 且 `fieldErrors.contactPhone`；不创建订单、不修改档案与库存 |
| F1.3 | TC-M1-09 | API/Playwright + 后端日志断言 | `/api/admin/users`、`/api/admin/orders` 中手机号为 `138****0000` 形态；买家本人 `/api/orders/{orderNo}` 保留完整手机号；应用日志中不出现 11 位完整手机号 |
| F1.4 | TC-M1-10 | API/Playwright | 无 token/坏 token/过期 token 访问订单列表、订单详情、退款接口 → `401 UNAUTHENTICATED` 且统一错误契约；访问商品列表/详情/分类 → `200`（匿名与无效 token 均放行） |
| F1.4 | TC-M1-11 | API/Playwright | 买家访问 `/api/admin/**` 403；未登录 401；运营 200；锁定账号 423 `ACCOUNT_LOCKED`、注销账号 401 `ACCOUNT_DELETED` |
| F1.4 | TC-M1-12 | 小程序人工验收清单 + 单测（纯函数/模拟） | 收到 401 清除会话并单飞静默 `wx.login` 重新登录、复用原 `Idempotency-Key` 重试一次成功；重新登录失败跳转「我的」页并提示；不出现登录死循环 |
| 全量 | TC-M1-13 | 回归门禁 | `mvn test`、`frontend npm run build`、`npm run check`、`npm run test:e2e` 全绿；`mall_dev` 重置为干净种子数据 |

测试数据隔离：自动化用例通过随机 `code` 创建独立买家；使用 `contactPhone` 时按用例生成独立号码（如 `139` + 随机 8 位）并断言脱敏形态；不依赖种子账号的历史数据（`admin/admin123` 除外）。

---

## 9. 未决问题（含推荐默认方案，批准时确认）

| 编号 | 问题 | 推荐方案 | 备选 / 影响 |
|---|---|---|---|
| Q1 | `POST /api/orders` 的 `contactPhone` 是否必填？ | **必填**（符合 F1.3「在下单页提交手机号」）；确认订单页默认预填已绑定手机号。实施时同步更新既有后端单测与 E2E 的下单请求体 | 若要求向后兼容：省略 `contactPhone` 时回退使用 `address.phone` 快照（不更新 `users.phone`），但不再严格满足 F1.3 的「提交手机号」触发 |
| Q2 | 下单时 `users.phone` 的覆盖策略 | 以本次下单提交值覆盖（最新履约电话）；同一用户历史订单保留各自快照；手机号不唯一 | 如需保留多号码/历史，另建 `user_phones` 表，超出 M1 范围 |
| Q3 | 头像存储方式 | M1 后端本地磁盘（`app.upload.dir`，dev 为 `backend/uploads/avatars/`）+ 公开只读 `GET /api/files/avatars/{name}`；接口返回 `avatarUrl`，便于后续替换对象存储 | 若暂不做上传：`avatarUrl` 仅接受外部 https URL，小程序无法持久化 `chooseAvatar` 临时路径，F1.2 只能部分满足 |
| Q4 | 401 后的「重新发起授权流程」形态 | 静默 `wx.login` 重新登录并重试原请求一次；失败回退「我的」页手动授权；多个 401 单飞合并 | 每次 401 仅跳转「我的」页手动登录（体验较差，不满足「重新发起授权流程」的自动化语义） |
| Q5 | 买家本人订单详情是否脱敏手机号？ | 买家本人可见完整 `receiverPhone`；`UserResponse.phone` 返回脱敏值用于「我的」页展示；运营接口与日志全部脱敏 | 若要求最小暴露：买家订单详情也返回脱敏值，但不利于用户核对收货电话 |
| Q6 | 当前 `DELETE /api/users/me`（账号注销）与本模块 Out of Scope 冲突 | M1 保留该既有接口但不扩展、不纳入 M1 验收；后续单独评审是保留、废弃还是移除 | 若严格按 Out of Scope，可在实施 change 中标记废弃并移除测试与文档引用（属破坏性变更） |
| Q7 | 收货地址电话是否同步收紧为 11 位大陆手机号？ | 统一为 `^1[3-9]\d{9}$`（地址、资料、下单共用校验与错误文案），避免同一用户两处号码格式不一致 | 保留地址宽松校验会导致下单页与地址页校验不一致；需在批准时确认该行为变更并更新既有地址相关测试与种子/测试数据 |
| Q8 | 手机号数据库存储是否加密？ | M1 明文存储（仅 `users.phone` 与订单快照），响应与日志强制脱敏；字段级加密与密钥管理列入后续安全迭代 | 若合规要求加密：需引入密钥管理与检索方案（如确定性加密/盲索引），显著增加范围 |

---

## 10. 非功能与安全要求

- **最小暴露**：`openid`、`code`、`session_key`、`password_hash` 不进入任何响应、错误与日志；手机号仅在买家本人订单详情与内部存储中出现完整值。
- **幂等一致性**：写接口（`PUT /api/users/me`、`POST /api/users/me/avatar`、`POST /api/orders` 等）统一由 `IdempotencyFilter` 保证；401 重试复用原 `Idempotency-Key`；登录入口按 `openid` 唯一约束保证幂等。
- **上传安全**：头像文件随机命名、校验扩展名/Content-Type/文件魔数/大小；拒绝路径穿越；不提供目录枚举；错误响应不泄漏服务器路径。
- **时间与金额**：沿用平台规范——服务端 `Clock(Asia/Shanghai)` 记录 UTC+8 ISO 8601（`+08:00`），余额/订单金额沿用整数分，与本模块无关的字段保持既有契约。
- **可观测性**：鉴权失败、微信登录失败、头像上传失败记录脱敏后的结构化日志（含错误码、用户 ID、路径；不含完整手机号、`code`、`session_key`、`openid` 明文）。
- **兼容性**：新增字段均为向后兼容字段；`POST /api/orders` 增加 `contactPhone` 为契约变更（见 Q1），需同步更新既有测试与文档。

---

## 11. 实施阶段（批准后落为 OpenSpec change）

1. **数据层与配置**：`users.avatar_url` / `users.phone`、`app.upload.dir`、`uploads/avatars` 忽略规则、`schema.sql` 与生产 DDL 文档。
2. **后端身份与档案**：`wechat-login` 支持 `avatarUrl`；`PUT /api/users/me` 扩展字段校验；`POST /api/users/me/avatar` 与 `GET /api/files/avatars/{name}`；响应 DTO 增补 `avatarUrl`/`phone`。
3. **手机号绑定与脱敏**：`maskPhone` 工具；`POST /api/orders` 增加 `contactPhone` 及事务绑定；地址/资料手机号校验统一；运营用户/订单接口脱敏；日志脱敏；`AdminView.vue` 展示脱敏值。
4. **小程序端**：「我的」页资料编辑（头像/昵称）与默认档案；确认订单页履约联系电话输入与预填；`request.js` 401 单飞静默重登与幂等重试；登录态过期提示。
5. **测试**：后端单元/契约测试（TC-M1-01～TC-M1-03、TC-M1-10 部分）；更新既有订单相关单测与 E2E（GC-01/05/07/08/09/10/11/12/13/17 等请求体补 `contactPhone`）；新增 TC-M1-04～TC-M1-12 自动化与小程序人工清单；全量门禁（TC-M1-13）。
6. **文档**：更新 `docs/specs/auth-module.md`、`README.md`、OpenSpec change 规格与任务清单；`reports`/验收证据记录。

---

## 12. 参考文档

- `docs/specs/platform-conventions-migration.md`：平台全局约定与目标形态
- `openspec/changes/refactor-platform-conventions/specs/platform/spec.md`：GC-01～GC-18 平台规格
- `docs/specs/auth-module.md`：运营登录、账号状态机、幂等与安全边界
- `docs/specs/auth-api/spec.md`：认证接口契约基线（如有冲突以本规格与平台规格为准）

---

## 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v0.1 | 2026-12-31 | 首版草案：定义 M1 边界、US-1～US-3、F1.1～F1.4 验收与细则、数据模型、API、错误码、现状差距、测试映射、未决问题 Q1～Q8 与实施阶段 |
