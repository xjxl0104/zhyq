<template>
  <div class="page-container mkt-page direct-mgmt-wrap">
    <div class="view-switch direct-sub-nav">
      <el-radio-group v-model="subTab" size="default">
        <el-radio-button value="staff">直营人员管理</el-radio-button>
        <el-radio-button value="actions">动作计件</el-radio-button>
        <el-radio-button value="kpi">直营过程督导</el-radio-button>
      </el-radio-group>
    </div>

    <ActionPieceworkCenter v-if="subTab === 'actions'" :embedded="true" :initial-customer-id="initialCustomerId" :initial-promoter-id="initialPromoterId" />
    <DirectKpiSupervision v-else-if="subTab === 'kpi'" :embedded="true" />

    <template v-else>
    <el-row :gutter="12" class="kpi-row">
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">直营经理（M1–M5）</div>
          <div class="kpi-value primary">{{ managerCount }} <span class="unit">人</span></div>
          <div class="kpi-sub">在职直营管理骨干，等级由后台指定</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">直营业务（D1–D5）</div>
          <div class="kpi-value success">{{ salesCount }} <span class="unit">人</span></div>
          <div class="kpi-sub">在职直营拓展人员，等级由后台指定</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">已归口 P1–P4 伙伴</div>
          <div class="kpi-value">{{ totalBoundCount }} <span class="unit">人</span></div>
          <div class="kpi-sub">均已绑定专属直营归口管理</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card clickable" :class="{ alert: unboundList.length > 0 }" @click="openBatchBind">
          <div class="kpi-label">待绑定直营的 P1–P4</div>
          <div class="kpi-value" :class="unboundList.length > 0 ? 'danger' : 'success'">
            {{ unboundList.length }} <span class="unit">人</span>
          </div>
          <div class="kpi-sub">{{ unboundList.length > 0 ? '点击一键批量绑定归口直营 ›' : '全部 P1–P4 均已完成直营绑定' }}</div>
        </div>
      </el-col>
    </el-row>

    <div class="search-bar">
      <el-form :inline="true" :model="filter">
        <el-form-item label="直营角色">
          <el-select v-model="filter.staffTrack" placeholder="全部" clearable style="width: 150px" @change="onTrackChange">
            <el-option label="直营经理（M1–M5）" value="INT_M" />
            <el-option label="直营业务（D1–D5）" value="INT_D" />
          </el-select>
        </el-form-item>
        <el-form-item label="直营等级">
          <el-select v-model="filter.directGrade" placeholder="全部等级" clearable style="width: 120px" @change="loadAll">
            <el-option v-for="g in filterGradeOptions" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="关键词">
          <el-input v-model="filter.keyword" placeholder="姓名 / 手机 / 工号" clearable style="width: 190px" @keyup.enter="loadAll" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="loadAll">查询</el-button>
          <el-button @click="resetFilter">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <div class="table-card">
      <div class="toolbar">
        <el-button type="primary" @click="openCreate">新增 / 指定直营人员</el-button>
        <el-button :type="unboundList.length > 0 ? 'warning' : 'default'" plain @click="openBatchBind">
          批量绑定 P1–P4（待绑 {{ unboundList.length }}）
        </el-button>
        <span class="hint">V3.1 零底薪方案：取消固定底薪与20%考核；直营 D/M 实行「劳动法最低工资托底冲抵 + S1~S6 过程动作计件（小单3/7/12/8/70元、S6首月自动定级补差）+ 结果双池提成」，M 另享 10%~15% 团队合格动作督导津贴（无陪访费）。</span>
      </div>

      <el-table :data="staffList" v-loading="loading" border stripe>
        <el-table-column prop="promoterId" label="ID" width="70" />
        <el-table-column label="姓名 / 工号" min-width="160">
          <template #default="{ row }">
            <div class="name-cell">{{ row.name }}</div>
            <div class="sub-note" v-if="row.zhirenEmpNo">工号：{{ row.zhirenEmpNo }}</div>
          </template>
        </el-table-column>
        <el-table-column label="手机号" width="135">
          <template #default="{ row }">{{ maskPhone(row.phone) }}</template>
        </el-table-column>
        <el-table-column label="专属邀请码（发展散客P1）" width="175">
          <template #default="{ row }">
            <div v-if="row.inviteCode" style="display:flex;align-items:center;gap:6px">
              <el-tag size="small" type="warning" effect="plain" style="font-family:monospace">{{ row.inviteCode }}</el-tag>
              <el-button link type="primary" size="small" @click="copyInviteCode(row.inviteCode)">复制</el-button>
            </div>
            <span v-else class="sub-note">未生成</span>
          </template>
        </el-table-column>
        <el-table-column label="直营类型" width="115">
          <template #default="{ row }">
            <el-tag :type="row.staffTrack === 'INT_M' ? 'primary' : 'success'">{{ row.trackLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="直营等级" width="100" align="center">
          <template #default="{ row }">
            <el-tag effect="dark" :type="row.staffTrack === 'INT_M' ? 'primary' : 'success'">{{ row.directGrade }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="V3.1 薪酬模式（零底薪计件）" min-width="220">
          <template #default="{ row }">
            <el-tag size="small" type="success" effect="plain">零底薪 · 动作计件 + 双池提成</el-tag>
            <div class="sub-note" v-if="row.staffTrack === 'INT_M'">个人S1~S6计件 + 10%~15%团队督导津贴 + 双池管理提成（最低工资托底）</div>
            <div class="sub-note" v-else>S1~S6动作计件（3/7/12/8/70+S6补差）+ 双池提成（最低工资托底）</div>
          </template>
        </el-table-column>
        <el-table-column label="名下绑定 P1–P4" width="130" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openBoundDrawer(row)">{{ row.boundCount || 0 }} 人 ›</el-button>
          </template>
        </el-table-column>
        <el-table-column label="在职状态" width="95" align="center">
          <template #default="{ row }">
            <el-tag :type="row.employmentStatus === 'ACTIVE' ? 'success' : 'info'">
              {{ row.employmentStatus === 'ACTIVE' ? '在职' : '已停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" min-width="140" show-overflow-tooltip />
        <el-table-column label="操作" width="210" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openGradeDialog(row)">调等级</el-button>
            <el-button link type="primary" @click="openBoundDrawer(row)">名下团队</el-button>
            <el-button v-if="row.employmentStatus === 'ACTIVE'" link type="danger" @click="openStatusDialog(row, 'RESIGNED')">停用</el-button>
            <el-button v-else link type="success" @click="openStatusDialog(row, 'ACTIVE')">恢复</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 新增 / 指定直营人员 -->
    <el-dialog v-model="createDlg.visible" title="新增 / 指定直营管理人员" width="540px">
      <el-form ref="createFormRef" :model="createDlg.form" label-width="110px">
        <el-form-item label="录入方式">
          <el-radio-group v-model="createDlg.mode">
            <el-radio value="new">新建直营人员</el-radio>
            <el-radio value="existing">从现有人员档案指定</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="createDlg.mode === 'existing'" label="选择已有档案" required>
          <PromoterSelect v-model="createDlg.form.existingPromoterId" clearable placeholder="搜索姓名、手机号或邀请码" />
        </el-form-item>
        <template v-else>
          <el-form-item label="姓名" required>
            <el-input v-model="createDlg.form.name" placeholder="请输入直营人员姓名" />
          </el-form-item>
          <el-form-item label="手机号">
            <el-input v-model="createDlg.form.phone" maxlength="11" placeholder="选填 11 位手机号（可登录小程序）" />
          </el-form-item>
        </template>
        <el-form-item label="直营角色" required>
          <el-radio-group v-model="createDlg.roleType" @change="onCreateRoleChange">
            <el-radio value="INT_M">直营经理（M1–M5）</el-radio>
            <el-radio value="INT_D">直营业务（D1–D5）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="指定等级" required>
          <el-select v-model="createDlg.form.directGrade" style="width: 100%">
            <el-option v-for="g in createGradeOptions" :key="g" :label="gradeOptionLabel(g)" :value="g" />
          </el-select>
          <div class="hint">
            V3.1 薪酬说明：已取消固定底薪与 20% KPI 考核，统一采用「劳动法最低工资托底冲抵 + S1~S6 过程动作计件（小单先行 3/7/12/8/70 元，S6 首月达标自动定级补差，不限户数，无陪访费）+ 结果双池提成」；经理 M 另享 10%~15% 团队合格动作督导津贴。
          </div>
        </el-form-item>
        <el-form-item label="工号（选填）">
          <el-input v-model="createDlg.form.zhirenEmpNo" placeholder="例如 ZR-10086" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="createDlg.form.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="createDlg.busy" @click="submitCreate">保存</el-button>
      </template>
    </el-dialog>

    <!-- 调整直营等级 -->
    <el-dialog v-model="gradeDlg.visible" title="调整直营等级（后台管理员指定）" width="480px">
      <el-form label-width="100px">
        <el-form-item label="当前人员">
          <strong>{{ gradeDlg.row?.name }}</strong>
          <el-tag size="small" style="margin-left: 8px">{{ gradeDlg.row?.gradeLabel }}</el-tag>
        </el-form-item>
        <el-form-item label="目标角色">
          <el-radio-group v-model="gradeDlg.roleType" @change="onEditRoleChange">
            <el-radio value="INT_M">直营经理（M1–M5）</el-radio>
            <el-radio value="INT_D">直营业务（D1–D5）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="新等级" required>
          <el-select v-model="gradeDlg.directGrade" style="width: 100%">
            <el-option v-for="g in editGradeOptions" :key="g" :label="gradeOptionLabel(g)" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="工号">
          <el-input v-model="gradeDlg.zhirenEmpNo" placeholder="选填" />
        </el-form-item>
        <el-form-item label="调整原因" required>
          <el-input v-model="gradeDlg.reason" type="textarea" :rows="2" placeholder="必填，写入审计日志" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="gradeDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="gradeDlg.busy" @click="submitGrade">确认调整</el-button>
      </template>
    </el-dialog>

    <!-- 停用 / 恢复在职状态 -->
    <el-dialog v-model="statusDlg.visible" :title="statusDlg.target === 'RESIGNED' ? '停用直营人员' : '恢复直营在职'" width="480px">
      <el-alert v-if="statusDlg.target === 'RESIGNED' && (statusDlg.row?.boundCount || 0) > 0"
                :title="`该直营人员名下还有 ${statusDlg.row.boundCount} 名 P1–P4 伙伴，停用前须指定新的接任直营人员一键移交。`"
                type="warning" :closable="false" show-icon style="margin-bottom: 14px" />
      <el-form label-width="110px">
        <el-form-item label="人员">{{ statusDlg.row?.name }}（{{ statusDlg.row?.gradeLabel }}）</el-form-item>
        <el-form-item v-if="statusDlg.target === 'RESIGNED' && (statusDlg.row?.boundCount || 0) > 0" label="接任直营管理" required>
          <el-select v-model="statusDlg.replacementOwnerId" filterable style="width: 100%" placeholder="选择接任的在职直营人员">
            <el-option v-for="o in activeOptions.filter(x => x.promoterId !== statusDlg.row?.promoterId)"
                       :key="o.promoterId" :label="o.label" :value="o.promoterId" />
          </el-select>
        </el-form-item>
        <el-form-item label="变更原因" required>
          <el-input v-model="statusDlg.reason" type="textarea" :rows="2" placeholder="必填，写入审计日志" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="statusDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="statusDlg.busy" @click="submitStatus">确定</el-button>
      </template>
    </el-dialog>

    <!-- 批量绑定未归口 P1-P4 -->
    <el-dialog v-model="batchDlg.visible" title="批量绑定 P1–P4 归口直营管理" width="760px">
      <el-alert v-if="unboundList.length === 0" title="当前所有 P1–P4 伙伴均已绑定直营管理人员，无需补绑。" type="success" :closable="false" show-icon />
      <template v-else>
        <el-form label-width="120px" style="margin-bottom: 12px">
          <el-form-item label="目标直营管理" required>
            <el-select v-model="batchDlg.directOwnerId" filterable style="width: 100%" placeholder="选择在职直营经理（M1–M5）或直营业务（D1–D5）">
              <el-option v-for="o in activeOptions" :key="o.promoterId" :label="o.label" :value="o.promoterId"
                         :disabled="batchHasP4 && !canOwnP4(o)" />
            </el-select>
            <div v-if="batchHasP4" class="hint">已选名单包含成建制 P4：按 V3.1 规范仅可绑定 M1–M5 或 D3–D5。</div>
          </el-form-item>
          <el-form-item label="绑定说明">
            <el-input v-model="batchDlg.reason" placeholder="例如：后台批量归口绑定" />
          </el-form-item>
        </el-form>
        <el-table :data="unboundList" border size="small" max-height="340" @selection-change="onBatchSelection">
          <el-table-column type="selection" width="46" />
          <el-table-column prop="id" label="ID" width="70" />
          <el-table-column prop="name" label="姓名" min-width="130" />
          <el-table-column label="角色 / 称号" width="160">
            <template #default="{ row }"><el-tag size="small">{{ row.positionCode }} · {{ roleTitle(row.positionCode) }}</el-tag></template>
          </el-table-column>
          <el-table-column label="手机号" width="130">
            <template #default="{ row }">{{ maskPhone(row.phone) }}</template>
          </el-table-column>
          <el-table-column prop="inviteCode" label="邀请码" width="105" />
        </el-table>
      </template>
      <template #footer>
        <el-button @click="batchDlg.visible = false">关闭</el-button>
        <el-button v-if="unboundList.length > 0" type="primary" :loading="batchDlg.busy"
                   :disabled="!batchDlg.directOwnerId || !batchDlg.selectedIds.length"
                   @click="submitBatchBind">
          确认绑定（已选 {{ batchDlg.selectedIds.length }} 人）
        </el-button>
      </template>
    </el-dialog>

    <!-- 名下绑定 P1-P4 团队抽屉 -->
    <el-drawer v-model="boundDrawer.visible" :title="`${boundDrawer.owner?.name || ''}（${boundDrawer.owner?.gradeLabel || ''}）名下 P1–P4 伙伴`" size="640px">
      <el-table :data="boundDrawer.rows" v-loading="boundDrawer.loading" border size="small">
        <el-table-column prop="id" label="ID" width="65" />
        <el-table-column prop="name" label="姓名" min-width="120" />
        <el-table-column label="角色 / 称号" width="155">
          <template #default="{ row }"><el-tag size="small">{{ row.positionCode }} · {{ roleTitle(row.positionCode) }}</el-tag></template>
        </el-table-column>
        <el-table-column label="手机号" width="125">
          <template #default="{ row }">{{ maskPhone(row.phone) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="110">
          <template #default="{ row }">
            <el-button link type="primary" @click="openRebind(row)">改绑直营</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>

    <!-- 单个改绑直营 -->
    <el-dialog v-model="rebindDlg.visible" title="更换归口直营管理人员" width="460px">
      <el-form label-width="105px">
        <el-form-item label="伙伴">{{ rebindDlg.partner?.name }}（{{ rebindDlg.partner?.positionCode }} · {{ roleTitle(rebindDlg.partner?.positionCode) }}）</el-form-item>
        <el-form-item label="新直营管理" required>
          <el-select v-model="rebindDlg.directOwnerId" filterable style="width: 100%">
            <el-option v-for="o in activeOptions" :key="o.promoterId" :label="o.label" :value="o.promoterId"
                       :disabled="rebindDlg.partner?.positionCode === 'P4' && !canOwnP4(o)" />
          </el-select>
          <div v-if="rebindDlg.partner?.positionCode === 'P4'" class="hint">按 V3.1 规范，成建制 P4 仅可绑定直营经理（M1–M5）或资深直营业务（D3–D5）。</div>
        </el-form-item>
        <el-form-item label="原因">
          <el-input v-model="rebindDlg.reason" placeholder="例如：区域归口调整" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rebindDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="rebindDlg.busy" @click="submitRebind">保存</el-button>
      </template>
    </el-dialog>
    </template>
  </div>
</template>

<script setup>
import { reactive, ref, computed, onMounted, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { mktDirectStaffApi } from '@/api/marketing'
import { money } from '@/utils/format'
import PromoterSelect from './PromoterSelect.vue'
import ActionPieceworkCenter from './ActionPieceworkCenter.vue'
import DirectKpiSupervision from './DirectKpiSupervision.vue'

const emit = defineEmits(['changed'])

let route = null
try { route = useRoute() } catch { route = null }

const subTab = ref('staff')
const initialCustomerId = ref(null)
const initialPromoterId = ref(null)
function syncTabFromRoute() {
  const t = route?.query?.tab
  if (t === 'actions' || t === 'kpi' || t === 'staff') subTab.value = t
  initialCustomerId.value = route?.query?.customerId ? Number(route.query.customerId) : null
  initialPromoterId.value = route?.query?.promoterId ? Number(route.query.promoterId) : null
}
syncTabFromRoute()
if (route) watch(() => route.query, syncTabFromRoute, { deep: true })

const MANAGER_GRADES = ['M1', 'M2', 'M3', 'M4', 'M5']
const SALES_GRADES = ['D1', 'D2', 'D3', 'D4', 'D5']
const ROLE_TITLES = {
  P4: '招商事业部总监',
  P3: '资深招商经理',
  P2: '高级招商主管',
  P1: '招商专员',
  P0: '驻仓客户经理'
}
const roleTitle = (code) => ROLE_TITLES[code] || code || '-'
const maskPhone = (p) => (p && p.length === 11 ? p.slice(0, 3) + '****' + p.slice(7) : p || '未录入')
async function copyInviteCode(code) {
  if (!code) return
  try {
    if (navigator?.clipboard?.writeText) await navigator.clipboard.writeText(code)
    ElMessage.success(`已复制直营专属邀请码 ${code}（散客填码注册将自动进入散客P1通道）`)
  } catch {
    ElMessage.info(`邀请码：${code}`)
  }
}

const loading = ref(false)
const staffList = ref([])
const activeOptions = ref([])
const gradeRules = ref([])
const unboundList = ref([])
const filter = reactive({ staffTrack: '', directGrade: '', keyword: '' })

const filterGradeOptions = computed(() => {
  if (filter.staffTrack === 'INT_M') return MANAGER_GRADES
  if (filter.staffTrack === 'INT_D') return SALES_GRADES
  return [...MANAGER_GRADES, ...SALES_GRADES]
})

const managerCount = computed(() => staffList.value.filter(s => s.staffTrack === 'INT_M' && s.employmentStatus === 'ACTIVE').length)
const salesCount = computed(() => staffList.value.filter(s => s.staffTrack === 'INT_D' && s.employmentStatus === 'ACTIVE').length)
const totalBoundCount = computed(() => staffList.value.reduce((sum, s) => sum + (Number(s.boundCount) || 0), 0))

function gradeOptionLabel(grade) {
  const prefix = grade.startsWith('M') ? '直营经理' : '直营业务'
  return grade.startsWith('M')
    ? `${prefix} ${grade}（零底薪 · S1~S6计件 + 10%~15%团队督导津贴 + 双池提成）`
    : `${prefix} ${grade}（零底薪 · S1~S6计件 + 双池提成 · 最低工资托底）`
}

async function loadAll() {
  loading.value = true
  try {
    const [list, opts, unbound] = await Promise.all([
      mktDirectStaffApi.list({
        staffTrack: filter.staffTrack || undefined,
        directGrade: filter.directGrade || undefined,
        keyword: filter.keyword || undefined
      }),
      mktDirectStaffApi.options(),
      mktDirectStaffApi.unboundPartners()
    ])
    staffList.value = list || []
    activeOptions.value = opts || []
    unboundList.value = unbound || []
  } finally {
    loading.value = false
  }
}

function onTrackChange() {
  if (filter.directGrade && !filterGradeOptions.value.includes(filter.directGrade)) {
    filter.directGrade = ''
  }
  loadAll()
}

function resetFilter() {
  Object.assign(filter, { staffTrack: '', directGrade: '', keyword: '' })
  loadAll()
}

// ---- 新增 / 指定直营 ----
const createDlg = reactive({
  visible: false,
  mode: 'new',
  roleType: 'INT_M',
  busy: false,
  form: { existingPromoterId: null, name: '', phone: '', directGrade: 'M1', zhirenEmpNo: '', remark: '' }
})
const createGradeOptions = computed(() => (createDlg.roleType === 'INT_M' ? MANAGER_GRADES : SALES_GRADES))
const selectedCreateRule = computed(() => gradeRules.value.find(r => r.gradeCode === createDlg.form.directGrade))

function openCreate() {
  createDlg.mode = 'new'
  createDlg.roleType = 'INT_M'
  Object.assign(createDlg.form, { existingPromoterId: null, name: '', phone: '', directGrade: 'M1', zhirenEmpNo: '', remark: '' })
  createDlg.visible = true
}

function onCreateRoleChange(val) {
  createDlg.form.directGrade = val === 'INT_M' ? 'M1' : 'D1'
}

async function submitCreate() {
  if (createDlg.mode === 'existing' && !createDlg.form.existingPromoterId) {
    return ElMessage.error('请选择现有人员档案')
  }
  if (createDlg.mode === 'new' && !createDlg.form.name.trim()) {
    return ElMessage.error('请填写直营人员姓名')
  }
  createDlg.busy = true
  try {
    const payload = createDlg.mode === 'existing'
      ? {
          existingPromoterId: createDlg.form.existingPromoterId,
          directGrade: createDlg.form.directGrade,
          zhirenEmpNo: createDlg.form.zhirenEmpNo,
          remark: createDlg.form.remark
        }
      : {
          name: createDlg.form.name.trim(),
          phone: createDlg.form.phone.trim(),
          directGrade: createDlg.form.directGrade,
          zhirenEmpNo: createDlg.form.zhirenEmpNo,
          remark: createDlg.form.remark
        }
    await mktDirectStaffApi.create(payload)
    ElMessage.success('直营管理人员已保存')
    createDlg.visible = false
    await loadAll()
    emit('changed')
  } finally {
    createDlg.busy = false
  }
}

// ---- 调整直营等级 ----
const gradeDlg = reactive({ visible: false, row: null, roleType: 'INT_M', directGrade: 'M1', zhirenEmpNo: '', reason: '', busy: false })
const editGradeOptions = computed(() => (gradeDlg.roleType === 'INT_M' ? MANAGER_GRADES : SALES_GRADES))

function openGradeDialog(row) {
  gradeDlg.row = row
  gradeDlg.roleType = row.staffTrack === 'INT_D' ? 'INT_D' : 'INT_M'
  gradeDlg.directGrade = row.directGrade || (gradeDlg.roleType === 'INT_M' ? 'M1' : 'D1')
  gradeDlg.zhirenEmpNo = row.zhirenEmpNo || ''
  gradeDlg.reason = ''
  gradeDlg.visible = true
}

function onEditRoleChange(val) {
  gradeDlg.directGrade = val === 'INT_M' ? 'M1' : 'D1'
}

async function submitGrade() {
  if (!gradeDlg.reason.trim()) return ElMessage.error('请填写等级调整原因')
  gradeDlg.busy = true
  try {
    await mktDirectStaffApi.updateGrade(gradeDlg.row.promoterId, {
      directGrade: gradeDlg.directGrade,
      zhirenEmpNo: gradeDlg.zhirenEmpNo,
      reason: gradeDlg.reason.trim()
    })
    ElMessage.success('直营等级已更新')
    gradeDlg.visible = false
    await loadAll()
    emit('changed')
  } finally {
    gradeDlg.busy = false
  }
}

// ---- 停用 / 恢复 ----
const statusDlg = reactive({ visible: false, row: null, target: 'RESIGNED', replacementOwnerId: null, reason: '', busy: false })
function openStatusDialog(row, target) {
  Object.assign(statusDlg, { visible: true, row, target, replacementOwnerId: null, reason: '', busy: false })
}
async function submitStatus() {
  if (!statusDlg.reason.trim()) return ElMessage.error('请填写变更原因')
  if (statusDlg.target === 'RESIGNED' && (statusDlg.row?.boundCount || 0) > 0 && !statusDlg.replacementOwnerId) {
    return ElMessage.error('请选择接任直营管理人员')
  }
  statusDlg.busy = true
  try {
    await mktDirectStaffApi.updateStatus(statusDlg.row.promoterId, {
      employmentStatus: statusDlg.target,
      replacementOwnerId: statusDlg.replacementOwnerId,
      reason: statusDlg.reason.trim()
    })
    ElMessage.success('状态已更新')
    statusDlg.visible = false
    await loadAll()
    emit('changed')
  } finally {
    statusDlg.busy = false
  }
}

// ---- 批量绑定待归口 P1-P4 ----
const batchDlg = reactive({ visible: false, directOwnerId: null, reason: '后台批量绑定直营归口', selectedIds: [], busy: false })
async function openBatchBind() {
  unboundList.value = (await mktDirectStaffApi.unboundPartners()) || []
  batchDlg.directOwnerId = activeOptions.value[0]?.promoterId || null
  batchDlg.selectedIds = []
  batchDlg.visible = true
}
function onBatchSelection(rows) {
  batchDlg.selectedIds = rows.map(r => r.id)
}
async function submitBatchBind() {
  if (!batchDlg.directOwnerId) return ElMessage.error('请选择目标直营管理')
  if (!batchDlg.selectedIds.length) return ElMessage.error('请勾选要绑定的 P1–P4 伙伴')
  batchDlg.busy = true
  try {
    await mktDirectStaffApi.batchBind({
      promoterIds: batchDlg.selectedIds,
      directOwnerId: batchDlg.directOwnerId,
      reason: batchDlg.reason || '后台批量绑定直营归口'
    })
    ElMessage.success(`已成功绑定 ${batchDlg.selectedIds.length} 名伙伴`)
    batchDlg.visible = false
    await loadAll()
    emit('changed')
  } finally {
    batchDlg.busy = false
  }
}

// ---- 名下绑定抽屉与改绑 ----
const boundDrawer = reactive({ visible: false, owner: null, rows: [], loading: false })
async function openBoundDrawer(row) {
  boundDrawer.owner = row
  boundDrawer.visible = true
  boundDrawer.loading = true
  try {
    boundDrawer.rows = (await mktDirectStaffApi.boundPartners(row.promoterId)) || []
  } finally {
    boundDrawer.loading = false
  }
}

const P4_ALLOWED_GRADES = new Set(['M1', 'M2', 'M3', 'M4', 'M5', 'D3', 'D4', 'D5'])
const canOwnP4 = (opt) => P4_ALLOWED_GRADES.has(String(opt?.directGrade || '').toUpperCase())
const batchHasP4 = computed(() => {
  const selected = new Set(batchDlg.selectedIds)
  return unboundList.value.some(u => selected.has(u.id) && String(u.positionCode || '').toUpperCase() === 'P4')
})
const rebindDlg = reactive({ visible: false, partner: null, directOwnerId: null, reason: '', busy: false })
function openRebind(partner) {
  Object.assign(rebindDlg, { visible: true, partner, directOwnerId: partner.internalOwnerId || null, reason: '', busy: false })
}
async function submitRebind() {
  if (!rebindDlg.directOwnerId) return ElMessage.error('请选择新的直营管理人员')
  rebindDlg.busy = true
  try {
    await mktDirectStaffApi.bind({
      promoterId: rebindDlg.partner.id,
      directOwnerId: rebindDlg.directOwnerId,
      reason: rebindDlg.reason || '后台调整直营归口'
    })
    ElMessage.success('直营归口已更换')
    rebindDlg.visible = false
    await loadAll()
    if (boundDrawer.visible && boundDrawer.owner) {
      boundDrawer.rows = (await mktDirectStaffApi.boundPartners(boundDrawer.owner.promoterId)) || []
    }
    emit('changed')
  } finally {
    rebindDlg.busy = false
  }
}

onMounted(async () => {
  try {
    gradeRules.value = (await mktDirectStaffApi.gradeRules()) || []
  } catch {
    gradeRules.value = []
  }
  await loadAll()
})
</script>

<style scoped>
.direct-mgmt-wrap { display: flex; flex-direction: column; gap: 12px; }
.direct-sub-nav { margin-bottom: 4px; }
.kpi-row { margin-bottom: 4px; }
.kpi-card {
  background: var(--el-bg-color-overlay);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  padding: 14px 16px;
}
.kpi-card.clickable { cursor: pointer; transition: border-color .2s, box-shadow .2s; }
.kpi-card.clickable:hover { border-color: var(--el-color-primary); box-shadow: 0 2px 10px rgba(0,0,0,.06); }
.kpi-card.alert { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.kpi-label { font-size: 13px; color: var(--el-text-color-secondary); }
.kpi-value { font-size: 24px; font-weight: 700; margin: 6px 0 4px; color: var(--el-text-color-primary); }
.kpi-value.primary { color: var(--el-color-primary); }
.kpi-value.success { color: var(--el-color-success); }
.kpi-value.danger { color: var(--el-color-danger); }
.kpi-value .unit { font-size: 13px; font-weight: 400; color: var(--el-text-color-secondary); }
.kpi-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.toolbar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 12px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.name-cell { font-weight: 600; }
.sub-note { font-size: 12px; color: var(--el-text-color-secondary); }
</style>
