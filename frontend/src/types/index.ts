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

export type ProductStatus = 'draft' | 'on' | 'off'

export interface Product {
  id: number
  categoryId: number | null
  categoryName?: string | null
  title: string
  subtitle: string
  description: string
  coverUrl: string
  detailImages: string[]
  priceCents: number
  stock: number
  stockAlert: number
  lowStock: boolean
  status: ProductStatus
  sortWeight: number
  sales: number
  createdBy: number | null
  createdAt: string
  updatedAt: string
}

export interface ProductCreatePayload {
  title: string
  subtitle: string
  description: string
  priceCents: number
  stock: number
  stockAlert: number
  coverUrl: string
  detailImages: string[]
  categoryId: number | null
  status: ProductStatus
  sortWeight: number
}

export type ProductUpdatePayload = Omit<ProductCreatePayload, 'stock'>

export interface StockLog {
  id: number
  productId: number
  beforeStock: number
  afterStock: number
  delta: number
  operatorId: number | null
  operatorName: string | null
  reason: string
  createdAt: string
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
  productTitle: string
  imageUrl: string | null
  unitPriceCents: number
  qty: number
  subtotalCents: number
  reviewed: boolean
}

export interface PaymentSummary {
  transactionId: string
  payChannel: string
  status: PaymentStatus
  paidAt: string
}

export type PaymentStatus = 'SUCCESS' | 'EXCEPTION' | 'REFUNDED'

export interface PaymentRecord {
  id: number
  orderId: number
  orderNo: string
  transactionId: string
  amountCents: number
  payChannel: string
  status: PaymentStatus
  paidAt: string
  createdAt: string
}

export type OrderStatus = 'PENDING_PAY' | 'PAID' | 'SHIPPED' | 'COMPLETED' | 'CANCELLED' | 'REFUNDING' | 'REFUNDED'

export interface Order {
  id: number
  orderNo: string
  userId: number
  username?: string | null
  totalAmountCents: number
  status: OrderStatus
  receiverAddress: string
  receiverName: string
  receiverPhone: string
  remark: string | null
  expiresAt: string
  shippingCompany: string | null
  shippingNo: string | null
  abnormalFlag: boolean
  abnormalReason: string | null
  paymentMethod: string | null
  createdAt: string
  paidAt: string | null
  shippedAt: string | null
  completedAt: string | null
  cancelledAt: string | null
  refundedAt: string | null
  payment: PaymentSummary | null
  items: OrderItem[]
}

export type RefundStatus = 'PENDING' | 'REFUNDING' | 'REFUNDED' | 'REJECTED' | 'FAILED'

export interface Refund {
  id: number
  refundNo: string
  orderId: number
  orderNo: string
  userId: number
  username: string
  amountCents: number
  reason: string
  description: string | null
  status: RefundStatus
  reply: string | null
  rejectReason: string | null
  operatorId: number | null
  reviewedAt: string | null
  wxRefundId: string | null
  failReason: string | null
  failCode: string | null
  retryCount: number
  preRefundOrderStatus: OrderStatus | null
  refundedAt: string | null
  createdAt: string
}

export interface OverviewMetrics {
  startAt: string
  endAt: string
  orderCount: number
  paidOrderCount: number
  paidGmvCents: number
  payConversionRate: number
  refundedOrderCount: number
  refundRate: number
}

export interface AdminStats {
  userCount: number
  productCount: number
  orderCount: number
  pendingRefundCount: number
  totalSalesCents: number
  today: OverviewMetrics
  last7Days: OverviewMetrics
  abnormalOrderCount: number
  openReconDiffCount: number
  failedRefundCount: number
  zeroStockProductCount: number
}

export type FunnelEventType =
  | 'PRODUCT_EXPOSURE'
  | 'PRODUCT_VIEW'
  | 'ORDER_CREATED'
  | 'PAY_SUCCESS'
  | 'ORDER_SHIPPED'
  | 'REPURCHASE'

export interface FunnelEvent {
  id: number
  eventId: string
  userId: number | null
  eventType: FunnelEventType | string
  orderNo: string | null
  productId: number | null
  payload: unknown
  createdAt: string
}

export type ReconDiffType = 'LOCAL_ONLY' | 'WX_ONLY' | 'AMOUNT_MISMATCH'

export type ReconDiffStatus = 'OPEN' | 'RESOLVED'

export interface ReconDiff {
  id: number
  bizDate: string
  transactionId: string
  orderNo: string | null
  diffType: ReconDiffType
  localAmountCents: number | null
  wxAmountCents: number | null
  status: ReconDiffStatus
  createdAt: string
  updatedAt: string
}

export interface ReconRunResult {
  bizDate: string
  localCount: number
  wechatCount: number
  matchedCount: number
  diffCount: number
  localOnlyCount: number
  wxOnlyCount: number
  amountMismatchCount: number
  durationMs: number
  status: string
}

export interface AuditLog {
  id: number
  operatorId: number | null
  operatorName: string | null
  action: string
  targetType: string
  targetId: number
  beforeValue: unknown
  afterValue: unknown
  createdAt: string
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

export interface ApiResponse<T> {
  code: string
  message: string
  data: T
}

export type PostStatus = 'draft' | 'published'

export interface Post {
  id: number
  authorId: number
  title: string
  content: string
  coverImage: string | null
  tags: string[]
  status: PostStatus
  createdAt: string
  updatedAt: string
}

export interface PostSavePayload {
  title: string
  content: string
  coverImage?: string | null
  tags?: string[]
  status?: PostStatus
}

export interface ApiError {
  error: {
    code: string
    message: string
    fieldErrors?: Record<string, string>
  }
}

export interface SmsCodeResponse {
  expiresInSeconds: number
  mockCode: string | null
}

export interface PhoneLoginPayload {
  phone: string
  code: string
}

export interface BuyerProduct {
  id: number
  categoryId: number | null
  categoryName?: string | null
  title: string
  subtitle: string
  coverUrl: string
  priceCents: number
  stock: number
  soldOut: boolean
  sales: number
  createdAt: string
}

export interface BuyerProductDetail extends BuyerProduct {
  description: string
  detailImages: string[]
}

export interface ProductDetailResponse {
  product: BuyerProductDetail
  ratingAvg: number | null
  reviewCount: number
}

export interface UserAddress {
  id: number
  userId: number
  receiverName: string
  phone: string
  region: string
  detailAddress: string
  isDefault: number
  createdAt: string
}

export interface AddressPayload {
  receiverName: string
  phone: string
  region: string
  detailAddress: string
  isDefault: boolean
}

export interface OrderCreatePayload {
  addressId: number
  productId: number
  quantity: number
  contactPhone: string
  remark?: string | null
}

export interface PayParams {
  appId: string
  timeStamp: string
  nonceStr: string
  packageValue: string
  signType: string
  paySign: string
}

export interface PayResponse {
  order: Order
  payParams: PayParams | null
}

export interface FunnelEventPayload {
  eventId: string
  eventType: 'PRODUCT_EXPOSURE' | 'PRODUCT_VIEW'
  productId: number
  payload?: Record<string, unknown>
}

export interface Review {
  id: number
  orderId: number
  userId: number
  productId: number
  productName: string | null
  productImageUrl: string | null
  rating: number
  content: string
  nickname: string
  images: string[]
  createdAt: string
}

export interface ReviewPayload {
  rating: number
  content?: string
  images?: string[]
}

export interface ReviewImageUploadResponse {
  url: string
}
