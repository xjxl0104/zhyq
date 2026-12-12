import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import fs from 'node:fs'
import path from 'node:path'
import DirectKpiSupervision from '../DirectKpiSupervision.vue'
import { marketingV3Api } from '@/api/marketingV3'

vi.mock('@/api/marketingV3', () => ({ marketingV3Api: { actionRules: vi.fn() } }))

describe('直营督导只读核对', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('展示已读取的单价，不提供示例发薪和离职操作', async () => {
    marketingV3Api.actionRules.mockResolvedValue([{ stageCode: 'S3', stageName: '现场拜访', smallPrice: '12.00', requireLbs500m: 1 }])
    const wrapper = mount(DirectKpiSupervision, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('现场拜访')
    expect(wrapper.text()).toContain('12.00')
    expect(wrapper.text()).toContain('500 米内定位')
    expect(wrapper.text()).not.toMatch(/ZR-TEST|推送知人|离职交接|导出工资/)
    wrapper.unmount()
  })

  it('读取失败时提示重试，不显示演示金额', async () => {
    marketingV3Api.actionRules.mockRejectedValue(new Error('offline'))
    const wrapper = mount(DirectKpiSupervision, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('计件规则读取失败')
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
})
