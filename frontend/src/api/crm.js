import request from '@/utils/request'

// 招商线索
export const leadApi = {
  page: (params) => request.get('/crm/lead/page', { params }),
  stats: (params) => request.get('/crm/lead/stats', { params }),
  get: (id) => request.get(`/crm/lead/${id}`),
  add: (data) => request.post('/crm/lead', data),
  update: (data) => request.put('/crm/lead', data),
  updateStage: (id, data) => request.post(`/crm/lead/${id}/stage`, data),
  remove: (id) => request.delete(`/crm/lead/${id}`),
  convert: (id) => request.post(`/crm/lead/${id}/convert`),
  // 导入《客户信息收集与回访登记表》的「客户信息登记表」页,formData 里带 file
  importExcel: (formData) => request.post('/crm/lead/import', formData, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

// 招商独立客户管理（租仓客户 / 电商客户，与全民营销完全隔离）
export const invCustomerApi = {
  page: (params) => request.get('/crm/inv-customer/page', { params }),
  stats: (params) => request.get('/crm/inv-customer/stats', { params }),
  list: (params) => request.get('/crm/inv-customer/list', { params }),
  get: (id) => request.get(`/crm/inv-customer/${id}`),
  add: (data) => request.post('/crm/inv-customer', data),
  update: (data) => request.put('/crm/inv-customer', data),
  markVisited: (id, visited) => request.put(`/crm/inv-customer/${id}/visited`, { visited }),
  createLead: (id, data) => request.post(`/crm/inv-customer/${id}/create-lead`, data || {}),
  remove: (id) => request.delete(`/crm/inv-customer/${id}`)
}

// 招商地图（全广州市产业园考察 + 发货线索/客户/渠道定位）
export const invMapApi = {
  overview: (params) => request.get('/crm/map/overview', { params }),
  listParks: (params) => request.get('/crm/map/parks', { params }),
  addPark: (data) => request.post('/crm/map/parks', data),
  updatePark: (data) => request.put('/crm/map/parks', data),
  removePark: (id) => request.delete(`/crm/map/parks/${id}`),
  markLeadVisited: (id, visited) => request.put(`/crm/map/lead/${id}/visited`, { visited }),
  markCustomerVisited: (id, visited) => request.put(`/crm/map/customer/${id}/visited`, { visited })
}

// 跟进记录（支持按 leadId 或 invCustomerId 查询）
export const followApi = {
  list: (params) => request.get('/crm/follow/list', {
    params: (params && typeof params === 'object') ? params : { leadId: params }
  }),
  add: (data) => request.post('/crm/follow', data)
}

// 中介(原渠道商,接口路径沿用 /crm/channel)
export const channelApi = {
  page: (params) => request.get('/crm/channel/page', { params }),
  list: () => request.get('/crm/channel/list'),
  add: (data) => request.post('/crm/channel', data),
  update: (data) => request.put('/crm/channel', data),
  remove: (id) => request.delete(`/crm/channel/${id}`),
  stats: () => request.get('/crm/channel/stats'),
  // 导入中介登记表,formData 里带 file
  importFile: (formData) => request.post('/crm/channel/import', formData, {
    headers: { 'Content-Type': 'multipart/form-data' }
  }),
  followList: (channelId) => request.get('/crm/channel/follow/list', { params: { channelId } }),
  addFollow: (data) => request.post('/crm/channel/follow', data)
}

// 意向客户
export const customerApi = {
  page: (params) => request.get('/crm/customer/page', { params }),
  get: (id) => request.get(`/crm/customer/${id}`),
  add: (data) => request.post('/crm/customer', data),
  update: (data) => request.put('/crm/customer', data),
  remove: (id) => request.delete(`/crm/customer/${id}`),
  fromLead: (leadId) => request.post(`/crm/customer/from-lead/${leadId}`),
  sign: (id) => request.post(`/crm/customer/${id}/sign`),
  lose: (id) => request.post(`/crm/customer/${id}/lose`)
}

// 销售计划
export const planApi = {
  page: (params) => request.get('/crm/plan/page', { params }),
  get: (id) => request.get(`/crm/plan/${id}`),
  add: (data) => request.post('/crm/plan', data),
  update: (data) => request.put('/crm/plan', data),
  remove: (id) => request.delete(`/crm/plan/${id}`),
  finish: (id) => request.post(`/crm/plan/${id}/finish`)
}

// 佣金
export const commissionApi = {
  page: (params) => request.get('/crm/commission/page', { params }),
  remove: (id) => request.delete(`/crm/commission/${id}`),
  generate: (data) => request.post('/crm/commission/generate', data),
  settle: (id) => request.post(`/crm/commission/${id}/settle`),
  void: (id) => request.post(`/crm/commission/${id}/void`),
  stats: () => request.get('/crm/commission/stats')
}

// 招商分析
export const analysisApi = {
  funnel: () => request.get('/crm/analysis/funnel'),
  trend: () => request.get('/crm/analysis/trend'),
  source: () => request.get('/crm/analysis/source'),
  summary: () => request.get('/crm/analysis/summary')
}
