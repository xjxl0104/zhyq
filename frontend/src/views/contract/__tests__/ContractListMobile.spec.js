import { flushPromises, shallowMount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import ContractList from '../ContractList.vue'
import { contractApi } from '@/api/contract'
import { fileApi } from '@/api/file'

const { push }=vi.hoisted(()=>({push:vi.fn()}))
vi.mock('vue-router', () => ({ useRouter: () => ({ push }) }))
vi.mock('@/api/contract', () => ({
  contractApi: { page: vi.fn(), defaults: vi.fn(), add: vi.fn(), update: vi.fn() },
  contractTemplateApi: { list: vi.fn().mockResolvedValue([]) }
}))
vi.mock('@/api/tenant', () => ({ tenantApi: { list: vi.fn().mockResolvedValue([{ id: 3, name: '测试租客' }]) } }))
vi.mock('@/api/building', () => ({ projectApi: { list: vi.fn().mockResolvedValue([{ id: 4, name: '测试园区' }]) } }))
vi.mock('@/api/file', () => ({ fileApi: { attachVerified: vi.fn(), list: vi.fn(), remove: vi.fn() } }))

let mobile = true
const rows = [
  { id: 17, code: 'CONTRACT-017', tenantRefId: 3, projectId: 4, leaseScope: 'DI PARK第二层', startDate: '2026-09-01', endDate: '2027-08-31', rentPrice: 20, rentArea: 100.25, deposit: 12345.6, status: 1 },
  { id: 18, code: 'CONTRACT-018', tenantRefId: 3, projectId: 4, leaseScope: '首层A区', rentPrice: 30, rentArea: 200.5, deposit: 1000.5, status: 5 }
]
const wrappers = []
function mountPage() {
  const wrapper = shallowMount(ContractList, {
    global: {
      stubs: {
        MobileRecordList: false, FileUpload: true,
        ElTable: { name: 'ElTable', props: { showSummary: Boolean, summaryMethod: Function }, template: '<div><slot /></div>' },
        ElPopconfirm: { template: '<div><slot name="reference" /></div>' },
        Search: true, Plus: true
      }
    }
  })
  wrappers.push(wrapper)
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mobile = true
  vi.stubGlobal('matchMedia', vi.fn(() => ({
    matches: mobile, addEventListener: vi.fn(), removeEventListener: vi.fn()
  })))
  contractApi.page.mockResolvedValue({ records: rows.map(row => ({ ...row })), total: 200 })
})
afterEach(() => {
  wrappers.splice(0).forEach(wrapper => wrapper.unmount())
  vi.unstubAllGlobals()
})

describe('合同手机版保留主线台账能力', () => {
  it('保留本页合同数、面积和保证金合计及金额格式', async () => {
    const wrapper = mountPage()
    await flushPromises()
    const summary = wrapper.get('.mobile-page-summary').text()
    expect(summary).toContain('本页合计 · 2 份')
    expect(summary).toContain('面积 300.75 ㎡')
    expect(summary).toContain('保证金 13,346.10 元')
    const first = wrapper.get('[data-record-key="17"]')
    const fields = Object.fromEntries(first.findAll('.mobile-record-field').map(field => [
      field.get('dt').text(), field.get('dd').text()
    ]))
    expect(fields).toMatchObject({
      序号: '1', 合同编号: 'CONTRACT-017', 租客: '测试租客', 区域: 'DI PARK第二层',
      起止日期: '2026-09-01 ~ 2027-08-31', 租赁单价: '20 元/㎡', 面积: '100.25 ㎡', 保证金: '12,345.60 元', 状态: '草稿'
    })
  })

  it('各状态只显示主线允许的审批及退租动作，并保留详情、编辑和删除', async () => {
    contractApi.page.mockResolvedValue({
      records: Array.from({ length: 10 }, (_, index) => ({ ...rows[0], id: index + 1, code: `C-${index + 1}`, status: index + 1 })),
      total: 10
    })
    const wrapper = mountPage()
    await flushPromises()
    for (let status = 1; status <= 10; status++) {
      const card = wrapper.get(`[data-record-key="${status}"]`)
      expect(card.find(`[aria-label="提交合同 C-${status} 审批"]`).exists()).toBe(status === 1)
      expect(card.find(`[aria-label="办理合同 C-${status} 审批"]`).exists()).toBe(status === 2)
      expect(card.find(`[aria-label="办理合同 C-${status} 退租"]`).exists()).toBe([5, 8].includes(status))
      expect(card.find(`[aria-label="查看合同 C-${status} 详情"]`).exists()).toBe(true)
      expect(card.find(`[aria-label="编辑合同 C-${status}"]`).exists()).toBe(status === 1)
      expect(card.find(`[aria-label="删除合同 C-${status}"]`).exists()).toBe(status === 1)
    }
  })

  it('待审合同进入业务过滤的我的待办，不直接审批合同', async () => {
    const wrapper=mountPage();await flushPromises();await wrapper.vm.openApproval(17)
    expect(push).toHaveBeenCalledWith({path:'/oa/approval',query:{bizType:'contract',bizId:'17'}})
  })

  it('附件关联暂时失败后，重试沿用原合同且无需再次保存正文', async () => {
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.vm.openDialog()
    wrapper.vm.formRef = { validate: vi.fn().mockResolvedValue(true) }
    wrapper.vm.attachFiles = [{ id: 51 }]
    contractApi.add.mockResolvedValue(91)
    fileApi.attachVerified.mockRejectedValueOnce(new Error('附件暂不可用')).mockResolvedValueOnce()
    await wrapper.vm.submitForm()
    expect(wrapper.vm.form.id).toBe(91)
    expect(wrapper.vm.dialog.visible).toBe(true)
    await wrapper.vm.submitForm()
    expect(contractApi.add).toHaveBeenCalledTimes(1)
    expect(contractApi.update).not.toHaveBeenCalled()
    expect(fileApi.attachVerified).toHaveBeenLastCalledWith('contract', 91, [51])
    expect(wrapper.vm.dialog.visible).toBe(false)
  })

  it('桌面按字段对应本页合计，新增或调整列后仍保持金额归位', async () => {
    mobile = false
    const wrapper = mountPage()
    await flushPromises()
    expect(wrapper.find('.mobile-record-list').exists()).toBe(false)
    const table = wrapper.findComponent({ name: 'ElTable' })
    expect(table.props('showSummary')).toBe(true)
    const columns = wrapper.findAllComponents({ name: 'ElTableColumn' }).map(column => ({
      type: column.props('type'), property: column.props('prop'), label: column.props('label')
    }))
    expect(columns.some(column => column.label === '合同类型')).toBe(true)
    const summaryMethod = table.props('summaryMethod')
    const summary = summaryMethod({ columns })
    const summaries = Object.fromEntries(columns.map((column, index) => [column.label, summary[index]]))
    expect(summaries).toMatchObject({
      序号: '本页合计 · 2 份', 面积: '300.75 ㎡', 保证金: '13,346.10 元', 合同类型: '', 租赁单价: ''
    })
    const reorderedColumns = [
      { property: 'futureColumn' }, { property: 'deposit' }, { type: 'index' }, { property: 'rentArea' }
    ]
    expect(summaryMethod({ columns: reorderedColumns }))
      .toEqual(['', '13,346.10 元', '本页合计 · 2 份', '300.75 ㎡'])
  })
})
