import { menuTree as navigation } from '../layout/menu'

const pathOf = path => path ? `/${path.replace(/^\/+|\/+$/g, '')}` : ''
const ALIASES = {
  '/budget/supplier': '/property/responsible-unit',
  '/budget/supplier-contract': '/property/responsible-unit',
  '/contract/archive': '/contract/list',
  '/crm/marketing/position': '/crm/marketing/setting',
  '/crm/marketing/grade': '/crm/marketing/setting',
  '/crm/marketing/template': '/crm/marketing/contract',
  '/energy/property': '/energy/rent',
  '/energy/water': '/energy/electric',
  '/energy/garbage': '/energy/electric',
  '/property/workorder-summary': '/property/workorder',
  '/tenant/list': '/building/room'
}
const RETIRED_PATHS = new Set([
  '/system/dept', '/system/post',
  '/data/center', '/data/section', '/data/report', '/screen',
  '/tenant/staff', '/tenant/message',
  '/property/meeting', '/property/check-quality', '/property/complaint', '/property/feedback',
  '/property/survey', '/property/activity', '/rsv/resource', '/rsv/booking',
  '/service/mall', '/service/pass', '/service/site',
  '/service/passcard', '/service/forum', '/service/declare', '/service/ip',
  '/service/policy', '/service/ecosystem',
  '/oa/schedule', '/oa/notice', '/oa/recruit', '/oa/article', '/oa/attendance',
  '/iot/device', '/iot/access', '/iot/lock', '/iot/charging', '/iot/sensor',
  '/iot/breaker', '/iot/point', '/iot/channel', '/iot/vendor',
  '/acc/access', '/acc/visitor', '/acc/parking'
])
const RETIRED_PERM_RE = /^(system:(dept|post)|property:(meeting|feedback|survey|activity)|rsv|service:(mall|pass|site|passcard|forum|declare|ip|policy|ecosystem)|oa:(schedule|notice|recruit|article|attendance)|iot:(point|channel|vendor)|acc)(:|$)/
export function isRetiredPermission(menu) {
  return RETIRED_PATHS.has(pathOf(menu.path)) || RETIRED_PERM_RE.test(menu.perm || '')
}

// These API permissions are shared by several pages or have an older resource name.
// Keep each database grant in exactly one place; never invent new grant IDs.
const RESOURCE_PATHS = {
  contract: '/contract/list', tenant: '/building/room', receivable: '/finance/receivable-register',
  'finance:receivable': '/finance/receivable-register', 'finance:payment': '/finance/cashier',
  'building:floorPlan': '/building/building',
  'property:unit': '/property/responsible-unit', 'pur:supplier': '/property/responsible-unit',
  'pur:supplierContract': '/property/responsible-unit', 'bi:admin': '/bi/admin',
  'bi:product': '/bi/product', suggestion: '/suggestion/manage',
  'crm:marketing:account': '/crm/marketing/promoter',
  'crm:marketing:position': '/crm/marketing/setting',
  'crm:marketing:grade': '/crm/marketing/setting',
  'crm:marketing:template': '/crm/marketing/contract',
  'workflow:definition': '/budget/flow', vending: '/app/vending',
  // 集包账号已并入用户管理：持有者在侧边栏看到用户管理，但只进受限的集包账号视图。
  'ops:jibao-account': '/system/user'
}
const SHARED = {
  budget: ['预算管理', '年度 / 月度预算共用操作'],
  'pur:plan': ['预算管理', '年度 / 月度采购计划共用操作'],
  'pur:request': ['预算管理', '采购申请操作'],
  'property:check': ['物业服务', '保洁 / 绿化共用操作'],
  'iot:device': ['智慧物联', '智能安防 / 智慧停车场 / 智慧安消共用操作']
}
const MODULE_INDEX = {
  dashboard: 0, data: 0, screen: 0, overview: 0, building: 1, space: 1,
  crm: 2, contract: 2, tenant: 2, finance: 3, receivable: 3,
  property: 4, rsv: 4, service: 4, hui: 4, iot: 5, acc: 5,
  am: 6, energy: 6, oa: 6, budget: 6, pur: 6, app: 6, workflow: 6, vending: 7, ops: 7, bi: 9, suggestion: 10, system: 11
}

export function permissionIds(nodes) {
  return nodes.flatMap(node => node.children?.length ? permissionIds(node.children)
    : typeof node.id === 'number' ? [node.id] : [])
}

export function buildPermissionTree(menus) {
  const paths = new Map(), folders = new Map()
  const makeNode = (item, ancestors = [], index) => {
    const name = index === undefined ? item.title : `${String(index + 1).padStart(2, '0')} ${item.title}`
    const node = { id: `nav:${[...ancestors, item.title].join('/')}`, name, path: item.path, children: [],
      searchText: [...ancestors, name].join(' ') }
    folders.set(item.title, node)
    if (item.path) paths.set(item.path, node)
    node.children = (item.children || []).map(child => makeNode(child, [...ancestors, name]))
    return node
  }
  const tree = navigation.map((item, index) => makeNode(item, [], index))
  const active = menus.filter(menu => menu.status === 1 && !isRetiredPermission(menu))
  const byId = new Map(active.map(menu => [menu.id, menu]))
  const group = (parent, name) => {
    let node = parent.children.find(child => child.name === name && typeof child.id === 'string')
    if (!node) {
      node = { id: `${parent.id}/${name}`, name, searchText: `${parent.searchText} ${name}`, children: [] }
      parent.children.push(node)
    }
    return node
  }
  const add = (parent, menu, name, kind) => parent.children.push({
    ...menu, name, kind, searchText: `${parent.searchText} ${menu.name} ${menu.perm || ''}`
  })

  for (const menu of active) {
    const path = ALIASES[pathOf(menu.path)] || pathOf(menu.path)
    if (path && paths.has(path) && menu.type !== 3) {
      add(paths.get(path), menu, '页面访问', 'page')
      continue
    }
    // Old directory records are structural only. Keeping them out of the tree prevents
    // reopening a selected directory from implicitly selecting every action under it.
    if (!menu.perm && !path) continue
    const parts = (menu.perm || '').split(':')
    const resource = parts.slice(0, -1).join(':')
    let parent
    if (SHARED[resource]) {
      const [folder, label] = SHARED[resource]
      parent = group(folders.get(folder), label)
    } else {
      const mappedPath = RESOURCE_PATHS[resource]
      const inferredPath = `/${parts.slice(0, -1).join('/')}`
      parent = paths.get(mappedPath) || paths.get(inferredPath) || paths.get(RESOURCE_PATHS[parts[0]])
    }
    if (!parent) {
      const visited = new Set([menu.id])
      let ancestor = byId.get(menu.parentId)
      while (ancestor && !visited.has(ancestor.id)) {
        visited.add(ancestor.id)
        const target = paths.get(ALIASES[pathOf(ancestor.path)] || pathOf(ancestor.path))
        if (target) { parent = target; break }
        ancestor = byId.get(ancestor.parentId)
      }
    }
    if (!parent) {
      const module = MODULE_INDEX[parts[0]] ?? MODULE_INDEX[path.split('/')[1]] ?? MODULE_INDEX.system
      parent = group(tree[module], '其他功能')
      parent = group(parent, (menu.name || '自定义权限').split('-')[0])
    }
    // Preserve the scope in labels, e.g. supplier contracts and floor-plan uploads.
    add(parent, menu, menu.name || menu.perm || path, menu.perm ? 'action' : 'page')
  }
  const prune = nodes => nodes.filter(node => typeof node.id === 'number' || permissionIds([node]).length)
    .map(node => node.children ? { ...node, children: prune(node.children).sort((a, b) => Number(b.kind === 'page') - Number(a.kind === 'page')) } : node)
  return tree.map(node => ({ ...node, children: prune(node.children).sort((a, b) => Number(b.kind === 'page') - Number(a.kind === 'page')) }))
}

export function filterPermission(value, node) {
  const term = value.trim().toLowerCase()
  return !term || `${node.name || ''} ${node.searchText || ''}`.toLowerCase().includes(term)
    || !!node.children?.some(child => filterPermission(value, child))
}

// Preserve structural/custom records that have no visible checkbox, without ever
// submitting virtual navigation IDs or reinstating retired department/post grants.
export function normalizePermissionSelection(menus, ids) {
  const active = new Set(menus.filter(menu => menu.status === 1 && !isRetiredPermission(menu)).map(menu => menu.id))
  return [...new Set(ids)].filter(id => active.has(id))
}
