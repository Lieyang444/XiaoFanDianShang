import type { ApiRequestError } from '@/api/http'

const DEFAULT_ADMIN_REDIRECT = '/admin'
const DEFAULT_BUYER_REDIRECT = '/buyer'

function isLoginPath(path: string, loginPath: string): boolean {
  return path === loginPath || path.startsWith(`${loginPath}?`) || path.startsWith(`${loginPath}/`)
}

/**
 * 登录后跳转目标只允许站内安全路径：必须以单个 / 开头，拒绝 //host、外部 URL 与登录页自身。
 */
export function resolveRedirect(
  raw: unknown,
  defaultPath: string = DEFAULT_ADMIN_REDIRECT,
  loginPath = '/login',
): string {
  if (typeof raw !== 'string') {
    return defaultPath
  }
  const value = raw.trim()
  if (!value || !value.startsWith('/') || value.startsWith('//') || isLoginPath(value, loginPath)) {
    return defaultPath
  }
  return value
}

export function resolveBuyerRedirect(raw: unknown): string {
  return resolveRedirect(raw, DEFAULT_BUYER_REDIRECT, '/buyer/login')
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

/**
 * 买家网页登录错误码到中文文案的映射。
 */
export function buyerAuthErrorMessage(error: unknown): string {
  const apiError = (error ?? {}) as Partial<ApiRequestError>
  switch (apiError.code) {
    case 'INVALID_SMS_CODE':
      return apiError.message || '验证码错误或已过期'
    case 'SMS_CODE_RATE_LIMITED':
      return apiError.message || '验证码发送过于频繁，请稍后再试'
    case 'SMS_NOT_CONFIGURED':
      return apiError.message || '短信服务未配置，请联系平台管理员'
    case 'ACCOUNT_LOCKED':
      return '账号已被锁定，请联系平台管理员'
    case 'ACCOUNT_DELETED':
      return '账号已注销'
    case 'INVALID_REQUEST':
      return apiError.message || '请检查手机号与验证码格式'
    case 'NETWORK_ERROR':
      return apiError.message || '网络异常，请稍后重试'
    default:
      return apiError.message || '登录失败，请稍后重试'
  }
}
