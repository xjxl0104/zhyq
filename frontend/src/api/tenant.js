import request from '@/utils/request'

// 租客
export const tenantApi = {
  page: (params) => request.get('/tenant/info/page', { params }),
  stats: (params) => request.get('/tenant/info/stats', { params }),
  list: (params) => request.get('/tenant/info/list', { params }),
  get: (id) => request.get(`/tenant/info/${id}`),
  add: (data) => request.post('/tenant/info', data),
  update: (data) => request.put('/tenant/info', data),
  remove: (id) => request.delete(`/tenant/info/${id}`),
  archive: (id) => request.post(`/tenant/info/${id}/archive`),
  ocrLicense: (formData) => request.post('/tenant/info/ocr-license', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 60000
  }),
  syncContracts: (projectId) => request.post('/tenant/info/sync-contracts', null, {
    params: projectId != null ? { projectId } : {}
  }),
  formalContracts: (projectId) => request.get('/tenant/info/formal-contracts', {
    params: projectId != null ? { projectId } : {}
  })
}

// 租客站内信
export const messageApi = {
  page: (params) => request.get('/tenant/message/page', { params }),
  get: (id) => request.get(`/tenant/message/${id}`),
  add: (data) => request.post('/tenant/message', data),
  update: (data) => request.put('/tenant/message', data),
  remove: (id) => request.delete(`/tenant/message/${id}`),
  send: (id) => request.post(`/tenant/message/${id}/send`)
}

// 租客员工
export const staffApi = {
  page: (params) => request.get('/tenant/staff/page', { params }),
  get: (id) => request.get(`/tenant/staff/${id}`),
  add: (data) => request.post('/tenant/staff', data),
  update: (data) => request.put('/tenant/staff', data),
  remove: (id) => request.delete(`/tenant/staff/${id}`)
}
