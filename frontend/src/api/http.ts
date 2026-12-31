import axios, { AxiosError } from 'axios'
import type { ApiError, ApiResponse } from '@/types'

export const TOKEN_STORAGE_KEY = 'mall_token'
export const USER_STORAGE_KEY = 'mall_user'

declare module 'axios' {
  export interface AxiosRequestConfig {
    /** 为 true 时 401 仅清理本地会话，不触发全局跳转（供路由守卫统一处理） */
    skipAuthHandler?: boolean
  }
}

const WRITE_METHODS = new Set(['post', 'put', 'patch', 'delete'])

export interface ApiRequestError extends Error {
  code?: string
  status?: number
  fieldErrors?: Record<string, string>
}

type UnauthorizedHandler = (currentPath: string) => void

let unauthorizedHandler: UnauthorizedHandler | null = null

export function setUnauthorizedHandler(handler: UnauthorizedHandler | null) {
  unauthorizedHandler = handler
}

export function clearStoredSession() {
  localStorage.removeItem(TOKEN_STORAGE_KEY)
  localStorage.removeItem(USER_STORAGE_KEY)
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
    const status = error.response?.status
    const isNetworkError = !error.response
    if (status === 401 && !isAuthRequest) {
      clearStoredSession()
      if (!error.config?.skipAuthHandler) {
        const current = window.location.pathname + window.location.search
        if (unauthorizedHandler) {
          unauthorizedHandler(current)
        } else if (window.location.pathname.startsWith('/buyer')) {
          window.location.href = `/buyer/login?redirect=${encodeURIComponent(current)}`
        } else if (!window.location.pathname.startsWith('/login')) {
          window.location.href = `/login?redirect=${encodeURIComponent(current)}&reason=expired`
        }
      }
    }
    const data = error.response?.data as unknown as
      | { error?: { code?: string; message?: string; fieldErrors?: Record<string, string> }; message?: string }
      | undefined
    const message = isNetworkError
      ? '网络异常，请稍后重试'
      : data?.error?.message || data?.message || error.message || '请求失败'
    const apiError = new Error(message) as ApiRequestError
    apiError.code =
      data?.error?.code ?? (isNetworkError ? 'NETWORK_ERROR' : status === 401 && !isAuthRequest ? 'UNAUTHENTICATED' : undefined)
    apiError.status = status
    apiError.fieldErrors = data?.error?.fieldErrors
    return Promise.reject(apiError)
  },
)

/**
 * 解析后端成功封套 { code, message, data }：code 非 OK 或结构缺失时抛出错误，
 * 业务调用方只拿 data；HTTP 错误仍由上方响应拦截器统一转换为 ApiRequestError。
 */
export function parseResponse<T>(body: ApiResponse<T>): T {
  if (!body || typeof body !== 'object' || body.code !== 'OK') {
    throw new Error(body?.message || '请求失败')
  }
  return body.data
}

export default http
