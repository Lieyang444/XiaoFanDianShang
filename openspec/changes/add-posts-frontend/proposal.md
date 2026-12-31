# Proposal

## Why

`XiaoFanDianShang` 已完成文章（posts）后端 CRUD（`docs/specs/posts-module.md`、`openspec/changes/add-posts-crud/`），但 `frontend/` 尚无文章列表、详情与发布页面，运营/作者无法在 Web 端阅读或发布文章。用户要求根据 posts 规格实现前端页面，包含页面路由、带工具栏的 Markdown 编辑器（标题 / Markdown 正文 / 封面图 URL / 标签）、`ApiResponse<T> + parseResponse` 风格 API 封装，并遵循前端与样式约定。

仓库实际前端技术栈为 Vue 3 + Element Plus + Vite + Pinia + Vue Router（`frontend/`，见已批准 `platform-conventions-migration.md`），不存在 React/Next.js 的 `(auth)` 路由分组、`lib/api/auth.ts` 或独立的 `frontend-conventions`/`styling-conventions` 文档。因此本 change 在现有 Vue 前端内按仓库既有约定落地，并对用户提及的 React/Next.js 模板点做等价适配（见 design.md）。

## What Changes

- 路由：在 `frontend/src/router/index.ts` 增加 `/posts`（公开列表）、`/posts/:id`（公开详情）、`/posts/create`（`requiresAuth`，未登录由既有守卫重定向 `/login?redirect=/posts/create`）。
- API 封装：`frontend/src/types/index.ts` 增加 `ApiResponse<T>`、`Post`、`PostSavePayload`、`PostStatus`；`frontend/src/api/http.ts` 增加 `parseResponse<T>`；新增 `frontend/src/api/posts.ts`（`fetchPosts`、`fetchPost`、`createPost`），复用既有 axios 实例（自动 Bearer、写接口自动 `Idempotency-Key`、统一错误封套）。
- Markdown 编辑器：新增依赖 `md-editor-v3`（Vue 3 Markdown 编辑器，自带工具栏与预览，原生 HTML 默认关闭）；新增 `components/MarkdownEditor.vue` 包装并全局引入样式。
- 页面：`views/PostListView.vue`（分页卡片列表、空态/错误态、写文章入口）、`views/PostDetailView.vue`（`MdPreview` 渲染正文、404 空态、仅 https 封面渲染）、`views/PostEditorView.vue`（标题、Markdown 正文、封面图 URL、标签输入；客户端校验 + 后端 `fieldErrors` 回显；提交 `status=published` 后跳详情）。
- 导航与样式：`App.vue` 头部增加文章/后台导航并支持公开文章页展示；复用 `--tb-*` CSS 变量、Element Plus 组件与 `page-header`/`page-title`/`tb-card`/`muted`/`pagination-wrap` 等既有样式类。
- 文档：新增 `openspec/changes/add-posts-frontend/`，更新 `docs/specs/posts-module.md` 与 `README.md` 前端说明。

## Capabilities

### New Capabilities

- `posts-frontend`: 文章前端页面能力——公开列表/详情路由、登录保护的发布页、带工具栏 Markdown 编辑与安全预览、`ApiResponse<T> + parseResponse` 封套解析、Element Plus 与 `--tb-*` 样式约定。

### Modified Capabilities

无（既有登录、管理后台页面与 `/api/**` 契约保持不变；仅新增路由、API 模块与页面）。

## Impact

- 前端：`frontend/package.json`、`frontend/package-lock.json`（新增 `md-editor-v3`）；`frontend/src/types/index.ts`、`frontend/src/api/http.ts`、新增 `frontend/src/api/posts.ts`、新增 `frontend/src/components/MarkdownEditor.vue`、新增 `frontend/src/views/Post{List,Detail,Editor}View.vue`、`frontend/src/router/index.ts`、`frontend/src/App.vue`、`frontend/src/main.ts`、`frontend/src/styles/main.css`。
- 文档：`docs/specs/posts-module.md`、`README.md`、本 change 产物。
- 构建：新增 `md-editor-v3` 依赖（用户要求选择 Markdown 编辑器组件），需重新 `npm install` 并验证 `frontend npm run build`。
- 无后端改动；不改动既有 `/api/**` 鉴权与幂等规则。

## Non-Goals

不实现文章编辑（PUT）与删除（DELETE）页面/入口、草稿箱或“我的文章”列表、评论/点赞/收藏、图片上传与本地文件选择、Markdown 数学公式/Mermaid 等扩展、富文本所见即所得编辑器；不引入 React/Next.js 第二套前端、不迁移现有 Vue 后台；不新增 `frontend-conventions`/`styling-conventions` 文档；不自动执行浏览器 E2E。
