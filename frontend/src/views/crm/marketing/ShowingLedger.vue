<template>
  <div class="page-container mkt-page showing-ledger-page">
    <div class="header-bar">
      <div>
        <h2 class="page-title">脱敏询价、电子带看码与 180 天防挖墙脚锁台账</h2>
        <p class="page-sub">直连底层表 crm_wh_inquiry_showing：跟踪询价单、SHOWING_CODE 带看核销码、驻仓 P0 现场扫码确认、180 天防私接保护期与违约罚没记录</p>
      </div>
      <div class="header-actions">
        <el-select v-model="filter.poachStatus" placeholder="全部保护状态" clearable size="small" style="width: 150px" @change="load">
          <el-option label="正常保护中 (NORMAL)" value="NORMAL" />
          <el-option label="查实私接罚没 (POACHED)" value="POACHED" />
          <el-option label="已签约解密 (SIGNED)" value="SIGNED" />
        </el-select>
        <el-input v-model="filter.keyword" placeholder="询价单号 / 带看码 / 客户 / 云仓" clearable size="small" style="width: 230px" @keyup.enter="load" />
        <el-button size="small" type="primary" :loading="loading" @click="load">查询</el-button>
      </div>
    </div>

    <div class="table-card">
      <el-table :data="rows" v-loading="loading" border stripe size="small" empty-text="暂无询价与电子带看锁记录">
        <el-table-column prop="id" label="ID" width="65" />
        <el-table-column prop="inquiryNo" label="询价单号" width="155" show-overflow-tooltip />
        <el-table-column label="客户 / 信用代码" min-width="170">
          <template #default="{ row }">
            <div>{{ row.customerName || `客户 #${row.customerId}` }}</div>
            <div class="sub-note">{{ row.creditCode || '—' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="承接云仓" min-width="140">
          <template #default="{ row }">{{ row.warehouseName || `仓 #${row.warehouseId}` }}</template>
        </el-table-column>
        <el-table-column label="跟进人" width="110">
          <template #default="{ row }">{{ row.promoterName || `#${row.promoterId}` }}</template>
        </el-table-column>
        <el-table-column label="带看核销码" width="145">
          <template #default="{ row }">
            <el-tag v-if="row.showingCode" size="small" type="warning" effect="plain" style="font-family:monospace">{{ row.showingCode }}</el-tag>
            <span v-else class="sub-note">—</span>
          </template>
        </el-table-column>
        <el-table-column label="P0 现场扫码" width="135" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="Number(row.p0RealConfirmed) === 1 ? 'success' : 'info'">
              {{ Number(row.p0RealConfirmed) === 1 ? '已确认真实客户' : '未扫码' }}
            </el-tag>
            <div v-if="row.p0ScannedAt" class="sub-note">{{ row.p0ScannedAt }}</div>
          </template>
        </el-table-column>
        <el-table-column label="180天保护截止" width="155">
          <template #default="{ row }">{{ row.protectUntil || '—' }}</template>
        </el-table-column>
        <el-table-column label="防私接状态 / 罚没" min-width="165">
          <template #default="{ row }">
            <el-tag size="small" :type="row.poachStatus === 'POACHED' ? 'danger' : (Number(row.unmaskedAfterSign) === 1 ? 'success' : 'primary')">
              {{ row.poachStatus || 'NORMAL' }}
            </el-tag>
            <div v-if="Number(row.forfeitedDeposit) > 0" class="sub-note" style="color:#dc2626">
              罚没保证金 ¥{{ Number(row.forfeitedDeposit).toFixed(2) }}（赔付伙伴 ¥{{ Number(row.promoterCompAmount || 0).toFixed(2) }}）
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="155" />
      </el-table>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { marketingV3Api } from '@/api/marketingV3'

const loading = ref(false)
const rows = ref([])
const filter = reactive({ poachStatus: '', keyword: '' })

async function load() {
  loading.value = true
  try {
    const res = await marketingV3Api.v3Showings({
      poachStatus: filter.poachStatus || undefined,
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
.showing-ledger-page { display: flex; flex-direction: column; gap: 12px; }
.header-bar { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 12px; background: #fff; padding: 16px 20px; border-radius: 10px; border: 1px solid #e2e8f0; }
.page-title { margin: 0 0 4px; font-size: 18px; color: #0f172a; }
.page-sub { margin: 0; font-size: 12px; color: #64748b; }
.header-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.sub-note { font-size: 12px; color: #94a3b8; }
</style>
