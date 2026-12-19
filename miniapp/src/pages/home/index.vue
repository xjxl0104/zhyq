<template>
  <view class="page-wrap home-page">
    <!-- 超级管理员视图切换栏 -->
    <view v-if="me.superAdmin" class="admin-bar">
      <view class="seg-control admin-segs">
        <button
          v-for="item in viewTabs"
          :key="item.value"
          :class="['seg-item', { active: activeView === item.value }]"
          @click="setView(item.value)"
        >{{ item.short }}</button>
      </view>
    </view>

    <AdminOverview v-if="me.superAdmin && activeView !== 'personal'" :view="activeView" :refresh-key="overviewRefresh" />

    <template v-if="activeView === 'personal' || !me.superAdmin">
      <!-- 顶部轻量身份条 -->
      <view class="top-strip">
        <view class="top-left">
          <view class="top-title">全民营销</view>
          <text v-if="me.positionCode" class="pos-pill">{{ me.positionCode }}</text>
        </view>
        <view class="notice-pill pressable" @click="go('/pages/notices/index')">
          <image class="pill-ico" src="/static/icons/bell-slate.png" mode="aspectFit" />
          <text>消息</text>
        </view>
      </view>

      <view v-if="error" class="card error-card">
        <view class="muted">{{ error }}</view>
        <button class="btn secondary" :disabled="loading" @click="load">重新加载</button>
      </view>
      <view v-if="loading && !home" class="card muted">正在读取收益数据…</view>

      <!-- 核心资产可视化主卡 -->
      <view v-if="home" class="card hero-card asset-hero">
        <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
        <view class="asset-head">
          <view>
            <view class="hero-tag"><text>累计收益 · 元</text></view>
            <view class="hero-number">{{ fmt(home.total) }}</view>
          </view>
          <view class="settle-pill pressable" @click="go('/pages/settlement/index')">结算支取 ›</view>
        </view>

        <!-- 三段式资金状态可视化进度条 -->
        <view class="balance-bar">
          <view class="bar-seg seg-avail" :style="{ width: balanceShares.withdrawable + '%' }" />
          <view class="bar-seg seg-frozen" :style="{ width: balanceShares.frozen + '%' }" />
          <view class="bar-seg seg-other" :style="{ width: balanceShares.other + '%' }" />
        </view>

        <view class="asset-metrics">
          <view class="asset-item">
            <view class="asset-k"><text class="dot dot-avail" />可支取</view>
            <view class="asset-v">{{ fmt(home.withdrawable) }}</view>
          </view>
          <view class="asset-item">
            <view class="asset-k"><text class="dot dot-frozen" />冻结中</view>
            <view class="asset-v">{{ fmt(home.frozen) }}</view>
          </view>
          <view class="asset-item">
            <view class="asset-k"><text class="dot dot-month" />本月新增</view>
            <view class="asset-v">{{ fmt(home.month) }}</view>
          </view>
        </view>
      </view>

      <!-- 3 列核心经营脉搏 -->
      <view v-if="bench" class="pulse-grid">
        <view class="pulse-card pulse-card--accent pressable" @click="go(shipmentEntry.url)">
          <view class="pulse-label">今日发货</view>
          <view class="pulse-val primary">{{ formatVolume(bench.todayShipmentVolume) }}</view>
          <view class="pulse-sub">查看趋势 ›</view>
        </view>
        <view class="pulse-card pressable" @click="switchTab('/pages/customers/index')">
          <view class="pulse-label">服务客户</view>
          <view class="pulse-val">{{ bench.customerCount ?? 0 }}</view>
          <view class="pulse-sub">全部客户 ›</view>
        </view>
        <view class="pulse-card pressable" @click="go('/pages/team/index')">
          <view class="pulse-label">团队成员</view>
          <view class="pulse-val">{{ bench.teamCount ?? 0 }}</view>
          <view class="pulse-sub">直属成员 ›</view>
        </view>
      </view>

      <!-- 直营专属：今日动作赚钱台（V3.1 零底薪 S1~S6 动作计件 · 不限户数不设封顶） -->
      <view v-if="isDirectStaff" class="card action-desk-card">
        <view class="action-desk-head">
          <view class="action-desk-title">今日动作赚钱台</view>
          <text class="action-desk-pill">不限户数 · 不设封顶</text>
        </view>
        <view class="action-desk-grid">
          <view class="action-desk-item">
            <view class="action-desk-label">今日已赚动作费(元)</view>
            <view class="action-desk-val primary">{{ fmt(todayActionEarned) }}</view>
            <view class="action-desk-sub">今日提交 {{ actionProgress?.todaySubmitted ?? 0 }} 笔</view>
          </view>
          <view class="action-desk-item">
            <view class="action-desk-label">本月待审 / 已通过</view>
            <view class="action-desk-val">{{ actionProgress?.monthPendingAudit ?? 0 }} / {{ actionProgress?.monthApproved ?? 0 }}</view>
            <view class="action-desk-sub">M 48h 审核入账</view>
          </view>
          <view class="action-desk-item">
            <view class="action-desk-label">S6 首月定档补差(元)</view>
            <view class="action-desk-val">{{ fmt(actionProgress?.monthTrueupAmount ?? 0) }}</view>
            <view class="action-desk-sub">不限户数 · 不设封顶</view>
          </view>
        </view>
        <view class="action-desk-btns">
          <view class="desk-btn desk-btn--primary pressable" @click="go('/pages/v3-workbench/index')">去提报动作</view>
          <view v-if="isDirectManager" class="desk-btn desk-btn--ghost pressable" @click="go('/pages/v3-workbench/index?tab=audit')">48h 待审台</view>
        </view>
      </view>

      <!-- 高频主操作栏 -->
      <view class="action-bar">
        <view class="cta-primary pressable" @click="go('/pages/referral/index')">
          <image class="cta-ico" src="/static/icons/cta-plus-white.png" mode="aspectFit" />
          <text>推荐新客户</text>
        </view>
        <view class="cta-secondary pressable" @click="go('/pages/settlement/index')">
          <image class="cta-ico" src="/static/icons/cta-wallet-dark.png" mode="aspectFit" />
          <text>结算支取</text>
        </view>
      </view>

      <!-- 轻底座矢量工具栏 -->
      <view class="card dock-card">
        <view class="dock-grid">
          <view class="dock-item pressable" @click="go('/pages/v3-workbench/index')">
            <view class="dock-ico-wrap">
              <image class="dock-svg" src="/static/icons/dock-dispatch.png" mode="aspectFit" />
            </view>
            <view class="dock-label">全国调度台</view>
          </view>
          <view v-if="Number(me.status) === 1 && me.positionCode === 'P4'" class="dock-item pressable" @click="go('/pages/allocation/index')">
            <view class="dock-ico-wrap">
              <image class="dock-svg" src="/static/icons/dock-split.png" mode="aspectFit" />
            </view>
            <view class="dock-label">团队绩效配置</view>
          </view>
          <view class="dock-item pressable" @click="go('/pages/position/index')">
            <view class="dock-ico-wrap dock-ico-wrap--warm">
              <image class="dock-svg" src="/static/icons/dock-award.png" mode="aspectFit" />
            </view>
            <view class="dock-label">{{ me.positionCode ? me.positionCode + ' 称号' : '我的称号' }}</view>
          </view>
          <view class="dock-item pressable" @click="go('/pages/invite/index')">
            <view class="dock-ico-wrap">
              <image class="dock-svg" src="/static/icons/dock-invite.png" mode="aspectFit" />
            </view>
            <view class="dock-label">邀请伙伴</view>
          </view>
        </view>
      </view>

      <!-- 最近动态 -->
      <view class="section-head">
        <text class="section-title">最近动态</text>
        <text class="section-link" @click="switchTab('/pages/income/index')">全部收益 ›</text>
      </view>
      <view v-if="home" class="card activity-card">
        <view v-if="!home.recent?.length" class="list-empty">还没有收益记录，推荐第一位客户即可开始追踪</view>
        <view class="row activity-row" v-for="(r, i) in home.recent" :key="i">
          <view class="act-left">
            <view :class="['act-dot', r.status === 1 ? 'warn' : r.status >= 2 && r.status <= 4 ? 'ok' : 'neutral']" />
            <view class="act-copy">
              <view class="act-title">{{ STATUS[r.status] || '收益更新' }}</view>
              <view class="caption">{{ String(r.time || '').replace('T', ' ').slice(0, 16) }}</view>
            </view>
          </view>
          <text class="money act-amount" :class="{ negative: Number(r.amount) < 0 }">
            {{ Number(r.amount) > 0 ? '+' : '' }}{{ fmt(r.amount) }}
          </text>
        </view>
      </view>
    </template>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { ref, computed, onUnmounted } from 'vue'
import { onShow, onHide } from '@dcloudio/uni-app'
import { meApi, v3WorkbenchApi } from '@/api'
import { navigateTo, switchTab } from '@/utils/nav.mjs'
import { token } from '@/utils/request'
import { shipmentNavigation, formatVolume } from '@/utils/shipments.mjs'
import AdminOverview from '@/components/AdminOverview.vue'
import { ADMIN_VIEWS } from '@/utils/admin-overview.mjs'

const STATUS = { 1: '冻结', 2: '可结算', 3: '已结算', 4: '已支取', 5: '作废' }
const viewTabs = [
  { value: 'personal', short: '个人' },
  { value: 'partners', short: '伙伴总览' },
  { value: 'warehouses', short: '云仓总览' },
]
const home = ref(null)
const me = ref({})
const activeView = ref('personal'), overviewRefresh = ref(0)
const viewLabel = computed(() => ADMIN_VIEWS.find(item => item.value === activeView.value)?.label || '个人总览')
function setView(value) {
  if (!me.value.superAdmin) return
  activeView.value = value
}
function chooseView() {
  if (!me.value.superAdmin) return
  uni.showActionSheet({ itemList: ADMIN_VIEWS.map(item => item.label), success(result) {
    if (!me.value.superAdmin || !ADMIN_VIEWS[result.tapIndex]) return
    activeView.value = ADMIN_VIEWS[result.tapIndex].value
  } })
}
const shipmentEntry = computed(() => shipmentNavigation(me.value))
const balanceShares = computed(() => {
  const h = home.value
  if (!h) return { withdrawable: 0, frozen: 0, other: 0 }
  const w = Math.max(0, Number(h.withdrawable) || 0)
  const f = Math.max(0, Number(h.frozen) || 0)
  const t = Math.max(0, Number(h.total) || 0)
  const base = Math.max(t, w + f)
  if (!base) return { withdrawable: 0, frozen: 0, other: 0 }
  const wp = Math.min(100, (w / base) * 100)
  const fp = Math.min(100 - wp, (f / base) * 100)
  const op = Math.max(0, 100 - wp - fp)
  return { withdrawable: wp.toFixed(1), frozen: fp.toFixed(1), other: op.toFixed(1) }
})
const error = ref(''), loading = ref(false)
const REFRESH_MS = 10000
const bench = ref(null)
const actionProgress = ref(null)
const isDirectStaff = computed(() =>
  /^[DM]\d+$/i.test(me.value?.positionCode || '') ||
  String(me.value?.staffTrack || '').startsWith('INT_')
)
const isDirectManager = computed(() =>
  /^M\d+$/i.test(me.value?.positionCode || '') ||
  String(me.value?.staffTrack || '') === 'INT_M'
)
const todayActionEarned = computed(() => {
  const p = actionProgress.value
  if (!p) return 0
  return p.todayEarnedAmount ?? p.todayApprovedAmount ?? p.todayAmount ?? p.monthApprovedAmount ?? 0
})
async function loadActionProgress(request) {
  if (!isDirectStaff.value) { actionProgress.value = null; return }
  if (typeof v3WorkbenchApi === 'undefined' || typeof v3WorkbenchApi?.myActionProgress !== 'function') return
  try {
    const progress = await v3WorkbenchApi.myActionProgress()
    if (request === requestNo && progress && typeof progress === 'object') {
      actionProgress.value = progress
    }
  } catch (_) { /* 进度读取失败不影响首页主资产展示 */ }
}
// 首页金额显示到分；3 位小数的精确值保留在收益明细里。
const fmt = (v) => {
  if (v == null) return '—'
  const [int, dec] = Number(v).toFixed(2).split('.')
  return `${int.replace(/\B(?=(\d{3})+(?!\d))/g, ',')}.${dec}`
}
const go = (url) => uni.navigateTo({ url })
let requestNo = 0, validatedToken = ''

async function load() {
  const request = ++requestNo
  home.value = null
  bench.value = null
  actionProgress.value = null
  if (token.get() !== validatedToken) { me.value = {}; activeView.value = 'personal' }
  error.value = ''
  loading.value = false
  if (!token.get()) return uni.reLaunch({ url: '/pages/login/index' })
  loading.value = true
  try {
    const [summary, profile, workbench] = await Promise.all([meApi.home(), meApi.me(), meApi.workbench()])
    if (request !== requestNo) return
    home.value = summary
    me.value = profile
    validatedToken = token.get()
    if (!profile.superAdmin) activeView.value = 'personal'
    bench.value = workbench
    void loadActionProgress(request)
  } catch (failure) {
    if (request === requestNo) error.value = failure.message || '收益读取失败，请重新加载'
  } finally {
    if (request === requestNo) loading.value = false
  }
}
// 页面可见时定时刷新数字；失败时保留上一次的数据，不打断正在看的页面。
let timer = null
async function refresh() {
  const request = requestNo
  if (loading.value || !token.get()) return
  try {
    const [summary, workbench] = await Promise.all([meApi.home(), meApi.workbench()])
    if (request !== requestNo) return
    home.value = summary
    bench.value = workbench
    void loadActionProgress(request)
  } catch (failure) { /* 下一轮重试 */ }
}
function stopRefresh() { if (timer) { clearInterval(timer); timer = null } }
onShow(() => { stopRefresh(); overviewRefresh.value++; timer = setInterval(refresh, REFRESH_MS); return load() })
onHide(stopRefresh)
onUnmounted(() => { stopRefresh(); requestNo++ })
</script>

<style scoped>
.home-page { padding-top: 8rpx; }
.admin-bar { margin: 8rpx 24rpx 14rpx; }
.admin-segs { width: 100%; }

.top-strip {
  display: flex; align-items: center; justify-content: space-between;
  margin: 4rpx 28rpx 14rpx;
}
.top-left { display: flex; align-items: center; gap: 12rpx; }
.top-title { font-size: 36rpx; font-weight: 750; color: var(--park-ink); letter-spacing: -0.5rpx; }
.pos-pill {
  padding: 4rpx 12rpx; border-radius: 8rpx;
  background: var(--park-blue-soft); color: var(--park-blue);
  font-size: 21rpx; font-weight: 700;
}
.notice-pill {
  display: flex; align-items: center; gap: 8rpx;
  padding: 8rpx 18rpx; border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.86); border: 1rpx solid rgba(13, 21, 48, 0.08);
  color: var(--park-text-2); font-size: 22rpx; font-weight: 500;
}
.pill-ico { width: 28rpx; height: 28rpx; display: block; }

.asset-hero { margin-top: 0; padding: 30rpx 28rpx 26rpx; }
.asset-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
.settle-pill {
  flex-shrink: 0;
  padding: 12rpx 22rpx; border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.16);
  border: 1rpx solid rgba(255, 255, 255, 0.22);
  color: #ffffff; font-size: 23rpx; font-weight: 600;
}
.balance-bar {
  display: flex; height: 12rpx; margin: 4rpx 0 26rpx;
  border-radius: 999rpx; overflow: hidden;
  background: rgba(255, 255, 255, 0.16);
}
.bar-seg { height: 100%; transition: width 0.3s ease; }
.seg-avail { background: #ffffff; }
.seg-frozen { background: #8fe0d1; }
.seg-other { background: rgba(255, 255, 255, 0.28); }

.asset-metrics {
  display: grid; grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14rpx; padding-top: 20rpx;
  border-top: 0;
}
.asset-k { display: flex; align-items: center; gap: 8rpx; color: rgba(255, 255, 255, 0.68); font-size: 21rpx; }
.asset-v { margin-top: 8rpx; color: #ffffff; font-family: var(--font-display); font-size: 42rpx; font-weight: 700; line-height: 1.05; font-variant-numeric: tabular-nums; }
.dot { display: inline-block; width: 12rpx; height: 12rpx; border-radius: 50%; }
.dot-avail { background: #ffffff; }
.dot-frozen { background: #8fe0d1; }
.dot-month { background: rgba(255, 255, 255, 0.55); }

.pulse-grid {
  display: grid; grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14rpx; margin: 0 24rpx 18rpx;
}
.pulse-card {
  padding: 22rpx 18rpx; border-radius: 20rpx;
  background: var(--glass-bg); -webkit-backdrop-filter: var(--glass-blur); backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border); box-shadow: var(--glass-shadow);
}
.pulse-card--accent {
  background: linear-gradient(160deg, rgba(31, 63, 209, 0.12) 0%, rgba(255, 255, 255, 0.6) 100%);
  border-color: rgba(31, 63, 209, 0.18);
}
.pulse-label { color: var(--park-muted); font-size: 22rpx; }
.pulse-val {
  margin-top: 10rpx; color: var(--park-ink);
  font-size: 38rpx; font-weight: 750; font-variant-numeric: tabular-nums;
}
.pulse-val.primary { color: var(--park-blue); }
.pulse-sub { margin-top: 8rpx; color: var(--park-subtle); font-size: 20rpx; }

.action-desk-card {
  margin: 0 24rpx 18rpx;
  padding: 24rpx 22rpx;
  background: var(--glass-bg);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border);
  box-shadow: var(--glass-shadow);
}
.action-desk-head {
  display: flex; align-items: center; justify-content: space-between; gap: 12rpx;
  margin-bottom: 18rpx;
}
.action-desk-title { font-size: 30rpx; font-weight: 750; color: var(--park-ink); }
.action-desk-pill {
  padding: 4rpx 14rpx; border-radius: 999rpx;
  background: rgba(16, 185, 129, 0.12); color: #0f766e;
  font-size: 21rpx; font-weight: 650;
}
.action-desk-grid {
  display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12rpx;
  padding: 16rpx 14rpx; border-radius: 16rpx;
  background: rgba(241, 247, 255, 0.78);
}
.action-desk-item { min-width: 0; }
.action-desk-label { font-size: 20rpx; color: var(--park-muted); }
.action-desk-val {
  margin-top: 8rpx; font-size: 32rpx; font-weight: 750; color: var(--park-ink);
  font-family: var(--font-display); font-variant-numeric: tabular-nums;
}
.action-desk-val.primary { color: var(--park-blue); }
.action-desk-sub { margin-top: 6rpx; font-size: 19rpx; color: var(--park-subtle); }
.action-desk-btns { display: flex; gap: 12rpx; margin-top: 18rpx; }
.desk-btn {
  flex: 1; height: 72rpx; border-radius: 14rpx;
  display: flex; align-items: center; justify-content: center;
  font-size: 26rpx; font-weight: 650;
}
.desk-btn--primary {
  background: linear-gradient(135deg, #2b55e6 0%, #3f8ef5 100%);
  color: #ffffff;
}
.desk-btn--ghost {
  background: var(--glass-bg-strong);
  border: 1rpx solid rgba(31, 63, 209, 0.22);
  color: var(--park-blue);
}

.action-bar { display: flex; gap: 14rpx; margin: 0 24rpx 18rpx; }
.cta-primary {
  flex: 1.5; display: flex; align-items: center; justify-content: center; gap: 12rpx;
  height: 86rpx; border-radius: 18rpx;
  background: linear-gradient(135deg, #2b55e6 0%, #3f8ef5 100%); color: #ffffff;
  font-size: 28rpx; font-weight: 650;
  box-shadow: 0 8rpx 20rpx rgba(61, 123, 250, 0.26);
}
.cta-secondary {
  flex: 1; display: flex; align-items: center; justify-content: center; gap: 10rpx;
  height: 86rpx; border-radius: 18rpx;
  background: var(--glass-bg-strong); color: var(--park-ink);
  -webkit-backdrop-filter: var(--glass-blur); backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border); box-shadow: var(--glass-shadow);
  font-size: 27rpx; font-weight: 600;
}
.cta-ico { width: 34rpx; height: 34rpx; display: block; }

.dock-card { padding: 24rpx 16rpx 22rpx; margin-top: 0; margin-bottom: 10rpx; }
.dock-grid { display: flex; justify-content: space-around; gap: 8rpx; }
.dock-item {
  flex: 1; display: flex; flex-direction: column; align-items: center;
  gap: 12rpx; padding: 4rpx 4rpx;
}
.dock-ico-wrap {
  display: flex; align-items: center; justify-content: center;
  width: 76rpx; height: 76rpx; border-radius: 18rpx;
  background: var(--ico-tile);
}
.dock-ico-wrap--warm { background: var(--ico-tile); }
.dock-svg { width: 42rpx; height: 42rpx; display: block; }
.dock-label { color: var(--park-text-2); font-size: 22rpx; font-weight: 500; text-align: center; }

.activity-card { padding: 8rpx 26rpx; margin-top: 10rpx; }
.activity-row { min-height: 80rpx; padding: 18rpx 0; }
.act-left { display: flex; align-items: center; gap: 16rpx; min-width: 0; flex: 1; }
.act-dot { width: 14rpx; height: 14rpx; flex: 0 0 14rpx; border-radius: 50%; }
.act-dot.ok { background: var(--park-brand); }
.act-dot.warn { background: #d4a54a; }
.act-dot.neutral { background: var(--park-subtle); }
.act-copy { min-width: 0; }
.act-title { color: var(--park-ink); font-size: 27rpx; font-weight: 600; }
.act-amount { font-size: 30rpx; color: var(--park-blue); }
.negative { color: var(--park-red); }
.error-card { margin-top: 12rpx; }
</style>
