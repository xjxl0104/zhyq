import request from '@/utils/request'

// 报修工单
export const workOrderApi = {
  page: (params) => request.get('/property/workorder/page', { params }),
  get: (id) => request.get(`/property/workorder/${id}`),
  stats: (params) => request.get('/property/workorder/stats', { params }),
  assignees: () => request.get('/property/workorder/assignees'),
  // 汇总总览:按状态/来源/分类/紧急度聚合 + SLA 达成率 + 近 N 天趋势
  summary: (params) => request.get('/property/workorder/summary', { params }),
  // 按来源反查:源记录(巡检/巡更/三检/投诉/告警) → 派生工单列表。
  // projectId 不用显式传,request.js 拦截器会按当前项目自动注入
  bySource: (sourceType, sourceId) =>
    request.get('/property/workorder/by-source', { params: { sourceType, sourceId } }),
  // 批量统计一页源记录各自的工单数,避免列表逐行请求。
  // 逗号拼接而非数组:axios 默认会序列化成 sourceIds[]=1&sourceIds[]=2,Spring 绑定不上。
  countBySource: (sourceType, sourceIds) =>
    request.get('/property/workorder/count-by-source', {
      params: { sourceType, sourceIds: sourceIds.join(',') }
    }),
  add: (data) => request.post('/property/workorder', data),
  // 企业微信群机器人:读取/保存 webhook、测试推送
  wecomWebhook: () => request.get('/property/workorder/wecom-webhook'),
  saveWecomWebhook: (webhook) => request.post('/property/workorder/wecom-webhook', { webhook }),
  testWecomWebhook: () => request.post('/property/workorder/wecom-webhook/test'),
  update: (data) => request.put('/property/workorder', data),
  remove: (id) => request.delete(`/property/workorder/${id}`),
  dispatch: (id, data) => request.post(`/property/workorder/${id}/dispatch`, data),
  accept: (id, data) => request.post(`/property/workorder/${id}/accept`, data || {}),
  arrive: (id, data) => request.post(`/property/workorder/${id}/arrive`, data || {}),
  finish: (id, data) => request.post(`/property/workorder/${id}/finish`, data || {}),
  verify: (id, data) => request.post(`/property/workorder/${id}/verify`, data || {}),
  close: (id, data) => request.post(`/property/workorder/${id}/close`, data || {})
}

// 责任单位主数据(工单/报修的承接方)
export const responsibleUnitApi = {
  page: (params) => request.get('/property/responsible-unit/page', { params }),
  options: (params) => request.get('/property/responsible-unit/options', { params }),
  add: (data) => request.post('/property/responsible-unit', data),
  update: (id, data) => request.put(`/property/responsible-unit/${id}`, data),
  remove: (id) => request.delete(`/property/responsible-unit/${id}`),
  // 导入前只解析不落库,先让用户看错误
  preview: (formData, params) => request.post('/property/responsible-unit/import/preview', formData, {
    params,
    headers: { 'Content-Type': 'multipart/form-data' }
  }),
  import: (formData, params) => request.post('/property/responsible-unit/import', formData, {
    params,
    headers: { 'Content-Type': 'multipart/form-data' }
  }),
  template: () => request.get('/property/responsible-unit/template', { responseType: 'blob' })
}

// 会议室
export const meetingRoomApi = {
  page: (params) => request.get('/property/meeting/room/page', { params }),
  list: () => request.get('/property/meeting/room/list'),
  get: (id) => request.get(`/property/meeting/room/${id}`),
  add: (data) => request.post('/property/meeting/room', data),
  update: (data) => request.put('/property/meeting/room', data),
  remove: (id) => request.delete(`/property/meeting/room/${id}`)
}

// 会议室预约
export const bookingApi = {
  page: (params) => request.get('/property/meeting/booking/page', { params }),
  get: (id) => request.get(`/property/meeting/booking/${id}`),
  add: (data) => request.post('/property/meeting/booking', data),
  update: (data) => request.put('/property/meeting/booking', data),
  remove: (id) => request.delete(`/property/meeting/booking/${id}`)
}

// 资产管理
export const assetApi = {
  page: (params) => request.get('/property/asset/page', { params }),
  get: (id) => request.get(`/property/asset/${id}`),
  stats: () => request.get('/property/asset/stats'),
  add: (data) => request.post('/property/asset', data),
  update: (data) => request.put('/property/asset', data),
  remove: (id) => request.delete(`/property/asset/${id}`),
  scrap: (id) => request.post(`/property/asset/${id}/scrap`)
}

// 巡检计划
export const inspectionApi = {
  page: (params) => request.get('/property/inspection/page', { params }),
  get: (id) => request.get(`/property/inspection/${id}`),
  add: (data) => request.post('/property/inspection', data),
  update: (data) => request.put('/property/inspection', data),
  remove: (id) => request.delete(`/property/inspection/${id}`),
  generate: (id) => request.post(`/property/inspection/${id}/generate`)
}

// 安防巡更
export const patrolApi = {
  page: (params) => request.get('/property/patrol/page', { params }),
  get: (id) => request.get(`/property/patrol/${id}`),
  stats: () => request.get('/property/patrol/stats'),
  add: (data) => request.post('/property/patrol', data),
  update: (data) => request.put('/property/patrol', data),
  remove: (id) => request.delete(`/property/patrol/${id}`),
  toWorkOrder: (id) => request.post(`/property/patrol/${id}/toWorkOrder`)
}

// 三检(保洁/绿化/品质)
export const checkApi = {
  page: (params) => request.get('/property/check/page', { params }),
  get: (id) => request.get(`/property/check/${id}`),
  add: (data) => request.post('/property/check', data),
  update: (data) => request.put('/property/check', data),
  remove: (id) => request.delete(`/property/check/${id}`),
  rectify: (id) => request.post(`/property/check/${id}/rectify`)
}

// 统一巡检与检查体系（设备巡检 / 安防巡更 / 保洁检查 / 绿化养护）
export const routineInspectionApi = {
  serverTime: () => request.get('/property/routine/server-time'),
  // 巡检人花名册
  inspectors: (params) => request.get('/property/routine/inspectors', { params }),
  saveInspector: (data) => request.post('/property/routine/inspectors', data),
  deleteInspector: (id) => request.delete(`/property/routine/inspectors/${id}`),
  // 巡检模板与检查项
  templates: (moduleType) => request.get('/property/routine/templates', { params: { moduleType } }),
  saveTemplate: (data) => request.post('/property/routine/templates', data),
  deleteTemplate: (id) => request.delete(`/property/routine/templates/${id}`),
  // 每日/24小时任务与即时拍照打卡
  tasks: (params) => request.get('/property/routine/tasks', { params }),
  getTask: (taskId) => request.get(`/property/routine/tasks/${taskId}`),
  assignTaskInspectors: (taskId, inspectorIds) => request.put(`/property/routine/tasks/${taskId}/inspectors`, { inspectorIds }),
  captureItem: (taskId, itemId, data) => request.post(`/property/routine/tasks/${taskId}/items/${itemId}/capture`, data),
  workOrderDraft: (itemId) => request.get(`/property/routine/items/${itemId}/workorder-draft`),
  bindWorkOrder: (itemId, data) => request.post(`/property/routine/items/${itemId}/bind-workorder`, data),
  toWorkOrder: (itemId) => request.post(`/property/routine/items/${itemId}/to-workorder`, {}),
  // 可视化汇总分析（日/月/年、巡检人、问题分析）
  analytics: (params) => request.get('/property/routine/analytics', { params }),
  // 巡检报告模板与巡检报告管理
  reportTemplates: (moduleType) => request.get('/property/routine/report-templates', { params: { moduleType } }),
  saveReportTemplate: (data) => request.post('/property/routine/report-templates', data),
  deleteReportTemplate: (id) => request.delete(`/property/routine/report-templates/${id}`),
  reports: (params) => request.get('/property/routine/reports', { params }),
  getReport: (id) => request.get(`/property/routine/reports/${id}`),
  generateReport: (data) => request.post('/property/routine/reports/generate', data),
  deleteReport: (id) => request.delete(`/property/routine/reports/${id}`)
}

// 绿化养护 - 苗木档案库、室外图纸定位、可编辑四季手册与智能养护模板生成
export const greeningPlantApi = {
  list: (params) => request.get('/property/greening/plants', { params }),
  detail: (id) => request.get(`/property/greening/plants/${id}`),
  save: (data) => request.post('/property/greening/plants', data),
  remove: (id) => request.delete(`/property/greening/plants/${id}`),
  updateLocation: (id, data) => request.put(`/property/greening/plants/${id}/location`, data),
  generateTemplate: (data) => request.post('/property/greening/plants/generate-template', data),
  outdoorPlans: () => request.get('/property/greening/plants/outdoor-plans'),
  getManual: () => request.get('/property/greening/plants/manual'),
  saveManual: (data) => request.put('/property/greening/plants/manual', data)
}

// 投诉反馈
export const feedbackApi = {
  page: (params) => request.get('/property/feedback/page', { params }),
  get: (id) => request.get(`/property/feedback/${id}`),
  add: (data) => request.post('/property/feedback', data),
  update: (data) => request.put('/property/feedback', data),
  remove: (id) => request.delete(`/property/feedback/${id}`),
  processing: (id) => request.post(`/property/feedback/${id}/processing`),
  handle: (id, data) => request.post(`/property/feedback/${id}/handle`, data)
}

// 投票问卷
export const surveyApi = {
  page: (params) => request.get('/property/survey/page', { params }),
  get: (id) => request.get(`/property/survey/${id}`),
  add: (data) => request.post('/property/survey', data),
  update: (data) => request.put('/property/survey', data),
  remove: (id) => request.delete(`/property/survey/${id}`),
  close: (id) => request.post(`/property/survey/${id}/close`)
}

// 物业活动
export const activityApi = {
  page: (params) => request.get('/property/activity/page', { params }),
  get: (id) => request.get(`/property/activity/${id}`),
  add: (data) => request.post('/property/activity', data),
  update: (data) => request.put('/property/activity', data),
  remove: (id) => request.delete(`/property/activity/${id}`),
  enroll: (id) => request.post(`/property/activity/${id}/enroll`)
}
