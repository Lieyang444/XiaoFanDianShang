<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/store/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const form = reactive({
  username: '',
  password: '',
})
const submitting = ref(false)

async function handleSubmit() {
  if (!form.username.trim() || !form.password) {
    ElMessage.warning('请输入运营账号和密码')
    return
  }
  submitting.value = true
  try {
    await auth.login({ username: form.username.trim(), password: form.password })
    ElMessage.success('登录成功')
    const redirect = typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/')
      ? route.query.redirect
      : '/admin'
    await router.replace(redirect)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '登录失败')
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

      <el-form :model="form" label-position="top" @submit.prevent="handleSubmit">
        <el-form-item label="运营账号">
          <el-input
            v-model="form.username"
            placeholder="请输入运营账号"
            size="large"
            autocomplete="username"
            data-testid="login-username"
          />
        </el-form-item>
        <el-form-item label="密码">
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
