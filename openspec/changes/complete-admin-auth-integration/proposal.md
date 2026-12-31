# Proposal

## Why

Web 管理后台目前只有简版登录页：登录提交仅调用 `POST /api/auth/login` 并在失败时弹 toast，没有字段级校验与服务端 `fieldErrors` 回显；`store.refreshProfile()` 从未被调用，本地 token 过期或伪造时 `/admin` 仍可渲染页面再被接口 401 打断；401 拦截只清理 `mall_token`，残留 `mall_user`，重定向不带过期原因；退出登录无提示。需要按已批准范围（仅 Web 管理后台、不新增注册）把登录与会话页面和现有后端认证接口完整联通。

## What Changes

- 登录页（`frontend/src/views/LoginView.vue`）：必填与空白校验、提交防重、内联错误区域（`login-error`）、服务端错误码中文映射（`INVALID_CREDENTIALS`/`FORBIDDEN`/`ACCOUNT_LOCKED`/`ACCOUNT_DELETED`/`INVALID_REQUEST`）、`fieldErrors` 字段回显、安全 `redirect` 校验（拒绝 `//evil.com`、外部 URL、`/login`）、`reason=expired` 过期提示（`login-expired-notice`）。
- 会话管理（`frontend/src/api/http.ts`、`frontend/src/store/auth.ts`、`frontend/src/router/index.ts`）：401 同时清理 `mall_token` 与 `mall_user` 并统一通过回调跳转登录页（带 `redirect` 与 `reason=expired`）；路由守卫在需要认证的页面首次进入时调用 `GET /api/users/me` 校验会话并刷新用户，失败/非 `ADMIN` 清理会话并回登录页；保留写请求 `Idempotency-Key` 与 Bearer 自动附加。
- 顶栏与退出（`frontend/src/App.vue`）：展示当前运营昵称/账号，退出登录清理会话、提示「已退出登录」并跳转 `/login`。
- 文档与验证：新增 `openspec/changes/complete-admin-auth-integration/` 产物；更新 `README.md` 前端认证说明与 `docs/specs/auth-module.md` 引用；验证以 `frontend npm run build`、根 `npm run check` 与经 Vite 代理的登录/会话/401/退出 HTTP 冒烟为准。
- 后端：不改动任何认证接口与数据模型（`/api/auth/login`、`/api/auth/wechat-login`、`/api/users/me` 契约保持不变）。

## Capabilities

### New Capabilities

- `admin-auth`: Web 管理后台登录、会话校验/过期处理、退出登录及与后端认证接口联通的页面行为。

### Modified Capabilities

无（不修改 `platform` 与 `identity` 规格；`/register`、`/verify-email` 保持重定向登录页，`/api/auth/register` 保持 404）。

## Impact

- 前端：`frontend/src/views/LoginView.vue`、`frontend/src/App.vue`、`frontend/src/router/index.ts`、`frontend/src/store/auth.ts`、`frontend/src/api/http.ts`、`frontend/src/api/auth.ts`、`frontend/src/utils/auth.ts`、`frontend/src/styles/main.css`。
- 文档：`README.md`、`docs/specs/auth-module.md`、本 change 产物。
- 测试/验证：`frontend npm run build`、`npm run check`、经 `http://localhost:5173/api/**` 的 curl 冒烟；沿用不自动执行浏览器 E2E 的验证纪律，人工验收清单写入 `design.md`。
- 无数据库、无后端接口与配置变更。

## Non-Goals

不新增注册页面/注册接口/找回密码/修改密码/刷新令牌；不恢复已移除的买家邮箱验证页面；不改变后台业务标签页与接口；不改小程序端；不新增前端测试框架依赖。
