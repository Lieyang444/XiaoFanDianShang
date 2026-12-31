App({
  globalData: {
    baseUrl: 'http://localhost:8080',
    token: '',
    user: null
  },

  onLaunch() {
    this.globalData.token = wx.getStorageSync('token') || ''
    this.globalData.user = wx.getStorageSync('user') || null
  },

  setSession(token, user) {
    this.globalData.token = token || ''
    this.globalData.user = user || null
    if (token) {
      wx.setStorageSync('token', token)
    } else {
      wx.removeStorageSync('token')
    }
    if (user) {
      wx.setStorageSync('user', user)
    } else {
      wx.removeStorageSync('user')
    }
  }
})
