<template>
  <div class="commerce-page dashboard">
    <!-- 顶部前沿空间指挥栏 -->
    <header class="dash-hero">
      <div class="dash-hero__left">
        <div class="dash-eyebrow">
          <span class="live-beacon" />
          <span>DIPARK INTELLIGENT COMMAND · 实时智联</span>
        </div>
        <h1 class="dash-title">园区经营指挥台</h1>
      </div>
      <div class="dash-hero__right">
        <div class="telemetry-pill">
          <span class="tp-label">LIVE CLOCK</span>
          <strong class="tp-clock">{{ liveClock }}</strong>
        </div>
        <span class="hero-chip"><el-icon><Calendar /></el-icon>近 30 天</span>
        <el-button class="commerce-action" type="primary" @click="$router.push('/building/room')">
          <el-icon><OfficeBuilding /></el-icon><span>进入租控管理</span>
        </el-button>
      </div>
    </header>

    <!-- 7 项核心待办脉冲指标 -->
    <div class="stat-grid" aria-label="待办指标">
      <GlassSurface
        v-for="m in metrics"
        :key="m.key"
        variant="card"
        class="metric"
        :class="{ active: (wb[m.key] ?? 0) > 0 }"
        :style="{ '--m-color': m.color, '--m-soft': m.soft }"
        role="button"
        tabindex="0"
        @click="$router.push(m.to)"
        @keydown.enter="$router.push(m.to)"
      >
        <div class="metric-top">
          <span class="metric-icon"><el-icon><component :is="m.icon" /></el-icon></span>
          <span class="metric-status" :class="{ hot: (wb[m.key] ?? 0) > 0 }">
            {{ (wb[m.key] ?? 0) > 0 ? '待处理' : '已清零' }}
          </span>
        </div>
        <div class="metric-num">{{ wb[m.key] ?? 0 }}</div>
        <div class="metric-foot">
          <span class="metric-label">{{ m.label }}</span>
          <el-icon class="metric-go"><ArrowRight /></el-icon>
        </div>
      </GlassSurface>
    </div>

    <div class="dashboard-grid">
      <!-- 左侧经营概览与光学渐变趋势图 -->
      <section class="commerce-card revenue-card">
        <div class="commerce-card__head">
          <div>
            <h2 class="commerce-card__title">经营概览</h2>
            <p class="commerce-card__meta">近 6 个月应收与实收表现</p>
          </div>
          <span class="commerce-badge tech-badge"><el-icon><TrendCharts /></el-icon>实时口径</span>
        </div>

        <div class="overview-grid">
          <GlassSurface v-for="o in overviewCards" :key="o.label" variant="card" class="ov-card">
            <span class="ov-icon"><el-icon><component :is="o.icon" /></el-icon></span>
            <div>
              <div class="ov-label">{{ o.label }}</div>
              <div class="ov-num">{{ o.value }}</div>
            </div>
          </GlassSurface>
        </div>
        <div ref="trendRef" class="trend-chart" aria-label="应收实收趋势图"></div>
      </section>

      <!-- 右侧实时预警与待办流 -->
      <div class="side-stack">
        <section class="commerce-card feed-card">
          <div class="commerce-card__head">
            <div>
              <h2 class="commerce-card__title">实时预警</h2>
              <p class="commerce-card__meta">优先展示未确认告警</p>
            </div>
            <el-button link type="primary" @click="$router.push('/iot/alarm')">查看全部</el-button>
          </div>
          <div class="commerce-card__body alarm-flow">
            <button
              v-for="a in alarms.slice(0, 4)"
              :key="a.id"
              class="alarm-card"
              :class="a.level === 3 ? 'high' : 'mid'"
              type="button"
              @click="$router.push('/iot/alarm')"
            >
              <span class="al-dot"></span>
              <span class="alarm-copy">
                <span class="al-txt">{{ a.content }}</span>
                <span class="al-loc">{{ a.location || '园区公共区域' }}</span>
              </span>
              <el-icon><ArrowRight /></el-icon>
            </button>
            <el-empty v-if="!alarms.length" description="园区运行平稳 · 暂无预警" :image-size="54" />
          </div>
        </section>

        <section class="commerce-card feed-card">
          <div class="commerce-card__head">
            <div>
              <h2 class="commerce-card__title">待办任务</h2>
              <p class="commerce-card__meta">按截止时间排序</p>
            </div>
            <el-button link type="primary" @click="$router.push('/oa/task')">查看全部</el-button>
          </div>
          <div class="commerce-card__body todo-list">
            <div v-for="t in todos.slice(0, 4)" :key="t.id" class="todo-item">
              <span class="todo-check"><el-icon><Check /></el-icon></span>
              <span class="todo-copy"><strong>{{ t.title }}</strong><small>{{ fmt(t.dueDate) || '待安排' }}</small></span>
              <span class="todo-priority" :class="t.priority === 3 ? 'urgent' : ''">{{ t.priority === 3 ? '紧急' : '普通' }}</span>
            </div>
            <el-empty v-if="!todos.length" description="暂无待办" :image-size="54" />
          </div>
        </section>
      </div>
    </div>

    <!-- 快捷指令坞 -->
    <section class="commerce-card quick-card">
      <div class="quick-copy">
        <span class="commerce-page__eyebrow">Quick dock</span>
        <h2 class="commerce-card__title">常用功能</h2>
      </div>
      <div class="quick-grid">
        <button v-for="q in quicks" :key="q.path" class="quick" type="button" @click="$router.push(q.path)">
          <span class="quick-icon"><el-icon><component :is="q.icon" /></el-icon></span>
          <span>{{ q.name }}</span>
          <el-icon class="quick-arrow"><ArrowRight /></el-icon>
        </button>
      </div>
    </section>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, onBeforeUnmount, nextTick, watch } from 'vue'
import { dashboardApi } from '@/api/dashboard'
import { todoApi } from '@/api/todo'
import request from '@/utils/request'
import { useChart } from '@/composables/useChart'
import { useProjectStore } from '@/stores/project'
import GlassSurface from '@/components/GlassSurface.vue'

const projectStore = useProjectStore()

const wb = reactive({})
const metrics = [
  { key: 'contractPending', label: '合同待审核', color: '#d97706', soft: '#fff7e6', icon: 'DocumentChecked', to: '/contract/list' },
  { key: 'contractExpiring', label: '合同即将到期', color: '#e11d48', soft: '#fff1f2', icon: 'Timer', to: '/contract/list' },
  { key: 'leadFollow', label: '线索待跟进', color: '#1d4ed8', soft: '#eff6ff', icon: 'Promotion', to: '/crm/lead' },
  { key: 'approvalPending', label: '审批待处理', color: '#0284c7', soft: '#ecfeff', icon: 'Stamp', to: '/oa/approval' },
  { key: 'todoCount', label: '待办任务', color: '#059669', soft: '#ecfdf5', icon: 'List', to: '/oa/task' },
  { key: 'billUnpaid', label: '待催缴账单', color: '#be123c', soft: '#fff1f5', icon: 'Wallet', to: '/finance/overdue' },
  { key: 'workOrderPending', label: '待处理工单', color: '#0891b2', soft: '#ecfeff', icon: 'Tools', to: '/property/workorder' }
]

const overviewCards = ref([])
const todos = ref([])
const alarms = ref([])
const trendRef = ref()
const trendData = reactive({ months: [], receivable: [], received: [] })

const quicks = [
  { name: '租控管理', path: '/building/room', icon: 'OfficeBuilding' },
  { name: '正式合同', path: '/contract/list', icon: 'Document' },
  { name: '账单管理', path: '/finance/bill', icon: 'Money' },
  { name: '物业报修', path: '/property/workorder', icon: 'Tools' },
  { name: '绿化养护', path: '/property/check-green', icon: 'Sunny' },
  { name: '缴费汇总', path: '/energy/summary', icon: 'Wallet' }
]

// 实时运行脉冲时钟
const liveClock = ref('')
let clockTimer = null
function tickClock() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  liveClock.value = `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

function fmt(v) { return v ? String(v).substring(5, 16) : '' }

const { refresh: refreshTrend } = useChart(trendRef, (theme) => ({
  animationDuration: 750,
  tooltip: {
    trigger: 'axis',
    backgroundColor: 'rgba(5, 16, 38, 0.92)',
    borderColor: 'rgba(56, 189, 248, 0.35)',
    borderWidth: 1,
    padding: [10, 14],
    textStyle: { color: '#f0f7ff', fontSize: 12 }
  },
  legend: {
    right: 4, top: 0,
    data: ['应收', '实收'],
    icon: 'circle', itemWidth: 8, itemHeight: 8,
    textStyle: { color: theme.textColor, fontWeight: 500 }
  },
  grid: { left: 16, right: 12, top: 44, bottom: 8, containLabel: true },
  xAxis: {
    type: 'category',
    boundaryGap: true,
    data: trendData.months,
    axisTick: { show: false },
    axisLine: { lineStyle: { color: '#dce6f3' } },
    axisLabel: { color: '#586c87' }
  },
  yAxis: {
    type: 'value',
    splitNumber: 4,
    axisLine: { show: false },
    axisTick: { show: false },
    splitLine: { lineStyle: { color: '#e8eff8', type: 'dashed' } },
    axisLabel: { color: '#6b7f9a' }
  },
  series: [
    {
      name: '应收',
      type: 'bar',
      data: trendData.receivable,
      barMaxWidth: 26,
      itemStyle: {
        borderRadius: [8, 8, 2, 2],
        color: {
          type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
          colorStops: [
            { offset: 0, color: 'rgba(56, 189, 248, 0.55)' },
            { offset: 1, color: 'rgba(37, 99, 235, 0.14)' }
          ]
        }
      }
    },
    {
      name: '实收',
      type: 'line',
      data: trendData.received,
      smooth: true,
      symbol: 'circle',
      symbolSize: 8,
      itemStyle: { color: '#0284c7', borderColor: '#ffffff', borderWidth: 2.5 },
      lineStyle: {
        width: 3,
        color: {
          type: 'linear', x: 0, y: 0, x2: 1, y2: 0,
          colorStops: [
            { offset: 0, color: '#2563eb' },
            { offset: 1, color: '#06b6d4' }
          ]
        },
        shadowColor: 'rgba(2, 132, 199, 0.28)',
        shadowBlur: 10,
        shadowOffsetY: 4
      },
      areaStyle: {
        color: {
          type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
          colorStops: [
            { offset: 0, color: 'rgba(6, 182, 212, 0.22)' },
            { offset: 1, color: 'rgba(37, 99, 235, 0.01)' }
          ]
        }
      }
    }
  ]
}))

let loadSeq = 0
async function load() {
  if (!projectStore.loaded) {
    try { await projectStore.init() } catch (e) { /* 忽略 */ }
  }
  const seq = ++loadSeq
  try {
    const wbRes = await dashboardApi.workbench()
    if (seq !== loadSeq) return
    Object.assign(wb, wbRes)
  } catch (e) { /* 保留 0 占位 */ }

  try {
    const ov = await dashboardApi.overview()
    if (seq !== loadSeq) return
    const execLease = Number(ov.contract.executingLease || 0)
    const execProp = Number(ov.contract.executingProperty || 0)
    const contractVal = execProp > 0 ? `${ov.contract.executing}（租${execLease}/物${execProp}）` : ov.contract.executing
    overviewCards.value = [
      { label: '在租房间', value: `${ov.room.rented} / ${ov.room.total}`, icon: 'House' },
      { label: '出租率', value: `${ov.room.rentRate}%`, icon: 'PieChart' },
      { label: '执行中合同', value: contractVal, icon: 'DocumentChecked' },
      { label: '在租租客', value: ov.other.tenantTotal, icon: 'UserFilled' }
    ]
  } catch (e) {
    if (seq !== loadSeq) return
    overviewCards.value = [
      { label: '在租房间', value: '—', icon: 'House' },
      { label: '出租率', value: '—', icon: 'PieChart' },
      { label: '执行中合同', value: '—', icon: 'DocumentChecked' },
      { label: '在租租客', value: '—', icon: 'UserFilled' }
    ]
  }

  try {
    const tList = await todoApi.list()
    if (seq === loadSeq) todos.value = tList
  } catch (e) { if (seq === loadSeq) todos.value = [] }
  try {
    const al = await request.get('/iot/alarm/page', { params: { pageNo: 1, pageSize: 5, status: 1 } })
    let list = al.records || []
    if (!list.length) {
      const recent = await request.get('/iot/alarm/page', { params: { pageNo: 1, pageSize: 5 } })
      list = recent.records || []
    }
    if (seq === loadSeq) alarms.value = list
  } catch (e) { if (seq === loadSeq) alarms.value = [] }

  try {
    const t = await dashboardApi.revenueTrend()
    if (seq !== loadSeq) return
    Object.assign(trendData, { months: t.months, receivable: t.receivable, received: t.received })
  } catch (e) { /* 趋势图留空 */ }
  await nextTick()
  if (seq === loadSeq) refreshTrend()
}

watch(() => projectStore.currentProjectId, () => {
  load()
})

onMounted(() => {
  tickClock()
  clockTimer = setInterval(tickClock, 1000)
  load()
})
onBeforeUnmount(() => {
  if (clockTimer) clearInterval(clockTimer)
})
</script>

<style scoped>
.dashboard { --metric-gap: 12px; }

/* 顶部前沿空间指挥横幅 */
.dash-hero {
  position: relative;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  flex-wrap: wrap;
  padding: 20px 24px;
  margin-bottom: 18px;
  border-radius: 18px;
  color: #f8fbff;
  background:
    radial-gradient(ellipse 45% 110% at 88% 10%, rgba(6, 182, 212, .32), transparent 70%),
    radial-gradient(ellipse 40% 100% at 15% 100%, rgba(37, 99, 235, .28), transparent 70%),
    linear-gradient(135deg, #051128 0%, #0a2248 56%, #0c3566 100%);
  border: 1px solid rgba(125, 211, 252, .24);
  box-shadow: 0 14px 36px -10px rgba(4, 15, 38, .34), inset 0 1px 0 rgba(255, 255, 255, .14);
}
.dash-hero::after {
  content: '';
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image:
    linear-gradient(rgba(125, 211, 252, .055) 1px, transparent 1px),
    linear-gradient(90deg, rgba(125, 211, 252, .055) 1px, transparent 1px);
  background-size: 28px 28px;
  mask-image: linear-gradient(90deg, transparent 0%, rgba(0, 0, 0, .75) 55%, rgba(0, 0, 0, .9) 100%);
}
.dash-hero__left, .dash-hero__right { position: relative; z-index: 1; }
.dash-hero__right { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.dash-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: .14em;
  color: #7dd3fc;
  margin-bottom: 6px;
}
.live-beacon {
  width: 7px; height: 7px; border-radius: 50%;
  background: #22d3ee;
  box-shadow: 0 0 0 4px rgba(34, 211, 238, .22), 0 0 10px #22d3ee;
  animation: beacon 2.2s ease-in-out infinite;
}
@keyframes beacon {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: .55; transform: scale(1.25); }
}
.dash-title {
  margin: 0;
  font-size: clamp(22px, 2vw, 28px);
  font-weight: 760;
  letter-spacing: -.03em;
  color: #ffffff;
  line-height: 1.15;
}
.telemetry-pill {
  display: inline-flex;
  align-items: center;
  gap: 9px;
  min-height: 38px;
  padding: 0 14px;
  border-radius: 11px;
  background: rgba(2, 12, 30, .48);
  border: 1px solid rgba(125, 211, 252, .24);
  backdrop-filter: blur(8px);
}
.tp-label {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 9.5px;
  letter-spacing: .12em;
  color: #38bdf8;
  font-weight: 700;
}
.tp-clock {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12.5px;
  font-weight: 650;
  color: #f0f9ff;
  font-variant-numeric: tabular-nums;
}
.hero-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 38px;
  padding: 0 13px;
  font-size: 12px;
  font-weight: 560;
  color: #e0f2fe;
  background: rgba(255, 255, 255, .10);
  border: 1px solid rgba(186, 230, 253, .22);
  border-radius: 11px;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(128px, 1fr));
  gap: var(--metric-gap);
  margin-bottom: 16px;
}
.metric {
  position: relative;
  overflow: hidden;
  min-width: 0;
  padding: 15px;
  cursor: pointer;
  background: #ffffff;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  box-shadow: var(--shadow-card), inset 0 1px 0 rgba(255, 255, 255, .95);
  transition: transform .18s cubic-bezier(.22, 1, .36, 1), border-color .18s ease, box-shadow .18s ease;
}
.metric::after {
  content: '';
  position: absolute;
  left: 0; right: 0; top: 0;
  height: 2px;
  background: linear-gradient(90deg, var(--m-color), transparent);
  opacity: .55;
  transition: opacity .18s ease;
}
.metric:hover, .metric:focus-visible {
  border-color: rgba(14, 165, 233, .36);
  outline: none;
  transform: translateY(-3px);
  box-shadow: 0 14px 30px -8px rgba(2, 132, 199, .16);
}
.metric:hover::after { opacity: 1; }
.metric :deep(.glass-surface__veil) { display: none; }
.metric-top, .metric-foot { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.metric-icon {
  display: inline-grid; place-items: center; width: 34px; height: 34px;
  color: var(--m-color); background: var(--m-soft); border-radius: 10px;
  border: 1px solid rgba(15, 23, 42, .04);
}
.metric-status {
  color: var(--text-muted);
  font-size: 10px;
  font-weight: 600;
  padding: 2px 7px;
  border-radius: 999px;
  background: #f1f5f9;
}
.metric-status.hot {
  color: var(--m-color);
  background: var(--m-soft);
}
.metric-num {
  margin: 16px 0 8px;
  color: var(--text-title);
  font-size: 28px;
  font-weight: 760;
  font-variant-numeric: tabular-nums;
  letter-spacing: -.04em;
}
.metric-label { min-width: 0; overflow: hidden; color: var(--text-secondary); font-size: 12px; font-weight: 500; white-space: nowrap; text-overflow: ellipsis; }
.metric-go { flex: 0 0 auto; color: var(--m-color); font-size: 12px; transition: transform .16s ease; }
.metric:hover .metric-go { transform: translateX(2px); }

.dashboard-grid { display: grid; grid-template-columns: minmax(0, 2.05fr) minmax(300px, .95fr); gap: 16px; }
.revenue-card { min-height: 520px; }
.tech-badge {
  color: #0284c7 !important;
  background: #ecfeff !important;
  border: 1px solid rgba(6, 182, 212, .25);
}
.overview-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; padding: 16px 20px 0; }
.ov-card {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 13px;
  background: linear-gradient(180deg, #f8fbff 0%, #f2f7fd 100%);
  border: 1px solid #e2ecf8;
  border-radius: 13px;
  box-shadow: none;
  transition: border-color .16s ease, transform .16s ease;
}
.ov-card:hover { border-color: rgba(14, 165, 233, .38); transform: translateY(-1px); }
.ov-card :deep(.glass-surface__content) { display: flex; align-items: center; gap: 11px; }
.ov-card :deep(.glass-surface__veil) { display: none; }
.ov-icon {
  display: grid; place-items: center; width: 32px; height: 32px;
  color: #0284c7;
  background: linear-gradient(135deg, #e0f2fe, #eff6ff);
  border: 1px solid rgba(2, 132, 199, .14);
  border-radius: 10px;
}
.ov-label { color: var(--text-secondary); font-size: 11px; font-weight: 500; }
.ov-num { margin-top: 2px; color: var(--text-title); font-size: 18px; font-weight: 740; letter-spacing: -.025em; font-variant-numeric: tabular-nums; }
.trend-chart { height: 352px; margin: 4px 14px 12px; }

.side-stack { display: grid; gap: 16px; grid-template-rows: 1fr 1fr; }
.feed-card { min-height: 0; overflow: hidden; }
.alarm-flow, .todo-list { display: flex; flex-direction: column; gap: 8px; }
.alarm-card {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  color: inherit;
  text-align: left;
  background: var(--list-surface);
  border: 1px solid var(--list-border);
  border-radius: 11px;
  cursor: pointer;
  transition: all .15s ease;
}
.alarm-card:nth-child(even), .todo-item:nth-child(even) { background: var(--list-stripe); }
.alarm-card:focus-within, .todo-item:focus-within { background: var(--list-hover); border-color: var(--list-outline); }
@media (hover: hover) {
  .alarm-card:hover, .todo-item:hover { background: var(--list-hover); border-color: var(--list-outline); }
}
.al-dot { width: 8px; height: 8px; flex: 0 0 8px; border-radius: 50%; }
.alarm-card.high .al-dot {
  background: #e11d48;
  box-shadow: 0 0 0 4px rgba(225, 29, 72, .16);
  animation: beacon 1.8s ease-in-out infinite;
}
.alarm-card.mid .al-dot { background: #d97706; box-shadow: 0 0 0 4px rgba(217, 119, 6, .14); }
.alarm-copy { display: grid; min-width: 0; flex: 1; gap: 3px; }
.al-txt { overflow: hidden; color: var(--text-title); font-size: 12px; font-weight: 600; white-space: nowrap; text-overflow: ellipsis; }
.al-loc { color: var(--text-muted); font-size: 10.5px; }
.alarm-card > .el-icon { color: var(--text-muted); font-size: 12px; }

.todo-item {
  display: flex; align-items: center; gap: 10px; min-width: 0;
  padding: 9px 11px; background: var(--list-surface);
  border: 1px solid var(--list-border); border-radius: 11px;
  transition: all .15s ease;
}
.todo-check {
  display: grid; place-items: center; width: 28px; height: 28px; flex: 0 0 28px;
  color: #0284c7; background: #e0f2fe; border-radius: 9px;
}
.todo-copy { display: grid; min-width: 0; flex: 1; gap: 2px; }
.todo-copy strong { overflow: hidden; color: var(--text-title); font-size: 12px; font-weight: 620; white-space: nowrap; text-overflow: ellipsis; }
.todo-copy small { color: var(--text-muted); font-size: 10.5px; }
.todo-priority { padding: 3px 8px; color: #586c87; background: #eef3fa; border-radius: 999px; font-size: 10px; font-weight: 600; }
.todo-priority.urgent { color: #e11d48; background: #fff1f2; }

.quick-card { display: flex; align-items: center; gap: 24px; margin-top: 16px; padding: 18px 20px; }
.quick-copy { width: 140px; flex: 0 0 140px; }
.quick-copy .commerce-page__eyebrow { margin-bottom: 5px; font-size: 9.5px; }
.quick-grid { display: grid; grid-template-columns: repeat(6, 1fr); gap: 10px; width: 100%; }
.quick {
  display: flex; align-items: center; gap: 9px; min-width: 0; padding: 11px 12px;
  color: var(--text-body);
  background: linear-gradient(180deg, #f8fbff 0%, #f1f6fd 100%);
  border: 1px solid #e2ecf8;
  border-radius: 12px; cursor: pointer;
  transition: all .16s ease;
}
.quick:hover {
  color: #1d4ed8;
  background: #eaf4ff;
  border-color: rgba(14, 165, 233, .42);
  transform: translateY(-2px);
  box-shadow: 0 8px 18px -6px rgba(2, 132, 199, .18);
}
.quick-icon {
  display: grid; place-items: center; width: 30px; height: 30px; flex: 0 0 30px;
  color: #0284c7; background: #ffffff; border-radius: 9px;
  box-shadow: 0 2px 6px rgba(15, 38, 84, .06);
}
.quick > span:nth-child(2) { overflow: hidden; font-size: 12px; font-weight: 620; white-space: nowrap; text-overflow: ellipsis; }
.quick-arrow { margin-left: auto; color: var(--text-muted); font-size: 11px; transition: transform .16s ease; }
.quick:hover .quick-arrow { transform: translateX(2px); color: #0284c7; }

@media (max-width: 1380px) {
  .stat-grid { grid-template-columns: repeat(4, 1fr); }
  .quick-grid { grid-template-columns: repeat(3, 1fr); }
}
@media (max-width: 1100px) {
  .dashboard-grid { grid-template-columns: 1fr; }
  .side-stack { grid-template-columns: 1fr 1fr; grid-template-rows: auto; }
}
@media (max-width: 760px) {
  .stat-grid, .overview-grid, .side-stack { grid-template-columns: 1fr 1fr; }
  .quick-card { align-items: flex-start; flex-direction: column; }
  .quick-copy { width: auto; flex-basis: auto; }
  .quick-grid { grid-template-columns: 1fr 1fr; }
}

@media (max-width: 767px), (max-width: 1023px) and (max-height: 500px) {
  .dash-hero { padding: 16px; border-radius: 14px; }
  .telemetry-pill { display: none; }
  .stat-grid, .overview-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .side-stack { grid-template-columns: minmax(0, 1fr); }
  .dashboard-grid { grid-template-columns: minmax(0, 1fr); }
  .metric { padding: 14px 12px; }
  .metric-label { font-size: 13px; white-space: normal; }
  .metric-status { font-size: 11px; }
  .overview-grid { padding: 12px; }
  .ov-card { padding: 12px 8px; }
  .ov-card :deep(.glass-surface__content) { flex-wrap: wrap; gap: 8px; }
  .ov-label, .al-loc, .todo-copy small { font-size: 12px; }
  .al-txt, .todo-copy strong { font-size: 14px; white-space: normal; }
  .todo-priority { font-size: 11px; }
  .alarm-card { min-height: 60px; }
  .quick-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .quick { padding: 10px; min-height: 52px; }
  .quick > span:nth-child(2) { font-size: 13px; white-space: normal; }
  .quick-arrow { display: none; }
  .trend-chart { height: 300px; }
  .revenue-card { min-height: auto; }
}
</style>
