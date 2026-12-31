# posts-frontend Specification

## ADDED Requirements

### Requirement: 文章页面路由与访问控制

前端 MUST 在 Vue Router 中提供 `/posts`（公开文章列表）、`/posts/:id`（公开文章详情）与 `/posts/create`（发布页，`meta.requiresAuth`）。列表页 MUST 调用 `GET /api/posts` 分页展示已发布文章（标题、可选封面、标签、创建时间、分页器）并在无数据时展示空态；详情页 MUST 调用 `GET /api/posts/{id}` 展示标题、时间、可选封面、标签与 Markdown 正文，`404` 时展示「文章不存在」并可返回列表。未登录访问 `/posts/create` MUST 由既有守卫重定向到 `/login?redirect=/posts/create`。

#### Scenario: 公开访问文章列表与详情

- **WHEN** 未登录用户访问 `/posts`，列表非空；随后点击某篇文章进入 `/posts/:id`
- **THEN** 列表页发出 `GET /api/posts?page=1&size=20` 并渲染文章标题、标签与创建时间，渲染分页器
- **AND** 详情页发出 `GET /api/posts/{id}` 并渲染 Markdown 正文，`document.title` 语义的页面标题为文章标题；封面仅在 `https://` 地址时展示

#### Scenario: 详情不存在与未登录发布

- **WHEN** 用户访问草稿或不存在的 `/posts/999`，或未登录访问 `/posts/create`
- **THEN** `/posts/999` 展示「文章不存在」空态并提供返回文章列表入口，不渲染正文
- **AND** `/posts/create` 被路由守卫重定向到 `/login?redirect=/posts/create`，不展示发布表单

### Requirement: Markdown 编辑器与发布表单

`/posts/create` MUST 使用带工具栏的 Markdown 编辑器组件 `md-editor-v3`（`MdEditor`，中文界面、预览主题 `github`），并支持标题（去空白后 1–200 字符）、Markdown 正文（必填非空白）、封面图 URL（选填，必须 `https://` 开头且 ≤500 字符）与标签输入（`el-input-tag`，最多 20 个、每个 trim 后 1–50 字符）。提交 MUST 调用 `POST /api/posts`（`status: "published"`，`coverImage` 为空时传 `null`，标签去空白过滤空项），成功 MUST 提示并跳转 `/posts/{id}`；失败 MUST 展示错误并把后端 `fieldErrors` 回显到对应字段。

#### Scenario: 发布文章成功跳转详情

- **WHEN** 已登录运营在 `/posts/create` 填写标题「测试文章」、Markdown 正文「# 标题」、封面 `https://example.com/cover.png`、标签 `["Java","Spring"]` 并提交
- **THEN** 请求体为 `{title:"测试文章",content:"# 标题",coverImage:"https://example.com/cover.png",tags:["Java","Spring"],status:"published"}` 且请求携带 `Authorization` 与 `Idempotency-Key`
- **AND** 成功后跳转到 `/posts/{id}` 并展示新文章详情

#### Scenario: 客户端与后端校验错误回显

- **WHEN** 用户提交空标题/空正文，或后端返回 `400 INVALID_REQUEST` 且 `fieldErrors` 含 `title`/`content`/`coverImage`/`tags`/`status`
- **THEN** 客户端阻止空标题或空正文提交并展示字段错误提示
- **AND** 后端 `fieldErrors` 映射到对应表单字段错误，整体错误信息在表单内可见

### Requirement: API 封装与响应解析

前端 MUST 在 `src/api/posts.ts` 中封装 `fetchPosts`、`fetchPost`、`createPost`，统一复用 `src/api/http.ts` 的 axios 实例（自动附加 Bearer 与写请求 `Idempotency-Key`，统一错误封套）。成功响应 MUST 通过 `ApiResponse<T>` 与 `parseResponse<T>` 解析 `{code, message, data}` 并返回 `data`，`code !== "OK"` 或结构缺失时 MUST 抛出错误；业务页面 MUST NOT 直接调用 `fetch` 或手工拆解封套。

#### Scenario: 封套解析与错误传播

- **WHEN** 后端返回 `200 {"code":"OK","message":"success","data":{...}}`，或业务错误 `{"error":{"code":"...","message":"..."}}`
- **THEN** `fetchPosts`/`fetchPost`/`createPost` 返回解包后的 `data`
- **AND** 非 OK 封套抛出错误；HTTP 错误由 `http.ts` 拦截器转换为带 `code`/`status`/`fieldErrors` 的 `ApiRequestError`，页面按 `status=404` 与 `fieldErrors` 处理

### Requirement: 展示与样式约定

页面 MUST 复用仓库既有样式变量 `--tb-*`、Element Plus 组件与 `page-header`/`page-title`/`tb-card`/`muted`/`pagination-wrap` 等布局类；Markdown 正文 MUST 经 `MdPreview` 安全渲染（原生 HTML 默认关闭，不手写 `v-html`）；封面图 MUST 仅渲染 `https://` 地址；头部导航 MUST 在公开文章页可用并为已登录用户提供文章/后台入口。

#### Scenario: 样式与安全渲染约定

- **WHEN** 渲染文章列表、详情与发布页
- **THEN** 页面使用 Element Plus 组件与 `--tb-orange`/`--tb-bg`/`--tb-card`/`--tb-border` 等既有变量，不引入第二套样式体系
- **AND** 详情正文通过 `MdPreview` 渲染，`coverImage` 为 `javascript:`/`http://` 等非 `https://` 地址时不输出 `<img>`
