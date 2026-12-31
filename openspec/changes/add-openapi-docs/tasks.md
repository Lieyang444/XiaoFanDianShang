# Tasks

## 1. OpenSpec 产物

- [x] 1.1 创建 `openspec/changes/add-openapi-docs/`（proposal、specs/api-docs/spec.md、design、tasks）并通过严格校验。验证：`npm run openspec:validate`。

## 2. 依赖与开关配置

- [x] 2.1 `backend/pom.xml` 增加 `springdoc-openapi-starter-webmvc-ui`（2.2.0）；`application.yml` 增加 `springdoc.api-docs.enabled`/`springdoc.swagger-ui.enabled`（`${OPENAPI_ENABLED:false}`）与路径；`application-dev.yml` 将两者缺省覆盖为 `${OPENAPI_ENABLED:true}`。验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test-compile`。

## 3. 文档配置与安全兼容

- [x] 3.1 新增 `config/OpenApiConfig.java`：`OpenAPI` bean（info、`bearerAuth`、错误模型 `ApiError`）与 `OperationCustomizer`（写接口自动追加必填 `Idempotency-Key`、受保护接口追加 `bearerAuth`，登录与公开只读接口除外，参数/安全要求去重）。先写 `OpenApiConfigTest` 覆盖上述行为（红→绿）。验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test -Dtest=OpenApiConfigTest`。
- [x] 3.2 `SecurityConfig` 放行 `GET /v3/api-docs/**`、`/swagger-ui/**`、`/swagger-ui.html`；`JwtAuthenticationFilter.isPublicRequest` 增加文档路径放行且不影响 `/api/**` 规则。验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test`。
- [x] 3.3 为全部控制器补充 `@Tag`/`@Operation`/`@Parameter` 中文说明，为关键 DTO 补充 `@Schema` 字段说明（不改变运行时契约）。验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test`。

## 4. 文档与全量验证

- [x] 4.1 更新 `README.md` 增加 OpenAPI 访问方式（`/swagger-ui.html`、`/v3/api-docs`）、环境开关 `OPENAPI_ENABLED`、鉴权与 `Idempotency-Key` 说明及非目标（不生成前端类型）。验证：`grep -n "OPENAPI_ENABLED" README.md`。
- [x] 4.2 全量验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test`、`cd frontend && npm run build`、根 `npm run check`；重启 dev 后端（jar）后 curl 冒烟：`GET /v3/api-docs` 含全部控制器路径、`POST /api/admin/products` 含 `bearerAuth` 与必填 `Idempotency-Key`、`POST /api/auth/login` 无幂等键且无鉴权、`GET /api/products` 无鉴权、`components.schemas` 含错误模型、控制器操作有中文 summary，`GET /swagger-ui/index.html` 返回 `200`；再以关闭开关启动验证 `/v3/api-docs` 与 `/swagger-ui/index.html` 返回 `404 ROUTE_NOT_FOUND`；最后恢复 dev 默认开启实例与干净种子（不产生业务数据）。
