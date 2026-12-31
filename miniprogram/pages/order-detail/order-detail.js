const { get, post, generateIdempotencyKey, resolveImageUrl } = require('../../utils/request')
const { formatPrice, formatDateTime, orderStatusText, refundStatusText } = require('../../utils/format')

Page({
  data: {
    orderNo: '',
    order: null,
    totalText: '',
    statusText: '',
    expiresText: '',
    paymentText: '',
    times: [],
    refunds: [],
    shippingText: '',
    canPay: false,
    canCancel: false,
    canConfirm: false,
    canRefund: false,
    canReview: false,
    refundVisible: false,
    refundReason: '',
    refundDescription: '',
    reviewVisible: false,
    rating: 5,
    reviewContent: '',
    submitting: false
  },

  onLoad(options) {
    this.setData({ orderNo: options.orderNo || '' })
    this.pendingKey = ''
    this.loadOrder()
  },

  async loadOrder() {
    try {
      const order = await get('/api/orders/' + this.data.orderNo)
      this.applyOrder(order)
      this.loadRefunds()
    } catch (error) {
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  async loadRefunds() {
    try {
      const refunds = await get('/api/refunds/mine', { orderNo: this.data.orderNo })
      this.setData({
        refunds: (refunds || []).map((item) => Object.assign({}, item, {
          amountText: formatPrice(item.amountCents),
          statusText: refundStatusText(item.status),
          createdAtText: formatDateTime(item.createdAt),
          reviewedAtText: formatDateTime(item.reviewedAt),
          refundedAtText: formatDateTime(item.refundedAt)
        }))
      })
    } catch (error) {
      this.setData({ refunds: [] })
    }
  },

  applyOrder(order) {
    const status = order.status
    const items = (order.items || []).map((entry) => Object.assign({}, entry, {
      priceText: formatPrice(entry.unitPriceCents),
      subtotalText: formatPrice(entry.subtotalCents),
      imageUrl: resolveImageUrl(entry.imageUrl)
    }))
    const item = items.length > 0 ? items[0] : null
    order = Object.assign({}, order, { items: items })
    const times = [
      { label: '下单时间', value: formatDateTime(order.createdAt) },
      { label: '支付时间', value: formatDateTime(order.paidAt) },
      { label: '发货时间', value: formatDateTime(order.shippedAt) },
      { label: '完成时间', value: formatDateTime(order.completedAt) },
      { label: '取消时间', value: formatDateTime(order.cancelledAt) },
      { label: '退款时间', value: formatDateTime(order.refundedAt) }
    ].filter((entry) => entry.value)
    const payment = order.payment
    const paymentText = payment
      ? (payment.payChannel || 'WECHAT') + ' · ' + formatPrice(order.totalAmountCents) +
        ' · ' + formatDateTime(payment.paidAt) + ' · 交易号 ' + payment.transactionId
      : ''
    const shippingText = order.shippingCompany || order.shippingNo
      ? (order.shippingCompany || '-') + ' / ' + (order.shippingNo || '-')
      : ''
    this.setData({
      order: order,
      totalText: formatPrice(order.totalAmountCents),
      statusText: orderStatusText(status),
      expiresText: formatDateTime(order.expiresAt),
      paymentText: paymentText,
      shippingText: shippingText,
      times: times,
      canPay: status === 'PENDING_PAY',
      canCancel: status === 'PENDING_PAY',
      canConfirm: status === 'SHIPPED',
      canRefund: status === 'PAID' || status === 'SHIPPED',
      canReview: status === 'COMPLETED' && !!item && !item.reviewed
    })
  },

  async runAction(url, body, successText) {
    if (this.data.submitting) {
      return
    }
    if (!this.pendingKey) {
      this.pendingKey = generateIdempotencyKey()
    }
    this.setData({ submitting: true })
    try {
      const order = await post(url, body || {}, { idempotencyKey: this.pendingKey })
      this.pendingKey = ''
      this.setData({ submitting: false })
      wx.showToast({ title: successText, icon: 'success' })
      if (order && order.status) {
        this.applyOrder(order)
      } else {
        this.loadOrder()
      }
    } catch (error) {
      this.setData({ submitting: false })
      if (error.status && error.status < 500) {
        this.pendingKey = ''
      }
      wx.showToast({ title: error.message, icon: 'none' })
      this.loadOrder()
    }
  },

  pay() {
    wx.navigateTo({ url: '/pages/cashier/cashier?orderNo=' + this.data.orderNo })
  },

  cancelOrder() {
    this.runAction('/api/orders/' + this.data.orderNo + '/cancel', {}, '订单已取消')
  },

  confirmReceipt() {
    this.runAction('/api/orders/' + this.data.orderNo + '/confirm', {}, '已确认收货')
  },

  openRefund() {
    this.setData({ refundVisible: true, refundReason: '', refundDescription: '' })
  },

  closeRefund() {
    this.setData({ refundVisible: false })
  },

  onRefundReasonInput(event) {
    this.setData({ refundReason: event.detail.value })
  },

  onRefundDescInput(event) {
    this.setData({ refundDescription: event.detail.value })
  },

  async submitRefund() {
    const reason = this.data.refundReason.trim()
    if (!reason) {
      wx.showToast({ title: '请填写退款原因', icon: 'none' })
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
      await post('/api/orders/' + this.data.orderNo + '/refunds', {
        reason: reason,
        description: this.data.refundDescription.trim()
      }, { idempotencyKey: this.pendingKey })
      this.pendingKey = ''
      this.setData({ submitting: false, refundVisible: false })
      wx.showToast({ title: '退款申请已提交', icon: 'success' })
      this.loadOrder()
    } catch (error) {
      this.setData({ submitting: false })
      if (error.status && error.status < 500) {
        this.pendingKey = ''
      }
      wx.showToast({ title: error.message, icon: 'none' })
      this.loadOrder()
    }
  },

  openReview() {
    this.setData({ reviewVisible: true, rating: 5, reviewContent: '' })
  },

  closeReview() {
    this.setData({ reviewVisible: false })
  },

  onRatingChange(event) {
    this.setData({ rating: Number(event.detail.value) })
  },

  onReviewContentInput(event) {
    this.setData({ reviewContent: event.detail.value })
  },

  async submitReview() {
    if (this.data.submitting) {
      return
    }
    if (!this.pendingKey) {
      this.pendingKey = generateIdempotencyKey()
    }
    this.setData({ submitting: true })
    try {
      await post('/api/orders/' + this.data.orderNo + '/reviews', {
        rating: this.data.rating,
        content: this.data.reviewContent.trim()
      }, { idempotencyKey: this.pendingKey })
      this.pendingKey = ''
      this.setData({ submitting: false, reviewVisible: false })
      wx.showToast({ title: '评价成功', icon: 'success' })
      this.loadOrder()
    } catch (error) {
      this.setData({ submitting: false })
      if (error.status && error.status < 500) {
        this.pendingKey = ''
      }
      wx.showToast({ title: error.message, icon: 'none' })
    }
  }
})
