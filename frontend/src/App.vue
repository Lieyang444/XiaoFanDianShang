<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/store/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const showHeader = computed(() => route.name !== 'login' && auth.isAuthenticated)

async function handleLogout() {
  auth.logout()
  ElMessage.success('已退出登录')
  await router.replace({ name: 'login' })
}
</script>

<template>
  <div class="app-shell">
    <header v-if="showHeader" class="admin-header">
      <div class="admin-header__brand">
        <span class="admin-header__logo">小樊电商</span>
        <span class="admin-header__sub">运营管理后台</span>
      </div>
      <div class="admin-header__user">
        <span v-if="auth.user" data-testid="header-user">{{ auth.user.nickname }}（{{ auth.user.username }}）</span>
        <el-button size="small" data-testid="logout-btn" @click="handleLogout">退出登录</el-button>
      </div>
    </header>
    <main class="app-main">
      <router-view />
    </main>
    <footer class="app-footer">
      小樊电商平台 · 运营管理后台
    </footer>
  </div>
</template>
