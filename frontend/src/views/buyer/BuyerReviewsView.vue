<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { deleteReview, fetchMyReviews } from '@/api/buyer'
import { formatDateTime } from '@/utils/format'
import type { ApiRequestError } from '@/api/http'
import type { Review } from '@/types'

const reviews = ref<Review[]>([])
const loading = ref(false)
const errorMessage = ref('')

async function loadReviews() {
  loading.value = true
  errorMessage.value = ''
  try {
    const list = await fetchMyReviews()
    reviews.value = Array.isArray(list) ? list : []
  } catch (error) {
    errorMessage.value = (error as ApiRequestError).message || '评价加载失败，请稍后重试'
    reviews.value = []
  } finally {
    loading.value = false
  }
}

async function handleDelete(review: Review) {
  try {
    await ElMessageBox.confirm('删除后不可恢复，确认删除该评价吗？', '删除评价', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await deleteReview(review.id)
    ElMessage.success('评价已删除')
    await loadReviews()
  } catch (error) {
    ElMessage.error((error as ApiRequestError).message || '删除评价失败，请稍后重试')
  }
}

onMounted(() => {
  void loadReviews()
})
</script>

<template>
  <div class="buyer-container" data-testid="buyer-reviews-page">
    <div class="page-header">
      <h1 class="page-title">我的评价</h1>
      <router-link :to="{ name: 'buyer-home' }" class="muted">← 返回首页</router-link>
    </div>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" show-icon class="buyer-alert" />

    <div v-loading="loading" class="tb-card buyer-section">
      <el-empty
        v-if="!loading && reviews.length === 0"
        description="暂无评价，完成订单后可在订单详情评价商品"
        data-testid="buyer-my-reviews-empty"
      />
      <div v-else class="review-list">
        <div
          v-for="review in reviews"
          :key="review.id"
          class="review-item"
          :data-testid="`buyer-my-review-item-${review.id}`"
        >
          <div class="review-item__head">
            <div class="review-item__user">
              <img
                v-if="review.productImageUrl"
                :src="review.productImageUrl"
                :alt="review.productName || '商品'"
                class="review-item__product-img"
              />
              <div class="review-item__meta-wrap">
                <router-link
                  :to="{ name: 'buyer-product', params: { id: review.productId } }"
                  class="review-item__name"
                >
                  {{ review.productName || '商品' }}
                </router-link>
                <div class="review-item__meta">
                  <el-rate
                    :model-value="review.rating"
                    disabled
                    size="small"
                    :data-testid="`buyer-my-review-rating-${review.id}`"
                  />
                  <span class="muted">{{ formatDateTime(review.createdAt) }}</span>
                </div>
              </div>
            </div>
            <el-button
              type="danger"
              text
              size="small"
              :data-testid="`buyer-my-review-delete-${review.id}`"
              @click="handleDelete(review)"
            >
              删除评价
            </el-button>
          </div>
          <p v-if="review.content" class="review-item__content">{{ review.content }}</p>
          <p v-else class="review-item__content muted">用户未填写评价内容</p>
          <div v-if="review.images.length > 0" class="review-item__images">
            <el-image
              v-for="(img, index) in review.images"
              :key="img"
              :src="img"
              :preview-src-list="review.images"
              :initial-index="index"
              fit="cover"
              preview-teleported
              class="review-item__image"
              :data-testid="`buyer-my-review-image-${review.id}-${index}`"
            />
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
