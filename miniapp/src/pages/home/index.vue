<template>
  <view class="page-wrap home-page">
    <view v-if="me.superAdmin" class="view-toolbar"><text class="caption">{{ viewLabel }}</text><button class="view-switch" @click="chooseView">切换总览 ▾</button></view>
    <AdminOverview v-if="me.superAdmin && activeView !== 'personal'" :view="activeView" :refresh-key="overviewRefresh" />
    <template v-if="activeView === 'personal' || !me.superAdmin">
    <view v-if="error" class="card"><view class="muted">{{ error }}</view><button class="btn" :disabled="loading" @click="load">重新加载</button></view>
    <view v-if="loading" class="card muted">正在读取收益…</view>
    <view v-if="home" class="card hero-card">
      <view class="hero-title">全民营销</view>
      <view class="hero-subtitle">连接客户、空间与云仓服务，让每一次推荐都有回响</view>
      <view class="hero-label">累计收益（元）</view>
      <view class="hero-number">{{ fmt(home.total) }}</view>
      <view class="hero-meta">
        <text class="hero-meta-item">可支取 {{ fmt(home.withdrawable) }}</text>
        <text class="hero-meta-item">冻结中 {{ fmt(home.frozen) }}</text>
        <text class="hero-meta-item">本月 {{ fmt(home.month) }}</text>
      </view>
    </view>

    <view v-if="bench" class="grid bench-grid">
      <view class="stat pressable" @click="go('/pages/team/index')"><view class="caption">团队人数</view><view class="v">{{ bench.teamCount }}</view></view>
      <view class="stat pressable" @click="switchTab('/pages/customers/index')"><view class="caption">客户数</view><view class="v">{{ bench.customerCount }}</view></view>
      <view class="stat"><view class="caption">已赚（元）</view><view class="v">{{ fmt(bench.earned) }}</view></view>
      <view class="stat"><view class="caption">待结算绩效（元）</view><view class="v">{{ fmt(bench.pending) }}</view></view>
    </view>

    <template v-if="sources.length">
      <view class="section-head"><text class="section-title">收入构成</text><text class="section-link" @click="switchTab('/pages/income/index')">收益明细</text></view>
      <view class="card activity-card">
        <view class="row" v-for="source in sources" :key="source.label">
          <text>{{ source.label }}</text>
          <text class="money" :class="{ negative: source.amount < 0 }">{{ fmt(source.amount) }}</text>
        </view>
      </view>
    </template>

    <view class="section-head"><text class="section-title">快捷入口</text><text class="section-link">运营服务</text></view>
    <view class="grid quick-grid">
      <view class="quick-card pressable" @click="go('/pages/v3-workbench/index')">
        <view class="quick-icon">仓</view><view><view class="quick-title">全国云仓调度台</view><view class="quick-desc">防切单带看码 / LBS打卡</view></view>
      </view>
      <view class="quick-card pressable" @click="go(shipmentEntry.url)"><view class="quick-icon">量</view><view><view class="quick-title">{{ shipmentEntry.title }}</view><view class="quick-desc">{{ shipmentEntry.description }}</view></view></view>
      <view class="quick-card pressable" @click="go('/pages/referral/index')">
        <view class="quick-icon">荐</view><view><view class="quick-title">推荐客户</view><view class="quick-desc">园区入驻 / 云仓服务</view></view>
      </view>
      <view class="quick-card pressable" @click="go('/pages/position/index')">
        <view class="quick-icon">岗</view><view><view class="quick-title">我的称号</view><view class="quick-desc">{{ me.positionCode || '-' }} · 查看详情</view></view>
      </view>
      <view class="quick-card pressable" @click="go('/pages/team/index')">
        <view class="quick-icon">团</view><view><view class="quick-title">我的团队</view><view class="quick-desc">查看直属成员</view></view>
      </view>
      <view class="quick-card pressable" @click="go('/pages/settlement/index')">
        <view class="quick-icon">结</view><view><view class="quick-title">结算结算支取</view><view class="quick-desc">可提 {{ fmt(home?.withdrawable) }} · 自动结算</view></view>
      </view>
      <view v-if="Number(me.status) === 1" class="quick-card pressable" @click="go('/pages/allocation/index')">
        <view class="quick-icon">佣</view><view><view class="quick-title">客户分佣</view><view class="quick-desc">{{ me.positionCode === 'P4' ? '合同客户 / 分佣管理' : '合同客户 / 我的每单金额' }}</view></view>
      </view>
    </view>

    <view class="section-head"><text class="section-title">最近动态</text><text class="caption" @click="navigateTo('/pages/notices/index')">消息通知 ›</text></view>
    <view v-if="home" class="card activity-card">
      <view v-if="!home.recent?.length" class="list-empty">还没有收益记录，去推荐第一位客户吧</view>
      <view class="row" v-for="(r, i) in home.recent" :key="i">
        <view><view>{{ STATUS[r.status] }}</view><view class="caption">{{ r.time?.slice(0, 16) }}</view></view>
        <text class="money" :class="{ negative: r.amount < 0 }">{{ fmt(r.amount) }}</text>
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
import { meApi } from '@/api'
import { navigateTo, switchTab } from '@/utils/nav.mjs'
import { token } from '@/utils/request'
import { shipmentNavigation } from '@/utils/shipments.mjs'
import AdminOverview from '@/components/AdminOverview.vue'
import { ADMIN_VIEWS } from '@/utils/admin-overview.mjs'

const STATUS = { 1: '冻结', 2: '可结算', 3: '已结算', 4: '已支取', 5: '作废' }
const home = ref(null)
const me = ref({})
const activeView = ref('personal'), overviewRefresh = ref(0)
const viewLabel = computed(() => ADMIN_VIEWS.find(item => item.value === activeView.value)?.label || '个人总览')
function chooseView() {
  if (!me.value.superAdmin) return
  uni.showActionSheet({ itemList: ADMIN_VIEWS.map(item => item.label), success(result) {
    if (!me.value.superAdmin || !ADMIN_VIEWS[result.tapIndex]) return
    activeView.value = ADMIN_VIEWS[result.tapIndex].value
  } })
}
const shipmentEntry = computed(() => shipmentNavigation(me.value))
const error = ref(''), loading = ref(false)
const SOURCE = { 1: '园区入驻', 2: '出库单', 3: '平台费', 4: '签约奖' }
const REFRESH_MS = 10000
const bench = ref(null)
// 首页金额显示到分；3 位小数的精确值保留在收益明细里。
const fmt = (v) => v == null ? '—' : Number(v).toFixed(2)
const sources = computed(() => (bench.value?.bySource || [])
  .map(row => ({ label: SOURCE[row.sourceType] || '其他', amount: Number(row.amount) }))
  .filter(row => row.amount !== 0))
const go = (url) => uni.navigateTo({ url })
let requestNo = 0, validatedToken = ''

async function load() {
  const request = ++requestNo
  home.value = null
  bench.value = null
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
  } catch (failure) { /* 下一轮重试 */ }
}
function stopRefresh() { if (timer) { clearInterval(timer); timer = null } }
onShow(() => { stopRefresh(); overviewRefresh.value++; timer = setInterval(refresh, REFRESH_MS); return load() })
onHide(stopRefresh)
onUnmounted(() => { stopRefresh(); requestNo++ })
</script>

<style scoped>
.home-page { padding-top: 12rpx; }
.quick-grid { margin: 0 24rpx; }
.activity-card { padding-top: 14rpx; padding-bottom: 14rpx; }
.negative { color: #c84b5c; }
.bench-grid { margin-top: 20rpx; }
.view-toolbar { display: flex; align-items: center; justify-content: flex-end; gap: 20rpx; margin: 8rpx 24rpx 24rpx; }
.view-switch { margin: 0; padding: 10rpx 20rpx; color: #3857f5; background: #fff; border-radius: 14rpx; font-size: 26rpx; line-height: 1.5; }
.view-switch::after { border-color: #d8def7; }
</style>
