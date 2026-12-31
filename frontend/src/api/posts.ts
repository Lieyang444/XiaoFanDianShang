import http, { parseResponse } from './http'
import type { ApiResponse, PageResponse, Post, PostSavePayload } from '@/types'

/**
 * 公开文章列表：仅返回 status=published，按 createdAt DESC, id DESC 排序。
 * 后端分页参数 page 从 1 起、size 默认 20、超过 50 钳制为 50。
 */
export function fetchPosts(page = 1, size = 20): Promise<PageResponse<Post>> {
  return http
    .get<ApiResponse<PageResponse<Post>>>('/posts', { params: { page, size } })
    .then((res) => parseResponse(res.data))
}

/** 公开文章详情：草稿与不存在统一 404 NOT_FOUND。 */
export function fetchPost(id: number | string): Promise<Post> {
  return http
    .get<ApiResponse<Post>>(`/posts/${encodeURIComponent(String(id))}`)
    .then((res) => parseResponse(res.data))
}

/** 创建文章：写接口由 http 拦截器自动附加 Bearer 与 Idempotency-Key。 */
export function createPost(payload: PostSavePayload): Promise<Post> {
  return http.post<ApiResponse<Post>>('/posts', payload).then((res) => parseResponse(res.data))
}
