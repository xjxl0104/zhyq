<template>
  <view class="page-wrap entry-page">
    <view class="entry-header">
      <image class="entry-logo" src="/static/icons/dipark-logo.png" mode="aspectFit" />
      <view class="entry-title">选择你的身份</view>
      <view class="entry-sub">数智云仓 · 园区服务与全民营销</view>
    </view>

    <view class="role-list">
      <view class="role-card pressable" @click="goPark">
        <view class="role-icon">
          <image class="role-svg" src="/static/icons/list-building.png" mode="aspectFit" />
        </view>
        <view class="role-main">
          <view class="role-title">园区服务</view>
          <view class="role-desc">报修、访客预约、物品放行与账单；物业巡检与工单</view>
        </view>
        <text class="role-arrow">›</text>
      </view>

      <view class="role-card pressable" @click="goPartner">
        <view class="role-icon">
          <image class="role-svg" src="/static/icons/role-partner.png" mode="aspectFit" />
        </view>
        <view class="role-main">
          <view class="role-title">全民营销</view>
          <view class="role-desc">报备客户，追踪签约发货与团队绩效</view>
        </view>
        <text class="role-arrow">›</text>
      </view>

      <view class="role-card pressable" @click="goWarehouse">
        <view class="role-icon">
          <image class="role-svg" src="/static/icons/role-warehouse.png" mode="aspectFit" />
        </view>
        <view class="role-main">
          <view class="role-title">云仓商家</view>
          <view class="role-desc">管理云仓与价卡，业务员跟进客户</view>
        </view>
        <text class="role-arrow">›</text>
      </view>
    </view>

    <view class="tool-row pressable" @click="goPublicCalc">
      <image class="tool-svg" src="/static/icons/calc-spark.png" mode="aspectFit" />
      <view class="tool-main">
        <text class="tool-title">30 秒测算云仓底价</text>
        <text class="tool-desc">货主免登录</text>
      </view>
      <text class="tool-go">去测算 ›</text>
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

// 服务号菜单 / 外部链接用 role 指定入口：park=园区服务，partner=全民营销，warehouse=云仓商家。
// 其次，已登录直接进对应工作台；未登录停留在此页让用户选身份。
const ROLE_ENTRIES = { park: () => goPark(), partner: () => goPartner(), warehouse: () => goWarehouse() }

onLoad(q => {
  const role = ROLE_ENTRIES[q?.role]
  if (role) return role()
  if (q?.select === '1') return
  if (token.get()) return uni.switchTab({ url: '/pages/home/index' })
  if (warehouseToken.get()) return uni.reLaunch({ url: '/pages/warehouse-dashboard/index' })
})

function goPark() {
  uni.reLaunch({ url: '/pkg-park/home/index' })
}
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
/* 入口页：一屏只做一件事——选身份。
 * 层次：品牌 Logo + 标题 → 两张同权重身份卡 → 次级免登录工具行 → 演示文字链。
 * 品牌色只出现在 Logo、图标底和背后几团柔光斑里，卡片是毛玻璃。 */
.entry-page {
  padding: 0 0 64rpx;
}

.entry-header { padding: 72rpx 40rpx 8rpx; }
.entry-logo {
  display: block;
  width: 104rpx;
  height: 104rpx;
  border-radius: 50%;
}
.entry-title {
  margin-top: 36rpx;
  color: var(--park-ink);
  font-size: 48rpx;
  font-weight: 700;
  line-height: 1.2;
  letter-spacing: -0.5rpx;
}
.entry-sub {
  margin-top: 12rpx;
  color: var(--park-muted);
  font-size: 26rpx;
  line-height: 1.5;
}

.role-list { margin: 56rpx 32rpx 0; }
.role-card {
  display: flex;
  align-items: center;
  gap: 24rpx;
  padding: 32rpx 28rpx;
  background: var(--glass-bg);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  border: 1rpx solid var(--glass-border);
  border-radius: var(--radius-card);
  box-shadow: var(--glass-shadow);
}
.role-card + .role-card { margin-top: 20rpx; }
.role-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 80rpx;
  height: 80rpx;
  flex: 0 0 80rpx;
  border-radius: 18rpx;
  background: var(--ico-tile);
}
.role-svg { display: block; width: 44rpx; height: 44rpx; }
.role-main { flex: 1; min-width: 0; }
.role-title { color: var(--park-ink); font-size: 32rpx; font-weight: 600; line-height: 1.3; }
.role-desc { margin-top: 6rpx; color: var(--park-muted); font-size: 24rpx; line-height: 1.45; }
.role-arrow { color: var(--park-subtle); font-size: 40rpx; line-height: 1; }

/* 次级工具：无卡片投影、低一档字号，作为轻入口衔接在主卡下方 */
.tool-row {
  display: flex;
  align-items: center;
  gap: 16rpx;
  margin: 28rpx 32rpx 0;
  padding: 24rpx 28rpx;
  border-radius: var(--radius-ctl);
  background: rgba(79, 193, 174, 0.1);
}
.tool-svg { display: block; width: 40rpx; height: 40rpx; flex: 0 0 40rpx; }
.tool-main { flex: 1; min-width: 0; display: flex; align-items: baseline; gap: 12rpx; flex-wrap: wrap; }
.tool-title { color: var(--park-ink-2); font-size: 27rpx; font-weight: 600; }
.tool-desc { color: var(--park-muted); font-size: 22rpx; }
.tool-go { color: var(--park-blue); font-size: 24rpx; font-weight: 600; white-space: nowrap; }

.demo-aux-wrap { margin-top: 40rpx; text-align: center; }
.demo-aux-link {
  display: inline-block;
  width: auto;
  margin: 0 auto;
  padding: 12rpx 24rpx;
  color: var(--park-muted);
  background: transparent;
  font-size: 24rpx;
  line-height: 1.5;
}
.demo-aux-link::after { display: none; }
</style>
