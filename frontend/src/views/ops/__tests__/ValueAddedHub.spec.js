import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import ValueAddedHub from '../ValueAddedHub.vue'
import { vasApi } from '@/api/vas'

vi.mock('echarts', () => ({
  init: () => ({
    setOption: vi.fn(),
    resize: vi.fn(),
    dispose: vi.fn()
  })
}))

vi.mock('@/api/vas', () => ({
  vasApi: {
    dashboard: vi.fn(),
    projects: vi.fn(),
    saveProject: vi.fn(),
    deleteProject: vi.fn(),
    monthlySheet: vi.fn(),
    saveMonthlyBatch: vi.fn(),
    syncSolar: vi.fn(),
    deleteRecord: vi.fn(),
    projectHistory: vi.fn(),
    exportExcel: vi.fn()
  }
}))

describe('ValueAddedHub 园区增值看板与自由扩展项目目录', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vasApi.projects.mockResolvedValue([
      { id: 1, code: 'VAS-01', name: '小卖部', category: 'VENUE', dataSource: 'EXTERNAL_MANUAL', opStatus: 'ACTIVE', partnerName: '独立小卖部系统', annualTarget: 50000, sortOrder: 10 },
      { id: 2, code: 'VAS-02', name: '电梯广告', category: 'VENUE', dataSource: 'EXTERNAL_MANUAL', opStatus: 'VACANT', annualTarget: 20000, sortOrder: 20 },
      { id: 4, code: 'VAS-04', name: '光伏电费差价', category: 'ENERGY_SPREAD', dataSource: 'INTERNAL_SOLAR', opStatus: 'ACTIVE', metricLabel: '光伏用电量', metricUnit: '度', annualTarget: 100000, sortOrder: 40 }
    ])
    vasApi.dashboard.mockResolvedValue({
      summary: {
        year: 2026, month: null, totalRevenue: 120000, totalCost: 30000, totalNetProfit: 90000,
        totalTarget: 170000, targetRate: 70.59, totalProjects: 3, activeCount: 2, vacantCount: 1, disabledCount: 0
      },
      monthlySeries: Array.from({ length: 12 }, (_, i) => ({
        period: `2026-${String(i + 1).padStart(2, '0')}`, label: `${i + 1}月`, revenue: 10000, cost: 2500, netProfit: 7500
      })),
      projectBreakdown: [
        { projectId: 4, code: 'VAS-04', name: '光伏电费差价', category: 'ENERGY_SPREAD', dataSource: 'INTERNAL_SOLAR', opStatus: 'ACTIVE', partnerName: '园区水电账期', revenue: 80000, cost: 20000, netProfit: 60000, sharePct: 66.67, annualTarget: 100000, targetRate: 80, metricValue: 38000, metricUnit: '度' },
        { projectId: 1, code: 'VAS-01', name: '小卖部', category: 'VENUE', dataSource: 'EXTERNAL_MANUAL', opStatus: 'ACTIVE', partnerName: '独立小卖部系统', revenue: 40000, cost: 10000, netProfit: 30000, sharePct: 33.33, annualTarget: 50000, targetRate: 80, metricValue: null, metricUnit: '元' }
      ],
      vacantProjects: [
        { id: 2, code: 'VAS-02', name: '电梯广告', opStatus: 'VACANT' }
      ]
    })
    vasApi.monthlySheet.mockResolvedValue([
      { projectId: 1, code: 'VAS-01', name: '小卖部', category: 'VENUE', dataSource: 'EXTERNAL_MANUAL', opStatus: 'ACTIVE', revenue: 4000, cost: 1000, netProfit: 3000, metricValue: 4000, metricUnit: '元', sourceType: 'MANUAL', remark: '' },
      { projectId: 4, code: 'VAS-04', name: '光伏电费差价', category: 'ENERGY_SPREAD', dataSource: 'INTERNAL_SOLAR', opStatus: 'ACTIVE', revenue: 8000, cost: 2000, netProfit: 6000, metricValue: 3800, metricUnit: '度', sourceType: 'AUTO_SOLAR', remark: '' }
    ])
    vasApi.saveMonthlyBatch.mockResolvedValue({ saved: 1 })
    vasApi.syncSolar.mockResolvedValue({ id: 99, revenue: 8000, cost: 2000, netProfit: 6000 })
  })

  it('渲染园区增值看板 KPI、空置待招提醒与各项目创收明细', async () => {
    const wrapper = mount(ValueAddedHub, {
      global: { plugins: [ElementPlus] }
    })
    await flushPromises()

    expect(wrapper.text()).toContain('园区增值看板')
    expect(wrapper.text()).toContain('120,000.00')
    expect(wrapper.text()).toContain('90,000.00')
    expect(wrapper.text()).toContain('电梯广告')
    expect(wrapper.text()).toContain('光伏电费差价')
    expect(wrapper.text()).toContain('小卖部')
    wrapper.unmount()
  })

  it('切换到月度填报页支持一键同步光伏电费差价与批量保存外部系统月报', async () => {
    const wrapper = mount(ValueAddedHub, {
      global: { plugins: [ElementPlus] }
    })
    await flushPromises()

    wrapper.vm.activeTab = 'sheet'
    await flushPromises()

    expect(vasApi.monthlySheet).toHaveBeenCalled()
    expect(wrapper.text()).toContain('一键同步光伏电费差价')

    // 编辑第一行收入并保存
    wrapper.vm.sheetRows[0].revenue = 5500
    wrapper.vm.onSheetEdit(wrapper.vm.sheetRows[0])
    await flushPromises()
    await wrapper.vm.saveSheet()

    expect(vasApi.saveMonthlyBatch).toHaveBeenCalledWith(expect.objectContaining({
      rows: [expect.objectContaining({ projectId: 1, revenue: 5500, cost: 1000 })]
    }))
    wrapper.unmount()
  })

  it('每个增值事项支持展开直接填写并保存对应合同信息与月度收入', async () => {
    vasApi.projectHistory.mockResolvedValue([
      { id: 10, period: '2026-11', revenue: 4800, cost: 1200, netProfit: 3600, metricValue: 4800, remark: '11月流水' }
    ])
    vasApi.saveProject.mockResolvedValue({ id: 1 })

    const wrapper = mount(ValueAddedHub, {
      global: { plugins: [ElementPlus] }
    })
    await flushPromises()

    const row = wrapper.vm.projectBreakdown.find(r => r.projectId === 1)
    await wrapper.vm.onExpandRow(row, [row])
    await flushPromises()

    expect(vasApi.projectHistory).toHaveBeenCalledWith(1, expect.any(Number))
    wrapper.vm.expandStates[1].contract.contractNo = 'HT-2026-XMB'
    wrapper.vm.expandStates[1].contract.billingTerms = '月租5000元'
    await wrapper.vm.saveExpandedContract(row)
    expect(vasApi.saveProject).toHaveBeenCalledWith(expect.objectContaining({
      id: 1, contractNo: 'HT-2026-XMB', billingTerms: '月租5000元'
    }))

    wrapper.vm.expandStates[1].newIncome.period = '2026-12'
    wrapper.vm.expandStates[1].newIncome.revenue = 5200
    wrapper.vm.expandStates[1].newIncome.cost = 1000
    await wrapper.vm.saveExpandedIncome(row)
    expect(vasApi.saveMonthlyBatch).toHaveBeenCalledWith(expect.objectContaining({
      period: '2026-12',
      rows: [expect.objectContaining({ projectId: 1, revenue: 5200, cost: 1000 })]
    }))
    wrapper.unmount()
  })
})
