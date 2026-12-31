# Tasks

## 1. OpenSpec 产物

- [x] 1.1 创建 `openspec/changes/complete-admin-auth-integration/`（proposal、specs/admin-auth/spec.md、design、tasks）并通过严格校验。验证：`npm run openspec:validate`。

## 2. 前端会话与请求层

- [x] 2.1 更新 `frontend/src/api/http.ts`：导出 `USER_STORAGE_KEY`、`clearStoredSession`、`setUnauthorizedHandler`，支持 `skipAuthHandler`；401（非 `/auth/`）清理 `mall_token` 与 `mall_user` 并通过回调/回退跳转 `/login?redirect=<当前路径>&reason=expired`；网络异常统一提示。验证：`cd frontend && npm run type-check`。
- [x] 2.2 更新 `frontend/src/api/auth.ts` 与 `frontend/src/store/auth.ts`：`fetchMe` 使用 `skipAuthHandler`；新增 `ensureSession`（首次进入受保护路由调用 `GET /api/users/me` 校验并刷新用户，失败清理会话）；`refreshProfile` 委托 `ensureSession`；`logout` 清理全部本地会话。验证：`npm run type-check`。
- [x] 2.3 更新 `frontend/src/router/index.ts`：注册 401 回调（清理会话并跳转登录页带 `redirect` 与 `reason=expired`）；`beforeEach` 改为异步守卫，对 `requiresAuth` 路由执行 `ensureSession` 校验、非 `ADMIN` 清理并提示「仅运营账号可访问管理后台」、失败跳转 `/login?redirect=<原路径>&reason=expired`；保留 `guestOnly` 与既有 `/register`、`/verify-email` 重定向行为。验证：`npm run type-check`。

## 3. 登录页与顶栏

- [x] 3.1 新增 `frontend/src/utils/auth.ts`：`resolveRedirect`（仅允许站内安全路径，拒绝 `//`、外部 URL、`/login`，默认 `/admin`）与 `authErrorMessage`（`INVALID_CREDENTIALS`/`FORBIDDEN`/`ACCOUNT_LOCKED`/`ACCOUNT_DELETED`/`INVALID_REQUEST`/网络错误中文映射）。验证：`npm run type-check`。
- [x] 3.2 重写 `frontend/src/views/LoginView.vue`：Element Plus 表单必填/空白校验、提交防重、内联错误 `data-testid="login-error"`、`fieldErrors` 回显、过期提示 `data-testid="login-expired-notice"`、安全 redirect 跳转；保留原 placeholder、`data-testid`（`login-username`/`login-password`/`login-submit`）与按钮文案。同步补充 `frontend/src/styles/main.css` 样式。验证：`npm run type-check` 与 `npm run build`。
- [x] 3.3 更新 `frontend/src/App.vue`：顶栏仅在已登录非登录页显示，展示当前运营昵称/账号（`data-testid="header-user"`）与退出按钮（`data-testid="logout-btn"`）；退出清理会话、提示「已退出登录」并跳转 `/login`。验证：`npm run build`。

## 4. 验证与文档

- [x] 4.1 执行 `cd frontend && npm run build` 与根 `npm run check`，确认退出码 0 且 OpenSpec 严格校验通过。验证：命令输出。
- [x] 4.2 经 Vite 代理 `http://localhost:5173/api/**` 冒烟登录与会话：运营登录 200、错误凭据 401 `INVALID_CREDENTIALS`、买家账号 403 `FORBIDDEN`、锁定账号 423 `ACCOUNT_LOCKED`、`GET /api/users/me` 带 token 200、无 token 401 `UNAUTHENTICATED`、`POST /api/auth/register` 404，以及 `/register`/`/verify-email` 页面重定向到 `/login`。验证：curl 输出；冒烟后清理测试数据（锁定/注销测试买家需恢复或使用独立随机数据，保持种子数据干净）。
- [x] 4.3 更新 `README.md` 前端认证说明与 `docs/specs/auth-module.md` 引用；勾选本 tasks。验证：`npm run openspec:validate` 与 `git diff --stat`。
