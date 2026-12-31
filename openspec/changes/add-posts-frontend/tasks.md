# Tasks

## 1. OpenSpec 产物与文档

- [x] 1.1 创建 `openspec/changes/add-posts-frontend/`（proposal、specs/posts-frontend/spec.md、design、tasks）并更新 `docs/specs/posts-module.md` 前端章节。验证：`npm run openspec:validate` 通过。

## 2. 依赖、类型与 API 封装

- [x] 2.1 在 `frontend/` 安装 `md-editor-v3` 并在 `frontend/src/main.ts` 引入 `md-editor-v3/lib/style.css`；`types/index.ts` 增加 `PostStatus`/`Post`/`PostSavePayload`/`ApiResponse<T>`；`api/http.ts` 新增 `parseResponse<T>`；新增 `api/posts.ts`（`fetchPosts`/`fetchPost`/`createPost`）。验证：`cd frontend && npm run type-check`。
- [x] 2.2 `frontend/src/router/index.ts` 增加 `/posts`、`/posts/create`（`meta.requiresAuth`）、`/posts/:id` 路由；`App.vue` 增加文章/后台导航与公开文章页头部展示，`styles/main.css` 补充导航与文章页样式。验证：`npm run type-check`。

## 3. 页面与组件

- [x] 3.1 新增 `frontend/src/components/MarkdownEditor.vue`（包装 `md-editor-v3` 的 `MdEditor`，v-model、中文、github 预览主题）。验证：`npm run type-check`。
- [x] 3.2 新增 `frontend/src/views/PostListView.vue`（公开分页列表、空态/错误态、写文章入口）与 `frontend/src/views/PostDetailView.vue`（公开详情、`MdPreview` 渲染、404 空态、https 封面）。验证：`npm run type-check`。
- [x] 3.3 新增 `frontend/src/views/PostEditorView.vue`（标题、Markdown 正文、封面图 URL、标签输入；客户端校验 + 后端 `fieldErrors` 回显；发布后跳详情）。验证：`npm run type-check`。

## 4. 构建与验收

- [x] 4.1 更新 `README.md` 前端说明与本文档勾选。验证：`cd frontend && npm run build`、根 `npm run check` 退出码 0。
- [x] 4.2 联调冒烟：确认后端 8080 与 Vite 5173 可用，`curl` 验证 SPA 入口与 `/api/posts` 代理转发；不自动执行浏览器 E2E。验证：命令输出与退出码。
