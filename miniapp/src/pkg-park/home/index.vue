<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <image class="top-logo" src="/static/icons/dipark-logo.png" mode="aspectFit" />
        <text class="top-title">数智云仓</text>
        <text v-if="me" class="pos-pill">{{ me.org }}</text>
      </view>
      <view class="top-actions">
        <view v-if="caps.iot" class="notice-pill" @click="goTab('iot')">
          <image class="pill-ico" src="/static/icons/bell-slate.png" mode="aspectFit" />
          <text>{{ pendingAlarms > 0 ? pendingAlarms + ' 条告警' : '无告警' }}</text>
        </view>
        <view class="notice-pill" @click="switchIdentity">切换身份</view>
      </view>
    </view>

    <view v-if="me" class="who">
      <text>{{ me.name }} · {{ me.kind === 'staff' ? '物业员工' : '入驻企业' }} · {{ me.phone }}</text>
      <text class="section-link" @click="confirmLogout">退出登录</text>
    </view>

    <view class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">今日入园车次 · 辆</view>
          <view class="hero-number">{{ ov.todayVehicles ?? '—' }}</view>
        </view>
        <view class="hero-pill" @click="jump('vehicle', { sub: caps.vehicleEnter ? 'register' : 'visitor' })">{{ caps.vehicleEnter ? '车辆登记 ›' : '访客预约 ›' }}</view>
      </view>
      <view class="balance-bar">
        <view class="seg-white" :style="{ width: ratios.in + '%' }" />
        <view class="seg-teal" :style="{ width: ratios.online + '%' }" />
        <view class="seg-dim" :style="{ width: ratios.rest + '%' }" />
      </view>
      <view class="hero-metrics">
        <view @click="goTab('vehicle')">
          <view class="hero-k"><view class="dot white" />在场车辆</view>
          <view class="hero-v">{{ ov.inPark ?? '—' }}</view>
        </view>
        <view v-if="caps.iot" @click="goTab('iot')">
          <view class="hero-k"><view class="dot teal" />物联在线</view>
          <view class="hero-v">{{ ov.onlineRate == null ? '—' : ov.onlineRate + '%' }}</view>
        </view>
        <view v-else @click="jump('vehicle', { sub: 'visitor' })">
          <view class="hero-k"><view class="dot teal" />访客预约</view>
          <view class="hero-v">办理 ›</view>
        </view>
        <view @click="goTab('property')">
          <view class="hero-k"><view class="dot dim" />{{ me && me.kind === 'tenant' ? '我的报修' : '处理中工单' }}</view>
          <view class="hero-v">{{ ov.activeOrders ?? '—' }}</view>
        </view>
      </view>
    </view>

    <view class="twin-banner" @click="openTwin">
      <view class="twin-left">
        <view class="twin-tag">3D 实景孪生 · 82,000 ㎡</view>
        <view class="twin-title">花都高标云仓三维视图</view>
        <view class="twin-sub">{{ pendingAlarms > 0 ? pendingAlarms + ' 条设备告警待处理，点击查看三维视图 ›' : '点击旋转看仓 ›' }}</view>
      </view>
      <view class="mini-bldg">
        <view v-for="fl in floors" :key="fl" class="mb-fl"><text>{{ fl }}F</text></view>
      </view>
    </view>

    <view class="action-bar">
      <view class="cta-primary" @click="jump('vehicle', { sub: caps.vehicleEnter ? 'register' : 'visitor' })">
        <image class="cta-ico" src="/static/icons/cta-plus-white.png" mode="aspectFit" />
        <text>{{ caps.vehicleEnter ? '进出车辆登记' : '访客 / 车辆预约' }}</text>
      </view>
      <view class="cta-secondary" @click="jump('property', { modal: 'repair' })"><text>极速报修</text></view>
    </view>

    <view class="card">
      <view class="dock-grid">
        <view v-if="caps.vehicles" class="dock-item" @click="jump('vehicle', { sub: 'gate' })">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/dock-dispatch.png" mode="aspectFit" /></view>
          <text class="dock-label">门岗核销</text>
        </view>
        <view class="dock-item" @click="jump('vehicle', { sub: 'visitor' })">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-users.png" mode="aspectFit" /></view>
          <text class="dock-label">访客预约</text>
        </view>
        <view v-if="caps.iot" class="dock-item" @click="goTab('iot')">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-shield.png" mode="aspectFit" /></view>
          <text class="dock-label">物联告警</text>
        </view>
        <view v-else-if="canApply" class="dock-item" @click="jump('property', { modal: 'apply' })">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-shield.png" mode="aspectFit" /></view>
          <text class="dock-label">装修放行</text>
        </view>
        <view v-if="caps.bills" class="dock-item" @click="jump('property', { modal: 'bill' })">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/dock-wallet.png" mode="aspectFit" /></view>
          <text class="dock-label">账单查询</text>
        </view>
        <view v-if="!caps.vehicles" class="dock-item" @click="jump('property', { modal: 'repair' })">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-check.png" mode="aspectFit" /></view>
          <text class="dock-label">极速报修</text>
        </view>
      </view>
    </view>

    <view class="section-head">
      <text class="section-title">{{ caps.iot || caps.vehicles ? '实时动态与告警' : '我的报修进度' }}</text>
      <text class="section-link" @click="caps.iot ? goTab('iot') : goTab('property')">查看全部 ›</text>
    </view>
    <view class="card list-card">
      <view v-for="a in ov.alarms || []" :key="'a' + a.id" class="row">
        <view class="act-left">
          <view :class="['act-dot', a.orderCode ? 'ok' : 'danger']" />
          <view>
            <view class="act-title">{{ a.location ? a.location + ' · ' : '' }}{{ a.content || a.type || '设备告警' }}</view>
            <view class="act-sub">{{ a.deviceName || a.deviceCode || '设备' }} · {{ fmtTime(a.time) }}</view>
          </view>
        </view>
        <view v-if="a.orderCode" class="pill-btn ok">已派单</view>
        <view v-else-if="caps.dispatch" class="pill-btn" @click="dispatch(a)">一键派单</view>
        <text v-else class="tag danger">{{ ALARM_STATUS[a.status] || '告警' }}</text>
      </view>
      <view v-for="v in ov.vehicles || []" :key="'v' + v.id" class="row" @click="jump('vehicle', { sub: 'gate' })">
        <view class="act-left">
          <view class="act-dot ok" />
          <view>
            <view class="act-title">{{ v.plateNo }}</view>
            <view class="act-sub">{{ fmtTime(v.enterTime) }} 入园{{ v.leaveTime ? ' · ' + fmtTime(v.leaveTime) + ' 离场' : '' }}</view>
          </view>
        </view>
        <text :class="['tag', v.status === 1 ? '' : 'ok']">{{ v.status === 1 ? '在场' : '已离场' }}</text>
      </view>
      <view v-for="w in orders" :key="'w' + w.id" class="row" @click="goTab('property')">
        <view class="act-left">
          <view :class="['act-dot', w.status >= 5 ? 'ok' : 'warn']" />
          <view>
            <view class="act-title">{{ w.title }}</view>
            <view class="act-sub">{{ w.code }} · {{ fmtTime(w.createTime) }}</view>
          </view>
        </view>
        <text :class="['tag', w.status >= 5 ? 'ok' : 'warn']">{{ ORDER_STATUS[w.status] }}</text>
      </view>
      <view v-if="loaded && isEmpty" class="empty">暂无动态</view>
      <view v-if="!loaded" class="empty">加载中…</view>
    </view>

    <ParkTabs current="home" :badge="pendingAlarms" />
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, ref } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import ParkTabs from '../components/ParkTabs.vue'
import { park, api, caps, ensureLogin, logout, setIntent, goTab, openTwin, switchIdentity, fmtTime, ORDER_STATUS, ALARM_STATUS } from '../store'

const floors = [7, 6, 5, 4, 3, 2, 1]
const me = computed(() => park.me)
const ov = ref({})
const orders = ref([])
const loaded = ref(false)
const canApply = computed(() => me.value?.kind === 'tenant')
const pendingAlarms = computed(() => Number(ov.value.pendingAlarms || 0))
const isEmpty = computed(() => !(ov.value.alarms || []).length && !(ov.value.vehicles || []).length && !orders.value.length)
const ratios = computed(() => {
  const total = Math.max(Number(ov.value.todayVehicles || 0), Number(ov.value.inPark || 0), 1)
  const inRatio = Math.min(60, Math.round(Number(ov.value.inPark || 0) / total * 60))
  const online = caps.value.iot ? Math.round(Number(ov.value.onlineRate || 0) * 0.3) : 20
  return { in: inRatio, online, rest: Math.max(0, 100 - inRatio - online) }
})

async function load() {
  try {
    if (!(await ensureLogin())) return
    ov.value = await api.get('/overview')
    orders.value = caps.value.iot || caps.value.vehicles ? [] : (await api.get('/workorders')).slice(0, 3)
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { loaded.value = true; uni.stopPullDownRefresh() }
}
onShow(load)
onPullDownRefresh(load)

let dispatching = false
async function dispatch(alarm) {
  if (dispatching) return
  dispatching = true
  try {
    const r = await api.post(`/alarms/${alarm.id}/dispatch`)
    uni.showToast({ title: r.created ? '已确认告警并生成工单' : '该告警已派过单', icon: 'none' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { dispatching = false }
}

function confirmLogout() {
  uni.showModal({ title: '退出园区服务', content: '退出后需重新用手机号登录。', success: r => r.confirm && logout() })
}

function jump(key, intent) {
  setIntent(intent)
  goTab(key)
}
</script>

<style>
@import '../park.css';

.top-actions { display: flex; gap: 10rpx; }
.who { display: flex; justify-content: space-between; align-items: center; gap: 16rpx; margin: 0 32rpx 16rpx; color: #58617d; font-size: 24rpx; }
.empty { padding: 32rpx 0; text-align: center; color: #8a94aa; font-size: 26rpx; }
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
