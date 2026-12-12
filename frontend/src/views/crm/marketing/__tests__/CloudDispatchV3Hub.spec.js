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

const __dirname = dirname(fileURLToPath(import.meta.url))
const mockOverview = vi.fn()
vi.mock('@/stores/project', () => ({ useProjectStore: () => ({ currentProjectId: 7 }) }))
vi.mock('@/api/marketingV3', () => ({ marketingV3Api: { overview: (...args) => mockOverview(...args) } }))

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
  beforeEach(() => { mockOverview.mockReset() })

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

  it('按园区读取云仓，不为缺失的评分或保证金编造数据', async () => {
    mockOverview.mockResolvedValue({
      warehouses: [{ warehouseId: 21, warehouseName: '待验收仓', tierGrade: null, totalScore: null }]
    })
    const wrapper = mount(CloudDispatchV3Hub, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(mockOverview).toHaveBeenCalledWith(expect.stringMatching(/^\d{4}-\d{2}$/), 7)
    expect(wrapper.text()).toContain('待验收仓')
    expect(wrapper.text()).toContain('未建档')
    expect(wrapper.text()).not.toMatch(/模拟|裁决|离职同步/)
    wrapper.unmount()
  })

  it('接口失败时不回填样例', async () => {
    mockOverview.mockRejectedValue(new Error('offline'))
    const wrapper = mount(CloudDispatchV3Hub, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('云仓档案读取失败')
    wrapper.unmount()
  })

  it('3. 合规词库红线守卫：新增前端源码零涉传敏感词（含规避子串误触发）', () => {
    const bannedWords = ['分销', '合伙人', '我的下级', '下线', '推客', '佣金', '提现', '邀请赚钱', '裂变', '拉人头', '躺赚', '世袭']
    const vueSrc = readFileSync(resolve(__dirname, '../CloudDispatchV3Hub.vue'), 'utf8')
    const jsSrc = readFileSync(resolve(__dirname, '../v3DispatchDrilldown.js'), 'utf8')
    for (const bad of bannedWords) {
      expect(vueSrc, `CloudDispatchV3Hub.vue 不得包含涉传敏感词: ${bad}`).not.toContain(bad)
      expect(jsSrc, `v3DispatchDrilldown.js 不得包含涉传敏感词: ${bad}`).not.toContain(bad)
    }
  })
})
