import { createRouter, createWebHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/store/auth'
import { setUnauthorizedHandler } from '@/api/http'

function isLoginPath(path: string): boolean {
  return path === '/login' || path.startsWith('/login?') || path.startsWith('/login/')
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
      path: '/:pathMatch(.*)*',
      redirect: '/admin',
    },
  ],
  scrollBehavior: () => ({ top: 0 }),
})

// 非登录接口返回 401：清理本地会话并跳转登录页（携带原路径与过期原因）
setUnauthorizedHandler((currentPath) => {
  const auth = useAuthStore()
  auth.logout()
  if (router.currentRoute.value.name === 'login') {
    return
  }
  void router.replace({
    name: 'login',
    query: buildLoginQuery(currentPath, 'expired'),
  })
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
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
