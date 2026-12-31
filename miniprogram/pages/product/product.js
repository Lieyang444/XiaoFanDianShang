const { get } = require('../../utils/request')
const { formatPrice, formatDateTime } = require('../../utils/format')

Page({
  data: {
    productId: null,
    product: null,
    priceText: '',
    ratingAvg: 0,
    reviewCount: 0,
    reviews: [],
    loading: true
  },

  onLoad(options) {
    this.setData({ productId: Number(options.id) })
    this.loadDetail()
  },

  async loadDetail() {
    this.setData({ loading: true })
    try {
      const detail = await get('/api/products/' + this.data.productId)
      this.setData({
        product: detail.product,
        priceText: formatPrice(detail.product.priceCents),
        ratingAvg: detail.ratingAvg || 0,
        reviewCount: detail.reviewCount || 0,
        loading: false
      })
      this.loadReviews()
    } catch (error) {
      this.setData({ loading: false })
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  async loadReviews() {
    try {
      const reviews = await get('/api/products/' + this.data.productId + '/reviews')
      this.setData({
        reviews: (reviews || []).map((item) => Object.assign({}, item, {
          createdAtText: formatDateTime(item.createdAt)
        }))
      })
    } catch (error) {
      // 评价加载失败不阻塞商品展示
    }
  },

  buyNow() {
    const product = this.data.product
    if (!product || product.status !== 1 || product.stock <= 0) {
      wx.showToast({ title: '商品已下架或库存不足', icon: 'none' })
      return
    }
    wx.navigateTo({ url: '/pages/checkout/checkout?productId=' + product.id })
  }
})
