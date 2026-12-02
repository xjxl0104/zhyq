<template>
  <div class="report-panel">
    <!-- 顶部操作栏 -->
    <div class="rp-toolbar">
      <div class="rp-left">
        <el-date-picker
          v-model="filterDate"
          type="date"
          size="small"
          value-format="YYYY-MM-DD"
          placeholder="全部日期（可按日筛选）"
          clearable
          style="width: 175px"
        />
        <el-button-group size="small">
          <el-button :type="!filterDate ? 'primary' : 'default'" @click="filterDate = ''">全部日期</el-button>
          <el-button :type="filterDate === todayStr ? 'primary' : 'default'" @click="filterDate = todayStr">今天</el-button>
        </el-button-group>
        <el-button size="small" @click="loadReports">刷新列表</el-button>
      </div>
      <div class="rp-right">
        <el-button size="small" plain type="primary" @click="openTemplateMgr">配置报告模板</el-button>
        <el-button size="small" type="primary" @click="openGenerateDialog">生成巡检报告</el-button>
      </div>
    </div>

    <!-- 简明提示 -->
    <div class="rp-tip">
      <span>支持按单选、多选或一键全选巡检班次生成{{ moduleTitle }}报告，同一天可按不同班次/时段生成多份独立编号报告并随时预览或打印归档。</span>
    </div>

    <!-- 巡检报告列表 -->
    <div class="rp-table-card" v-loading="loading">
      <div v-if="isMobile" class="rp-mobile-list">
        <div v-for="r in reportList" :key="r.id" class="rp-m-card">
          <div class="rp-m-head">
            <span class="rp-no">{{ r.reportNo }}</span>
            <el-tag size="small" effect="plain">{{ r.reportDate }}</el-tag>
          </div>
          <div class="rp-m-title">{{ r.title }}</div>
          <div class="rp-m-meta">
            模板：{{ r.templateName || '-' }} · 班次 {{ r.taskCount }}（已完成 {{ r.completedCount }}）
            <span v-if="r.issueCount > 0" class="rp-issue"> · 异常 {{ r.issueCount }}</span>
          </div>
          <div class="rp-m-meta">生成：{{ r.creatorName || '-' }} · {{ r.createTime }}</div>
          <div class="rp-m-actions">
            <el-button size="small" type="primary" plain @click="openPreview(r.id)">查看 / 打印</el-button>
            <el-popconfirm title="确认删除该巡检报告？" @confirm="removeReport(r.id)">
              <template #reference>
                <el-button size="small" type="danger" plain>删除</el-button>
              </template>
            </el-popconfirm>
          </div>
        </div>
      </div>

      <el-table v-else :data="reportList" border stripe>
        <el-table-column prop="reportNo" label="报告编号" width="205">
          <template #default="{ row }">
            <span class="rp-no">{{ row.reportNo }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="reportDate" label="报告日期" width="115" align="center" />
        <el-table-column prop="title" label="报告标题" min-width="240" show-overflow-tooltip />
        <el-table-column prop="templateName" label="报告模板" width="175" show-overflow-tooltip />
        <el-table-column label="班次与异常" width="175" align="center">
          <template #default="{ row }">
            <span>{{ row.completedCount }}/{{ row.taskCount }} 班次完成</span>
            <el-tag v-if="row.issueCount > 0" type="warning" size="small" style="margin-left: 6px">异常 {{ row.issueCount }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="creatorName" label="生成人" width="95" align="center" />
        <el-table-column prop="createTime" label="生成时间" width="160" align="center" />
        <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
        <el-table-column label="操作" width="145" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openPreview(row.id)">查看/打印</el-button>
            <el-popconfirm title="确认删除该巡检报告？" @confirm="removeReport(row.id)">
              <template #reference>
                <el-button link type="danger">删除</el-button>
              </template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>

      <div v-if="!loading && !reportList.length" class="rp-empty">
        暂无{{ moduleTitle }}报告，点击右上角「生成巡检报告」即可按班次生成每日多份巡检报告。
      </div>
    </div>

    <!-- ==================== 弹窗 1：生成巡检报告（单选 / 多选 / 全选班次） ==================== -->
    <el-dialog
      v-model="genDlg.visible"
      :title="`生成${moduleTitle}报告`"
      :width="isMobile ? '96vw' : '860px'"
      top="4vh"
      destroy-on-close
      append-to-body
    >
      <el-form :model="genDlg" label-width="88px" size="small">
        <el-row :gutter="12">
          <el-col :xs="24" :sm="8">
            <el-form-item label="巡检日期" required>
              <el-date-picker
                v-model="genDlg.reportDate"
                type="date"
                value-format="YYYY-MM-DD"
                :clearable="false"
                style="width: 100%"
                @change="loadDayShifts"
              />
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="8">
            <el-form-item label="报告模板" required>
              <el-select v-model="genDlg.templateId" style="width: 100%" placeholder="选择报告模板">
                <el-option
                  v-for="t in reportTemplates"
                  :key="t.id"
                  :label="`${t.name}${t.isDefault === 1 ? '（默认）' : ''}`"
                  :value="t.id"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="8">
            <el-form-item label="生成人">
              <el-input v-model="genDlg.creatorName" placeholder="选填，默认当前管理员" />
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="14">
            <el-form-item label="报告标题">
              <el-input v-model="genDlg.title" placeholder="留空则按所选报告模板自动生成（如：早班/白班/全天巡检报告）" />
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="10">
            <el-form-item label="报告备注">
              <el-input v-model="genDlg.remark" placeholder="选填，如：白班抽查、夜班交接" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>

      <div class="shift-pick-bar">
        <div class="sp-left">
          <span class="sp-title">选择纳入本份报告的巡检班次（支持单选 / 多选 / 全选）：</span>
          <el-tag type="primary" effect="plain" size="small">
            已选 {{ selectedShiftIds.length }} / {{ dayShifts.length }} 个班次
          </el-tag>
        </div>
        <div class="sp-actions">
          <el-button size="small" @click="selectAllShifts">一键全选</el-button>
          <el-button size="small" @click="selectCompletedShifts">仅选已完成</el-button>
          <el-button size="small" @click="clearShiftSelection">清空</el-button>
        </div>
      </div>

      <el-table
        ref="shiftTableRef"
        v-loading="genDlg.shiftsLoading"
        :data="dayShifts"
        border
        size="small"
        max-height="340"
        row-key="id"
        @selection-change="onShiftSelectionChange"
      >
        <el-table-column type="selection" width="46" align="center" />
        <el-table-column label="班次" width="115">
          <template #default="{ row }">{{ row.slotLabel }}</template>
        </el-table-column>
        <el-table-column label="巡检任务 / 区域" min-width="200">
          <template #default="{ row }">
            <div class="t-name">{{ row.templateName }}</div>
            <div class="t-sub">{{ row.area || '-' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="巡检人" width="120" show-overflow-tooltip>
          <template #default="{ row }">{{ row.inspectorName || '未指派' }}</template>
        </el-table-column>
        <el-table-column label="拍照进度" width="110" align="center">
          <template #default="{ row }">{{ row.completedItems || 0 }} / {{ row.totalItems || 0 }} 项</template>
        </el-table-column>
        <el-table-column label="异常" width="75" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.issueCount > 0" type="warning" size="small">{{ row.issueCount }}</el-tag>
            <span v-else class="t-sub">0</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.status === 'COMPLETED'" type="success" size="small" effect="dark">已完成</el-tag>
            <el-tag v-else-if="row.status === 'OVERDUE'" type="danger" size="small" effect="dark">已逾期</el-tag>
            <el-tag v-else type="danger" size="small" effect="plain">未完成</el-tag>
          </template>
        </el-table-column>
      </el-table>

      <div v-if="!genDlg.shiftsLoading && !dayShifts.length" class="rp-empty" style="padding: 18px 0">
        {{ genDlg.reportDate }} 暂无巡检班次，请先切换日期或在「固定模板与频率」配置巡检计划。
      </div>

      <template #footer>
        <el-button @click="genDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="genDlg.submitting" :disabled="!selectedShiftIds.length" @click="submitGenerate">
          生成巡检报告（已选 {{ selectedShiftIds.length }} 个班次）
        </el-button>
      </template>
    </el-dialog>

    <!-- ==================== 弹窗 2：报告模板配置管理 ==================== -->
    <el-dialog
      v-model="tplMgr.visible"
      :title="`${moduleTitle} · 报告模板配置`"
      :width="isMobile ? '96vw' : '820px'"
      top="5vh"
      destroy-on-close
      append-to-body
    >
      <div class="tpl-head">
        <span class="t-sub">可为「{{ moduleTitle }}」配置多套报告模板（如早晚班简报、全天标准日报、月度汇报模板）。</span>
        <el-button size="small" type="primary" @click="openTemplateEdit(null)">新建报告模板</el-button>
      </div>

      <el-table :data="reportTemplates" border size="small" v-loading="tplMgr.loading">
        <el-table-column prop="name" label="模板名称" min-width="160">
          <template #default="{ row }">
            <strong>{{ row.name }}</strong>
            <el-tag v-if="row.isDefault === 1" type="success" size="small" style="margin-left: 6px">默认</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reportTitle" label="标题格式" min-width="180" show-overflow-tooltip />
        <el-table-column prop="projectName" label="项目/园区" width="150" show-overflow-tooltip />
        <el-table-column label="报告内容项" width="175" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.includeSummary === 1" size="small" style="margin-right: 4px">汇总</el-tag>
            <el-tag v-if="row.includeIssues === 1" type="warning" size="small" style="margin-right: 4px">异常</el-tag>
            <el-tag v-if="row.includePhotos === 1" type="success" size="small">水印照</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openTemplateEdit(row)">编辑</el-button>
            <el-popconfirm title="确认删除该报告模板？" @confirm="removeTemplate(row.id)">
              <template #reference>
                <el-button link type="danger">删除</el-button>
              </template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 新建/编辑报告模板弹窗 -->
    <el-dialog
      v-model="tplEdit.visible"
      :title="tplEdit.form.id ? '编辑报告模板' : '新建报告模板'"
      :width="isMobile ? '94vw' : '600px'"
      append-to-body
      destroy-on-close
    >
      <el-form :model="tplEdit.form" label-width="105px" size="small">
        <el-form-item label="模板名称" required>
          <el-input v-model="tplEdit.form.name" placeholder="如：标准巡检日报模板 / 早班交接报告模板" />
        </el-form-item>
        <el-form-item label="报告标题格式">
          <el-input v-model="tplEdit.form.reportTitle" placeholder="支持变量：{projectName} {moduleName} {date} {seq}" />
          <div class="t-sub">示例：{projectName}{moduleName}报告（支持占位符 {projectName}、{moduleName}、{date}、{seq}）</div>
        </el-form-item>
        <el-row :gutter="10">
          <el-col :xs="24" :sm="12">
            <el-form-item label="出具单位">
              <el-input v-model="tplEdit.form.orgName" placeholder="如：园区物业服务中心" />
            </el-form-item>
          </el-col>
          <el-col :xs="24" :sm="12">
            <el-form-item label="项目/园区">
              <el-input v-model="tplEdit.form.projectName" placeholder="如：DI PARK 数智云仓产业园" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="包含板块">
          <el-checkbox v-model="tplEdit.form.includeSummary" :true-value="1" :false-value="0">巡检汇总统计</el-checkbox>
          <el-checkbox v-model="tplEdit.form.includeIssues" :true-value="1" :false-value="0">异常问题清单</el-checkbox>
          <el-checkbox v-model="tplEdit.form.includePhotos" :true-value="1" :false-value="0">现场水印照片</el-checkbox>
        </el-form-item>
        <el-form-item label="签字栏位">
          <el-input v-model="tplEdit.form.signRoles" placeholder="逗号分隔，如：巡检人,复核人,物业负责人" />
        </el-form-item>
        <el-form-item label="页脚说明">
          <el-input v-model="tplEdit.form.footerNote" type="textarea" :rows="2" placeholder="打印时展示在报告底部的说明文字" />
        </el-form-item>
        <el-form-item label="默认模板">
          <el-switch v-model="tplEdit.form.isDefault" :active-value="1" :inactive-value="0" active-text="设为本模块默认模板" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="tplEdit.visible = false">取消</el-button>
        <el-button type="primary" :loading="tplEdit.saving" @click="saveTemplate">保存模板</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 弹窗 3：巡检报告预览 & 打印 ==================== -->
    <el-dialog
      v-model="previewDlg.visible"
      :title="`巡检报告预览 · ${previewDlg.data?.reportNo || ''}`"
      :width="isMobile ? '98vw' : '960px'"
      top="3vh"
      destroy-on-close
      append-to-body
    >
      <div v-loading="previewDlg.loading" class="rpt-preview-wrap">
        <template v-if="previewDlg.data && previewDlg.data.snapshot">
          <div class="rpt-paper">
            <div class="rpt-header">
              <div class="rpt-org">{{ snap.template?.orgName || '园区物业服务中心' }}</div>
              <h2 class="rpt-title">{{ previewDlg.data.title }}</h2>
              <div class="rpt-meta-grid">
                <div><span>报告编号：</span><strong>{{ previewDlg.data.reportNo }}</strong></div>
                <div><span>归属日期：</span><strong>{{ previewDlg.data.reportDate }}</strong></div>
                <div><span>所属项目：</span>{{ snap.template?.projectName || '-' }}</div>
                <div><span>报告模板：</span>{{ previewDlg.data.templateName || '-' }}</div>
                <div><span>生成人：</span>{{ previewDlg.data.creatorName || '-' }}</div>
                <div><span>生成时间：</span>{{ snap.generatedAt || previewDlg.data.createTime }}</div>
              </div>
              <div v-if="previewDlg.data.remark" class="rpt-remark">备注：{{ previewDlg.data.remark }}</div>
            </div>

            <!-- 汇总统计 -->
            <div v-if="snap.template?.includeSummary !== false" class="rpt-kpi-row">
              <div class="rk-box"><span>纳入班次数</span><strong>{{ snap.summary?.taskCount ?? 0 }}</strong></div>
              <div class="rk-box ok"><span>已完成班次</span><strong>{{ snap.summary?.completedCount ?? 0 }}</strong></div>
              <div class="rk-box"><span>班次完成率</span><strong>{{ snap.summary?.completionRate ?? 0 }}%</strong></div>
              <div class="rk-box"><span>检查项完成</span><strong>{{ snap.summary?.checkedItems ?? 0 }} / {{ snap.summary?.totalItems ?? 0 }}</strong></div>
              <div class="rk-box warn"><span>发现异常项</span><strong>{{ snap.summary?.issueCount ?? 0 }}</strong></div>
            </div>

            <!-- 异常问题汇总 -->
            <div v-if="snap.template?.includeIssues !== false && (snap.issues || []).length" class="rpt-section">
              <h4>一、巡检异常问题汇总（共 {{ snap.issues.length }} 项）</h4>
              <el-table :data="snap.issues" border size="small">
                <el-table-column prop="slotLabel" label="班次" width="95" />
                <el-table-column prop="templateName" label="巡检任务" width="145" />
                <el-table-column prop="itemName" label="异常检查项" width="145" />
                <el-table-column prop="issueCategory" label="异常分类" width="105" />
                <el-table-column prop="issueDesc" label="问题描述" min-width="180" />
                <el-table-column prop="inspectorName" label="巡检人" width="95" />
                <el-table-column prop="workOrderCode" label="关联工单" width="125">
                  <template #default="{ row }">{{ row.workOrderCode || '-' }}</template>
                </el-table-column>
              </el-table>
            </div>

            <!-- 分班次明细 -->
            <div class="rpt-section">
              <h4>{{ (snap.template?.includeIssues !== false && (snap.issues || []).length) ? '二' : '一' }}、巡检班次与检查项明细</h4>
              <div v-for="(t, idx) in (snap.tasks || [])" :key="t.id || idx" class="rpt-task-block">
                <div class="rtb-head">
                  <div>
                    <strong>{{ idx + 1 }}. [{{ t.slotLabel }}] {{ t.templateName }}</strong>
                    <span class="t-sub"> · 区域：{{ t.area || '-' }} · 巡检人：{{ t.inspectorName || '未指派' }}</span>
                  </div>
                  <el-tag :type="t.status === 'COMPLETED' ? 'success' : 'danger'" size="small" effect="dark">
                    {{ statusText(t.status) }}（{{ t.completedItems }}/{{ t.totalItems }}）
                  </el-tag>
                </div>
                <el-table :data="t.items || []" border size="small">
                  <el-table-column prop="seqNo" label="#" width="44" align="center" />
                  <el-table-column prop="itemName" label="检查项" min-width="140" />
                  <el-table-column prop="areaPoint" label="点位" width="115" />
                  <el-table-column label="检查结果" width="95" align="center">
                    <template #default="{ row }">
                      <el-tag v-if="!row.checked" type="info" size="small">未打卡</el-tag>
                      <el-tag v-else-if="row.result === 'ABNORMAL'" type="danger" size="small">异常</el-tag>
                      <el-tag v-else type="success" size="small">正常</el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="打卡人 / 时间" width="155">
                    <template #default="{ row }">
                      <div v-if="row.checked">{{ row.capturedBy || '-' }}</div>
                      <div class="t-sub">{{ row.capturedTime || '-' }}</div>
                    </template>
                  </el-table-column>
                  <el-table-column label="异常说明 / 现场水印照" min-width="200">
                    <template #default="{ row }">
                      <div v-if="row.result === 'ABNORMAL'" class="rp-issue">
                        [{{ row.issueCategory || '异常' }}] {{ row.issueDesc || '-' }}
                      </div>
                      <div v-if="snap.template?.includePhotos !== false && (row.photos || []).length" class="rpt-photo-row">
                        <img
                          v-for="(p, pi) in row.photos"
                          :key="p.fileId || pi"
                          v-show="photoDataUrls[p.fileId]"
                          :src="photoDataUrls[p.fileId]"
                          class="rpt-thumb"
                          alt="现场水印照"
                          @click="zoomImg(photoDataUrls[p.fileId])"
                        />
                      </div>
                    </template>
                  </el-table-column>
                </el-table>
              </div>
            </div>

            <!-- 签字栏与页脚 -->
            <div class="rpt-sign-row">
              <div v-for="role in (snap.template?.signRoles || ['巡检人', '复核人', '物业负责人'])" :key="role" class="rpt-sign-item">
                <span>{{ role }}签字：</span>
                <span class="rpt-sign-line"></span>
              </div>
            </div>
            <div v-if="snap.template?.footerNote" class="rpt-footer-note">{{ snap.template.footerNote }}</div>
          </div>
        </template>
      </div>
      <template #footer>
        <el-button @click="previewDlg.visible = false">关闭</el-button>
        <el-button type="primary" :loading="printing" @click="printReport">打印 / 导出 PDF</el-button>
      </template>
    </el-dialog>

    <!-- 大图查验 -->
    <el-dialog v-model="zoomDlg.visible" title="现场水印照片" :width="isMobile ? '95vw' : '820px'" append-to-body>
      <div style="text-align: center">
        <img v-if="zoomDlg.url" :src="zoomDlg.url" style="max-width: 100%; max-height: 75vh; border-radius: 6px" alt="水印照片" />
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { routineInspectionApi } from '@/api/property'
import { fileApi } from '@/api/file'
import { useResponsive } from '@/composables/useResponsive'

const props = defineProps({
  moduleType: { type: String, required: true },
  moduleTitle: { type: String, default: '巡检' }
})

const { isMobile } = useResponsive()

function formatDate(d) {
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}
const todayStr = formatDate(new Date())

const filterDate = ref('')
const loading = ref(false)
const reportList = ref([])
const reportTemplates = ref([])

async function loadTemplates() {
  reportTemplates.value = (await routineInspectionApi.reportTemplates(props.moduleType)) || []
}

async function loadReports() {
  loading.value = true
  try {
    reportList.value = (await routineInspectionApi.reports({
      moduleType: props.moduleType,
      reportDate: filterDate.value || undefined
    })) || []
  } finally {
    loading.value = false
  }
}

async function removeReport(id) {
  await routineInspectionApi.deleteReport(id)
  ElMessage.success('巡检报告已删除')
  await loadReports()
}

// ---- 生成巡检报告 ----
const shiftTableRef = ref(null)
const dayShifts = ref([])
const selectedShiftIds = ref([])
const genDlg = reactive({
  visible: false,
  reportDate: todayStr,
  templateId: null,
  title: '',
  remark: '',
  creatorName: '',
  shiftsLoading: false,
  submitting: false
})

async function openGenerateDialog() {
  if (!reportTemplates.value.length) await loadTemplates()
  const defTpl = reportTemplates.value.find((t) => t.isDefault === 1) || reportTemplates.value[0]
  genDlg.reportDate = filterDate.value || todayStr
  genDlg.templateId = defTpl ? defTpl.id : null
  genDlg.title = ''
  genDlg.remark = ''
  try {
    const rawUser = localStorage.getItem('userInfo') || localStorage.getItem('user')
    if (rawUser) {
      const u = JSON.parse(rawUser)
      genDlg.creatorName = u?.nickname || u?.realName || u?.name || u?.username || ''
    }
  } catch {}
  genDlg.visible = true
  await loadDayShifts()
}

async function loadDayShifts() {
  genDlg.shiftsLoading = true
  selectedShiftIds.value = []
  try {
    const rows = (await routineInspectionApi.tasks({
      moduleType: props.moduleType,
      date: genDlg.reportDate
    })) || []
    dayShifts.value = rows.map((r) => r.task).filter(Boolean)
    await nextTick()
    if (shiftTableRef.value && dayShifts.value.length) {
      shiftTableRef.value.toggleAllSelection()
    }
  } finally {
    genDlg.shiftsLoading = false
  }
}

function onShiftSelectionChange(rows) {
  selectedShiftIds.value = (rows || []).map((r) => r.id)
}

function selectAllShifts() {
  if (!shiftTableRef.value) return
  shiftTableRef.value.clearSelection()
  dayShifts.value.forEach((r) => shiftTableRef.value.toggleRowSelection(r, true))
}

function selectCompletedShifts() {
  if (!shiftTableRef.value) return
  shiftTableRef.value.clearSelection()
  dayShifts.value.forEach((r) => {
    if (r.status === 'COMPLETED') shiftTableRef.value.toggleRowSelection(r, true)
  })
}

function clearShiftSelection() {
  if (!shiftTableRef.value) return
  shiftTableRef.value.clearSelection()
}

async function submitGenerate() {
  if (!selectedShiftIds.value.length) {
    return ElMessage.warning('请至少勾选一个巡检班次')
  }
  genDlg.submitting = true
  try {
    const created = await routineInspectionApi.generateReport({
      moduleType: props.moduleType,
      reportDate: genDlg.reportDate,
      templateId: genDlg.templateId,
      title: genDlg.title,
      taskIds: selectedShiftIds.value,
      remark: genDlg.remark,
      creatorName: genDlg.creatorName
    })
    ElMessage.success(`巡检报告已生成（${created.reportNo}）`)
    genDlg.visible = false
    await loadReports()
    if (created?.id) {
      openPreview(created.id)
    }
  } finally {
    genDlg.submitting = false
  }
}

// ---- 报告模板配置 ----
const tplMgr = reactive({ visible: false, loading: false })
const tplEdit = reactive({
  visible: false,
  saving: false,
  form: {}
})

async function openTemplateMgr() {
  tplMgr.visible = true
  tplMgr.loading = true
  try {
    await loadTemplates()
  } finally {
    tplMgr.loading = false
  }
}

function openTemplateEdit(row) {
  if (row) {
    tplEdit.form = { ...row }
  } else {
    tplEdit.form = {
      id: null,
      moduleType: props.moduleType,
      name: '',
      reportTitle: '{projectName}{moduleName}报告',
      orgName: '园区物业服务中心',
      projectName: 'DI PARK 数智云仓产业园',
      includeSummary: 1,
      includeIssues: 1,
      includePhotos: 1,
      signRoles: '巡检人,复核人,物业负责人',
      footerNote: '本报告依据系统现场带水印拍照打卡记录自动生成，仅供内部巡检留档使用。',
      isDefault: reportTemplates.value.length ? 0 : 1,
      status: 1
    }
  }
  tplEdit.visible = true
}

async function saveTemplate() {
  if (!tplEdit.form.name?.trim()) return ElMessage.warning('请填写报告模板名称')
  tplEdit.saving = true
  try {
    await routineInspectionApi.saveReportTemplate({
      ...tplEdit.form,
      moduleType: props.moduleType
    })
    ElMessage.success('报告模板已保存')
    tplEdit.visible = false
    await loadTemplates()
  } finally {
    tplEdit.saving = false
  }
}

async function removeTemplate(id) {
  await routineInspectionApi.deleteReportTemplate(id)
  ElMessage.success('报告模板已删除')
  await loadTemplates()
}

// ---- 报告预览与打印 ----
const previewDlg = reactive({ visible: false, loading: false, data: null })
const snap = computed(() => previewDlg.data?.snapshot || {})
const photoDataUrls = reactive({})
const zoomDlg = reactive({ visible: false, url: '' })
const printing = ref(false)

function blobToDataUrl(blob) {
  return new Promise((resolve) => {
    const reader = new FileReader()
    reader.onloadend = () => resolve(reader.result || '')
    reader.readAsDataURL(blob)
  })
}

async function ensurePhotoDataUrl(fileId) {
  if (!fileId || photoDataUrls[fileId]) return
  try {
    const res = await fileApi.download(fileId)
    const blob = res?.data instanceof Blob ? res.data : res
    if (blob instanceof Blob) {
      photoDataUrls[fileId] = await blobToDataUrl(blob)
    }
  } catch {}
}

async function openPreview(id) {
  previewDlg.visible = true
  previewDlg.loading = true
  previewDlg.data = null
  try {
    const detail = await routineInspectionApi.getReport(id)
    previewDlg.data = detail
    const tasks = detail?.snapshot?.tasks || []
    const fileIds = []
    tasks.forEach((t) => {
      ;(t.items || []).forEach((it) => {
        ;(it.photos || []).forEach((p) => {
          if (p?.fileId) fileIds.push(p.fileId)
        })
      })
    })
    await Promise.all([...new Set(fileIds)].map((fid) => ensurePhotoDataUrl(fid)))
  } finally {
    previewDlg.loading = false
  }
}

function zoomImg(url) {
  zoomDlg.url = url
  zoomDlg.visible = true
}

function statusText(st) {
  if (st === 'COMPLETED') return '已自动完成'
  if (st === 'OVERDUE') return '已逾期未完成'
  if (st === 'IN_PROGRESS') return '巡检中'
  return '待巡检'
}

function escapeHtml(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

async function printReport() {
  if (!previewDlg.data?.snapshot) return
  printing.value = true
  try {
    const d = previewDlg.data
    const s = d.snapshot
    const tpl = s.template || {}
    const sum = s.summary || {}
    const issuesHtml = tpl.includeIssues !== false && (s.issues || []).length
      ? `<h3>异常问题汇总（共 ${s.issues.length} 项）</h3>
         <table>
           <thead><tr><th>班次</th><th>巡检任务</th><th>检查项</th><th>分类</th><th>问题描述</th><th>巡检人</th><th>工单</th></tr></thead>
           <tbody>
             ${s.issues.map((i) => `<tr>
               <td>${escapeHtml(i.slotLabel)}</td>
               <td>${escapeHtml(i.templateName)}</td>
               <td>${escapeHtml(i.itemName)}</td>
               <td>${escapeHtml(i.issueCategory)}</td>
               <td>${escapeHtml(i.issueDesc)}</td>
               <td>${escapeHtml(i.inspectorName)}</td>
               <td>${escapeHtml(i.workOrderCode || '-')}</td>
             </tr>`).join('')}
           </tbody>
         </table>`
      : ''

    const tasksHtml = (s.tasks || []).map((t, idx) => `
      <div class="task-block">
        <div class="task-head">
          <strong>${idx + 1}. [${escapeHtml(t.slotLabel)}] ${escapeHtml(t.templateName)}</strong>
          <span>区域：${escapeHtml(t.area || '-')} ｜ 巡检人：${escapeHtml(t.inspectorName || '未指派')} ｜ 状态：${statusText(t.status)}（${t.completedItems}/${t.totalItems}）</span>
        </div>
        <table>
          <thead><tr><th style="width:36px">#</th><th>检查项</th><th>点位</th><th style="width:70px">结论</th><th style="width:140px">打卡人/时间</th><th>异常说明与现场水印照片</th></tr></thead>
          <tbody>
            ${(t.items || []).map((it) => {
              const resTxt = !it.checked ? '未打卡' : (it.result === 'ABNORMAL' ? '<b style="color:#d93025">异常</b>' : '<span style="color:#16a34a">正常</span>')
              const photoImgs = tpl.includePhotos !== false
                ? (it.photos || []).map((p) => photoDataUrls[p.fileId] ? `<img src="${photoDataUrls[p.fileId]}" class="thumb" />` : '').join('')
                : ''
              const issueTxt = it.result === 'ABNORMAL' ? `<div style="color:#d93025">[${escapeHtml(it.issueCategory || '异常')}] ${escapeHtml(it.issueDesc || '-')}</div>` : ''
              return `<tr>
                <td style="text-align:center">${escapeHtml(it.seqNo)}</td>
                <td>${escapeHtml(it.itemName)}</td>
                <td>${escapeHtml(it.areaPoint || '-')}</td>
                <td style="text-align:center">${resTxt}</td>
                <td>${escapeHtml(it.capturedBy || '-')}<br/><span style="color:#666;font-size:11px">${escapeHtml(it.capturedTime || '')}</span></td>
                <td>${issueTxt}<div class="photos">${photoImgs}</div></td>
              </tr>`
            }).join('')}
          </tbody>
        </table>
      </div>
    `).join('')

    const signsHtml = (tpl.signRoles || ['巡检人', '复核人', '物业负责人'])
      .map((r) => `<div class="sign-item">${escapeHtml(r)}签字：<span class="sign-line"></span></div>`).join('')

    const html = `<!doctype html><html><head><meta charset="utf-8"><title>${escapeHtml(d.title)}</title>
      <style>
        body { font-family: "Microsoft YaHei", "PingFang SC", sans-serif; color: #1e293b; margin: 20px; font-size: 12px; }
        .org { text-align: center; color: #64748b; font-size: 13px; margin-bottom: 4px; }
        h1 { text-align: center; font-size: 20px; margin: 0 0 12px; }
        .meta { display: grid; grid-template-columns: repeat(3, 1fr); gap: 6px 14px; border: 1px solid #cbd5e1; padding: 10px 12px; border-radius: 4px; margin-bottom: 12px; background: #f8fafc; }
        .kpi { display: grid; grid-template-columns: repeat(5, 1fr); gap: 8px; margin-bottom: 14px; }
        .kpi div { border: 1px solid #cbd5e1; border-radius: 4px; padding: 8px; text-align: center; }
        .kpi span { display: block; color: #64748b; font-size: 11px; }
        .kpi strong { font-size: 16px; }
        h3 { font-size: 14px; margin: 14px 0 6px; border-left: 3px solid #2563eb; padding-left: 8px; }
        .task-block { margin-bottom: 14px; page-break-inside: avoid; }
        .task-head { display: flex; justify-content: space-between; background: #eff6ff; padding: 6px 10px; border: 1px solid #bfdbfe; border-bottom: none; font-size: 12px; }
        table { width: 100%; border-collapse: collapse; margin-bottom: 8px; }
        th, td { border: 1px solid #cbd5e1; padding: 5px 7px; vertical-align: top; }
        th { background: #f1f5f9; font-weight: 600; }
        .photos { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 4px; }
        .thumb { width: 88px; height: 66px; object-fit: cover; border: 1px solid #cbd5e1; border-radius: 3px; }
        .signs { display: flex; justify-content: space-between; margin-top: 28px; padding-top: 12px; }
        .sign-line { display: inline-block; width: 120px; border-bottom: 1px solid #334155; }
        .footer { margin-top: 16px; color: #64748b; font-size: 11px; text-align: center; }
        @media print { body { margin: 8mm; } }
      </style></head><body>
      <div class="org">${escapeHtml(tpl.orgName || '园区物业服务中心')}</div>
      <h1>${escapeHtml(d.title)}</h1>
      <div class="meta">
        <div><b>报告编号：</b>${escapeHtml(d.reportNo)}</div>
        <div><b>归属日期：</b>${escapeHtml(d.reportDate)}</div>
        <div><b>项目名称：</b>${escapeHtml(tpl.projectName || '-')}</div>
        <div><b>报告模板：</b>${escapeHtml(d.templateName || '-')}</div>
        <div><b>生成人：</b>${escapeHtml(d.creatorName || '-')}</div>
        <div><b>生成时间：</b>${escapeHtml(s.generatedAt || d.createTime)}</div>
      </div>
      ${tpl.includeSummary !== false ? `<div class="kpi">
        <div><span>纳入班次</span><strong>${sum.taskCount ?? 0}</strong></div>
        <div><span>已完成班次</span><strong>${sum.completedCount ?? 0}</strong></div>
        <div><span>完成率</span><strong>${sum.completionRate ?? 0}%</strong></div>
        <div><span>检查项</span><strong>${sum.checkedItems ?? 0}/${sum.totalItems ?? 0}</strong></div>
        <div><span>异常项</span><strong>${sum.issueCount ?? 0}</strong></div>
      </div>` : ''}
      ${issuesHtml}
      <h3>巡检班次与检查项明细</h3>
      ${tasksHtml}
      <div class="signs">${signsHtml}</div>
      ${tpl.footerNote ? `<div class="footer">${escapeHtml(tpl.footerNote)}</div>` : ''}
      </body></html>`

    const win = window.open('', '_blank', 'width=1024,height=760')
    if (!win) {
      ElMessage.warning('请允许浏览器弹出打印窗口')
      return
    }
    win.document.open()
    win.document.write(html)
    win.document.close()
    setTimeout(() => {
      win.focus()
      win.print()
    }, 350)
  } finally {
    printing.value = false
  }
}

watch(filterDate, () => loadReports())
watch(() => props.moduleType, async () => {
  await Promise.all([loadTemplates(), loadReports()])
})

onMounted(async () => {
  await Promise.all([loadTemplates(), loadReports()])
})
</script>

<style scoped>
.report-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.rp-toolbar {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  background: #fff;
  padding: 12px 14px;
  border-radius: 10px;
  border: 1px solid #e5e7eb;
}
.rp-left, .rp-right {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.rp-tip {
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  color: #1e40af;
  padding: 8px 12px;
  border-radius: 8px;
  font-size: 12px;
}
.rp-table-card {
  background: #fff;
  border-radius: 10px;
  border: 1px solid #e5e7eb;
  padding: 12px;
}
.rp-no {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-weight: 600;
  color: #1d4ed8;
}
.rp-issue {
  color: #dc2626;
  font-weight: 500;
}
.rp-empty {
  text-align: center;
  color: #94a3b8;
  padding: 36px 0;
  font-size: 13px;
}
.rp-mobile-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.rp-m-card {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 12px;
  background: #f8fafc;
}
.rp-m-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}
.rp-m-title {
  font-weight: 600;
  color: #0f172a;
  margin-bottom: 4px;
}
.rp-m-meta {
  font-size: 12px;
  color: #64748b;
  margin-bottom: 4px;
}
.rp-m-actions {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}
.shift-pick-bar {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin: 4px 0 8px;
}
.sp-left, .sp-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.sp-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}
.t-name {
  font-weight: 600;
  color: #0f172a;
}
.t-sub {
  font-size: 12px;
  color: #64748b;
}
.tpl-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
  gap: 8px;
}
.rpt-preview-wrap {
  min-height: 220px;
  max-height: 76vh;
  overflow-y: auto;
  padding: 4px;
}
.rpt-paper {
  background: #fff;
  border: 1px solid #dbe2ea;
  border-radius: 8px;
  padding: 20px 22px;
}
.rpt-header {
  border-bottom: 2px solid #e2e8f0;
  padding-bottom: 12px;
  margin-bottom: 14px;
}
.rpt-org {
  text-align: center;
  color: #64748b;
  font-size: 13px;
}
.rpt-title {
  text-align: center;
  font-size: 20px;
  margin: 4px 0 12px;
  color: #0f172a;
}
.rpt-meta-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 6px 14px;
  font-size: 12px;
  color: #334155;
  background: #f8fafc;
  padding: 10px 12px;
  border-radius: 6px;
}
.rpt-meta-grid span {
  color: #64748b;
}
.rpt-remark {
  margin-top: 8px;
  font-size: 12px;
  color: #475569;
}
.rpt-kpi-row {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(130px, 1fr));
  gap: 10px;
  margin-bottom: 14px;
}
.rk-box {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 10px 12px;
  text-align: center;
  background: #f8fafc;
}
.rk-box span {
  display: block;
  font-size: 12px;
  color: #64748b;
}
.rk-box strong {
  font-size: 20px;
  color: #0f172a;
}
.rk-box.ok strong { color: #16a34a; }
.rk-box.warn strong { color: #d97706; }
.rpt-section {
  margin-top: 14px;
}
.rpt-section h4 {
  margin: 0 0 8px;
  font-size: 14px;
  color: #0f172a;
  border-left: 3px solid #2563eb;
  padding-left: 8px;
}
.rpt-task-block {
  margin-bottom: 14px;
}
.rtb-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  border-bottom: none;
  padding: 7px 10px;
  border-radius: 6px 6px 0 0;
  font-size: 13px;
}
.rpt-photo-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 4px;
}
.rpt-thumb {
  width: 72px;
  height: 54px;
  object-fit: cover;
  border-radius: 4px;
  border: 1px solid #cbd5e1;
  cursor: pointer;
}
.rpt-sign-row {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 14px;
  margin-top: 22px;
  padding-top: 14px;
  border-top: 1px dashed #cbd5e1;
  font-size: 13px;
}
.rpt-sign-line {
  display: inline-block;
  width: 110px;
  border-bottom: 1px solid #334155;
}
.rpt-footer-note {
  margin-top: 14px;
  text-align: center;
  font-size: 12px;
  color: #64748b;
}
</style>
