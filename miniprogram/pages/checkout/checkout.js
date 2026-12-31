const { get, post, generateIdempotencyKey } = require('../../utils/request')
const { formatPrice } = require('../../utils/format')

const PHONE_PATTERN = /^1[3-9]\d{9}$/

Page({
  data: {
    productId: null,
    product: null,
    priceText: '',
    quantity: 1,
    addresses: [],
    selectedAddressId: null,
    contactPhone: '',
    contactPhoneError: '',
    totalText: '¥0.00',
    stockMax: 1,
    submitting: false
  },

  onLoad(options) {
    this.setData({ productId: Number(options.productId) })
    this.pendingKey = ''
    this.loadProduct()
  },

  onShow() {
    if (this.data.productId) {
      this.loadAddresses()
      if (!this.data.contactPhone) {
        const savedPhone = wx.getStorageSync('contact_phone') || ''
        if (savedPhone) {
          this.setData({ contactPhone: savedPhone })
        }
      }
    }
  },

  async loadProduct() {
    try {
      const detail = await get('/api/products/' + this.data.productId)
      const stockMax = Math.max(1, Math.min(99, detail.product.stock))
      this.setData({
        product: detail.product,
        priceText: formatPrice(detail.product.priceCents),
        stockMax: stockMax,
        quantity: Math.min(this.data.quantity, stockMax)
      })
      this.refreshTotal()
    } catch (error) {
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  async loadAddresses() {
    try {
      const addresses = await get('/api/addresses')
      const list = addresses || []
      let selected = this.data.selectedAddressId
      if (!selected && list.length > 0) {
        const defaultAddress = list.find((item) => item.isDefault === 1) || list[0]
        selected = defaultAddress.id
      }
      this.setData({ addresses: list, selectedAddressId: selected })
    } catch (error) {
      // 未登录时由 request 统一跳转登录
    }
  },

  refreshTotal() {
    const product = this.data.product
    if (!product) {
      return
    }
    this.setData({
      totalText: formatPrice(product.priceCents * this.data.quantity)
    })
  },

  selectAddress(event) {
    this.setData({ selectedAddressId: Number(event.currentTarget.dataset.id) })
  },

  onContactPhoneInput(event) {
    const value = String(event.detail.value || '').replace(/\D/g, '').slice(0, 11)
    this.setData({ contactPhone: value, contactPhoneError: '' })
  },

  goAddress() {
    wx.navigateTo({ url: '/pages/address/address' })
  },

  decrease() {
    if (this.data.quantity > 1) {
      this.setData({ quantity: this.data.quantity - 1 })
      this.refreshTotal()
    }
  },

  increase() {
    if (this.data.quantity < this.data.stockMax) {
      this.setData({ quantity: this.data.quantity + 1 })
      this.refreshTotal()
    } else {
      wx.showToast({ title: '不能超过库存', icon: 'none' })
    }
  },

  async submitOrder() {
    if (!this.data.selectedAddressId) {
      wx.showToast({ title: '请选择收货地址', icon: 'none' })
      return
    }
    const contactPhone = String(this.data.contactPhone || '').trim()
    if (!PHONE_PATTERN.test(contactPhone)) {
      this.setData({ contactPhoneError: '请输入正确的 11 位手机号' })
      wx.showToast({ title: '请输入正确的 11 位手机号', icon: 'none' })
      return
    }
    if (this.data.submitting) {
      return
    }
    if (!this.pendingKey) {
      this.pendingKey = generateIdempotencyKey()
    }
    this.setData({ submitting: true })
    try {
      const order = await post('/api/orders', {
        addressId: this.data.selectedAddressId,
        productId: this.data.productId,
        quantity: this.data.quantity,
        contactPhone: contactPhone
      }, { idempotencyKey: this.pendingKey })
      this.pendingKey = ''
      wx.setStorageSync('contact_phone', contactPhone)
      this.setData({ submitting: false })
      wx.redirectTo({ url: '/pages/cashier/cashier?orderNo=' + order.orderNo })
    } catch (error) {
      this.setData({ submitting: false })
      if (error.status && error.status < 500) {
        this.pendingKey = ''
      }
      wx.showToast({ title: error.message, icon: 'none' })
    }
  }
})
