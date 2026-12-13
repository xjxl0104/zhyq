<template>
  <el-drawer v-model="visible" title="双池退款核账" size="min(780px, 100vw)" @open="load">
    <el-alert v-if="!reviewEnabled" title="财务切换前可查看退款及原流水" type="info" :closable="false" />
    <el-table v-loading="loading" :data="rows" empty-text="暂无退款待核账">
      <el-table-column prop="orderNo" label="出库单号" min-width="140" />
      <el-table-column prop="contractId" label="合同" width="100" />
      <el-table-column prop="warehouseId" label="仓" width="100" />
      <el-table-column prop="shippedAt" label="出库时间" min-width="155" />
      <el-table-column label="操作" width="100">
        <template #default="{ row }">
          <el-button link :disabled="detailLoading || saving" @click="inspect(row)">原流水</el-button>
        </template>
      </el-table-column>
    </el-table>
    <template v-if="selected">
      <h4>出库单 {{ selected.orderNo }}</h4>
      <el-table v-loading="detailLoading" :data="sources" empty-text="暂无可冲红流水">
        <el-table-column prop="payeeRole" label="收款角色" min-width="125" />
        <el-table-column prop="payeeId" label="收款人" width="110" />
        <el-table-column prop="poolType" label="分账类型" min-width="120" />
        <el-table-column prop="available" label="剩余可冲（元）" width="130" />
        <el-table-column v-if="reviewEnabled" label="本次冲红（元）" width="148">
          <template #default="{ row }">
            <el-input v-model.trim="row.amount" inputmode="decimal" :disabled="saving" />
          </template>
        </el-table-column>
      </el-table>
      <el-form v-if="reviewEnabled" label-position="top" class="finance-review">
        <el-form-item label="财务凭证号" required>
          <el-input v-model.trim="financeReference" maxlength="64" />
        </el-form-item>
        <el-form-item label="核准说明" required>
          <el-input v-model.trim="reason" type="textarea" maxlength="500" />
        </el-form-item>
        <el-button type="primary" :loading="saving" :disabled="detailLoading" @click="submit">确认冲红</el-button>
      </el-form>
    </template>
  </el-drawer>
</template>

<script setup>
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { marketingV3Api } from '@/api/marketingV3'

const visible = defineModel({ type: Boolean })
const props = defineProps({ projectId: [Number, String] })
const rows = ref([])
const sources = ref([])
const selected = ref(null)
const reviewEnabled = ref(false)
const loading = ref(false)
const detailLoading = ref(false)
const saving = ref(false)
const financeReference = ref('')
const reason = ref('')
let generation = 0

watch(() => props.projectId, () => { if (visible.value) load() })

async function load() {
  const request = ++generation
  const project = props.projectId
  selected.value = null
  rows.value = []
  reviewEnabled.value = false
  loading.value = false
  if (!project) return
  loading.value = true
  try {
    const result = await marketingV3Api.pendingRefunds(project)
    if (request !== generation) return
    rows.value = result.rows
    reviewEnabled.value = result.reviewEnabled === true
  } finally {
    if (request === generation) loading.value = false
  }
}

async function inspect(row) {
  const request = generation
  selected.value = row
  sources.value = []
  financeReference.value = ''
  reason.value = ''
  detailLoading.value = true
  try {
    const detail = await marketingV3Api.refundSources(props.projectId, row.orderId)
    if (request === generation) sources.value = detail.map(item => ({ ...item, amount: '' }))
  } finally {
    detailLoading.value = false
  }
}

async function submit() {
  const order = selected.value
  if (!reviewEnabled.value || !order || saving.value) return
  const allocations = sources.value.filter(row => row.amount).map(({ ledgerId, amount }) => ({ ledgerId, amount }))
  if (!financeReference.value || !reason.value || !allocations.length
      || allocations.some(item => !/^\d+(\.\d{1,2})?$/.test(item.amount) || Number(item.amount) <= 0)) {
    return ElMessage.warning('请填写财务凭证号、核准说明和有效金额，金额精确到分')
  }
  try {
    await ElMessageBox.confirm('将按本次核准明细生成跨月负向流水。请核对原流水和凭证后确认。', '核准退款冲红', { type: 'warning' })
  } catch { return }
  if (selected.value !== order || saving.value) return
  saving.value = true
  try {
    await marketingV3Api.reviewRefund(order.orderId, { financeReference: financeReference.value, reason: reason.value, allocations })
    ElMessage.success('已生成冲红流水')
    await load()
  } finally { saving.value = false }
}
</script>

<style scoped>
.finance-review { margin-top: 16px; }
</style>
