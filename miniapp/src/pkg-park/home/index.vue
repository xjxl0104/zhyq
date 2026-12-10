<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <image class="top-logo" src="/static/icons/dipark-logo.png" mode="aspectFit" />
        <text class="top-title">数智云仓</text>
        <text class="pos-pill">花都园区</text>
      </view>
      <view class="top-actions">
        <view class="notice-pill" @click="goTab('iot')">
          <image class="pill-ico" src="/static/icons/bell-slate.png" mode="aspectFit" />
          <text>{{ s.pendingAlarms > 0 ? s.pendingAlarms + ' 条告警' : '消息' }}</text>
        </view>
        <view class="notice-pill" @click="switchIdentity">切换身份</view>
      </view>
    </view>

    <view class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">今日入园车次 · 辆</view>
          <view class="hero-number">{{ s.totalTodayVehicles }}</view>
        </view>
        <view class="hero-pill" @click="goTab('vehicle')">车辆登记 ›</view>
      </view>
      <view class="balance-bar">
        <view class="seg-white" :style="{ width: ratios.in + '%' }" />
        <view class="seg-teal" :style="{ width: ratios.online + '%' }" />
        <view class="seg-dim" :style="{ width: ratios.rest + '%' }" />
      </view>
      <view class="hero-metrics">
        <view @click="goTab('vehicle')">
          <view class="hero-k"><view class="dot white" />在场车辆</view>
          <view class="hero-v">{{ s.inParkVehicles }}</view>
        </view>
        <view @click="goTab('iot')">
          <view class="hero-k"><view class="dot teal" />物联在线</view>
          <view class="hero-v">{{ s.onlineRate }}%</view>
        </view>
        <view @click="goTab('property')">
          <view class="hero-k"><view class="dot dim" />处理工单</view>
          <view class="hero-v">{{ s.activeOrders }}</view>
        </view>
      </view>
    </view>

    <view class="twin-banner" @click="openTwin">
      <view class="twin-left">
        <view class="twin-tag">3D 实景孪生 · 82,000 ㎡</view>
        <view class="twin-title">花都高标云仓三维视图</view>
        <view class="twin-sub">{{ s.pendingAlarms > 0 ? '3F 东区消防水压异常，点击定位楼层 ›' : '全园 7 层运行正常，点击旋转看仓 ›' }}</view>
      </view>
      <view class="mini-bldg">
        <view v-for="fl in floors" :key="fl" :class="['mb-fl', fl === 3 && s.pendingAlarms > 0 ? 'mb-fl-alert' : '']">
          <text>{{ fl }}F</text>
        </view>
      </view>
    </view>

    <view class="action-bar">
      <view class="cta-primary" @click="goTab('vehicle')">
        <image class="cta-ico" src="/static/icons/cta-plus-white.png" mode="aspectFit" />
        <text>进出车辆登记</text>
      </view>
      <view class="cta-secondary" @click="jump('property', { modal: 'repair' })"><text>极速报修</text></view>
    </view>

    <view class="card">
      <view class="dock-grid">
        <view class="dock-item" @click="jump('vehicle', { sub: 'gate' })">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/dock-dispatch.png" mode="aspectFit" /></view>
          <text class="dock-label">门岗核销</text>
        </view>
        <view class="dock-item" @click="jump('vehicle', { sub: 'visitor' })">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-users.png" mode="aspectFit" /></view>
          <text class="dock-label">访客预约</text>
        </view>
        <view class="dock-item" @click="goTab('iot')">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-shield.png" mode="aspectFit" /></view>
          <text class="dock-label">物联告警</text>
        </view>
        <view class="dock-item" @click="jump('property', { modal: 'bill' })">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/dock-wallet.png" mode="aspectFit" /></view>
          <text class="dock-label">账单查询</text>
        </view>
      </view>
    </view>

    <view class="section-head">
      <text class="section-title">实时动态与告警</text>
      <text class="section-link" @click="goTab('iot')">全部设备 ›</text>
    </view>
    <view class="card list-card">
      <view v-if="alarm" class="row">
        <view class="act-left">
          <view :class="['act-dot', alarm.status === 'pending' ? 'danger' : 'ok']" />
          <view>
            <view class="act-title">{{ alarm.status === 'pending' ? alarm.area : '3F 消防水压已转物业工单' }}</view>
            <view class="act-sub">{{ alarm.deviceCode }} · {{ alarm.time }}</view>
          </view>
        </view>
        <view :class="['pill-btn', alarm.status !== 'pending' ? 'ok' : '']" @click="dispatchAlarm(alarm.id)">
          {{ alarm.status === 'pending' ? '一键派单' : '已派单' }}
        </view>
      </view>
      <view v-for="v in recentVehicles" :key="v.id" class="row" @click="goTab('vehicle')">
        <view class="act-left">
          <view class="act-dot ok" />
          <view>
            <view class="act-title">{{ v.plateNo }} · {{ v.purpose }}</view>
            <view class="act-sub">{{ v.dock }} · {{ v.enterTime }} 入园</view>
          </view>
        </view>
        <text :class="['tag', v.status === 'in' ? '' : 'ok']">{{ v.status === 'in' ? '在场' : '已离场' }}</text>
      </view>
    </view>

    <ParkTabs current="home" :badge="s.pendingAlarms" />
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed } from 'vue'
import ParkTabs from '../components/ParkTabs.vue'
import { park, stats, dispatchAlarm, setIntent, goTab, openTwin, switchIdentity } from '../store'

const floors = [7, 6, 5, 4, 3, 2, 1]
const s = computed(() => stats())
const alarm = computed(() => park.alarms[0] || null)
const recentVehicles = computed(() => park.vehicles.slice(0, 2))
const ratios = computed(() => {
  const inRatio = Math.min(58, Math.round((s.value.inParkVehicles / 120) * 100))
  const online = s.value.pendingAlarms > 0 ? 34 : 42
  return { in: inRatio, online, rest: Math.max(0, 100 - inRatio - online) }
})

function jump(key, intent) {
  setIntent(intent)
  goTab(key)
}
</script>

<style>
@import '../park.css';

.top-actions { display: flex; gap: 10rpx; }
.list-card { padding: 12rpx 26rpx; }

.twin-banner {
  margin: 0 24rpx 18rpx;
  padding: 26rpx 28rpx;
  border-radius: 26rpx;
  background: linear-gradient(135deg, #0a1440 0%, #152b7a 60%, #1d5b8c 100%);
  color: #ffffff;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
  box-shadow: 0 10rpx 24rpx rgba(10, 20, 64, 0.22);
}
.twin-left { flex: 1; min-width: 0; }
.twin-tag {
  display: inline-block;
  padding: 4rpx 14rpx;
  border-radius: 999rpx;
  background: rgba(143, 224, 209, 0.2);
  color: #8fe0d1;
  font-size: 20rpx;
  font-weight: 600;
}
.twin-title { margin-top: 10rpx; font-size: 32rpx; font-weight: 700; color: #ffffff; }
.twin-sub { margin-top: 6rpx; font-size: 22rpx; color: rgba(255, 255, 255, 0.74); }
.mini-bldg {
  width: 112rpx;
  padding: 8rpx;
  border-radius: 14rpx;
  background: rgba(255, 255, 255, 0.08);
  border: 1rpx solid rgba(255, 255, 255, 0.16);
  display: flex;
  flex-direction: column;
  gap: 4rpx;
  flex-shrink: 0;
}
.mb-fl {
  height: 18rpx;
  border-radius: 4rpx;
  background: rgba(143, 224, 209, 0.28);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 14rpx;
  color: rgba(255, 255, 255, 0.9);
  font-weight: 700;
}
.mb-fl-alert { background: #e5484d; color: #ffffff; }
.act-left { display: flex; align-items: center; gap: 16rpx; flex: 1; min-width: 0; }
.act-title { font-size: 27rpx; font-weight: 600; color: var(--park-ink); }
.act-sub { margin-top: 4rpx; font-size: 22rpx; color: var(--park-muted); }
</style>
