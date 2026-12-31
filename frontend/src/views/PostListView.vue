<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { fetchPosts } from '@/api/posts'
import type { ApiRequestError } from '@/api/http'
import type { Post } from '@/types'
import { formatDateTime } from '@/utils/format'

const PAGE_SIZE = 20
const router = useRouter()

const loading = ref(false)
const errorText = ref('')
const posts = ref<Post[]>([])
const total = ref(0)
const page = ref(1)

function safeCover(url: string | null): string | null {
  return url && url.startsWith('https://') ? url : null
}

async function load() {
  loading.value = true
  errorText.value = ''
  try {
    const data = await fetchPosts(page.value, PAGE_SIZE)
    if (data.items.length === 0 && page.value > 1 && data.total > 0) {
      page.value = Math.max(1, Math.ceil(data.total / PAGE_SIZE))
      await load()
      return
    }
    posts.value = data.items
    total.value = data.total
  } catch (error) {
    const apiError = error as Partial<ApiRequestError>
    errorText.value = apiError.message || '加载文章列表失败'
  } finally {
    loading.value = false
  }
}

function handlePageChange(next: number) {
  page.value = next
  void load()
}

function openCreate() {
  void router.push({ name: 'post-create' })
}

onMounted(() => {
  void load()
})
</script>

<template>
  <div>
    <div class="page-header">
      <h1 class="page-title">文章列表</h1>
      <el-button type="primary" data-testid="post-create-btn" @click="openCreate">写文章</el-button>
    </div>
    <el-alert
      v-if="errorText"
      class="post-alert"
      type="error"
      :title="errorText"
      show-icon
      :closable="false"
    >
      <el-button size="small" @click="load">重试</el-button>
    </el-alert>
    <div v-loading="loading" class="post-list">
      <el-empty
        v-if="!loading && !errorText && posts.length === 0"
        description="暂无文章"
      />
      <article v-for="post in posts" :key="post.id" class="tb-card post-card">
        <img
          v-if="safeCover(post.coverImage)"
          :src="safeCover(post.coverImage)!"
          alt=""
          class="post-card__cover"
        />
        <div class="post-card__body">
          <h2 class="post-card__title">
            <router-link :to="{ name: 'post-detail', params: { id: post.id } }">
              {{ post.title }}
            </router-link>
          </h2>
          <p class="post-card__meta muted">{{ formatDateTime(post.createdAt) }}</p>
          <div v-if="post.tags.length > 0" class="post-card__tags">
            <el-tag v-for="tag in post.tags" :key="tag" size="small" effect="plain">{{ tag }}</el-tag>
          </div>
        </div>
      </article>
    </div>
    <div v-if="total > PAGE_SIZE" class="pagination-wrap">
      <el-pagination
        background
        layout="prev, pager, next, total"
        :total="total"
        :page-size="PAGE_SIZE"
        :current-page="page"
        @current-change="handlePageChange"
      />
    </div>
  </div>
</template>

<style scoped>
.post-alert {
  margin-bottom: 12px;
}

.post-list {
  display: grid;
  gap: 12px;
  min-height: 120px;
}

.post-card {
  display: flex;
  gap: 16px;
  align-items: flex-start;
}

.post-card__cover {
  width: 160px;
  height: 104px;
  flex: none;
  object-fit: cover;
  border-radius: 6px;
  background: var(--tb-bg);
}

.post-card__body {
  min-width: 0;
  flex: 1;
  display: grid;
  gap: 8px;
}

.post-card__title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  line-height: 1.5;
}

.post-card__title a {
  color: var(--tb-text);
}

.post-card__title a:hover {
  color: var(--tb-orange);
}

.post-card__meta {
  margin: 0;
  font-size: 13px;
}

.post-card__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

@media (max-width: 768px) {
  .post-card {
    flex-direction: column;
  }

  .post-card__cover {
    width: 100%;
    height: 160px;
  }
}
</style>
