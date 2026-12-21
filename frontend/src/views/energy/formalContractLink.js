/**
 * 缴费管理「合同基础台账」关联「正式合同模块（租赁合同 + 物业合同）」智能匹配与自动回填工具。
 * 仅在用户新增/编辑计费合同时做表单辅助回填，绝不主动改动既有缴费数据。
 */

function normText(s) {
  return String(s || '').replace(/[（()）\s]/g, '').toLowerCase()
}

export function filterFormalTenantOptions(options, query) {
  const kw = String(query || '').trim().toLowerCase()
  if (!kw) return options || []
  return (options || []).filter((opt) => {
    if (String(opt.tenantName || '').toLowerCase().includes(kw)) return true
    if (String(opt.creditCode || '').toLowerCase().includes(kw)) return true
    if (String(opt.contact || '').toLowerCase().includes(kw)) return true
    const allContracts = [...(opt.leaseContracts || []), ...(opt.propertyContracts || [])]
    return allContracts.some((c) =>
      String(c.code || '').toLowerCase().includes(kw)
      || String(c.leaseScope || '').toLowerCase().includes(kw)
    )
  })
}

export function formatFormalOptionLabel(c, isProperty = false) {
  if (!c) return ''
  const parts = [c.code || `#${c.id}`]
  if (c.leaseScope) parts.push(c.leaseScope)
  if (Number(c.rentArea) > 0) parts.push(`${Number(c.rentArea)}㎡`)
  const price = isProperty ? Number(c.propertyPrice || 0) : Number(c.rentPrice || 0)
  if (price > 0) parts.push(`${price}元/㎡`)
  return parts.join(' · ')
}

/** 根据选中的租赁合同，智能匹配该租户名下最对应的物业合同（同区域 / 同面积 / 同起租日） */
export function matchBestPropertyContract(leaseContract, propertyContracts) {
  const list = propertyContracts || []
  if (!list.length) return null
  if (list.length === 1) return list[0]
  if (!leaseContract) return list[0]

  const targetScope = normText(leaseContract.leaseScope)
  const targetArea = Number(leaseContract.rentArea || 0)
  const targetStart = String(leaseContract.startDate || '')
  let best = null
  let bestScore = -1

  for (const pc of list) {
    let score = 0
    const pScope = normText(pc.leaseScope)
    if (targetScope && pScope) {
      if (targetScope === pScope) score += 10
      else if (targetScope.includes(pScope) || pScope.includes(targetScope)) score += 6
    }
    const pArea = Number(pc.rentArea || 0)
    if (targetArea > 0 && pArea > 0 && Math.abs(targetArea - pArea) < 1) score += 5
    if (targetStart && String(pc.startDate || '') === targetStart) score += 4
    // 若租赁编号与物业编号除前缀外尾号一致（如 GZCJ-...-003 与 WYFW-...-003）直接强匹配
    const lTail = String(leaseContract.code || '').replace(/^[A-Za-z]+/, '')
    const pTail = String(pc.code || '').replace(/^[A-Za-z]+/, '')
    if (lTail && pTail && lTail === pTail) score += 12

    if (score > bestScore) {
      bestScore = score
      best = pc
    }
  }
  return best || list[0]
}

/** 根据选中的租户 + 租赁合同 + 物业合同，组装应自动回填的计费台账字段 */
export function buildAutoFillPatch(tenantGroup, leaseContract, propertyContract, currentForm = {}) {
  const patch = {}
  if (tenantGroup) {
    patch.tenantRefId = tenantGroup.tenantId ?? null
    patch.tenantName = tenantGroup.tenantName || currentForm.tenantName || ''
  }

  const primary = leaseContract || propertyContract
  patch.bizContractId = leaseContract?.id ?? null
  patch.propertyBizContractId = propertyContract?.id ?? null

  if (primary) {
    if (primary.leaseScope) patch.unitName = primary.leaseScope
    if (Number(primary.rentArea) > 0) patch.leaseArea = Number(primary.rentArea)
    if (primary.startDate) patch.startDate = primary.startDate
    if (primary.endDate) patch.endDate = primary.endDate
  }

  if (leaseContract) {
    if (Number(leaseContract.rentPrice) > 0) {
      patch.rentUnitPrice = Number(leaseContract.rentPrice)
    }
    if (leaseContract.deposit != null && Number(leaseContract.deposit) > 0) {
      patch.rentDeposit = Number(leaseContract.deposit)
    }
    if (Number(leaseContract.increaseRate) > 0) {
      patch.escalationRate = Number((Number(leaseContract.increaseRate) / 100).toFixed(4))
    }
  }

  if (propertyContract) {
    if (Number(propertyContract.propertyPrice) > 0) {
      patch.propertyUnitPrice = Number(propertyContract.propertyPrice)
    }
    if (propertyContract.deposit != null && Number(propertyContract.deposit) >= 0) {
      patch.propertyDeposit = Number(propertyContract.deposit)
    }
    if (!patch.escalationRate && Number(propertyContract.increaseRate) > 0) {
      patch.escalationRate = Number((Number(propertyContract.increaseRate) / 100).toFixed(4))
    }
  } else if (leaseContract && Number(leaseContract.propertyPrice) > 0) {
    patch.propertyUnitPrice = Number(leaseContract.propertyPrice)
  }

  const codes = [leaseContract?.code, propertyContract?.code].filter(Boolean)
  if (codes.length) {
    patch.agreementNo = codes.join(' / ')
  }

  // 开票基础信息（仅在当前为空时补填，不覆盖人工修改）
  if (tenantGroup) {
    if (!currentForm.invoiceTitle && tenantGroup.tenantName) patch.invoiceTitle = tenantGroup.tenantName
    if (!currentForm.invoiceTaxNo && tenantGroup.creditCode) patch.invoiceTaxNo = tenantGroup.creditCode
    if (!currentForm.invoiceAddress && tenantGroup.regAddress) patch.invoiceAddress = tenantGroup.regAddress
    if (!currentForm.invoicePhone && tenantGroup.phone) patch.invoicePhone = tenantGroup.phone
  }

  return patch
}
