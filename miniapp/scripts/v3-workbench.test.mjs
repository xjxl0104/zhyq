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
import {
  S2_PROFILE_FIELDS, validateActionDraft, buildActionPayload, watermarkText, normalizeLocation, haversineMeters, describeActionError
} from '../src/utils/action-evidence.mjs'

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
  assert.doesNotMatch(workbench, /switchRole|模拟|sample\.jpg|park\.local/)
  assert.doesNotMatch(read('pages/warehouse-contracts/index.vue'), /newDraft|saveDraft|submitContract/)
  assert.doesNotMatch(read('pages/warehouse-sea/index.vue'), /解锁老板电话|res\.phone/)
})

test('动作证据：S1 通话不少于 90 秒并挂录音，S2 十项画像加两张截图，S3 实时定位加水印照加辅证，缺任一项都不能提交', () => {
  const file = reference => reference
  const base = { customerId: 17, customerName: '甲公司', contactPhone: '13800000000', brandShopName: '甲店' }
  const profile = Object.fromEntries(S2_PROFILE_FIELDS.map(field => [field.key, field.key === 'creditCode' ? '91440101MA5ABCDEF1' : `填${field.label}`]))
  const location = normalizeLocation({ latitude: 23.12911, longitude: 113.264385, accuracy: 12 }, new Date(2026, 11, 13, 10, 30, 5))
  assert.deepEqual(location, { latitude: 23.12911, longitude: 113.264385, accuracy: 12, recordedAt: '2026-12-13 10:30:05' })

  assert.equal(validateActionDraft('S1', { ...base, callDurationSec: 89, callRecording: file('file:1') }).ok, false)
  assert.equal(validateActionDraft('S1', { ...base, callDurationSec: 90, callRecording: '' }).ok, false)
  assert.equal(validateActionDraft('S1', { ...base, callDurationSec: 90, callRecording: file('wxfile://tmp/a.mp3') }).ok, false)
  assert.equal(validateActionDraft('S1', { ...base, callDurationSec: 90, callRecording: file('file:1') }).ok, true)

  assert.equal(validateActionDraft('S2', { ...base, profile, wechatScreenshot: file('file:2'), shopScreenshot: file('file:3') }).error, '')
  const s2NoCredit = { ...profile, creditCode: '' }
  assert.equal(validateActionDraft('S2', { ...base, profile: s2NoCredit, wechatScreenshot: file('file:2'), shopScreenshot: file('file:3') }).error, '')
  const missingOne = { ...profile, painPoints: '  ' }
  assert.match(validateActionDraft('S2', { ...base, profile: missingOne, wechatScreenshot: file('file:2'), shopScreenshot: file('file:3') }).error, /第 7 项：核心痛点/)
  assert.equal(validateActionDraft('S2', { ...base, profile, wechatScreenshot: file('file:2'), shopScreenshot: '' }).ok, false)

  assert.equal(validateActionDraft('S4', { ...base, quoteSummary: '报价2.5元' }).ok, false)
  assert.equal(validateActionDraft('S4', { ...base, creditCode: '123', quoteSummary: '报价2.5元' }).ok, false)
  assert.equal(validateActionDraft('S4', { ...base, creditCode: '91440101MA5ABCDEF1', quoteSummary: '报价2.5元' }).ok, true)

  assert.equal(validateActionDraft('S3', { ...base, watermarkPhotos: [file('file:4'), file('file:5')], auxEvidenceFile: file('file:6') }).ok, false)
  assert.equal(validateActionDraft('S3', { ...base, deviceLocation: location, watermarkPhotos: [file('file:4')], auxEvidenceFile: file('file:6') }).ok, false)
  assert.equal(validateActionDraft('S3', { ...base, deviceLocation: location, watermarkPhotos: [file('file:4'), ''], auxEvidenceFile: file('file:6') }).ok, false)
  assert.equal(validateActionDraft('S3', { ...base, deviceLocation: location, watermarkPhotos: [file('file:4'), file('file:5')], auxEvidenceFile: '' }).ok, false)
  assert.equal(validateActionDraft('S3', { ...base, deviceLocation: location, watermarkPhotos: [file('file:4'), file('file:5')], auxEvidenceFile: file('file:6') }).ok, true)
  assert.equal(validateActionDraft('S3', { ...base, customerId: null, deviceLocation: location, watermarkPhotos: [file('file:4'), file('file:5')], auxEvidenceFile: file('file:6') }).ok, false)
  assert.equal(normalizeLocation({ latitude: '', longitude: 113 }), null)
})

test('动作证据：提交内容只含文件引用，不含本机临时路径；水印文字含时间与经纬度', () => {
  const profile = Object.fromEntries(S2_PROFILE_FIELDS.map(field => [field.key, field.key === 'creditCode' ? ' 91440101ma5abcdef1 ' : ` ${field.label} `]))
  const s2 = buildActionPayload('S2', { customerId: 17, customerName: '甲公司', contactPhone: ' 13800000000 ', brandShopName: '甲店',
    profile, wechatScreenshot: 'file:2', shopScreenshot: 'file:3' })
  assert.equal(s2.creditCode, '91440101MA5ABCDEF1')
  assert.equal(s2.evidence.profile.decisionMakerWechat, '决策人微信')
  assert.equal(s2.evidence.wechatScreenshot, 'file:2')
  assert.equal(s2.evidence.shopScreenshot, 'file:3')
  assert.equal(s2.brandShopName, '甲店')

  const s1 = buildActionPayload('S1', { customerId: 17, customerName: '甲公司', contactPhone: '13800000000', callDurationSec: '95', callRecording: 'file:9' })
  assert.deepEqual(s1.evidence, { callDurationSec: 95, callRecording: 'file:9' })
  const s3 = buildActionPayload('S3', { customerId: 17, customerName: '甲公司', contactPhone: '13800000000', deviceLocation: { latitude: 1, longitude: 2 },
    watermarkPhotos: ['file:4', 'file:5'], auxEvidenceFile: 'file:6' })
  assert.deepEqual(s3.evidence, { deviceLocation: { latitude: 1, longitude: 2 }, watermarkPhotos: ['file:4', 'file:5'], auxEvidenceFile: 'file:6' })
  assert.doesNotMatch(JSON.stringify([s1, s2, s3]), /wxfile|tmp|http/)
  assert.equal(watermarkText({ time: '2026-12-13 10:30:05', latitude: 23.12911, longitude: 113.264385, operator: '张三', customerName: '甲公司' }),
    '时间 2026-12-13 10:30:05\n东经 113.264385 北纬 23.129110\n张三 · 甲公司')
  const oneDegree = haversineMeters(23, 113, 24, 113)
  assert.ok(oneDegree > 111000 && oneDegree < 111400)
  assert.match(describeActionError(new Error('S3 校验未通过：实时定位距客户地址超过 500 米')), /500 米/)
  assert.match(describeActionError(new Error('该客户尚未登记地址坐标')), /尚未登记地址坐标/)
  assert.match(describeActionError({ errMsg: 'chooseMedia:fail api scope is not declared in the privacy agreement' }), /隐私权限尚未生效/)
  assert.match(describeActionError({ errMsg: 'chooseMedia:fail auth deny' }), /未授权相机或相册权限/)
})

test('动作提交页使用真实上传与定位，未加水印的原片不作为证据', () => {
  const read = path => readFileSync(join(root, 'src', path), 'utf8')
  const page = read('pages/v3-workbench/index.vue')
  assert.match(page, /v3WorkbenchApi\.submitAction\(buildActionPayload/)
  assert.match(page, /v3WorkbenchApi\.uploadActionEvidence/)
  assert.match(page, /uni\.getLocation\(/)
  assert.match(page, /watermarkPhoto\(path, text\)/)
  assert.match(page, /v3WorkbenchApi\.customerLocation\(/)
  assert.match(read('api/index.js'), /uploadMpFile\(filePath, '\/actions\/evidence'/)
  const manifest = JSON.parse(read('manifest.json'))
  assert.deepEqual(manifest['mp-weixin'].requiredPrivateInfos, ['getLocation'])
  assert.ok(manifest['mp-weixin'].permission['scope.userLocation'].desc)
  const watermark = read('utils/action-watermark.js')
  assert.match(watermark, /canvasToTempFilePath/)
  assert.match(watermark, /水印照片生成失败/)
})

test('V3.1 门禁守卫：S3 仅相机拍照、M 48h 证据审核、首页赚钱台、仓端真实客户勾选、30分首响与 2.2.4 版本号', () => {
  const read = path => readFileSync(join(root, 'src', path), 'utf8')

  // Gate 20: S3 水印照强制仅相机、支持累加拍照/缩略图预览/删除与地图查看实时定位、使用 chooseMedia 与隐私预检
  const workbench = read('pages/v3-workbench/index.vue')
  assert.match(workbench, /uni\.chooseMedia\(/)
  assert.match(workbench, /requirePrivacyAuthorize/)
  assert.match(workbench, /function choosePhotos\(count\)[\s\S]*sourceType:\s*\['camera'\]/)
  assert.match(workbench, /\[\.\.\.form\.watermarkPhotos,\s*\.\.\.references\]/)
  assert.match(workbench, /uni\.openLocation\(/)
  assert.match(workbench, /estDailyOrders/)
  assert.match(workbench, /feedbackScreenshot/)
  assert.match(read('pages/customer-detail/index.vue'), /待园区分派云仓后可生成电子带看码/)

  // Gate 23: M 48h 移动端审核（录音播放、大图预览、自定义审核/驳回意见）
  assert.match(workbench, /uni\.createInnerAudioContext\(\)/)
  assert.match(workbench, /uni\.previewImage\(/)
  assert.match(workbench, /editable:\s*true/)

  // Gate 22: 首页直营「今日动作赚钱台」（明确不限户数不设封顶）
  const home = read('pages/home/index.vue')
  assert.match(home, /今日动作赚钱台/)
  assert.match(home, /不限户数 · 不设封顶/)
  assert.match(home, /myActionProgress/)

  // Gate 18: 仓端扫码须勾选真实决策人 p0RealConfirmed 才允许提交，支持脱敏询价报价，且 switch 外层不得挂 @click 避免冒泡双击反转
  const whDash = read('pages/warehouse-dashboard/index.vue')
  const whApi = read('api/warehouse.js')
  assert.match(whDash, /我已现场核实到场客户为真实决策人（非凑数）/)
  assert.doesNotMatch(whDash, /class="wh-confirm-check"[^>]*@click=/)
  assert.match(whDash, /warehouseApi\.confirmShowing\(pendingShowingCode\.value,\s*true\)/)
  assert.match(whApi, /p0RealConfirmed/)
  assert.match(whApi, /\/v3\/inquiries/)

  // Gate 24: 客户页 30 分钟首响倒计时预警
  const customers = read('pages/customers/index.vue')
  assert.match(customers, /slaDeadlineAt/)
  assert.match(customers, /firstRespDeadline/)
  assert.match(customers, /30分钟首响/)

  // V3.1 P0 双池口径与 2.2.4/234 版本号 + 零园区伙伴词
  const alloc = read('pages/allocation/index.vue')
  const allocDetail = read('pages/allocation-detail/index.vue')
  assert.doesNotMatch(alloc, /0\.020/)
  assert.doesNotMatch(allocDetail, /0\.020/)
  assert.match(alloc, /池一 15% \+ 池二 5%Δ/)
  assert.match(allocDetail, /池一 15% \+ 池二 5%Δ/)

  const reqSrc = read('utils/request.js')
  assert.match(reqSrc, /content-type/)
  assert.match(reqSrc, /USER_DATA_PATH/)

  const pkg = JSON.parse(readFileSync(join(root, 'package.json'), 'utf8'))
  const manifest = JSON.parse(read('manifest.json'))
  assert.equal(pkg.version, '2.2.8')
  assert.doesNotMatch(pkg.description, /园区伙伴/)
  assert.equal(manifest.versionName, '2.2.8')
  assert.equal(manifest.versionCode, '238')
})
