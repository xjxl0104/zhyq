<template>
  <view class="wh-home">
    <!-- 云仓主卡 -->
    <view class="card wh-hero">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-tag"><text>{{ profile?.warehouseName || stats.warehouseName || '云仓工作台' }}</text></view>

      <!-- 数字是主角：今日发货大号显示，本月累计次之，下方进度条为今日占本月比例 -->
      <view class="wh-bar-wrap">
        <view class="wh-figures">
          <view>
            <view class="wh-fig-k">今日发货（票）</view>
            <view class="wh-fig-main">{{ groupDigits(stats.todayOrders) }}</view>
          </view>
          <view class="wh-fig-right">
            <view class="wh-fig-k">本月累计</view>
            <view class="wh-fig-side">{{ groupDigits(stats.monthOrders) }}</view>
          </view>
        </view>
        <view class="wh-bar-track">
          <view class="wh-bar-fill" :style="{ width: todayShare + '%' }" />
        </view>
      </view>
    </view>

    <!-- 资料待完善提示 -->
    <view v-if="profile?.isOwner && !profile.profileComplete && profile.profileEditable" class="card notice-strip pressable" @click="$emit('open','warehouse-profile')">
      <view class="notice-copy">
        <view class="notice-title">完善云仓信息</view>
        <view class="caption">补充云仓与联系人资料后更利于园区派单</view>
      </view>
      <text class="section-link">去完善 ›</text>
    </view>

    <view v-if="error" class="card"><view class="wh-error">{{ error }}</view><button class="btn secondary" :disabled="loading" @click="$emit('refresh')">重新读取</button></view>

    <!-- 4 格可点击运营指标 -->
    <view class="section-head">
      <text class="section-title">核心指标</text>
      <text v-if="loading" class="caption">更新中…</text>
    </view>
    <view class="kpi-grid">
      <view class="kpi-card pressable" :class="{ alert: Number(stats.pendingCustomers) > 0 }" @click="$emit('open', 'warehouse-customers')">
        <view class="kpi-top">
          <text class="caption">待确认客户</text>
          <text v-if="Number(stats.pendingCustomers) > 0" class="alert-dot" />
        </view>
        <view class="kpi-val">{{ stats.pendingCustomers ?? '—' }}<text class="unit">家</text></view>
      </view>
      <view class="kpi-card pressable" @click="$emit('open', 'warehouse-customers')">
        <text class="caption">已承接客户</text>
        <view class="kpi-val">{{ stats.customerCount ?? '—' }}<text class="unit">家</text></view>
      </view>
      <view class="kpi-card pressable" @click="$emit('open', 'warehouse-orders')">
        <text class="caption">今日发货</text>
        <view class="kpi-val primary">{{ stats.todayOrders ?? '—' }}<text class="unit">票</text></view>
      </view>
      <view class="kpi-card pressable" @click="$emit('open', 'warehouse-orders')">
        <text class="caption">本月发货</text>
        <view class="kpi-val">{{ stats.monthOrders ?? '—' }}<text class="unit">票</text></view>
      </view>
    </view>

    <!-- 高频业务：无框双色矢量图标卡片 -->
    <template v-if="primaryItems.length">
      <view class="section-head"><text class="section-title">高频业务</text></view>
      <view class="primary-grid">
        <button v-for="item in primaryItems" :key="item.page" class="primary-tile pressable" @click="$emit('open', item.page)">
          <view class="tile-ico-wrap">
            <image class="tile-svg" :src="iconFor(item.page)" mode="aspectFit" />
          </view>
          <view class="tile-copy">
            <view class="tile-title">{{ item.title }}</view>
            <view class="tile-note">{{ item.note }}</view>
          </view>
        </button>
      </view>
    </template>

    <!-- 管理与设置：无框单色线性图标分组列表（Apple Settings / Linear 风格） -->
    <view v-for="section in listGroups" :key="section.title">
      <view class="section-head"><text class="section-title">{{ section.title }}</text></view>
      <view class="card list-card">
        <button v-for="item in section.items" :key="item.page" class="list-row pressable" @click="$emit('open', item.page)">
          <image class="list-svg" :src="iconFor(item.page)" mode="aspectFit" />
          <view class="list-copy">
            <view class="list-title">{{ item.title }}</view>
            <view class="caption">{{ item.note }}</view>
          </view>
          <text class="list-arrow">›</text>
        </button>
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'
import { dashboardSections, warehouseDashboardEntries } from '@/utils/warehouse-dashboard.mjs'
import { groupDigits } from '@/utils/admin-overview.mjs'

const props = defineProps({ profile: Object, stats: { type: Object, required: true }, loading: Boolean, error: String })
defineEmits(['open','refresh'])

const ICON_MAP = {
  'warehouse-customers': '/static/icons/wh-customers.png',
  'warehouse-orders': '/static/icons/wh-orders.png',
  'warehouse-sea': '/static/icons/wh-sea.png',
  'warehouse-rate-card': '/static/icons/wh-rate.png',
  'warehouse-contracts': '/static/icons/wh-contracts.png',
  'warehouse-settlement': '/static/icons/wh-settlement.png',
  'warehouse-profile': '/static/icons/list-building.png',
  'warehouse-staff': '/static/icons/list-staff.png',
  'warehouse-apply': '/static/icons/list-apply.png',
  'warehouse-onboarding': '/static/icons/list-progress.png',
  'warehouse-protection': '/static/icons/list-shield.png',
  'warehouse-erp': '/static/icons/list-erp.png',
  'warehouse-notice': '/static/icons/bell-slate.png',
  'account-security': '/static/icons/list-lock.png',
}
const iconFor = page => ICON_MAP[page] || '/static/icons/list-building.png'

const todayShare = computed(() => {
  const today = Number(props.stats.todayOrders) || 0
  const month = Number(props.stats.monthOrders) || 0
  if (!today || !month) return 0
  return Math.max(8, Math.min(100, Math.round((today / month) * 100)))
})
const allEntries = computed(() => warehouseDashboardEntries(props.profile, props.stats))
const primaryItems = computed(() => allEntries.value.filter(item => item.section === 0))
const listGroups = computed(() => {
  return [1, 2]
    .map(i => ({ title: dashboardSections[i], items: allEntries.value.filter(item => item.section === i) }))
    .filter(group => group.items.length)
})
</script>

<style scoped>
.wh-home { color: var(--park-ink); padding-bottom: 24rpx; }
.wh-hero {
  margin-top: 10rpx; padding: 32rpx 30rpx 28rpx;
  color: #ffffff; border: 0; border-radius: 28rpx;
  background: var(--hero-bg);
  box-shadow: 0 10rpx 26rpx rgba(61, 123, 250, 0.22);
}
.wh-bar-wrap { margin-top: 22rpx; }
.wh-hero > view, .wh-hero > text { position: relative; z-index: 1; }
.wh-figures { display: flex; align-items: flex-end; justify-content: space-between; gap: 16rpx; }
.wh-fig-k { color: rgba(255, 255, 255, 0.7); font-size: 22rpx; }
.wh-fig-main { margin-top: 8rpx; color: #ffffff; font-family: var(--font-display); font-size: 116rpx; font-weight: 700; letter-spacing: -1rpx; line-height: 1; font-variant-numeric: tabular-nums; }
.wh-fig-right { text-align: right; }
.wh-fig-side { margin-top: 8rpx; color: #ffffff; font-family: var(--font-display); font-size: 52rpx; font-weight: 700; line-height: 1; font-variant-numeric: tabular-nums; }
.wh-bar-track { height: 12rpx; margin-top: 22rpx; border-radius: 999rpx; background: rgba(255, 255, 255, 0.16); overflow: hidden; }
.wh-bar-fill { height: 100%; border-radius: 999rpx; background: #8fe0d1; }

.notice-strip { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: 22rpx 26rpx; background: #fffbeb; border-color: #fde68a; }
.notice-title { font-size: 27rpx; font-weight: 700; color: #92400e; }

.kpi-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; margin: 0 24rpx; }
.kpi-card {
  padding: 22rpx 24rpx; border-radius: 20rpx;
  background: var(--glass-bg); -webkit-backdrop-filter: var(--glass-blur); backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border); box-shadow: var(--glass-shadow);
}
.kpi-card.alert { border-color: #e6d19a; background: linear-gradient(160deg, rgba(245, 180, 60, 0.18) 0%, rgba(255, 255, 255, 0.6) 100%); }
.kpi-top { display: flex; align-items: center; justify-content: space-between; }
.alert-dot { width: 14rpx; height: 14rpx; border-radius: 50%; background: #d49b38; }
.kpi-val { margin-top: 10rpx; font-size: 40rpx; font-weight: 750; color: var(--park-ink); font-variant-numeric: tabular-nums; }
.kpi-val.primary { color: var(--park-blue); }
.unit { font-size: 22rpx; color: var(--park-muted); margin-left: 8rpx; font-weight: 500; }

.primary-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; margin: 0 24rpx; }
.primary-tile {
  display: flex; align-items: center; gap: 16rpx;
  width: 100%; margin: 0; padding: 20rpx 18rpx; text-align: left; line-height: 1.35;
  border-radius: 20rpx; background: var(--glass-bg); -webkit-backdrop-filter: var(--glass-blur); backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border); box-shadow: var(--glass-shadow);
}
.primary-tile::after { border: 0; }
.tile-ico-wrap {
  display: flex; align-items: center; justify-content: center;
  width: 72rpx; height: 72rpx; flex: 0 0 72rpx; border-radius: 16rpx;
  background: var(--ico-tile);
}
.tile-svg { width: 40rpx; height: 40rpx; display: block; }
.tile-copy { flex: 1; min-width: 0; }
.tile-title { font-size: 27rpx; font-weight: 700; color: var(--park-ink); }
.tile-note { margin-top: 4rpx; font-size: 21rpx; color: var(--park-muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.list-card { padding: 6rpx 26rpx; margin-top: 8rpx; }
.list-row {
  display: flex; align-items: center; gap: 18rpx;
  width: 100%; margin: 0; padding: 22rpx 0; text-align: left; line-height: 1.35;
  background: transparent; border-bottom: 1rpx solid var(--park-line); border-radius: 0;
}
.list-row:last-child { border-bottom: 0; }
.list-row::after { border: 0; }
.list-svg { width: 38rpx; height: 38rpx; flex: 0 0 38rpx; display: block; }
.list-copy { flex: 1; min-width: 0; }
.list-title { font-size: 27rpx; font-weight: 600; color: var(--park-ink); }
.list-arrow { color: #cbd5e1; font-size: 34rpx; }
.wh-error { color: var(--park-red); margin-bottom: 12rpx; }
</style>
