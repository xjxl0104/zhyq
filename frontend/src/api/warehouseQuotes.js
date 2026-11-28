import request from '@/utils/request'

const quote = '/crm/marketing/quote'
const scoped = projectId => ({ params: { projectId } })

export const quoteApi = {
  card: (id, projectId) => request.get(`${quote}/warehouses/${id}/rate-card`, scoped(projectId)),
  versions: (id, projectId) => request.get(`${quote}/warehouses/${id}/versions`, scoped(projectId)),
  save: (id, projectId, data) => request.put(`${quote}/warehouses/${id}/rate-card`, JSON.stringify(data), {
    ...scoped(projectId), headers: { 'Content-Type': 'application/json' }
  }),
  intake: (id, projectId) => request.get(`/crm/marketing/customer/${id}/quote-intake`, scoped(projectId)),
  saveIntake: (id, projectId, requirements) => request.put(`/crm/marketing/customer/${id}/quote-intake`, requirements, scoped(projectId)),
  calibrateIntake: (id, projectId, orders) => request.post(`/crm/marketing/customer/${id}/quote-intake/calibrate`, { orders }, scoped(projectId)),
  confirmProject: (id, projectId) => request.post(`/crm/marketing/customer/${id}/quote-intake/project`, null, scoped(projectId)),
  comparison: (id, projectId) => request.get(`${quote}/customers/${id}/comparison`, scoped(projectId)),
  advice: (id, projectId) => request.get(`${quote}/customers/${id}/advice`, scoped(projectId)),
  retry: (id, projectId) => request.post(`${quote}/customers/${id}/advice/retry`, null, scoped(projectId)),
  contractSnapshot: id => request.get(`/crm/marketing/contract/${id}/std-snapshot`),
  syncContractSnapshot: id => request.post(`/crm/marketing/contract/${id}/sync-snapshot`),
  approveContractRedlines: (id, approvalNote) => request.post(`/crm/marketing/contract/${id}/approve-redlines`, { approvalNote }),
  prepayPoolList: (projectId, waterStatus = 'ALL') => request.get('/crm/marketing/customer/prepay-pool/list', {
    params: { projectId, waterStatus }
  }),
  prepayPoolDetail: (customerId, projectId) => request.get(`/crm/marketing/customer/${customerId}/prepay-pool`, scoped(projectId)),
  topupPrepayPool: (customerId, projectId, payload) => request.post(`/crm/marketing/customer/${customerId}/prepay-topup`, payload, scoped(projectId)),
  warehouseInspection: (warehouseId, projectId) => request.get(`/crm/marketing/warehouse/${warehouseId}/std-inspection`, scoped(projectId)),
  saveWarehouseInspection: (warehouseId, projectId, payload) => request.put(`/crm/marketing/warehouse/${warehouseId}/std-inspection`, payload, scoped(projectId)),
  warehouseSlaList: (warehouseId, projectId) => request.get(`/crm/marketing/warehouse/${warehouseId}/std-sla`, scoped(projectId)),
  saveWarehouseSla: (warehouseId, projectId, payload) => request.post(`/crm/marketing/warehouse/${warehouseId}/std-sla`, payload, scoped(projectId)),
  claimList: (projectId, warehouseId) => request.get('/crm/marketing/settlement/claims', { params: { projectId, warehouseId } }),
  createClaim: (projectId, payload) => request.post('/crm/marketing/settlement/claims', payload, scoped(projectId)),
  customerSkus: (customerId, projectId) => request.get(`/crm/marketing/customer/${customerId}/skus`, scoped(projectId)),
  saveCustomerSku: (customerId, projectId, payload) => request.post(`/crm/marketing/customer/${customerId}/skus`, payload, scoped(projectId)),
  customerAsns: (customerId, projectId) => request.get(`/crm/marketing/customer/${customerId}/asns`, scoped(projectId)),
  createCustomerAsn: (customerId, projectId, payload) => request.post(`/crm/marketing/customer/${customerId}/asns`, payload, scoped(projectId)),
  customerCreditProfile: (customerId, projectId) => request.get(`/crm/marketing/customer/${customerId}/credit-profile`, scoped(projectId)),
  saveCustomerCreditProfile: (customerId, projectId, payload) => request.put(`/crm/marketing/customer/${customerId}/credit-profile`, payload, scoped(projectId)),
  relocations: projectId => request.get('/crm/marketing/warehouse/scale/relocations', scoped(projectId)),
  createRelocation: (projectId, payload) => request.post('/crm/marketing/warehouse/scale/relocations', payload, scoped(projectId)),
  peakLocks: projectId => request.get('/crm/marketing/warehouse/scale/peak-locks', scoped(projectId)),
  createPeakLock: (projectId, payload) => request.post('/crm/marketing/warehouse/scale/peak-locks', payload, scoped(projectId)),
  auditInsurancePrivacy: (projectId, payload) => request.post('/crm/marketing/warehouse/scale/insurance-privacy-audit', payload, scoped(projectId)),
  sealContractEsign: (contractId, provider = 'ESIGN') => request.post(`/crm/marketing/warehouse/scale/esign-seal/${contractId}`, null, { params: { provider } }),
  hqCourierPlans: projectId => request.get('/crm/marketing/warehouse/scale/hq-courier-plans', scoped(projectId)),
  saveHqCourierPlan: (projectId, payload) => request.post('/crm/marketing/warehouse/scale/hq-courier-plans', payload, scoped(projectId))
}
