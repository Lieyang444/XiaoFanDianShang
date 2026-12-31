<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { fetchOrders } from '@/api/buyer'
import { ORDER_STATUSES, formatDateTime, formatPrice, orderStatusTagType, orderStatusText } from '@/utils/format'
import type { Order, OrderStatus } from '@/types'

const router = useRouter()

const statusFilter = ref<OrderStatus | ''>('')
const orders = ref<Order[]>([])
const loading = ref(false)
const errorMessage = ref('')

async function loadOrders() {
  loading.value = true
  errorMessage.value = ''
  try {
    orders.value = await fetchOrders(statusFilter.value || undefined)
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '订单加载失败，请稍后重试'
    orders.value = []
  } finally {
    loading.value = false
  }
}

function goDetail(orderNo: string) {
  void router.push({ name: 'buyer-order-detail', params: { orderNo } })
}

onMounted(() => {
  void loadOrders()
})
</script>

<template>
  <div class="buyer-container">
    <div class="page-header">
      <h1 class="page-title">我的订单</h1>
      <el-select
        v-model="statusFilter"
        placeholder="全部状态"
        clearable
        class="buyer-filter-select"
        data-testid="buyer-orders-status-select"
        @change="loadOrders"
      >
        <el-option v-for="status in ORDER_STATUSES" :key="status" :label="orderStatusText(status)" :value="status" />
      </el-select>
    </div>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" show-icon class="buyer-alert" />

    <div v-loading="loading" data-testid="buyer-orders-list">
      <el-empty v-if="!loading && orders.length === 0" description="暂无订单" data-testid="buyer-orders-empty" />
      <div v-else class="buyer-list">
        <div
          v-for="order in orders"
          :key="order.orderNo"
          class="tb-card order-card"
          :data-testid="`buyer-order-card-${order.orderNo}`"
          @click="goDetail(order.orderNo)"
        >
          <div class="order-card__head">
            <span class="muted">订单号：{{ order.orderNo }}</span>
            <el-tag size="small" :type="orderStatusTagType(order.status)" :data-testid="`buyer-order-status-${order.orderNo}`">
              {{ orderStatusText(order.status) }}
            </el-tag>
          </div>
          <div class="order-card__body">
            <div class="order-card__item">
              <span>{{ order.items[0]?.productTitle ?? '商品' }}</span>
              <span class="muted">× {{ order.items[0]?.qty ?? 1 }}</span>
            </div>
            <div class="order-card__meta muted">
              <span>下单时间：{{ formatDateTime(order.createdAt) }}</span>
              <span v-if="order.shippingCompany || order.shippingNo">
                物流：{{ order.shippingCompany || '—' }} {{ order.shippingNo || '' }}
              </span>
            </div>
          </div>
          <div class="order-card__foot">
            <span class="muted">共 {{ order.items.length }} 件商品</span>
            <span class="amount tb-price">{{ formatPrice(order.totalAmountCents) }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
