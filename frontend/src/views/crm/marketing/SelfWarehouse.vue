<template>
  <div class="self-warehouse">
    <el-card shadow="never">
      <template #header>
        <div class="toolbar">
          <span>云仓自拓自接登记与剔除记录</span>
          <el-button v-if="canEdit" type="primary" plain @click="openForm()">登记自拓自接</el-button>
        </div>
      </template>
      <el-alert type="info" :closable="false"
        title="自拓自接指合同开发商自有或自行承接的仓。登记后该仓新发生的日结只保留客户经理与云仓的份额，外部团队池、孵化池与归口津贴不再发放，其余归平台。登记只影响之后的日结，不回写此前流水。" />
      <el-table v-loading="loading" :data="flags" empty-text="还没有登记自拓自接的分仓">
        <el-table-column prop="contractId" label="主合同" width="110" />
        <el-table-column prop="warehouseId" label="分仓" width="100" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.selfWarehouse ? 'warning' : 'info'" size="small">{{ row.selfWarehouse ? '已登记' : '已撤销' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reason" label="依据说明" min-width="220" />
        <el-table-column prop="operator" label="操作人" width="120" />
        <el-table-column prop="at" label="操作时间" width="165" />
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button v-if="canEdit && row.selfWarehouse" link type="danger" @click="openForm(row)">撤销</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never" class="statement">
      <template #header>
        <div class="toolbar">
          <span>按月剔除记录</span>
          <el-date-picker v-model="month" type="month" value-format="YYYY-MM" :clearable="false" style="width: 150px" />
          <el-button :loading="statementLoading" @click="loadStatement">查询</el-button>
        </div>
      </template>
      <template v-if="statement">
        <el-descriptions :column="4" border size="small" class="statement-total">
          <el-descriptions-item label="结算月">{{ statement.month }}</el-descriptions-item>
          <el-descriptions-item label="出库票数">{{ statement.rawTickets }}</el-descriptions-item>
          <el-descriptions-item label="池一剔除">{{ statement.zeroedPool1 }}</el-descriptions-item>
          <el-descriptions-item label="池二剔除">{{ statement.zeroedPool2 }}</el-descriptions-item>
        </el-descriptions>
        <el-table :data="statement.lines || []" empty-text="该月没有剔除记录">
          <el-table-column prop="contractId" label="主合同" width="110" />
          <el-table-column prop="warehouseId" label="分仓" width="100" />
          <el-table-column prop="shipDays" label="出库日数" width="100" />
          <el-table-column prop="rawTickets" label="票数" width="110" />
          <el-table-column prop="zeroedPool1" label="池一剔除" min-width="120" />
          <el-table-column prop="zeroedPool2" label="池二剔除" min-width="120" />
        </el-table>
        <el-alert v-if="statement.pendingManualReview" type="warning" :closable="false"
          :title="`有 ${statement.pendingManualReview} 个出库日的痕迹不一致或无法解析，未计入合计，须人工核对`" />
      </template>
    </el-card>

    <el-dialog v-model="formVisible" :title="form.selfWarehouse ? '登记自拓自接' : '撤销自拓自接'" width="520px">
      <el-form label-position="top">
        <el-form-item label="主合同" required><el-input-number v-model="form.contractId" :min="1" :controls="false" :disabled="form.selfWarehouse === false" /></el-form-item>
        <el-form-item label="分仓" required><el-input-number v-model="form.warehouseId" :min="1" :controls="false" /></el-form-item>
        <el-form-item :label="form.selfWarehouse ? '登记依据说明' : '撤销原因'" required>
          <el-input v-model.trim="form.reason" type="textarea" maxlength="255" placeholder="例如：开发商自有仓证明、运营核验记录" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, getCurrentInstance, onMounted, reactive, ref } from 'vue'
import { marketingV3Api } from '@/api/marketingV3'
import { hasPermission } from '@/utils/permission'

defineOptions({ name: 'SelfWarehouse' })

const { proxy } = getCurrentInstance()
const canEdit = computed(() => hasPermission('crm:marketing:contract:edit'))

const loading = ref(false)
const saving = ref(false)
const flags = ref([])
const month = ref('')
const statementLoading = ref(false)
const statement = ref(null)
const formVisible = ref(false)
const form = reactive({ contractId: null, warehouseId: null, selfWarehouse: true, reason: '' })

async function loadFlags() {
  loading.value = true
  try {
    flags.value = await marketingV3Api.selfWarehouseFlags() || []
  } catch (error) {
    flags.value = []
  } finally {
    loading.value = false
  }
}

function openForm(row) {
  Object.assign(form, {
    contractId: row ? row.contractId : null, warehouseId: row ? row.warehouseId : null,
    selfWarehouse: !row, reason: ''
  })
  formVisible.value = true
}

async function save() {
  saving.value = true
  try {
    await marketingV3Api.markSelfWarehouse({ ...form })
    proxy.$message.success(form.selfWarehouse ? '已登记自拓自接' : '已撤销自拓自接')
    formVisible.value = false
    await loadFlags()
  } catch (error) {
    /* 请求层已提示 */
  } finally {
    saving.value = false
  }
}

async function loadStatement() {
  statementLoading.value = true
  try {
    statement.value = await marketingV3Api.selfWarehouseStatement(month.value)
  } catch (error) {
    statement.value = null
  } finally {
    statementLoading.value = false
  }
}

onMounted(async () => {
  const now = new Date()
  now.setDate(1)
  now.setMonth(now.getMonth() - 1)
  month.value = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
  await loadFlags()
})
</script>

<style scoped>
.toolbar { display: flex; align-items: center; gap: 12px; }
.statement { margin-top: 16px; }
.statement-total { margin-bottom: 12px; }
</style>
