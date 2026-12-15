import request from '@/utils/request'

// 园区增值（多种经营/增值创收）可自由扩展看板模块
export const vasApi = {
  dashboard: (params) => request.get('/vas/dashboard', { params }),
  projects: (includeDisabled = true) => request.get('/vas/projects', { params: { includeDisabled } }),
  saveProject: (data) => request.post('/vas/projects', data),
  deleteProject: (id) => request.delete(`/vas/projects/${id}`),
  monthlySheet: (period) => request.get('/vas/records/sheet', { params: { period } }),
  saveMonthlyBatch: (data) => request.post('/vas/records/batch', data),
  syncSolar: (period) => request.post('/vas/records/sync-solar', null, { params: { period } }),
  deleteRecord: (id) => request.delete(`/vas/records/${id}`),
  importDahuange: (projectId, formData) =>
    request.post(`/vas/projects/${projectId}/import-dahuange`, formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 60000
    }),
  projectHistory: (id, year) => request.get(`/vas/projects/${id}/history`, { params: { year } }),
  exportExcel: (year) => request.get('/vas/export', { params: { year }, responseType: 'blob' })
}
