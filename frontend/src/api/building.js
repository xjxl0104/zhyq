import request from '@/utils/request'

// 项目
export const projectApi = {
  page: (params) => request.get('/building/project/page', { params }),
  list: () => request.get('/building/project/list'),
  get: (id) => request.get(`/building/project/${id}`),
  add: (data) => request.post('/building/project', data),
  update: (data) => request.put('/building/project', data),
  remove: (id) => request.delete(`/building/project/${id}`)
}

// 楼宇
export const buildingApi = {
  page: (params) => request.get('/building/building/page', { params }),
  list: (projectId) => request.get('/building/building/list', { params: { projectId } }),
  get: (id) => request.get(`/building/building/${id}`),
  add: (data) => request.post('/building/building', data),
  update: (data) => request.put('/building/building', data),
  remove: (id) => request.delete(`/building/building/${id}`)
}

// 楼层
export const floorApi = {
  plan: (id) => request.get(`/building/floor/${id}/plan`),
  uploadPlan: (id, data) => request.post(`/building/floor/${id}/plan`, data, { timeout: 120000 }),
  list: (buildingId) => request.get('/building/floor/list', { params: { buildingId } }),
  // 楼宇无楼层时按层数自动生成,返回楼层列表
  ensure: (buildingId) => request.post('/building/floor/ensure', null, { params: { buildingId } }),
  get: (id) => request.get(`/building/floor/${id}`),
  add: (data) => request.post('/building/floor', data),
  update: (data) => request.put('/building/floor', data),
  remove: (id) => request.delete(`/building/floor/${id}`)
}

// 房源
export const roomApi = {
  page: (params) => request.get('/building/room/page', { params }),
  list: (params) => {
    if (params && typeof params === 'object') {
      const clean = {}
      if (params.floorId != null) clean.floorId = params.floorId
      if (params.buildingId != null) clean.buildingId = params.buildingId
      if (params.projectId != null) clean.projectId = params.projectId
      return request.get('/building/room/list', { params: clean })
    }
    return request.get('/building/room/list', { params: params != null ? { floorId: params } : {} })
  },
  stats: (params) => {
    if (params && typeof params === 'object') {
      const clean = {}
      if (params.projectId != null) clean.projectId = params.projectId
      if (params.buildingId != null) clean.buildingId = params.buildingId
      return request.get('/building/room/stats', { params: clean })
    }
    return request.get('/building/room/stats', { params: params != null ? { projectId: params } : {} })
  },
  get: (id) => request.get(`/building/room/${id}`),
  add: (data) => request.post('/building/room', data),
  update: (data) => request.put('/building/room', data),
  remove: (id) => request.delete(`/building/room/${id}`)
}
