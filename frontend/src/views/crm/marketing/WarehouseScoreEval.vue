<template>
  <div class="warehouse-score-eval">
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

const evalMonth = ref('')
const loading = ref(false)
const running = ref(false)
const saving = ref(false)
const rows = ref([])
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
