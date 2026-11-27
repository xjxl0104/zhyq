import { mount, flushPromises } from '@vue/test-utils'
import { describe, it, expect, vi } from 'vitest'
import WarehouseFulfillmentWorkbookDrawer from '../WarehouseFulfillmentWorkbookDrawer.vue'
import CustomerSkuAsnCreditDrawer from '../CustomerSkuAsnCreditDrawer.vue'

vi.mock('@/api/warehouseQuotes', () => ({
  quoteApi: {
    warehouseInspection: vi.fn(async () => ({
      vetoLicense: true,
      vetoFireCert: true,
      vetoInsurance: true,
      vetoCctv30d: true,
      vetoWmsScale: true,
      insuranceExpireDate: '2027-06-01',
      scoreFacility: 23,
      scoreCourier: 22,
      scoreQc: 21,
      scorePeak: 20,
      slaScore: 95,
      priceScore: 90,
      lowClaimScore: 90,
      coopScore: 90
    })),
    saveWarehouseInspection: vi.fn(async (_id, _pid, body) => body),
    warehouseSlaList: vi.fn(async () => [
      { bizDate: '2026-11-26', cutoffShipRatePct: 99.4, douyin24hRatePct: 96.5, accuracyRatePct: 99.98, brokenRatePct: 0.012, slaDailyScore: 100, allQualified: true }
    ]),
    saveWarehouseSla: vi.fn(async () => ({})),
    claimList: vi.fn(async () => [
      { claimNo: 'CLM-202611-01', warehouseId: 1, warehouseName: '花都一号仓', customerId: 88, customerName: '韩束旗舰店', claimType: 'CLM-LOST-EXP', declaredCost: 680, approvedPayout: 500, deductStatus: 'DEDUCTED_IN_SETTLEMENT', settlementId: 801, evidenceNote: '触发500元封顶' }
    ]),
    createClaim: vi.fn(async () => ({})),
    customerSkus: vi.fn(async () => [
      { skuCode: 'SKU-HS-01', skuName: '韩束红蛮腰礼盒', weightG: 520, volumetricWeightKg: 0.683, billableWeightKg: 0.683, recommendedBoxCode: '7#加大' }
    ]),
    saveCustomerSku: vi.fn(async () => ({})),
    customerAsns: vi.fn(async () => [
      { asnNo: 'ASN-20261127-01', expectedDate: '2026-11-28', totalQty: 2000, freeInspectQuota: 50, inspectFee: 0.0, labelFee: 0.0 }
    ]),
    createCustomerAsn: vi.fn(async () => ({})),
    customerCreditProfile: vi.fn(async () => ({
      hazardStatus: 'CLEAN',
      commitmentSigned: true,
      licenseCategory: 'COSMETICS',
      licenseNo: '粤G妆网备字2026001',
      creditDays: 60
    })),
    saveCustomerCreditProfile: vi.fn(async (_id, _pid, body) => body)
  }
}))

const commonStubs = {
  ElDrawer: { props: ['modelValue', 'title'], template: '<div v-if="modelValue"><h2>{{ title }}</h2><slot /></div>' },
  ElAlert: true,
  ElTag: { template: '<span><slot /></span>' },
  ElButton: { template: '<button type="button" @click="$emit(\'click\')"><slot /></button>' },
  ElTable: { props: ['data'], template: '<div><div v-for="(r,i) in data" :key="i">{{ JSON.stringify(r) }}</div></div>' },
  ElTableColumn: true
}

describe('P1 履约风控在线工作簿 Sheet 6~10 前端组件验证', () => {
  it('WarehouseFulfillmentWorkbookDrawer 正确计算五星1.30x权重、SLA日报及背靠背500封顶/玻璃免责预览', async () => {
    const wrapper = mount(WarehouseFulfillmentWorkbookDrawer, {
      props: { modelValue: true, warehouse: { id: 1, name: '广州花都一号云仓' }, projectId: 11 },
      global: { stubs: commonStubs }
    })
    await flushPromises()
    expect(wrapper.text()).toContain('86 / 100 分')
    expect(wrapper.text()).toContain('1.30x')

    const tabs = wrapper.findAll('.sheet-tabs button')
    await tabs[2].trigger('click')
    expect(wrapper.text()).toContain('¥500.00 (触发500封顶)')
    expect(wrapper.text()).toContain('CLM-202611-01')
    wrapper.unmount()
  })

  it('CustomerSkuAsnCreditDrawer 正确核算 ASN 2.5%免检锁死 ¥0.00 与月结60天 +2.0%资金占用费', async () => {
    const wrapper = mount(CustomerSkuAsnCreditDrawer, {
      props: { modelValue: true, customer: { id: 88, name: '韩束官方旗舰店', assignedWarehouseId: 1 }, projectId: 11 },
      global: { stubs: commonStubs }
    })
    await flushPromises()
    // 2000 件 * 2.5% = 免检额 50 件，要求抽检 50 件 -> 抽检费 ¥0.00
    expect(wrapper.text()).toContain('免检额 50 件 (2.5%) → 抽检费 ¥0.00')
    expect(wrapper.text()).toContain('推荐 7#加大')

    const tabs = wrapper.findAll('.sheet-tabs button')
    await tabs[1].trigger('click')
    expect(wrapper.text()).toContain('L2 月结60天 (强制 +2.0% 资金占用费')
    wrapper.unmount()
  })
})
