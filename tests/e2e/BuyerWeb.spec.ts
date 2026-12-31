import { expect, test, type APIRequestContext, type Page } from '@playwright/test'

/**
 * 买家 Web 端（/buyer/*）端到端测试。
 * 前置条件与 XiaoFanDianShang.spec.ts 相同：dev 后端（8080，WECHAT_MOCK/PAY_MOCK/SMS_MOCK 默认 true）与前端 dev server（5173）。
 */
const BASE_URL = process.env.E2E_BASE_URL ?? 'http://localhost:5173'
const API = `${BASE_URL}/api`
const ADMIN = { username: 'admin', password: 'admin123' }
const REVIEW_PNG_BYTES = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
)

let seq = 0
function stamp(): string {
  seq += 1
  return `${Date.now().toString(36)}${seq}`
}

function newKey(prefix = 'buyer-web'): string {
  return `${prefix}-${stamp()}-${Math.random().toString(36).slice(2, 10)}`
}

function newPhone(): string {
  const prefixes = ['138', '139', '137', '136', '135']
  const prefix = prefixes[seq % prefixes.length]
  const rest = String(Math.floor(Math.random() * 1e8)).padStart(8, '0')
  return `${prefix}${rest}`
}

interface ApiResult {
  status: number
  body: unknown
}

interface ProductItem {
  id: number
  stock: number
  soldOut?: boolean
}

interface RefundItem {
  refundNo: string
  status: string
}

async function api(
  request: APIRequestContext,
  method: string,
  apiPath: string,
  options: { token?: string; data?: unknown; key?: string } = {},
): Promise<ApiResult> {
  const headers: Record<string, string> = {}
  if (options.token) headers.Authorization = `Bearer ${options.token}`
  if (options.key) headers['Idempotency-Key'] = options.key
  const response = await request.fetch(`${API}${apiPath}`, {
    method,
    headers,
    data: options.data,
  })
  const text = await response.text()
  let body: unknown = null
  if (text) {
    try {
      body = JSON.parse(text)
    } catch {
      body = text
    }
  }
  return { status: response.status(), body }
}

async function adminLogin(request: APIRequestContext): Promise<string> {
  const result = await api(request, 'POST', '/auth/login', { data: ADMIN })
  expect(result.status, JSON.stringify(result.body)).toBe(200)
  return (result.body as { token: string }).token
}

async function loginBuyerViaUi(page: Page, phone: string): Promise<void> {
  await page.goto('/buyer/login')
  await page.locator('input[data-testid="buyer-login-phone"]').fill(phone)
  await page.locator('[data-testid="buyer-login-send-code"]').click()
  await expect(page.locator('[data-testid="buyer-login-mock-code"]')).toContainText('123456')
  await page.locator('input[data-testid="buyer-login-code"]').fill('123456')
  await page.locator('[data-testid="buyer-login-submit"]').click()
  await expect(page).not.toHaveURL(/\/buyer\/login/)
  await expect(page.locator('[data-testid="buyer-header-name"]')).toBeVisible()
}

test.describe('买家 Web 端', () => {
  test('未登录浏览、跳转登录、手机号验证码登录与退出', async ({ page }, testInfo) => {
    await page.goto('/buyer')
    const firstCard = page.locator('.product-card').first()
    await expect(firstCard).toBeVisible({ timeout: 15000 })

    // 淘宝风格首页：搜索区、分类侧栏、Banner、信息卡与图片加载
    await expect(page.locator('input[data-testid="buyer-search-input"]')).toBeVisible()
    await expect(page.locator('[data-testid="buyer-category-sidebar"]')).toBeVisible()
    if (testInfo.project.name === 'desktop') {
      await expect(page.locator('[data-testid="buyer-user-card"]')).toBeVisible()
    } else {
      await expect(page.locator('[data-testid="buyer-user-card"]')).toBeAttached()
    }
    const bannerImg = page.locator('[data-testid="buyer-banner-image"]')
    await expect(bannerImg).toBeVisible()
    await expect
      .poll(async () => bannerImg.evaluate((el) => (el as { naturalWidth: number }).naturalWidth))
      .toBeGreaterThan(0)
    const firstCover = firstCard.locator('img')
    await expect
      .poll(async () => firstCover.evaluate((el) => (el as { naturalWidth: number }).naturalWidth))
      .toBeGreaterThan(0)

    // 分类侧栏筛选：重新请求 categoryId=1 并高亮当前分类
    const categoryResp = page.waitForResponse(
      (resp) => resp.url().includes('/api/products') && resp.url().includes('categoryId=1') && resp.request().method() === 'GET',
    )
    await page.locator('[data-testid="buyer-category-item-1"]').click()
    await categoryResp
    await expect(page.locator('[data-testid="buyer-category-item-1"]')).toHaveClass(/is-active/)
    await expect(firstCard).toBeVisible({ timeout: 15000 })

    await firstCard.click()
    await expect(page).toHaveURL(/\/buyer\/products\/\d+/)
    await expect(page.locator('[data-testid="buyer-product-title"]')).toBeVisible()
    // 未登录可查看评论区，但不显示删除按钮
    await expect(page.locator('[data-testid="buyer-review-section"]')).toBeVisible()
    await expect(page.locator('[data-testid^="buyer-review-delete-"]')).toHaveCount(0)

    // 未登录点击立即购买 → 引导登录并携带 redirect
    await page.locator('[data-testid="buyer-product-buy"]').click()
    await expect(page).toHaveURL(/\/buyer\/login\?redirect=/)
    await expect(page.locator('input[data-testid="buyer-login-phone"]')).toBeVisible()

    // 未登录访问订单页被守卫拦截
    await page.goto('/buyer/orders')
    await expect(page).toHaveURL(/\/buyer\/login\?redirect=/)

    // 手机号 + mock 验证码登录后回到 redirect 目标（订单页）
    await page.locator('input[data-testid="buyer-login-phone"]').fill(newPhone())
    await page.locator('[data-testid="buyer-login-send-code"]').click()
    await expect(page.locator('[data-testid="buyer-login-mock-code"]')).toContainText('123456')
    await page.locator('input[data-testid="buyer-login-code"]').fill('123456')
    await page.locator('[data-testid="buyer-login-submit"]').click()
    await expect(page).toHaveURL(/\/buyer\/orders/)
    await expect(page.locator('[data-testid="buyer-header-name"]')).toBeVisible()

    // 退出登录回到首页，展示登录入口
    await page.locator('[data-testid="buyer-logout-btn"]').click()
    await expect(page).toHaveURL(/\/buyer$/)
    await expect(page.locator('[data-testid="buyer-login-entry"]')).toBeVisible()
  })

  test('下单支付、发货物流、退款申请与记录、个人中心与地址', async ({ page, request }) => {
    const phone = newPhone()
    await loginBuyerViaUi(page, phone)

    // 通过公开商品接口选择一件有库存的在售商品
    const productsResp = await api(request, 'GET', '/products?page=1&size=50&sort=price_asc')
    expect(productsResp.status).toBe(200)
    const product = (productsResp.body as { items: ProductItem[] }).items.find(
      (item) => item.stock > 0 && !item.soldOut,
    )
    if (!product) throw new Error('需要至少一件有库存商品')

    const idemHeaders: string[] = []
    page.on('request', (req) => {
      if (req.method() === 'POST' && /\/(orders|refunds)$/.test(new URL(req.url()).pathname)) {
        const key = req.headers()['idempotency-key']
        if (key) idemHeaders.push(key)
      }
    })

    await page.goto(`/buyer/checkout?productId=${product.id}`)
    await page.locator('[data-testid="buyer-address-add"]').click()
    await page.locator('input[data-testid="buyer-address-name"]').fill('王小明')
    await page.locator('input[data-testid="buyer-address-phone"]').fill('13800001234')
    await page.locator('input[data-testid="buyer-address-region"]').fill('浙江省 杭州市 西湖区')
    await page.locator('input[data-testid="buyer-address-detail"]').fill('文三路 100 号 2 幢 301')
    await page.locator('[data-testid="buyer-address-form-submit"]').click()
    await expect(page.locator('[data-testid^="buyer-address-radio-"]').first()).toBeVisible()

    await page.locator('input[data-testid="buyer-checkout-phone"]').fill(phone)
    await page.locator('[data-testid="buyer-checkout-submit"]').click()
    await expect(page).toHaveURL(/\/buyer\/pay\/ORD/)
    const orderNo = page.url().split('/buyer/pay/')[1] ?? ''

    await expect(page.locator('[data-testid="buyer-pay-order-no"]')).toContainText(orderNo)
    await page.locator('[data-testid="buyer-pay-submit"]').click()
    await expect(page).toHaveURL(new RegExp(`/buyer/orders/${orderNo}$`))
    await expect(page.locator('[data-testid="buyer-order-status"]')).toContainText('已支付待发货')

    // 运营发货后买家详情展示物流信息
    const admin = await adminLogin(request)
    const shippingNo = `SF${stamp()}`
    const shipped = await api(request, 'POST', `/admin/orders/${orderNo}/ship`, {
      token: admin,
      key: newKey('ship'),
      data: { shippingCompany: '顺丰速运', shippingNo },
    })
    expect(shipped.status, JSON.stringify(shipped.body)).toBe(200)
    await page.reload()
    await expect(page.locator('[data-testid="buyer-order-shipping"]')).toBeVisible()
    await expect(page.locator('[data-testid="buyer-order-shipping"]')).toContainText('顺丰速运')
    await expect(page.locator('[data-testid="buyer-order-shipping"]')).toContainText(shippingNo)

    // 第一次申请退款 → 待审核 → 运营驳回
    await page.locator('[data-testid="buyer-refund-apply"]').click()
    await page.locator('input[data-testid="buyer-refund-reason"]').fill('商品与描述不符')
    await page.locator('textarea[data-testid="buyer-refund-desc"]').fill('希望退货退款')
    await page.locator('[data-testid="buyer-refund-submit"]').click()
    await expect(page.locator('[data-testid^="buyer-refund-status-"]').first()).toContainText('待审核')

    const firstRefundList = await api(request, 'GET', `/admin/refunds?orderNo=${orderNo}`, { token: admin })
    expect(firstRefundList.status).toBe(200)
    const pendingRefund = (firstRefundList.body as RefundItem[]).find((item) => item.status === 'PENDING')
    if (!pendingRefund) throw new Error('未找到待审核退款')
    const rejected = await api(request, 'POST', `/admin/refunds/${pendingRefund.refundNo}/reject`, {
      token: admin,
      key: newKey('reject'),
      data: { rejectReason: '不符合退款条件' },
    })
    expect(rejected.status, JSON.stringify(rejected.body)).toBe(200)
    await page.reload()
    await expect(page.locator(`[data-testid="buyer-refund-status-${pendingRefund.refundNo}"]`)).toContainText('已驳回')
    await expect(page.locator('[data-testid="buyer-order-refunds"]')).toContainText('不符合退款条件')
    await expect(page.locator('[data-testid="buyer-order-status"]')).toContainText('已发货')

    // 重新申请退款 → 运营同意 → 订单与退款记录展示已退款
    await page.locator('[data-testid="buyer-refund-apply"]').click()
    await page.locator('input[data-testid="buyer-refund-reason"]').fill('商品质量问题')
    await page.locator('textarea[data-testid="buyer-refund-desc"]').fill('重新申请退款')
    await page.locator('[data-testid="buyer-refund-submit"]').click()
    await expect(page.locator('[data-testid^="buyer-refund-status-"]').first()).toContainText('待审核')

    const secondRefundList = await api(request, 'GET', `/admin/refunds?orderNo=${orderNo}`, { token: admin })
    const secondPending = (secondRefundList.body as RefundItem[]).find((item) => item.status === 'PENDING')
    if (!secondPending) throw new Error('未找到待审核退款')
    const approved = await api(request, 'POST', `/admin/refunds/${secondPending.refundNo}/approve`, {
      token: admin,
      key: newKey('approve'),
      data: { reply: '同意退款' },
    })
    expect(approved.status, JSON.stringify(approved.body)).toBe(200)
    expect((approved.body as { status: string }).status).toBe('REFUNDED')
    await page.reload()
    await expect(page.locator('[data-testid="buyer-order-status"]')).toContainText('已退款')
    await expect(page.locator(`[data-testid="buyer-refund-status-${secondPending.refundNo}"]`)).toContainText('已退款')
    await expect(page.locator('[data-testid="buyer-order-refunds"]')).toContainText('MOCK-')

    // 下单与退款写请求均携带 Idempotency-Key
    expect(idemHeaders.length).toBeGreaterThanOrEqual(3)

    // 我的退款列表
    await page.goto('/buyer/refunds')
    await expect(page.locator('[data-testid="buyer-refunds-table"]')).toBeVisible()
    await expect(page.locator(`[data-testid="buyer-refund-status-${secondPending.refundNo}"]`)).toContainText('已退款')

    // 个人中心：修改昵称
    const nickname = `E2E买家${stamp()}`
    await page.goto('/buyer/profile')
    await page.locator('input[data-testid="buyer-profile-nickname"]').fill(nickname)
    await page.locator('[data-testid="buyer-profile-save"]').click()
    await expect(page.locator('[data-testid="buyer-profile-name-display"]')).toContainText(nickname)
    await expect(page.locator('[data-testid="buyer-header-name"]')).toContainText(nickname)

    // 地址新增与删除
    await page.locator('[data-testid="buyer-address-add"]').click()
    const dialog = page.locator('.el-dialog:visible').filter({ hasText: '新增地址' })
    await dialog.locator('input[data-testid="buyer-address-name"]').fill('李小红')
    await dialog.locator('input[data-testid="buyer-address-phone"]').fill('13900005678')
    await dialog.locator('input[data-testid="buyer-address-region"]').fill('江苏省 南京市 鼓楼区')
    await dialog.locator('input[data-testid="buyer-address-detail"]').fill('中山路 1 号')
    await dialog.locator('[data-testid="buyer-address-submit"]').click()
    const addressCard = page.locator('.address-item').filter({ hasText: '李小红' })
    await expect(addressCard).toBeVisible()
    await addressCard.locator('[data-testid^="buyer-address-delete-"]').click()
    await page.getByRole('button', { name: '确认删除', exact: true }).click()
    await expect(addressCard).toHaveCount(0)
  })

  test('完成订单提交带图评价、商品详情展示与删除权限', async ({ page, request }) => {
    const phone = newPhone()
    await loginBuyerViaUi(page, phone)
    const token = await page.evaluate(() => localStorage.getItem('mall_token') ?? '')
    expect(token).not.toBe('')

    const productsResp = await api(request, 'GET', '/products?page=1&size=50&sort=price_asc')
    expect(productsResp.status).toBe(200)
    const product = (productsResp.body as { items: ProductItem[] }).items.find(
      (item) => item.stock > 0 && !item.soldOut,
    )
    if (!product) throw new Error('需要至少一件有库存商品')

    const detailBefore = await api(request, 'GET', `/products/${product.id}`)
    expect(detailBefore.status).toBe(200)
    const countBefore = (detailBefore.body as { reviewCount: number }).reviewCount

    const addressResp = await api(request, 'POST', '/addresses', {
      token,
      key: newKey('addr'),
      data: {
        receiverName: '评价测试',
        phone: '13800001234',
        region: '浙江省 杭州市 西湖区',
        detailAddress: '文三路 100 号',
        isDefault: true,
      },
    })
    expect([200, 201], JSON.stringify(addressResp.body)).toContain(addressResp.status)
    const addressList = addressResp.body as Array<{ id: number }> | { id: number }
    const addressId = Array.isArray(addressList) ? addressList[0]?.id : addressList.id
    if (addressId === undefined) throw new Error('创建收货地址失败')

    const orderResp = await api(request, 'POST', '/orders', {
      token,
      key: newKey('order'),
      data: { addressId, productId: product.id, quantity: 1, contactPhone: '13800001234' },
    })
    expect(orderResp.status, JSON.stringify(orderResp.body)).toBe(201)
    const orderNo = (orderResp.body as { orderNo: string }).orderNo

    const payResp = await api(request, 'POST', `/orders/${orderNo}/pay`, {
      token,
      key: newKey('pay'),
      data: { paymentMethod: 'WECHAT' },
    })
    expect(payResp.status, JSON.stringify(payResp.body)).toBe(200)

    const admin = await adminLogin(request)
    const shipResp = await api(request, 'POST', `/admin/orders/${orderNo}/ship`, {
      token: admin,
      key: newKey('ship'),
      data: { shippingCompany: '顺丰速运', shippingNo: `SF${stamp()}` },
    })
    expect(shipResp.status, JSON.stringify(shipResp.body)).toBe(200)

    // 确认收货后出现评价入口
    await page.goto(`/buyer/orders/${orderNo}`)
    await page.locator('[data-testid="buyer-order-confirm"]').click()
    await page.getByRole('button', { name: '确认收货', exact: true }).click()
    await expect(page.locator('[data-testid="buyer-order-status"]')).toContainText('已完成')
    await page.locator('[data-testid="buyer-review-open"]').click()
    await expect(page.locator('[data-testid="buyer-review-dialog"]')).toBeVisible()

    const reviewContent = `E2E 评价 ${stamp()} 质量很好`
    await page.locator('[data-testid="buyer-review-rating-input"] .el-rate__item').nth(4).click()
    await page.locator('textarea[data-testid="buyer-review-content-input"]').fill(reviewContent)
    await page.locator('input[data-testid="buyer-review-upload"]').setInputFiles([
      { name: 'review-1.png', mimeType: 'image/png', buffer: REVIEW_PNG_BYTES },
      { name: 'review-2.png', mimeType: 'image/png', buffer: REVIEW_PNG_BYTES },
    ])
    await expect(page.locator('[data-testid="buyer-review-uploaded-0"]')).toBeVisible()
    await expect(page.locator('[data-testid="buyer-review-uploaded-1"]')).toBeVisible()
    await page.locator('[data-testid="buyer-review-image-remove-1"]').click()
    await expect(page.locator('[data-testid="buyer-review-uploaded-1"]')).toHaveCount(0)
    await expect(page.locator('[data-testid="buyer-review-uploaded-0"]')).toBeVisible()

    await page.locator('[data-testid="buyer-review-submit"]').click()
    await expect(page.locator('[data-testid="buyer-order-reviewed"]')).toContainText('已评价')
    await expect(page.locator('[data-testid="buyer-review-dialog"]')).toBeHidden()

    const reviewsResp = await api(request, 'GET', `/products/${product.id}/reviews`)
    expect(reviewsResp.status).toBe(200)
    const review = (reviewsResp.body as Array<{ id: number; userId: number; content: string; images: string[] }>).find(
      (item) => item.content === reviewContent,
    )
    if (!review) throw new Error('未找到刚提交的评价')
    expect(review.images.length).toBe(1)

    // 商品详情展示评分、评论与图片缩略图预览
    await page.goto(`/buyer/products/${product.id}`)
    await expect(page.locator('[data-testid="buyer-review-section"]')).toContainText(reviewContent)
    await expect(page.locator(`[data-testid="buyer-review-item-${review.id}"]`)).toBeVisible()
    const reviewImage = page.locator(`[data-testid="buyer-review-image-${review.id}-0"]`)
    await expect(reviewImage).toBeVisible()
    await reviewImage.click()
    await expect(page.locator('.el-image-viewer__wrapper')).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(page.locator('.el-image-viewer__wrapper')).toBeHidden()

    // 运营/商家不得删除用户评价
    const adminDelete = await api(request, 'DELETE', `/reviews/${review.id}`, {
      token: admin,
      key: newKey('admin-delete-review'),
    })
    expect(adminDelete.status, JSON.stringify(adminDelete.body)).toBe(403)
    expect((adminDelete.body as { error?: { code?: string } }).error?.code).toBe('FORBIDDEN')

    // 买家在「我的评价」删除本人评价，商品详情评论消失且评分汇总回落
    await page.goto('/buyer/reviews')
    await expect(page.locator(`[data-testid="buyer-my-review-item-${review.id}"]`)).toBeVisible()
    await page.locator(`[data-testid="buyer-my-review-delete-${review.id}"]`).click()
    await page.getByRole('button', { name: '确认删除', exact: true }).click()
    await expect(page.locator(`[data-testid="buyer-my-review-item-${review.id}"]`)).toHaveCount(0)
    await expect(page.locator('[data-testid="buyer-my-reviews-empty"]')).toBeVisible()

    await page.goto(`/buyer/products/${product.id}`)
    await expect(page.locator('[data-testid="buyer-review-section"]')).not.toContainText(reviewContent)
    const detailAfter = await api(request, 'GET', `/products/${product.id}`)
    expect((detailAfter.body as { reviewCount: number }).reviewCount).toBe(countBefore)
  })
})
