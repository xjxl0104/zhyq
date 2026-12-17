import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { shallowMount, flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { useAccessStore } from '@/stores/access'
import User from '../User.vue'
import JibaoAccountPanel from '../JibaoAccountPanel.vue'

const api = vi.hoisted(() => ({
  menuApi: { list: vi.fn() },
  roleApi: { list: vi.fn(), menuIds: vi.fn() },
  userApi: { page: vi.fn(), get: vi.fn(), remove: vi.fn() },
  jibaoAccountApi: { list: vi.fn(), add: vi.fn(), update: vi.fn() }
}))
vi.mock('@/api/system', () => api)
const nav = vi.hoisted(() => ({ route: { query: {} }, router: { replace: vi.fn() } }))
vi.mock('vue-router', () => ({ useRoute: () => nav.route, useRouter: () => nav.router }))

let wrapper
const grant = perm => ({ id: perm.length, perm, type: 3, status: 1 })
function signIn({ admin = false, perms = [] } = {}) {
  const access = useAccessStore()
  access.admin = admin
  access.menus = perms.map(grant)
}

beforeEach(() => {
  vi.resetAllMocks()
  setActivePinia(createPinia())
  nav.route = { query: {} }
  api.userApi.page.mockResolvedValue({ records: [], total: 0 })
  api.roleApi.list.mockResolvedValue([])
  api.menuApi.list.mockResolvedValue([])
  api.jibaoAccountApi.list.mockResolvedValue([])
})
afterEach(() => wrapper?.unmount())

it('keeps a jibao-only manager in the jibao view without touching user/role/menu APIs', async () => {
  signIn({ perms: ['ops:jibao-account:manage'] })
  wrapper = shallowMount(User); await flushPromises()
  expect(wrapper.findComponent(JibaoAccountPanel).exists()).toBe(true)
  expect(wrapper.find('el-tabs-stub').exists()).toBe(false)
  expect(wrapper.text()).not.toContain('新增用户')
  expect(api.userApi.page).not.toHaveBeenCalled()
  expect(api.roleApi.list).not.toHaveBeenCalled()
  expect(api.menuApi.list).not.toHaveBeenCalled()
})

it('ignores ?type=all for a jibao-only manager', async () => {
  signIn({ perms: ['ops:jibao-account:manage'] })
  nav.route = { query: { type: 'all' } }
  wrapper = shallowMount(User); await flushPromises()
  expect(wrapper.findComponent(JibaoAccountPanel).exists()).toBe(true)
})

it('lets an admin switch between all users and jibao accounts, landing on ?type=jibao', async () => {
  signIn({ admin: true })
  nav.route = { query: { type: 'jibao' } }
  wrapper = shallowMount(User); await flushPromises()
  expect(wrapper.find('el-tabs-stub').exists()).toBe(true)
  expect(wrapper.findComponent(JibaoAccountPanel).exists()).toBe(true)
  expect(api.userApi.page).toHaveBeenCalled()
  wrapper.vm.$.setupState.view = 'all'; await flushPromises()
  expect(nav.router.replace).toHaveBeenCalledWith({ query: {} })
  expect(wrapper.findComponent(JibaoAccountPanel).exists()).toBe(false)
})

it('leaves user management unchanged for user managers without the jibao grant', async () => {
  signIn({ perms: ['system:user:query', 'system:user:add', 'system:user:role'] })
  nav.route = { query: { type: 'jibao' } }
  wrapper = shallowMount(User); await flushPromises()
  expect(wrapper.find('el-tabs-stub').exists()).toBe(false)
  expect(wrapper.findComponent(JibaoAccountPanel).exists()).toBe(false)
  expect(api.userApi.page).toHaveBeenCalled()
})

it('saves jibao accounts through the dedicated endpoint with only basic fields', async () => {
  wrapper = shallowMount(JibaoAccountPanel); await flushPromises()
  expect(api.jibaoAccountApi.list).toHaveBeenCalled()
  wrapper.vm.openDialog()
  Object.assign(wrapper.vm.form, { username: 'chuwei', nickname: '楚微', password: 'secret1', phone: '138', remark: '备注' })
  wrapper.vm.$.setupState.formRef = { validate: () => Promise.resolve(true) }
  await wrapper.vm.submit()
  expect(api.jibaoAccountApi.add).toHaveBeenCalledWith({
    id: null, username: 'chuwei', password: 'secret1', nickname: '楚微', phone: '138', remark: '备注', status: 1
  })
  expect(api.userApi.page).not.toHaveBeenCalled()
})
