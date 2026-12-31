<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { buildFunnelEventId, fetchCategories, fetchProducts, reportFunnelEvent } from '@/api/buyer'
import { useAuthStore } from '@/store/auth'
import { formatPrice } from '@/utils/format'
import type { BuyerProduct, Category } from '@/types'

type SortOption = 'newest' | 'sales' | 'price_asc' | 'price_desc'

interface BannerItem {
  image: string
  alt: string
  sort: SortOption
}

const router = useRouter()
const auth = useAuthStore()

const PAGE_SIZE = 12
const BANNER_INTERVAL = 4000

const sortOptions: { value: SortOption; label: string }[] = [
  { value: 'newest', label: '最新上架' },
  { value: 'sales', label: '销量优先' },
  { value: 'price_asc', label: '价格从低到高' },
  { value: 'price_desc', label: '价格从高到低' },
]

const banners: BannerItem[] = [
  { image: '/images/buyer/banner-1.svg', alt: '新人专享 领券更优惠', sort: 'sales' },
  { image: '/images/buyer/banner-2.svg', alt: '爆款清单 低至 5 折', sort: 'price_asc' },
  { image: '/images/buyer/banner-3.svg', alt: '今日精选 品质推荐', sort: 'newest' },
]

const hotWords = ['马克杯', 'T 恤', '洁面乳', '坚果', '鼠标']

const categoryIcons: Record<number, string> = {
  1: '📱',
  2: '👕',
  3: '💄',
  4: '🏠',
  5: '🍎',
  6: '⚽',
  7: '🧸',
  8: '📚',
}

const fallbackByCategory: Record<number, string> = {
  1: '/images/buyer/fallback-digital.svg',
  2: '/images/buyer/fallback-clothing.svg',
  3: '/images/buyer/fallback-beauty.svg',
  4: '/images/buyer/fallback-home.svg',
  5: '/images/buyer/fallback-food.svg',
  6: '/images/buyer/fallback-sports.svg',
  7: '/images/buyer/fallback-baby.svg',
  8: '/images/buyer/fallback-books.svg',
}
const DEFAULT_COVER = '/images/buyer/fallback-default.svg'

const keyword = ref('')
const categoryId = ref<number | undefined>(undefined)
const sort = ref<SortOption>('sales')
const appliedKeyword = ref('')
const appliedCategoryId = ref<number | undefined>(undefined)
const appliedSort = ref<SortOption>('sales')
const page = ref(1)
const total = ref(0)
const products = ref<BuyerProduct[]>([])
const categories = ref<Category[]>([])
const loading = ref(false)
const errorMessage = ref('')
const exposedIds = new Set<number>()
const failedCovers = reactive(new Set<number>())
const loadedCovers = reactive(new Set<number>())
const activeBanner = ref(0)
const feedRef = ref<HTMLElement | null>(null)
let bannerTimer: ReturnType<typeof setInterval> | null = null
let coverFallbackTimer: ReturnType<typeof setTimeout> | null = null

const sortModel = computed<SortOption>({
  get: () => sort.value,
  set: (value) => applySort(value),
})

const buyerName = computed(() => (auth.isBuyer && auth.user ? auth.user.nickname : ''))
const buyerPhone = computed(() => (auth.isBuyer && auth.user ? (auth.user.phone ?? '') : ''))
const avatarChar = computed(() => (buyerName.value ? buyerName.value.slice(0, 1) : '淘'))

function fallbackCover(item: BuyerProduct): string {
  if (item.categoryId && fallbackByCategory[item.categoryId]) {
    return fallbackByCategory[item.categoryId]
  }
  return DEFAULT_COVER
}

function coverSrc(item: BuyerProduct): string {
  if (!item.coverUrl || failedCovers.has(item.id)) {
    return fallbackCover(item)
  }
  return item.coverUrl
}

function onCoverLoad(item: BuyerProduct) {
  loadedCovers.add(item.id)
}

function onCoverError(item: BuyerProduct) {
  if (failedCovers.has(item.id)) {
    return
  }
  failedCovers.add(item.id)
}

function clearCoverFallbackTimer() {
  if (coverFallbackTimer) {
    clearTimeout(coverFallbackTimer)
    coverFallbackTimer = null
  }
}

function scheduleCoverFallback(items: BuyerProduct[]) {
  clearCoverFallbackTimer()
  coverFallbackTimer = setTimeout(() => {
    items.forEach((item) => {
      if (!loadedCovers.has(item.id) && !failedCovers.has(item.id)) {
        failedCovers.add(item.id)
      }
    })
  }, 1800)
}

async function loadCategories() {
  try {
    categories.value = await fetchCategories()
  } catch {
    categories.value = []
  }
}

function reportExposures(items: BuyerProduct[], pageNo: number) {
  if (!auth.isAuthenticated || !auth.isBuyer) {
    return
  }
  items.forEach((item, index) => {
    if (exposedIds.has(item.id)) {
      return
    }
    exposedIds.add(item.id)
    void reportFunnelEvent({
      eventId: buildFunnelEventId(),
      eventType: 'PRODUCT_EXPOSURE',
      productId: item.id,
      payload: { page: 'home', position: (pageNo - 1) * PAGE_SIZE + index + 1 },
    }).catch(() => undefined)
  })
}

async function loadProducts() {
  loading.value = true
  errorMessage.value = ''
  try {
    const resp = await fetchProducts({
      keyword: appliedKeyword.value || undefined,
      categoryId: appliedCategoryId.value,
      sort: appliedSort.value,
      page: page.value,
      size: PAGE_SIZE,
    })
    products.value = resp.items
    total.value = resp.total
    reportExposures(resp.items, page.value)
    scheduleCoverFallback(resp.items)
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '商品加载失败，请稍后重试'
    products.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  appliedKeyword.value = keyword.value.trim()
  appliedCategoryId.value = categoryId.value
  appliedSort.value = sort.value
  page.value = 1
  void loadProducts()
}

function handleHotWord(word: string) {
  keyword.value = word
  handleSearch()
}

function selectCategory(id?: number) {
  categoryId.value = id
  appliedCategoryId.value = id
  appliedKeyword.value = keyword.value.trim()
  appliedSort.value = sort.value
  page.value = 1
  void loadProducts()
  scrollToFeed()
}

function applySort(next: SortOption) {
  sort.value = next
  appliedSort.value = next
  appliedKeyword.value = keyword.value.trim()
  appliedCategoryId.value = categoryId.value
  page.value = 1
  void loadProducts()
}

function handlePageChange(next: number) {
  page.value = next
  void loadProducts()
}

function scrollToFeed() {
  feedRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

function handleBannerClick(index: number) {
  const banner = banners[index]
  if (!banner) {
    return
  }
  applySort(banner.sort)
  scrollToFeed()
}

function startBannerTimer() {
  stopBannerTimer()
  bannerTimer = setInterval(() => {
    activeBanner.value = (activeBanner.value + 1) % banners.length
  }, BANNER_INTERVAL)
}

function stopBannerTimer() {
  if (bannerTimer) {
    clearInterval(bannerTimer)
    bannerTimer = null
  }
}

function goDetail(id: number) {
  void router.push({ name: 'buyer-product', params: { id } })
}

onMounted(() => {
  void loadCategories()
  void loadProducts()
  startBannerTimer()
})

onUnmounted(() => {
  stopBannerTimer()
  clearCoverFallbackTimer()
})
</script>

<template>
  <div class="buyer-container buyer-home">
    <section class="buyer-home-search tb-card">
      <router-link :to="{ name: 'buyer-home' }" class="buyer-home-search__brand">
        <span class="buyer-home-search__brand-main">小樊电商</span>
        <span class="buyer-home-search__brand-sub">好物直达 · 正品保障</span>
      </router-link>
      <div class="buyer-home-search__box">
        <el-select
          v-model="categoryId"
          placeholder="全部分类"
          clearable
          size="large"
          class="buyer-home-search__select"
          data-testid="buyer-category-select"
        >
          <el-option v-for="item in categories" :key="item.id" :label="item.name" :value="item.id" />
        </el-select>
        <el-input
          v-model="keyword"
          placeholder="搜索商品标题或副标题"
          clearable
          size="large"
          class="buyer-home-search__input"
          data-testid="buyer-search-input"
          @keyup.enter="handleSearch"
        />
        <el-button type="primary" size="large" class="buyer-home-search__btn" data-testid="buyer-search-btn" @click="handleSearch">
          搜索
        </el-button>
      </div>
      <div class="buyer-home-search__hot">
        <span class="buyer-home-search__hot-label">热搜：</span>
        <button
          v-for="(word, index) in hotWords"
          :key="word"
          type="button"
          class="buyer-home-search__hot-word"
          :data-testid="`buyer-hot-word-${index}`"
          @click="handleHotWord(word)"
        >
          {{ word }}
        </button>
      </div>
    </section>

    <section class="buyer-hero">
      <aside class="buyer-sidebar tb-card" data-testid="buyer-category-sidebar">
        <div class="buyer-sidebar__title">商品分类</div>
        <button
          type="button"
          class="buyer-sidebar__item"
          :class="{ 'is-active': categoryId === undefined }"
          data-testid="buyer-category-all"
          @click="selectCategory(undefined)"
        >
          <span class="buyer-sidebar__icon">🛍️</span>
          <span>全部分类</span>
        </button>
        <button
          v-for="item in categories"
          :key="item.id"
          type="button"
          class="buyer-sidebar__item"
          :class="{ 'is-active': categoryId === item.id }"
          :data-testid="`buyer-category-item-${item.id}`"
          @click="selectCategory(item.id)"
        >
          <span class="buyer-sidebar__icon">{{ categoryIcons[item.id] ?? '🧩' }}</span>
          <span>{{ item.name }}</span>
        </button>
      </aside>

      <div class="buyer-hero__center">
        <div
          class="buyer-banner"
          data-testid="buyer-banner"
          @mouseenter="stopBannerTimer"
          @mouseleave="startBannerTimer"
        >
          <img
            :src="banners[activeBanner]?.image"
            :alt="banners[activeBanner]?.alt"
            class="buyer-banner__img"
            data-testid="buyer-banner-image"
            @click="handleBannerClick(activeBanner)"
          />
          <div class="buyer-banner__dots">
            <button
              v-for="(banner, index) in banners"
              :key="banner.image"
              type="button"
              class="buyer-banner__dot"
              :class="{ 'is-active': index === activeBanner }"
              :aria-label="`切换到第 ${index + 1} 张`"
              :data-testid="`buyer-banner-dot-${index}`"
              @click="activeBanner = index"
            />
          </div>
        </div>
        <div class="buyer-quick">
          <button
            type="button"
            class="buyer-quick-card buyer-quick-card--hot"
            data-testid="buyer-quick-hot"
            @click="applySort('sales'); scrollToFeed()"
          >
            <span class="buyer-quick-card__icon">🔥</span>
            <span class="buyer-quick-card__text">
              <strong>热销榜单</strong>
              <small>大家都在买</small>
            </span>
          </button>
          <button
            type="button"
            class="buyer-quick-card buyer-quick-card--new"
            data-testid="buyer-quick-new"
            @click="applySort('newest'); scrollToFeed()"
          >
            <span class="buyer-quick-card__icon">✨</span>
            <span class="buyer-quick-card__text">
              <strong>新品首发</strong>
              <small>抢先看新上架</small>
            </span>
          </button>
        </div>
      </div>

      <aside class="buyer-user-card tb-card" data-testid="buyer-user-card">
        <div class="buyer-user-card__head">
          <span class="buyer-user-card__avatar">{{ avatarChar }}</span>
          <template v-if="auth.isAuthenticated && auth.isBuyer">
            <div class="buyer-user-card__meta">
              <div class="buyer-user-card__name">{{ buyerName }}</div>
              <div class="buyer-user-card__phone muted">{{ buyerPhone || '已登录买家' }}</div>
            </div>
          </template>
          <template v-else>
            <div class="buyer-user-card__meta">
              <div class="buyer-user-card__name">你好，请登录</div>
              <div class="buyer-user-card__phone muted">登录后下单更省心</div>
            </div>
          </template>
        </div>
        <template v-if="auth.isAuthenticated && auth.isBuyer">
          <div class="buyer-user-card__links">
            <router-link :to="{ name: 'buyer-orders' }" class="buyer-user-card__link">
              <span class="buyer-user-card__link-icon">📦</span>
              <span>我的订单</span>
            </router-link>
            <router-link :to="{ name: 'buyer-refunds' }" class="buyer-user-card__link">
              <span class="buyer-user-card__link-icon">💰</span>
              <span>我的退款</span>
            </router-link>
            <router-link :to="{ name: 'buyer-profile' }" class="buyer-user-card__link">
              <span class="buyer-user-card__link-icon">👤</span>
              <span>个人中心</span>
            </router-link>
          </div>
        </template>
        <template v-else>
          <p class="buyer-user-card__tip muted">登录后可下单、查看订单与申请退款</p>
          <el-button
            type="primary"
            class="buyer-user-card__login"
            data-testid="buyer-user-login-btn"
            @click="router.push({ name: 'buyer-login' })"
          >
            立即登录
          </el-button>
        </template>
        <div class="buyer-user-card__badge">新人专享 · 领券更优惠</div>
      </aside>
    </section>

    <section ref="feedRef" class="buyer-feed">
      <div class="buyer-feed__header">
        <div class="buyer-feed__title">
          <h2>为你推荐</h2>
          <span class="muted">共 {{ total }} 件好物</span>
        </div>
        <div class="buyer-feed__tabs" data-testid="buyer-sort-tabs">
          <button
            v-for="opt in sortOptions"
            :key="opt.value"
            type="button"
            class="buyer-feed__tab"
            :class="{ 'is-active': sort === opt.value }"
            :data-testid="`buyer-sort-tab-${opt.value}`"
            @click="applySort(opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>
        <el-select
          v-model="sortModel"
          class="buyer-feed__sort-select"
          data-testid="buyer-sort-select"
        >
          <el-option v-for="opt in sortOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
        </el-select>
      </div>

      <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" show-icon class="buyer-alert" />

      <div v-if="loading && products.length === 0" class="product-grid buyer-feed__grid" data-testid="buyer-products-loading">
        <div v-for="n in 8" :key="n" class="buyer-skeleton-card">
          <div class="buyer-skeleton-card__cover" />
          <div class="buyer-skeleton-card__body">
            <span />
            <span />
            <span />
          </div>
        </div>
      </div>
      <el-empty v-else-if="!loading && products.length === 0" description="暂无商品" data-testid="buyer-products-empty" />
      <div v-else v-loading="loading" class="product-grid buyer-feed__grid">
        <div
          v-for="item in products"
          :key="item.id"
          class="product-card tb-card"
          :data-testid="`buyer-product-card-${item.id}`"
          @click="goDetail(item.id)"
        >
          <div class="product-card__cover">
            <img
              :src="coverSrc(item)"
              :alt="item.title"
              data-testid="buyer-product-cover"
              @load="onCoverLoad(item)"
              @error="onCoverError(item)"
            />
            <span v-if="item.soldOut" class="product-card__sold-out">已售罄</span>
            <span v-else-if="(item.sales ?? 0) >= 500" class="product-card__badge">热销</span>
          </div>
          <div class="product-card__body">
            <div class="product-card__title" :title="item.title">{{ item.title }}</div>
            <div class="product-card__subtitle muted">{{ item.subtitle }}</div>
            <div class="product-card__bottom">
              <span class="product-card__price">{{ formatPrice(item.priceCents) }}</span>
              <span class="product-card__sales muted">{{ item.sales ?? 0 }} 人已购</span>
            </div>
          </div>
        </div>
      </div>

      <div v-if="total > PAGE_SIZE" class="pagination-wrap">
        <el-pagination
          :current-page="page"
          :page-size="PAGE_SIZE"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="handlePageChange"
        />
      </div>
    </section>
  </div>
</template>
