<template>
  <div class="page-container v3-supervision-page" data-testid="v3-direct-supervision">
    <div class="toolbar">
      <h2>直营动作计件标准</h2>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>
    <el-alert type="info" :closable="false" title="仅展示已配置的计件规则。证据采集、审核和工资并表仍在验收，暂不生成应发工资。" />
    <el-alert v-if="error" type="error" :title="error" :closable="false" />
    <el-table v-else :data="rules" v-loading="loading" empty-text="暂无计件规则" row-key="stageCode">
      <el-table-column prop="stageCode" label="阶段" width="78" />
      <el-table-column prop="stageName" label="动作" min-width="210" />
      <el-table-column prop="smallPrice" label="小客（元）" min-width="105" align="right" />
      <el-table-column prop="midPrice" label="中客（元）" min-width="105" align="right" />
      <el-table-column prop="largePrice" label="大客（元）" min-width="105" align="right" />
      <el-table-column label="核验要求" min-width="210">
        <template #default="{ row }">
          <el-tag v-if="row.requireLbs500m">500 米内定位</el-tag>
          <el-tag v-if="row.requireMAudit">经理审核</el-tag>
          <el-tag v-if="row.requireP0Scan">驻仓核验</el-tag>
          <el-tag v-if="row.stageCode === 'S6'">首月核算</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="配置状态" width="105">
        <template #default="{row}">{{ row.enabled ? '已启用' : '未启用' }}</template>
      </el-table-column>
    </el-table>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { marketingV3Api } from '@/api/marketingV3'

const rules = ref([])
const error = ref('')
const loading = ref(false)
async function load() {
  loading.value = true
  rules.value = []
  error.value = ''
  try {
    const res = await marketingV3Api.actionRules()
    const list = res?.data ?? res
    if (!Array.isArray(list)) throw new Error('缺少单价表')
    rules.value = list
  } catch {
    error.value = '计件规则读取失败，请刷新重试'
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>

<style scoped>
.toolbar { display:flex; align-items:center; justify-content:space-between; margin-bottom:16px }
h2 { margin:0; font-size:20px }
.el-tag { margin:2px 5px 2px 0 }
.el-alert { margin-bottom:16px }
</style>
