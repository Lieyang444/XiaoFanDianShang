<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { fetchMyRefunds } from '@/api/buyer'
import { REFUND_STATUSES, formatDateTime, formatPrice, refundStatusTagType, refundStatusText } from '@/utils/format'
import type { Refund, RefundStatus } from '@/types'

const statusFilter = ref<RefundStatus | ''>('')
const refunds = ref<Refund[]>([])
const loading = ref(false)
const errorMessage = ref('')

const filteredRefunds = computed(() =>
  statusFilter.value ? refunds.value.filter((item) => item.status === statusFilter.value) : refunds.value,
)

async function loadRefunds() {
  loading.value = true
  errorMessage.value = ''
  try {
    refunds.value = await fetchMyRefunds()
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '退款记录加载失败，请稍后重试'
    refunds.value = []
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadRefunds()
})
</script>

<template>
  <div class="buyer-container">
    <div class="page-header">
      <h1 class="page-title">我的退款</h1>
      <el-select
        v-model="statusFilter"
        placeholder="全部状态"
        clearable
        class="buyer-filter-select"
        data-testid="buyer-refunds-status-select"
      >
        <el-option v-for="status in REFUND_STATUSES" :key="status" :label="refundStatusText(status)" :value="status" />
      </el-select>
    </div>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" show-icon class="buyer-alert" />

    <div v-loading="loading" data-testid="buyer-refunds-table">
      <el-empty v-if="!loading && filteredRefunds.length === 0" description="暂无退款记录" data-testid="buyer-refunds-empty" />
      <div v-else class="buyer-list">
        <div v-for="refund in filteredRefunds" :key="refund.refundNo" class="tb-card refund-card">
          <div class="refund-card__head">
            <div>
              <span class="muted">退款单号：</span>
              <span>{{ refund.refundNo }}</span>
            </div>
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
              <span class="amount tb-price">{{ formatPrice(refund.amountCents) }}</span>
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
  </div>
</template>
