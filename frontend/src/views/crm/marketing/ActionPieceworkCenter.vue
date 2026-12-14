<template>
  <div class="page-container mkt-page action-center">
    <div class="header-bar">
      <div>
        <h2 class="page-title">直营零底薪 S1~S6 过程动作计件中心</h2>
        <p class="page-sub">小单先行（3 / 7 / 12 / 8 / 70 元 · 不限户数 · 无陪访费）· S6 首月发货自动定级补差 · 90 天三要素去重 · 按人 15% 抽查 · 最低工资托底冲抵</p>
      </div>
      <div class="header-actions">
        <el-date-picker v-model="bizMonth" type="month" value-format="YYYY-MM" :clearable="false" size="small"
                        style="width: 128px" @change="loadAll" />
        <el-button size="small" @click="loadAll" :loading="loading">刷新</el-button>
        <el-button size="small" type="success" plain @click="submitDlg.visible = true">+ 提报动作(S1~S5)</el-button>
        <el-button size="small" type="warning" plain @click="runSampleSpotChecks">抽取 15% 抽查池</el-button>
        <el-button size="small" type="primary" @click="runLockDay5">5日锁单入知人</el-button>
        <el-button size="small" plain @click="exportPayslips">导出动作工资表</el-button>
      </div>
    </div>

    <el-row :gutter="12" class="kpi-row">
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">当月动作提报总数</div>
          <div class="kpi-val">{{ records.length }} <span class="unit">笔</span></div>
          <div class="kpi-sub">含零元重复跟进 {{ zeroDupCount }} 笔</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">待经理 48h 审核</div>
          <div class="kpi-val warning">{{ pendingAuditCount }} <span class="unit">笔</span></div>
          <div class="kpi-sub">超 48h 需运营升级核定</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">已审合格动作费</div>
          <div class="kpi-val success">¥{{ approvedTotal }}</div>
          <div class="kpi-sub">小单先行 + S6 首月补差</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">15% 抽查待核 / 冲红追回</div>
          <div class="kpi-val danger">{{ pendingSpotCount }} / {{ fraudRecoveries.length }}</div>
          <div class="kpi-sub">查实造假触发一票否决 + M 2倍倒扣</div>
        </div>
      </el-col>
    </el-row>

    <el-alert v-if="loadError" :title="loadError" type="warning" show-icon :closable="false" style="margin-bottom: 12px" />

    <el-tabs v-model="activeTab" class="main-tabs">
      <!-- Tab 1: 动作提报明细与M审核 -->
      <el-tab-pane :label="`① 动作提报与审核明细 (${records.length})`" name="records">
        <div class="filter-bar">
          <el-select v-model="filter.stageCode" placeholder="全部阶段" clearable size="small" style="width: 120px">
            <el-option v-for="s in ['S1','S2','S3','S4','S5','S6']" :key="s" :label="s" :value="s" />
          </el-select>
          <el-select v-model="filter.auditStatus" placeholder="全部状态" clearable size="small" style="width: 165px">
            <el-option label="待经理审核" value="PENDING_M_AUDIT" />
            <el-option label="已审核通过" value="APPROVED" />
            <el-option label="已驳回" value="REJECTED" />
            <el-option label="90天零元重复" value="ZERO_DUPLICATE" />
            <el-option label="造假一票否决" value="FRAUD_VETOED" />
          </el-select>
          <el-input v-model="filter.keyword" placeholder="客户名 / 电话 / 提交人ID" clearable size="small" style="width: 200px" />
        </div>

        <el-table :data="filteredRecords" v-loading="loading" border stripe size="small">
          <el-table-column prop="id" label="ID" width="65" />
          <el-table-column prop="stageCode" label="阶段" width="65" align="center">
            <template #default="{ row }"><el-tag size="small">{{ row.stageCode }}</el-tag></template>
          </el-table-column>
          <el-table-column prop="promoterId" label="提交人ID" width="85" align="center" />
          <el-table-column prop="managerId" label="审核经理ID" width="90" align="center" />
          <el-table-column prop="customerName" label="客户 / 品牌" min-width="150">
            <template #default="{ row }">
              <div>{{ row.customerName }}</div>
              <div v-if="row.brandShopName" class="sub-note">{{ row.brandShopName }}</div>
            </template>
          </el-table-column>
          <el-table-column prop="contactPhone" label="决策人电话" width="120" />
          <el-table-column label="核验信息" width="140">
            <template #default="{ row }">
              <span v-if="row.gpsDistanceM != null">LBS {{ row.gpsDistanceM }}m</span>
              <span v-else-if="row.showingCode">码 {{ row.showingCode }}</span>
              <span v-else class="sub-note">—</span>
            </template>
          </el-table-column>
          <el-table-column label="先行 / 补差" width="135" align="right">
            <template #default="{ row }">
              ¥{{ row.basePaidAmount }}
              <span v-if="Number(row.trueupDiffAmount) > 0" style="color:#16a34a"> +¥{{ row.trueupDiffAmount }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="135">
            <template #default="{ row }">
              <el-tag size="small" :type="statusTag(row.auditStatus)">{{ statusLabel(row.auditStatus) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="submittedAt" label="提交时间" width="155" />
          <el-table-column label="操作" width="185" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openEvidence(row)">看证据</el-button>
              <template v-if="row.auditStatus === 'PENDING_M_AUDIT'">
                <el-button link type="success" size="small" @click="doAudit(row, true)">通过</el-button>
                <el-button link type="danger" size="small" @click="doAudit(row, false)">驳回</el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- Tab 2: 15%抽查与冲红追回 -->
      <el-tab-pane :label="`② 15% 运营抽查与追回 (${spotChecks.length})`" name="spot">
        <el-table :data="spotChecks" border stripe size="small" style="margin-bottom: 16px">
          <el-table-column prop="id" label="工单ID" width="75" />
          <el-table-column prop="actionRecordId" label="动作ID" width="80" />
          <el-table-column prop="promoterId" label="提交人ID" width="90" />
          <el-table-column prop="managerId" label="审批M ID" width="90" />
          <el-table-column prop="checkStatus" label="抽查状态" width="145" />
          <el-table-column prop="checkerName" label="核查人" width="100" />
          <el-table-column prop="checkNote" label="核查备注" min-width="180" />
          <el-table-column label="定性" width="160" fixed="right">
            <template #default="{ row }">
              <template v-if="row.checkStatus === 'PENDING'">
                <el-button link type="success" size="small" @click="doResolveSpot(row, true)">真实有效</el-button>
                <el-button link type="danger" size="small" @click="doResolveSpot(row, false)">查实造假</el-button>
              </template>
              <span v-else class="sub-note">已定性</span>
            </template>
          </el-table-column>
        </el-table>

        <h4 style="margin: 12px 0 8px">锁单后查实造假 · 须财务人工冲红追回清单（{{ fraudRecoveries.length }} 笔）</h4>
        <el-table :data="fraudRecoveries" border stripe size="small">
          <el-table-column prop="actionRecordId" label="动作ID" width="85" />
          <el-table-column prop="promoterId" label="提交人ID" width="90" />
          <el-table-column prop="managerId" label="审批M ID" width="90" />
          <el-table-column prop="checkNote" label="核查说明" min-width="220" />
          <el-table-column prop="checkedAt" label="定性时间" width="165" />
        </el-table>
      </el-tab-pane>

      <!-- Tab 3: 月度动作台账与托底 -->
      <el-tab-pane :label="`③ 月度动作台账与最低工资托底 (${ledgers.length})`" name="ledgers">
        <el-table :data="ledgers" border stripe size="small">
          <el-table-column prop="promoterId" label="人员ID" width="80" />
          <el-table-column prop="staffTrack" label="轨道" width="85" />
          <el-table-column prop="selfActionAmount" label="个人动作费" width="110" align="right" />
          <el-table-column prop="s6TrueupAmount" label="S6首月补差" width="110" align="right" />
          <el-table-column prop="mgrAllowanceAmount" label="M督导津贴" width="105" align="right" />
          <el-table-column prop="fraudPenaltyAmount" label="造假倒扣" width="95" align="right" />
          <el-table-column prop="minWageFloor" label="最低工资线" width="105" align="right" />
          <el-table-column prop="floorTopupAmount" label="托底补足" width="100" align="right" />
          <el-table-column prop="finalPayableAmount" label="5日锁单应发" width="115" align="right" />
          <el-table-column label="风控标记" width="120">
            <template #default="{ row }">
              <el-tag v-if="row.fraudVetoed === 1" size="small" type="danger">造假否决</el-tag>
              <el-tag v-else-if="row.conversionFrozen === 1" size="small" type="warning">转化率熔断</el-tag>
              <el-tag v-else size="small" type="success">正常</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="ledgerStatus" label="台账状态" width="120" />
        </el-table>
      </el-tab-pane>

      <!-- Tab 4: S1~S6 单价配置 -->
      <el-tab-pane label="④ S1~S6 独立单价配置" name="rules">
        <el-table :data="rules" border stripe size="small">
          <el-table-column prop="stageCode" label="阶段" width="80" align="center" />
          <el-table-column prop="stageName" label="动作名称" min-width="180" />
          <el-table-column label="小单先行 (200~999单/日)" width="180" align="right">
            <template #default="{ row }">¥{{ row.smallPrice }} 元</template>
          </el-table-column>
          <el-table-column label="中单定级 (1000~2999单/日)" width="190" align="right">
            <template #default="{ row }">¥{{ row.midPrice }} 元</template>
          </el-table-column>
          <el-table-column label="大单定级 (>=3000单/日)" width="180" align="right">
            <template #default="{ row }">¥{{ row.largePrice }} 元</template>
          </el-table-column>
          <el-table-column label="核验闸门" min-width="180">
            <template #default="{ row }">
              <el-tag v-if="row.requireLbs500m === 1" size="small" type="warning" style="margin-right:4px">LBS≤500m</el-tag>
              <el-tag v-if="row.requireP0Scan === 1" size="small" type="danger" style="margin-right:4px">P0扫码</el-tag>
              <el-tag v-if="row.requireMAudit === 1" size="small" type="primary">M 48h审核</el-tag>
              <span v-else class="sub-note">首月真实发货自动触发</span>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <!-- 证据抽屉 -->
    <el-drawer v-model="evidenceDrawer.visible" :title="`动作 #${evidenceDrawer.row?.id || ''} 证据详情`" size="520px">
      <template v-if="evidenceDrawer.row">
        <el-descriptions :column="1" border size="small" style="margin-bottom: 12px">
          <el-descriptions-item label="动作阶段">{{ evidenceDrawer.row.stageCode }}</el-descriptions-item>
          <el-descriptions-item label="客户名称">{{ evidenceDrawer.row.customerName }}</el-descriptions-item>
          <el-descriptions-item label="信用代码">{{ evidenceDrawer.row.creditCode || '—' }}</el-descriptions-item>
          <el-descriptions-item label="决策人电话">{{ evidenceDrawer.row.contactPhone }}</el-descriptions-item>
          <el-descriptions-item label="审核备注">{{ evidenceDrawer.row.mAuditNote || '—' }}</el-descriptions-item>
        </el-descriptions>
        <div style="font-weight:600;margin-bottom:6px">原始提交证据 JSON</div>
        <pre class="evidence-pre">{{ formattedEvidence }}</pre>
      </template>
    </el-drawer>

    <!-- 快捷提报弹窗 -->
    <el-dialog v-model="submitDlg.visible" title="提报 S1~S5 过程动作（实时入库）" width="520px">
      <el-form label-width="110px" size="small">
        <el-form-item label="提交人ID" required>
          <el-input-number v-model="submitDlg.form.promoterId" :min="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="动作阶段" required>
          <el-select v-model="submitDlg.form.stageCode" style="width: 100%">
            <el-option label="S1 有效电话摸底建档（3元）" value="S1" />
            <el-option label="S2 微信建联+10项深度画像（7元）" value="S2" />
            <el-option label="S3 有效现场拜访（12元 · LBS≤500m）" value="S3" />
            <el-option label="S4 定制报价与比价方案（8元）" value="S4" />
            <el-option label="S5 有效邀约实地看仓（70元 · P0扫码）" value="S5" />
          </el-select>
        </el-form-item>
        <el-form-item label="客户名称" required>
          <el-input v-model="submitDlg.form.customerName" placeholder="如：广州示范品牌有限公司" />
        </el-form-item>
        <el-form-item label="品牌/店铺名">
          <el-input v-model="submitDlg.form.brandShopName" placeholder="用于90天三要素去重" />
        </el-form-item>
        <el-form-item label="统一信用代码">
          <el-input v-model="submitDlg.form.creditCode" placeholder="选填，用于90天去重" />
        </el-form-item>
        <el-form-item label="决策人电话" required>
          <el-input v-model="submitDlg.form.contactPhone" placeholder="11位手机号" />
        </el-form-item>
        <el-form-item v-if="submitDlg.form.stageCode === 'S3'" label="LBS距离(米)">
          <el-input-number v-model="submitDlg.form.gpsDistanceM" :min="0" :max="5000" style="width: 100%" />
        </el-form-item>
        <el-form-item v-if="submitDlg.form.stageCode === 'S5'" label="看仓核销码">
          <el-input v-model="submitDlg.form.showingCode" placeholder="驻仓P0已核销的SHOWING_CODE" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="submitDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="submitDlg.busy" @click="confirmSubmit">提交并计件</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { marketingV3Api } from '@/api/marketingV3'

const bizMonth = ref(new Date().toISOString().slice(0, 7))
const activeTab = ref('records')
const loading = ref(false)
const loadError = ref('')
const rules = ref([])
const records = ref([])
const spotChecks = ref([])
const fraudRecoveries = ref([])
const ledgers = ref([])
const filter = reactive({ stageCode: '', auditStatus: '', keyword: '' })

const zeroDupCount = computed(() => records.value.filter(r => r.auditStatus === 'ZERO_DUPLICATE').length)
const pendingAuditCount = computed(() => records.value.filter(r => r.auditStatus === 'PENDING_M_AUDIT').length)
const pendingSpotCount = computed(() => spotChecks.value.filter(s => s.checkStatus === 'PENDING').length)
const approvedTotal = computed(() =>
  records.value
    .filter(r => r.auditStatus === 'APPROVED')
    .reduce((sum, r) => sum + Number(r.basePaidAmount || 0) + Number(r.trueupDiffAmount || 0), 0)
    .toFixed(2)
)

const filteredRecords = computed(() => {
  const kw = (filter.keyword || '').trim().toLowerCase()
  return records.value.filter(r => {
    if (filter.stageCode && r.stageCode !== filter.stageCode) return false
    if (filter.auditStatus && r.auditStatus !== filter.auditStatus) return false
    if (kw) {
      const hay = `${r.customerName || ''} ${r.brandShopName || ''} ${r.contactPhone || ''} ${r.promoterId || ''}`.toLowerCase()
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

function statusLabel(st) {
  return {
    PENDING_M_AUDIT: '待经理48h审',
    APPROVED: '已通过',
    REJECTED: '已驳回',
    ZERO_DUPLICATE: '90天零元重复',
    FRAUD_VETOED: '造假一票否决'
  }[st] || st
}
function statusTag(st) {
  return {
    PENDING_M_AUDIT: 'warning',
    APPROVED: 'success',
    REJECTED: 'info',
    ZERO_DUPLICATE: 'info',
    FRAUD_VETOED: 'danger'
  }[st] || ''
}

async function loadAll() {
  loading.value = true
  loadError.value = ''
  try {
    const [rRules, rRecs, rSpots, rLedgers, rRecov] = await Promise.allSettled([
      marketingV3Api.actionRules(),
      marketingV3Api.actionRecords({ bizMonth: bizMonth.value }),
      marketingV3Api.actionSpotChecks({ bizMonth: bizMonth.value }),
      marketingV3Api.actionLedgers({ bizMonth: bizMonth.value }),
      marketingV3Api.actionFraudRecoveries(bizMonth.value)
    ])
    const unwrap = (res) => (res.status === 'fulfilled' ? (res.value?.data || res.value || []) : [])
    rules.value = unwrap(rRules)
    records.value = unwrap(rRecs)
    spotChecks.value = unwrap(rSpots)
    ledgers.value = unwrap(rLedgers)
    fraudRecoveries.value = unwrap(rRecov)
    const firstErr = [rRecs, rSpots, rLedgers].find(x => x.status === 'rejected')
    if (firstErr) {
      loadError.value = `部分接口受灰度开关保护暂未放行：${firstErr.reason?.message || '请确认 action-guard-enabled 已开启'}`
    }
  } finally {
    loading.value = false
  }
}

const evidenceDrawer = reactive({ visible: false, row: null })
const formattedEvidence = computed(() => {
  const raw = evidenceDrawer.row?.evidenceJson
  if (!raw) return '无附件证据'
  try { return JSON.stringify(JSON.parse(raw), null, 2) } catch { return String(raw) }
})
function openEvidence(row) {
  evidenceDrawer.row = row
  evidenceDrawer.visible = true
}

const submitDlg = reactive({
  visible: false,
  busy: false,
  form: { promoterId: 44, stageCode: 'S1', customerName: '', brandShopName: '', creditCode: '', contactPhone: '', gpsDistanceM: 120, showingCode: '' }
})
async function confirmSubmit() {
  submitDlg.busy = true
  try {
    const res = await marketingV3Api.submitAction({ ...submitDlg.form, evidence: { source: 'pc_action_center' } })
    const rec = res?.data || res || {}
    ElMessage.success(`提报成功（#${rec.id || ''}，小单先行 ¥${rec.basePaidAmount ?? 0}）`)
    submitDlg.visible = false
    await loadAll()
  } finally {
    submitDlg.busy = false
  }
}

async function doAudit(row, approve) {
  await marketingV3Api.auditAction(row.id, { approve, note: approve ? '经理48h审核通过' : '证据不足驳回' })
  ElMessage.success(approve ? '已审核通过' : '已驳回')
  await loadAll()
}

async function runSampleSpotChecks() {
  const res = await marketingV3Api.sampleSpotChecks(bizMonth.value)
  const d = res?.data || res || {}
  ElMessage.success(`15% 抽查池抽取完成，新增 ${d.sampledCount ?? 0} 条待抽查工单`)
  await loadAll()
}

async function doResolveSpot(row, verifiedReal) {
  await marketingV3Api.resolveSpotCheck(row.id, {
    verifiedReal,
    checkerName: '运营稽核',
    note: verifiedReal ? '电话核实真实有效' : '查实虚假动作，触发一票否决与M 2倍倒扣'
  })
  ElMessage.success(verifiedReal ? '已核定真实有效' : '已触发造假一票否决')
  await loadAll()
}

async function runLockDay5() {
  const res = await marketingV3Api.lockActionLedgers(bizMonth.value)
  const d = res?.data || res || {}
  ElMessage.success(`已完成 ${bizMonth.value} 5日锁单（涉及 ${d.staffCount ?? 0} 人，入队知人 ${d.enqueuedOutbox ?? 0} 条）`)
  await loadAll()
}

async function exportPayslips() {
  try {
    const blob = await marketingV3Api.exportActionPayslips(bizMonth.value)
    const url = URL.createObjectURL(blob instanceof Blob ? blob : new Blob([blob], { type: 'text/csv;charset=utf-8;' }))
    const a = document.createElement('a')
    a.href = url
    a.download = `直营动作计件工资表-${bizMonth.value}.csv`
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success('已导出动作工资表')
  } catch (e) {
    ElMessage.error(e?.message || '导出失败（请先完成 5 日锁单）')
  }
}

onMounted(loadAll)
</script>

<style scoped>
.action-center { display: flex; flex-direction: column; gap: 14px; }
.header-bar { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 12px; background: #fff; padding: 16px 20px; border-radius: 10px; border: 1px solid #e2e8f0; }
.page-title { margin: 0 0 4px; font-size: 18px; color: #0f172a; }
.page-sub { margin: 0; font-size: 12px; color: #64748b; }
.header-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.kpi-card { background: #fff; padding: 14px 16px; border-radius: 10px; border: 1px solid #e2e8f0; }
.kpi-label { font-size: 12px; color: #64748b; }
.kpi-val { font-size: 24px; font-weight: 700; color: #0f172a; margin: 4px 0; }
.kpi-val.warning { color: #d97706; }
.kpi-val.success { color: #16a34a; }
.kpi-val.danger { color: #dc2626; }
.unit { font-size: 13px; font-weight: 400; color: #64748b; }
.kpi-sub { font-size: 12px; color: #94a3b8; }
.main-tabs { background: #fff; padding: 14px 18px; border-radius: 10px; border: 1px solid #e2e8f0; }
.filter-bar { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px; }
.sub-note { font-size: 12px; color: #94a3b8; }
.evidence-pre { background: #f8fafc; border: 1px solid #e2e8f0; padding: 12px; border-radius: 8px; font-size: 12px; overflow-x: auto; white-space: pre-wrap; word-break: break-all; }
</style>
