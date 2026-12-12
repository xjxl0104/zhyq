import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

const script = page => readFileSync(new URL(`../src/pages/${page}/index.vue`, import.meta.url), 'utf8')
  .split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm, '')

function entry({ mp = true, wh = true } = {}) {
  const routes = []
  let load
  const context = vm.createContext({
    onLoad: callback => { load = callback },
    token: { get: () => mp ? 'partner-session' : '' }, warehouseToken: { get: () => wh ? 'warehouse-session' : '' },
    uni: { switchTab: options => routes.push(['tab', options.url]), reLaunch: options => routes.push(['launch', options.url]) },
  })
  vm.runInContext(script('entry'), context)
  return { routes, load, run: value => vm.runInContext(value, context) }
}

test('显式切换身份时即使两端都有会话也停留在选择页，启动时仍自动进入工作台', () => {
  const select = entry()
  select.load({ select: '1' })
  assert.deepEqual(select.routes, [])
  const launch = entry()
  launch.load({})
  assert.deepEqual(launch.routes, [['tab', '/pages/home/index']])
})

for (const loggedIn of [false, true]) {
  test(`选择身份后进入${loggedIn ? '已有会话的工作台' : '相应登录页'}`, () => {
    const { routes, run } = entry({ mp: loggedIn, wh: loggedIn })
    run('goPartner(); goWarehouse()')
    assert.deepEqual(routes, loggedIn
      ? [['tab', '/pages/home/index'], ['launch', '/pages/warehouse-dashboard/index']]
      : [['launch', '/pages/login/index'], ['launch', '/pages/warehouse-login/index']])
  })
}

for (const page of ['login', 'warehouse-login']) {
  test(`${page} 登录期间禁用身份、登录方式、体验页切换；空闲时显示身份选择页`, () => {
    const routes = []
    const context = vm.createContext({
      ref: value => ({ value }), onLoad: () => {}, mock: false, token: {}, warehouseToken: {},
      uni: { reLaunch: options => routes.push(options.url), navigateTo: options => routes.push(options.url) },
    })
    vm.runInContext(script(page), context)
    vm.runInContext("method.value='password';busy.value=true;choose('wechat');chooseIdentity();goDemo()", context)
    assert.equal(vm.runInContext('method.value', context), 'password')
    assert.deepEqual(routes, [])
    vm.runInContext('busy.value=false;chooseIdentity()', context)
    assert.deepEqual(routes, ['/pages/entry/index?select=1'])
    const template = readFileSync(new URL(`../src/pages/${page}/index.vue`, import.meta.url), 'utf8').split('<script setup>')[0]
    assert.match(template, /<PasswordAuthForm[^>]+@busy="busy = \$event"/)
  })
}

test('云仓看板可直接切换身份且不保留会回跳的首页按钮，切换不清除云仓会话', () => {
  const routes = []
  let show
  let hidden = 0
  let cleared = 0
  const context = vm.createContext({
    reactive: value => value, ref: value => ({ value }), onShow: callback => { show = callback },
    warehouseApi: { dashboard: async () => ({}), me: async () => ({}) },
    warehouseToken: { clear: () => { cleared += 1 } },
    uni: { reLaunch: options => routes.push(options.url), navigateTo: () => {}, hideHomeButton: () => { hidden += 1 } },
  })
  vm.runInContext(script('warehouse-dashboard'), context)
  show()
  assert.equal(hidden, 1)
  vm.runInContext('switchRole()', context)
  assert.deepEqual(routes, ['/pages/entry/index?select=1'])
  assert.equal(cleared, 0)
  assert.match(readFileSync(new URL('../src/pages/warehouse-dashboard/index.vue', import.meta.url), 'utf8'), /@click="switchRole"/)
})

test('服务号菜单按 role 参数直达入口：park 进园区服务，partner/warehouse 进对应身份，优先于已登录自动跳转', () => {
  for (const [role, expected] of [
    ['park', [['launch', '/pkg-park/home/index']]],
    ['partner', [['tab', '/pages/home/index']]],
    ['warehouse', [['launch', '/pages/warehouse-dashboard/index']]],
  ]) {
    const { routes, load } = entry()
    load({ role })
    assert.deepEqual(routes, expected, role)
  }
  const anon = entry({ mp: false, wh: false })
  anon.load({ role: 'partner' })
  assert.deepEqual(anon.routes, [['launch', '/pages/login/index']])
  const unknown = entry({ mp: false, wh: false })
  unknown.load({ role: 'other' })
  assert.deepEqual(unknown.routes, [])
})

test('园区服务分包注册 7 个页面（含登录页），入口页提供园区服务卡片', () => {
  const pages = JSON.parse(readFileSync(new URL('../src/pages.json', import.meta.url), 'utf8'))
  const park = pages.subPackages.find(item => item.root === 'pkg-park')
  assert.deepEqual(park.pages.map(page => page.path), ['home/index', 'property/index', 'vehicle/index', 'patrol/index', 'patrol/task', 'orders/index', 'login/index'])
  const template = readFileSync(new URL('../src/pages/entry/index.vue', import.meta.url), 'utf8')
  assert.match(template, /@click="goPark"[\s\S]*园区服务/)
})

test('园区服务页面走真实接口并要求园区登录，不再内置演示数据', () => {
  const read = path => readFileSync(new URL(`../src/pkg-park/${path}`, import.meta.url), 'utf8')
  const store = read('store.js')
  assert.match(store, /parkRequest/)
  assert.doesNotMatch(store, /粤A·86K29挂|ALM-032|WO-1209/)
  for (const page of ['home', 'vehicle', 'property', 'orders', 'patrol']) {
    const source = read(`${page}/index.vue`)
    assert.match(source, /ensureLogin\(\)/, page)
    assert.match(source, /api\.(get|post)\(/, page)
  }
  const request = readFileSync(new URL('../src/utils/request.js', import.meta.url), 'utf8')
  assert.match(request, /'pk_token'/)
  assert.match(request, /\/pkg-park\/login\/index/)
})
