import request from '@/utils/request'

const base = '/crm/marketing/v3'

export const marketingV3Api = {
  overview: (month, projectId, config = {}) => request.get(`${base}/overview`, { params: { month, projectId }, ...config }),
  activateFourGates: (payload) => request.post(`${base}/warehouse/activate-four-gates`, payload),
  evaluateWarehouseScore: (payload) => request.post(`${base}/warehouse/evaluate-score`, payload),
  executePoachPenalty: (payload) => request.post(`${base}/warehouse/poach-penalty`, payload),
  simulateZhirenSync: (payload) => request.post('/open/v1/erp/zhiren/staff-sync', payload),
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
    request.post(`${base}/actions/monthly-ledgers/lock`, null, { params: { bizMonth, minWageFloor } }),
  unfreezeActionLedger: (id, reason) =>
    request.post(`${base}/actions/ledgers/${id}/unfreeze`, { reason }),
  // 动作计件硬校验与阶段B可视化新增
  uploadActionEvidence: (formData) =>
    request.post(`${base}/actions/evidence/upload`, formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
  fetchActionEvidenceBlob: (fileId) =>
    request.get(`${base}/actions/evidence/file/${fileId}`, { responseType: 'blob' }),
  actionDedup90d: (params) => request.get(`${base}/actions/dedup-90d`, { params }),
  s6Candidates: () => request.get(`${base}/actions/s6-candidates`),
  myActionProgress: promoterId => request.get(`${base}/actions/my-progress`, { params: { promoterId } }),
  actionFraudRecoveries: bizMonth => request.get(`${base}/actions/fraud-recoveries`, { params: { bizMonth } }),
  exportActionPayslips: bizMonth =>
    request.get(`${base}/actions/payslips/export`, { params: { bizMonth }, responseType: 'blob' }),
  // 云仓月度服务分评定
  warehouseScoreBoard: (projectId, month) =>
    request.get(`${base}/warehouse/score-board`, { params: { projectId, month } }),
  saveWarehouseScoreInput: payload => request.post(`${base}/warehouse/score-input`, payload),
  evaluateWarehouseScores: payload => request.post(`${base}/warehouse/score-evaluate`, payload),
  // 云仓自拓自接
  markSelfWarehouse: payload => request.post(`${base}/contract/sub-warehouse/self-flag`, payload),
  selfWarehouseFlags: contractId =>
    request.get(`${base}/contract/sub-warehouse/self-flag`, { params: { contractId } }),
  selfWarehouseStatement: month => request.get(`${base}/warehouse/self-warehouse-statement`, { params: { month } }),
  // 财务：外部发放
  registerPayeeEntity: payload => request.post(`${base}/finance/payee-entity`, payload),
  payeeEntity: promoterId => request.get(`${base}/finance/payee-entity`, { params: { promoterId } }),
  registerExternalInvoice: payload => request.post(`${base}/finance/external-invoice`, payload),
  voidExternalInvoice: payload => request.post(`${base}/finance/external-invoice/void`, payload),
  externalInvoices: params => request.get(`${base}/finance/external-invoice`, { params }),
  externalPayoutPreview: settleMonth => request.get(`${base}/finance/external-payout/preview`, { params: { settleMonth } }),
  prepareExternalPayout: settleMonth =>
    request.post(`${base}/finance/external-payout/prepare`, { settleMonth }),
  confirmExternalPayoutPaid: payload => request.post(`${base}/finance/external-payout/confirm-paid`, payload),
  externalPayouts: params => request.get(`${base}/finance/external-payout`, { params }),
  externalBalance: promoterId => request.get(`${base}/finance/external-balance`, { params: { promoterId } }),
  exportTaxDeclaration: settleMonth =>
    request.get(`${base}/finance/external-tax-declaration/export`, { params: { settleMonth }, responseType: 'blob' }),
  // 财务：云仓差额履约款
  registerWarehouseInvoice: payload => request.post(`${base}/finance/warehouse-invoice`, payload),
  voidWarehouseInvoice: payload => request.post(`${base}/finance/warehouse-invoice/void`, payload),
  warehouseInvoices: params => request.get(`${base}/finance/warehouse-invoice`, { params }),
  warehousePaymentPreview: settleMonth => request.get(`${base}/finance/warehouse-payment/preview`, { params: { settleMonth } }),
  prepareWarehousePayment: settleMonth => request.post(`${base}/finance/warehouse-payment/prepare`, { settleMonth }),
  confirmWarehousePaymentPaid: payload => request.post(`${base}/finance/warehouse-payment/confirm-paid`, payload),
  warehousePayments: params => request.get(`${base}/finance/warehouse-payment`, { params }),
  // 换仓到期切换
  cutoverDueRelocations: today =>
    request.post('/crm/marketing/warehouse/scale/relocations/cutover-due', null, { params: { today } }),
  // 第十章 10.1 云仓等级联动
  gradeActionBoard: projectId =>
    request.get('/crm/marketing/warehouse/scale/grade-actions/board', { params: { projectId } }),
  runGradeActions: evalMonth =>
    request.post('/crm/marketing/warehouse/scale/grade-actions/run', null, { params: { evalMonth } }),
  gradeActionTargets: (fromWarehouseId, projectId) =>
    request.get('/crm/marketing/warehouse/scale/grade-actions/target-warehouses', { params: { fromWarehouseId, projectId } }),
  issueRelocationPlan: (id, toWarehouseId) =>
    request.post(`/crm/marketing/warehouse/scale/grade-actions/relocation-plans/${id}/issue`, { toWarehouseId }),
  pendingContractSwitches: projectId =>
    request.get('/crm/marketing/warehouse/scale/grade-actions/pending-contract-switches', { params: { projectId } }),
  switchRelocationContract: (id, payload) =>
    request.post(`/crm/marketing/warehouse/scale/grade-actions/relocations/${id}/switch-contract`, payload),
  // 客户地址坐标：现场动作按此坐标核对实时定位
  customerLocation: customerId => request.get(`/crm/marketing/warehouse/scale/customer-location/${customerId}`),
  saveCustomerLocation: (customerId, payload) =>
    request.put(`/crm/marketing/warehouse/scale/customer-location/${customerId}`, payload),
  // 阶段 C：全系统底层沉淀数据台账中心
  v3CommissionLedger: params => request.get(`${base}/ledgers/commission`, { params }),
  v3Disputes: params => request.get(`${base}/ledgers/disputes`, { params }),
  resolveV3Dispute: (id, payload) => request.post(`${base}/ledgers/disputes/${id}/resolve`, payload),
  v3Showings: params => request.get(`${base}/ledgers/showings`, { params }),
  issueV3Showing: payload => request.post(`${base}/ledgers/showings/issue`, payload),
  confirmV3ShowingScan: id => request.post(`${base}/ledgers/showings/${id}/confirm-scan`),
  v3ZhirenOutbox: params => request.get(`${base}/ledgers/zhiren-outbox`, { params }),
  retryV3ZhirenOutbox: id => request.post(`${base}/ledgers/zhiren-outbox/${id}/retry`),
  v3MutexGuards: params => request.get(`${base}/ledgers/mutex-guards`, { params }),
  // 阶段 D：V3.1 灰度开关总览与环境就绪自检
  v3FeatureFlags: () => request.get(`${base}/ledgers/feature-flags`)
}
