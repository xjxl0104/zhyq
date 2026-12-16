<template>
  <div class="page-container mkt-page warehouse-score-eval">
    <el-tabs v-model="activeTab" @tab-change="onTabChange">
      <el-tab-pane label="① 云仓月度服务分评定" name="score">
    <el-card shadow="never">
      <template #header>
        <div class="toolbar">
          <span>云仓月度服务分评定</span>
          <el-date-picker v-model="evalMonth" type="month" value-format="YYYY-MM" :clearable="false" style="width: 150px" />
          <el-button :loading="loading" @click="load">查询</el-button>
          <el-button type="primary" plain :loading="running" @click="evaluate('INITIAL')">执行 2 日初评</el-button>
          <el-button type="primary" :loading="running" @click="evaluate('FINAL')">执行 8 日终评</el-button>
        </div>
      </template>
      <el-alert type="info" :closable="false"
        title="货损、丢件、错漏发理赔笔数由系统按仓按月自动汇总。揽收及时率、ERP 心跳在线率、超 6 小时断连次数、P0 核价响应率、有效客诉须由运营按月录入并附凭证；缺依据或当月没有有效出库的仓不自动调级。" />
      <el-table v-loading="loading" :data="rows" empty-text="该月没有需要评定的云仓">
        <el-table-column prop="warehouseId" label="云仓" width="90" />
        <el-table-column label="评定阶段" width="110">
          <template #default="{ row }">{{ stageLabel(row.scoreStage) }}</template>
        </el-table-column>
        <el-table-column prop="monthlyOrders" label="当月有效出库单" width="130" />
        <el-table-column prop="confirmedClaims" label="理赔笔数" width="100" />
        <el-table-column prop="claimPer10k" label="每万单理赔笔数" width="125" />
        <el-table-column label="五项依据" width="100">
          <template #default="{ row }">
            <el-tag :type="row.inputEntered ? 'success' : 'warning'" size="small">{{ row.inputEntered ? '已录入' : '未录入' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="pendingReason" label="待处理原因" min-width="200" />
        <el-table-column label="操作" width="110">
          <template #default="{ row }">
            <el-button v-if="canAudit" link type="primary" @click="openInput(row)">录入依据</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="inputVisible" :title="`录入评定依据：云仓 #${form.warehouseId}`" width="560px">
      <el-form label-position="top">
        <el-form-item label="揽收及时率（%）" required><el-input-number v-model="form.timely24hRate" :min="0" :max="100" :precision="2" :controls="false" /></el-form-item>
        <el-form-item label="ERP 心跳在线率（%）" required><el-input-number v-model="form.erpOnlineRate" :min="0" :max="100" :precision="2" :controls="false" /></el-form-item>
        <el-form-item label="超 6 小时断连次数" required><el-input-number v-model="form.outageOver6hCnt" :min="0" :controls="false" /></el-form-item>
        <el-form-item label="P0 核价响应率（%）" required><el-input-number v-model="form.p0Reply2hRate" :min="0" :max="100" :precision="2" :controls="false" /></el-form-item>
        <el-form-item label="有效客诉（次）" required><el-input-number v-model="form.validComplaintCnt" :min="0" :controls="false" /></el-form-item>
        <el-form-item label="本仓凭证" required><el-input v-model.trim="form.evidenceUrl" maxlength="512" placeholder="凭证文件标识" /></el-form-item>
        <el-form-item label="备注"><el-input v-model.trim="form.note" type="textarea" maxlength="255" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="inputVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveInput">保存</el-button>
      </template>
    </el-dialog>
      </el-tab-pane>

      <el-tab-pane label="② B级15天整改单与C级换仓计划" name="gradeActions">
        <el-card shadow="never">
          <template #header>
            <div class="toolbar">
              <span>云仓等级联动台账（B级整改 · C级换仓）</span>
              <el-button size="small" :loading="gradeLoading" @click="loadGradeActions">刷新台账</el-button>
              <el-button v-if="canAudit" size="small" type="primary" :loading="gradeRunning" @click="triggerGradeActions">
                按 {{ evalMonth || '当前月' }} 终评执行等级联动
              </el-button>
            </div>
          </template>
          <el-alert type="warning" :closable="false" style="margin-bottom:12px"
                    title="B 级云仓自动下发 15 天整改单并冻结派新客；C 级云仓自动生成换仓计划，由运营指定 S/A 级迁入新仓下达换仓工单，到期办理合同分仓切换（主合同不重签）。" />
          <h4 style="margin:8px 0">一、B 级 15 天整改单（{{ rectifications.length }} 笔）</h4>
          <el-table :data="rectifications" v-loading="gradeLoading" border stripe size="small" empty-text="暂无待处理 B 级整改单" style="margin-bottom:16px">
            <el-table-column prop="id" label="整改单ID" width="90" />
            <el-table-column label="云仓" min-width="150">
              <template #default="{ row }">{{ row.warehouseName || `云仓 #${row.warehouseId}` }}</template>
            </el-table-column>
            <el-table-column prop="evalMonth" label="评定月" width="95" />
            <el-table-column prop="totalScore" label="触发服务分" width="100" align="right" />
            <el-table-column prop="deadlineDate" label="15天整改截止" width="125" />
            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 'RESTORED' ? 'success' : 'warning'">
                  {{ row.status === 'RESTORED' ? '复测达标已恢复' : '整改中' }}
                </el-tag>
              </template>
            </el-table-column>
          </el-table>

          <h4 style="margin:8px 0">二、C 级待指定迁入新仓的换仓计划（{{ relocationPlans.length }} 笔）</h4>
          <el-table :data="relocationPlans" v-loading="gradeLoading" border stripe size="small" empty-text="暂无待处理 C 级换仓计划" style="margin-bottom:16px">
            <el-table-column prop="id" label="计划ID" width="85" />
            <el-table-column label="原C级云仓" min-width="140">
              <template #default="{ row }">{{ row.warehouseName || `云仓 #${row.warehouseId}` }}</template>
            </el-table-column>
            <el-table-column label="受影响客户" min-width="140">
              <template #default="{ row }">{{ row.customerName || `客户 #${row.customerId}` }}</template>
            </el-table-column>
            <el-table-column prop="evalMonth" label="评定月" width="95" />
            <el-table-column prop="planCutoverDate" label="计划切仓日" width="120" />
            <el-table-column label="状态" width="120">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 'ISSUED' ? 'success' : 'danger'">
                  {{ row.status === 'ISSUED' ? `已下达 #${row.relocationOrderId || ''}` : '待指定新仓' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="145" fixed="right">
              <template #default="{ row }">
                <el-button v-if="canAudit && row.status !== 'ISSUED'" link type="primary" size="small" @click="openIssuePlan(row)">
                  指定新仓并下达
                </el-button>
                <span v-else style="color:#94a3b8;font-size:12px">已下达</span>
              </template>
            </el-table-column>
          </el-table>

          <h4 style="margin:8px 0">三、已到期换仓工单 · 待办理合同分仓切换（{{ pendingSwitches.length }} 笔）</h4>
          <el-table :data="pendingSwitches" v-loading="gradeLoading" border stripe size="small" empty-text="暂无待切换分仓">
            <el-table-column prop="relocationId" label="工单ID" width="85" />
            <el-table-column prop="relocNo" label="工单号" width="150" />
            <el-table-column label="客户" min-width="130">
              <template #default="{ row }">{{ row.customerName || `客户 #${row.customerId}` }}</template>
            </el-table-column>
            <el-table-column prop="contractId" label="合同ID" width="85" />
            <el-table-column prop="fromWarehouseId" label="迁出原仓" width="95" />
            <el-table-column prop="toWarehouseId" label="迁入新仓" width="95" />
          </el-table>
        </el-card>

        <el-dialog v-model="issueDlg.visible" title="指定迁入新仓并下达换仓工单" width="460px">
          <el-form label-width="100px" size="small">
            <el-form-item label="迁出原仓">{{ issueDlg.plan?.warehouseName || `云仓 #${issueDlg.plan?.warehouseId}` }}</el-form-item>
            <el-form-item label="可选S/A新仓" required>
              <el-select v-model="issueDlg.toWarehouseId" filterable style="width:100%" placeholder="选择已过四关且S/A级云仓">
                <el-option v-for="w in issueDlg.targets" :key="w.warehouseId" :label="`#${w.warehouseId} ${w.warehouseName}（${w.tierGrade}级）`" :value="w.warehouseId" />
              </el-select>
            </el-form-item>
          </el-form>
          <template #footer>
            <el-button @click="issueDlg.visible = false">取消</el-button>
            <el-button type="primary" :loading="issueDlg.busy" @click="confirmIssuePlan">确认下达换仓工单</el-button>
          </template>
        </el-dialog>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup>
import { computed, getCurrentInstance, onMounted, reactive, ref } from 'vue'
import { useProjectStore } from '@/stores/project'
import { marketingV3Api } from '@/api/marketingV3'
import { hasPermission } from '@/utils/permission'

defineOptions({ name: 'WarehouseScoreEval' })

const { proxy } = getCurrentInstance()
const projectStore = useProjectStore()
const canAudit = computed(() => hasPermission('crm:marketing:warehouse:audit'))

const activeTab = ref('score')
const evalMonth = ref('')
const loading = ref(false)
const running = ref(false)
const saving = ref(false)
const rows = ref([])
const gradeLoading = ref(false)
const gradeRunning = ref(false)
const rectifications = ref([])
const relocationPlans = ref([])
const pendingSwitches = ref([])
const issueDlg = reactive({ visible: false, busy: false, plan: null, toWarehouseId: null, targets: [] })

function onTabChange(name) {
  if (name === 'gradeActions') loadGradeActions()
}
async function loadGradeActions() {
  gradeLoading.value = true
  try {
    const [board, switches] = await Promise.allSettled([
      marketingV3Api.gradeActionBoard(projectStore.currentProjectId),
      marketingV3Api.pendingContractSwitches(projectStore.currentProjectId)
    ])
    const b = board.status === 'fulfilled' ? (board.value?.data || board.value || {}) : {}
    rectifications.value = b.rectifications || []
    relocationPlans.value = b.relocationPlans || []
    pendingSwitches.value = switches.status === 'fulfilled' ? (switches.value?.data || switches.value || []) : []
  } finally {
    gradeLoading.value = false
  }
}
async function triggerGradeActions() {
  if (!evalMonth.value) return proxy.$message.warning('请先在服务分评定页签选择评定月份')
  gradeRunning.value = true
  try {
    await marketingV3Api.runGradeActions(evalMonth.value)
    proxy.$message.success('已执行云仓等级联动')
    await loadGradeActions()
  } finally {
    gradeRunning.value = false
  }
}
async function openIssuePlan(plan) {
  issueDlg.plan = plan
  issueDlg.toWarehouseId = null
  issueDlg.targets = (await marketingV3Api.gradeActionTargets(plan.warehouseId, projectStore.currentProjectId)) || []
  issueDlg.visible = true
}
async function confirmIssuePlan() {
  if (!issueDlg.toWarehouseId) return proxy.$message.warning('请选择迁入新仓')
  issueDlg.busy = true
  try {
    await marketingV3Api.issueRelocationPlan(issueDlg.plan.id, issueDlg.toWarehouseId)
    proxy.$message.success('已下达换仓工单')
    issueDlg.visible = false
    await loadGradeActions()
  } finally {
    issueDlg.busy = false
  }
}
const inputVisible = ref(false)
const form = reactive({
  warehouseId: null, timely24hRate: null, erpOnlineRate: null, outageOver6hCnt: null,
  p0Reply2hRate: null, validComplaintCnt: null, evidenceUrl: '', note: ''
})

const STAGES = { INITIAL: '初评', FINAL: '终评', MANUAL: '手工' }
const stageLabel = value => STAGES[value] || value || '未评定'

async function load() {
  if (!projectStore.currentProjectId) {
    proxy.$message.warning('请先选择园区')
    return
  }
  loading.value = true
  try {
    rows.value = await marketingV3Api.warehouseScoreBoard(projectStore.currentProjectId, evalMonth.value) || []
  } catch (error) {
    rows.value = []
  } finally {
    loading.value = false
  }
}

function openInput(row) {
  Object.assign(form, {
    warehouseId: row.warehouseId, timely24hRate: null, erpOnlineRate: null, outageOver6hCnt: null,
    p0Reply2hRate: null, validComplaintCnt: null, evidenceUrl: '', note: ''
  })
  inputVisible.value = true
}

async function saveInput() {
  saving.value = true
  try {
    await marketingV3Api.saveWarehouseScoreInput({ projectId: projectStore.currentProjectId, evalMonth: evalMonth.value, ...form })
    proxy.$message.success('评定依据已保存')
    inputVisible.value = false
    await load()
  } catch (error) {
    /* 请求层已提示 */
  } finally {
    saving.value = false
  }
}

async function evaluate(stage) {
  running.value = true
  try {
    const outcome = await marketingV3Api.evaluateWarehouseScores({
      projectId: projectStore.currentProjectId, evalMonth: evalMonth.value, stage
    }) || {}
    const pending = (outcome.pending || []).length
    proxy.$message.success(`已评定 ${outcome.evaluated || 0} 仓，保持终评 ${outcome.keptFinal || 0} 仓，待处理 ${pending} 仓`)
    await load()
  } catch (error) {
    /* 请求层已提示 */
  } finally {
    running.value = false
  }
}

onMounted(() => {
  const now = new Date()
  now.setDate(1)
  now.setMonth(now.getMonth() - 1)
  evalMonth.value = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
})
</script>

<style scoped>
.toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
</style>
