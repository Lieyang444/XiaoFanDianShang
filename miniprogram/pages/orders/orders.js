const { get } = require('../../utils/request')
const { formatPrice, orderStatusText } = require('../../utils/format')

const TABS = [
  { key: '', label: '全部' },
  { key: 'PENDING_PAY', label: '待支付' },
  { key: 'PAID', label: '待发货' },
  { key: 'SHIPPED', label: '已发货' },
  { key: 'COMPLETED', label: '已完成' }
]

Page({
  data: {
    tabs: TABS,
    activeStatus: '',
    orders: [],
    loading: false
  },

  onShow() {
    this.loadOrders()
  },

  onPullDownRefresh() {
    this.loadOrders().then(() => wx.stopPullDownRefresh())
  },

  async loadOrders() {
    this.setData({ loading: true })
    try {
      const params = {}
      if (this.data.activeStatus) {
        params.status = this.data.activeStatus
      }
      const orders = await get('/api/orders', params)
      this.setData({
        loading: false,
        orders: (orders || []).map((order) => Object.assign({}, order, {
          totalText: formatPrice(order.totalAmountCents),
          statusText: orderStatusText(order.status),
          createdAtText: (order.createdAt || '').replace('T', ' ').slice(0, 19)
        }))
      })
    } catch (error) {
      this.setData({ loading: false })
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  switchTab(event) {
    const status = event.currentTarget.dataset.status || ''
    this.setData({ activeStatus: status })
    this.loadOrders()
  },

  goDetail(event) {
    const orderNo = event.currentTarget.dataset.orderNo
    wx.navigateTo({ url: '/pages/order-detail/order-detail?orderNo=' + orderNo })
  },

  goHome() {
    wx.switchTab({ url: '/pages/index/index' })
  }
})
