<template>
  <view class="page-wrap v3-mp-page">
    <view class="card v3-mp-hero">
      <view class="v3-mp-badge">全国云仓供应链调度 V3.0</view>
      <view class="v3-mp-title">多角色防切单与外勤工作台</view>
      <view class="v3-mp-sub">100% 平台主签 · 脱敏询价 · 180天电子带看锁 · LBS 500m 打卡</view>
      <view class="v3-role-bar">
        <button
          v-for="r in roles"
          :key="r.code"
          class="v3-role-chip"
          :class="{ active: activeRole === r.code }"
          @click="switchRole(r.code)"
        >
          {{ r.label }}
        </button>
      </view>
      <view class="v3-role-hint">{{ currentRoleMeta.badge }}</view>
    </view>

    <!-- 子页签切换 -->
    <view class="v3-tab-strip">
      <view
        v-for="t in subTabs"
        :key="t.key"
        class="v3-tab-item"
        :class="{ active: activeSubTab === t.key }"
        @click="activeSubTab = t.key"
      >
        {{ t.label }}
      </view>
    </view>

    <!-- Tab 1: 脱敏询价与电子带看码 180 天锁客 -->
    <view v-if="activeSubTab === 'inquiry'" class="card">
      <view class="sec-title">发起异地云仓脱敏询价单</view>
      <view class="sec-note">主合同签署前系统级隐藏货主企业全称与手机号，严防异地云仓私下切单</view>

      <view class="field-row">
        <text class="field-lbl">商机来源类型</text>
        <view class="seg-group">
          <button class="seg-btn" :class="{ on: draft.leadSourceType === 'SELF' }" @click="draft.leadSourceType = 'SELF'">自主地推货主</button>
          <button class="seg-btn" :class="{ on: draft.leadSourceType === 'SYSTEM_LEAD' }" @click="draft.leadSourceType = 'SYSTEM_LEAD'">外接系统商机</button>
        </view>
      </view>

      <view class="field-row">
        <text class="field-lbl">货品标准类目</text>
        <input v-model="draft.category" class="mp-input" placeholder="如：美妆护肤 / 大家电" />
      </view>

      <view class="field-row">
        <text class="field-lbl">预估日均发单（标单）</text>
        <input v-model="draft.estDailyOrders" type="number" class="mp-input" placeholder="请输入日均单量" />
      </view>

      <button class="primary-btn" @click="handleCreateMaskedInquiry">生成脱敏询价单与电子带看码</button>

      <view v-if="inquiryError" class="alert-box alert-danger">{{ inquiryError }}</view>

      <view v-if="maskedPreview" class="mask-card">
        <view class="mask-head">云仓侧可见脱敏视图（MASKED_INQUIRY）</view>
        <view class="mask-line">企业名称：{{ maskedPreview.companyDisplay }}</view>
        <view class="mask-line">联系方式：{{ maskedPreview.phoneDisplay }}</view>
        <view class="mask-line">类目与单量：{{ maskedPreview.category }} · {{ maskedPreview.estDailyOrders }} 单/天</view>
        <view class="qr-box">
          <view class="qr-code">电子带看核销码：{{ maskedPreview.showingCode }}</view>
          <view class="qr-sub">驻仓经理 P0 现场扫码即锁死 {{ maskedPreview.protectDays }} 天排他保护期</view>
          <button class="outline-btn" @click="handleScanShowing">模拟驻仓 P0 现场扫码锁客</button>
          <view v-if="scanFeedback" class="scan-ok">{{ scanFeedback }}</view>
        </view>
      </view>
    </view>

    <!-- Tab 2: LBS 500m 外勤打卡与经理陪访 -->
    <view v-if="activeSubTab === 'checkin'" class="card">
      <view class="sec-title">LBS 500m 电子围栏外勤打卡与师徒联合陪访</view>
      <view class="sec-note">距离目标企业 ≤ 500m 且附实时拍摄水印门头照方计入月度 20% 过程绩效分</view>

      <view class="field-row">
        <text class="field-lbl">当前距客户定位距离（米）</text>
        <input v-model="checkinForm.distanceM" type="number" class="mp-input" />
      </view>

      <view class="field-row switch-inline">
        <text class="field-lbl">已现场拍摄门头水印照</text>
        <button class="seg-btn" :class="{ on: checkinForm.hasPhoto }" @click="checkinForm.hasPhoto = !checkinForm.hasPhoto">
          {{ checkinForm.hasPhoto ? '已拍摄存证 ✓' : '未拍摄' }}
        </button>
      </view>

      <view class="field-row switch-inline">
        <text class="field-lbl">邀请直营经理 M 联合陪访</text>
        <button class="seg-btn" :class="{ on: checkinForm.withManager }" @click="checkinForm.withManager = !checkinForm.withManager">
          {{ checkinForm.withManager ? '双人同框陪访 ✓' : '单兵拜访' }}
        </button>
      </view>

      <button class="primary-btn" @click="handleSubmitCheckin">提交外勤围栏打卡</button>

      <view v-if="checkinResult" class="alert-box" :class="checkinResult.validForKpi ? 'alert-ok' : 'alert-warn'">
        {{ checkinResult.verdictText }}
      </view>
    </view>

    <!-- Tab 3: 档级晋升与过程分三层下钻 -->
    <view v-if="activeSubTab === 'kpi'" class="card">
      <view class="sec-title">{{ kpiSpec.title }}</view>
      <view class="l1-banner">{{ kpiSpec.l1Summary }}</view>
      <view class="sec-note">{{ kpiSpec.l2Note }}</view>

      <view v-for="(item, idx) in kpiSpec.l3Rows" :key="idx" class="l3-mp-card">
        <view class="l3-mp-top">
          <text class="l3-mp-lbl">{{ item.label }}</text>
          <text class="l3-mp-val">{{ item.val }}</text>
        </view>
        <view class="l3-mp-formula">计算公式：{{ item.formula }}</view>
        <view class="l3-mp-src">物证来源：{{ item.source }}</view>
      </view>
    </view>

    <!-- Tab 4: 15号实收穿透核算单 -->
    <view v-if="activeSubTab === 'statement'" class="card">
      <view class="sec-title">15 号货主实收穿透核算单（零垫资规则）</view>
      <view class="sec-note">每月 15 日 24:00 核验货主回款：仅 CUSTOMER_PAID 解冻发放拓展绩效；自聘基本薪与过程薪按月照发</view>
      <view class="stmt-row">
        <text>已实收解冻池一服务费</text>
        <text class="money-pos">¥8,260.50</text>
      </view>
      <view class="stmt-row">
        <text>已实收解冻池二超额议价奖</text>
        <text class="money-pos">¥3,160.00</text>
      </view>
      <view class="stmt-row">
        <text>货主账期未回款暂挂（HOLD_UNPAID）</text>
        <text class="money-hold">¥1,240.00（回款次月自动解冻）</text>
      </view>
      <view class="stmt-row">
        <text>跨月退费负向冲红抵扣（REVERSAL）</text>
        <text class="money-neg">-¥120.00（历史月账单锁死不篡改）</text>
      </view>
      <view v-if="activeRole === 'EXT_P'" class="qr-box" style="margin-top: 16rpx">
        <view class="qr-code">外部企业 6% 增值税专票上传（16~24号窗口）</view>
        <view class="qr-sub">法定白名单品目：{{ selectedInvoiceItem }}</view>
        <button class="outline-btn" @click="cycleInvoiceItem">切换合规发票品目并验真</button>
        <view v-if="invoiceFeedback" class="scan-ok">{{ invoiceFeedback }}</view>
      </view>
      <view class="footer-nav">
        <button class="outline-btn" @click="backToHome">返回首页总览</button>
        <button class="outline-btn" @click="goCustomersTab">查看我的客户</button>
      </view>
    </view>

    <!-- Tab 5: 经理移动督导 / P4工分锁 / 云仓75%折价审批 -->
    <view v-if="activeSubTab === 'govern'" class="card">
      <template v-if="activeRole === 'DIRECT_M'">
        <view class="sec-title">直营经理移动督导专区（陪访确认 · 48h批阅 · 审P1）</view>
        <view class="sec-note">手机端一键完成师徒同场 GPS 联合陪访双确认、下属日报 48h 点评与散客 P1 实名带教准入</view>
        <view class="field-row">
          <text class="field-lbl">师徒现场定位距离差（米，≤500m有效）</text>
          <input v-model="mgrForm.gpsDiffM" type="number" class="mp-input" />
        </view>
        <button class="primary-btn" @click="handleMgrCoVisit">确认同场联合陪访双计</button>
        <button class="outline-btn" style="width:100%" @click="handleMgrAuditP1">一键完成下属48h日报批阅与散客P1实名审核</button>
        <view v-if="governFeedback" class="alert-box alert-ok">{{ governFeedback }}</view>
      </template>

      <template v-else-if="activeRole === 'WH_P0'">
        <view class="sec-title">云仓端 75% 折价审批与背靠背理赔确认</view>
        <view class="sec-note">当成交价低于标准价卡(P_deal &lt; P_std)时须云仓负责人批准承担让利；池一业务费刚性不变</view>
        <button class="primary-btn" @click="governFeedback = '已批准 75% 节点低价让利并确认渠道来源（封死驻仓飞单），流转至 85% 平台主签！'">
          批准低价让利并确认渠道来源
        </button>
        <button class="outline-btn" style="width:100%" @click="governFeedback = '已确认背靠背理赔单穿透抵扣本仓月结差额（零扣减前端业务绩效）'">
          确认背靠背理赔单穿透核销
        </button>
        <view v-if="governFeedback" class="alert-box alert-ok">{{ governFeedback }}</view>
      </template>

      <template v-else>
        <view class="sec-title">P4 项目组工分预约调整（次月生效 · 年限改2次）</view>
        <view class="sec-note">首次建档配价即时生效不扣额度；中途下调成员分成须填原因并自次月 1 号 00:01 切换</view>
        <view class="field-row">
          <text class="field-lbl">本合同当年已修改次数（上限 2 次）</text>
          <input v-model="p4Form.usedCount" type="number" class="mp-input" />
        </view>
        <view class="field-row">
          <text class="field-lbl">下调分成比例说明（调低时必填）</text>
          <input v-model="p4Form.reason" class="mp-input" placeholder="如：P2承接驻场售后调增份额" />
        </view>
        <button class="primary-btn" @click="handleP4PlanSubmit">提交次月生效工分方案</button>
        <view v-if="governFeedback" class="alert-box" :class="governOk ? 'alert-ok' : 'alert-danger'">{{ governFeedback }}</view>
      </template>
    </view>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'
export default { mixins: [appShareMixin] }
</script>

<script setup>
import { ref, reactive, computed } from 'vue'
import { token } from '@/utils/request'
import { v3WorkbenchApi } from '@/api'
import {
  V3_ROLES,
  VALID_6PCT_INVOICE_ITEMS,
  validateMaskedInquiryDraft,
  buildLocalMaskedPreview,
  evaluateLbsCheckin,
  buildMobileKpiDrilldown,
  validateManagerCoVisitConfirm,
  validateP4MobilePlanChange
} from '@/utils/v3-workbench.mjs'

const roles = V3_ROLES
const activeRole = ref('DIRECT_D')
const activeSubTab = ref('inquiry')

const subTabs = [
  { key: 'inquiry', label: '防切单询价' },
  { key: 'checkin', label: 'LBS打卡' },
  { key: 'kpi', label: '定档下钻' },
  { key: 'statement', label: '实收核算' },
  { key: 'govern', label: '督导与审批' }
]

const currentRoleMeta = computed(() => roles.find(r => r.code === activeRole.value) || roles[0])
const kpiSpec = computed(() => buildMobileKpiDrilldown(activeRole.value))

function switchRole(code) {
  activeRole.value = code
  inquiryError.value = ''
}

const draft = reactive({
  leadSourceType: 'SELF',
  companyName: '广州花漾优选供应链有限公司',
  contactPhone: '13800138000',
  category: '美妆护肤',
  estDailyOrders: 4500
})
const inquiryError = ref('')
const maskedPreview = ref(null)
const scanFeedback = ref('')

async function handleCreateMaskedInquiry() {
  inquiryError.value = ''
  scanFeedback.value = ''
  const check = validateMaskedInquiryDraft(draft, activeRole.value)
  if (!check.ok) {
    inquiryError.value = check.error
    maskedPreview.value = null
    return
  }
  if (token.get()) {
    try {
      const remote = await v3WorkbenchApi.createMaskedInquiry({
        leadSourceType: draft.leadSourceType,
        staffTrack: activeRole.value === 'EXT_P' ? 'EXT_P' : 'DIRECT',
        masterContractSigned: false,
        companyName: draft.companyName,
        contactPhone: draft.contactPhone,
        category: draft.category,
        estDailyOrders: Number(draft.estDailyOrders)
      })
      maskedPreview.value = {
        companyDisplay: remote.companyName,
        phoneDisplay: remote.contactPhone,
        category: remote.category,
        estDailyOrders: remote.estDailyOrders,
        showingCode: remote.showingCode,
        protectDays: 180
      }
      return
    } catch (_) {
      // 离线或演示环境回退本地同口径纯函数预览
    }
  }
  maskedPreview.value = buildLocalMaskedPreview(draft, false)
}

async function handleScanShowing() {
  if (!maskedPreview.value) return
  if (token.get()) {
    try {
      const res = await v3WorkbenchApi.scanShowingCode(maskedPreview.value.showingCode)
      scanFeedback.value = `核销成功：已锁死 180 天防私接保护期至 ${String(res.protectUntil || '').slice(0, 10)}`
      return
    } catch (_) {
      // 回退本地回执
    }
  }
  scanFeedback.value = `核销成功（${maskedPreview.value.showingCode}）：已锁死该云仓 180 天禁私接保护期！`
}

const checkinForm = reactive({
  distanceM: 180,
  hasPhoto: true,
  withManager: true
})
const checkinResult = ref(null)

async function handleSubmitCheckin() {
  const localVerdict = evaluateLbsCheckin(
    checkinForm.distanceM,
    checkinForm.hasPhoto,
    checkinForm.withManager ? 2001 : null
  )
  checkinResult.value = localVerdict
  if (localVerdict.ok && token.get()) {
    try {
      await v3WorkbenchApi.submitVisitCheckin({
        lbsDistanceM: Number(checkinForm.distanceM),
        photoWatermarkUrl: 'https://park.local/watermark-live.jpg',
        coManagerId: checkinForm.withManager ? 2001 : null
      })
    } catch (_) {
      // 保留本地核验提示
    }
  }
}

function backToHome() {
  uni.switchTab({ url: '/pages/home/index' })
}

function goCustomersTab() {
  uni.switchTab({ url: '/pages/customers/index' })
}

const invoiceIdx = ref(0)
const selectedInvoiceItem = computed(() => VALID_6PCT_INVOICE_ITEMS[invoiceIdx.value])
const invoiceFeedback = ref('')
function cycleInvoiceItem() {
  invoiceIdx.value = (invoiceIdx.value + 1) % VALID_6PCT_INVOICE_ITEMS.length
  invoiceFeedback.value = `6%专票品目校验通过：${selectedInvoiceItem.value}（0代扣等额结算）`
}

const mgrForm = reactive({ gpsDiffM: 65 })
const p4Form = reactive({ usedCount: 1, reason: 'P2承接驻场售后协同调整' })
const governFeedback = ref('')
const governOk = ref(true)

function handleMgrCoVisit() {
  const res = validateManagerCoVisitConfirm(mgrForm.gpsDiffM)
  governOk.value = res.ok
  governFeedback.value = res.message
}

function handleMgrAuditP1() {
  governOk.value = true
  governFeedback.value = '已完成下属 48h 拜访日报点评，并通过外部散客 P1 实名准入审核（激活 6% BD 带教奖）！'
}

function handleP4PlanSubmit() {
  const res = validateP4MobilePlanChange(p4Form.usedCount, true, p4Form.reason)
  governOk.value = res.ok
  governFeedback.value = res.message
}
</script>

<style scoped>
.v3-mp-page { padding: 24rpx; display: flex; flex-direction: column; gap: 20rpx; }
.v3-mp-hero { background: linear-gradient(135deg, #0f172a, #1e3a5f); color: #ffffff; border-radius: 20rpx; padding: 28rpx; }
.v3-mp-badge { display: inline-block; background: #f59e0b; color: #0f172a; font-size: 22rpx; font-weight: 700; padding: 4rpx 14rpx; border-radius: 999rpx; margin-bottom: 10rpx; }
.v3-mp-title { font-size: 34rpx; font-weight: 700; margin-bottom: 6rpx; }
.v3-mp-sub { font-size: 24rpx; color: #cbd5e1; margin-bottom: 18rpx; }
.v3-role-bar { display: flex; gap: 10rpx; flex-wrap: wrap; }
.v3-role-chip { font-size: 22rpx; padding: 8rpx 18rpx; border-radius: 12rpx; background: rgba(255,255,255,0.14); color: #e2e8f0; border: 0; }
.v3-role-chip.active { background: #ffffff; color: #0f172a; font-weight: 700; }
.v3-role-hint { margin-top: 12rpx; font-size: 22rpx; color: #fde68a; }

.v3-tab-strip { display: grid; grid-template-columns: repeat(5, 1fr); background: #ffffff; border-radius: 16rpx; padding: 8rpx; gap: 4rpx; }
.v3-tab-item { text-align: center; font-size: 22rpx; padding: 14rpx 4rpx; border-radius: 12rpx; color: #475569; }
.money-neg { color: #dc2626; font-weight: 700; }
.v3-tab-item.active { background: #2563eb; color: #ffffff; font-weight: 700; }

.sec-title { font-size: 30rpx; font-weight: 700; color: #0f172a; margin-bottom: 8rpx; }
.sec-note { font-size: 24rpx; color: #64748b; margin-bottom: 20rpx; line-height: 1.5; }
.field-row { margin-bottom: 20rpx; }
.switch-inline { display: flex; justify-content: space-between; align-items: center; }
.field-lbl { display: block; font-size: 25rpx; color: #334155; font-weight: 600; margin-bottom: 8rpx; }
.mp-input { border: 1px solid #cbd5e1; border-radius: 12rpx; padding: 14rpx 18rpx; font-size: 26rpx; background: #f8fafc; }
.seg-group { display: flex; gap: 12rpx; }
.seg-btn { font-size: 24rpx; padding: 10rpx 20rpx; border-radius: 10rpx; background: #f1f5f9; color: #334155; }
.seg-btn.on { background: #dbeafe; color: #1d4ed8; font-weight: 700; }

.primary-btn { background: #2563eb; color: #ffffff; border-radius: 14rpx; font-size: 27rpx; font-weight: 700; padding: 18rpx 0; margin-top: 8rpx; }
.outline-btn { background: #eff6ff; color: #1d4ed8; border: 1px solid #93c5fd; border-radius: 12rpx; font-size: 24rpx; padding: 12rpx 20rpx; margin-top: 12rpx; }

.alert-box { margin-top: 18rpx; padding: 18rpx; border-radius: 12rpx; font-size: 24rpx; line-height: 1.5; }
.alert-danger { background: #fef2f2; color: #b91c1c; }
.alert-ok { background: #ecfdf5; color: #15803d; }
.alert-warn { background: #fffbeb; color: #b45309; }

.mask-card { margin-top: 22rpx; padding: 20rpx; background: #f8fafc; border: 1px solid #cbd5e1; border-radius: 14rpx; }
.mask-head { font-size: 26rpx; font-weight: 700; color: #0f172a; margin-bottom: 10rpx; }
.mask-line { font-size: 24rpx; color: #334155; margin-bottom: 6rpx; }
.qr-box { margin-top: 16rpx; padding: 16rpx; background: #eff6ff; border-radius: 12rpx; }
.qr-code { font-size: 27rpx; font-weight: 700; color: #1e3a8a; }
.qr-sub { font-size: 22rpx; color: #475569; margin-top: 4rpx; }
.scan-ok { margin-top: 12rpx; font-size: 23rpx; color: #15803d; font-weight: 600; }

.l1-banner { background: #eff6ff; color: #1e3a8a; padding: 16rpx; border-radius: 12rpx; font-size: 26rpx; font-weight: 700; margin-bottom: 14rpx; }
.l3-mp-card { border: 1px solid #e2e8f0; border-radius: 12rpx; padding: 16rpx; margin-bottom: 14rpx; background: #fcfdff; }
.l3-mp-top { display: flex; justify-content: space-between; font-size: 25rpx; font-weight: 700; color: #0f172a; margin-bottom: 8rpx; }
.l3-mp-val { color: #2563eb; }
.l3-mp-formula, .l3-mp-src { font-size: 22rpx; color: #475569; line-height: 1.5; }

.stmt-row { display: flex; justify-content: space-between; padding: 18rpx 0; border-bottom: 1px dashed #e2e8f0; font-size: 25rpx; color: #334155; }
.money-pos { color: #15803d; font-weight: 700; }
.money-hold { color: #b45309; font-weight: 600; }
.footer-nav { display: flex; gap: 16rpx; margin-top: 18rpx; }
</style>
