import http from './http'
import type { Category } from '@/types'

export function fetchCategories() {
  return http.get<Category[]>('/categories').then((res) => res.data)
}
