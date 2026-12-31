# Design

## 1. 总体方案

在现有 `frontend/`（Vue 3 + Vite + Element Plus + Pinia + Vue Router + axios）内实现 posts 前端页面，不改技术栈、不引入第二套 React/Next.js 应用。

用户需求中的模板性表述按仓库实际情况等价适配：

| 需求表述 | 仓库实际情况 | 本 change 的落地方式 |
|---|---|---|
| `(auth)` 路由分组（Next.js App Router） | Vue Router 无路由分组；公开路由与 `meta.requiresAuth` 守卫并存于 `src/router/index.ts` | 新增 `/posts`、`/posts/:id` 公开路由与 `/posts/create`（`meta.requiresAuth`）路由，复用既有登录守卫与 `redirect` 回跳 |
| `lib/api/auth.ts` 的 `ApiResponse<T> + parseResponse` | 无 `lib/` 目录；既有 `src/api/http.ts`（axios + 自动 Bearer + 自动 `Idempotency-Key` + 错误封套）与 `src/api/auth.ts` | `types/index.ts` 定义 `ApiResponse<T>`，`api/http.ts` 导出 `parseResponse<T>`，新增 `api/posts.ts` 复用 axios 实例解包 `{code,message,data}` |
| React Markdown 编辑器组件（带工具栏） | 前端为 Vue 3，无法挂载 React 组件 | 选用 Vue 3 生态的 `md-editor-v3`（v7.2.1，自带工具栏、预览、中文界面；原生 HTML 默认关闭），`MarkdownEditor.vue` 包装 `MdEditor`，详情页用 `MdPreview` |
| `frontend-conventions` + `styling-conventions` | 仓库无同名文档；现有约定体现于 `src/styles/main.css`、`Element Plus` 与既有页面 | 复用 `--tb-*` 变量、`el-*` 组件与 `page-header`/`page-title`/`tb-card`/`muted`/`pagination-wrap` 等既有类，不新建第二套样式体系 |

## 2. 路由与页面

- `/posts`（`posts`）：`PostListView.vue`，公开。`onMounted` 调用 `fetchPosts(page, 20)`；展示标题、https 封面缩略图、标签（`el-tag`）、`formatDateTime(createdAt)` 与分页器；空态 `el-empty`、错误态 `el-alert` + 重试；「写文章」按钮跳 `/posts/create`。
- `/posts/:id`（`post-detail`）：`PostDetailView.vue`，公开。`fetchPost(id)`；`ApiRequestError.status === 404` 时展示「文章不存在」空态并返回列表；正文使用 `<MdPreview :model-value="post.content" language="zh-CN" preview-theme="github" />`，不手写 `v-html`；封面仅当 `https://` 开头才渲染。
- `/posts/create`（`post-create`，`meta.requiresAuth`）：`PostEditorView.vue`。既有守卫在未登录时重定向 `/login?redirect=/posts/create`，登录页 `resolveRedirect` 允许站内路径回跳；表单字段：标题（`el-input maxlength=200 show-word-limit`）、封面图 URL（`el-input type=url`，客户端校验 `https://` 与 ≤500）、标签（`el-input-tag`，`max=20`，提交时 trim 并过滤空项、每个 ≤50）、Markdown 正文（`MarkdownEditor`）。提交调用 `createPost({title, content, coverImage: cover || null, tags, status: 'published'})`，成功后 `ElMessage.success` 并 `router.push({name:'post-detail', params:{id}})`；`ApiRequestError.fieldErrors` 映射到 `title/content/coverImage/tags` 字段级错误，其他错误展示在表单内 `el-alert`。

## 3. 编辑器与依赖

新增唯一依赖 `md-editor-v3@^7.2.1`（Vue 3 Markdown 编辑器）：

- 带完整工具栏（标题/加粗/斜体/引用/列表/代码/链接/图片/表格/预览/目录/全屏等）与实时预览；`language="zh-CN"`、`preview-theme="github"`。
- 渲染安全：类型定义注明原生 HTML 默认关闭，内置 `xss` 依赖用于预览清洗；不启用原始 HTML 渲染。
- CSS 在 `main.ts` 全局引入 `md-editor-v3/lib/style.css` 一次；编辑器高度由组件类控制（480px）。

## 4. API 封装

- `types/index.ts`：`PostStatus = 'draft' | 'published'`、`Post`、`PostSavePayload`、`ApiResponse<T> = { code: string; message: string; data: T }`。
- `api/http.ts`：新增导出 `parseResponse<T>(body: ApiResponse<T>): T`，当 `body.code !== 'OK'` 或结构缺失时抛错，否则返回 `body.data`；保留既有拦截器（请求自动 Bearer、写方法自动 `Idempotency-Key`，响应错误统一转为 `ApiRequestError` 含 `code/status/fieldErrors`）。
- `api/posts.ts`：`fetchPosts(page = 1, size = 20)` → `GET /posts`、`fetchPost(id)` → `GET /posts/{id}`、`createPost(payload)` → `POST /posts`，均 `.then(res => parseResponse(res.data))`。由于 `http.ts` 已为写请求自动附加 `Idempotency-Key`，`createPost` 无需手写幂等头。

## 5. 样式与导航

- 颜色/圆角/边框全部走 `--tb-*` 变量（`--tb-orange`、`--tb-bg`、`--tb-card`、`--tb-border`、`--tb-text*`）；交互使用 Element Plus `el-button`/`el-input`/`el-input-tag`/`el-tag`/`el-form`/`el-alert`/`el-empty`/`el-pagination`。
- `App.vue` 头部扩展：已登录用户展示「文章」「后台」导航与退出；未登录访问公开文章路由时展示精简头部（品牌 + 文章 + 运营登录按钮）。`router-link` 使用 `is-active` 高亮。

## 6. 测试与验证

- 本仓库前端未配置独立单测/组件测试工具（根 `vitest` 只覆盖根 TS 工具链）；不新引入测试框架（YAGNI）。
- 验证证据：`cd frontend && npm run build`（`vue-tsc --noEmit && vite build`）退出码 0；根 `npm run check` 退出码 0；`npm run openspec:validate` 通过；dev 后端（8080）保持运行，Vite 代理（5173）可用 `curl` 验证 `/api/posts` 转发与 SPA 入口可达。按项目记忆纪律不自动执行浏览器 E2E。
