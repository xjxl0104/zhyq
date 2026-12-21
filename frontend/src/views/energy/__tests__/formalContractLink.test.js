import { describe, it, expect } from 'vitest'
import {
  buildAutoFillPatch,
  filterFormalTenantOptions,
  formatFormalOptionLabel,
  matchBestPropertyContract
} from '../formalContractLink'

describe('formalContractLink', () => {
  const yunshan = {
    tenantId: 2,
    tenantName: '广东云山供应链科技有限公司',
    creditCode: '91440101MA59CKWN6A',
    regAddress: '广州市花都区新华街南北商贸城自编 02 房',
    contact: '姚总',
    phone: '13825291565',
    leaseContracts: [
      { id: 101, code: 'GZCJ-(DI PARK)-20260519-001-补01', leaseScope: 'DI PARK数智云仓产业园第二层', rentArea: 13500, startDate: '2026-06-01', endDate: '2041-05-31', rentPrice: 19, deposit: 513000, increaseRate: 8 },
      { id: 102, code: 'GZCJ-(DI PARK)-20260701-004', leaseScope: 'DI PARK数智云仓产业园首层B区', rentArea: 3600, startDate: '2026-08-08', endDate: '2041-08-07', rentPrice: 28.56, deposit: 205600, increaseRate: 8 }
    ],
    propertyContracts: [
      { id: 201, code: 'WYFW-(DI PARK)-20260519-001-补01', leaseScope: 'DI PARK数智云仓产业园第二层', rentArea: 13500, startDate: '2026-06-01', endDate: '2041-05-31', propertyPrice: 2, deposit: 54000, increaseRate: 8 },
      { id: 202, code: 'WYFW-(DI PARK)-20260701-004', leaseScope: 'DI PARK数智云仓产业园首层B区', rentArea: 3600, startDate: '2026-08-08', endDate: '2041-08-07', propertyPrice: 2, deposit: 14400, increaseRate: 8 }
    ]
  }

  it('filters tenants by name, creditCode, contract code, and scope', () => {
    expect(filterFormalTenantOptions([yunshan], '云山')).toHaveLength(1)
    expect(filterFormalTenantOptions([yunshan], 'MA59CKWN6A')).toHaveLength(1)
    expect(filterFormalTenantOptions([yunshan], 'WYFW-(DI PARK)-20260701-004')).toHaveLength(1)
    expect(filterFormalTenantOptions([yunshan], '首层B区')).toHaveLength(1)
    expect(filterFormalTenantOptions([yunshan], '不存在企业')).toHaveLength(0)
  })

  it('matches the corresponding property contract for a multi-contract tenant', () => {
    const matched = matchBestPropertyContract(yunshan.leaseContracts[1], yunshan.propertyContracts)
    expect(matched?.id).toBe(202)
  })

  it('auto-fills lease + property fields and invoice basics without overwriting existing invoice fields', () => {
    const patch = buildAutoFillPatch(yunshan, yunshan.leaseContracts[1], yunshan.propertyContracts[1], {
      invoicePhone: '020-88888888'
    })
    expect(patch.tenantRefId).toBe(2)
    expect(patch.bizContractId).toBe(102)
    expect(patch.propertyBizContractId).toBe(202)
    expect(patch.unitName).toBe('DI PARK数智云仓产业园首层B区')
    expect(patch.leaseArea).toBe(3600)
    expect(patch.rentUnitPrice).toBe(28.56)
    expect(patch.propertyUnitPrice).toBe(2)
    expect(patch.escalationRate).toBe(0.08)
    expect(patch.rentDeposit).toBe(205600)
    expect(patch.propertyDeposit).toBe(14400)
    expect(patch.agreementNo).toBe('GZCJ-(DI PARK)-20260701-004 / WYFW-(DI PARK)-20260701-004')
    expect(patch.invoiceTitle).toBe('广东云山供应链科技有限公司')
    expect(patch.invoiceTaxNo).toBe('91440101MA59CKWN6A')
    expect(patch.invoicePhone).toBeUndefined() // preserved manually entered phone
    expect(formatFormalOptionLabel(yunshan.propertyContracts[1], true)).toContain('2元/㎡')
  })
})
