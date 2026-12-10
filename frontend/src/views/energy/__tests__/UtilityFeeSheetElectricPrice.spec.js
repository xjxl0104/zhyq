import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import UtilityFeeSheet from '../UtilityFeeSheet.vue'
import { feePeriodApi } from '@/api/energy'

vi.mock('vue-router', () => ({
  useRoute: () => ({ meta: { energyType: '电' } }),
  useRouter: () => ({ push: vi.fn() })
}))

vi.mock('@/api/energy', () => ({
  feePeriodApi: {
    open: vi.fn(),
    get: vi.fn(),
    update: vi.fn(),
    sheet: vi.fn(),
    saveReadings: vi.fn(),
    meterFlags: vi.fn(),
    deleteMeters: vi.fn()
  }
}))

describe('UtilityFeeSheet 南网/光伏分单价与综合单价公式', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    feePeriodApi.open.mockResolvedValue({
      id: 11,
      period: '2026-11',
      status: 'DRAFT',
      electricGridUsage: 110600,
      electricGridPrice: 1.0,
      electricSolarUsage: 38228,
      electricSolarPrice: 0.76,
      electricPrice: 0.9384,
      electricPublicManual: null,
      waterPrice: 5.51
    })
    feePeriodApi.sheet.mockResolvedValue({
      total: 148828,
      totalSource: '南网 + 光伏',
      submeterUsage: 129911.8,
      publicUsage: 18916.2,
      shareBase: 129911.8,
      price: 0.9384,
      totalFee: 139653.28,
      rows: [],
      warnings: []
    })
    feePeriodApi.update.mockImplementation(async (payload) => payload)
  })

  it('实时展示南网用电/单价、光伏用电/单价、总用电度数与综合单价(总费用/总度数)，保存时提交计算后的综合单价', async () => {
    const wrapper = mount(UtilityFeeSheet, {
      props: { embedded: true, embeddedMonth: '2026-11', embeddedEnergyType: '电' },
      global: {
        plugins: [ElementPlus],
        stubs: {
          FeeMonthPicker: true,
          FeeCharts: true,
          FeeMeterDialog: true,
          MeterReadingSheetDialog: true
        }
      }
    })
    await flushPromises()

    expect(wrapper.text()).toContain('南网用电(度)')
    expect(wrapper.text()).toContain('南网单价(元/度)')
    expect(wrapper.text()).toContain('光伏用电(度)')
    expect(wrapper.text()).toContain('光伏单价(元/度)')
    expect(wrapper.text()).toContain('总用电度数(度)')
    expect(wrapper.text()).toContain('综合单价(元/度)')
    expect(wrapper.text()).toContain('148,828')
    expect(wrapper.text()).toContain('¥0.9384')
    expect(wrapper.text()).toContain('139,653.28')

    // 修改光伏单价为 0.80 -> 总费用 = 110600*1 + 38228*0.8 = 141182.40 -> 综合单价 = 0.9486
    wrapper.vm.form.electricSolarPrice = 0.8
    await flushPromises()
    expect(wrapper.text()).toContain('¥0.9486')
    expect(wrapper.text()).toContain('141,182.40')

    const saveBtn = wrapper.findAll('button').find(b => b.text().includes('保存总量'))
    await saveBtn.trigger('click')
    await flushPromises()

    expect(feePeriodApi.update).toHaveBeenCalledWith(expect.objectContaining({
      electricGridUsage: 110600,
      electricGridPrice: 1,
      electricSolarUsage: 38228,
      electricSolarPrice: 0.8,
      electricPrice: 0.9486
    }))
    wrapper.unmount()
  })

  it('水费页签支持上期总表读数与本期总表读数，自动计算总表用水量（本期 − 上期）并随单价一起保存', async () => {
    feePeriodApi.open.mockResolvedValue({
      id: 12,
      period: '2026-11',
      status: 'DRAFT',
      waterMainPrevReading: 12000,
      waterMainCurrReading: 13081,
      waterTotalUsage: 1081,
      waterPrice: 5.51,
      waterPublicManual: null
    })
    feePeriodApi.sheet.mockResolvedValue({
      total: 1081,
      totalSource: '总表上下期读数',
      submeterUsage: 702,
      publicUsage: 379,
      shareBase: 702,
      price: 5.51,
      totalFee: 5956.33,
      rows: [],
      warnings: []
    })

    const wrapper = mount(UtilityFeeSheet, {
      props: { embedded: true, embeddedMonth: '2026-11', embeddedEnergyType: '水' },
      global: {
        plugins: [ElementPlus],
        stubs: {
          FeeMonthPicker: true,
          FeeCharts: true,
          FeeMeterDialog: true,
          MeterReadingSheetDialog: true
        }
      }
    })
    await flushPromises()

    expect(wrapper.text()).toContain('上期总表读数(m³)')
    expect(wrapper.text()).toContain('本期总表读数(m³)')
    expect(wrapper.text()).toContain('总表用水量(m³)')
    expect(wrapper.text()).toContain('单价(元/m³)')
    expect(wrapper.text()).toContain('1,081')

    // 修改本期总表读数为 13200 -> 自动算出总表用水量 = 1200
    wrapper.vm.form.waterMainCurrReading = 13200
    await flushPromises()
    expect(wrapper.text()).toContain('1,200')

    const saveBtn = wrapper.findAll('button').find(b => b.text().includes('保存总量'))
    await saveBtn.trigger('click')
    await flushPromises()

    expect(feePeriodApi.update).toHaveBeenCalledWith(expect.objectContaining({
      waterMainPrevReading: 12000,
      waterMainCurrReading: 13200,
      waterTotalUsage: 1200,
      waterPrice: 5.51
    }))
    wrapper.unmount()
  })
})
