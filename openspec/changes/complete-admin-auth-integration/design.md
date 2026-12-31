# Design

## 1. 总体方案

按已确认范围（Web 管理后台、不新增注册）在既有 Vue 3 + Pinia + Vue Router + Element Plus 前端上补齐 auth 页面与现有后端 `POST /api/auth/login`、`GET /api/users/me`、`/api/admin/**` 的联通，不改后端契约。改动集中在五处：HTTP 层会话清理与 401 统一处理、Pinia 会话校验、路由守卫、登录页表单/错误处理、顶栏退出。

## 2. 关键技术选择

- **401 统一处理**：`http.ts` 维护 `setUnauthorizedHandler(handler)`。拦截器在非 `/auth/` 请求返回 401 时清理 `mall_token` 与 `mall_user`；若请求未标记 `skipAuthHandler` 则调用已注册 handler（由 `router/index.ts` 注册：`auth.logout()` + `router.replace({ name:'login', query:{ redirect, reason:'expired' } })`），未注册时回退 `window.location.href` 跳转。相比拦截器直接操作 `window.location`，回调方式可由路由守卫接管，避免同一页面生命周期内重复整页刷新，并保留 `redirect` 与过期原因。
  - 备选：在 `http.ts` 直接 import router/store。会导致 `http → router → store → api/auth → http` 循环依赖，放弃。
- **会话校验**：`store/auth.ts` 新增 `sessionVerified` 内存标志与 `ensureSession()`。登录成功时置 `true`；页面刷新后首次进入 `requiresAuth` 路由时由路由守卫 `await auth.ensureSession()` 调用 `GET /api/users/me`（请求带 `skipAuthHandler: true`，避免拦截器抢先跳转），成功后 `setUser` 并置 `true`，失败则 `logout()` 返回 `false`。守卫据结果重定向登录页并带 `reason=expired`。`refreshProfile()` 保留为 `ensureSession()` 的兼容封装。
  - 备选：`main.ts` 全局启动时校验。会阻塞首屏且未登录用户也会发请求，不如路由守卫按需校验。
- **登录页错误展示**：`utils/auth.ts` 提供纯函数 `resolveRedirect(raw)`（仅接受以 `/` 开头、非 `//` 开头且不为 `/login` 的站内路径，否则返回 `/admin`）与 `authErrorMessage(error)`（按 `code` 映射中文文案）。登录页使用 Element Plus 表单规则做必填/空白校验，提交时调用 `auth.login()`；失败时把 `fieldErrors` 写入 `serverErrors` 回显到对应 `el-form-item`，并在 `data-testid="login-error"` 的 `el-alert` 展示统一提示。保留原有输入框 placeholder、`data-testid`（`login-username`/`login-password`/`login-submit`）与按钮文案「登录」，避免破坏既有 E2E 选择器。
- **过期提示**：401 跳转统一附带 `reason=expired`，登录页读取 query 显示 `data-testid="login-expired-notice"` 的 warning 提示，不阻塞交互。
- **退出登录**：`App.vue` 顶栏增加 `data-testid="header-user"` 与 `data-testid="logout-btn"`，退出清理本地会话后 `ElMessage.success('已退出登录')` 并 `router.replace({ name:'login' })`；后端无状态 JWT 无登出接口，客户端丢弃令牌即视为退出（与 `docs/specs/auth-module.md` 一致）。
- **请求头**：沿用现有 `http.ts` 请求拦截器：自动附加 `Authorization: Bearer <token>`，非 `/auth/` 写请求自动生成 `Idempotency-Key`（重试复用已有键），本 change 不改变该行为，仅补充验证。

## 3. 文件落位与影响

- `frontend/src/api/http.ts`：导出 `USER_STORAGE_KEY`、`clearStoredSession()`、`setUnauthorizedHandler()`；`skipAuthHandler` 配置；401 同时清 `mall_token`/`mall_user`；错误对象保留 `code`/`status`/`fieldErrors`，网络异常统一文案。
- `frontend/src/api/auth.ts`：`fetchMe()` 传入 `skipAuthHandler: true`；`login` 不变。
- `frontend/src/store/auth.ts`：使用 `USER_STORAGE_KEY`；新增 `ensureSession`、`sessionVerified`；`logout` 清理存储；`refreshProfile` 委托 `ensureSession`。
- `frontend/src/router/index.ts`：注册 401 回调；`beforeEach` 改为异步守卫，执行会话校验与非管理员拦截；`guestOnly` 保留。
- `frontend/src/utils/auth.ts`（新增）：`resolveRedirect`、`authErrorMessage`。
- `frontend/src/views/LoginView.vue`：表单规则、内联错误/过期提示、`redirect` 解析、防重复提交。
- `frontend/src/App.vue`：顶栏显示条件、退出提示与测试标识。
- `frontend/src/styles/main.css`：登录页错误/提示间距样式（沿用 `auth-card__hint` 视觉）。
- 后端、数据库、小程序、E2E 用例均不改动（既有 E2E 选择器与路由重定向行为保持兼容）。

## 4. TDD 例外与验证方式

- 前端项目没有单元测试框架/运行器（`frontend/package.json` 仅 `dev/build/preview/type-check`），引入 Vitest + Vue Test Utils 属于本 change 之外的新依赖与范围；本 change 不为前端 UI 改动新增测试框架（依据 `openspec/config.yaml`：无法自动化验收须说明理由与替代验证）。
- 替代验证：
  1. `cd frontend && npm run build`（`vue-tsc --noEmit && vite build`）保证模板/类型/打包通过；
  2. 根 `npm run check`（lint、typecheck、Vitest、build、OpenSpec 严格校验）通过；
  3. 经 Vite 代理 `http://localhost:5173/api/**` 用 curl 冒烟：登录成功（admin/admin123）、错误凭据 401、买家账号 403、锁定/注销账号 423/401、`GET /api/users/me` 携带 token 返回运营资料、无 token 401 UNAUTHENTICATED、`/api/auth/register` 404、`/register` 页面直达重定向 `/login`（通过前端开发服务器路由回退页面访问验证静态壳）；
  4. 人工验收清单（需在浏览器演示时执行）：未登录 `/admin` → 登录页；错误密码显示内联「用户名或密码错误」；正确登录进入后台且刷新后顶栏仍显示运营资料；删除/篡改 `mall_token` 刷新 `/admin` 跳转 `/login?redirect=/admin&reason=expired` 并显示过期提示；点退出登录回 `/login` 且再访问 `/admin` 被拦截；控制台网络面板确认写请求带 `Idempotency-Key`。
- 按项目验证纪律不自动运行 Playwright 浏览器 E2E；若后续需要，可将上述人工清单补为 E2E 用例并在重置库、启动双端后运行。
