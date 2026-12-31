# Design

## 1. 总体方案

按已批准规格 `docs/specs/m1-identity-user.md`（v0.1）及其推荐默认方案 Q1–Q8 实施。技术栈沿用 Spring Boot 3.1.0（Java 21、MyBatis、MySQL 8、Spring Security、JJWT）与 Vue 3 + TypeScript + Element Plus；小程序沿用原生 WXML/WXSS/JS。实施顺序：数据层 → 后端身份与档案 → 手机号绑定与脱敏 → 小程序 → 测试与文档。

## 2. 数据层与配置

- `schema.sql`：`users` 增加 `avatar_url VARCHAR(512) NULL`、`phone VARCHAR(20) NULL`；复用 `orders.receiver_phone` 作为订单快照。生产 DDL：
  `ALTER TABLE users ADD COLUMN avatar_url VARCHAR(512) NULL, ADD COLUMN phone VARCHAR(20) NULL;`
- `User` 实体与 `UserMapper` 同步列（`COLUMNS`、`insert`），新增 `updateProfile(id, nickname, avatarUrl)`（按需更新单列或统一 set）、`updateAvatar`、`updatePhone`；用动态 `<script>` 或分列更新避免覆盖未提供字段。为单测可验证，拆成明确方法：`updateNickname`（保留）、`updateAvatar(id, avatarUrl)`、`updatePhone(id, phone)`。
- 上传目录：`app.upload.dir`（`application.yml` 默认 `${APP_UPLOAD_DIR:uploads}`，相对运行目录解析：从 `backend/` 启动即 `backend/uploads`，头像落盘子目录 `avatars/`；生产通过环境变量配置）。`.gitignore` 增加 `backend/uploads/` 与 `uploads/`。
- multipart 限制：`spring.servlet.multipart.max-file-size: 2MB`、`max-request-size: 3MB`（multipart 边界开销）；`MaxUploadSizeExceededException` 映射为 `413 PAYLOAD_TOO_LARGE`。

## 3. 后端身份与档案

- `WechatLoginRequest(code, nickname, avatarUrl)`；`AuthRequestParser.parseWechatLogin` 允许 `code`/`nickname`/`avatarUrl` 并校验 `avatarUrl`（可空；字符串 ≤512；`http(s)://` URL 或 `/api/files/avatars/` 前缀；拒绝 `javascript:`/`data:` 等）。
- `AuthService.wechatLogin`：`resolveOpenid` 后查找已有用户；存在时若请求带 `nickname`/`avatarUrl` 先更新档案（`updateNickname`/`updateAvatar`），再按状态门禁签发；首次建档写入 `avatarUrl`。并发冲突复用已存在用户（不覆盖其档案）。`resolveOpenid` 生产分支若返回 `errcode != 0` 或缺少 `openid` 抛 `502 WECHAT_LOGIN_FAILED`；不记录 `code`/`session_key`。
- `UpdateProfileRequest(nickname, avatarUrl, phone)` 用 `Optional` 语义：record 中字段为 `null` 表示「未提供」，对 `avatarUrl` 的显式 `null`/空串清空使用额外布尔标记 `avatarUrlPresent`（或解析为包装对象）。为避免复杂化，定义 `UpdateProfileRequest(String nickname, String avatarUrl, boolean avatarUrlProvided, String phone)`；`nickname` 非 null 才更新，`avatarUrlProvided=true` 时写入（`null` 清空），`phone` 非 null 时校验后写入。`AuthRequestParser.parseUpdateProfile` 允许 `nickname`/`avatarUrl`/`phone`，至少一个字段；保留 `{"nickname":""}` 非法、`{"nickname":" 新昵称 "}` 成功；空对象 `{"_request"}` 报错。
- `UserResponse(id, username, nickname, email, role, status, createdAt, avatarUrl, phone)`（`phone` 为 `maskPhone` 脱敏值）；`AdminUserResponse` 同增 `avatarUrl`、`phone`（脱敏）。`AuthService.toUserResponse` 与 `AdminService.toUserResponse` 统一调用 `PhoneUtils.maskPhone`。
- 头像上传：`UserController` 新增 `POST /api/users/me/avatar`（`@RequestPart("file") MultipartFile`），`AvatarStorageService` 负责：字段存在性与大小（≤2MB）、`Content-Type` 白名单、魔数校验（JPEG `FF D8 FF`、PNG `89 50 4E 47 0D 0A 1A 0A`、WebP `RIFF....WEBP`）、`UUID` + 扩展名写入 `app.upload.dir/avatars/`，返回 `/api/files/avatars/{uuid}.{ext}`；随后 `userMapper.updateAvatar` 并返回最新 `UserResponse`。失败清理临时内容，不写盘不改档案。
- 幂等过滤器对 `multipart/*` 请求不预读输入流（避免容器无法解析文件部分），以长度与 Content-Type 参与指纹并原样透传请求；JSON 请求体缓存上限提升至 4MB。
- 公开读取：`FileController` `GET /api/files/avatars/{name}`：`name` 必须匹配 `^[a-f0-9-]+\.(jpg|jpeg|png|webp)$` 且规范化路径必须位于头像目录内，否则 `404 ROUTE_NOT_FOUND`/`400`；返回 `ResponseEntity<Resource>`，`Content-Type` 按扩展名，`Cache-Control: public, max-age=86400`。`SecurityConfig` 显式 `permitAll`，`JwtAuthenticationFilter.isPublicRequest` 增加 `/api/files/avatars` GET，携带无效 token 忽略并返回 200。
- `GlobalExceptionHandler` 增加 `MaxUploadSizeExceededException` → `413 PAYLOAD_TOO_LARGE`；`MultipartException`/`MissingServletRequestPartException`/`MethodArgumentTypeMismatchException` 等按 `400 INVALID_REQUEST` 处理，避免落 500。

## 4. 手机号绑定与脱敏

- 新增 `service/PhoneUtils`（或 `util`）：`PHONE_PATTERN = ^1[3-9]\d{9}$`、`normalize(String)`（去空白，非法返回 null/抛业务异常）、`maskPhone(String)`（非 11 位或 null 返回 null，11 位保留前 3 后 4 中间 `****`）。
- `AddressService.validate` 的 phone 校验改为 `PhoneUtils` 规则（仍返回 400 `INVALID_REQUEST`「请输入正确的手机号」），同步更新 E2E/种子中任何非 11 位手机号。
- `OrderCreateRequest(addressId, productId, quantity, contactPhone)`；`OrderService` 注入 `UserMapper`，`create` 校验 `contactPhone` 必填且合法（`fieldErrors.contactPhone`），校验通过后在扣库存前/后同一事务内调用 `userMapper.updatePhone(userId, contactPhone)`，订单 `receiverPhone=contactPhone`。幂等重放由 `IdempotencyFilter` 在控制器前返回缓存响应，不进入 `create`，因此不会重复更新或扣库存。
- 运营脱敏：`OrderService.adminList` 使用脱敏 `toResponse(order, items, reviewed, true)`（`receiverPhone=maskPhone`），`shipOrder` 返回运营视角同样脱敏；买家 `list`/`getByOrderNo` 返回完整 `receiverPhone`。`AdminService.listUsers`/`updateUserStatus` 返回脱敏 `phone`。
- 日志：新增/修改的日志只输出错误码、用户 ID、路径；`JwtAuthenticationFilter`、`AuthService` 已有日志不含手机号/code/session_key；`OrderService` 不打印请求体；`application-dev.yml` 将 `com.xiaofandianshang.mall.repository` 日志级别设为 `INFO`，关闭 MyBatis SQL 参数日志（否则 `updatePhone`/`OrderMapper.insert`/`markCompleted` 会输出完整手机号）。
- 前端 `AdminView.vue` 用户表格新增「手机号」列显示 `row.phone || '未绑定'`（已由后端脱敏）；订单展开行继续展示 `row.receiverPhone`（后端脱敏）；`types/index.ts` 的 `User`/`AdminUser` 增加 `avatarUrl?: string | null`、`phone?: string | null`。

## 5. 小程序

- `pages/checkout`：新增 `contactPhone` 数据与输入框（「履约联系电话」，`type="number"`、`maxlength="11"`），`onShow` 优先从本地存储 `contact_phone`（上次成功提交的号码）预填，否则空白（`UserResponse.phone` 为脱敏值不可直接提交）；`onContactPhoneInput`；`submitOrder` 客户端校验 `^1[3-9]\d{9}$`，不通过 toast 并阻止提交；请求体带 `contactPhone`，成功后 `wx.setStorageSync('contact_phone', contactPhone)`。
- `pages/profile`：展示头像（`user.avatarUrl`，否则本地默认占位样式/文字）与昵称；编辑区使用 `button open-type="chooseAvatar"` 获取 `e.detail.avatarUrl` 临时路径（保存时 `wx.uploadFile` 上传到 `POST /api/users/me/avatar`，附带 `Authorization` 与 `Idempotency-Key`）与 `<input type="nickname">` 输入昵称；保存调用 `PUT /api/users/me` 更新昵称（有头像变更则先上传头像，返回的 `user` 更新本地会话），即时 `setData` 刷新；跳过/拒绝不弹错、不阻断。头像上传使用独立实现或扩展 `request.js` 的 `upload` 方法（带幂等键与 401 处理）。
- `utils/request.js`：401（非登录接口）不再直接跳转，改为 `silentRelogin()` 单飞 Promise：清会话 → `wx.login` → `POST /api/auth/wechat-login`（小程序 `wx.login` 新 code）→ `app.setSession` → 用原请求相同 headers（含原 `Idempotency-Key`）重试原请求一次；并发 401 共用同一 Promise；重试仍 401 或登录失败（含网络、`WECHAT_LOGIN_FAILED`、`ACCOUNT_LOCKED`、`ACCOUNT_DELETED`）时不再重试，`redirectToLogin()` 跳转「我的」页并按错误码展示提示（`wx.showToast` 或页面错误提示）；标记 `options._retried` 防止循环。补充 `utils/format.js` 的 `maskPhone` 仅用于展示/校验辅助（服务端仍返回脱敏值）。
- 小程序无法在无微信开发者工具环境做 UI 自动化（沿用 `refactor-platform-conventions` 设计第 6 节）；纯逻辑（手机号校验、401 单飞流程）以 Node 可执行脚本/单元测试方式验证（如有 vitest 环境外置太远，则在 `design.md` 声明：以 `node --check` 语法检查 + 手工清单 + 后端 API 自动化替代；本 change 新增 `miniprogram/utils/*` 的纯函数如可测试则以简单 Node 断言脚本作为验证，不引入新框架）。

## 6. TDD 与验证

- 后端按测试先行：`AuthServiceTest`（新增 avatarUrl、复用更新档案、并发冲突、生产失败）、`AuthRequestParserTest`（profile 新字段、微信 avatarUrl）、`OrderServiceTest`（contactPhone 必填与绑定、admin 脱敏）、`PhoneUtilsTest`、`AvatarStorageServiceTest`/`UserController` 上传校验、`GlobalExceptionHandler` 413、`AuthStateGateFilterTest` 公开头像路径。先写失败测试再实现。
- E2E（`tests/e2e/XiaoFanDianShang.spec.ts`）更新所有下单请求体补 `contactPhone` 并新增脱敏断言；按用户持久化验证纪律不自动执行浏览器 E2E，仅在 tasks 明确要求时运行；本次任务以 `mvn test`、`frontend npm run build`、`npm run check`、接口冒烟（curl）与 mysql 直查作为门禁证据。
- 小程序：`node --check` 语法检查；接口/逻辑以 curl 与后端测试覆盖；UI 交互列入人工验收清单（无微信开发者工具自动化环境，属批准规格已声明替代验证）。
