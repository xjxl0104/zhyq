<template>
  <div class="page-container v3-dispatch-hub" data-testid="v3-dispatch-hub">
    <div class="toolbar">
      <h2>全国云仓调度</h2>
      <el-date-picker v-model="month" type="month" value-format="YYYY-MM" :clearable="false" />
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>
    <el-alert v-if="!project.currentProjectId" type="info" :closable="false" title="请先选择园区" />
    <el-alert v-else-if="error" type="error" :closable="false" :title="error" />
    <template v-else>
      <p>评分按所选月份显示。保证金和 ERP 验收取当前档案，缺少资料时不推定为合格。</p>
      <div class="stats">
        <span>园区云仓 <b>{{ rows.length }}</b></span>
        <span>已评分 <b>{{ rated.length }}</b></span>
        <span>待评分 <b>{{ rows.length - rated.length }}</b></span>
        <span>本月 B / C 级 <b>{{ rated.filter(w => ['B', 'C'].includes(w.tierGrade)).length }}</b></span>
      </div>
      <el-table :data="rows" row-key="warehouseId" empty-text="暂无云仓档案" v-loading="loading">
        <el-table-column prop="warehouseName" label="云仓" min-width="168" />
        <el-table-column label="服务等级" width="105">
          <template #default="{ row }">{{ row.tierGrade || '待评分' }}</template>
        </el-table-column>
        <el-table-column v-for="col in scores" :key="col.key" :label="col.name" min-width="92">
          <template #default="{ row }">{{ row[col.key] ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="ERP 验收" width="108">
          <template #default="{ row }">{{ row.erpPassed == null ? '未建档' : Number(row.erpPassed) ? '已验收' : '未通过' }}</template>
        </el-table-column>
        <el-table-column label="保证金余额（元）" min-width="155" align="right">
          <template #default="{ row }">{{ row.depositBalance ?? '未建档' }}</template>
        </el-table-column>
      </el-table>
      <p>当前为核对模式。扩仓、保证金扣划和人员移交暂不在本页办理。</p>
    </template>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useProjectStore } from '@/stores/project'
import { marketingV3Api } from '@/api/marketingV3'

const project = useProjectStore()
const month = ref(new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit' }).format(new Date()))
const rows = ref([])
const rated = computed(() => rows.value.filter(w => w.totalScore != null))
const loading = ref(false)
const error = ref('')
const scores = [
  { key: 'totalScore', name: '总分' }, { key: 'timelyScore', name: '揽收' },
  { key: 'claimScore', name: '理赔' }, { key: 'erpScore', name: 'ERP' }, { key: 'p0Score', name: '响应' }
]
let request = 0
async function load() {
  const seq = ++request
  rows.value = []
  error.value = ''
  loading.value = false
  if (!project.currentProjectId) return
  loading.value = true
  try {
    const response = await marketingV3Api.overview(month.value, project.currentProjectId)
    const list = (response?.data ?? response)?.warehouses
    if (!Array.isArray(list)) throw new Error('缺少云仓列表')
    if (seq === request) rows.value = list
  } catch {
    if (seq === request) error.value = '云仓档案读取失败，请刷新重试'
  } finally {
    if (seq === request) loading.value = false
  }
}
watch([month, () => project.currentProjectId], load, { immediate: true })
</script>

<style scoped>
.toolbar,.stats { display:flex; align-items:center; flex-wrap:wrap; gap:16px }
h2 { margin:0 auto 0 0; font-size:20px }
p { color:var(--el-text-color-secondary); font-size:14px; line-height:1.7 }
.stats { margin:16px 0; padding:16px; background:var(--el-fill-color-light); border-radius:8px }
.stats b { color:var(--el-color-primary); margin-left:8px; font-size:20px }
</style>
