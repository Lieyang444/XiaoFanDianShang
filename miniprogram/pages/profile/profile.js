const { wechatLogin, clearSession, upload, put } = require('../../utils/request')

Page({
  data: {
    user: null,
    loggingIn: false,
    editing: false,
    nicknameInput: '',
    avatarPreview: '',
    saving: false,
    notice: ''
  },

  onShow() {
    const app = getApp()
    const notice = app.globalData && app.globalData.loginNotice
    this.setData({ user: app.globalData.user || null })
    if (notice && notice.message) {
      this.setData({ notice: notice.message })
      wx.showToast({ title: notice.message, icon: 'none' })
      app.globalData.loginNotice = null
    }
  },

  refreshUser() {
    const app = getApp()
    return app.globalData.user || null
  },

  persistUser(user) {
    const app = getApp()
    if (app && typeof app.setSession === 'function') {
      app.setSession(app.globalData.token || '', user)
    }
    this.setData({ user: user || null })
  },

  async handleLogin() {
    if (this.data.loggingIn) {
      return
    }
    this.setData({ loggingIn: true })
    try {
      const data = await wechatLogin()
      this.setData({ loggingIn: false, user: data.user, notice: '' })
      wx.showToast({ title: '登录成功', icon: 'success' })
    } catch (error) {
      this.setData({ loggingIn: false })
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  handleLogout() {
    clearSession()
    this.pendingAvatarPath = ''
    this.setData({ user: null, editing: false, notice: '' })
    wx.showToast({ title: '已退出登录', icon: 'none' })
  },

  openEdit() {
    const user = this.data.user
    if (!user) {
      return
    }
    this.pendingAvatarPath = ''
    this.setData({
      editing: true,
      nicknameInput: user.nickname || '',
      avatarPreview: user.avatarUrl || ''
    })
  },

  cancelEdit() {
    this.pendingAvatarPath = ''
    this.setData({ editing: false, nicknameInput: '', avatarPreview: '' })
  },

  onChooseAvatar(event) {
    const tempPath = event.detail && event.detail.avatarUrl
    if (!tempPath) {
      return
    }
    this.pendingAvatarPath = tempPath
    this.setData({ avatarPreview: tempPath })
  },

  onNicknameInput(event) {
    this.setData({ nicknameInput: event.detail.value })
  },

  async saveProfile() {
    if (this.data.saving) {
      return
    }
    const user = this.data.user
    if (!user) {
      return
    }
    const nickname = String(this.data.nicknameInput || '').trim()
    const nicknameLength = Array.from(nickname).length
    if (nicknameLength < 1 || nicknameLength > 32) {
      wx.showToast({ title: '昵称长度需为 1-32 个字符', icon: 'none' })
      return
    }
    const nicknameChanged = nickname !== (user.nickname || '')
    const hasAvatarChange = Boolean(this.pendingAvatarPath)
    if (!nicknameChanged && !hasAvatarChange) {
      this.setData({ editing: false })
      return
    }
    let updated = user
    this.setData({ saving: true })
    try {
      if (hasAvatarChange) {
        updated = await upload('/api/users/me/avatar', this.pendingAvatarPath)
        this.pendingAvatarPath = ''
      }
      if (nicknameChanged) {
        updated = await put('/api/users/me', { nickname: nickname })
      }
      this.persistUser(updated)
      this.setData({
        saving: false,
        editing: false,
        nicknameInput: updated.nickname || nickname,
        avatarPreview: updated.avatarUrl || ''
      })
      wx.showToast({ title: '资料已更新', icon: 'success' })
    } catch (error) {
      if (updated && updated !== user) {
        this.persistUser(updated)
      }
      this.setData({ saving: false })
      wx.showToast({ title: error.message || '保存失败', icon: 'none' })
    }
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
