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
      <text v-if="tab.key === 'orders' && badge > 0" class="park-tab-badge">{{ badge }}</text>
    </view>
  </view>
</template>

<script setup>
import { PARK_TABS, goTab } from '../store'

const props = defineProps({ current: { type: String, default: 'home' }, badge: { type: Number, default: 0 } })
const tabs = PARK_TABS // 按身份（客户 / 物业一线）和后台授权过滤
function go(key) { if (key !== props.current) goTab(key) }
</script>

<style scoped>
/* 悬浮毛玻璃胶囊底栏：延续知事 iOS 版（iOS 26 液态玻璃页签栏）的样子。
 * 离屏幕四边留白、半透明 + 背景模糊、顶部一道高光；选中项衬一个浅灰小胶囊，未选中图标为深色。 */
.park-tabs-space { height: calc(168rpx + env(safe-area-inset-bottom)); }
.park-tabs {
  position: fixed;
  left: 28rpx;
  right: 28rpx;
  bottom: calc(14rpx + env(safe-area-inset-bottom));
  z-index: 80;
  display: flex;
  padding: 10rpx;
  border-radius: 999rpx;
  background: rgba(250, 251, 253, 0.66);
  -webkit-backdrop-filter: blur(24px) saturate(180%);
  backdrop-filter: blur(24px) saturate(180%);
  border: 1rpx solid rgba(255, 255, 255, 0.9);
  box-shadow:
    0 0 0 1rpx rgba(13, 21, 48, 0.06),
    0 18rpx 44rpx rgba(13, 21, 48, 0.14),
    inset 0 2rpx 0 rgba(255, 255, 255, 0.95),
    inset 0 -2rpx 6rpx rgba(13, 21, 48, 0.03);
}
.park-tab {
  position: relative;
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4rpx;
  height: 104rpx;
  border-radius: 999rpx;
  transition: background 0.2s ease;
}
.park-tab.on { background: rgba(118, 118, 128, 0.13); }
.park-tab-ico { width: 48rpx; height: 48rpx; display: flex; align-items: center; justify-content: center; }
.park-tab-img { width: 40rpx; height: 40rpx; filter: grayscale(1) brightness(0.18); }
.park-tab.on .park-tab-img { filter: none; }
.park-tab-txt { color: #0d1530; font-size: 21rpx; font-weight: 500; }
.park-tab.on .park-tab-txt { color: #1f3fd1; font-weight: 600; }
.park-tab-badge {
  position: absolute;
  top: 4rpx;
  left: 56%;
  min-width: 32rpx;
  height: 32rpx;
  padding: 0 8rpx;
  border-radius: 999rpx;
  background: #ff3b30;
  color: #ffffff;
  font-size: 20rpx;
  font-weight: 600;
  line-height: 32rpx;
  text-align: center;
  box-shadow: 0 0 0 3rpx rgba(255, 255, 255, 0.9);
}
</style>
