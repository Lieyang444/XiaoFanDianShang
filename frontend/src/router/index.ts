import { createRouter, createWebHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/store/auth'
import { setUnauthorizedHandler } from '@/api/http'

function isLoginPath(path: string): boolean {
  return path === '/login' || path.startsWith('/login?') || path.startsWith('/login/')
}

function isBuyerLoginPath(path: string): boolean {
  return path === '/buyer/login' || path.startsWith('/buyer/login?') || path.startsWith('/buyer/login/')
}

function isBuyerPath(path: string): boolean {
  return path === '/buyer' || path.startsWith('/buyer/')
}

function buildLoginQuery(redirectPath: string, reason?: string): Record<string, string> {
  const query: Record<string, string> = {}
  if (redirectPath && !isLoginPath(redirectPath)) {
    query.redirect = redirectPath
  }
  if (reason) {
    query.reason = reason
  }
  return query
}

function buildBuyerLoginQuery(redirectPath: string): Record<string, string> {
  const query: Record<string, string> = {}
  if (redirectPath && !isBuyerLoginPath(redirectPath)) {
    query.redirect = redirectPath
  }
  return query
}

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      redirect: '/admin',
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { guestOnly: true },
    },
    {
      path: '/admin',
      name: 'admin',
      component: () => import('@/views/AdminView.vue'),
      meta: { requiresAuth: true, requiresAdmin: true },
    },
    {
      path: '/buyer/login',
      name: 'buyer-login',
      component: () => import('@/views/buyer/BuyerLoginView.vue'),
      meta: { buyerGuestOnly: true },
    },
    {
      path: '/buyer',
      component: () => import('@/components/BuyerLayout.vue'),
      children: [
        {
          path: '',
          name: 'buyer-home',
          component: () => import('@/views/buyer/BuyerHomeView.vue'),
        },
        {
          path: 'products/:id',
          name: 'buyer-product',
          component: () => import('@/views/buyer/BuyerProductView.vue'),
        },
        {
          path: 'checkout',
          name: 'buyer-checkout',
          component: () => import('@/views/buyer/BuyerCheckoutView.vue'),
          meta: { requiresBuyer: true },
        },
        {
          path: 'pay/:orderNo',
          name: 'buyer-pay',
          component: () => import('@/views/buyer/BuyerPayView.vue'),
          meta: { requiresBuyer: true },
        },
        {
          path: 'orders',
          name: 'buyer-orders',
          component: () => import('@/views/buyer/BuyerOrdersView.vue'),
          meta: { requiresBuyer: true },
        },
        {
          path: 'orders/:orderNo',
          name: 'buyer-order-detail',
          component: () => import('@/views/buyer/BuyerOrderDetailView.vue'),
          meta: { requiresBuyer: true },
        },
        {
          path: 'refunds',
          name: 'buyer-refunds',
          component: () => import('@/views/buyer/BuyerRefundsView.vue'),
          meta: { requiresBuyer: true },
        },
        {
          path: 'reviews',
          name: 'buyer-reviews',
          component: () => import('@/views/buyer/BuyerReviewsView.vue'),
          meta: { requiresBuyer: true },
        },
        {
          path: 'profile',
          name: 'buyer-profile',
          component: () => import('@/views/buyer/BuyerProfileView.vue'),
          meta: { requiresBuyer: true },
        },
      ],
    },
    {
      path: '/posts',
      name: 'posts',
      component: () => import('@/views/PostListView.vue'),
    },
    {
      path: '/posts/create',
      name: 'post-create',
      component: () => import('@/views/PostEditorView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/posts/:id',
      name: 'post-detail',
      component: () => import('@/views/PostDetailView.vue'),
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/admin',
    },
  ],
  scrollBehavior: () => ({ top: 0 }),
})

// 非登录接口返回 401：清理本地会话并跳转对应登录页（买家端与运营端分流）
setUnauthorizedHandler((currentPath) => {
  const auth = useAuthStore()
  auth.logout()
  if (router.currentRoute.value.name === 'login' || router.currentRoute.value.name === 'buyer-login') {
    return
  }
  if (isBuyerPath(currentPath)) {
    void router.replace({
      name: 'buyer-login',
      query: buildBuyerLoginQuery(currentPath),
    })
    return
  }
  void router.replace({
    name: 'login',
    query: buildLoginQuery(currentPath, 'expired'),
  })
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()

  // 买家端路由树：独立于运营后台守卫
  if (isBuyerPath(to.path)) {
    if (auth.isAuthenticated && auth.isAdmin) {
      return { name: 'admin' }
    }
    if (to.meta.buyerGuestOnly) {
      if (auth.isAuthenticated) {
        const valid = await auth.ensureSession()
        if (valid && auth.isBuyer) {
          return { name: 'buyer-home' }
        }
      }
      return true
    }
    if (to.meta.requiresBuyer) {
      if (!auth.isAuthenticated) {
        return { name: 'buyer-login', query: buildBuyerLoginQuery(to.fullPath) }
      }
      const valid = await auth.ensureSession()
      if (!valid) {
        return { name: 'buyer-login', query: buildBuyerLoginQuery(to.fullPath) }
      }
      if (!auth.isBuyer) {
        return { name: 'admin' }
      }
    }
    return true
  }

  if (to.meta.requiresAuth) {
    if (!auth.isAuthenticated) {
      return { name: 'login', query: buildLoginQuery(to.fullPath) }
    }
    const valid = await auth.ensureSession()
    if (!valid) {
      return { name: 'login', query: buildLoginQuery(to.fullPath, 'expired') }
    }
    if (!auth.isAdmin) {
      auth.logout()
      ElMessage.warning('仅运营账号可访问管理后台')
      return { name: 'login' }
    }
  }
  if (to.meta.guestOnly && auth.isAuthenticated && auth.isAdmin) {
    return { name: 'admin' }
  }
  return true
})

export default router
