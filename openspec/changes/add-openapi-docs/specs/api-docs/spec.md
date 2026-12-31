# api-docs Specification

## ADDED Requirements

### Requirement: 运行时 OpenAPI 文档与 Swagger UI

系统 MUST 在 dev 环境（或显式设置 `OPENAPI_ENABLED=true` 时）通过 `springdoc-openapi` 提供 `GET /v3/api-docs`（OpenAPI 3 JSON）与 Swagger UI 页面（`/swagger-ui.html` 及其 `/swagger-ui/**` 资源）。文档 MUST 覆盖现有全部 `/api/**` 控制器端点。

#### Scenario: dev 环境可访问 OpenAPI 文档与 Swagger UI

- **WHEN** 后端以 `dev` profile 启动后请求 `GET /v3/api-docs`
- **THEN** 返回 `200` 且响应为合法 OpenAPI JSON，`paths` 包含认证、用户、商品、分类、地址、订单、退款、评价、运营与文件读取的全部现有 `/api/**` 路径
- **AND** 请求 `GET /swagger-ui.html` 可跳转并加载 Swagger UI 页面（`GET /swagger-ui/index.html` 返回 `200`）

### Requirement: 生产默认关闭与环境开关

系统 MUST 默认关闭文档端点（prod profile 及未显式开启环境），`springdoc.api-docs.enabled` 与 `springdoc.swagger-ui.enabled` MUST 受环境变量 `OPENAPI_ENABLED` 控制且缺省为 `false`，仅 `dev` profile 将缺省值覆盖为 `true`。关闭时访问文档端点 MUST 返回 `404 ROUTE_NOT_FOUND`。

#### Scenario: 未开启时文档端点不可访问

- **WHEN** 后端以默认关闭配置（如 `OPENAPI_ENABLED=false` 的 dev 启动或 prod profile）请求 `GET /v3/api-docs` 与 `GET /swagger-ui/index.html`
- **THEN** 均返回 `404`，错误码为 `ROUTE_NOT_FOUND`
- **AND** `/api/**` 既有接口行为、鉴权与幂等要求不受影响

### Requirement: 文档端点访问与既有安全行为兼容

开启文档端点时，系统 MUST 允许匿名 `GET` 访问 `/v3/api-docs/**`、`/swagger-ui/**` 与 `/swagger-ui.html`，MUST NOT 要求 `Idempotency-Key`；不得放宽或改变 `/api/**` 原有的公开/登录/`ADMIN` 权限规则与幂等过滤器范围。

#### Scenario: 匿名访问文档不影响接口鉴权

- **WHEN** 匿名客户端在开启文档端点的 dev 环境访问 Swagger UI 与 `/v3/api-docs`，随后匿名请求 `GET /api/admin/products`
- **THEN** 文档端点返回 `200` 且无需 `Authorization` 与 `Idempotency-Key`
- **AND** `GET /api/admin/products` 仍返回 `401 UNAUTHENTICATED`，买家写接口仍要求 `Idempotency-Key`

### Requirement: 鉴权与幂等标注

文档 MUST 定义 `bearerAuth`（HTTP Bearer JWT）安全方案：`/api/admin/**` 与需登录买家接口标注 `bearerAuth`，公开接口（认证登录、公开商品/分类/文件读取）不要求。除 `/api/auth/login` 与 `/api/auth/wechat-login` 外，所有 `/api/**` 写方法（POST/PUT/PATCH/DELETE）MUST 在文档中自动标注必填 `Idempotency-Key` 请求头。

#### Scenario: 运营写接口与登录接口的文档标注正确

- **WHEN** 读取 `/v3/api-docs` 中 `POST /api/admin/products`、`PUT /api/admin/products/{id}` 与 `POST /api/auth/login` 的操作定义
- **THEN** 前两者包含 `bearerAuth` security 要求与必填 `Idempotency-Key` header 参数
- **AND** `POST /api/auth/login` 不含 `Idempotency-Key` 参数且不要求 `bearerAuth`
- **AND** 公开接口 `GET /api/products` 不要求 `bearerAuth`

### Requirement: 统一错误模型与文档元信息

文档 MUST 在 `components.schemas` 中定义统一错误响应模型（`error.code`、`error.message`、`error.fieldErrors`），并在 `info.description` 说明金额整数分、UTC+8 时间、统一错误契约、`Idempotency-Key` 与 Bearer 鉴权约定。全部控制器 MUST 具备中文 `tag` 与 `operation` 摘要，文件上传端点 MUST 以 `multipart/form-data` 请求体呈现。

#### Scenario: 文档包含错误模型与中文接口说明

- **WHEN** 读取 `/v3/api-docs` 的 `info`、`components.schemas` 与各控制器操作
- **THEN** `info.description` 包含金额整数分、UTC+8 时间、错误契约、幂等与鉴权说明
- **AND** `components.schemas` 包含统一错误模型且每个控制器操作均有中文 `summary` 与 `tags`
- **AND** `POST /api/admin/products/images` 与 `POST /api/users/me/avatar` 的请求体类型为 `multipart/form-data`
