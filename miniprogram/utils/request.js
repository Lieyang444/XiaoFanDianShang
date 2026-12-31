const BASE_URL = 'http://localhost:8080'
const WRITE_METHODS = ['POST', 'PUT', 'PATCH', 'DELETE']
const AUTH_PATHS = ['/api/auth/login', '/api/auth/wechat-login']

let silentLoginPromise = null
let lastRedirectAt = 0

function generateIdempotencyKey() {
  const random = Math.random().toString(36).slice(2, 12)
  return 'mp-' + Date.now().toString(36) + '-' + random
}

function getBaseUrl() {
  const app = getApp()
  if (app && app.globalData && app.globalData.baseUrl) {
    return app.globalData.baseUrl
  }
  return BASE_URL
}

function resolveImageUrl(url) {
  if (!url) {
    return ''
  }
  const text = String(url)
  if (text.indexOf('http://') === 0 || text.indexOf('https://') === 0) {
    return text
  }
  if (text.indexOf('/') === 0) {
    return getBaseUrl() + text
  }
  return text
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

function loginFailureMessage(error) {
  if (!error) {
    return '登录已过期，请重新授权登录'
  }
  if (error.code === 'ACCOUNT_LOCKED') {
    return '账号已被锁定，请联系平台管理员'
  }
  if (error.code === 'ACCOUNT_DELETED') {
    return '账号已注销'
  }
  if (error.code === 'WECHAT_LOGIN_FAILED') {
    return '微信登录失败，请稍后重试'
  }
  if (error.code === 'NETWORK_ERROR') {
    return '网络异常，请稍后重试'
  }
  return error.message || '登录已过期，请重新授权登录'
}

function redirectToLogin(message, code) {
  const app = getApp()
  if (app && app.globalData) {
    app.globalData.loginNotice = { message: message || '', code: code || '' }
  }
  const now = Date.now()
  if (now - lastRedirectAt < 1500) {
    return
  }
  lastRedirectAt = now
  if (message) {
    wx.showToast({ title: message, icon: 'none' })
  }
  wx.navigateTo({
    url: '/pages/profile/profile',
    fail() {
      wx.switchTab({ url: '/pages/profile/profile' })
    }
  })
}

function failReauth(error) {
  clearSession()
  const message = loginFailureMessage(error)
  redirectToLogin(message, error && error.code)
}

function isAuthPath(url) {
  return AUTH_PATHS.indexOf(String(url).split('?')[0]) >= 0
}

function parseErrorBody(body, status, fallbackMessage) {
  const errorBody = body && body.error ? body.error : {}
  const error = new Error(errorBody.message || fallbackMessage || '请求失败（' + status + '）')
  error.code = errorBody.code
  error.status = status
  error.fieldErrors = errorBody.fieldErrors || {}
  return error
}

/**
 * 静默重新登录（单飞）：wx.login 获取新 code -> POST /api/auth/wechat-login -> 保存新会话。
 * 同一时刻多个 401 共享同一个 Promise，只触发一次登录。
 */
function rawWechatLogin() {
  return new Promise((resolve, reject) => {
    wx.login({
      success(res) {
        if (!res.code) {
          reject(new Error('获取微信登录凭证失败'))
          return
        }
        wx.request({
          url: getBaseUrl() + '/api/auth/wechat-login',
          method: 'POST',
          data: { code: res.code },
          header: { 'Content-Type': 'application/json' },
          success(loginRes) {
            const status = loginRes.statusCode
            const data = loginRes.data
            if (status >= 200 && status < 300 && data && data.token) {
              const app = getApp()
              if (app && typeof app.setSession === 'function') {
                app.setSession(data.token, data.user)
              }
              resolve(data)
              return
            }
            reject(parseErrorBody(data, status, '微信登录失败'))
          },
          fail(err) {
            const error = new Error((err && err.errMsg) || '网络异常，请稍后重试')
            error.code = 'NETWORK_ERROR'
            reject(error)
          }
        })
      },
      fail() {
        reject(new Error('微信登录失败'))
      }
    })
  })
}

function silentRelogin() {
  if (!silentLoginPromise) {
    clearSession()
    silentLoginPromise = rawWechatLogin().then(
      (data) => {
        silentLoginPromise = null
        return data
      },
      (error) => {
        silentLoginPromise = null
        throw error
      }
    )
  }
  return silentLoginPromise
}

function sendRequest(options, method, baseHeader, retried) {
  const header = Object.assign({}, baseHeader)
  const token = getToken()
  if (token && options.auth !== false) {
    header.Authorization = 'Bearer ' + token
  }
  return new Promise((resolve, reject) => {
    wx.request({
      url: getBaseUrl() + options.url,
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
        const error = parseErrorBody(body, status)
        const authPath = isAuthPath(options.url)
        if (status === 401 && !authPath && options.auth !== false) {
          if (error.code === 'ACCOUNT_DELETED' || retried) {
            failReauth(error)
            reject(error)
            return
          }
          silentRelogin()
            .then(() => {
              sendRequest(options, method, baseHeader, true).then(resolve, reject)
            })
            .catch((loginError) => {
              failReauth(loginError)
              reject(error)
            })
          return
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

/**
 * 统一请求封装：
 * - 自动附加 Bearer token；
 * - 所有写接口（两个登录入口除外）自动携带 Idempotency-Key，可通过 options.idempotencyKey 复用；
 * - 401（非登录接口）清除会话并单飞静默重新登录，成功后复用原 Idempotency-Key 重试原请求一次；
 * - 静默登录失败或重试仍 401 时不再自动重试，跳转「我的」页并提示；
 * - 统一解析 { error: { code, message, fieldErrors } } 错误契约。
 */
function request(options) {
  const method = (options.method || 'GET').toUpperCase()
  const header = Object.assign({ 'Content-Type': 'application/json' }, options.header || {})
  if (WRITE_METHODS.indexOf(method) >= 0 && !isAuthPath(options.url)) {
    header['Idempotency-Key'] = options.idempotencyKey || generateIdempotencyKey()
  }
  return sendRequest(options, method, header, false)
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
 * 文件上传（multipart/form-data）：自动附加 Bearer 与 Idempotency-Key。
 */
function upload(url, filePath, options) {
  const opts = options || {}
  const header = {}
  const token = getToken()
  if (token) {
    header.Authorization = 'Bearer ' + token
  }
  header['Idempotency-Key'] = opts.idempotencyKey || generateIdempotencyKey()
  return new Promise((resolve, reject) => {
    wx.uploadFile({
      url: getBaseUrl() + url,
      filePath: filePath,
      name: opts.name || 'file',
      header: header,
      success(res) {
        let body = res.data
        if (typeof body === 'string') {
          try {
            body = JSON.parse(body)
          } catch (e) {
            body = null
          }
        }
        const status = res.statusCode
        if (status >= 200 && status < 300) {
          resolve(body)
          return
        }
        const error = parseErrorBody(body, status, '上传失败（' + status + '）')
        if (status === 401) {
          failReauth(error)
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

/**
 * 微信小程序登录：wx.login 获取 code -> POST /api/auth/wechat-login。
 * profile 可为字符串昵称，或 { nickname, avatarUrl }。
 */
function wechatLogin(profile) {
  const payloadExtra = {}
  if (typeof profile === 'string' && profile) {
    payloadExtra.nickname = profile
  } else if (profile && typeof profile === 'object') {
    if (profile.nickname) {
      payloadExtra.nickname = profile.nickname
    }
    if (profile.avatarUrl) {
      payloadExtra.avatarUrl = profile.avatarUrl
    }
  }
  return new Promise((resolve, reject) => {
    wx.login({
      success(res) {
        if (!res.code) {
          reject(new Error('获取微信登录凭证失败'))
          return
        }
        const payload = Object.assign({ code: res.code }, payloadExtra)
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
  getToken,
  request,
  get,
  post,
  put,
  del,
  upload,
  resolveImageUrl,
  wechatLogin,
  clearSession
}
