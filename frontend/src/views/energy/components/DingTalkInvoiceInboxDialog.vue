<template>
  <el-dialog
    :model-value="modelValue"
    title="钉钉自动收票箱（全账期未开票池智能归档）"
    width="1080px"
    top="4vh"
    destroy-on-close
    append-to-body
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <!-- 顶部状态与快捷测试条 -->
    <div class="inbox-top">
      <div class="it-left">
        <el-tag :type="streamTag.type" effect="dark" size="small">{{ streamTag.label }}</el-tag>
        <span v-if="streamStatus.lastConnectedAt" class="muted">上线：{{ streamStatus.lastConnectedAt }}</span>
        <span v-if="streamStatus.lastMessageAt" class="muted">最近收票：{{ streamStatus.lastMessageAt }}</span>
      </div>
      <div class="it-right">
        <el-button size="small" plain @click="$emit('open-config')">配置收票机器人</el-button>
        <el-button size="small" plain :loading="loading" @click="loadAll">刷新</el-button>
      </div>
    </div>

    <!-- 本地模拟测试条：随时可传一张真实发票验证跨账期自动匹配归档 -->
    <div class="test-bar">
      <div class="tb-title">
        <strong>跨账期自动收票测试（免选月份）</strong>
        <span>直接选一张 PDF / OFD / 图片发票，走与钉钉群收票完全相同的「全账期未开票池」自动匹配并归档</span>
      </div>
      <div class="tb-controls">
        <el-input
          v-model="testHint"
          size="small"
          clearable
          placeholder="可选线索（如 2026-12，通常留空即可自动定位）"
          style="width: 280px"
        />
        <input
          ref="testFileInput"
          type="file"
          accept=".pdf,.ofd,.jpg,.jpeg,.png,.webp"
          style="display: none"
          @change="onTestFileSelected"
        />
        <el-button type="primary" size="small" plain :loading="testUploading" @click="triggerTestUpload">
          选择发票测试自动归档
        </el-button>
      </div>
    </div>

    <!-- 状态过滤 -->
    <div class="filter-row">
      <el-radio-group v-model="statusFilter" size="small" @change="loadInbox">
        <el-radio-button value="ALL">全部记录</el-radio-button>
        <el-radio-button value="PENDING">
          待确认 / 核对异常{{ pendingCount > 0 ? ` (${pendingCount})` : '' }}
        </el-radio-button>
        <el-radio-button value="AUTO_ARCHIVED">已自动归档</el-radio-button>
        <el-radio-button value="MANUAL_BOUND">已人工绑定</el-radio-button>
      </el-radio-group>
    </div>

    <el-table :data="rows" v-loading="loading" border size="small" max-height="460">
      <el-table-column label="接收时间" width="142">
        <template #default="{ row }">{{ fmtTime(row.createTime) }}</template>
      </el-table-column>
      <el-table-column label="来源 / 发送人" width="145" show-overflow-tooltip>
        <template #default="{ row }">
          <div class="cell-strong">{{ row.senderNick || '-' }}</div>
          <div class="cell-sub">{{ row.conversationTitle || (row.sourceType === 'MANUAL_TEST' ? '本地测试' : (row.sourceType === 'DINGTALK_CARD_LINK' ? '钉钉卡片一键直传' : '钉钉群')) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="发票原件" min-width="175" show-overflow-tooltip>
        <template #default="{ row }">
          <el-button
            v-if="row.stagedFileId"
            link
            type="primary"
            size="small"
            @click="previewFile(row)"
          >
            {{ row.originalFileName || '查看原件' }}
          </el-button>
          <span v-else>{{ row.originalFileName || '-' }}</span>
          <div v-if="row.messageHint" class="cell-sub">线索：{{ row.messageHint }}</div>
        </template>
      </el-table-column>
      <el-table-column label="AI 识别要素" min-width="210">
        <template #default="{ row }">
          <div class="ai-line"><b>购方：</b>{{ row.extractedBuyer || '-' }}</div>
          <div class="ai-line"><b>销方：</b>{{ row.extractedSeller || '-' }}</div>
          <div class="ai-line">
            <b>含税金额：</b>
            <span class="amt-txt">{{ row.extractedAmount != null ? `¥${money(row.extractedAmount)}` : '-' }}</span>
            <el-tag v-if="row.extractedPeriod" size="small" effect="plain" style="margin-left: 6px">
              账期 {{ row.extractedPeriod }}
            </el-tag>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="归档状态与目标通知单" min-width="230">
        <template #default="{ row }">
          <el-tag :type="statusMeta(row.matchStatus).type" size="small" effect="plain">
            {{ statusMeta(row.matchStatus).label }}
          </el-tag>
          <div v-if="row.matchedNoticeNo" class="matched-box">
            {{ row.matchedPeriod }} {{ row.matchedCategory }} · {{ row.matchedNoticeNo }}
          </div>
          <div class="reason-txt">{{ row.reason || '-' }}</div>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="135" fixed="right" align="center">
        <template #default="{ row }">
          <template v-if="row.matchStatus === 'AMBIGUOUS' || row.matchStatus === 'PENDING_REVIEW'">
            <el-button link type="primary" size="small" @click="openBindDialog(row)">绑定通知单</el-button>
            <el-button link type="info" size="small" @click="ignoreRow(row)">忽略</el-button>
          </template>
          <span v-else class="muted">-</span>
        </template>
      </el-table-column>
    </el-table>

    <!-- 绑定目标通知单子弹窗 -->
    <el-dialog
      v-model="bindDlg.visible"
      title="选择目标缴费通知单完成发票归档"
      width="680px"
      destroy-on-close
      append-to-body
    >
      <template v-if="bindDlg.row">
        <div class="bind-summary">
          <div><b>原件：</b>{{ bindDlg.row.originalFileName }}</div>
          <div>
            <b>识别信息：</b>
            购方 {{ bindDlg.row.extractedBuyer || '未识别' }} ｜ 销方 {{ bindDlg.row.extractedSeller || '未识别' }} ｜
            金额 {{ bindDlg.row.extractedAmount != null ? `¥${money(bindDlg.row.extractedAmount)}` : '未识别' }}
          </div>
          <div class="muted">{{ bindDlg.row.reason }}</div>
        </div>

        <div v-if="bindDlg.row.candidates?.length" class="cand-section">
          <div class="sec-label">AI 推荐候选通知单（一键直接绑定）</div>
          <div class="cand-list">
            <div v-for="(c, idx) in bindDlg.row.candidates" :key="`${c.mode}-${c.noticeId}-${idx}`" class="cand-item">
              <div>
                <el-tag size="small" effect="plain">{{ c.period }}</el-tag>
                <strong style="margin-left: 6px">{{ c.tenantName }}</strong>
                <span class="muted" style="margin-left: 6px">{{ c.category }} · {{ c.noticeNo }}</span>
                <div class="cell-sub">
                  应收 ¥{{ money(c.totalDue) }}
                  <span v-if="c.receivedAmount != null"> ｜ 实收 ¥{{ money(c.receivedAmount) }}</span>
                  <span v-if="c.summary"> ｜ {{ c.summary }}</span>
                </div>
              </div>
              <el-button
                type="primary"
                size="small"
                :loading="bindingKey === `${c.mode}:${c.noticeId}`"
                @click="doBind(bindDlg.row.id, c.mode, c.noticeId)"
              >
                一键绑定
              </el-button>
            </div>
          </div>
        </div>

        <div class="all-section">
          <div class="sec-label">或从全账期所有未开票通知单中检索选择</div>
          <el-select
            v-model="bindDlg.pickedKey"
            filterable
            placeholder="输入租户名称 / 账期(如 2026-12) / 通知单号搜索"
            style="width: 100%"
            :loading="uninvoicedLoading"
          >
            <el-option
              v-for="u in uninvoicedList"
              :key="`${u.mode}:${u.noticeId}`"
              :value="`${u.mode}:${u.noticeId}`"
              :label="`${u.period} ｜ ${u.tenantName} ｜ ${u.category} ｜ ${u.noticeNo} ｜ ¥${money(u.totalDue)}`"
            />
          </el-select>
        </div>
      </template>

      <template #footer>
        <el-button @click="bindDlg.visible = false">取消</el-button>
        <el-button
          type="primary"
          :disabled="!bindDlg.pickedKey"
          :loading="bindingKey === 'manual'"
          @click="confirmManualBind"
        >
          确认绑定并标记已开票
        </el-button>
      </template>
    </el-dialog>

    <FilePreviewDialog v-model="previewState.visible" :file="previewState.file" />
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { noticeAiApi } from '@/api/energy'
import { money } from '../feePeriod'
import FilePreviewDialog from './FilePreviewDialog.vue'

const props = defineProps({
  modelValue: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'open-config', 'changed'])

const loading = ref(false)
const rows = ref([])
const statusFilter = ref('ALL')
const pendingCount = ref(0)
const testHint = ref('')
const testUploading = ref(false)
const testFileInput = ref(null)

const streamStatus = reactive({
  state: 'STOPPED',
  connected: false,
  lastConnectedAt: '',
  lastMessageAt: '',
  pendingCount: 0
})

const previewState = reactive({ visible: false, file: null })
const bindDlg = reactive({ visible: false, row: null, pickedKey: '' })
const uninvoicedList = ref([])
const uninvoicedLoading = ref(false)
const bindingKey = ref('')

const streamTag = computed(() => {
  if (streamStatus.state === 'CONNECTED') return { type: 'success', label: '钉钉 Stream 收票机器人：在线' }
  if (streamStatus.state === 'CONNECTING' || streamStatus.state === 'RECONNECTING') {
    return { type: 'warning', label: '钉钉 Stream 收票机器人：连接中' }
  }
  if (streamStatus.state === 'ERROR') return { type: 'danger', label: '钉钉 Stream 收票机器人：连接异常' }
  return { type: 'info', label: '钉钉 Stream 收票机器人：未启用' }
})

function statusMeta(st) {
  if (st === 'AUTO_ARCHIVED') return { type: 'success', label: '已自动归档' }
  if (st === 'MANUAL_BOUND') return { type: 'success', label: '已人工绑定' }
  if (st === 'AMBIGUOUS') return { type: 'warning', label: '多账期待选' }
  if (st === 'IGNORED') return { type: 'info', label: '已忽略' }
  return { type: 'danger', label: '待人工核对' }
}

function fmtTime(t) {
  return t ? String(t).replace('T', ' ').slice(0, 16) : '-'
}

async function loadInbox() {
  loading.value = true
  try {
    rows.value = (await noticeAiApi.listDingTalkInbox(statusFilter.value)) || []
  } finally {
    loading.value = false
  }
}

async function loadStatus() {
  try {
    const st = await noticeAiApi.getDingTalkStreamStatus()
    if (st) {
      Object.assign(streamStatus, st)
      pendingCount.value = Number(st.pendingCount || 0)
    }
  } catch {}
}

async function loadAll() {
  await Promise.all([loadStatus(), loadInbox()])
}

function previewFile(row) {
  previewState.file = { id: row.stagedFileId, originalName: row.originalFileName || '发票原件' }
  previewState.visible = true
}

function triggerTestUpload() {
  testFileInput.value?.click()
}

async function onTestFileSelected(e) {
  const file = e.target?.files?.[0]
  if (e.target) e.target.value = ''
  if (!file) return
  testUploading.value = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    if (testHint.value.trim()) fd.append('hint', testHint.value.trim())
    const res = await noticeAiApi.testDingTalkInboxUpload(fd)
    const inbox = res?.inbox
    if (inbox?.matchStatus === 'AUTO_ARCHIVED') {
      ElMessage.success(inbox.reason || '已自动归档至对应账期通知单')
      emit('changed')
    } else {
      ElMessage.warning(inbox?.reason || '未能唯一命中，已暂存收票箱待确认')
    }
    await loadAll()
  } finally {
    testUploading.value = false
  }
}

async function openBindDialog(row) {
  bindDlg.row = row
  bindDlg.pickedKey = ''
  bindDlg.visible = true
  uninvoicedLoading.value = true
  try {
    uninvoicedList.value = (await noticeAiApi.listUninvoicedNotices('')) || []
  } finally {
    uninvoicedLoading.value = false
  }
}

async function doBind(inboxId, mode, noticeId) {
  bindingKey.value = `${mode}:${noticeId}`
  try {
    await noticeAiApi.bindDingTalkInbox(inboxId, { mode, noticeId })
    ElMessage.success('发票已成功归档至目标通知单并标记为「已开票」')
    bindDlg.visible = false
    emit('changed')
    await loadAll()
  } finally {
    bindingKey.value = ''
  }
}

async function confirmManualBind() {
  if (!bindDlg.row || !bindDlg.pickedKey) return
  const [mode, idStr] = bindDlg.pickedKey.split(':')
  bindingKey.value = 'manual'
  try {
    await noticeAiApi.bindDingTalkInbox(bindDlg.row.id, { mode, noticeId: Number(idStr) })
    ElMessage.success('发票已成功归档至目标通知单并标记为「已开票」')
    bindDlg.visible = false
    emit('changed')
    await loadAll()
  } finally {
    bindingKey.value = ''
  }
}

async function ignoreRow(row) {
  await ElMessageBox.confirm(`确定忽略「${row.originalFileName}」？原件将保留在日志中，不归档到任何通知单。`, '确认忽略', {
    type: 'warning'
  })
  await noticeAiApi.ignoreDingTalkInbox(row.id)
  ElMessage.success('已标记忽略')
  emit('changed')
  await loadAll()
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) loadAll()
  },
  { immediate: true }
)
</script>

<style scoped>
.inbox-top {
  display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap;
  padding: 10px 12px; border-radius: 8px; background: var(--el-fill-color-lighter);
  border: 1px solid var(--el-border-color-lighter); margin-bottom: 10px;
}
.it-left { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.it-right { display: flex; gap: 8px; }
.test-bar {
  display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap;
  padding: 10px 12px; border-radius: 8px; margin-bottom: 10px;
  background: var(--el-color-primary-light-9); border: 1px dashed var(--el-color-primary-light-5);
}
.tb-title { display: flex; flex-direction: column; gap: 2px; font-size: 12px; color: var(--el-text-color-regular); }
.tb-title strong { font-size: 13px; color: var(--el-text-color-primary); }
.tb-controls { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.filter-row { margin-bottom: 10px; }
.cell-strong { font-weight: 600; font-size: 12.5px; }
.cell-sub { font-size: 11.5px; color: var(--el-text-color-secondary); line-height: 1.45; }
.ai-line { font-size: 12px; line-height: 1.5; }
.amt-txt { font-weight: 700; color: var(--el-color-primary); }
.matched-box { font-size: 12px; font-weight: 600; color: var(--el-color-success-dark-2); margin-top: 3px; }
.reason-txt { font-size: 11.5px; color: var(--el-text-color-secondary); line-height: 1.45; margin-top: 2px; }
.muted { font-size: 12px; color: var(--el-text-color-secondary); }
.bind-summary {
  padding: 10px 12px; border-radius: 8px; background: var(--el-fill-color-lighter);
  font-size: 12.5px; line-height: 1.7; margin-bottom: 12px;
}
.cand-section, .all-section { margin-bottom: 12px; }
.sec-label { font-size: 12.5px; font-weight: 600; margin-bottom: 6px; color: var(--el-text-color-primary); }
.cand-list { display: flex; flex-direction: column; gap: 8px; }
.cand-item {
  display: flex; align-items: center; justify-content: space-between; gap: 10px;
  padding: 8px 12px; border-radius: 8px; border: 1px solid var(--el-color-primary-light-7);
  background: var(--el-color-primary-light-9);
}
</style>
