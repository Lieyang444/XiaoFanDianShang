<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  adjustProductStock,
  approveRefund,
  createCategory,
  createProduct,
  deleteCategory,
  deleteProduct,
  fetchAdminOrderDetail,
  fetchAdminOrders,
  fetchAdminPayments,
  fetchAdminProducts,
  fetchAdminRefunds,
  fetchAdminStats,
  fetchAdminUsers,
  fetchAuditLogs,
  fetchFunnelEvents,
  fetchProductStockLogs,
  fetchReconDiffs,
  rejectRefund,
  resolveReconDiff,
  retryRefund,
  runAdminRecon,
  shipAdminOrder,
  updateCategory,
  updateProduct,
  updateProductStatus,
  updateUserStatus,
  uploadProductImage,
} from '@/api/admin'
import type { ApiRequestError } from '@/api/http'
import { fetchCategories } from '@/api/categories'
import type {
  AdminStats,
  AdminUser,
  AuditLog,
  Category,
  FunnelEvent,
  Order,
  PaymentRecord,
  Product,
  ProductCreatePayload,
  ProductStatus,
  ProductUpdatePayload,
  ReconDiff,
  Refund,
  StockLog,
} from '@/types'
import {
  ORDER_STATUSES,
  REFUND_STATUSES,
  auditActionText,
  centsToYuanInput,
  formatDateTime,
  formatPrice,
  orderStatusTagType,
  orderStatusText,
  paymentMethodText,
  reconDiffStatusText,
  reconDiffTypeText,
  refundStatusTagType,
  refundStatusText,
  roleText,
  userStatusText,
  yuanToCents,
} from '@/utils/format'

const activeTab = ref('dashboard')
const loading = ref(false)

const stats = ref<AdminStats | null>(null)
const users = ref<AdminUser[]>([])
const categories = ref<Category[]>([])
const products = ref<Product[]>([])
const orders = ref<Order[]>([])
const payments = ref<PaymentRecord[]>([])
const refunds = ref<Refund[]>([])

const productFilter = reactive<{ keyword: string; status: ProductStatus | '' }>({ keyword: '', status: '' })
const orderStatusFilter = ref('PAID')
const orderAbnormalFilter = ref('')
const orderPage = reactive({ page: 1, size: 20, total: 0 })
const paymentFilter = reactive({ orderNo: '', transactionId: '', status: '' })
const refundStatusFilter = ref('')
const refundOrderNoFilter = ref('')
const shippingOrderNo = ref<string | null>(null)

const shipDialogVisible = ref(false)
const shipOrderNo = ref<string | null>(null)
const shipFormError = ref('')
const submittingShip = ref(false)
const shipForm = reactive({ shippingCompany: '', shippingNo: '' })

const orderDetailVisible = ref(false)
const orderDetail = ref<Order | null>(null)
const loadingOrderDetail = ref(false)

const funnelEvents = ref<FunnelEvent[]>([])
const funnelFilter = reactive({ orderNo: '', eventType: '', userId: '' })
const funnelPage = reactive({ page: 1, size: 20, total: 0 })

const reconDiffs = ref<ReconDiff[]>([])
const reconFilter = reactive({ bizDate: '', status: '', diffType: '', page: 1, size: 20, total: 0 })
const reconRunning = ref(false)
const reconSummary = ref('')

const auditLogs = ref<AuditLog[]>([])
const auditFilter = reactive({ action: '', targetType: '', page: 1, size: 20, total: 0 })

const categoryDialogVisible = ref(false)
const categoryEditingId = ref<number | null>(null)
const savingCategory = ref(false)
const categoryForm = reactive({ name: '', sort: 0 })

const productDialogVisible = ref(false)
const productEditingId = ref<number | null>(null)
const savingProduct = ref(false)
const uploadingCover = ref(false)
const uploadingDetail = ref(false)
const productFormError = ref('')
const coverFileInput = ref<HTMLInputElement | null>(null)
const detailFileInput = ref<HTMLInputElement | null>(null)
const productForm = reactive({
  title: '',
  subtitle: '',
  description: '',
  priceYuan: '',
  stock: 0,
  stockAlert: 5,
  coverUrl: '',
  detailImages: [] as string[],
  categoryId: null as number | null,
  status: 'on' as ProductStatus,
  sortWeight: 0,
})

const stockDialogVisible = ref(false)
const stockProduct = ref<Product | null>(null)
const stockDelta = ref<number | null>(null)
const stockReason = ref('')
const stockFormError = ref('')
const savingStock = ref(false)

const logsDialogVisible = ref(false)
const logsProduct = ref<Product | null>(null)
const stockLogs = ref<StockLog[]>([])
const loadingLogs = ref(false)

const PRODUCT_STATUS_LABELS: Record<ProductStatus, string> = {
  draft: '草稿',
  on: '上架中',
  off: '已下架',
}

function productStatusText(status: ProductStatus) {
  return PRODUCT_STATUS_LABELS[status] ?? status
}

function productStatusTagType(status: ProductStatus): 'success' | 'warning' | 'info' {
  if (status === 'on') return 'success'
  if (status === 'draft') return 'warning'
  return 'info'
}

const editingProduct = computed(() => products.value.find((item) => item.id === productEditingId.value) ?? null)

async function run(task: () => Promise<void>, errorText: string) {
  loading.value = true
  try {
    await task()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : errorText)
  } finally {
    loading.value = false
  }
}

const loadStats = () =>
  run(async () => {
    stats.value = await fetchAdminStats()
  }, '加载统计数据失败')

const loadUsers = () =>
  run(async () => {
    users.value = await fetchAdminUsers()
  }, '加载用户列表失败')

const loadCategories = () =>
  run(async () => {
    categories.value = await fetchCategories()
  }, '加载分类失败')

const loadProducts = () =>
  run(async () => {
    products.value = await fetchAdminProducts({
      keyword: productFilter.keyword.trim() || undefined,
      status: productFilter.status === '' ? undefined : productFilter.status,
    })
  }, '加载商品列表失败')

const loadOrders = () =>
  run(async () => {
    const abnormal = orderAbnormalFilter.value === '' ? undefined : orderAbnormalFilter.value === 'true'
    const result = await fetchAdminOrders({
      status: orderStatusFilter.value || undefined,
      abnormal,
      page: orderPage.page,
      size: orderPage.size,
    })
    orders.value = result.items
    orderPage.total = result.total
    orderPage.page = result.page
    orderPage.size = result.size
  }, '加载订单列表失败')

const loadPayments = () =>
  run(async () => {
    payments.value = await fetchAdminPayments({
      orderNo: paymentFilter.orderNo.trim() || undefined,
      transactionId: paymentFilter.transactionId.trim() || undefined,
      status: paymentFilter.status || undefined,
    })
  }, '加载支付流水失败')

const loadRefunds = () =>
  run(async () => {
    refunds.value = await fetchAdminRefunds({
      status: refundStatusFilter.value || undefined,
      orderNo: refundOrderNoFilter.value.trim() || undefined,
    })
  }, '加载退款单列表失败')

const loadFunnelEvents = () =>
  run(async () => {
    const userId = funnelFilter.userId.trim() === '' ? undefined : Number(funnelFilter.userId.trim())
    const result = await fetchFunnelEvents({
      userId: Number.isFinite(userId) ? userId : undefined,
      orderNo: funnelFilter.orderNo.trim() || undefined,
      eventType: funnelFilter.eventType || undefined,
      page: funnelPage.page,
      size: funnelPage.size,
    })
    funnelEvents.value = result.items
    funnelPage.total = result.total
    funnelPage.page = result.page
    funnelPage.size = result.size
  }, '加载漏斗事件失败')

const loadReconDiffs = () =>
  run(async () => {
    const result = await fetchReconDiffs({
      bizDate: reconFilter.bizDate.trim() || undefined,
      status: reconFilter.status || undefined,
      diffType: reconFilter.diffType || undefined,
      page: reconFilter.page,
      size: reconFilter.size,
    })
    reconDiffs.value = result.items
    reconFilter.total = result.total
    reconFilter.page = result.page
    reconFilter.size = result.size
  }, '加载对账差异失败')

const loadAuditLogs = () =>
  run(async () => {
    const result = await fetchAuditLogs({
      action: auditFilter.action || undefined,
      targetType: auditFilter.targetType || undefined,
      page: auditFilter.page,
      size: auditFilter.size,
    })
    auditLogs.value = result.items
    auditFilter.total = result.total
    auditFilter.page = result.page
    auditFilter.size = result.size
  }, '加载审计日志失败')

function loadCurrentTab() {
  if (activeTab.value === 'dashboard') void loadStats()
  else if (activeTab.value === 'users') void loadUsers()
  else if (activeTab.value === 'categories') void loadCategories()
  else if (activeTab.value === 'products') void loadProducts()
  else if (activeTab.value === 'orders') void loadOrders()
  else if (activeTab.value === 'payments') void loadPayments()
  else if (activeTab.value === 'refunds') void loadRefunds()
  else if (activeTab.value === 'funnel') void loadFunnelEvents()
  else if (activeTab.value === 'recon') void loadReconDiffs()
  else if (activeTab.value === 'audit') void loadAuditLogs()
}

const PAYMENT_STATUS_LABELS: Record<string, string> = {
  SUCCESS: '已入账',
  EXCEPTION: '异常',
  REFUNDED: '已退款',
}

function paymentStatusText(status: string) {
  return PAYMENT_STATUS_LABELS[status] ?? status
}

function paymentStatusTagType(status: string): 'success' | 'warning' | 'info' | 'danger' {
  if (status === 'SUCCESS') return 'success'
  if (status === 'EXCEPTION') return 'danger'
  if (status === 'REFUNDED') return 'info'
  return 'warning'
}

async function handleToggleUser(user: AdminUser) {
  const next = user.status === 'active' ? 'locked' : 'active'
  const action = next === 'active' ? '解锁' : '锁定'
  try {
    await ElMessageBox.confirm(`确定${action}用户「${user.username}」吗？`, `${action}用户`, {
      type: 'warning',
      confirmButtonText: `确定${action}`,
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    const updated = await updateUserStatus(user.id, next)
    users.value = users.value.map((item) => (item.id === updated.id ? updated : item))
    ElMessage.success(`已${action}`)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  }
}

function openCategoryDialog(category?: Category) {
  categoryEditingId.value = category?.id ?? null
  categoryForm.name = category?.name ?? ''
  categoryForm.sort = category?.sort ?? 0
  categoryDialogVisible.value = true
}

async function saveCategory() {
  if (!categoryForm.name.trim()) {
    ElMessage.warning('请输入分类名称')
    return
  }
  savingCategory.value = true
  try {
    const payload = { name: categoryForm.name.trim(), sort: categoryForm.sort }
    if (categoryEditingId.value) {
      await updateCategory(categoryEditingId.value, payload)
      ElMessage.success('分类已更新')
    } else {
      await createCategory(payload)
      ElMessage.success('分类已新增')
    }
    categoryDialogVisible.value = false
    await loadCategories()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '保存分类失败')
  } finally {
    savingCategory.value = false
  }
}

async function handleDeleteCategory(category: Category) {
  try {
    await ElMessageBox.confirm(`删除分类「${category.name}」后，关联商品将变为未分类，确定删除吗？`, '删除分类', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await deleteCategory(category.id)
    ElMessage.success('分类已删除')
    await loadCategories()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '删除分类失败')
  }
}

function openProductDialog(product?: Product) {
  productFormError.value = ''
  productEditingId.value = product?.id ?? null
  productForm.title = product?.title ?? ''
  productForm.subtitle = product?.subtitle ?? ''
  productForm.description = product?.description ?? ''
  productForm.priceYuan = product ? centsToYuanInput(product.priceCents) : ''
  productForm.stock = product?.stock ?? 0
  productForm.stockAlert = product?.stockAlert ?? 5
  productForm.coverUrl = product?.coverUrl ?? ''
  productForm.detailImages = product ? [...product.detailImages] : []
  productForm.categoryId = product?.categoryId ?? null
  productForm.status = product?.status ?? 'on'
  productForm.sortWeight = product?.sortWeight ?? 0
  productDialogVisible.value = true
}

function describeFieldErrors(error: ApiRequestError): string {
  const fieldErrors = error.fieldErrors ?? {}
  const labels: Record<string, string> = {
    title: '商品标题',
    subtitle: '副标题',
    description: '商品描述',
    priceCents: '价格',
    stock: '库存',
    stockAlert: '库存预警阈值',
    sortWeight: '排序权重',
    coverUrl: '主图',
    detailImages: '详情图',
    categoryId: '分类',
    status: '状态',
    delta: '库存调整数量',
    reason: '调整原因',
    file: '图片文件',
  }
  const entries = Object.entries(fieldErrors).map(([key, value]) => `${labels[key] ?? key}：${value}`)
  return entries.length > 0 ? entries.join('；') : error.message
}

function validateImageFile(file: File): string | null {
  const allowed = ['image/jpeg', 'image/png', 'image/webp']
  if (!allowed.includes(file.type)) {
    return '仅支持 JPG/PNG/WebP 格式图片'
  }
  if (file.size > 5 * 1024 * 1024) {
    return '单张图片不能超过 5MB'
  }
  return null
}

function triggerCoverSelect() {
  if (uploadingCover.value) return
  coverFileInput.value?.click()
}

function triggerDetailSelect() {
  if (uploadingDetail.value) return
  detailFileInput.value?.click()
}

async function handleCoverFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const invalid = validateImageFile(file)
  if (invalid) {
    ElMessage.error(invalid)
    input.value = ''
    return
  }
  uploadingCover.value = true
  try {
    const result = await uploadProductImage(file)
    productForm.coverUrl = result.url
    ElMessage.success('主图上传成功')
  } catch (error) {
    ElMessage.error(
      error instanceof Error ? `主图上传失败，已保留原有图片：${error.message}` : '主图上传失败，已保留原有图片',
    )
  } finally {
    uploadingCover.value = false
    input.value = ''
  }
}

async function handleDetailFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const invalid = validateImageFile(file)
  if (invalid) {
    ElMessage.error(invalid)
    input.value = ''
    return
  }
  if (productForm.detailImages.length >= 9) {
    ElMessage.error('详情图最多上传 9 张')
    input.value = ''
    return
  }
  uploadingDetail.value = true
  try {
    const result = await uploadProductImage(file)
    productForm.detailImages.push(result.url)
    ElMessage.success('详情图上传成功')
  } catch (error) {
    ElMessage.error(
      error instanceof Error ? `详情图上传失败，已保留原有图片：${error.message}` : '详情图上传失败，已保留原有图片',
    )
  } finally {
    uploadingDetail.value = false
    input.value = ''
  }
}

function removeDetailImage(index: number) {
  productForm.detailImages.splice(index, 1)
}

function moveDetailImage(index: number, offset: number) {
  const target = index + offset
  if (target < 0 || target >= productForm.detailImages.length) return
  const list = [...productForm.detailImages]
  const [current] = list.splice(index, 1)
  list.splice(target, 0, current)
  productForm.detailImages = list
}

async function saveProduct() {
  productFormError.value = ''
  const title = productForm.title.trim()
  if (!title) {
    productFormError.value = '请输入商品标题'
    return
  }
  const priceCents = yuanToCents(productForm.priceYuan)
  if (priceCents === null || priceCents <= 0) {
    productFormError.value = '价格必须大于 0，请输入最多两位小数的金额（如 79.00）'
    return
  }
  if (!productForm.coverUrl.trim()) {
    productFormError.value = '请上传商品主图'
    return
  }
  if (!Number.isInteger(productForm.stockAlert) || productForm.stockAlert < 0 || productForm.stockAlert > 999) {
    productFormError.value = '库存预警阈值需为 0-999 的整数'
    return
  }
  if (
    !Number.isInteger(productForm.sortWeight) ||
    productForm.sortWeight < -999999 ||
    productForm.sortWeight > 999999
  ) {
    productFormError.value = '排序权重需为 -999999 到 999999 的整数'
    return
  }
  if (!productEditingId.value && (!Number.isInteger(productForm.stock) || productForm.stock < 0)) {
    productFormError.value = '库存必须为非负整数'
    return
  }
  savingProduct.value = true
  try {
    const base: ProductUpdatePayload = {
      title,
      subtitle: productForm.subtitle.trim(),
      description: productForm.description.trim(),
      priceCents,
      stockAlert: productForm.stockAlert,
      coverUrl: productForm.coverUrl.trim(),
      detailImages: [...productForm.detailImages],
      categoryId: productForm.categoryId,
      status: productForm.status,
      sortWeight: productForm.sortWeight,
    }
    if (productEditingId.value) {
      await updateProduct(productEditingId.value, base)
      ElMessage.success('商品已更新')
    } else {
      const payload: ProductCreatePayload = { ...base, stock: productForm.stock }
      await createProduct(payload)
      ElMessage.success('商品已新增')
    }
    productDialogVisible.value = false
    await loadProducts()
  } catch (error) {
    const apiError = error as ApiRequestError
    productFormError.value = describeFieldErrors(apiError)
    ElMessage.error(productFormError.value)
  } finally {
    savingProduct.value = false
  }
}

async function handleToggleProduct(product: Product) {
  const next: ProductStatus = product.status === 'on' ? 'off' : 'on'
  try {
    await updateProductStatus(product.id, next)
    ElMessage.success(next === 'on' ? '商品已上架' : '商品已下架')
    await loadProducts()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  }
}

async function handleDeleteProduct(product: Product) {
  try {
    await ElMessageBox.confirm(`删除商品「${product.title}」后将下架且买家端不可访问，确定删除吗？`, '删除商品', {
      type: 'warning',
      confirmButtonText: '确定删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await deleteProduct(product.id)
    ElMessage.success('商品已删除')
    await loadProducts()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '删除商品失败')
  }
}

function openStockDialog(product: Product) {
  stockProduct.value = product
  stockDelta.value = null
  stockReason.value = ''
  stockFormError.value = ''
  stockDialogVisible.value = true
}

async function saveStockAdjust() {
  stockFormError.value = ''
  if (!stockProduct.value) return
  const delta = stockDelta.value
  if (delta === null || !Number.isInteger(delta) || delta === 0) {
    stockFormError.value = '库存调整数量必须为非 0 整数（可正可负）'
    return
  }
  const reason = stockReason.value.trim()
  if (!reason || reason.length > 100) {
    stockFormError.value = '请填写调整原因（1-100 字符）'
    return
  }
  savingStock.value = true
  try {
    await adjustProductStock(stockProduct.value.id, { delta, reason })
    ElMessage.success('库存已调整')
    stockDialogVisible.value = false
    await loadProducts()
  } catch (error) {
    const apiError = error as ApiRequestError
    stockFormError.value = describeFieldErrors(apiError)
    ElMessage.error(stockFormError.value)
  } finally {
    savingStock.value = false
  }
}

async function openStockLogs(product: Product) {
  logsProduct.value = product
  stockLogs.value = []
  logsDialogVisible.value = true
  loadingLogs.value = true
  try {
    stockLogs.value = await fetchProductStockLogs(product.id)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载库存留痕失败')
  } finally {
    loadingLogs.value = false
  }
}

function productRowClass({ row }: { row: Product }) {
  return row.lowStock ? 'low-stock-row' : ''
}

function openShipDialog(order: Order) {
  shipOrderNo.value = order.orderNo
  shipForm.shippingCompany = order.shippingCompany ?? ''
  shipForm.shippingNo = order.shippingNo ?? ''
  shipFormError.value = ''
  shipDialogVisible.value = true
}

async function submitShip() {
  const company = shipForm.shippingCompany.trim()
  const no = shipForm.shippingNo.trim()
  if (!company || company.length > 64) {
    shipFormError.value = '物流公司必填，长度 1-64 个字符'
    return
  }
  if (!no || no.length > 64) {
    shipFormError.value = '物流单号必填，长度 1-64 个字符'
    return
  }
  if (!shipOrderNo.value) return
  shipFormError.value = ''
  submittingShip.value = true
  shippingOrderNo.value = shipOrderNo.value
  try {
    await shipAdminOrder(shipOrderNo.value, { shippingCompany: company, shippingNo: no })
    ElMessage.success('发货成功')
    shipDialogVisible.value = false
    await loadOrders()
  } catch (error) {
    shipFormError.value = error instanceof Error ? error.message : '发货失败'
    await loadOrders()
  } finally {
    submittingShip.value = false
    shippingOrderNo.value = null
  }
}

async function openOrderDetail(orderNo: string) {
  loadingOrderDetail.value = true
  orderDetail.value = null
  orderDetailVisible.value = true
  try {
    orderDetail.value = await fetchAdminOrderDetail(orderNo)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载订单详情失败')
  } finally {
    loadingOrderDetail.value = false
  }
}

async function handleApproveRefund(item: Refund) {
  let reply = ''
  try {
    const result = await ElMessageBox.prompt('同意退款后订单将变为已退款并回补库存，可填写回复内容：', '同意退款', {
      confirmButtonText: '同意退款',
      cancelButtonText: '取消',
      inputPlaceholder: '选填，默认：退款已原路退回',
      inputValue: '',
    })
    reply = result.value || ''
  } catch {
    return
  }
  try {
    await approveRefund(item.refundNo, reply.trim() || undefined)
    ElMessage.success('已同意退款')
    await loadRefunds()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
    await loadRefunds()
  }
}

async function handleRejectRefund(item: Refund) {
  let reason = ''
  try {
    const result = await ElMessageBox.prompt('驳回后订单将回滚至申请前状态，买家可重新申请，请填写驳回理由：', '驳回退款', {
      confirmButtonText: '确认驳回',
      cancelButtonText: '取消',
      inputPlaceholder: '必填，1-200 字',
      inputValidator: (value: string) => {
        const text = (value ?? '').trim()
        if (!text) return '请填写驳回理由'
        if (text.length > 500) return '驳回理由不能超过 500 字'
        return true
      },
    })
    reason = result.value || ''
  } catch {
    return
  }
  try {
    await rejectRefund(item.refundNo, reason.trim())
    ElMessage.success('已驳回退款')
    await loadRefunds()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
    await loadRefunds()
  }
}

async function handleRetryRefund(item: Refund) {
  try {
    await ElMessageBox.confirm(`确定重试退款单 ${item.refundNo} 吗？将先查询微信退款结果再重新提交。`, '重试退款', {
      type: 'warning',
      confirmButtonText: '确认重试',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    const result = await retryRefund(item.refundNo)
    ElMessage.success(result.status === 'REFUNDED' ? '退款成功' : '已重新提交退款')
    await loadRefunds()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '重试失败')
    await loadRefunds()
  }
}

async function handleRunRecon() {
  reconRunning.value = true
  try {
    const result = await runAdminRecon(reconFilter.bizDate.trim() || undefined)
    reconSummary.value = `对账日期 ${result.bizDate}：本地 ${result.localCount} 笔，微信 ${result.wechatCount} 笔，一致 ${result.matchedCount} 笔，差异 ${result.diffCount} 笔（本地独有 ${result.localOnlyCount} / 微信独有 ${result.wxOnlyCount} / 金额不一致 ${result.amountMismatchCount}）`
    ElMessage.success('对账完成')
    await loadReconDiffs()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '对账失败')
    await loadReconDiffs()
  } finally {
    reconRunning.value = false
  }
}

async function handleResolveDiff(item: ReconDiff) {
  try {
    await resolveReconDiff(item.id)
    ElMessage.success('已标记为已核对')
    await loadReconDiffs()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
    await loadReconDiffs()
  }
}

onMounted(() => {
  void loadStats()
})

watch(activeTab, () => {
  loadCurrentTab()
})
</script>

<template>
  <div class="admin-page">
    <div class="page-header">
      <h1 class="page-title">运营管理后台</h1>
      <span class="muted">平台运营数据与用户、分类、商品、订单、退款统一管理</span>
    </div>

    <div v-loading="loading" class="tb-card admin-card">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="数据概览" name="dashboard">
          <div v-if="stats" class="stat-grid">
            <div class="stat-card">
              <div class="stat-card__label">用户数</div>
              <div class="stat-card__value" data-testid="stat-user-count">{{ stats.userCount }}</div>
            </div>
            <div class="stat-card">
              <div class="stat-card__label">商品数</div>
              <div class="stat-card__value" data-testid="stat-product-count">{{ stats.productCount }}</div>
            </div>
            <div class="stat-card">
              <div class="stat-card__label">订单数</div>
              <div class="stat-card__value" data-testid="stat-order-count">{{ stats.orderCount }}</div>
            </div>
            <div class="stat-card">
              <div class="stat-card__label">待处理退款数</div>
              <div class="stat-card__value stat-card__value--danger" data-testid="stat-pending-refund">
                {{ stats.pendingRefundCount }}
              </div>
            </div>
            <div class="stat-card">
              <div class="stat-card__label">总销售额（已支付订单）</div>
              <div class="stat-card__value tb-price" data-testid="stat-sales">
                {{ formatPrice(stats.totalSalesCents) }}
              </div>
            </div>
            <div class="stat-card">
              <div class="stat-card__label">异常订单</div>
              <div class="stat-card__value stat-card__value--danger" data-testid="stat-abnormal-orders">
                {{ stats.abnormalOrderCount }}
              </div>
            </div>
            <div class="stat-card">
              <div class="stat-card__label">待处理对账差异</div>
              <div class="stat-card__value stat-card__value--danger" data-testid="stat-open-recon-diffs">
                {{ stats.openReconDiffCount }}
              </div>
            </div>
            <div class="stat-card">
              <div class="stat-card__label">失败退款单</div>
              <div class="stat-card__value stat-card__value--danger" data-testid="stat-failed-refunds">
                {{ stats.failedRefundCount }}
              </div>
            </div>
            <div class="stat-card">
              <div class="stat-card__label">零库存在售商品</div>
              <div class="stat-card__value stat-card__value--danger" data-testid="stat-zero-stock">
                {{ stats.zeroStockProductCount }}
              </div>
            </div>
          </div>
          <div v-if="stats" class="overview-grid">
            <div class="overview-card" data-testid="stats-today">
              <h4>今日（{{ formatDateTime(stats.today.startAt) }} ~ {{ formatDateTime(stats.today.endAt) }}）</h4>
              <div>下单数：{{ stats.today.orderCount }} · 支付单数：{{ stats.today.paidOrderCount }}</div>
              <div>支付 GMV：{{ formatPrice(stats.today.paidGmvCents) }} · 支付转化率：{{ stats.today.payConversionRate }}</div>
              <div>退款单数：{{ stats.today.refundedOrderCount }} · 退款率：{{ stats.today.refundRate }}</div>
            </div>
            <div class="overview-card" data-testid="stats-last7days">
              <h4>近 7 日（{{ formatDateTime(stats.last7Days.startAt) }} ~ {{ formatDateTime(stats.last7Days.endAt) }}）</h4>
              <div>下单数：{{ stats.last7Days.orderCount }} · 支付单数：{{ stats.last7Days.paidOrderCount }}</div>
              <div>支付 GMV：{{ formatPrice(stats.last7Days.paidGmvCents) }} · 支付转化率：{{ stats.last7Days.payConversionRate }}</div>
              <div>退款单数：{{ stats.last7Days.refundedOrderCount }} · 退款率：{{ stats.last7Days.refundRate }}</div>
            </div>
          </div>
          <el-empty v-else-if="!loading" description="暂无统计数据" />
        </el-tab-pane>

        <el-tab-pane label="用户管理" name="users">
          <el-table :data="users" style="width: 100%">
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column label="头像" width="70">
              <template #default="{ row }">
                <el-avatar v-if="row.avatarUrl" :size="32" :src="row.avatarUrl" />
                <el-avatar v-else :size="32">{{ (row.nickname || '用').slice(0, 1) }}</el-avatar>
              </template>
            </el-table-column>
            <el-table-column prop="username" label="账号" min-width="160" />
            <el-table-column prop="nickname" label="昵称" min-width="120" />
            <el-table-column label="手机号" width="140">
              <template #default="{ row }">
                <span :data-testid="`user-phone-${row.id}`">{{ row.phone || '未绑定' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="角色" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.role === 'ADMIN' ? 'danger' : 'info'">
                  {{ roleText(row.role) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 'active' ? 'success' : 'info'">
                  {{ userStatusText(row.status) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="创建时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="110">
              <template #default="{ row }">
                <el-button
                  v-if="row.role !== 'ADMIN' && (row.status === 'active' || row.status === 'locked')"
                  text
                  size="small"
                  :type="row.status === 'active' ? 'danger' : 'primary'"
                  :data-testid="`user-toggle-${row.id}`"
                  @click="handleToggleUser(row)"
                >
                  {{ row.status === 'active' ? '锁定' : '解锁' }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="分类管理" name="categories">
          <div class="toolbar">
            <el-button type="primary" data-testid="category-create" @click="openCategoryDialog()">+ 新增分类</el-button>
          </div>
          <el-table :data="categories" style="width: 100%">
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="name" label="分类名称" min-width="160" />
            <el-table-column prop="sort" label="排序" width="90" />
            <el-table-column label="操作" width="150">
              <template #default="{ row }">
                <el-button text type="primary" size="small" @click="openCategoryDialog(row)">编辑</el-button>
                <el-button text type="danger" size="small" @click="handleDeleteCategory(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="商品管理" name="products">
          <div class="toolbar">
            <el-input
              v-model="productFilter.keyword"
              placeholder="搜索商品标题"
              clearable
              style="width: 220px"
              data-testid="product-search-keyword"
              @keyup.enter="loadProducts"
            />
            <el-select v-model="productFilter.status" placeholder="全部状态" clearable style="width: 130px" data-testid="product-filter-status">
              <el-option label="草稿" value="draft" />
              <el-option label="上架中" value="on" />
              <el-option label="已下架" value="off" />
            </el-select>
            <el-button type="primary" @click="loadProducts">查询</el-button>
            <el-button type="success" data-testid="product-create" @click="openProductDialog()">+ 新增商品</el-button>
          </div>
          <el-table :data="products" :row-class-name="productRowClass" style="width: 100%">
            <el-table-column label="商品" min-width="240">
              <template #default="{ row }">
                <div class="product-cell">
                  <img v-if="row.coverUrl" :src="row.coverUrl" :alt="row.title" class="product-cell__img" />
                  <div class="product-cell__text">
                    <span class="product-cell__name">{{ row.title }}</span>
                    <span v-if="row.subtitle" class="muted product-cell__sub">{{ row.subtitle }}</span>
                  </div>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="categoryName" label="分类" width="100" />
            <el-table-column label="价格" width="100">
              <template #default="{ row }">
                <span class="amount" :data-testid="`product-price-${row.id}`">{{ formatPrice(row.priceCents) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="库存 / 预警" width="150">
              <template #default="{ row }">
                <div class="stock-cell">
                  <span :data-testid="`product-stock-${row.id}`">{{ row.stock }}</span>
                  <el-tag
                    v-if="row.lowStock"
                    size="small"
                    type="danger"
                    effect="plain"
                    :data-testid="`product-low-stock-${row.id}`"
                  >
                    {{ row.stock === 0 ? '已售罄' : '库存偏低' }}
                  </el-tag>
                </div>
                <div class="muted stock-alert">预警阈值 {{ row.stockAlert }}</div>
              </template>
            </el-table-column>
            <el-table-column prop="sales" label="销量" width="70" />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="productStatusTagType(row.status)" :data-testid="`product-status-${row.id}`">
                  {{ productStatusText(row.status) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="260">
              <template #default="{ row }">
                <el-button text type="primary" size="small" :data-testid="`product-edit-${row.id}`" @click="openProductDialog(row)">
                  编辑
                </el-button>
                <el-button text size="small" :data-testid="`product-toggle-${row.id}`" @click="handleToggleProduct(row)">
                  {{ row.status === 'on' ? '下架' : '上架' }}
                </el-button>
                <el-button text size="small" :data-testid="`product-stock-adjust-${row.id}`" @click="openStockDialog(row)">
                  库存
                </el-button>
                <el-button text size="small" :data-testid="`product-stock-logs-${row.id}`" @click="openStockLogs(row)">
                  留痕
                </el-button>
                <el-button text type="danger" size="small" :data-testid="`product-delete-${row.id}`" @click="handleDeleteProduct(row)">
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="订单管理" name="orders">
          <div class="toolbar">
            <el-select v-model="orderStatusFilter" placeholder="待发货" clearable style="width: 160px" @change="orderPage.page = 1; loadOrders()">
              <el-option label="全部状态" value="ALL" />
              <el-option
                v-for="status in ORDER_STATUSES"
                :key="status"
                :label="orderStatusText(status)"
                :value="status"
              />
            </el-select>
            <el-select
              v-model="orderAbnormalFilter"
              placeholder="全部订单"
              clearable
              style="width: 140px"
              data-testid="order-filter-abnormal"
              @change="orderPage.page = 1; loadOrders()"
            >
              <el-option label="仅异常订单" value="true" />
              <el-option label="仅正常订单" value="false" />
            </el-select>
            <el-button @click="loadOrders">刷新</el-button>
          </div>
          <el-pagination
            v-model:current-page="orderPage.page"
            v-model:page-size="orderPage.size"
            :total="orderPage.total"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next"
            class="admin-pagination"
            @current-change="loadOrders"
            @size-change="orderPage.page = 1; loadOrders()"
          />
          <el-table :data="orders" style="width: 100%">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="order-expand">
                  <div v-for="item in row.items" :key="item.id" class="order-expand__item">
                    <span>{{ item.productTitle }}</span>
                    <span class="muted">× {{ item.qty }}</span>
                    <span class="amount">{{ formatPrice(item.unitPriceCents) }}</span>
                    <span class="muted">小计 {{ formatPrice(item.subtotalCents) }}</span>
                  </div>
                  <div class="muted order-expand__address">
                    收货信息：{{ row.receiverName }} {{ row.receiverPhone || '未绑定' }} · {{ row.receiverAddress }}
                  </div>
                  <div class="muted">
                    备注：{{ row.remark || '无' }} · 过期时间：{{ formatDateTime(row.expiresAt) }}
                    <template v-if="row.payment">
                      · 支付流水：{{ row.payment.transactionId }}（{{ row.payment.payChannel }} / {{ paymentStatusText(row.payment.status) }} / {{ formatDateTime(row.payment.paidAt) }}）
                    </template>
                  </div>
                  <div v-if="row.abnormalFlag" class="muted" data-testid="order-abnormal-reason">
                    异常原因：{{ row.abnormalReason || '未知' }}
                  </div>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="orderNo" label="订单号" min-width="190" />
            <el-table-column prop="username" label="买家" width="150" />
            <el-table-column label="金额" width="110">
              <template #default="{ row }">
                <span class="amount" :data-testid="`order-amount-${row.orderNo}`">{{ formatPrice(row.totalAmountCents) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="200">
              <template #default="{ row }">
                <el-tag size="small" :type="orderStatusTagType(row.status)" :data-testid="`order-status-${row.orderNo}`">
                  {{ orderStatusText(row.status) }}
                </el-tag>
                <el-tag
                  v-if="row.abnormalFlag"
                  size="small"
                  type="danger"
                  effect="plain"
                  class="abnormal-tag"
                  :data-testid="`order-abnormal-${row.orderNo}`"
                >
                  异常
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="支付方式" width="110">
              <template #default="{ row }">{{ paymentMethodText(row.paymentMethod) }}</template>
            </el-table-column>
            <el-table-column label="下单时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="190">
              <template #default="{ row }">
                <el-button size="small" text type="primary" @click="openOrderDetail(row.orderNo)">详情</el-button>
                <el-button
                  v-if="row.status === 'PAID'"
                  type="primary"
                  size="small"
                  :loading="shippingOrderNo === row.orderNo"
                  :data-testid="`ship-btn-${row.orderNo}`"
                  @click="openShipDialog(row)"
                >
                  发货
                </el-button>
                <span v-else class="muted">-</span>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="支付流水" name="payments">
          <div class="toolbar">
            <el-input
              v-model="paymentFilter.orderNo"
              placeholder="订单号"
              clearable
              style="width: 200px"
              data-testid="payment-filter-order-no"
              @keyup.enter="loadPayments"
            />
            <el-input
              v-model="paymentFilter.transactionId"
              placeholder="微信交易号"
              clearable
              style="width: 200px"
              data-testid="payment-filter-transaction-id"
              @keyup.enter="loadPayments"
            />
            <el-select v-model="paymentFilter.status" placeholder="全部状态" clearable style="width: 130px" @change="loadPayments">
              <el-option label="已入账" value="SUCCESS" />
              <el-option label="异常" value="EXCEPTION" />
              <el-option label="已退款" value="REFUNDED" />
            </el-select>
            <el-button type="primary" data-testid="payment-search" @click="loadPayments">查询</el-button>
          </div>
          <el-table :data="payments" style="width: 100%" data-testid="payments-table">
            <el-table-column label="支付时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.paidAt) }}</template>
            </el-table-column>
            <el-table-column prop="orderNo" label="订单号" min-width="190" />
            <el-table-column prop="transactionId" label="交易号" min-width="220" />
            <el-table-column label="金额" width="110">
              <template #default="{ row }">
                <span class="amount">{{ formatPrice(row.amountCents) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="payChannel" label="渠道" width="90" />
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="paymentStatusTagType(row.status)">{{ paymentStatusText(row.status) }}</el-tag>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="退款单" name="refunds">
          <div class="toolbar">
            <el-select v-model="refundStatusFilter" placeholder="全部状态" clearable style="width: 140px" @change="loadRefunds">
              <el-option v-for="status in REFUND_STATUSES" :key="status" :label="refundStatusText(status)" :value="status" />
            </el-select>
            <el-input
              v-model="refundOrderNoFilter"
              placeholder="按订单号筛选"
              clearable
              style="width: 200px"
              @keyup.enter="loadRefunds"
            />
            <el-button @click="loadRefunds">刷新</el-button>
          </div>
          <el-table :data="refunds" style="width: 100%">
            <el-table-column prop="refundNo" label="退款单号" min-width="190" />
            <el-table-column prop="orderNo" label="订单号" min-width="190" />
            <el-table-column prop="username" label="买家" width="150" />
            <el-table-column label="金额" width="100">
              <template #default="{ row }">
                <span class="amount">{{ formatPrice(row.amountCents) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="原因 / 描述" min-width="200">
              <template #default="{ row }">
                <div>{{ row.reason }}</div>
                <div v-if="row.description" class="muted">{{ row.description }}</div>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="refundStatusTagType(row.status)" :data-testid="`refund-status-${row.refundNo}`">
                  {{ refundStatusText(row.status) }}
                </el-tag>
                <div v-if="row.retryCount > 0" class="muted">重试 {{ row.retryCount }} 次</div>
              </template>
            </el-table-column>
            <el-table-column label="说明" min-width="180">
              <template #default="{ row }">
                <div v-if="row.rejectReason" class="muted">驳回理由：{{ row.rejectReason }}</div>
                <div v-if="row.failReason" class="muted" data-testid="refund-fail-reason-{{ row.refundNo }}">
                  失败：{{ row.failReason }}（{{ row.failCode }}）
                </div>
                <div v-if="row.wxRefundId" class="muted">微信退款单：{{ row.wxRefundId }}</div>
                <div v-if="row.reply" class="muted">回复：{{ row.reply }}</div>
                <span v-if="!row.rejectReason && !row.failReason && !row.wxRefundId && !row.reply" class="muted">-</span>
              </template>
            </el-table-column>
            <el-table-column label="申请时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="190">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 'PENDING'"
                  type="primary"
                  size="small"
                  :data-testid="`refund-approve-${row.refundNo}`"
                  @click="handleApproveRefund(row)"
                >
                  同意退款
                </el-button>
                <el-button
                  v-if="row.status === 'PENDING'"
                  type="danger"
                  size="small"
                  :data-testid="`refund-reject-${row.refundNo}`"
                  @click="handleRejectRefund(row)"
                >
                  驳回
                </el-button>
                <el-button
                  v-if="row.status === 'REFUNDING' && row.failReason"
                  type="warning"
                  size="small"
                  :data-testid="`refund-retry-${row.refundNo}`"
                  @click="handleRetryRefund(row)"
                >
                  重试
                </el-button>
                <span v-if="row.status === 'REJECTED' || row.status === 'REFUNDED' || row.status === 'FAILED' || (row.status === 'REFUNDING' && !row.failReason)" class="muted">-</span>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="漏斗事件" name="funnel">
          <div class="toolbar">
            <el-input v-model="funnelFilter.orderNo" placeholder="订单号" clearable style="width: 190px" @keyup.enter="funnelPage.page = 1; loadFunnelEvents()" />
            <el-select v-model="funnelFilter.eventType" placeholder="全部事件" clearable style="width: 180px" @change="funnelPage.page = 1; loadFunnelEvents()">
              <el-option label="商品曝光" value="PRODUCT_EXPOSURE" />
              <el-option label="商品浏览" value="PRODUCT_VIEW" />
              <el-option label="下单" value="ORDER_CREATED" />
              <el-option label="支付成功" value="PAY_SUCCESS" />
              <el-option label="发货" value="ORDER_SHIPPED" />
              <el-option label="复购" value="REPURCHASE" />
            </el-select>
            <el-input v-model="funnelFilter.userId" placeholder="用户 ID" clearable style="width: 120px" @keyup.enter="funnelPage.page = 1; loadFunnelEvents()" />
            <el-button type="primary" @click="funnelPage.page = 1; loadFunnelEvents()">查询</el-button>
          </div>
          <el-table :data="funnelEvents" style="width: 100%" data-testid="funnel-events-table">
            <el-table-column prop="eventType" label="事件类型" width="160" />
            <el-table-column prop="eventId" label="事件 ID" min-width="200" />
            <el-table-column prop="orderNo" label="订单号" min-width="170" />
            <el-table-column prop="productId" label="商品 ID" width="90" />
            <el-table-column prop="userId" label="用户 ID" width="90" />
            <el-table-column label="时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="funnelPage.page"
            v-model:page-size="funnelPage.size"
            :total="funnelPage.total"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next"
            class="admin-pagination"
            @current-change="loadFunnelEvents"
            @size-change="funnelPage.page = 1; loadFunnelEvents()"
          />
        </el-tab-pane>

        <el-tab-pane label="对账差异" name="recon">
          <div class="toolbar">
            <el-input v-model="reconFilter.bizDate" placeholder="账期 yyyy-MM-dd（默认昨日）" clearable style="width: 200px" />
            <el-select v-model="reconFilter.status" placeholder="全部状态" clearable style="width: 130px" @change="reconFilter.page = 1; loadReconDiffs()">
              <el-option label="待处理" value="OPEN" />
              <el-option label="已核对" value="RESOLVED" />
            </el-select>
            <el-select v-model="reconFilter.diffType" placeholder="全部类型" clearable style="width: 150px" @change="reconFilter.page = 1; loadReconDiffs()">
              <el-option label="本地独有" value="LOCAL_ONLY" />
              <el-option label="微信独有" value="WX_ONLY" />
              <el-option label="金额不一致" value="AMOUNT_MISMATCH" />
            </el-select>
            <el-button :loading="reconRunning" data-testid="recon-run-btn" @click="handleRunRecon">执行对账</el-button>
            <el-button @click="reconFilter.page = 1; loadReconDiffs()">查询</el-button>
          </div>
          <el-alert v-if="reconSummary" :title="reconSummary" type="info" :closable="false" class="recon-summary" />
          <el-table :data="reconDiffs" style="width: 100%" data-testid="recon-diffs-table">
            <el-table-column prop="bizDate" label="账期" width="110" />
            <el-table-column prop="transactionId" label="微信交易号" min-width="200" />
            <el-table-column prop="orderNo" label="订单号" min-width="170" />
            <el-table-column label="差异类型" width="120">
              <template #default="{ row }">{{ reconDiffTypeText(row.diffType) }}</template>
            </el-table-column>
            <el-table-column label="本地金额" width="110">
              <template #default="{ row }">{{ row.localAmountCents === null ? '-' : formatPrice(row.localAmountCents) }}</template>
            </el-table-column>
            <el-table-column label="微信金额" width="110">
              <template #default="{ row }">{{ row.wxAmountCents === null ? '-' : formatPrice(row.wxAmountCents) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 'RESOLVED' ? 'success' : 'danger'">
                  {{ reconDiffStatusText(row.status) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="110">
              <template #default="{ row }">
                <el-button v-if="row.status === 'OPEN'" size="small" type="primary" @click="handleResolveDiff(row)">
                  标记已核对
                </el-button>
                <span v-else class="muted">-</span>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="reconFilter.page"
            v-model:page-size="reconFilter.size"
            :total="reconFilter.total"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next"
            class="admin-pagination"
            @current-change="loadReconDiffs"
            @size-change="reconFilter.page = 1; loadReconDiffs()"
          />
        </el-tab-pane>

        <el-tab-pane label="审计日志" name="audit">
          <div class="toolbar">
            <el-select v-model="auditFilter.action" placeholder="全部动作" clearable style="width: 160px" @change="auditFilter.page = 1; loadAuditLogs()">
              <el-option label="商品改价" value="PRODUCT_PRICE_CHANGE" />
              <el-option label="商品上下架" value="PRODUCT_STATUS_CHANGE" />
              <el-option label="库存调整" value="STOCK_ADJUST" />
              <el-option label="订单发货" value="ORDER_SHIP" />
              <el-option label="同意退款" value="REFUND_APPROVE" />
              <el-option label="驳回退款" value="REFUND_REJECT" />
            </el-select>
            <el-select v-model="auditFilter.targetType" placeholder="全部对象" clearable style="width: 130px" @change="auditFilter.page = 1; loadAuditLogs()">
              <el-option label="商品" value="PRODUCT" />
              <el-option label="订单" value="ORDER" />
              <el-option label="退款单" value="REFUND" />
            </el-select>
            <el-button @click="auditFilter.page = 1; loadAuditLogs()">查询</el-button>
          </div>
          <el-table :data="auditLogs" style="width: 100%" data-testid="audit-logs-table">
            <el-table-column label="时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="动作" width="130">
              <template #default="{ row }">{{ auditActionText(row.action) }}</template>
            </el-table-column>
            <el-table-column prop="targetType" label="对象类型" width="90" />
            <el-table-column prop="targetId" label="对象 ID" width="90" />
            <el-table-column label="操作人" width="120">
              <template #default="{ row }">{{ row.operatorName || (row.operatorId ? `#${row.operatorId}` : '系统') }}</template>
            </el-table-column>
            <el-table-column label="变更前" min-width="160">
              <template #default="{ row }">{{ row.beforeValue ? JSON.stringify(row.beforeValue) : '-' }}</template>
            </el-table-column>
            <el-table-column label="变更后" min-width="160">
              <template #default="{ row }">{{ row.afterValue ? JSON.stringify(row.afterValue) : '-' }}</template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="auditFilter.page"
            v-model:page-size="auditFilter.size"
            :total="auditFilter.total"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next"
            class="admin-pagination"
            @current-change="loadAuditLogs"
            @size-change="auditFilter.page = 1; loadAuditLogs()"
          />
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog
      v-model="categoryDialogVisible"
      :title="categoryEditingId ? '编辑分类' : '新增分类'"
      width="min(400px, 92vw)"
      append-to-body
    >
      <el-form label-position="top">
        <el-form-item label="分类名称">
          <el-input v-model="categoryForm.name" maxlength="64" placeholder="请输入分类名称" />
        </el-form-item>
        <el-form-item label="排序（越小越靠前）">
          <el-input-number v-model="categoryForm.sort" :min="0" :max="9999" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="categoryDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingCategory" @click="saveCategory">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="productDialogVisible"
      :title="productEditingId ? '编辑商品' : '新增商品'"
      width="min(640px, 94vw)"
      append-to-body
    >
      <el-form label-position="top">
        <el-form-item label="商品标题">
          <el-input v-model="productForm.title" maxlength="128" placeholder="请输入商品标题" data-testid="product-form-name" />
        </el-form-item>
        <el-form-item label="副标题（选填）">
          <el-input v-model="productForm.subtitle" maxlength="255" placeholder="请输入商品副标题/卖点" data-testid="product-form-subtitle" />
        </el-form-item>
        <el-form-item label="文字详情（选填）">
          <el-input
            v-model="productForm.description"
            type="textarea"
            :rows="3"
            maxlength="1000"
            placeholder="请输入商品描述"
            data-testid="product-form-description"
          />
        </el-form-item>
        <el-form-item label="价格（元，最多两位小数，保存为整数分，必须大于 0）">
          <el-input v-model="productForm.priceYuan" placeholder="例如 79.00" data-testid="product-form-price" />
        </el-form-item>
        <el-form-item v-if="!productEditingId" label="初始库存">
          <el-input-number v-model="productForm.stock" :min="0" :max="1000000" :step="1" :precision="0" data-testid="product-form-stock" />
        </el-form-item>
        <el-form-item v-else label="当前库存">
          <span class="muted" data-testid="product-form-stock-readonly">
            {{ editingProduct?.stock ?? 0 }}（库存请通过列表「库存」调整以保留变更记录）
          </span>
        </el-form-item>
        <el-form-item label="库存预警阈值（默认 5，0 表示关闭预警）">
          <el-input-number v-model="productForm.stockAlert" :min="0" :max="999" :step="1" :precision="0" data-testid="product-form-stock-alert" />
        </el-form-item>
        <el-form-item label="排序权重（预留，不影响买家端默认排序）">
          <el-input-number v-model="productForm.sortWeight" :min="-999999" :max="999999" :step="1" :precision="0" data-testid="product-form-sort-weight" />
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="productForm.categoryId" placeholder="未分类" clearable style="width: 100%" data-testid="product-form-category">
            <el-option v-for="category in categories" :key="category.id" :label="category.name" :value="category.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="主图（必须上传：JPG/PNG/WebP，≤5MB）">
          <div class="image-uploader">
            <img v-if="productForm.coverUrl" :src="productForm.coverUrl" alt="主图预览" class="image-uploader__preview" data-testid="product-cover-preview" />
            <div class="image-uploader__actions">
              <el-button :loading="uploadingCover" data-testid="product-cover-upload" @click="triggerCoverSelect">
                {{ productForm.coverUrl ? '更换主图' : '上传主图' }}
              </el-button>
              <span v-if="productForm.coverUrl" class="muted image-uploader__url" data-testid="product-cover-url">{{ productForm.coverUrl }}</span>
              <span v-else class="muted">尚未上传主图</span>
            </div>
            <input
              ref="coverFileInput"
              type="file"
              accept="image/jpeg,image/png,image/webp"
              class="hidden-file-input"
              data-testid="product-cover-file"
              @change="handleCoverFileChange"
            />
          </div>
        </el-form-item>
        <el-form-item label="详情图（选填，最多 9 张）">
          <div class="detail-images">
            <div v-for="(url, index) in productForm.detailImages" :key="url" class="detail-image-item">
              <img :src="url" alt="详情图" class="detail-image-item__preview" />
              <div class="detail-image-item__actions">
                <el-button text size="small" :disabled="index === 0" @click="moveDetailImage(index, -1)">上移</el-button>
                <el-button text size="small" :disabled="index === productForm.detailImages.length - 1" @click="moveDetailImage(index, 1)">下移</el-button>
                <el-button text size="small" type="danger" @click="removeDetailImage(index)">移除</el-button>
              </div>
            </div>
            <div class="image-uploader__actions">
              <el-button
                :loading="uploadingDetail"
                :disabled="productForm.detailImages.length >= 9"
                data-testid="product-detail-upload"
                @click="triggerDetailSelect"
              >
                上传详情图（{{ productForm.detailImages.length }}/9）
              </el-button>
              <input
                ref="detailFileInput"
                type="file"
                accept="image/jpeg,image/png,image/webp"
                class="hidden-file-input"
                data-testid="product-detail-file"
                @change="handleDetailFileChange"
              />
            </div>
          </div>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="productForm.status" data-testid="product-form-status">
            <el-radio value="on">上架</el-radio>
            <el-radio value="draft">草稿</el-radio>
            <el-radio value="off">下架</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-alert v-if="productFormError" :title="productFormError" type="error" :closable="false" show-icon />
      </el-form>
      <template #footer>
        <el-button @click="productDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingProduct" data-testid="product-form-submit" @click="saveProduct">
          保存
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="stockDialogVisible"
      :title="stockProduct ? `调整库存 · ${stockProduct.title}` : '调整库存'"
      width="min(440px, 92vw)"
      append-to-body
    >
      <el-form label-position="top">
        <el-form-item label="当前库存">
          <span data-testid="stock-dialog-current">{{ stockProduct?.stock ?? 0 }}</span>
        </el-form-item>
        <el-form-item label="调整数量（正数增加、负数减少，不能为 0）">
          <el-input-number v-model="stockDelta" :step="1" :precision="0" :min="-1000000" :max="1000000" data-testid="stock-dialog-delta" />
        </el-form-item>
        <el-form-item label="调整原因（必填，1-100 字符）">
          <el-input v-model="stockReason" maxlength="100" placeholder="例如：补货入库 / 盘亏修正" data-testid="stock-dialog-reason" />
        </el-form-item>
        <el-alert v-if="stockFormError" :title="stockFormError" type="error" :closable="false" show-icon />
      </el-form>
      <template #footer>
        <el-button @click="stockDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingStock" data-testid="stock-dialog-submit" @click="saveStockAdjust">
          确定调整
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="shipDialogVisible"
      :title="`订单发货${shipOrderNo ? ' · ' + shipOrderNo : ''}`"
      width="min(440px, 92vw)"
      append-to-body
    >
      <el-form label-position="top">
        <el-form-item label="物流公司（必填，1-64 字符）">
          <el-input v-model="shipForm.shippingCompany" maxlength="64" placeholder="例如：顺丰速运" data-testid="ship-company-input" />
        </el-form-item>
        <el-form-item label="物流单号（必填，1-64 字符）">
          <el-input v-model="shipForm.shippingNo" maxlength="64" placeholder="例如：SF1234567890" data-testid="ship-no-input" />
        </el-form-item>
        <el-alert v-if="shipFormError" :title="shipFormError" type="error" :closable="false" show-icon />
      </el-form>
      <template #footer>
        <el-button @click="shipDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submittingShip" data-testid="ship-submit" @click="submitShip">确认发货</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="orderDetailVisible"
      :title="orderDetail ? `订单详情 · ${orderDetail.orderNo}` : '订单详情'"
      width="min(720px, 94vw)"
      append-to-body
    >
      <div v-loading="loadingOrderDetail">
        <template v-if="orderDetail">
          <div class="order-expand">
            <div>状态：{{ orderStatusText(orderDetail.status) }} · 金额：{{ formatPrice(orderDetail.totalAmountCents) }}</div>
            <div>买家：{{ orderDetail.username || '-' }} · 下单时间：{{ formatDateTime(orderDetail.createdAt) }}</div>
            <div>收货信息：{{ orderDetail.receiverName }} {{ orderDetail.receiverPhone || '未绑定' }} · {{ orderDetail.receiverAddress }}</div>
            <div>物流：{{ orderDetail.shippingCompany || '-' }} / {{ orderDetail.shippingNo || '-' }} · 发货时间：{{ formatDateTime(orderDetail.shippedAt) || '-' }}</div>
            <div>备注：{{ orderDetail.remark || '无' }}</div>
            <div v-if="orderDetail.abnormalFlag">异常原因：{{ orderDetail.abnormalReason || '未知' }}</div>
            <div v-for="item in orderDetail.items" :key="item.id" class="order-expand__item">
              <span>{{ item.productTitle }}</span>
              <span class="muted">× {{ item.qty }}</span>
              <span class="amount">{{ formatPrice(item.unitPriceCents) }}</span>
              <span class="muted">小计 {{ formatPrice(item.subtotalCents) }}</span>
            </div>
          </div>
        </template>
      </div>
      <template #footer>
        <el-button @click="orderDetailVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="logsDialogVisible"
      :title="logsProduct ? `库存留痕 · ${logsProduct.title}` : '库存留痕'"
      width="min(720px, 94vw)"
      append-to-body
    >
      <el-table v-loading="loadingLogs" :data="stockLogs" style="width: 100%" data-testid="stock-logs-table">
        <el-table-column label="时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="变更前" width="80">
          <template #default="{ row }">{{ row.beforeStock }}</template>
        </el-table-column>
        <el-table-column label="变更后" width="80">
          <template #default="{ row }">{{ row.afterStock }}</template>
        </el-table-column>
        <el-table-column label="差值" width="80">
          <template #default="{ row }">{{ row.delta > 0 ? `+${row.delta}` : row.delta }}</template>
        </el-table-column>
        <el-table-column label="操作人" width="110">
          <template #default="{ row }">{{ row.operatorName || (row.operatorId ? `#${row.operatorId}` : '系统') }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="原因" min-width="180" />
      </el-table>
      <template #footer>
        <el-button @click="logsDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.admin-card {
  padding-top: 8px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 12px;
}

.stat-card {
  border: 1px solid var(--tb-border);
  border-radius: 8px;
  padding: 16px;
  background: linear-gradient(135deg, #fff9f6, #ffffff);
}

.stat-card__label {
  font-size: 13px;
  color: var(--tb-text-light);
}

.stat-card__value {
  margin-top: 8px;
  font-size: 26px;
  font-weight: 700;
}

.stat-card__value--danger {
  color: var(--tb-red);
}

.product-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.product-cell__img {
  width: 38px;
  height: 38px;
  border-radius: 6px;
  object-fit: cover;
  background: #f4f4f4;
  flex-shrink: 0;
}

.product-cell__name {
  font-size: 13px;
  line-height: 1.4;
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}

.order-expand {
  padding: 8px 16px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
}

.order-expand__item {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
}

.order-expand__address {
  margin-top: 4px;
}

.abnormal-tag {
  margin-left: 6px;
}

.overview-grid {
  margin-top: 14px;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 12px;
}

.overview-card {
  border: 1px solid var(--tb-border);
  border-radius: 8px;
  padding: 14px 16px;
  font-size: 13px;
  line-height: 1.9;
  background: #fafafa;
}

.overview-card h4 {
  margin: 0 0 4px;
  font-size: 14px;
}

.admin-pagination {
  margin-bottom: 12px;
}

.recon-summary {
  margin-bottom: 12px;
}

@media (max-width: 768px) {
  .admin-card {
    padding: 8px 10px 14px;
  }

  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .stat-card__value {
    font-size: 22px;
  }
}

.product-cell__text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.product-cell__sub {
  font-size: 12px;
}

.stock-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.stock-alert {
  font-size: 12px;
  margin-top: 2px;
}

.low-stock-row {
  background: #fff4ed;
}

.hidden-file-input {
  display: none;
}

.image-uploader {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}

.image-uploader__preview {
  width: 96px;
  height: 96px;
  border-radius: 8px;
  object-fit: cover;
  border: 1px solid var(--tb-border);
  background: #f6f6f6;
}

.image-uploader__actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.image-uploader__url {
  font-size: 12px;
  word-break: break-all;
}

.detail-images {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
}

.detail-image-item {
  display: flex;
  align-items: center;
  gap: 10px;
}

.detail-image-item__preview {
  width: 64px;
  height: 64px;
  border-radius: 6px;
  object-fit: cover;
  border: 1px solid var(--tb-border);
  background: #f6f6f6;
}

.detail-image-item__actions {
  display: flex;
  align-items: center;
  gap: 2px;
}
</style>
