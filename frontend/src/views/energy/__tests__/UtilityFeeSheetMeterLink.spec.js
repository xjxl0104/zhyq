import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import UtilityFeeSheet from '../UtilityFeeSheet.vue'
import { feePeriodApi } from '@/api/energy'

vi.mock('vue-router', () => ({
  useRoute: () => ({ meta: { energyType: '水' } }),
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
    deleteMeters: vi.fn(),
    meterLinks: vi.fn(),
    saveMeterLink: vi.fn(),
    deleteMeterLink: vi.fn()
  }
}))

describe('UtilityFeeSheet 11月1楼上期读数手动录入与三家共用表关联核算', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    feePeriodApi.open.mockResolvedValue({
      id: 21,
      period: '2026-11',
      status: 'DRAFT',
      waterTotalUsage: 500,
      waterPrice: 5.51
    })
    feePeriodApi.sheet.mockResolvedValue({
      total: 500,
      totalSource: '手工填写',
      submeterUsage: 297,
      publicUsage: 203,
      shareBase: 297,
      price: 5.51,
      totalFee: 2755,
      rows: [
        { meterId: 1, code: 'W1A', area: '1层A区', customerName: '云帕', meterRole: 'TENANT', sharePublic: true, ratio: 1, prevReading: 158, currReading: 193, usage: 17.5, fee: 96.43, publicFee: 0, totalFee: 96.43 },
        { meterId: 2, code: 'W1B', area: '1层B区', customerName: '云山', meterRole: 'TENANT', sharePublic: true, ratio: 1, prevReading: 52, currReading: 130, usage: 95.5, fee: 526.21, publicFee: 0, totalFee: 526.21 },
        { meterId: 3, code: 'W1C', area: '1层C区', customerName: '中印物流', meterRole: 'TENANT', sharePublic: true, ratio: 1, prevReading: 349, currReading: 511, usage: 84, fee: 462.84, publicFee: 0, totalFee: 462.84 },
        { meterId: 4, code: 'W2A', area: '2层A区', customerName: '云山', meterRole: 'TENANT', sharePublic: true, ratio: 1, prevReading: 200, currReading: 300, usage: 100, fee: 551, publicFee: 0, totalFee: 551 }
      ],
      meterLinks: [
        { id: 1, sourceMeterId: 1, targetMeterId: 2, linkType: 'SPLIT', ratio: 0.5, effectiveFrom: '2026-11', status: 1 },
        { id: 2, sourceMeterId: 2, targetMeterId: 3, linkType: 'DEDUCT', ratio: 1, effectiveFrom: '2026-11', status: 1 }
      ],
      warnings: []
    })
    feePeriodApi.saveReadings.mockResolvedValue({ saved: 4 })
  })

  it('仅11月1楼云帕/云山/中印物流可手动编辑上期读数，2楼保持锁定；且实时按关联规则计算三家本期用量', async () => {
    const wrapper = mount(UtilityFeeSheet, {
      props: { embedded: true, embeddedMonth: '2026-11', embeddedEnergyType: '水' },
      global: {
        plugins: [ElementPlus],
        stubs: {
          FeeMonthPicker: true,
          FeeCharts: true,
          FeeMeterDialog: true,
          MeterLinkDialog: true,
          MeterReadingSheetDialog: true
        }
      }
    })
    await flushPromises()

    const rows = wrapper.vm.rows
    expect(wrapper.vm.isPrevReadingEditable(rows[0])).toBe(true)
    expect(wrapper.vm.isPrevReadingEditable(rows[1])).toBe(true)
    expect(wrapper.vm.isPrevReadingEditable(rows[2])).toBe(true)
    expect(wrapper.vm.isPrevReadingEditable(rows[3])).toBe(false)

    // 实时关联用量：云帕 17.5、云山 95.5、中印 84、2层 100
    expect(wrapper.vm.liveUsage(rows[0])).toBe(17.5)
    expect(wrapper.vm.liveUsage(rows[1])).toBe(95.5)
    expect(wrapper.vm.liveUsage(rows[2])).toBe(84)
    expect(wrapper.vm.liveUsage(rows[3])).toBe(100)

    // 标记 4 行脏数据并保存：仅 1 楼三家提交 prevReading，2 楼不提交 prevReading
    rows.forEach(r => wrapper.vm.markDirty(r))
    await flushPromises()
    const saveBtn = wrapper.findAll('button').find(b => b.text().includes('保存读数'))
    await saveBtn.trigger('click')
    await flushPromises()

    expect(feePeriodApi.saveReadings).toHaveBeenCalledWith(21, [
      { meterId: 1, prevReading: 158, currReading: 193 },
      { meterId: 2, prevReading: 52, currReading: 130 },
      { meterId: 3, prevReading: 349, currReading: 511 },
      { meterId: 4, currReading: 300 }
    ])
    wrapper.unmount()
  })

  it('非11月（如12月）1楼上期读数仍保持锁定，不提交 prevReading', async () => {
    feePeriodApi.open.mockResolvedValue({
      id: 22,
      period: '2026-12',
      status: 'DRAFT',
      waterTotalUsage: 500,
      waterPrice: 5.51
    })
    const wrapper = mount(UtilityFeeSheet, {
      props: { embedded: true, embeddedMonth: '2026-12', embeddedEnergyType: '水' },
      global: {
        plugins: [ElementPlus],
        stubs: {
          FeeMonthPicker: true,
          FeeCharts: true,
          FeeMeterDialog: true,
          MeterLinkDialog: true,
          MeterReadingSheetDialog: true
        }
      }
    })
    await flushPromises()

    expect(wrapper.vm.isPrevReadingEditable(wrapper.vm.rows[0])).toBe(false)
    expect(wrapper.vm.isPrevReadingEditable(wrapper.vm.rows[1])).toBe(false)
    expect(wrapper.vm.isPrevReadingEditable(wrapper.vm.rows[2])).toBe(false)
    wrapper.unmount()
  })

  it('电费页不展示「表计关联」按钮，仅水费页支持共用表关联', async () => {
    const wrapper = mount(UtilityFeeSheet, {
      props: { embedded: true, embeddedMonth: '2026-11', embeddedEnergyType: '电' },
      global: {
        plugins: [ElementPlus],
        stubs: {
          FeeMonthPicker: true,
          FeeCharts: true,
          FeeMeterDialog: true,
          MeterLinkDialog: true,
          MeterReadingSheetDialog: true
        }
      }
    })
    await flushPromises()

    expect(wrapper.text()).not.toContain('表计关联')
    wrapper.unmount()
  })
})
