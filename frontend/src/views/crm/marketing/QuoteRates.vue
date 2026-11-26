<template>
  <el-card shadow="never">
    <div class="wb-head">
      <el-form inline @submit.prevent="search">
        <el-form-item label="加盟云仓">
          <el-input v-model="keyword" clearable placeholder="云仓名称或编码" @clear="search" />
        </el-form-item>
        <el-button native-type="submit" type="primary">查询</el-button>
      </el-form>
      <div class="std-tip">
        <el-tag type="primary" effect="light">STD-01 云仓标准在线报价工作簿</el-tag>
        <span>统一填报不含税结算底价 + 税点自动折算 · 调价提前 7 天备案公示 · 老合同锁定签约快照</span>
      </div>
    </div>
    <el-alert v-if="failure" type="error" :title="failure" :closable="false" />
    <el-table v-loading="loading" :data="rows" border stripe empty-text="当前园区没有符合条件的已上线云仓">
      <el-table-column prop="code" label="云仓编码" width="140" />
      <el-table-column prop="name" label="云仓名称" min-width="180" />
      <el-table-column prop="region" label="所在区域" min-width="140" />
      <el-table-column prop="dailyCapacity" label="日产能(单/天)" width="130" align="right" />
      <el-table-column label="STD-01 标准在线报价表" width="190" align="center">
        <template #default="{ row }">
          <el-button type="primary" link @click="selected = row">打开标准报价工作簿 ›</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination v-if="total > pageSize" :current-page="page" :page-size="pageSize" :total="total" layout="prev,pager,next,total" @current-change="changePage" />
    <el-drawer
      :model-value="!!selected"
      size="min(1180px, 96vw)"
      :title="selected ? `${selected.name} · STD-01 云仓标准在线报价工作簿` : ''"
      @close="selected = null"
      destroy-on-close
    >
      <QuoteCardEditor v-if="selected" :key="projectId + '/' + selected.id" :warehouse-id="selected.id" :project-id="projectId" />
    </el-drawer>
  </el-card>
</template>
<script setup>
import { computed, ref, watch } from 'vue'
import { mktWarehouseApi } from '@/api/marketing'
import { useProjectStore } from '@/stores/project'
import QuoteCardEditor from './QuoteCardEditor.vue'

const project = useProjectStore()
const projectId = computed(() => project.currentProjectId)
const keyword = ref(''), rows = ref([]), total = ref(0), page = ref(1), pageSize = 20
const loading = ref(false), selected = ref(null), failure = ref('')
let sequence = 0
async function load() {
  const ticket = ++sequence
  failure.value = ''
  rows.value = []
  total.value = 0
  loading.value = !!projectId.value
  if (!projectId.value) return
  try {
    const result = await mktWarehouseApi.page({ projectId: projectId.value, keyword: keyword.value.trim(), pageNo: page.value, pageSize, joinStatus: 5 })
    if (ticket === sequence) { rows.value = result.records; total.value = result.total }
  } catch (error) {
    if (ticket === sequence) failure.value = error.message || '读取加盟云仓失败'
  } finally { if (ticket === sequence) loading.value = false }
}
function search() { page.value = 1; load() }
function changePage(value) { page.value = value; load() }
watch(projectId, () => { selected.value = null; search() }, { immediate: true })
</script>
<style scoped>
.wb-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 8px; }
.std-tip { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; font-size: 12px; color: var(--el-text-color-secondary); }
</style>
