const { get, post, generateIdempotencyKey } = require('../../utils/request')
const { formatPrice, orderStatusText } = require('../../utils/format')

Page({
  data: {
    orderNo: '',
    order: null,
    totalText: '',
    statusText: '',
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
        statusText: orderStatusText(order.status)
      })
    } catch (error) {
      wx.showToast({ title: error.message, icon: 'none' })
    }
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
      await post('/api/orders/' + this.data.orderNo + '/pay', { paymentMethod: 'WECHAT' }, {
        idempotencyKey: this.pendingPayKey
      })
      this.pendingPayKey = ''
      this.setData({ paying: false })
      wx.showToast({ title: '支付成功', icon: 'success' })
      wx.redirectTo({ url: '/pages/order-detail/order-detail?orderNo=' + this.data.orderNo })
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
