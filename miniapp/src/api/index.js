import { get, post, put, request, uploadMpFile, downloadMpEvidenceFile } from '@/utils/request'
export const shipmentApi = {
  report: params => get('/shipments', params),
  trend: params => get('/shipments/trend', params)
}
export const settlementApi = {
  overview: () => get('/settlement')
}

export const authApi = {
  quickLogin: data => post('/auth/quick-login', data),
  wxLogin: (jsCode, appId) => post('/auth/wx-login', { jsCode, appId }),
  passwordLogin: (data) => post('/auth/password-login', data),
  passwordRegister: (data) => post('/auth/password-register', data),
  passwordSetup: (data) => post('/auth/password-setup', data),
  passwordStatus: () => get('/auth/password-status'),
  bindPhone: (data) => post('/auth/bind-phone', data),
  bindInvite: (inviteCode) => post('/auth/bind-invite', { inviteCode })
}
export const meApi = {
  me: () => get('/me'),
  update: (data) => put('/me', data),
  agree: (version) => post('/me/agree', { version }),
  accountStatus: () => get('/me/account'),
  account: (data) => put('/me/account', data),
  home: () => get('/home'),
  workbench: () => get('/workbench'),
  position: () => get('/position'),
  team: () => get('/team'),
  addTeamMember: (data) => post('/team/member', data),
  setMemberPhone: (id, phone) => put(`/team/member/${id}/phone`, { phone }),
  poster: () => get('/poster')
}
export const pricingApi = {
  allocations: () => get('/pricing/allocations'),
  contract: id => get(`/pricing/contract/${id}`),
  saveContract: (id, data) => put(`/pricing/contract/${id}`, data),
  customers: () => get('/pricing/customers'),
  beneficiaries: () => get('/pricing/beneficiaries'),
  team: () => get('/pricing/team'),
  positions: () => get('/pricing/positions'),
  setPosition: (promoterId, code) => put(`/pricing/team/${promoterId}/position`, { code }),
  customer: (customerId) => get(`/pricing/customer/${customerId}`),
  save: (customerId, data) => put(`/pricing/customer/${customerId}`, data)
}
export const bizApi = {
  referralLink: () => get('/referral-link'),
  referral: (data) => post('/referral', data),
  customers: (params) => get('/referral/page', params),
  customer: (id) => get(`/referral/${id}`),
  removeCustomer: (id) => request('DELETE', `/referral/${id}`),
  extend: (id, reason) => post(`/referral/${id}/extend`, { reason }),
  warehouses: () => get('/warehouses'),
  commissions: (params) => get('/commission/page', params),
  balance: () => get('/withdrawal/balance'),
  withdraw: (amount) => post('/withdrawal', { amount }),
  withdrawals: (params) => get('/withdrawal/page', params),
  withdrawal: id => get(`/withdrawal/${id}`),
  noticeRead: (id) => post(`/notice/${id}/read`),
  notices: (params) => get('/notice/page', params)
}

export const withdrawalApprovalApi = {
  capability: () => get('/withdrawal/approval/capability'),
  page: params => get('/withdrawal/approval/page', params),
  detail: id => get(`/withdrawal/approval/${id}`),
  audit: (id, data) => post(`/withdrawal/approval/${id}/audit`, data)
}

export const accountAdminApi = {
  page: params => get('/admin/accounts', params),
  create: data => post('/admin/accounts', data),
  invite: (id, data) => put(`/admin/accounts/mp/${id}/invite-code`, data),
  status: (type, id, data) => put(`/admin/accounts/${type}/${id}/login-status`, data),
  remove: (type, id, reason) => request('DELETE', `/admin/accounts/${type}/${id}`, { reason })
}
export const adminOverviewApi = {
  overview: params => get('/admin/overview', params),
  customer: (id, params) => get(`/admin/overview/customer/${id}`, params)
}
export const publicReferralApi = {
  info: token => get(`/public/referral/${encodeURIComponent(token)}`),
  submit: (token, data) => post(`/public/referral/${encodeURIComponent(token)}`, data)
}
export const v3WorkbenchApi = {
  showingEnabled: () => get('/v3/showing-enabled'),
  issueShowingCode: (customerId, warehouseId) => post('/v3/masked-inquiry', { customerId, warehouseId }),
  createMaskedInquiry: data => post('/v3/masked-inquiry', data),
  scanShowingCode: showingCode => post('/v3/showing-code/scan', { showingCode }),
  submitVisitCheckin: data => post('/v3/visit-checkin', data),
  actionRules: () => get('/actions/rules'),
  submitAction: data => post('/actions/submit', data),
  uploadActionEvidence: (filePath, kind) => uploadMpFile(filePath, '/actions/evidence', { kind }),
  downloadEvidenceFile: fileRef => downloadMpEvidenceFile(fileRef),
  customerLocation: customerId => get(`/actions/customer-location/${customerId}`),
  myActions: bizMonth => get('/actions/mine', bizMonth ? { bizMonth } : undefined),
  myActionProgress: () => get('/actions/my-progress'),
  pendingAudit: () => get('/actions/pending-audit'),
  auditAction: (id, data) => post(`/actions/${id}/audit`, data)
}
