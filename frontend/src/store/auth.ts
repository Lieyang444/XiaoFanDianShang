import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as authApi from '@/api/auth'
import { TOKEN_STORAGE_KEY, USER_STORAGE_KEY, clearStoredSession } from '@/api/http'
import type { User } from '@/types'

function readStoredUser(): User | null {
  try {
    const raw = localStorage.getItem(USER_STORAGE_KEY)
    return raw ? (JSON.parse(raw) as User) : null
  } catch {
    return null
  }
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(localStorage.getItem(TOKEN_STORAGE_KEY))
  const user = ref<User | null>(readStoredUser())
  const sessionVerified = ref(false)

  const isAuthenticated = computed(() => Boolean(token.value))
  const isAdmin = computed(() => user.value?.role === 'ADMIN')
  const isBuyer = computed(() => user.value?.role === 'BUYER')

  function persist(newToken: string, newUser: User) {
    token.value = newToken
    user.value = newUser
    sessionVerified.value = true
    localStorage.setItem(TOKEN_STORAGE_KEY, newToken)
    localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(newUser))
  }

  function setUser(newUser: User) {
    user.value = newUser
    localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(newUser))
  }

  async function login(payload: authApi.LoginPayload) {
    const data = await authApi.login(payload)
    persist(data.token, data.user)
  }

  async function loginWithPhone(payload: authApi.PhoneLoginPayload) {
    const data = await authApi.phoneLogin(payload)
    persist(data.token, data.user)
  }

  /**
   * 校验当前本地 token 并对齐后端用户资料：同一页面生命周期内首次需要认证时调用一次。
   * 校验失败（401/过期/锁定/注销/网络异常）会清理本地会话并返回 false。
   */
  async function ensureSession(): Promise<boolean> {
    if (!token.value) {
      return false
    }
    if (sessionVerified.value && user.value) {
      return true
    }
    try {
      const profile = await authApi.fetchMe()
      setUser(profile)
      sessionVerified.value = true
      return true
    } catch {
      logout()
      return false
    }
  }

  async function refreshProfile() {
    if (!token.value) return
    await ensureSession()
  }

  function logout() {
    token.value = null
    user.value = null
    sessionVerified.value = false
    clearStoredSession()
  }

  return {
    token,
    user,
    isAuthenticated,
    isAdmin,
    isBuyer,
    login,
    loginWithPhone,
    ensureSession,
    refreshProfile,
    logout,
    setUser,
  }
})
