<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  applyRefund,
  cancelOrder,
  confirmOrder,
  createReview,
  fetchMyRefunds,
  fetchOrder,
  uploadReviewImage,
} from '@/api/buyer'
import {
  formatDateTime,
  formatPrice,
  orderStatusTagType,
  orderStatusText,
  paymentMethodText,
  paymentStatusText,
  refundStatusTagType,
  refundStatusText,
} from '@/utils/format'
import type { ApiRequestError } from '@/api/http'
import type { Order, Refund } from '@/types'

const route = useRoute()
const router = useRouter()

const order = ref<Order | null>(null)
const refunds = ref<Refund[]>([])
const loading = ref(false)
const actionLoading = ref(false)
const errorMessage = ref('')
const notFound = ref(false)

const orderNo = computed(() => {
  const raw = route.params.orderNo
  return Array.isArray(raw) ? raw[0] : raw
})

const refundDialogVisible = ref(false)
const refundForm = reactive({ reason: '', description: '' })
const refundErrors = reactive<Record<string, string>>({})
const refundError = ref('')
const refundSubmitting = ref(false)

const MAX_REVIEW_IMAGES = 6
const MAX_REVIEW_IMAGE_BYTES = 5 * 1024 * 1024
const ALLOWED_REVIEW_IMAGE_TYPES = ['image/jpeg', 'image/png', 'image/webp']

const reviewDialogVisible = ref(false)
const reviewForm = reactive({ rating: 5, content: '' })
const reviewImages = ref<string[]>([])
const reviewErrors = reactive<Record<string, string>>({})
const reviewError = ref('')
const reviewSubmitting = ref(false)
const reviewUploading = ref(false)

const reviewableItem = computed(() => order.value?.items.find((item) => !item.reviewed) ?? null)
const canReview = computed(() => order.value?.status === 'COMPLETED' && Boolean(reviewableItem.value))
const showReviewed = computed(
  () =>
    order.value?.status === 'COMPLETED' &&
    (order.value.items.length > 0 && order.value.items.every((item) => item.reviewed)),
)

const canApplyRefund = computed(() => order.value?.status === 'PAID' || order.value?.status === 'SHIPPED')
const hasActiveRefund = computed(() =>
  refunds.value.some((item) => item.status === 'PENDING' || item.status === 'REFUNDING' || item.status === 'FAILED'),
)
const canConfirm = computed(() => order.value?.status === 'SHIPPED')
const canCancel = computed(() => order.value?.status === 'PENDING_PAY')
const canPay = computed(() => order.value?.status === 'PENDING_PAY')

async function loadRefunds() {
  try {
    refunds.value = await fetchMyRefunds(orderNo.value)
  } catch {
    refunds.value = []
  }
}

async function loadOrder() {
  loading.value = true
  errorMessage.value = ''
  notFound.value = false
  try {
    order.value = await fetchOrder(orderNo.value)
    await loadRefunds()
  } catch (error) {
    const apiError = error as ApiRequestError
    if (apiError.status === 404 || apiError.status === 403) {
      notFound.value = true
    } else {
      errorMessage.value = apiError.message || '订单加载失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
}

async function handlePay() {
  if (!order.value) {
    return
  }
  await router.push({ name: 'buyer-pay', params: { orderNo: order.value.orderNo } })
}

async function handleCancel() {
  if (!order.value || actionLoading.value) {
    return
  }
  try {
    await ElMessageBox.confirm('确认取消该订单吗？取消后无法恢复。', '取消订单', {
      confirmButtonText: '确认取消',
      cancelButtonText: '再想想',
      type: 'warning',
    })
  } catch {
    return
  }
  actionLoading.value = true
  errorMessage.value = ''
  try {
    order.value = await cancelOrder(order.value.orderNo)
    ElMessage.success('订单已取消')
    await loadRefunds()
  } catch (error) {
    errorMessage.value = (error as ApiRequestError).message || '取消订单失败，请稍后重试'
  } finally {
    actionLoading.value = false
  }
}

async function handleConfirm() {
  if (!order.value || actionLoading.value) {
    return
  }
  try {
    await ElMessageBox.confirm('确认已收到商品吗？确认后订单将完成。', '确认收货', {
      confirmButtonText: '确认收货',
      cancelButtonText: '取消',
      type: 'info',
    })
  } catch {
    return
  }
  actionLoading.value = true
  errorMessage.value = ''
  try {
    order.value = await confirmOrder(order.value.orderNo)
    ElMessage.success('已确认收货')
  } catch (error) {
    errorMessage.value = (error as ApiRequestError).message || '确认收货失败，请稍后重试'
  } finally {
    actionLoading.value = false
  }
}

function openRefundDialog() {
  refundForm.reason = ''
  refundForm.description = ''
  refundError.value = ''
  Object.keys(refundErrors).forEach((key) => delete refundErrors[key])
  refundDialogVisible.value = true
}

async function handleSubmitRefund() {
  if (refundSubmitting.value || !order.value) {
    return
  }
  Object.keys(refundErrors).forEach((key) => delete refundErrors[key])
  refundError.value = ''
  const reason = refundForm.reason.trim()
  if (!reason) {
    refundErrors.reason = '请输入退款原因'
    return
  }
  if (reason.length > 255) {
    refundErrors.reason = '退款原因不能超过 255 个字符'
    return
  }
  if (refundForm.description.length > 255) {
    refundErrors.description = '退款说明不能超过 255 个字符'
    return
  }
  refundSubmitting.value = true
  try {
    await applyRefund(order.value.orderNo, {
      reason,
      description: refundForm.description.trim() || null,
    })
    refundDialogVisible.value = false
    ElMessage.success('退款申请已提交，等待运营审核')
    order.value = await fetchOrder(order.value.orderNo)
    await loadRefunds()
  } catch (error) {
    const apiError = error as ApiRequestError
    if (apiError.fieldErrors && Object.keys(apiError.fieldErrors).length > 0) {
      Object.assign(refundErrors, apiError.fieldErrors)
    }
    refundError.value = apiError.message || '提交退款申请失败，请稍后重试'
  } finally {
    refundSubmitting.value = false
  }
}

function openReviewDialog() {
  reviewForm.rating = 5
  reviewForm.content = ''
  reviewImages.value = []
  clearReviewErrors()
  reviewDialogVisible.value = true
}

function clearReviewErrors() {
  Object.keys(reviewErrors).forEach((key) => delete reviewErrors[key])
  reviewError.value = ''
}

async function handleReviewFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (files.length === 0) {
    return
  }
  delete reviewErrors.images
  reviewUploading.value = true
  try {
    for (const file of files) {
      if (reviewImages.value.length >= MAX_REVIEW_IMAGES) {
        reviewErrors.images = `最多上传 ${MAX_REVIEW_IMAGES} 张图片`
        break
      }
      if (!ALLOWED_REVIEW_IMAGE_TYPES.includes(file.type)) {
        reviewErrors.images = '仅支持 JPEG、PNG、WebP 图片'
        continue
      }
      if (file.size > MAX_REVIEW_IMAGE_BYTES) {
        reviewErrors.images = '单张图片不能超过 5MB'
        continue
      }
      try {
        const result = await uploadReviewImage(file)
        reviewImages.value.push(result.url)
      } catch (error) {
        const apiError = error as ApiRequestError
        reviewErrors.images = apiError.fieldErrors?.file || apiError.message || '图片上传失败，请稍后重试'
      }
    }
  } finally {
    reviewUploading.value = false
  }
}

function removeReviewImage(index: number) {
  reviewImages.value.splice(index, 1)
}

async function handleSubmitReview() {
  if (reviewSubmitting.value || !order.value) {
    return
  }
  clearReviewErrors()
  if (!reviewForm.rating || reviewForm.rating < 1 || reviewForm.rating > 5) {
    reviewErrors.rating = '请选择 1-5 星评分'
    return
  }
  const content = reviewForm.content.trim()
  if (content.length > 500) {
    reviewErrors.content = '评价内容不能超过 500 个字符'
    return
  }
  if (reviewImages.value.length > MAX_REVIEW_IMAGES) {
    reviewErrors.images = `最多上传 ${MAX_REVIEW_IMAGES} 张图片`
    return
  }
  reviewSubmitting.value = true
  try {
    await createReview(order.value.orderNo, {
      rating: reviewForm.rating,
      content,
      images: [...reviewImages.value],
    })
    reviewDialogVisible.value = false
    ElMessage.success('评价已提交')
    order.value = await fetchOrder(order.value.orderNo)
  } catch (error) {
    const apiError = error as ApiRequestError
    if (apiError.fieldErrors) {
      Object.assign(reviewErrors, apiError.fieldErrors)
    }
    reviewError.value = apiError.message || '提交评价失败，请稍后重试'
  } finally {
    reviewSubmitting.value = false
  }
}

onMounted(() => {
  void loadOrder()
})
</script>

<template>
  <div class="buyer-container">
    <div class="page-header">
      <h1 class="page-title">订单详情</h1>
      <router-link :to="{ name: 'buyer-orders' }" class="muted">← 返回我的订单</router-link>
    </div>

    <div v-loading="loading">
      <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" show-icon class="buyer-alert" />

      <div v-if="notFound" class="tb-card buyer-empty-card">
        <el-empty description="订单不存在或无权查看" />
        <el-button type="primary" @click="router.push({ name: 'buyer-orders' })">返回我的订单</el-button>
      </div>

      <template v-else-if="order">
        <div class="tb-card buyer-section">
          <div class="order-detail__head">
            <div>
              <span class="muted">订单号：</span>
              <span>{{ order.orderNo }}</span>
            </div>
            <el-tag :type="orderStatusTagType(order.status)" data-testid="buyer-order-status">
              {{ orderStatusText(order.status) }}
            </el-tag>
          </div>
          <div class="order-detail__actions">
            <el-button v-if="canPay" type="primary" data-testid="buyer-order-pay" @click="handlePay">去支付</el-button>
            <el-button v-if="canCancel" :loading="actionLoading" data-testid="buyer-order-cancel" @click="handleCancel">
              取消订单
            </el-button>
            <el-button v-if="canConfirm" type="primary" :loading="actionLoading" data-testid="buyer-order-confirm" @click="handleConfirm">
              确认收货
            </el-button>
            <el-button
              v-if="canApplyRefund"
              type="danger"
              plain
              :disabled="hasActiveRefund"
              data-testid="buyer-refund-apply"
              @click="openRefundDialog"
            >
              {{ hasActiveRefund ? '退款处理中' : '申请退款' }}
            </el-button>
            <el-button
              v-if="canReview"
              type="primary"
              plain
              data-testid="buyer-review-open"
              @click="openReviewDialog"
            >
              评价商品
            </el-button>
            <el-tag v-if="showReviewed" type="success" data-testid="buyer-order-reviewed">已评价</el-tag>
          </div>

          <div class="order-detail__items">
            <div v-for="item in order.items" :key="item.id" class="order-detail__item">
              <img v-if="item.imageUrl" :src="item.imageUrl" :alt="item.productTitle" class="order-detail__img" />
              <div class="order-detail__item-main">
                <div>{{ item.productTitle }}</div>
                <div class="muted">单价 {{ formatPrice(item.unitPriceCents) }} × {{ item.qty }}</div>
              </div>
              <div class="amount">{{ formatPrice(item.subtotalCents) }}</div>
            </div>
          </div>
          <div class="order-detail__total">
            <span class="muted">实付金额</span>
            <span class="tb-price amount">{{ formatPrice(order.totalAmountCents) }}</span>
          </div>
        </div>

        <div class="tb-card buyer-section">
          <h2 class="buyer-section-title">收货与支付信息</h2>
          <div class="info-rows">
            <div class="info-row">
              <span class="muted">收货人</span>
              <span>{{ order.receiverName }} {{ order.receiverPhone }}</span>
            </div>
            <div class="info-row">
              <span class="muted">收货地址</span>
              <span>{{ order.receiverAddress }}</span>
            </div>
            <div class="info-row">
              <span class="muted">备注</span>
              <span>{{ order.remark || '无' }}</span>
            </div>
            <div class="info-row">
              <span class="muted">下单时间</span>
              <span>{{ formatDateTime(order.createdAt) }}</span>
            </div>
            <div v-if="order.payment" class="info-row">
              <span class="muted">支付信息</span>
              <span>
                {{ paymentMethodText(order.paymentMethod || order.payment.payChannel) }} ·
                {{ paymentStatusText(order.payment.status) }} · {{ formatDateTime(order.payment.paidAt) }} ·
                {{ order.payment.transactionId }}
              </span>
            </div>
          </div>
        </div>

        <div
          v-if="order.shippingCompany || order.shippingNo || order.shippedAt"
          class="tb-card buyer-section"
          data-testid="buyer-order-shipping"
        >
          <h2 class="buyer-section-title">物流信息</h2>
          <div class="info-rows">
            <div class="info-row">
              <span class="muted">物流公司</span>
              <span>{{ order.shippingCompany || '—' }}</span>
            </div>
            <div class="info-row">
              <span class="muted">物流单号</span>
              <span>{{ order.shippingNo || '—' }}</span>
            </div>
            <div class="info-row">
              <span class="muted">发货时间</span>
              <span>{{ formatDateTime(order.shippedAt) || '—' }}</span>
            </div>
          </div>
        </div>

        <div class="tb-card buyer-section" data-testid="buyer-order-refunds">
          <h2 class="buyer-section-title">退款记录</h2>
          <el-empty v-if="refunds.length === 0" description="暂无退款记录" :image-size="64" />
          <div v-else class="refund-list">
            <div v-for="refund in refunds" :key="refund.refundNo" class="refund-card">
              <div class="refund-card__head">
                <span class="muted">退款单号：{{ refund.refundNo }}</span>
                <el-tag
                  size="small"
                  :type="refundStatusTagType(refund.status)"
                  :data-testid="`buyer-refund-status-${refund.refundNo}`"
                >
                  {{ refundStatusText(refund.status) }}
                </el-tag>
              </div>
              <div class="info-rows">
                <div class="info-row">
                  <span class="muted">退款金额</span>
                  <span class="amount">{{ formatPrice(refund.amountCents) }}</span>
                </div>
                <div class="info-row">
                  <span class="muted">退款原因</span>
                  <span>{{ refund.reason }}</span>
                </div>
                <div v-if="refund.description" class="info-row">
                  <span class="muted">退款说明</span>
                  <span>{{ refund.description }}</span>
                </div>
                <div v-if="refund.rejectReason" class="info-row">
                  <span class="muted">驳回理由</span>
                  <span>{{ refund.rejectReason }}</span>
                </div>
                <div v-if="refund.failReason || refund.failCode" class="info-row">
                  <span class="muted">失败原因</span>
                  <span>{{ refund.failReason || '—' }}（{{ refund.failCode || '—' }}）</span>
                </div>
                <div v-if="refund.reply" class="info-row">
                  <span class="muted">运营回复</span>
                  <span>{{ refund.reply }}</span>
                </div>
                <div v-if="refund.wxRefundId" class="info-row">
                  <span class="muted">微信退款单号</span>
                  <span>{{ refund.wxRefundId }}</span>
                </div>
                <div class="info-row">
                  <span class="muted">申请时间</span>
                  <span>{{ formatDateTime(refund.createdAt) }}</span>
                </div>
                <div v-if="refund.reviewedAt" class="info-row">
                  <span class="muted">审核时间</span>
                  <span>{{ formatDateTime(refund.reviewedAt) }}</span>
                </div>
                <div v-if="refund.refundedAt" class="info-row">
                  <span class="muted">退款时间</span>
                  <span>{{ formatDateTime(refund.refundedAt) }}</span>
                </div>
              </div>
            </div>
          </div>
        </div>
      </template>
    </div>

    <el-dialog v-model="refundDialogVisible" title="申请退款" width="min(460px, 92vw)" append-to-body>
      <el-form label-position="top">
        <el-form-item label="退款原因（必填，1-255 字符）" :error="refundErrors.reason || undefined">
          <el-input
            v-model="refundForm.reason"
            maxlength="255"
            placeholder="例如：不想要了"
            data-testid="buyer-refund-reason"
          />
        </el-form-item>
        <el-form-item label="退款说明（选填）" :error="refundErrors.description || undefined">
          <el-input
            v-model="refundForm.description"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="补充说明，便于运营审核"
            data-testid="buyer-refund-desc"
          />
        </el-form-item>
        <el-alert v-if="refundError" :title="refundError" type="error" :closable="false" show-icon data-testid="buyer-refund-error" />
      </el-form>
      <template #footer>
        <el-button @click="refundDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="refundSubmitting" data-testid="buyer-refund-submit" @click="handleSubmitRefund">
          提交申请
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="reviewDialogVisible" title="评价商品" width="min(520px, 92vw)" append-to-body>
      <div data-testid="buyer-review-dialog">
        <el-form label-position="top">
          <el-form-item label="评分（必填，1-5 星）" :error="reviewErrors.rating || undefined">
            <el-rate v-model="reviewForm.rating" data-testid="buyer-review-rating-input" />
          </el-form-item>
          <el-form-item label="评价内容（选填，最多 500 字）" :error="reviewErrors.content || undefined">
            <el-input
              v-model="reviewForm.content"
              type="textarea"
              :rows="4"
              maxlength="500"
              show-word-limit
              placeholder="分享你的使用体验"
              data-testid="buyer-review-content-input"
            />
          </el-form-item>
          <el-form-item :error="reviewErrors.images || undefined">
            <template #label>评价图片（选填，最多 {{ MAX_REVIEW_IMAGES }} 张，JPEG/PNG/WebP，≤5MB）</template>
            <div class="review-upload">
              <label class="review-upload-btn" :class="{ 'is-disabled': reviewUploading || reviewImages.length >= MAX_REVIEW_IMAGES }">
                <input
                  type="file"
                  accept="image/jpeg,image/png,image/webp"
                  multiple
                  :disabled="reviewUploading || reviewImages.length >= MAX_REVIEW_IMAGES"
                  data-testid="buyer-review-upload"
                  @change="handleReviewFileChange"
                />
                <span>{{ reviewUploading ? '上传中...' : `上传图片（${reviewImages.length}/${MAX_REVIEW_IMAGES}）` }}</span>
              </label>
            </div>
            <div v-if="reviewImages.length > 0" class="review-upload-list">
              <div v-for="(url, index) in reviewImages" :key="url" class="review-upload-item">
                <el-image
                  :src="url"
                  :preview-src-list="reviewImages"
                  :initial-index="index"
                  fit="cover"
                  preview-teleported
                  class="review-upload-thumb"
                  :data-testid="`buyer-review-uploaded-${index}`"
                />
                <button
                  type="button"
                  class="review-upload-remove"
                  :data-testid="`buyer-review-image-remove-${index}`"
                  @click="removeReviewImage(index)"
                >
                  ×
                </button>
              </div>
            </div>
          </el-form-item>
          <el-alert v-if="reviewError" :title="reviewError" type="error" :closable="false" show-icon data-testid="buyer-review-error" />
        </el-form>
      </div>
      <template #footer>
        <el-button @click="reviewDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="reviewSubmitting" data-testid="buyer-review-submit" @click="handleSubmitReview">
          提交评价
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
