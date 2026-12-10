<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <text class="top-title">物联监控</text>
        <text class="pos-pill">A 栋 1F–7F</text>
      </view>
      <text :class="['tag', s.pendingAlarms > 0 ? 'danger' : 'ok']">{{ s.pendingAlarms > 0 ? s.pendingAlarms + ' 项告警' : '全园正常' }}</text>
    </view>

    <view class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">物联设备在线率 · %</view>
          <view class="hero-number">{{ s.onlineRate }}%</view>
        </view>
        <view class="hero-pill" @click="openTwin">3D 定位模型 ›</view>
      </view>
      <view class="balance-bar">
        <view class="seg-white" :style="{ width: (s.pendingAlarms > 0 ? 96 : 100) + '%' }" />
        <view v-if="s.pendingAlarms > 0" class="seg-danger" style="width: 4%;" />
      </view>
      <view class="hero-metrics">
        <view>
          <view class="hero-k"><view class="dot white" />智能安防</view>
          <view class="hero-v">48</view>
        </view>
        <view>
          <view class="hero-k"><view class="dot teal" />智慧安消</view>
          <view class="hero-v">{{ s.pendingAlarms > 0 ? '111' : '112' }}</view>
        </view>
        <view>
          <view class="hero-k"><view class="dot dim" />道闸/货梯</view>
          <view class="hero-v">31</view>
        </view>
      </view>
    </view>

    <view v-if="alarm" :class="['card', 'alarm-box', alarm.status === 'pending' ? 'alarm-bad' : 'alarm-ok']">
      <view class="card-hd alarm-hd">
        <view class="alarm-head-left">
          <view :class="['act-dot', alarm.status === 'pending' ? 'danger' : 'ok']" />
          <text class="card-title">{{ alarm.status === 'pending' ? alarm.area : '3F 消防水压已转物业工单' }}</text>
        </view>
        <view :class="['pill-btn', alarm.status !== 'pending' ? 'ok' : '']" @click="dispatchAlarm(alarm.id)">
          {{ alarm.status === 'pending' ? '一键派单' : '已派单' }}
        </view>
      </view>
      <view class="gauge-row">
        <view class="gauge-track">
          <view :class="['gauge-fill', alarm.status === 'pending' ? 'bad' : 'ok']" :style="{ width: (alarm.status === 'pending' ? 60 : 88) + '%' }" />
          <view class="gauge-mark" style="left: 75%;" />
        </view>
        <text class="gauge-txt">{{ alarm.status === 'pending' ? '0.12 / 0.15 MPa' : '0.18 MPa 正常' }}</text>
      </view>
    </view>

    <view class="card">
      <view class="card-hd">
        <text class="card-title">楼层设备态势（点击筛选）</text>
        <text v-if="activeFloor !== 'all'" class="section-link" @click="activeFloor = 'all'">查看全部</text>
      </view>
      <view class="floor-matrix">
        <view
          v-for="row in floorRows"
          :key="row.label"
          :class="['fm-row', activeFloor === row.label ? 'fm-on' : '']"
          @click="selectFloor(row.label)"
        >
          <text class="fm-lbl">{{ row.label }}</text>
          <view class="fm-cells">
            <view
              v-for="(cell, idx) in row.cells"
              :key="idx"
              :class="['fm-cell', cell === 'bad' ? 'cell-bad' : (cell === 'dense' ? 'cell-dense' : 'cell-ok')]"
            />
          </view>
          <text :class="['fm-st', row.alert ? 'st-bad' : '']">{{ row.alert ? '水压低' : '正常' }}</text>
        </view>
      </view>
    </view>

    <view class="card list-card">
      <view class="card-hd tight">
        <text class="card-title">设备点位明细</text>
        <text class="tag">{{ devices.length }} 项</text>
      </view>
      <view v-for="d in devices" :key="d.code" class="row">
        <view>
          <view class="dev-t">{{ d.name }}</view>
          <view class="dev-s">{{ d.code }} · {{ d.floor }}</view>
        </view>
        <text :class="['tag', d.online ? 'ok' : 'danger']">{{ d.online ? '在线' : '水压异常' }}</text>
      </view>
    </view>

    <ParkTabs current="iot" :badge="s.pendingAlarms" />
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, ref } from 'vue'
import ParkTabs from '../components/ParkTabs.vue'
import { park, stats, dispatchAlarm, openTwin } from '../store'

const s = computed(() => stats())
const alarm = computed(() => park.alarms[0] || null)
const activeFloor = ref('all')
const floorRows = computed(() => {
  const hasAlarm = s.value.pendingAlarms > 0
  return [7, 6, 5, 4, 3, 2, 1].map(num => {
    const alert = num === 3 && hasAlarm
    const cells = [0, 1, 2, 3, 4, 5, 6, 7].map(idx => {
      if (alert && idx === 6) return 'bad'
      return (idx + num) % 3 === 0 ? 'dense' : 'ok'
    })
    return { label: num + 'F', alert, cells }
  })
})
const devices = computed(() => park.devices.filter(d => activeFloor.value === 'all' || d.floor === activeFloor.value))

function selectFloor(label) {
  activeFloor.value = activeFloor.value === label ? 'all' : label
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
.dev-s { margin-top: 4rpx; font-size: 22rpx; color: var(--park-muted); }
</style>
