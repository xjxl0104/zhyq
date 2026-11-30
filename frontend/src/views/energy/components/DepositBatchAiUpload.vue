<template>
  <div class="ai-box">
    <div class="ai-head">
      <strong>保证金回执 / 收据批量拖拽上传（PaddleOCR + DeepSeek 自动识别核准）</strong>
      <span>支持点击或直接拖拽多个文件（JPG / PNG / PDF）到下方对应区域；自动核对付款方、收取单位、账号及保证金金额，一致后自动归档改名并标记「已缴纳」。</span>
    </div>

    <div class="ai-grid">
      <!-- 租金保证金回执 -->
      <div
        class="drop-card rent"
        :class="{ 'is-dragging': draggingCat === 'RENT', 'is-disabled': busy }"
        @dragenter.prevent="onDragEnter('RENT')"
        @dragover.prevent="onDragEnter('RENT')"
        @dragleave.prevent="onDragLeave($event, 'RENT')"
        @drop.prevent="onDrop($event, 'RENT')"
      >
        <div class="card-top">
          <div class="card-title">
            <el-tag size="small" type="primary" effect="dark">租金保证金</el-tag>
            <span>租赁保证金回执 / 收据上传</span>
          </div>
          <el-upload
            :show-file-list="false"
            :http-request="(opt) => handleOne('RENT', opt.file)"
            :disabled="busy"
            accept=".pdf,.jpg,.jpeg,.png,.webp,.bmp"
            multiple
          >
            <el-button size="small" type="primary" plain :loading="uploadingCat === 'RENT'">
              <el-icon><Upload /></el-icon>{{ uploadingCat === 'RENT' ? '识别核对中...' : '选择租金保证金回执' }}
            </el-button>
          </el-upload>
        </div>
        <div class="card-desc">
          {{ draggingCat === 'RENT'
            ? '松开鼠标即可开始 PaddleOCR + DeepSeek 自动识别核对租金保证金回执...'
            : '拖拽租赁保证金银行回执/收据（JPG / PNG / PDF）或点击上传；核对一致后自动按「保证金_租户_租金保证金回执_金额」归档并标记已缴纳。' }}
        </div>
      </div>

      <!-- 物业保证金回执 -->
      <div
        class="drop-card property"
        :class="{ 'is-dragging': draggingCat === 'PROPERTY', 'is-disabled': busy }"
        @dragenter.prevent="onDragEnter('PROPERTY')"
        @dragover.prevent="onDragEnter('PROPERTY')"
        @dragleave.prevent="onDragLeave($event, 'PROPERTY')"
        @drop.prevent="onDrop($event, 'PROPERTY')"
      >
        <div class="card-top">
          <div class="card-title">
            <el-tag size="small" type="success" effect="dark">物业保证金</el-tag>
            <span>物业保证金回执 / 收据上传</span>
          </div>
          <el-upload
            :show-file-list="false"
            :http-request="(opt) => handleOne('PROPERTY', opt.file)"
            :disabled="busy"
            accept=".pdf,.jpg,.jpeg,.png,.webp,.bmp"
            multiple
          >
            <el-button size="small" type="success" plain :loading="uploadingCat === 'PROPERTY'">
              <el-icon><Upload /></el-icon>{{ uploadingCat === 'PROPERTY' ? '识别核对中...' : '选择物业保证金回执' }}
            </el-button>
          </el-upload>
        </div>
        <div class="card-desc">
          {{ draggingCat === 'PROPERTY'
            ? '松开鼠标即可开始 PaddleOCR + DeepSeek 自动识别核对物业保证金回执...'
            : '拖拽物业保证金银行回执/收据（JPG / PNG / PDF）或点击上传；核对一致后自动按「保证金_租户_物业保证金回执_金额」归档并标记已缴纳。' }}
        </div>
      </div>
    </div>

    <div v-if="results.length" class="result-panel">
      <div class="result-head">
        <span>
          本次保证金识别核准记录（共 {{ results.length }} 份：
          <strong class="ok-txt">已归档 {{ approvedCount }} 份</strong>，
          <strong class="warn-txt">待人工核对 {{ manualCount }} 份</strong>）
        </span>
        <el-button link type="info" size="small" @click="results = []">清空记录</el-button>
      </div>
      <div v-for="(r, idx) in results" :key="idx" class="result-row" :class="isDone(r) ? 'ok' : 'warn'">
        <div class="result-main">
          <el-tag size="small" :type="r._category === 'RENT' ? 'primary' : 'success'" effect="plain">
            {{ r._category === 'RENT' ? '租金保证金' : '物业保证金' }}
          </el-tag>
          <span class="fname" :title="r.fileName">{{ r.fileName }}</span>
          <el-tag size="small" :type="isDone(r) ? 'success' : 'danger'">
            {{ r.status === 'AUTO_APPROVED' ? 'AI核准通过 · 已自动归档' : (r.status === 'MANUAL_BOUND' ? '已人工手动绑定' : '拦截 · 请人工核对') }}
          </el-tag>
          <span v-if="r.matchedTenantName" class="matched-info">→ {{ r.matchedTenantName }}</span>
          <el-button v-if="r.fileId || r._rawFile" link type="primary" size="small" style="margin-left: auto" @click="previewResult(r)">预览</el-button>
        </div>
        <div class="result-reason">{{ r.reason }}</div>
        <div v-if="r.checks && r.checks.length" class="check-chips">
          <el-tag v-for="(c, ci) in r.checks" :key="ci" size="small" :type="c.passed ? 'success' : 'danger'" effect="plain">
            {{ c.passed ? '✓' : '✗' }} {{ c.label }}：{{ c.actual }}
            <template v-if="!c.passed">（应收台账：{{ c.expected }}）</template>
          </el-tag>
        </div>
        <div v-if="!isDone(r) && r._rawFile && optionsOf(r._category).length" class="manual-bind-bar">
          <span class="bind-label">手动绑定：</span>
          <el-select
            v-model="r._selectedContractId"
            size="small"
            filterable
            clearable
            placeholder="请选择对应租户保证金通知单"
            style="width: 340px; max-width: 100%"
            @change="(cid) => onContractSelected(r, cid)"
          >
            <el-option v-for="opt in optionsOf(r._category)" :key="opt.id" :label="opt.label" :value="opt.id" />
          </el-select>
          <el-input-number
            v-model="r._receivedAmount"
            size="small"
            :min="0"
            :precision="2"
            :controls="false"
            placeholder="实缴金额(元)"
            style="width: 130px"
          />
          <el-button
            size="small"
            type="primary"
            :disabled="!r._selectedContractId"
            :loading="r._binding"
            @click="bindManually(r)"
          >
            手动绑定并更新已缴
          </el-button>
        </div>
      </div>
    </div>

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
  /** LeaseContract 列表 */
  contracts: { type: Array, default: () => [] }
})
const emit = defineEmits(['matched'])

const draggingCat = ref('')
const uploadingCat = ref('')
const pendingCount = ref(0)
const results = ref([])
const previewState = reactive({ visible: false, file: null })

const isDone = (r) => r.status === 'AUTO_APPROVED' || r.status === 'MANUAL_BOUND'
const busy = computed(() => pendingCount.value > 0)
const approvedCount = computed(() => results.value.filter(isDone).length)
const manualCount = computed(() => results.value.filter((r) => !isDone(r)).length)

function optionsOf(category) {
  const isRent = category !== 'PROPERTY'
  const byTenant = new Map()
  for (const c of (props.contracts || [])) {
    if (c.status === 0 || !c.tenantName) continue
    const due = Number(isRent ? c.rentDeposit : c.propertyDeposit) || 0
    if (due <= 0) continue
    const key = c.tenantName.trim()
    const cur = byTenant.get(key) || { id: c.id, tenantName: key, due: 0 }
    cur.due = Math.round((cur.due + due) * 100) / 100
    byTenant.set(key, cur)
  }
  return [...byTenant.values()].map((x) => ({
    id: x.id,
    due: x.due,
    label: `${x.tenantName} · ${isRent ? '租金保证金' : '物业保证金'} · ¥${money(x.due)}`
  }))
}

function previewResult(r) {
  if (r.fileId) {
    previewState.file = { id: r.fileId, originalName: r.fileName }
    previewState.visible = true
  } else if (r._rawFile) {
    previewState.file = { localFile: r._rawFile, originalName: r.fileName }
    previewState.visible = true
  }
}

function onContractSelected(row, cid) {
  if (row._receivedAmount != null) return
  const opt = optionsOf(row._category).find((o) => String(o.id) === String(cid))
  if (opt) row._receivedAmount = opt.due
}

function onDragEnter(cat) {
  if (busy.value) return
  draggingCat.value = cat
}

function onDragLeave(e, cat) {
  if (draggingCat.value !== cat) return
  const rect = e.currentTarget.getBoundingClientRect()
  if (e.clientX <= rect.left || e.clientX >= rect.right || e.clientY <= rect.top || e.clientY >= rect.bottom) {
    draggingCat.value = ''
  }
}

async function onDrop(e, cat) {
  draggingCat.value = ''
  if (busy.value) return
  const dropped = Array.from(e.dataTransfer?.files || [])
  if (!dropped.length) return
  let anyOk = false
  for (const f of dropped) {
    if (await handleOne(cat, f, false)) anyOk = true
  }
  if (anyOk) emit('matched')
}

async function handleOne(category, file, emitNow = true) {
  if (!file) return false
  uploadingCat.value = category
  pendingCount.value++
  try {
    const fd = new FormData()
    fd.append('file', file)
    fd.append('category', category)
    const res = await noticeAiApi.verifyDepositUpload(fd)
    results.value.unshift({
      ...res,
      _category: category,
      _rawFile: res.status === 'AUTO_APPROVED' ? null : file,
      _selectedContractId: null,
      _receivedAmount: res?.extracted?.amount != null ? Number(res.extracted.amount) : null,
      _binding: false
    })
    if (res.status === 'AUTO_APPROVED') {
      ElMessage.success(`「${file.name}」AI核准通过，已归档至 ${res.matchedTenantName}`)
      if (emitNow) emit('matched')
      return true
    }
    ElMessage.warning(`「${file.name}」未完全匹配，已拦截，可在下方手动绑定`)
    return false
  } catch (err) {
    results.value.unshift({
      status: 'MANUAL_REVIEW',
      fileName: file.name,
      _category: category,
      reason: err?.message || '识别失败，请在下方手动绑定',
      checks: [],
      _rawFile: file,
      _selectedContractId: null,
      _receivedAmount: null,
      _binding: false
    })
    return false
  } finally {
    pendingCount.value = Math.max(0, pendingCount.value - 1)
    if (pendingCount.value === 0) uploadingCat.value = ''
  }
}

async function bindManually(row) {
  if (!row._rawFile || !row._selectedContractId) return
  row._binding = true
  try {
    const fd = new FormData()
    fd.append('file', row._rawFile)
    fd.append('category', row._category)
    fd.append('contractId', row._selectedContractId)
    if (row._receivedAmount != null && row._receivedAmount !== '') {
      fd.append('receivedAmount', String(row._receivedAmount))
    }
    const res = await noticeAiApi.manualBindDeposit(fd)
    Object.assign(row, res, { _rawFile: null, _binding: false })
    ElMessage.success(`已手动绑定至 ${res.matchedTenantName}`)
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
.ai-head { display: flex; align-items: baseline; gap: 12px; flex-wrap: wrap; margin-bottom: 10px; }
.ai-head span { font-size: 12px; color: var(--el-text-color-secondary); }
.ai-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(300px, 100%), 1fr)); gap: 12px; }
.drop-card {
  border: 1.5px dashed var(--el-border-color);
  border-radius: 10px;
  padding: 10px 12px;
  min-width: 0;
  transition: border-color 0.2s, background-color 0.2s;
}
.drop-card.rent.is-dragging { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.drop-card.property.is-dragging { border-color: var(--el-color-success); background: var(--el-color-success-light-9); }
.drop-card.is-disabled { opacity: 0.65; }
.card-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; margin-bottom: 6px; }
.card-title { display: flex; align-items: center; gap: 6px; font-weight: 600; font-size: 13px; }
.card-desc { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.55; }
.result-panel { margin-top: 10px; border-top: 1px solid var(--el-border-color-lighter); padding-top: 10px; }
.result-head { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 6px; font-size: 12px; margin-bottom: 8px; }
.ok-txt { color: #059669; }
.warn-txt { color: #dc2626; }
.result-row { padding: 8px 10px; border-radius: 8px; margin-bottom: 8px; font-size: 12px; }
.result-row.ok { background: #f0fdf4; border: 1px solid #bbf7d0; }
.result-row.warn { background: #fef2f2; border: 1px solid #fecaca; }
.result-main { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 4px; }
.fname { font-weight: 600; max-width: min(360px, 100%); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.matched-info { color: #059669; font-weight: 600; }
.result-reason { color: #374151; margin-bottom: 4px; line-height: 1.5; }
.check-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 4px; }
.manual-bind-bar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-top: 8px; padding-top: 6px; border-top: 1px dashed #fca5a5; }
.bind-label { font-weight: 600; color: #b91c1c; }
@media (max-width: 767px) {
  .manual-bind-bar > .el-select,
  .manual-bind-bar > .el-input-number,
  .manual-bind-bar > .el-button { width: 100% !important; }
}
</style>
