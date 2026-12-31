# Proposal

## Why

`XiaoFanDianShang` 后端目前只有商品、分类、订单、退款、评价等电商能力，缺少文章（posts）模块。用户要求按 posts 规格补齐后端 CRUD：`PostEntity` 继承 `BaseEntity`，业务字段 `authorId` / `title` / `content`（Markdown）/ `coverImage` / `tags`（JSON）/ `status`（`draft|published`）；严格三层架构与 DTO 分离，响应继承 `BaseResponse` 且禁止返回 Entity；写操作（POST/PUT/DELETE）需 JWT 认证，读操作（GET 列表/详情）公开；遵循仓库既有的后端与数据库约定。

仓库内不存在独立的 `posts` 规格与 `backend-conventions` / `database-conventions` 文档，因此按现有 `XiaoFanDianShang` 代码约定（Spring Boot 3 + MyBatis 注解 Mapper、snake_case 列、`BIGINT AUTO_INCREMENT` 主键、`DATETIME(3)` UTC+8、`ErrorResponse` 错误封套、`Clock` 注入、`IdempotencyFilter` 写接口幂等、`BusinessException` 校验错误）落地，并引入 `BaseEntity` 与 `BaseResponse` 作为 posts 模块基类。

## What Changes

- 数据层：`backend/src/main/resources/schema.sql` 新增 `posts` 表（`author_id` 外键 `users(id)`、`title`、`content MEDIUMTEXT`、`cover_image`、`tags JSON`、`status` CHECK `draft|published`、`created_at`/`updated_at`、索引）。
- 后端领域：新增 `entity/BaseEntity`（`id`/`createdAt`/`updatedAt`）与 `entity/PostEntity extends BaseEntity`；新增 MyBatis `repository/PostMapper`（分页查询已发布、计数、按 ID 查询、插入、更新、删除）。
- DTO 分离与响应封套：新增 `dto/BaseResponse`（`{code:"OK", message:"success"}`）、`dto/PostDto`、`dto/PostResponse`、`dto/PostListResponse`（均继承 `BaseResponse`，`data` 为 DTO 或分页容器）、`dto/PostSaveRequest`；禁止返回 Entity。
- 业务与接口：新增 `service/PostService`（公开列表/详情仅 `published`；创建默认 `draft`、`authorId` 取自登录主体；更新/删除校验作者归属；字段校验走 `400 INVALID_REQUEST` + `fieldErrors`）；新增 `controller/PostController`（`GET /api/posts`、`GET /api/posts/{id}` 公开；`POST /api/posts`、`PUT /api/posts/{id}`、`DELETE /api/posts/{id}` 需登录，POST 返回 201、DELETE 返回 204）。
- 安全与文档集成：`SecurityConfig` 放行 `GET /api/posts/**` 并要求其余 `/api/posts/**` 登录；`JwtAuthenticationFilter.isPublicRequest` 将 GET `/api/posts` 视为公开读；`OpenApiConfig` 为写接口标注 `bearerAuth` 与 `Idempotency-Key`，公开读不标注。
- 测试与文档：新增 `PostServiceTest`、`PostResponseContractTest`，扩展 `OpenApiConfigTest` 与 `AuthStateGateFilterTest`；新增 `docs/specs/posts-module.md` 并更新 `README.md`；dev 后端重启冒烟（不自动执行浏览器 E2E）。

## Capabilities

### New Capabilities

- `posts`: 文章（posts）后端 CRUD——公开只读已发布文章、作者写操作（JWT + 幂等 + 作者归属）、Markdown 正文与 JSON 标签、`BaseEntity`/`BaseResponse` 约定。

### Modified Capabilities

无（既有商品、订单、支付、退款、评价等接口与契约保持不变；仅扩展路径鉴权与 OpenAPI 标注规则以覆盖 `/api/posts/**`）。

## Impact

- 后端：`backend/src/main/resources/schema.sql`；`backend/src/main/java/com/xiaofandianshang/mall/{entity,repository,dto,service,controller,config,security}` 新增或扩展 posts 相关类；`backend/src/test/java/com/xiaofandianshang/mall/**` 新增/扩展测试。
- 文档：`README.md`、`docs/specs/posts-module.md`、本 change 产物。
- 数据库：dev 环境 `spring.sql.init.mode: always` 会在启动时通过 `CREATE TABLE IF NOT EXISTS` 自动创建 `posts` 表，无需清库重置已有种子数据。
- 契约：新增 `/api/posts` 系列接口；成功响应使用 `{code, message, data}` 封套，错误仍沿用既有 `{error:{code,message,fieldErrors?}}`；写接口沿用平台 `Idempotency-Key` 规则。

## Non-Goals

不实现文章评论、点赞、收藏、搜索/标签筛选、审核流、草稿私有预览、分页游标、封面图上传接口、文章与商品关联；不修改现有商品/订单/支付/退款/评价等模块接口；不新增前端/小程序页面；不引入 JPA/Hibernate 或新依赖；不推翻既有错误封套 `ErrorResponse`；不自动执行浏览器 E2E。
