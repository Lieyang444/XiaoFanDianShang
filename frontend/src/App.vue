<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/store/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const isBuyerArea = computed(() => route.path === '/buyer' || route.path.startsWith('/buyer/'))
const showHeader = computed(() => route.name !== 'login' && !isBuyerArea.value)
const showFooter = computed(() => !isBuyerArea.value)
const showAdminNav = computed(() => auth.isAuthenticated && auth.isAdmin)

async function handleLogout() {
  auth.logout()
  ElMessage.success('已退出登录')
  await router.replace({ name: 'login' })
}

function goLogin() {
  void router.push({
    name: 'login',
    query: route.path.startsWith('/posts') ? { redirect: route.fullPath } : {},
  })
}
</script>

<template>
  <div class="app-shell">
    <header v-if="showHeader" class="admin-header">
      <div class="admin-header__left">
        <div class="admin-header__brand">
          <span class="admin-header__logo">小樊电商</span>
          <span class="admin-header__sub">运营管理后台</span>
        </div>
        <nav class="admin-header__nav">
          <router-link :to="{ name: 'posts' }" class="admin-header__nav-link" data-testid="nav-posts">
            文章
          </router-link>
          <router-link
            v-if="showAdminNav"
            :to="{ name: 'admin' }"
            class="admin-header__nav-link"
            data-testid="nav-admin"
          >
            后台
          </router-link>
        </nav>
      </div>
      <div class="admin-header__user">
        <template v-if="auth.isAuthenticated">
          <span v-if="auth.user" data-testid="header-user">{{ auth.user.nickname }}（{{ auth.user.username }}）</span>
          <el-button size="small" data-testid="logout-btn" @click="handleLogout">退出登录</el-button>
        </template>
        <el-button v-else type="primary" size="small" data-testid="login-entry-btn" @click="goLogin">
          运营登录
        </el-button>
      </div>
    </header>
    <main class="app-main" :class="{ 'app-main--buyer': isBuyerArea }">
      <router-view />
    </main>
    <footer v-if="showFooter" class="app-footer">
      小樊电商平台 · 运营管理后台
    </footer>
  </div>
</template>
