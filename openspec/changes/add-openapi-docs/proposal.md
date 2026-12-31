# Proposal

## Why

后端已有 10 个控制器、约 40 个 `/api/**` 接口，当前只有 README 的表格摘要与零散规格文档，接口契约（路径、参数、请求/响应字段、鉴权方式与 `Idempotency-Key` 要求）无法机器可读地获取，联调与验收依赖人工翻文档。引入 OpenAPI 可以自动生成与代码同步的接口文档并提供可交互的 Swagger UI，降低前后端、小程序与测试的联调成本。

## What Changes

- 后端引入 `springdoc-openapi`（`springdoc-openapi-starter-webmvc-ui`），在 dev/test 环境提供 `GET /v3/api-docs`（OpenAPI 3 JSON）与 Swagger UI 页面（`/swagger-ui.html`）。
- 默认（prod 及其他未显式开启环境）关闭文档端点，可通过环境变量 `OPENAPI_ENABLED=true` 显式开启；开关不影响 `/api/**` 既有鉴权与幂等行为。
- 新增 `OpenApiConfig`：定义 API 元信息（标题、版本、描述：金额整数分、UTC+8 时间、统一错误契约、幂等与鉴权约定）、`bearerAuth`（HTTP Bearer JWT）安全方案与 `ErrorResponse` 错误模型；通过自定义 `OperationCustomizer` 为写接口自动标注必填 `Idempotency-Key` 请求头（两个登录入口除外），为需要登录的接口自动标注 `bearerAuth` 安全要求。
- 放行文档端点：`SecurityConfig` 与 `JwtAuthenticationFilter` 在开启时允许匿名读取 `/v3/api-docs/**`、`/swagger-ui/**`、`/swagger-ui.html`，且不要求幂等键。
- 为全部控制器补充 `@Tag`/`@Operation`/`@Parameter` 中文说明，为关键 DTO 补充 `@Schema` 字段说明。
- 更新 `README.md` 增加 OpenAPI 使用与开关说明。

## Capabilities

### New Capabilities

- `api-docs`: 运行时 OpenAPI 文档与 Swagger UI 的可用性、环境开关、鉴权与幂等标注、统一错误模型与文档说明。

### Modified Capabilities

无（既有 `/api/**` 路由、鉴权、幂等与响应契约保持不变）。

## Impact

- 后端：`backend/pom.xml`、`backend/src/main/java/com/xiaofandianshang/mall/config/OpenApiConfig.java`（新增）、`config/SecurityConfig.java`、`security/JwtAuthenticationFilter.java`、`controller/**`、`dto/**`、`backend/src/main/resources/application.yml`、`application-dev.yml`、新增后端单测。
- 文档：`README.md`。
- 不涉及数据库 schema、种子数据、前端、小程序与 E2E 用例变更。
- 新增运行时依赖：`springdoc-openapi-starter-webmvc-ui`（兼容 Spring Boot 3.1.x 的 2.x 版本）。

## Non-Goals

不生成前端/小程序 TypeScript 类型或客户端 SDK；不增加 OpenAPI 契约测试或响应 Schema 自动校验；不引入 API 网关、接口版本化、OAuth2 授权码流程；不改变任何现有接口的路径、请求/响应结构、登录、鉴权、幂等或错误契约；不默认在生产环境公开文档；不补充未实现接口的文档。
