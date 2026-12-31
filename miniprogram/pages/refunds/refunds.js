const { get } = require('../../utils/request')
const { formatPrice, formatDateTime, refundStatusText } = require('../../utils/format')

Page({
  data: {
    refunds: [],
    loading: false
  },

  onShow() {
    this.loadRefunds()
  },

  async loadRefunds() {
    this.setData({ loading: true })
    try {
      const refunds = await get('/api/refunds/mine')
      this.setData({
        loading: false,
        refunds: (refunds || []).map((item) => Object.assign({}, item, {
          amountText: formatPrice(item.amountCents),
          statusText: refundStatusText(item.status),
          createdAtText: formatDateTime(item.createdAt),
          reviewedAtText: formatDateTime(item.reviewedAt),
          refundedAtText: formatDateTime(item.refundedAt)
        }))
      })
    } catch (error) {
      this.setData({ loading: false })
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  goOrder(event) {
    const orderNo = event.currentTarget.dataset.orderNo
    wx.navigateTo({ url: '/pages/order-detail/order-detail?orderNo=' + orderNo })
  }
})
