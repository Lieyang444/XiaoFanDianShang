# Design: 买家首页改造为淘宝风格

## 总体布局（桌面端 ≥1024px）

1. **顶部搜索区**（`buyer-topbar`）：左侧品牌 Logo「小樊电商」，中部大搜索框（分类下拉 `buyer-category-select` 内嵌 + 关键词输入 `buyer-search-input` + 橙色搜索按钮 `buyer-search-btn`），右侧登录入口/买家昵称与「退出登录」（复用 `BuyerLayout.vue` 头部或迁移到头图区，保持 `buyer-header-name`/`buyer-logout-btn`/`buyer-login-entry` 测试标识存在）。
2. **导航条**：首页、我的订单、我的退款、个人中心（复用既有导航链接；运营后台入口保留）。
3. **主视觉区**（三栏，淘宝首屏结构）：
   - 左：分类侧栏 `buyer-category-sidebar`，展示 `GET /api/categories` 全部分类，点击分类即筛选商品并回到第 1 页（当前选中高亮），附「全部分类」项。
   - 中：促销 Banner 轮播（3 张本地 SVG 图，`buyer-banner`，2 个快捷入口卡：热销榜单/新品首发，使用商品数据或静态视觉），橙色品牌氛围。
   - 右：买家信息卡（未登录显示「你好，请登录」+ 登录按钮；已登录显示昵称与脱敏手机号 + 我的订单/我的退款/个人中心快捷入口）。
4. **商品流**：区块标题「为你推荐」+ 排序 Tab（`最新上架`/`销量优先`/`价格从低到高`/`价格从高到低`，绑定 `buyer-sort-select` 或按钮 + 保留 select 测试标识）+ 商品网格 `product-grid`（桌面 4 列、平板 3 列、移动 2 列）。卡片保持 `.product-card` 类名与 `buyer-product-card-{id}`：
   - 1:1 封面大图（`object-fit: cover`），右上角售罄遮罩，左上角「热销」标签（`sales >= 500`）。
   - 两行截断标题、单行副标题、橙色价格（`formatPrice`）、已售数量。
   - hover 上浮 + 阴影。
5. **分页**：保持 `el-pagination`（`total > PAGE_SIZE` 时展示）；空态 `buyer-products-empty`；错误提示 `el-alert`；加载态使用 `el-skeleton` 卡片骨架或 `v-loading`。

## 移动端（≤768px）

- 搜索区纵向堆叠；隐藏/折叠分类侧栏为横向可滚动分类标签；Banner 缩短高度；右侧信息卡隐藏或压缩为一条问候栏；商品网格 2 列；`body`/容器无横向溢出。

## 图片方案

- 新增本地静态资源：`frontend/public/images/buyer/banner-1.svg`、`banner-2.svg`、`banner-3.svg`（渐变促销图，含文案图形）、`fallback-digital.svg`、`fallback-clothing.svg`、`fallback-beauty.svg`、`fallback-home.svg`、`fallback-food.svg`、`fallback-sports.svg`、`fallback-baby.svg`、`fallback-books.svg`、`fallback-default.svg`（按分类 id 1–8 映射，供商品封面加载失败兜底）。
- 商品卡片 `<img :src="item.coverUrl" @error="onCoverError(item)">`，加载失败或 1.8 秒内仍未完成加载时标记该商品使用兜底 SVG，避免破图或长时间空白；不缓存失败状态到后端。默认排序改为「销量优先」以优先展示完整种子商品。
- Banner 使用本地 SVG，离线可用；Banner 点击跳转 `/buyer` 对应分类筛选或热销排序。自动轮播 4 秒切换，鼠标悬停暂停，底部圆点可手动切换，组件卸载清理定时器。

## 数据与交互

- 分类：`loadCategories()` 成功后侧栏与搜索区下拉共用 `categories`；点击侧栏分类更新 `categoryId` 并立即 `handleSearch()`（重置 `page=1`）。
- 搜索：关键词、分类、排序保持既有快照逻辑（`appliedKeyword/appliedCategoryId/appliedSort`），仅在点击搜索/排序切换/分类点击时请求；
- 排序 Tab：点击即更新 `sort` 并应用筛选（与下拉 `buyer-sort-select` 双向同步，保证既有 E2E 与可用性）。
- 埋点：`reportExposures` 逻辑与去重 `Set` 不变；Banner/侧栏不产生埋点。
- 路由跳转：卡片点击 `goDetail(item.id)` 不变；信息卡入口使用既有路由名（`buyer-orders`、`buyer-refunds`、`buyer-profile`、`buyer-login`）。

## 组件与文件

- 修改 `frontend/src/views/buyer/BuyerHomeView.vue`（整体重构模板与脚本，保留数据加载、埋点与 testid）。
- 修改 `frontend/src/styles/main.css`：在买家端样式块新增 `.buyer-home-*`、`.buyer-topbar*`、`.buyer-hero*`、`.buyer-sidebar*`、`.buyer-banner*`、`.buyer-user-card*`、`.buyer-feed*`、`.buyer-tabs*` 等样式与移动端断点；避免覆盖既有 `.auth-card .el-button` 等运营样式。
- 新增 `frontend/public/images/buyer/*.svg` 本地图片 12 个。
- 修改 `tests/e2e/BuyerWeb.spec.ts`：首测补充断言——首页展示侧栏分类、Banner 图片、商品卡片图片可见（`img` 有 `src` 且 naturalWidth > 0），并保持登录/下单链路不变。

## 验证替代（TDD 例外）

仓库无 Vue 组件单测工具，沿用 `add-buyer-web-storefront` 的既有例外：以 `vue-tsc`、`eslint`、`npm run build`、`npm run check` 与更新后的 Playwright E2E 作为验收；按团队纪律 E2E 仅在用户要求时运行。
