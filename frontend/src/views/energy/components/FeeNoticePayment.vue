<template>
  <el-dialog :model-value="modelValue" title="缴费资料与状态" width="680px" destroy-on-close
             :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy"
             :before-close="beforeClose" @update:model-value="changeVisible">
    <el-descriptions :column="1" border class="notice-info">
      <el-descriptions-item label="通知单">{{ notice?.noticeNo || '-' }}</el-descriptions-item>
      <el-descriptions-item label="租户/公司">{{ notice?.tenantName || '-' }}</el-descriptions-item>
      <el-descriptions-item label="厂房/单元">{{ notice?.unitName || '-' }}</el-descriptions-item>
      <el-descriptions-item label="本期应收合计">
        <strong>¥{{ notice?.totalDue != null ? Number(notice.totalDue).toFixed(2) : '-' }}</strong>
      </el-descriptions-item>
    </el-descriptions>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="payment-error" />
    <div v-loading="loading" class="payment-files">
      <div class="files-heading">
        <strong>缴费资料</strong>
        <el-upload multiple :show-file-list="false" :http-request="upload" :before-upload="beforeUpload"
                   :disabled="loading || loadFailed || saving || removingId !== null || !notice?.id">
          <el-button type="primary" plain :loading="pendingUploads > 0" :disabled="loading || loadFailed || saving || removingId !== null">上传资料</el-button>
        </el-upload>
      </div>
      <p class="payment-tip">支持图片、PDF、Office、压缩包等，每份不超过 100MB。资料上传后即保存，可多次补充。</p>
      <el-button v-if="loadFailed" @click="loadFiles()">重新加载资料</el-button>
      <ul v-else-if="files.length" class="file-list">
        <li v-for="file in files" :key="file.id">
          <span class="file-name" :title="file.originalName">{{ file.originalName }}</span>
          <span class="file-size">{{ fileSize(file.fileSize) }}</span>
          <el-button link type="primary" @click="preview(file)">预览</el-button>
          <el-button link type="primary" @click="download(file)">下载</el-button>
          <el-button link type="danger" :disabled="busy" @click="remove(file)">删除</el-button>
        </li>
      </ul>
      <p v-else-if="!loading" class="payment-tip">暂无缴费资料</p>
    </div>
    <el-form label-width="90px" class="payment-state">
      <el-form-item label="缴费状态">
        <el-radio-group v-model="paymentStatus" :disabled="saving || loading || loadFailed">
          <el-radio :value="0">未缴费</el-radio>
          <el-radio :value="2">部分缴费</el-radio>
          <el-radio :value="1">已缴费</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="实收金额">
        <div class="received-row">
          <el-input-number
            v-model="receivedAmount"
            :min="0"
            :precision="2"
            :controls="false"
            placeholder="多笔回执金额将自动叠加，也可手动填写"
            :disabled="saving || loading || loadFailed"
            style="width: 195px"
            @change="onReceivedChange"
          />
          <span class="payment-tip">元</span>
          <el-button
            v-if="parsedReceiptSum > 0"
            size="small"
            type="primary"
            plain
            :disabled="saving || loading || loadFailed"
            @click="applyParsedSum"
          >按回执合计 ¥{{ parsedReceiptSum.toFixed(2) }}</el-button>
        </div>
        <div class="add-split-row">
          <el-input-number
            v-model="splitDelta"
            :min="0"
            :precision="2"
            :controls="false"
            size="small"
            placeholder="输入本次分笔金额"
            :disabled="saving || loading || loadFailed"
            style="width: 150px"
          />
          <el-button
            size="small"
            type="success"
            plain
            :disabled="saving || loading || loadFailed || !(Number(splitDelta) > 0)"
            @click="addSplitAmount"
          >+ 叠加一笔实收</el-button>
          <span class="payment-tip">应付与实收不一致时将自动标记「部分缴费」</span>
        </div>
        <div v-if="excessAmount >= 0.01 && carryoverDelta > 0" class="carryover-tip-box">
          <div class="co-tip-text">
            检测到实收超出本账单应收 <strong>¥{{ excessAmount.toFixed(2) }}</strong>：可一键将超出部分自动顺延抵扣后续月份（下月未出账则自动转入预收结余池），并将回执按区分名称自动传至下月。
          </div>
          <el-button
            size="small"
            type="warning"
            :loading="carryoverLoading"
            :disabled="busy"
            @click="runCarryoverFromDialog"
          >预览并跨月自动顺延</el-button>
        </div>
      </el-form-item>
    </el-form>
    <p class="payment-tip">此处记录缴费资料、实收金额和状态；已付金额、前期欠费及本期应收合计保持原账单金额。</p>
    <template #footer>
      <el-button :disabled="busy" @click="changeVisible(false)">关闭</el-button>
      <el-button type="primary" :loading="saving" :disabled="busy || loadFailed || !notice?.id" @click="save">保存状态</el-button>
    </template>
  </el-dialog>
  <FilePreviewDialog v-model="previewState.visible" :file="previewState.file" />
</template>
<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as energyApi from '@/api/energy'
import { fileApi } from '@/api/file'
import { startFileDownload } from '@/utils/fileDownload'
import { renameUploadFile } from '../feePeriod'
import FilePreviewDialog from './FilePreviewDialog.vue'

const { feePeriodApi } = energyApi
const optionalExport = (key) => {
  try { return Object.keys(energyApi).includes(key) ? energyApi[key] : null } catch { return null }
}

const props = defineProps({ modelValue: Boolean, notice: { type: Object, default: null } })
const emit = defineEmits(['update:modelValue', 'saved'])
const files = ref([])
const paymentStatus = ref(0)
const receivedAmount = ref(null)
const splitDelta = ref(null)
const receivedDirty = ref(false)
const previewState = reactive({ visible: false, file: null })
const loading = ref(false)
const loadFailed = ref(false)
const pendingUploads = ref(0)
const removingId = ref(null)
const saving = ref(false)
const carryoverLoading = ref(false)
const error = ref('')
const busy = computed(() => loading.value || saving.value || carryoverLoading.value || pendingUploads.value > 0 || removingId.value !== null)
const excessAmount = computed(() => {
  const rec = Number(receivedAmount.value || 0)
  const due = Number(props.notice?.totalDue || 0)
  if (!(rec > 0) || !(due >= 0)) return 0
  return Math.max(0, Math.round((rec - due) * 100) / 100)
})
const carryoverDelta = computed(() => {
  const rec = Number(receivedAmount.value || 0)
  const prev = Number(props.notice?.receivedAmount || 0)
  return Math.max(0, Math.round((rec - prev) * 100) / 100)
})
const BIZ_TYPE = 'fee_notice_payment'
let generation = 0
const active = (value) => value === generation && props.modelValue

function parseReceiptAmountFromName(name) {
  if (!name) return null
  const m = String(name).match(/回执[_\-\s]*(\d+(?:\.\d{1,2})?)/)
  if (!m) return null
  const val = Number(m[1])
  return Number.isFinite(val) && val > 0 ? val : null
}

const parsedReceiptSum = computed(() => {
  const nums = (files.value || []).map((f) => parseReceiptAmountFromName(f?.originalName)).filter((n) => n != null)
  if (nums.length < 2) return 0
  return Math.round(nums.reduce((a, b) => a + b, 0) * 100) / 100
})

function resolveStatusByAmount(val, fallback) {
  if (val == null || val === '') return fallback
  const n = Number(val)
  if (!Number.isFinite(n) || n <= 0) return 0
  const due = props.notice?.totalDue != null ? Number(props.notice.totalDue) : null
  if (due != null && (due - n) >= 0.01) return 2
  return 1
}

function onReceivedChange() {
  receivedDirty.value = true
  paymentStatus.value = resolveStatusByAmount(receivedAmount.value, paymentStatus.value)
}

function addSplitAmount() {
  const delta = Number(splitDelta.value)
  if (!Number.isFinite(delta) || delta <= 0) return
  const base = Number(receivedAmount.value || 0)
  receivedAmount.value = Math.round((base + delta) * 100) / 100
  splitDelta.value = null
  onReceivedChange()
}

function applyParsedSum() {
  if (!(parsedReceiptSum.value > 0)) return
  receivedAmount.value = parsedReceiptSum.value
  onReceivedChange()
}

watch(() => [props.modelValue, props.notice?.id], () => {
  generation++
  files.value = []
  const rawSt = Number(props.notice?.paymentStatus)
  const initSt = rawSt === 1 ? 1 : (rawSt === 2 ? 2 : 0)
  receivedAmount.value = props.notice?.receivedAmount != null ? Number(props.notice.receivedAmount) : null
  paymentStatus.value = receivedAmount.value != null
    ? resolveStatusByAmount(receivedAmount.value, initSt)
    : initSt
  splitDelta.value = null
  receivedDirty.value = false
  error.value = ''
  loading.value = loadFailed.value = saving.value = false
  pendingUploads.value = 0
  removingId.value = null
  if (props.modelValue && props.notice?.id) loadFiles()
}, { immediate: true })
onBeforeUnmount(() => { generation++ })

async function loadFiles() {
  const current = generation
  const id = props.notice?.id
  if (!active(current) || !id || loading.value) return
  loading.value = true
  loadFailed.value = false
  error.value = ''
  try {
    const result = await fileApi.list(BIZ_TYPE, id)
    if (active(current)) files.value = result || []
  } catch (cause) {
    if (active(current)) {
      loadFailed.value = true
      error.value = cause?.message || '缴费资料加载失败，请重新加载'
    }
  } finally {
    if (active(current)) loading.value = false
  }
}
function beforeUpload(file) {
  if (!props.notice?.id || loading.value || loadFailed.value || saving.value || removingId.value !== null) return false
  if (file.size > 100 * 1024 * 1024) {
    ElMessage.error('文件不能超过 100MB')
    return false
  }
  return true
}
async function upload({ file }) {
  const current = generation
  const id = props.notice?.id
  if (!active(current) || !id || !beforeUpload(file)) throw new Error('当前无法上传资料')
  pendingUploads.value++
  error.value = ''
  try {
    let detectedAmt = null
    const aiApi = optionalExport('noticeAiApi')
    if (aiApi && typeof aiApi.inspectReceipt === 'function' && /\.(jpg|jpeg|png|webp|bmp|pdf|ofd)$/i.test(file?.name || '')) {
      try {
        const inspectFd = new FormData()
        inspectFd.append('file', file)
        inspectFd.append('mode', 'utility')
        inspectFd.append('noticeId', String(id))
        const info = await aiApi.inspectReceipt(inspectFd)
        if (active(current) && info?.amount != null && Number(info.amount) > 0) {
          detectedAmt = Number(info.amount)
          if (receivedAmount.value == null || Number(receivedAmount.value) === 0) {
            receivedAmount.value = detectedAmt
            onReceivedChange()
            ElMessage.success(`已自动从回执识别实收金额 ¥${detectedAmt.toFixed(2)}`)
          } else if (files.value.length > 0 && Math.abs(Number(receivedAmount.value) - detectedAmt) >= 0.01) {
            receivedAmount.value = Math.round((Number(receivedAmount.value) + detectedAmt) * 100) / 100
            onReceivedChange()
            ElMessage.success(`已识别本张回执 ¥${detectedAmt.toFixed(2)}，实收自动叠加为 ¥${receivedAmount.value.toFixed(2)}`)
          }
        }
      } catch {
        // 识别失败不阻断正常附件上传
      }
    }
    if (!active(current)) return null
    const uploadFile = props.notice?.period
      ? renameUploadFile(file, {
          period: props.notice.period,
          tenantName: props.notice.tenantName,
          categoryLabel: '水电垃圾费',
          docLabel: '回执',
          amount: detectedAmt ?? receivedAmount.value ?? props.notice.receivedAmount ?? props.notice.totalDue
        })
      : file
    const data = new FormData()
    data.append('file', uploadFile)
    data.append('bizType', BIZ_TYPE)
    data.append('bizId', id)
    const saved = await fileApi.upload(data, { timeout: 10 * 60 * 1000 })
    if (active(current)) {
      files.value = [...files.value.filter(item => String(item.id) !== String(saved.id)), saved]
    }
    return saved
  } catch (cause) {
    if (active(current)) error.value = cause?.message || '缴费资料上传失败，请重试'
    throw cause
  } finally {
    if (active(current)) pendingUploads.value--
  }
}
async function remove(file) {
  if (busy.value) return
  const current = generation
  removingId.value = file.id
  try {
    await ElMessageBox.confirm(`确定删除「${file.originalName}」？`, '删除缴费资料', { type: 'warning' })
    if (!active(current)) return
    await fileApi.remove(file.id)
    if (active(current)) {
      files.value = files.value.filter(item => String(item.id) !== String(file.id))
      const summaryApi = optionalExport('paymentSummaryApi')
      if (summaryApi && typeof summaryApi.noticeState === 'function' && props.notice?.id) {
        try {
          const st = await summaryApi.noticeState('utility', props.notice.id)
          if (active(current) && st) {
            receivedAmount.value = st.receivedAmount != null ? Number(st.receivedAmount) : null
            paymentStatus.value = Number(st.paymentStatus ?? 0)
            receivedDirty.value = false
            emit('saved', { id: props.notice.id, paymentStatus: paymentStatus.value, receivedAmount: st.receivedAmount })
          }
        } catch {
          // 忽略状态刷新异常
        }
      }
    }
  } catch (cause) {
    if (active(current) && cause !== 'cancel' && cause !== 'close') error.value = cause?.message || '资料删除失败，请重试'
  } finally {
    if (active(current)) removingId.value = null
  }
}
function preview(file) {
  previewState.file = file
  previewState.visible = true
}
async function download(file) {
  try { await startFileDownload(file.id, file.originalName) }
  catch (cause) { ElMessage.error(cause?.message || '资料下载失败') }
}
async function runCarryoverFromDialog() {
  if (!props.notice?.id || !(carryoverDelta.value > 0)) return
  const summaryApi = optionalExport('paymentSummaryApi')
  if (!summaryApi || typeof summaryApi.previewCarryover !== 'function' || typeof summaryApi.executeCarryover !== 'function') {
    error.value = '跨月顺延接口暂不可用，请刷新页面后重试'
    return
  }
  error.value = ''
  carryoverLoading.value = true
  try {
    const latestFile = files.value?.length ? files.value[files.value.length - 1] : null
    const preview = await summaryApi.previewCarryover({
      mode: 'utility',
      noticeId: props.notice.id,
      payAmount: carryoverDelta.value,
      fileName: latestFile?.originalName || 'receipt.pdf'
    })
    const lines = (preview?.allocations || []).map(
      (s) => `• ${s.period} 核销 ¥${Number(s.applyAmount).toFixed(2)}（${s.afterStatusLabel}）`
    )
    if (Number(preview?.excessToCredit || 0) > 0) {
      lines.push(`• 剩余 ¥${Number(preview.excessToCredit).toFixed(2)} 自动转入「预收结余池」（下月出账自动抵扣）`)
    }
    await ElMessageBox.confirm(
      `本次新增实收 ¥${carryoverDelta.value.toFixed(2)} 将按以下方案自动顺延核销，并按区分名称挂载回执：\n${lines.join('\n')}`,
      '确认跨月自动顺延',
      { type: 'warning', confirmButtonText: '确认顺延核销', cancelButtonText: '取消' }
    )
    const fd = new FormData()
    fd.append('mode', 'utility')
    fd.append('noticeId', String(props.notice.id))
    fd.append('payAmount', String(carryoverDelta.value))
    if (latestFile?.id) fd.append('existingFileId', String(latestFile.id))
    const res = await summaryApi.executeCarryover(fd)
    const originStep = (res?.applied || []).find((a) => String(a.noticeId) === String(props.notice.id))
    emit('saved', {
      id: props.notice.id,
      paymentStatus: originStep?.afterStatus ?? 1,
      receivedAmount: originStep?.afterReceived ?? props.notice.totalDue
    })
    ElMessage.success(res?.summaryText || '跨月自动顺延核销完成')
    emit('update:modelValue', false)
  } catch (cause) {
    if (cause !== 'cancel' && cause !== 'close') {
      error.value = cause?.message || '跨月顺延核销失败'
    }
  } finally {
    carryoverLoading.value = false
  }
}

async function save() {
  if (busy.value || loadFailed.value || !props.notice?.id) return
  if (receivedDirty.value && excessAmount.value >= 0.01 && carryoverDelta.value > 0) {
    await runCarryoverFromDialog()
    return
  }
  const current = generation
  const id = props.notice.id
  saving.value = true
  error.value = ''
  try {
    const payload = receivedDirty.value
      ? { paymentStatus: paymentStatus.value, receivedAmount: receivedAmount.value, updateReceivedAmount: true }
      : { paymentStatus: paymentStatus.value }
    const saved = await feePeriodApi.updateNoticePayment(id, payload)
    if (!active(current)) return
    const rawSavedSt = Number(saved.paymentStatus)
    const savedEvent = { id, paymentStatus: rawSavedSt === 1 ? 1 : (rawSavedSt === 2 ? 2 : 0) }
    if (receivedDirty.value || saved.receivedAmount !== undefined) {
      savedEvent.receivedAmount = saved.receivedAmount ?? (receivedDirty.value ? receivedAmount.value : undefined)
    }
    emit('saved', savedEvent)
    ElMessage.success('缴费状态已保存')
    emit('update:modelValue', false)
  } catch (cause) {
    if (active(current)) error.value = cause?.message || '缴费状态保存失败，请重试'
  } finally {
    if (active(current)) saving.value = false
  }
}
function changeVisible(visible) {
  if (!visible && busy.value) return
  emit('update:modelValue', visible)
}
function beforeClose(done) {
  if (!busy.value) done()
}
function fileSize(bytes) {
  if (!bytes) return ''
  return bytes >= 1024 * 1024 ? `${(bytes / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`
}
</script>
<style scoped>
.notice-info { margin-bottom: 16px; }
.payment-error { margin-bottom: 12px; }
.payment-files { min-height: 90px; }
.files-heading { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.payment-tip { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
.file-list { list-style: none; padding: 0; margin: 10px 0; }
.file-list li { display: flex; align-items: center; gap: 8px; padding: 8px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.file-name { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.file-size { white-space: nowrap; font-size: 12px; color: var(--el-text-color-secondary); }
.payment-state { margin-top: 20px; }
.received-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.add-split-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 6px; }
.carryover-tip-box { margin-top: 10px; padding: 10px 12px; background: #fffbeb; border: 1px solid #fcd34d; border-radius: 8px; display: flex; flex-direction: column; gap: 8px; align-items: flex-start; }
.co-tip-text { font-size: 12.5px; color: #92400e; line-height: 1.5; }
</style>
