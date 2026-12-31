# Proposal

## Why

用户已批准 `docs/specs/m1-identity-user.md`（v0.1）：M1 身份与用户模块要求买家通过微信一键登录（同一 `openid` 幂等建档）、维护昵称与头像（可跳过授权不阻断主流程）、在下单页提交并绑定 11 位大陆手机号到用户档案与订单快照（后台与日志默认脱敏）、以及登录态过期后返回统一鉴权失败错误码并由小程序重新发起授权流程。现状与规格存在四类差距：档案缺少 `avatarUrl`/手机号字段与头像上传读取能力；`PUT /api/users/me` 只支持昵称；`POST /api/orders` 不接收 `contactPhone` 且运营订单接口/页面展示完整手机号；小程序无资料编辑、无下单手机号输入、401 仅跳转不做静默重新登录。

## What Changes

- 数据层：`users` 新增 `avatar_url`、`phone`；`schema.sql` 与生产 DDL 文档；`app.upload.dir` 上传目录与 `.gitignore` 忽略 `backend/uploads/`；multipart 限制配置。
- 后端身份与档案：`POST /api/auth/wechat-login` 接受可选 `avatarUrl`，复用已有用户时若带昵称/头像则更新档案；`PUT /api/users/me` 支持 `nickname?`/`avatarUrl?`/`phone?`（至少一个字段）并严格校验；新增 `POST /api/users/me/avatar`（multipart，≤2MB，jpeg/png/webp，校验魔数，UUID 命名）与公开只读 `GET /api/files/avatars/{name}`；`UserResponse`/`AdminUserResponse` 增加 `avatarUrl`、脱敏 `phone`。
- 手机号绑定与脱敏：统一 `^1[3-9]\d{9}$` 校验（地址、资料、下单）；`POST /api/orders` 增加必填 `contactPhone`，通过后在同一事务更新 `users.phone` 与订单 `receiver_phone` 快照；`maskPhone` 工具；运营 `/api/admin/users`、`/api/admin/orders` 返回脱敏手机号，买家本人订单详情保留完整号码；日志不输出完整手机号与 `code`/`session_key`。
- 小程序：确认订单页增加「履约联系电话」输入与校验、提交 `contactPhone`；「我的」页展示头像（默认占位）/昵称并提供昵称与头像编辑；`utils/request.js` 收到 401（非登录接口）清除会话并单飞静默 `wx.login` 重新登录、复用原 `Idempotency-Key` 重试一次，失败回退「我的」页并提示。
- 运营后台：用户表格展示脱敏手机号列，订单展开继续展示接口脱敏后的 `receiverPhone`。
- 测试与文档：更新既有后端单测与 E2E 下单请求体（补 `contactPhone`），新增后端单元/契约测试与脱敏测试；更新 README 与 `docs/specs/auth-module.md` 引用。

## Capabilities

### New Capabilities

- `identity`: 买家微信授权登录、用户档案（昵称/头像）建立与更新、手机号绑定与脱敏、登录态签发与接口鉴权（对应验收 F1.1～F1.4）。

### Modified Capabilities

无（`platform` 能力沿用 `refactor-platform-conventions`，本 change 不修改其规格；如与 GC-09 下单请求体 `{ addressId, productId, quantity }` 的契约差异按本 change 的 `identity` 增量覆盖并同步更新 E2E）。

## Impact

- 后端：`backend/src/main/java/com/xiaofandianshang/mall/**`（entity、repository、dto、service、controller、config、security）、`backend/src/main/resources/schema.sql`、`application*.yml`、`backend/src/test/**`。
- 前端：`frontend/src/views/AdminView.vue`、`frontend/src/types/index.ts`（如需要）。
- 小程序：`miniprogram/utils/request.js`、`miniprogram/utils/format.js`、`miniprogram/pages/checkout/**`、`miniprogram/pages/profile/**`、`miniprogram/pages/address/address.js`。
- 测试与文档：`tests/e2e/XiaoFanDianShang.spec.ts`、`README.md`、`docs/specs/auth-module.md`、本 change 产物。
- 数据库：`mall_dev` 需重置重建（dev）；生产手工执行 `ALTER TABLE users ADD COLUMN avatar_url VARCHAR(512) NULL, ADD COLUMN phone VARCHAR(20) NULL;`。
- 契约变更：`POST /api/orders` 请求体新增必填 `contactPhone`（Q1 推荐方案，已批准）；收货地址电话校验收紧为 11 位大陆手机号（Q7）。

## Non-Goals

不实现手机号验证码登录、买家账号密码体系、多端账号合并、账号注销扩展（`DELETE /api/users/me` 保留不纳入验收）、会员等级/积分/标签画像、用户数据导出与隐私合规自助、刷新令牌/令牌黑名单、运营后台权限分级、手机号数据库加密（Q8 明文存储 + 响应/日志强制脱敏）、对象存储接入（本地磁盘 + 公开只读接口，接口契约不变）。
