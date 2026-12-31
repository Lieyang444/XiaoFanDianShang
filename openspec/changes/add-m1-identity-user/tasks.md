# Tasks

## 1. 数据层与配置

- [x] 1.1 更新 `backend/src/main/resources/schema.sql`（`users.avatar_url`、`users.phone`）、`User` 实体、`UserMapper`（COLUMNS/insert/updateAvatar/updatePhone/updateProfile 相关方法）。验证：`mvn -q test` 编译通过；重置 `mall_dev` 后 `SHOW COLUMNS FROM users` 含新列。
- [x] 1.2 配置上传目录与限制：`app.upload.dir`（application.yml/dev/prod）、`spring.servlet.multipart.max-file-size=2MB`、`max-request-size=3MB`；`.gitignore` 增加 `backend/uploads/`。验证：配置读取与 `git status` 不含上传文件。

## 2. 后端身份与档案（F1.1/F1.2）

- [x] 2.1 新增 `PhoneUtils`（手机号正则校验、`normalize`、`maskPhone`）及其单元测试 `PhoneUtilsTest`（11 位脱敏、未绑定 null、非法格式）。验证：`mvn -q test -Dtest=PhoneUtilsTest`。
- [x] 2.2 扩展 `WechatLoginRequest`/`parseWechatLogin` 支持 `avatarUrl` 及校验；`AuthService.wechatLogin` 首次建档写入头像、复用用户时按请求更新昵称/头像、生产 `jscode2session` `errcode`/缺 `openid` 返回 `502 WECHAT_LOGIN_FAILED`；补充/更新 `AuthServiceTest`、`AuthRequestParserTest`（先红后绿）。验证：`mvn -q test -Dtest=AuthServiceTest,AuthRequestParserTest`。
- [x] 2.3 扩展 `UpdateProfileRequest(nickname?, avatarUrl?, phone?)` 与 `parseUpdateProfile`（至少一个字段、清空头像、拒绝非法协议/未知字段）；`AuthService.updateProfile` 按字段更新并返回脱敏 `UserResponse`；`UserResponse`/`AdminUserResponse` 增加 `avatarUrl`、`phone`。验证：`mvn -q test -Dtest=AuthServiceTest,AuthRequestParserTest`。
- [x] 2.4 新增头像上传 `POST /api/users/me/avatar`（`AvatarStorageService`：≤2MB、jpeg/png/webp、魔数校验、UUID 命名、失败不写盘不改档案）与公开读取 `GET /api/files/avatars/{name}`（防路径穿越、正确的 Content-Type 与 Cache-Control）；`GlobalExceptionHandler` 处理 `MaxUploadSizeExceededException`→413；`SecurityConfig` 与 `JwtAuthenticationFilter` 公开 `GET /api/files/avatars/**`。补充 `AvatarStorageServiceTest`/`GlobalExceptionHandler` 测试。验证：`mvn -q test`。

## 3. 手机号绑定与脱敏（F1.3）

- [x] 3.1 `OrderCreateRequest` 增加必填 `contactPhone`；`OrderService` 注入 `UserMapper`，校验后更新 `users.phone` 与订单 `receiver_phone` 快照；`AddressService` 统一手机号校验；更新 `OrderServiceTest`（contactPhone 必填/非法/绑定，先红后绿）。验证：`mvn -q test -Dtest=OrderServiceTest`。
- [x] 3.2 运营接口脱敏：`OrderService.adminList`/`shipOrder` 返回脱敏 `receiverPhone`（买家 `getByOrderNo` 保持完整）；`AdminService` 用户列表/状态返回脱敏 `phone`；补充脱敏测试。验证：`mvn -q test`。
- [x] 3.3 运营后台前端：`types/index.ts` 增加 `avatarUrl`/`phone` 字段；`AdminView.vue` 用户表格展示手机号脱敏列与头像（如适用），订单行保持接口脱敏值。验证：`cd frontend && npm run build`。

## 4. 小程序

- [x] 4.1 确认订单页 `pages/checkout` 增加「履约联系电话」输入、校验与 `contactPhone` 提交（成功后本地记录号码，下次预填）；`pages/address/address.js` 手机号校验统一为 11 位大陆手机号。验证：`node --check miniprogram/pages/checkout/checkout.js miniprogram/pages/address/address.js`。
- [x] 4.2 「我的」页 `pages/profile` 展示头像（默认占位）与昵称，提供编辑昵称/头像（`open-type="chooseAvatar"` + `wx.uploadFile` 上传头像、`PUT /api/users/me` 保存并即时刷新），跳过/拒绝不阻断。验证：`node --check miniprogram/pages/profile/profile.js`。
- [x] 4.3 `utils/request.js` 401 单飞静默 `wx.login` 重新登录并复用原 `Idempotency-Key` 重试一次，失败回退「我的」页提示并按错误码展示；`wechatLogin` 支持头像/昵称参数透传。验证：`node --check miniprogram/utils/request.js` 与逻辑走查。

## 5. 测试与回归

- [x] 5.1 更新 `tests/e2e/XiaoFanDianShang.spec.ts` 所有下单请求体补 `contactPhone`（含 helper `createOrderRaw` 默认值与非法手机号/脱敏断言场景）、类型更新；补充管理端用户手机号展示断言。验证：`npm run check`（tsc/eslint/openspec）。
- [x] 5.2 后端全量测试 `cd backend && mvn -q test` 全绿；`cd frontend && npm run build` 通过；根 `npm run check` 退出码 0。

## 6. 文档与验收

- [x] 6.1 更新 `README.md`（M1 接口、`contactPhone` 契约、生产 DDL、上传目录与配置）与 `docs/specs/auth-module.md` 关联说明；勾选本 tasks。验证：`npm run openspec:validate`。
- [x] 6.2 重置 `mall_dev`、重启 dev 后端并做 HTTP 冒烟（微信登录、PUT me、头像上传/读取、下单 contactPhone 与缺失 400、admin 列表/订单脱敏、日志无完整手机号）。验证：curl 输出与 mysql 直查结果。
- [x] 6.3 按 `harness/guardrails.md` 分阶段 git commit（message 含 `add-m1-identity-user`），汇报提交 hash 与验证证据。
