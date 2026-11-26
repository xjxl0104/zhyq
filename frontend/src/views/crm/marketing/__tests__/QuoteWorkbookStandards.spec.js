import { mount, flushPromises } from '@vue/test-utils'
import { describe, it, expect, vi } from 'vitest'
import QuoteCardEditor from '../QuoteCardEditor.vue'
import CustomerQuotePanel from '../CustomerQuotePanel.vue'

vi.mock('@/utils/permission', () => ({ hasPermission: () => true }))

const mockCardResponse = {
  warehouseId: 1,
  warehouseName: '广州花都一号云仓',
  version: 4,
  pendingFiling: { version: 5, effectiveAt: '2026-12-03 10:00:00' },
  deviationWarnings: [],
  card: {
    scopeNote: '不含税结算底价，专票加6%，有效期90天',
    fields: { packBatch: 0.3, packSingle: 0.6, includedItems: 3, extraItem: 0.1, invoiceSpecial: 6 },
    services: { 成品组套: 0.6, 入库抽检: 0 },
    boxSpecs: [{ code: '7#加大', name: '7#加大加强箱', lengthCm: 27, widthCm: 13, heightCm: 16, materialSpec: '170/150/150', price: 0.74 }],
    auxMaterials: { bubbleWrap: 0.1 },
    carriers: [{ name: '圆通', templateType: 'tongda', heavyRule: 'labelKg', rates: { '0-0.3': 1.6, '0.5-1': 2.1 }, xzRates: { '0.5-1': 15 }, flowLimitPct: 8, flowSurchargePerParcel: 0.5 }]
  },
  schema: {
    fields: [
      { key: 'packBatch', label: '同款批量打包', unit: '元/票' },
      { key: 'invoiceSpecial', label: '专票加价', unit: '%' }
    ],
    weights: [{ key: '0-0.3', label: '≤0.3 kg', unit: '元/票' }, { key: '0.5-1', label: '＞0.5至1 kg', unit: '元/票' }],
    services: [{ key: '成品组套', label: '成品组套', unit: '元/套' }],
    couriers: ['圆通', '中通', '顺丰', '邮政'],
    auxMaterials: [{ key: 'bubbleWrap', label: '气泡膜填充', unit: '元/票' }],
    boxPresets: []
  }
}

const mockComparison = {
  customerId: 10,
  submittedAt: '2026-11-26T10:00:00',
  warehouses: [{
    warehouseId: 1,
    warehouseName: '广州花都一号云仓',
    version: 4,
    offers: [{ carrier: '圆通', status: 'estimate', perParcelMin: 3.1, perParcelMax: 3.5 }],
    actuarial: {
      ready: true,
      hardBlocked: true,
      minNetMargin: -0.349,
      stdWeightSheet: [{ weightBand: '0.5-1', weightLabel: '＞0.5至1 kg', freightBase: 2.1, flowSurcharge: 0.03, opFee: 0.4, boxAndAux: 0.89, rentPerOrder: 0, taxAmount: 0.205, creditCapitalCost: 0.109, breakEvenCost: 3.734, platformServiceFee: 0.15, stdQuotePrice: 3.89 }],
      kaBundleSheet: [{ name: '韩束个护-美白身体乳69.9', weightBand: '0.5-1', boxSizeCm: '220*175*130', skuCount: 2, billableBu: 2, freightBase: 2.1, opFee: 0.377, packAndAux: 0.89, taxRentCapOverhead: 0.182, breakEvenCost: 3.549, suggestedStdPrice: 3.70, proposedPrice: 3.20, netMargin: -0.349, hardBlocked: true }]
    }
  }]
}

vi.mock('@/api/warehouseQuotes', () => ({
  quoteApi: {
    card: vi.fn(async () => mockCardResponse),
    versions: vi.fn(async () => [{ version: 4, filingStatus: 'EFFECTIVE', submittedRole: 'ADMIN', submittedBy: 'admin', submittedAt: '2026-11-26 09:00:00', effectiveAt: '2026-11-26 09:00:00', deviationWarnings: [] }]),
    save: vi.fn(async (_id, _pid, payload) => ({ ...mockCardResponse, version: payload.version + 1 })),
    intake: vi.fn(async () => ({ stage: 'intent', submittedAt: '2026-11-26T10:00:00', requirements: { exactDailyOrders: 4200, buPerParcel: 3, protectiveBagCount: 1, creditDays: 90, kaBundles: [{ name: '韩束个护-美白身体乳69.9' }] } })),
    saveIntake: vi.fn(async () => ({})),
    comparison: vi.fn(async () => mockComparison),
    advice: vi.fn(async () => ({ status: 'done', message: '建议优先选花都一号云仓' }))
  }
}))

describe('STD-01/02/04 云仓标准在线电子表格工作簿回归验证', () => {
  it('QuoteCardEditor 渲染多 Sheet 在线表格、含6%专票折算列 fx 与 7天备案标识', async () => {
    const wrapper = mount(QuoteCardEditor, {
      props: { warehouseId: 1, projectId: 11 },
      global: { stubs: { ElAlert: true, ElTag: { template: '<span><slot /></span>' }, ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' }, ElInput: true, ElSelect: true, ElOption: true } }
    })
    await flushPromises()
    expect(wrapper.text()).toContain('当前生效版本 v4')
    expect(wrapper.text()).toContain('备案公示中 v5')
    // 0.30 * (1 + 6%) = 0.318
    expect(wrapper.text()).toContain('0.318')
    await wrapper.findAll('.sheet-tabs button')[1].trigger('click')
    expect(wrapper.text()).toContain('新疆 / 西藏专列价')
    expect(wrapper.text()).toContain('7#加大加强箱')
    wrapper.unmount()
  })

  it('CustomerQuotePanel 自动计算套袋+1BU、渲染韩束 KA 负毛利硬阻断并支持打开 L1-L3 下钻', async () => {
    const wrapper = mount(CustomerQuotePanel, {
      props: { customerId: 10, projectId: 11 },
      global: { stubs: { ElAlert: true, ElTag: { template: '<span><slot /></span>' }, ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' }, ElDrawer: { props: ['modelValue'], template: '<div v-if="modelValue"><slot /></div>' } } }
    })
    await flushPromises()
    // 3 BU + 1 独立套袋 = 4 BU/票
    expect(wrapper.text()).toContain('合计计费 4 BU/票')
    expect(wrapper.text()).toContain('存在负毛利套组，系统已硬阻断合同签署')
    expect(wrapper.text()).toContain('韩束个护-美白身体乳69.9')
    expect(wrapper.text()).toContain('负毛利强阻断')
    await wrapper.find('.drill-link').trigger('click')
    expect(wrapper.text()).toContain('【L1 裁决结论层】')
    expect(wrapper.text()).toContain('【L2 九项成本公式拆解层】')
    expect(wrapper.text()).toContain('【L3 标准与价卡快照物证层】')
    wrapper.unmount()
  })
})
