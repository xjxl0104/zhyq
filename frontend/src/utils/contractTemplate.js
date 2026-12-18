export const DEFAULT_LESSOR = '广州市昌记供应链有限公司'
export const DEFAULT_ADDRESS_PREFIX = '广州市花都区炭步镇茶塘路5号'
export const DEFAULT_USAGE = '仓配'
export const RENT_TABLE_TOKEN = '[[租金表]]'
export const SIGNATURE_BLOCK_TOKEN = '[[签章区]]'
export const LESSEE_PERSONAL = 'PERSONAL'
export const LESSEE_COMPANY = 'COMPANY'

export const STANDARD_LEASE_TEMPLATE = [
  '租赁合同',
  '第一条  合同当事人',
  '出租人（甲方）：{{lessorName}}',
  '承租人（乙方）：{{lesseeName}}',
  '根据国家、省、市有关法律、法规及有关规定，甲乙双方本着平等、自愿的原则，经协商一致订立本合同，并共同遵守。',
  '第二条  甲方同意将坐落于{{propertyAddress}}的房地产（房地产权证号码{{propertyCertNo}}）出租给乙方作{{usagePurpose}}用途使用，建筑（或使用）面积{{rentArea}}平方米。该房屋产权清晰、无权属纠纷、符合消防与安全标准，可合法用于{{usagePurpose}}用途。',
  '第三条  甲乙双方协定的租赁期限、租金情况如下：',
  RENT_TABLE_TOKEN,
  '注：1、期限超过20年的，超过部分无效。',
  '2、上述租金金额含物业管理费。',
  '租金按月结算。乙方应于本合同签订之日内向甲方支付首月（当月）租金，此后每月30日前支付下一个月租金，均以转账方式支付给甲方。甲方应提供合法有效的收款账户与发票。',
  '第四条  乙方向甲方交纳（人民币）{{deposit}}元保证金，甲方应在租赁期满或解除合同之日将保证金无息全额退回乙方（退回乙方、抵偿租金）。',
  '第五条  双方的主要职责：',
  '1．甲乙双方应当履行《中华人民共和国民法典》、《广东省城镇房屋租赁条例》、《广州市房屋租赁管理规定》等有关法律法规的规定和义务。',
  '2．甲乙双方应当协助、配合有关部门做好房屋租赁、房屋安全、消防安全、治安、计划生育及生产销售假冒伪劣商品的查处工作。',
  '第六条  甲方的权利和义务：',
  '1．依照合同约定将房屋及设备交付乙方使用。',
  '2．甲方应负的修缮责任：负责房屋主体结构、外墙、屋顶、水电主线路、消防设施的维修与保养，确保房屋可正常安全使用。',
  '3．租赁期间转让该房屋时，须提前 3 个月（不少于3个月）书面通知乙方；乙方在同等条件下享有优先购买权。抵押该房屋须提前 30 日书面通知乙方，不得影响乙方正常使用。',
  '4．发现乙方擅自改变房屋结构、用途致使租赁物受到损失的，或者乙方未按本合同约定的时间足额支付租金的，甲方可解除合同并收回房屋。甲方解除合同的，乙方应立即腾退房屋，并结清租金、水电费及违约金。',
  '第七条  乙方的权利和义务：',
  '1．按本合同约定的时间足额交纳租金及水电费，不得以任何理由拖延、暂缓或拒付。',
  '2．乙方应负的修缮责任：负责自身使用造成的损坏、内部小件维修、自用设备维护，不承担主体结构与固有设施老化维修。',
  '3．租赁期届满，应将原承租房屋交回甲方；如需继续承租房屋，应提前 30 日与甲方协商，双方另行签订合同。',
  '4．乙方不得因甲方的维修事项或其他任何原因暂缓、拖欠或抵扣租金；乙方认为甲方未履行维修义务的，应书面通知甲方，不影响其按期足额支付租金的义务。',
  '第八条  其他约定：',
  '1．逾期付款违约金：乙方逾期支付租金的，每逾期一日，按逾期未付金额的0.05%向甲方支付违约金，不设宽限期。乙方未按本合同约定的时间支付租金的，甲方有权解除合同，违约金不影响甲方解除合同的权利。',
  '2．水电费：租赁期内的水费、电费由乙方承担，按各自独立计量表读数据实结算，乙方应按甲方通知的时间支付。',
  '3．禁止转租：乙方不得将房屋或其任何部分转租、分租或出借给第三方使用，不得以其他任何方式交由第三方占有使用。乙方违反的，甲方有权解除合同并收回房屋，乙方应赔偿由此给甲方造成的损失。',
  '第九条  甲乙任何一方未能履行本合同条款或者违反有关法律、法规，经催告后在合理期限内仍未履行的，造成的损失由责任方承担。',
  '第十条  在租赁期内，如遇不可抗力，致使合同无法履行时，甲乙双方应按有关法律规定及时协商处理。',
  '第十一条  本合同一式{{copies}}份，甲乙双方各持一份，具有同等法律效力。',
  '第十二条  本合同在履行中如发生争议，双方应协商解决，协商不成时，依法向租赁物业所在地广州市花都区人民法院起诉，或向{{arbitrationCommission}}仲裁委员会申请仲裁。',
  '第十三条  本合同自双方签字之日起生效。',
  '',
  SIGNATURE_BLOCK_TOKEN
].join('\n')

export const CONTRACT_PLACEHOLDERS = [
  { key: 'lessorName', label: '出租人(甲方)', sample: DEFAULT_LESSOR, group: '当事人' },
  { key: 'lesseeName', label: '承租人(乙方)', sample: '沈镇湖', group: '当事人' },
  { key: 'propertyAddress', label: '房屋坐落全称', sample: '广州市花都区炭步镇茶塘路5号一楼自编号112房', group: '房屋信息' },
  { key: 'floorCn', label: '中文楼层', sample: '一楼', group: '房屋信息' },
  { key: 'roomCode', label: '自编号房号', sample: '112', group: '房屋信息' },
  { key: 'propertyCertNo', label: '房地产权证号', sample: '/', group: '房屋信息' },
  { key: 'usagePurpose', label: '租赁用途', sample: DEFAULT_USAGE, group: '房屋信息' },
  { key: 'rentArea', label: '建筑面积(㎡)', sample: '50', group: '房屋信息' },
  { key: 'leasePeriod', label: '租赁期限', sample: '2026年12月18日至 2027年11月17日', group: '期限与租金' },
  { key: 'startDateCn', label: '起始日期', sample: '2026年12月18日', group: '期限与租金' },
  { key: 'endDateCn', label: '到期日期', sample: '2027年11月17日', group: '期限与租金' },
  { key: 'monthlyRent', label: '月租(小写)', sample: '2000', group: '期限与租金' },
  { key: 'monthlyRentUpper', label: '月租(大写)', sample: '贰仟元整', group: '期限与租金' },
  { key: 'deposit', label: '保证金(元)', sample: '/', group: '期限与租金' },
  { key: 'copies', label: '合同一式份数', sample: '2', group: '签署条款' },
  { key: 'arbitrationCommission', label: '仲裁委员会', sample: '/', group: '签署条款' },
  { key: 'contractNo', label: '合同编号', sample: 'JY-2026-112', group: '签署条款' },
  { key: 'lessorLegalRep', label: '甲方法定代表人', sample: '', group: '签章信息' },
  { key: 'lessorPhone', label: '甲方联系电话', sample: '', group: '签章信息' },
  { key: 'creditCode', label: '乙方信用代码', sample: '', group: '签章信息' },
  { key: 'contactName', label: '乙方姓名/法人', sample: '', group: '签章信息' },
  { key: 'idCardNo', label: '乙方身份证号', sample: '', group: '签章信息' },
  { key: 'contactPhone', label: '乙方联系电话', sample: '', group: '签章信息' },
  { key: 'signDateCn', label: '签订日期', sample: '    年    月    日', group: '签章信息' }
]

const CN_DIGITS = ['零', '壹', '贰', '叁', '肆', '伍', '陆', '柒', '捌', '玖']
const CN_RADICES = ['', '拾', '佰', '仟']
const CN_BIG_RADICES = ['', '万', '亿', '兆']
const FLOOR_CN = ['', '一', '二', '三', '四', '五', '六', '七', '八', '九']
const NO_UNDERLINE_KEYS = new Set(['signDateCn', 'lessorLegalRep', 'lessorPhone', 'contactName', 'idCardNo', 'contactPhone', 'creditCode'])
const PLACEHOLDER_REGEX = /\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g
const ARTICLE_HEAD_REGEX = /^(第[一二三四五六七八九十百]+条)(\s*)(.*)$/

export function inferLesseeType(name = '', creditCode = '') {
  if (String(creditCode || '').trim()) return LESSEE_COMPANY
  const n = String(name || '').trim()
  if (/公司|企业|商行|中心|经营部|工作室|事务所|厂$/.test(n)) {
    return LESSEE_COMPANY
  }
  return LESSEE_PERSONAL
}

export function toChineseFloor(floorNo) {
  const n = Number(floorNo)
  if (!Number.isFinite(n) || n <= 0) return '一楼'
  if (n < 10) return `${FLOOR_CN[n]}楼`
  if (n === 10) return '十楼'
  if (n < 20) return `十${FLOOR_CN[n - 10]}楼`
  if (n < 100) {
    const tens = Math.floor(n / 10)
    const ones = n % 10
    return `${FLOOR_CN[tens]}十${ones === 0 ? '' : FLOOR_CN[ones]}楼`
  }
  return `${n}楼`
}

export function buildPropertyAddress(prefix, floorNo, roomCode) {
  const p = (prefix || '').trim() || DEFAULT_ADDRESS_PREFIX
  const fl = toChineseFloor(floorNo || 1)
  const rc = (roomCode || '').trim()
  if (!rc) return `${p}${fl}`
  return `${p}${fl}自编号${rc}房`
}

export function formatDateCn(dateStr) {
  if (!dateStr) return ''
  const m = String(dateStr).trim().match(/^(\d{4})-(\d{1,2})-(\d{1,2})/)
  if (!m) return String(dateStr).trim()
  return `${Number(m[1])}年${Number(m[2])}月${Number(m[3])}日`
}

export function computeEndDate(startDateStr, months) {
  if (!startDateStr || !months) return ''
  const m = String(startDateStr).match(/^(\d{4})-(\d{1,2})-(\d{1,2})/)
  if (!m) return ''
  const y = Number(m[1])
  const mo = Number(m[2]) - 1
  const d = Number(m[3])
  const target = new Date(y, mo + Number(months), d)
  target.setDate(target.getDate() - 1)
  const pad = (v) => String(v).padStart(2, '0')
  return `${target.getFullYear()}-${pad(target.getMonth() + 1)}-${pad(target.getDate())}`
}

export function formatCleanNumber(val) {
  if (val === null || val === undefined || val === '') return ''
  const num = Number(val)
  if (!Number.isFinite(num) || num <= 0) return ''
  return String(Number(num.toFixed(2)))
}

export function toChineseMoney(amount) {
  const num = Number(amount)
  if (!Number.isFinite(num) || num <= 0) return ''
  const fenTotal = Math.round(num * 100)
  if (fenTotal === 0) return '零元整'

  const integerPart = Math.floor(fenTotal / 100)
  const jiao = Math.floor((fenTotal % 100) / 10)
  const fen = fenTotal % 10

  let out = ''
  if (integerPart > 0) {
    const s = String(integerPart)
    const len = s.length
    let zeroCount = 0
    for (let i = 0; i < len; i++) {
      const digit = Number(s[i])
      const pos = len - 1 - i
      const sectionIdx = Math.floor(pos / 4)
      const unitIdx = pos % 4
      if (digit === 0) {
        zeroCount++
      } else {
        if (zeroCount > 0 && out.length > 0) out += '零'
        zeroCount = 0
        out += CN_DIGITS[digit] + CN_RADICES[unitIdx]
      }
      if (unitIdx === 0 && sectionIdx > 0 && zeroCount < 4) {
        out += CN_BIG_RADICES[sectionIdx]
        zeroCount = 0
      }
    }
    out += '元'
  }
  if (jiao === 0 && fen === 0) {
    out += '整'
  } else {
    if (jiao === 0 && integerPart > 0) out += '零'
    if (jiao > 0) out += `${CN_DIGITS[jiao]}角`
    if (fen > 0) out += `${CN_DIGITS[fen]}分`
  }
  return out
}

export function buildSampleVars(tpl = null, lesseeType = LESSEE_PERSONAL) {
  const lessor = (tpl?.defaultLessor || '').trim() || DEFAULT_LESSOR
  const prefix = (tpl?.defaultAddressPrefix || '').trim() || DEFAULT_ADDRESS_PREFIX
  const usage = (tpl?.defaultUsage || '').trim() || DEFAULT_USAGE
  const isCompany = lesseeType === LESSEE_COMPANY
  return {
    lessorName: lessor,
    lesseeName: isCompany ? '广州浩嘉网络科技有限公司' : '沈镇湖',
    lesseeType: isCompany ? LESSEE_COMPANY : LESSEE_PERSONAL,
    floorNo: '1',
    floorCn: '一楼',
    roomCode: '112',
    propertyAddress: buildPropertyAddress(prefix, 1, '112'),
    propertyCertNo: '/',
    usagePurpose: usage,
    rentArea: '50',
    startDateCn: '2026年12月18日',
    endDateCn: '2027年11月17日',
    leasePeriod: '2026年12月18日至 2027年11月17日',
    monthlyRent: '2000',
    monthlyRentUpper: '贰仟元整',
    deposit: '/',
    copies: '2',
    arbitrationCommission: '/',
    contractNo: 'JY-2026-112',
    lessorLegalRep: '',
    lessorPhone: '',
    creditCode: isCompany ? '91440114MA5D000001' : '',
    contactName: isCompany ? '张明' : '',
    idCardNo: isCompany ? '' : '44011419900101001X',
    contactPhone: '13800138000',
    signDateCn: '    年    月    日'
  }
}

export function buildSimpleContractVars(form = {}, tpl = null) {
  const lessor = (form.lessorName || '').trim() || (tpl?.defaultLessor || '').trim() || DEFAULT_LESSOR
  const prefix = (tpl?.defaultAddressPrefix || '').trim() || DEFAULT_ADDRESS_PREFIX
  const usage = (form.usagePurpose || '').trim() || (tpl?.defaultUsage || '').trim() || DEFAULT_USAGE
  const floorNo = Number(form.floorNo || 1)
  const roomCode = (form.roomCode || '').trim()
  const address = (form.regAddress || '').trim() || buildPropertyAddress(prefix, floorNo, roomCode)

  const startCn = formatDateCn(form.startDate)
  const endCn = formatDateCn(form.endDate)
  const leasePeriod = (startCn || endCn)
    ? `${startCn || '____年__月__日'}至 ${endCn || '____年__月__日'}`
    : ''

  const rentNum = Number(form.monthlyRent || 0) > 0 ? Number(form.monthlyRent) : Number(form.annualFee || 0)
  const rentLower = formatCleanNumber(rentNum)
  const rentUpper = (form.monthlyRentUpper || '').trim() || toChineseMoney(rentNum)
  const deposit = Number(form.deposit || 0) > 0 ? formatCleanNumber(form.deposit) : '/'
  const lesseeType = form.lesseeType
    ? (String(form.lesseeType).toUpperCase() === LESSEE_COMPANY ? LESSEE_COMPANY : LESSEE_PERSONAL)
    : inferLesseeType(form.companyName, form.creditCode)

  return {
    lessorName: lessor,
    lesseeName: (form.companyName || '').trim(),
    lesseeType,
    floorNo: String(floorNo),
    floorCn: toChineseFloor(floorNo),
    roomCode,
    propertyAddress: address,
    propertyCertNo: (form.propertyCertNo || '').trim() || '/',
    usagePurpose: usage,
    rentArea: formatCleanNumber(form.rentArea),
    startDateCn: startCn,
    endDateCn: endCn,
    leasePeriod,
    monthlyRent: rentLower,
    monthlyRentUpper: rentUpper,
    deposit,
    copies: String(Number(form.copies) > 0 ? Number(form.copies) : 2),
    arbitrationCommission: '/',
    contractNo: (form.contractNo || '').trim(),
    lessorLegalRep: (form.lessorLegalRep || '').trim(),
    lessorPhone: (form.lessorPhone || '').trim(),
    creditCode: (form.creditCode || '').trim(),
    contactName: (form.contactName || '').trim(),
    idCardNo: (form.idCardNo || '').trim(),
    contactPhone: (form.contactPhone || '').trim(),
    signDateCn: form.signDate ? formatDateCn(form.signDate) : '    年    月    日'
  }
}

export function buildFormalContractVars(form = {}, tenantName = '', tpl = null) {
  const lessor = (form.lessorName || '').trim() || (tpl?.defaultLessor || '').trim() || DEFAULT_LESSOR
  const usage = (form.usagePurpose || '').trim() || (tpl?.defaultUsage || '').trim() || DEFAULT_USAGE
  const startCn = formatDateCn(form.startDate)
  const endCn = formatDateCn(form.endDate)
  const leasePeriod = (startCn || endCn)
    ? `${startCn || '____年__月__日'}至 ${endCn || '____年__月__日'}`
    : ''
  const price = Number(form.rentPrice || 0)
  const area = Number(form.rentArea || 0)
  const monthlyRent = Number(form.chargeMode) === 2 ? price : (price > 0 && area > 0 ? Number((price * area).toFixed(2)) : 0)
  const deposit = Number(form.deposit || 0) > 0 ? formatCleanNumber(form.deposit) : '/'
  const finalTenant = (tenantName || form.tenantName || '').trim()

  return {
    lessorName: lessor,
    lesseeName: finalTenant,
    lesseeType: form.lesseeType || inferLesseeType(finalTenant, form.creditCode),
    floorNo: '',
    floorCn: '',
    roomCode: (form.leaseScope || '').trim(),
    propertyAddress: (form.leaseScope || '').trim(),
    propertyCertNo: (form.propertyCertNo || '').trim() || '/',
    usagePurpose: usage,
    rentArea: formatCleanNumber(area),
    startDateCn: startCn,
    endDateCn: endCn,
    leasePeriod,
    monthlyRent: formatCleanNumber(monthlyRent),
    monthlyRentUpper: toChineseMoney(monthlyRent),
    deposit,
    copies: '2',
    arbitrationCommission: '/',
    contractNo: (form.code || '').trim(),
    lessorLegalRep: '',
    lessorPhone: '',
    creditCode: (form.creditCode || '').trim(),
    contactName: (form.contactName || '').trim(),
    idCardNo: (form.idCardNo || '').trim(),
    contactPhone: (form.contactPhone || '').trim(),
    signDateCn: form.signDate ? formatDateCn(form.signDate) : '    年    月    日'
  }
}

export function renderTemplatePlain(templateContent, vars = {}) {
  const src = (templateContent || '').trim() ? templateContent : STANDARD_LEASE_TEMPLATE
  return src.replace(PLACEHOLDER_REGEX, (_, key) => (vars[key] ?? ''))
}

function splitLineSegments(text, vars) {
  const segments = []
  let cursor = 0
  let match
  PLACEHOLDER_REGEX.lastIndex = 0
  while ((match = PLACEHOLDER_REGEX.exec(text)) !== null) {
    if (match.index > cursor) {
      segments.push({ text: text.slice(cursor, match.index), isVar: false })
    }
    const key = match[1]
    const val = vars[key] ?? ''
    const underline = !NO_UNDERLINE_KEYS.has(key)
    segments.push({
      key,
      text: val,
      isVar: true,
      underline,
      empty: !String(val).trim()
    })
    cursor = match.index + match[0].length
  }
  if (cursor < text.length) {
    segments.push({ text: text.slice(cursor), isVar: false })
  }
  return segments
}

export function buildSignatureBlockData(vars = {}) {
  const isCompany = String(vars.lesseeType || LESSEE_PERSONAL).toUpperCase() === LESSEE_COMPANY
  const dateText = vars.signDateCn || '    年    月    日'
  const left = [
    { label: '甲方（签章）：', value: vars.lessorName || '', isPrimary: true },
    { label: '法定代表人：', value: vars.lessorLegalRep || '' },
    { label: '联系电话：', value: vars.lessorPhone || '' },
    { label: '日期：', value: dateText, isDate: true }
  ]
  const right = isCompany
    ? [
        { label: '乙方（公司名称）：', value: vars.lesseeName || '', isPrimary: true },
        { label: '统一社会信用代码：', value: vars.creditCode || '' },
        { label: '法定代表人：', value: vars.contactName || '' },
        { label: '联系电话：', value: vars.contactPhone || '' },
        { label: '日期：', value: dateText, isDate: true }
      ]
    : [
        { label: '乙方（姓名）：', value: vars.lesseeName || '', isPrimary: true },
        { label: '身份证号：', value: vars.idCardNo || '' },
        { label: '联系电话：', value: vars.contactPhone || '' },
        { label: '日期：', value: dateText, isDate: true }
      ]
  return { isCompany, left, right }
}

export function parseContractBlocks(sourceText, vars = {}) {
  const src = (sourceText || '').trim() ? sourceText : STANDARD_LEASE_TEMPLATE
  const lines = src.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n')
  const blocks = []
  let titleDone = false

  for (const rawLine of lines) {
    const trimmed = rawLine.trim()
    if (trimmed === RENT_TABLE_TOKEN) {
      blocks.push({
        type: 'rentTable',
        leasePeriod: vars.leasePeriod || '',
        monthlyRent: vars.monthlyRent || '',
        monthlyRentUpper: vars.monthlyRentUpper || ''
      })
      continue
    }
    if (trimmed === SIGNATURE_BLOCK_TOKEN) {
      blocks.push({
        type: 'signatureBlock',
        ...buildSignatureBlockData(vars)
      })
      continue
    }
    if (!titleDone && trimmed) {
      titleDone = true
      blocks.push({
        type: 'title',
        text: trimmed.replace(PLACEHOLDER_REGEX, (_, k) => (vars[k] ?? ''))
      })
      continue
    }
    if (!trimmed) {
      blocks.push({ type: 'spacer' })
      continue
    }
    const art = trimmed.match(ARTICLE_HEAD_REGEX)
    if (art) {
      blocks.push({
        type: 'article',
        head: art[1],
        segments: splitLineSegments((art[2] || '  ') + (art[3] || ''), vars)
      })
    } else if (/^(出租人（甲方）|承租人（乙方）)/.test(trimmed)) {
      blocks.push({
        type: 'party',
        segments: splitLineSegments(trimmed, vars)
      })
    } else {
      blocks.push({
        type: 'paragraph',
        segments: splitLineSegments(trimmed, vars)
      })
    }
  }
  return blocks
}

export function downloadBlobResponse(resp, fallbackName = '租赁合同.docx') {
  const blob = resp instanceof Blob ? resp : resp?.data
  if (!blob) return
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fallbackName.endsWith('.docx') ? fallbackName : `${fallbackName}.docx`
  document.body.appendChild(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
