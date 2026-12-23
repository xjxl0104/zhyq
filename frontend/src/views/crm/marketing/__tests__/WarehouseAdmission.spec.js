import { shallowMount, flushPromises } from '@vue/test-utils'
import { beforeEach, afterEach, describe, it, expect, vi } from 'vitest'
import { ElMessage } from 'element-plus'
import Warehouse from '../Warehouse.vue'
import { mktWarehouseApi } from '@/api/marketing'
import { marketingV3Api } from '@/api/marketingV3'

const { permissions } = vi.hoisted(() => ({ permissions: new Set() }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/utils/permission', () => ({ hasPermission: p => permissions.has(p) }))
vi.mock('@/stores/project', () => ({ useProjectStore: () => ({ projects: [], currentProjectId: 3 }) }))
vi.mock('@/api/marketing', () => ({
  mktWarehouseApi: { page: vi.fn(), remove: vi.fn(), maintenance: vi.fn() },
  mktYunshanApi: { syncStatus: vi.fn() }
}))
vi.mock('@/api/marketingV3', () => ({
  marketingV3Api: { overview: vi.fn(), activateFourGates: vi.fn() }
}))
vi.mock('element-plus', async original => ({ ...await original(), ElMessage: { success: vi.fn(), warning: vi.fn(), error: vi.fn() } }))

const row = { id: 9, code: 'WH-HZ-001', name: '云山华南一区-新华一部', joinStatus: 5 }
const wrappers = []
function mount() {
  const wrapper = shallowMount(Warehouse, {
    global: {
      directives: { loading: {} },
      stubs: {
        Search: true, Plus: true,
        ElTable: { template: '<div><slot /></div>' },
        ElTableColumn: { data: () => ({ row }), template: '<div><slot :row="row" /></div>' },
        ElButton: { props: ['disabled', 'loading'], template: '<button :disabled="disabled || loading"><slot /></button>' },
        ElTag: { template: '<span><slot /></span>' },
        ElDialog: { props: ['modelValue'], template: '<div v-if="modelValue"><slot /><slot name="footer" /></div>' },
        ElForm: { template: '<div><slot /></div>' },
        ElFormItem: { template: '<div><slot /></div>' }
      }
    }
  })
  wrappers.push(wrapper)
  return wrapper
}

beforeEach(() => {
  permissions.clear()
  vi.clearAllMocks()
  mktWarehouseApi.page.mockResolvedValue({ records: [row], total: 1 })
  marketingV3Api.overview.mockResolvedValue({
    warehouses: [{ warehouseId: 9, erpPassed: null, depositBalance: 0, tierGrade: 'A', totalScore: 85, freezeNewLeads: false }]
  })
  marketingV3Api.activateFourGates.mockResolvedValue({ warehouseId: 9, tierGrade: 'A', depositBalance: 50000 })
})
afterEach(() => wrappers.splice(0).forEach(w => w.unmount()))

describe('云仓 V3.1 准入登记入口', () => {
  it('未完成准入登记的云仓展示未准入登记，有审核权限时可提交准入四关与保证金', async () => {
    permissions.add('crm:marketing:warehouse:audit')
    const w = mount()
    await flushPromises()
    expect(w.text()).toContain('未准入登记')
    expect(w.findAll('button').some(b => b.text() === '准入登记')).toBe(true)

    w.vm.openAdmission(row)
    await flushPromises()
    expect(w.vm.admission.visible).toBe(true)
    w.vm.admission.paidDepositAmount = 50000
    await w.vm.submitAdmission()

    expect(marketingV3Api.activateFourGates).toHaveBeenCalledWith({
      warehouseId: 9,
      qualAndStdRateFiled: true,
      erpSignatureVerified: true,
      sandboxTestOrderCount: 3,
      heartbeat24hStable: true,
      sandboxDualSigned: true,
      paidDepositAmount: 50000
    })
    expect(w.vm.admission.visible).toBe(false)
    expect(ElMessage.success).toHaveBeenCalledWith(expect.stringContaining('云仓准入登记已完成'))
  })

  it('无审核权限时不展示准入登记入口，保证金小于等于 0 时阻止提交', async () => {
    const w = mount()
    await flushPromises()
    expect(w.findAll('button').some(b => b.text() === '准入登记')).toBe(false)

    permissions.add('ROLE_admin')
    const w2 = mount()
    await flushPromises()
    w2.vm.openAdmission(row)
    w2.vm.admission.paidDepositAmount = 0
    await w2.vm.submitAdmission()
    expect(marketingV3Api.activateFourGates).not.toHaveBeenCalled()
    expect(w2.vm.admission.error).toContain('大于 0')
  })
})
