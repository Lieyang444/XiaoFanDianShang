import type { ApiRequestError } from '@/api/http'

const DEFAULT_REDIRECT = '/admin'

function isLoginPath(path: string): boolean {
  return path === '/login' || path.startsWith('/login?') || path.startsWith('/login/')
}

/**
 * 登录后跳转目标只允许站内安全路径：必须以单个 / 开头，拒绝 //host、外部 URL 与登录页自身。
 */
export function resolveRedirect(raw: unknown): string {
  if (typeof raw !== 'string') {
    return DEFAULT_REDIRECT
  }
  const value = raw.trim()
  if (!value || !value.startsWith('/') || value.startsWith('//') || isLoginPath(value)) {
    return DEFAULT_REDIRECT
  }
  return value
}

/**
 * 登录失败错误码到中文文案的统一映射。
 */
export function authErrorMessage(error: unknown): string {
  const apiError = (error ?? {}) as Partial<ApiRequestError>
  switch (apiError.code) {
    case 'INVALID_CREDENTIALS':
      return '用户名或密码错误'
    case 'FORBIDDEN':
      return '仅运营账号可登录管理后台'
    case 'ACCOUNT_LOCKED':
      return '账号已被锁定，请联系平台管理员'
    case 'ACCOUNT_DELETED':
      return '账号已注销'
    case 'INVALID_REQUEST':
      return apiError.message || '请输入正确的运营账号和密码'
    case 'NETWORK_ERROR':
      return apiError.message || '网络异常，请稍后重试'
    default:
      return apiError.message || '登录失败，请稍后重试'
  }
}
