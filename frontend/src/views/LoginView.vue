<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { useAuthStore } from '@/store/auth'
import { authErrorMessage, resolveRedirect } from '@/utils/auth'
import type { ApiRequestError } from '@/api/http'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const formRef = ref<FormInstance>()
const form = reactive({
  username: '',
  password: '',
})
const submitting = ref(false)
const serverError = ref('')
const serverErrors = reactive({
  username: '',
  password: '',
})

const rules: FormRules = {
  username: [
    {
      validator: (_rule, value, callback) => {
        if (typeof value !== 'string' || !value.trim()) {
          callback(new Error('请输入运营账号'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  password: [
    {
      validator: (_rule, value, callback) => {
        if (typeof value !== 'string' || value.length === 0) {
          callback(new Error('请输入密码'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
}

const expiredNotice = computed(() => route.query.reason === 'expired')

watch(
  () => form.username,
  () => {
    serverErrors.username = ''
    serverError.value = ''
  },
)

watch(
  () => form.password,
  () => {
    serverErrors.password = ''
    serverError.value = ''
  },
)

function clearServerErrors() {
  serverError.value = ''
  serverErrors.username = ''
  serverErrors.password = ''
}

async function handleSubmit() {
  if (submitting.value) {
    return
  }
  const instance = formRef.value
  if (instance) {
    const valid = await instance.validate().catch(() => false)
    if (!valid) {
      return
    }
  }
  const username = form.username.trim()
  if (!username || form.password.length === 0) {
    return
  }
  submitting.value = true
  clearServerErrors()
  try {
    await auth.login({ username, password: form.password })
    ElMessage.success('登录成功')
    await router.replace(resolveRedirect(route.query.redirect))
  } catch (error) {
    const apiError = error as ApiRequestError
    serverError.value = authErrorMessage(apiError)
    if (apiError.fieldErrors?.username) {
      serverErrors.username = apiError.fieldErrors.username
    }
    if (apiError.fieldErrors?.password) {
      serverErrors.password = apiError.fieldErrors.password
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="auth-page">
    <div class="auth-card">
      <h1 class="auth-card__title">运营后台登录</h1>
      <p class="auth-card__subtitle">仅平台运营账号可登录，买家请使用微信小程序</p>

      <el-alert
        v-if="expiredNotice"
        class="auth-card__alert"
        type="warning"
        :closable="false"
        show-icon
        title="登录已过期，请重新登录"
        data-testid="login-expired-notice"
      />
      <el-alert
        v-if="serverError"
        class="auth-card__alert"
        type="error"
        :closable="false"
        show-icon
        :title="serverError"
        data-testid="login-error"
      />

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent="handleSubmit">
        <el-form-item label="运营账号" prop="username" :error="serverErrors.username || undefined">
          <el-input
            v-model="form.username"
            placeholder="请输入运营账号"
            size="large"
            autocomplete="username"
            data-testid="login-username"
            @keyup.enter="handleSubmit"
          />
        </el-form-item>
        <el-form-item label="密码" prop="password" :error="serverErrors.password || undefined">
          <el-input
            v-model="form.password"
            type="password"
            size="large"
            placeholder="请输入密码"
            show-password
            autocomplete="current-password"
            data-testid="login-password"
            @keyup.enter="handleSubmit"
          />
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            size="large"
            :loading="submitting"
            :disabled="submitting"
            native-type="submit"
            data-testid="login-submit"
          >
            登录
          </el-button>
        </el-form-item>
      </el-form>

      <div class="auth-card__hint">
        演示运营账号：<b>admin / admin123</b>
      </div>
    </div>
  </div>
</template>
