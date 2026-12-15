// 园区服务：数据来自 dipark 后台（/api/pk/v1），用微信手机号匹配后台登记的物业员工或租户档案登录。
// 物业员工按后台账号已有权限看到对应模块；租户只看到本企业的报修、访客、申请和账单。
import { reactive, computed } from 'vue'
import { parkRequest, parkToken } from '@/utils/request'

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

// 两类人两套导航：客户（入驻企业）来办事，物业一线来干活。管理看板、物联大屏、3D 孪生留在 PC 后台。
const ALL_TABS = [
  { key: 'home', text: '服务', url: '/pkg-park/home/index', icon: '/static/icons/list-building.png', who: 'tenant' },
  { key: 'property', text: '报修申请', url: '/pkg-park/property/index', icon: '/static/icons/list-check.png', who: 'tenant' },
  { key: 'vehicle', text: '访客', url: '/pkg-park/vehicle/index', icon: '/static/icons/list-users.png', who: 'tenant' },
  { key: 'home', text: '今日', url: '/pkg-park/home/index', icon: '/static/icons/list-building.png', who: 'staff' },
  { key: 'patrol', text: '巡检', url: '/pkg-park/patrol/index', icon: '/static/icons/list-shield.png', who: 'staff', cap: 'inspection' },
  { key: 'orders', text: '工单', url: '/pkg-park/orders/index', icon: '/static/icons/list-check.png', who: 'staff' },
  { key: 'vehicle', text: '门岗', url: '/pkg-park/vehicle/index', icon: '/static/icons/dock-dispatch.png', who: 'staff', gate: true },
]
export const isStaff = computed(() => park.me?.kind === 'staff')
const canGate = c => c.vehicles || c.vehicleEnter || c.visitorOps || c.visitorsAll
export const PARK_TABS = computed(() => ALL_TABS.filter(tab =>
  tab.who === (isStaff.value ? 'staff' : 'tenant')
  && (!tab.cap || caps.value[tab.cap])
  && (!tab.gate || canGate(caps.value))))

// 园区页之间用 redirectTo 切换，保持页面栈只有一层，行为与底部标签一致。
export function goTab(key) {
  const tab = PARK_TABS.value.find(item => item.key === key) || ALL_TABS.find(item => item.key === key)
  if (tab) uni.redirectTo({ url: tab.url })
}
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
export const TASK_STATUS = { PENDING: '待开始', IN_PROGRESS: '进行中', COMPLETED: '已完成', OVERDUE: '已超时' }
export const ALARM_LEVEL = { 1: '低', 2: '中', 3: '高' }
