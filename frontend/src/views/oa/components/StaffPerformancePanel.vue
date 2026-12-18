<template>
  <div class="perf-panel">
    <!-- 顶部月份切换与操作栏 -->
    <div class="pp-bar">
      <div class="pp-left">
        <el-button-group size="small">
          <el-button @click="shiftMonth(-1)">上一月</el-button>
          <el-button :type="month === currentMonthStr ? 'primary' : 'default'" @click="month = currentMonthStr">本月</el-button>
          <el-button @click="shiftMonth(1)">下一月</el-button>
        </el-button-group>
        <el-date-picker
          v-model="month"
          type="month"
          size="small"
          value-format="YYYY-MM"
          :clearable="false"
          style="width: 132px"
        />
        <el-select v-model="filter.unitName" placeholder="全部单位" clearable filterable size="small" style="width: 150px" @change="loadBoard">
          <el-option v-for="u in unitOptions" :key="u" :label="u" :value="u" />
        </el-select>
        <el-input
          v-model="filter.keyword"
          placeholder="搜索员工姓名 / 岗位 / 工号"
          clearable
          size="small"
          style="width: 185px"
          @keyup.enter="loadBoard"
          @clear="loadBoard"
        />
        <el-button size="small" @click="loadBoard">刷新</el-button>
      </div>
      <div class="pp-right">
        <el-button size="small" plain type="primary" @click="openTemplateMgr">配置绩效模板</el-button>
        <el-button size="small" @click="exportExcel">导出当月绩效Excel</el-button>
      </div>
    </div>

    <!-- 每月 25 号评估周期提醒横幅 -->
    <el-alert
      :type="phaseBanner.type"
      :title="phaseBanner.title"
      :closable="false"
      show-icon
    />

    <!-- KPI 概览卡片 -->
    <div class="kpi-strip">
      <div class="kpi-card"><span>{{ month }} 应评员工</span><strong>{{ summary.totalCount || 0 }} <small>人</small></strong></div>
      <div class="kpi-card ok"><span>已完成评估</span><strong>{{ summary.submittedCount || 0 }} <small>({{ summary.completionRate || 0 }}%)</small></strong></div>
      <div class="kpi-card" :class="{ warn: (summary.pendingCount || 0) > 0 }"><span>待评估人数</span><strong>{{ summary.pendingCount || 0 }} <small>人</small></strong></div>
      <div class="kpi-card blue"><span>本月平均绩效分</span><strong>{{ summary.avgScore || 0 }} <small>分</small></strong></div>
      <div class="kpi-card">
        <span>等级分布（S/A/B/C/D）</span>
        <div class="grade-mini">
          <span class="gm g-S">S:{{ summary.gradeCounts?.S || 0 }}</span>
          <span class="gm g-A">A:{{ summary.gradeCounts?.A || 0 }}</span>
          <span class="gm g-B">B:{{ summary.gradeCounts?.B || 0 }}</span>
          <span class="gm g-C">C:{{ summary.gradeCounts?.C || 0 }}</span>
          <span class="gm g-D">D:{{ summary.gradeCounts?.D || 0 }}</span>
        </div>
      </div>
    </div>

    <!-- 员工月度绩效清单 -->
    <div class="table-card" v-loading="loading">
      <!-- 手机端卡片流 -->
      <div v-if="isMobile" class="mobile-perf-list">
        <div v-for="row in rows" :key="row.staffId" class="m-perf-card">
          <div class="mp-head">
            <div>
              <strong>{{ row.name }}</strong>
              <span class="muted" style="margin-left: 6px">{{ row.staffNo }}</span>
            </div>
            <el-tag v-if="row.evalStatus === 'SUBMITTED'" type="success" effect="dark" size="small">已提交</el-tag>
            <el-tag v-else-if="row.evalStatus === 'DRAFT'" type="warning" effect="plain" size="small">草稿</el-tag>
            <el-tag v-else type="info" effect="plain" size="small">待评估</el-tag>
          </div>
          <div class="mp-meta">
            <span v-if="row.department">{{ row.department }} · </span>{{ row.position || '-' }} · {{ row.unitName || '-' }}
          </div>
          <div class="mp-tags">
            <el-tag size="small" effect="plain">出勤 {{ row.attendance?.workDays || 0 }}天</el-tag>
            <el-tag size="small" type="info" effect="plain">{{ row.templateName || '默认模板' }}</el-tag>
            <span v-if="row.totalScore != null" class="mp-score">
              <strong>{{ row.totalScore }}分</strong>
              <span v-if="row.grade" class="grade-pill" :class="`g-${row.grade}`">{{ row.grade }}级</span>
            </span>
          </div>
          <div v-if="row.summaryComment" class="mp-comment">{{ row.summaryComment }}</div>
          <el-button
            size="small"
            :type="row.evalStatus === 'SUBMITTED' ? 'success' : 'primary'"
            :plain="row.evalStatus === 'SUBMITTED'"
            style="width: 100%; margin-top: 8px"
            @click="openEvalDialog(row)"
          >
            {{ row.evalStatus === 'SUBMITTED' ? '查看 / 修改评估' : '在线评估' }}
          </el-button>
        </div>
      </div>

      <!-- PC 端表格 -->
      <el-table v-else :data="rows" border stripe>
        <el-table-column type="index" label="#" width="50" align="center" />
        <el-table-column label="员工 / 部门 / 岗位" min-width="175">
          <template #default="{ row }">
            <div><strong>{{ row.name }}</strong> <span class="muted">{{ row.staffNo }}</span></div>
            <div class="muted">
              <span v-if="row.department">{{ row.department }} · </span>{{ row.position || '-' }} · {{ row.unitName || '-' }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="绩效模板" min-width="145" show-overflow-tooltip>
          <template #default="{ row }">
            <el-tag size="small" :type="row.evalStatus === 'PENDING' ? 'info' : 'primary'" effect="plain">
              {{ row.templateName || '默认模板' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="本月排班出勤参考" min-width="180">
          <template #default="{ row }">
            <div class="att-chips">
              <el-tag size="small" effect="plain">出勤 {{ row.attendance?.workDays || 0 }}天</el-tag>
              <span class="muted">早{{ row.attendance?.morningDays || 0 }} / 晚{{ row.attendance?.nightDays || 0 }} / 休{{ row.attendance?.restDays || 0 }}</span>
              <el-tag v-if="(row.attendance?.sickDays || 0) + (row.attendance?.leaveDays || 0) > 0" size="small" type="warning" effect="plain">
                假/病 {{ (row.attendance?.sickDays || 0) + (row.attendance?.leaveDays || 0) }}
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="评估状态" width="105" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.evalStatus === 'SUBMITTED'" type="success" effect="dark" size="small">已提交评估</el-tag>
            <el-tag v-else-if="row.evalStatus === 'DRAFT'" type="warning" effect="plain" size="small">草稿</el-tag>
            <el-tag v-else type="info" effect="plain" size="small">待评估</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="绩效总分" width="95" align="center">
          <template #default="{ row }">
            <strong v-if="row.totalScore != null" class="score-num">{{ row.totalScore }}</strong>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="绩效等级" width="90" align="center">
          <template #default="{ row }">
            <span v-if="row.grade" class="grade-pill" :class="`g-${row.grade}`">{{ row.grade }} 级</span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="评估人 / 日期" width="145">
          <template #default="{ row }">
            <div>{{ row.evaluatorName || '-' }}</div>
            <div class="muted">{{ row.evalDate || evalDate }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="summaryComment" label="综合评语" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ row.summaryComment || '-' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="135" fixed="right" align="center">
          <template #default="{ row }">
            <el-button
              size="small"
              :type="row.evalStatus === 'SUBMITTED' ? 'success' : 'primary'"
              :plain="row.evalStatus === 'SUBMITTED'"
              @click="openEvalDialog(row)"
            >
              {{ row.evalStatus === 'SUBMITTED' ? '查看 / 修改' : '在线评估' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div v-if="!loading && !rows.length" class="empty-box">
        暂无在职员工可评估，请先在「员工信息」中录入员工或上传排班表自动建档。
      </div>
    </div>

    <!-- ==================== 弹窗 1：员工月度线上绩效评估 ==================== -->
    <el-dialog
      v-model="evalDlg.visible"
      :title="`月度绩效评估 · ${evalDlg.staff?.name || ''}（${month}）`"
      width="760px"
      top="4vh"
      append-to-body
      destroy-on-close
    >
      <template v-if="evalDlg.staff">
        <div class="eval-head-card">
          <div>
            <strong>{{ evalDlg.staff.name }}</strong>
            <span class="muted">
              <span v-if="evalDlg.staff.department"> · {{ evalDlg.staff.department }}</span> · {{ evalDlg.staff.position || '-' }} · {{ evalDlg.staff.unitName || '-' }}
            </span>
            <div class="muted" style="margin-top: 3px">
              本月排班参考：出勤 <b>{{ evalDlg.staff.attendance?.workDays || 0 }}</b> 天
              （早班 {{ evalDlg.staff.attendance?.morningDays || 0 }} / 晚班 {{ evalDlg.staff.attendance?.nightDays || 0 }} / 休 {{ evalDlg.staff.attendance?.restDays || 0 }} / 假病 {{ (evalDlg.staff.attendance?.sickDays || 0) + (evalDlg.staff.attendance?.leaveDays || 0) }}）
            </div>
          </div>
          <div class="eval-live-score">
            <span>当前总分</span>
            <strong>{{ liveTotalScore }}</strong>
            <span class="grade-pill" :class="`g-${liveGrade}`">{{ liveGrade }} 级</span>
          </div>
        </div>

        <el-form :model="evalDlg.form" label-width="92px" size="small" style="margin-bottom: 10px">
          <el-row :gutter="10">
            <el-col :span="10">
              <el-form-item label="绩效模板">
                <el-select v-model="evalDlg.form.templateId" style="width: 100%" @change="onEvalTemplateChange">
                  <el-option v-for="t in templates" :key="t.id" :label="`${t.name}（满分${t.totalScore}）`" :value="t.id" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="7">
              <el-form-item label="评估日期">
                <el-date-picker v-model="evalDlg.form.evalDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
              </el-form-item>
            </el-col>
            <el-col :span="7">
              <el-form-item label="评估人">
                <el-input v-model="evalDlg.form.evaluatorName" placeholder="评估人姓名" />
              </el-form-item>
            </el-col>
          </el-row>
        </el-form>

        <!-- 手机端堆叠评分卡 -->
        <div v-if="isMobile" class="mobile-score-list">
          <div v-for="(row, idx) in evalDlg.form.scores" :key="row.key || idx" class="m-score-card">
            <div class="ms-title-row">
              <strong>{{ idx + 1 }}. {{ row.name }}</strong>
              <span class="muted">满分 {{ row.weight }} 分</span>
            </div>
            <div v-if="row.desc" class="muted" style="margin-bottom: 6px">{{ row.desc }}</div>
            <div class="ms-input-row">
              <span>本次得分</span>
              <el-input-number v-model="row.score" :min="0" :max="row.weight || 100" :precision="1" :step="1" size="small" style="width: 130px" />
            </div>
            <el-input v-model="row.comment" size="small" placeholder="选填扣分/加分原因" style="margin-top: 6px" />
          </div>
        </div>

        <!-- PC 端评分表 -->
        <el-table v-else :data="evalDlg.form.scores" border size="small" style="margin-bottom: 12px">
          <el-table-column type="index" label="#" width="42" align="center" />
          <el-table-column prop="name" label="考核维度" min-width="150">
            <template #default="{ row }">
              <strong>{{ row.name }}</strong>
              <div v-if="row.desc" class="muted">{{ row.desc }}</div>
            </template>
          </el-table-column>
          <el-table-column label="满分" width="66" align="center">
            <template #default="{ row }">{{ row.weight }} 分</template>
          </el-table-column>
          <el-table-column label="本次得分" width="135" align="center">
            <template #default="{ row }">
              <el-input-number v-model="row.score" :min="0" :max="row.weight || 100" :precision="1" :step="1" size="small" style="width: 112px" />
            </template>
          </el-table-column>
          <el-table-column label="分项说明" min-width="160">
            <template #default="{ row }">
              <el-input v-model="row.comment" size="small" placeholder="选填扣分/加分原因" />
            </template>
          </el-table-column>
        </el-table>

        <el-form :model="evalDlg.form" label-width="92px" size="small">
          <el-form-item label="综合评语">
            <el-input v-model="evalDlg.form.summaryComment" type="textarea" :rows="2" placeholder="本月综合表现评价" />
          </el-form-item>
          <el-form-item label="改进与目标">
            <el-input v-model="evalDlg.form.improvementPlan" type="textarea" :rows="2" placeholder="下月改进建议或重点工作目标（选填）" />
          </el-form-item>
        </el-form>
      </template>

      <template #footer>
        <el-button @click="evalDlg.visible = false">取消</el-button>
        <el-button :loading="evalDlg.saving" @click="submitEval('DRAFT')">暂存草稿</el-button>
        <el-button type="primary" :loading="evalDlg.saving" @click="submitEval('SUBMITTED')">正式提交本月绩效</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 弹窗 2：绩效模板配置 ==================== -->
    <el-dialog v-model="tplMgr.visible" title="绩效评估模板配置" width="760px" top="5vh" append-to-body destroy-on-close>
      <div class="tpl-head">
        <span class="muted">可自由配置考核维度与权重分（默认每月 25 日评估）；后续收到正式绩效模板后也可直接在此按模板修改。</span>
        <el-button size="small" type="primary" @click="openTplEdit(null)">新建绩效模板</el-button>
      </div>
      <el-table :data="templates" border size="small">
        <el-table-column prop="name" label="模板名称" min-width="180">
          <template #default="{ row }">
            <strong>{{ row.name }}</strong>
            <el-tag v-if="row.isDefault === 1" type="success" size="small" style="margin-left: 6px">默认</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="departmentScope" label="适用部门" width="120">
          <template #default="{ row }">
            <el-tag v-if="row.departmentScope" size="small" effect="plain">{{ row.departmentScope }}</el-tag>
            <span v-else class="muted">全部部门通用</span>
          </template>
        </el-table-column>
        <el-table-column prop="positionScope" label="适用岗位" width="125">
          <template #default="{ row }">
            <span v-if="row.positionScope">{{ row.positionScope }}</span>
            <span v-else class="muted">{{ row.departmentScope ? '该部门全部岗位' : '全部岗位通用' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="评估日" width="85" align="center">
          <template #default="{ row }">每月 {{ row.evalDay || 25 }} 日</template>
        </el-table-column>
        <el-table-column label="维度 / 满分" width="115" align="center">
          <template #default="{ row }">{{ (row.items || []).length }} 项 / {{ row.totalScore }} 分</template>
        </el-table-column>
        <el-table-column label="操作" width="120" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openTplEdit(row)">编辑</el-button>
            <el-popconfirm title="确认删除该模板？" @confirm="removeTemplate(row.id)">
              <template #reference><el-button link type="danger">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <el-dialog v-model="tplEdit.visible" :title="tplEdit.form.id ? '编辑绩效模板' : '新建绩效模板'" width="680px" append-to-body destroy-on-close>
      <el-form :model="tplEdit.form" label-width="92px" size="small">
        <el-row :gutter="10">
          <el-col :span="24"><el-form-item label="模板名称" required><el-input v-model="tplEdit.form.name" placeholder="如：物业保安月度绩效模板" /></el-form-item></el-col>
          <el-col :span="12">
            <el-form-item label="适用部门">
              <el-select
                v-model="tplEdit.form.departmentScope"
                clearable
                filterable
                allow-create
                default-first-option
                placeholder="留空表示全部部门通用"
                style="width: 100%"
                @change="onTplDeptChange"
              >
                <el-option v-for="d in localOrgTree" :key="d.id" :label="d.name" :value="d.name" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="适用岗位">
              <el-select
                v-model="tplEdit.form.positionScope"
                clearable
                filterable
                allow-create
                default-first-option
                :placeholder="tplEdit.form.departmentScope ? '可不选（不选则适用该部门全部岗位）' : '留空表示全部岗位通用'"
                style="width: 100%"
              >
                <el-option v-for="p in tplPositionOptions" :key="p" :label="p" :value="p" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12"><el-form-item label="每月评估日"><el-input-number v-model="tplEdit.form.evalDay" :min="1" :max="28" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="默认模板"><el-switch v-model="tplEdit.form.isDefault" :active-value="1" :inactive-value="0" active-text="设为默认" /></el-form-item></el-col>
        </el-row>
        <div class="tpl-head" style="margin-top: 6px">
          <span><strong>考核维度明细</strong>（当前合计：<b>{{ tplWeightSum }}</b> 分）</span>
          <el-button size="small" plain type="primary" @click="addTplDim">+ 添加考核维度</el-button>
        </div>
        <el-table :data="tplEdit.items" border size="small">
          <el-table-column label="维度名称" width="165">
            <template #default="{ row }"><el-input v-model="row.name" size="small" placeholder="如：岗位履职" /></template>
          </el-table-column>
          <el-table-column label="分值权重" width="105">
            <template #default="{ row }"><el-input-number v-model="row.weight" :min="1" :max="100" size="small" style="width: 85px" /></template>
          </el-table-column>
          <el-table-column label="评分标准说明">
            <template #default="{ row }"><el-input v-model="row.desc" size="small" placeholder="评分依据说明" /></template>
          </el-table-column>
          <el-table-column label="删" width="48" align="center">
            <template #default="{ $index }"><el-button link type="danger" @click="tplEdit.items.splice($index, 1)">删</el-button></template>
          </el-table-column>
        </el-table>
      </el-form>
      <template #footer>
        <el-button @click="tplEdit.visible = false">取消</el-button>
        <el-button type="primary" :loading="tplEdit.saving" @click="saveTemplate">保存模板</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { parkStaffApi } from '@/api/oa'
import { useResponsive } from '@/composables/useResponsive'

const { isMobile } = useResponsive()

const props = defineProps({
  unitOptions: { type: Array, default: () => [] },
  orgTree: { type: Array, default: () => [] }
})

const fetchedOrgTree = ref([])
const localOrgTree = computed(() => (props.orgTree?.length ? props.orgTree : fetchedOrgTree.value))

async function ensureOrgTree() {
  if (!props.orgTree?.length) {
    try {
      fetchedOrgTree.value = (await parkStaffApi.orgTree()) || []
    } catch { /* ignore */ }
  }
}

const now = new Date()
const currentMonthStr = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
const month = ref(currentMonthStr)
const loading = ref(false)
const filter = reactive({ unitName: '', keyword: '' })

const evalDay = ref(25)
const evalDate = ref('')
const daysUntilEval = ref(0)
const evalPhase = ref('UPCOMING')
const templates = ref([])
const summary = ref({})
const rows = ref([])

const phaseBanner = computed(() => {
  const s = summary.value || {}
  const progress = `当前已完成 ${s.submittedCount || 0} / ${s.totalCount || 0} 人`
  if (evalPhase.value === 'COMPLETED') {
    return { type: 'success', title: `${month.value} 月度绩效评估已全部完成（评估节点：每月 ${evalDay.value} 日 · ${progress}）` }
  }
  if (evalPhase.value === 'TODAY') {
    return { type: 'warning', title: `今天是 ${month.value} 绩效评估日（${evalDate.value}）！请完成全部员工线上绩效评估（${progress}）` }
  }
  if (evalPhase.value === 'OVERDUE') {
    return { type: 'error', title: `${month.value} 绩效评估日（${evalDate.value}）已过，尚有 ${s.pendingCount || 0} 名员工待评估（${progress}）` }
  }
  return { type: 'info', title: `绩效评估制度：每月 ${evalDay.value} 号开展月度绩效评估 · 本期评估日 ${evalDate.value}（距评估日还有 ${daysUntilEval.value} 天，${progress}）` }
})

function shiftMonth(delta) {
  const [y, m] = month.value.split('-').map(Number)
  const d = new Date(y, m - 1 + delta, 1)
  month.value = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
}

async function loadBoard() {
  loading.value = true
  try {
    const res = await parkStaffApi.monthlyPerformance({
      month: month.value,
      unitName: filter.unitName || undefined,
      keyword: filter.keyword || undefined
    })
    evalDay.value = res?.evalDay || 25
    evalDate.value = res?.evalDate || `${month.value}-25`
    daysUntilEval.value = res?.daysUntilEval ?? 0
    evalPhase.value = res?.evalPhase || 'UPCOMING'
    templates.value = res?.templates || []
    summary.value = res?.summary || {}
    rows.value = res?.rows || []
  } finally {
    loading.value = false
  }
}

// ---- 线上评估弹窗 ----
const evalDlg = reactive({
  visible: false,
  saving: false,
  staff: null,
  form: {
    templateId: null,
    evalDate: '',
    evaluatorName: '',
    scores: [],
    summaryComment: '',
    improvementPlan: ''
  }
})

const liveTotalScore = computed(() => {
  const sum = (evalDlg.form.scores || []).reduce((acc, s) => acc + Number(s.score || 0), 0)
  return Math.round(sum * 10) / 10
})
const liveGrade = computed(() => {
  const v = liveTotalScore.value
  if (v >= 90) return 'S'
  if (v >= 80) return 'A'
  if (v >= 70) return 'B'
  if (v >= 60) return 'C'
  return 'D'
})

function defaultEvaluatorName() {
  try {
    const raw = localStorage.getItem('userInfo') || localStorage.getItem('user')
    if (raw) {
      const u = JSON.parse(raw)
      return u?.nickname || u?.realName || u?.name || u?.username || ''
    }
  } catch {}
  return ''
}

function buildScoresFromTemplate(tpl, existingScores = []) {
  const existMap = new Map((existingScores || []).map((s) => [s.key || s.name, s]))
  return (tpl?.items || []).map((d) => {
    const ex = existMap.get(d.key) || existMap.get(d.name)
    return {
      key: d.key || d.name,
      name: d.name,
      weight: Number(d.weight || 20),
      desc: d.desc || '',
      score: ex?.score != null ? Number(ex.score) : Math.round(Number(d.weight || 20) * 0.85),
      comment: ex?.comment || ''
    }
  })
}

function openEvalDialog(row) {
  evalDlg.staff = row
  const tpl = templates.value.find((t) => t.id === row.templateId) || templates.value[0]
  evalDlg.form.templateId = tpl ? tpl.id : null
  evalDlg.form.evalDate = row.evalDate || evalDate.value || `${month.value}-25`
  evalDlg.form.evaluatorName = row.evaluatorName || defaultEvaluatorName()
  evalDlg.form.scores = buildScoresFromTemplate(tpl, row.scores)
  evalDlg.form.summaryComment = row.summaryComment || ''
  evalDlg.form.improvementPlan = row.improvementPlan || ''
  evalDlg.visible = true
}

function onEvalTemplateChange(tplId) {
  const tpl = templates.value.find((t) => t.id === tplId)
  if (tpl) {
    evalDlg.form.scores = buildScoresFromTemplate(tpl, evalDlg.form.scores)
  }
}

async function submitEval(evalStatus) {
  evalDlg.saving = true
  try {
    await parkStaffApi.saveEvaluation({
      staffId: evalDlg.staff.staffId,
      perfMonth: month.value,
      templateId: evalDlg.form.templateId,
      scores: evalDlg.form.scores.map((s) => ({
        key: s.key, name: s.name, weight: s.weight, score: s.score, comment: s.comment
      })),
      totalScore: liveTotalScore.value,
      grade: liveGrade.value,
      evalStatus,
      evaluatorName: evalDlg.form.evaluatorName,
      evalDate: evalDlg.form.evalDate,
      summaryComment: evalDlg.form.summaryComment,
      improvementPlan: evalDlg.form.improvementPlan
    })
    ElMessage.success(evalStatus === 'SUBMITTED' ? '本月绩效评估已提交' : '评估草稿已保存')
    evalDlg.visible = false
    await loadBoard()
  } finally {
    evalDlg.saving = false
  }
}

// ---- 模板管理 ----
const tplMgr = reactive({ visible: false })
const tplEdit = reactive({ visible: false, saving: false, form: {}, items: [] })
const tplWeightSum = computed(() => (tplEdit.items || []).reduce((s, it) => s + Number(it.weight || 0), 0))
const tplPositionOptions = computed(() => {
  const deptName = (tplEdit.form.departmentScope || '').trim()
  const list = []
  if (deptName) {
    const dept = localOrgTree.value.find((d) => d.name === deptName)
    if (dept?.positions?.length) dept.positions.forEach((p) => list.push(p.name))
  } else {
    localOrgTree.value.forEach((d) => (d.positions || []).forEach((p) => list.push(p.name)))
  }
  if (tplEdit.form.positionScope && !list.includes(tplEdit.form.positionScope)) {
    list.unshift(tplEdit.form.positionScope)
  }
  return [...new Set(list)]
})

function onTplDeptChange(newDept) {
  if (!newDept) return
  const dept = localOrgTree.value.find((d) => d.name === newDept)
  const validPos = (dept?.positions || []).map((p) => p.name)
  if (tplEdit.form.positionScope && validPos.length && !validPos.includes(tplEdit.form.positionScope)) {
    tplEdit.form.positionScope = ''
  }
}

async function openTemplateMgr() {
  await ensureOrgTree()
  tplMgr.visible = true
}
function openTplEdit(row) {
  if (row) {
    tplEdit.form = { departmentScope: '', ...row }
    tplEdit.items = (row.items || []).map((i) => ({ ...i }))
  } else {
    tplEdit.form = { id: null, name: '', departmentScope: '', positionScope: '', evalDay: 25, isDefault: 0, status: 1, remark: '' }
    tplEdit.items = [
      { key: 'd1', name: '岗位履职与工作质量', weight: 40, desc: '' },
      { key: 'd2', name: '出勤排班与纪律', weight: 30, desc: '' },
      { key: 'd3', name: '服务态度与团队协作', weight: 30, desc: '' }
    ]
  }
  tplEdit.visible = true
}
function addTplDim() {
  tplEdit.items.push({ key: `d${Date.now()}`, name: '', weight: 10, desc: '' })
}
async function saveTemplate() {
  if (!tplEdit.form.name?.trim()) return ElMessage.warning('请填写模板名称')
  const validItems = tplEdit.items.filter((i) => i.name?.trim())
  if (!validItems.length) return ElMessage.warning('请至少保留一个考核维度')
  tplEdit.saving = true
  try {
    await parkStaffApi.savePerfTemplate({
      ...tplEdit.form,
      itemsJson: JSON.stringify(validItems)
    })
    ElMessage.success('绩效模板已保存')
    tplEdit.visible = false
    await loadBoard()
  } finally {
    tplEdit.saving = false
  }
}
async function removeTemplate(id) {
  await parkStaffApi.deletePerfTemplate(id)
  ElMessage.success('绩效模板已删除')
  await loadBoard()
}

async function exportExcel() {
  const res = await parkStaffApi.exportPerformance({
    month: month.value,
    unitName: filter.unitName || undefined,
    keyword: filter.keyword || undefined
  })
  const blob = res?.data instanceof Blob ? res.data : new Blob([res])
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `员工月度绩效汇总_${month.value}.xlsx`
  a.click()
  URL.revokeObjectURL(url)
}

watch(month, () => loadBoard())
onMounted(() => {
  loadBoard()
  ensureOrgTree()
})
</script>

<style scoped>
.perf-panel { display: flex; flex-direction: column; gap: 10px; }
.pp-bar {
  display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px;
  background: #fff; border: 1px solid #e5e7eb; border-radius: 10px; padding: 10px 12px;
}
.pp-left, .pp-right { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }

.kpi-strip { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 8px; }
.kpi-card {
  background: #fff; border: 1px solid #e5e7eb; border-radius: 10px; padding: 10px 12px;
  display: flex; flex-direction: column; gap: 4px;
}
.kpi-card span { font-size: 12px; color: #64748b; }
.kpi-card strong { font-size: 20px; color: #0f172a; font-variant-numeric: tabular-nums; }
.kpi-card small { font-size: 12px; color: #64748b; font-weight: 500; }
.kpi-card.ok strong { color: #16a34a; }
.kpi-card.blue strong { color: #2563eb; }
.kpi-card.warn { border-color: #fed7aa; background: #fff7ed; }
.kpi-card.warn strong { color: #ea580c; }

.grade-mini { display: flex; flex-wrap: wrap; gap: 4px; }
.gm { font-size: 11px; padding: 1px 6px; border-radius: 4px; font-weight: 700; }
.grade-pill { display: inline-block; padding: 2px 8px; border-radius: 999px; font-size: 12px; font-weight: 700; }
.g-S { background: #dcfce7; color: #15803d; }
.g-A { background: #dbeafe; color: #1d4ed8; }
.g-B { background: #e0e7ff; color: #4338ca; }
.g-C { background: #fef3c7; color: #b45309; }
.g-D { background: #fee2e2; color: #dc2626; }

.table-card { background: #fff; border: 1px solid #e5e7eb; border-radius: 10px; padding: 12px; }
.att-chips { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.score-num { font-size: 15px; color: #1e40af; font-variant-numeric: tabular-nums; }
.muted { font-size: 12px; color: #64748b; }
.empty-box { text-align: center; color: #94a3b8; padding: 36px 0; font-size: 13px; }

.eval-head-card {
  display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap;
  background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 8px; padding: 10px 14px; margin-bottom: 12px;
}
.eval-live-score { display: flex; align-items: center; gap: 8px; }
.eval-live-score strong { font-size: 24px; color: #1d4ed8; }
.tpl-head { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 10px; }

.mobile-perf-list { display: flex; flex-direction: column; gap: 10px; }
.m-perf-card {
  border: 1px solid #e2e8f0; border-radius: 10px; padding: 12px; background: #fff;
}
.mp-head { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 4px; }
.mp-meta { font-size: 12.5px; color: #475569; margin-bottom: 8px; }
.mp-tags { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.mp-score { margin-left: auto; display: inline-flex; align-items: center; gap: 5px; color: #1e40af; }
.mp-comment { font-size: 12px; color: #64748b; margin-top: 6px; padding-top: 6px; border-top: 1px dashed #e2e8f0; }

.mobile-score-list { display: flex; flex-direction: column; gap: 10px; margin-bottom: 12px; }
.m-score-card { border: 1px solid #e2e8f0; border-radius: 10px; padding: 10px 12px; background: #f8fafc; }
.ms-title-row { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 4px; }
.ms-input-row { display: flex; justify-content: space-between; align-items: center; gap: 8px; font-size: 13px; color: #334155; }
</style>
