<template>
  <view class="admin-overview">
    <!-- 紧凑顶部筛选栏 -->
    <view class="card filter-panel">
      <view class="filter-head">
        <view class="filter-title">{{ view === 'partners' ? '伙伴经营总览' : '云仓运营总览' }}</view>
        <view class="date-toggle pressable" @click="showDates = !showDates">
          {{ preset === 'custom' ? '自定义时段' : range.startDate.slice(2) + ' ~ ' + range.endDate.slice(2) }} {{ showDates ? '▴' : '▾' }}
        </view>
      </view>
      <view class="seg-control">
        <button
          v-for="item in presets"
          :key="item.value"
          :class="['seg-item', { active: preset === item.value }]"
          @click="setPreset(item.value)"
        >{{ item.label }}</button>
      </view>
      <view v-if="showDates" class="date-row">
        <picker mode="date" :value="range.startDate" :end="range.endDate" @change="setDate('startDate', $event)">
          <view class="date-chip"><text class="caption">起</text><text class="date-val">{{ range.startDate }}</text></view>
        </picker>
        <text class="date-sep">—</text>
        <picker mode="date" :value="range.endDate" :start="range.startDate" :end="today" @change="setDate('endDate', $event)">
          <view class="date-chip"><text class="caption">止</text><text class="date-val">{{ range.endDate }}</text></view>
        </picker>
      </view>
    </view>

    <!-- 下钻返回面包屑 -->
    <view v-if="selectionId" class="drill-bar">
      <view class="drill-name">{{ selectionName }}</view>
      <view class="drill-back pressable" @click="back">‹ 返回全部</view>
    </view>

    <view v-if="error" class="card">
      <view class="error">{{ error }}</view>
      <button class="btn secondary" @click="load(false)">重新加载</button>
    </view>

    <!-- 深色驾驶舱核心 KPI 主卡 -->
    <view v-if="summary" class="card hero-card cockpit-hero">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="cockpit-top">
        <view>
          <view class="hero-tag"><text>{{ selectionId ? '范围内总发货量 · 票' : '总发货量 · 票' }}</text></view>
          <view class="hero-number">{{ groupDigits(count(summary.shipmentVolume)) }}</view>
        </view>
      </view>
      <view class="kpi-grid">
        <view v-for="item in indicators" :key="item.label" class="kpi-tile">
          <text class="kpi-v">{{ groupDigits(count(item.value)) }}</text>
          <text class="kpi-k">{{ item.label }}</text>
        </view>
      </view>
    </view>

    <!-- 可视化图卡 1：转化漏斗 / 绩效结构分布 -->
    <view v-if="summary" class="card viz-card">
      <view class="viz-head">
        <view class="viz-title">{{ warehouse ? '客户转化漏斗' : '绩效结算构成' }}</view>
        <text class="caption">{{ warehouse ? '按客户去重' : '单位：元' }}</text>
      </view>

      <!-- 伙伴绩效双指标对照 -->
      <view v-if="!warehouse" class="perf-pair">
        <view class="perf-box">
          <view class="caption">客户总绩效</view>
          <view class="perf-num">{{ money(summary.commissionTotal) }}</view>
        </view>
        <view class="perf-box accent">
          <view class="caption">伙伴所得绩效</view>
          <view class="perf-num blue">{{ money(summary.partnerCommission) }}</view>
        </view>
      </view>

      <!-- 堆叠占比可视化总条 -->
      <view v-if="stackedSegments.length" class="stack-bar">
        <view
          v-for="seg in stackedSegments"
          :key="seg.label"
          class="stack-seg"
          :style="{ width: seg.share + '%', backgroundColor: seg.color }"
        />
      </view>

      <!-- 分项横向对比条 -->
      <view class="bars-list">
        <view v-for="bar in distribution" :key="bar.label" class="bar-item">
          <view class="bar-label">
            <view class="bar-name"><text class="bar-dot" :style="{ backgroundColor: bar.color }" />{{ bar.label }}</view>
            <text class="bar-val">{{ bar.display }}</text>
          </view>
          <view class="bar-track">
            <view class="bar-fill" :style="{ width: bar.width, backgroundColor: bar.color }" />
          </view>
        </view>
      </view>
      <view class="viz-foot caption">{{ warehouse ? '签约含已签合同及已跟进到签约客户；入仓按入仓/正式发货统计。' : '已结算金额包含已支取部分。' }}</view>
    </view>

    <!-- 可视化图卡 2：TOP 5 排行 -->
    <view v-if="ranking.length" class="card viz-card">
      <view class="viz-head">
        <view class="viz-title">{{ selectionId ? '客户' : warehouse ? '云仓' : group === 'p4' ? 'P4 团队' : '伙伴团队' }}发货 TOP {{ ranking.length }}</view>
        <text class="caption">点击下钻 ›</text>
      </view>
      <view v-for="(bar, idx) in ranking" :key="bar.id" class="rank-item pressable" @click="select(bar)">
        <view :class="['rank-badge', idx < 3 ? 'top-' + (idx + 1) : '']">{{ idx + 1 }}</view>
        <view class="rank-body">
          <view class="rank-top">
            <text class="rank-name">{{ bar.name }}</text>
            <text class="rank-val">{{ bar.display }}</text>
          </view>
          <view class="bar-track thin">
            <view class="bar-fill blue-grad" :style="{ width: bar.width }" />
          </view>
        </view>
      </view>
    </view>

    <!-- 明细检索区 -->
    <view class="card search-panel">
      <view v-if="view === 'partners' && !selectionId" class="seg-control group-segs">
        <button :class="['seg-item', { active: group === 'p4' }]" @click="setGroup('p4')">P4 团队</button>
        <button :class="['seg-item', { active: group === 'all' }]" @click="setGroup('all')">全部伙伴</button>
      </view>
      <view class="search-row">
        <input class="input search-input" v-model="keyword" maxlength="100" :placeholder="selectionId ? '搜索客户名称' : '搜索名称或手机号'" confirm-type="search" @confirm="search" />
        <button class="search-btn" @click="search">搜索</button>
      </view>
    </view>

    <view v-if="loading" class="card muted">正在读取总览…</view>
    <view v-if="!loading && !error && !records.length" class="card list-empty">没有符合条件的记录</view>

    <!-- 紧凑明细卡片 -->
    <view v-for="row in records" :key="row.id" class="card record-card pressable" @click="select(row)">
      <view class="record-head">
        <view class="record-title-wrap">
          <view class="record-title">{{ row.name }}</view>
          <view class="caption">{{ subtitle(row) }}</view>
        </view>
        <text class="section-link">详情 ›</text>
      </view>
      <view class="rec-grid">
        <view class="rec-cell">
          <text class="caption">发货量（票）</text>
          <text class="rec-num blue">{{ count(row.summary?.shipmentVolume) }}</text>
        </view>
        <view class="rec-cell">
          <text class="caption">{{ selectionId ? '已签合同' : '客户数' }}</text>
          <text class="rec-num">{{ count(selectionId ? row.summary?.contractCount : row.summary?.customerCount) }}</text>
        </view>
        <template v-if="warehouse">
          <view class="rec-cell">
            <text class="caption">签约 / 入仓</text>
            <text class="rec-num">{{ count(row.summary?.signedCustomerCount) }} / {{ count(row.summary?.storedCustomerCount) }}</text>
          </view>
          <view class="rec-cell">
            <text class="caption">期内有发货</text>
            <text class="rec-num">{{ count(row.summary?.shippingCustomerCount) }} 家</text>
          </view>
        </template>
        <template v-else>
          <view class="rec-cell">
            <text class="caption">客户总绩效</text>
            <text class="rec-num">{{ money(row.summary?.commissionTotal) }}</text>
          </view>
          <view class="rec-cell">
            <text class="caption">伙伴所得</text>
            <text class="rec-num green">{{ money(row.summary?.partnerCommission) }}</text>
          </view>
        </template>
      </view>
    </view>

    <button v-if="records.length < total && !error" class="btn secondary load-more" :loading="loading" :disabled="loading" @click="load(true)">加载更多（{{ records.length }}/{{ total }}）</button>
    <view v-else-if="total" class="list-end caption">共 {{ total }} 条，已全部显示</view>
  </view>
</template>

<script setup>
import { ref, computed, watch, onUnmounted } from 'vue'
import { adminOverviewApi } from '@/api'
import { navigateTo } from '@/utils/nav.mjs'
import { overviewRange, overviewQuery, overviewMoney as money, overviewCount as count, groupDigits, PARTNER_STATUS, WAREHOUSE_STATUS } from '@/utils/admin-overview.mjs'

const props = defineProps({ view: { type: String, required: true }, refreshKey: { type: Number, default: 0 } })
const presets = [{ value: 'all', label: '累计' }, { value: 'month', label: '本月' }, { value: 'recent', label: '近30天' }]
const preset = ref('all'), range = ref(overviewRange('all')), group = ref('p4'), keyword = ref('')
const appliedKeyword = ref(''), showDates = ref(false)
const today = computed(() => overviewRange('all').endDate)
const warehouse = computed(() => props.view === 'warehouses')
const selectionId = ref(null), selectionName = ref(''), summary = ref(null), records = ref([])
const total = ref(0), page = ref(1), loading = ref(false), error = ref(''), kind = ref('')
const indicators = computed(() => (warehouse.value
  ? [['云仓','warehouseCount'],['期内发货客户','shippingCustomerCount'],['关联客户','customerCount'],['已签合同','contractCount'],['签约客户','signedCustomerCount'],['已入仓客户','storedCustomerCount']]
  : [['涉及云仓','warehouseCount'],['团队伙伴','partnerCount'],['P4 伙伴','p4Count'],['客户','customerCount'],['已签合同','contractCount']]
).map(([label,key]) => ({ label, value:summary.value?.[key] })))
function chartBars(items) {
  const max = Math.max(0,...items.map(item => Math.abs(Number(item.value) || 0)))
  return items.map(item => ({ ...item, width: (max ? 100 * Math.abs(Number(item.value) || 0) / max : 0) + '%' }))
}
const distribution = computed(() => {
  const fields = warehouse.value
    ? [['待承接','pendingCustomerCount','#d4a54a'],['已承接','acceptedCustomerCount','#a9d3ca'],['已签约','signedCustomerCount','#3fb8a4'],['已入仓','storedCustomerCount','#2a9d8c'],['期内有发货','shippingCustomerCount','#1f3fd1']]
    : [['待结算','pendingCommission','#d4a54a'],['已结算','settledCommission','#3fb8a4'],['已支取','withdrawnAmount','#1f3fd1']]
  return chartBars(fields.map(([label,key,color]) => {
    const value = summary.value?.[key]
    return {label,value,color,display: warehouse.value ? count(value) + ' 家' : money(value) + ' 元'}
  }))
})
const stackedSegments = computed(() => {
  const items = distribution.value.map(item => ({ ...item, num: Math.max(0, Number(item.value) || 0) }))
  const sum = items.reduce((acc, item) => acc + item.num, 0)
  if (!sum) return []
  return items.filter(item => item.num > 0).map(item => ({ ...item, share: ((item.num / sum) * 100).toFixed(1) }))
})
const ranking = computed(() => chartBars(records.value.slice(0,5).filter(row => Number(row.summary?.shipmentVolume) > 0)
  .map(row => ({...row,value:row.summary.shipmentVolume,display:count(row.summary.shipmentVolume) + ' 票'}))))
let sequence = 0
async function load(append = false) {
  if (append && loading.value) return
  const current = ++sequence
  const next = append ? page.value + 1 : 1
  if (!append) { records.value = []; summary.value = null; total.value = 0 }
  loading.value = true; error.value = ''
  try {
    const result = await adminOverviewApi.overview(overviewQuery({ view: props.view, selectionId: selectionId.value, group: group.value, keyword: appliedKeyword.value, range: range.value, page: next }))
    if (current !== sequence) return
    records.value = append ? [...records.value, ...(result.records || [])] : result.records || []
    summary.value = result.summary; total.value = result.total || 0; page.value = next
    selectionName.value = result.selectionName || ''; kind.value = result.kind
  } catch (e) { if (current === sequence) error.value = e.message || '总览读取失败，请重试' }
  finally { if (current === sequence) loading.value = false }
}
function setPreset(value) { preset.value = value; range.value = overviewRange(value); load() }
function setDate(key, event) { range.value = { ...range.value, [key]: event.detail.value }; preset.value = 'custom'; load() }
function setGroup(value) { group.value = value; load() }
function search() { appliedKeyword.value = keyword.value; load() }
function back() { selectionId.value = null; keyword.value = ''; appliedKeyword.value = ''; load() }
function select(row) {
  if (kind.value === 'customers') return navigateTo(`/pages/admin-customer/index?id=${row.id}&startDate=${range.value.startDate}&endDate=${range.value.endDate}${warehouse.value ? '&warehouseId=' + selectionId.value : ''}`)
  selectionId.value = row.id; keyword.value = ''; appliedKeyword.value = ''; load()
}
function subtitle(row) {
  if (kind.value === 'partners') return `${row.positionCode || '未设置称号'} · ${PARTNER_STATUS[row.status] || '未知状态'}${row.phone ? ' · ' + row.phone : ''}`
  if (kind.value === 'warehouses') return `${WAREHOUSE_STATUS[row.joinStatus] || '未知状态'}${row.contact ? ' · ' + row.contact : ''}${row.phone ? ' · ' + row.phone : ''}`
  return [row.brandName && `品牌：${row.brandName}`, row.referrerName && `推荐人：${row.referrerName}`].filter(Boolean).join(' · ')
}
watch(() => props.view, () => { selectionId.value = null; keyword.value = ''; appliedKeyword.value = ''; group.value = 'p4'; load() }, { immediate: true })
watch(() => props.refreshKey, () => load())
onUnmounted(() => { sequence++ })
</script>

<style scoped>
.filter-panel { padding: 24rpx; margin-top: 8rpx; }
.filter-head { display: flex; align-items: center; justify-content: space-between; gap: 14rpx; margin-bottom: 18rpx; }
.filter-title { font-size: 32rpx; font-weight: 750; color: var(--park-ink); }
.date-toggle {
  padding: 8rpx 16rpx; border-radius: 999rpx;
  background: #f1f5f9; color: var(--park-text-2); font-size: 21rpx; font-weight: 500;
}
.date-row { display: flex; align-items: center; gap: 12rpx; margin-top: 16rpx; }
.date-row picker { flex: 1; }
.date-chip {
  display: flex; align-items: center; justify-content: space-between;
  padding: 14rpx 18rpx; border-radius: 14rpx;
  background: #f8fafc; border: 1rpx solid var(--park-line-strong);
}
.date-val { font-size: 24rpx; font-weight: 600; color: var(--park-blue); font-variant-numeric: tabular-nums; }
.date-sep { color: var(--park-subtle); }

.drill-bar {
  display: flex; align-items: center; justify-content: space-between;
  margin: 0 24rpx 16rpx; padding: 18rpx 24rpx;
  border-radius: 18rpx; background: var(--park-blue-soft);
  border: 1rpx solid rgba(31, 63, 209, 0.16);
}
.drill-name { font-size: 28rpx; font-weight: 700; color: var(--park-ink); }
.drill-back { color: var(--park-blue); font-size: 24rpx; font-weight: 600; }

.cockpit-hero { padding: 28rpx; }
.cockpit-top { display: flex; align-items: flex-start; justify-content: space-between; }
.kpi-grid {
  display: grid; grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14rpx; margin-top: 18rpx; padding-top: 20rpx;
  border-top: 1rpx solid rgba(255, 255, 255, 0.12);
}
.kpi-tile { display: flex; flex-direction: column; gap: 4rpx; }
.kpi-v { color: #ffffff; font-family: var(--font-display); font-size: 46rpx; font-weight: 700; line-height: 1.05; font-variant-numeric: tabular-nums; }
.kpi-k { color: rgba(255, 255, 255, 0.65); font-size: 20rpx; }

.viz-card { padding: 26rpx; }
.viz-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 18rpx; }
.viz-title { font-size: 29rpx; font-weight: 700; color: var(--park-ink); }
.viz-foot { margin-top: 14rpx; }

.perf-pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; margin-bottom: 18rpx; }
.perf-box { padding: 18rpx 20rpx; border-radius: 16rpx; background: #f8fafc; border: 1rpx solid var(--park-line); }
.perf-box.accent { background: var(--park-blue-soft); border-color: rgba(31, 63, 209, 0.16); }
.perf-num { margin-top: 8rpx; font-size: 32rpx; font-weight: 750; color: var(--park-ink); font-variant-numeric: tabular-nums; }
.perf-num.blue { color: var(--park-blue); }

.stack-bar { display: flex; height: 16rpx; margin-bottom: 20rpx; border-radius: 999rpx; overflow: hidden; background: #eef2f7; }
.stack-seg { height: 100%; }

.bar-item { padding: 10rpx 0; }
.bar-label { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; font-size: 24rpx; }
.bar-name { display: flex; align-items: center; gap: 10rpx; color: var(--park-text-2); }
.bar-dot { width: 12rpx; height: 12rpx; border-radius: 50%; flex-shrink: 0; }
.bar-val { font-weight: 700; color: var(--park-ink); font-variant-numeric: tabular-nums; }
.bar-track { height: 14rpx; border-radius: 999rpx; background: #eef2f7; margin-top: 10rpx; overflow: hidden; }
.bar-track.thin { height: 10rpx; margin-top: 8rpx; }
.bar-fill { height: 100%; border-radius: 999rpx; background: var(--park-blue); }
.bar-fill.blue-grad { background: linear-gradient(90deg, #3fb8a4, #1f3fd1); }

.rank-item { display: flex; align-items: center; gap: 16rpx; padding: 14rpx 0; border-bottom: 1rpx solid var(--park-line); }
.rank-item:last-child { border-bottom: 0; }
.rank-badge {
  display: flex; align-items: center; justify-content: center;
  width: 44rpx; height: 44rpx; flex: 0 0 44rpx; border-radius: 12rpx;
  background: #f1f5f9; color: var(--park-muted); font-size: 22rpx; font-weight: 750;
}
.rank-badge.top-1 { background: #fef3c7; color: #b45309; }
.rank-badge.top-2 { background: #e2e8f0; color: #334155; }
.rank-badge.top-3 { background: #ffedd5; color: #c2410c; }
.rank-body { flex: 1; min-width: 0; }
.rank-top { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.rank-name { font-size: 26rpx; font-weight: 600; color: var(--park-ink); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.rank-val { font-size: 25rpx; font-weight: 700; color: var(--park-blue); font-variant-numeric: tabular-nums; white-space: nowrap; }

.search-panel { padding: 20rpx 24rpx; }
.group-segs { margin-bottom: 16rpx; }
.search-row { display: flex; align-items: center; gap: 12rpx; }
.search-input { flex: 1; min-width: 0; margin: 0; min-height: 76rpx; line-height: 76rpx; }
.search-btn {
  flex-shrink: 0; width: auto; height: 76rpx; margin: 0; padding: 0 28rpx;
  border-radius: 16rpx; background: var(--park-blue); color: #ffffff;
  font-size: 25rpx; font-weight: 600; line-height: 76rpx; white-space: nowrap;
}

.record-card { padding: 24rpx; }
.record-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
.record-title-wrap { flex: 1; min-width: 0; }
.record-title { font-size: 30rpx; font-weight: 700; color: var(--park-ink); overflow-wrap: anywhere; }
.rec-grid {
  display: grid; grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14rpx 20rpx; margin-top: 18rpx; padding-top: 16rpx;
  border-top: 1rpx solid var(--park-line);
}
.rec-cell { display: flex; flex-direction: column; gap: 4rpx; }
.rec-num { font-size: 28rpx; font-weight: 700; color: var(--park-ink); font-variant-numeric: tabular-nums; }
.rec-num.blue { color: var(--park-blue); }
.rec-num.green { color: var(--park-green); }

.error { color: var(--park-red); }
.load-more { margin: 20rpx 24rpx; width: calc(100% - 48rpx); }
.list-end { text-align: center; padding: 16rpx 0 24rpx; }
</style>
