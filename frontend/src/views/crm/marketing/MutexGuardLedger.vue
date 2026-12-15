<template>
  <div class="page-container mkt-page mutex-guard-page">
    <div class="header-bar">
      <div>
        <h2 class="page-title">内部直营设备 / 手机互斥红线库</h2>
        <p class="page-sub">直连底层表 crm_internal_device_mutex_guard：拦截内部直营人员及离职 180 天冷却期内使用小号注册外部 P1~P4 套取外部高额分佣</p>
      </div>
      <div class="header-actions">
        <el-checkbox v-model="filter.activeOnly" size="small" @change="load">仅看生效红线</el-checkbox>
        <el-input v-model="filter.keyword" placeholder="搜索员工ID / 手机哈希 / 设备指纹" clearable size="small" style="width: 240px" @keyup.enter="load" />
        <el-button size="small" type="primary" :loading="loading" @click="load">查询</el-button>
      </div>
    </div>

    <div class="table-card">
      <el-table :data="rows" v-loading="loading" border stripe size="small" empty-text="当前互斥红线库暂无拦截档案">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="sysUserId" label="关联系统用户ID" width="130" align="center" />
        <el-table-column prop="phoneHash" label="手机号脱敏哈希" min-width="190" show-overflow-tooltip />
        <el-table-column prop="idCardHash" label="身份证脱敏哈希" min-width="190" show-overflow-tooltip />
        <el-table-column prop="deviceFingerprint" label="设备指纹" min-width="170" show-overflow-tooltip />
        <el-table-column prop="resignedCooldownUntil" label="离职180天冷却截止" width="165" />
        <el-table-column label="拦截状态" width="110" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="Number(row.activeGuard) === 1 ? 'danger' : 'info'">
              {{ Number(row.activeGuard) === 1 ? '红线生效中' : '已解除' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="updatedAt" label="更新时间" width="160" />
      </el-table>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { marketingV3Api } from '@/api/marketingV3'

const loading = ref(false)
const rows = ref([])
const filter = reactive({ activeOnly: false, keyword: '' })

async function load() {
  loading.value = true
  try {
    const res = await marketingV3Api.v3MutexGuards({
      activeOnly: filter.activeOnly || undefined,
      keyword: filter.keyword || undefined
    })
    rows.value = res?.data || res || []
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.mutex-guard-page { display: flex; flex-direction: column; gap: 12px; }
.header-bar { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 12px; background: #fff; padding: 16px 20px; border-radius: 10px; border: 1px solid #e2e8f0; }
.page-title { margin: 0 0 4px; font-size: 18px; color: #0f172a; }
.page-sub { margin: 0; font-size: 12px; color: #64748b; }
.header-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
</style>
