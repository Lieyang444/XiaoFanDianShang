# Design

## 1. 总体方案

在现有 Spring Boot 3.1.0 后端引入 `org.springdoc:springdoc-openapi-starter-webmvc-ui:2.2.0`（2.x 系列兼容 Spring Boot 3.1，内嵌 Swagger UI WebJar），通过配置开关仅在生产默认关闭、dev 默认开启；用 `OpenApiConfig` 定义文档元信息、安全方案、错误模型与 `OperationCustomizer` 自动标注鉴权与 `Idempotency-Key`；再为控制器与关键 DTO 补充中文注解。前端、小程序、数据库与 E2E 不改动。

备选方案与取舍：
- **静态 `docs/openapi.yaml`**：无运行时依赖，但与代码易脱节、需手工维护；在线生成直接反映控制器与 DTO 实际结构，更符合「与代码同步」诉求。
- **springfox**：仅支持到 Spring Boot 2.x，不可用。
- **springdoc 2.1.x**：同样兼容 Boot 3.1，选 2.2.0 以获取更完整的参数/多部分表单支持；实施时先运行 `mvn -q test-compile` 确认依赖可解析且无冲突。
- **手工给每个操作写 `@SecurityRequirement`/`@Parameter`**：易漏且重复；用 `OperationCustomizer` 按路径与方法统一注入，保证「写接口必有幂等键、受保护接口必有鉴权」的一致性，并可用单测覆盖。

## 2. 依赖与配置

- `backend/pom.xml` 增加 `springdoc-openapi-starter-webmvc-ui`（版本属性 `<springdoc.version>2.2.0</springdoc.version>`）。
- `backend/src/main/resources/application.yml`：
  ```yaml
  springdoc:
    api-docs:
      enabled: ${OPENAPI_ENABLED:false}
      path: /v3/api-docs
    swagger-ui:
      enabled: ${OPENAPI_ENABLED:false}
      path: /swagger-ui.html
  ```
- `application-dev.yml` 覆盖 `springdoc.api-docs.enabled: ${OPENAPI_ENABLED:true}` 与 `springdoc.swagger-ui.enabled: ${OPENAPI_ENABLED:true}`（dev 默认开启，仍可用环境变量关闭）。prod 沿用 `application.yml` 缺省关闭；当前仓库无 `test` profile 与加载 Spring 上下文的测试，不额外新建 `application-test.yml`（如未来使用 test profile，可通过 `OPENAPI_ENABLED=true` 开启）。
- `spring.web.resources.add-mappings: false` 不影响 Swagger UI：springdoc 的 `SwaggerConfig` 会注册自己的 `/swagger-ui/**` 资源处理器；冒烟时以 `GET /swagger-ui/index.html` 返回 `200` 验证。
- 关闭时 springdoc 不注册端点，请求落入 MVC 无处理器 → `GlobalExceptionHandler` 返回 `404 ROUTE_NOT_FOUND`。

## 3. 安全与过滤器放行

- `SecurityConfig` 在 `authorizeHttpRequests` 中对 `GET /v3/api-docs/**`、`GET /swagger-ui/**`、`GET /swagger-ui.html` 放行（`permitAll`）；位置在 `.anyRequest().permitAll()` 之前不影响其他规则。
- `JwtAuthenticationFilter.isPublicRequest` 增加文档路径前缀判断，使携带任意 Bearer（含过期/锁定账号）访问文档时不被状态门禁拦截；`IdempotencyFilter` 仅作用于 `/api/**`，天然不要求文档端点携带 `Idempotency-Key`。
- 关闭文档端点时上述放行无实际作用（无匹配控制器/资源），仍返回 `404 ROUTE_NOT_FOUND`；`/api/**` 规则文本不变。

## 4. 文档配置（`config/OpenApiConfig.java`）

- `@Bean OpenAPI mallOpenApi()`：
  - `info`：title「小樊电商平台 API」、version（取自配置或 `0.1.0`）、description 说明金额整数分与 `priceCents`/`totalAmountCents`、UTC+8 ISO 8601 时间、统一错误响应 `{ "error": { "code", "message", "fieldErrors"? } }`、写接口 `Idempotency-Key`（两个登录入口除外）、`Authorization: Bearer <token>` 与主要错误码。
  - `components.securitySchemes.bearerAuth`：`type=HTTP, scheme=bearer, bearerFormat=JWT`。
  - `components.schemas.ApiError`：对象 `error` 含 `code`(string)、`message`(string)、`fieldErrors`(object additionalProperties string)，如有需要可同时保留现有 `ErrorResponse` 自动生成模型，错误模型说明指向 `error` 包装结构。
  - 不设置全局 `security`，由 customizer 按路径精确注入，避免公开接口被误标。
- `@Bean OperationCustomizer idempotencyAndSecurityCustomizer()`（纯函数逻辑，可单测）：
  - 路径以 `/api/` 开头、方法为 `POST`/`PUT`/`PATCH`/`DELETE`、且路径不是 `/api/auth/login`、`/api/auth/wechat-login` 时，向 `operation.parameters` 追加 `header` 参数 `Idempotency-Key`（`required=true`，描述格式 `^[A-Za-z0-9._:-]{8,128}$` 及重放/冲突语义），若已存在同名参数则跳过（幂等）。
  - 路径以 `/api/admin/` 开头，或以 `/api/users`、`/api/addresses`、`/api/orders`、`/api/refunds`、`/api/reviews` 开头时，追加 `security: [{ bearerAuth: [] }]`（去重）；`/api/auth/**`、公开 `GET /api/products/**`、`GET /api/categories/**`、`GET /api/files/**` 不追加。
- 注解补充：全部 10 个控制器加 `@Tag(name=..., description=...)` 与每个方法的 `@Operation(summary=..., description=...)`；分页/筛选/路径参数用 `@Parameter`；关键 DTO（创建/更新请求、主要响应与错误模型）加 `@Schema(description=...)`。文件上传接口已有 `@RequestPart MultipartFile`，springdoc 自动推导为 `multipart/form-data`。
- 中文注解位于后端源码内，不改变任何运行时业务逻辑与序列化结构。

## 5. 文件落位

- 新增：`backend/src/main/java/com/xiaofandianshang/mall/config/OpenApiConfig.java`、`backend/src/test/java/com/xiaofandianshang/mall/config/OpenApiConfigTest.java`。
- 修改：`backend/pom.xml`、`backend/src/main/resources/application.yml`、`application-dev.yml`、`config/SecurityConfig.java`、`security/JwtAuthenticationFilter.java`、`controller/*.java`、`dto/*.java`（注解）、`README.md`。
- 不新增根目录工具链文件；不触碰 `src/`、`frontend/`、`miniprogram/`。

## 6. 测试与验证（含 TDD 例外）

- `OpenApiConfigTest`（先写失败测试再实现）：验证 customizer 对 `POST /api/admin/products` 添加必填 `Idempotency-Key` 与 `bearerAuth`、对 `PUT /api/admin/products/{id}` 与 `DELETE` 同样生效、对 `POST /api/auth/login` 不加幂等键也不加鉴权、对公开 `GET /api/products` 不加鉴权、重复调用不产生重复参数（幂等）。
- TDD 例外说明：依赖与 YAML 开关、`OpenAPI` bean 元信息及控制器/DTO 注解属于配置与文档性改动，无独立业务行为；其验收采用冒烟而非单测——重启 dev 后端后 `curl /v3/api-docs` 断言路径、`bearerAuth`、`Idempotency-Key`、`ApiError` schema 与中文 summary，`curl /swagger-ui/index.html` 断言 `200`，再以 `OPENAPI_ENABLED=false` 启动验证文档端点返回 `404 ROUTE_NOT_FOUND`；同时运行 `mvn -q test`、`cd frontend && npm run build`、根 `npm run check`。冒烟不写入业务数据，无需清理数据库。
