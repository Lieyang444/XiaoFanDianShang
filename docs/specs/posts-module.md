# 文章（posts）模块规格

- 版本：v0.1
- 日期：2026-12-31
- 适用仓库：`XiaoFanDianShang`
- 对应 change：`openspec/changes/add-posts-crud/`

## 1. 目标

在 `XiaoFanDianShang` 后端新增文章（posts）CRUD：`PostEntity` 继承 `BaseEntity`，响应继承 `BaseResponse`，严格三层架构（Controller → Service → Repository/Mapper）与 DTO 分离，禁止向接口返回 Entity；写操作需 JWT 认证，读操作公开。

## 2. 数据模型

`posts` 表（`backend/src/main/resources/schema.sql`）：

| 列 | 类型 | 约束/说明 |
|---|---|---|
| `id` | `BIGINT PRIMARY KEY AUTO_INCREMENT` | 主键 |
| `author_id` | `BIGINT NOT NULL` | 外键 `users(id) ON DELETE CASCADE` |
| `title` | `VARCHAR(200) NOT NULL` | 去空白后 1–200 字符 |
| `content` | `MEDIUMTEXT NOT NULL` | Markdown 正文，非空白且 ≤100000 字符 |
| `cover_image` | `VARCHAR(500) NULL` | 可选，必须为 `https://` 开头地址 |
| `tags` | `JSON NOT NULL` | 字符串数组，最多 20 个、每个 1–50 字符 |
| `status` | `VARCHAR(16) NOT NULL DEFAULT 'draft'` | `CHECK (status IN ('draft','published'))` |
| `created_at` / `updated_at` | `DATETIME(3) NOT NULL` | 服务端 `Clock` 写入，UTC+8 |

索引：`idx_posts_status_created (status, created_at)`、`idx_posts_author (author_id)`。

## 3. 接口契约

| 方法 | 路径 | 认证 | 说明 |
|---|---|---|---|
| GET | `/api/posts?page=1&size=20` | 否 | 公开列表，仅 `status=published`，按 `createdAt DESC, id DESC` 排序；`size` 默认 20、超过 50 钳制为 50；非法分页返回 `400 INVALID_REQUEST`（`fieldErrors` 指向 `page`/`size`） |
| GET | `/api/posts/{id}` | 否 | 公开详情，仅 `published`；草稿与不存在统一 `404 NOT_FOUND`「文章不存在」 |
| POST | `/api/posts` | 是（`Idempotency-Key` 必填） | 创建文章（`201`）；`authorId` 取自登录主体，`status` 缺省 `draft`，`tags` 缺省 `[]` |
| PUT | `/api/posts/{id}` | 是（`Idempotency-Key` 必填） | 全量更新（`200`）；判定序：字段校验 → 404 → 403（非作者）；`status` 省略/空白保持原值，`coverImage` 与 `tags` 省略即清空 |
| DELETE | `/api/posts/{id}` | 是（`Idempotency-Key` 必填） | 物理删除（`204` 空体）；仅作者本人 |

请求体（POST/PUT）：`{ "title": "...", "content": "Markdown...", "coverImage": "https://...", "tags": ["a"], "status": "draft" | "published" }`。白名单外字段（含 `authorId`）返回 `400 INVALID_REQUEST`。

成功响应封套（继承 `dto/BaseResponse`）：

```json
{ "code": "OK", "message": "success", "data": { "...": "..." } }
```

- `PostResponse.data`：`PostDto` = `{ id, authorId, title, content, coverImage, tags, status, createdAt, updatedAt }`
- `PostListResponse.data`：`PageResponse<PostDto>` = `{ items, total, page, size }`
- 错误响应保持既有 `{ "error": { "code", "message", "fieldErrors"? } }`。

字段校验（失败 `400 INVALID_REQUEST` + `fieldErrors`，无副作用）：`title` 去空白 1–200；`content` 非空白 ≤100000；`coverImage` 可空，非空必须为 `https://` 有效地址且 ≤500；`tags` 数组 ≤20 项且每项 trim 后 1–50 字符；`status` 仅 `draft`/`published`。

## 4. 安全与幂等

- `SecurityConfig`：`GET /api/posts/**` `permitAll()`；其余 `/api/posts/**` `authenticated()`。
- `JwtAuthenticationFilter`：Bearer 提取与账号状态门禁沿用现有实现，GET `/api/posts` 归为公开请求。
- `PostController` 通过 `@AuthenticationPrincipal UserPrincipal` 取当前用户 ID，不自行解析请求头，也不接受请求体中的 `authorId`。
- 写接口遵守平台幂等规则（`Idempotency-Key` 必填，缺失 `400 IDEMPOTENCY_KEY_REQUIRED`，同键同指纹重放首次 2xx 响应，不同指纹 `409 IDEMPOTENCY_KEY_REUSED`）。

## 5. 前端页面（Vue 3 + Element Plus）

仓库现有前端为 Vue 3（`frontend/`），无 React/Next.js 与 `(auth)` 路由分组，前端按既有约定等价落地（对应 change：`openspec/changes/add-posts-frontend/`）：

| 路由 | 页面 | 访问控制 | 说明 |
|---|---|---|---|
| `/posts` | `PostListView.vue` | 公开 | 分页（20/页）展示已发布文章标题、https 封面缩略图、标签、创建时间；空态/错误态；「写文章」入口 |
| `/posts/:id` | `PostDetailView.vue` | 公开 | 标题、时间、标签、https 封面与 `MdPreview` 渲染的 Markdown 正文；404 展示「文章不存在」 |
| `/posts/create` | `PostEditorView.vue` | 需登录（`meta.requiresAuth`，未登录跳 `/login?redirect=/posts/create`） | 标题（≤200）、Markdown 正文（`md-editor-v3` 工具栏编辑器）、封面图 URL（https）、标签（`el-input-tag`，≤20 个、每个 ≤50 字符）；提交 `status=published` 后跳详情 |

- 依赖：`md-editor-v3@^7.2.1`（Vue 3 Markdown 编辑器，带工具栏/预览，原生 HTML 默认关闭）；样式在 `main.ts` 引入 `md-editor-v3/lib/style.css`。
- API 封装：`frontend/src/types/index.ts` 定义 `ApiResponse<T>`、`Post`、`PostSavePayload`；`frontend/src/api/http.ts` 导出 `parseResponse<T>` 解包 `{code,message,data}`；`frontend/src/api/posts.ts` 提供 `fetchPosts`、`fetchPost`、`createPost`，复用 axios 实例（自动 Bearer 与写请求 `Idempotency-Key`）。
- 校验与错误：表单客户端校验标题/正文/封面 URL/标签；后端 `400 INVALID_REQUEST` 的 `fieldErrors` 回显到对应字段，其它错误在表单内展示。
- 样式约定：复用 `--tb-*` CSS 变量、Element Plus 组件与 `page-header`/`page-title`/`tb-card`/`muted`/`pagination-wrap` 既有类；详情正文仅经 `MdPreview` 安全渲染，封面仅渲染 `https://` 地址。

## 6. 验收与验证

- 自动化测试：后端 `PostServiceTest`、`PostResponseContractTest`、`OpenApiConfigTest`、`AuthStateGateFilterTest`。
- 命令：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test`、`cd frontend && npm run build`、根 `npm run check`、`npm run openspec:validate`。
- dev 冒烟：重启 dev 后端，验证公开读、401、创建/更新/删除、403、幂等键与 OpenAPI 标注；不自动执行浏览器 E2E。

## 7. 非目标

不做评论/点赞/收藏、搜索筛选、审核流、封面图上传、文章编辑/删除页面；不修改既有模块契约；不引入 JPA/Flyway 等新依赖；不引入 React/Next.js 第二套前端；不自动执行浏览器 E2E。
