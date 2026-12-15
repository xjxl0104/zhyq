import { mount, flushPromises } from '@vue/test-utils'
import { describe, it, expect, vi } from 'vitest'
import WarehouseScaleBarriersDrawer from '../WarehouseScaleBarriersDrawer.vue'

vi.mock('@/api/warehouseQuotes', () => ({
  quoteApi: {
    relocations: vi.fn(async () => [{ relocNo: 'REL-001', relocMode: 'BREACH_ZERO_WAIT', noticeDays: 0, cutoverDate: '2026-11-27', fromWhDeductTotal: 4500 }]),
    createRelocation: vi.fn(async () => ({})),
    peakLocks: vi.fn(async () => [{ lockNo: 'PEAK-001', campaignName: '双11峰值锁量', lockedOrders: 20000, guaranteed130Cap: 26000, deferredExemptOrders: 0, passThroughSurchargeTotal: 14400 }]),
    createPeakLock: vi.fn(async () => ({})),
    auditInsurancePrivacy: vi.fn(async () => ({})),
    sealContractEsign: vi.fn(async () => ({ sha256EvidenceHash: '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08' })),
    hqCourierPlans: vi.fn(async () => [{ planCode: 'HQ-YTO-05KG', carrierName: '圆通', hqBasePrice: 1.52, whEmpowerPrice: 1.65, unitSpreadDelta: 0.13, monthlyProfitPoolEst: 195000 }]),
    saveHqCourierPlan: vi.fn(async () => ({}))
  }
}))

const gradeState = vi.hoisted(() => ({ issued: null }))
vi.mock('@/api/marketingV3', () => ({
  marketingV3Api: {
    gradeActionBoard: vi.fn(async () => ({
      rectifications: [{ id: 1, warehouseName: '宁波B仓', evalMonth: '2026-11', totalScore: 70, deadlineDate: '2026-11-23', status: 'OPEN' },
        { id: 2, warehouseName: '苏州B仓', evalMonth: '2026-10', totalScore: 66, status: 'RESTORED', restoredMonth: '2026-11', restoredScore: 81 }],
      relocationPlans: [
        { id: 9, warehouseId: 3, warehouseName: '嘉兴C仓', customerName: '甲公司', evalMonth: '2026-11', planCutoverDate: '2026-11-23', status: 'PENDING_TARGET' },
        { id: 10, warehouseId: 3, warehouseName: '嘉兴C仓', customerName: '乙公司', evalMonth: '2026-11', status: 'ISSUED', relocationOrderId: 77 }
      ]
    })),
    pendingContractSwitches: vi.fn(async () => [
      { relocationId: 5, relocNo: 'REL-005', customerName: '甲公司', fromWarehouseId: 3, toWarehouseId: 4, subWarehouseId: 81, contractId: 70 }
    ]),
    gradeActionTargets: vi.fn(async () => [{ warehouseId: 4, warehouseName: '杭州A仓', tierGrade: 'A', serviceScore: 85 }, { warehouseId: 6, warehouseName: '上海S仓', tierGrade: 'S', serviceScore: 95 }]),
    runGradeActions: vi.fn(async () => ({ enabled: true, evalMonth: '2026-11', rectificationNotices: 1, restoredNotices: 0, relocationPlans: 2 })),
    issueRelocationPlan: vi.fn(async (id, toWarehouseId) => { gradeState.issued = [id, toWarehouseId]; return { relocationOrderId: 78 } }),
    switchRelocationContract: vi.fn(async () => ({ newSubWarehouseId: 90 }))
  }
}))

describe('P2/P3 收官规模化壁垒工作簿 Sheet 11~15 组件验证', () => {
  it('正确计算违约0等待强切直扣、大促130%上限、保额敞口与隐私脱敏、SHA-256存证及集采19.5万月利润池', async () => {
    const wrapper = mount(WarehouseScaleBarriersDrawer, {
      props: { modelValue: true, projectId: 11 },
      global: {
        stubs: {
          ElDrawer: { props: ['modelValue', 'title'], template: '<div v-if="modelValue"><h2>{{ title }}</h2><slot /></div>' },
          ElAlert: true,
          ElButton: { template: '<button type="button" @click="$emit(\'click\')"><slot /></button>' },
          ElTable: { props: ['data'], template: '<div><div v-for="(r,i) in data" :key="i">{{ JSON.stringify(r) }}</div></div>' },
          ElTableColumn: true
        }
      }
    })
    await flushPromises()
    // Sheet 11: 3800 + (1200 - 500) = 4500
    expect(wrapper.text()).toContain('0天等待强切')
    expect(wrapper.text()).toContain('¥4500.00')

    const tabs = wrapper.findAll('.sheet-tabs button')
    // Sheet 12: 20000 * 1.3 = 26000; 24000 * 0.60 = 14400
    await tabs[1].trigger('click')
    expect(wrapper.text()).toContain('130%上限 26000 单')
    expect(wrapper.text()).toContain('¥14400.00')

    // Sheet 13: 245*10000 - 2000000 = 450000 & 张** / 138****5678
    await tabs[2].trigger('click')
    expect(wrapper.text()).toContain('保额敞口 ¥450000')
    expect(wrapper.text()).toContain('张** / 138****5678')

    // Sheet 15: (1.65 - 1.52) * 50000 * 30 = 195000.00
    await tabs[4].trigger('click')
    expect(wrapper.text()).toContain('单票级差 +¥0.13/票')
    expect(wrapper.text()).toContain('¥195000.00')
    wrapper.unmount()
  })

  it('等级联动：列出整改单与换仓计划，选定新仓后下达换仓工单，填写新仓价格与驻仓客户经理后办理合同分仓切换', async () => {
    const api = (await import('@/api/marketingV3')).marketingV3Api
    const wrapper = mount(WarehouseScaleBarriersDrawer, {
      props: { modelValue: true, projectId: 11 },
      global: {
        stubs: {
          ElDrawer: { props: ['modelValue', 'title'], template: '<div v-if="modelValue"><slot /></div>' },
          ElAlert: true,
          ElButton: { template: '<button type="button" :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' },
          ElTable: { props: ['data'], template: '<div><div v-for="(r,i) in data" :key="i" class="row">{{ JSON.stringify(r) }}</div></div>' },
          ElTableColumn: true
        }
      }
    })
    await flushPromises()
    const text = wrapper.text()
    expect(text).toContain('"warehouseName":"宁波B仓"')
    expect(text).toContain('"status":"OPEN"')
    expect(text).toContain('"status":"RESTORED"')
    expect(text).toContain('"status":"ISSUED","relocationOrderId":77')
    expect(text).toContain('"subWarehouseId":81')
    expect(api.gradeActionTargets).toHaveBeenCalledWith(3, 11)

    // 选定新仓后下达换仓工单
    wrapper.vm.planTargets[9] = 4
    await wrapper.vm.issuePlan({ id: 9 })
    expect(api.issueRelocationPlan).toHaveBeenCalledWith(9, 4)

    // 填写新仓价格与驻仓客户经理后办理合同分仓切换
    Object.assign(wrapper.vm.switchForms[81], { stdPrice: 2, dealPrice: 2.3, whCostFloor: 1.5, newP0PromoterId: 9 })
    await wrapper.vm.switchContract({ relocationId: 5, toWarehouseId: 4, contractId: 70, subWarehouseId: 81 })
    expect(api.switchRelocationContract).toHaveBeenCalledWith(5, {
      toWarehouseId: 4, contractId: 70, subWarehouseId: 81, stdPrice: 2, dealPrice: 2.3, whCostFloor: 1.5, newP0PromoterId: 9
    })
    wrapper.unmount()
  })
})
