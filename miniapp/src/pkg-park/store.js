// 园区服务：数据来自 dipark 后台（/api/pk/v1），用微信手机号匹配后台登记的物业员工或租户档案登录。
// 物业员工按后台账号已有权限看到对应模块；租户只看到本企业的报修、访客、申请和账单。
import { reactive, computed } from 'vue'
import { parkRequest, parkToken } from '@/utils/request'

export const TWIN_URL = 'https://dipark.tech/twin-preview'
export const LOGIN_URL = '/pkg-park/login/index'

export const park = reactive({ intent: null, me: null })

export const api = {
  get: (url, params) => parkRequest('GET', url, params),
  post: (url, data) => parkRequest('POST', url, data),
}

// 每个页面 onShow 调用：未登录跳登录页；已登录刷新身份（权限在后台改动后即时生效）。
export async function ensureLogin() {
  if (!parkToken.get()) {
    uni.reLaunch({ url: LOGIN_URL })
    return null
  }
  park.me = await api.get('/me')
  return park.me
}

export function logout() {
  parkToken.clear()
  park.me = null
  uni.reLaunch({ url: LOGIN_URL })
}

export const caps = computed(() => park.me?.caps || {})

export function setIntent(intent) { park.intent = intent }
export function consumeIntent() {
  const value = park.intent
  park.intent = null
  return value
}

const ALL_TABS = [
  { key: 'home', text: '首页', url: '/pkg-park/home/index', icon: '/static/icons/list-building.png' },
  { key: 'vehicle', text: '通行', url: '/pkg-park/vehicle/index', icon: '/static/icons/dock-dispatch.png' },
  { key: 'iot', text: '物联', url: '/pkg-park/iot/index', icon: '/static/icons/list-shield.png', cap: 'iot' },
  { key: 'property', text: '物业', url: '/pkg-park/property/index', icon: '/static/icons/list-check.png' },
]
export const PARK_TABS = computed(() => ALL_TABS.filter(tab => !tab.cap || caps.value[tab.cap]))

// 园区页之间用 redirectTo 切换，保持页面栈只有一层，行为与底部标签一致。
export function goTab(key) {
  const tab = ALL_TABS.find(item => item.key === key)
  if (tab) uni.redirectTo({ url: tab.url })
}
export function openTwin() { uni.navigateTo({ url: '/pkg-park/twin/index' }) }
export function switchIdentity() { uni.reLaunch({ url: '/pages/entry/index?select=1' }) }

// ---------- 展示格式 ----------
const pad = n => String(n).padStart(2, '0')
function toDate(value) {
  if (!value) return null
  const d = new Date(String(value).replace(' ', 'T'))
  return Number.isNaN(d.getTime()) ? null : d
}
export function fmtTime(value) {
  const d = toDate(value)
  if (!d) return ''
  const now = new Date()
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  if (d.toDateString() === now.toDateString()) return '今天 ' + hm
  const y = new Date(now); y.setDate(now.getDate() - 1)
  if (d.toDateString() === y.toDateString()) return '昨天 ' + hm
  if (d.getFullYear() === now.getFullYear()) return `${d.getMonth() + 1}月${d.getDate()}日 ${hm}`
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}
export function fmtMoney(value) {
  const n = Number(value || 0)
  return n.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
export function today() {
  const d = new Date()
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

export const ORDER_STATUS = { 1: '待派单', 2: '待接单', 3: '处理中', 4: '待验收', 5: '已完成', 6: '已关闭', 7: '已超时' }
export const VISITOR_STATUS = { 1: '已预约', 2: '已到访', 3: '已离场', 4: '已取消' }
export const ALARM_STATUS = { 1: '新告警', 2: '已确认', 3: '处理中' }
export const ALARM_LEVEL = { 1: '低', 2: '中', 3: '高' }
export const DEVICE_STATUS = { 0: '未激活', 1: '在线', 2: '离线', 3: '故障', 4: '维护', 5: '停用' }
