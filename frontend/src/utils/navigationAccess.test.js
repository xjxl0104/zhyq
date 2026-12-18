import { describe, expect, it } from 'vitest'
import { allowedNavigationPaths, canAccessNavigation, firstNavigationPath, navigationGroup, visibleNavigation } from './navigationAccess'

describe('navigation access', () => {
  it('shows only property repair for a repair-only role and preserves section 05', () => {
    const grants = [
      { id: 61, parentId: 60, name: '物业报修', type: 2, path: '/property/workorder', status: 1 },
      { id: 601, parentId: 61, name: '工单查询', type: 3, perm: 'property:workorder:query', status: 1 }
    ]
    const paths = allowedNavigationPaths(grants)
    const navigation = visibleNavigation(paths)
    expect([...paths].sort()).toEqual(['/property/workorder', '/suggestion/mine'])
    expect(navigation.map(item => [item.title, item.topIndex])).toEqual([
      ['物业服务', 4], ['建议与反馈', 10]
    ])
    expect(canAccessNavigation('/system/user', paths)).toBe(false)
    expect(canAccessNavigation('/finance/bill', paths)).toBe(false)
    expect(firstNavigationPath(paths)).toBe('/property/workorder')
  })

  it('shows a jibao-only account just the park ecosystem jibao entry', () => {
    const paths = allowedNavigationPaths([
      { id: 508, parentId: 100, name: '集包管理', type: 2, path: '/ops/jibao', status: 1 }
    ])
    expect(visibleNavigation(paths).map(item => [item.title, item.children.map(c => c.path)])).toEqual([
      ['园区生态', ['/ops/jibao']], ['建议与反馈', ['/suggestion/mine']]
    ])
    expect(canAccessNavigation('/ops/jibao-account', paths)).toBe(false)
  })

  it('shows a jibao-account manager (like linzong) only user management, never role management', () => {
    const paths = allowedNavigationPaths([
      { id: 508, parentId: 100, name: '集包管理', type: 2, path: '/ops/jibao', status: 1 },
      { id: 900, parentId: 131, name: '集包账号-新建编辑', type: 3, perm: 'ops:jibao-account:manage', status: 1 }
    ])
    expect(paths.has('/system/user')).toBe(true)
    expect(paths.has('/system/role')).toBe(false)
    const system = visibleNavigation(paths).find(item => item.title === '系统管理')
    expect(system.children.map(c => c.path)).toEqual(['/system/user'])
    expect(canAccessNavigation('/system/user', paths)).toBe(true)
  })

  it('drops user management again once the jibao account grant is disabled', () => {
    const paths = allowedNavigationPaths([
      { id: 900, name: '集包账号-新建编辑', type: 3, perm: 'ops:jibao-account:manage', status: 0 }
    ])
    expect(paths.has('/system/user')).toBe(false)
  })

  it('shows the vending shop entry to holders of vending grants', () => {
    const paths = allowedNavigationPaths([{ id: 281, name: '自动售货机-查询', type: 3, perm: 'vending:query', status: 1 }])
    expect(paths.has('/app/vending')).toBe(true)
    expect(paths.has('/app/center')).toBe(true)
  })

  it('maps shared action grants and never restores a disabled menu', () => {
    const paths = allowedNavigationPaths([
      { id: 1, name: '预算查询', type: 3, perm: 'budget:query', status: 1 },
      { id: 2, name: '系统用户', type: 2, path: '/system/user', status: 0 }
    ])
    expect(paths.has('/budget/annual')).toBe(true)
    expect(paths.has('/budget/monthly')).toBe(true)
    expect(paths.has('/system/user')).toBe(false)
  })

  it('inherits finance overview from existing report page access and puts it first', () => {
    const paths = allowedNavigationPaths([
      { id: 51, name: '财务报表', type: 2, path: 'finance/report', status: 1 }
    ])
    const finance = visibleNavigation(paths).find(item => item.title === '财务')
    expect(finance.children.map(item => [item.title, item.path])).toEqual([
      ['财务总览', '/finance/overview'], ['财务报表', '/finance/report']
    ])
    expect(canAccessNavigation('/finance/overview', paths)).toBe(true)
    expect(firstNavigationPath(paths)).toBe('/finance/overview')
  })

  it('shares report query access with overview without granting other finance pages', () => {
    const paths = allowedNavigationPaths([
      { id: 510, name: '财务报表-查询', type: 3, perm: 'finance:report:query', status: 1 }
    ])
    expect([...paths].sort()).toEqual(['/finance/overview', '/finance/report', '/suggestion/mine'])
    expect(canAccessNavigation('/finance/cashier', paths)).toBe(false)
    expect(canAccessNavigation('/finance/bill', paths)).toBe(false)
  })

  it('keeps overview hidden from unrelated finance grants and disabled report access', () => {
    const paths = allowedNavigationPaths([
      { id: 52, name: '财务报表', type: 2, path: '/finance/report', status: 0 },
      { id: 511, name: '财务报表-查询', type: 3, perm: 'finance:report:query', status: 0 },
      { id: 512, name: '账单-查询', type: 3, perm: 'finance:bill:query', status: 1 }
    ])
    expect(canAccessNavigation('/finance/bill', paths)).toBe(true)
    expect(canAccessNavigation('/finance/overview', paths)).toBe(false)
    expect(canAccessNavigation('/finance/report', paths)).toBe(false)
  })

  it('supports an explicitly granted overview page without adding report page access', () => {
    const paths = allowedNavigationPaths([
      { id: 513, name: '财务总览', type: 2, path: '/finance/overview', status: 1 }
    ])
    expect(canAccessNavigation('/finance/overview', paths)).toBe(true)
    expect(canAccessNavigation('/finance/report', paths)).toBe(false)
  })

  it('merges marketing pages into grouped sidebar entries with in-page tabs', () => {
    const marketing = visibleNavigation(new Set(), true).flatMap(top => top.children || []).find(item => item.title === '全民营销')
    expect(marketing.children.map(item => item.title)).toEqual(['看板', '伙伴', '客户', '云仓', '合同', '结算', '设置'])
    const settle = navigationGroup('/crm/marketing/withdrawal', [marketing])
    expect(settle.path).toBe('/crm/marketing/order')
    expect(settle.tabs.map(tab => tab.title)).toEqual(['核算订单', '伙伴绩效结算', '服务费账单', '云仓结算', '发放审核'])
    const setting = navigationGroup('/crm/marketing/setting', [marketing])
    expect(setting.tabs.map(tab => tab.title)).toEqual(['规则与字典', '审计日志'])
    expect(navigationGroup('/crm/lead', [marketing])).toBeNull()
  })

  it('points a merged entry at the first page the role may open', () => {
    const paths = new Set(['/crm/marketing/withdrawal', '/crm/marketing/bill'])
    const settle = navigationGroup('/crm/marketing/withdrawal', visibleNavigation(paths))
    expect(settle.path).toBe('/crm/marketing/bill')
    expect(settle.tabs.map(tab => tab.path)).toEqual(['/crm/marketing/bill', '/crm/marketing/withdrawal'])
  })

  it('grants v3-dispatch and v3-direct-kpi tabs to non-admin marketing roles via existing dashboard/promoter grants', () => {
    const paths = allowedNavigationPaths([
      { id: 701, name: '营销看板', type: 2, path: '/crm/marketing/dashboard', status: 1 },
      { id: 702, name: '伙伴管理', type: 2, path: '/crm/marketing/promoter', status: 1 }
    ])
    expect(canAccessNavigation('/crm/marketing/v3-dispatch', paths)).toBe(true)
    expect(canAccessNavigation('/crm/marketing/v3-direct-kpi', paths)).toBe(true)
    expect(canAccessNavigation('/system/user', paths)).toBe(false)
  })
})
