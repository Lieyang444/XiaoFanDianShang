<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  buildFunnelEventId,
  deleteReview,
  fetchProductDetail,
  fetchProductReviews,
  reportFunnelEvent,
} from '@/api/buyer'
import { useAuthStore } from '@/store/auth'
import { formatDateTime, formatPrice } from '@/utils/format'
import type { ApiRequestError } from '@/api/http'
import type { BuyerProductDetail, Review } from '@/types'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const product = ref<BuyerProductDetail | null>(null)
const ratingAvg = ref<number | null>(null)
const reviewCount = ref(0)
const reviews = ref<Review[]>([])
const reviewsLoading = ref(false)
const loading = ref(false)
const notFound = ref(false)
const errorMessage = ref('')
let reportedProductId: number | null = null

const canBuy = computed(() => Boolean(product.value) && !product.value?.soldOut)

function isOwnReview(review: Review): boolean {
  return auth.isAuthenticated && auth.isBuyer && auth.user?.id === review.userId
}

function reportView(detail: BuyerProductDetail) {
  if (!auth.isAuthenticated || !auth.isBuyer) {
    return
  }
  if (reportedProductId === detail.id) {
    return
  }
  reportedProductId = detail.id
  void reportFunnelEvent({
    eventId: buildFunnelEventId(),
    eventType: 'PRODUCT_VIEW',
    productId: detail.id,
    payload: { page: 'product' },
  }).catch(() => undefined)
}

function parseProductId(): number {
  const rawId = route.params.id
  return Number(Array.isArray(rawId) ? rawId[0] : rawId)
}

async function loadReviews(id: number) {
  reviewsLoading.value = true
  try {
    const list = await fetchProductReviews(id)
    reviews.value = Array.isArray(list) ? list : []
  } catch {
    reviews.value = []
  } finally {
    reviewsLoading.value = false
  }
}

async function loadDetail() {
  const id = parseProductId()
  if (!Number.isInteger(id) || id <= 0) {
    notFound.value = true
    return
  }
  loading.value = true
  notFound.value = false
  errorMessage.value = ''
  try {
    const resp = await fetchProductDetail(id)
    product.value = resp.product
    ratingAvg.value = resp.ratingAvg
    reviewCount.value = resp.reviewCount
    reportView(resp.product)
    void loadReviews(id)
  } catch (error) {
    const apiError = error as { status?: number; message?: string }
    if (apiError.status === 404) {
      notFound.value = true
      product.value = null
    } else {
      errorMessage.value = apiError.message || '商品加载失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
}

async function handleDeleteReview(review: Review) {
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
    await refreshAfterDelete()
  } catch (error) {
    ElMessage.error((error as ApiRequestError).message || '删除评价失败，请稍后重试')
  }
}

async function refreshAfterDelete() {
  const id = product.value?.id
  if (!id) {
    return
  }
  try {
    const resp = await fetchProductDetail(id)
    ratingAvg.value = resp.ratingAvg
    reviewCount.value = resp.reviewCount
  } catch {
    // 汇总刷新失败不阻塞列表刷新
  }
  await loadReviews(id)
}

function handleBuy() {
  if (!product.value || product.value.soldOut) {
    return
  }
  void router.push({ name: 'buyer-checkout', query: { productId: String(product.value.id) } })
}

onMounted(() => {
  void loadDetail()
})
</script>

<template>
  <div class="buyer-container">
    <div class="buyer-crumb">
      <router-link :to="{ name: 'buyer-home' }">← 返回商品列表</router-link>
    </div>

    <div v-loading="loading">
      <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" show-icon class="buyer-alert" />

      <div v-if="notFound" class="tb-card buyer-empty-card" data-testid="buyer-product-not-found">
        <el-empty description="商品不存在或已下架" />
        <el-button type="primary" @click="router.push({ name: 'buyer-home' })">返回首页</el-button>
      </div>

      <div v-else-if="product" class="tb-card product-detail">
        <div class="product-detail__cover">
          <img :src="product.coverUrl" :alt="product.title" />
        </div>
        <div class="product-detail__info">
          <h1 class="product-detail__title" data-testid="buyer-product-title">{{ product.title }}</h1>
          <p class="muted">{{ product.subtitle }}</p>
          <div class="product-detail__price tb-price amount" data-testid="buyer-product-price">
            {{ formatPrice(product.priceCents) }}
          </div>
          <div class="product-detail__meta muted">
            <span v-if="product.categoryName">分类：{{ product.categoryName }}</span>
            <span>库存：{{ product.soldOut ? '已售罄' : product.stock }}</span>
            <span>已售：{{ product.sales ?? 0 }}</span>
          </div>
          <div class="product-rating" data-testid="buyer-product-rating">
            <el-rate
              :model-value="ratingAvg ?? 0"
              disabled
              allow-half
              data-testid="buyer-product-rating-stars"
            />
            <span class="product-rating__text">
              {{ ratingAvg !== null ? ratingAvg.toFixed(1) : '暂无评分' }}（{{ reviewCount }} 条评价）
            </span>
          </div>
          <p class="product-detail__desc">{{ product.description }}</p>
          <el-button
            type="primary"
            size="large"
            :disabled="!canBuy"
            data-testid="buyer-product-buy"
            @click="handleBuy"
          >
            {{ product.soldOut ? '已售罄' : '立即购买' }}
          </el-button>
        </div>
      </div>

      <div v-if="product && product.detailImages.length > 0" class="tb-card product-detail__images">
        <h3 class="buyer-section-title">商品详情图</h3>
        <div class="product-detail__image-list">
          <img v-for="(img, index) in product.detailImages" :key="index" :src="img" :alt="`${product.title} 详情图 ${index + 1}`" loading="lazy" />
        </div>
      </div>

      <div v-if="product" v-loading="reviewsLoading" class="tb-card buyer-section review-section" data-testid="buyer-review-section">
        <h2 class="buyer-section-title">商品评价（{{ reviewCount }}）</h2>
        <el-empty
          v-if="reviews.length === 0"
          description="暂无评价"
          :image-size="64"
          data-testid="buyer-reviews-empty"
        />
        <div v-else class="review-list">
          <div
            v-for="review in reviews"
            :key="review.id"
            class="review-item"
            :data-testid="`buyer-review-item-${review.id}`"
          >
            <div class="review-item__head">
              <div class="review-item__user">
                <span class="review-item__avatar">{{ (review.nickname || '用').slice(0, 1) }}</span>
                <div class="review-item__meta-wrap">
                  <div class="review-item__name">{{ review.nickname || '匿名用户' }}</div>
                  <div class="review-item__meta">
                    <el-rate
                      :model-value="review.rating"
                      disabled
                      size="small"
                      :data-testid="`buyer-review-rating-${review.id}`"
                    />
                    <span class="muted">{{ formatDateTime(review.createdAt) }}</span>
                  </div>
                </div>
              </div>
              <el-button
                v-if="isOwnReview(review)"
                type="danger"
                text
                size="small"
                :data-testid="`buyer-review-delete-${review.id}`"
                @click="handleDeleteReview(review)"
              >
                删除评价
              </el-button>
            </div>
            <p v-if="review.content" class="review-item__content" :data-testid="`buyer-review-content-${review.id}`">
              {{ review.content }}
            </p>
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
                :data-testid="`buyer-review-image-${review.id}-${index}`"
              />
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
