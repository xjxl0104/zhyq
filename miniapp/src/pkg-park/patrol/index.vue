<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <text class="top-title">今日巡检</text>
        <text class="pos-pill">{{ dateText }}</text>
      </view>
      <view class="notice-pill">{{ doneCount }}/{{ scope.length }} 班次完成</view>
    </view>

    <view class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">检查项完成率 · %</view>
          <view class="hero-number">{{ loaded ? rate : '—' }}</view>
        </view>
        <view v-if="firstOpen" class="hero-pill pressable" @click="open(firstOpen)">{{ firstOpen.done ? '继续打卡' : '开始打卡' }} ›</view>
      </view>
      <!-- 四段式：已打卡 / 进行中待打卡 / 已超时未打 / 未开始 -->
      <view class="balance-bar">
        <view class="seg-white" :style="{ width: bar.done + '%' }" />
        <view class="seg-teal" :style="{ width: bar.doing + '%' }" />
        <view class="seg-danger" :style="{ width: bar.late + '%' }" />
        <view class="seg-dim" :style="{ width: bar.rest + '%' }" />
      </view>
      <view class="hero-metrics">
        <view><view class="hero-k"><view class="dot white" />已打卡</view><view class="hero-v">{{ itemsDone }}</view></view>
        <view><view class="hero-k"><view class="dot teal" />待打卡</view><view class="hero-v">{{ itemsTotal - itemsDone }}</view></view>
        <view><view class="hero-k"><view class="dot red" />超时班次</view><view class="hero-v">{{ overdue }}</view></view>
      </view>
    </view>

    <!-- 按类别统计：设备 / 巡更 / 保洁 / 绿化 -->
    <view v-if="modStats.length" class="pulse-grid" :style="{ gridTemplateColumns: 'repeat(' + Math.min(modStats.length, 4) + ', minmax(0, 1fr))' }">
      <view v-for="m in modStats" :key="m.key" :class="['pulse-card', mod === m.key ? 'pulse-card--accent' : '', 'pressable']" @click="mod = mod === m.key ? 'ALL' : m.key">
        <view class="pulse-label">{{ m.text }}</view>
        <view :class="['pulse-val', m.late ? 'danger' : mod === m.key ? 'primary' : '']">{{ m.done }}<text class="pulse-of">/{{ m.n }}</text></view>
        <view class="mini-bar"><view :class="['mini-in', m.late ? 'red' : '']" :style="{ width: (m.items ? Math.round(m.itemsDone * 100 / m.items) : 0) + '%' }" /></view>
      </view>
    </view>

    <view v-if="!registered" class="card tip">你的手机号还没登记为巡检人，下面是今天全部班次。请主管在后台「巡检人」里加上你的手机号。</view>

    <template v-for="g in groups" :key="g.key">
      <view class="section-head">
        <text class="section-title">{{ g.title }} · {{ g.list.length }}</text>
        <text v-if="mod !== 'ALL'" class="section-link" @click="mod = 'ALL'">看全部类别 ›</text>
      </view>
      <view v-for="t in g.list" :key="t.id" :class="['card', 'task', t.status === 'OVERDUE' ? 'late' : '', t.status === 'COMPLETED' ? 'done' : '', 'pressable']" @click="open(t)">
        <view class="task-top">
          <view class="dock-ico-wrap mod-ico"><image class="dock-img" :src="ICON[t.module] || ICON.EQUIPMENT" mode="aspectFit" /></view>
          <view class="grow">
            <view class="card-title">{{ t.name }}</view>
            <view class="sub">{{ t.moduleLabel }}{{ t.slot ? ' · ' + t.slot : '' }} · {{ t.area || '全园' }}</view>
          </view>
          <text :class="['tag', tone(t.status)]">{{ TASK_STATUS[t.status] }}</text>
        </view>
        <view class="task-prog">
          <view class="mini-bar grow"><view :class="['mini-in', t.status === 'OVERDUE' ? 'red' : t.status === 'COMPLETED' ? 'ok' : '']" :style="{ width: pct(t) + '%' }" /></view>
          <text class="task-n">{{ t.done }}/{{ t.total }}</text>
        </view>
        <view class="task-foot">
          <text :class="t.status === 'OVERDUE' ? 'red-t' : ''">{{ t.deadline ? fmtTime(t.deadline) + ' 截止' : '不限时' }}{{ t.inspector ? ' · ' + t.inspector : '' }}</text>
          <text v-if="t.issues" class="red-t">{{ t.issues }} 处异常</text>
        </view>
      </view>
    </template>
    <view v-if="loaded && !shown.length" class="card empty">今天没有{{ mod === 'ALL' ? '' : '这一类的' }}巡检班次，班次由后台巡检模板按天生成。</view>
    <view v-if="!loaded" class="card empty">正在读取…</view>

    <ParkTabs current="patrol" />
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
import { api, ensureLogin, fmtTime, TASK_STATUS } from '../store'

const MOD = { EQUIPMENT: '设备巡检', PATROL: '安防巡更', CLEANING: '保洁检查', GREENING: '绿化检查' }
const ICON = { EQUIPMENT: '/static/icons/list-settings.png', PATROL: '/static/icons/list-shield.png', CLEANING: '/static/icons/list-check.png', GREENING: '/static/icons/list-building.png' }
const tasks = ref([])
const registered = ref(true)
const loaded = ref(false)
const mod = ref('ALL')
const d = new Date()
const dateText = `${d.getMonth() + 1}月${d.getDate()}日 周${'日一二三四五六'[d.getDay()]}`

const scope = computed(() => registered.value ? tasks.value.filter(t => t.mine) : tasks.value)
const shown = computed(() => scope.value.filter(t => mod.value === 'ALL' || t.module === mod.value))
const order = { OVERDUE: 0, IN_PROGRESS: 1, PENDING: 2 }
const groups = computed(() => [
  { key: 'todo', title: '待完成', list: shown.value.filter(t => t.status !== 'COMPLETED').slice().sort((a, b) => (order[a.status] ?? 3) - (order[b.status] ?? 3)) },
  { key: 'done', title: '已完成', list: shown.value.filter(t => t.status === 'COMPLETED') },
].filter(g => g.list.length))
const firstOpen = computed(() => groups.value.find(g => g.key === 'todo')?.list[0])
const modStats = computed(() => Object.keys(MOD).map(k => {
  const list = scope.value.filter(t => t.module === k)
  return { key: k, text: MOD[k].slice(0, 2), n: list.length, done: list.filter(t => t.status === 'COMPLETED').length,
    late: list.some(t => t.status === 'OVERDUE'), items: list.reduce((n, t) => n + t.total, 0), itemsDone: list.reduce((n, t) => n + t.done, 0) }
}).filter(m => m.n))
const doneCount = computed(() => scope.value.filter(t => t.status === 'COMPLETED').length)
const overdue = computed(() => scope.value.filter(t => t.status === 'OVERDUE').length)
const itemsDone = computed(() => scope.value.reduce((n, t) => n + t.done, 0))
const itemsTotal = computed(() => scope.value.reduce((n, t) => n + t.total, 0))
const rate = computed(() => (itemsTotal.value ? Math.round(itemsDone.value * 100 / itemsTotal.value) : 0))
const bar = computed(() => {
  const total = itemsTotal.value || 1
  const left = st => scope.value.filter(t => t.status === st).reduce((n, t) => n + t.total - t.done, 0)
  const p = n => Math.round(n * 100 / total)
  return { done: p(itemsDone.value), doing: p(left('IN_PROGRESS')), late: p(left('OVERDUE')), rest: p(left('PENDING')) }
})
const pct = t => (t.total ? Math.round(t.done * 100 / t.total) : 0)
const tone = s => s === 'COMPLETED' ? 'ok' : s === 'OVERDUE' ? 'danger' : s === 'IN_PROGRESS' ? '' : 'warn'

async function load() {
  try {
    if (!(await ensureLogin())) return
    const r = await api.get('/inspections')
    tasks.value = r.tasks || []; registered.value = r.registered !== false
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { loaded.value = true; uni.stopPullDownRefresh() }
}
onShow(load)
onPullDownRefresh(load)

function open(t) { uni.navigateTo({ url: '/pkg-park/patrol/task?id=' + t.id }) }
</script>

<style>
@import '../park.css';

.grow { flex: 1; min-width: 0; }
.dot.red { background: #ff8a8a; }
.pulse-of { font-size: 24rpx; font-weight: 500; color: var(--park-muted); }
.mini-bar { height: 10rpx; margin-top: 12rpx; border-radius: 999rpx; background: var(--park-blue-soft); overflow: hidden; }
.mini-in { height: 100%; border-radius: 999rpx; background: linear-gradient(90deg, #2b55e6, #3fb8a4); }
.mini-in.red { background: var(--park-red); }
.mini-in.ok { background: var(--park-brand); }
.tip { font-size: 24rpx; line-height: 1.5; color: #8a5a12; }

.task { padding: 24rpx 26rpx; }
.task.late { border-left: 6rpx solid var(--park-red); }
.task.done { opacity: 0.7; }
.task-top { display: flex; align-items: center; gap: 18rpx; }
.mod-ico { flex-shrink: 0; }
.sub { margin-top: 4rpx; font-size: 22rpx; color: var(--park-muted); }
.task-prog { display: flex; align-items: center; gap: 16rpx; margin-top: 8rpx; }
.task-prog .mini-bar { margin-top: 0; }
.task-n { font-family: var(--font-display); font-size: 24rpx; font-weight: 700; color: var(--park-ink); }
.task-foot { display: flex; justify-content: space-between; margin-top: 10rpx; font-size: 22rpx; color: var(--park-muted); }
.red-t { color: var(--park-red); font-weight: 600; }
.empty { padding: 36rpx 26rpx; text-align: center; color: #8a94aa; font-size: 25rpx; }
</style>
