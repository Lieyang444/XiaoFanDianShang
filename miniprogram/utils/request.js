const BASE_URL = 'http://localhost:8080'
const WRITE_METHODS = ['POST', 'PUT', 'PATCH', 'DELETE']
const AUTH_PATHS = ['/api/auth/login', '/api/auth/wechat-login']

function generateIdempotencyKey() {
  const random = Math.random().toString(36).slice(2, 12)
  return 'mp-' + Date.now().toString(36) + '-' + random
}

function getToken() {
  const app = getApp()
  if (app && app.globalData && app.globalData.token) {
    return app.globalData.token
  }
  return wx.getStorageSync('token') || ''
}

function clearSession() {
  const app = getApp()
  if (app && typeof app.setSession === 'function') {
    app.setSession('', null)
  } else {
    wx.removeStorageSync('token')
    wx.removeStorageSync('user')
  }
}

function redirectToLogin() {
  wx.navigateTo({
    url: '/pages/profile/profile',
    fail() {
      wx.switchTab({ url: '/pages/profile/profile' })
    }
  })
}

/**
 * 统一请求封装：
 * - 自动附加 Bearer token；
 * - 所有写接口（两个登录入口除外）自动携带 Idempotency-Key，可通过 options.idempotencyKey 复用；
 * - 401 时清除会话并引导到「我的」页登录；
 * - 统一解析 { error: { code, message, fieldErrors } } 错误契约。
 */
function request(options) {
  const method = (options.method || 'GET').toUpperCase()
  const url = options.url
  const header = Object.assign({ 'Content-Type': 'application/json' }, options.header || {})
  const token = getToken()
  if (token && options.auth !== false) {
    header.Authorization = 'Bearer ' + token
  }
  const isAuthPath = AUTH_PATHS.indexOf(url.split('?')[0]) >= 0
  if (WRITE_METHODS.indexOf(method) >= 0 && !isAuthPath) {
    header['Idempotency-Key'] = options.idempotencyKey || generateIdempotencyKey()
  }
  const baseUrl = (getApp() && getApp().globalData && getApp().globalData.baseUrl) || BASE_URL
  return new Promise((resolve, reject) => {
    wx.request({
      url: baseUrl + url,
      method: method,
      data: options.data,
      header: header,
      success(res) {
        const status = res.statusCode
        const body = res.data
        if (status >= 200 && status < 300) {
          resolve(body)
          return
        }
        const errorBody = body && body.error ? body.error : {}
        const error = new Error(errorBody.message || '请求失败（' + status + '）')
        error.code = errorBody.code
        error.status = status
        error.fieldErrors = errorBody.fieldErrors || {}
        if (status === 401 && !isAuthPath) {
          clearSession()
          redirectToLogin()
        }
        reject(error)
      },
      fail(err) {
        const error = new Error((err && err.errMsg) || '网络异常，请稍后重试')
        error.code = 'NETWORK_ERROR'
        reject(error)
      }
    })
  })
}

function get(url, data) {
  return request({ url: url, method: 'GET', data: data })
}

function post(url, data, options) {
  return request(Object.assign({ url: url, method: 'POST', data: data || {} }, options || {}))
}

function put(url, data, options) {
  return request(Object.assign({ url: url, method: 'PUT', data: data || {} }, options || {}))
}

function del(url, options) {
  return request(Object.assign({ url: url, method: 'DELETE' }, options || {}))
}

/**
 * 微信小程序登录：wx.login 获取 code -> POST /api/auth/wechat-login。
 */
function wechatLogin(nickname) {
  return new Promise((resolve, reject) => {
    wx.login({
      success(res) {
        if (!res.code) {
          reject(new Error('获取微信登录凭证失败'))
          return
        }
        const payload = { code: res.code }
        if (nickname) {
          payload.nickname = nickname
        }
        post('/api/auth/wechat-login', payload)
          .then((data) => {
            const app = getApp()
            if (app && typeof app.setSession === 'function') {
              app.setSession(data.token, data.user)
            }
            resolve(data)
          })
          .catch(reject)
      },
      fail() {
        reject(new Error('微信登录失败'))
      }
    })
  })
}

module.exports = {
  BASE_URL,
  generateIdempotencyKey,
  request,
  get,
  post,
  put,
  del,
  wechatLogin,
  clearSession
}
