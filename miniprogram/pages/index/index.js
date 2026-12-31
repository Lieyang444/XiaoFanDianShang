const { get, resolveImageUrl } = require('../../utils/request')
const { formatPrice } = require('../../utils/format')
const { reportExposure } = require('../../utils/funnel')

Page({
  data: {
    keyword: '',
    categories: [],
    activeCategoryId: null,
    products: [],
    total: 0,
    page: 1,
    size: 10,
    loading: false,
    finished: false
  },

  onLoad() {
    this.exposedIds = {}
    this.loadCategories()
    this.loadProducts(true)
  },

  onShow() {
    if (this.loadedOnce) {
      this.loadProducts(true)
    }
  },

  onReachBottom() {
    if (!this.data.finished && !this.data.loading) {
      this.loadProducts(false)
    }
  },

  async loadCategories() {
    try {
      const categories = await get('/api/categories')
      this.setData({ categories: categories || [] })
    } catch (error) {
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  async loadProducts(reset) {
    const page = reset ? 1 : this.data.page + 1
    this.setData({ loading: true })
    try {
      const params = { page: page, size: this.data.size }
      const keyword = this.data.keyword.trim()
      if (keyword) {
        params.keyword = keyword
      }
      if (this.data.activeCategoryId) {
        params.categoryId = this.data.activeCategoryId
      }
      const result = await get('/api/products', params)
      const items = (result.items || []).map((item) => Object.assign({}, item, {
        priceText: formatPrice(item.priceCents),
        imageUrl: resolveImageUrl(item.coverUrl)
      }))
      const merged = reset ? items : this.data.products.concat(items)
      items.forEach((item, index) => {
        if (!this.exposedIds[item.id]) {
          this.exposedIds[item.id] = true
          reportExposure(item.id, page * this.data.size + index)
        }
      })
      this.loadedOnce = true
      this.setData({
        products: merged,
        total: result.total,
        page: page,
        loading: false,
        finished: merged.length >= result.total
      })
    } catch (error) {
      this.setData({ loading: false })
      wx.showToast({ title: error.message, icon: 'none' })
    }
  },

  onKeywordInput(event) {
    this.setData({ keyword: event.detail.value })
  },

  onSearch() {
    this.loadProducts(true)
  },

  onSelectCategory(event) {
    const id = event.currentTarget.dataset.id || null
    this.setData({ activeCategoryId: this.data.activeCategoryId === id ? null : id })
    this.loadProducts(true)
  },

  goProduct(event) {
    const id = event.currentTarget.dataset.id
    wx.navigateTo({ url: '/pages/product/product?id=' + id })
  }
})
