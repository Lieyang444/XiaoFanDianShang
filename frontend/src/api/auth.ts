import http from './http'
import type { AuthResponse, PhoneLoginPayload, SmsCodeResponse, User } from '@/types'

export type { PhoneLoginPayload }

export interface LoginPayload {
  username: string
  password: string
}

export function login(payload: LoginPayload) {
  return http.post<AuthResponse>('/auth/login', payload).then((res) => res.data)
}

export function sendSmsCode(phone: string) {
  return http.post<SmsCodeResponse>('/auth/sms-code', { phone }).then((res) => res.data)
}

export function phoneLogin(payload: PhoneLoginPayload) {
  return http.post<AuthResponse>('/auth/phone-login', payload).then((res) => res.data)
}

export function fetchMe() {
  return http.get<User>('/users/me', { skipAuthHandler: true }).then((res) => res.data)
}
