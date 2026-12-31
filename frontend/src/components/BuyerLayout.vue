<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/store/auth'

const router = useRouter()
const auth = useAuthStore()

const buyerName = computed(() => (auth.isBuyer && auth.user ? auth.user.nickname : ''))

async function handleLogout() {
  auth.logout()
  ElMessage.success('已退出登录')
  await router.push({ name: 'buyer-home' })
}
</script>

<template>
  <div class="buyer-shell">
    <header class="buyer-header">
      <div class="buyer-header__inner">
        <router-link :to="{ name: 'buyer-home' }" class="buyer-logo" data-testid="buyer-logo">
          小樊电商
        </router-link>
        <nav class="buyer-nav">
          <router-link :to="{ name: 'buyer-home' }" class="buyer-nav__link" data-testid="buyer-nav-home">
            首页
          </router-link>
          <router-link :to="{ name: 'buyer-orders' }" class="buyer-nav__link" data-testid="buyer-nav-orders">
            我的订单
          </router-link>
          <router-link :to="{ name: 'buyer-refunds' }" class="buyer-nav__link" data-testid="buyer-nav-refunds">
            我的退款
          </router-link>
          <router-link :to="{ name: 'buyer-reviews' }" class="buyer-nav__link" data-testid="buyer-nav-reviews">
            我的评价
          </router-link>
          <router-link :to="{ name: 'buyer-profile' }" class="buyer-nav__link" data-testid="buyer-nav-profile">
            个人中心
          </router-link>
        </nav>
        <div class="buyer-header__user">
          <template v-if="auth.isAuthenticated && auth.isBuyer">
            <span class="buyer-header__name" data-testid="buyer-header-name">{{ buyerName }}</span>
            <el-button size="small" data-testid="buyer-logout-btn" @click="handleLogout">退出登录</el-button>
          </template>
          <el-button
            v-else-if="!auth.isAuthenticated"
            type="primary"
            size="small"
            data-testid="buyer-login-entry"
            @click="router.push({ name: 'buyer-login' })"
          >
            登录
          </el-button>
        </div>
      </div>
    </header>
    <main class="buyer-main">
      <router-view />
    </main>
    <footer class="buyer-footer">小樊电商平台 · 买家购物端</footer>
  </div>
</template>
