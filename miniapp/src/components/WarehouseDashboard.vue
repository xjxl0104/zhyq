<template>
  <view class="wh-home">
    <!-- 云仓主卡 -->
    <view class="card wh-hero">
      <view class="wh-hero-top">
        <text class="wh-role-pill">{{ profile ? (profile.isOwner ? '主账号 · 全部业务' : '业务员 · 本人客户') : '云仓工作台' }}</text>
        <text class="wh-state-pill">{{ JOIN[stats.joinStatus] || '读取中' }}</text>
      </view>
      <view class="wh-title">{{ profile?.warehouseName || stats.warehouseName || '云仓工作台' }}</view>
      <view class="wh-mode" v-if="stats.orderMode">订单模式：{{ modeLabel }}</view>

      <!-- 今日/本月发货占比可视化微进度条 -->
      <view class="wh-bar-wrap">
        <view class="wh-bar-head">
          <text>今日发货 {{ stats.todayOrders ?? '—' }} 票</text>
          <text>本月累计 {{ stats.monthOrders ?? '—' }} 票</text>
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
          <image class="tile-svg" :src="iconFor(item.page)" mode="aspectFit" />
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
import { JOIN } from '@/utils/warehouse-ui'
import { dashboardSections, warehouseDashboardEntries } from '@/utils/warehouse-dashboard.mjs'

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

const modeLabel = computed(() => ({ manual: '云山发货量同步', yunshan: '云山发货量同步', erp: '外部 ERP 接入', pending: '待配置订单接入' }[props.stats.orderMode] || '订单接入待确认'))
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
  margin-top: 10rpx; padding: 30rpx 28rpx 26rpx;
  color: #ffffff; border: 0;
  background: linear-gradient(145deg, #0f2937 0%, #114c5a 58%, #0e7490 100%);
  box-shadow: 0 14rpx 34rpx rgba(14, 74, 92, 0.2);
}
.wh-hero-top { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.wh-role-pill {
  padding: 6rpx 16rpx; border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.14); color: #cffafe; font-size: 21rpx; font-weight: 600;
}
.wh-state-pill {
  padding: 6rpx 16rpx; border-radius: 999rpx;
  background: rgba(52, 211, 153, 0.22); color: #a7f3d0; font-size: 21rpx; font-weight: 600;
}
.wh-title { margin-top: 20rpx; font-size: 38rpx; font-weight: 750; letter-spacing: -0.4rpx; }
.wh-mode { margin-top: 8rpx; color: rgba(255, 255, 255, 0.72); font-size: 23rpx; }
.wh-bar-wrap { margin-top: 24rpx; padding-top: 18rpx; border-top: 1rpx solid rgba(255, 255, 255, 0.14); }
.wh-bar-head { display: flex; justify-content: space-between; font-size: 21rpx; color: rgba(255, 255, 255, 0.8); font-variant-numeric: tabular-nums; }
.wh-bar-track { height: 10rpx; margin-top: 10rpx; border-radius: 999rpx; background: rgba(255, 255, 255, 0.16); overflow: hidden; }
.wh-bar-fill { height: 100%; border-radius: 999rpx; background: #5eead4; }

.notice-strip { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: 22rpx 26rpx; background: #fffbeb; border-color: #fde68a; }
.notice-title { font-size: 27rpx; font-weight: 700; color: #92400e; }

.kpi-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; margin: 0 24rpx; }
.kpi-card {
  padding: 22rpx 24rpx; border-radius: 20rpx;
  background: #ffffff; border: 1rpx solid var(--park-line);
  box-shadow: 0 4rpx 14rpx rgba(15, 23, 42, 0.03);
}
.kpi-card.alert { border-color: #fcd34d; background: #fffdf5; }
.kpi-top { display: flex; align-items: center; justify-content: space-between; }
.alert-dot { width: 14rpx; height: 14rpx; border-radius: 50%; background: #f59e0b; }
.kpi-val { margin-top: 10rpx; font-size: 40rpx; font-weight: 750; color: var(--park-ink); font-variant-numeric: tabular-nums; }
.kpi-val.primary { color: #0e7490; }
.unit { font-size: 22rpx; color: var(--park-muted); margin-left: 8rpx; font-weight: 500; }

.primary-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; margin: 0 24rpx; }
.primary-tile {
  display: flex; align-items: center; gap: 18rpx;
  width: 100%; margin: 0; padding: 24rpx 22rpx; text-align: left; line-height: 1.35;
  border-radius: 20rpx; background: #ffffff; border: 1rpx solid var(--park-line);
  box-shadow: 0 4rpx 14rpx rgba(15, 23, 42, 0.03);
}
.primary-tile::after { border: 0; }
.tile-svg { width: 48rpx; height: 48rpx; flex: 0 0 48rpx; display: block; }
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
