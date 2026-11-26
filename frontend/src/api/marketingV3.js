import request from '@/utils/request'

const base = '/crm/marketing/v3'

export const marketingV3Api = {
  overview: (month = '2026-11') => request.get(`${base}/overview`, { params: { month } }),
  evaluateWarehouseScore: (payload) => request.post(`${base}/warehouse/evaluate-score`, payload),
  executePoachPenalty: (payload) => request.post(`${base}/warehouse/poach-penalty`, payload),
  addSubWarehouse: (payload) => request.post(`${base}/contract/add-sub-warehouse`, payload),
  simulateZhirenSync: (payload) => request.post('/open/v1/erp/zhiren/staff-sync', payload)
}
