const { get, post, put, del, generateIdempotencyKey } = require('../../utils/request')

Page({
  data: {
    addresses: [],
    formVisible: false,
    editingId: null,
    receiverName: '',
    phone: '',
    region: '',
    detailAddress: '',
    isDefault: false,
    submitting: false
  },

  onShow() {
    this.loadAddresses()
  },

  async loadAddresses() {
    try {
      const addresses = await get('/api/addresses')
      this.setData({ addresses: addresses || [] })
    } catch (error) {
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  openCreate() {
    this.setData({
      formVisible: true,
      editingId: null,
      receiverName: '',
      phone: '',
      region: '',
      detailAddress: '',
      isDefault: false
    })
  },

  openEdit(event) {
    const id = Number(event.currentTarget.dataset.id)
    const address = this.data.addresses.find((item) => item.id === id)
    if (!address) {
      return
    }
    this.setData({
      formVisible: true,
      editingId: id,
      receiverName: address.receiverName,
      phone: address.phone,
      region: address.region,
      detailAddress: address.detailAddress,
      isDefault: address.isDefault === 1
    })
  },

  closeForm() {
    this.setData({ formVisible: false })
  },

  onReceiverInput(event) {
    this.setData({ receiverName: event.detail.value })
  },

  onPhoneInput(event) {
    this.setData({ phone: event.detail.value })
  },

  onRegionInput(event) {
    this.setData({ region: event.detail.value })
  },

  onDetailInput(event) {
    this.setData({ detailAddress: event.detail.value })
  },

  onDefaultChange(event) {
    this.setData({ isDefault: event.detail.value })
  },

  async saveAddress() {
    const receiverName = this.data.receiverName.trim()
    const phone = this.data.phone.trim()
    const region = this.data.region.trim()
    const detailAddress = this.data.detailAddress.trim()
    if (!receiverName || !phone || !region || !detailAddress) {
      wx.showToast({ title: '请完整填写收货信息', icon: 'none' })
      return
    }
    if (!/^1[3-9]\d{9}$/.test(phone)) {
      wx.showToast({ title: '请输入正确的 11 位手机号', icon: 'none' })
      return
    }
    if (this.data.submitting) {
      return
    }
    this.setData({ submitting: true })
    const payload = {
      receiverName: receiverName,
      phone: phone,
      region: region,
      detailAddress: detailAddress,
      isDefault: this.data.isDefault
    }
    try {
      let addresses
      if (this.data.editingId) {
        addresses = await put('/api/addresses/' + this.data.editingId, payload, {
          idempotencyKey: generateIdempotencyKey()
        })
      } else {
        addresses = await post('/api/addresses', payload, {
          idempotencyKey: generateIdempotencyKey()
        })
      }
      this.setData({ submitting: false, formVisible: false, addresses: addresses || [] })
      wx.showToast({ title: '地址已保存', icon: 'success' })
    } catch (error) {
      this.setData({ submitting: false })
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  async deleteAddress(event) {
    const id = Number(event.currentTarget.dataset.id)
    try {
      const addresses = await del('/api/addresses/' + id)
      this.setData({ addresses: addresses || [] })
      wx.showToast({ title: '地址已删除', icon: 'success' })
    } catch (error) {
      wx.showToast({ title: error.message, icon: 'none' })
    }
  }
})
