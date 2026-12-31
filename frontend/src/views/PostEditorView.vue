<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { createPost } from '@/api/posts'
import type { ApiRequestError } from '@/api/http'
import MarkdownEditor from '@/components/MarkdownEditor.vue'

const TITLE_MAX = 200
const CONTENT_MAX = 100_000
const COVER_MAX = 500
const TAGS_MAX = 20
const TAG_MAX = 50

const router = useRouter()

const submitting = ref(false)
const errorText = ref('')
const form = reactive({
  title: '',
  content: '',
  coverImage: '',
  tags: [] as string[],
})
const fieldErrors = reactive({
  title: '',
  content: '',
  coverImage: '',
  tags: '',
})

watch(
  () => form.title,
  () => {
    fieldErrors.title = ''
    errorText.value = ''
  },
)
watch(
  () => form.content,
  () => {
    fieldErrors.content = ''
    errorText.value = ''
  },
)
watch(
  () => form.coverImage,
  () => {
    fieldErrors.coverImage = ''
    errorText.value = ''
  },
)
watch(
  () => form.tags,
  () => {
    fieldErrors.tags = ''
    errorText.value = ''
  },
  { deep: true },
)

function normalizeTags(): string[] {
  return form.tags.map((tag) => tag.trim()).filter((tag) => tag.length > 0)
}

function validate(): boolean {
  fieldErrors.title = ''
  fieldErrors.content = ''
  fieldErrors.coverImage = ''
  fieldErrors.tags = ''
  errorText.value = ''
  let ok = true

  const title = form.title.trim()
  if (!title) {
    fieldErrors.title = '请输入文章标题'
    ok = false
  } else if (title.length > TITLE_MAX) {
    fieldErrors.title = `标题不能超过 ${TITLE_MAX} 个字符`
    ok = false
  }

  if (!form.content.trim()) {
    fieldErrors.content = '请输入 Markdown 正文'
    ok = false
  } else if (form.content.length > CONTENT_MAX) {
    fieldErrors.content = `正文不能超过 ${CONTENT_MAX} 个字符`
    ok = false
  }

  const cover = form.coverImage.trim()
  if (cover && (!cover.startsWith('https://') || cover.length > COVER_MAX)) {
    fieldErrors.coverImage = `封面图地址需为 https:// 开头的有效地址（不超过 ${COVER_MAX} 个字符）`
    ok = false
  }

  const tags = normalizeTags()
  if (tags.length > TAGS_MAX) {
    fieldErrors.tags = `标签最多 ${TAGS_MAX} 个`
    ok = false
  } else if (tags.some((tag) => tag.length > TAG_MAX)) {
    fieldErrors.tags = `每个标签不能超过 ${TAG_MAX} 个字符`
    ok = false
  }
  return ok
}

async function handleSubmit() {
  if (submitting.value || !validate()) {
    return
  }
  submitting.value = true
  try {
    const created = await createPost({
      title: form.title.trim(),
      content: form.content,
      coverImage: form.coverImage.trim() || null,
      tags: normalizeTags(),
      status: 'published',
    })
    ElMessage.success('文章已发布')
    await router.push({ name: 'post-detail', params: { id: created.id } })
  } catch (error) {
    const apiError = error as Partial<ApiRequestError>
    errorText.value = apiError.message || '发布文章失败'
    const fields = apiError.fieldErrors ?? {}
    if (typeof fields.title === 'string') fieldErrors.title = fields.title
    if (typeof fields.content === 'string') fieldErrors.content = fields.content
    if (typeof fields.coverImage === 'string') fieldErrors.coverImage = fields.coverImage
    if (typeof fields.tags === 'string') fieldErrors.tags = fields.tags
  } finally {
    submitting.value = false
  }
}

function handleCancel() {
  void router.push({ name: 'posts' })
}
</script>

<template>
  <div class="post-editor">
    <div class="page-header">
      <h1 class="page-title">写文章</h1>
      <el-button @click="handleCancel">返回文章列表</el-button>
    </div>
    <el-form class="tb-card post-editor__form" label-position="top" @submit.prevent="handleSubmit">
      <el-form-item label="标题" :error="fieldErrors.title" required>
        <el-input
          v-model="form.title"
          maxlength="200"
          show-word-limit
          placeholder="请输入文章标题"
          clearable
          data-testid="post-title-input"
        />
      </el-form-item>
      <el-form-item label="封面图 URL（选填，需 https:// 开头）" :error="fieldErrors.coverImage">
        <el-input
          v-model="form.coverImage"
          type="url"
          placeholder="https://example.com/cover.png"
          clearable
          data-testid="post-cover-input"
        />
      </el-form-item>
      <el-form-item label="标签（选填，输入后按回车添加，最多 20 个）" :error="fieldErrors.tags">
        <el-input-tag
          v-model="form.tags"
          :max="20"
          clearable
          placeholder="输入标签后按回车"
          data-testid="post-tags-input"
        />
      </el-form-item>
      <el-form-item label="Markdown 正文" :error="fieldErrors.content" required>
        <MarkdownEditor v-model="form.content" />
      </el-form-item>
      <el-alert
        v-if="errorText"
        class="post-editor__alert"
        type="error"
        :title="errorText"
        show-icon
        :closable="false"
      />
      <div class="post-editor__actions">
        <el-button
          type="primary"
          native-type="submit"
          :loading="submitting"
          data-testid="post-submit-btn"
        >
          发布文章
        </el-button>
        <el-button :disabled="submitting" @click="handleCancel">取消</el-button>
      </div>
    </el-form>
  </div>
</template>

<style scoped>
.post-editor__form {
  max-width: 960px;
}

.post-editor__alert {
  margin-bottom: 12px;
}

.post-editor__actions {
  display: flex;
  gap: 12px;
}
</style>
