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
      <div ref="paperRef" class="contract-paper" :class="{ 'is-exporting': exportingPdf }">
        <div v-if="vars?.contractNo" class="cp-contract-no">合同编号：{{ vars.contractNo }}</div>

        <template v-for="(block, idx) in blocks" :key="idx">
          <div v-if="block.type === 'title'" class="cp-title-wrap">
            <h1 class="cp-title">{{ block.text }}</h1>
            <div class="cp-title-rule" />
          </div>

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

          <div v-else-if="block.type === 'signatureBlock'" class="cp-sign-section">
            <div class="cp-sign-divider" />
            <div class="cp-sign-grid">
              <div class="cp-sign-col">
                <div v-for="(item, rIdx) in block.left" :key="rIdx" class="cp-sign-row" :class="{ 'is-primary': item.isPrimary }">
                  <span class="cp-sign-label">{{ item.label }}</span>
                  <span v-if="item.isDate" class="cp-sign-date">{{ item.value }}</span>
                  <span v-else class="cp-sign-val" :class="{ 'is-blank': !item.value }">{{ item.value || '\u00A0' }}</span>
                </div>
              </div>
              <div class="cp-sign-col">
                <div v-for="(item, rIdx) in block.right" :key="rIdx" class="cp-sign-row" :class="{ 'is-primary': item.isPrimary }">
                  <span class="cp-sign-label">{{ item.label }}</span>
                  <span v-if="item.isDate" class="cp-sign-date">{{ item.value }}</span>
                  <span v-else class="cp-sign-val" :class="{ 'is-blank': !item.value }">{{ item.value || '\u00A0' }}</span>
                </div>
              </div>
            </div>
          </div>

          <p v-else-if="block.type === 'article'" class="cp-line cp-article">
            <strong class="cp-article-head">{{ block.head }}</strong>
            <template v-for="(seg, sIdx) in block.segments" :key="sIdx">
              <span v-if="seg.isVar && seg.underline" class="cp-fill" :class="{ 'is-empty': seg.empty }">{{ seg.empty ? '\u00A0\u00A0\u00A0\u00A0\u00A0\u00A0' : seg.text }}</span>
              <span v-else>{{ seg.text }}</span>
            </template>
          </p>

          <p v-else-if="block.type === 'party'" class="cp-line cp-party">
            <template v-for="(seg, sIdx) in block.segments" :key="sIdx">
              <span v-if="seg.isVar && seg.underline" class="cp-fill cp-fill--wide" :class="{ 'is-empty': seg.empty }">{{ seg.empty ? '\u00A0\u00A0\u00A0\u00A0\u00A0\u00A0\u00A0\u00A0' : seg.text }}</span>
              <span v-else>{{ seg.text }}</span>
            </template>
          </p>

          <p v-else class="cp-line">
            <template v-for="(seg, sIdx) in block.segments" :key="sIdx">
              <span v-if="seg.isVar && seg.underline" class="cp-fill" :class="{ 'is-empty': seg.empty }">{{ seg.empty ? '\u00A0\u00A0\u00A0\u00A0\u00A0\u00A0' : seg.text }}</span>
              <span v-else>{{ seg.text }}</span>
            </template>
          </p>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'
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
const exportingPdf = ref(false)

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
  exportingPdf.value = true
  try {
    await nextTick()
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
    exportingPdf.value = false
    pdfLoading.value = false
  }
}

function handlePrint() {
  const el = paperRef.value
  if (!el) return
  const win = window.open('', '_blank', 'width=920,height=1040')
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
  @page { size: A4; margin: 20mm 22mm; }
  body { margin: 0; padding: 0; font-family: "SimSun", "Songti SC", "STSong", "Noto Serif CJK SC", serif; color: #111; background: #fff; }
  .cp-contract-no { text-align: right; font-size: 12px; color: #555; margin-bottom: 6px; letter-spacing: 0.5px; }
  .cp-title-wrap { text-align: center; margin-bottom: 22px; }
  .cp-title { font-family: "SimHei", "PingFang SC", "Microsoft YaHei", sans-serif; font-size: 24px; font-weight: 700; margin: 0 0 12px; letter-spacing: 0.45em; padding-left: 0.45em; }
  .cp-title-rule { height: 2px; border-top: 1.5px solid #111; border-bottom: 0.5px solid #111; }
  .cp-line { margin: 0 0 8px; font-size: 14.5px; line-height: 1.95; text-indent: 2em; text-align: justify; white-space: pre-wrap; word-break: break-word; }
  .cp-article { margin-top: 12px; }
  .cp-article-head { font-weight: 700; }
  .cp-party { line-height: 2.1; margin-bottom: 6px; }
  .cp-spacer { height: 10px; }
  .cp-fill { border-bottom: 1px solid #111; padding: 0 8px 1px; display: inline; }
  .cp-fill--wide { display: inline-block; min-width: 240px; text-indent: 0; padding: 0 10px 1px; }
  .cp-fill.is-empty { color: transparent; min-width: 72px; display: inline-block; text-indent: 0; }
  .cp-empty-hint { color: transparent; }
  .cp-rent-table { width: 100%; border-collapse: collapse; margin: 12px 0 14px; font-size: 14px; break-inside: avoid; }
  .cp-rent-table th, .cp-rent-table td { border: 1px solid #111; padding: 9px 10px; text-align: center; vertical-align: middle; }
  .cp-rent-table thead th { background: #f3f4f6; font-weight: 700; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
  .col-period { width: 48%; }
  .col-lower { width: 18%; }
  .col-upper { width: 34%; }
  .cp-sign-section { margin-top: 28px; break-inside: avoid; }
  .cp-sign-divider { border-top: 1px solid #d1d5db; margin-bottom: 20px; }
  .cp-sign-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 28px; }
  .cp-sign-col { display: flex; flex-direction: column; gap: 16px; }
  .cp-sign-row { display: flex; align-items: baseline; font-size: 14px; line-height: 1.7; }
  .cp-sign-row.is-primary .cp-sign-label { font-weight: 700; }
  .cp-sign-label { white-space: nowrap; flex-shrink: 0; }
  .cp-sign-val { flex: 1; border-bottom: 1px solid #111; padding: 0 6px 1px; min-height: 20px; word-break: break-all; }
  .cp-sign-date { letter-spacing: 1px; }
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
  padding: 20px;
  background: #e5e9f0;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 0 0 8px 8px;
}
.paper-stage.is-compact {
  padding: 14px;
}
.contract-paper {
  max-width: 740px;
  margin: 0 auto;
  padding: 46px 52px 60px;
  background: #fff;
  color: #111827;
  box-shadow: 0 6px 24px rgba(15, 23, 42, 0.12);
  border-radius: 2px;
  font-family: "SimSun", "Songti SC", "STSong", "Noto Serif CJK SC", Georgia, serif;
}
.paper-stage.is-compact .contract-paper {
  padding: 32px 38px 46px;
}
.cp-contract-no {
  text-align: right;
  font-size: 12px;
  color: #6b7280;
  margin-bottom: 6px;
  letter-spacing: 0.5px;
}
.cp-title-wrap {
  text-align: center;
  margin-bottom: 22px;
}
.cp-title {
  font-family: "SimHei", "PingFang SC", "Microsoft YaHei", sans-serif;
  font-size: 23px;
  font-weight: 700;
  letter-spacing: 0.45em;
  padding-left: 0.45em;
  margin: 0 0 12px;
  color: #111;
}
.cp-title-rule {
  height: 2px;
  border-top: 1.5px solid #1f2937;
  border-bottom: 0.5px solid #1f2937;
}
.cp-line {
  margin: 0 0 8px;
  font-size: 14px;
  line-height: 1.92;
  text-indent: 2em;
  text-align: justify;
  white-space: pre-wrap;
  word-break: break-word;
  color: #111827;
}
.cp-article {
  margin-top: 12px;
}
.cp-article-head {
  font-weight: 700;
  color: #111;
}
.cp-party {
  line-height: 2.05;
  margin-bottom: 6px;
}
.cp-spacer {
  height: 10px;
}
.cp-fill {
  border-bottom: 1px solid #1f2937;
  padding: 0 8px 1px;
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.05);
  border-radius: 2px 2px 0 0;
}
.cp-fill--wide {
  display: inline-block;
  min-width: 220px;
  text-indent: 0;
  padding: 0 10px 1px;
}
.cp-fill.is-empty {
  display: inline-block;
  min-width: 68px;
  text-indent: 0;
  background: rgba(245, 158, 11, 0.08);
  border-bottom: 1px solid #9ca3af;
}
.cp-empty-hint {
  color: #9ca3af;
  font-size: 12px;
}
.cp-rent-table {
  width: 100%;
  border-collapse: collapse;
  margin: 12px 0 14px;
  font-size: 13.5px;
  color: #111;
}
.cp-rent-table th,
.cp-rent-table td {
  border: 1px solid #1f2937;
  padding: 9px 10px;
  text-align: center;
  vertical-align: middle;
}
.cp-rent-table thead th {
  background: #f3f4f6;
  font-weight: 700;
  color: #111;
}
.cp-rent-table tbody td {
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.025);
  min-height: 36px;
}
.col-period { width: 48%; }
.col-lower { width: 18%; }
.col-upper { width: 34%; }

/* 正规左右双栏签章区 */
.cp-sign-section {
  margin-top: 26px;
  padding-bottom: 16px;
}
.cp-sign-divider {
  border-top: 1px solid #d1d5db;
  margin-bottom: 20px;
}
.cp-sign-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 28px;
}
.cp-sign-col {
  display: flex;
  flex-direction: column;
  gap: 15px;
}
.cp-sign-row {
  display: flex;
  align-items: baseline;
  font-size: 13.5px;
  line-height: 1.7;
  color: #111;
}
.cp-sign-row.is-primary .cp-sign-label {
  font-weight: 700;
}
.cp-sign-label {
  white-space: nowrap;
  flex-shrink: 0;
}
.cp-sign-val {
  flex: 1;
  min-width: 60px;
  border-bottom: 1px solid #1f2937;
  padding: 0 6px 1px;
  color: #1d4ed8;
  word-break: break-all;
}
.cp-sign-val.is-blank {
  color: transparent;
}
.cp-sign-date {
  letter-spacing: 1px;
  color: #111;
}

/* PDF 导出瞬间切换为纯黑白公文质感 */
.contract-paper.is-exporting .cp-fill,
.contract-paper.is-exporting .cp-rent-table tbody td,
.contract-paper.is-exporting .cp-sign-val {
  color: #111 !important;
  background: transparent !important;
}
.contract-paper.is-exporting .cp-fill.is-empty,
.contract-paper.is-exporting .cp-empty-hint {
  color: transparent !important;
  background: transparent !important;
  border-bottom-color: #111 !important;
}

@media (max-width: 768px) {
  .paper-stage { padding: 8px; }
  .contract-paper,
  .paper-stage.is-compact .contract-paper { padding: 20px 18px 28px; }
  .cp-title { font-size: 19px; letter-spacing: 0.3em; padding-left: 0.3em; }
  .cp-line { font-size: 13px; line-height: 1.8; }
  .cp-fill--wide { min-width: 140px; }
  .cp-rent-table { font-size: 12px; }
  .cp-rent-table th, .cp-rent-table td { padding: 6px 4px; }
  .cp-sign-grid { grid-template-columns: 1fr; gap: 22px; }
}
</style>
