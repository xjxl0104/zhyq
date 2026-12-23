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
    setReadingOccupied: vi.fn(),
    meterFlags: vi.fn(),
    deleteMeters: vi.fn(),
    meterLinks: vi.fn(),
    saveMeterLink: vi.fn(),
    deleteMeterLink: vi.fn()
  }
}))

describe('UtilityFeeSheet 上期读数全面锁定与一楼三家共用表关联核算', () => {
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

  it('水费所有行上期读数均锁定且不提交 prevReading，同时按关联规则实时计算一楼三家本期用量', async () => {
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
    // 实时关联用量：云帕 17.5、云山 95.5、中印 84、2层 100
    expect(wrapper.vm.liveUsage(rows[0])).toBe(17.5)
    expect(wrapper.vm.liveUsage(rows[1])).toBe(95.5)
    expect(wrapper.vm.liveUsage(rows[2])).toBe(84)
    expect(wrapper.vm.liveUsage(rows[3])).toBe(100)

    // 全部行的上期读数均保持锁定，保存读数时不向后端提交 prevReading
    rows.forEach(r => wrapper.vm.markDirty(r))
    await flushPromises()
    const saveBtn = wrapper.findAll('button').find(b => b.text().includes('保存读数'))
    await saveBtn.trigger('click')
    await flushPromises()

    expect(feePeriodApi.saveReadings).toHaveBeenCalledWith(21, [
      { meterId: 1, currReading: 193 },
      { meterId: 2, currReading: 130 },
      { meterId: 3, currReading: 511 },
      { meterId: 4, currReading: 300 }
    ])
    wrapper.unmount()
  })

  it('电费页不展示「表计关联」按钮，上期读数同样锁定', async () => {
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
    wrapper.vm.rows.forEach(r => wrapper.vm.markDirty(r))
    await flushPromises()
    const saveBtn = wrapper.findAll('button').find(b => b.text().includes('保存读数'))
    await saveBtn.trigger('click')
    await flushPromises()

    expect(feePeriodApi.saveReadings).toHaveBeenCalledWith(21, [
      { meterId: 1, currReading: 193 },
      { meterId: 2, currReading: 130 },
      { meterId: 3, currReading: 511 },
      { meterId: 4, currReading: 300 }
    ])
    wrapper.unmount()
  })

  it('支持按月切换「是否入住」，未入住行标记仅抄表不计费并调用后端接口', async () => {
    feePeriodApi.setReadingOccupied.mockResolvedValue(null)
    const wrapper = mount(UtilityFeeSheet, {
      props: { embedded: true, embeddedMonth: '2026-08', embeddedEnergyType: '电' },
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

    await wrapper.vm.toggleOccupied(wrapper.vm.rows[0], false)
    await flushPromises()

    expect(feePeriodApi.setReadingOccupied).toHaveBeenCalledWith(21, { meterId: 1, occupied: 0 })
    wrapper.unmount()
  })
})
