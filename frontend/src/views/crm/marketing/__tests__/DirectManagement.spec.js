import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import DirectManagement from '../DirectManagement.vue'
import { mktDirectStaffApi } from '@/api/marketing'

vi.mock('@/api/marketing', () => ({
  mktDirectStaffApi: {
    list: vi.fn(),
    options: vi.fn(),
    gradeRules: vi.fn(),
    unboundPartners: vi.fn(),
    boundPartners: vi.fn(),
    create: vi.fn(),
    updateGrade: vi.fn(),
    updateStatus: vi.fn(),
    bind: vi.fn(),
    batchBind: vi.fn()
  },
  mktPromoterApi: { page: vi.fn().mockResolvedValue({ records: [], total: 0 }) }
}))

describe('DirectManagement 直营管理（M1-M5 / D1-D5）与 P1-P4 强制归口绑定', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mktDirectStaffApi.gradeRules.mockResolvedValue([
      { gradeCode: 'M2', roleType: 'MANAGER_M', tierLevel: 2, basePay: 9000, kpiBasePay: 2000, totalFixedPay: 11000 },
      { gradeCode: 'D3', roleType: 'STAFF_D', tierLevel: 3, basePay: 5600, kpiBasePay: 1400, totalFixedPay: 7000 }
    ])
    mktDirectStaffApi.list.mockResolvedValue([
      {
        promoterId: 101, name: '王海燕', phone: '13800001001', status: 1,
        staffTrack: 'INT_M', trackLabel: '直营经理', directGrade: 'M2', gradeLabel: '直营经理 M2',
        employmentStatus: 'ACTIVE', zhirenEmpNo: 'ZR-10012', basePay: 9000, kpiBasePay: 2000,
        totalFixedPay: 11000, boundCount: 4
      },
      {
        promoterId: 102, name: '张明远', phone: '13800001002', status: 1,
        staffTrack: 'INT_D', trackLabel: '直营业务', directGrade: 'D3', gradeLabel: '直营业务 D3',
        employmentStatus: 'ACTIVE', zhirenEmpNo: 'ZR-10086', basePay: 5600, kpiBasePay: 1400,
        totalFixedPay: 7000, boundCount: 2
      }
    ])
    mktDirectStaffApi.options.mockResolvedValue([
      { promoterId: 101, name: '王海燕', staffTrack: 'INT_M', directGrade: 'M2', label: '[直营经理 M2] 王海燕' },
      { promoterId: 102, name: '张明远', staffTrack: 'INT_D', directGrade: 'D3', label: '[直营业务 D3] 张明远' }
    ])
    mktDirectStaffApi.unboundPartners.mockResolvedValue([
      { id: 301, name: '新招商专员', phone: '13900000301', positionCode: 'P1', inviteCode: 'ABC23456' }
    ])
  })

  it('加载直营经理 M1-M5、直营业务 D1-D5 与待绑定 P1-P4 统计并支持展示', async () => {
    const wrapper = mount(DirectManagement, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('直营经理（M1–M5）')
    expect(wrapper.text()).toContain('直营业务（D1–D5）')
    expect(wrapper.text()).toContain('王海燕')
    expect(wrapper.text()).toContain('M2')
    expect(wrapper.text()).toContain('张明远')
    expect(wrapper.text()).toContain('D3')
    expect(wrapper.text()).toContain('待绑定直营的 P1–P4')
    wrapper.unmount()
  })
})
