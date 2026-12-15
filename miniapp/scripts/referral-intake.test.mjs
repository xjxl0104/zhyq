import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { readFileSync } from 'node:fs'
import { newReferralForm, referralPayload, parseReferralToken, referralShare, requirementRows, newSubmissionId, ITEMS_PER_PARCEL_RANGES, itemsPerParcelLabel } from '../src/utils/referral-intake.mjs'
const TOKEN = '0123456789abcdef0123456789abcdef'
const form = () => ({ ...newReferralForm(), name: '测试客户' })
test('cloud referral sends normalized credit code and legacy or property forms can omit it', () => {
  assert.equal(referralPayload({ ...form(), creditCode: ' 91440101ma5abcdef1 ' }).creditCode, '91440101MA5ABCDEF1')
  assert.equal(referralPayload(form()).creditCode, undefined)
  assert.equal(referralPayload({ ...form(), serviceType: 4, creditCode: '91440101MA5ABCDEF1' }).creditCode, undefined)
  assert.throws(() => referralPayload({ ...form(), creditCode: '1' }), /统一社会信用代码/)
})
test('weight percentage precision matches backend before submitting', () => {
  const f = form()
  f.requirements.productWeights = [{ range: '0-0.3', percentage: '33.333' }, { range: '0.3-0.5', percentage: '66.667' }]
  assert.throws(() => referralPayload(f), /两位小数/)
  f.requirements.productWeights = [{ range: '0-0.3', percentage: '33.33' }, { range: '0.3-0.5', percentage: '66.67' }]
  assert.deepEqual(referralPayload(f).requirements.productWeights.map(x => x.percentage), [33.33, 66.67])
})
test('new fields are optional; invoice is not silently false', () => {
  const r = referralPayload(form())
  assert.equal(r.requirements.invoiceRequired, null)
  assert.deepEqual(r.requirements.productWeights, [])
  assert.deepEqual(r.requirements.productCategories, [])
  assert.equal(r.requirements.itemsPerParcelRange, '')
})
test('sales categories support multiple choices, validated other text, and historical counts stay separate', () => {
  const f = form()
  f.requirements.productCategories = ['食品饮料', '美妆护肤', '食品饮料', '其他']
  assert.throws(() => referralPayload(f), /其他销售品类/)
  f.requirements.productCategoryOther = ' 礼盒鲜花 '
  f.requirements.productCount = '10-20'
  let payload = referralPayload(f)
  assert.deepEqual(payload.requirements.productCategories, ['食品饮料', '美妆护肤', '其他'])
  const rows = Object.fromEntries(requirementRows(payload.requirements).map(x => [x.label, x.value]))
  assert.equal(rows['销售品类'], '食品饮料、美妆护肤、其他：礼盒鲜花')
  assert.equal(rows['销售产品种类数（历史填写）'], '10–＜20种')
  f.requirements.productCategoryOther = 'a'.repeat(101)
  assert.throws(() => referralPayload(f), /最多 100/)
  f.requirements.productCategories = ['日化清洁']
  assert.equal(referralPayload(f).requirements.productCategoryOther, '')
  for (const bad of [['不存在的品类'], '食品饮料']) {
    f.requirements.productCategories = bad
    assert.throws(() => referralPayload(f), /有效的销售品类/)
  }
})
test('parcel item ranges cover fractional averages and preserve legacy numeric records', () => {
  const f = form()
  for (const [range, label] of [['0-2', '少于 2 件'], ['2-5', '2–＜5件'], ['5-10', '5–＜10件'], ['10-20', '10–＜20件'], ['>=20', '≥ 20件']]) {
    f.requirements.itemsPerParcelRange = range
    const payload = referralPayload(f)
    assert.equal(requirementRows(payload.requirements).find(row => row.label === '平均包裹产品数量').value, label)
  }
  f.requirements.itemsPerParcelRange = 'not-a-range'
  assert.throws(() => referralPayload(f), /平均包裹产品数量/)
  f.requirements.itemsPerParcelRange = ''; f.requirements.itemsPerParcel = 1.5
  assert.equal(requirementRows(referralPayload(f).requirements).find(row => row.label === '平均包裹产品数量').value, '1.5 件')
})
test('company and brand remain independent and exact parcel quantities survive the submitted detail payload', () => {
  const f = form()
  Object.assign(f, { name: ' 示例公司 ', brandName: ' 示例品牌 ', contact: ' 对接人 ', phone: '' })
  assert.deepEqual(ITEMS_PER_PARCEL_RANGES, ['1', '2', '3', '4', '5', '>=6'])
  for (const range of ITEMS_PER_PARCEL_RANGES) {
    f.requirements.itemsPerParcelRange = range
    const payload = referralPayload(f)
    assert.equal(payload.name, '示例公司')
    assert.equal(payload.brandName, '示例品牌')
    assert.equal(payload.contact, '对接人')
    assert.equal(payload.phone, null)
    assert.equal(requirementRows(JSON.stringify(payload.requirements)).find(row => row.label === '平均包裹产品数量').value, itemsPerParcelLabel(range))
  }
  assert.equal(itemsPerParcelLabel('>=6'), '6 件及以上')
  f.brandName = 'x'.repeat(101)
  assert.throws(() => referralPayload(f), /品牌名称最多/)
})
test('all submitted logistics details remain visible, including false invoice and legacy values', () => {
  const f = form()
  Object.assign(f.requirements, {
    contactPosition: '运营', salesPlatforms: ['天猫', '其他'], salesPlatformOther: '自营站',
    productCategories: ['食品饮料', '其他'], productCategoryOther: '鲜花',
    productWeights: [{ range: '0-0.3', percentage: '25' }, { range: '>=3', percentage: '75' }],
    storageArea: '50-200', productCount: '10-20', skuCount: '20-50', dailyOrders: '200-1000', itemsPerParcelRange: '3',
    packaging: '纸箱加缓冲材料', couriers: ['中通', '其他'], courierOther: '德邦', invoiceRequired: false,
    warehouseMode: '外包云仓', currentCouriers: ['顺丰'], painPoints: ['其他'], painPointOther: '退货处理慢'
  })
  const body = referralPayload(f)
  const detail = Object.fromEntries(requirementRows(JSON.stringify(body.requirements)).map(row => [row.label, row.value]))
  assert.deepEqual(Object.keys(detail), ['对接人职位', '销售平台', '产品重量', '仓储面积', '销售品类', '销售产品种类数（历史填写）', 'SKU 数量', '日均单量', '平均包裹产品数量', '打包方式', '指定快递承运商', '是否开发票', '目前仓配方式', '目前合作快递', '最头疼的问题'])
  assert.equal(detail['销售平台'], '天猫、其他：自营站')
  assert.equal(detail['产品重量'], '0–＜0.3kg（25%）；≥ 3kg（75%）')
  assert.equal(detail['平均包裹产品数量'], '3 件')
  assert.equal(detail['是否开发票'], '否')
  assert.equal(detail['最头疼的问题'], '其他：退货处理慢')
  assert.deepEqual(requirementRows(null), [])
  assert.deepEqual(requirementRows('{broken'), [])
  assert.doesNotThrow(() => requirementRows({ productWeights: [null], salesPlatforms: '旧异常数据' }))
})
test('other options require text and stale hidden text is dropped', () => {
  const f = form(); f.requirements.salesPlatforms = ['其他']
  assert.throws(() => referralPayload(f), /其他销售平台/)
  f.requirements.salesPlatformOther = ' 自建商城 '
  assert.equal(referralPayload(f).requirements.salesPlatformOther, '自建商城')
  f.requirements.salesPlatforms = ['京东']; f.requirements.couriers = ['其他']
  assert.throws(() => referralPayload(f), /其他快递/)
  f.requirements.courierOther = ' 德邦 '
  const payload = referralPayload(f)
  assert.equal(payload.requirements.salesPlatformOther, '')
  assert.equal(payload.requirements.courierOther, '德邦')
})
test('weight percentages may be omitted; partial or incorrect totals are rejected', () => {
  const f = form()
  f.requirements.productWeights = [{ range: '0-0.3', percentage: '' }, { range: '>=3', percentage: null }]
  assert.deepEqual(referralPayload(f).requirements.productWeights.map(x => x.percentage), [null, null])
  f.requirements.productWeights[0].percentage = '60'
  assert.throws(() => referralPayload(f), /每个已选重量段/)
  f.requirements.productWeights[1].percentage = '30'
  assert.throws(() => referralPayload(f), /合计/)
  f.requirements.productWeights[1].percentage = '40'
  assert.deepEqual(referralPayload(f).requirements.productWeights.map(x => x.percentage), [60, 40])
  f.requirements.productWeights[1].percentage = '-1'
  assert.throws(() => referralPayload(f), /0–100/)
})
test('invalid ranges and duplicate weights are rejected', () => {
  const f = form(); f.requirements.skuCount = 'whatever'
  assert.throws(() => referralPayload(f), /需求范围/)
  f.requirements.skuCount = ''
  f.requirements.productWeights = [{ range: '>=3' }, { range: '>=3' }]
  assert.throws(() => referralPayload(f), /重量段/)
})
test('rental requests drop stale warehouse; false invoice is displayed', () => {
  const f = form(); f.serviceType = 4; f.warehouseId = 10; f.requirements.invoiceRequired = false
  const body = referralPayload(f)
  assert.equal(body.warehouseId, null)
  assert.ok(requirementRows(body.requirements).some(row => row.label === '是否开发票' && row.value === '否'))
})
test('contact position, items per parcel and current logistics status', () => {
  const f = form()
  Object.assign(f.requirements, { contactPosition: ' 运营总监 ', itemsPerParcel: '1.5', warehouseMode: '外包云仓',
    currentCouriers: ['京东', '其他'], currentCourierOther: '', painPoints: ['大促爆仓', '其他'], painPointOther: '退货慢' })
  assert.throws(() => referralPayload(f), /其他快递/)
  f.requirements.currentCourierOther = ' 德邦 '
  const r = referralPayload(f).requirements
  assert.equal(r.contactPosition, '运营总监'); assert.equal(r.itemsPerParcel, 1.5); assert.equal(r.currentCourierOther, '德邦')
  const rows = Object.fromEntries(requirementRows(r).map(x => [x.label, x.value]))
  assert.equal(rows['对接人职位'], '运营总监'); assert.equal(rows['平均包裹产品数量'], '1.5 件')
  assert.equal(rows['目前合作快递'], '京东、其他：德邦'); assert.equal(rows['最头疼的问题'], '大促爆仓、其他：退货慢')
  for (const bad of ['0', '-1', 'abc', '1.234']) { f.requirements.itemsPerParcel = bad; assert.throws(() => referralPayload(f), /平均包裹/) }
  f.requirements.itemsPerParcel = ''; f.requirements.warehouseMode = '乱填'
  assert.throws(() => referralPayload(f), /仓配方式/)
})
test('couriers list puts 圆通/中通 first and includes 京东/邮政', async () => {
  const { COURIERS } = await import('../src/utils/referral-intake.mjs')
  assert.deepEqual(COURIERS.slice(0, 2), ['圆通', '中通']); assert.ok(COURIERS.includes('京东') && COURIERS.includes('邮政'))
})
test('direct links and WeChat scenes preserve partner token when shared', () => {
  for (const query of [{ token: TOKEN }, { scene: TOKEN }]) {
    assert.equal(parseReferralToken(query), TOKEN)
    assert.equal(referralShare(parseReferralToken(query)).path, `/pages/customer-intake/index?token=${TOKEN}`)
  }
  for (const query of [{ token: '1' }, { scene: '%invalid' }, { token: `${TOKEN}&promoterId=2` }]) assert.equal(parseReferralToken(query), '')
  assert.equal(referralShare('').path, '/pages/entry/index')
})
test('public request omits existing sessions and never redirects on invalid referral', async () => {
  const src = readFileSync(new URL('../src/utils/request.js', import.meta.url), 'utf8')
    .replaceAll('\r\n', '\n')
    .replace(/^import .*$/gm, '').replaceAll('import.meta.env', '{}').replace(/^export /gm, '')
    .replace(/\/\/ #ifdef (H5|MP-WEIXIN)\n([\s\S]*?)\/\/ #endif/g, (_, name, body) => name === 'MP-WEIXIN' ? body : '')
  const calls = [], redirects = [], removed = []
  const ctx = vm.createContext({ uni: { getStorageSync: () => 'stale-partner-token', request: x => calls.push(x), reLaunch: x => redirects.push(x), removeStorageSync: x => removed.push(x), showToast() {} } })
  vm.runInContext(src, ctx)
  const request = vm.runInContext(`get('/public/referral/${TOKEN}')`, ctx)
  assert.equal(calls[0].header.Authorization, undefined)
  calls[0].success({ statusCode: 401, data: { code: 401, message: '填写入口无效' } })
  await assert.rejects(request, /填写入口无效/)
  assert.deepEqual(redirects, []); assert.deepEqual(removed, [])
  const privateRequest = vm.runInContext("get('/referral-link')", ctx)
  assert.equal(calls[1].header.Authorization, 'Bearer stale-partner-token')
  calls[1].success({ statusCode: 200, data: { code: 0, data: {} } }); await privateRequest
})
test('submit records consent and retry keeps identical request after a lost response', async () => {
  const source = readFileSync(new URL('../src/pages/customer-intake/index.vue', import.meta.url), 'utf8').split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm, '')
  const sent = []; let failures = 1
  const ctx = vm.createContext({ ref: value => ({ value }), reactive: value => value, newReferralForm, newSubmissionId, parseReferralToken, referralShare,
    onLoad() {}, onShareAppMessage() {}, publicReferralApi: { submit: async (token, body) => { sent.push(JSON.parse(JSON.stringify(body))); if (failures-- > 0) throw new Error('网络超时') } },
    uni: { showToast() {}, pageScrollTo() {} } })
  vm.runInContext(source, ctx)
  vm.runInContext(`ready.value=true; referralToken.value='${TOKEN}'`, ctx)
  await vm.runInContext("submit({name:'原始客户'})", ctx)
  assert.equal(sent[0].agreed, true)
  await vm.runInContext("submit({name:'被修改的客户'})", ctx)
  assert.equal(sent.length, 2); assert.deepEqual(sent[0], sent[1]); assert.equal(sent[1].name, '原始客户')
  assert.match(sent[0].submissionId, /^[a-f0-9-]{36}$/)
  await vm.runInContext("submit({name:'重复客户'})", ctx); assert.equal(sent.length, 2)
})
test('无 is exclusive for couriers and the form no longer sends an intended warehouse', async () => {
  const { exclusiveNone, COURIERS } = await import('../src/utils/referral-intake.mjs')
  assert.equal(COURIERS.at(-1), '无')
  assert.deepEqual(exclusiveNone(['圆通', '中通'], ['圆通', '中通', '无']), ['无'])
  assert.deepEqual(exclusiveNone(['无'], ['无', '顺丰']), ['顺丰'])
  assert.deepEqual(exclusiveNone([], ['无']), ['无'])
  const f = form(); f.warehouseId = 12; f.requirements.couriers = ['无']; f.requirements.currentCouriers = ['无']
  const body = referralPayload(f)
  assert.equal(body.warehouseId, null); assert.deepEqual(body.requirements.couriers, ['无'])
  f.requirements.couriers = ['无', '圆通']
  assert.throws(() => referralPayload(f), /无/)
})
