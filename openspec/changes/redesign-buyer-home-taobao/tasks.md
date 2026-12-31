# Tasks

## 1. 本地视觉资源

- [x] 1.1 在 `frontend/public/images/buyer/` 新增 `banner-1.svg`、`banner-2.svg`、`banner-3.svg`（淘宝风格橙红/渐变促销 Banner，含文案与装饰图形，离线可用）。
- [x] 1.2 新增 8 个分类兜底封面 `fallback-digital.svg`、`fallback-clothing.svg`、`fallback-beauty.svg`、`fallback-home.svg`、`fallback-food.svg`、`fallback-sports.svg`、`fallback-baby.svg`、`fallback-books.svg` 与 `fallback-default.svg`（简洁渐变 + 分类图标/文字，600×600 viewBox）。

## 2. 首页结构与样式改造

- [x] 2.1 重构 `frontend/src/views/buyer/BuyerHomeView.vue`：顶部品牌与搜索区（内嵌分类下拉 `buyer-category-select`、输入 `buyer-search-input`、按钮 `buyer-search-btn`）、导航条；左侧分类侧栏（点击筛选并高亮，含「全部分类」）；中部 3 张本地 SVG Banner 轮播（4 秒自动切换、悬停暂停、圆点切换、卸载清理定时器）与快捷入口卡；右侧买家信息卡（未登录引导登录，已登录显示昵称与订单/退款/个人中心入口）；下方商品流区块标题、排序 Tab（与 `buyer-sort-select` 同步）与网格。
- [x] 2.2 商品卡片：1:1 封面大图、售罄遮罩、热销标签（`sales >= 500`）、两行标题、副标题、橙色价格、销量；封面 `@error` 回退到按 `categoryId` 映射的本地兜底 SVG；保留 `.product-card`、`buyer-product-card-{id}`、`buyer-products-empty`、分页与 `PRODUCT_EXPOSURE` 去重上报逻辑。
- [x] 2.3 在 `frontend/src/styles/main.css` 新增买家首页样式：橙色品牌主题、搜索框大圆角、侧栏/主视觉/信息卡三栏布局、商品网格 4 列（1024–1280px 自适应）、hover 效果、加载骨架，以及 ≤768px 移动端（侧栏横向滚动、信息卡压缩、2 列网格、无横向溢出）；不破坏 `.auth-card .el-button` 等既有样式。
- [x] 2.4 运行 `cd frontend && npm run type-check && npm run lint` 与根 `npm run lint` 通过。

## 3. E2E 契约与文档

- [x] 3.1 更新 `tests/e2e/BuyerWeb.spec.ts` 第一条用例：断言首页展示分类侧栏、Banner 图片、商品卡片封面图加载成功（`naturalWidth > 0`），并保持既有未登录浏览→登录→退出链路断言；在 `tests/e2e/BuyerWeb.spec.ts` 补充分类点击筛选后商品列表渲染的断言（不自动运行 E2E）。
- [x] 3.2 更新 `README.md` 买家 Web 端首页说明（淘宝风格布局、本地图片与破图兜底、Banner 轮播）。

## 4. 阶段门与视觉验收

- [x] 4.1 运行 `cd frontend && npm run build`、根 `npm run check`，确认退出码 0 且 OpenSpec 校验包含 `redesign-buyer-home-taobao`。
- [x] 4.2 使用内置浏览器打开 `http://localhost:5173/buyer`（desktop 与 375px 移动端）走查：Banner 显示与轮播、分类侧栏筛选、商品卡片图片显示、售罄遮罩、搜索与排序、信息卡，无控制台错误且无横向溢出。
