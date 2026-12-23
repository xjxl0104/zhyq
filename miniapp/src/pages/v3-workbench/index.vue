<template>
  <view class="page-wrap">
    <!-- 直营专属邀请码（发展散客 P1） -->
    <view v-if="inviteCode" class="card invite-banner">
      <view class="invite-row">
        <view>
          <view class="heading" style="margin-bottom:6rpx">专属邀请码（发展散客 P1）</view>
          <view class="muted">散客填码注册自动绑定归口关系，晋升后自动转园区直辖虚拟 P4 池</view>
        </view>
        <text class="invite-badge">{{ inviteCode }}</text>
      </view>
      <view class="invite-actions">
        <button class="btn ghost" size="mini" @click="copyInviteCode">一键复制邀请码</button>
        <button class="btn primary" size="mini" @click="goInvitePoster">邀请海报 / 微信分享</button>
      </view>
    </view>

    <view class="card">
      <view class="heading">招商工作台</view>
      <view class="muted">只展示当前账号的本月动作记录。计件核验期间，金额仅供核对。</view>
      <view v-if="loading" class="muted">正在读取…</view>
      <view v-else-if="error" class="error">
        {{ error }}
        <button class="btn ghost" @click="load">重新读取</button>
      </view>
      <template v-else>
        <view class="stats">
          <view>待审核<view class="value">{{ pending }}</view></view>
          <view>已通过<view class="value">{{ approved }}</view></view>
          <view>本月记录<view class="value">{{ records.length }}</view></view>
        </view>
        <view v-if="!records.length" class="muted">本月还没有动作记录</view>
        <view v-for="item in records" :key="item.id" class="line">
          <view>
            <view>{{ item.stageCode }} · {{ item.customerName || '客户待核对' }}</view>
            <view class="muted">{{ (item.submittedAt || '').replace('T', ' ').slice(0, 16) }}</view>
          </view>
          <text class="tag">{{ statuses[item.auditStatus] || '待核对' }}</text>
        </view>
      </template>
    </view>
    <!-- 直营经理 M 48h 待审团队动作卡片 -->
    <view v-if="pendingTeamActions.length" class="card">
      <view class="heading">待我 48h 审核的团队动作（{{ pendingTeamActions.length }}）</view>
      <view class="muted">请逐项核查录音、十项画像、水印照与定位等证据，在 48 小时内填写意见并审核。</view>
      <view v-for="pa in pendingTeamActions" :key="pa.id" class="audit-card">
        <view class="audit-head">
          <view class="audit-meta">
            <view class="audit-title">{{ pa.stageCode }} · {{ pa.customerName || '客户' }}（¥{{ pa.basePaidAmount }}）</view>
            <view class="muted">电话 {{ pa.contactPhone || '-' }} · {{ (pa.submittedAt || '').replace('T', ' ').slice(0, 16) }}</view>
          </view>
          <button class="btn ghost" size="mini" @click="toggleAuditDetail(pa.id)">
            {{ expandedAuditId === pa.id ? '收起证据' : '核查证据' }}
          </button>
        </view>

        <view v-if="expandedAuditId === pa.id" class="audit-evidence">
          <template v-if="pa.stageCode === 'S1'">
            <view class="ev-line">有效通话时长：{{ evidenceOf(pa)?.callDurationSec ?? '—' }} 秒（门槛 ≥ 90 秒）</view>
            <view v-if="evidenceOf(pa)?.estDailyOrders" class="ev-line">预估日均单量：{{ evidenceOf(pa).estDailyOrders }} 单/天</view>
            <view v-if="evidenceOf(pa)?.callRecording" class="ev-actions">
              <button class="btn ghost" size="mini" :disabled="busy" @click="togglePlayAudio(pa.id, evidenceOf(pa).callRecording)">
                {{ playingAudioId === pa.id ? '停止播放录音' : '播放 S1 录音' }}
              </button>
            </view>
            <view v-else class="muted">未附通话录音</view>
          </template>

          <template v-else-if="pa.stageCode === 'S2'">
            <view v-if="evidenceOf(pa)?.profile" class="ev-profile">
              <view v-for="field in profileFields" :key="field.key" class="ev-line">
                {{ field.label }}：{{ evidenceOf(pa).profile[field.key] || '—' }}
              </view>
            </view>
            <view class="ev-actions">
              <button v-if="evidenceOf(pa)?.wechatScreenshot" class="btn ghost" size="mini" :disabled="busy" @click="previewEvidenceImages([evidenceOf(pa).wechatScreenshot])">
                预览微信截图
              </button>
              <button v-if="evidenceOf(pa)?.shopScreenshot" class="btn ghost" size="mini" :disabled="busy" @click="previewEvidenceImages([evidenceOf(pa).shopScreenshot])">
                预览店铺截图
              </button>
            </view>
          </template>

          <template v-else-if="pa.stageCode === 'S3'">
            <view v-if="pa.gpsDistanceM != null" class="ev-line">服务端定位测距：{{ pa.gpsDistanceM }} 米（要求 ≤ 500 米）</view>
            <view v-else class="ev-line ev-warn">首次拜访（客户尚无基线坐标）：请对照水印门头照/执照地址与打卡地图位置核验，审核通过后自动沉淀客户坐标</view>
            <view v-if="evidenceOf(pa)?.deviceLocation" class="ev-line">
              打卡坐标：{{ evidenceOf(pa).deviceLocation.longitude }}, {{ evidenceOf(pa).deviceLocation.latitude }}（{{ evidenceOf(pa).deviceLocation.recordedAt || '' }}）
            </view>
            <view class="ev-actions">
              <button v-if="evidenceOf(pa)?.deviceLocation" class="btn ghost" size="mini" :disabled="busy" @click="openAuditLocationMap(evidenceOf(pa).deviceLocation, pa.customerName)">
                地图查看打卡位置
              </button>
              <button v-if="evidenceOf(pa)?.watermarkPhotos?.length" class="btn ghost" size="mini" :disabled="busy" @click="previewEvidenceImages(evidenceOf(pa).watermarkPhotos)">
                预览水印照（{{ evidenceOf(pa).watermarkPhotos.length }}张）
              </button>
              <button v-if="evidenceOf(pa)?.auxEvidenceFile" class="btn ghost" size="mini" :disabled="busy" @click="previewEvidenceImages([evidenceOf(pa).auxEvidenceFile])">
                预览名片/执照/面单
              </button>
            </view>
          </template>

          <template v-else-if="pa.stageCode === 'S4'">
            <view class="ev-line">定制报价与比价方案：{{ evidenceOf(pa)?.quoteSummary || '—' }}</view>
            <view v-if="evidenceOf(pa)?.feedbackScreenshot" class="ev-actions">
              <button class="btn ghost" size="mini" :disabled="busy" @click="previewEvidenceImages([evidenceOf(pa).feedbackScreenshot])">
                预览客户反馈截图
              </button>
            </view>
          </template>

          <template v-else-if="pa.stageCode === 'S5'">
            <view class="ev-line">驻仓 P0 扫码核销码：{{ pa.showingCode || evidenceOf(pa)?.showingCode || '—' }}</view>
          </template>
        </view>

        <input
          v-model="auditNotes[pa.id]"
          class="input audit-note-input"
          placeholder="填写审核意见或驳回原因（驳回时必填）"
        />
        <view class="audit-btns">
          <button class="btn primary" size="mini" :disabled="busy" @click="auditTeamAction(pa, true)">审核通过</button>
          <button class="btn ghost" size="mini" :disabled="busy" @click="auditTeamAction(pa, false)">填写原因驳回</button>
        </view>
      </view>
    </view>
    <view v-if="!loading && !error" class="card">
      <view class="heading">提交动作</view>
      <view class="muted">证据齐全才计件；同一客户同一阶段 90 天内只计一次。</view>
      <view v-if="!customers.length" class="muted block">您名下还没有可选的客户，请先报备客户。</view>
      <block v-else>
        <picker :range="stageNames" @change="onStageChange">
          <view class="field"><text>动作阶段</text><text>{{ stageName }} ›</text></view>
        </picker>
        <picker :range="customerNames" @change="onCustomerChange">
          <view class="field"><text>客户</text><text>{{ customerName }} ›</text></view>
        </picker>
        <view v-if="form.stage === 'S3' && form.customerId" class="muted block">{{ locationHint }}</view>
        <input v-model="form.contactPhone" class="input" type="number" maxlength="11" placeholder="决策人电话" />
        <input v-if="form.stage !== 'S2'" v-model="form.brandShopName" class="input" placeholder="品牌 / 店铺名" />
        <input v-if="form.stage !== 'S2'" v-model.trim="form.creditCode" class="input" maxlength="18" :placeholder="form.stage === 'S4' ? '统一社会信用代码 *（必填，18位，提交自动补齐客户档案）' : '统一社会信用代码（选填，S4 报价阶段必填）'" />
        <template v-if="form.stage === 'S1'">
          <input v-model="form.callDurationSec" class="input" type="number" placeholder="通话时长（秒，不少于 90）" />
          <input v-model="form.estDailyOrders" class="input" type="number" placeholder="预估日均单量（选填，门槛 ≥ 200 单/天）" />
          <view class="field">
            <text>通话录音</text>
            <button class="btn ghost" size="mini" :disabled="busy" @click="pickRecording">{{ form.callRecording ? '已上传，重新选择' : '从聊天选择录音' }}</button>
          </view>
        </template>
        <template v-if="form.stage === 'S2'">
          <input v-for="field in profileFields" :key="field.key" v-model="form.profile[field.key]" class="input" :placeholder="field.label" />
          <view class="field">
            <text>微信沟通截图</text>
            <button class="btn ghost" size="mini" :disabled="busy" @click="pickImage('wechatScreenshot')">{{ form.wechatScreenshot ? '重新选择' : '选择图片' }}</button>
          </view>
          <view v-if="form.wechatScreenshot" class="thumb-row">
            <view class="thumb-item">
              <image v-if="previews.wechatScreenshot" :src="previews.wechatScreenshot" mode="aspectFill" class="thumb-img" @click="previewLocalPhotos([previews.wechatScreenshot], 0)" />
              <button v-else class="btn ghost" size="mini" @click="previewEvidenceImages([form.wechatScreenshot])">预览图片</button>
              <text class="thumb-del" @click="removeSingleImage('wechatScreenshot')">×</text>
            </view>
          </view>
          <view class="field">
            <text>店铺或单量截图</text>
            <button class="btn ghost" size="mini" :disabled="busy" @click="pickImage('shopScreenshot')">{{ form.shopScreenshot ? '重新选择' : '选择图片' }}</button>
          </view>
          <view v-if="form.shopScreenshot" class="thumb-row">
            <view class="thumb-item">
              <image v-if="previews.shopScreenshot" :src="previews.shopScreenshot" mode="aspectFill" class="thumb-img" @click="previewLocalPhotos([previews.shopScreenshot], 0)" />
              <button v-else class="btn ghost" size="mini" @click="previewEvidenceImages([form.shopScreenshot])">预览图片</button>
              <text class="thumb-del" @click="removeSingleImage('shopScreenshot')">×</text>
            </view>
          </view>
        </template>
        <template v-if="form.stage === 'S3'">
          <view class="field">
            <text>实时定位</text>
            <button class="btn ghost" size="mini" :disabled="busy" @click="locate">{{ form.deviceLocation ? '重新定位' : '获取实时定位' }}</button>
          </view>
          <view v-if="form.deviceLocation" class="loc-card">
            <view class="loc-line">东经 {{ Number(form.deviceLocation.longitude).toFixed(6) }} · 北纬 {{ Number(form.deviceLocation.latitude).toFixed(6) }}</view>
            <view class="loc-line muted">定位时间：{{ form.deviceLocation.recordedAt }}</view>
            <view class="loc-actions">
              <button class="btn ghost" size="mini" @click="openCurrentLocationMap">地图查看当前位置</button>
              <button v-if="customerLocation?.registered" class="btn ghost" size="mini" @click="openCustomerLocationMap">查看客户登记位置</button>
            </view>
          </view>
          <view class="field">
            <text>水印照（不少于 2 张，已拍 {{ form.watermarkPhotos.length }}/6）</text>
            <button class="btn ghost" size="mini" :disabled="busy || form.watermarkPhotos.length >= 6" @click="pickWatermarkPhotos">{{ form.watermarkPhotos.length ? '继续拍照' : '现场拍照' }}</button>
          </view>
          <view v-if="form.watermarkPhotos.length" class="thumb-row">
            <view v-for="(refItem, idx) in form.watermarkPhotos" :key="refItem + '_' + idx" class="thumb-item">
              <image v-if="previews.watermarkPhotos[idx]" :src="previews.watermarkPhotos[idx]" mode="aspectFill" class="thumb-img" @click="previewWatermark(idx)" />
              <button v-else class="btn ghost" size="mini" @click="previewWatermark(idx)">预览 #{{ idx + 1 }}</button>
              <text class="thumb-del" @click="removeWatermarkPhoto(idx)">×</text>
            </view>
          </view>
          <view class="field">
            <text>名片 / 执照 / 面单</text>
            <button class="btn ghost" size="mini" :disabled="busy" @click="pickImage('auxEvidenceFile')">{{ form.auxEvidenceFile ? '重新选择' : '选择图片' }}</button>
          </view>
          <view v-if="form.auxEvidenceFile" class="thumb-row">
            <view class="thumb-item">
              <image v-if="previews.auxEvidenceFile" :src="previews.auxEvidenceFile" mode="aspectFill" class="thumb-img" @click="previewLocalPhotos([previews.auxEvidenceFile], 0)" />
              <button v-else class="btn ghost" size="mini" @click="previewEvidenceImages([form.auxEvidenceFile])">预览图片</button>
              <text class="thumb-del" @click="removeSingleImage('auxEvidenceFile')">×</text>
            </view>
          </view>
        </template>
        <template v-if="form.stage === 'S4'">
          <input v-model="form.quoteSummary" class="input" placeholder="定制报价区间、对标竞品仓与比价方案说明（必填）" />
          <view class="field">
            <text>客户反馈截图（选填）</text>
            <button class="btn ghost" size="mini" :disabled="busy" @click="pickImage('feedbackScreenshot')">{{ form.feedbackScreenshot ? '重新选择' : '选择图片' }}</button>
          </view>
          <view v-if="form.feedbackScreenshot" class="thumb-row">
            <view class="thumb-item">
              <image v-if="previews.feedbackScreenshot" :src="previews.feedbackScreenshot" mode="aspectFill" class="thumb-img" @click="previewLocalPhotos([previews.feedbackScreenshot], 0)" />
              <button v-else class="btn ghost" size="mini" @click="previewEvidenceImages([form.feedbackScreenshot])">预览图片</button>
              <text class="thumb-del" @click="removeSingleImage('feedbackScreenshot')">×</text>
            </view>
          </view>
        </template>
        <template v-if="form.stage === 'S5'">
          <input v-model="form.showingCode" class="input" placeholder="驻仓 P0 现场扫码确认的 SHOWING_CODE（必填）" />
          <view class="muted block">须由驻仓 P0 现场扫码核销真实客户后方可计件（小单先行 70 元）。</view>
        </template>
        <button class="btn primary block" :disabled="busy || !customers.length" :loading="busy" @click="submit">{{ busy ? '处理中…' : '提交动作' }}</button>
      </block>
    </view>
    <view v-if="!loading && !error" class="card">
      <view class="heading">计件规则</view>
      <view class="line muted"><text>动作</text><text>小客 / 中客 / 大客（元）</text></view>
      <view v-for="rule in rules" :key="rule.stageCode" class="line">
        <text>{{ rule.stageCode }} · {{ rule.stageName }}</text>
        <text>{{ rule.smallPrice }} / {{ rule.midPrice }} / {{ rule.largePrice }}</text>
      </view>
      <view v-if="!rules.length" class="muted">暂无生效规则</view>
    </view>
  </view>
</template>
<script>
import { appShareMixin } from '@/utils/share'
export default { mixins: [appShareMixin] }
</script>
<script setup>
import { ref, reactive, computed, watch } from 'vue'
import { onShow, onHide, onUnload } from '@dcloudio/uni-app'
import { bizApi, meApi, v3WorkbenchApi } from '@/api'
import { ACTION_STAGES, S2_PROFILE_FIELDS, validateActionDraft, buildActionPayload, parseActionEvidence, watermarkText, normalizeLocation, haversineMeters, describeActionError } from '@/utils/action-evidence.mjs'
import { watermarkPhoto } from '@/utils/action-watermark.js'

const records = ref([])
const pendingTeamActions = ref([])
const rules = ref([])
const error = ref('')
const loading = ref(false)
const statuses = { APPROVED: '已通过', PENDING_M_AUDIT: '待审核', REJECTED: '已驳回', FRAUD_VETOED: '核验未通过' }
const pending = computed(() => records.value.filter(r => r.auditStatus === 'PENDING_M_AUDIT').length)
const approved = computed(() => records.value.filter(r => r.auditStatus === 'APPROVED').length)
let request = 0
const expandedAuditId = ref(null)
const auditNotes = reactive({})
const playingAudioId = ref(null)
let audioCtx = null

function stopAudio() {
  if (audioCtx) {
    try { audioCtx.stop() } catch (_) {}
    try { audioCtx.destroy() } catch (_) {}
    audioCtx = null
  }
  playingAudioId.value = null
}

function evidenceOf(item) {
  return parseActionEvidence(item?.evidenceJson)
}

function toggleAuditDetail(id) {
  expandedAuditId.value = expandedAuditId.value === id ? null : id
}

const loadedOnce = ref(false)
function clear() {
  request++
  stopAudio()
  records.value = []
  pendingTeamActions.value = []
  rules.value = []
  loadedOnce.value = false
}
async function load() {
  const seq = ++request
  if (!loadedOnce.value) loading.value = true
  error.value = ''
  try {
    const [mine, prices] = await Promise.all([v3WorkbenchApi.myActions(), v3WorkbenchApi.actionRules()])
    if (seq !== request) return
    if (!Array.isArray(mine) || !Array.isArray(prices)) throw new Error('数据格式异常')
    records.value = mine
    rules.value = prices.filter(row => Number(row.enabled) === 1)
    loadedOnce.value = true
    if (typeof v3WorkbenchApi.pendingAudit === 'function') {
      v3WorkbenchApi.pendingAudit().then(list => {
        if (seq === request && Array.isArray(list)) pendingTeamActions.value = list
      }).catch(() => {})
    }
  } catch {
    if (seq === request && !loadedOnce.value) error.value = '未能读取本月记录，请检查登录状态后重试'
  } finally {
    if (seq === request) loading.value = false
  }
}
onShow(load)
onHide(stopAudio)
onUnload(clear)

const customers = ref([])
const busy = ref(false)
const profileFields = S2_PROFILE_FIELDS
const stageNames = ACTION_STAGES.map(item => `${item.code} ${item.name}`)
const form = reactive({
  stage: 'S1',
  customerId: null,
  customerName: '',
  contactPhone: '',
  brandShopName: '',
  creditCode: '',
  callDurationSec: '',
  estDailyOrders: '',
  callRecording: '',
  profile: Object.fromEntries(S2_PROFILE_FIELDS.map(field => [field.key, ''])),
  wechatScreenshot: '',
  shopScreenshot: '',
  deviceLocation: null,
  watermarkPhotos: [],
  auxEvidenceFile: '',
  quoteSummary: '',
  feedbackScreenshot: '',
  showingCode: ''
})
const previews = reactive({
  wechatScreenshot: '',
  shopScreenshot: '',
  watermarkPhotos: [],
  auxEvidenceFile: '',
  feedbackScreenshot: ''
})
const customerNames = computed(() => customers.value.map(item => item.name || `客户 #${item.id}`))
const stageName = computed(() => stageNames[ACTION_STAGES.findIndex(item => item.code === form.stage)])
const customerName = computed(() => customerNames.value[customers.value.findIndex(item => item.id === form.customerId)] || '请选择客户')
const customerLocation = ref(null)
const locationHint = computed(() => {
  if (customerLocation.value === null) return '请先选择客户'
  if (!customerLocation.value.registered) {
    return form.deviceLocation
      ? '该客户尚无基线坐标，本次首次拜访定位将随水印照提交经理 48h 核验，审核通过后自动沉淀为客户基线坐标'
      : '该客户尚无基线坐标，获取实时定位并拍齐水印照可直接提交首次拜访，经理核验通过后自动沉淀客户坐标'
  }
  if (!form.deviceLocation) return '提交前请到客户地址附近获取实时定位'
  const distance = Math.round(haversineMeters(form.deviceLocation.latitude, form.deviceLocation.longitude,
    Number(customerLocation.value.latitude), Number(customerLocation.value.longitude)))
  return distance <= 500 ? `当前位置距客户地址约 ${distance} 米，在 500 米以内（计件以服务端计算为准）` : `当前位置距客户地址约 ${distance} 米，超过 500 米不能计件`
})
async function loadCustomers() {
  try {
    const page = await bizApi.customers({ pageNo: 1, pageSize: 50 })
    customers.value = Array.isArray(page?.records) ? page.records : []
  } catch (_) {
    customers.value = []
  }
}
loadCustomers()
const operatorName = ref('')
const inviteCode = ref('')
meApi.me().then(me => {
  operatorName.value = me?.name || ''
  inviteCode.value = me?.inviteCode || ''
}).catch(() => {})
function copyInviteCode() {
  if (!inviteCode.value) return
  uni.setClipboardData({ data: inviteCode.value })
}
function goInvitePoster() {
  uni.navigateTo({ url: '/pages/invite/index' })
}
let locationRequest = 0
watch([() => form.customerId, () => form.stage], async ([customerId, stage]) => {
  const seq = ++locationRequest
  customerLocation.value = null
  form.deviceLocation = null
  form.watermarkPhotos = []
  previews.watermarkPhotos = []
  if (!customerId || stage !== 'S3') return
  try {
    const location = await v3WorkbenchApi.customerLocation(customerId)
    if (seq === locationRequest) customerLocation.value = location
  } catch (_) { /* 读取不到坐标时保持未登记提示 */ }
})
function onStageChange(event) {
  form.stage = ACTION_STAGES[Number(event.detail.value)].code
}
function onCustomerChange(event) {
  const item = customers.value[Number(event.detail.value)]
  form.customerId = item ? item.id : null
  form.customerName = item ? item.name : ''
  if (item) {
    if (!form.contactPhone && item.phone) form.contactPhone = item.phone
    if (!form.brandShopName && item.brandName) form.brandShopName = item.brandName
    if (item.creditCode) {
      form.creditCode = item.creditCode
      if (!form.profile.creditCode) form.profile.creditCode = item.creditCode
    }
  }
}
function ensurePrivacyAuthorized() {
  return new Promise((resolve, reject) => {
    if (typeof wx === 'undefined' || typeof wx.requirePrivacyAuthorize !== 'function') return resolve()
    wx.requirePrivacyAuthorize({
      success: () => resolve(),
      fail: err => {
        const msg = String(err?.errMsg || '')
        if (/disagree|deny|cancel/i.test(msg)) {
          return reject(new Error('请先同意小程序隐私保护指引后再拍照或选图'))
        }
        resolve()
      }
    })
  })
}
function chooseFile(options) {
  return ensurePrivacyAuthorized().then(() => new Promise((resolve, reject) => uni.chooseMessageFile({ count: 1, type: 'file', ...options, success: resolve, fail: reject })))
}
function pickMediaPaths({ count, sourceType }) {
  return new Promise((resolve, reject) => {
    if (typeof uni.chooseMedia === 'function') {
      uni.chooseMedia({
        count,
        mediaType: ['image'],
        sizeType: ['compressed'],
        sourceType,
        success: res => {
          const paths = (res?.tempFiles || []).map(item => item?.tempFilePath || item?.path).filter(Boolean)
          resolve(paths)
        },
        fail: reject
      })
      return
    }
    uni.chooseImage({
      count,
      sizeType: ['compressed'],
      sourceType,
      success: res => resolve((res?.tempFilePaths || []).filter(Boolean)),
      fail: reject
    })
  })
}
async function chooseImage() {
  await ensurePrivacyAuthorized()
  return pickMediaPaths({ count: 1, sourceType: ['album', 'camera'] })
}
async function choosePhotos(count) {
  await ensurePrivacyAuthorized()
  return pickMediaPaths({ count, sourceType: ['camera'] })
}
async function run(task) {
  busy.value = true
  try { await task() } catch (error) {
    const rawMsg = String(error?.message || error?.errMsg || '')
    if (/cancel/i.test(rawMsg) && !/隐私/.test(rawMsg)) return
    uni.showToast({ title: describeActionError(error), icon: 'none', duration: 3000 })
  } finally { busy.value = false }
}
function pickRecording() {
  return run(async () => {
    const picked = await chooseFile({ extension: ['mp3', 'm4a', 'aac', 'amr', 'wav'] })
    const uploaded = await v3WorkbenchApi.uploadActionEvidence(picked.tempFiles[0].path, 'audio')
    form.callRecording = uploaded.reference
  })
}
function pickImage(field) {
  return run(async () => {
    const paths = await chooseImage()
    const localPath = paths[0]
    if (!localPath) return
    const uploaded = await v3WorkbenchApi.uploadActionEvidence(localPath, 'image')
    form[field] = uploaded.reference
    previews[field] = localPath
  })
}
function removeSingleImage(field) {
  form[field] = ''
  previews[field] = ''
}
function previewLocalPhotos(urls, index = 0) {
  const list = (urls || []).filter(Boolean)
  if (!list.length) return
  uni.previewImage({ current: list[index] || list[0], urls: list })
}
function previewWatermark(index = 0) {
  if (previews.watermarkPhotos.length === form.watermarkPhotos.length && previews.watermarkPhotos.every(Boolean)) {
    return previewLocalPhotos(previews.watermarkPhotos, index)
  }
  return previewEvidenceImages(form.watermarkPhotos)
}
function removeWatermarkPhoto(index) {
  form.watermarkPhotos.splice(index, 1)
  previews.watermarkPhotos.splice(index, 1)
}
function pickWatermarkPhotos() {
  return run(async () => {
    if (!form.deviceLocation) throw new Error('请先获取实时定位，再拍摄水印照')
    const remain = Math.max(0, 6 - form.watermarkPhotos.length)
    if (remain <= 0) throw new Error('最多上传 6 张现场水印照')
    const paths = await choosePhotos(Math.min(3, remain))
    if (!paths.length) return
    const text = watermarkText({ time: form.deviceLocation.recordedAt, latitude: form.deviceLocation.latitude,
      longitude: form.deviceLocation.longitude, operator: operatorName.value || '招商业务员', customerName: form.customerName })
    const references = []
    const markedPaths = []
    for (const path of paths) {
      const marked = await watermarkPhoto(path, text)
      const uploaded = await v3WorkbenchApi.uploadActionEvidence(marked, 'image')
      references.push(uploaded.reference)
      markedPaths.push(marked)
    }
    form.watermarkPhotos = [...form.watermarkPhotos, ...references]
    previews.watermarkPhotos = [...previews.watermarkPhotos, ...markedPaths]
  })
}
function openCurrentLocationMap() {
  if (!form.deviceLocation) return
  uni.openLocation({
    latitude: Number(form.deviceLocation.latitude),
    longitude: Number(form.deviceLocation.longitude),
    name: form.customerName ? `${form.customerName}（现场定位）` : '当前实时定位',
    address: `定位时间 ${form.deviceLocation.recordedAt}`,
    scale: 17
  })
}
function openCustomerLocationMap() {
  if (!customerLocation.value?.registered) return
  uni.openLocation({
    latitude: Number(customerLocation.value.latitude),
    longitude: Number(customerLocation.value.longitude),
    name: form.customerName || '客户登记地址',
    scale: 17
  })
}
function openAuditLocationMap(loc, name) {
  if (!loc || loc.latitude == null || loc.longitude == null) return
  uni.openLocation({
    latitude: Number(loc.latitude),
    longitude: Number(loc.longitude),
    name: name ? `${name}（业务员打卡位置）` : '业务员打卡位置',
    address: loc.recordedAt ? `定位时间 ${loc.recordedAt}` : '',
    scale: 17
  })
}
function locate() {
  return run(async () => {
    const result = await new Promise((resolve, reject) => uni.getLocation({
      type: 'gcj02', isHighAccuracy: true, highAccuracyExpireTime: 4000, success: resolve,
      fail: error => reject(new Error(/auth|deny|denied/.test(error?.errMsg || '')
        ? '未授权定位，请在小程序设置中允许定位后再试' : '未能获取实时定位，未定位不计件'))
    }))
    const location = normalizeLocation(result)
    if (!location) throw new Error('未能获取实时定位，未定位不计件')
    form.deviceLocation = location
    form.watermarkPhotos = []
    previews.watermarkPhotos = []
  })
}
function togglePlayAudio(actionId, fileRef) {
  if (playingAudioId.value === actionId) {
    stopAudio()
    return
  }
  return run(async () => {
    stopAudio()
    const localSrc = await v3WorkbenchApi.downloadEvidenceFile(fileRef)
    const ctx = uni.createInnerAudioContext()
    audioCtx = ctx
    playingAudioId.value = actionId
    ctx.src = localSrc
    ctx.onEnded(() => { if (audioCtx === ctx) stopAudio() })
    ctx.onError(err => {
      if (audioCtx === ctx) stopAudio()
      const suffix = err?.errCode ? `(${err.errCode})` : ''
      uni.showToast({ title: `录音播放失败${suffix}，请稍后重试`, icon: 'none' })
    })
    ctx.play()
  })
}

function previewEvidenceImages(fileRefs) {
  const refs = (fileRefs || []).filter(Boolean)
  if (!refs.length) return
  return run(async () => {
    const urls = []
    for (const refItem of refs) {
      urls.push(await v3WorkbenchApi.downloadEvidenceFile(refItem))
    }
    uni.previewImage({ current: urls[0], urls })
  })
}

function promptAuditRemark(approve, initialNote) {
  return new Promise(resolve => {
    uni.showModal({
      title: approve ? '确认审核通过' : '填写驳回原因',
      editable: true,
      content: initialNote || '',
      placeholderText: approve ? '选填审核备注（默认：直营经理48h审核通过）' : '请填写驳回原因（必填）',
      success: res => {
        if (!res.confirm) return resolve(null)
        resolve(String(res.content || '').trim())
      },
      fail: () => resolve(null)
    })
  })
}

function auditTeamAction(item, approve) {
  return run(async () => {
    let note = String(auditNotes[item.id] || '').trim()
    if (!note) {
      const entered = await promptAuditRemark(approve, '')
      if (entered === null) return
      note = entered
    }
    if (!approve && !note) {
      uni.showToast({ title: '驳回时请填写具体驳回原因', icon: 'none' })
      return
    }
    const finalNote = note || (approve ? '直营经理48h审核通过' : '证据不足驳回')
    await v3WorkbenchApi.auditAction(item.id, { approve, note: finalNote })
    auditNotes[item.id] = ''
    if (expandedAuditId.value === item.id) expandedAuditId.value = null
    uni.showToast({ title: approve ? '已审核通过' : '已驳回', icon: 'none' })
    await load()
  })
}
function submit() {
  const check = validateActionDraft(form.stage, form)
  if (!check.ok) return uni.showToast({ title: check.error, icon: 'none', duration: 3000 })
  return run(async () => {
    const saved = await v3WorkbenchApi.submitAction(buildActionPayload(form.stage, form))
    uni.showToast({ title: `已提交，等待审核（#${saved?.id ?? ''}）`, icon: 'none' })
    form.contactPhone = ''
    form.callDurationSec = ''
    form.estDailyOrders = ''
    form.callRecording = ''
    form.profile = Object.fromEntries(S2_PROFILE_FIELDS.map(field => [field.key, '']))
    form.wechatScreenshot = ''
    form.shopScreenshot = ''
    form.deviceLocation = null
    form.watermarkPhotos = []
    form.auxEvidenceFile = ''
    form.quoteSummary = ''
    form.feedbackScreenshot = ''
    form.showingCode = ''
    previews.wechatScreenshot = ''
    previews.shopScreenshot = ''
    previews.watermarkPhotos = []
    previews.auxEvidenceFile = ''
    previews.feedbackScreenshot = ''
    await load()
  })
}
</script>
<style scoped>
.heading { font-size:34rpx; font-weight:700; margin-bottom:16rpx }
.block { display:block; margin:16rpx 0 }
.btn.primary { background:var(--park-blue); color:#fff; font-size:28rpx }
.field { display:flex; align-items:center; justify-content:space-between; gap:20rpx; padding:20rpx 0; font-size:26rpx; border-top:1rpx solid #e8edf4 }
.input { box-sizing:border-box; width:100%; margin:14rpx 0; padding:18rpx 22rpx; border-radius:14rpx; background:#f1f7ff; font-size:27rpx }
.stats,.line { display:flex; align-items:center; justify-content:space-between; gap:20rpx; padding:24rpx 0 }
.stats { text-align:center; background:#f1f7ff; margin:24rpx 0; border-radius:18rpx; padding:24rpx 32rpx; font-size:25rpx }
.value { font-size:40rpx; color:var(--park-blue); font-weight:700; margin-top:12rpx }
.line { border-top:1rpx solid #e8edf4; font-size:26rpx; overflow-wrap:anywhere }
.line text:last-child { flex-shrink:0 }
.invite-banner { background:#f8fbff; border:1rpx solid #dbeafe }
.invite-row { display:flex; align-items:center; justify-content:space-between; gap:16rpx; margin-bottom:16rpx }
.invite-badge { font-size:34rpx; font-weight:700; letter-spacing:3rpx; color:#1d4ed8; font-family:monospace; flex-shrink:0 }
.invite-actions { display:flex; gap:16rpx }
.audit-btns { display:flex; gap:12rpx; flex-shrink:0; margin-top:12rpx }
.audit-card { border-top:1rpx solid #e8edf4; padding:22rpx 0 }
.audit-head { display:flex; align-items:flex-start; justify-content:space-between; gap:16rpx }
.audit-meta { min-width:0; flex:1 }
.audit-title { font-size:28rpx; font-weight:650; color:var(--park-ink) }
.audit-evidence { margin-top:14rpx; padding:16rpx 18rpx; border-radius:14rpx; background:#f6f9ff; border:1rpx solid #e2ecff }
.ev-line { font-size:24rpx; color:#334155; line-height:1.65; word-break:break-all }
.ev-warn { color:#b45309; font-weight:600 }
.ev-profile { margin-bottom:10rpx }
.ev-actions { display:flex; flex-wrap:wrap; gap:10rpx; margin-top:10rpx }
.audit-note-input { margin:12rpx 0 0; font-size:25rpx }
.loc-card { margin:6rpx 0 14rpx; padding:16rpx 18rpx; border-radius:14rpx; background:#f0fdf4; border:1rpx solid #bbf7d0 }
.loc-line { font-size:24rpx; color:#166534; line-height:1.6 }
.loc-actions { display:flex; flex-wrap:wrap; gap:12rpx; margin-top:10rpx }
.thumb-row { display:flex; flex-wrap:wrap; gap:16rpx; padding:8rpx 0 14rpx }
.thumb-item { position:relative; width:148rpx; height:148rpx; border-radius:12rpx; overflow:hidden; border:1rpx solid #dbeafe; background:#f8fafc }
.thumb-img { width:100%; height:100% }
.thumb-del { position:absolute; top:4rpx; right:4rpx; width:36rpx; height:36rpx; line-height:34rpx; text-align:center; border-radius:50%; background:rgba(15,23,42,0.72); color:#fff; font-size:26rpx; font-weight:700 }
</style>
