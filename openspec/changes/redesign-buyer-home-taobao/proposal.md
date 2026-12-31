# Proposal: 买家首页改造为淘宝风格（图文展示）

## 背景

买家 Web 端（`/buyer`）当前首页仅为「搜索条 + 筛选下拉 + 商品网格」的朴素列表，缺少顶部搜索区、分类导航、促销氛围与大幅商品图，与用户期望的淘宝风格首页差距较大；同时商品封面依赖外部图片地址（`picsum.photos` / `example.com`），在离线或弱网环境会显示破图。

## 目标

1. 将 `/buyer` 首页改造为淘宝风格电商首页：顶部品牌搜索区、左侧分类导航、中部促销 Banner 与快捷入口、右侧买家信息卡、下方带排序 Tab 的商品瀑布/网格流，突出商品大图展示。
2. 保证图片始终可见：新增本地 SVG 视觉资源（Banner、分类占位、商品兜底封面），封面加载失败时自动切换到按分类匹配的本地兜底图。
3. 保持既有能力不回退：关键词搜索、分类筛选、排序、分页、售罄标记、空态/错误态、已登录买家的 `PRODUCT_EXPOSURE` 埋点去重、`/buyer/login` 登录跳转与 `BuyerWeb.spec.ts` 依赖的 `data-testid` 与 `.product-card` 结构保持可用。

## 范围

- 仅前端：`frontend/src/views/buyer/BuyerHomeView.vue`、买家端样式 `frontend/src/styles/main.css`、本地静态图片 `frontend/public/images/buyer/*.svg`、`tests/e2e/BuyerWeb.spec.ts`（补充首页视觉元素断言）。
- 不改后端接口、数据库结构、运营后台、登录流程与其他买家页面。

## 非目标

- 不改商品数据结构，不新增推荐/广告/购物车接口或后端字段。
- 不引入新依赖（不使用图标库或轮播库，Banner 自动轮播用原生 `setInterval` 实现）。
- 不重做商品详情、结算、订单等页面。

## 验收

- `npm run check` 退出码 0；`cd frontend && npm run build` 通过。
- 首页呈现：顶部搜索区（分类下拉 + 关键词 + 橙色搜索按钮）、左侧分类列表（8 个分类，可点击筛选）、促销 Banner（本地 SVG 图，自动轮播，可点指示点）、快捷入口卡、右侧买家家卡片、排序 Tab 与 4 列商品网格（封面大图、两行标题、橙色价格、销量、售罄遮罩）。
- 断网/破图时商品卡片显示本地兜底图，不出现破图图标；375px 移动端无横向溢出。
- 既有 Playwright E2E（`BuyerWeb.spec.ts`）覆盖路径不回归。
