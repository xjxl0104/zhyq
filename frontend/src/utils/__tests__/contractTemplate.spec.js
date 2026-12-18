import { describe, expect, it } from 'vitest'
import {
  RENT_TABLE_TOKEN,
  SIGNATURE_BLOCK_TOKEN,
  STANDARD_LEASE_TEMPLATE,
  buildPropertyAddress,
  buildSignatureBlockData,
  buildSimpleContractVars,
  computeEndDate,
  inferLesseeType,
  parseContractBlocks,
  renderTemplatePlain,
  toChineseFloor,
  toChineseMoney
} from '../contractTemplate'

describe('contractTemplate utils', () => {
  it('converts amounts to standard RMB uppercase', () => {
    expect(toChineseMoney(2000)).toBe('贰仟元整')
    expect(toChineseMoney(16000)).toBe('壹万陆仟元整')
    expect(toChineseMoney(10050)).toBe('壹万零伍拾元整')
    expect(toChineseMoney(2500.56)).toBe('贰仟伍佰元伍角陆分')
    expect(toChineseMoney(0)).toBe('')
  })

  it('builds Chinese floor and property address matching standard lease format', () => {
    expect(toChineseFloor(1)).toBe('一楼')
    expect(toChineseFloor(11)).toBe('十一楼')
    expect(buildPropertyAddress('广州市花都区炭步镇茶塘路5号', 1, '112'))
      .toBe('广州市花都区炭步镇茶塘路5号一楼自编号112房')
  })

  it('computes quick term end dates accurately', () => {
    expect(computeEndDate('2026-12-18', 11)).toBe('2027-11-17')
    expect(computeEndDate('2026-12-18', 12)).toBe('2027-12-17')
  })

  it('auto-fills simple contract fields into template body and parses rent table block', () => {
    const vars = buildSimpleContractVars({
      floorNo: 1,
      roomCode: '112',
      companyName: '沈镇湖',
      rentArea: 50,
      startDate: '2026-12-18',
      endDate: '2027-11-17',
      monthlyRent: 2000
    })
    expect(vars.propertyAddress).toBe('广州市花都区炭步镇茶塘路5号一楼自编号112房')
    expect(vars.leasePeriod).toBe('2026年12月18日至 2027年11月17日')
    expect(vars.monthlyRentUpper).toBe('贰仟元整')
    expect(vars.deposit).toBe('/')

    const plain = renderTemplatePlain(STANDARD_LEASE_TEMPLATE, vars)
    expect(plain).toContain('承租人（乙方）：沈镇湖')
    expect(plain).toContain('建筑（或使用）面积50平方米')
    expect(plain).toContain(RENT_TABLE_TOKEN)
    expect(plain).not.toContain('{{')

    const blocks = parseContractBlocks(STANDARD_LEASE_TEMPLATE, vars)
    expect(blocks[0]).toEqual({ type: 'title', text: '租赁合同' })
    const rentTable = blocks.find((b) => b.type === 'rentTable')
    expect(rentTable).toEqual({
      type: 'rentTable',
      leasePeriod: '2026年12月18日至 2027年11月17日',
      monthlyRent: '2000',
      monthlyRentUpper: '贰仟元整'
    })
    const sigBlock = blocks.find((b) => b.type === 'signatureBlock')
    expect(sigBlock.isCompany).toBe(false)
    expect(sigBlock.right.map((r) => r.label)).toEqual(['乙方（姓名）：', '身份证号：', '联系电话：', '日期：'])
    expect(plain).toContain(SIGNATURE_BLOCK_TOKEN)
  })

  it('switches signature block cleanly between personal and company lessees', () => {
    expect(inferLesseeType('沈镇湖')).toBe('PERSONAL')
    expect(inferLesseeType('广州浩嘉网络科技有限公司')).toBe('COMPANY')

    const companySig = buildSignatureBlockData({
      lesseeType: 'COMPANY',
      lessorName: '广州市昌记供应链有限公司',
      lesseeName: '广州浩嘉网络科技有限公司',
      creditCode: '91440114MA5D000001',
      contactName: '张三',
      contactPhone: '13800138000'
    })
    expect(companySig.isCompany).toBe(true)
    expect(companySig.right.map((r) => r.label)).toEqual([
      '乙方（公司名称）：',
      '统一社会信用代码：',
      '法定代表人：',
      '联系电话：',
      '日期：'
    ])
  })
})
