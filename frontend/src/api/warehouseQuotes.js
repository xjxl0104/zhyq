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
  comparison: (id, projectId) => request.get(`${quote}/customers/${id}/comparison`, scoped(projectId)),
  advice: (id, projectId) => request.get(`${quote}/customers/${id}/advice`, scoped(projectId)),
  contractSnapshot: id => request.get(`/crm/marketing/contract/${id}/std-snapshot`),
  syncContractSnapshot: id => request.post(`/crm/marketing/contract/${id}/sync-snapshot`),
  approveContractRedlines: (id, approvalNote) => request.post(`/crm/marketing/contract/${id}/approve-redlines`, { approvalNote }),
  prepayPoolList: (projectId, waterStatus = 'ALL') => request.get('/crm/marketing/customer/prepay-pool/list', {
    params: { projectId, waterStatus }
  }),
  prepayPoolDetail: (customerId, projectId) => request.get(`/crm/marketing/customer/${customerId}/prepay-pool`, scoped(projectId)),
  topupPrepayPool: (customerId, projectId, payload) => request.post(`/crm/marketing/customer/${customerId}/prepay-topup`, payload, scoped(projectId))
}
