const { wechatLogin, clearSession } = require('../../utils/request')

Page({
  data: {
    user: null,
    loggingIn: false
  },

  onShow() {
    const app = getApp()
    this.setData({ user: app.globalData.user || null })
  },

  async handleLogin() {
    if (this.data.loggingIn) {
      return
    }
    this.setData({ loggingIn: true })
    try {
      const data = await wechatLogin()
      this.setData({ loggingIn: false, user: data.user })
      wx.showToast({ title: '登录成功', icon: 'success' })
    } catch (error) {
      this.setData({ loggingIn: false })
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  handleLogout() {
    clearSession()
    this.setData({ user: null })
    wx.showToast({ title: '已退出登录', icon: 'none' })
  },

  goOrders() {
    wx.switchTab({ url: '/pages/orders/orders' })
  },

  goRefunds() {
    wx.navigateTo({ url: '/pages/refunds/refunds' })
  },

  goAddress() {
    wx.navigateTo({ url: '/pages/address/address' })
  }
})
