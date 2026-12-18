<template>
  <div class="contract-preview-wrap">
    <div v-if="showToolbar" class="preview-toolbar">
      <div class="preview-toolbar__left">
        <span class="preview-badge">{{ titleLabel }}</span>
        <span v-if="subtitle" class="preview-sub">{{ subtitle }}</span>
      </div>
      <div class="preview-toolbar__actions">
        <el-button v-if="showWordBtn" size="small" type="primary" :loading="wordLoading" @click="handleExportWord">
          <el-icon><Document /></el-icon>导出 Word
        </el-button>
        <el-button size="small" :loading="pdfLoading" @click="handleExportPdf">
          <el-icon><Download /></el-icon>导出 PDF
        </el-button>
        <el-button size="small" @click="handlePrint">
          <el-icon><Printer /></el-icon>打印
        </el-button>
      </div>
    </div>

    <div class="paper-stage" :class="{ 'is-compact': compact }">
      <div ref="paperRef" class="contract-paper">
        <template v-for="(block, idx) in blocks" :key="idx">
          <h1 v-if="block.type === 'title'" class="cp-title">{{ block.text }}</h1>

          <div v-else-if="block.type === 'spacer'" class="cp-spacer" />

          <table v-else-if="block.type === 'rentTable'" class="cp-rent-table">
            <thead>
              <tr>
                <th rowspan="2" class="col-period">租赁期限</th>
                <th colspan="2">月租金额（币种：人民币）元</th>
              </tr>
              <tr>
                <th class="col-lower">小写</th>
                <th class="col-upper">大写</th>
              </tr>
            </thead>
            <tbody>
              <tr>
                <td>
                  <span v-if="block.leasePeriod">{{ block.leasePeriod }}</span>
                  <span v-else class="cp-empty-hint">待填写起止日期</span>
                </td>
                <td>
                  <span v-if="block.monthlyRent">{{ block.monthlyRent }}</span>
                  <span v-else class="cp-empty-hint">待填</span>
                </td>
                <td>
                  <span v-if="block.monthlyRentUpper">{{ block.monthlyRentUpper }}</span>
                  <span v-else class="cp-empty-hint">自动大写</span>
                </td>
              </tr>
            </tbody>
          </table>

          <p v-else-if="block.type === 'article'" class="cp-line">
            <strong class="cp-article-head">{{ block.head }}</strong>
            <template v-for="(seg, sIdx) in block.segments" :key="sIdx">
              <span v-if="seg.isVar && seg.underline" class="cp-fill" :class="{ 'is-empty': seg.empty }">{{ seg.empty ? '待填写' : seg.text }}</span>
              <span v-else>{{ seg.text }}</span>
            </template>
          </p>

          <p v-else class="cp-line">
            <template v-for="(seg, sIdx) in block.segments" :key="sIdx">
              <span v-if="seg.isVar && seg.underline" class="cp-fill" :class="{ 'is-empty': seg.empty }">{{ seg.empty ? '待填写' : seg.text }}</span>
              <span v-else>{{ seg.text }}</span>
            </template>
          </p>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Document, Download, Printer } from '@element-plus/icons-vue'
import html2canvas from 'html2canvas'
import { jsPDF } from 'jspdf'
import { contractTemplateApi } from '@/api/contract'
import { downloadBlobResponse, parseContractBlocks } from '@/utils/contractTemplate'

const props = defineProps({
  sourceText: { type: String, default: '' },
  vars: { type: Object, default: () => ({}) },
  filename: { type: String, default: '租赁合同' },
  titleLabel: { type: String, default: 'A4 合同实时预览' },
  subtitle: { type: String, default: '' },
  showToolbar: { type: Boolean, default: true },
  showWordBtn: { type: Boolean, default: true },
  compact: { type: Boolean, default: false }
})

const emit = defineEmits(['export-word'])

const paperRef = ref(null)
const wordLoading = ref(false)
const pdfLoading = ref(false)

const blocks = computed(() => parseContractBlocks(props.sourceText, props.vars))

async function handleExportWord() {
  if (wordLoading.value) return
  wordLoading.value = true
  try {
    const resp = await contractTemplateApi.exportDocx({
      content: props.sourceText,
      vars: props.vars,
      filename: props.filename || '租赁合同'
    })
    downloadBlobResponse(resp, `${props.filename || '租赁合同'}.docx`)
    emit('export-word')
    ElMessage.success('Word 合同已生成并开始下载')
  } catch {
    ElMessage.error('导出 Word 失败，请稍后重试')
  } finally {
    wordLoading.value = false
  }
}

async function handleExportPdf() {
  const el = paperRef.value
  if (!el || pdfLoading.value) return
  pdfLoading.value = true
  try {
    const canvas = await html2canvas(el, {
      scale: 2,
      useCORS: true,
      backgroundColor: '#ffffff',
      scrollX: 0,
      scrollY: 0,
      width: el.scrollWidth,
      height: el.scrollHeight
    })
    const imgData = canvas.toDataURL('image/png')
    const pdf = new jsPDF({ orientation: 'p', unit: 'mm', format: 'a4' })
    const pageW = pdf.internal.pageSize.getWidth()
    const pageH = pdf.internal.pageSize.getHeight()
    const imgW = pageW
    const imgH = (canvas.height * imgW) / canvas.width
    let heightLeft = imgH
    let position = 0

    pdf.addImage(imgData, 'PNG', 0, position, imgW, imgH)
    heightLeft -= pageH
    while (heightLeft > 1) {
      position -= pageH
      pdf.addPage()
      pdf.addImage(imgData, 'PNG', 0, position, imgW, imgH)
      heightLeft -= pageH
    }
    pdf.save(`${props.filename || '租赁合同'}.pdf`)
    ElMessage.success('PDF 合同已导出')
  } catch {
    ElMessage.error('导出 PDF 失败，请稍后重试')
  } finally {
    pdfLoading.value = false
  }
}

function handlePrint() {
  const el = paperRef.value
  if (!el) return
  const win = window.open('', '_blank', 'width=900,height=1000')
  if (!win) {
    ElMessage.warning('浏览器拦截了打印窗口，请允许弹窗后重试')
    return
  }
  const html = `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<title>${props.filename || '租赁合同'}</title>
<style>
  @page { size: A4; margin: 18mm 20mm; }
  body { margin: 0; padding: 0; font-family: "SimSun", "Songti SC", "STSong", "Noto Serif CJK SC", serif; color: #111; background: #fff; }
  .cp-title { text-align: center; font-size: 22px; font-weight: 700; margin: 0 0 18px; letter-spacing: 3px; }
  .cp-line { margin: 0 0 8px; font-size: 14.5px; line-height: 1.85; white-space: pre-wrap; word-break: break-word; }
  .cp-article-head { font-weight: 700; }
  .cp-spacer { height: 14px; }
  .cp-fill { border-bottom: 1px solid #111; padding: 0 6px 1px; display: inline; }
  .cp-fill.is-empty { color: transparent; min-width: 64px; display: inline-block; }
  .cp-empty-hint { color: transparent; }
  .cp-rent-table { width: 100%; border-collapse: collapse; margin: 10px 0 12px; font-size: 14px; }
  .cp-rent-table th, .cp-rent-table td { border: 1px solid #111; padding: 8px 10px; text-align: center; vertical-align: middle; font-weight: 400; }
  .col-period { width: 48%; }
  .col-lower { width: 18%; }
  .col-upper { width: 34%; }
</style>
</head>
<body>${el.innerHTML}</body>
</html>`
  win.document.open()
  win.document.write(html)
  win.document.close()
  win.focus()
  setTimeout(() => {
    win.print()
  }, 250)
}

defineExpose({ handleExportWord, handleExportPdf, handlePrint })
</script>

<style scoped>
.contract-preview-wrap {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
}
.preview-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  padding: 8px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-bottom: none;
  border-radius: 8px 8px 0 0;
  background: var(--el-fill-color-light);
}
.preview-toolbar__left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.preview-badge {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.preview-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.preview-toolbar__actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.paper-stage {
  flex: 1;
  overflow: auto;
  padding: 18px;
  background: #e9edf3;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 0 0 8px 8px;
}
.paper-stage.is-compact {
  padding: 12px;
}
.contract-paper {
  max-width: 720px;
  margin: 0 auto;
  padding: 44px 48px 52px;
  background: #fff;
  color: #111827;
  box-shadow: 0 4px 18px rgba(15, 23, 42, 0.1);
  border-radius: 2px;
  font-family: "SimSun", "Songti SC", "STSong", "Noto Serif CJK SC", Georgia, serif;
}
.paper-stage.is-compact .contract-paper {
  padding: 28px 30px 36px;
}
.cp-title {
  text-align: center;
  font-size: 22px;
  font-weight: 700;
  letter-spacing: 4px;
  margin: 0 0 18px;
  color: #111;
}
.cp-line {
  margin: 0 0 8px;
  font-size: 14px;
  line-height: 1.85;
  white-space: pre-wrap;
  word-break: break-word;
  color: #111;
}
.cp-article-head {
  font-weight: 700;
}
.cp-spacer {
  height: 12px;
}
.cp-fill {
  border-bottom: 1px solid #1f2937;
  padding: 0 6px 1px;
  color: #0f3a8a;
  background: rgba(59, 130, 246, 0.06);
  border-radius: 2px 2px 0 0;
}
.cp-fill.is-empty {
  color: #d97706;
  background: rgba(245, 158, 11, 0.1);
  border-bottom: 1px dashed #d97706;
  font-size: 12px;
}
.cp-empty-hint {
  color: #d97706;
  font-size: 12px;
}
.cp-rent-table {
  width: 100%;
  border-collapse: collapse;
  margin: 10px 0 12px;
  font-size: 13.5px;
  color: #111;
}
.cp-rent-table th,
.cp-rent-table td {
  border: 1px solid #1f2937;
  padding: 8px 10px;
  text-align: center;
  vertical-align: middle;
  font-weight: 400;
}
.cp-rent-table tbody td {
  color: #0f3a8a;
  background: rgba(59, 130, 246, 0.03);
}
.col-period { width: 48%; }
.col-lower { width: 18%; }
.col-upper { width: 34%; }

@media (max-width: 768px) {
  .paper-stage { padding: 8px; }
  .contract-paper,
  .paper-stage.is-compact .contract-paper { padding: 18px 16px 24px; }
  .cp-title { font-size: 18px; }
  .cp-line { font-size: 13px; line-height: 1.75; }
  .cp-rent-table { font-size: 12px; }
  .cp-rent-table th, .cp-rent-table td { padding: 6px 4px; }
}
</style>
