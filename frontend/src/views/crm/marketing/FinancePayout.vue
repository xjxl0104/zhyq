<template>
  <div class="finance-payout">
    <el-card shadow="never">
      <template #header>
        <div class="toolbar">
          <span>外部发放与云仓差额履约款</span>
          <el-date-picker v-model="settleMonth" type="month" value-format="YYYY-MM" :clearable="false" style="width: 150px" />
          <el-button :loading="loading" @click="loadAll">查询</el-button>
        </div>
      </template>
      <el-alert type="info" :closable="false"
        title="外部企业与个人在 25 日生成发放记录，须先登记收款主体；企业须有等额 6% 专票，个人依法预扣劳务个税。云仓差额履约款凭物流专票支付，自动扣除背靠背理赔。" />
      <el-alert v-if="disabled" type="warning" :closable="false"
        title="外部付款或云仓差额履约款尚未启用，只能查看。启用对应开关后才能登记与生成。" />

      <h3>一、外部发放预览</h3>
      <el-table v-loading="loading" :data="bills" empty-text="该结算月没有待发放的外部流水">
        <el-table-column prop="promoterId" label="推广人" width="90" />
        <el-table-column prop="sourceCount" label="流水笔数" width="95" />
        <el-table-column prop="gross" label="正向合计" min-width="110" />
        <el-table-column prop="reversal" label="冲红合计" min-width="110" />
        <el-table-column prop="net" label="净额" min-width="110" />
        <el-table-column prop="blockReason" label="暂不发放的原因" min-width="220" />
      </el-table>
      <div class="actions">
        <el-button :disabled="disabled" @click="openEntity()">登记收款主体</el-button>
        <el-button :disabled="disabled" @click="openInvoice()">收验企业专票</el-button>
        <el-button type="primary" :disabled="disabled || preparing" :loading="preparing" @click="prepareExternal">生成发放记录</el-button>
        <el-button :disabled="disabled" @click="exportTax">导出个税申报明细</el-button>
      </div>

      <h3>二、发放记录</h3>
      <el-table v-loading="loading" :data="payouts" empty-text="该结算月还没有发放记录">
        <el-table-column prop="settleMonth" label="结算月" width="95" />
        <el-table-column prop="promoterId" label="推广人" width="90" />
        <el-table-column label="主体" width="80">
          <template #default="{ row }">{{ entityTypeLabel(row.entityType) }}</template>
        </el-table-column>
        <el-table-column prop="grossAmount" label="正向合计" min-width="110" />
        <el-table-column prop="reversalAmount" label="冲红合计" min-width="110" />
        <el-table-column prop="withholdingTax" label="代扣个税" min-width="100" />
        <el-table-column prop="netTransfer" label="应实付" min-width="110" />
        <el-table-column prop="carryOver" label="结转" min-width="100" />
        <el-table-column prop="bankTransferMemo" label="银行摘要" min-width="180" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">{{ statusLabel(row.status) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="110">
          <template #default="{ row }">
            <el-button v-if="row.status === 'READY_TO_TRANSFER'" link type="primary" :disabled="disabled" @click="openPaid(row)">
              登记付款
            </el-button>
            <span v-else>{{ row.transferVoucher || '' }}</span>
          </template>
        </el-table-column>
      </el-table>

      <h3>三、余额对账</h3>
      <div class="balance">
        <el-input-number v-model="balancePromoterId" :min="1" :controls="false" placeholder="推广人" style="width: 140px" />
        <el-button :disabled="disabled" :loading="balanceLoading" @click="loadBalance">核对</el-button>
        <el-descriptions v-if="balance" :column="4" border size="small" class="balance-grid">
          <el-descriptions-item label="未解冻">{{ balance.unreleased }}</el-descriptions-item>
          <el-descriptions-item label="未并入待发净额">{{ balance.payableUnclaimed }}</el-descriptions-item>
          <el-descriptions-item label="累计结转">{{ balance.carryOver }}</el-descriptions-item>
          <el-descriptions-item label="待发放">{{ balance.readyToTransfer }}</el-descriptions-item>
          <el-descriptions-item label="已发放">{{ balance.paid }}</el-descriptions-item>
          <el-descriptions-item label="代扣个税">{{ balance.withheldTax }}</el-descriptions-item>
          <el-descriptions-item label="台账已解冻合计">{{ balance.ledgerReleased }}</el-descriptions-item>
          <el-descriptions-item label="是否对得上">
            <el-tag :type="balance.balanced ? 'success' : 'danger'">{{ balance.balanced ? '对得上' : '不平，请人工核对' }}</el-tag>
          </el-descriptions-item>
        </el-descriptions>
      </div>

      <h3>四、云仓差额履约款预览</h3>
      <el-table v-loading="loading" :data="warehouseBills" empty-text="该结算月没有可付的履约款">
        <el-table-column prop="warehouseId" label="云仓" width="90" />
        <el-table-column prop="sourceCount" label="流水笔数" width="95" />
        <el-table-column prop="ledgerNet" label="履约款净额" min-width="120" />
        <el-table-column prop="pendingClaims" label="待扣理赔" min-width="110" />
        <el-table-column prop="claimDeduct" label="本次扣除理赔" min-width="120" />
        <el-table-column prop="payable" label="应付金额" min-width="110" />
        <el-table-column prop="invoiced" label="已收验专票" min-width="110" />
        <el-table-column prop="blockReason" label="暂不付款的原因" min-width="220" />
      </el-table>
      <div class="actions">
        <el-button :disabled="disabled" @click="openWarehouseInvoice()">收验物流专票</el-button>
        <el-button type="primary" :disabled="disabled || preparing" :loading="preparing" @click="prepareWarehouse">生成付款记录</el-button>
      </div>
      <el-table v-loading="loading" :data="warehousePayments" empty-text="该结算月还没有履约款付款记录">
        <el-table-column prop="settleMonth" label="结算月" width="95" />
        <el-table-column prop="warehouseId" label="云仓" width="90" />
        <el-table-column prop="payableAmount" label="应付金额" min-width="110" />
        <el-table-column prop="claimDeductAmount" label="扣除理赔" min-width="110" />
        <el-table-column prop="carryOver" label="结转" min-width="100" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">{{ statusLabel(row.status) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="110">
          <template #default="{ row }">
            <el-button v-if="row.status === 'READY_TO_TRANSFER'" link type="primary" :disabled="disabled" @click="openPaid(row, true)">
              登记付款
            </el-button>
            <span v-else>{{ row.transferVoucher || '' }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="entityVisible" title="登记收款主体" width="520px">
      <el-form label-position="top">
        <el-form-item label="推广人" required><el-input-number v-model="entity.promoterId" :min="1" :controls="false" /></el-form-item>
        <el-form-item label="主体类型" required>
          <el-radio-group v-model="entity.entityType">
            <el-radio value="ENTERPRISE">外部企业</el-radio>
            <el-radio value="INDIVIDUAL">外部个人</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="主体名称" required><el-input v-model.trim="entity.entityName" maxlength="128" /></el-form-item>
        <el-form-item v-if="entity.entityType === 'ENTERPRISE'" label="统一社会信用代码" required>
          <el-input v-model.trim="entity.taxNo" maxlength="18" />
        </el-form-item>
        <el-form-item v-else label="身份证号" required><el-input v-model.trim="entity.idCardNo" maxlength="18" /></el-form-item>
        <el-form-item label="主体证明文件" required><el-input v-model.trim="entity.proofFile" maxlength="512" placeholder="营业执照或身份证照片的文件标识" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="entityVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveEntity">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="invoiceVisible" :title="invoice.warehouseMode ? '收验云仓物流专票' : '收验外部企业 6% 专票'" width="560px">
      <el-form label-position="top">
        <el-form-item v-if="invoice.warehouseMode" label="云仓" required>
          <el-input-number v-model="invoice.warehouseId" :min="1" :controls="false" />
        </el-form-item>
        <el-form-item v-else label="推广人" required>
          <el-input-number v-model="invoice.promoterId" :min="1" :controls="false" />
        </el-form-item>
        <el-form-item label="结算月"><el-input v-model="invoice.settleMonth" disabled /></el-form-item>
        <el-form-item label="销方识别号" required><el-input v-model.trim="invoice.sellerTaxNo" maxlength="18" /></el-form-item>
        <el-form-item label="发票代码（全电发票留空）"><el-input v-model.trim="invoice.invoiceCode" maxlength="32" /></el-form-item>
        <el-form-item label="发票号码" required><el-input v-model.trim="invoice.invoiceNo" maxlength="32" /></el-form-item>
        <el-form-item label="价税合计" required><el-input-number v-model="invoice.amount" :min="0.01" :precision="2" :controls="false" /></el-form-item>
        <el-form-item label="征收率" required><el-input-number v-model="invoice.vatRatePct" :min="1" :max="13" :controls="false" /></el-form-item>
        <el-form-item v-if="!invoice.warehouseMode" label="品目" required>
          <el-select v-model="invoice.itemName">
            <el-option v-for="item in INVOICE_ITEMS" :key="item" :label="item" :value="item" />
          </el-select>
        </el-form-item>
        <el-form-item label="开票日期" required><el-date-picker v-model="invoice.invoiceDate" type="date" value-format="YYYY-MM-DD" /></el-form-item>
        <el-form-item label="发票影像文件" required><el-input v-model.trim="invoice.invoiceFile" maxlength="512" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="invoiceVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveInvoice">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="paidVisible" title="登记银行付款凭证" width="480px">
      <el-form label-position="top">
        <el-form-item label="银行付款凭证号" required><el-input v-model.trim="paid.voucher" maxlength="128" /></el-form-item>
        <el-form-item label="银行回单文件"><el-input v-model.trim="paid.file" maxlength="512" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="paidVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="savePaid">确认已付款</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, getCurrentInstance, onMounted, reactive, ref } from 'vue'
import { marketingV3Api } from '@/api/marketingV3'
import { hasPermission } from '@/utils/permission'

defineOptions({ name: 'FinancePayout' })

const { proxy } = getCurrentInstance()
const canPay = computed(() => hasPermission('crm:marketing:settlement:pay'))
const disabled = computed(() => !canPay.value)
const INVOICE_ITEMS = ['*现代服务*商务辅助服务费', '*现代服务*招商推广服务费', '*现代服务*企业管理咨询服务费']

const settleMonth = ref('')
const loading = ref(false)
const saving = ref(false)
const preparing = ref(false)
const bills = ref([])
const payouts = ref([])
const warehouseBills = ref([])
const warehousePayments = ref([])

const balancePromoterId = ref(null)
const balance = ref(null)
const balanceLoading = ref(false)

const entityVisible = ref(false)
const entity = reactive({ promoterId: null, entityType: 'ENTERPRISE', entityName: '', taxNo: '', idCardNo: '', proofFile: '' })

const invoiceVisible = ref(false)
const invoice = reactive({
  warehouseMode: false, warehouseId: null, promoterId: null, settleMonth: '', sellerTaxNo: '', invoiceCode: '',
  invoiceNo: '', amount: null, vatRatePct: 6, itemName: INVOICE_ITEMS[1], invoiceDate: '', invoiceFile: ''
})

const paidVisible = ref(false)
const paid = reactive({ id: null, warehouseMode: false, voucher: '', file: '' })

const ENTITY_TYPES = { ENTERPRISE: '企业', INDIVIDUAL: '个人' }
const STATUSES = {
  READY_TO_TRANSFER: '待发放', PAID: '已发放', PAUSED_NEGATIVE_CARRYOVER: '余额为负暂停'
}
const entityTypeLabel = value => ENTITY_TYPES[value] || value || ''
const statusLabel = value => STATUSES[value] || value
const message = (type, text) => proxy.$message({ type, message: text })
const fail = error => message('error', error?.message || '操作失败')

function previousMonth() {
  const now = new Date()
  now.setDate(1)
  now.setMonth(now.getMonth() - 1)
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
}

async function loadAll() {
  loading.value = true
  try {
    const [billsRes, payoutsRes, warehouseBillsRes, warehousePaymentsRes] = await Promise.all([
      marketingV3Api.externalPayoutPreview(settleMonth.value).catch(() => []),
      marketingV3Api.externalPayouts({ settleMonth: settleMonth.value }).catch(() => []),
      marketingV3Api.warehousePaymentPreview(settleMonth.value).catch(() => []),
      marketingV3Api.warehousePayments({ settleMonth: settleMonth.value }).catch(() => [])
    ])
    bills.value = billsRes || []
    payouts.value = payoutsRes || []
    warehouseBills.value = warehouseBillsRes || []
    warehousePayments.value = warehousePaymentsRes.value || []
  } finally {
    loading.value = false
  }
}

async function run(action, successText) {
  saving.value = true
  try {
    await action()
    message('success', successText)
    await loadAll()
    return true
  } catch (error) {
    fail(error)
    return false
  } finally {
    saving.value = false
  }
}

function openEntity(promoterId = null) {
  Object.assign(entity, { promoterId, entityType: 'ENTERPRISE', entityName: '', taxNo: '', idCardNo: '', proofFile: '' })
  entityVisible.value = true
}

function saveEntity() {
  run(() => marketingV3Api.registerPayeeEntity({
    promoterId: entity.promoterId, entityType: entity.entityType, entityName: entity.entityName,
    taxNo: entity.entityType === 'ENTERPRISE' ? entity.taxNo : null,
    idCardNo: entity.entityType === 'INDIVIDUAL' ? entity.idCardNo : null,
    proofFile: entity.proofFile
  }), '收款主体已登记').then(ok => { if (ok) entityVisible.value = false })
}

function openInvoice(warehouseMode = false, warehouseId = null, promoterId = null) {
  Object.assign(invoice, {
    warehouseMode, warehouseId, promoterId, settleMonth: settleMonth.value, sellerTaxNo: '', invoiceCode: '',
    invoiceNo: '', amount: null, vatRatePct: warehouseMode ? 9 : 6, itemName: INVOICE_ITEMS[1], invoiceDate: '', invoiceFile: ''
  })
  invoiceVisible.value = true
}

function saveInvoice() {
  const payload = {
    settleMonth: invoice.settleMonth, sellerTaxNo: invoice.sellerTaxNo, invoiceCode: invoice.invoiceCode,
    invoiceNo: invoice.invoiceNo, amount: invoice.amount, vatRatePct: invoice.vatRatePct,
    invoiceDate: invoice.invoiceDate, invoiceFile: invoice.invoiceFile
  }
  const action = invoice.warehouseMode
    ? marketingV3Api.registerWarehouseInvoice({ ...payload, warehouseId: invoice.warehouseId })
    : marketingV3Api.registerExternalInvoice({ ...payload, promoterId: invoice.promoterId, itemName: invoice.itemName })
  run(action, '专票已收验').then(ok => { if (ok) invoiceVisible.value = false })
}

async function prepareExternal() {
  preparing.value = true
  try {
    const res = await marketingV3Api.prepareExternalPayout(settleMonth.value)
    const result = res || {}
    message('success', `已生成待发放 ${result.readyToTransfer || 0} 人，暂停结转 ${result.pausedNegativeCarryover || 0} 人，待人工处理 ${result.heldForManualReview || 0} 人`)
    await loadAll()
  } catch (error) {
    fail(error)
  } finally {
    preparing.value = false
  }
}

async function prepareWarehouse() {
  preparing.value = true
  try {
    const res = await marketingV3Api.prepareWarehousePayment(settleMonth.value)
    const result = res || {}
    message('success', `已生成待付款 ${result.readyToTransfer || 0} 仓，暂停结转 ${result.pausedNegativeCarryover || 0} 仓，待人工处理 ${result.heldForManualReview || 0} 仓`)
    await loadAll()
  } catch (error) {
    fail(error)
  } finally {
    preparing.value = false
  }
}

function openPaid(row, warehouseMode = false) {
  Object.assign(paid, { id: row.id, warehouseMode, voucher: '', file: '' })
  paidVisible.value = true
}

function savePaid() {
  const action = paid.warehouseMode
    ? marketingV3Api.confirmWarehousePaymentPaid({ paymentId: paid.id, transferVoucher: paid.voucher, transferFile: paid.file })
    : marketingV3Api.confirmExternalPayoutPaid({ payoutId: paid.id, transferVoucher: paid.voucher, transferFile: paid.file })
  run(action, '已登记付款，台账流水记为已发放').then(ok => { if (ok) paidVisible.value = false })
}

async function loadBalance() {
  balanceLoading.value = true
  try {
    const res = await marketingV3Api.externalBalance(balancePromoterId.value)
    balance.value = res
  } catch (error) {
    fail(error)
  } finally {
    balanceLoading.value = false
  }
}

async function exportTax() {
  try {
    const res = await marketingV3Api.exportTaxDeclaration(settleMonth.value)
    const url = URL.createObjectURL(new Blob([res.data], { type: 'text/csv;charset=utf-8' }))
    const link = document.createElement('a')
    link.href = url
    link.download = `tax-declaration-${settleMonth.value}.csv`
    link.click()
    URL.revokeObjectURL(url)
  } catch (error) {
    fail(error)
  }
}

onMounted(() => {
  settleMonth.value = previousMonth()
})
</script>

<style scoped>
.toolbar { display: flex; align-items: center; gap: 12px; }
h3 { margin: 20px 0 10px; font-size: 15px; }
.actions { margin: 10px 0; display: flex; gap: 8px; flex-wrap: wrap; }
.balance { display: flex; align-items: flex-start; gap: 8px; flex-wrap: wrap; }
.balance-grid { margin-top: 10px; width: 100%; }
</style>
