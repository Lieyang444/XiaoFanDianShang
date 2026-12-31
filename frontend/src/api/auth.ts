import http from './http'
import type { AuthResponse, User } from '@/types'

export interface LoginPayload {
  username: string
  password: string
}

export function login(payload: LoginPayload) {
  return http.post<AuthResponse>('/auth/login', payload).then((res) => res.data)
}

export function fetchMe() {
  return http.get<User>('/users/me', { skipAuthHandler: true }).then((res) => res.data)
}
