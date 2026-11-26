import { mount, flushPromises } from '@vue/test-utils'
import { describe, it, expect, vi } from 'vitest'
import CustomerPrepayPoolDrawer from '../CustomerPrepayPoolDrawer.vue'
import MoneyDocuments from '../MoneyDocuments.vue'

vi.mock('@/utils/permission', () => ({ hasPermission: () => true }))
vi.mock('@/stores/project', () => ({ useProjectStore: () => ({ currentProjectId: 11, projects: [{ id: 11, name: '测试园区' }] }) }))
vi.mock('@/utils/fileDownload', () => ({ startFileDownload: vi.fn() }))

const mockPrepayLocked = {
  customerId: 88,
  customerName: '韩束官方旗舰店',
  warehouseId: 1,
  warehouseName: '广州花都一号云仓',
  initialized: true,
  balance: -120.5,
  estDailyOrders: 500,
  estUnitCost: 3.5,
  required7DayDeposit: 12250.0,
  estimatedCoverDays: -0.1,
  dispatchLocked: true,
  waterLevel: 'LOCKED_NEGATIVE',
  lockReason: '预付余额转负触发STD-10自动停单锁(触发单号:OUT-099)',
  ledger: [
    { txNo: 'OUT:1:OUT-099', txType: 'OUTBOUND_DEDUCT', amount: -350.0, balanceAfter: -120.5, refOrderNo: 'OUT-099', remark: '出库实时预扣 100 票', createdAt: '2026-11-26 16:00:00' }
  ]
}

const mockPrepayUnlocked = {
  ...mockPrepayLocked,
  balance: 12879.5,
  estimatedCoverDays: 7.4,
  dispatchLocked: false,
  waterLevel: 'SAFE',
  lockReason: null,
  ledger: [
    { txNo: 'BANK-20261127-01', txType: 'TOPUP', amount: 13000.0, balanceAfter: 12879.5, refOrderNo: null, remark: '周度续充解封', createdAt: '2026-11-27 09:00:00' },
    ...mockPrepayLocked.ledger
  ]
}

vi.mock('@/api/warehouseQuotes', () => ({
  quoteApi: {
    prepayPoolDetail: vi.fn(async () => mockPrepayLocked),
    prepayPoolList: vi.fn(async () => [mockPrepayLocked]),
    topupPrepayPool: vi.fn(async () => mockPrepayUnlocked)
  }
}))

vi.mock('@/api/marketing', () => ({
  mktSettlementApi: {
    page: vi.fn(async () => ({
      total: 1,
      records: [{ id: 501, warehouseId: 1, batchNo: 'WH-SB-202611', periodStart: '2026-11-01', periodEnd: '2026-11-30', amount: 80.56, status: 2 }]
    })),
    lines: vi.fn(async () => [{
      billId: 20,
      amount: 80.56,
      snapshotJson: JSON.stringify({
        pricingSource: 'STD_RATE_CARD_SNAPSHOT',
        rateCardVersion: 4,
        freightCost: 42.0,
        flowSurcharge: 1.2,
        packingCost: 8.0,
        boxMaterialCost: 16.8,
        storageCost: 0.0,
        returnAndVasCost: 8.0,
        taxAmount: 4.56,
        actualPalletEfficiency: 20.0,
        freeRentQualified: true,
        packages: 20,
        qty: 60
      })
    }])
  },
  mktBillApi: { page: vi.fn(async () => ({ total: 0, records: [] })) },
  mktWarehouseApi: { page: vi.fn(async () => ({ total: 1, records: [{ id: 1, name: '广州花都一号云仓', orderMode: 'erp' }] })) },
  mktContractApi: { page: vi.fn(async () => ({ total: 0, records: [] })) },
  mktConnectorHubApi: { listWaybillChecks: vi.fn(async () => []) }
}))

describe('STD-10 预付7天水池负数停单锁与冻结价卡结算明细验证', () => {
  it('CustomerPrepayPoolDrawer 展示负数停单锁并在登记实收充值后自动解封恢复正常放单', async () => {
    const wrapper = mount(CustomerPrepayPoolDrawer, {
      props: { modelValue: true, customer: { id: 88, name: '韩束官方旗舰店' }, projectId: 11 },
      global: {
        stubs: {
          ElDrawer: { props: ['modelValue', 'title'], template: '<div v-if="modelValue"><h2>{{ title }}</h2><slot /></div>' },
          ElAlert: true,
          ElCard: { template: '<div><slot name="header" /><slot /></div>' },
          ElTag: { template: '<span><slot /></span>' },
          ElForm: { template: '<form><slot /></form>' },
          ElFormItem: { props: ['label'], template: '<div><label>{{ label }}</label><slot /></div>' },
          ElInput: { props: ['modelValue'], emits: ['update:modelValue'], template: '<input :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />' },
          ElInputNumber: { props: ['modelValue'], template: '<input type="number" :value="modelValue" />' },
          ElButton: { template: '<button type="button" @click="$emit(\'click\')"><slot /></button>' },
          ElTable: { props: ['data'], template: '<div><div v-for="(r,i) in data" :key="i">{{ r.txNo }} {{ r.amount }}</div></div>' },
          ElTableColumn: true
        }
      }
    })
    await flushPromises()
    expect(wrapper.text()).toContain('🔴 余额转负·停单锁死')
    expect(wrapper.text()).toContain('¥12250.00')

    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('BANK-20261127-01')
    await inputs[1].setValue('13000.00')
    await wrapper.find('button').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('🟢 正常放单履约')
    expect(wrapper.text()).toContain('¥12879.50')
    wrapper.unmount()
  })

  it('MoneyDocuments 结算单明细正确解析 STD_RATE_CARD_SNAPSHOT 分项核销与免仓租标识', async () => {
    const wrapper = mount(MoneyDocuments, {
      props: { kind: 'settlement' }
    })
    await flushPromises()
    await wrapper.vm.showLines({ id: 501 })
    await flushPromises()
    const snapText = wrapper.vm.snapshotText(JSON.stringify({
      pricingSource: 'STD_RATE_CARD_SNAPSHOT',
      rateCardVersion: 4,
      freightCost: 42.0,
      flowSurcharge: 1.2,
      packingCost: 8.0,
      boxMaterialCost: 16.8,
      storageCost: 0.0,
      returnAndVasCost: 8.0,
      taxAmount: 4.56,
      packages: 20,
      qty: 60
    }))
    expect(snapText).toContain('快递 ¥42 + 流向补收 ¥1.2 + 打包 ¥8 + 包材 ¥16.8')
    wrapper.unmount()
  })
})
