import request from '@/utils/request'

// 任务
export const taskApi = {
  page: (params) => request.get('/oa/task/page', { params }),
  add: (data) => request.post('/oa/task', data),
  update: (data) => request.put('/oa/task', data),
  reorder: (orderedIds) => request.put('/oa/task/reorder', { orderedIds }),
  remove: (id) => request.delete(`/oa/task/${id}`),
  done: (id) => request.post(`/oa/task/${id}/done`)
}

// 公告
export const noticeApi = {
  page: (params) => request.get('/oa/notice/page', { params }),
  add: (data) => request.post('/oa/notice', data),
  update: (data) => request.put('/oa/notice', data),
  remove: (id) => request.delete(`/oa/notice/${id}`)
}

// 审批中心
export const approvalApi = {
  page: (params) => request.get('/oa/approval/page', { params }),
  stats: () => request.get('/oa/approval/stats'),
  add: (data) => request.post('/oa/approval', data),
  remove: (id) => request.delete(`/oa/approval/${id}`),
  approve: (id, data) => request.post(`/oa/approval/${id}/approve`, data),
  reject: (id, data) => request.post(`/oa/approval/${id}/reject`, data)
}

// 日程
export const scheduleApi = {
  page: (params) => request.get('/oa/schedule/page', { params }),
  week: () => request.get('/oa/schedule/week'),
  add: (data) => request.post('/oa/schedule', data),
  update: (data) => request.put('/oa/schedule', data),
  remove: (id) => request.delete(`/oa/schedule/${id}`)
}

// 人才招聘
export const recruitApi = {
  page: (params) => request.get('/oa/recruit/page', { params }),
  add: (data) => request.post('/oa/recruit', data),
  update: (data) => request.put('/oa/recruit', data),
  remove: (id) => request.delete(`/oa/recruit/${id}`),
  close: (id) => request.post(`/oa/recruit/${id}/close`),
  apply: (id) => request.post(`/oa/recruit/${id}/apply`)
}

// 文章管理
export const articleApi = {
  page: (params) => request.get('/oa/article/page', { params }),
  add: (data) => request.post('/oa/article', data),
  update: (data) => request.put('/oa/article', data),
  remove: (id) => request.delete(`/oa/article/${id}`),
  publish: (id) => request.post(`/oa/article/${id}/publish`),
  view: (id) => request.post(`/oa/article/${id}/view`)
}

// 考勤
export const attendanceApi = {
  page: (params) => request.get('/oa/attendance/page', { params }),
  stats: (attDate) => request.get('/oa/attendance/stats', { params: { attDate } }),
  add: (data) => request.post('/oa/attendance', data),
  update: (data) => request.put('/oa/attendance', data),
  remove: (id) => request.delete(`/oa/attendance/${id}`)
}

// 公文
export const documentApi = {
  page: (params) => request.get('/oa/document/page', { params }),
  stats: () => request.get('/oa/document/stats'),
  nextNo: (category, year) => request.get('/oa/document/next-no', { params: { category, ...(year ? { year } : {}) } }),
  get: (id) => request.get(`/oa/document/${id}`),
  add: (data) => request.post('/oa/document', data),
  update: (data) => request.put('/oa/document', data),
  offlineUpload: (formData) => request.post('/oa/document/offline-upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 120000
  }),
  remove: (id) => request.delete(`/oa/document/${id}`),
  review: (id) => request.post(`/oa/document/${id}/review`),
  sign: (id) => request.post(`/oa/document/${id}/sign`),
  archive: (id) => request.post(`/oa/document/${id}/archive`),
  getConfig: () => request.get('/oa/document/config'),
  saveConfig: (data) => request.put('/oa/document/config', data),
  listTemplates: (category) => request.get('/oa/document/templates', { params: category ? { category } : {} }),
  addTemplate: (data) => request.post('/oa/document/templates', data),
  updateTemplate: (data) => request.put('/oa/document/templates', data),
  removeTemplate: (id) => request.delete(`/oa/document/templates/${id}`)
}

// 流程管理
export const flowApi = {
  page: (params) => request.get('/oa/flow/page', { params }),
  add: (data) => request.post('/oa/flow', data),
  update: (data) => request.put('/oa/flow', data),
  remove: (id) => request.delete(`/oa/flow/${id}`),
  toggle: (id) => request.post(`/oa/flow/${id}/toggle`)
}

// 电子印章管理与模板印章排版
export const sealApi = {
  list: (params) => request.get('/oa/seal/list', { params }),
  add: (data) => request.post('/oa/seal', data),
  update: (data) => request.put('/oa/seal', data),
  setDefault: (id) => request.put(`/oa/seal/${id}/default`),
  remove: (id) => request.delete(`/oa/seal/${id}`),
  getPlacement: (templateKey) => request.get(`/oa/seal/placement/${encodeURIComponent(templateKey)}`),
  savePlacement: (templateKey, data) => request.put(`/oa/seal/placement/${encodeURIComponent(templateKey)}`, data)
}

// 周期任务可视化年月表
export const periodicTaskApi = {
  board: (params) => request.get('/oa/periodic-task/board', { params }),
  add: (data) => request.post('/oa/periodic-task', data),
  update: (data) => request.put('/oa/periodic-task', data),
  reorder: (orderedIds) => request.put('/oa/periodic-task/reorder', { orderedIds }),
  remove: (id) => request.delete(`/oa/periodic-task/${id}`),
  upsertLog: (data) => request.put('/oa/periodic-task/log', data)
}

// 办公管理 - 员工管理（员工信息 + 月度排班表/可视化分析 + 月度绩效管理）
export const parkStaffApi = {
  list: (params) => request.get('/oa/staff/list', { params }),
  save: (data) => request.post('/oa/staff', data),
  remove: (id) => request.delete(`/oa/staff/${id}`),
  roster: (params) => request.get('/oa/staff/roster', { params }),
  monthlyRoster: (params) => request.get('/oa/staff/roster/monthly', { params }),
  importRoster: (formData) => request.post('/oa/staff/roster/import', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 60000
  }),
  exportRoster: (params) => request.get('/oa/staff/roster/export', { params, responseType: 'blob' }),
  saveShift: (data) => request.post('/oa/staff/roster/shift', data),
  batchShifts: (data) => request.post('/oa/staff/roster/batch', data),
  copyPrevWeek: (data) => request.post('/oa/staff/roster/copy-prev-week', data || {}),
  copyPrevMonth: (data) => request.post('/oa/staff/roster/copy-prev-month', data || {}),
  shiftConfigs: () => request.get('/oa/staff/roster/shift-configs'),
  saveShiftConfigs: (data) => request.put('/oa/staff/roster/shift-configs', data),
  addRosterMember: (data) => request.post('/oa/staff/roster/members/add', data),
  removeRosterMember: (data) => request.post('/oa/staff/roster/members/remove', data),
  resetRosterMembers: (data) => request.post('/oa/staff/roster/members/reset', data),
  // 部门与岗位配置
  orgTree: () => request.get('/oa/staff/org/tree'),
  saveDepartment: (data) => request.post('/oa/staff/org/departments', data),
  deleteDepartment: (id) => request.delete(`/oa/staff/org/departments/${id}`),
  savePosition: (data) => request.post('/oa/staff/org/positions', data),
  deletePosition: (id) => request.delete(`/oa/staff/org/positions/${id}`),
  // 身份证 OCR 识别
  ocrIdCard: (fileId) => request.post('/oa/staff/idcard/ocr', { fileId }, { timeout: 60000 }),
  batchOcrIdCards: () => request.post('/oa/staff/idcard/batch-ocr', {}, { timeout: 180000 }),
  // 绩效管理
  perfTemplates: () => request.get('/oa/staff/performance/templates'),
  savePerfTemplate: (data) => request.post('/oa/staff/performance/templates', data),
  deletePerfTemplate: (id) => request.delete(`/oa/staff/performance/templates/${id}`),
  monthlyPerformance: (params) => request.get('/oa/staff/performance/monthly', { params }),
  saveEvaluation: (data) => request.post('/oa/staff/performance/evaluate', data),
  exportPerformance: (params) => request.get('/oa/staff/performance/export', { params, responseType: 'blob' })
}
