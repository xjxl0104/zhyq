// 动作计件的证据规则（开发手册第十二章 S1~S5）。纯函数，不依赖小程序运行时。

export const ACTION_STAGES = [
  { code: 'S1', name: '电话沟通' },
  { code: 'S2', name: '云仓画像采集' },
  { code: 'S3', name: '现场拜访' },
  { code: 'S4', name: '定制报价与比价' },
  { code: 'S5', name: '实地看仓核销' }
]

/** S2 核心云仓画像，与服务端 ActionEvidenceGuard.S2_PROFILE_FIELDS 一致（其中 creditCode 在 S2 选填、S4 必填）。 */
export const S2_PROFILE_FIELDS = [
  { key: 'creditCode', label: '统一社会信用代码（选填，S4必填）', optional: true },
  { key: 'mainPlatformShop', label: '主营平台店铺' },
  { key: 'dailyOrderVolume', label: '日均单量' },
  { key: 'skuCountAvgWeight', label: 'SKU 数与平均重量' },
  { key: 'currentWarehouseArea', label: '现有仓库面积' },
  { key: 'currentCostPerOrder', label: '当前单均仓配成本' },
  { key: 'painPoints', label: '核心痛点' },
  { key: 'specialRequirements', label: '特殊要求' },
  { key: 'expectedSwitchTime', label: '预计切换时间' },
  { key: 'decisionMakerWechat', label: '决策人微信' }
]

const CREDIT_CODE_RE = /^[0-9ABCDEFGHJKLMNPQRTUWXY]{18}$/

export const S1_MIN_CALL_SECONDS = 90
export const S3_MIN_WATERMARK_PHOTOS = 2
export const LBS_MAX_METERS = 500

const FILE_REFERENCE = /^file:[1-9][0-9]*$/
const notBlank = value => value != null && String(value).trim() !== ''

/** 提交前的本地核对，只提示必填项；服务端会按同一规则再校验一次。 */
export function validateActionDraft(stage, draft) {
  if (!ACTION_STAGES.some(item => item.code === stage)) return { ok: false, error: '请选择动作阶段' }
  if (!draft.customerId) return { ok: false, error: '请选择客户' }
  if (!notBlank(draft.contactPhone)) return { ok: false, error: '请填写决策人电话' }
  if (stage === 'S1') {
    if (!(Number(draft.callDurationSec) >= S1_MIN_CALL_SECONDS)) {
      return { ok: false, error: `通话时长须不少于 ${S1_MIN_CALL_SECONDS} 秒` }
    }
    if (!FILE_REFERENCE.test(draft.callRecording || '')) return { ok: false, error: '请上传通话录音' }
  }
  if (stage === 'S2') {
    const missing = S2_PROFILE_FIELDS.find(field => !field.optional && !notBlank(draft.profile?.[field.key]))
    if (missing) return { ok: false, error: `请填写画像第 ${S2_PROFILE_FIELDS.indexOf(missing) + 1} 项：${missing.label}` }
    const cc = String(draft.profile?.creditCode ?? '').trim().toUpperCase()
    if (cc && !CREDIT_CODE_RE.test(cc)) return { ok: false, error: '请填写有效的 18 位统一社会信用代码' }
    if (!FILE_REFERENCE.test(draft.wechatScreenshot || '')) return { ok: false, error: '请上传决策人微信沟通需求截图' }
    if (!FILE_REFERENCE.test(draft.shopScreenshot || '')) return { ok: false, error: '请上传店铺主页或发货后台单量截图' }
  }
  if (stage === 'S3') {
    if (!draft.deviceLocation) return { ok: false, error: '请先获取实时定位' }
    const photos = (draft.watermarkPhotos || []).filter(Boolean)
    if (photos.length < S3_MIN_WATERMARK_PHOTOS) return { ok: false, error: `现场水印照须不少于 ${S3_MIN_WATERMARK_PHOTOS} 张` }
    if (!photos.every(photo => FILE_REFERENCE.test(photo))) return { ok: false, error: '水印照仍在处理，请稍候' }
    if (!FILE_REFERENCE.test(draft.auxEvidenceFile || '')) return { ok: false, error: '请附名片、执照或面单照之一' }
  }
  if (stage === 'S4') {
    const cc = String(draft.creditCode ?? '').trim().toUpperCase()
    if (!cc) return { ok: false, error: 'S4 定制报价阶段须填写 18 位统一社会信用代码' }
    if (!CREDIT_CODE_RE.test(cc)) return { ok: false, error: '请填写有效的 18 位统一社会信用代码' }
    if (!notBlank(draft.quoteSummary)) return { ok: false, error: '请填写定制报价或比价方案说明' }
  }
  if (stage === 'S5') {
    if (!notBlank(draft.showingCode)) return { ok: false, error: '请填写驻仓 P0 扫码核销的 SHOWING_CODE' }
  }
  return { ok: true, error: '' }
}

/** 组装提交给服务端的请求体；不带本机临时路径。 */
export function buildActionPayload(stage, draft) {
  const base = {
    customerId: draft.customerId,
    customerName: draft.customerName || '',
    brandShopName: draft.brandShopName || null,
    creditCode: draft.creditCode || null,
    contactPhone: String(draft.contactPhone).trim(),
    stageCode: stage
  }
  if (stage === 'S1') {
    const evidence = { callDurationSec: Number(draft.callDurationSec), callRecording: draft.callRecording }
    if (notBlank(draft.estDailyOrders) && Number(draft.estDailyOrders) > 0) {
      evidence.estDailyOrders = Math.round(Number(draft.estDailyOrders))
    }
    return { ...base, evidence }
  }
  if (stage === 'S2') {
    const profile = {}
    for (const field of S2_PROFILE_FIELDS) profile[field.key] = String(draft.profile[field.key] ?? '').trim()
    const cc = (profile.creditCode || base.creditCode || '').trim().toUpperCase() || null
    if (cc) profile.creditCode = cc
    return { ...base, creditCode: cc, evidence: { profile, wechatScreenshot: draft.wechatScreenshot, shopScreenshot: draft.shopScreenshot } }
  }
  if (stage === 'S4') {
    const cc = String(draft.creditCode || '').trim().toUpperCase() || null
    const evidence = { source: 'mp_action_workbench', ...(cc ? { creditCode: cc } : {}), quoteSummary: String(draft.quoteSummary || '').trim() }
    if (FILE_REFERENCE.test(draft.feedbackScreenshot || '')) {
      evidence.feedbackScreenshot = draft.feedbackScreenshot
    }
    return { ...base, creditCode: cc, evidence }
  }
  if (stage === 'S5') {
    return { ...base, showingCode: String(draft.showingCode || '').trim(), evidence: { source: 'mp_action_workbench' } }
  }
  return { ...base, evidence: { deviceLocation: { ...draft.deviceLocation }, watermarkPhotos: [...draft.watermarkPhotos], auxEvidenceFile: draft.auxEvidenceFile } }
}

/** 水印照上叠加的文字：时间、经纬度、提交人与客户。 */
export function watermarkText({ time, latitude, longitude, operator, customerName }) {
  return [
    `时间 ${time}`,
    `东经 ${Number(longitude).toFixed(6)} 北纬 ${Number(latitude).toFixed(6)}`,
    `${operator} · ${customerName}`
  ].join('\n')
}

/** 定位时间：设备本地时间，格式 YYYY-MM-DD HH:mm:ss。 */
export function formatRecordedAt(date) {
  const pad = value => String(value).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

/** 定位失败时给出的提示；定位结果与定位时间缺一则不能提交现场动作。 */
export function normalizeLocation(result, date = new Date()) {
  const toNumber = value => value == null || String(value).trim() === '' ? NaN : Number(value)
  const latitude = toNumber(result?.latitude)
  const longitude = toNumber(result?.longitude)
  if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) return null
  return { latitude, longitude, accuracy: toNumber(result?.accuracy) || 0, recordedAt: formatRecordedAt(date) }
}

/** 两个坐标之间的球面距离（米），仅用于页面向业务员展示参考值；计件以服务端计算为准。 */
export function haversineMeters(lat1, lng1, lat2, lng2) {
  const rad = Math.PI / 180
  const dLat = (lat2 - lat1) * rad
  const dLng = (lng2 - lng1) * rad
  const a = Math.sin(dLat / 2) ** 2 + Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(dLng / 2) ** 2
  return 2 * 6371000 * Math.asin(Math.min(1, Math.sqrt(a)))
}

export function parseActionEvidence(raw) {
  if (!raw) return null
  if (typeof raw === 'object') return raw
  try {
    const parsed = JSON.parse(String(raw))
    return parsed && typeof parsed === 'object' ? parsed : null
  } catch {
    return null
  }
}

/** 把接口或微信原生 API 返回的错误转成适合业务员看的提示。 */
export function describeActionError(error) {
  const message = String(error?.message || error?.errMsg || '').trim()
  if (/500 米/.test(message)) return '当前位置距离客户地址超过 500 米，现场动作不能计件，请到客户地址附近再提交'
  if (/尚未登记地址坐标/.test(message)) return '该客户尚未登记地址坐标，请运营在客户档案登记后再提交现场动作'
  if (/基因锁|无权|不属于/.test(message)) return message
  if (/not declared in the privacy agreement|privacy permission is not authorized|errno.*112/i.test(message)) {
    return '隐私权限尚未生效或未同意，请先同意隐私指引（若刚更新指引，请稍候重进小程序重试）'
  }
  if (/auth deny|auth denied|authorize.*fail/i.test(message)) {
    return '未授权相机或相册权限，请在小程序右上角「设置」中开启后再试'
  }
  return message || '操作失败，请稍后重试'
}
