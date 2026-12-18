<template>
  <div class="page-container">
    <!-- 分类页签 -->
    <div class="cat-bar">
      <button type="button" class="cat-pill" :class="{ active: activeCategory === 'all' }" @click="activeCategory = 'all'">
        <span>全部模板</span>
        <span class="pill-count">{{ list.length }}</span>
      </button>
      <button v-for="cat in CATEGORIES" :key="cat" type="button" class="cat-pill"
              :class="{ active: activeCategory === cat }" @click="activeCategory = cat">
        <span>{{ cat }}</span>
        <span class="pill-count">{{ categoryCounts[cat] || 0 }}</span>
      </button>
    </div>

    <div class="table-card">
      <div class="toolbar">
        <el-button type="primary" @click="openDialog(null)"><el-icon><Plus /></el-icon>新增合同模板</el-button>
        <el-input v-model="keyword" placeholder="搜索模板名称 / 版本号 / 适用说明" clearable style="width: 260px" />
        <el-select v-model="statusFilter" placeholder="全部状态" clearable style="width: 120px">
          <el-option label="启用" :value="1" />
          <el-option label="停用" :value="0" />
        </el-select>
        <span class="toolbar-tip">支持在线维护带占位符的合同正文，新建简易/正式合同时自动填充房号、租期、面积、租金大小写并一键导出 Word/PDF。</span>
      </div>

      <el-table :data="viewRows" v-loading="loading" border stripe size="small" row-key="id">
        <el-table-column type="index" label="序号" width="55" align="center" />
        <el-table-column label="模板名称" min-width="230" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="name-cell">
              <span class="tpl-name">{{ row.name }}</span>
              <el-tag v-if="row.isDefault === 1" type="warning" size="small" effect="dark">默认</el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="模板分类" width="105" align="center">
          <template #default="{ row }">
            <el-tag :type="categoryTagType(row.category)" size="small">{{ row.category }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="versionTag" label="版本号" width="84" align="center" />
        <el-table-column label="模板正文" width="145" align="center">
          <template #default="{ row }">
            <el-button v-if="row.content && row.content.trim()" link type="success" @click="openPreview(row)">
              <el-icon><Document /></el-icon>已配正文 · 预览
            </el-button>
            <el-button v-else link type="info" @click="openDialog(row)">未配正文，去编辑</el-button>
          </template>
        </el-table-column>
        <el-table-column prop="applicableScope" label="适用说明" min-width="180" show-overflow-tooltip />
        <el-table-column label="模板附件（点击下载）" min-width="210">
          <template #default="{ row }">
            <div v-if="row.files?.length" class="tpl-files">
              <div v-for="file in row.files" :key="file.id" class="tpl-file-item">
                <el-button link type="primary" :loading="downloadingId === file.id" @click="downloadFile(file)">
                  <el-icon><Download /></el-icon>
                  <span class="tpl-file-name" :title="file.originalName">{{ file.originalName }}</span>
                </el-button>
              </div>
            </div>
            <el-button v-else link type="info" @click="openFiles(row)">上传附件</el-button>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="76" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? '启用' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="updateTime" label="更新时间" width="155" />
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.content && row.content.trim()" link type="success" @click="openPreview(row)">预览</el-button>
            <el-button link type="primary" @click="openDialog(row)">编辑正文</el-button>
            <el-button link type="primary" @click="openFiles(row)">附件</el-button>
            <el-popconfirm title="确认删除该合同模板?" @confirm="remove(row)">
              <template #reference><el-button link type="danger">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 新增/编辑模板弹窗（支持正文编辑 + 占位符一键插入 + Word 导入 + 实时 A4 预览） -->
    <el-dialog v-model="dialog.visible" :title="form.id ? `编辑合同模板 · ${form.name || ''}` : '新增合同模板'"
               width="1120px" top="3vh" destroy-on-close :close-on-click-modal="false">
      <el-tabs v-model="dialog.tab" class="tpl-tabs">
        <el-tab-pane label="模板正文与基础设置" name="edit">
          <div class="tpl-editor-grid">
            <div class="tpl-meta-col">
              <el-form :model="form" label-width="102px" size="small">
                <el-form-item label="模板名称" required>
                  <el-input v-model="form.name" placeholder="如：租赁合同（注册公司标准模板）" />
                </el-form-item>
                <el-row :gutter="10">
                  <el-col :span="12">
                    <el-form-item label="模板分类" required>
                      <el-select v-model="form.category" style="width: 100%">
                        <el-option v-for="cat in CATEGORIES" :key="cat" :label="cat" :value="cat" />
                      </el-select>
                    </el-form-item>
                  </el-col>
                  <el-col :span="12">
                    <el-form-item label="版本号">
                      <el-input v-model="form.versionTag" placeholder="如 V1.0" />
                    </el-form-item>
                  </el-col>
                </el-row>
                <el-form-item label="默认甲方">
                  <el-input v-model="form.defaultLessor" placeholder="如：广州市昌记供应链有限公司" />
                </el-form-item>
                <el-form-item label="默认地址前缀">
                  <el-input v-model="form.defaultAddressPrefix" placeholder="如：广州市花都区炭步镇茶塘路5号" />
                </el-form-item>
                <el-row :gutter="10">
                  <el-col :span="12">
                    <el-form-item label="默认用途">
                      <el-input v-model="form.defaultUsage" placeholder="如：仓配" />
                    </el-form-item>
                  </el-col>
                  <el-col :span="12">
                    <el-form-item label="设为默认模板">
                      <el-switch v-model="form.isDefault" :active-value="1" :inactive-value="0" />
                    </el-form-item>
                  </el-col>
                </el-row>
                <el-form-item label="适用说明">
                  <el-input v-model="form.applicableScope" placeholder="如：适用于注册公司批量签署租赁合同" />
                </el-form-item>
                <el-row :gutter="10">
                  <el-col :span="12">
                    <el-form-item label="排序">
                      <el-input-number v-model="form.sort" :min="0" style="width: 100%" />
                    </el-form-item>
                  </el-col>
                  <el-col :span="12">
                    <el-form-item label="状态">
                      <el-radio-group v-model="form.status">
                        <el-radio :value="1">启用</el-radio>
                        <el-radio :value="0">停用</el-radio>
                      </el-radio-group>
                    </el-form-item>
                  </el-col>
                </el-row>
                <el-form-item label="修订备注">
                  <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="可记录本次模板修订要点" />
                </el-form-item>
                <el-form-item label="原件附件">
                  <FileUpload v-model="formFiles" biz-type="contract_template" :biz-id="form.id || undefined"
                              accept=".doc,.docx,.pdf,.xls,.xlsx,.zip,.rar" />
                </el-form-item>
              </el-form>
            </div>

            <div class="tpl-body-col">
              <div class="body-head">
                <span class="body-head__title">合同正文内容（新建合同时自动填充 <code v-pre>{{占位符}}</code>）</span>
                <div class="body-head__btns">
                  <el-button size="small" plain @click="loadStandardTemplate">套用标准租赁范本</el-button>
                  <el-button size="small" plain :loading="importingDocx" @click="triggerDocxImport">
                    <el-icon><Upload /></el-icon>从 Word 导入正文
                  </el-button>
                  <el-button size="small" type="primary" plain @click="insertAtCursor(RENT_TABLE_TOKEN)">+ 插入租金表</el-button>
                  <el-button size="small" type="success" plain @click="insertAtCursor(SIGNATURE_BLOCK_TOKEN)">+ 插入双栏签章区</el-button>
                  <input ref="docxInputRef" type="file" accept=".docx" hidden @change="onDocxSelected" />
                </div>
              </div>

              <!-- 点击插入标准占位符 -->
              <div class="placeholder-panel">
                <div class="placeholder-hint">点击下方字段即可插入到光标处，新建合同时将自动填充：</div>
                <div class="placeholder-chips">
                  <button v-for="ph in CONTRACT_PLACEHOLDERS" :key="ph.key" type="button" class="ph-chip"
                          :title="`插入 {{${ph.key}}}（示例：${ph.sample || '手填'}）`"
                          @click="insertAtCursor(`{{${ph.key}}}`)">
                    {{ ph.label }}
                  </button>
                </div>
              </div>

              <el-input
                ref="bodyInputRef"
                v-model="form.content"
                type="textarea"
                :rows="19"
                class="body-textarea"
                placeholder="请输入或导入合同正文。第一行为合同标题（如：租赁合同），支持使用 {{propertyAddress}}、{{rentArea}}、[[租金表]] 等自动填充标记。"
              />
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane label="示例效果预览（A4 排版）" name="preview">
          <div class="sample-switch-bar">
            <span>示例乙方主体：</span>
            <el-radio-group v-model="sampleLesseeType" size="small">
              <el-radio-button value="PERSONAL">个人（姓名 / 身份证）</el-radio-button>
              <el-radio-button value="COMPANY">公司（公司名称 / 信用代码 / 法人）</el-radio-button>
            </el-radio-group>
          </div>
          <div class="preview-pane-box">
            <ContractPaperPreview
              :source-text="form.content || STANDARD_LEASE_TEMPLATE"
              :vars="editorSampleVars"
              :filename="`${form.name || '租赁合同模板'}_示例`"
              title-label="示例数据自动填充预览"
              subtitle="可切换个人/公司查看右侧签章区排版效果"
            />
          </div>
        </el-tab-pane>
      </el-tabs>

      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="save">保存模板</el-button>
      </template>
    </el-dialog>

    <!-- 独立预览弹窗 -->
    <el-dialog v-model="previewDlg.visible" :title="`合同模板效果预览 · ${previewDlg.row?.name || ''}`"
               width="900px" top="3vh" destroy-on-close>
      <div class="sample-switch-bar">
        <span>示例乙方主体：</span>
        <el-radio-group v-model="sampleLesseeType" size="small">
          <el-radio-button value="PERSONAL">个人（姓名 / 身份证）</el-radio-button>
          <el-radio-button value="COMPANY">公司（公司名称 / 信用代码 / 法人）</el-radio-button>
        </el-radio-group>
      </div>
      <div class="preview-pane-box">
        <ContractPaperPreview
          :source-text="previewDlg.row?.content || STANDARD_LEASE_TEMPLATE"
          :vars="previewSampleVars"
          :filename="`${previewDlg.row?.name || '租赁合同模板'}_示例`"
          title-label="模板正文示例效果"
          subtitle="新建合同时将按输入字段与个人/公司主体自动生成双栏签章与租金表"
        />
      </div>
    </el-dialog>

    <!-- 模板文件快速管理弹窗 -->
    <el-dialog v-model="fileDialog.visible" :title="`模板文件 · ${fileDialog.row?.name || ''}`"
               width="580px" @closed="onFileDialogClosed">
      <el-alert type="info" :closable="false" show-icon>
        支持上传 Word（.doc/.docx）、PDF、Excel 等标准模板文件，可同时保留多份或新版文件。
      </el-alert>
      <div class="attach-uploader">
        <FileUpload v-model="dialogFiles" biz-type="contract_template" :biz-id="fileDialog.row?.id"
                    accept=".doc,.docx,.pdf,.xls,.xlsx,.zip,.rar" />
      </div>
      <div v-if="dialogFiles.length" class="attach-downloads">
        <div v-for="file in dialogFiles" :key="file.id" class="attach-download">
          <span class="attach-name" :title="file.originalName || file.name">{{ file.originalName || file.name }}</span>
          <el-button link type="primary" :loading="downloadingId === file.id" @click="downloadFile(file)">下载模板</el-button>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Document, Download, Plus, Upload } from '@element-plus/icons-vue'
import { contractTemplateApi } from '@/api/contract'
import { fileApi } from '@/api/file'
import { startFileDownload } from '@/utils/fileDownload'
import {
  CONTRACT_PLACEHOLDERS,
  DEFAULT_ADDRESS_PREFIX,
  DEFAULT_LESSOR,
  DEFAULT_USAGE,
  LESSEE_PERSONAL,
  RENT_TABLE_TOKEN,
  SIGNATURE_BLOCK_TOKEN,
  STANDARD_LEASE_TEMPLATE,
  buildSampleVars
} from '@/utils/contractTemplate'
import FileUpload from '@/components/FileUpload.vue'
import ContractPaperPreview from './components/ContractPaperPreview.vue'

const CATEGORIES = ['租赁合同', '物业合同', '简易合同', '补充协议', '退租协议', '其他模板']
const loading = ref(false)
const list = ref([])
const activeCategory = ref('all')
const keyword = ref('')
const statusFilter = ref(null)
const downloadingId = ref(null)

const categoryCounts = computed(() => {
  const map = {}
  for (const r of list.value) map[r.category] = (map[r.category] || 0) + 1
  return map
})

const viewRows = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return list.value.filter((r) => {
    if (activeCategory.value !== 'all' && r.category !== activeCategory.value) return false
    if (statusFilter.value != null && Number(r.status) !== Number(statusFilter.value)) return false
    if (!kw) return true
    return `${r.name || ''} ${r.category || ''} ${r.versionTag || ''} ${r.applicableScope || ''} ${r.remark || ''}`
      .toLowerCase().includes(kw)
  })
})

function categoryTagType(cat) {
  return {
    租赁合同: 'primary',
    物业合同: 'success',
    简易合同: 'warning',
    补充协议: 'danger',
    退租协议: 'info'
  }[cat] || ''
}

async function load() {
  loading.value = true
  try {
    list.value = await contractTemplateApi.list() || []
  } finally {
    loading.value = false
  }
}

const dialog = reactive({ visible: false, saving: false, tab: 'edit' })
const form = reactive({})
const formFiles = ref([])
const bodyInputRef = ref(null)
const docxInputRef = ref(null)
const importingDocx = ref(false)
const sampleLesseeType = ref(LESSEE_PERSONAL)

const editorSampleVars = computed(() => buildSampleVars(form, sampleLesseeType.value))

async function openDialog(row) {
  formFiles.value = []
  dialog.tab = 'edit'
  if (row) {
    Object.assign(form, {
      ...row,
      content: row.content || '',
      defaultLessor: row.defaultLessor || DEFAULT_LESSOR,
      defaultAddressPrefix: row.defaultAddressPrefix || DEFAULT_ADDRESS_PREFIX,
      defaultUsage: row.defaultUsage || DEFAULT_USAGE,
      isDefault: row.isDefault ?? 0
    })
    dialog.visible = true
    try { formFiles.value = await fileApi.list('contract_template', row.id) || [] } catch { /* ignore */ }
  } else {
    Object.assign(form, {
      id: null,
      name: '',
      category: activeCategory.value === 'all' ? '简易合同' : activeCategory.value,
      versionTag: 'V1.0',
      applicableScope: '',
      defaultLessor: DEFAULT_LESSOR,
      defaultAddressPrefix: DEFAULT_ADDRESS_PREFIX,
      defaultUsage: DEFAULT_USAGE,
      isDefault: 0,
      status: 1,
      sort: 10,
      remark: '',
      content: STANDARD_LEASE_TEMPLATE
    })
    dialog.visible = true
  }
}

function loadStandardTemplate() {
  form.content = STANDARD_LEASE_TEMPLATE
  if (!form.defaultLessor) form.defaultLessor = DEFAULT_LESSOR
  if (!form.defaultAddressPrefix) form.defaultAddressPrefix = DEFAULT_ADDRESS_PREFIX
  if (!form.defaultUsage) form.defaultUsage = DEFAULT_USAGE
  ElMessage.success('已载入标准《租赁合同》正文与占位符')
}

function insertAtCursor(token) {
  const textarea = bodyInputRef.value?.textarea || bodyInputRef.value?.$el?.querySelector('textarea')
  const cur = form.content || ''
  if (!textarea) {
    form.content = cur + token
    return
  }
  const start = textarea.selectionStart ?? cur.length
  const end = textarea.selectionEnd ?? cur.length
  form.content = cur.slice(0, start) + token + cur.slice(end)
  nextTick(() => {
    textarea.focus()
    const pos = start + token.length
    textarea.setSelectionRange(pos, pos)
  })
}

function triggerDocxImport() {
  docxInputRef.value?.click()
}

async function onDocxSelected(event) {
  const file = event.target.files?.[0]
  event.target.value = ''
  if (!file) return
  importingDocx.value = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    const res = await contractTemplateApi.importDocx(fd)
    if (res?.content) {
      form.content = res.content
      ElMessage.success('已从 Word 提取合同正文，可继续替换变动位置为占位符')
    }
  } finally {
    importingDocx.value = false
  }
}

async function save() {
  if (!form.name?.trim()) return ElMessage.warning('请填写模板名称')
  if (!form.category) return ElMessage.warning('请选择模板分类')
  dialog.saving = true
  try {
    const saved = form.id
      ? await contractTemplateApi.update({ ...form })
      : await contractTemplateApi.add({ ...form })
    const savedId = saved?.id || form.id
    const pendingIds = (formFiles.value || []).filter((f) => f && f.id && !f.bizId).map((f) => f.id)
    if (savedId && pendingIds.length) {
      await fileApi.attachVerified('contract_template', savedId, pendingIds)
    }
    ElMessage.success('合同模板保存成功')
    dialog.visible = false
    await load()
  } finally {
    dialog.saving = false
  }
}

async function remove(row) {
  await contractTemplateApi.remove(row.id)
  ElMessage.success('已删除')
  await load()
}

const previewDlg = reactive({ visible: false, row: null })
const previewSampleVars = computed(() => buildSampleVars(previewDlg.row, sampleLesseeType.value))
function openPreview(row) {
  previewDlg.row = row
  previewDlg.visible = true
}

const fileDialog = reactive({ visible: false, row: null })
const dialogFiles = ref([])

async function openFiles(row) {
  fileDialog.row = row
  fileDialog.visible = true
  dialogFiles.value = []
  try {
    dialogFiles.value = await fileApi.list('contract_template', row.id) || []
  } catch {
    ElMessage.error('文件加载失败')
  }
}
function onFileDialogClosed() {
  fileDialog.row = null
  dialogFiles.value = []
  load()
}
async function downloadFile(file) {
  downloadingId.value = file.id
  try {
    await startFileDownload(file.id, file.originalName || file.name || '合同模板')
  } catch {
    ElMessage.error('下载失败')
  } finally {
    downloadingId.value = null
  }
}

onMounted(load)
</script>

<style scoped>
.cat-bar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.cat-pill {
  display: inline-flex; align-items: center; gap: 6px; padding: 6px 13px;
  border-radius: 999px; border: 1px solid var(--el-border-color); background: var(--el-fill-color-blank);
  color: var(--el-text-color-regular); font-size: 13px; cursor: pointer; transition: all .15s;
}
.cat-pill:hover { border-color: var(--el-color-primary); color: var(--el-color-primary); }
.cat-pill.active { background: var(--el-color-primary); border-color: var(--el-color-primary); color: #fff; font-weight: 600; }
.pill-count { font-size: 11px; padding: 1px 6px; border-radius: 999px; background: rgba(0, 0, 0, .08); }
.cat-pill.active .pill-count { background: rgba(255, 255, 255, .24); }

.toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.toolbar-tip { font-size: 12px; color: var(--el-text-color-secondary); }
.name-cell { display: flex; align-items: center; gap: 6px; }
.tpl-name { font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tpl-files { display: flex; flex-direction: column; gap: 4px; }
.tpl-file-item { display: flex; align-items: center; }
.tpl-file-name { max-width: 210px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; margin-left: 4px; }
.attach-uploader { margin-top: 14px; }
.attach-downloads { margin-top: 12px; border-top: 1px solid var(--el-border-color-lighter); }
.attach-download { display: flex; align-items: center; gap: 10px; padding: 8px 0; }
.attach-name { flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.tpl-editor-grid {
  display: grid;
  grid-template-columns: 370px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.tpl-meta-col {
  padding-right: 12px;
  border-right: 1px solid var(--el-border-color-lighter);
}
.tpl-body-col {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.body-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.body-head__title {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.body-head__btns {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.placeholder-panel {
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--el-border-color-lighter);
}
.placeholder-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-bottom: 6px;
}
.placeholder-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.ph-chip {
  padding: 3px 8px;
  border-radius: 4px;
  border: 1px solid var(--el-color-primary-light-5);
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font-size: 12px;
  cursor: pointer;
  transition: all .15s;
}
.ph-chip:hover {
  background: var(--el-color-primary);
  color: #fff;
}
.body-textarea :deep(textarea) {
  font-family: "SimSun", "Songti SC", "Microsoft YaHei", monospace;
  font-size: 13.5px;
  line-height: 1.7;
}
.preview-pane-box {
  height: 70vh;
  min-height: 440px;
}
.sample-switch-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 13px;
}

@media (max-width: 960px) {
  .tpl-editor-grid {
    grid-template-columns: 1fr;
  }
  .tpl-meta-col {
    padding-right: 0;
    border-right: none;
    border-bottom: 1px solid var(--el-border-color-lighter);
    padding-bottom: 12px;
  }
}
</style>
