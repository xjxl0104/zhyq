<template>
  <view class="page-wrap shipments-page">
    <!-- 紧凑顶部筛选卡 -->
    <view class="card filter-card">
      <view v-if="canViewTeam || scope === 'team'" class="seg-control scope-segs">
        <button :class="['seg-item', { active: scope === 'own' }]" @click="switchScope('own')">本人客户</button>
        <button :class="['seg-item', { active: scope === 'team' }]" @click="switchScope('team')">团队成员</button>
      </view>
      <view class="presets-row">
        <button v-for="item in presets" :key="item.key" :class="['preset-chip', { active: preset === item.key }]" @click="choosePreset(item.key)">{{ item.label }}</button>
        <view class="date-trigger pressable" @click="showCustomDate = !showCustomDate">
          {{ showCustomDate ? '收起日期 ▴' : '自定义 ▾' }}
        </view>
      </view>
      <view v-if="showCustomDate" class="custom-date-box">
        <view class="date-row">
          <picker mode="date" :value="startDate" @change="event => changeDate('startDate', event.detail.value)">
            <view class="date-input"><text class="caption">开始</text><text class="date-val">{{ startDate }}</text></view>
          </picker>
          <text class="caption">至</text>
          <picker mode="date" :value="endDate" @change="event => changeDate('endDate', event.detail.value)">
            <view class="date-input"><text class="caption">结束</text><text class="date-val">{{ endDate }}</text></view>
          </picker>
        </view>
        <button class="btn secondary query-btn" :loading="loading" :disabled="loading" @click="load">按所选日期查询</button>
      </view>
      <view v-if="error" class="error" role="alert">{{ error }}</view>
    </view>

    <view v-if="memberId" class="back-wrap">
      <button class="btn ghost back-team" @click="backToTeam">‹ 返回团队汇总</button>
    </view>
    <view v-if="loading" class="card list-empty">正在统计发货量…</view>

    <template v-else-if="report">
      <!-- 深色发货总览主卡 -->
      <view class="card hero-card ship-hero">
        <view class="ship-head">
          <view class="hero-label">{{ summaryTitle }}</view>
          <view class="period-pill">{{ report.startDate }} ~ {{ report.endDate }}</view>
        </view>
        <view class="hero-number">{{ formatVolume(report.totalVolume) }}<text class="hero-unit">单</text></view>
        <view class="hero-meta">
          <text v-if="scope === 'team' && !memberId" class="hero-meta-item">{{ report.memberCount || 0 }} 位成员</text>
          <text class="hero-meta-item">{{ report.customerCount || 0 }} 位客户</text>
          <text class="hero-meta-item">{{ report.contractCount || 0 }} 份合同</text>
        </view>
        <view v-if="report.dataAsOf" class="as-of">同步时间：{{ formatTime(report.dataAsOf) }}</view>
      </view>

      <!-- 发货趋势可视化柱状图 -->
      <view class="card trend-card">
        <view class="trend-head">
          <view>
            <view class="title">发货趋势</view>
            <view class="caption">{{ trendNote }}</view>
          </view>
          <view class="trend-tabs">
            <button :class="['trend-tab', { active: trendMode === 'daily' }]" @click="switchMode('daily')">每日</button>
            <button :class="['trend-tab', { active: trendMode === 'monthly' }]" @click="switchMode('monthly')">每月</button>
          </view>
        </view>

        <view v-if="focus" class="focus-chip" @click="clearFocus">仅看：{{ focus.customerName || '客户' }} ✕</view>

        <view v-if="trendLoading" class="list-empty">正在生成趋势图…</view>
        <view v-else-if="trendError" class="error">{{ trendError }}</view>
        <template v-else-if="trendBars.length">
          <view class="trend-kpi-strip">
            <view class="tkpi"><text class="caption">合计</text><text class="tkpi-v">{{ trendTotal }}</text></view>
            <view class="tkpi"><text class="caption">{{ trendMode === 'daily' ? '日均' : '月均' }}</text><text class="tkpi-v">{{ trendAverage }}</text></view>
            <view class="tkpi"><text class="caption">峰值</text><text class="tkpi-v blue">{{ trendPeak.volume }}</text></view>
          </view>
          <scroll-view scroll-x :scroll-into-view="lastBarId" class="trend-scroll" :show-scrollbar="false">
            <view class="trend-chart">
              <view v-for="(bar, i) in trendBars" :id="'bar' + i" :key="bar.key" :class="['bar-col', { wide: trendMode === 'monthly' }]" @click="selected = i">
                <view :class="['bar-value', { picked: selected === i }]">{{ selected === i || trendBars.length <= 12 ? bar.volume : '' }}</view>
                <view :class="['trend-bar', { empty: !bar.hasData, picked: selected === i }]" :style="{ height: bar.height + 'rpx' }" />
                <view class="bar-label">{{ bar.label }}</view>
              </view>
            </view>
          </scroll-view>
          <view v-if="selected !== null && trendBars[selected]" class="callout-bar">
            <text class="callout-date">{{ trendBars[selected].full }}</text>
            <text class="callout-val">{{ trendBars[selected].volume }} 单{{ trendBars[selected].hasData ? '' : '（暂无同步）' }}</text>
          </view>
        </template>
      </view>

      <!-- 明细排行列表 -->
      <view class="card details-card">
        <view class="details-head">
          <view class="title">{{ teamOverview ? '团队成员排行' : '客户合同明细' }}</view>
          <text class="caption">{{ teamOverview ? '点击下钻' : '点击筛趋势' }}</text>
        </view>
        <view v-if="!rows.length" class="list-empty">{{ teamOverview ? '当前范围内暂无团队成员发货数据' : '当前范围内暂无客户合同发货数据' }}</view>
        <template v-if="teamOverview">
          <view v-for="member in visibleRows" :key="member.memberId" class="row report-row pressable" @click="openMember(member)">
            <view class="row-label">
              <view class="row-title">{{ member.name || '未命名成员' }}</view>
              <view class="caption">{{ member.positionCode }} · {{ member.customerCount || 0 }} 客户 · {{ member.contractCount || 0 }} 合同</view>
            </view>
            <view class="row-value"><text class="volume">{{ formatVolume(member.volume) }}</text><text class="caption"> 单 ›</text></view>
          </view>
        </template>
        <template v-else>
          <view
            v-for="(contract, index) in visibleRows"
            :key="`${contract.contractId || 'unbound'}-${contract.customerId || index}`"
            :class="['row', 'report-row', 'contract-row', { focused: focus && focus.contractId === contract.contractId }]"
            @click="focusContract(contract)"
          >
            <view class="row-label">
              <view class="row-title">{{ contract.customerName || '未命名客户' }}</view>
              <view class="caption">{{ contract.contractNo || '未关联合同' }}<text v-if="contract.warehouseName"> · {{ contract.warehouseName }}</text></view>
            </view>
            <view class="row-value"><text class="volume">{{ formatVolume(contract.volume) }}</text><text class="caption"> 单</text></view>
          </view>
        </template>
        <button v-if="shown < rows.length" class="btn ghost" @click="shown += PAGE_SIZE">加载更多（{{ shown }} / {{ rows.length }}）</button>
        <view v-else-if="rows.length" class="caption list-end">共 {{ rows.length }} {{ teamOverview ? '位成员' : '条合同记录' }}，已全部显示</view>
      </view>
    </template>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'
export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, ref } from 'vue'
import { onLoad, onShow, onHide, onUnload, onPullDownRefresh } from '@dcloudio/uni-app'
import { shipmentApi } from '@/api'
import { PAGE_SIZE, formatVolume, rangePreset, validateRange, trendBarsOf, trendSummary } from '@/utils/shipments.mjs'
const defaults = rangePreset('month')
const scope = ref('own'), memberId = ref(null), canViewTeam = ref(false), showCustomDate = ref(false)
const startDate = ref(defaults.startDate), endDate = ref(defaults.endDate), preset = ref('month')
const report = ref(null), error = ref(''), loading = ref(false), shown = ref(PAGE_SIZE)
const presets = [{ key: 'month', label: '本月' }, { key: 'lastMonth', label: '上月' }, { key: 'week', label: '近7天' }, { key: 'yesterday', label: '昨日' }]
const teamOverview = computed(() => scope.value === 'team' && !memberId.value)
const rows = computed(() => report.value ? (teamOverview.value ? report.value.members : report.value.contracts) || [] : [])
const visibleRows = computed(() => rows.value.slice(0, shown.value))
const summaryTitle = computed(() => memberId.value ? `${report.value?.memberName || '团队成员'}的发货量` : scope.value === 'team' ? '团队发货量汇总' : '本人客户发货量汇总')
const formatTime = value => String(value).replace('T', ' ').slice(0, 16)
// 发货趋势:每日 / 每月柱状图;点客户合同可只看该客户
const trend = ref(null), trendMode = ref('daily'), trendLoading = ref(false), trendError = ref(''), focus = ref(null), selected = ref(null)
const trendBars = computed(() => trendBarsOf(trend.value, trendMode.value))
const lastBarId = computed(() => trendBars.value.length ? 'bar' + (trendBars.value.length - 1) : '')
const stats = computed(() => trendSummary(trendBars.value))
const trendTotal = computed(() => stats.value.total)
const trendAverage = computed(() => stats.value.average)
const trendPeak = computed(() => stats.value.peak)
const trendNote = computed(() => (trendMode.value === 'daily' ? (report.value ? report.value.startDate + ' 至 ' + report.value.endDate + ' 每日订单' : '') : '近 12 个月每月订单'))
let trendSeq = 0
async function loadTrend() {
  const current = ++trendSeq
  trendLoading.value = true; trendError.value = ''; selected.value = null
  try {
    const params = { scope: scope.value, startDate: startDate.value, endDate: endDate.value }
    if (memberId.value) params.memberId = memberId.value
    if (focus.value) params.contractId = focus.value.contractId
    const data = await shipmentApi.trend(params)
    if (current === trendSeq) trend.value = data
  } catch (failure) { if (current === trendSeq) trendError.value = failure.message || '发货趋势读取失败' }
  finally { if (current === trendSeq) trendLoading.value = false }
}
function switchMode(mode) { trendMode.value = mode; selected.value = null }
function focusContract(contract) { if (!contract.contractId) return; focus.value = focus.value && focus.value.contractId === contract.contractId ? null : contract; loadTrend() }
function clearFocus() { focus.value = null; loadTrend() }
let sequence = 0, visible = false
onLoad(query => { scope.value = query.scope === 'team' ? 'team' : 'own' })
onShow(() => { visible = true; load() })
function stop() { visible = false; sequence++; loading.value = false; uni.stopPullDownRefresh() }
onHide(stop)
onUnload(stop)
onPullDownRefresh(load)
async function load() {
  if (!visible) return
  const current = ++sequence
  error.value = validateRange(startDate.value, endDate.value)
  report.value = null; shown.value = PAGE_SIZE
  if (error.value) { loading.value = false; uni.stopPullDownRefresh(); return }
  loading.value = true
  try {
    const data = await shipmentApi.report({ scope: scope.value, startDate: startDate.value, endDate: endDate.value, ...(memberId.value ? { memberId: memberId.value } : {}) })
    if (!visible || current !== sequence) return
    report.value = data; canViewTeam.value = !!data.canViewTeam
    loadTrend()
  } catch (failure) {
    if (visible && current === sequence) error.value = failure.message || '发货量读取失败，请重试'
  } finally {
    if (current === sequence) { loading.value = false; uni.stopPullDownRefresh() }
  }
}
function switchScope(next) {
  if (next === 'team' && !canViewTeam.value && scope.value !== 'team') return
  scope.value = next; memberId.value = null; focus.value = null; load()
}
function openMember(member) { if (!teamOverview.value || !member.memberId) return; memberId.value = member.memberId; focus.value = null; load() }
function backToTeam() { memberId.value = null; focus.value = null; load() }
function choosePreset(key) {
  const range = rangePreset(key)
  preset.value = key; startDate.value = range.startDate; endDate.value = range.endDate; load()
}
function changeDate(field, value) {
  preset.value = ''; if (field === 'startDate') startDate.value = value; else endDate.value = value
  sequence++; loading.value = false; report.value = null; error.value = ''
}
</script>

<style scoped>
.filter-card { padding: 22rpx 24rpx; margin-top: 8rpx; }
.scope-segs { margin-bottom: 16rpx; }
.presets-row { display: flex; align-items: center; gap: 10rpx; flex-wrap: wrap; }
.preset-chip {
  margin: 0; padding: 0 20rpx; height: 58rpx; line-height: 58rpx;
  border-radius: 999rpx; background: #f1f5f9; color: var(--park-muted);
  font-size: 23rpx; font-weight: 500;
}
.preset-chip.active { background: var(--park-ink); color: #ffffff; font-weight: 600; }
.date-trigger {
  margin-left: auto; padding: 8rpx 16rpx; border-radius: 999rpx;
  background: var(--park-blue-soft); color: var(--park-blue); font-size: 22rpx; font-weight: 600;
}
.custom-date-box { margin-top: 18rpx; padding-top: 16rpx; border-top: 1rpx solid var(--park-line); }
.date-row { display: flex; align-items: center; gap: 12rpx; }
.date-row picker { flex: 1; min-width: 0; }
.date-input {
  display: flex; align-items: center; justify-content: space-between;
  padding: 14rpx 18rpx; border-radius: 14rpx;
  background: #f8fafc; border: 1rpx solid var(--park-line-strong);
}
.date-val { font-size: 24rpx; font-weight: 600; color: var(--park-blue); font-variant-numeric: tabular-nums; }
.query-btn { margin-top: 14rpx; min-height: 74rpx; line-height: 74rpx; font-size: 25rpx; }

.back-wrap { margin: 0 24rpx; }
.back-team { margin-top: 0; }

.ship-hero { padding: 28rpx; }
.ship-head { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; flex-wrap: wrap; }
.period-pill {
  padding: 4rpx 14rpx; border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.12); color: #bfdbfe;
  font-size: 20rpx; font-variant-numeric: tabular-nums;
}
.hero-unit { font-size: 26rpx; font-weight: 500; margin-left: 10rpx; opacity: 0.78; }
.as-of { margin-top: 16rpx; color: rgba(255, 255, 255, 0.56); font-size: 20rpx; }

.trend-card { padding: 26rpx; }
.trend-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
.trend-tabs { display: flex; gap: 6rpx; padding: 6rpx; border-radius: 14rpx; background: #eef2f7; flex-shrink: 0; }
.trend-tab { margin: 0; padding: 0 20rpx; height: 50rpx; line-height: 50rpx; border-radius: 10rpx; font-size: 22rpx; color: var(--park-muted); background: transparent; }
.trend-tab.active { background: #ffffff; color: var(--park-ink); font-weight: 700; box-shadow: 0 2rpx 8rpx rgba(15, 23, 42, 0.08); }
.focus-chip {
  display: inline-flex; margin-top: 14rpx; padding: 8rpx 20rpx;
  border-radius: 999rpx; background: var(--park-blue-soft); color: var(--park-blue);
  font-size: 22rpx; font-weight: 600;
}
.trend-kpi-strip {
  display: grid; grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12rpx; margin: 18rpx 0 12rpx;
  padding: 16rpx 18rpx; border-radius: 16rpx; background: #f8fafc;
}
.tkpi { display: flex; flex-direction: column; gap: 4rpx; }
.tkpi-v { font-size: 28rpx; font-weight: 750; color: var(--park-ink); font-variant-numeric: tabular-nums; }
.tkpi-v.blue { color: var(--park-blue); }

.trend-scroll { width: 100%; white-space: nowrap; margin-top: 12rpx; }
.trend-chart {
  display: inline-flex; align-items: flex-end; gap: 10rpx;
  min-width: 100%; height: 280rpx; padding-top: 24rpx;
  border-bottom: 1rpx solid var(--park-line-strong);
  background-image: linear-gradient(to top, transparent 98%, #f1f5f9 98%);
  background-size: 100% 70rpx;
}
.bar-col { display: inline-flex; flex-direction: column; align-items: center; width: 36rpx; }
.bar-col.wide { width: 52rpx; }
.bar-value { min-height: 28rpx; font-size: 18rpx; color: var(--park-muted); font-variant-numeric: tabular-nums; }
.bar-value.picked { color: var(--park-blue); font-weight: 700; }
.trend-bar { width: 68%; border-radius: 8rpx 8rpx 0 0; background: linear-gradient(180deg, #60a5fa, #2563eb); }
.trend-bar.empty { background: #e2e8f0; }
.trend-bar.picked { background: linear-gradient(180deg, #fbbf24, #d97706); }
.bar-label { margin: 8rpx 0; font-size: 18rpx; color: var(--park-subtle); }
.callout-bar {
  display: flex; align-items: center; justify-content: space-between;
  margin-top: 14rpx; padding: 14rpx 20rpx; border-radius: 14rpx;
  background: var(--park-blue-soft);
}
.callout-date { font-size: 23rpx; color: var(--park-text-2); font-weight: 600; }
.callout-val { font-size: 24rpx; color: var(--park-blue); font-weight: 700; font-variant-numeric: tabular-nums; }

.details-card { padding: 24rpx 26rpx; }
.details-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10rpx; }
.report-row { gap: 16rpx; align-items: center; }
.row-label { flex: 1; min-width: 0; }
.row-title { font-size: 27rpx; font-weight: 650; color: var(--park-ink); overflow-wrap: anywhere; }
.row-value { flex-shrink: 0; text-align: right; }
.volume { font-size: 30rpx; color: var(--park-blue); font-weight: 750; font-variant-numeric: tabular-nums; }
.contract-row.focused { margin: 0 -14rpx; padding: 18rpx 14rpx; background: var(--park-blue-soft); border-radius: 14rpx; border-bottom-color: transparent; }
.error { margin-top: 14rpx; color: var(--park-red); font-size: 24rpx; }
.list-end { text-align: center; padding-top: 16rpx; }
</style>
