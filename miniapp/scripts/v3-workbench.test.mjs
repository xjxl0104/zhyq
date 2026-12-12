import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { join } from 'node:path'
import {
  validateMaskedInquiryDraft,
  buildLocalMaskedPreview,
  evaluateLbsCheckin,
  buildMobileKpiDrilldown,
  validateManagerCoVisitConfirm,
  validateP4MobilePlanChange
} from '../src/utils/v3-workbench.mjs'

const root = fileURLToPath(new URL('../', import.meta.url))

test('1. 外部专员严禁认领代报外接系统商机（防飞单基因锁）', () => {
  const blocked = validateMaskedInquiryDraft(
    { leadSourceType: 'SYSTEM_LEAD', category: '美妆护肤', estDailyOrders: 3000 },
    'EXT_P'
  )
  assert.equal(blocked.ok, false)
  assert.match(blocked.error, /基因锁拦截/)

  const allowedDirect = validateMaskedInquiryDraft(
    { leadSourceType: 'SYSTEM_LEAD', category: '美妆护肤', estDailyOrders: 3000 },
    'DIRECT_D'
  )
  assert.equal(allowedDirect.ok, true)
})

test('2. 主签前脱敏询价预览强制隐藏实名企业与手机号，并签发180天电子带看码', () => {
  const preview = buildLocalMaskedPreview(
    { companyName: '深圳极客贸易有限公司', contactPhone: '13900001111', category: '3C数码', estDailyOrders: 5000, seedCode: '9527' },
    false
  )
  assert.equal(preview.masked, true)
  assert.equal(preview.companyDisplay, '【平台主签前脱敏货主】')
  assert.match(preview.showingCode, /^SC-202611-9527$/)
  assert.equal(preview.protectDays, 180)
})

test('3. LBS 500m 电子围栏打卡：500m内计入过程分，超500m或无门头照自动剔除/拦截', () => {
  const noPhoto = evaluateLbsCheckin(120, false, null)
  assert.equal(noPhoto.ok, false)
  assert.equal(noPhoto.validForKpi, false)

  const within = evaluateLbsCheckin(320, true, 2001)
  assert.equal(within.ok, true)
  assert.equal(within.validForKpi, true)
  assert.equal(within.coVisited, true)

  const overFence = evaluateLbsCheckin(680, true, null)
  assert.equal(overFence.ok, true)
  assert.equal(overFence.validForKpi, false)
})

test('4. 多角色过程分下钻（含直营经理M）、陪访GPS双计、P4年改2次锁与全量小程序零涉传词CI守卫', () => {
  for (const role of ['DIRECT_D', 'DIRECT_M', 'EXT_P', 'WH_P0']) {
    const spec = buildMobileKpiDrilldown(role)
    assert.ok(spec.title)
    assert.ok(spec.l3Rows.length >= 2)
  }

  assert.equal(validateManagerCoVisitConfirm(80).ok, true)
  assert.equal(validateManagerCoVisitConfirm(620).ok, false)
  assert.equal(validateP4MobilePlanChange(2, false, '').ok, false)
  assert.equal(validateP4MobilePlanChange(1, true, '').ok, false)
  assert.equal(validateP4MobilePlanChange(1, true, 'P2接手售后调增').ok, true)

  const banned = ['分销', '合伙人', '我的下级', '下线', '推客', '佣金', '提现', '邀请赚钱', '裂变', '拉人头', '躺赚', '世袭']
  function walkSrc(dir, out = []) {
    for (const name of readdirSync(dir)) {
      const full = join(dir, name)
      if (statSync(full).isDirectory()) walkSrc(full, out)
      else if (/\.(vue|mjs|js|json)$/.test(name)) out.push(full)
    }
    return out
  }
  const allMiniappFiles = walkSrc(join(root, 'src'))
  assert.ok(allMiniappFiles.length >= 50, '应扫描全部小程序页面、工具与pages.json')
  for (const file of allMiniappFiles) {
    const content = readFileSync(file, 'utf8')
    for (const word of banned) {
      assert.ok(!content.includes(word), `${file} 不得含附件七禁用词: ${word}`)
    }
  }
})

test('核对期无模拟写入、无个人支取入口，保留历史结算查询', () => {
  const read = path => readFileSync(join(root, 'src', path), 'utf8')
  const pages = JSON.parse(read('pages.json')).pages.map(row => row.path)
  assert.ok(!pages.includes('pages/withdraw/index'))
  assert.ok(pages.includes('pages/settlement/history'))
  assert.match(read('pages/settlement/history.vue'), /bizApi\.withdrawals/)
  assert.doesNotMatch(read('pages/settlement/history.vue'), /bizApi\.withdraw\(/)
  const workbench = read('pages/v3-workbench/index.vue')
  assert.match(workbench, /v3WorkbenchApi\.myActions/)
  assert.doesNotMatch(workbench, /switchRole|submitAction|模拟|sample\.jpg/)
  assert.doesNotMatch(read('pages/warehouse-contracts/index.vue'), /newDraft|saveDraft|submitContract/)
  assert.doesNotMatch(read('pages/warehouse-sea/index.vue'), /解锁老板电话|res\.phone/)
})
