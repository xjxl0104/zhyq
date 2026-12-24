import axios from 'axios'
import { ElMessage } from 'element-plus'
import request from '@/utils/request'

// 设备
export const deviceApi = {
  page: (params) => request.get('/iot/device/page', { params }),
  list: () => request.get('/iot/device/list'),
  stats: () => request.get('/iot/device/stats'),
  add: (data) => request.post('/iot/device', data),
  update: (data) => request.put('/iot/device', data),
  remove: (id) => request.delete(`/iot/device/${id}`)
}

// 告警
export const alarmApi = {
  page: (params) => request.get('/iot/alarm/page', { params }),
  add: (data) => request.post('/iot/alarm', data),
  update: (data) => request.put('/iot/alarm', data),
  remove: (id) => request.delete(`/iot/alarm/${id}`),
  confirm: (id) => request.post(`/iot/alarm/${id}/confirm`),
  close: (id) => request.post(`/iot/alarm/${id}/close`)
}

// 点位
export const pointApi = {
  page: (params) => request.get('/iot/point/page', { params }),
  add: (data) => request.post('/iot/point', data),
  update: (data) => request.put('/iot/point', data),
  remove: (id) => request.delete(`/iot/point/${id}`)
}

// 通道
export const channelApi = {
  page: (params) => request.get('/iot/channel/page', { params }),
  list: (deviceId) => request.get('/iot/channel/list', { params: { deviceId } }),
  add: (data) => request.post('/iot/channel', data),
  update: (data) => request.put('/iot/channel', data),
  remove: (id) => request.delete(`/iot/channel/${id}`)
}

// 厂商配置
export const vendorApi = {
  page: (params) => request.get('/iot/vendor/page', { params }),
  add: (data) => request.post('/iot/vendor', data),
  update: (data) => request.put('/iot/vendor', data),
  remove: (id) => request.delete(`/iot/vendor/${id}`),
  test: (id) => request.post(`/iot/vendor/${id}/test`)
}

// 智能安防视频（海康 iSecure Center 按需取流）
export const cameraApi = {
  configStatus: () => request.get('/iot/camera/config-status'),
  saveConfig: (data) => request.post('/iot/camera/config', data),
  regions: (refresh = false) => request.get('/iot/camera/regions', { params: { refresh } }),
  list: (params) => request.get('/iot/camera/list', { params }),
  sync: (data = {}) => request.post('/iot/camera/sync', data),
  previewUrl: (data) => request.post('/iot/camera/preview-url', data),
  playbackUrl: (data) => request.post('/iot/camera/playback-url', data),
  ptz: (data) => request.post('/iot/camera/ptz', data)
}

// 门禁梯控（海康 iSecure Center ACS / ACPS）
const HIK_QUERY_OPT = { timeout: 60000 }
const HIK_BATCH_OPT = { timeout: 180000 }

export const accessApi = {
  overview: () => request.get('/iot/access/overview', HIK_QUERY_OPT),
  doors: (params) => request.get('/iot/access/doors', { params, ...HIK_QUERY_OPT }),
  elevators: (params) => request.get('/iot/access/elevators', { params, ...HIK_QUERY_OPT }),
  controlDoor: (data) => request.post('/iot/access/doors/control', data, HIK_QUERY_OPT),
  events: (params) => request.get('/iot/access/events', { params, ...HIK_QUERY_OPT }),
  eventPictureBlob: (params) => request.get('/iot/access/event-picture', { params, responseType: 'blob', ...HIK_QUERY_OPT }),
  persons: (params) => request.get('/iot/access/persons', { params, ...HIK_QUERY_OPT }),
  sync: (data = {}) => request.post('/iot/access/sync', data, HIK_BATCH_OPT),

  // 门禁与梯控权限控制
  capabilities: () => request.get('/iot/access/capabilities', HIK_QUERY_OPT),
  orgs: () => request.get('/iot/access/orgs', HIK_QUERY_OPT),
  createPerson: (data) => request.post('/iot/access/persons', data, HIK_QUERY_OPT),
  uploadFace: (data) => request.post('/iot/access/persons/face', data, HIK_QUERY_OPT),
  personCards: (personId) => request.get(`/iot/access/persons/${encodeURIComponent(personId)}/cards`, HIK_QUERY_OPT),
  bindCard: (data) => request.post('/iot/access/cards/bind', data, HIK_QUERY_OPT),
  unbindCard: (data) => request.post('/iot/access/cards/unbind', data, HIK_QUERY_OPT),
  grants: (params) => request.get('/iot/access/grants', { params, ...HIK_QUERY_OPT }),
  importGrantsFromHik: (data = {}) => request.post('/iot/access/grants/import-hik', data, HIK_BATCH_OPT),
  tenantPresets: () => request.get('/iot/access/tenant-presets'),
  personAuthItems: (personId) => request.get(`/iot/access/persons/${encodeURIComponent(personId)}/auth-items`, HIK_QUERY_OPT),
  saveGrant: (data) => request.post('/iot/access/grants', data, HIK_BATCH_OPT),
  freezeOrRevoke: (data) => request.post('/iot/access/grants/freeze', data, HIK_QUERY_OPT),
  restoreGrant: (personId) => request.post('/iot/access/grants/restore', { personId }, HIK_QUERY_OPT),
  restoreAllAutoExpired: () => request.post('/iot/access/grants/restore-auto-expired', {}, HIK_BATCH_OPT),
  resyncSingleElevator: (elevatorIndexCode) => request.post(`/iot/access/elevators/${encodeURIComponent(elevatorIndexCode)}/resync-all`, {}, HIK_BATCH_OPT),
  diagnose: (params) => request.get('/iot/access/diagnose', { params, ...HIK_QUERY_OPT }),
  freezeTenant: (data) => request.post('/iot/access/grants/tenant/freeze', data, HIK_BATCH_OPT),
  restoreTenant: (data) => request.post('/iot/access/grants/tenant/restore', data, HIK_BATCH_OPT),
  downloadProgress: (taskId) => request.get('/iot/access/download-progress', { params: { taskId }, ...HIK_QUERY_OPT }),
  grantLogs: (params) => request.get('/iot/access/grant-logs', { params }),
  updateGrantPolicy: (data) => request.post('/iot/access/grants/policy', data),

  // 门禁梯控组织管理（按组织配置权限 + 录人自动赋权）
  managedOrgs: (params) => request.get('/iot/access/managed-orgs', { params, ...HIK_QUERY_OPT }),
  saveManagedOrg: (data) => request.post('/iot/access/managed-orgs', data, HIK_BATCH_OPT),
  importHikOrgs: (data = {}) => request.post('/iot/access/managed-orgs/import-hik', data, HIK_BATCH_OPT),
  deleteManagedOrg: (id) => request.delete(`/iot/access/managed-orgs/${id}`),
  enrollToOrg: (data) => request.post('/iot/access/managed-orgs/enroll', data, HIK_BATCH_OPT),
  syncOrgMembers: (id, data = {}) => request.post(`/iot/access/managed-orgs/${id}/sync-members`, data, HIK_BATCH_OPT),

  // 连续未打卡自动失效规则
  getInactivityRule: () => request.get('/iot/access/inactivity-rule'),
  saveInactivityRule: (data) => request.post('/iot/access/inactivity-rule', data),
  scanInactivity: () => request.post('/iot/access/inactivity-scan', {}, HIK_BATCH_OPT),

  // 租户门禁自助账号与待审队列（园区管理侧）
  tenantAccounts: () => request.get('/iot/access/tenant-accounts'),
  saveTenantAccount: (data) => request.post('/iot/access/tenant-accounts', data),
  toggleTenantAccount: (id, status) => request.post(`/iot/access/tenant-accounts/${id}/status`, { status }),
  enrollRequests: (params) => request.get('/iot/access/enroll-requests', { params }),
  approveEnrollRequest: (id, reviewRemark = '') => request.post(`/iot/access/enroll-requests/${id}/approve`, { reviewRemark }, HIK_BATCH_OPT),
  batchApproveEnrollRequests: (ids, reviewRemark = '') => request.post('/iot/access/enroll-requests/batch-approve', { ids, reviewRemark }, HIK_BATCH_OPT),
  rejectEnrollRequest: (id, reviewRemark = '') => request.post(`/iot/access/enroll-requests/${id}/reject`, { reviewRemark })
}

// 租户门禁自助端独立请求实例（使用独立令牌 zhyq_tenant_access_token，与后台管理员会话完全隔离）
const TENANT_TOKEN_KEY = 'zhyq_tenant_access_token'
const tenantPortalClient = axios.create({ baseURL: '/api', timeout: 20000 })
tenantPortalClient.interceptors.request.use((config) => {
  const url = config.url || ''
  if (!url.endsWith('/auth/login')) {
    const token = localStorage.getItem(TENANT_TOKEN_KEY)
    if (token) config.headers.Authorization = `Bearer ${token}`
  }
  return config
})
tenantPortalClient.interceptors.response.use(
  (res) => {
    const body = res.data
    if (body && body.code === 0) return body.data
    const msg = body?.message || '请求失败'
    if (body?.code === 401) localStorage.removeItem(TENANT_TOKEN_KEY)
    ElMessage.error(msg)
    return Promise.reject(new Error(msg))
  },
  (err) => {
    if (err.response?.status === 401) localStorage.removeItem(TENANT_TOKEN_KEY)
    ElMessage.error(err.response?.data?.message || err.message || '网络异常')
    return Promise.reject(err)
  }
)

export const tenantPortalApi = {
  TOKEN_KEY: TENANT_TOKEN_KEY,
  login: (data) => tenantPortalClient.post('/tenant-portal/auth/login', data),
  me: () => tenantPortalClient.get('/tenant-portal/access/me'),
  members: () => tenantPortalClient.get('/tenant-portal/access/members'),
  requests: () => tenantPortalClient.get('/tenant-portal/access/requests'),
  submitRequest: (data) => tenantPortalClient.post('/tenant-portal/access/requests', data)
}

// 智慧停车场（海康 iSecure Center PMS）
export const parkingApi = {
  overview: () => request.get('/iot/parking/overview'),
  crossRecords: (params) => request.get('/iot/parking/cross-records', { params }),
  inPark: (params) => request.get('/iot/parking/in-park', { params }),
  vehicles: (params) => request.get('/iot/parking/vehicles', { params }),
  addVehicle: (data) => request.post('/iot/parking/vehicles', data),
  deleteVehicle: (vehicleId) => request.delete(`/iot/parking/vehicles/${vehicleId}`),
  controlRoadway: (data) => request.post('/iot/parking/roadway/control', data)
}
