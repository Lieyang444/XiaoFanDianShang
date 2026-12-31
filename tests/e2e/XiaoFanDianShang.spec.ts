import fs from 'node:fs';
import path from 'node:path';
import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

/**
 * XiaoFanDianShang 双端电商平台 E2E 测试（Playwright）。
 *
 * 被测应用：http://localhost:5173（Vue 3 运营管理后台 + Vite /api 代理到 Spring Boot 后端）。
 * 覆盖规格：openspec/changes/refactor-platform-conventions/specs/platform/spec.md 的 GC-01～GC-18。
 *
 * 运行前置（默认 dev 环境）：
 * - MySQL 已启动并重置 mall_dev，后端 dev profile 初始化种子数据（admin/admin123、8 分类、20 单规格商品）；
 * - 后端 http://localhost:8080 与前端 http://localhost:5173 均已启动；
 * - 运行命令：npx playwright test（或 npm run test:e2e / --project=desktop / --project=mobile）。
 *
 * 约定：
 * - 每个 test 的第一行注释标注 WHEN/THEN 与对应 GC 场景编号；
 * - 买家数据通过 /api/auth/wechat-login 以随机 code 创建独立买家，不依赖历史数据；
 * - 写接口统一通过 Idempotency-Key 头携带幂等键；
 * - 失败时由 afterEach 额外保存整页截图到 test-results/failure-screenshots/ 并保留 trace。
 */

const BASE_URL = process.env.E2E_BASE_URL ?? 'http://localhost:5173';
const API = `${BASE_URL}/api`;
const ADMIN = { username: 'admin', password: 'admin123' };
const ISO_CST = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}\+08:00$/;
const KEY_PATTERN = /^[A-Za-z0-9._:-]{8,128}$/;

interface UserInfo {
  id: number;
  username: string;
  nickname: string;
  role: string;
  status: string;
  createdAt: string;
  avatarUrl?: string | null;
  phone?: string | null;
}

interface AuthResult {
  token: string;
  user: UserInfo;
}

interface ApiProduct {
  id: number;
  categoryId: number | null;
  categoryName?: string | null;
  title: string;
  subtitle: string;
  description: string;
  coverUrl: string;
  detailImages: string[];
  priceCents: number;
  stock: number;
  stockAlert: number;
  lowStock: boolean;
  status: 'draft' | 'on' | 'off';
  sortWeight: number;
  sales: number;
  createdBy: number | null;
  createdAt: string;
  updatedAt: string;
}

interface ApiProductDetail {
  id: number;
  title: string;
  subtitle: string;
  description: string;
  coverUrl: string;
  detailImages: string[];
  priceCents: number;
  stock: number;
  soldOut: boolean;
  sales: number;
}

const E2E_PNG_BYTES = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
);

interface ApiAddress {
  id: number;
  receiverName: string;
  phone: string;
  region: string;
  detailAddress: string;
  isDefault: number;
}

interface ApiOrderItem {
  id: number;
  productId: number;
  productTitle: string;
  imageUrl: string | null;
  unitPriceCents: number;
  qty: number;
  subtotalCents: number;
  reviewed: boolean;
}

interface ApiPaymentSummary {
  transactionId: string;
  payChannel: string;
  status: string;
  paidAt: string | null;
}

interface ApiOrder {
  id: number;
  orderNo: string;
  userId: number;
  username: string;
  totalAmountCents: number;
  status: string;
  receiverAddress: string;
  receiverName: string;
  receiverPhone: string;
  remark: string | null;
  expiresAt: string;
  shippingCompany: string | null;
  shippingNo: string | null;
  abnormalFlag: boolean;
  abnormalReason: string | null;
  paymentMethod: string | null;
  createdAt: string;
  paidAt: string | null;
  shippedAt: string | null;
  completedAt: string | null;
  cancelledAt: string | null;
  refundedAt: string | null;
  payment: ApiPaymentSummary | null;
  items: ApiOrderItem[];
}

interface ApiPayParams {
  appId: string;
  timeStamp: string;
  nonceStr: string;
  packageValue: string;
  signType: string;
  paySign: string;
}

interface ApiPayResult {
  order: ApiOrder;
  payParams: ApiPayParams | null;
}

interface ApiRefund {
  id: number;
  refundNo: string;
  orderNo: string;
  amountCents: number;
  status: string;
  reply: string | null;
  rejectReason: string | null;
  failReason: string | null;
  failCode: string | null;
  retryCount: number;
  preRefundOrderStatus: string | null;
  reviewedAt: string | null;
  refundedAt: string | null;
  createdAt: string;
}

interface ApiErrorBody {
  error?: {
    code?: string;
    message?: string;
    fieldErrors?: Record<string, string>;
  };
}

interface RawResult {
  status: number;
  body: unknown;
  headers: Record<string, string>;
}

// ---------------------------------------------------------------------------
// 通用工具
// ---------------------------------------------------------------------------

let sequence = 0;

function stamp(): string {
  sequence += 1;
  return `${Date.now().toString(36)}${sequence}`;
}

function newKey(prefix = 'e2e'): string {
  return `${prefix}-${stamp()}-${Math.random().toString(36).slice(2, 10)}`;
}

function errorCode(result: RawResult): string | undefined {
  return (result.body as ApiErrorBody | null)?.error?.code;
}

function fieldErrors(result: RawResult): Record<string, string> {
  return (result.body as ApiErrorBody | null)?.error?.fieldErrors ?? {};
}

// ---------------------------------------------------------------------------
// API 辅助（通过开发前端 Vite 代理访问后端 /api）
// ---------------------------------------------------------------------------

interface RawOptions {
  data?: unknown;
  token?: string;
  headers?: Record<string, string>;
}

async function raw(
  request: APIRequestContext,
  method: string,
  apiPath: string,
  options: RawOptions = {},
): Promise<RawResult> {
  const headers: Record<string, string> = {};
  if (options.token) {
    headers.Authorization = `Bearer ${options.token}`;
  }
  Object.assign(headers, options.headers ?? {});
  const response = await request.fetch(`${API}${apiPath}`, {
    method,
    data: options.data,
    headers,
  });
  const text = await response.text();
  let body: unknown = null;
  if (text) {
    try {
      body = JSON.parse(text);
    } catch {
      body = text;
    }
  }
  return { status: response.status(), body, headers: response.headers() };
}

async function getJson<T>(
  request: APIRequestContext,
  apiPath: string,
  token?: string,
): Promise<T> {
  const result = await raw(request, 'GET', apiPath, { token });
  if (result.status < 200 || result.status >= 300) {
    throw new Error(`GET ${apiPath} 失败：${result.status} ${JSON.stringify(result.body)}`);
  }
  return result.body as T;
}

async function postJson<T>(
  request: APIRequestContext,
  apiPath: string,
  options: RawOptions = {},
): Promise<T> {
  const result = await raw(request, 'POST', apiPath, options);
  if (result.status < 200 || result.status >= 300) {
    throw new Error(`POST ${apiPath} 失败：${result.status} ${JSON.stringify(result.body)}`);
  }
  return result.body as T;
}

async function loginAdminApi(request: APIRequestContext): Promise<AuthResult> {
  const result = await raw(request, 'POST', '/auth/login', { data: ADMIN });
  expect(result.status, JSON.stringify(result.body)).toBe(200);
  return result.body as AuthResult;
}

async function wechatLoginApi(
  request: APIRequestContext,
  nickname?: string,
): Promise<{ auth: AuthResult; code: string }> {
  const code = `e2e-wx-${stamp()}`;
  const result = await raw(request, 'POST', '/auth/wechat-login', {
    data: nickname ? { code, nickname } : { code },
  });
  expect(result.status, JSON.stringify(result.body)).toBe(200);
  return { auth: result.body as AuthResult, code };
}

async function createBuyerWithAddress(
  request: APIRequestContext,
  receiverName = 'E2E收货人',
): Promise<{ token: string; user: UserInfo; addressId: number }> {
  const { auth } = await wechatLoginApi(request);
  const list = await postJson<ApiAddress[]>(request, '/addresses', {
    token: auth.token,
    headers: { 'Idempotency-Key': newKey('addr') },
    data: {
      receiverName,
      phone: '13800000000',
      region: '浙江省 杭州市 西湖区',
      detailAddress: '文三路 100 号',
      isDefault: true,
    },
  });
  const address = list.find((item) => item.receiverName === receiverName) ?? list[0];
  if (!address) {
    throw new Error('创建收货地址失败');
  }
  return { token: auth.token, user: auth.user, addressId: address.id };
}

async function createProductApi(
  request: APIRequestContext,
  adminToken: string,
  options: { title?: string; priceCents?: number; stock?: number; status?: 'draft' | 'on' | 'off' } = {},
): Promise<ApiProduct> {
  const title = options.title ?? `E2E商品-${stamp()}`;
  return postJson<ApiProduct>(request, '/admin/products', {
    token: adminToken,
    headers: { 'Idempotency-Key': newKey('prod') },
    data: {
      title,
      subtitle: 'E2E 自动化测试副标题',
      description: 'E2E 自动化测试商品',
      coverUrl: 'https://example.com/e2e-cover.png',
      detailImages: [],
      priceCents: options.priceCents ?? 7900,
      stock: options.stock ?? 10,
      stockAlert: 5,
      categoryId: 1,
      status: options.status ?? 'on',
      sortWeight: 0,
    },
  });
}

interface OrderParams {
  addressId: number;
  productId: number;
  quantity?: number;
  contactPhone?: string;
  remark?: string;
  key?: string;
}

function createOrderRaw(
  request: APIRequestContext,
  token: string,
  params: OrderParams,
): Promise<RawResult> {
  return raw(request, 'POST', '/orders', {
    token,
    headers: { 'Idempotency-Key': params.key ?? newKey('order') },
    data: {
      addressId: params.addressId,
      productId: params.productId,
      quantity: params.quantity ?? 1,
      contactPhone: params.contactPhone ?? '13912345678',
      remark: params.remark,
    },
  });
}

async function createOrderApi(
  request: APIRequestContext,
  token: string,
  params: OrderParams,
): Promise<ApiOrder> {
  const result = await createOrderRaw(request, token, params);
  expect(result.status, JSON.stringify(result.body)).toBe(201);
  return result.body as ApiOrder;
}

async function payApi(
  request: APIRequestContext,
  token: string,
  orderNo: string,
  key = newKey('pay'),
): Promise<RawResult> {
  return raw(request, 'POST', `/orders/${orderNo}/pay`, {
    token,
    headers: { 'Idempotency-Key': key },
    data: { paymentMethod: 'WECHAT' },
  });
}

async function cancelApi(
  request: APIRequestContext,
  token: string,
  orderNo: string,
): Promise<RawResult> {
  return raw(request, 'POST', `/orders/${orderNo}/cancel`, {
    token,
    headers: { 'Idempotency-Key': newKey('cancel') },
    data: {},
  });
}

async function confirmApi(
  request: APIRequestContext,
  token: string,
  orderNo: string,
): Promise<RawResult> {
  return raw(request, 'POST', `/orders/${orderNo}/confirm`, {
    token,
    headers: { 'Idempotency-Key': newKey('confirm') },
    data: {},
  });
}

async function shipApi(
  request: APIRequestContext,
  adminToken: string,
  orderNo: string,
  key = newKey('ship'),
  data: { shippingCompany?: string; shippingNo?: string } = {},
): Promise<RawResult> {
  return raw(request, 'POST', `/admin/orders/${orderNo}/ship`, {
    token: adminToken,
    headers: { 'Idempotency-Key': key },
    data: {
      shippingCompany: data.shippingCompany ?? '顺丰速运',
      shippingNo: data.shippingNo ?? 'SF10000001',
    },
  });
}

async function applyRefundApi(
  request: APIRequestContext,
  token: string,
  orderNo: string,
  data: Record<string, unknown> = { reason: '不想要了', description: 'E2E 退款申请' },
): Promise<RawResult> {
  return raw(request, 'POST', `/orders/${orderNo}/refunds`, {
    token,
    headers: { 'Idempotency-Key': newKey('refund') },
    data,
  });
}

async function approveRefundApi(
  request: APIRequestContext,
  adminToken: string,
  refundNo: string,
  key = newKey('approve'),
): Promise<RawResult> {
  return raw(request, 'POST', `/admin/refunds/${refundNo}/approve`, {
    token: adminToken,
    headers: { 'Idempotency-Key': key },
    data: { reply: '同意退款' },
  });
}

async function productStock(request: APIRequestContext, productId: number): Promise<number> {
  const detail = await getJson<{ product: ApiProductDetail }>(request, `/products/${productId}`);
  return detail.product.stock;
}

/**
 * 创建订单并推进到指定状态，返回订单快照。
 */
async function orderInStatus(
  request: APIRequestContext,
  adminToken: string,
  buyerToken: string,
  addressId: number,
  productId: number,
  target: string,
): Promise<ApiOrder> {
  let order = await createOrderApi(request, buyerToken, { addressId, productId, quantity: 1 });
  if (target === 'PENDING_PAY') return order;

  if (target === 'CANCELLED') {
    const cancelled = await cancelApi(request, buyerToken, order.orderNo);
    expect(cancelled.status).toBe(200);
    return cancelled.body as ApiOrder;
  }

  const paid = await payApi(request, buyerToken, order.orderNo);
  expect(paid.status, JSON.stringify(paid.body)).toBe(200);
  order = (paid.body as ApiPayResult).order;
  if (target === 'PAID') return order;

  if (target === 'REFUNDING' || target === 'REFUNDED') {
    const applied = await applyRefundApi(request, buyerToken, order.orderNo);
    expect(applied.status, JSON.stringify(applied.body)).toBe(201);
    if (target === 'REFUNDING') return order;
    const refund = applied.body as ApiRefund;
    const approved = await approveRefundApi(request, adminToken, refund.refundNo);
    expect(approved.status, JSON.stringify(approved.body)).toBe(200);
    const detail = await getJson<ApiOrder>(request, `/orders/${order.orderNo}`, buyerToken);
    return detail;
  }

  const shipped = await shipApi(request, adminToken, order.orderNo);
  expect(shipped.status, JSON.stringify(shipped.body)).toBe(200);
  order = shipped.body as ApiOrder;
  if (target === 'SHIPPED') return order;

  const confirmed = await confirmApi(request, buyerToken, order.orderNo);
  expect(confirmed.status, JSON.stringify(confirmed.body)).toBe(200);
  return confirmed.body as ApiOrder;
}

// ---------------------------------------------------------------------------
// UI 辅助
// ---------------------------------------------------------------------------

function visibleDialog(page: Page) {
  return page.locator('.el-dialog:visible').last();
}

function messageBox(page: Page) {
  return page.locator('.el-message-box:visible').last();
}

async function expectToast(
  page: Page,
  text: string,
  type: 'success' | 'error' | 'warning' = 'success',
): Promise<void> {
  await expect(page.locator(`.el-message--${type}`).last()).toContainText(text);
}

async function loginAdminUi(page: Page): Promise<void> {
  await page.goto('/login');
  await page.locator('input[placeholder="请输入运营账号"]').fill(ADMIN.username);
  await page.locator('input[placeholder="请输入密码"]').fill(ADMIN.password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(page).toHaveURL(/\/admin/);
  await expect(page.getByRole('heading', { name: '运营管理后台' })).toBeVisible();
}

async function clickTab(page: Page, label: string): Promise<void> {
  await page.locator('.el-tabs__item').filter({ hasText: label }).click();
}

interface CapturedWrite {
  method: string;
  url: string;
  key: string | undefined;
  body: string | null;
}

function captureWrites(page: Page): CapturedWrite[] {
  const writes: CapturedWrite[] = [];
  page.on('request', (req) => {
    if (req.method() === 'GET') return;
    if (!req.url().includes('/api/')) return;
    writes.push({
      method: req.method(),
      url: req.url(),
      key: req.headers()['idempotency-key'],
      body: req.postData(),
    });
  });
  return writes;
}

function findWrite(
  writes: CapturedWrite[],
  method: string,
  urlPart: string,
): CapturedWrite | undefined {
  return writes.find((entry) => entry.method === method && entry.url.includes(urlPart));
}

// ---------------------------------------------------------------------------
// 全局钩子：统一页面导航（根路径重定向到登录页）+ 失败自动截图
// ---------------------------------------------------------------------------

test.beforeEach(async ({ page }) => {
  await page.goto('/', { waitUntil: 'domcontentloaded' });
  await expect(page).toHaveURL(/\/login/);
});

test.afterEach(async ({ page }, testInfo) => {
  if (testInfo.status === 'passed' || testInfo.status === 'skipped') {
    return;
  }
  const screenshotDir = path.resolve('test-results', 'failure-screenshots');
  fs.mkdirSync(screenshotDir, { recursive: true });
  const safeTitle = testInfo.title.replace(/[^\w\u4e00-\u9fa5-]+/g, '_').slice(0, 60);
  const filePath = path.join(
    screenshotDir,
    `${testInfo.project.name}-${safeTitle}-${Date.now()}.png`,
  );
  try {
    await page.screenshot({ path: filePath, fullPage: true });
    await testInfo.attach('失败截图', { path: filePath, contentType: 'image/png' });
  } catch {
    // 页面可能已异常关闭，忽略截图失败
  }
});

// ===========================================================================
// 一、金额与时间规范（GC-01～GC-04）
// ===========================================================================

test.describe('金额与时间规范', () => {
  test('GC-01 金额以整数分存储与传输', async ({ request }) => {
    // WHEN-01：运营通过 POST /api/admin/products 传入 priceCents: 7900 创建商品，随后查询商品并下单
    // THEN-01：数据库与响应 priceCents 为整数 7900，订单 totalAmountCents = 7900 × quantity，order_items.price_cents = 7900
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { priceCents: 7900, stock: 5 });
    expect(product.priceCents).toBe(7900);
    expect(typeof product.priceCents).toBe('number');

    const detail = await getJson<{ product: ApiProductDetail }>(request, `/products/${product.id}`);
    expect(detail.product.priceCents).toBe(7900);
    expect(Number.isInteger(detail.product.priceCents)).toBe(true);

    const buyer = await createBuyerWithAddress(request);
    const order = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 2,
      remark: '  E2E 备注  ',
    });
    // AND-01：订单金额与明细单价均为整数分，且快照/收货/过期/备注字段齐全
    expect(order.totalAmountCents).toBe(15800);
    expect(Number.isInteger(order.totalAmountCents)).toBe(true);
    expect(order.receiverAddress).toBe('浙江省 杭州市 西湖区 文三路 100 号');
    expect(order.remark).toBe('E2E 备注');
    expect(order.expiresAt).toMatch(ISO_CST);
    expect(order.abnormalFlag).toBe(false);
    expect(order.payment).toBeNull();
    expect(order.items).toHaveLength(1);
    const firstItem = order.items[0];
    expect(firstItem?.productTitle).toBeTruthy();
    expect(firstItem?.unitPriceCents).toBe(7900);
    expect(firstItem?.qty).toBe(2);
    expect(firstItem?.subtotalCents).toBe(15800);
  });

  test('GC-02 非法金额输入被拒绝', async ({ request }) => {
    // WHEN-02：运营提交 priceCents 为 79.00、"7900"、-1 或溢出值创建/修改商品
    // THEN-02：返回 400 字段校验错误且 fieldErrors 指出 priceCents，数据库不产生或修改商品
    const admin = await loginAdminApi(request);
    const badName = `坏金额-${stamp()}`;

    // 原始 JSON 字面量 79.00（小数）：Jackson 禁止浮点转整数
    const decimalBody = `{"title":"${badName}","subtitle":"","description":"x","priceCents":79.00,"stock":1,"stockAlert":5,"coverUrl":"https://example.com/e2e-cover.png","detailImages":[],"categoryId":1,"status":"on","sortWeight":0}`;
    const decimal = await raw(request, 'POST', '/admin/products', {
      token: admin.token,
      headers: { 'Idempotency-Key': newKey('bad'), 'Content-Type': 'application/json' },
      data: decimalBody,
    });
    expect(decimal.status).toBe(400);
    expect(errorCode(decimal)).toBe('INVALID_REQUEST');
    expect(fieldErrors(decimal).priceCents).toBeTruthy();

    const stringResult = await raw(request, 'POST', '/admin/products', {
      token: admin.token,
      headers: { 'Idempotency-Key': newKey('bad') },
      data: {
        title: badName,
        subtitle: '',
        description: 'x',
        coverUrl: 'https://example.com/e2e-cover.png',
        detailImages: [],
        priceCents: '7900',
        stock: 1,
        stockAlert: 5,
        categoryId: 1,
        status: 'on',
        sortWeight: 0,
      },
    });
    expect(stringResult.status).toBe(400);
    expect(errorCode(stringResult)).toBe('INVALID_REQUEST');
    expect(fieldErrors(stringResult).priceCents).toBeTruthy();

    for (const badValue of [-1, 999999999999999]) {
      const result = await raw(request, 'POST', '/admin/products', {
        token: admin.token,
        headers: { 'Idempotency-Key': newKey('bad') },
        data: {
          title: badName,
          subtitle: '',
          description: 'x',
          coverUrl: 'https://example.com/e2e-cover.png',
          detailImages: [],
          priceCents: badValue,
          stock: 1,
          stockAlert: 5,
          categoryId: 1,
          status: 'on',
          sortWeight: 0,
        },
      });
      expect(result.status).toBe(400);
      expect(errorCode(result)).toBe('INVALID_REQUEST');
      expect(fieldErrors(result).priceCents).toBeTruthy();
    }

    // AND-01：未创建任何商品
    const list = await getJson<ApiProduct[]>(
      request,
      `/admin/products?keyword=${encodeURIComponent(badName)}`,
      admin.token,
    );
    expect(list).toHaveLength(0);

    // AND-02：修改商品时非法金额同样被拒绝且原值不变
    const valid = await createProductApi(request, admin.token, { priceCents: 7900 });
    const updateBad = await raw(request, 'PUT', `/admin/products/${valid.id}`, {
      token: admin.token,
      headers: { 'Idempotency-Key': newKey('badput') },
      data: {
        title: valid.title,
        subtitle: valid.subtitle,
        description: 'x',
        coverUrl: valid.coverUrl,
        detailImages: [],
        priceCents: 79.5,
        stockAlert: 5,
        categoryId: 1,
        status: 'on',
        sortWeight: 0,
      },
    });
    expect(updateBad.status).toBe(400);
    expect(fieldErrors(updateBad).priceCents).toBeTruthy();
    const after = await getJson<ApiProduct[]>(
      request,
      `/admin/products?keyword=${encodeURIComponent(valid.title)}`,
      admin.token,
    );
    expect(after.find((item) => item.id === valid.id)?.priceCents).toBe(7900);
  });

  test('GC-03 展示层格式化为元', async ({ page, request }) => {
    // WHEN-03：管理后台商品列表展示金额 7900 分
    // THEN-03：展示为 ¥79.00，前端以整数分拆分元与分，不使用浮点乘除
    const admin = await loginAdminApi(request);
    const name = `GC03商品-${stamp()}`;
    const product = await createProductApi(request, admin.token, { title: name, priceCents: 7900 });

    await loginAdminUi(page);
    await clickTab(page, '商品管理');
    await page.locator('[data-testid="product-search-keyword"]').fill(name);
    await page.getByRole('button', { name: '查询', exact: true }).click();
    await expect(page.locator('.el-table__row:visible').filter({ hasText: name })).toBeVisible();
    await expect(page.locator(`[data-testid="product-price-${product.id}"]`)).toHaveText('¥79.00');
  });

  test('GC-04 服务端记录 UTC+8 ISO 8601 时间', async ({ request }) => {
    // WHEN-04：买家下单并支付，查询订单、商品、用户与退款单响应
    // THEN-04：所有时间字段形如 yyyy-MM-dd'T'HH:mm:ss.SSS+08:00；请求体出现时间字段返回 400 INVALID_REQUEST
    const admin = await loginAdminApi(request);
    expect(admin.user.createdAt).toMatch(ISO_CST);

    const product = await createProductApi(request, admin.token);
    expect(product.createdAt).toMatch(ISO_CST);

    const buyer = await createBuyerWithAddress(request);
    expect(buyer.user.createdAt).toMatch(ISO_CST);

    const order = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
    });
    expect(order.createdAt).toMatch(ISO_CST);
    expect(order.paidAt).toBeNull();

    const paid = await payApi(request, buyer.token, order.orderNo);
    expect(paid.status).toBe(200);
    const payResult = paid.body as ApiPayResult;
    expect(payResult.order.status).toBe('PAID');
    expect(payResult.order.paidAt).toMatch(ISO_CST);
    expect(payResult.order.payment?.transactionId).toMatch(/^MOCK-/);
    expect(payResult.order.payment?.status).toBe('SUCCESS');
    expect(payResult.payParams?.packageValue).toMatch(/^prepay_id=/);
    expect(payResult.payParams?.signType).toBe('RSA');
    expect(payResult.payParams?.paySign).toBeTruthy();

    const applied = await applyRefundApi(request, buyer.token, order.orderNo);
    expect(applied.status).toBe(201);
    expect((applied.body as ApiRefund).createdAt).toMatch(ISO_CST);

    // AND-01：下单请求携带 createdAt 被拒
    const withCreatedAt = await raw(request, 'POST', '/orders', {
      token: buyer.token,
      headers: { 'Idempotency-Key': newKey('time') },
      data: {
        addressId: buyer.addressId,
        productId: product.id,
        quantity: 1,
        createdAt: '2026-01-01T00:00:00.000+08:00',
      },
    });
    expect(withCreatedAt.status).toBe(400);
    expect(errorCode(withCreatedAt)).toBe('INVALID_REQUEST');
    expect(fieldErrors(withCreatedAt).createdAt).toBeTruthy();

    // AND-02：支付请求携带 paidAt 被拒
    const order2 = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
    });
    const withPaidAt = await raw(request, 'POST', `/orders/${order2.orderNo}/pay`, {
      token: buyer.token,
      headers: { 'Idempotency-Key': newKey('time') },
      data: { paymentMethod: 'WECHAT', paidAt: '2026-01-01T00:00:00.000+08:00' },
    });
    expect(withPaidAt.status).toBe(400);
    expect(errorCode(withPaidAt)).toBe('INVALID_REQUEST');
    expect(fieldErrors(withPaidAt).paidAt).toBeTruthy();
  });
});

// ===========================================================================
// 二、幂等与单号规范（GC-05～GC-08）
// ===========================================================================

test.describe('幂等与单号规范', () => {
  test('GC-05 写接口幂等键必填与重放', async ({ request }) => {
    // WHEN-05：买家携带 Idempotency-Key 创建订单成功后以相同键与相同请求体重试
    // THEN-05：第二次返回相同状态码与 orderNo，不产生第二笔订单且库存只扣减一次；缺键/非法键返回 400
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 5 });
    const buyer = await createBuyerWithAddress(request);

    const missing = await raw(request, 'POST', '/orders', {
      token: buyer.token,
      data: { addressId: buyer.addressId, productId: product.id, quantity: 2 },
    });
    expect(missing.status).toBe(400);
    expect(errorCode(missing)).toBe('IDEMPOTENCY_KEY_REQUIRED');

    const invalid = await raw(request, 'POST', '/orders', {
      token: buyer.token,
      headers: { 'Idempotency-Key': 'bad key!' },
      data: { addressId: buyer.addressId, productId: product.id, quantity: 2 },
    });
    expect(invalid.status).toBe(400);
    expect(errorCode(invalid)).toBe('INVALID_IDEMPOTENCY_KEY');

    const key = newKey('replay');
    const first = await createOrderRaw(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 2,
      key,
    });
    expect(first.status, JSON.stringify(first.body)).toBe(201);
    const firstOrder = first.body as ApiOrder;

    const second = await createOrderRaw(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 2,
      key,
    });
    expect(second.status).toBe(201);
    expect((second.body as ApiOrder).orderNo).toBe(firstOrder.orderNo);

    // AND-01：库存只扣减一次（5 - 2 = 3）
    expect(await productStock(request, product.id)).toBe(3);

    // AND-02：仅一笔订单
    const orders = await getJson<ApiOrder[]>(request, '/orders', buyer.token);
    expect(orders.filter((item) => item.orderNo === firstOrder.orderNo)).toHaveLength(1);
    expect(orders).toHaveLength(1);
  });

  test('GC-06 幂等键冲突与隔离', async ({ request }) => {
    // WHEN-06：同一用户使用同一 Idempotency-Key 提交不同请求体，或另一用户使用相同键
    // THEN-06：同用户同键不同请求体返回 409 IDEMPOTENCY_KEY_REUSED；不同用户相同键相互隔离
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 10 });
    const buyerA = await createBuyerWithAddress(request);
    const buyerB = await createBuyerWithAddress(request);

    const key = newKey('shared');
    const first = await createOrderRaw(request, buyerA.token, {
      addressId: buyerA.addressId,
      productId: product.id,
      quantity: 1,
      key,
    });
    expect(first.status).toBe(201);

    const reused = await createOrderRaw(request, buyerA.token, {
      addressId: buyerA.addressId,
      productId: product.id,
      quantity: 2,
      key,
    });
    expect(reused.status).toBe(409);
    expect(errorCode(reused)).toBe('IDEMPOTENCY_KEY_REUSED');

    const otherUser = await createOrderRaw(request, buyerB.token, {
      addressId: buyerB.addressId,
      productId: product.id,
      quantity: 1,
      key,
    });
    expect(otherUser.status, JSON.stringify(otherUser.body)).toBe(201);
    expect((otherUser.body as ApiOrder).orderNo).not.toBe((first.body as ApiOrder).orderNo);
  });

  test('GC-07 幂等键并发处理', async ({ request }) => {
    // WHEN-07：同一用户对同一写接口同时发出两个相同 Idempotency-Key 的请求
    // THEN-07：仅一个请求执行副作用，另一个返回首次成功响应或 409 IDEMPOTENCY_IN_PROGRESS，副作用只发生一次
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 5 });
    const buyer = await createBuyerWithAddress(request);
    const key = newKey('concurrent');
    const params: OrderParams = {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 2,
      key,
    };

    const [r1, r2] = await Promise.all([
      createOrderRaw(request, buyer.token, params),
      createOrderRaw(request, buyer.token, params),
    ]);
    const results = [r1, r2];
    for (const result of results) {
      if (result.status === 409) {
        expect(errorCode(result)).toBe('IDEMPOTENCY_IN_PROGRESS');
      } else {
        expect(result.status, JSON.stringify(result.body)).toBe(201);
      }
    }
    const created = results.filter((result) => result.status === 201);
    expect(created.length).toBeGreaterThanOrEqual(1);
    const firstCreated = created[0];
    expect(firstCreated).toBeTruthy();
    const orderNo = (firstCreated?.body as ApiOrder).orderNo;
    for (const result of created) {
      expect((result.body as ApiOrder).orderNo).toBe(orderNo);
    }

    // AND-01：重放已完成的请求返回首次成功响应
    const replay = await createOrderRaw(request, buyer.token, params);
    expect(replay.status).toBe(201);
    expect((replay.body as ApiOrder).orderNo).toBe(orderNo);

    // AND-02：副作用只发生一次
    expect(await productStock(request, product.id)).toBe(3);
    const orders = await getJson<ApiOrder[]>(request, '/orders', buyer.token);
    expect(orders).toHaveLength(1);
  });

  test('GC-08 订单/退款单号全局唯一', async ({ request }) => {
    // WHEN-08：并发创建多笔订单与退款单
    // THEN-08：所有 order_no、refund_no 全局唯一且非空；请求体传入 orderNo/refundNo 作为未知字段返回 400
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 20 });
    const buyer = await createBuyerWithAddress(request);

    const orderResults = await Promise.all(
      Array.from({ length: 5 }, () =>
        createOrderRaw(request, buyer.token, {
          addressId: buyer.addressId,
          productId: product.id,
          quantity: 1,
        }),
      ),
    );
    const orders = orderResults.map((result) => {
      expect(result.status, JSON.stringify(result.body)).toBe(201);
      return result.body as ApiOrder;
    });
    const orderNos = orders.map((order) => order.orderNo);
    expect(new Set(orderNos).size).toBe(5);
    for (const orderNo of orderNos) {
      expect(orderNo).toMatch(/^ORD/);
    }

    // 并发支付前 3 笔并申请退款
    for (const order of orders.slice(0, 3)) {
      const paid = await payApi(request, buyer.token, order.orderNo);
      expect(paid.status).toBe(200);
    }
    const refundResults = await Promise.all(
      orders.slice(0, 3).map((order) => applyRefundApi(request, buyer.token, order.orderNo)),
    );
    const refunds = refundResults.map((result) => {
      expect(result.status, JSON.stringify(result.body)).toBe(201);
      return result.body as ApiRefund;
    });
    const refundNos = refunds.map((refund) => refund.refundNo);
    expect(new Set(refundNos).size).toBe(3);
    for (const refundNo of refundNos) {
      expect(refundNo).toMatch(/^REF/);
    }

    // AND-01：客户端传入 orderNo 被拒
    const withOrderNo = await raw(request, 'POST', '/orders', {
      token: buyer.token,
      headers: { 'Idempotency-Key': newKey('fake') },
      data: {
        addressId: buyer.addressId,
        productId: product.id,
        quantity: 1,
        orderNo: 'ORD-CLIENT-FAKE',
      },
    });
    expect(withOrderNo.status).toBe(400);
    expect(errorCode(withOrderNo)).toBe('INVALID_REQUEST');
    expect(fieldErrors(withOrderNo).orderNo).toBeTruthy();

    // AND-02：客户端传入 refundNo 被拒
    const fourth = orders.slice(3)[0];
    expect(fourth).toBeTruthy();
    if (!fourth) return;
    const paidFourth = await payApi(request, buyer.token, fourth.orderNo);
    expect(paidFourth.status).toBe(200);
    const withRefundNo = await applyRefundApi(request, buyer.token, fourth.orderNo, {
      reason: '测试',
      description: '携带非法单号',
      refundNo: 'REF-CLIENT-FAKE',
    });
    expect(withRefundNo.status).toBe(400);
    expect(errorCode(withRefundNo)).toBe('INVALID_REQUEST');
    expect(fieldErrors(withRefundNo).refundNo).toBeTruthy();
  });
});

// ===========================================================================
// 三、业务范围与订单/退款状态机（GC-09～GC-13）
// ===========================================================================

test.describe('业务范围与订单状态机', () => {
  test('GC-09 单笔订单仅含一个商品且无购物车', async ({ request }) => {
    // WHEN-09：买家调用 POST /api/orders 提交 { addressId, productId, quantity }，或提交含 cartItemIds/多个商品字段
    // THEN-09：合法请求创建订单且 items 仅 1 条，totalAmountCents = priceCents × quantity；多商品/购物车字段返回 400；旧模块路由 404
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { priceCents: 7900, stock: 5 });
    const buyer = await createBuyerWithAddress(request);

    const order = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 2,
    });
    expect(order.items).toHaveLength(1);
    expect(order.totalAmountCents).toBe(7900 * 2);

    const withCartItems = await raw(request, 'POST', '/orders', {
      token: buyer.token,
      headers: { 'Idempotency-Key': newKey('cart') },
      data: {
        addressId: buyer.addressId,
        productId: product.id,
        quantity: 1,
        cartItemIds: [1],
      },
    });
    expect(withCartItems.status).toBe(400);
    expect(errorCode(withCartItems)).toBe('INVALID_REQUEST');
    expect(fieldErrors(withCartItems).cartItemIds).toBeTruthy();

    const withMultipleProducts = await raw(request, 'POST', '/orders', {
      token: buyer.token,
      headers: { 'Idempotency-Key': newKey('multi') },
      data: {
        addressId: buyer.addressId,
        productId: product.id,
        productIds: [product.id, product.id],
        quantity: 1,
      },
    });
    expect(withMultipleProducts.status).toBe(400);
    expect(errorCode(withMultipleProducts)).toBe('INVALID_REQUEST');

    // AND-01：旧购物车/店铺/商家接口返回 404 ROUTE_NOT_FOUND
    const legacy: Array<{ method: string; path: string }> = [
      { method: 'GET', path: '/cart' },
      { method: 'POST', path: '/cart' },
      { method: 'GET', path: '/shops' },
      { method: 'GET', path: '/merchant/products' },
      { method: 'POST', path: '/merchant/products' },
    ];
    for (const route of legacy) {
      const result = await raw(request, route.method, route.path, {
        token: buyer.token,
        headers: route.method === 'GET' ? undefined : { 'Idempotency-Key': newKey('legacy') },
        data: route.method === 'GET' ? undefined : {},
      });
      expect(result.status, `${route.method} ${route.path}`).toBe(404);
      expect(errorCode(result)).toBe('ROUTE_NOT_FOUND');
    }
  });

  test('GC-10 订单状态单向推进', async ({ request }) => {
    // WHEN-10：买家支付 PENDING_PAY 订单、运营发货 PAID 订单、买家确认收货 SHIPPED 订单
    // THEN-10：状态依次变为 PAID、SHIPPED、COMPLETED 并记录对应时间；非法迁移返回 409 INVALID_STATE_TRANSITION
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 10 });
    const buyer = await createBuyerWithAddress(request);
    const order = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
    });
    expect(order.status).toBe('PENDING_PAY');

    const paid = await payApi(request, buyer.token, order.orderNo);
    expect(paid.status).toBe(200);
    expect((paid.body as ApiPayResult).order.status).toBe('PAID');
    expect((paid.body as ApiPayResult).order.paidAt).toMatch(ISO_CST);

    // AND-01：对 PAID 再支付返回 409
    const payAgain = await payApi(request, buyer.token, order.orderNo);
    expect(payAgain.status).toBe(409);
    expect(errorCode(payAgain)).toBe('INVALID_STATE_TRANSITION');

    const shipped = await shipApi(request, admin.token, order.orderNo);
    expect(shipped.status).toBe(200);
    expect((shipped.body as ApiOrder).status).toBe('SHIPPED');
    expect((shipped.body as ApiOrder).shippedAt).toMatch(ISO_CST);

    // AND-02：对 SHIPPED 以相同物流重复发货幂等 200，不同物流返回 409
    const shipAgain = await shipApi(request, admin.token, order.orderNo);
    expect(shipAgain.status).toBe(200);
    expect((shipAgain.body as ApiOrder).shippedAt).toBe((shipped.body as ApiOrder).shippedAt);
    const shipDifferent = await shipApi(request, admin.token, order.orderNo, newKey('ship'), {
      shippingCompany: '中通快递',
      shippingNo: 'ZT10000002',
    });
    expect(shipDifferent.status).toBe(409);
    expect(errorCode(shipDifferent)).toBe('INVALID_STATE_TRANSITION');

    const confirmed = await confirmApi(request, buyer.token, order.orderNo);
    expect(confirmed.status).toBe(200);
    expect((confirmed.body as ApiOrder).status).toBe('COMPLETED');
    expect((confirmed.body as ApiOrder).completedAt).toMatch(ISO_CST);

    // AND-03：对 COMPLETED 取消返回 409
    const cancelCompleted = await cancelApi(request, buyer.token, order.orderNo);
    expect(cancelCompleted.status).toBe(409);
    expect(errorCode(cancelCompleted)).toBe('INVALID_STATE_TRANSITION');

    // AND-04：对 PENDING_PAY 发货、对 PAID 直接确认收货均返回 409
    const pending = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
    });
    const shipPending = await shipApi(request, admin.token, pending.orderNo);
    expect(shipPending.status).toBe(409);
    expect(errorCode(shipPending)).toBe('INVALID_STATE_TRANSITION');

    const paidPending = await payApi(request, buyer.token, pending.orderNo);
    expect(paidPending.status).toBe(200);
    const confirmPaid = await confirmApi(request, buyer.token, pending.orderNo);
    expect(confirmPaid.status).toBe(409);
    expect(errorCode(confirmPaid)).toBe('INVALID_STATE_TRANSITION');
  });

  test('GC-11 取消订单仅限待支付', async ({ request }) => {
    // WHEN-11：买家对 PENDING_PAY 订单调用取消，另对 PAID/SHIPPED/COMPLETED 订单调用取消
    // THEN-11：PENDING_PAY 变为 CANCELLED 并回补库存；其余状态返回 409，库存不变
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 10 });
    const buyer = await createBuyerWithAddress(request);

    const pending = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 1,
    });
    expect(await productStock(request, product.id)).toBe(9);
    const cancelled = await cancelApi(request, buyer.token, pending.orderNo);
    expect(cancelled.status).toBe(200);
    expect((cancelled.body as ApiOrder).status).toBe('CANCELLED');
    expect((cancelled.body as ApiOrder).cancelledAt).toMatch(ISO_CST);
    expect(await productStock(request, product.id)).toBe(10);

    // PAID 订单取消被拒绝且库存不变
    const paidOrder = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 2,
    });
    const paid = await payApi(request, buyer.token, paidOrder.orderNo);
    expect(paid.status).toBe(200);
    expect(await productStock(request, product.id)).toBe(8);
    const cancelPaid = await cancelApi(request, buyer.token, paidOrder.orderNo);
    expect(cancelPaid.status).toBe(409);
    expect(errorCode(cancelPaid)).toBe('INVALID_STATE_TRANSITION');
    expect(await productStock(request, product.id)).toBe(8);

    // SHIPPED 订单取消被拒绝
    const shipped = await shipApi(request, admin.token, paidOrder.orderNo);
    expect(shipped.status).toBe(200);
    const cancelShipped = await cancelApi(request, buyer.token, paidOrder.orderNo);
    expect(cancelShipped.status).toBe(409);
    expect(errorCode(cancelShipped)).toBe('INVALID_STATE_TRANSITION');
    expect(await productStock(request, product.id)).toBe(8);

    // COMPLETED 订单取消被拒绝
    const confirmed = await confirmApi(request, buyer.token, paidOrder.orderNo);
    expect(confirmed.status).toBe(200);
    const cancelCompleted = await cancelApi(request, buyer.token, paidOrder.orderNo);
    expect(cancelCompleted.status).toBe(409);
    expect(errorCode(cancelCompleted)).toBe('INVALID_STATE_TRANSITION');
    expect(await productStock(request, product.id)).toBe(8);
  });

  test('GC-12 退款仅由 PAID 或 SHIPPED 进入', async ({ request }) => {
    // WHEN-12：买家分别对 7 种状态的订单申请退款
    // THEN-12：仅 PAID 与 SHIPPED 成功进入 REFUNDING 并生成唯一 refund_no；其余返回 409；同一订单重复申请被拒绝
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 30 });
    const buyer = await createBuyerWithAddress(request);

    const rejectedStatuses = ['PENDING_PAY', 'COMPLETED', 'CANCELLED', 'REFUNDING', 'REFUNDED'];
    for (const status of rejectedStatuses) {
      const order = await orderInStatus(request, admin.token, buyer.token, buyer.addressId, product.id, status);
      const result = await applyRefundApi(request, buyer.token, order.orderNo);
      expect(result.status, `${status} 申请退款应被拒绝`).toBe(409);
      expect(errorCode(result)).toBe('INVALID_STATE_TRANSITION');
    }

    for (const status of ['PAID', 'SHIPPED']) {
      const order = await orderInStatus(request, admin.token, buyer.token, buyer.addressId, product.id, status);
      const applied = await applyRefundApi(request, buyer.token, order.orderNo);
      expect(applied.status, JSON.stringify(applied.body)).toBe(201);
      const refund = applied.body as ApiRefund;
      expect(refund.refundNo).toMatch(/^REF/);
      expect(refund.status).toBe('PENDING');
      expect(refund.amountCents).toBe(order.totalAmountCents);

      const orderAfter = await getJson<ApiOrder>(request, `/orders/${order.orderNo}`, buyer.token);
      expect(orderAfter.status).toBe('REFUNDING');

      // AND-01：同一订单重复申请被拒绝
      const duplicate = await applyRefundApi(request, buyer.token, order.orderNo);
      expect(duplicate.status).toBe(409);
    }
  });

  test('GC-13 同意退款进入终态', async ({ request }) => {
    // WHEN-13：运营对 REFUNDING 订单的退款单调用同意退款
    // THEN-13：退款单变为 REFUNDED 并记录 reviewedAt/refundedAt，订单变为 REFUNDED 并回补库存；再次同意返回 409
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 2 });
    const buyer = await createBuyerWithAddress(request);

    const order = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 1,
    });
    const paid = await payApi(request, buyer.token, order.orderNo);
    expect(paid.status).toBe(200);
    expect(await productStock(request, product.id)).toBe(1);

    const applied = await applyRefundApi(request, buyer.token, order.orderNo);
    expect(applied.status).toBe(201);
    const refund = applied.body as ApiRefund;
    const orderRefunding = await getJson<ApiOrder>(request, `/orders/${order.orderNo}`, buyer.token);
    expect(orderRefunding.status).toBe('REFUNDING');
    expect(await productStock(request, product.id)).toBe(1);

    const approved = await approveRefundApi(request, admin.token, refund.refundNo);
    expect(approved.status, JSON.stringify(approved.body)).toBe(200);
    const approvedRefund = approved.body as ApiRefund;
    expect(approvedRefund.status).toBe('REFUNDED');
    expect(approvedRefund.reviewedAt).toMatch(ISO_CST);
    expect(approvedRefund.refundedAt).toMatch(ISO_CST);

    const orderRefunded = await getJson<ApiOrder>(request, `/orders/${order.orderNo}`, buyer.token);
    expect(orderRefunded.status).toBe('REFUNDED');
    expect(orderRefunded.refundedAt).toMatch(ISO_CST);

    // AND-01：回补库存
    expect(await productStock(request, product.id)).toBe(2);

    // AND-02：已处理退款单再次同意返回 409
    const approveAgain = await approveRefundApi(request, admin.token, refund.refundNo);
    expect(approveAgain.status).toBe(409);
    expect(errorCode(approveAgain)).toBe('INVALID_STATE_TRANSITION');

    // AND-03：REFUNDED 无后续迁移（不可再次退款/发货）
    const refundAgain = await applyRefundApi(request, buyer.token, order.orderNo);
    expect(refundAgain.status).toBe(409);
    expect(errorCode(refundAgain)).toBe('INVALID_STATE_TRANSITION');
    const shipRefunded = await shipApi(request, admin.token, order.orderNo);
    expect(shipRefunded.status).toBe(409);
    expect(errorCode(shipRefunded)).toBe('INVALID_STATE_TRANSITION');

    // AND-04：运营退款单列表包含已退款记录
    const approvedList = await getJson<ApiRefund[]>(request, '/admin/refunds?status=REFUNDED', admin.token);
    expect(approvedList.some((item) => item.refundNo === refund.refundNo)).toBe(true);
  });
});

// ===========================================================================
// 四、认证与权限（GC-14～GC-15）
// ===========================================================================

test.describe('认证与权限', () => {
  test('GC-14 角色与权限', async ({ request }) => {
    // WHEN-14：买家访问 /api/admin/**，未登录访问受保护接口，运营访问 /api/admin/**
    // THEN-14：买家 403 FORBIDDEN，未登录 401 UNAUTHENTICATED，运营正常访问；MERCHANT 与卖家入口不存在；POST /api/auth/login 仅 ADMIN 成功
    const anon = await raw(request, 'GET', '/admin/stats');
    expect(anon.status).toBe(401);
    expect(errorCode(anon)).toBe('UNAUTHENTICATED');

    const buyer = await createBuyerWithAddress(request);
    expect(buyer.user.role).toBe('BUYER');
    const buyerAdmin = await raw(request, 'GET', '/admin/stats', { token: buyer.token });
    expect(buyerAdmin.status).toBe(403);
    expect(errorCode(buyerAdmin)).toBe('FORBIDDEN');
    const buyerWrite = await raw(request, 'POST', '/admin/products', {
      token: buyer.token,
      headers: { 'Idempotency-Key': newKey('buyer') },
      data: {
        title: '买家越权商品',
        subtitle: '',
        description: 'x',
        coverUrl: 'https://example.com/e2e-cover.png',
        detailImages: [],
        priceCents: 100,
        stock: 1,
        stockAlert: 5,
        categoryId: 1,
        status: 'on',
        sortWeight: 0,
      },
    });
    expect(buyerWrite.status).toBe(403);
    expect(errorCode(buyerWrite)).toBe('FORBIDDEN');

    const admin = await loginAdminApi(request);
    expect(admin.user.role).toBe('ADMIN');
    const stats = await getJson<{
      userCount: number;
      productCount: number;
      orderCount: number;
      pendingRefundCount: number;
      totalSalesCents: number;
      today: { orderCount: number; paidGmvCents: number; payConversionRate: number };
      last7Days: { orderCount: number; paidOrderCount: number; payConversionRate: number; refundRate: number };
      abnormalOrderCount: number;
      openReconDiffCount: number;
      failedRefundCount: number;
      zeroStockProductCount: number;
    }>(request, '/admin/stats', admin.token);
    expect(typeof stats.userCount).toBe('number');
    expect(typeof stats.totalSalesCents).toBe('number');
    expect(typeof stats.today.orderCount).toBe('number');
    expect(typeof stats.last7Days.payConversionRate).toBe('number');
    expect(typeof stats.openReconDiffCount).toBe('number');

    // AND-01：旧买家/商家种子账号不再存在，登录统一 401 INVALID_CREDENTIALS
    const oldBuyer = await raw(request, 'POST', '/auth/login', {
      data: { username: 'demo', password: 'demo123' },
    });
    expect(oldBuyer.status).toBe(401);
    expect(errorCode(oldBuyer)).toBe('INVALID_CREDENTIALS');
    const oldMerchant = await raw(request, 'POST', '/auth/login', {
      data: { username: 'merchant1', password: 'merchant123' },
    });
    expect(oldMerchant.status).toBe(401);
    expect(errorCode(oldMerchant)).toBe('INVALID_CREDENTIALS');

    // AND-02：卖家入口不再存在
    const merchantRoute = await raw(request, 'GET', '/merchant/products', { token: admin.token });
    expect(merchantRoute.status).toBe(404);
    expect(errorCode(merchantRoute)).toBe('ROUTE_NOT_FOUND');

    // AND-03：非 ADMIN 账号无法通过 /api/auth/login 登录（管理员以外账号密码登录被拒）
    const buyerLogin = await raw(request, 'POST', '/auth/login', {
      data: { username: buyer.user.username, password: 'any-password' },
    });
    expect(buyerLogin.status).toBe(401);
    expect(errorCode(buyerLogin)).toBe('INVALID_CREDENTIALS');
  });

  test('GC-15 买家微信登录', async ({ request }) => {
    // WHEN-15：携带 code 调用 POST /api/auth/wechat-login，并以相同 code 重复登录
    // THEN-15：首次返回 200 { token, user } 并创建 BUYER 账号，重复登录返回同一用户且不重复建号；旧注册/验证接口 404；未知字段 400
    const code = `e2e-repeat-${stamp()}`;
    const first = await raw(request, 'POST', '/auth/wechat-login', { data: { code } });
    expect(first.status, JSON.stringify(first.body)).toBe(200);
    const firstAuth = first.body as AuthResult;
    expect(firstAuth.token).toBeTruthy();
    expect(firstAuth.user.role).toBe('BUYER');
    expect(firstAuth.user.status).toBe('active');
    expect(firstAuth.user.username).toMatch(/^wx_/);
    expect(firstAuth.user.nickname).toMatch(/^微信用户/);
    expect(firstAuth.user.createdAt).toMatch(ISO_CST);
    expect(firstAuth.user.avatarUrl).toBeNull();
    expect(firstAuth.user.phone).toBeNull();

    const second = await raw(request, 'POST', '/auth/wechat-login', { data: { code } });
    expect(second.status).toBe(200);
    const secondAuth = second.body as AuthResult;
    expect(secondAuth.user.id).toBe(firstAuth.user.id);
    expect(secondAuth.user.username).toBe(firstAuth.user.username);

    // AND-01：同一 openid 仅创建一个账号
    const admin = await loginAdminApi(request);
    const users = await getJson<UserInfo[]>(request, '/admin/users', admin.token);
    expect(users.filter((user) => user.username === firstAuth.user.username)).toHaveLength(1);
    expect(users.some((user) => user.role === 'MERCHANT')).toBe(false);

    // AND-02：可携带合法 nickname 与 avatarUrl 创建新买家，重复登录带新昵称会更新档案
    const nickCode = `e2e-nick-${stamp()}`;
    const withNickname = await raw(request, 'POST', '/auth/wechat-login', {
      data: { code: nickCode, nickname: '小程序买家', avatarUrl: 'https://example.com/a.png' },
    });
    expect(withNickname.status).toBe(200);
    expect((withNickname.body as AuthResult).user.nickname).toBe('小程序买家');
    expect((withNickname.body as AuthResult).user.avatarUrl).toBe('https://example.com/a.png');
    const relogin = await raw(request, 'POST', '/auth/wechat-login', {
      data: { code: nickCode, nickname: '更新后的昵称' },
    });
    expect(relogin.status).toBe(200);
    expect((relogin.body as AuthResult).user.id).toBe((withNickname.body as AuthResult).user.id);
    expect((relogin.body as AuthResult).user.nickname).toBe('更新后的昵称');

    // AND-03：旧注册/邮箱验证接口返回 404
    for (const legacyPath of ['/auth/register', '/auth/verify-email']) {
      const legacy = await raw(request, 'POST', legacyPath, { data: {} });
      expect(legacy.status, legacyPath).toBe(404);
      expect(errorCode(legacy)).toBe('ROUTE_NOT_FOUND');
    }

    // AND-04：未知字段返回 400 INVALID_REQUEST
    const unknown = await raw(request, 'POST', '/auth/wechat-login', {
      data: { code: `e2e-extra-${stamp()}`, extraField: 'x' },
    });
    expect(unknown.status).toBe(400);
    expect(errorCode(unknown)).toBe('INVALID_REQUEST');
    expect(fieldErrors(unknown).extraField).toBeTruthy();
  });

  test('M1-01 手机号绑定、脱敏与档案更新', async ({ request }) => {
    // WHEN：买家更新资料并在下单时提交 11 位大陆手机号，随后运营/买家分别查询
    // THEN：档案更新、手机号绑定用户与订单快照；运营接口脱敏、买家本人订单详情保留完整号码；非法字段返回 400
    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { stock: 5 });
    const buyer = await createBuyerWithAddress(request);

    const updated = await raw(request, 'PUT', '/users/me', {
      token: buyer.token,
      headers: { 'Idempotency-Key': newKey('profile') },
      data: { nickname: '新买家', avatarUrl: 'https://example.com/a.png' },
    });
    expect(updated.status, JSON.stringify(updated.body)).toBe(200);
    expect((updated.body as UserInfo).nickname).toBe('新买家');
    expect((updated.body as UserInfo).avatarUrl).toBe('https://example.com/a.png');

    const badProfile = await raw(request, 'PUT', '/users/me', {
      token: buyer.token,
      headers: { 'Idempotency-Key': newKey('profile-bad') },
      data: { avatarUrl: 'javascript:alert(1)' },
    });
    expect(badProfile.status).toBe(400);
    expect(fieldErrors(badProfile).avatarUrl).toBeTruthy();

    const badOrder = await createOrderRaw(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 1,
      contactPhone: '12345',
    });
    expect(badOrder.status).toBe(400);
    expect(errorCode(badOrder)).toBe('INVALID_REQUEST');
    expect(fieldErrors(badOrder).contactPhone).toBeTruthy();

    const order = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 1,
      contactPhone: '13912345678',
    });
    expect(order.receiverPhone).toBe('13912345678');

    const buyerOrder = await getJson<ApiOrder>(request, `/orders/${order.orderNo}`, buyer.token);
    expect(buyerOrder.receiverPhone).toBe('13912345678');
    const adminOrders = await getJson<{ code: string; data: { items: ApiOrder[]; total: number; page: number; size: number } }>(
      request,
      '/admin/orders?status=ALL',
      admin.token,
    );
    expect(adminOrders.code).toBe('OK');
    expect(adminOrders.data.items.find((item) => item.orderNo === order.orderNo)?.receiverPhone).toBe('139****5678');
    const me = await getJson<UserInfo>(request, '/users/me', buyer.token);
    expect(me.phone).toBe('139****5678');
    const users = await getJson<UserInfo[]>(request, '/admin/users', admin.token);
    expect(users.find((user) => user.id === buyer.user.id)?.phone).toBe('139****5678');
  });
});

// ===========================================================================
// 五、Web 管理后台（GC-16～GC-17）
// ===========================================================================

test.describe('Web 管理后台', () => {
  test('GC-16 管理后台 Web 端形态', async ({ page, request }) => {
    // WHEN-16：访问 Web 前端根路径与旧买家/商家路由
    // THEN-16：仅提供运营登录与后台管理页面（概览、用户、分类、商品、订单、退款单），根路径与旧路由重定向至后台或登录页
    // AND-01：管理后台金额以元展示、订单状态文案与新状态机一致，写请求自动携带 Idempotency-Key
    for (const legacyPath of ['/cart', '/orders', '/seller', '/register', '/verify-email']) {
      await page.goto(legacyPath, { waitUntil: 'domcontentloaded' });
      await expect(page, legacyPath).toHaveURL(/\/login/);
    }

    const admin = await loginAdminApi(request);
    const product = await createProductApi(request, admin.token, { priceCents: 7900, stock: 5 });
    const buyer = await createBuyerWithAddress(request);
    const order = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 2,
    });
    const paid = await payApi(request, buyer.token, order.orderNo);
    expect(paid.status).toBe(200);

    const writes = captureWrites(page);
    await loginAdminUi(page);

    // 已登录访问旧路由重定向至后台
    await page.goto('/seller', { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveURL(/\/admin/);
    await page.goto('/orders', { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveURL(/\/admin/);

    for (const label of ['数据概览', '用户管理', '分类管理', '商品管理', '订单管理', '退款单']) {
      await expect(page.locator('.el-tabs__item').filter({ hasText: label })).toBeVisible();
    }

    // 订单状态文案与金额展示
    await clickTab(page, '订单管理');
    await page.getByRole('button', { name: '刷新', exact: true }).click();
    const orderRow = page.locator('.el-table__row:visible').filter({ hasText: order.orderNo });
    await expect(orderRow).toBeVisible();
    await expect(page.locator(`[data-testid="order-status-${order.orderNo}"]`)).toContainText('已支付待发货');
    await expect(page.locator(`[data-testid="order-amount-${order.orderNo}"]`)).toHaveText('¥158.00');

    // 写请求自动携带 Idempotency-Key（通过用户锁定/解锁触发）
    await clickTab(page, '用户管理');
    const userRow = page.locator('.el-table__row:visible').filter({ hasText: buyer.user.username });
    await expect(userRow).toBeVisible();
    await userRow.locator(`[data-testid="user-toggle-${buyer.user.id}"]`).click();
    await messageBox(page).getByRole('button', { name: '确定锁定', exact: true }).click();
    await expectToast(page, '已锁定');
    const lockWrite = findWrite(writes, 'POST', `/admin/users/${buyer.user.id}/status`);
    expect(lockWrite, '锁定用户应发出写请求').toBeTruthy();
    expect(lockWrite?.key).toMatch(KEY_PATTERN);

    await userRow.locator(`[data-testid="user-toggle-${buyer.user.id}"]`).click();
    await messageBox(page).getByRole('button', { name: '确定解锁', exact: true }).click();
    await expectToast(page, '已解锁');
  });

  test('GC-17 管理后台可完成核心运营动作', async ({ page, request }) => {
    // WHEN-17：运营在后台新增/编辑商品、上架/下架、查看订单并发货、同意退款
    // THEN-17：各写操作携带幂等键成功执行，页面状态与数据库一致；重复提交同一操作不会产生重复副作用
    const admin = await loginAdminApi(request);
    const name = `GC17商品-${stamp()}`;
    const writes = captureWrites(page);

    await loginAdminUi(page);
    await clickTab(page, '商品管理');

    // 新增商品（元 -> 分整数转换 79.00 -> 7900）
    await page.locator('[data-testid="product-create"]').click();
    const dialog = visibleDialog(page);
    await expect(dialog).toBeVisible();
    await dialog.locator('[data-testid="product-form-name"]').fill(name);
    await dialog.locator('textarea[placeholder="请输入商品描述"]').fill('E2E 后台新增商品');
    await dialog.locator('[data-testid="product-form-price"]').fill('79.00');
    await dialog.locator('[data-testid="product-form-stock"] input').fill('5');
    await dialog
      .locator('[data-testid="product-cover-file"]')
      .setInputFiles({ name: 'e2e-cover.png', mimeType: 'image/png', buffer: E2E_PNG_BYTES });
    await expect(dialog.locator('[data-testid="product-cover-url"]')).toContainText('/api/files/products/');
    await dialog.locator('[data-testid="product-form-submit"]').click();
    await expectToast(page, '商品已新增');

    const uploadWrite = findWrite(writes, 'POST', '/api/admin/products/images');
    expect(uploadWrite, '上传主图应发出写请求').toBeTruthy();
    expect(uploadWrite?.key).toMatch(KEY_PATTERN);
    const createWrite = writes.find(
      (entry) => entry.method === 'POST' && entry.url.endsWith('/api/admin/products'),
    );
    expect(createWrite).toBeTruthy();
    expect(createWrite?.key).toMatch(KEY_PATTERN);
    expect(JSON.parse(createWrite?.body ?? '{}').priceCents).toBe(7900);

    // 查询刚创建的商品 ID
    const createdList = await getJson<ApiProduct[]>(
      request,
      `/admin/products?keyword=${encodeURIComponent(name)}`,
      admin.token,
    );
    const product = createdList.find((item) => item.title === name);
    expect(product, '后台新增商品应写入数据库').toBeTruthy();
    if (!product) return;
    expect(product.priceCents).toBe(7900);

    // 列表以元展示
    await page.locator('[data-testid="product-search-keyword"]').fill(name);
    await page.getByRole('button', { name: '查询', exact: true }).click();
    const productRow = page.locator('.el-table__row:visible').filter({ hasText: name });
    await expect(productRow).toBeVisible();
    await expect(page.locator(`[data-testid="product-price-${product.id}"]`)).toHaveText('¥79.00');

    // 编辑商品（88.50 -> 8850）
    await page.locator(`[data-testid="product-edit-${product.id}"]`).click();
    const editDialog = visibleDialog(page);
    await expect(editDialog).toBeVisible();
    await expect(editDialog.locator('[data-testid="product-form-price"]')).toHaveValue('79.00');
    await editDialog.locator('[data-testid="product-form-price"]').fill('88.50');
    await editDialog.locator('[data-testid="product-form-submit"]').click();
    await expectToast(page, '商品已更新');
    const updateWrite = findWrite(writes, 'PUT', `/api/admin/products/${product.id}`);
    expect(updateWrite).toBeTruthy();
    expect(updateWrite?.key).toMatch(KEY_PATTERN);
    expect(JSON.parse(updateWrite?.body ?? '{}').priceCents).toBe(8850);
    await expect(page.locator(`[data-testid="product-price-${product.id}"]`)).toHaveText('¥88.50');

    // 下架 -> 上架
    await page.locator(`[data-testid="product-toggle-${product.id}"]`).click();
    await expectToast(page, '商品已下架');
    await expect(productRow).toContainText('已下架');
    await page.locator(`[data-testid="product-toggle-${product.id}"]`).click();
    await expectToast(page, '商品已上架');
    await expect(productRow).toContainText('上架中');
    const toggleWrites = writes.filter(
      (entry) => entry.method === 'POST' && entry.url.includes(`/admin/products/${product.id}/status`),
    );
    expect(toggleWrites.length).toBeGreaterThanOrEqual(2);
    for (const entry of toggleWrites) {
      expect(entry.key).toMatch(KEY_PATTERN);
    }

    // 通过 API 创建一笔已支付订单（商品单价 8850 分）
    const buyer = await createBuyerWithAddress(request);
    const order = await createOrderApi(request, buyer.token, {
      addressId: buyer.addressId,
      productId: product.id,
      quantity: 1,
    });
    expect(order.totalAmountCents).toBe(8850);
    const paid = await payApi(request, buyer.token, order.orderNo);
    expect(paid.status).toBe(200);

    // 订单管理：查看并发货
    await clickTab(page, '订单管理');
    await page.getByRole('button', { name: '刷新', exact: true }).click();
    const orderRow = page.locator('.el-table__row:visible').filter({ hasText: order.orderNo });
    await expect(orderRow).toBeVisible();
    await page.locator(`[data-testid="ship-btn-${order.orderNo}"]`).click();
    const shipDialog = page.locator('.el-dialog:visible').filter({ hasText: '订单发货' });
    await shipDialog.locator('input[data-testid="ship-company-input"]').fill('顺丰速运');
    await shipDialog.locator('input[data-testid="ship-no-input"]').fill('SF10000001');
    await shipDialog.getByRole('button', { name: '确认发货', exact: true }).click();
    await expectToast(page, '发货成功');
    // 默认筛选为「已支付待发货」，发货后订单转入已发货，需切换到全部状态查看
    await page.locator('.el-select').filter({ hasText: '已支付待发货' }).click();
    await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '全部状态' }).click();
    await page.getByRole('button', { name: '刷新', exact: true }).click();
    await expect(page.locator(`[data-testid="order-status-${order.orderNo}"]`)).toContainText('已发货');
    const shipWrite = findWrite(writes, 'POST', `/admin/orders/${order.orderNo}/ship`);
    expect(shipWrite).toBeTruthy();
    expect(shipWrite?.key).toMatch(KEY_PATTERN);

    // AND-01：重复提交同一操作（相同幂等键重放）不产生重复副作用
    const shippedBefore = await getJson<ApiOrder>(request, `/orders/${order.orderNo}`, buyer.token);
    expect(shippedBefore.status).toBe('SHIPPED');
    const replayKey = shipWrite?.key ?? '';
    expect(replayKey).toMatch(KEY_PATTERN);
    const replay = await raw(request, 'POST', `/admin/orders/${order.orderNo}/ship`, {
      token: admin.token,
      headers: { 'Idempotency-Key': replayKey },
      data: { shippingCompany: '顺丰速运', shippingNo: 'SF10000001' },
    });
    expect(replay.status, JSON.stringify(replay.body)).toBe(200);
    expect((replay.body as ApiOrder).status).toBe('SHIPPED');
    expect((replay.body as ApiOrder).shippedAt).toBe(shippedBefore.shippedAt);

    // 买家对已发货订单申请退款
    const applied = await applyRefundApi(request, buyer.token, order.orderNo);
    expect(applied.status, JSON.stringify(applied.body)).toBe(201);
    const refund = applied.body as ApiRefund;

    // 退款单：同意退款
    await clickTab(page, '退款单');
    await page.getByRole('button', { name: '刷新', exact: true }).click();
    const refundRow = page.locator('.el-table__row:visible').filter({ hasText: refund.refundNo });
    await expect(refundRow).toBeVisible();
    await page.locator(`[data-testid="refund-approve-${refund.refundNo}"]`).click();
    const prompt = messageBox(page);
    await expect(prompt).toBeVisible();
    await prompt.getByRole('button', { name: '同意退款', exact: true }).click();
    await expectToast(page, '已同意退款');
    await expect(page.locator(`[data-testid="refund-status-${refund.refundNo}"]`)).toContainText('已退款');
    const approveWrite = findWrite(writes, 'POST', `/admin/refunds/${refund.refundNo}/approve`);
    expect(approveWrite).toBeTruthy();
    expect(approveWrite?.key).toMatch(KEY_PATTERN);

    // 页面状态与数据库一致
    const finalOrder = await getJson<ApiOrder>(request, `/orders/${order.orderNo}`, buyer.token);
    expect(finalOrder.status).toBe('REFUNDED');
    const refunds = await getJson<ApiRefund[]>(request, '/admin/refunds', admin.token);
    expect(refunds.find((item) => item.refundNo === refund.refundNo)?.status).toBe('REFUNDED');
    const products = await getJson<ApiProduct[]>(
      request,
      `/admin/products?keyword=${encodeURIComponent(name)}`,
      admin.token,
    );
    const savedProduct = products.find((item) => item.id === product.id);
    expect(savedProduct?.priceCents).toBe(8850);
    expect(savedProduct?.status).toBe('on');

    // AND-02：管理端所有写请求均携带幂等键
    const adminWrites = writes.filter((entry) => entry.url.includes('/api/admin/'));
    expect(adminWrites.length).toBeGreaterThanOrEqual(5);
    for (const entry of adminWrites) {
      expect(entry.key, `${entry.method} ${entry.url}`).toMatch(KEY_PATTERN);
    }
  });
});

// ===========================================================================
// 六、汇总与文档一致（GC-18）
// ===========================================================================

test.describe('汇总与文档一致', () => {
  test('GC-18 汇总与文档一致', async ({ request }) => {
    // WHEN-18：执行校验脚本与 E2E，检查文档与开发库
    // THEN-18：README.md、docs/specs/auth-module.md 与平台规格一致；开发库无商家/购物车/多商户残留
    const root = process.cwd();
    const readme = fs.readFileSync(path.join(root, 'README.md'), 'utf8');
    expect(readme).toContain('微信小程序');
    expect(readme).toContain('Web 管理后台');
    expect(readme).toContain('Idempotency-Key');
    expect(readme).toContain('GC-01～GC-18');
    expect(readme).toContain('admin / admin123');
    expect(readme).not.toContain('merchant1 / merchant123');
    expect(readme).not.toContain('`POST` | `/api/auth/register`');

    const authDoc = fs.readFileSync(path.join(root, 'docs', 'specs', 'auth-module.md'), 'utf8');
    expect(authDoc).toContain('wechat-login');
    expect(authDoc).toContain('Idempotency-Key');
    expect(authDoc).toContain('GC-14');
    expect(authDoc).toContain('GC-15');
    expect(authDoc).not.toContain('S1 注册成功');

    const platformSpec = fs.readFileSync(
      path.join(root, 'openspec', 'changes', 'refactor-platform-conventions', 'specs', 'platform', 'spec.md'),
      'utf8',
    );
    for (let i = 1; i <= 18; i += 1) {
      const id = `GC-${String(i).padStart(2, '0')}`;
      expect(platformSpec, id).toContain(id);
    }

    // AND-01：开发库种子数据干净：仅运营账号 + 分类 + 单规格商品，无商家/购物车/多商户残留
    const admin = await loginAdminApi(request);
    expect(admin.user.role).toBe('ADMIN');

    const users = await getJson<UserInfo[]>(request, '/admin/users', admin.token);
    expect(users.some((user) => user.username === 'admin' && user.role === 'ADMIN')).toBe(true);
    for (const user of users) {
      expect(['ADMIN', 'BUYER']).toContain(user.role);
    }

    const categories = await getJson<Array<{ id: number; name: string }>>(request, '/categories');
    expect(categories.length).toBeGreaterThanOrEqual(8);

    const products = await getJson<ApiProduct[]>(request, '/admin/products', admin.token);
    expect(products.length).toBeGreaterThanOrEqual(20);
    for (const item of products) {
      expect(typeof item.priceCents).toBe('number');
      expect(Number.isInteger(item.priceCents)).toBe(true);
      expect(item).not.toHaveProperty('shopId');
      expect(item).not.toHaveProperty('shopName');
    }

    for (const legacy of ['/cart', '/shops', '/merchant/products', '/after-sales/mine']) {
      const result = await raw(request, 'GET', legacy, { token: admin.token });
      expect(result.status, legacy).toBe(404);
      expect(errorCode(result)).toBe('ROUTE_NOT_FOUND');
    }
  });
});
