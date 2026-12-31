import { defineConfig, devices } from '@playwright/test';

/**
 * XiaoFanDianShang 双端电商平台 E2E 测试配置（运营后台 UI + API，覆盖 GC-01～GC-18）。
 *
 * 前置条件（测试 URL 默认 http://localhost:5173）：
 * 1. 本地 MySQL 已启动，mall_dev 库已重置并由后端 dev profile 初始化种子数据
 *    （admin/admin123 运营账号、8 分类、20 单规格商品，无商家/购物车/多商户残留）；
 * 2. backend 已启动：`cd backend && mvn spring-boot:run`（http://localhost:8080）；
 * 3. frontend 已启动：`cd frontend && npm run dev`（http://localhost:5173）。
 *
 * 如需更换被测地址，可设置环境变量 E2E_BASE_URL。
 */
const BASE_URL = process.env.E2E_BASE_URL ?? 'http://localhost:5173';

export default defineConfig({
  testDir: './tests/e2e',
  testMatch: ['XiaoFanDianShang.spec.ts', 'BuyerWeb.spec.ts'],
  timeout: 30_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  reporter: [['list'], ['html', { open: 'never', outputFolder: 'playwright-report' }]],
  outputDir: 'test-results',
  use: {
    baseURL: BASE_URL,
    actionTimeout: 10_000,
    navigationTimeout: 15_000,
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
    video: 'off',
    locale: 'zh-CN',
  },
  projects: [
    {
      name: 'desktop',
      use: {
        ...devices['Desktop Chrome'],
        viewport: { width: 1280, height: 720 },
      },
    },
    {
      name: 'mobile',
      use: {
        ...devices['Desktop Chrome'],
        viewport: { width: 375, height: 667 },
        isMobile: true,
        hasTouch: true,
        deviceScaleFactor: 2,
      },
    },
  ],
});
