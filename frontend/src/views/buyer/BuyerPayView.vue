<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cancelOrder, fetchOrder, payOrder } from '@/api/buyer'
import { formatDateTime, formatPrice, orderStatusText, orderStatusTagType } from '@/utils/format'
import type { ApiRequestError } from '@/api/http'
import type { Order } from '@/types'

const route = useRoute()
const router = useRouter()

const order = ref<Order | null>(null)
const loading = ref(false)
const paying = ref(false)
const cancelling = ref(false)
const errorMessage = ref('')
const notFound = ref(false)

const orderNo = computed(() => {
  const raw = route.params.orderNo
  return Array.isArray(raw) ? raw[0] : raw
})
const payable = computed(() => order.value?.status === 'PENDING_PAY')

async function loadOrder() {
  loading.value = true
  errorMessage.value = ''
  notFound.value = false
  try {
    order.value = await fetchOrder(orderNo.value)
  } catch (error) {
    const apiError = error as ApiRequestError
    if (apiError.status === 404) {
      notFound.value = true
    } else {
      errorMessage.value = apiError.message || '订单加载失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
}

async function handlePay() {
  if (paying.value || !order.value) {
    return
  }
  paying.value = true
  errorMessage.value = ''
  try {
    const resp = await payOrder(order.value.orderNo)
    order.value = resp.order
    ElMessage.success('支付成功')
    await router.replace({ name: 'buyer-order-detail', params: { orderNo: order.value.orderNo } })
  } catch (error) {
    errorMessage.value = (error as ApiRequestError).message || '支付失败，请稍后重试'
  } finally {
    paying.value = false
  }
}

async function handleCancel() {
  if (cancelling.value || !order.value) {
    return
  }
  try {
    await ElMessageBox.confirm('确认取消该订单吗？取消后订单将无法继续支付。', '取消订单', {
      confirmButtonText: '确认取消',
      cancelButtonText: '再想想',
      type: 'warning',
    })
  } catch {
    return
  }
  cancelling.value = true
  errorMessage.value = ''
  try {
    await cancelOrder(order.value.orderNo)
    ElMessage.success('订单已取消')
    await router.replace({ name: 'buyer-orders' })
  } catch (error) {
    errorMessage.value = (error as ApiRequestError).message || '取消订单失败，请稍后重试'
  } finally {
    cancelling.value = false
  }
}

onMounted(() => {
  void loadOrder()
})
</script>

<template>
  <div class="buyer-container">
    <div class="page-header">
      <h1 class="page-title">收银台</h1>
      <router-link :to="{ name: 'buyer-orders' }" class="muted">我的订单</router-link>
    </div>

    <div v-loading="loading">
      <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" show-icon class="buyer-alert" />

      <div v-if="notFound" class="tb-card buyer-empty-card">
        <el-empty description="订单不存在" />
        <el-button type="primary" @click="router.push({ name: 'buyer-orders' })">返回我的订单</el-button>
      </div>

      <div v-else-if="order" class="tb-card buyer-section">
        <div class="pay-summary">
          <div class="pay-summary__row">
            <span class="muted">订单号</span>
            <span data-testid="buyer-pay-order-no">{{ order.orderNo }}</span>
          </div>
          <div class="pay-summary__row">
            <span class="muted">订单状态</span>
            <el-tag size="small" :type="orderStatusTagType(order.status)">{{ orderStatusText(order.status) }}</el-tag>
          </div>
          <div class="pay-summary__row">
            <span class="muted">应付金额</span>
            <span class="tb-price amount pay-summary__amount" data-testid="buyer-pay-amount">
              {{ formatPrice(order.totalAmountCents) }}
            </span>
          </div>
          <div class="pay-summary__row">
            <span class="muted">支付截止时间</span>
            <span>{{ formatDateTime(order.expiresAt) }}</span>
          </div>
        </div>

        <template v-if="payable">
          <div class="pay-actions">
            <el-button type="primary" size="large" :loading="paying" data-testid="buyer-pay-submit" @click="handlePay">
              微信支付
            </el-button>
            <el-button size="large" :loading="cancelling" data-testid="buyer-pay-cancel" @click="handleCancel">
              取消订单
            </el-button>
          </div>
          <p class="muted">开发环境为 mock 支付：点击「微信支付」后订单立即变为已支付待发货。</p>
        </template>
        <template v-else>
          <el-alert
            :title="`当前订单状态为「${orderStatusText(order.status)}」，无需支付`"
            type="info"
            :closable="false"
            show-icon
          />
          <el-button class="pay-view-order" type="primary" data-testid="buyer-pay-view-order" @click="router.push({ name: 'buyer-order-detail', params: { orderNo: order.orderNo } })">
            查看订单详情
          </el-button>
        </template>
      </div>
    </div>
  </div>
</template>
