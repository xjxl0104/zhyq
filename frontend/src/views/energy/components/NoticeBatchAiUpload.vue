<template>
  <div class="ai-box">
    <div class="ai-head">
      <strong>租户缴费回执与发票批量上传（PaddleOCR + DeepSeek 自动识别核准）</strong>
      <span>支持点击或直接拖拽多个文件（JPG / PNG / PDF / OFD）到下方对应区域；核对完全一致将自动归入对应通知单并更新状态，存在差异时将拦截并支持一键手动绑定。</span>
      <el-button
        v-if="notices.length"
        size="small"
        type="warning"
        plain
        :loading="reconciling"
        :disabled="!periodId || busy"
        style="margin-left: auto"
        @click="reconcileExisting"
      >🔍 批量识别已有回执金额并规范改名</el-button>
    </div>

    <div class="ai-grid">
      <!-- 租户缴费回执上传区 -->
      <div
        class="drop-card receipt"
        :class="{ 'is-dragging': draggingType === 'RECEIPT', 'is-disabled': !periodId || busy }"
        @dragenter.prevent="onDragEnter('RECEIPT')"
        @dragover.prevent="onDragEnter('RECEIPT')"
        @dragleave.prevent="onDragLeave($event, 'RECEIPT')"
        @drop.prevent="onDrop($event, 'RECEIPT')"
      >
        <div class="card-top">
          <div class="card-title">
            <el-tag size="small" type="success" effect="dark">回执核准</el-tag>
            <span>租户缴费回执上传</span>
          </div>
          <el-upload
            :show-file-list="false"
            :http-request="(opt) => handleOne('RECEIPT', opt.file)"
            :disabled="!periodId || busy"
            accept=".pdf,.jpg,.jpeg,.png,.webp,.bmp"
            multiple
          >
            <el-button size="small" type="success" plain :loading="uploadingType === 'RECEIPT'">
              <el-icon><Upload /></el-icon>{{ uploadingType === 'RECEIPT' ? '识别核对中...' : '选择回执' }}
            </el-button>
          </el-upload>
        </div>
        <div class="card-desc">
          {{ draggingType === 'RECEIPT'
            ? '松开鼠标即可开始 PaddleOCR + DeepSeek 自动识别核对回执...'
            : '拖拽银行电子回单（支持 JPG / PNG / PDF）或点击上传。自动核对：支付单位名称、接收单位名称及账号、支付金额；完全一致后自动归入对应通知单「缴费」并标记已缴费。' }}
        </div>
      </div>

      <!-- 租户发票上传区 -->
      <div
        class="drop-card invoice"
        :class="{ 'is-dragging': draggingType === 'INVOICE', 'is-disabled': !periodId || busy }"
        @dragenter.prevent="onDragEnter('INVOICE')"
        @dragover.prevent="onDragEnter('INVOICE')"
        @dragleave.prevent="onDragLeave($event, 'INVOICE')"
        @drop.prevent="onDrop($event, 'INVOICE')"
      >
        <div class="card-top">
          <div class="card-title">
            <el-tag size="small" type="primary" effect="dark">发票核准</el-tag>
            <span>租户发票上传</span>
          </div>
          <el-upload
            :show-file-list="false"
            :http-request="(opt) => handleOne('INVOICE', opt.file)"
            :disabled="!periodId || busy"
            accept=".pdf,.ofd,.jpg,.jpeg,.png,.webp,.bmp"
            multiple
          >
            <el-button size="small" type="primary" plain :loading="uploadingType === 'INVOICE'">
              <el-icon><Upload /></el-icon>{{ uploadingType === 'INVOICE' ? '识别核对中...' : '选择发票' }}
            </el-button>
          </el-upload>
        </div>
        <div class="card-desc">
          {{ draggingType === 'INVOICE'
            ? '松开鼠标即可开始 PaddleOCR + DeepSeek 自动识别核对发票...'
            : '拖拽数智云仓/昌记开具的电子发票（支持 JPG / PNG / PDF / OFD）或点击上传。自动核对：购买方、销售方、发票含税金额及与回执实收金额一致；完全一致后自动归入对应通知单「发票」并标记已开票。' }}
        </div>
      </div>
    </div>

    <!-- AI 核准结果明细 -->
    <div v-if="results.length" class="result-panel">
      <div class="result-head">
        <span>
          本次识别核准记录（共 {{ results.length }} 份：
          <strong class="ok-txt">已归档 {{ approvedCount }} 份</strong>，
          <strong class="warn-txt">待人工核对 {{ manualCount }} 份</strong>）
        </span>
        <el-button link type="info" size="small" @click="results = []">清空记录</el-button>
      </div>
      <div v-for="(r, idx) in results" :key="idx" class="result-row" :class="isDone(r) ? 'ok' : 'warn'">
        <div class="result-main">
          <el-tag size="small" :type="r.docType === 'RECEIPT' ? 'success' : 'primary'" effect="plain">
            {{ r.docType === 'RECEIPT' ? '缴费回执' : '发票' }}
          </el-tag>
          <span class="fname" :title="r.fileName">{{ r.fileName }}</span>
          <el-tag size="small" :type="isDone(r) ? 'success' : 'danger'">
            {{ r.status === 'AUTO_APPROVED' ? 'AI核准通过 · 已自动归档' : (r.status === 'MANUAL_BOUND' ? '已人工手动绑定' : '拦截 · 请人工核对') }}
          </el-tag>
          <span v-if="r.matchedNoticeNo" class="matched-info">
            → {{ r.matchedNoticeNo }}（{{ r.matchedTenantName }}）
          </span>
          <el-button
            v-if="r.fileId || r._rawFile"
            link
            type="primary"
            size="small"
            style="margin-left: auto"
            @click="previewResult(r)"
          >预览</el-button>
        </div>
        <div class="result-reason">{{ r.reason }}</div>
        <div v-if="r.checks && r.checks.length" class="check-chips">
          <el-tag
            v-for="(c, ci) in r.checks"
            :key="ci"
            size="small"
            :type="c.passed ? 'success' : 'danger'"
            effect="plain"
          >
            {{ c.passed ? '✓' : '✗' }} {{ c.label }}：{{ c.actual }}
            <template v-if="!c.passed">（通知单：{{ c.expected }}）</template>
          </el-tag>
        </div>
        <!-- 识别失败或不一致时，支持直接手动选择通知单绑定 -->
        <div v-if="!isDone(r) && r._rawFile && noticeOptions.length" class="manual-bind-bar">
          <span class="bind-label">手动绑定：</span>
          <el-select
            v-model="r._selectedNoticeId"
            size="small"
            filterable
            clearable
            placeholder="请选择要绑定的缴费通知单"
            style="width: 340px; max-width: 100%"
            @change="(nid) => onNoticeSelected(r, nid)"
          >
            <el-option
              v-for="opt in noticeOptions"
              :key="opt.id"
              :label="opt.label"
              :value="opt.id"
            />
          </el-select>
          <el-input-number
            v-if="r.docType === 'RECEIPT'"
            v-model="r._receivedAmount"
            size="small"
            :min="0"
            :precision="2"
            :controls="false"
            placeholder="本次实收(自动叠加)"
            style="width: 148px"
          />
          <el-button
            size="small"
            type="primary"
            :disabled="!r._selectedNoticeId"
            :loading="r._binding"
            @click="bindManually(r)"
          >
            {{ r.docType === 'RECEIPT' ? '手动绑定并叠加实收' : '手动绑定并标记已开票' }}
          </el-button>
        </div>
      </div>
    </div>
    <!-- 批量回执补识别与改名结果弹窗 -->
    <el-dialog v-model="reconcileDialog.visible" title="已有回执金额识别与规范改名结果" width="760px" destroy-on-close append-to-body>
      <template v-if="reconcileDialog.data">
        <el-alert
          :type="reconcileDialog.data.unrecognizedFiles > 0 ? 'warning' : 'success'"
          :closable="false"
          show-icon
          style="margin-bottom: 12px"
          :title="`共扫描 ${reconcileDialog.data.scannedNotices} 户已有回执：回填/更新实收 ${reconcileDialog.data.updatedNotices} 户，规范改名 ${reconcileDialog.data.renamedFiles} 份文件${reconcileDialog.data.unrecognizedFiles ? `，另有 ${reconcileDialog.data.unrecognizedFiles} 份未能从图面自动读出金额（可在对应通知单「缴费」中手动填实收）` : ''}。`"
        />
        <el-table v-if="reconcileDialog.data.details?.length" :data="reconcileDialog.data.details" size="small" border max-height="360">
          <el-table-column prop="noticeNo" label="通知单号" width="165" />
          <el-table-column prop="tenantName" label="租户/公司名称" min-width="175" show-overflow-tooltip />
          <el-table-column label="应收" width="95" align="right">
            <template #default="{ row }">¥{{ money(row.totalDue) }}</template>
          </el-table-column>
          <el-table-column label="识别实收" width="102" align="right">
            <template #default="{ row }">
              <strong v-if="row.recognizedReceived != null" style="color: #15803d">¥{{ money(row.recognizedReceived) }}</strong>
              <span v-else style="color: #dc2626">未识别</span>
            </template>
          </el-table-column>
          <el-table-column label="文件名/状态说明" min-width="200">
            <template #default="{ row }">
              <div v-for="(n, ni) in (row.fileNotes || [])" :key="ni" style="font-size: 12px; line-height: 1.5">{{ n }}</div>
            </template>
          </el-table-column>
        </el-table>
        <div v-else style="text-align: center; padding: 18px 0; color: #64748b; font-size: 13px">
          本期所有已上传回执均已完成金额识别并按规范命名，无需调整。
        </div>
      </template>
      <template #footer>
        <el-button type="primary" @click="reconcileDialog.visible = false">知道了</el-button>
      </template>
    </el-dialog>
    <FilePreviewDialog v-model="previewState.visible" :file="previewState.file" />
  </div>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Upload } from '@element-plus/icons-vue'
import { noticeAiApi } from '@/api/energy'
import { money } from '../feePeriod'
import FilePreviewDialog from './FilePreviewDialog.vue'

const props = defineProps({
  periodId: { type: Number, default: null },
  /** utility = 水电/垃圾费缴费汇总 | lease = 租金/物业管理费缴费汇总 */
  mode: { type: String, default: 'utility' },
  /** 当前账期的通知单列表，用于识别失败时手动绑定 */
  notices: { type: Array, default: () => [] }
})
const emit = defineEmits(['matched'])

const draggingType = ref('')
const uploadingType = ref('')
const pendingCount = ref(0)
const reconciling = ref(false)
const results = ref([])
const previewState = reactive({ visible: false, file: null })
const reconcileDialog = reactive({ visible: false, data: null })

function previewResult(r) {
  if (r.fileId) {
    previewState.file = { id: r.fileId, originalName: r.fileName }
    previewState.visible = true
  } else if (r._rawFile) {
    previewState.file = { localFile: r._rawFile, originalName: r.fileName }
    previewState.visible = true
  }
}

function onNoticeSelected(row, noticeId) {
  if (row.docType !== 'RECEIPT' || row._receivedAmount != null) return
  const target = (props.notices || []).find((n) => String(n.id) === String(noticeId))
  if (target && target.totalDue != null) {
    const due = Number(target.totalDue)
    const rec = target.receivedAmount != null ? Number(target.receivedAmount) : 0
    const rem = Math.round((due - rec) * 100) / 100
    row._receivedAmount = rec > 0 && rem > 0 ? rem : due
  }
}

const isDone = (r) => r.status === 'AUTO_APPROVED' || r.status === 'MANUAL_BOUND'
const busy = computed(() => pendingCount.value > 0)
const approvedCount = computed(() => results.value.filter(isDone).length)
const manualCount = computed(() => results.value.filter((r) => !isDone(r)).length)

const noticeOptions = computed(() =>
  (props.notices || []).map((n) => {
    const cat = props.mode === 'lease'
      ? (n.feeCategory === 'RENT' ? '租金' : '物业费')
      : '水电垃圾费'
    return {
      id: n.id,
      label: `${n.noticeNo || ''} · ${n.tenantName || ''} · ${cat} · ¥${money(n.totalDue)}`
    }
  })
)

function onDragEnter(type) {
  if (!props.periodId || busy.value) return
  draggingType.value = type
}

function onDragLeave(e, type) {
  if (draggingType.value !== type) return
  const rect = e.currentTarget.getBoundingClientRect()
  if (e.clientX <= rect.left || e.clientX >= rect.right || e.clientY <= rect.top || e.clientY >= rect.bottom) {
    draggingType.value = ''
  }
}

async function onDrop(e, type) {
  draggingType.value = ''
  if (!props.periodId || busy.value) return
  const dropped = Array.from(e.dataTransfer?.files || [])
  if (!dropped.length) return
  let anyApproved = false
  for (const f of dropped) {
    const ok = await handleOne(type, f, false)
    if (ok) anyApproved = true
  }
  if (anyApproved) emit('matched')
}

async function handleOne(docType, file, emitNow = true) {
  if (!props.periodId || !file) return false
  uploadingType.value = docType
  pendingCount.value++
  try {
    const fd = new FormData()
    fd.append('file', file)
    fd.append('mode', props.mode)
    fd.append('docType', docType)
    fd.append('periodId', props.periodId)
    const res = await noticeAiApi.verifyUpload(fd)
    // 若识别出付款方/买方名称并能唯一命中当期通知单，自动预选到手动绑定下拉框减少操作步数
    let suggestedNoticeId = null
    if (res.status !== 'AUTO_APPROVED') {
      const targetName = String(docType === 'RECEIPT' ? (res?.extracted?.payerName || '') : (res?.extracted?.buyerName || '')).replace(/\s+/g, '')
      if (targetName.length >= 4) {
        const hits = (props.notices || []).filter((n) => String(n.tenantName || '').replace(/\s+/g, '') === targetName)
        if (hits.length === 1) suggestedNoticeId = hits[0].id
      }
    }
    const item = {
      ...res,
      _rawFile: res.status === 'AUTO_APPROVED' ? null : file,
      _selectedNoticeId: suggestedNoticeId,
      _receivedAmount: res?.extracted?.amount != null ? Number(res.extracted.amount) : null,
      _binding: false
    }
    results.value.unshift(item)
    if (res.status === 'AUTO_APPROVED') {
      ElMessage.success(`「${file.name}」AI核准通过，已自动归档到 ${res.matchedNoticeNo}（${res.matchedTenantName}）`)
      if (emitNow) emit('matched')
      return true
    } else {
      ElMessage.warning(`「${file.name}」未完全匹配，已拦截，可在下方手动绑定对应通知单`)
      return false
    }
  } catch (err) {
    results.value.unshift({
      status: 'MANUAL_REVIEW',
      fileName: file.name,
      docType,
      reason: err?.message || '识别请求失败，请在下方手动选择通知单绑定',
      checks: [],
      _rawFile: file,
      _selectedNoticeId: null,
      _receivedAmount: null,
      _binding: false
    })
    return false
  } finally {
    pendingCount.value = Math.max(0, pendingCount.value - 1)
    if (pendingCount.value === 0) {
      uploadingType.value = ''
    }
  }
}

async function reconcileExisting() {
  if (!props.periodId) return
  reconciling.value = true
  try {
    const data = await noticeAiApi.reconcileExistingReceipts(props.mode, props.periodId)
    reconcileDialog.data = data
    reconcileDialog.visible = true
    if ((data?.updatedNotices || 0) > 0 || (data?.renamedFiles || 0) > 0) {
      emit('matched')
    }
  } catch (e) {
    ElMessage.error(e?.message || '批量识别回执失败，请重试')
  } finally {
    reconciling.value = false
  }
}

async function bindManually(row) {
  if (!row._rawFile || !row._selectedNoticeId) return
  row._binding = true
  try {
    const fd = new FormData()
    fd.append('file', row._rawFile)
    fd.append('mode', props.mode)
    fd.append('docType', row.docType)
    fd.append('noticeId', row._selectedNoticeId)
    if (row.docType === 'RECEIPT' && row._receivedAmount != null && row._receivedAmount !== '') {
      fd.append('receivedAmount', String(row._receivedAmount))
    }
    const res = await noticeAiApi.manualBind(fd)
    Object.assign(row, res, { _rawFile: null, _binding: false })
    ElMessage.success(`已手动绑定到 ${res.matchedNoticeNo}（${res.matchedTenantName}）`)
    emit('matched')
  } finally {
    row._binding = false
  }
}
</script>

<style scoped>
.ai-box {
  margin-bottom: 12px;
  padding: 12px 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-blank);
}
.ai-head {
  display: flex;
  align-items: baseline;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.ai-head span {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.ai-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(300px, 100%), 1fr));
  gap: 12px;
}
.drop-card {
  border: 1.5px dashed var(--el-border-color);
  border-radius: 10px;
  padding: 10px 12px;
  min-width: 0;
  transition: border-color 0.2s, background-color 0.2s;
}
.drop-card.receipt.is-dragging {
  border-color: var(--el-color-success);
  background: var(--el-color-success-light-9);
}
.drop-card.invoice.is-dragging {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.drop-card.is-disabled {
  opacity: 0.65;
}
.card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}
.card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  font-size: 13px;
}
.card-desc {
  font-size: 12px;
  line-height: 1.55;
  color: var(--el-text-color-secondary);
}
.result-panel {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--el-border-color-lighter);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.result-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.ok-txt { color: var(--el-color-success); }
.warn-txt { color: var(--el-color-danger); }
.result-row {
  padding: 8px 10px;
  border-radius: 6px;
  border: 1px solid var(--el-border-color-lighter);
  font-size: 12px;
}
.result-row.ok {
  background: var(--el-color-success-light-9);
  border-color: var(--el-color-success-light-7);
}
.result-row.warn {
  background: var(--el-color-warning-light-9);
  border-color: var(--el-color-warning-light-7);
}
.result-main {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.fname {
  font-weight: 600;
  max-width: 280px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.matched-info {
  color: var(--el-color-success-dark-2);
  font-weight: 600;
}
.result-reason {
  margin-top: 4px;
  color: var(--el-text-color-regular);
  line-height: 1.5;
}
.check-chips {
  margin-top: 6px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.manual-bind-bar {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--el-border-color);
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.bind-label {
  font-weight: 600;
  color: var(--el-text-color-primary);
}
@media (max-width: 767px) {
  .fname { max-width: 100%; }
  .manual-bind-bar > .el-select,
  .manual-bind-bar > .el-input-number,
  .manual-bind-bar > .el-button { width: 100% !important; }
}
</style>
