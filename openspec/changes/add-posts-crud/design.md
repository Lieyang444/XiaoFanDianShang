# Design

## 1. 总体方案

按用户指示在现有 Spring Boot 3.1.0 + MyBatis 注解 Mapper + MySQL 8 架构内新增 posts 模块，严格三层：`controller/PostController` → `service/PostService` → `repository/PostMapper`，DTO 与 Entity 分离，Controller 只返回继承 `BaseResponse` 的响应或既有错误封套。

仓库内不存在独立的 posts 规格与 `backend-conventions` / `database-conventions` 文档，因此沿用仓库现有约定：

- 包结构：`com.xiaofandianshang.mall.{entity,repository,dto,service,controller,config,security}`。
- 实体：Lombok `@Data`/`@Builder` 风格；MyBatis 注解 SQL，列 `snake_case` 由 `map-underscore-to-camel-case` 映射。
- 数据库：`schema.sql` 使用 `CREATE TABLE IF NOT EXISTS`、`BIGINT PRIMARY KEY AUTO_INCREMENT`、`DATETIME(3)` 存 UTC+8、`utf8mb4_unicode_ci`、CHECK/外键/索引命名风格与既有表一致。
- 校验：Service 收集 `LinkedHashMap<String,String> fieldErrors`，失败抛 `BusinessException.withFields(400, "INVALID_REQUEST", "请求参数校验失败", errors)`（与 `ProductService` 一致），错误响应继续使用 `ErrorResponse`。
- 时间：注入 `Clock`（Asia/Shanghai），服务层写入 `createdAt`/`updatedAt`，响应 `LocalDateTime` 由 `JacksonConfig` 序列化为 `+08:00` 偏移格式。
- 幂等与鉴权：沿用 `JwtAuthenticationFilter`（Bearer 提取）+ `IdempotencyFilter`（写接口 `Idempotency-Key`），不在 Controller 内重复实现令牌解析。

## 2. 数据层决策

新增表 `posts`：

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | `BIGINT PRIMARY KEY AUTO_INCREMENT` | 主键 |
| `author_id` | `BIGINT NOT NULL` | 作者用户 ID，外键 `users(id) ON DELETE CASCADE` |
| `title` | `VARCHAR(200) NOT NULL` | 标题（去空白后 1–200 码点） |
| `content` | `MEDIUMTEXT NOT NULL` | Markdown 正文（≤100000 码点） |
| `cover_image` | `VARCHAR(500) NULL` | 可选封面，`https://` 地址 |
| `tags` | `JSON NOT NULL` | 字符串数组，实体以 JSON 字符串保存（沿用 `Product.detailImagesJson` 的 JSON-as-String 模式），服务层用 Jackson 转换 |
| `status` | `VARCHAR(16) NOT NULL DEFAULT 'draft'` | `CHECK (status IN ('draft','published'))` |
| `created_at` / `updated_at` | `DATETIME(3) NOT NULL` | 服务端 `Clock` 写入，与 `products` 一致 |

索引：`idx_posts_status_created (status, created_at)` 支撑公开列表，`idx_posts_author (author_id)` 支撑作者外键与后续查询。

`dev` 环境启动时 `spring.sql.init.mode: always` 执行 `schema.sql`，`CREATE TABLE IF NOT EXISTS` 自动建表，不需要清库重置。

## 3. 实体与 DTO

- `entity/BaseEntity`：抽象基类，`Long id`、`LocalDateTime createdAt`、`LocalDateTime updatedAt`；Lombok `@Getter @Setter @SuperBuilder @NoArgsConstructor @AllArgsConstructor`，供 `PostEntity`（及后续模块）复用。
- `entity/PostEntity extends BaseEntity`：业务字段 `Long authorId`、`String title`、`String content`、`String coverImage`、`String tags`（JSON 字符串）、`String status`。
- `dto/BaseResponse`：成功封套基类，固定 `code="OK"`、`message="success"`，`@JsonPropertyOrder({"code","message","data"})`。
- `dto/PostDto`：record，字段 `id, authorId, title, content, coverImage, tags(List<String>), status, createdAt, updatedAt`；`LocalDateTime` 由全局 Jackson 序列化为 UTC+8 ISO 8601。
- `dto/PostResponse extends BaseResponse`：`data = PostDto`（创建/详情/更新）。
- `dto/PostListResponse extends BaseResponse`：`data = PageResponse<PostDto>`（复用既有 `PageResponse(items,total,page,size)`，保持仓库分页容器一致）。
- `dto/PostSaveRequest`：record `(title, content, coverImage, tags, status)`，创建与更新共用；未知字段由 `JacksonConfig` 的 `FAIL_ON_UNKNOWN_PROPERTIES` 拒绝为 `400 INVALID_REQUEST`（含 `authorId` 越权注入）。

## 4. 业务规则与判定序

- 分页：`page` 缺省 1、`size` 缺省 20；`page < 1` 或 `size < 1` 返回 `400 INVALID_REQUEST`（`fieldErrors.page`/`size`）；非整数同样字段级错误（Controller 接收字符串参数、Service 解析）；`size > 50` 钳制为 50（与 posts 规格 S1.6 一致）。
- 公开读：`GET /api/posts` 只查询 `status='published'`；`GET /api/posts/{id}` 对草稿与不存在统一 `404 NOT_FOUND`「文章不存在」（草稿存在性零泄露）。路径 ID 非数字由全局异常处理转换为 `400 INVALID_REQUEST`（仓库既有 `Long @PathVariable` 约定）。
- 创建：`authorId = principal.getId()`；`status` 缺省 `draft`；`tags` 缺省 `[]`；`title` 去空白保存，`content` 保留原始 Markdown 空白；校验通过后插入并返回 DTO。
- 更新（PUT 全量替换）：判定序为**字段校验 → 404（不存在）→ 403（非作者）**；`title`、`content` 必填；`coverImage` 缺省/null 即清空；`tags` 缺省/null 即清空为 `[]`；`status` 缺省/空串保持原值，否则必须为 `draft`/`published`；`createdAt` 不变，`updatedAt = now`。
- 删除：判定序 404 → 403 后物理删除，Controller 返回 `204`；`posts` 无子表，无需连带清理。
- 写接口携带 `Idempotency-Key`（由 `IdempotencyFilter` 强制），重放与冲突行为复用平台既有语义。

## 5. 安全与 OpenAPI 集成

- `SecurityConfig`：在公开 GET 规则中增加 `HttpMethod.GET, "/api/posts/**"` `permitAll()`；在受保护规则中增加 `"/api/posts/**"` `authenticated()`（位于 GET 放行之后，其余方法命中认证要求）。
- `JwtAuthenticationFilter.isPublicRequest`：GET 且路径以 `/api/posts` 开头视为公开请求（携带有效 token 的活跃用户仍会被认证；锁定/注销用户在公开读上不报错），非 GET 走正常认证与状态门禁。
- `OpenApiConfig`：`BEARER_PROTECTED_PREFIXES` 增加 `/api/posts`；新增公开 GET 前缀判断，使 `GET /api/posts*` 不标注 `bearerAuth` 而 `POST/PUT/DELETE` 标注；写接口自动注入必填 `Idempotency-Key` header 参数（既有规则，未加入排除列表）。

## 6. 测试与验证

- 单元测试（TDD）：`PostServiceTest` 覆盖公开列表分页/钳制/空页短路、草稿与不存在同形 404、创建默认值/标签 JSON 往返/校验矩阵/无副作用、更新判定序与全量替换、删除归属校验、畸形标签 JSON 容错；`PostResponseContractTest` 校验封套键序与 JSON 形状；`OpenApiConfigTest` 断言 posts 公开读/写接口的 bearerAuth 与 Idempotency-Key；`AuthStateGateFilterTest` 断言 GET `/api/posts` 公开与写路径 token 认证。
- 无 JPA/Flyway 等新依赖；不使用浏览器 E2E（按项目记忆纪律）；以 `mvn test`、`npm run check`、`npm run openspec:validate` 与 dev 后端 HTTP 冒烟作为验收证据。
