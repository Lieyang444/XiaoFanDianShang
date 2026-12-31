<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { MdPreview } from 'md-editor-v3'
import { fetchPost } from '@/api/posts'
import type { ApiRequestError } from '@/api/http'
import type { Post } from '@/types'
import { formatDateTime } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const baseTitle = document.title

const loading = ref(false)
const notFound = ref(false)
const errorText = ref('')
const post = ref<Post | null>(null)

const postId = computed(() => String(route.params.id))
const coverUrl = computed(() => {
  const value = post.value?.coverImage
  return value && value.startsWith('https://') ? value : null
})

async function load() {
  loading.value = true
  notFound.value = false
  errorText.value = ''
  post.value = null
  try {
    post.value = await fetchPost(postId.value)
    document.title = post.value.title
  } catch (error) {
    const apiError = error as Partial<ApiRequestError>
    document.title = baseTitle
    if (apiError.status === 404) {
      notFound.value = true
    } else {
      errorText.value = apiError.message || '加载文章详情失败'
    }
  } finally {
    loading.value = false
  }
}

function backToList() {
  void router.push({ name: 'posts' })
}

onMounted(() => {
  void load()
})

watch(postId, () => {
  void load()
})

onBeforeUnmount(() => {
  document.title = baseTitle
})
</script>

<template>
  <div class="post-detail">
    <p class="post-detail__back">
      <router-link to="/posts">← 返回文章列表</router-link>
    </p>
    <div v-loading="loading" class="post-detail__body">
      <el-alert
        v-if="errorText"
        type="error"
        :title="errorText"
        show-icon
        :closable="false"
      >
        <el-button size="small" @click="load">重试</el-button>
      </el-alert>
      <el-empty v-else-if="notFound" description="文章不存在">
        <el-button type="primary" @click="backToList">返回文章列表</el-button>
      </el-empty>
      <article v-else-if="post" class="tb-card post-detail__article">
        <h1 class="post-detail__title">{{ post.title }}</h1>
        <p class="post-detail__meta muted">
          {{ formatDateTime(post.createdAt) }} · 作者 ID {{ post.authorId }}
        </p>
        <img v-if="coverUrl" :src="coverUrl" alt="" class="post-detail__cover" />
        <div v-if="post.tags.length > 0" class="post-detail__tags">
          <el-tag v-for="tag in post.tags" :key="tag" size="small" effect="plain">{{ tag }}</el-tag>
        </div>
        <div class="post-detail__content">
          <MdPreview :model-value="post.content" language="zh-CN" preview-theme="github" />
        </div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.post-detail__back {
  margin: 0 0 12px;
  font-size: 14px;
}

.post-detail__back a {
  color: var(--tb-orange);
}

.post-detail__body {
  min-height: 160px;
}

.post-detail__article {
  padding: 24px;
}

.post-detail__title {
  margin: 0 0 8px;
  font-size: 24px;
  line-height: 1.4;
}

.post-detail__meta {
  margin: 0 0 16px;
  font-size: 13px;
}

.post-detail__cover {
  display: block;
  max-width: 100%;
  max-height: 360px;
  margin-bottom: 16px;
  border-radius: 8px;
  object-fit: cover;
}

.post-detail__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 16px;
}

.post-detail__content {
  border-top: 1px solid var(--tb-border);
  padding-top: 16px;
}
</style>
