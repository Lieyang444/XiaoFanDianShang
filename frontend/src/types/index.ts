export type UserStatus = 'active' | 'locked' | 'deleted'

export type Role = 'BUYER' | 'ADMIN'

export interface User {
  id: number
  username: string
  nickname: string
  email?: string | null
  role: Role
  status: UserStatus
  createdAt?: string
  avatarUrl?: string | null
  phone?: string | null
}

export interface AuthResponse {
  token: string
  user: User
}

export interface Category {
  id: number
  name: string
  sort: number
  createdAt?: string
}

export interface Product {
  id: number
  categoryId: number | null
  name: string
  description: string
  priceCents: number
  stock: number
  sales: number
  imageUrl: string | null
  status: number
  createdAt: string
  categoryName?: string | null
}

export interface ProductSavePayload {
  name: string
  description: string
  priceCents: number
  stock: number
  imageUrl: string | null
  categoryId: number | null
  status: number
}

export interface PageResponse<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export interface OrderItem {
  id: number
  productId: number
  productName: string
  imageUrl: string | null
  priceCents: number
  quantity: number
  reviewed: boolean
}

export type OrderStatus = 'PENDING_PAY' | 'PAID' | 'SHIPPED' | 'COMPLETED' | 'CANCELLED' | 'REFUNDING' | 'REFUNDED'

export interface Order {
  id: number
  orderNo: string
  userId: number
  username?: string | null
  totalAmountCents: number
  status: OrderStatus
  shippingAddress: string
  receiverName: string
  receiverPhone: string
  paymentMethod: string | null
  createdAt: string
  paidAt: string | null
  shippedAt: string | null
  completedAt: string | null
  cancelledAt: string | null
  refundedAt: string | null
  items: OrderItem[]
}

export type RefundStatus = 'PENDING' | 'APPROVED'

export interface Refund {
  id: number
  refundNo: string
  orderId: number
  orderNo: string
  userId: number
  username: string
  amountCents: number
  reason: string
  description: string
  status: RefundStatus
  reply: string | null
  createdAt: string
  processedAt: string | null
}

export interface AdminStats {
  userCount: number
  productCount: number
  orderCount: number
  pendingRefundCount: number
  totalSalesCents: number
}

export interface AdminUser {
  id: number
  username: string
  nickname: string
  email?: string | null
  role: Role
  status: UserStatus
  createdAt: string
  avatarUrl?: string | null
  phone?: string | null
}

export interface ApiError {
  error: {
    code: string
    message: string
    fieldErrors?: Record<string, string>
  }
}
