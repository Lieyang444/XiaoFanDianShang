import http from './http'
import type { AdminStats, AdminUser, Category, Order, Product, ProductSavePayload, Refund } from '@/types'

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

export function fetchAdminProducts(params: { keyword?: string; status?: number } = {}) {
  return http.get<Product[]>('/admin/products', { params }).then((res) => res.data)
}

export function createProduct(payload: ProductSavePayload) {
  return http.post<Product>('/admin/products', payload).then((res) => res.data)
}

export function updateProduct(id: number, payload: ProductSavePayload) {
  return http.put<Product>(`/admin/products/${id}`, payload).then((res) => res.data)
}

export function updateProductStatus(id: number, status: number) {
  return http.post<Product>(`/admin/products/${id}/status`, { status }).then((res) => res.data)
}

export function fetchAdminOrders(status?: string) {
  return http
    .get<Order[]>('/admin/orders', { params: status ? { status } : {} })
    .then((res) => res.data)
}

export function shipAdminOrder(orderNo: string) {
  return http.post<Order>(`/admin/orders/${orderNo}/ship`).then((res) => res.data)
}

export function fetchAdminRefunds(status?: string) {
  return http
    .get<Refund[]>('/admin/refunds', { params: status ? { status } : {} })
    .then((res) => res.data)
}

export function approveRefund(refundNo: string, reply?: string) {
  return http
    .post<Refund>(`/admin/refunds/${refundNo}/approve`, reply ? { reply } : {})
    .then((res) => res.data)
}
