import request from '@/utils/request'

const base = '/crm/marketing/v3'

export const marketingV3Api = {
  overview: (month, projectId) => request.get(`${base}/overview`, { params: { month, projectId } }),
  evaluateWarehouseScore: (payload) => request.post(`${base}/warehouse/evaluate-score`, payload),
  executePoachPenalty: (payload) => request.post(`${base}/warehouse/poach-penalty`, payload),
  addSubWarehouse: (payload) => request.post(`${base}/contract/add-sub-warehouse`, payload),
  expansionEnabled: () => request.get(`${base}/contract/expansion-enabled`),
  expansionOptions: id => request.get(`${base}/contract/${id}/expansion-options`),
  saveCommissionPlan: (payload) => request.post(`${base}/contract/commission-plan`, payload),
  bindMasterContract: (payload) => request.post(`${base}/contract/bind-master`, payload),
  reclaimToPark: (payload) => request.post(`${base}/contract/reclaim-to-park`, payload),
  backToBackClaim: (payload) => request.post(`${base}/warehouse/back-to-back-claim`, payload),
  releasePaidLedger: (payload) => request.post(`${base}/settlement/release-paid`, payload),
  pendingRefunds: (projectId) => request.get(`${base}/settlement/refunds`, { params: { projectId } }),
  refundSources: (projectId, orderId) => request.get(`${base}/settlement/refunds/${orderId}/sources`, { params: { projectId } }),
  reviewRefund: (orderId, payload) => request.post(`${base}/settlement/refunds/${orderId}/review`, payload),
  verifyInvoiceWhitelist: (payload) => request.post(`${base}/calendar/invoice-verify`, payload),
  // V3.1 零底薪 S1~S6 过程动作计件接口
  actionRules: () => request.get(`${base}/actions/rules`),
  updateActionRule: (stageCode, payload) => request.put(`${base}/actions/rules/${stageCode}`, payload),
  submitAction: (payload) => request.post(`${base}/actions/submit`, payload),
  s6TrueUp: (payload) => request.post(`${base}/actions/s6-trueup`, payload),
  actionRecords: (params) => request.get(`${base}/actions/records`, { params }),
  auditAction: (id, payload) => request.post(`${base}/actions/records/${id}/audit`, payload),
  actionSpotChecks: (params) => request.get(`${base}/actions/spot-checks`, { params }),
  sampleSpotChecks: (bizMonth) => request.post(`${base}/actions/spot-checks/sample`, null, { params: { bizMonth } }),
  resolveSpotCheck: (id, payload) => request.post(`${base}/actions/spot-checks/${id}/resolve`, payload),
  actionLedgers: (params) => request.get(`${base}/actions/monthly-ledgers`, { params }),
  lockActionLedgers: (bizMonth, minWageFloor) =>
    request.post(`${base}/actions/monthly-ledgers/lock`, null, { params: { bizMonth, minWageFloor } })
}
