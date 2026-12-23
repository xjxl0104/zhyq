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
export const accessApi = {
  overview: () => request.get('/iot/access/overview'),
  doors: (params) => request.get('/iot/access/doors', { params }),
  elevators: (params) => request.get('/iot/access/elevators', { params }),
  controlDoor: (data) => request.post('/iot/access/doors/control', data),
  events: (params) => request.get('/iot/access/events', { params }),
  eventPictureBlob: (params) => request.get('/iot/access/event-picture', { params, responseType: 'blob' }),
  persons: (params) => request.get('/iot/access/persons', { params }),
  sync: (data = {}) => request.post('/iot/access/sync', data),

  // 门禁与梯控权限控制
  capabilities: () => request.get('/iot/access/capabilities'),
  orgs: () => request.get('/iot/access/orgs'),
  createPerson: (data) => request.post('/iot/access/persons', data),
  uploadFace: (data) => request.post('/iot/access/persons/face', data),
  personCards: (personId) => request.get(`/iot/access/persons/${encodeURIComponent(personId)}/cards`),
  bindCard: (data) => request.post('/iot/access/cards/bind', data),
  unbindCard: (data) => request.post('/iot/access/cards/unbind', data),
  grants: (params) => request.get('/iot/access/grants', { params }),
  importGrantsFromHik: (data = {}) => request.post('/iot/access/grants/import-hik', data, { timeout: 120000 }),
  tenantPresets: () => request.get('/iot/access/tenant-presets'),
  personAuthItems: (personId) => request.get(`/iot/access/persons/${encodeURIComponent(personId)}/auth-items`),
  saveGrant: (data) => request.post('/iot/access/grants', data),
  freezeOrRevoke: (data) => request.post('/iot/access/grants/freeze', data),
  restoreGrant: (personId) => request.post('/iot/access/grants/restore', { personId }),
  freezeTenant: (data) => request.post('/iot/access/grants/tenant/freeze', data),
  restoreTenant: (data) => request.post('/iot/access/grants/tenant/restore', data),
  downloadProgress: (taskId) => request.get('/iot/access/download-progress', { params: { taskId } }),
  grantLogs: (params) => request.get('/iot/access/grant-logs', { params })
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
