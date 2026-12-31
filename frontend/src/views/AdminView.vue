<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  approveRefund,
  createCategory,
  createProduct,
  deleteCategory,
  fetchAdminOrders,
  fetchAdminProducts,
  fetchAdminRefunds,
  fetchAdminStats,
  fetchAdminUsers,
  shipAdminOrder,
  updateCategory,
  updateProduct,
  updateProductStatus,
  updateUserStatus,
} from '@/api/admin'
import type { ApiRequestError } from '@/api/http'
import { fetchCategories } from '@/api/categories'
import type { AdminStats, AdminUser, Category, Order, Product, Refund } from '@/types'
import {
  ORDER_STATUSES,
  centsToYuanInput,
  formatDateTime,
  formatPrice,
  orderStatusTagType,
  orderStatusText,
  paymentMethodText,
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
const refunds = ref<Refund[]>([])

const productFilter = reactive<{ keyword: string; status: number | '' }>({ keyword: '', status: '' })
const orderStatusFilter = ref('')
const refundStatusFilter = ref('')
const shippingOrderNo = ref<string | null>(null)

const categoryDialogVisible = ref(false)
const categoryEditingId = ref<number | null>(null)
const savingCategory = ref(false)
const categoryForm = reactive({ name: '', sort: 0 })

const productDialogVisible = ref(false)
const productEditingId = ref<number | null>(null)
const savingProduct = ref(false)
const productFormError = ref('')
const productForm = reactive({
  name: '',
  description: '',
  priceYuan: '',
  stock: 0,
  imageUrl: '',
  categoryId: null as number | null,
  status: 1,
})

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
    orders.value = await fetchAdminOrders(orderStatusFilter.value || undefined)
  }, '加载订单列表失败')

const loadRefunds = () =>
  run(async () => {
    refunds.value = await fetchAdminRefunds(refundStatusFilter.value || undefined)
  }, '加载退款单列表失败')

function loadCurrentTab() {
  if (activeTab.value === 'dashboard') void loadStats()
  else if (activeTab.value === 'users') void loadUsers()
  else if (activeTab.value === 'categories') void loadCategories()
  else if (activeTab.value === 'products') void loadProducts()
  else if (activeTab.value === 'orders') void loadOrders()
  else if (activeTab.value === 'refunds') void loadRefunds()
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
  productForm.name = product?.name ?? ''
  productForm.description = product?.description ?? ''
  productForm.priceYuan = product ? centsToYuanInput(product.priceCents) : ''
  productForm.stock = product?.stock ?? 0
  productForm.imageUrl = product?.imageUrl ?? ''
  productForm.categoryId = product?.categoryId ?? null
  productForm.status = product?.status ?? 1
  productDialogVisible.value = true
}

function describeFieldErrors(error: ApiRequestError): string {
  const fieldErrors = error.fieldErrors ?? {}
  const labels: Record<string, string> = {
    name: '商品名称',
    description: '商品描述',
    priceCents: '价格',
    stock: '库存',
    categoryId: '分类',
    imageUrl: '图片地址',
    status: '状态',
  }
  const entries = Object.entries(fieldErrors).map(([key, value]) => `${labels[key] ?? key}：${value}`)
  return entries.length > 0 ? entries.join('；') : error.message
}

async function saveProduct() {
  productFormError.value = ''
  const name = productForm.name.trim()
  if (!name) {
    productFormError.value = '请输入商品名称'
    return
  }
  const priceCents = yuanToCents(productForm.priceYuan)
  if (priceCents === null) {
    productFormError.value = '价格格式不正确，请输入最多两位小数的非负金额（如 79.00）'
    return
  }
  if (!Number.isInteger(productForm.stock) || productForm.stock < 0) {
    productFormError.value = '库存必须为非负整数'
    return
  }
  savingProduct.value = true
  try {
    const payload = {
      name,
      description: productForm.description.trim(),
      priceCents,
      stock: productForm.stock,
      imageUrl: productForm.imageUrl.trim() || null,
      categoryId: productForm.categoryId,
      status: productForm.status,
    }
    if (productEditingId.value) {
      await updateProduct(productEditingId.value, payload)
      ElMessage.success('商品已更新')
    } else {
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
  const next = product.status === 1 ? 0 : 1
  try {
    await updateProductStatus(product.id, next)
    ElMessage.success(next === 1 ? '商品已上架' : '商品已下架')
    await loadProducts()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  }
}

async function handleShip(order: Order) {
  try {
    await ElMessageBox.confirm(`确定为订单 ${order.orderNo} 发货吗？`, '订单发货', {
      type: 'info',
      confirmButtonText: '确认发货',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  shippingOrderNo.value = order.orderNo
  try {
    await shipAdminOrder(order.orderNo)
    ElMessage.success('发货成功')
    await loadOrders()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '发货失败')
    await loadOrders()
  } finally {
    shippingOrderNo.value = null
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
              placeholder="搜索商品名称"
              clearable
              style="width: 220px"
              data-testid="product-search-keyword"
              @keyup.enter="loadProducts"
            />
            <el-select v-model="productFilter.status" placeholder="全部状态" clearable style="width: 130px">
              <el-option label="上架中" :value="1" />
              <el-option label="已下架" :value="0" />
            </el-select>
            <el-button type="primary" @click="loadProducts">查询</el-button>
            <el-button type="success" data-testid="product-create" @click="openProductDialog()">+ 新增商品</el-button>
          </div>
          <el-table :data="products" style="width: 100%">
            <el-table-column label="商品" min-width="220">
              <template #default="{ row }">
                <div class="product-cell">
                  <img v-if="row.imageUrl" :src="row.imageUrl" :alt="row.name" class="product-cell__img" />
                  <span class="product-cell__name">{{ row.name }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="categoryName" label="分类" width="110" />
            <el-table-column label="价格" width="110">
              <template #default="{ row }">
                <span class="amount" :data-testid="`product-price-${row.id}`">{{ formatPrice(row.priceCents) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="stock" label="库存" width="80" />
            <el-table-column prop="sales" label="销量" width="80" />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">
                  {{ row.status === 1 ? '上架中' : '已下架' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="140">
              <template #default="{ row }">
                <el-button text type="primary" size="small" :data-testid="`product-edit-${row.id}`" @click="openProductDialog(row)">
                  编辑
                </el-button>
                <el-button text size="small" :data-testid="`product-toggle-${row.id}`" @click="handleToggleProduct(row)">
                  {{ row.status === 1 ? '下架' : '上架' }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="订单管理" name="orders">
          <div class="toolbar">
            <el-select v-model="orderStatusFilter" placeholder="全部状态" clearable style="width: 160px" @change="loadOrders">
              <el-option
                v-for="status in ORDER_STATUSES"
                :key="status"
                :label="orderStatusText(status)"
                :value="status"
              />
            </el-select>
            <el-button @click="loadOrders">刷新</el-button>
          </div>
          <el-table :data="orders" style="width: 100%">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="order-expand">
                  <div v-for="item in row.items" :key="item.id" class="order-expand__item">
                    <span>{{ item.productName }}</span>
                    <span class="muted">× {{ item.quantity }}</span>
                    <span class="amount">{{ formatPrice(item.priceCents) }}</span>
                  </div>
                  <div class="muted order-expand__address">
                    收货信息：{{ row.receiverName }} {{ row.receiverPhone || '未绑定' }} · {{ row.shippingAddress }}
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
            <el-table-column label="状态" width="130">
              <template #default="{ row }">
                <el-tag size="small" :type="orderStatusTagType(row.status)" :data-testid="`order-status-${row.orderNo}`">
                  {{ orderStatusText(row.status) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="支付方式" width="110">
              <template #default="{ row }">{{ paymentMethodText(row.paymentMethod) }}</template>
            </el-table-column>
            <el-table-column label="下单时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="110">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 'PAID'"
                  type="primary"
                  size="small"
                  :loading="shippingOrderNo === row.orderNo"
                  :data-testid="`ship-btn-${row.orderNo}`"
                  @click="handleShip(row)"
                >
                  发货
                </el-button>
                <span v-else class="muted">-</span>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="退款单" name="refunds">
          <div class="toolbar">
            <el-select v-model="refundStatusFilter" placeholder="全部状态" clearable style="width: 140px" @change="loadRefunds">
              <el-option label="待处理" value="PENDING" />
              <el-option label="已同意" value="APPROVED" />
            </el-select>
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
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="refundStatusTagType(row.status)" :data-testid="`refund-status-${row.refundNo}`">
                  {{ refundStatusText(row.status) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="申请时间" width="170">
              <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="130">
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
                <span v-else class="muted">{{ row.reply || '-' }}</span>
              </template>
            </el-table-column>
          </el-table>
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
      width="min(520px, 92vw)"
      append-to-body
    >
      <el-form label-position="top">
        <el-form-item label="商品名称">
          <el-input v-model="productForm.name" maxlength="128" placeholder="请输入商品名称" data-testid="product-form-name" />
        </el-form-item>
        <el-form-item label="商品描述">
          <el-input
            v-model="productForm.description"
            type="textarea"
            :rows="3"
            maxlength="1000"
            placeholder="请输入商品描述"
            data-testid="product-form-description"
          />
        </el-form-item>
        <el-form-item label="价格（元，最多两位小数，保存为整数分）">
          <el-input v-model="productForm.priceYuan" placeholder="例如 79.00" data-testid="product-form-price" />
        </el-form-item>
        <el-form-item label="库存">
          <el-input-number v-model="productForm.stock" :min="0" :max="1000000" :step="1" :precision="0" data-testid="product-form-stock" />
        </el-form-item>
        <el-form-item label="图片地址（选填）">
          <el-input v-model="productForm.imageUrl" maxlength="512" placeholder="https://..." data-testid="product-form-image" />
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="productForm.categoryId" placeholder="未分类" clearable style="width: 100%" data-testid="product-form-category">
            <el-option v-for="category in categories" :key="category.id" :label="category.name" :value="category.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="productForm.status">
            <el-radio :value="1">上架</el-radio>
            <el-radio :value="0">下架</el-radio>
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
</style>
