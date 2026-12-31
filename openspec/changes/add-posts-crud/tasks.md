# Tasks

## 1. OpenSpec 产物与规格文档

- [x] 1.1 创建 `openspec/changes/add-posts-crud/`（proposal、specs/posts/spec.md、design、tasks）与 `docs/specs/posts-module.md`。验证：`npm run openspec:validate` 通过。

## 2. 数据层与基础类型

- [x] 2.1 `backend/src/main/resources/schema.sql` 新增 `posts` 表（`author_id`/`title`/`content`/`cover_image`/`tags JSON`/`status`/时间戳、CHECK、外键与索引）。验证：`schema.sql` 语法与 dev 启动自动建表（`SHOW CREATE TABLE posts`）。
- [x] 2.2 新增 `entity/BaseEntity`（`id`/`createdAt`/`updatedAt`）与 `entity/PostEntity extends BaseEntity`（`authorId`/`title`/`content`/`coverImage`/`tags`/`status`）；新增 `repository/PostMapper`（`findById`、`findPublishedPage`、`countPublished`、`insert`、`update`、`deleteById`）。验证：`mvn -q test-compile`。
- [x] 2.3 新增 `dto/PostDto`、`dto/PostSaveRequest`、`dto/BaseResponse`、`dto/PostResponse`、`dto/PostListResponse`（响应继承 `BaseResponse`，不返回 Entity）。验证：`mvn -q test-compile`。

## 3. 业务层、接口层与安全集成

- [x] 3.1 新增 `service/PostService`（公开读仅 `published`、草稿/不存在同形 404、创建默认 `draft` 且 `authorId` 取登录主体、更新判定序 校验→404→403、删除归属校验、Markdown 与 JSON 标签校验）。验证：`PostServiceTest` 全绿。
- [x] 3.2 新增 `controller/PostController`（`GET /api/posts`、`GET /api/posts/{id}` 公开；`POST /api/posts` 201、`PUT /api/posts/{id}` 200、`DELETE /api/posts/{id}` 204 需登录）。验证：`PostResponseContractTest` 与 `OpenApiConfigTest` 通过。
- [x] 3.3 更新 `SecurityConfig`（GET `/api/posts/**` permitAll、其余 `/api/posts/**` authenticated）、`JwtAuthenticationFilter.isPublicRequest`（GET `/api/posts` 公开）、`OpenApiConfig`（写接口 bearerAuth + Idempotency-Key，公开读不标注）。验证：`AuthStateGateFilterTest`、`OpenApiConfigTest` 通过。

## 4. 测试与验证

- [x] 4.1 TDD 新增/扩展测试：`PostServiceTest`、`PostResponseContractTest`、`OpenApiConfigTest`、`AuthStateGateFilterTest`（先红后绿）。验证：`cd backend && JAVA_HOME="D:/Java/jdk-25" mvn -q test`。
- [x] 4.2 更新 `README.md`（接口表、鉴权/幂等说明、posts 契约）并勾选本 tasks。验证：`npm run check` 退出码 0。
- [x] 4.3 重启 dev 后端并用 HTTP 冒烟 posts CRUD（公开列表/详情、未登录 401、登录创建/更新/删除、作者 403、缺少 Idempotency-Key 400、`/v3/api-docs` 标注）；清理冒烟数据恢复干净种子（1 用户/8 分类/20 商品/0 订单/0 `payment`/0 `stock_log`/0 `posts`）。验证：命令输出与 mysql 直查；不自动执行浏览器 E2E。
