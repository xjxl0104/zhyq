import { expect, it } from 'vitest'
import { menuTree } from '../../layout/menu'
import { buildPermissionTree, filterPermission, normalizePermissionSelection, permissionIds } from '../permissionTree'
const grant = (id, perm, name = perm) => ({ id, perm, name, type: 3, status: 1, parentId: 0 })
const page = (id, path) => ({ id, path, name: path, type: 2, status: 1, parentId: 0 })
const flatten = nodes => nodes.flatMap(node => [node, ...flatten(node.children || [])])
const top = title => menuTree.findIndex(n => n.title === title)
it('uses every sidebar category with roles before users', () => {
  const tree = buildPermissionTree([page(1, '/system/user'), page(2, '/system/role')])
  expect(tree.map(n => n.name)).toEqual(menuTree.map((n, i) => `${String(i + 1).padStart(2, '0')} ${n.title}`))
  expect(tree[top('系统管理')].children.map(n => n.name)).toEqual(['角色管理', '用户管理'])
  expect(JSON.stringify(menuTree)).not.toMatch(/system\/(dept|post)/)
})
it('keeps page access and actions together as independent real-ID leaves', () => {
  const user = buildPermissionTree([page(1, '/system/user'), grant(2, 'system:user:add', '用户-新增')])[top('系统管理')].children[0]
  expect(user.children.map(n => [n.id, n.name])).toEqual([[1, '页面访问'], [2, '用户-新增']])
  expect(typeof user.id).toBe('string')
})
it('lists overview before report while keeping the shared query permission a single real grant', () => {
  const menus = [page(1, '/finance/overview'), page(2, '/finance/report'),
    grant(3, 'finance:report:query', '财务报表-查询')]
  const finance = buildPermissionTree(menus)[3]
  expect(finance.children.map(node => node.name)).toEqual(['财务总览', '财务报表'])
  expect(permissionIds([finance.children[0]])).toEqual([1])
  expect(permissionIds([finance.children[1]])).toEqual([2, 3])
  expect(permissionIds([finance])).toEqual([1, 2, 3])
})
it('does not turn selected legacy directories into action grants', () => {
  const menus = [{ id: 130, name: '系统管理', type: 1, status: 1 }, page(131, '/system/user'), grant(200, 'system:user:add')]
  expect(permissionIds(buildPermissionTree(menus))).toEqual([131, 200])
  expect(normalizePermissionSelection(menus, [130, 131])).toEqual([130, 131])
})
it('places suppliers, floor plans, assets, marketing and shared budgets in the right categories', () => {
  const tree = buildPermissionTree([grant(1, 'pur:supplierContract:add'), grant(2, 'pur:supplier:edit'),
    grant(3, 'building:floorPlan:edit'), grant(4, 'property:asset:edit'), grant(5, 'budget:edit'),
    grant(6, 'pur:plan:edit'), grant(7, 'crm:marketing:promoter:edit'), grant(8, 'workflow:definition:manage')])
  expect(permissionIds([tree[1]])).toEqual([3])
  expect(permissionIds([tree[2]])).toEqual([7])
  expect(permissionIds([tree[6]]).sort()).toEqual([1, 2, 4, 5, 6, 8])
  expect(flatten(tree).some(n => n.name === '年度 / 月度预算共用操作')).toBe(true)
})
it('handles slash-less routes and older type-1 permission records', () => {
  const tree = buildPermissionTree([{ ...page(1, 'bi/admin'), type: 1, perm: 'bi:admin:view' },
    grant(2, 'bi:admin:manage'), { ...page(3, 'suggestion/manage'), type: 1, perm: 'suggestion:manage' }])
  expect(permissionIds([tree[top('使用度统计')]])).toEqual([1, 2])
  expect(permissionIds([tree[top('建议与反馈')]])).toEqual([3])
})
it('excludes retired and disabled grants but retains marketing positions', () => {
  const menus = [page(1, '/system/dept'), page(2, 'system/post'), grant(3, 'system:dept:query'),
    grant(4, 'system:post:add'), { ...grant(5, 'system:user:add'), status: 0 }, grant(6, 'crm:marketing:position:config')]
  expect(permissionIds(buildPermissionTree(menus))).toEqual([6])
  expect(normalizePermissionSelection(menus, [1, 2, 3, 4, 5, 6, 'nav:x', 999])).toEqual([6])
})
it('retains custom grants exactly once and searches the full ancestor context', () => {
  const tree = buildPermissionTree([grant(1, 'custom:resource:edit', '自定义功能-编辑'), grant(2, 'system:user:add', '用户-新增')])
  expect(permissionIds(tree)).toEqual([2, 1])
  expect(filterPermission('系统管理', flatten(tree).find(n => n.id === 2))).toBe(true)
  expect(filterPermission('自定义', tree[top('系统管理')])).toBe(true)
})
it('places legacy supplier URLs under the office supplier archive', () => {
  expect(permissionIds([buildPermissionTree([page(1, '/budget/supplier'), page(2, '/budget/supplier-contract')])[6]])).toEqual([1, 2])
})
it('flattens overview, property service and smart iot menus and organizes park operations', () => {
  const overview = menuTree.find(n => n.title === '项目概况')
  expect(overview.children.map(c => c.title)).toEqual(['项目管理', '建筑管理', '租控管理'])
  const propertyService = menuTree.find(n => n.title === '物业服务')
  expect(propertyService.children.map(c => c.title)).toEqual([
    '物业报修', '设备巡检', '安防巡更', '保洁检查', '绿化养护',
    '访客预约', '装修及动火'
  ])
  const smartIot = menuTree.find(n => n.title === '智慧物联')
  expect(smartIot.children.map(c => c.title)).toEqual(['预警事件', '智能安防', '门禁梯控', '智慧停车场', '智慧安消'])
  const ops = menuTree.find(n => n.title === '园区运营')
  expect(ops.children[0].title).toBe('办公管理')
  expect(ops.children[0].children.map(c => c.title)).toEqual(['员工管理', '供应商档案', '任务管理', '印章管理', '公文管理', '审批中心', '流程管理'])
  expect(ops.children[1].title).toBe('物资管理')
  expect(ops.children[1].icon).toBeTruthy()
  const leasing = menuTree.find(n => n.title === '招商租赁')
  const contractMenu = leasing.children.find(c => c.title === '合同')
  expect(contractMenu.children.map(c => c.title)).toEqual(['正式合同', '简易合同', '合同模板', '合同设置'])
  const feeMgmt = ops.children.find(c => c.title === '缴费管理')
  expect(feeMgmt).toBeTruthy()
  expect(feeMgmt.children.map(c => c.title)).toEqual(['合同基础台账', '保证金', '租金及物业费', '水电及垃圾费', '缴费汇总'])
  const tree = buildPermissionTree([
    page(10, '/property/meeting'), page(11, '/service/forum'), page(15, '/iot/device'), page(16, '/acc/access'),
    page(19, '/service/mall'), page(20, '/oa/notice'), page(21, '/oa/attendance'),
    grant(12, 'property:check:edit', '检查-编辑'),
    page(13, '/energy/rent'), page(14, '/energy/property'), page(17, '/energy/deposit'),
    page(22, '/oa/seal'),
    grant(18, 'iot:device:query', '设备-查询')
  ])
  expect(permissionIds(tree)).toEqual([12, 18, 22, 17, 13, 14])
  expect(permissionIds([tree[5]])).toEqual([18])
  expect(permissionIds([tree[6]])).toEqual([22, 17, 13, 14])
})
it('groups jibao, vending and yaoshi rental under the park ecosystem category', () => {
  const eco = menuTree.find(n => n.title === '园区生态')
  expect(eco.children.map(c => [c.title, c.path])).toEqual([
    ['集包管理', '/ops/jibao'], ['小卖部', '/app/vending'], ['曜石租赁', '/ops/yaoshi']
  ])
  expect(menuTree.find(n => n.title === '园区运营').children.some(c => c.path === '/ops/jibao')).toBe(false)
  const tree = buildPermissionTree([page(1, '/ops/jibao'), grant(4, 'vending:query', '自动售货机-查询')])
  expect(permissionIds([tree[top('园区生态')]])).toEqual([1, 4])
})
it('files the jibao account grant under user management, apart from system:user actions', () => {
  expect(JSON.stringify(menuTree)).not.toMatch(/ops\/jibao-account/)
  const tree = buildPermissionTree([page(1, '/system/user'), grant(2, 'system:user:add', '用户-新增'),
    { ...grant(3, 'ops:jibao-account:manage', '集包账号-新建编辑'), parentId: 99 }])
  const user = tree[top('系统管理')].children.find(n => n.name === '用户管理')
  expect(user.children.map(n => [n.id, n.name])).toEqual([[1, '页面访问'], [2, '用户-新增'], [3, '集包账号-新建编辑']])
  expect(permissionIds([tree[top('园区生态')]])).toEqual([])
})
