<template>
  <view class="park-tabs-space" />
  <view class="park-tabs">
    <view
      v-for="tab in tabs"
      :key="tab.key"
      :class="['park-tab', tab.key === current ? 'on' : '']"
      @click="go(tab.key)"
    >
      <view class="park-tab-ico"><image class="park-tab-img" :src="tab.icon" mode="aspectFit" /></view>
      <text class="park-tab-txt">{{ tab.text }}</text>
      <text v-if="tab.key === 'iot' && badge > 0" class="park-tab-badge">{{ badge }}</text>
    </view>
  </view>
</template>

<script setup>
import { PARK_TABS, goTab } from '../store'

const props = defineProps({ current: { type: String, default: 'home' }, badge: { type: Number, default: 0 } })
const tabs = PARK_TABS // 按当前身份权限过滤（无物联权限时不显示“物联”）
function go(key) { if (key !== props.current) goTab(key) }
</script>

<style scoped>
.park-tabs-space { height: calc(120rpx + env(safe-area-inset-bottom)); }
.park-tabs {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 80;
  display: flex;
  padding: 10rpx 0 calc(10rpx + env(safe-area-inset-bottom));
  background: #ffffff;
  box-shadow: 0 -2rpx 16rpx rgba(13, 21, 48, 0.06);
}
.park-tab { position: relative; flex: 1; display: flex; flex-direction: column; align-items: center; gap: 6rpx; opacity: 0.55; }
.park-tab.on { opacity: 1; }
.park-tab-ico { width: 52rpx; height: 52rpx; display: flex; align-items: center; justify-content: center; border-radius: 14rpx; }
.park-tab.on .park-tab-ico { background: var(--ico-tile); }
.park-tab-img { width: 38rpx; height: 38rpx; }
.park-tab-txt { color: #8a90a0; font-size: 21rpx; }
.park-tab.on .park-tab-txt { color: #1f3fd1; font-weight: 600; }
.park-tab-badge {
  position: absolute;
  top: 0;
  left: 58%;
  min-width: 30rpx;
  height: 30rpx;
  padding: 0 8rpx;
  border-radius: 999rpx;
  background: #d14343;
  color: #ffffff;
  font-size: 19rpx;
  line-height: 30rpx;
  text-align: center;
}
</style>
