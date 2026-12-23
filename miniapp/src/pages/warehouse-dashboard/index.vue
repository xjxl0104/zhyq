<template>
  <view class="page-wrap">
    <view class="wh-topbar"><button class="switch-role pressable" @click="switchRole">切换身份 ›</button></view>
    <WarehouseDashboard :profile="profile" :stats="stats" :loading="loading" :error="error" @open="go" @refresh="load" />
    <view v-if="showingEnabled" class="card notice-strip">
      <view class="wh-showing-head">
        <text class="wh-section-title">客户带看核销</text>
        <view class="wh-showing-btns">
          <button size="mini" :disabled="confirmingShowing" @click="scanShowing">扫码</button>
          <button size="mini" :disabled="confirmingShowing" @click="enterShowing">输入带看码</button>
        </view>
      </view>
      <view v-if="pendingShowingCode" class="wh-showing-confirm">
        <view class="wh-note">待核销带看码：<text class="wh-code">{{ pendingShowingCode }}</text></view>
        <view class="wh-confirm-check">
          <switch :checked="p0RealConfirmed" color="#2b55e6" @change="onP0RealChange" />
          <text class="wh-confirm-label" @click="toggleP0RealConfirmed">我已现场核实到场客户为真实决策人（非凑数）</text>
        </view>
        <view class="wh-showing-btns">
          <button size="mini" :disabled="confirmingShowing" @click="cancelPendingShowing">取消</button>
          <button size="mini" type="primary" :disabled="confirmingShowing || !p0RealConfirmed" @click="submitConfirmShowing">
            {{ confirmingShowing ? '核销中…' : '确认核销带看码' }}
          </button>
        </view>
      </view>
    </view>
    <view v-if="showingEnabled" class="card">
      <view class="wh-showing-head">
        <text class="wh-section-title">待报价脱敏询价（{{ v3Inquiries.length }}）</text>
        <button size="mini" :disabled="inquiriesLoading" @click="loadV3Inquiries">刷新</button>
      </view>
      <view v-if="!v3Inquiries.length" class="wh-note">暂无待报价脱敏询价</view>
      <view v-for="inq in v3Inquiries" :key="inq.id" class="wh-inquiry-item">
        <view class="wh-note">
          #{{ inq.id }} · {{ inq.category || '电商货盘' }} · 日均 {{ inq.estDailyOrders ?? '—' }} 单
          <text v-if="inq.avgWeightKg != null"> · 均重 {{ inq.avgWeightKg }}kg</text>
        </view>
        <view v-if="quotingInquiryId === inq.id" class="wh-quote-form">
          <input v-model="quoteDraft.quotedUnitPrice" class="wh-quote-input" type="digit" placeholder="填写标准单票报价（元/单）" />
          <input v-model="quoteDraft.quoteNote" class="wh-quote-input" placeholder="选填报价备注（如含耗材/揽收时效）" />
          <view class="wh-showing-btns">
            <button size="mini" :disabled="quotingBusy" @click="quotingInquiryId = null">取消</button>
            <button size="mini" type="primary" :disabled="quotingBusy" @click="submitInquiryQuote(inq)">提交报价</button>
          </view>
        </view>
        <view v-else class="wh-showing-btns">
          <button size="mini" @click="openInquiryQuote(inq)">2h 脱敏核价</button>
        </view>
      </view>
    </view>
    <view v-if="expansionEnabled && expansionCustomers.length" class="card">
      <view>分仓承接客户</view>
      <view v-for="item in expansionCustomers" :key="item.expansionId" class="wh-note">
        <view>{{ item.customerName }} · {{ item.contractNo }}</view>
        <view v-if="item.contact || item.phone">{{ item.contact }} {{ item.phone }}</view>
      </view>
    </view>
    <view v-if="expansionEnabled && profile?.isOwner" class="card notice-strip">
      <view>折价分仓审批</view>
      <view v-if="expansionError" class="wh-error">{{ expansionError }}</view>
      <view v-else-if="!pendingExpansions.length" class="wh-note">暂无待审批分仓</view>
      <view v-for="item in pendingExpansions" :key="item.id" class="wh-note">
        <view>合同编号 {{ item.contractId }} · 成交价 {{ item.dealPrice }} 元/票</view>
        <view>标准价 {{ item.stdPriceSnapshot }} 元/票 · 备案底价 {{ item.whCostFloor }} 元/票</view>
        <button size="mini" :disabled="decidingExpansion" @click="decideExpansion(item.id, true)">批准</button>
        <button size="mini" :disabled="decidingExpansion" @click="decideExpansion(item.id, false)">拒绝</button>
      </view>
      <button size="mini" :disabled="decidingExpansion" @click="loadExpansions">刷新</button>
    </view>

    <button class="wh-secondary sign-out" @click="logout">退出登录</button>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { warehouseApi } from '@/api/warehouse'
import { warehouseToken } from '@/utils/request'
import WarehouseDashboard from '@/components/WarehouseDashboard.vue'

const stats = reactive({})
const profile = ref(null)
const loading = ref(false)
const error = ref('')
const expansionEnabled = ref(false), pendingExpansions = ref([]), expansionError = ref(''), decidingExpansion = ref(false)
const expansionCustomers = ref([])
async function loadExpansions() {
  try {
    expansionEnabled.value = Boolean(profile.value) && (await warehouseApi.expansionEnabled()) === true
    expansionCustomers.value = expansionEnabled.value ? await warehouseApi.expansionCustomers() : []
    pendingExpansions.value = expansionEnabled.value && profile.value?.isOwner ? await warehouseApi.pendingExpansions() : []
    expansionError.value = ''
  } catch (e) { expansionCustomers.value = []; pendingExpansions.value = []; expansionError.value = e.message }
}
function decideExpansion(id, approved) {
  if (decidingExpansion.value) return
  uni.showModal({ title: approved ? '批准分仓' : '拒绝分仓', content: '确认后将记录仓主审批结果。',
    success: async result => {
      if (!result.confirm || decidingExpansion.value) return
      decidingExpansion.value = true
      try { await warehouseApi.decideExpansion(id, approved); await loadExpansions() }
      catch (e) { expansionError.value = e.message }
      finally { decidingExpansion.value = false }
    } })
}

const showingEnabled = ref(false), confirmingShowing = ref(false)
const pendingShowingCode = ref('')
const p0RealConfirmed = ref(false)
const v3Inquiries = ref([])
const inquiriesLoading = ref(false)
const quotingInquiryId = ref(null)
const quotingBusy = ref(false)
const quoteDraft = reactive({ quotedUnitPrice: '', quoteNote: '' })

async function loadV3Inquiries() {
  if (!showingEnabled.value || typeof warehouseApi.v3Inquiries !== 'function') return
  inquiriesLoading.value = true
  try {
    const list = await warehouseApi.v3Inquiries()
    v3Inquiries.value = Array.isArray(list) ? list : (list?.records || [])
  } catch {
    v3Inquiries.value = []
  } finally {
    inquiriesLoading.value = false
  }
}

onShow(async () => {
  try { showingEnabled.value = (await warehouseApi.showingEnabled()) === true } catch { showingEnabled.value = false }
  if (showingEnabled.value) void loadV3Inquiries()
})
function prepareShowingConfirm(code) {
  const trimmed = String(code || '').trim()
  if (!trimmed) return
  pendingShowingCode.value = trimmed
  p0RealConfirmed.value = false
}
function toggleP0RealConfirmed() {
  p0RealConfirmed.value = !p0RealConfirmed.value
}
function onP0RealChange(event) {
  p0RealConfirmed.value = Boolean(event?.detail?.value)
}
function cancelPendingShowing() {
  pendingShowingCode.value = ''
  p0RealConfirmed.value = false
}
function scanShowing() {
  uni.scanCode({ onlyFromCamera: true, success: result => prepareShowingConfirm(result.result) })
}
function enterShowing() {
  uni.showModal({ title: '输入带看码', editable: true, placeholderText: '粘贴客户带看码',
    success: result => { if (result.confirm) prepareShowingConfirm(result.content) } })
}
async function submitConfirmShowing() {
  if (confirmingShowing.value || !pendingShowingCode.value) return
  if (!p0RealConfirmed.value) {
    uni.showToast({ title: '请先勾选核实真实决策人确认项', icon: 'none' })
    return
  }
  confirmingShowing.value = true
  try {
    const result = await warehouseApi.confirmShowing(pendingShowingCode.value, true)
    pendingShowingCode.value = ''
    p0RealConfirmed.value = false
    uni.showModal({ title: '核销成功', content: '保护至 ' + String(result.protectUntil).slice(0, 10), showCancel: false })
  } catch (e) {
    uni.showModal({ title: '核销失败', content: e.message, showCancel: false })
  } finally { confirmingShowing.value = false }
}
function openInquiryQuote(inq) {
  quotingInquiryId.value = inq.id
  quoteDraft.quotedUnitPrice = ''
  quoteDraft.quoteNote = ''
}
async function submitInquiryQuote(inq) {
  if (quotingBusy.value) return
  const price = Number(quoteDraft.quotedUnitPrice)
  if (!Number.isFinite(price) || price <= 0) {
    uni.showToast({ title: '请填写大于 0 的报价单价', icon: 'none' })
    return
  }
  quotingBusy.value = true
  try {
    await warehouseApi.quoteV3Inquiry(inq.id, {
      quotedUnitPrice: price,
      quoteNote: quoteDraft.quoteNote.trim()
    })
    quotingInquiryId.value = null
    uni.showToast({ title: '脱敏报价已提交', icon: 'success' })
    await loadV3Inquiries()
  } catch (e) {
    uni.showToast({ title: e?.message || '报价提交失败', icon: 'none' })
  } finally {
    quotingBusy.value = false
  }
}

async function load() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  const results = await Promise.allSettled([warehouseApi.dashboard(), warehouseApi.me()])
  if (results[0].status === 'fulfilled') Object.assign(stats, results[0].value)
  profile.value = results[1].status === 'fulfilled' ? results[1].value : null
  void loadExpansions()
  const failed = results.find(result => result.status === 'rejected')
  if (failed) error.value = failed.reason?.message || '工作台信息读取失败，请重试'
  loading.value = false
}

function go(page) {
  uni.navigateTo({ url: '/pages/' + page + '/index' + (page === 'account-security' ? '?role=wh' : '') })
}

// 看板由 reLaunch 打开，左上角只有微信的「首页」按钮；它会回到入口页，
// 入口页见到云仓登录态又跳回看板，形成死循环。隐藏该按钮，改用显式的「切换身份」。
function hideHomeButton() {
  try { uni.hideHomeButton?.() } catch (e) { /* 低版本基础库不支持时忽略 */ }
}

// 只回到身份选择页，不清除云仓登录态；再点「云仓商家」可直接回到看板
function switchRole() {
  uni.reLaunch({ url: '/pages/entry/index?select=1' })
}

function logout() {
  warehouseToken.clear()
  uni.reLaunch({ url: '/pages/entry/index?select=1' })
}

onShow(() => { hideHomeButton(); load() })
</script>

<style scoped>
@import '../../styles/warehouse.css';
.sign-out { margin:32rpx 24rpx; }
.wh-topbar { display:flex; justify-content:flex-end; padding:0 24rpx 12rpx; }
.switch-role { margin:0; padding:10rpx 24rpx; font-size:24rpx; line-height:1.4; color:var(--park-blue); background:var(--glass-bg-strong); border:1rpx solid var(--glass-border); border-radius:999rpx; }
.switch-role::after { border:none; }
.wh-showing-head { display:flex; align-items:center; justify-content:space-between; gap:12rpx; flex-wrap:wrap; }
.wh-section-title { font-size:28rpx; font-weight:700; color:var(--park-ink); }
.wh-showing-btns { display:flex; gap:12rpx; align-items:center; margin-top:10rpx; }
.wh-showing-confirm { margin-top:16rpx; padding:18rpx; border-radius:14rpx; background:#f4f8ff; border:1rpx solid #dbeafe; }
.wh-code { font-family:monospace; font-weight:700; color:var(--park-blue); }
.wh-confirm-check { display:flex; align-items:center; gap:12rpx; margin:14rpx 0; }
.wh-confirm-label { flex:1; font-size:24rpx; color:#1e293b; line-height:1.5; }
.wh-inquiry-item { margin-top:14rpx; padding-top:14rpx; border-top:1rpx solid var(--park-line); }
.wh-quote-form { margin-top:10rpx; }
.wh-quote-input { box-sizing:border-box; width:100%; margin:8rpx 0; padding:14rpx 18rpx; border-radius:12rpx; background:#f1f7ff; font-size:25rpx; }
</style>
