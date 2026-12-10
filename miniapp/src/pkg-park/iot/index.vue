<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <text class="top-title">物联监控</text>
        <text class="pos-pill">{{ data.deviceTotal ?? 0 }} 台设备</text>
      </view>
      <text :class="['tag', alarms.length > 0 ? 'danger' : 'ok']">{{ alarms.length > 0 ? alarms.length + ' 项告警' : '全园正常' }}</text>
    </view>

    <view class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">物联设备在线率 · %</view>
          <view class="hero-number">{{ data.onlineRate == null ? '—' : data.onlineRate + '%' }}</view>
        </view>
        <view class="hero-pill" @click="openTwin">3D 定位模型 ›</view>
      </view>
      <view class="balance-bar">
        <view class="seg-white" :style="{ width: (data.onlineRate || 0) + '%' }" />
        <view class="seg-danger" :style="{ width: (100 - (data.onlineRate || 0)) + '%' }" />
      </view>
      <view class="hero-metrics">
        <view v-for="c in topCategories" :key="c.name">
          <view class="hero-k"><view class="dot white" />{{ c.name }}</view>
          <view class="hero-v">{{ c.online }}/{{ c.total }}</view>
        </view>
      </view>
    </view>

    <view v-for="a in alarms" :key="a.id" :class="['card', 'alarm-box', a.orderCode ? 'alarm-ok' : 'alarm-bad']">
      <view class="card-hd alarm-hd">
        <view class="alarm-head-left">
          <view :class="['act-dot', a.orderCode ? 'ok' : 'danger']" />
          <text class="card-title">{{ a.location ? a.location + ' · ' : '' }}{{ a.content || a.type || '设备告警' }}</text>
        </view>
        <view v-if="a.orderCode" class="pill-btn ok">已派单</view>
        <view v-else-if="caps.dispatch" class="pill-btn" @click="dispatch(a)">一键派单</view>
      </view>
      <view class="dev-s">
        {{ a.deviceName || a.deviceCode || '设备' }} · {{ ALARM_LEVEL[a.level] || '-' }}级 · {{ ALARM_STATUS[a.status] || '' }}
        · {{ fmtTime(a.time) }}{{ a.count > 1 ? ' · 累计 ' + a.count + ' 次' : '' }}{{ a.orderCode ? ' · 工单 ' + a.orderCode : '' }}
      </view>
    </view>

    <view class="card">
      <view class="card-hd">
        <text class="card-title">设备分类态势（点击筛选）</text>
        <text v-if="active !== 'all'" class="section-link" @click="active = 'all'">查看全部</text>
      </view>
      <view class="floor-matrix">
        <view v-for="row in rows" :key="row.name" :class="['fm-row', active === row.name ? 'fm-on' : '']" @click="select(row.name)">
          <text class="fm-lbl cat-lbl">{{ row.name }}</text>
          <view class="fm-cells">
            <view v-for="d in row.devices" :key="d.id" :class="['fm-cell', d.status === 1 ? 'cell-ok' : (d.status === 2 || d.status === 3 ? 'cell-bad' : 'cell-dense')]" />
          </view>
          <text :class="['fm-st', row.bad ? 'st-bad' : '']">{{ row.bad ? row.bad + ' 异常' : '正常' }}</text>
        </view>
        <view v-if="loaded && !rows.length" class="empty">后台暂无设备档案</view>
      </view>
    </view>

    <view class="card list-card">
      <view class="card-hd tight">
        <text class="card-title">设备点位明细</text>
        <text class="tag">{{ devices.length }} 项</text>
      </view>
      <view v-for="d in devices" :key="d.id" class="row">
        <view>
          <view class="dev-t">{{ d.name }}</view>
          <view class="dev-s">{{ d.code }}{{ d.location ? ' · ' + d.location : '' }}</view>
        </view>
        <text :class="['tag', d.status === 1 ? 'ok' : (d.status === 2 || d.status === 3 ? 'danger' : 'neutral')]">{{ DEVICE_STATUS[d.status] || '未知' }}</text>
      </view>
    </view>

    <ParkTabs current="iot" :badge="alarms.length" />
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
import { api, caps, ensureLogin, goTab, openTwin, fmtTime, ALARM_LEVEL, ALARM_STATUS, DEVICE_STATUS } from '../store'

const data = ref({})
const loaded = ref(false)
const active = ref('all')
const alarms = computed(() => data.value.alarms || [])
const topCategories = computed(() => (data.value.categories || []).slice().sort((a, b) => b.total - a.total).slice(0, 3))
const rows = computed(() => {
  const groups = {}
  for (const d of data.value.devices || []) {
    const key = d.category || '其他'
    if (!groups[key]) groups[key] = []
    groups[key].push(d)
  }
  return Object.entries(groups).map(([name, list]) => ({
    name, devices: list.slice(0, 24), bad: list.filter(d => d.status === 2 || d.status === 3).length,
  }))
})
const devices = computed(() => (data.value.devices || []).filter(d => active.value === 'all' || (d.category || '其他') === active.value))

async function load() {
  try {
    const me = await ensureLogin()
    if (!me) return
    if (!me.caps?.iot) return goTab('home')
    data.value = await api.get('/iot')
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { loaded.value = true; uni.stopPullDownRefresh() }
}
onShow(load)
onPullDownRefresh(load)

function select(name) { active.value = active.value === name ? 'all' : name }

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
</script>

<style>
@import '../park.css';

.list-card { padding: 16rpx 26rpx; }
.card-hd.tight { margin-bottom: 8rpx; }
.alarm-hd { margin-bottom: 12rpx; }
.alarm-box { border-left: 8rpx solid var(--park-red); }
.alarm-box.alarm-ok { border-left-color: var(--park-brand); }
.alarm-head-left { display: flex; align-items: center; gap: 12rpx; flex: 1; min-width: 0; }
.gauge-row { display: flex; align-items: center; gap: 16rpx; }
.gauge-track { position: relative; flex: 1; height: 14rpx; border-radius: 999rpx; background: #e6e9f0; overflow: hidden; }
.gauge-fill { height: 100%; border-radius: 999rpx; }
.gauge-fill.bad { background: var(--park-red); }
.gauge-fill.ok { background: var(--park-brand); }
.gauge-mark { position: absolute; top: 0; bottom: 0; width: 4rpx; background: var(--park-ink); }
.gauge-txt { font-size: 22rpx; font-weight: 700; color: var(--park-text-2); white-space: nowrap; }
.floor-matrix { display: flex; flex-direction: column; gap: 10rpx; }
.fm-row { display: flex; align-items: center; gap: 14rpx; padding: 8rpx 10rpx; border-radius: 12rpx; }
.fm-on { background: var(--park-blue-soft); }
.fm-lbl { width: 46rpx; font-size: 22rpx; font-weight: 700; color: var(--park-ink); }
.fm-cells { flex: 1; display: grid; grid-template-columns: repeat(8, 1fr); gap: 6rpx; }
.fm-cell { height: 20rpx; border-radius: 4rpx; }
.cell-ok { background: rgba(63, 184, 164, 0.38); }
.cell-dense { background: rgba(31, 63, 209, 0.32); }
.cell-bad { background: #d14343; }
.fm-st { width: 72rpx; text-align: right; font-size: 21rpx; color: var(--park-muted); }
.st-bad { color: var(--park-red); font-weight: 700; }
.dev-t { font-size: 27rpx; font-weight: 600; color: var(--park-ink); }
.dev-s { margin-top: 4rpx; font-size: 22rpx; color: var(--park-muted); line-height: 1.5; }
.cat-lbl { width: 120rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.empty { padding: 24rpx 0; text-align: center; color: #8a94aa; font-size: 26rpx; }
</style>
