import axios, { AxiosError } from 'axios'
import type { ApiError } from '@/types'

export const TOKEN_STORAGE_KEY = 'mall_token'

const WRITE_METHODS = new Set(['post', 'put', 'patch', 'delete'])

export interface ApiRequestError extends Error {
  code?: string
  status?: number
  fieldErrors?: Record<string, string>
}

export function generateIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `idem-${crypto.randomUUID()}`
  }
  return `idem-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`
}

const http = axios.create({
  baseURL: '/api',
  timeout: 10000,
})

http.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_STORAGE_KEY)
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`)
  }
  const method = (config.method ?? 'get').toLowerCase()
  const url = config.url ?? ''
  const isAuthRequest = url.startsWith('/auth/')
  // 所有写接口自动携带幂等键；同一请求配置重试时复用已有键
  if (WRITE_METHODS.has(method) && !isAuthRequest) {
    const existing = config.headers.get('Idempotency-Key')
    if (!existing) {
      config.headers.set('Idempotency-Key', generateIdempotencyKey())
    }
  }
  return config
})

http.interceptors.response.use(
  (response) => response,
  (error: AxiosError<ApiError>) => {
    const requestUrl = error.config?.url ?? ''
    const isAuthRequest = requestUrl.startsWith('/auth/')
    if (error.response?.status === 401 && !isAuthRequest) {
      localStorage.removeItem(TOKEN_STORAGE_KEY)
      const current = window.location.pathname + window.location.search
      if (!window.location.pathname.startsWith('/login')) {
        window.location.href = `/login?redirect=${encodeURIComponent(current)}`
      }
    }
    const data = error.response?.data as unknown as
      | { error?: { code?: string; message?: string; fieldErrors?: Record<string, string> }; message?: string }
      | undefined
    const message = data?.error?.message || data?.message || error.message || '网络请求失败'
    const apiError = new Error(message) as ApiRequestError
    apiError.code = data?.error?.code
    apiError.status = error.response?.status
    apiError.fieldErrors = data?.error?.fieldErrors
    return Promise.reject(apiError)
  },
)

export default http
