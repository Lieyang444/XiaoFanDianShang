# admin-auth Specification

## ADDED Requirements

### Requirement: 运营登录页与登录接口联通

系统 MUST 在 `/login` 提供运营账号密码登录表单，提交时调用 `POST /api/auth/login`（请求体仅含 `username`、`password`，`username` 去首尾空白），成功后 MUST 持久化 `mall_token` 与 `mall_user` 并跳转安全的站内 `redirect` 或 `/admin`；已登录 `ADMIN` 访问 `/login` MUST 重定向 `/admin`；提交期间 MUST 防止重复请求。

#### Scenario: 登录成功后进入后台

- **WHEN** 运营在 `/login` 输入正确账号与密码并点击登录
- **THEN** 前端发出 `POST /api/auth/login`，成功后将 `token` 与 `user` 写入本地存储并跳转 `/admin`
- **AND** 顶栏展示当前运营昵称与账号；随后访问 `/login` 被重定向至 `/admin`

#### Scenario: redirect 安全校验

- **WHEN** 登录页 query `redirect` 为 `//evil.com`、`https://evil.com`、`/login` 或 `/admin`
- **THEN** 登录成功后前三种情况跳转 `/admin`，`/admin` 跳转 `/admin`

#### Scenario: 提交中防重复

- **WHEN** 登录请求尚未返回时再次点击登录按钮
- **THEN** 按钮处于 loading/禁用状态且不会再次发出 `POST /api/auth/login`

### Requirement: 登录校验与错误提示

登录页 MUST 在提交前校验账号非空白与密码非空；服务端错误 MUST 映射为中文提示并展示在 `data-testid="login-error"` 内联区域：`INVALID_CREDENTIALS`→「用户名或密码错误」、`FORBIDDEN`→「仅运营账号可登录管理后台」、`ACCOUNT_LOCKED`→「账号已被锁定，请联系平台管理员」、`ACCOUNT_DELETED`→「账号已注销」；`fieldErrors` MUST 回显到对应输入项；修改输入 MUST 清除对应错误。

#### Scenario: 空值与空白校验

- **WHEN** 账号为空或纯空白、密码为空时点击登录
- **THEN** 不发出网络请求，并在对应输入项下方显示必填提示

#### Scenario: 服务端错误中文映射

- **WHEN** 提交错误凭据、非运营账号或锁定/注销账号
- **THEN** 分别显示「用户名或密码错误」「仅运营账号可登录管理后台」「账号已被锁定，请联系平台管理员」「账号已注销」
- **AND** 页面停留在 `/login` 且不写入会话

#### Scenario: 字段错误回显

- **WHEN** 后端返回 `400 INVALID_REQUEST` 且 `fieldErrors` 包含 `username` 或 `password`
- **THEN** 对应输入项下方显示该错误文本，内联错误区域显示校验失败提示

### Requirement: 会话校验与过期重定向

存在 token 访问 `/admin` 时前端 MUST 调用 `GET /api/users/me` 校验会话并刷新用户信息（同一页面生命周期内仅首次校验）；校验失败 MUST 清理 `mall_token` 与 `mall_user` 并跳转 `/login?redirect=<原路径>&reason=expired` 展示「登录已过期，请重新登录」（`data-testid="login-expired-notice"`）；非 `ADMIN` 用户 MUST 清理会话、提示「仅运营账号可访问管理后台」且不得进入 `/admin`；任意非登录接口返回 401 MUST 同样清理本地会话并跳转登录页带 `redirect` 与 `reason=expired`。

#### Scenario: 失效令牌访问后台被拦截

- **WHEN** 本地 token 已过期、无效或对应用户不存在时访问 `/admin`
- **THEN** 前端调用 `GET /api/users/me` 得到 401 后清理 `mall_token` 与 `mall_user`
- **AND** 跳转 `/login?redirect=%2Fadmin&reason=expired`，登录页展示「登录已过期，请重新登录」且不渲染后台内容

#### Scenario: 有效会话刷新用户资料

- **WHEN** 本地 token 有效但本地 `mall_user` 缺失或陈旧时访问 `/admin`
- **THEN** 前端调用 `GET /api/users/me` 并用返回资料更新 Pinia 与 `mall_user`
- **AND** 用户可进入后台，后续同一页面生命周期内的路由切换不重复校验

#### Scenario: 非运营账号被拒绝

- **WHEN** 本地 token 对应 `BUYER` 用户访问 `/admin`
- **THEN** 前端清理本地会话并提示「仅运营账号可访问管理后台」
- **AND** 跳转 `/login`，不显示后台页面

#### Scenario: 受保护接口 401 统一处理

- **WHEN** 已登录后在后台任意非 `/auth/` 接口收到 401
- **THEN** 清理 `mall_token` 与 `mall_user` 并跳转 `/login?redirect=<当前路径>&reason=expired`
- **AND** 登录成功后回到 `redirect` 指定路径

### Requirement: 退出登录与请求联通

顶栏 MUST 展示当前运营昵称与账号并提供退出登录按钮；退出 MUST 清理本地会话、提示「已退出登录」并跳转 `/login`；业务请求 MUST 自动携带 `Authorization: Bearer <token>`，非 `/auth/` 写请求 MUST 自动携带 `Idempotency-Key`。

#### Scenario: 退出登录后不能访问后台

- **WHEN** 已登录运营点击退出登录
- **THEN** `mall_token`、`mall_user` 与 Pinia 会话被清空，跳转 `/login` 并提示「已退出登录」
- **AND** 再次访问 `/admin` 被重定向至 `/login`

#### Scenario: 鉴权头与幂等键

- **WHEN** 登录后调用后台写接口（如锁定用户或新增商品）
- **THEN** 请求头包含 `Authorization: Bearer <token>` 与符合 `^[A-Za-z0-9._:-]{8,128}$` 的 `Idempotency-Key`

### Requirement: 不新增注册与保持认证边界

系统 MUST NOT 新增注册页面、注册接口或恢复买家邮箱验证页；`POST /api/auth/register` MUST 保持 `404 ROUTE_NOT_FOUND`，`/register`、`/verify-email` 访问 MUST 重定向至 `/login`；既有后端认证接口契约 MUST 保持不变。

#### Scenario: 旧注册与验证路由不可用

- **WHEN** 浏览器访问 `/register` 或 `/verify-email`，或调用 `POST /api/auth/register`
- **THEN** 页面重定向至 `/login`
- **AND** 接口返回 `404` 且 `error.code=ROUTE_NOT_FOUND`
