import type { OrderStatus, RefundStatus, Role, UserStatus } from '@/types'

export const ORDER_STATUS_TEXT: Record<OrderStatus, string> = {
  PENDING_PAY: '待支付',
  PAID: '已支付待发货',
  SHIPPED: '已发货',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
  REFUNDING: '退款中',
  REFUNDED: '已退款',
}

export const ORDER_STATUSES: OrderStatus[] = [
  'PENDING_PAY',
  'PAID',
  'SHIPPED',
  'COMPLETED',
  'CANCELLED',
  'REFUNDING',
  'REFUNDED',
]

export function orderStatusText(status: OrderStatus | string): string {
  return ORDER_STATUS_TEXT[status as OrderStatus] ?? status
}

export function orderStatusTagType(status: OrderStatus | string): 'warning' | 'success' | 'info' | 'danger' | 'primary' {
  if (status === 'PENDING_PAY') return 'warning'
  if (status === 'PAID') return 'warning'
  if (status === 'SHIPPED') return 'primary'
  if (status === 'COMPLETED') return 'success'
  if (status === 'REFUNDING') return 'danger'
  if (status === 'REFUNDED') return 'info'
  if (status === 'CANCELLED') return 'info'
  return 'warning'
}

export const REFUND_STATUS_TEXT: Record<RefundStatus, string> = {
  PENDING: '待审核',
  REFUNDING: '退款中',
  REFUNDED: '已退款',
  REJECTED: '已驳回',
  FAILED: '退款失败',
}

export const REFUND_STATUSES: RefundStatus[] = ['PENDING', 'REFUNDING', 'REFUNDED', 'REJECTED', 'FAILED']

export function refundStatusText(status: string): string {
  return REFUND_STATUS_TEXT[status as RefundStatus] ?? status
}

export function refundStatusTagType(status: string): 'warning' | 'success' | 'danger' | 'info' {
  if (status === 'REFUNDED') return 'success'
  if (status === 'REFUNDING' || status === 'FAILED') return 'danger'
  if (status === 'REJECTED') return 'info'
  return 'warning'
}

export const RECON_DIFF_TYPE_TEXT: Record<string, string> = {
  LOCAL_ONLY: '本地独有',
  WX_ONLY: '微信独有',
  AMOUNT_MISMATCH: '金额不一致',
}

export function reconDiffTypeText(type: string): string {
  return RECON_DIFF_TYPE_TEXT[type] ?? type
}

export const RECON_DIFF_STATUS_TEXT: Record<string, string> = {
  OPEN: '待处理',
  RESOLVED: '已核对',
}

export function reconDiffStatusText(status: string): string {
  return RECON_DIFF_STATUS_TEXT[status] ?? status
}

export const AUDIT_ACTION_TEXT: Record<string, string> = {
  PRODUCT_PRICE_CHANGE: '商品改价',
  PRODUCT_STATUS_CHANGE: '商品上下架',
  STOCK_ADJUST: '库存调整',
  ORDER_SHIP: '订单发货',
  REFUND_APPROVE: '同意退款',
  REFUND_REJECT: '驳回退款',
}

export function auditActionText(action: string): string {
  return AUDIT_ACTION_TEXT[action] ?? action
}

export function roleText(role: Role | string): string {
  if (role === 'ADMIN') return '运营'
  return '买家'
}

export function userStatusText(status: UserStatus | string): string {
  if (status === 'active') return '正常'
  if (status === 'locked') return '已锁定'
  if (status === 'deleted') return '已注销'
  return status
}

export function paymentMethodText(method: string | null | undefined): string {
  if (method === 'WECHAT') return '微信支付'
  return '未支付'
}

export const PAYMENT_STATUS_TEXT: Record<string, string> = {
  SUCCESS: '已入账',
  EXCEPTION: '异常',
  REFUNDED: '已退款',
}

export function paymentStatusText(status: string | null | undefined): string {
  if (!status) return '—'
  return PAYMENT_STATUS_TEXT[status] ?? status
}

/**
 * 展示层金额格式化：以整数分拆分元与分，不使用浮点乘除。
 * 例如 7900 -> "¥79.00"，5 -> "¥0.05"。
 */
export function formatPrice(cents: number | null | undefined): string {
  const value = Number.isFinite(cents) ? Math.trunc(cents as number) : 0
  const sign = value < 0 ? '-' : ''
  const abs = Math.abs(value)
  const yuan = Math.floor(abs / 100)
  const fen = abs % 100
  return `${sign}¥${yuan}.${String(fen).padStart(2, '0')}`
}

/** 整数分转元输入框字符串（不使用浮点），例如 7900 -> "79.00"。 */
export function centsToYuanInput(cents: number | null | undefined): string {
  if (cents === null || cents === undefined || !Number.isFinite(cents)) return ''
  const abs = Math.abs(Math.trunc(cents))
  const yuan = Math.floor(abs / 100)
  const fen = abs % 100
  return `${cents < 0 ? '-' : ''}${yuan}.${String(fen).padStart(2, '0')}`
}

/**
 * 元字符串转整数分：仅接受最多两位小数的十进制数字，禁止浮点运算。
 * 非法输入返回 null。
 */
export function yuanToCents(input: string | number | null | undefined): number | null {
  if (input === null || input === undefined) return null
  const text = String(input).trim()
  const match = /^(\d{1,10})(?:\.(\d{1,2}))?$/.exec(text)
  if (!match) return null
  const yuan = Number.parseInt(match[1], 10)
  const fenText = (match[2] ?? '').padEnd(2, '0')
  const fen = Number.parseInt(fenText || '0', 10)
  const cents = yuan * 100 + fen
  if (!Number.isSafeInteger(cents) || cents > 100_000_000_000) return null
  return cents
}

export function formatDateTime(value: string | null | undefined): string {
  if (!value) return ''
  return value.replace('T', ' ').slice(0, 19)
}
