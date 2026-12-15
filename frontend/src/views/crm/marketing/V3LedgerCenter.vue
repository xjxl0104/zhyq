<template>
  <div class="page-container mkt-page v3-ledger-page">
    <div class="header-bar">
      <div>
        <h2 class="page-title">V3.1 双池分账、争议拆单与知人发薪台账</h2>
        <p class="page-sub">直连底层台账表（crm_commission_v3_ledger · crm_settlement_dispute · crm_zhiren_outbox），支持按月核查池一/池二明细、跨仓冲红、8日争议拆单核清与知人 Outbox 队列重推</p>
      </div>
      <div class="header-actions">
        <el-date-picker v-model="settleMonth" type="month" value-format="YYYY-MM" clearable size="small"
                        placeholder="全部账期" style="width: 132px" @change="loadAll" />
        <el-button size="small" type="primary" :loading="loading" @click="loadAll">刷新台账</el-button>
      </div>
    </div>

    <el-row :gutter="12" class="kpi-row">
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">池一固定分账合计</div>
          <div class="kpi-val">¥{{ fmtMoney(summary.pool1Total) }}</div>
          <div class="kpi-sub">共 {{ summary.count || 0 }} 笔分账流水</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">池二溢价分账合计</div>
          <div class="kpi-val primary">¥{{ fmtMoney(summary.pool2Total) }}</div>
          <div class="kpi-sub">按真实发货票数 × Δ 核定</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">已实收解冻 / 未回款挂起</div>
          <div class="kpi-val success">¥{{ fmtMoney(summary.releasedTotal) }}</div>
          <div class="kpi-sub">挂起：¥{{ fmtMoney(summary.holdTotal) }} · 冲红：¥{{ fmtMoney(summary.reversalTotal) }}</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">争议拆单 / 知人队列</div>
          <div class="kpi-val warning">{{ disputes.length }} / {{ outboxRows.length }}</div>
          <div class="kpi-sub">含失败待重推 {{ failedOutboxCount }} 条</div>
        </div>
      </el-col>
    </el-row>

    <el-tabs v-model="activeTab" class="main-tabs">
      <!-- Tab 1: V3 双池分账明细 -->
      <el-tab-pane :label="`① V3 双池分账与冲红明细 (${commissionRows.length})`" name="commission">
        <div class="filter-bar">
          <el-select v-model="commFilter.poolType" placeholder="全部资金池" clearable size="small" style="width: 145px" @change="loadCommission">
            <el-option label="池一固定池" value="POOL1_FIXED" />
            <el-option label="池二溢价池" value="POOL2_DELTA" />
          </el-select>
          <el-select v-model="commFilter.holdStatus" placeholder="全部解冻状态" clearable size="small" style="width: 145px" @change="loadCommission">
            <el-option label="待实收挂起" value="HOLD_UNPAID" />
            <el-option label="已实收解冻" value="RELEASED" />
            <el-option label="已发放" value="PAID" />
          </el-select>
          <el-input v-model="commFilter.keyword" placeholder="合同号 / 云仓名 / 收款人" clearable size="small" style="width: 210px" @keyup.enter="loadCommission" />
          <el-button size="small" type="primary" @click="loadCommission">筛选</el-button>
        </div>

        <el-table :data="commissionRows" v-loading="loading" border stripe size="small" empty-text="当前账期暂无 V3 双池分账记录">
          <el-table-column prop="id" label="ID" width="65" />
          <el-table-column prop="bizDate" label="业务日期" width="105" />
          <el-table-column prop="settleMonth" label="账期" width="85" />
          <el-table-column label="合同 / 云仓" min-width="180">
            <template #default="{ row }">
              <div>{{ row.contractNo || `合同 #${row.contractId}` }}</div>
              <div class="sub-note">{{ row.warehouseName || (row.warehouseId ? `仓 #${row.warehouseId}` : '—') }}</div>
            </template>
          </el-table-column>
          <el-table-column label="受益人 / 角色" min-width="140">
            <template #default="{ row }">
              <div>{{ row.payeeName || `#${row.payeeId}` }}</div>
              <el-tag size="small" effect="plain">{{ row.payeeRole }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="资金池" width="120">
            <template #default="{ row }">
              <el-tag size="small" :type="String(row.poolType).includes('POOL2') ? 'warning' : 'primary'">{{ row.poolType }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="金额(元)" width="115" align="right">
            <template #default="{ row }">
              <span :style="{ color: Number(row.amount) < 0 ? '#dc2626' : '#0f172a', fontWeight: 600 }">
                {{ Number(row.amount) < 0 ? '' : '+' }}¥{{ fmtMoney(row.amount) }}
              </span>
              <div v-if="row.reversalOfId" class="sub-note">冲红 #{{ row.reversalOfId }}</div>
            </template>
          </el-table-column>
          <el-table-column label="实收状态" width="120">
            <template #default="{ row }">
              <el-tag size="small" :type="row.holdStatus === 'RELEASED' || row.holdStatus === 'PAID' ? 'success' : 'warning'">
                {{ row.holdStatus }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="计算轨迹" width="95" align="center" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openTrace('分账计算轨迹 #' + row.id, row.calcTraceJson)">看轨迹</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- Tab 2: 8 日争议拆单子单 -->
      <el-tab-pane :label="`② 8日争议拆单台账 (${disputes.length})`" name="disputes">
        <el-table :data="disputes" v-loading="loading" border stripe size="small" empty-text="暂无争议拆单子单">
          <el-table-column prop="id" label="ID" width="65" />
          <el-table-column prop="settleMonth" label="账期" width="90" />
          <el-table-column label="合同 / 云仓" min-width="190">
            <template #default="{ row }">
              <div>{{ row.contractNo || `合同 #${row.contractId}` }}</div>
              <div class="sub-note">{{ row.warehouseName || `仓 #${row.warehouseId}` }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="disputedOrders" label="争议单量" width="100" align="right" />
          <el-table-column label="挂起金额(元)" width="120" align="right">
            <template #default="{ row }">¥{{ fmtMoney(row.disputedAmount) }}</template>
          </el-table-column>
          <el-table-column prop="disputeReason" label="争议原因与处理备注" min-width="220" show-overflow-tooltip />
          <el-table-column label="状态" width="110" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.disputeStatus === 'RESOLVED' ? 'success' : 'warning'">
                {{ row.disputeStatus === 'RESOLVED' ? '已核清' : row.disputeStatus }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createdAt" label="拆单时间" width="160" />
          <el-table-column label="操作" width="120" align="center" fixed="right">
            <template #default="{ row }">
              <el-button v-if="row.disputeStatus !== 'RESOLVED'" link type="primary" size="small" @click="doResolveDispute(row)">
                核清转次月
              </el-button>
              <span v-else class="sub-note">已完结</span>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- Tab 3: 知人发薪 Outbox 队列 -->
      <el-tab-pane :label="`③ 知人发薪 Outbox 队列 (${outboxRows.length})`" name="outbox">
        <div class="filter-bar">
          <el-select v-model="outboxFilter.syncStatus" placeholder="全部同步状态" clearable size="small" style="width: 145px" @change="loadOutbox">
            <el-option label="待推送 (PENDING)" value="PENDING" />
            <el-option label="已推送 (SYNCED)" value="SYNCED" />
            <el-option label="失败 (FAILED)" value="FAILED" />
          </el-select>
          <el-button size="small" type="primary" @click="loadOutbox">刷新队列</el-button>
        </div>

        <el-table :data="outboxRows" v-loading="loading" border stripe size="small" empty-text="暂无知人 Outbox 推送记录">
          <el-table-column prop="id" label="ID" width="65" />
          <el-table-column prop="messageId" label="幂等消息号" min-width="190" show-overflow-tooltip />
          <el-table-column prop="billType" label="账单类型" width="140" />
          <el-table-column prop="endpoint" label="目标接口" min-width="170" show-overflow-tooltip />
          <el-table-column prop="retryCount" label="重试次数" width="85" align="center" />
          <el-table-column label="同步状态" width="115" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.syncStatus === 'SYNCED' ? 'success' : (row.syncStatus === 'FAILED' ? 'danger' : 'warning')">
                {{ row.syncStatus }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="lastError" label="最近错误" min-width="160" show-overflow-tooltip />
          <el-table-column prop="updatedAt" label="更新时间" width="160" />
          <el-table-column label="操作" width="150" align="center" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openTrace('知人推送报文 #' + row.id, row.payloadJson)">看报文</el-button>
              <el-button v-if="row.syncStatus !== 'SYNCED'" link type="warning" size="small" @click="doRetryOutbox(row)">重推</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <el-drawer v-model="traceDrawer.visible" :title="traceDrawer.title" size="540px">
      <pre class="json-pre">{{ traceDrawer.text }}</pre>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { marketingV3Api } from '@/api/marketingV3'

const settleMonth = ref('')
const activeTab = ref('commission')
const loading = ref(false)
const commissionRows = ref([])
const summary = ref({})
const disputes = ref([])
const outboxRows = ref([])
const commFilter = reactive({ poolType: '', holdStatus: '', keyword: '' })
const outboxFilter = reactive({ syncStatus: '' })

const failedOutboxCount = computed(() => outboxRows.value.filter(r => r.syncStatus === 'FAILED').length)
const fmtMoney = (v) => Number(v || 0).toFixed(2)

const traceDrawer = reactive({ visible: false, title: '', text: '' })
function openTrace(title, raw) {
  traceDrawer.title = title
  if (!raw) traceDrawer.text = '无 JSON 报文'
  else {
    try { traceDrawer.text = JSON.stringify(JSON.parse(raw), null, 2) }
    catch { traceDrawer.text = String(raw) }
  }
  traceDrawer.visible = true
}

async function loadCommission() {
  const res = await marketingV3Api.v3CommissionLedger({
    settleMonth: settleMonth.value || undefined,
    poolType: commFilter.poolType || undefined,
    holdStatus: commFilter.holdStatus || undefined,
    keyword: commFilter.keyword || undefined
  })
  const d = res?.data || res || {}
  commissionRows.value = d.rows || []
  summary.value = d.summary || {}
}

async function loadDisputes() {
  const res = await marketingV3Api.v3Disputes({ settleMonth: settleMonth.value || undefined })
  disputes.value = res?.data || res || []
}

async function loadOutbox() {
  const res = await marketingV3Api.v3ZhirenOutbox({ syncStatus: outboxFilter.syncStatus || undefined })
  outboxRows.value = res?.data || res || []
}

async function loadAll() {
  loading.value = true
  try {
    await Promise.allSettled([loadCommission(), loadDisputes(), loadOutbox()])
  } finally {
    loading.value = false
  }
}

async function doResolveDispute(row) {
  const { value } = await ElMessageBox.prompt('请填写争议核清结论（将并入次月多退少补）', '核清争议拆单', {
    inputValue: '双方对账一致，并入次月结清',
    inputPattern: /\S+/,
    inputErrorMessage: '请填写核清结论'
  })
  await marketingV3Api.resolveV3Dispute(row.id, { note: value.trim() })
  ElMessage.success('争议单已核清')
  await loadDisputes()
}

async function doRetryOutbox(row) {
  await marketingV3Api.retryV3ZhirenOutbox(row.id)
  ElMessage.success('已重置为 PENDING 等待重推')
  await loadOutbox()
}

onMounted(loadAll)
</script>

<style scoped>
.v3-ledger-page { display: flex; flex-direction: column; gap: 14px; }
.header-bar { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 12px; background: #fff; padding: 16px 20px; border-radius: 10px; border: 1px solid #e2e8f0; }
.page-title { margin: 0 0 4px; font-size: 18px; color: #0f172a; }
.page-sub { margin: 0; font-size: 12px; color: #64748b; }
.header-actions { display: flex; gap: 8px; align-items: center; }
.kpi-card { background: #fff; padding: 14px 16px; border-radius: 10px; border: 1px solid #e2e8f0; }
.kpi-label { font-size: 12px; color: #64748b; }
.kpi-val { font-size: 22px; font-weight: 700; color: #0f172a; margin: 4px 0; }
.kpi-val.primary { color: #2563eb; }
.kpi-val.success { color: #16a34a; }
.kpi-val.warning { color: #d97706; }
.kpi-sub { font-size: 12px; color: #94a3b8; }
.main-tabs { background: #fff; padding: 14px 18px; border-radius: 10px; border: 1px solid #e2e8f0; }
.filter-bar { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px; }
.sub-note { font-size: 12px; color: #94a3b8; }
.json-pre { background: #f8fafc; border: 1px solid #e2e8f0; padding: 12px; border-radius: 8px; font-size: 12px; overflow-x: auto; white-space: pre-wrap; word-break: break-all; }
</style>
