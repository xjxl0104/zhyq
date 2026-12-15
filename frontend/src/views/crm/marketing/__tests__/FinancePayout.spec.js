import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import FinancePayout from '../FinancePayout.vue'

const mock = vi.hoisted(() => {
  const fns = {}
  for (const name of ['externalPayoutPreview', 'externalPayouts', 'warehousePaymentPreview', 'warehousePayments',
    'registerPayeeEntity', 'registerExternalInvoice', 'prepareExternalPayout', 'prepareWarehousePayment',
    'confirmExternalPayoutPaid', 'confirmWarehousePaymentPaid', 'externalBalance', 'exportTaxDeclaration']) {
    fns[name] = vi.fn()
  }
  return fns
})
vi.mock('@/api/marketingV3', () => ({ marketingV3Api: mock }))
vi.mock('@/utils/permission', () => ({ hasPermission: () => true }))

const mountPage = async () => {
  const wrapper = mount(FinancePayout, { global: { plugins: [ElementPlus] } })
  await wrapper.vm.$.setupState && flushPromises()
  return wrapper
}

describe('外部发放与云仓差额履约款页面', () => {
  beforeEach(() => {
    Object.values(mock).forEach(fn => fn.mockReset())
    mock.externalPayoutPreview.mockResolvedValue([
      { promoterId: 21, sourceCount: 2, gross: 3000, reversal: 0, net: 3000, blockReason: null },
      { promoterId: 22, sourceCount: 1, gross: 5000, reversal: 0, net: 5000, blockReason: '未登记收款主体' }
    ])
    mock.externalPayouts.mockResolvedValue([
      { id: 9, settleMonth: '2026-11', promoterId: 21, entityType: 'INDIVIDUAL', grossAmount: 3000, reversalAmount: 0,
        withholdingTax: 440, netTransfer: 2560, carryOver: 0, bankTransferMemo: '2026年11月招商业务绩效报酬', status: 'READY_TO_TRANSFER' }
    ])
    mock.warehousePaymentPreview.mockResolvedValue([
      { warehouseId: 101, sourceCount: 2, ledgerNet: 10000, pendingClaims: 500, claimDeduct: 500, payable: 9500, invoiced: 0,
        blockReason: '已收验专票价税合计 0.00 元，与应付金额 9500.00 元不一致' }
    ])
    mock.warehousePayments.mockResolvedValue([])
  })

  it('按结算月列出预览、发放记录与履约款预览，并显示暂不发放的原因', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.toolbar .el-button').trigger('click')
    await flushPromises()

    expect(mock.externalPayoutPreview).toHaveBeenCalledWith('2026-11')
    expect(mock.externalPayouts).toHaveBeenCalledWith({ settleMonth: '2026-11' })
    expect(mock.warehousePaymentPreview).toHaveBeenCalledWith('2026-11')
    const text = wrapper.text()
    expect(text).toContain('未登记收款主体')
    expect(text).toContain('与应付金额 9500.00 元不一致')
    expect(text).toContain('2026年11月招商业务绩效报酬')
    expect(text).toContain('个人')
    expect(text).toContain('待发放')
    expect(text).toContain('登记付款')
  })

  it('登记收款主体时按主体类型提交对应证件', async () => {
    mock.registerPayeeEntity.mockResolvedValue({ promoterId: 21 })
    const wrapper = await mountPage()
    const buttons = wrapper.findAll('.actions .el-button')
    await buttons[0].trigger('click')
    await flushPromises()
    wrapper.vm.$.setupState.entity.promoterId = 21
    wrapper.vm.$.setupState.entity.entityType = 'INDIVIDUAL'
    wrapper.vm.$.setupState.entity.entityName = '个人甲'
    wrapper.vm.$.setupState.entity.idCardNo = '110101199001011234'
    wrapper.vm.$.setupState.entity.proofFile = '/upload/id.jpg'
    await wrapper.vm.$.setupState.saveEntity()
    await flushPromises()

    expect(mock.registerPayeeEntity).toHaveBeenCalledWith({
      promoterId: 21, entityType: 'INDIVIDUAL', entityName: '个人甲', taxNo: null,
      idCardNo: '110101199001011234', proofFile: '/upload/id.jpg'
    })
  })

  it('登记付款分别调用外部发放与云仓履约款的接口', async () => {
    mock.confirmExternalPayoutPaid.mockResolvedValue({ id: 9, status: 'PAID' })
    mock.confirmWarehousePaymentPaid.mockResolvedValue({ id: 3, status: 'PAID' })
    const wrapper = await mountPage()
    const state = wrapper.vm.$.setupState
    state.openPaid({ id: 9 }, false)
    state.paid.voucher = 'BANK-001'
    await state.savePaid()
    await flushPromises()
    expect(mock.confirmExternalPayoutPaid).toHaveBeenCalledWith({ payoutId: 9, transferVoucher: 'BANK-001', transferFile: '' })

    state.openPaid({ id: 3 }, true)
    state.paid.voucher = 'BANK-002'
    await state.savePaid()
    await flushPromises()
    expect(mock.confirmWarehousePaymentPaid).toHaveBeenCalledWith({ paymentId: 3, transferVoucher: 'BANK-002', transferFile: '' })
  })

  it('余额对账显示是否对得上', async () => {
    mock.externalBalance.mockResolvedValue({
      promoterId: 21, unreleased: 999, payableUnclaimed: 0, carryOver: 0, readyToTransfer: 2560, paid: 0,
      withheldTax: 440, ledgerReleased: 3000, balanced: true
    })
    const wrapper = await mountPage()
    const state = wrapper.vm.$.setupState
    state.balancePromoterId = 21
    await state.loadBalance()
    await flushPromises()
    expect(mock.externalBalance).toHaveBeenCalledWith(21)
    expect(wrapper.text()).toContain('对得上')
  })
})
