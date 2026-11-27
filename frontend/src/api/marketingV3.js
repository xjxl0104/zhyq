import request from '@/utils/request'

const base = '/crm/marketing/v3'

export const marketingV3Api = {
  overview: (month = '2026-11') => request.get(`${base}/overview`, { params: { month } }),
  evaluateWarehouseScore: (payload) => request.post(`${base}/warehouse/evaluate-score`, payload),
  executePoachPenalty: (payload) => request.post(`${base}/warehouse/poach-penalty`, payload),
  addSubWarehouse: (payload) => request.post(`${base}/contract/add-sub-warehouse`, payload),
  saveCommissionPlan: (payload) => request.post(`${base}/contract/commission-plan`, payload),
  bindMasterContract: (payload) => request.post(`${base}/contract/bind-master`, payload),
  reclaimToPark: (payload) => request.post(`${base}/contract/reclaim-to-park`, payload),
  backToBackClaim: (payload) => request.post(`${base}/warehouse/back-to-back-claim`, payload),
  releasePaidLedger: (payload) => request.post(`${base}/settlement/release-paid`, payload),
  verifyInvoiceWhitelist: (payload) => request.post(`${base}/calendar/invoice-verify`, payload),
  simulateZhirenSync: (payload) => request.post('/open/v1/erp/zhiren/staff-sync', payload)
}
