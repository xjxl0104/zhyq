<template>
  <view class="page-wrap">
    <!-- 顶部轻量身份条（与全民营销、云仓同一结构） -->
    <view class="top-strip">
      <view class="top-left">
        <image class="top-logo" src="/static/icons/dipark-logo.png" mode="aspectFit" />
        <text class="top-title">园区服务</text>
        <text v-if="me" class="pos-pill">{{ staff ? '园区物业' : me.org }}</text>
      </view>
      <view class="notice-pill pressable" @click="switchIdentity">切换身份</view>
    </view>

    <!-- ================= 客户（入驻企业） ================= -->
    <template v-if="me && !staff">
      <view class="hero-card">
        <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
        <view class="hero-head">
          <view>
            <view class="hero-tag">正在办理 · 件</view>
            <view class="hero-number">{{ loaded ? inHand : '—' }}</view>
          </view>
          <view class="hero-pill pressable" @click="go('property', { modal: 'repair' })">极速报修 ›</view>
        </view>
        <!-- 三段式：待我验收 / 物业处理中 / 已办结 -->
        <view class="balance-bar">
          <view class="seg-teal" :style="{ width: cShare.verify + '%' }" />
          <view class="seg-white" :style="{ width: cShare.doing + '%' }" />
          <view class="seg-dim" :style="{ width: cShare.done + '%' }" />
        </view>
        <view class="hero-metrics">
          <view class="pressable" @click="goTab('property')">
            <view class="hero-k"><view class="dot teal" />待我验收</view>
            <view class="hero-v">{{ cCount.verify }}</view>
          </view>
          <view class="pressable" @click="goTab('property')">
            <view class="hero-k"><view class="dot white" />物业处理中</view>
            <view class="hero-v">{{ cCount.doing }}</view>
          </view>
          <view>
            <view class="hero-k"><view class="dot dim" />已办结</view>
            <view class="hero-v">{{ cCount.done }}</view>
          </view>
        </view>
      </view>

      <view class="pulse-grid">
        <view v-if="caps.bills" :class="['pulse-card', unpaid ? 'pulse-card--accent' : '', 'pressable']" @click="go('property', { modal: 'bill' })">
          <view class="pulse-label">待缴账单</view>
          <view :class="['pulse-val', unpaid ? 'primary' : '']">{{ unpaid }}<text class="pulse-unit">笔</text></view>
          <view :class="['pulse-sub', overdue ? 'red' : '']">{{ overdue ? overdue + ' 笔已逾期' : '查看明细 ›' }}</view>
        </view>
        <view class="pulse-card pressable" @click="go('vehicle', { sub: 'visitor' })">
          <view class="pulse-label">访客预约</view>
          <view class="pulse-val">{{ upcomingVisitors }}<text class="pulse-unit">位</text></view>
          <view class="pulse-sub">待来访 ›</view>
        </view>
        <view class="pulse-card pressable" @click="goTab('property')">
          <view class="pulse-label">申请审批</view>
          <view class="pulse-val">{{ pendingApps }}<text class="pulse-unit">件</text></view>
          <view class="pulse-sub">审批中 ›</view>
        </view>
      </view>

      <view class="action-bar">
        <view class="cta-primary pressable" @click="go('property', { modal: 'repair' })">
          <image class="cta-ico" src="/static/icons/cta-plus-white.png" mode="aspectFit" />
          <text>极速报修</text>
        </view>
        <view class="cta-secondary pressable" @click="go('vehicle', { sub: 'visitor' })"><text>访客预约</text></view>
      </view>

      <view class="card">
        <view class="dock-grid">
          <view v-for="s in services" :key="s.key" class="dock-item pressable" @click="s.go()">
            <view class="dock-ico-wrap"><image class="dock-img" :src="s.icon" mode="aspectFit" /></view>
            <text class="dock-label">{{ s.text }}</text>
          </view>
        </view>
      </view>

      <view class="section-head">
        <text class="section-title">最近办理</text>
        <text class="section-link" @click="goTab('property')">查看全部 ›</text>
      </view>
      <view class="card list-card">
        <view v-for="r in recent" :key="r.key" class="row pressable" @click="r.go()">
          <view class="act-left">
            <view :class="['act-dot', r.dot]" />
            <view class="grow">
              <view class="act-title">{{ r.title }}</view>
              <view class="act-sub">{{ r.kind }} · {{ fmtTime(r.time) }}</view>
            </view>
          </view>
          <text :class="['tag', r.tone]">{{ r.status }}</text>
        </view>
        <view v-if="loaded && !recent.length" class="empty">还没有办理记录，遇到问题点“极速报修”。</view>
        <view v-if="!loaded" class="empty">正在读取…</view>
      </view>
    </template>

    <!-- ================= 物业一线 ================= -->
    <template v-if="me && staff">
      <view v-if="caps.readOnly" class="card readonly-tip">审核演示账号：可浏览园区真实数据，不能提交或修改。</view>
      <view class="hero-card">
        <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
        <view class="hero-head">
          <view>
            <view class="hero-tag">{{ dateText }} · 今日待办</view>
            <view class="hero-number">{{ loaded ? leftCount : '—' }}</view>
          </view>
          <view v-if="caps.inspection" class="hero-pill pressable" @click="goTab('patrol')">开始巡检 ›</view>
          <view v-else class="hero-pill pressable" @click="goTab('orders')">我的工单 ›</view>
        </view>
        <!-- 今日巡检检查项：已打卡 / 待打卡 / 已超时 -->
        <view v-if="caps.inspection" class="balance-bar">
          <view class="seg-white" :style="{ width: sShare.done + '%' }" />
          <view class="seg-danger" :style="{ width: sShare.overdue + '%' }" />
          <view class="seg-dim" :style="{ width: sShare.rest + '%' }" />
        </view>
        <view class="hero-metrics">
          <view v-if="caps.inspection" class="pressable" @click="goTab('patrol')">
            <view class="hero-k"><view class="dot white" />巡检进度</view>
            <view class="hero-v">{{ itemsDone }}/{{ itemsTotal }}</view>
          </view>
          <view class="pressable" @click="goTab('orders')">
            <view class="hero-k"><view class="dot teal" />我的工单</view>
            <view class="hero-v">{{ myOrders.length }}</view>
          </view>
          <view v-if="caps.iot">
            <view class="hero-k"><view class="dot dim" />未处理告警</view>
            <view class="hero-v">{{ pendingAlarms }}</view>
          </view>
          <view v-else-if="caps.visitorOps" class="pressable" @click="goTab('vehicle')">
            <view class="hero-k"><view class="dot dim" />待签到访客</view>
            <view class="hero-v">{{ waitingVisitors }}</view>
          </view>
        </view>
      </view>

      <!-- 下一项：自动挑出最该先做的事 -->
      <view v-if="next" :class="['card', 'next-card', next.hot ? 'hot' : '', 'pressable']" @click="next.go()">
        <view class="next-top">
          <text :class="['tag', next.hot ? 'danger' : 'warn']">{{ next.label }}</text>
          <text class="next-go">{{ next.action }} ›</text>
        </view>
        <view class="next-title">{{ next.title }}</view>
        <view class="act-sub">{{ next.sub }}</view>
        <view v-if="next.progress != null" class="mini-bar"><view :class="['mini-in', next.hot ? 'red' : '']" :style="{ width: next.progress + '%' }" /></view>
      </view>

      <view class="action-bar">
        <view v-if="caps.inspection" class="cta-primary pressable" @click="goTab('patrol')">
          <image class="cta-ico" src="/static/icons/cta-plus-white.png" mode="aspectFit" />
          <text>开始巡检</text>
        </view>
        <view v-if="!caps.readOnly" class="cta-secondary pressable" @click="reportRepair"><text>现场报修</text></view>
      </view>

      <view class="card">
        <view class="dock-grid">
          <view class="dock-item pressable" @click="goTab('orders')">
            <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-check.png" mode="aspectFit" /></view>
            <text class="dock-label">我的工单</text>
          </view>
          <view v-if="caps.inspection" class="dock-item pressable" @click="goTab('patrol')">
            <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-shield.png" mode="aspectFit" /></view>
            <text class="dock-label">今日巡检</text>
          </view>
          <view v-if="gate" class="dock-item pressable" @click="goGate('gate')">
            <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/dock-dispatch.png" mode="aspectFit" /></view>
            <text class="dock-label">门岗核销</text>
          </view>
          <view v-if="caps.visitorOps" class="dock-item pressable" @click="goGate('visitor')">
            <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-users.png" mode="aspectFit" /></view>
            <text class="dock-label">访客签到</text>
          </view>
        </view>
      </view>

      <view class="section-head">
        <text class="section-title">派给我的工单</text>
        <text class="section-link" @click="goTab('orders')">查看全部 ›</text>
      </view>
      <view class="card list-card">
        <view v-for="w in myOrders.slice(0, 3)" :key="w.id" class="row pressable" @click="goTab('orders')">
          <view class="act-left">
            <view :class="['act-dot', w.urgency === 3 ? 'danger' : w.status === 2 ? 'warn' : 'blue']" />
            <view class="grow">
              <view class="act-title">{{ w.urgency === 3 ? '【急】' : '' }}{{ w.title }}</view>
              <view class="act-sub">{{ w.location || '位置未填' }} · {{ fmtTime(w.createTime) }}</view>
            </view>
          </view>
          <text :class="['tag', w.status === 2 ? 'warn' : '']">{{ w.status === 3 && w.arrived ? '已到场' : ORDER_STATUS[w.status] }}</text>
        </view>
        <view v-if="loaded && !myOrders.length" class="empty">暂时没有派给你的工单</view>
        <view v-if="!loaded" class="empty">正在读取…</view>
      </view>

      <template v-if="caps.inspection">
        <view class="section-head">
          <text class="section-title">今日巡检 · {{ doneTasks }}/{{ scopeTasks.length }} 班次完成</text>
          <text class="section-link" @click="goTab('patrol')">查看全部 ›</text>
        </view>
        <view class="card list-card">
          <view v-if="!registered" class="hint-line">你的手机号还没登记为巡检人，暂时显示全部班次</view>
          <view v-for="t in openTasks.slice(0, 3)" :key="t.id" class="row task-row pressable" @click="openTask(t)">
            <view class="grow">
              <view class="task-line">
                <text class="act-title">{{ t.moduleLabel }} · {{ t.name }}</text>
                <text :class="['tag', t.status === 'OVERDUE' ? 'danger' : 'warn']">{{ TASK_STATUS[t.status] }}</text>
              </view>
              <view class="mini-bar"><view :class="['mini-in', t.status === 'OVERDUE' ? 'red' : '']" :style="{ width: pct(t) + '%' }" /></view>
              <view class="act-sub">{{ t.area || '全园' }} · 已打卡 {{ t.done }}/{{ t.total }}{{ t.deadline ? ' · ' + fmtTime(t.deadline) + ' 截止' : '' }}</view>
            </view>
          </view>
          <view v-if="loaded && !openTasks.length" class="empty">今天的巡检都完成了</view>
        </view>
      </template>

      <template v-if="caps.iot && alarms.length">
        <view class="section-head"><text class="section-title">待处理告警</text></view>
        <view class="card list-card">
          <view v-for="a in alarms" :key="a.id" class="row">
            <view class="act-left">
              <view :class="['act-dot', a.orderCode ? 'ok' : 'danger']" />
              <view class="grow">
                <view class="act-title">{{ a.location ? a.location + ' · ' : '' }}{{ a.content || a.type || '设备告警' }}</view>
                <view class="act-sub">{{ a.deviceName || a.deviceCode || '设备' }} · {{ fmtTime(a.time) }}</view>
              </view>
            </view>
            <view v-if="a.orderCode" class="pill-btn ok">已派单</view>
            <view v-else-if="caps.dispatch" class="pill-btn pressable" @click="dispatch(a)">转工单</view>
            <text v-else class="tag danger">{{ ALARM_STATUS[a.status] || '告警' }}</text>
          </view>
        </view>
      </template>
    </template>

    <view v-if="me" class="who">
      <text>{{ me.name }} · {{ me.phone }}</text>
      <text class="section-link" @click="confirmLogout">退出登录</text>
    </view>

    <ParkTabs current="home" :badge="staff ? toAccept : 0" />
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
import { park, api, caps, isStaff, ensureLogin, logout, setIntent, goTab, switchIdentity, fmtTime, ORDER_STATUS, ALARM_STATUS, TASK_STATUS, VISITOR_STATUS } from '../store'

const me = computed(() => park.me)
const staff = isStaff
const loaded = ref(false)
const orders = ref([])
const visitors = ref([])
const applications = ref([])
const bill = ref({})
const tasks = ref([])
const registered = ref(true)
const ov = ref({})

const d = new Date()
const dateText = `${d.getMonth() + 1}月${d.getDate()}日`
const gate = computed(() => caps.value.vehicles || caps.value.vehicleEnter)
const pct = t => (t.total ? Math.round(t.done * 100 / t.total) : 0)
const share = (parts) => {
  const total = parts.reduce((a, b) => a + b, 0)
  return total ? parts.map(n => Math.round(n * 100 / total)) : parts.map((_, i) => (i === parts.length - 1 ? 100 : 0))
}

// ---------- 客户 ----------
function go(key, intent) { setIntent(intent); goTab(key) }
const unpaid = computed(() => Number(bill.value.unpaidCount || 0))
const overdue = computed(() => Number(bill.value.overdue || 0))
const cCount = computed(() => ({
  verify: orders.value.filter(o => o.canVerify).length,
  doing: orders.value.filter(o => o.status >= 1 && o.status <= 3).length + applications.value.filter(a => a.pending).length,
  done: orders.value.filter(o => o.status >= 5).length + applications.value.filter(a => !a.pending).length,
}))
const inHand = computed(() => cCount.value.verify + cCount.value.doing)
const cShare = computed(() => { const [verify, doing, done] = share([cCount.value.verify, cCount.value.doing, cCount.value.done]); return { verify, doing, done } })
const upcomingVisitors = computed(() => visitors.value.filter(v => v.status === 1).length)
const pendingApps = computed(() => applications.value.filter(a => a.pending).length)
const services = computed(() => [
  { key: 'pass', text: '物品放行', icon: '/static/icons/list-card.png', go: () => go('property', { modal: 'pass' }) },
  { key: 'decoration', text: '装修报批', icon: '/static/icons/list-building.png', go: () => go('property', { modal: 'decoration' }) },
  { key: 'hotwork', text: '动火作业', icon: '/static/icons/list-shield.png', go: () => go('property', { modal: 'hotwork' }) },
  caps.value.bills
    ? { key: 'bill', text: '账单查询', icon: '/static/icons/dock-wallet.png', go: () => go('property', { modal: 'bill' }) }
    : { key: 'visitor', text: '访客记录', icon: '/static/icons/list-users.png', go: () => go('vehicle', { sub: 'visitor' }) },
])
const recent = computed(() => [
  ...orders.value.map(o => ({ key: 'w' + o.id, kind: '报修', title: o.title, time: o.createTime, status: ORDER_STATUS[o.status],
    tone: o.status >= 5 ? 'ok' : o.status === 4 ? 'warn' : '', dot: o.status >= 5 ? 'ok' : o.status === 4 ? 'warn' : 'blue', go: () => goTab('property') })),
  ...visitors.value.map(v => ({ key: 'v' + v.id, kind: '访客', title: v.name + (v.plateNo ? ' · ' + v.plateNo : ''), time: v.visitTime,
    status: VISITOR_STATUS[v.status], tone: v.status === 4 ? 'neutral' : v.status === 1 ? '' : 'ok', dot: v.status === 1 ? 'blue' : 'ok', go: () => go('vehicle', { sub: 'visitor' }) })),
  ...applications.value.map(a => ({ key: a.key, kind: a.type, title: a.content, time: a.createTime, status: a.status,
    tone: a.pending ? 'warn' : 'ok', dot: a.pending ? 'warn' : 'ok', go: () => goTab('property') })),
].sort((a, b) => String(b.time || '').localeCompare(String(a.time || ''))).slice(0, 5))

// ---------- 物业一线 ----------
const myOrders = computed(() => orders.value.filter(o => o.mine && o.status >= 2 && o.status <= 3))
const toAccept = computed(() => myOrders.value.filter(o => o.status === 2).length)
const scopeTasks = computed(() => tasks.value.filter(t => !registered.value || t.mine))
const openTasks = computed(() => scopeTasks.value.filter(t => t.status !== 'COMPLETED')
  .slice().sort((a, b) => (a.status === 'OVERDUE' ? 0 : 1) - (b.status === 'OVERDUE' ? 0 : 1)))
const doneTasks = computed(() => scopeTasks.value.length - openTasks.value.length)
const itemsDone = computed(() => scopeTasks.value.reduce((n, t) => n + t.done, 0))
const itemsTotal = computed(() => scopeTasks.value.reduce((n, t) => n + t.total, 0))
const sShare = computed(() => {
  const overdueLeft = scopeTasks.value.filter(t => t.status === 'OVERDUE').reduce((n, t) => n + t.total - t.done, 0)
  const [done, od, rest] = share([itemsDone.value, overdueLeft, itemsTotal.value - itemsDone.value - overdueLeft])
  return { done, overdue: od, rest }
})
const waitingVisitors = computed(() => visitors.value.filter(v => v.status === 1).length)
const alarms = computed(() => (ov.value.alarms || []).slice(0, 5))
const pendingAlarms = computed(() => Number(ov.value.pendingAlarms || 0))
const leftCount = computed(() => myOrders.value.length + (caps.value.inspection ? openTasks.value.length : 0))

// 下一项：急单待接 > 超时巡检 > 待接单 > 进行中的巡检 > 处理中的工单
const next = computed(() => {
  if (!loaded.value) return null
  const urgent = myOrders.value.find(o => o.status === 2 && o.urgency === 3)
  const late = openTasks.value.find(t => t.status === 'OVERDUE')
  const accept = myOrders.value.find(o => o.status === 2)
  const task = openTasks.value.find(t => t.status !== 'OVERDUE')
  const doing = myOrders.value.find(o => o.status === 3)
  const order = (o, hot) => ({ label: hot ? '急单 · 等你接单' : o.status === 2 ? '新派单 · 等你接单' : '处理中的工单', hot,
    title: o.title, sub: `${o.location || '位置未填'}${o.reporter ? ' · ' + o.reporter : ''} · ${fmtTime(o.createTime)}`,
    action: o.status === 2 ? '去接单' : '去处理', go: () => goTab('orders') })
  const patrol = (t, hot) => ({ label: hot ? '巡检已超时' : '下一个巡检班次', hot, title: `${t.moduleLabel} · ${t.name}${t.slot ? ' · ' + t.slot : ''}`,
    sub: `${t.area || '全园'} · 已打卡 ${t.done}/${t.total}${t.deadline ? ' · ' + fmtTime(t.deadline) + ' 截止' : ''}`,
    progress: pct(t), action: t.done ? '继续打卡' : '开始打卡', go: () => openTask(t) })
  if (urgent) return order(urgent, true)
  if (late) return patrol(late, true)
  if (accept) return order(accept, false)
  if (task) return patrol(task, false)
  if (doing) return order(doing, false)
  return null
})

async function load() {
  try {
    if (!(await ensureLogin())) return
    const c = caps.value
    if (isStaff.value) {
      const [wo, ins, o, vs] = await Promise.all([
        api.get('/workorders'),
        c.inspection ? api.get('/inspections') : Promise.resolve({ tasks: [], registered: true }),
        c.iot ? api.get('/overview') : Promise.resolve({}),
        c.visitorOps ? api.get('/visitors') : Promise.resolve([]),
      ])
      orders.value = wo; tasks.value = ins.tasks || []; registered.value = ins.registered !== false; ov.value = o; visitors.value = vs
    } else {
      const [wo, vs, ap, b] = await Promise.all([
        api.get('/workorders'), api.get('/visitors'), api.get('/applications'),
        c.bills ? api.get('/bills') : Promise.resolve({}),
      ])
      orders.value = wo; visitors.value = vs; applications.value = ap; bill.value = b
    }
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { loaded.value = true; uni.stopPullDownRefresh() }
}
onShow(load)
onPullDownRefresh(load)

function openTask(t) { uni.navigateTo({ url: '/pkg-park/patrol/task?id=' + t.id }) }
function goGate(sub) { go('vehicle', { sub }) }
function reportRepair() { setIntent({ modal: 'repair' }); uni.navigateTo({ url: '/pkg-park/property/index' }) }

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
  uni.showModal({ title: '退出园区服务', content: '退出后需要重新登录。', success: r => r.confirm && logout() })
}
</script>

<style>
@import '../park.css';

.list-card { padding: 12rpx 26rpx; }
.grow { flex: 1; min-width: 0; }
.empty { padding: 32rpx 0; text-align: center; color: #8a94aa; font-size: 26rpx; }
.act-left { display: flex; align-items: center; gap: 16rpx; flex: 1; min-width: 0; }
.act-title { font-size: 27rpx; font-weight: 600; color: var(--park-ink); }
.act-sub { margin-top: 4rpx; font-size: 22rpx; color: var(--park-muted); }
.act-dot.blue { background: var(--park-blue); }
.pulse-unit { margin-left: 4rpx; font-size: 22rpx; font-weight: 500; color: var(--park-muted); }
.pulse-sub.red { color: var(--park-red); font-weight: 600; }
.readonly-tip { padding: 18rpx 24rpx; font-size: 24rpx; color: #8a5a12; }
.who { display: flex; justify-content: space-between; align-items: center; margin: 28rpx 32rpx 0; color: var(--park-muted); font-size: 23rpx; }

/* 下一项 */
.next-card { padding: 24rpx 26rpx; border-left: 6rpx solid var(--park-gold); }
.next-card.hot { border-left-color: var(--park-red); }
.next-top { display: flex; justify-content: space-between; align-items: center; }
.next-go { color: var(--park-blue); font-size: 24rpx; font-weight: 600; }
.next-title { margin-top: 14rpx; font-size: 31rpx; font-weight: 700; color: var(--park-ink); }

/* 小进度条：沿用主卡数据条的圆角与配色 */
.mini-bar { height: 10rpx; margin: 14rpx 0 6rpx; border-radius: 999rpx; background: var(--park-blue-soft); overflow: hidden; }
.mini-in { height: 100%; border-radius: 999rpx; background: linear-gradient(90deg, #2b55e6, #3fb8a4); }
.mini-in.red { background: var(--park-red); }
.task-row { display: block; }
.task-line { display: flex; justify-content: space-between; align-items: center; gap: 12rpx; }
.hint-line { padding: 14rpx 0 4rpx; font-size: 22rpx; color: var(--park-gold); }
</style>
