const { get, post, generateIdempotencyKey } = require('../../utils/request')
const { formatPrice, formatDateTime, orderStatusText } = require('../../utils/format')

const POLL_INTERVAL_MS = 1500
const POLL_MAX_ATTEMPTS = 10

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

Page({
  data: {
    orderNo: '',
    order: null,
    totalText: '',
    statusText: '',
    expiresText: '',
    paying: false
  },

  onLoad(options) {
    this.setData({ orderNo: options.orderNo || '' })
    this.pendingPayKey = ''
    this.loadOrder()
  },

  async loadOrder() {
    try {
      const order = await get('/api/orders/' + this.data.orderNo)
      this.setData({
        order: order,
        totalText: formatPrice(order.totalAmountCents),
        statusText: orderStatusText(order.status),
        expiresText: formatDateTime(order.expiresAt)
      })
    } catch (error) {
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  requestWechatPayment(payParams) {
    return new Promise((resolve, reject) => {
      wx.requestPayment({
        timeStamp: payParams.timeStamp,
        nonceStr: payParams.nonceStr,
        package: payParams.packageValue,
        signType: payParams.signType || 'RSA',
        paySign: payParams.paySign,
        success: resolve,
        fail: reject
      })
    })
  },

  async pollOrderPaid() {
    for (let i = 0; i < POLL_MAX_ATTEMPTS; i++) {
      const order = await get('/api/orders/' + this.data.orderNo)
      if (order && order.status !== 'PENDING_PAY') {
        return order
      }
      if (i < POLL_MAX_ATTEMPTS - 1) {
        await sleep(POLL_INTERVAL_MS)
      }
    }
    return null
  },

  async pay() {
    if (this.data.paying) {
      return
    }
    if (!this.pendingPayKey) {
      this.pendingPayKey = generateIdempotencyKey()
    }
    this.setData({ paying: true })
    try {
      const result = await post('/api/orders/' + this.data.orderNo + '/pay', { paymentMethod: 'WECHAT' }, {
        idempotencyKey: this.pendingPayKey
      })
      this.pendingPayKey = ''
      const order = result && result.order ? result.order : null
      const payParams = result && result.payParams ? result.payParams : null
      // dev mock 模式：/pay 内部走回调逻辑同步推进 PAID
      if (order && order.status === 'PAID') {
        this.setData({ paying: false, order: order, statusText: orderStatusText(order.status) })
        wx.showToast({ title: '支付成功', icon: 'success' })
        wx.redirectTo({ url: '/pages/order-detail/order-detail?orderNo=' + this.data.orderNo })
        return
      }
      if (order && order.status !== 'PENDING_PAY') {
        this.setData({ paying: false, order: order, statusText: orderStatusText(order.status) })
        this.loadOrder()
        return
      }
      if (!payParams) {
        this.setData({ paying: false })
        this.loadOrder()
        return
      }
      try {
        await this.requestWechatPayment(payParams)
      } catch (payError) {
        this.setData({ paying: false })
        const errMsg = (payError && payError.errMsg) || ''
        if (errMsg.indexOf('cancel') >= 0) {
          wx.showToast({ title: '已取消支付', icon: 'none' })
        } else {
          wx.showToast({ title: '支付未完成，请重试', icon: 'none' })
        }
        this.loadOrder()
        return
      }
      const confirmed = await this.pollOrderPaid()
      this.setData({ paying: false })
      if (confirmed) {
        wx.showToast({ title: '支付成功', icon: 'success' })
        wx.redirectTo({ url: '/pages/order-detail/order-detail?orderNo=' + this.data.orderNo })
      } else {
        wx.showToast({ title: '支付结果确认中，请稍后查看', icon: 'none' })
        this.loadOrder()
      }
    } catch (error) {
      this.setData({ paying: false })
      if (error.status && error.status < 500) {
        this.pendingPayKey = ''
      }
      wx.showToast({ title: error.message, icon: 'none' })
      this.loadOrder()
    }
  },

  async cancelOrder() {
    try {
      await post('/api/orders/' + this.data.orderNo + '/cancel', {})
      wx.showToast({ title: '订单已取消', icon: 'success' })
      this.loadOrder()
    } catch (error) {
      wx.showToast({ title: error.message, icon: 'none' })
      this.loadOrder()
    }
  },

  goDetail() {
    wx.redirectTo({ url: '/pages/order-detail/order-detail?orderNo=' + this.data.orderNo })
  }
})
