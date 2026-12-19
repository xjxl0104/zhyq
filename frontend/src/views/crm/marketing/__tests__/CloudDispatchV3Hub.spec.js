import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'
import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import ElementPlus from 'element-plus'
import CloudDispatchV3Hub from '../CloudDispatchV3Hub.vue'
import {
  buildV3SummaryDrilldownSpecs,
  buildWarehouseSingleDrilldown,
  buildDirectKpiDrilldownSpec
} from '../v3DispatchDrilldown'

const pushMock = vi.fn()
const mockOverview = vi.fn()
const mockAddSubWh = vi.fn()
const mockPoach = vi.fn()
const mockZhiren = vi.fn()

vi.mock('vue-router', () => ({ useRouter: () => ({ push: pushMock }) }))
vi.mock('@/stores/project', () => ({ useProjectStore: () => ({ currentProjectId: 7 }) }))
vi.mock('@/api/marketingV3', () => ({
  marketingV3Api: {
    overview: (...args) => mockOverview(...args),
    addSubWarehouse: (...args) => mockAddSubWh(...args),
    executePoachPenalty: (...args) => mockPoach(...args),
    simulateZhirenSync: (...args) => mockZhiren(...args)
  }
}))

const __dirname = dirname(fileURLToPath(import.meta.url))

const SAMPLE_OVERVIEW = {
  manualVersion: 'ZHYQ-DEV-MKT-V3.0',
  evalMonth: '2026-11',
  hrProvider: 'local',
  summaryCards: {
    sTierWarehouseCount: 1,
    totalWarehouseCount: 2,
    activeShowingProtectionCount: 42,
    suspectedPoachCount: 1,
    platformNetRetained: 84120,
    internalButlerAllowance: 8540,
    normalLockedContracts: 81,
    disputedHoldContracts: 2
  },
  warehouses: [
    {
      warehouseId: 101,
      warehouseName: '华南·广州白云智配1号仓',
      tags: '美妆/服饰 · 折算1.0x',
      stdPrice: 2.4,
      depositBalance: 100000,
      totalScore: 95,
      tierGrade: 'S',
      dispatchWeight: 1.5,
      freezeNewLeads: false,
      triggerSwitch15d: false,
      drilldown: {
        timely24hRate: 0.9942,
        timelyScore: 35,
        claimPer10k: 1.78,
        claimScore: 30,
        erpOnlineRate: 0.9986,
        outageOver6hCount: 0,
        erpScore: 20,
        p0Reply2hRate: 0.962,
        validComplaintCount: 0,
        p0Score: 15
      }
    },
    {
      warehouseId: 104,
      warehouseName: '西南·成都青白江联营仓',
      tags: '命中防切单预警',
      stdPrice: 2.6,
      depositBalance: 80000,
      totalScore: 41.5,
      tierGrade: 'C',
      dispatchWeight: 0,
      freezeNewLeads: true,
      triggerSwitch15d: true,
      drilldown: {
        timely24hRate: 0.965,
        timelyScore: 10,
        claimPer10k: 8.2,
        claimScore: 6,
        erpOnlineRate: 0.98,
        outageOver6hCount: 2,
        erpScore: 0,
        p0Reply2hRate: 0.75,
        validComplaintCount: 1,
        p0Score: 7.5
      }
    }
  ],
  masterContractDemo: {
    contractNo: 'MC-202611-0089',
    customerName: '广东美肌源生物科技有限公司',
    settleChannel: 'SETTLE_PARK',
    sharedDeposit: 50000,
    subWarehouseOrders: { 101: 3500, 102: 3000, 105: 1500 },
    subWarehousePool1Allocated: { 101: 459.38, 102: 393.75, 105: 196.87 },
    dailySplit: {
      contractGross: 23200,
      pool1Total: 1050,
      pool2Total: 3200,
      warehouseTotalPay: 20800,
      platformNetTotal: 632.5,
      butlerPool1: 21,
      butlerPool2: 64,
      mentorPool1: 84,
      p0Pool1: 157.5,
      p0Pool2: 160,
      extTeamPool1: 682.5,
      extTeamPool2: 1600
    }
  },
  directStaffSample: {
    empName: '张明远',
    zhirenEmpNo: 'ZR-10086',
    kpi: {
      metric1Score: 40,
      metric2Score: 35,
      metric3Score: 25,
      totalScore: 100,
      kpiGrade: 'A',
      kpiCoeff: '1.0000',
      drilldownEvidence: { validLbsVisits: 27, firstResp30mRate: 0.968, newValidLeads: 13, quoteOrShowingCount: 7, newActiveP1Count: 2 }
    },
    payroll: {
      gradeCode: 'D3',
      basePay: 5040,
      processKpiPay: 1260,
      paidPool1Commission: 8260.5,
      paidPool2Commission: 3160,
      unpaidHoldCommission: 1240,
      totalPayableNow: 17720.5
    },
    quarterlyEval: {
      previousGrade: 'D3',
      nextGrade: 'D4',
      weightedDailyOrders: 12400
    }
  },
  directManagerSample: {
    empName: '王海燕',
    zhirenEmpNo: 'ZR-10012',
    kpi: {
      metric1Score: 40,
      metric2Score: 35,
      metric3Score: 25,
      totalScore: 100,
      kpiGrade: 'A',
      kpiCoeff: '1.0000',
      drilldownEvidence: { teamVisitComplianceRate: 1, teamSla30mRate: 0.954, managerCoVisits: 10, logReview48hRate: 0.98, teamOrderBreakingRate: 0.875 }
    },
    payroll: {
      gradeCode: 'M3',
      basePay: 5000,
      processKpiPay: 3000,
      paidPool1Commission: 13450,
      paidPool2Commission: 5200,
      unpaidHoldCommission: 0,
      totalPayableNow: 26650
    }
  }
}

describe('CloudDispatchV3Hub.vue 全国云仓供应链调度总控台与三层下钻守卫', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockOverview.mockResolvedValue(SAMPLE_OVERVIEW)
    mockAddSubWh.mockResolvedValue({ warehouseId: 105, stdPriceSnapshotLocked: '2.50', status: 'ACTIVE' })
    mockPoach.mockResolvedValue({
      forfeitedDeposit: 80000,
      promoterCompensation50Pct: 40000,
      platformRiskPool50Pct: 40000,
      switchModeForExistingClients: 'BREACH_IMMEDIATE'
    })
    mockZhiren.mockResolvedValue({
      zhirenEmpNo: 'ZR-10086',
      message: '已接收知人离职事件：名下在途商机及外部P4归口已平滑移交接替人'
    })
  })

  it('1. 同源下钻纯函数在空数据下优雅兜底，有数据时完整产出 L1/L2/L3 五项物证', () => {
    const emptySpecs = buildV3SummaryDrilldownSpecs({})
    expect(emptySpecs).toHaveLength(4)
    expect(emptySpecs[2].primaryText).toBe('¥0.00')

    const fullSpecs = buildV3SummaryDrilldownSpecs(SAMPLE_OVERVIEW)
    expect(fullSpecs[0].primaryText).toBe('1 / 2 仓')
    expect(fullSpecs[2].primaryText).toBe('¥84,120.00')
    expect(fullSpecs[2].rows[0].evidence.formula).toContain('¥23,200.00')
    expect(fullSpecs[2].rows[0].evidence.transparency).toBeTruthy()

    const whSpec = buildWarehouseSingleDrilldown(SAMPLE_OVERVIEW.warehouses[0], '2026-11')
    expect(whSpec.rows).toHaveLength(4)

    const dSpec = buildDirectKpiDrilldownSpec(SAMPLE_OVERVIEW.directStaffSample, 'D', '2026-11')
    expect(dSpec.rows.length).toBeGreaterThanOrEqual(4)
  })

  it('2. 渲染总控台 4 张结论卡、触发三层下钻抽屉、免重签扩仓、私接50:50罚没与知人同步', async () => {
    const wrapper = mount(CloudDispatchV3Hub, {
      global: {
        plugins: [ElementPlus],
        stubs: {
          ElDrawer: { props: ['modelValue', 'title'], template: '<div v-if="modelValue" class="drawer-stub"><slot /></div>' },
          ElDialog: { props: ['modelValue', 'title'], template: '<div v-if="modelValue" class="dialog-stub"><slot /><slot name="footer" /></div>' }
        }
      }
    })
    await flushPromises()

    expect(wrapper.text()).toContain('全国云仓供应链调度与双轨招商绩效总控台')
    expect(wrapper.text()).toContain('¥84,120.00')

    // 点击顶层卡下钻展开 L3 五要素物证
    await wrapper.get('[data-testid="drill-summary-platform-butler"]').trigger('click')
    expect(wrapper.find('.drawer-stub').exists()).toBe(true)
    expect(wrapper.text()).toContain('透明度标识')
    expect(wrapper.text()).toContain('¥23,200.00')

    // 触发 50:50 私接罚没裁决：须指明查实私接的询价单，金额由服务端按库内保证金裁决
    await wrapper.get('[data-testid="btn-open-poach-modal"]').trigger('click')
    await wrapper.get('[data-testid="btn-confirm-poach"]').trigger('click')
    await flushPromises()
    expect(mockPoach).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('请填写查实私接的询价单号')
    wrapper.vm.poachDialog.inquiryId = 9
    await wrapper.get('[data-testid="btn-confirm-poach"]').trigger('click')
    await flushPromises()
    expect(mockPoach).toHaveBeenCalledWith({ warehouseId: 104, inquiryId: 9, reason: expect.stringContaining('私接') })
    expect(wrapper.get('[data-testid="poach-penalty-result"]').text()).toContain('40,000.00')

    // 触发免重签扩仓（须明确填写主合同 ID、云仓、P0 与底价，绝无硬编码）
    await wrapper.get('[data-testid="btn-open-subwh-modal"]').trigger('click')
    await wrapper.get('[data-testid="btn-confirm-subwh"]').trigger('click')
    await flushPromises()
    expect(mockAddSubWh).not.toHaveBeenCalled()
    wrapper.vm.subWhDialog.contractId = 990
    wrapper.vm.subWhDialog.warehouseId = 101
    wrapper.vm.subWhDialog.p0PromoterId = 701
    wrapper.vm.subWhDialog.stdPrice = '2.50'
    wrapper.vm.subWhDialog.dealPrice = '2.90'
    wrapper.vm.subWhDialog.whCostFloor = '2.05'
    await wrapper.get('[data-testid="btn-confirm-subwh"]').trigger('click')
    await flushPromises()
    expect(mockAddSubWh).toHaveBeenCalledWith(expect.objectContaining({ contractId: 990, warehouseId: 101, p0PromoterId: 701, whCostFloor: '2.05' }))
    expect(wrapper.get('[data-testid="subwh-submit-feedback"]').text()).toContain('免重签主合同')

    // 无模拟知人离职按钮，点击跳转至直营督导与真实知人 Outbox
    expect(wrapper.find('[data-testid="btn-sim-zhiren"]').exists()).toBe(false)
    await wrapper.get('[data-testid="btn-go-zhiren-outbox"]').trigger('click')
    expect(pushMock).toHaveBeenCalledWith('/crm/marketing/v3-direct-kpi')

    // 反向铁律守卫：纯事实列表区域严禁乱挂下钻按钮
    const pureTables = wrapper.findAll('.v3-pure-table')
    expect(pureTables.length).toBeGreaterThanOrEqual(2)
    for (const tb of pureTables) {
      expect(tb.findAll('.v3-drill-btn')).toHaveLength(0)
      expect(tb.text()).not.toContain('下钻 ›')
    }
  })

  it('按所选园区读取当月数据；接口失败时提示重试，不回填云仓', async () => {
    mockOverview.mockRejectedValue(new Error('offline'))
    const wrapper = mount(CloudDispatchV3Hub, { global: { plugins: [ElementPlus], mocks: { $router: { push: pushMock } } } })
    await flushPromises()
    expect(mockOverview).toHaveBeenCalledWith(expect.stringMatching(/^\d{4}-\d{2}$/), 7)
    expect(wrapper.text()).toContain('总控台数据拉取失败')
    expect(wrapper.findAll('[data-testid^="wh-card-"]')).toHaveLength(0)
    wrapper.unmount()
  })

  it('未评分、未建档保证金的云仓显示待评分与未建档，不补示例分数', async () => {
    mockOverview.mockResolvedValue({ ...SAMPLE_OVERVIEW, warehouses: [{ ...SAMPLE_OVERVIEW.warehouses[0], totalScore: null, tierGrade: null, depositBalance: null, stdPrice: null }] })
    const wrapper = mount(CloudDispatchV3Hub, { global: { plugins: [ElementPlus], mocks: { $router: { push: pushMock } } } })
    await flushPromises()
    expect(wrapper.get('[data-testid="wh-card-101"]').text()).toContain('待评分')
    expect(wrapper.get('[data-testid="wh-card-101"]').text()).toContain('未建档')
    wrapper.unmount()
  })

  it('3. 合规词库红线与 V3.1 零裸表名/零V3.0文案守卫', () => {
    const bannedWords = ['分销', '合伙人', '我的下级', '下线', '推客', '佣金', '提现', '邀请赚钱', '裂变', '拉人头', '躺赚', '世袭']
    const vueSrc = readFileSync(resolve(__dirname, '../CloudDispatchV3Hub.vue'), 'utf8')
    const jsSrc = readFileSync(resolve(__dirname, '../v3DispatchDrilldown.js'), 'utf8')
    for (const bad of bannedWords) {
      expect(vueSrc, `CloudDispatchV3Hub.vue 不得包含涉传敏感词: ${bad}`).not.toContain(bad)
      expect(jsSrc, `v3DispatchDrilldown.js 不得包含涉传敏感词: ${bad}`).not.toContain(bad)
    }
    for (const stale of ['80% 基本岗薪', '管理绩效补贴', '联合陪访', 'V3.0 手册', 'P.09 黄金样本', 'ZR-10086', 'crm_mkt_']) {
      expect(vueSrc, `CloudDispatchV3Hub.vue 不得残留旧文案/裸表名: ${stale}`).not.toContain(stale)
      expect(jsSrc, `v3DispatchDrilldown.js 不得残留旧文案/裸表名: ${stale}`).not.toContain(stale)
    }
  })
})
