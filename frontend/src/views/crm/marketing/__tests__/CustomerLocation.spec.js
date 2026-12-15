import { shallowMount, flushPromises } from '@vue/test-utils'
import { beforeEach, afterEach, describe, it, expect, vi } from 'vitest'
import Customer from '../Customer.vue'
import { mktCustomerApi } from '@/api/marketing'
import { marketingV3Api } from '@/api/marketingV3'

vi.mock('@/utils/permission', () => ({ hasPermission: () => true }))
vi.mock('@/stores/project', () => ({ useProjectStore: () => ({ projects: [] }) }))
vi.mock('@/api/marketing', () => ({ mktCustomerApi: { page: vi.fn() }, mktWarehouseApi: {} }))
vi.mock('@/api/marketingV3', () => ({
  marketingV3Api: { customerLocation: vi.fn(), saveCustomerLocation: vi.fn() }
}))
vi.mock('element-plus', async importOriginal => ({ ...await importOriginal(), ElMessage: { success: vi.fn(), error: vi.fn() } }))

const row = { id: 17, name: '测试推荐客户', status: 1 }
const wrappers = []
function mount() {
  const wrapper = shallowMount(Customer, { global: { stubs: {
    Search: true,
    ElTable: { template: '<div><slot /></div>' },
    ElTableColumn: { data: () => ({ row }), template: '<div><slot :row="row" /></div>' },
    ElDialog: { props: ['modelValue'], template: '<div v-if="modelValue"><slot /><slot name="footer" /></div>' }
  } } })
  wrappers.push(wrapper)
  return wrapper
}
beforeEach(() => {
  vi.clearAllMocks()
  mktCustomerApi.page.mockResolvedValue({ records: [row], total: 1 })
})
afterEach(() => wrappers.splice(0).forEach(wrapper => wrapper.unmount()))

describe('客户地址坐标登记', () => {
  it('打开时读取已登记坐标；保存时提交地图选点结果，未选点不提交', async () => {
    marketingV3Api.customerLocation.mockResolvedValue({ customerId: 17, longitude: '113.264385', latitude: '23.129110' })
    marketingV3Api.saveCustomerLocation.mockResolvedValue({ customerId: 17 })
    const wrapper = mount()
    await flushPromises()
    wrapper.vm.handleMore('location', row)
    await flushPromises()
    expect(marketingV3Api.customerLocation).toHaveBeenCalledWith(17)
    expect(wrapper.vm.location).toMatchObject({ visible: true, lng: 113.264385, lat: 23.12911 })

    wrapper.vm.location.lng = null
    await wrapper.vm.submitLocation()
    expect(marketingV3Api.saveCustomerLocation).not.toHaveBeenCalled()

    Object.assign(wrapper.vm.location, { lng: 113.27, lat: 23.13 })
    await wrapper.vm.submitLocation()
    expect(marketingV3Api.saveCustomerLocation).toHaveBeenCalledWith(17, { longitude: 113.27, latitude: 23.13 })
    expect(wrapper.vm.location.visible).toBe(false)
  })

  it('读取或保存失败时保留窗口并提示原因', async () => {
    marketingV3Api.customerLocation.mockRejectedValue(new Error('客户不存在或已删除'))
    const wrapper = mount()
    await flushPromises()
    wrapper.vm.handleMore('location', row)
    await flushPromises()
    expect(wrapper.vm.location).toMatchObject({ visible: true, current: null })

    marketingV3Api.saveCustomerLocation.mockRejectedValue(new Error('坐标超出范围'))
    Object.assign(wrapper.vm.location, { lng: 190, lat: 23 })
    await wrapper.vm.submitLocation()
    expect(wrapper.vm.location).toMatchObject({ visible: true, busy: false })
  })
})
