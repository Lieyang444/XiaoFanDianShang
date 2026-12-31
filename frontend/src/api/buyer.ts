import http from './http'
import type {
  AddressPayload,
  BuyerProduct,
  Category,
  FunnelEventPayload,
  Order,
  OrderCreatePayload,
  PageResponse,
  PayResponse,
  ProductDetailResponse,
  Refund,
  Review,
  ReviewImageUploadResponse,
  ReviewPayload,
  User,
  UserAddress,
} from '@/types'

export interface ProductListParams {
  keyword?: string
  categoryId?: number
  minPriceCents?: number
  maxPriceCents?: number
  sort?: 'newest' | 'sales' | 'price_asc' | 'price_desc'
  page?: number
  size?: number
}

export function fetchProducts(params: ProductListParams = {}) {
  return http.get<PageResponse<BuyerProduct>>('/products', { params }).then((res) => res.data)
}

export function fetchProductDetail(id: number) {
  return http.get<ProductDetailResponse>(`/products/${id}`).then((res) => res.data)
}

export function fetchCategories() {
  return http.get<Category[]>('/categories').then((res) => res.data)
}

export function fetchAddresses() {
  return http.get<UserAddress[]>('/addresses').then((res) => res.data)
}

export function createAddress(payload: AddressPayload) {
  return http.post<UserAddress[]>('/addresses', payload).then((res) => res.data)
}

export function updateAddress(id: number, payload: AddressPayload) {
  return http.put<UserAddress[]>(`/addresses/${id}`, payload).then((res) => res.data)
}

export function deleteAddress(id: number) {
  return http.delete<UserAddress[]>(`/addresses/${id}`).then((res) => res.data)
}

export function createOrder(payload: OrderCreatePayload) {
  return http.post<Order>('/orders', payload).then((res) => res.data)
}

export function fetchOrders(status?: string) {
  return http
    .get<Order[]>('/orders', { params: status ? { status } : {} })
    .then((res) => res.data)
}

export function fetchOrder(orderNo: string) {
  return http.get<Order>(`/orders/${orderNo}`).then((res) => res.data)
}

export function payOrder(orderNo: string, paymentMethod = 'WECHAT') {
  return http
    .post<PayResponse>(`/orders/${orderNo}/pay`, { paymentMethod })
    .then((res) => res.data)
}

export function cancelOrder(orderNo: string) {
  return http.post<Order>(`/orders/${orderNo}/cancel`, {}).then((res) => res.data)
}

export function confirmOrder(orderNo: string) {
  return http.post<Order>(`/orders/${orderNo}/confirm`, {}).then((res) => res.data)
}

export function applyRefund(orderNo: string, payload: { reason: string; description?: string | null }) {
  return http.post<Refund>(`/orders/${orderNo}/refunds`, payload).then((res) => res.data)
}

export function fetchMyRefunds(orderNo?: string) {
  return http
    .get<Refund[]>('/refunds/mine', { params: orderNo ? { orderNo } : {} })
    .then((res) => res.data)
}

export function updateProfile(payload: { nickname?: string; phone?: string }) {
  return http.put<User>('/users/me', payload).then((res) => res.data)
}

export function fetchProductReviews(productId: number) {
  return http.get<Review[]>(`/products/${productId}/reviews`).then((res) => res.data)
}

export function fetchMyReviews() {
  return http.get<Review[]>('/reviews/mine').then((res) => res.data)
}

export function createReview(orderNo: string, payload: ReviewPayload) {
  return http.post<Review>(`/orders/${orderNo}/reviews`, payload).then((res) => res.data)
}

export function deleteReview(id: number) {
  return http.delete<void>(`/reviews/${id}`).then(() => undefined)
}

export function uploadReviewImage(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return http
    .post<ReviewImageUploadResponse>('/reviews/images', formData, { timeout: 30000 })
    .then((res) => res.data)
}

export function reportFunnelEvent(payload: FunnelEventPayload) {
  return http.post('/funnel-events', payload).then(() => undefined)
}

export function buildFunnelEventId(): string {
  const random1 = Math.random().toString(36).slice(2, 10)
  const random2 = Math.random().toString(36).slice(2, 10)
  return `web-${Date.now().toString(36)}-${random1}${random2}`
}
