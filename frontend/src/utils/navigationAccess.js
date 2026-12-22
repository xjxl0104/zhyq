import { menuTree } from '../layout/menu'
import { buildPermissionTree, permissionIds } from './permissionTree'

const SHARED_PATHS = {
  'crm:marketing:dashboard:query': ['/crm/marketing/v3-dispatch'],
  'crm:marketing:promoter:query': ['/crm/marketing/v3-direct-kpi', '/crm/marketing/v3-actions'],
  'crm:marketing:warehouse:query': ['/crm/marketing/quote-rates', '/crm/marketing/v3-warehouse-score', '/crm/marketing/v3-self-warehouse'],
  'crm:marketing:settlement:query': ['/crm/marketing/v3-finance', '/crm/marketing/v3-ledgers'],
  'crm:marketing:customer:query': ['/crm/marketing/direct-customer', '/crm/marketing/v3-showings', '/crm/marketing/public-sea'],
  'crm:marketing:setting:query': ['/crm/marketing/v3-mutex'],
  budget: ['/budget/annual', '/budget/monthly'],
  'pur:plan': ['/budget/plan-year', '/budget/plan-month'],
  'pur:request': ['/budget/plan-year', '/budget/plan-month'],
  'property:check': ['/property/check-clean', '/property/check-green'],
  'iot:device': ['/iot/camera', '/iot/access', '/iot/parking', '/iot/fire'],
  contract: ['/contract/list'],
  tenant: ['/building/room'],
  receivable: ['/finance/receivable-register'],
  'finance:payment': ['/finance/cashier'],
  'finance:report': ['/finance/overview', '/finance/report'],
  'building:floorPlan': ['/building/building'],
  'property:unit': ['/property/responsible-unit'],
  'pur:supplier': ['/property/responsible-unit'],
  'pur:supplierContract': ['/property/responsible-unit'],
  'workflow:definition': ['/budget/flow'],
  vending: ['/app/center', '/app/vending'],
  suggestion: ['/suggestion/manage']
}

export function allowedNavigationPaths(menus) {
  const selected = new Set(menus.map(menu => menu.id))
  const paths = new Set(['/suggestion/mine'])
  const visit = node => {
    if (node.path && permissionIds([node]).some(id => selected.has(id))) paths.add(node.path)
    node.children?.forEach(visit)
  }
  buildPermissionTree(menus).forEach(visit)
  for (const menu of menus) {
    if (!selected.has(menu.id) || menu.status !== 1 || !menu.perm) continue
    for (const [prefix, routes] of Object.entries(SHARED_PATHS)) {
      if (menu.perm === prefix || menu.perm.startsWith(`${prefix}:`)) routes.forEach(route => paths.add(route))
    }
  }
  // 财务总览与报表共用查询能力；原报表页面授权也继续适用于新入口。
  if (paths.has('/finance/report')) paths.add('/finance/overview')
  // 全民营销同分组内新增 V3 全国调度总控、直营过程督导、公海池、报价体系自动继承既有分组主页面授权。
  if (paths.has('/crm/marketing/dashboard')) paths.add('/crm/marketing/v3-dispatch')
  if (paths.has('/crm/marketing/promoter')) {
    paths.add('/crm/marketing/direct-mgmt')
    paths.add('/crm/marketing/v3-actions')
    paths.add('/crm/marketing/v3-direct-kpi')
  }
  if (paths.has('/crm/marketing/customer')) {
    paths.add('/crm/marketing/direct-customer')
    paths.add('/crm/marketing/v3-showings')
    paths.add('/crm/marketing/public-sea')
  }
  if (paths.has('/crm/marketing/warehouse')) {
    paths.add('/crm/marketing/quote-rates')
    paths.add('/crm/marketing/v3-warehouse-score')
    paths.add('/crm/marketing/v3-self-warehouse')
  }
  if (paths.has('/crm/marketing/settlement') || paths.has('/crm/marketing/commission')) {
    paths.add('/crm/marketing/v3-finance')
    paths.add('/crm/marketing/v3-ledgers')
  }
  if (paths.has('/crm/marketing/setting') || paths.has('/crm/marketing/audit')) {
    paths.add('/crm/marketing/v3-mutex')
  }
  // 招商板块新增独立客户管理与招商地图，自动继承既有渠道管理或线索管理授权（严禁与全民营销交叉）
  if (paths.has('/crm/channel') || paths.has('/crm/lead')) {
    paths.add('/crm/inv-customer')
    paths.add('/crm/map')
  }
  // 智慧物联新增「门禁梯控」，自动继承既有「智能安防」菜单授权
  if (paths.has('/iot/camera')) {
    paths.add('/iot/access')
  }
  return paths
}

// 带 group 的同级菜单合并成一个入口:标题用组名,落到该组第一个有权限的页面。
function collapseGroups(children) {
  const merged = []
  for (const child of children) {
    const entry = child.group && merged.find(item => item.group === child.group)
    if (entry) entry.tabs.push({ title: child.title, path: child.path })
    else if (child.group) merged.push({ ...child, title: child.group, tabs: [{ title: child.title, path: child.path }] })
    else merged.push(child)
  }
  return merged
}

/** 当前路径所属的合并入口;不在任何合并组内时返回 null。 */
export function navigationGroup(path, navigation) {
  const find = items => {
    for (const item of items) {
      if (item.tabs?.some(tab => tab.path === path)) return item
      const nested = item.children && find(item.children)
      if (nested) return nested
    }
    return null
  }
  return find(navigation)
}

export function visibleNavigation(paths, admin = false) {
  const filter = item => {
    if (item.path) return admin || paths.has(item.path) ? { ...item } : null
    const children = collapseGroups(item.children?.map(filter).filter(Boolean) || [])
    return children.length ? { ...item, children } : null
  }
  return menuTree.map((item, topIndex) => ({ ...item, topIndex })).map(filter).filter(Boolean)
}

const DETAIL_PARENTS = [
  [/^\/building\/room\/detail\//, '/building/room'],
  [/^\/tenant\/detail\//, '/building/room'],
  [/^\/contract\/detail\//, '/contract/list'],
  [/^\/budget\/supplier-contract(?:\/|$)/, '/property/responsible-unit'],
  [/^\/app\/vending(?:\/|$)/, '/app/center'],
  [/^\/screen$/, '/overview'],
  [/^\/energy\/property(?:\/|$)/, '/energy/rent'],
  [/^\/energy\/water(?:\/|$)/, '/energy/electric'],
  [/^\/energy\/garbage(?:\/|$)/, '/energy/electric'],
  [/^\/property\/workorder-summary(?:\/|$)/, '/property/workorder']
]

export function canAccessNavigation(path, paths, admin = false) {
  if (admin || paths.has(path)) return true
  return DETAIL_PARENTS.some(([pattern, parent]) => pattern.test(path) && paths.has(parent))
}

export function firstNavigationPath(paths, admin = false) {
  const first = visibleNavigation(paths, admin)
  const leaf = node => node.path || node.children?.map(leaf).find(Boolean)
  return first.map(leaf).find(Boolean) || '/suggestion/mine'
}
