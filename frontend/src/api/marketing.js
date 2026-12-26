import request from '@/utils/request'

// 全民营销(园区伙伴 · 云仓生态)。后端前缀 /crm/marketing/**,规范见 docs/marketing/PARK-MKT-001 §5.1
const BASE = '/crm/marketing'
const upload = (url, formData) => request.post(url, formData, { headers: { 'Content-Type': 'multipart/form-data' } })
// 后端按 Map<String, List<Long>> 接收请求体，避免 request 拦截器注入 projectId。
const postRaw = (url, body) => request.post(url, JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } })

// 看板
export const mktDashboardApi = {
  summary: (params) => request.get(`${BASE}/dashboard/summary`, { params }),
  funnel: (params) => request.get(`${BASE}/dashboard/funnel`, { params }),
  trend: (params) => request.get(`${BASE}/dashboard/trend`, { params })
}

// 伙伴
export const mktPromoterApi = {
  page: (params) => request.get(`${BASE}/promoter/page`, { params }),
  get: (id) => request.get(`${BASE}/promoter/${id}`),
  team: (id) => request.get(`${BASE}/promoter/${id}/team`),
  customers: (id, params) => request.get(`${BASE}/promoter/${id}/customers`, { params }),
  orders: (id, params) => request.get(`${BASE}/promoter/${id}/orders`, { params }),
  commissions: (id, params) => request.get(`${BASE}/promoter/${id}/commissions`, { params }),
  withdrawals: (id, params) => request.get(`${BASE}/promoter/${id}/withdrawals`, { params }),
  account: (id) => request.get(`${BASE}/promoter/${id}/account`),
  reviewAccount: (id, data) => request.post(`${BASE}/promoter/${id}/account/review`, data),
  history: (id) => request.get(`${BASE}/promoter/${id}/history`),
  // 运营手工录入伙伴
  manual: (data) => request.post(`${BASE}/promoter/manual`, data),
  audit: (id, data) => request.post(`${BASE}/promoter/${id}/audit`, data),
  position: (id, data) => request.post(`${BASE}/promoter/${id}/position`, data),
  parent: (id, data) => request.post(`${BASE}/promoter/${id}/parent`, data),
  freeze: (id, data) => request.post(`${BASE}/promoter/${id}/freeze`, data),
  unfreeze: (id) => request.post(`${BASE}/promoter/${id}/unfreeze`),
  remove: (id, data) => request.delete(`${BASE}/promoter/${id}`, { data }),
  resetInvite: (id) => request.post(`${BASE}/promoter/${id}/reset-invite`),
  bindDirectOwner: (id, data) => request.post(`${BASE}/promoter/${id}/direct-owner`, data),
  promotionBoard: () => request.get(`${BASE}/promoter/promotion-board`),
  reviewPromote: (id) => request.post(`${BASE}/promoter/${id}/review-promote`),
  grantP4: (id, data) => request.post(`${BASE}/promoter/${id}/grant-p4`, data)
}

// 直营管理（直营经理 M1-M5 / 直营业务 D1-D5）及 P1-P4 强制归口绑定
export const mktDirectStaffApi = {
  list: (params) => request.get(`${BASE}/direct-staff/list`, { params }),
  options: () => request.get(`${BASE}/direct-staff/options`),
  gradeRules: () => request.get(`${BASE}/direct-staff/grade-rules`),
  unboundPartners: () => request.get(`${BASE}/direct-staff/unbound-partners`),
  boundPartners: (promoterId) => request.get(`${BASE}/direct-staff/${promoterId}/bound-partners`),
  create: (data) => request.post(`${BASE}/direct-staff`, data),
  updateGrade: (promoterId, data) => request.put(`${BASE}/direct-staff/${promoterId}/grade`, data),
  updateStatus: (promoterId, data) => request.post(`${BASE}/direct-staff/${promoterId}/status`, data),
  bind: (data) => request.post(`${BASE}/direct-staff/bind`, data),
  batchBind: (data) => request.post(`${BASE}/direct-staff/batch-bind`, data)
}

// 营销组织架构：P4 → P3 → P2 的邀请层级、各层级推荐的已签约客户，P4 调整成员层级
export const mktOrgApi = {
  tree: () => request.get(`${BASE}/org/tree`),
  customers: (id) => request.get(`${BASE}/org/${id}/customers`),
  positionPreview: (id, params) => request.get(`${BASE}/org/${id}/position-preview`, { params }),
  position: (id, data) => request.post(`${BASE}/org/${id}/position`, data)
}

// 角色称号与管理参数；按单佣金由客户所属 P4 在小程序配置
export const mktPositionApi = {
  list: () => request.get(`${BASE}/position/list`),
  update: (data) => request.put(`${BASE}/position`, data),
  depth: () => request.get(`${BASE}/position/depth`),
  setDepth: (data) => request.put(`${BASE}/position/depth`, data),
  reviewNow: () => request.post(`${BASE}/position/review-now`)
}

// 客户评级
export const mktGradeApi = {
  list: () => request.get(`${BASE}/grade/list`),
  update: (data) => request.put(`${BASE}/grade`, data)
}

// 客户(复用 crm_customer,加评级/推荐人/签约方式/锁定)
export const mktCustomerApi = {
  create: (data) => request.post(`${BASE}/customer`, data),
  referrers: (params) => request.get(`${BASE}/customer/referrers`, { params }),
  page: (params) => request.get(`${BASE}/customer/page`, { params }),
  get: (id) => request.get(`${BASE}/customer/${id}`),
  pricing: (id) => request.get(`${BASE}/customer/${id}/pricing`),
  remove: (id) => request.delete(`${BASE}/customer/${id}`),
  assignWarehouse: (id, data) => request.post(`${BASE}/customer/${id}/assign-warehouse`, data),
  progress: (id, data) => request.post(`${BASE}/customer/${id}/progress`, data),
  suggestGrade: (id) => request.get(`${BASE}/customer/${id}/suggest-grade`),
  grade: (id, data) => request.post(`${BASE}/customer/${id}/grade`, data),
  signMode: (id, data) => request.post(`${BASE}/customer/${id}/sign-mode`, data),
  creditCode: (id, data) => request.post(`${BASE}/customer/${id}/credit-code`, data),
  referrer: (id, data) => request.post(`${BASE}/customer/${id}/referrer`, data),
  lose: (id, data) => request.post(`${BASE}/customer/${id}/lose`, data),
  restore: (id, data) => request.post(`${BASE}/customer/${id}/restore`, data),
  // 锁定
  lock: (id) => request.get(`${BASE}/customer/${id}/lock`),
  prelock: (id, data) => request.post(`${BASE}/customer/${id}/lock/prelock`, data),
  confirmLock: (lockId) => request.post(`${BASE}/customer/lock/${lockId}/confirm`),
  extendLock: (lockId, data) => request.post(`${BASE}/customer/lock/${lockId}/extend`, data),
  releaseLock: (lockId, data) => request.post(`${BASE}/customer/lock/${lockId}/release`, data),
  transferLock: (lockId, data) => request.post(`${BASE}/customer/lock/${lockId}/transfer`, data)
}

// Sensitive cross-warehouse competition protection list (server restricts to park admins).
export const mktCompetitionProtectionApi = {
  page: (params) => request.get(`${BASE}/competition-protection/page`, { params })
}

// 云仓服务合同
export const mktContractApi = {
  page: (params) => request.get(`${BASE}/contract/page`, { params }),
  get: (id) => request.get(`${BASE}/contract/${id}`),
  versions: (id) => request.get(`${BASE}/contract/${id}/versions`),
  create: (data) => request.post(`${BASE}/contract`, data),
  update: (data) => request.put(`${BASE}/contract`, data),
  submit: (id) => request.post(`${BASE}/contract/${id}/submit`),
  audit: (id, data) => request.post(`${BASE}/contract/${id}/audit`, data),
  signOffline: (id, data) => request.post(`${BASE}/contract/${id}/sign-offline`, data),
  confirmDeposit: (id, data) => request.post(`${BASE}/contract/${id}/confirm-deposit`, data),
  prepareDeposit: id => request.post(`${BASE}/contract/${id}/prepare-deposit`),
  effectDirect: (id) => request.post(`${BASE}/contract/${id}/effect-direct`),
  perform: (id) => request.post(`${BASE}/contract/${id}/perform`),
  amend: (id, data) => request.post(`${BASE}/contract/${id}/amend`, data),
  amendDone: (id, data) => request.post(`${BASE}/contract/${id}/amend-done`, data),
  amendCancel: (id, data) => request.post(`${BASE}/contract/${id}/amend-cancel`, data),
  renew: (id, data) => request.post(`${BASE}/contract/${id}/renew`, data),
  terminate: (id, data) => request.post(`${BASE}/contract/${id}/terminate`, data),
  remove: (id, data) => request.delete(`${BASE}/contract/${id}`, { data }),
  void: (id, data) => request.post(`${BASE}/contract/${id}/void`, data),
  assignWarehouse: (id, data) => request.post(`${BASE}/contract/${id}/assign-warehouse`, data)
}

// 合同模板
export const mktTemplateApi = {
  page: (params) => request.get(`${BASE}/template/page`, { params }),
  list: () => request.get(`${BASE}/template/list`),
  add: (data) => request.post(`${BASE}/template`, data),
  update: (data) => request.put(`${BASE}/template`, data),
  remove: (id) => request.delete(`${BASE}/template/${id}`)
}

// 云仓 + 加盟
export const mktWarehouseApi = {
  remove: (id, data) => request.delete(`${BASE}/warehouse/${id}`, { data }),

  maintenance: (params) => request.get(`${BASE}/warehouse/maintenance`, { params }),
  page: (params) => request.get(`${BASE}/warehouse/page`, { params }),
  online: () => request.get(`${BASE}/warehouse/online`),
  get: (id) => request.get(`${BASE}/warehouse/${id}`),
  apply: (data) => request.post(`${BASE}/warehouse`, data),
  update: (data) => request.put(`${BASE}/warehouse`, data),
  steps: (id) => request.get(`${BASE}/warehouse/${id}/steps`),
  passQualification: (id, data) => request.post(`${BASE}/warehouse/${id}/qualify/pass`, data),
  rejectQualification: (id, data) => request.post(`${BASE}/warehouse/${id}/qualify/reject`, data),
  useYunshan: (id) => request.post(`${BASE}/warehouse/${id}/order-mode/yunshan`),
  selectErp: (id) => request.post(`${BASE}/warehouse/${id}/order-mode/erp`),
  confirmErp: (id) => request.post(`${BASE}/warehouse/${id}/order-mode/erp/confirm`),
  markErp: (id) => request.post(`${BASE}/warehouse/${id}/erp/mark-connected`),
  signAgreement: (id, data) => request.post(`${BASE}/warehouse/${id}/agreement`, data),
  pause: (id, data) => request.post(`${BASE}/warehouse/${id}/pause`, data),
  resume: (id) => request.post(`${BASE}/warehouse/${id}/resume`),
  exit: (id, data) => request.post(`${BASE}/warehouse/${id}/exit`, data),
  staff: (id) => request.get(`${BASE}/warehouse/${id}/staff`),
  createStaff: (id, data) => request.post(`${BASE}/warehouse/${id}/staff`, data),
  updateStaff: (id, staffId, data) => request.put(`${BASE}/warehouse/${id}/staff/${staffId}`, data)
}

// 计佣订单
export const mktOrderApi = {
  page: (params) => request.get(`${BASE}/order/page`, { params }),
  // 按服务合同汇总(合同号/伙伴/客户/云仓筛选,聚合订单数/服务费/佣金池)
  contractSummary: (params) => request.get(`${BASE}/order/contract-summary`, { params }),
  // 合同佣金分配:链路成员+当前每单金额配置(仅P4可改)
  contractPricing: (params) => request.get(`${BASE}/order/contract-pricing`, { params }),
  saveContractPricing: (data) => request.post(`${BASE}/order/contract-pricing`, data),
  // 合同链路已产生佣金(按成员汇总)
  contractCommissions: (params) => request.get(`${BASE}/order/contract-commissions`, { params }),
  get: (id) => request.get(`${BASE}/order/${id}`),
  void: (id, data) => request.post(`${BASE}/order/${id}/void`, data),
  splits: (id) => request.get(`${BASE}/order/${id}/splits`)
}

// 佣金结算
export const mktCommissionApi = {
  page: (params) => request.get(`${BASE}/commission/page`, { params }),
  monthly: (params) => request.get(`${BASE}/commission/monthly`, { params }),
  settle: (ids) => postRaw(`${BASE}/commission/settle`, { ids }),
  void: (id, data) => request.post(`${BASE}/commission/${id}/void`, data),
  batches: (params) => request.get(`${BASE}/commission/batches`, { params }),
  // 按合同月结:data = { contractId, month: 'YYYY-MM' };已结束的月份随时可结(不早于合同开始月),默认结算上个月
  settleContract: (data) => postRaw(`${BASE}/commission/settle-contract`, data)
}

// 提现
export const mktWithdrawalApi = {
  page: (params) => request.get(`${BASE}/withdrawal/page`, { params }),
  manualOptions: (keyword) => request.get(`${BASE}/withdrawal/manual-options`, { params: { keyword } }),
  manualContext: (promoterId) => request.get(`${BASE}/withdrawal/manual-context/${promoterId}`),
  approvalIdentity: () => request.get(`${BASE}/withdrawal/approval-identity`),
  saveApprovalIdentity: (data) => request.put(`${BASE}/withdrawal/approval-identity`, data),
  payAccount: (id) => request.get(`${BASE}/withdrawal/${id}/pay-account`),
  balance: (promoterId) => request.get(`${BASE}/withdrawal/balance/${promoterId}`),
  manual: (data) => request.post(`${BASE}/withdrawal/manual`, data),
  get: (id) => request.get(`${BASE}/withdrawal/${id}`),
  approve: (id) => request.post(`${BASE}/withdrawal/${id}/approve`),
  reject: (id, data) => request.post(`${BASE}/withdrawal/${id}/reject`, data),
  pay: (id, data) => request.post(`${BASE}/withdrawal/${id}/pay`, data)
}

// 规则参数 / 审计日志
export const mktSettingApi = {
  all: () => request.get(`${BASE}/setting`),
  update: (data) => request.put(`${BASE}/setting`, data),
  save: (data) => request.put(`${BASE}/setting`, data)
}
export const mktAuditApi = {
  page: (params) => request.get(`${BASE}/audit/page`, { params })
}

// ERP 对接(阶段 C 只留接口:凭证 / 映射 / 日志)
export const mktErpApi = {
  get: (warehouseId) => request.get(`${BASE}/erp/warehouse/${warehouseId}`),
  issue: (warehouseId) => request.post(`${BASE}/erp/warehouse/${warehouseId}/issue`),
  resetSecret: (warehouseId) => request.post(`${BASE}/erp/warehouse/${warehouseId}/reset-secret`),
  update: (warehouseId, data) => request.put(`${BASE}/erp/warehouse/${warehouseId}`, data),
  mappings: (warehouseId) => request.get(`${BASE}/erp/warehouse/${warehouseId}/mappings`),
  saveMapping: (warehouseId, data) => request.post(`${BASE}/erp/warehouse/${warehouseId}/mappings`, data),
  deleteMapping: (id) => request.delete(`${BASE}/erp/mappings/${id}`),
  exceptions: (warehouseId, params) => request.get(`${BASE}/erp/warehouse/${warehouseId}/exceptions`, { params }),
  retry: (warehouseId, inboxId, data) => request.post(`${BASE}/erp/warehouse/${warehouseId}/exceptions/${inboxId}/retry`, data),
  logs: (params) => request.get(`${BASE}/erp/logs`, { params })
}

// 云山主动拉取发货票数；云山凭证仅保存在服务端。
const YUNSHAN = `${BASE}/yunshan`
export const mktWarehouseOperationsApi = {
  sites: (warehouseId, params) => request.get(`${BASE}/warehouse-operations/${warehouseId}/sites`, { params }),
  createSite: (warehouseId, data) => request.post(`${BASE}/warehouse-operations/${warehouseId}/sites`, data),
  links: (warehouseId, params) => request.get(`${BASE}/warehouse-operations/${warehouseId}/links`, { params }),
  createLink: (warehouseId, data) => request.post(`${BASE}/warehouse-operations/${warehouseId}/links`, data),
  setLinkStatus: (warehouseId, id, data) => request.put(`${BASE}/warehouse-operations/${warehouseId}/links/${id}/status`, data),
  deleteLink: (warehouseId, id) => request.delete(`${BASE}/warehouse-operations/${warehouseId}/links/${id}`)
}

export const mktYunshanApi = {
  customerSites: (warehouseId, customerId) => request.get(`${YUNSHAN}/warehouse/${warehouseId}/customers/${customerId}/sites`),
  directory: (warehouseId, data) => request.post(`${YUNSHAN}/warehouse/${warehouseId}/directory`, data, { timeout: 30000 }),
  config: (warehouseId) => request.get(`${YUNSHAN}/config`, { params: { warehouseId } }),
  saveConnection: (warehouseId, data) => request.put(`${YUNSHAN}/warehouse/${warehouseId}/connection`, data, { timeout: 60000 }),
  localWarehouses: (params) => request.get(`${YUNSHAN}/warehouses`, { params }),
  localWarehouse: (id) => request.get(`${YUNSHAN}/warehouses/${id}`),
  customers: (params) => request.get(`${YUNSHAN}/customers`, { params }),
  owners: (params) => request.get(`${YUNSHAN}/entity/owners`, { params, timeout: 30000 }),
  warehouses: (params) => request.get(`${YUNSHAN}/entity/warehouses`, { params, timeout: 30000 }),
  maps: (warehouseId) => request.get(`${YUNSHAN}/warehouse/${warehouseId}/maps`),
  createMap: (warehouseId, data) => request.post(`${YUNSHAN}/warehouse/${warehouseId}/maps`, data, { timeout: 180000 }),
  setStatus: (id, status) => request.put(`${YUNSHAN}/maps/${id}/status`, { status }),
  sync: (id, data) => request.post(`${YUNSHAN}/maps/${id}/sync`, data, { timeout: 180000 }),
  volume: (params) => request.get(`${YUNSHAN}/volume`, { params }),
  monthly: (params) => request.get(`${YUNSHAN}/monthly`, { params }),
  generateOrders: (data) => request.post(`${YUNSHAN}/orders/generate`, data, { timeout: 180000 }),
  backfillPreview: (params) => request.get(`${YUNSHAN}/orders/backfill-preview`, { params, timeout: 60000 }),
  lastRun: () => request.get(`${YUNSHAN}/orders/last-run`),
  dailyOrders: (params) => request.get(`${YUNSHAN}/orders/daily`, { params }),
  syncStatus: (warehouseIds) => request.get(`${YUNSHAN}/sync-status`, { params: { warehouseIds: warehouseIds.join(',') } }),
  reconcile: (params) => request.get(`${YUNSHAN}/reconcile`, { params, timeout: 180000 }),
  logs: (params) => request.get(`${YUNSHAN}/logs`, { params })
}

export const mktBillApi = {
  warehouses: (contractId) => request.get(`${BASE}/bill/warehouses`, { params: { contractId } }),
  generateFixed: () => request.post(`${BASE}/bill/generate-fixed`),
  receive: (id,data) => request.post(`${BASE}/bill/${id}/receive`, data),
  page: (params) => request.get(`${BASE}/bill/page`, { params }),
  generate: (data) => request.post(`${BASE}/bill/generate`, data),
  lines: (id) => request.get(`${BASE}/bill/${id}/lines`),
  resolve: (id, data) => request.post(`${BASE}/bill/${id}/resolve`, data)
}
export const mktSettlementApi = {
  directPayments: (params) => request.get(`${BASE}/settlement/direct-payment/page`, { params }),
  page: (params) => request.get(`${BASE}/settlement/page`, { params }),
  generate: (data) => request.post(`${BASE}/settlement/generate`, data),
  lines: (id) => request.get(`${BASE}/settlement/${id}/lines`),
  resolve: (id, data) => request.post(`${BASE}/settlement/${id}/resolve`, data),
  pay: (id, data) => request.post(`${BASE}/settlement/${id}/pay`, data),
  directPayment: (data) => request.post(`${BASE}/settlement/direct-payment`, data),
  // 票数对账:ERP(云山)发货票数 vs 系统计佣订单数
  ticketReconcile: (params) => request.get(`${BASE}/settlement/ticket-reconcile`, { params })
}

const PUBLIC_SEA = `${BASE}/public-sea`
export const mktPublicSeaApi = {
  summary: (params) => request.get(`${PUBLIC_SEA}/summary`, { params }),
  page: (params) => request.get(`${PUBLIC_SEA}/page`, { params }),
  mapPoints: (params) => request.get(`${PUBLIC_SEA}/map-points`, { params }),
  washFile: (formData, params) => request.post(`${PUBLIC_SEA}/wash-file`, formData, {
    params,
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 60000
  }),
  washRows: (data) => request.post(`${PUBLIC_SEA}/wash-rows`, data, { timeout: 60000 }),
  washBatch: (batchNo) => request.get(`${PUBLIC_SEA}/wash-batches/${batchNo}`),
  washBatches: (params) => request.get(`${PUBLIC_SEA}/wash-batches`, { params }),
  shopLookup: (data) => request.post(`${PUBLIC_SEA}/shop-lookup`, data, { timeout: 30000 }),
  amapRadar: (data) => request.post(`${PUBLIC_SEA}/amap-radar`, data, { timeout: 30000 }),
  claim: (customerId) => request.post(`${PUBLIC_SEA}/${customerId}/claim`),
  assign: (customerId, data) => request.post(`${PUBLIC_SEA}/${customerId}/assign`, data),
  revive: (customerId, data) => request.post(`${PUBLIC_SEA}/${customerId}/revive`, data),
  visitCheckin: (customerId, data) => request.post(`${PUBLIC_SEA}/${customerId}/visit-checkin`, data),
  checkins: (customerId) => request.get(`${PUBLIC_SEA}/${customerId}/checkins`),
  followups: (customerId) => request.get(`${PUBLIC_SEA}/${customerId}/followups`),
  addFollowup: (customerId, data) => request.post(`${PUBLIC_SEA}/${customerId}/followups`, data),
  firstTouch: (customerId, data) => request.post(`${PUBLIC_SEA}/${customerId}/first-touch`, data),
  feedWarehouses: (customerId, data) => request.post(`${PUBLIC_SEA}/${customerId}/feed-warehouses`, data),
  batchFeedWarehouses: (data) => request.post(`${PUBLIC_SEA}/batch-feed-warehouses`, data),
  release: (customerId, data) => request.post(`${PUBLIC_SEA}/${customerId}/release`, data)
}

const CONNECTORS = `${BASE}/connectors`
export const mktConnectorHubApi = {
  overview: () => request.get(`${CONNECTORS}/overview`),
  save: (code, data) => request.put(`${CONNECTORS}/${code}`, data),
  ping: (code) => request.post(`${CONNECTORS}/${code}/ping`),
  pullLeads: (data) => request.post(`${CONNECTORS}/pull-leads`, data, { timeout: 30000 }),
  createShopVerifyInvite: (customerId, data) => request.post(`${CONNECTORS}/customers/${customerId}/shop-verify-invite`, data),
  listShopVerifications: (customerId) => request.get(`${CONNECTORS}/customers/${customerId}/shop-verifications`),
  adoptShopVerification: (customerId, sessionId) => request.post(`${CONNECTORS}/customers/${customerId}/shop-verifications/${sessionId}/adopt`),
  privacyCall: (customerId, data) => request.post(`${CONNECTORS}/customers/${customerId}/privacy-call`, data),
  waybillSpotCheck: (data) => request.post(`${CONNECTORS}/waybill-spot-check`, data),
  listWaybillChecks: (params) => request.get(`${CONNECTORS}/waybill-spot-checks`, { params }),
  verifyInvoice: (data) => request.post(`${CONNECTORS}/invoice-verify`, data),
  listInvoiceLogs: (params) => request.get(`${CONNECTORS}/invoice-verify-logs`, { params })
}

export { mktPublicOpenApi } from './publicMarketing'

