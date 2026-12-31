import http, { parseResponse } from './http'
import type {
  AdminStats,
  AdminUser,
  ApiResponse,
  AuditLog,
  Category,
  FunnelEvent,
  Order,
  PageResponse,
  PaymentRecord,
  Product,
  ProductCreatePayload,
  ProductStatus,
  ProductUpdatePayload,
  ReconDiff,
  ReconRunResult,
  Refund,
  StockLog,
} from '@/types'

function unwrapPage<T>(body: ApiResponse<PageResponse<T>>): PageResponse<T> {
  return parseResponse(body)
}

export function fetchAdminStats() {
  return http.get<AdminStats>('/admin/stats').then((res) => res.data)
}

export function fetchAdminUsers() {
  return http.get<AdminUser[]>('/admin/users').then((res) => res.data)
}

export function updateUserStatus(id: number, status: 'active' | 'locked') {
  return http.post<AdminUser>(`/admin/users/${id}/status`, { status }).then((res) => res.data)
}

export function createCategory(payload: { name: string; sort?: number }) {
  return http.post<Category>('/admin/categories', payload).then((res) => res.data)
}

export function updateCategory(id: number, payload: { name: string; sort?: number }) {
  return http.put<Category>(`/admin/categories/${id}`, payload).then((res) => res.data)
}

export function deleteCategory(id: number) {
  return http.delete<void>(`/admin/categories/${id}`).then(() => undefined)
}

export function fetchAdminProducts(params: { keyword?: string; status?: ProductStatus } = {}) {
  return http.get<Product[]>('/admin/products', { params }).then((res) => res.data)
}

export function createProduct(payload: ProductCreatePayload) {
  return http.post<Product>('/admin/products', payload).then((res) => res.data)
}

export function updateProduct(id: number, payload: ProductUpdatePayload) {
  return http.put<Product>(`/admin/products/${id}`, payload).then((res) => res.data)
}

export function updateProductStatus(id: number, status: ProductStatus) {
  return http.post<Product>(`/admin/products/${id}/status`, { status }).then((res) => res.data)
}

export function deleteProduct(id: number) {
  return http.delete<void>(`/admin/products/${id}`).then(() => undefined)
}

export function uploadProductImage(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return http
    .post<{ url: string }>('/admin/products/images', formData, { timeout: 30000 })
    .then((res) => res.data)
}

export function adjustProductStock(id: number, payload: { delta: number; reason: string }) {
  return http.post<Product>(`/admin/products/${id}/stock`, payload).then((res) => res.data)
}

export function fetchProductStockLogs(id: number) {
  return http.get<StockLog[]>(`/admin/products/${id}/stock-logs`).then((res) => res.data)
}

export function fetchAdminOrders(
  params: { status?: string; abnormal?: boolean; page?: number; size?: number } = {},
) {
  const query: Record<string, string | boolean | number> = {}
  if (params.status) query.status = params.status
  if (params.abnormal !== undefined) query.abnormal = params.abnormal
  if (params.page !== undefined) query.page = params.page
  if (params.size !== undefined) query.size = params.size
  return http
    .get<ApiResponse<PageResponse<Order>>>('/admin/orders', { params: query })
    .then((res) => unwrapPage(res.data))
}

export function fetchAdminOrderDetail(orderNo: string) {
  return http.get<Order>(`/admin/orders/${orderNo}`).then((res) => res.data)
}

export function fetchAdminPayments(params: { orderNo?: string; transactionId?: string; status?: string } = {}) {
  const query: Record<string, string> = {}
  if (params.orderNo) query.orderNo = params.orderNo
  if (params.transactionId) query.transactionId = params.transactionId
  if (params.status) query.status = params.status
  return http.get<PaymentRecord[]>('/admin/payments', { params: query }).then((res) => res.data)
}

export function shipAdminOrder(orderNo: string, payload: { shippingCompany: string; shippingNo: string }) {
  return http.post<Order>(`/admin/orders/${orderNo}/ship`, payload).then((res) => res.data)
}

export function fetchAdminRefunds(params: { status?: string; orderNo?: string } = {}) {
  const query: Record<string, string> = {}
  if (params.status) query.status = params.status
  if (params.orderNo) query.orderNo = params.orderNo
  return http.get<Refund[]>('/admin/refunds', { params: query }).then((res) => res.data)
}

export function approveRefund(refundNo: string, reply?: string) {
  return http
    .post<Refund>(`/admin/refunds/${refundNo}/approve`, reply ? { reply } : {})
    .then((res) => res.data)
}

export function rejectRefund(refundNo: string, rejectReason: string) {
  return http
    .post<Refund>(`/admin/refunds/${refundNo}/reject`, { rejectReason })
    .then((res) => res.data)
}

export function retryRefund(refundNo: string) {
  return http.post<Refund>(`/admin/refunds/${refundNo}/retry`).then((res) => res.data)
}

export function fetchFunnelEvents(
  params: { userId?: number; orderNo?: string; eventType?: string; page?: number; size?: number } = {},
) {
  const query: Record<string, string | number> = {}
  if (params.userId !== undefined) query.userId = params.userId
  if (params.orderNo) query.orderNo = params.orderNo
  if (params.eventType) query.eventType = params.eventType
  if (params.page !== undefined) query.page = params.page
  if (params.size !== undefined) query.size = params.size
  return http
    .get<ApiResponse<PageResponse<FunnelEvent>>>('/admin/funnel-events', { params: query })
    .then((res) => unwrapPage(res.data))
}

export function runAdminRecon(bizDate?: string) {
  return http
    .post<ReconRunResult>('/admin/recon/run', bizDate ? { bizDate } : {})
    .then((res) => res.data)
}

export function fetchReconDiffs(
  params: { bizDate?: string; status?: string; diffType?: string; page?: number; size?: number } = {},
) {
  const query: Record<string, string | number> = {}
  if (params.bizDate) query.bizDate = params.bizDate
  if (params.status) query.status = params.status
  if (params.diffType) query.diffType = params.diffType
  if (params.page !== undefined) query.page = params.page
  if (params.size !== undefined) query.size = params.size
  return http
    .get<ApiResponse<PageResponse<ReconDiff>>>('/admin/recon/diffs', { params: query })
    .then((res) => unwrapPage(res.data))
}

export function resolveReconDiff(id: number) {
  return http.post<ReconDiff>(`/admin/recon/diffs/${id}/resolve`).then((res) => res.data)
}

export function fetchAuditLogs(
  params: {
    action?: string
    targetType?: string
    targetId?: number
    operatorId?: number
    from?: string
    to?: string
    page?: number
    size?: number
  } = {},
) {
  const query: Record<string, string | number> = {}
  if (params.action) query.action = params.action
  if (params.targetType) query.targetType = params.targetType
  if (params.targetId !== undefined) query.targetId = params.targetId
  if (params.operatorId !== undefined) query.operatorId = params.operatorId
  if (params.from) query.from = params.from
  if (params.to) query.to = params.to
  if (params.page !== undefined) query.page = params.page
  if (params.size !== undefined) query.size = params.size
  return http
    .get<ApiResponse<PageResponse<AuditLog>>>('/admin/audit-logs', { params: query })
    .then((res) => unwrapPage(res.data))
}
