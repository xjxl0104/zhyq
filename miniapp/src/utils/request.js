// 统一请求:带 token、解 Result 包、401 跳登录。伙伴端 /api/mp/v1/**，云仓端 /api/wh/v1/**。
import { createNetworkError } from './network-error.mjs'
const injectedBase = typeof __ZHYQ_MP_API_BASE__ === 'string' ? __ZHYQ_MP_API_BASE__ : ''
const injectedWhBase = typeof __ZHYQ_WH_API_BASE__ === 'string' ? __ZHYQ_WH_API_BASE__ : ''
const BASE = injectedBase || import.meta.env.VITE_API_BASE || '/api/mp/v1'
const WH_BASE = injectedWhBase || import.meta.env.VITE_WH_API_BASE || '/api/wh/v1'
const injectedPkBase = typeof __ZHYQ_PK_API_BASE__ === 'string' ? __ZHYQ_PK_API_BASE__ : ''
const PK_BASE = injectedPkBase || import.meta.env.VITE_PK_API_BASE || '/api/pk/v1'

export const token = {
  get: () => uni.getStorageSync('mp_token') || '',
  set: (t) => uni.setStorageSync('mp_token', t),
  clear: () => uni.removeStorageSync('mp_token')
}

export const warehouseToken = {
  get: () => uni.getStorageSync('wh_token') || '',
  set: (t) => uni.setStorageSync('wh_token', t),
  clear: () => uni.removeStorageSync('wh_token')
}

// 园区服务（物业员工 / 租户）登录令牌，与全民营销、云仓的令牌互不影响。
export const parkToken = {
  get: () => uni.getStorageSync('pk_token') || '',
  set: (t) => uni.setStorageSync('pk_token', t),
  clear: () => uni.removeStorageSync('pk_token')
}

function sessionError(auth, sentToken, loginPath, statusCode, bodyCode) {
  // A late response from the previous login must not clear or expose the next account's session.
  if (auth.get() !== sentToken) return new Error('登录状态已变化，请重新打开页面')
  if (statusCode === 401 || bodyCode === 401) {
    auth.clear()
    uni.reLaunch({ url: loginPath })
    return new Error('请先登录')
  }
  return null
}

function requestWith(base, auth, loginPath, method, url, data = {}, anonymous = false) {
  const sentToken = anonymous ? null : auth.get()
  const publicIntake = anonymous || base === BASE && ['GET', 'POST'].includes(method) && /^\/public\/referral\/[a-f0-9]{32}$/.test(url)
  const publicAuth = publicIntake || /^\/auth\/(quick-login|wx-login|bind-phone|password-login|password-register)$/.test(url)
  return new Promise((resolve, reject) => {
    uni.request({
      url: base + url,
      method,
      // 微信 GET 会把 undefined/null 序列化为文字，导致 Integer 等后端参数绑定失败。
      data: method === 'GET' ? Object.fromEntries(Object.entries(data || {}).filter(([, value]) => value != null)) : data,
      timeout: 15000,
      header: { 'Content-Type': 'application/json', ...(!publicIntake && sentToken ? { Authorization: 'Bearer ' + sentToken } : {}) },
      success: ({ statusCode, data: body }) => {
        const authError = !publicAuth && sessionError(auth, sentToken, loginPath, statusCode, body?.code)
        if (authError) return reject(authError)
        if (body && body.code === 0) return resolve(body.data)
        const msg = (body && body.message) || `请求失败 ${statusCode}`
        uni.showToast({ title: msg, icon: 'none', duration: 2500 })
        const error = new Error(msg)
        error.code = body?.code || statusCode
        reject(error)
      },
      fail: (e) => {
        const error = createNetworkError(e)
        uni.showToast({ title: error.message, icon: 'none', duration: 2500 })
        reject(error)
      }
    })
  })
}
export function request(method, url, data = {}) {
  return requestWith(BASE, token, '/pages/login/index', method, url, data)
}
export function publicQuoteRequest(method, tokenValue, data) {
  if (!/^[a-f0-9]{32}$/.test(tokenValue) || !['GET', 'POST'].includes(method)) return Promise.reject(new Error('报价填写入口无效'))
  const quoteBase = BASE.replace(/\/mp\/v1\/?$/, '/open/quote-intake')
  return requestWith(quoteBase, token, '', method, '/' + tokenValue, data, true)
}
export function publicCalcRequest(path, data = {}) {
  const calcBase = BASE.replace(/\/mp\/v1\/?$/, '/open/public-calc')
  return requestWith(calcBase, token, '', 'POST', path, data, true)
}
export function warehouseRequest(method, url, data = {}) {
  return requestWith(WH_BASE, warehouseToken, '/pages/warehouse-login/index', method, url, data)
}
export function parkRequest(method, url, data = {}) {
  return requestWith(PK_BASE, parkToken, '/pkg-park/login/index', method, url, data)
}
export const get = (url, params) => request('GET', url, params)
export const post = (url, data) => request('POST', url, data)
export const put = (url, data) => request('PUT', url, data)
export const whGet = (url, params) => warehouseRequest('GET', url, params)
export const whPost = (url, data) => warehouseRequest('POST', url, data)
export const whPut = (url, data) => warehouseRequest('PUT', url, data)

// 园区服务现场照片（巡检打卡 / 工单完工），返回 { id }。
export function uploadParkPhoto(filePath, purpose) {
  const sentToken = parkToken.get()
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: PK_BASE + '/photos', filePath, name: 'file', formData: { purpose },
      header: { Authorization: 'Bearer ' + sentToken },
      success: ({ statusCode, data }) => {
        let body
        try { body = typeof data === 'string' ? JSON.parse(data) : data } catch (_) { /* handled below */ }
        const authError = sessionError(parkToken, sentToken, '/pkg-park/login/index', statusCode, body?.code)
        if (authError) return reject(authError)
        if (statusCode === 200 && body?.code === 0) return resolve(body.data)
        const message = body?.message || '照片上传失败，请重试'
        uni.showToast({ title: message, icon: 'none' }); reject(new Error(message))
      },
      fail: e => { const error = createNetworkError(e); uni.showToast({ title: error.message, icon: 'none' }); reject(error) }
    })
  })
}

// 营销伙伴端文件上传（动作证据），返回接口数据；失败时 reject 带服务端原因的 Error。
export function uploadMpFile(filePath, url, formData = {}) {
  const sentToken = token.get()
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: BASE + url, filePath, name: 'file', formData,
      header: { Authorization: 'Bearer ' + sentToken },
      success: ({ statusCode, data }) => {
        let body
        try { body = typeof data === 'string' ? JSON.parse(data) : data } catch (_) { /* handled below */ }
        const authError = sessionError(token, sentToken, '/pages/login/index', statusCode, body?.code)
        if (authError) return reject(authError)
        if (statusCode === 200 && body?.code === 0) return resolve(body.data)
        reject(new Error(body?.message || `上传失败 ${statusCode}`))
      },
      fail: e => reject(createNetworkError(e))
    })
  })
}

export async function downloadMpEvidenceFile(fileRef) {
  const raw = String(fileRef || '').trim()
  const match = raw.match(/^(?:file:)?([1-9]\d*)$/)
  if (!match) throw new Error('证据文件引用无效')
  const fileId = match[1]
  const sentToken = token.get()
  const url = BASE + '/actions/evidence/file/' + fileId
  // #ifdef H5
  const res = await fetch(url, { headers: { Authorization: 'Bearer ' + sentToken } }).catch(e => { throw createNetworkError(e) })
  const authError = sessionError(token, sentToken, '/pages/login/index', res.status)
  if (authError) throw authError
  if (!res.ok || res.headers.get('content-type')?.includes('application/json')) throw new Error('证据文件读取失败或无权访问')
  return URL.createObjectURL(await res.blob())
  // #endif
  // #ifdef MP-WEIXIN
  return new Promise((resolve, reject) => uni.downloadFile({
    url,
    header: { Authorization: 'Bearer ' + sentToken },
    success: r => {
      const authError = sessionError(token, sentToken, '/pages/login/index', r.statusCode)
      if (authError) return reject(authError)
      if (r.statusCode !== 200 || !r.tempFilePath) {
        return reject(new Error('证据文件读取失败或无权访问'))
      }
      const headers = r.header || {}
      const ctKey = Object.keys(headers).find(k => k.toLowerCase() === 'content-type')
      const contentType = String(ctKey ? headers[ctKey] : '').toLowerCase()
      if (contentType.includes('application/json') || contentType.includes('text/html') || contentType.includes('text/plain')) {
        return reject(new Error('证据文件读取失败或服务正在更新，请稍后重试'))
      }
      const cdKey = Object.keys(headers).find(k => k.toLowerCase() === 'content-disposition')
      const disposition = String(cdKey ? headers[cdKey] : '')
      const extFromCd = disposition.match(/filename="?[^";]*\.([a-z0-9]{2,5})"?/i)?.[1]?.toLowerCase() || ''
      const extFromCt = contentType.includes('audio/mp4') || contentType.includes('m4a') ? 'm4a'
        : contentType.includes('audio/mpeg') ? 'mp3'
        : contentType.includes('audio/aac') ? 'aac'
        : contentType.includes('audio/amr') ? 'amr'
        : contentType.includes('audio/wav') ? 'wav'
        : contentType.includes('image/png') ? 'png'
        : contentType.includes('image/jpeg') ? 'jpg' : ''
      const ext = extFromCd || extFromCt
      const hasExt = /\.[a-z0-9]{2,5}$/i.test(r.tempFilePath)
      if (ext && !hasExt && typeof wx !== 'undefined' && wx.env?.USER_DATA_PATH && typeof wx.getFileSystemManager === 'function') {
        const targetPath = `${wx.env.USER_DATA_PATH}/ev_${fileId}_${Date.now()}.${ext}`
        try {
          wx.getFileSystemManager().copyFile({
            srcPath: r.tempFilePath,
            destPath: targetPath,
            success: () => resolve(targetPath),
            fail: () => resolve(r.tempFilePath)
          })
          return
        } catch (_) {
          // 回退到临时路径
        }
      }
      resolve(r.tempFilePath)
    },
    fail: e => reject(createNetworkError(e))
  }))
  // #endif
}

export function uploadWarehouseFile(filePath, name) {
  const sentToken = warehouseToken.get()
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: WH_BASE + '/files/upload', filePath, name: 'file',
      header: { Authorization: 'Bearer ' + sentToken },
      success: ({ statusCode, data }) => {
        let body
        try { body = typeof data === 'string' ? JSON.parse(data) : data } catch (_) { /* handled below */ }
        const authError = sessionError(warehouseToken, sentToken, '/pages/warehouse-login/index', statusCode, body?.code)
        if (authError) return reject(authError)
        if (statusCode === 200 && body?.code === 0) return resolve(body.data)
        const message = body?.message || '文件上传失败，请重试'
        uni.showToast({ title: message, icon: 'none' }); reject(new Error(message))
      },
      fail: e => reject(createNetworkError(e))
    })
  })
}

export async function openWarehouseFile(id, name = '附件') {
  const sentToken = warehouseToken.get()
  // #ifdef H5
  const response = await fetch(WH_BASE + '/files/' + id, { headers: { Authorization: 'Bearer ' + sentToken } }).catch(e => { throw createNetworkError(e) })
  const authError = sessionError(warehouseToken, sentToken, '/pages/warehouse-login/index', response.status)
  if (authError) throw authError
  if (!response.ok || response.headers.get('content-type')?.includes('application/json')) throw new Error('附件读取失败或无权访问')
  const url = URL.createObjectURL(await response.blob())
  const link = document.createElement('a'); link.href = url; link.download = name; link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
  return
  // #endif
  // #ifdef MP-WEIXIN
  const result = await new Promise((resolve, reject) => uni.downloadFile({
    url: WH_BASE + '/files/' + id,
    header: { Authorization: 'Bearer ' + sentToken },
    success: r => {
      const authError = sessionError(warehouseToken, sentToken, '/pages/warehouse-login/index', r.statusCode)
      if (authError) return reject(authError)
      r.statusCode === 200 ? resolve(r) : reject(new Error('附件读取失败或无权访问'))
    },
    fail: e => reject(createNetworkError(e))
  }))
  const ext = name.split('.').pop().toLowerCase()
  if (['jpg', 'jpeg', 'png'].includes(ext)) {
    await uni.previewImage({ urls: [result.tempFilePath] })
  } else {
    await uni.openDocument({ filePath: result.tempFilePath, fileType: ext, showMenu: true })
  }
  // #endif
}

export const downloadInvitationCode = (env = 'release') => downloadPartnerCode('/poster/code', env)
export const downloadReferralCode = (env = 'release') => downloadPartnerCode('/referral-link/code', env)
export const downloadQuoteCode = (id, env) => downloadPartnerCode('/quote/customers/' + encodeURIComponent(id) + '/code', env)
async function downloadPartnerCode(path, env) {
  if (!['release', 'trial', 'develop'].includes(env)) throw new Error('小程序版本无效')
  const sentToken = token.get()
  // #ifdef H5
  const res = await fetch(BASE + path + '?env=' + env, { headers: { Authorization: 'Bearer ' + sentToken } }).catch(e => { throw createNetworkError(e) })
  const authError = sessionError(token, sentToken, '/pages/login/index', res.status)
  if (authError) throw authError
  if (!res.ok || !res.headers.get('content-type')?.startsWith('image/')) {
    let body; try { body = await res.json() } catch (_) { /* use fallback */ }
    const bodyAuthError = sessionError(token, sentToken, '/pages/login/index', res.status, body?.code)
    if (bodyAuthError) throw bodyAuthError
    throw new Error(body?.message || '二维码生成失败，可先分享卡片')
  }
  return URL.createObjectURL(await res.blob())
  // #endif
  // #ifdef MP-WEIXIN
  return new Promise((resolve, reject) => uni.downloadFile({
    url: BASE + path + '?env=' + env, header: { Authorization: 'Bearer ' + sentToken },
    success: r => {
      const authError = sessionError(token, sentToken, '/pages/login/index', r.statusCode)
      if (authError) return reject(authError)
      if (r.statusCode !== 200) return reject(new Error('二维码生成失败，可先分享卡片'))
      uni.getImageInfo({src:r.tempFilePath,success:()=>resolve(r.tempFilePath),fail:()=>reject(new Error('二维码尚不可用，请稍后重试；可先分享卡片'))})
    }, fail: e => reject(createNetworkError(e))
  }))
  // #endif
}
