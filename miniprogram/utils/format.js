function pad2(value) {
  return String(value).padStart(2, '0')
}

/**
 * 展示层金额格式化：以整数分拆分元与分，禁止浮点乘除。
 * 例如 7900 -> "¥79.00"。
 */
function formatPrice(cents) {
  let value = typeof cents === 'number' && isFinite(cents) ? Math.trunc(cents) : 0
  const sign = value < 0 ? '-' : ''
  const abs = Math.abs(value)
  const yuan = Math.floor(abs / 100)
  const fen = abs % 100
  return sign + '¥' + yuan + '.' + String(fen).padStart(2, '0')
}

function centsToYuanInput(cents) {
  if (typeof cents !== 'number' || !isFinite(cents)) {
    return ''
  }
  const abs = Math.abs(Math.trunc(cents))
  const yuan = Math.floor(abs / 100)
  const fen = abs % 100
  return (cents < 0 ? '-' : '') + yuan + '.' + pad2(fen)
}

/**
 * 元字符串转整数分，仅接受最多两位小数的非负金额，不使用浮点。
 * 非法输入返回 null。
 */
function yuanToCents(input) {
  if (input === null || input === undefined) {
    return null
  }
  const text = String(input).trim()
  const match = /^(\d{1,10})(?:\.(\d{1,2}))?$/.exec(text)
  if (!match) {
    return null
  }
  const yuan = parseInt(match[1], 10)
  const fenText = (match[2] || '').padEnd(2, '0')
  const fen = parseInt(fenText || '0', 10)
  const cents = yuan * 100 + fen
  if (!isFinite(cents) || cents > 100000000000) {
    return null
  }
  return cents
}

/**
 * 服务端返回 UTC+8 ISO 8601 时间（形如 2026-12-31T13:40:35.170+08:00），
 * 展示为 "2026-12-31 13:40:35"，不做本地时区换算，避免重复偏移。
 */
function formatDateTime(value) {
  if (!value) {
    return ''
  }
  return String(value).replace('T', ' ').slice(0, 19)
}

const ORDER_STATUS_TEXT = {
  PENDING_PAY: '待支付',
  PAID: '已支付待发货',
  SHIPPED: '已发货',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
  REFUNDING: '退款中',
  REFUNDED: '已退款'
}

function orderStatusText(status) {
  return ORDER_STATUS_TEXT[status] || status
}

const REFUND_STATUS_TEXT = {
  PENDING: '待审核',
  REFUNDING: '退款中',
  REFUNDED: '已退款',
  REJECTED: '已驳回',
  FAILED: '退款失败'
}

function refundStatusText(status) {
  return REFUND_STATUS_TEXT[status] || status
}

module.exports = {
  formatPrice,
  centsToYuanInput,
  yuanToCents,
  formatDateTime,
  ORDER_STATUS_TEXT,
  orderStatusText,
  REFUND_STATUS_TEXT,
  refundStatusText
}
