<template>
  <div class="page-container">
    <!-- 统计卡 -->
    <div class="stat-cards">
      <div class="stat-card"><div class="num" style="color:#4f46e5">{{ summary.customerTotal || 0 }}</div><div class="label">客户总数</div></div>
      <div class="stat-card"><div class="num" style="color:#e5484d">{{ summary.levelA || 0 }}</div><div class="label">A级客户</div></div>
      <div class="stat-card"><div class="num" style="color:#16a34a">{{ summary.signed || 0 }}</div><div class="label">签约客户</div></div>
      <div class="stat-card"><div class="num" style="color:#f59e0b">{{ summary.activeChannel ?? summary.commissionPending ?? 0 }}</div><div class="label">活跃渠道人员</div></div>
      <div class="stat-card"><div class="num" style="color:#06b6d4">{{ summary.monthLead || 0 }}</div><div class="label">本月新增线索</div></div>
    </div>

    <el-row :gutter="16">
      <el-col :xs="24" :md="8">
        <el-card shadow="never" header="招商漏斗">
          <div ref="funnelRef" class="chart-box"></div>
        </el-card>
      </el-col>
      <el-col :xs="24" :md="16">
        <el-card shadow="never" header="近6月线索与转化趋势">
          <div ref="trendRef" class="chart-box"></div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="16" style="margin-top: 14px">
      <el-col :xs="24" :md="12">
        <el-card shadow="never" header="线索来源分布">
          <div ref="sourceRef" class="chart-box chart-box--pie"></div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, onBeforeUnmount, nextTick } from 'vue'
import * as echarts from 'echarts'
import { analysisApi } from '@/api/crm'

const summary = reactive({})
const funnelRef = ref(), trendRef = ref(), sourceRef = ref()
const charts = []

function resizeAll() {
  charts.forEach((c) => { try { c.resize() } catch { /* ignore */ } })
}

onMounted(async () => {
  Object.assign(summary, await analysisApi.summary())
  await nextTick()

  const [funnel, trend, source] = await Promise.all([
    analysisApi.funnel(),
    analysisApi.trend(),
    analysisApi.source()
  ])

  if (funnelRef.value) {
    const c = echarts.init(funnelRef.value)
    c.setOption({
      tooltip: { trigger: 'item', formatter: '{b}: {c}' },
      color: ['#4f46e5', '#818cf8', '#f59e0b', '#16a34a'],
      series: [{
        type: 'funnel',
        left: '6%', right: '6%', top: 16, bottom: 16,
        sort: 'descending', gap: 2,
        label: { show: true, position: 'inside', formatter: '{b}\n{c}' },
        itemStyle: { borderColor: '#fff', borderWidth: 1 },
        data: funnel
      }]
    })
    charts.push(c)
  }

  if (trendRef.value) {
    const c = echarts.init(trendRef.value)
    c.setOption({
      tooltip: { trigger: 'axis' },
      legend: { data: ['新增线索', '转化'] },
      grid: { left: 42, right: 16, top: 38, bottom: 28 },
      xAxis: { type: 'category', data: trend.months, axisLine: { lineStyle: { color: '#e0e3e9' } }, axisLabel: { color: '#9aa1ac' } },
      yAxis: { type: 'value', splitLine: { lineStyle: { color: '#f0f2f5' } }, axisLabel: { color: '#9aa1ac' } },
      series: [
        { name: '新增线索', type: 'line', data: trend.leads, smooth: true, symbolSize: 7, areaStyle: { color: 'rgba(79,70,229,0.10)' }, lineStyle: { width: 3 }, itemStyle: { color: '#4f46e5' } },
        { name: '转化', type: 'line', data: trend.converted, smooth: true, symbolSize: 7, areaStyle: { color: 'rgba(22,163,74,0.10)' }, lineStyle: { width: 3 }, itemStyle: { color: '#16a34a' } }
      ]
    })
    charts.push(c)
  }

  if (sourceRef.value) {
    const c = echarts.init(sourceRef.value)
    c.setOption({
      tooltip: { trigger: 'item' },
      legend: { bottom: 0, type: 'scroll' },
      color: ['#4f46e5', '#818cf8', '#f59e0b', '#16a34a', '#e5484d', '#06b6d4', '#94a3b8'],
      series: [{
        type: 'pie', radius: ['40%', '64%'], center: ['50%', '44%'], data: source,
        itemStyle: { borderColor: '#fff', borderWidth: 2 },
        label: { formatter: '{b}: {c}' }
      }]
    })
    charts.push(c)
  }

  window.addEventListener('resize', resizeAll)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeAll)
  charts.splice(0).forEach((c) => { try { c.dispose() } catch { /* ignore */ } })
})
</script>

<style scoped>
.stat-cards { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 14px; margin-bottom: 16px; }
.stat-card { background: #fff; border-radius: 10px; padding: 18px 20px; border: 1px solid var(--border); box-shadow: 0 1px 2px rgba(0,0,0,0.04); }
.stat-card .num { font-size: 26px; font-weight: 700; }
.stat-card .label { font-size: 13px; color: #6b7280; margin-top: 6px; }
.chart-box { height: 320px; width: 100%; }
.chart-box--pie { height: 300px; }
@media (max-width: 960px) {
  .stat-cards { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 767px) {
  .chart-box { height: 260px; }
  .chart-box--pie { height: 250px; }
}
</style>
