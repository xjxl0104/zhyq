<template>
  <view class="page-wrap entry-page">
    <view class="card hero-card entry-banner">
      <view class="banner-top">
        <view class="brand-emblem">
          <image class="emblem-img" src="/static/icons/brand-cube.png" mode="aspectFit" />
        </view>
        <view class="banner-kicker">DIPARK · 智慧园区</view>
      </view>
      <view class="banner-title">数智云仓全民营销助手</view>
      <view class="banner-sub">请选择您的业务身份进入对应工作台</view>
      <view class="banner-pills">
        <text class="banner-pill">客户推荐追踪</text>
        <text class="banner-pill">发货量可视化</text>
        <text class="banner-pill">绩效透明结算</text>
      </view>
    </view>

    <view class="section-head entry-sec-head">
      <text class="section-title">选择登录身份</text>
      <text class="caption">双端独立权限</text>
    </view>

    <view class="card role-card pressable" @click="goPartner">
      <image class="role-svg" src="/static/icons/role-partner.png" mode="aspectFit" />
      <view class="role-main">
        <view class="role-top">
          <text class="role-title">全民营销</text>
          <text class="tag">推荐 · 收益</text>
        </view>
        <view class="role-desc">报备客户、追踪签约发货与团队绩效</view>
      </view>
      <view class="role-arrow">›</view>
    </view>

    <view class="card role-card pressable" @click="goWarehouse">
      <image class="role-svg" src="/static/icons/role-warehouse.png" mode="aspectFit" />
      <view class="role-main">
        <view class="role-top">
          <text class="role-title">云仓商家</text>
          <text class="tag ok">承接 · 履约</text>
        </view>
        <view class="role-desc">主账号管理云仓与价卡，业务员跟进客户</view>
      </view>
      <view class="role-arrow">›</view>
    </view>

    <view class="section-head entry-sec-head">
      <text class="section-title">免登录快捷工具</text>
    </view>

    <view class="card tool-strip pressable" @click="goPublicCalc">
      <image class="tool-svg" src="/static/icons/calc-spark.png" mode="aspectFit" />
      <view class="tool-main">
        <view class="tool-title">30 秒测算云仓底价</view>
        <view class="tool-desc">发货货主专用 · 多仓一口价对比</view>
      </view>
      <view class="tool-cta">立即测算</view>
    </view>

    <view v-if="showDemo" class="demo-aux-wrap">
      <button class="demo-aux-link" @click="goDemo">先体验功能演示（示例数据） ›</button>
    </view>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { onLoad } from '@dcloudio/uni-app'
import { token, warehouseToken } from '@/utils/request'
import { demoEntryEnabled } from '@/utils/demo-entry-env'

const showDemo = typeof demoEntryEnabled === 'boolean' ? demoEntryEnabled : true

// 已登录直接进对应工作台;未登录停留在此页让用户选身份
onLoad(q => {
  if (q?.select === '1') return
  if (token.get()) return uni.switchTab({ url: '/pages/home/index' })
  if (warehouseToken.get()) return uni.reLaunch({ url: '/pages/warehouse-dashboard/index' })
})

function goPartner() {
  if (token.get()) return uni.switchTab({ url: '/pages/home/index' })
  uni.reLaunch({ url: '/pages/login/index' })
}
function goWarehouse() {
  uni.reLaunch({ url: warehouseToken.get() ? '/pages/warehouse-dashboard/index' : '/pages/warehouse-login/index' })
}
function goPublicCalc() {
  uni.navigateTo({ url: '/pages/public-calc/index' })
}
function goDemo() { if (showDemo) uni.navigateTo({ url: '/pages/demo/index' }) }
</script>

<style scoped>
.entry-page { padding: 12rpx 0 56rpx; }
.entry-banner { padding: 34rpx 30rpx 30rpx; }
.banner-top { display: flex; align-items: center; gap: 14rpx; }
.brand-emblem {
  display: flex; align-items: center; justify-content: center;
  width: 56rpx; height: 56rpx; border-radius: 16rpx;
  background: rgba(255, 255, 255, 0.12); border: 1rpx solid rgba(255, 255, 255, 0.16);
}
.emblem-img { width: 34rpx; height: 34rpx; display: block; }
.banner-kicker { color: #93c5fd; font-size: 22rpx; font-weight: 600; letter-spacing: 2rpx; }
.banner-title { margin-top: 22rpx; font-size: 42rpx; font-weight: 700; letter-spacing: -0.5rpx; }
.banner-sub { margin-top: 8rpx; color: rgba(255, 255, 255, 0.72); font-size: 24rpx; }
.banner-pills { display: flex; flex-wrap: wrap; gap: 10rpx; margin-top: 22rpx; }
.banner-pill {
  padding: 6rpx 16rpx; border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.1); border: 1rpx solid rgba(255, 255, 255, 0.14);
  color: rgba(255, 255, 255, 0.88); font-size: 21rpx;
}
.entry-sec-head { margin-top: 26rpx; margin-bottom: 10rpx; }
.role-card { display: flex; align-items: center; gap: 24rpx; padding: 32rpx 28rpx; margin-top: 14rpx; margin-bottom: 14rpx; }
.role-svg { width: 64rpx; height: 64rpx; flex: 0 0 64rpx; display: block; }
.role-main { flex: 1; min-width: 0; }
.role-top { display: flex; align-items: center; gap: 12rpx; }
.role-title { color: var(--park-ink); font-size: 32rpx; font-weight: 700; }
.role-desc { margin-top: 8rpx; color: var(--park-muted); font-size: 24rpx; line-height: 1.45; }
.role-arrow { color: #cbd5e1; font-size: 42rpx; line-height: 1; }

.tool-strip {
  display: flex; align-items: center; gap: 20rpx;
  padding: 26rpx 26rpx; margin-top: 12rpx;
  background: linear-gradient(135deg, #fffbeb 0%, #ffffff 68%);
  border-color: #fde68a;
}
.tool-svg { width: 56rpx; height: 56rpx; flex: 0 0 56rpx; display: block; }
.tool-main { flex: 1; min-width: 0; }
.tool-title { color: #0f172a; font-size: 28rpx; font-weight: 700; }
.tool-desc { margin-top: 4rpx; color: #64748b; font-size: 22rpx; }
.tool-cta {
  padding: 10rpx 22rpx; border-radius: 999rpx;
  background: #d97706; color: #ffffff; font-size: 22rpx; font-weight: 600;
  white-space: nowrap;
}

.demo-aux-wrap { margin-top: 32rpx; text-align: center; }
.demo-aux-link {
  display: inline-block; width: auto; margin: 0 auto; padding: 12rpx 24rpx;
  color: var(--park-muted); background: transparent; font-size: 24rpx; line-height: 1.5;
}
.demo-aux-link::after { display: none; }
</style>
