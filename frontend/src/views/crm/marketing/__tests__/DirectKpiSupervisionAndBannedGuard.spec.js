import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import fs from 'node:fs'
import path from 'node:path'
import DirectKpiSupervision from '../DirectKpiSupervision.vue'
import { marketingV3Api } from '@/api/marketingV3'

vi.mock('@/api/marketingV3', () => ({
  marketingV3Api: {
    overview: vi.fn().mockResolvedValue({ data: { hrProvider: 'local' } }),
    simulateZhirenSync: vi.fn().mockResolvedValue({
      data: { zhirenEmpNo: 'ZR-10086', reassignedToOwnerId: 302 }
    })
  }
}))

describe('DirectKpiSupervision 直营督导专页与附件七受限词 CI 阻断守卫', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('1. 渲染红黄绿灯督办榜并支持打开 L1→L2→L3 三层透明下钻抽屉', async () => {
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

    await wrapper.get('[data-testid="sup-drill-greenRate"]').trigger('click')
    await flushPromises()
    const bodyText = document.body.textContent || wrapper.text()
    expect(bodyText).toContain('L1 · 当前督导核定结论')
    expect(bodyText).toContain('L2 · 精确计分公式与扣分规则')
    expect(bodyText).toContain('L3 · 底层签到水印')
    wrapper.unmount()
  })

  it('2. 支持48h异常申诉复核与一键推送知人(Zhiren)网关同步', async () => {
    const wrapper = mount(DirectKpiSupervision, {
      global: {
        plugins: [ElementPlus],
        mocks: { $router: { push: vi.fn() } }
      }
    })
    await flushPromises()
    await wrapper.get('[data-testid="btn-sync-zhiren"]').trigger('click')
    await flushPromises()
    expect(marketingV3Api.simulateZhirenSync).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('ZR-10086')
    wrapper.unmount()
  })

  it('3. 附件七受限词零命中守卫：管理端已改造营销 Vue 视图严禁残留涉传/受限字眼', () => {
    const bannedWords = [
      '分销', '合伙人', '我的下级', '下线', '推客',
      '佣金', '提现', '邀请赚钱', '裂变', '拉人头', '躺赚', '世袭'
    ]
    const skipParallelLocked = new Set([
      'Warehouse.vue',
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
