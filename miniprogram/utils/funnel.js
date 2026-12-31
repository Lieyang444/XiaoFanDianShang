const { post, getToken } = require('./request')

function buildEventId() {
  const random = Math.random().toString(36).slice(2, 10)
  const random2 = Math.random().toString(36).slice(2, 10)
  return 'mp-' + Date.now().toString(36) + '-' + random + random2
}

/**
 * 客户端漏斗埋点：仅已登录用户上报；失败静默不阻塞页面；每次上报生成唯一 eventId。
 * 仅支持 PRODUCT_EXPOSURE / PRODUCT_VIEW。
 */
function reportClientEvent(eventType, productId, payload) {
  const id = Number(productId)
  if (!id || !getToken()) {
    return Promise.resolve(null)
  }
  return post('/api/funnel-events', {
    eventId: buildEventId(),
    eventType: eventType,
    productId: id,
    payload: payload || {}
  }).catch(() => null)
}

function reportExposure(productId, position) {
  return reportClientEvent('PRODUCT_EXPOSURE', productId, { page: 'home', position: position })
}

function reportProductView(productId) {
  return reportClientEvent('PRODUCT_VIEW', productId, { page: 'product' })
}

module.exports = {
  reportClientEvent,
  reportExposure,
  reportProductView
}
