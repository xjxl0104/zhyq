import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import fs from 'node:fs'
import path from 'node:path'
import DirectKpiSupervision from '../DirectKpiSupervision.vue'
import ActionPieceworkCenter from '../ActionPieceworkCenter.vue'
import { marketingV3Api } from '@/api/marketingV3'

vi.mock('@/stores/project', () => ({ useProjectStore: () => ({ currentProjectId: 7 }) }))
vi.mock('@/api/marketing', () => ({
  mktDirectStaffApi: { options: vi.fn().mockResolvedValue([]) },
  mktCustomerApi: { page: vi.fn().mockResolvedValue({ records: [] }) }
}))
vi.mock('@/api/marketingV3', () => ({
  marketingV3Api: {
    overview: vi.fn().mockResolvedValue({ data: { hrProvider: 'local' } }),
    actionRules: vi.fn().mockResolvedValue([{ stageCode: 'S1', stageName: '电话摸底', smallPrice: '3.00', requireLbs500m: false }]),
    actionRecords: vi.fn().mockResolvedValue([]),
    actionSpotChecks: vi.fn().mockResolvedValue([]),
    actionLedgers: vi.fn().mockResolvedValue([]),
    actionFraudRecoveries: vi.fn().mockResolvedValue([]),
    actionDedup90d: vi.fn().mockResolvedValue([]),
    s6Candidates: vi.fn().mockResolvedValue([]),
    auditAction: vi.fn().mockRejectedValue(new Error('经理不能审核本人提交的动作')),
    sampleSpotChecks: vi.fn().mockResolvedValue({ sampledCount: 2 }),
    resolveSpotCheck: vi.fn().mockResolvedValue({}),
    lockActionLedgers: vi.fn().mockResolvedValue({ staffCount: 1, enqueuedOutbox: 1 }),
    unfreezeActionLedger: vi.fn().mockResolvedValue({}),
    exportActionPayslips: vi.fn().mockResolvedValue(new Blob(['ok'])),
    v3ZhirenOutbox: vi.fn().mockResolvedValue([
      { id: 9, bizMonth: '2026-12', empName: '实盘直营员工', eventType: 'ACTION_PAYROLL', syncStatus: 'FAILED', errorMsg: '待重试' }
    ]),
    retryV3ZhirenOutbox: vi.fn().mockResolvedValue({ id: 9, syncStatus: 'PENDING' })
  }
}))

describe('DirectKpiSupervision 直营督导专页与附件七受限词 CI 阻断守卫', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('1. 渲染红黄绿灯督办榜并支持打开 L1→L2→L3 三层透明下钻抽屉（零硬编码假数据）', async () => {
    const wrapper = mount(DirectKpiSupervision, {
      global: {
        plugins: [ElementPlus],
        mocks: { $router: { push: vi.fn() } }
      }
    })
    await flushPromises()
    expect(wrapper.text()).toContain('园区自聘直营过程督导')
    expect(wrapper.text()).toContain('绿灯达标')
    expect(wrapper.text()).toContain('红灯预警')
    for (const fakeName of ['陈志强', '周晓雯', '林涛', '刘宇', 'ZR-10086']) {
      expect(wrapper.text()).not.toContain(fakeName)
    }

    await wrapper.get('[data-testid="sup-drill-greenRate"]').trigger('click')
    await flushPromises()
    const bodyText = document.body.textContent || wrapper.text()
    expect(bodyText).toContain('L1 · 当前督导核定结论')
    expect(bodyText).toContain('L2 · 精确计分公式与扣分规则')
    expect(bodyText).toContain('L3 · 底层签到水印')
    wrapper.unmount()
  })

  it('2. 真实对接后端 5日锁单、知人 Outbox 同步箱查询与失败重试', async () => {
    const wrapper = mount(DirectKpiSupervision, {
      global: {
        plugins: [ElementPlus],
        mocks: { $router: { push: vi.fn() } }
      }
    })
    await flushPromises()
    await wrapper.get('[data-testid="btn-sync-zhiren"]').trigger('click')
    await flushPromises()
    expect(marketingV3Api.v3ZhirenOutbox).toHaveBeenCalled()
    expect(wrapper.text()).toContain('实盘直营员工')
    await wrapper.get('[data-testid="btn-retry-outbox-9"]').trigger('click')
    await flushPromises()
    expect(marketingV3Api.retryV3ZhirenOutbox).toHaveBeenCalledWith(9)
    wrapper.unmount()
  })

  it('动作台账按所选园区与账期读取；审核被服务端拒绝时提示原因，不显示成功', async () => {
    marketingV3Api.actionRecords.mockResolvedValue([
      { id: 11, stageCode: 'S1', customerName: '甲公司', contactPhone: '13800000000', basePaidAmount: '3.00', auditStatus: 'PENDING_M_AUDIT' }
    ])
    const supWrapper = mount(DirectKpiSupervision, { global: { plugins: [ElementPlus], mocks: { $router: { push: vi.fn() } } } })
    await flushPromises()
    expect(marketingV3Api.overview).toHaveBeenCalledWith(expect.stringMatching(/^\d{4}-\d{2}$/), 7)
    expect(marketingV3Api.actionLedgers).toHaveBeenCalledWith({ bizMonth: expect.stringMatching(/^\d{4}-\d{2}$/) })
    supWrapper.unmount()

    const wrapper = mount(ActionPieceworkCenter, { global: { plugins: [ElementPlus], mocks: { $router: { push: vi.fn() } } } })
    await flushPromises()
    expect(wrapper.text()).toContain('甲公司')
    const approve = wrapper.findAll('button').filter(b => b.text().trim() === '通过')
    expect(approve.length).toBeGreaterThan(0)
    await approve[0].trigger('click')
    await flushPromises()
    expect(marketingV3Api.auditAction).toHaveBeenCalledWith(11, { approve: true, note: '经理48h审核通过' })
    expect(document.body.textContent).toContain('经理不能审核本人提交的动作')
    wrapper.unmount()
  })

  it('读取动作台账失败时在页面上说明原因', async () => {
    marketingV3Api.actionRecords.mockRejectedValue(new Error('该功能尚在验收，当前仅开放查询，请刷新后重试'))
    const wrapper = mount(DirectKpiSupervision, { global: { plugins: [ElementPlus], mocks: { $router: { push: vi.fn() } } } })
    await flushPromises()
    expect(wrapper.text()).toContain('动作记录、抽查与台账读取失败')
    wrapper.unmount()
  })

  it('附件七覆盖全部营销视图、嵌套组件与提示脚本', () => {
    const root = path.resolve(__dirname, '..')
    const hits = []
    const files = fs.readdirSync(root, { recursive: true })
      .filter(file => !file.includes('__tests__') && /[.](vue|[cm]?[jt]s|json|wxml)$/.test(file))
    for (const file of files) {
      const lines = fs.readFileSync(path.join(root, file), 'utf8').split('\n')
      lines.forEach((line, i) => {
        const match = line.match(/分销|合伙人|我的下级|佣金|提现|邀请赚钱|园区伙伴|银牌|金牌|钻石|团队长|盟主|上线|下线|师恩奖|推客|裂变|拉人头|躺赚|世袭/)
        if (match) hits.push(file + ':' + (i + 1) + ' ' + match[0])
      })
    }
    expect(files.length).toBeGreaterThanOrEqual(18)
    expect(hits).toEqual([])
  })
  it('3. 附件七受限词零命中守卫：管理端已改造营销 Vue 视图严禁残留涉传/受限字眼', () => {
    const bannedWords = [
      '分销', '合伙人', '我的下级', '下线', '推客',
      '佣金', '提现', '邀请赚钱', '裂变', '拉人头', '躺赚', '世袭'
    ]
    const skipParallelLocked = new Set([
      'WarehouseScaleBarriersDrawer.vue',
      'WarehouseFulfillmentWorkbookDrawer.vue',
      'CustomerSkuAsnCreditDrawer.vue'
    ])
    const viewsDir = path.resolve(__dirname, '..')
    const vueFiles = fs.readdirSync(viewsDir).filter(f => f.endsWith('.vue') && !skipParallelLocked.has(f))
    expect(vueFiles.length).toBeGreaterThanOrEqual(18)

    for (const file of vueFiles) {
      const content = fs.readFileSync(path.join(viewsDir, file), 'utf8')
      for (const word of bannedWords) {
        expect(content.includes(word), `${file} 命中附件七禁用词: ${word}`).toBe(false)
      }
    }
  })
})
