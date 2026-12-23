<template>
  <div class="page-container mkt-page">
    <div class="search-bar">
      <el-form :inline="true" :model="query">
        <el-form-item label="名称/编码"><el-input v-model="query.keyword" clearable style="width: 180px" /></el-form-item>
        <el-form-item label="加盟状态">
          <el-select v-model="query.joinStatus" placeholder="全部" clearable style="width: 140px">
            <el-option v-for="(t, v) in JOIN" :key="v" :label="t" :value="Number(v)" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" /><div class="table-card">
      <div class="toolbar">
        <el-button type="primary" @click="openDialog()"><el-icon><Plus /></el-icon>新增云仓(提交加盟申请)</el-button>
        <el-button type="warning" plain @click="scaleVisible = true">🚀 换仓/大促/隐私/快递集采工作簿 (Sheet 11~15)</el-button>
        <el-button @click="maintenanceVisible = true">加盟云仓维护记录</el-button>
      </div>
      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="code" label="编码" width="120" />
        <el-table-column prop="name" label="名称" min-width="180"><template #default="{row}"><div>{{row.name}}</div><div class="project-note">{{projectLabel(row.projectId)}}</div></template></el-table-column>
        <el-table-column prop="region" label="区域" width="100" />
        <el-table-column prop="contact" label="联系人" width="100" />
        <el-table-column prop="phone" label="电话" width="130" />
        <el-table-column label="加盟状态" width="110">
          <template #default="{ row }"><el-tag :type="joinType(row.joinStatus)">{{ JOIN[row.joinStatus] }}</el-tag><div v-if="row.joinStatus === 8" class="hint">历史待删除记录，正在处理<br />原因：{{ row.deleteReason }}</div></template>
        </el-table-column>
        <el-table-column label="订单接入" width="170"><template #default="{ row }">
          <el-select :model-value="row.orderMode" placeholder="待选择" size="small" style="width:145px" :disabled="acting || ![3,4,5,6].includes(row.joinStatus)" @change="mode => changeOrderMode(row, mode)">
            <el-option label="云山发货量同步" value="yunshan" />
            <el-option label="外部 ERP" value="erp" />
          </el-select>
        </template></el-table-column>
        <el-table-column label="对接状态" width="270">
          <template #default="{ row }">
            <div class="erp-line">
              <span class="erp-label">订单推送</span>
              <el-tag :type="erpType(row.erpStatus)" size="small">{{ ERP[row.erpStatus] || '未知' }}</el-tag>
              <el-button :disabled="acting || [7,8].includes(row.joinStatus)" link type="primary" size="small" class="erp-link" @click="openErp(row)">{{ row.erpStatus === 2 ? '管理连接' : '去连接' }}</el-button>
            </div>
            <div v-if="canQueryYunshan" class="erp-line">
              <span class="erp-label">发货量同步</span>
              <el-tag :type="syncView(row).type" size="small">{{ syncView(row).text }}</el-tag>
              <el-button :disabled="acting || [7,8].includes(row.joinStatus)" link type="primary" size="small" class="erp-link" @click="openYunshan(row)">{{ syncView(row).configured ? '管理同步' : '去配置' }}</el-button>
            </div>
            <div v-if="canQueryYunshan && syncView(row).detail" class="erp-sub">{{ syncView(row).detail }}</div>
          </template>
        </el-table-column>
        <el-table-column label="V3准入" width="155">
          <template #default="{ row }">
            <template v-if="dispatchView(row).admitted">
              <el-tag :type="dispatchView(row).freeze ? 'warning' : 'success'" size="small">
                {{ dispatchView(row).tier }}级 · {{ dispatchView(row).score }}分
              </el-tag>
              <div class="erp-sub" style="margin-left:0">
                保证金 ¥{{ dispatchView(row).deposit }}<span v-if="dispatchView(row).freeze"> · 冻新客</span>
              </div>
            </template>
            <el-tag v-else-if="dispatchLoaded" type="warning" size="small">未准入登记</el-tag>
            <span v-else class="project-note">—</span>
          </template>
        </el-table-column>
        <el-table-column label="结算周期" width="90"><template #default="{ row }">{{ CYCLE[row.settleCycle] }}</template></el-table-column>
        <el-table-column label="操作" width="630" fixed="right">
          <template #default="{ row }">
            <el-button v-if="canAuditAdmission && ![7,8].includes(row.joinStatus)" :disabled="acting" link type="warning" @click="openAdmission(row)">{{ dispatchView(row).admitted ? '准入/保证金' : '准入登记' }}</el-button>
            <el-button :disabled="acting" link type="success" @click="openFulfillmentWorkbook(row)">验仓/SLA/理赔</el-button>
            <el-button :disabled="acting" link type="primary" @click="openP0Drawer(row)">驻仓P0</el-button>
            <el-button :disabled="acting" link type="primary" @click="openSteps(row)">进度</el-button>
            <el-button :disabled="acting || [7,8].includes(row.joinStatus)" link type="primary" @click="openDialog(row)">编辑</el-button>
            <template v-if="row.joinStatus === 2">
              <el-button :disabled="acting" link type="success" @click="act(row, 'passQualification', '资质审核通过')">审核通过</el-button>
              <el-button :disabled="acting" link type="danger" @click="withReason(row, 'rejectQualification', '驳回资质')">驳回</el-button>
            </template>
            <template v-else-if="row.joinStatus === 3">
              <el-button :disabled="acting || row.erpStatus !== 2 || row.orderMode !== 'erp'" link type="success" @click="act(row, 'confirmErp', 'ERP 已确认，进入协议环节')">ERP 已联通，继续</el-button>
            </template>
            <el-button v-else-if="row.joinStatus === 4" link type="success" @click="signAgreement(row)">上传协议并启用</el-button>
            <el-button v-else-if="row.joinStatus === 5" link type="warning" @click="withReason(row, 'pause', '暂停云仓')">暂停</el-button>
            <el-button v-else-if="row.joinStatus === 6" link type="success" @click="act(row, 'resume', '已恢复')">恢复</el-button>
            <el-button v-if="[5, 6].includes(row.joinStatus)" link type="danger" @click="withReason(row, 'exit', '云仓退出')">退出</el-button>
            <el-button v-if="canDelete" :disabled="acting" link type="danger" @click="openDelete(row)">删除</el-button>

          </template>
        </el-table-column>
      </el-table>
      <el-pagination class="pager" background layout="total, prev, pager, next, sizes"
                     :total="total" v-model:current-page="query.pageNo"
                     v-model:page-size="query.pageSize" :page-sizes="[10,20,50]" @change="load" />
    </div>

    <el-dialog v-model="dialog.visible" :title="dialog.title" width="640px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item label="编码" prop="code"><el-input v-model="form.code" placeholder="WH-HZ-001" :disabled="!!form.id" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="名称" prop="name"><el-input v-model="form.name" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="区域" prop="region"><el-input v-model="form.region" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="结算周期">
            <el-select v-model="form.settleCycle" style="width: 100%"><el-option v-for="(t, v) in CYCLE" :key="v" :label="t" :value="Number(v)" /></el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="联系人" prop="contact"><el-input v-model="form.contact" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="电话" prop="phone"><el-input v-model="form.phone" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="面积 ㎡"><el-input-number v-model="form.areaSqm" :min="0" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="日处理单量"><el-input-number v-model="form.dailyCapacity" :min="0" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="地址" prop="address"><el-input v-model="form.address" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="品类"><el-input v-model="form.categories" placeholder="家居 / 服饰 / 食品 …" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="云仓费率表">
            <div><span>每票（元）</span><el-input-number v-model="cost.perOrder" :min="0" :precision="2" placeholder="未约定" /><span>每件（元）</span><el-input-number v-model="cost.perItem" :min="0" :precision="2" placeholder="未约定" /><p class="hint">园区应付云仓的成本单价；请填写真实约定，用于生成结算单。</p></div>
          </el-form-item></el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 驻仓客户经理 P0 管理抽屉 -->
    <el-drawer v-model="p0Drawer.visible" :title="`驻仓客户经理 P0 管理 · ${p0Drawer.warehouse?.name || ''}`" size="640px">
      <el-alert type="info" :closable="false" show-icon style="margin-bottom: 12px"
        title="P0 为加盟云仓内部驻仓客户经理（固定享池一 15% + 池二 5% 护价奖）。云仓可设置多名 P0，云仓主账号在小程序端可将客户分配给指定 P0；未设子 P0 时由云仓主账号自动兼任。" />
      <el-descriptions v-if="p0Drawer.owner" :column="2" border size="small" style="margin-bottom: 14px">
        <el-descriptions-item label="云仓主账号（兜底P0）">{{ p0Drawer.owner.name || '—' }}</el-descriptions-item>
        <el-descriptions-item label="主账号登录手机">{{ p0Drawer.owner.phone || '—' }}</el-descriptions-item>
      </el-descriptions>
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px">
        <strong>驻仓 P0 列表（{{ p0Drawer.staff.length }} 人）</strong>
        <el-button size="small" type="primary" @click="openP0Form()">+ 新增驻仓 P0</el-button>
      </div>
      <el-table :data="p0Drawer.staff" v-loading="p0Drawer.loading" border size="small" empty-text="暂无子 P0（当前由云仓主账号自动兼任）">
        <el-table-column prop="name" label="姓名" min-width="100" />
        <el-table-column prop="phone" label="登录手机号" width="125" />
        <el-table-column prop="assignedCustomerCount" label="已分客户" width="85" align="center" />
        <el-table-column label="微信授权" width="90" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.wechatBound ? 'success' : 'info'">{{ row.wechatBound ? '已绑定' : '待授权' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="75" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'danger'">{{ row.status === 1 ? '启用' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="80" align="center">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openP0Form(row)">编辑</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>

    <el-dialog v-model="p0Form.visible" :title="p0Form.id ? '编辑驻仓 P0' : '新增驻仓 P0'" width="420px">
      <el-form label-width="95px" size="small">
        <el-form-item label="真实姓名" required><el-input v-model="p0Form.name" placeholder="填写驻仓客户经理姓名" /></el-form-item>
        <el-form-item label="登录手机号" required><el-input v-model="p0Form.phone" maxlength="11" placeholder="11位手机号，用于小程序扫码登录" /></el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="p0Form.status">
            <el-radio :value="1">启用</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="p0Form.visible = false">取消</el-button>
        <el-button type="primary" :loading="p0Form.busy" @click="saveP0">保存</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="steps.visible" :title="`加盟进度 · ${steps.row?.name || ''}`" size="480px" @close="closeSteps">
      <div v-loading="steps.loading" class="progress-content">
        <el-alert v-if="steps.error" :title="steps.error" type="error" :closable="false" />
        <div class="progress-summary">
          <el-tag v-if="!steps.loading && !steps.error" :type="joinType(steps.row?.joinStatus)">当前加盟状态：{{ JOIN[steps.row?.joinStatus] || '未知' }}</el-tag>
          <el-button :loading="steps.loading" @click="openSteps(steps.row)">{{ steps.error ? '重试' : '刷新进度' }}</el-button>
        </div>
        <template v-if="!steps.loading && !steps.error">
          <el-steps class="onboarding-history" direction="vertical" :active="activeStep" finish-status="success">
            <el-step v-for="s in steps.list" :key="s.step" :title="s.step === 5 && inactiveProgress ? '启用（历史记录）' : STEP[s.step]" :status="stepStatus(s)">
              <template #description><p>{{ stepDesc(s) }}</p><WarehouseAttachments :model-value="parseFiles(s.attachments)" readonly /></template>
            </el-step>
            <el-step v-if="inactiveProgress" :title="`当前状态：${JOIN[steps.row.joinStatus]}`" :status="steps.row.joinStatus === 7 ? 'error' : 'process'">
              <template #description>
                <p>{{ progressNotice }}</p>
                <template v-if="steps.row.joinStatus === 8">
                  <p>历史待删除记录，正在处理；也可在列表中立即删除。</p>
                  <p>删除原因：{{ steps.row.deleteReason || '未记录' }}</p>
                </template>
              </template>
            </el-step>
          </el-steps>
          <p v-if="!inactiveProgress && steps.row?.joinStatus !== 5" class="hint">审核后可选择云山发货量同步，再提交已签署协议；外部 ERP 接入单独配置。</p>
        </template>
      </div>
    </el-drawer>
    <WarehouseAgreementUpload v-model:visible="agreement.visible" :warehouse="agreement.row" @saved="load" />
    <WarehouseMaintenance v-model="maintenanceVisible" />
    <WarehouseFulfillmentWorkbookDrawer v-model="wbDrawer.visible" :warehouse="wbDrawer.row" :project-id="projectStore.currentProjectId" />
    <WarehouseScaleBarriersDrawer v-model="scaleVisible" :project-id="projectStore.currentProjectId" />
    <el-dialog v-model="admission.visible" title="云仓 V3.1 准入四关与履约保证金登记" width="min(92vw, 560px)"
      :close-on-click-modal="false" :close-on-press-escape="!admission.busy" :show-close="!admission.busy">
      <p style="margin:0 0 12px">云仓：<strong>{{ admission.row?.name }}</strong>（{{ admission.row?.code }}）</p>
      <el-alert :closable="false" type="info" show-icon style="margin-bottom:14px"
        title="完成准入四关核验并实缴履约保证金后，云仓立即进入全国调度池（新入池默认赋 A 级 85 分并开放选仓派单）。" />
      <el-form label-width="130px" size="small">
        <el-form-item label="实缴履约保证金" required>
          <el-input-number v-model="admission.paidDepositAmount" :min="1" :precision="2" :step="10000" style="width: 220px" />
          <span style="margin-left:8px;color:var(--el-text-color-secondary)">元</span>
        </el-form-item>
        <el-form-item label="沙箱测试单闭环" required>
          <el-input-number v-model="admission.sandboxTestOrderCount" :min="0" :max="999" style="width: 140px" />
          <span style="margin-left:8px;color:var(--el-text-color-secondary)">笔（要求 ≥ 3 笔）</span>
        </el-form-item>
        <el-form-item label="四关核验确认">
          <div style="display:flex;flex-direction:column;gap:6px">
            <el-checkbox v-model="admission.qualAndStdRateFiled">已完成营业执照 / 消防资审与标准价卡备案</el-checkbox>
            <el-checkbox v-model="admission.erpSignatureVerified">已完成接口验签（或云仓发货量同步通道核验）</el-checkbox>
            <el-checkbox v-model="admission.heartbeat24hStable">连续 24 小时心跳稳定（或同步通道在线稳定）</el-checkbox>
            <el-checkbox v-model="admission.sandboxDualSigned">双方已完成沙箱联调签字确认</el-checkbox>
          </div>
        </el-form-item>
      </el-form>
      <el-alert v-if="admission.error" :title="admission.error" type="error" :closable="false" style="margin-top:8px" />
      <template #footer>
        <el-button :disabled="admission.busy" @click="admission.visible = false">取消</el-button>
        <el-button type="primary" :loading="admission.busy" @click="submitAdmission">确认准入登记</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="removal.visible" title="删除加盟云仓" width="min(92vw, 520px)"
      :close-on-click-modal="false" :close-on-press-escape="!removal.busy" :show-close="!removal.busy">
      <p>确认删除云仓「{{ removal.row?.name }}」（{{ removal.row?.code }}）？</p>
      <el-alert :closable="false" type="warning" title="确认后立即从业务列表移除并停用关联账号和接入权限，删除后不可撤销。无未结束合同的客户退回待分派，历史档案及维护记录保留。" />
      <el-input v-model="removal.reason" type="textarea" :rows="4" maxlength="500" show-word-limit :disabled="removal.busy" placeholder="请填写删除原因（必填）" style="margin-top:16px" />
      <el-alert v-if="removal.error" :title="removal.error" type="error" :closable="false" />
      <template #footer><el-button :disabled="removal.busy" @click="removal.visible=false">取消</el-button><el-button type="danger" :loading="removal.busy" @click="submitDelete">立即删除</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { reactive, ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { mktWarehouseApi, mktYunshanApi } from '@/api/marketing'
import { marketingV3Api } from '@/api/marketingV3'
import WarehouseAgreementUpload from '@/components/WarehouseAgreementUpload.vue'
import WarehouseAttachments from '@/components/WarehouseAttachments.vue'
import WarehouseMaintenance from './WarehouseMaintenance.vue'
import WarehouseFulfillmentWorkbookDrawer from './WarehouseFulfillmentWorkbookDrawer.vue'
import WarehouseScaleBarriersDrawer from './WarehouseScaleBarriersDrawer.vue'
import { hasPermission } from '@/utils/permission'
import { useProjectStore } from '@/stores/project'
const projectStore = useProjectStore()
const router = useRouter()
const projectLabel = id => id == null ? '待分配园区' : (projectStore.projects.find(p => p.id === id)?.name || `园区 #${id}`)
function parseFiles(raw){try{return JSON.parse(raw||'[]').filter(f=>f.id)}catch{return []}}

const JOIN = { 1: '申请', 2: '资质审核', 3: '待配置订单接入', 4: '待签协议', 5: '已启用', 6: '暂停', 7: '退出', 8: '冻结待删除' }
const ERP = { 0: '未对接', 1: '已联通(沙箱)', 2: '已联通(正式)', 3: '断连' }
const CYCLE = { 1: '周', 2: '半月', 3: '月' }
const STEP = { 1: '提交申请', 2: '资质审核', 3: '确认订单接入方式', 4: '签加盟协议', 5: '启用' }
const joinType = (v) => ({ 1: 'warning', 2: 'warning', 3: 'primary', 4: 'warning', 5: 'success', 6: 'warning', 7: 'danger' }[v] || 'info')
const erpType = (v) => ({ 1: 'success', 2: 'success', 3: 'danger' }[v] || 'info')

// 云仓发货量同步状态(云山主动拉取，与订单推送型 ERP 对接是两套状态)
const canQueryYunshan = computed(() => hasPermission('crm:marketing:erp:query'))
const syncMap = ref({})
function syncView(row) {
  const s = syncMap.value[String(row.id)]
  if (!s) return { type: 'info', text: '读取中…', configured: false, detail: '' }
  if (!s.mappings) return { type: 'info', text: '未配置', configured: false, detail: '' }
  if (!s.activeMappings) return { type: 'warning', text: '已停用', configured: true, detail: '客户关联均已停用，历史快照仍可查询' }
  const when = s.lastSyncAt ? String(s.lastSyncAt).slice(0, 16) : ''
  const detail = when ? `最近拉取 ${when} ${s.lastSyncOk === 1 ? '成功' : '失败'}` : '尚未拉取'
  return { type: s.lastSyncOk === 0 ? 'danger' : 'success', text: s.lastSyncOk === 0 ? '已配置 · 拉取失败' : '已配置', configured: true, detail }
}
async function loadSyncStatus() {
  const ids = (list.value || []).map(r => r.id)
  if (!canQueryYunshan.value || !ids.length) { syncMap.value = {}; return }
  try {
    const rows = await mktYunshanApi.syncStatus(ids)
    syncMap.value = Object.fromEntries((rows || []).map(s => [String(s.warehouseId), s]))
  } catch { syncMap.value = Object.fromEntries(ids.map(id => [String(id), { mappings: 0, activeMappings: 0 }])) }
}

// V3.1 准入登记状态（crm_warehouse_dispatch_ext）与四关/保证金登记弹窗
const canAuditAdmission = computed(() => hasPermission('crm:marketing:warehouse:audit') || hasPermission('ROLE_admin'))
const dispatchMap = ref({})
const dispatchLoaded = ref(false)
function dispatchView(row) {
  const d = dispatchMap.value[String(row.id)]
  const admitted = Boolean(d && Number(d.erpPassed) === 1 && Number(d.depositBalance) > 0)
  return {
    admitted,
    tier: d?.tierGrade || 'A',
    score: d?.totalScore != null ? Number(d.totalScore).toFixed(0) : '85',
    deposit: d?.depositBalance != null ? Number(d.depositBalance).toLocaleString('zh-CN', { maximumFractionDigits: 2 }) : '0',
    rawDeposit: d?.depositBalance != null ? Number(d.depositBalance) : 0,
    freeze: Boolean(d?.freezeNewLeads)
  }
}
async function loadDispatchStatus() {
  if (!marketingV3Api || typeof marketingV3Api.overview !== 'function') return
  try {
    const res = await marketingV3Api.overview(undefined, projectStore.currentProjectId, { silent: true })
    const rows = Array.isArray(res?.warehouses) ? res.warehouses : []
    dispatchMap.value = Object.fromEntries(rows.map(w => [String(w.warehouseId), w]))
    dispatchLoaded.value = true
  } catch {
    dispatchLoaded.value = false
  }
}
const admission = reactive({
  visible: false,
  row: null,
  busy: false,
  error: '',
  paidDepositAmount: 50000,
  sandboxTestOrderCount: 3,
  qualAndStdRateFiled: true,
  erpSignatureVerified: true,
  heartbeat24hStable: true,
  sandboxDualSigned: true
})
function openAdmission(row) {
  if (!canAuditAdmission.value || acting.value || admission.busy) return
  const current = dispatchView(row)
  Object.assign(admission, {
    visible: true,
    row,
    busy: false,
    error: '',
    paidDepositAmount: current.rawDeposit > 0 ? current.rawDeposit : 50000,
    sandboxTestOrderCount: 3,
    qualAndStdRateFiled: true,
    erpSignatureVerified: true,
    heartbeat24hStable: true,
    sandboxDualSigned: true
  })
}
async function submitAdmission() {
  if (!canAuditAdmission.value || admission.busy || !admission.row) return
  if (!(Number(admission.paidDepositAmount) > 0)) {
    admission.error = '实缴履约保证金须大于 0 元'
    return
  }
  admission.busy = true
  admission.error = ''
  try {
    const res = await marketingV3Api.activateFourGates({
      warehouseId: admission.row.id,
      qualAndStdRateFiled: admission.qualAndStdRateFiled,
      erpSignatureVerified: admission.erpSignatureVerified,
      sandboxTestOrderCount: Number(admission.sandboxTestOrderCount || 0),
      heartbeat24hStable: admission.heartbeat24hStable,
      sandboxDualSigned: admission.sandboxDualSigned,
      paidDepositAmount: Number(admission.paidDepositAmount)
    })
    ElMessage.success(`云仓准入登记已完成（${res?.tierGrade || 'A'}级 · 保证金 ¥${res?.depositBalance ?? admission.paidDepositAmount}）`)
    admission.visible = false
    await load()
  } catch (e) {
    admission.error = e?.message || '准入登记失败，请核对四关条件后重试'
  } finally {
    admission.busy = false
  }
}

const loading = ref(false), saving = ref(false), acting = ref(false), error = ref('')
const list = ref([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', joinStatus: null })
const canDelete = computed(() => hasPermission('ROLE_admin'))
const maintenanceVisible = ref(false)
const scaleVisible = ref(false)
const removal = reactive({ visible: false, row: null, reason: '', busy: false, error: '' })
function openDelete(row) {
  if (!canDelete.value || acting.value || removal.busy) return
  Object.assign(removal, { visible: true, row, reason: '', error: '' })
}
async function submitDelete() {
  if (!canDelete.value || removal.busy || !removal.row) return
  const reason = removal.reason.trim()
  if (!reason || reason.length > 500) { removal.error = '操作原因必填且不能超过500字'; return }
  removal.busy = true; removal.error = ''
  try {
    await mktWarehouseApi.remove(removal.row.id, { reason })
    ElMessage.success('云仓已删除，立即生效')
    removal.visible = false; await load()
  } catch (e) { removal.error = e.message || '操作失败，请重试' }
  finally { removal.busy = false }
}

async function load() {
  loading.value = true; error.value=''
  try {
    const res = await mktWarehouseApi.page(query)
    list.value = res.records; total.value = res.total
    loadSyncStatus()
    loadDispatchStatus()
  } catch(e){error.value=e.message||'云仓读取失败，请重试'} finally { loading.value = false }
}
function search() { query.pageNo = 1; load() }
function reset() { Object.assign(query, { pageNo: 1, keyword: '', joinStatus: null }); load() }

const formRef = ref()
const dialog = reactive({ visible: false, title: '' })
const emptyForm = () => ({ id: null, code: '', name: '', region: '', contact: '', phone: '', address: '', areaSqm: null, dailyCapacity: null, categories: '', settleCycle: 3, feeModel: null })
const form = reactive(emptyForm())
const cost = reactive({ perOrder: undefined, perItem: undefined })
const pickForm = (row) => Object.fromEntries(Object.entries(row).filter(([k]) => k in form))
const rules = {
  code: [{ required: true, message: '请输入编码', trigger: 'blur' }],
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }]
    ,contact: [{ required: true, message: '请输入联系人', trigger: 'blur' }]
    ,phone: [{ required: true, pattern: /^1\d{10}$/, message: '请输入11位手机号', trigger: 'blur' }]
    ,region: [{ required: true, message: '请输入所在区域', trigger: 'blur' }]
    ,address: [{ required: true, message: '请输入详细地址', trigger: 'blur' }]
}
function openDialog(row) {
  dialog.visible = true
  dialog.title = row ? '编辑云仓' : '新增云仓(提交加盟申请)'
  Object.assign(form, emptyForm(), row ? pickForm(row) : {})
  let price = {}; try { price = JSON.parse(row?.feeModel || "{}") } catch {}
  cost.perOrder = price.perOrder; cost.perItem = price.perItem
}
async function submit() {
  if(saving.value || !await formRef.value.validate().catch(()=>false))return
  form.feeModel=cost.perOrder==null&&cost.perItem==null?null:JSON.stringify({perOrder:cost.perOrder||0,perItem:cost.perItem||0})
  saving.value=true
  try{if(form.id)await mktWarehouseApi.update(form);else await mktWarehouseApi.apply(form);ElMessage.success('已保存');dialog.visible=false;await load()}finally{saving.value=false}
}
async function act(row,fn,okMsg){if(acting.value)return;acting.value=true;try{await mktWarehouseApi[fn](row.id,fn==='passQualification'?{version:row.version}:undefined);ElMessage.success(okMsg);await load()}finally{acting.value=false}}
async function openErp(row) {
  if (acting.value || [7, 8].includes(row.joinStatus)) return
  const query = { warehouseId: row.id }
  if (row.joinStatus === 3) query.onboarding = 1
  await router.push({ path: '/crm/marketing/erp', query })
}
async function openYunshan(row) {
  if (acting.value || [7, 8].includes(row.joinStatus)) return
  await router.push({ path: '/crm/marketing/erp', query: { warehouseId: row.id, source: 'yunshan' } })
}
async function changeOrderMode(row, mode) {
  if (acting.value || mode === row.orderMode) return
  if (mode === 'erp' && row.joinStatus !== 3 && row.erpStatus !== 2) {
    ElMessage.warning('请先完成 ERP 正式环境连接，连接成功后再切换接入方式')
    await openErp(row)
    return
  }
  const manual = mode === 'yunshan'
  const message = manual
    ? '切换后，订单绩效按云山每日发货量同步计算，不再通过外部 ERP 推送订单。ERP 凭证和历史日志会保留。'
    : '切换后，新订单将通过已联通的外部 ERP 接入。请确认正式系统已准备好。'
  try {
    await ElMessageBox.confirm(message, `切换为${manual ? '云山发货量同步' : '外部 ERP'}`, { type: 'warning', confirmButtonText: '确认切换' })
    acting.value = true
    await mktWarehouseApi[manual ? 'useYunshan' : 'selectErp'](row.id)
    ElMessage.success(`已切换为${manual ? '云山发货量同步' : '外部 ERP'}`)
    await load()
    if (!manual && row.joinStatus === 3) await router.push({ path: '/crm/marketing/erp', query: { warehouseId: row.id, onboarding: 1 } })
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') error.value = e.message || '订单接入方式切换失败'
  } finally { acting.value = false }
}
async function withReason(row,fn,title){if(acting.value)return;try{const {value}=await ElMessageBox.prompt('请填写原因（写入审计）',title,{inputPattern:/\S+/,inputErrorMessage:'原因必填'});acting.value=true;await mktWarehouseApi[fn](row.id,{reason:value});ElMessage.success('已处理');await load()}catch(e){if(e!=='cancel'&&e!=='close')error.value=e.message||'操作失败'}finally{acting.value=false}}
const agreement = reactive({ visible: false, row: null })
function signAgreement(row) { agreement.row = row; agreement.visible = true }
const wbDrawer = reactive({ visible: false, row: null })
function openFulfillmentWorkbook(row) { Object.assign(wbDrawer, { visible: true, row }) }

const p0Drawer = reactive({ visible: false, warehouse: null, owner: null, staff: [], loading: false })
const p0Form = reactive({ visible: false, id: null, name: '', phone: '', status: 1, busy: false })
async function openP0Drawer(row) {
  p0Drawer.warehouse = row
  p0Drawer.visible = true
  p0Drawer.loading = true
  try {
    const res = await mktWarehouseApi.staff(row.id)
    p0Drawer.owner = res?.owner || null
    p0Drawer.staff = res?.staff || []
  } catch (e) {
    ElMessage.error(e?.message || '读取驻仓 P0 列表失败')
  } finally {
    p0Drawer.loading = false
  }
}
function openP0Form(person) {
  Object.assign(p0Form, {
    visible: true,
    id: person?.id || null,
    name: person?.name || '',
    phone: person?.phone || '',
    status: person?.status ?? 1,
    busy: false
  })
}
async function saveP0() {
  if (!p0Form.name.trim() || !p0Form.phone.trim()) return ElMessage.warning('请填写驻仓 P0 姓名和手机号')
  p0Form.busy = true
  try {
    const payload = { name: p0Form.name.trim(), phone: p0Form.phone.trim(), status: p0Form.status }
    if (p0Form.id) await mktWarehouseApi.updateStaff(p0Drawer.warehouse.id, p0Form.id, payload)
    else await mktWarehouseApi.createStaff(p0Drawer.warehouse.id, payload)
    ElMessage.success('驻仓 P0 已保存并同步绩效档案')
    p0Form.visible = false
    await openP0Drawer(p0Drawer.warehouse)
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    p0Form.busy = false
  }
}

const steps = reactive({ visible: false, row: null, list: [], loading: false, error: '' })
let stepsRequest = 0
async function openSteps(row) {
  if (!row) return
  const request = ++stepsRequest
  Object.assign(steps, { row: { ...row }, list: [], visible: true, loading: true, error: '' })
  try {
    const [warehouse, history] = await Promise.all([mktWarehouseApi.get(row.id), mktWarehouseApi.steps(row.id)])
    if (request !== stepsRequest) return
    steps.row = warehouse
    steps.list = history
    const listed = list.value.find(item => item.id === warehouse.id)
    if (listed) Object.assign(listed, warehouse)
  } catch (e) {
    if (request === stepsRequest) steps.error = e.message || '加盟进度读取失败，请重试'
  } finally {
    if (request === stepsRequest) steps.loading = false
  }
}
function closeSteps() { ++stepsRequest; steps.loading = false }
const inactiveProgress = computed(() => [6, 7, 8].includes(steps.row?.joinStatus))
const progressNotice = computed(() => ({
  6: '云仓已暂停，恢复后方可继续承接业务。此前已完成的加盟步骤保留。',
  7: '云仓已退出，不再承接新业务。此前已完成的加盟步骤仅作为历史记录保留。',
  8: '历史待删除记录，系统将自动处理；也可在列表中立即删除。此前的加盟记录保留。'
}[steps.row?.joinStatus] || ''))
const activeStep = computed(() => steps.list.filter(s => s.status === 2).length)
const stepStatus = (s) => s.status === 1 && inactiveProgress.value ? 'wait' : ({ 2: 'success', 3: 'error', 1: 'process' }[s.status] || 'wait')
const stepDesc = (s) => (s.status === 3 ? `驳回:${s.rejectReason || ''}` : s.doneTime ? `完成于 ${s.doneTime}` : s.status === 1 ? (inactiveProgress.value ? '当前未继续办理' : '进行中') : '')

onMounted(load)
</script>

<style scoped>
.pager { margin-top: 16px; justify-content: flex-end; }
.project-note { margin-top: 4px; color: var(--el-text-color-secondary); font-size: 12px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; margin-top: 16px; }
.erp-link { display: block; margin: 4px 0 0; padding: 0; }
.progress-content { min-height: 120px; }
.progress-summary { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 24px; }
.onboarding-history :deep(.el-step) { flex-basis: auto !important; min-height: 108px; }
.erp-line { display: flex; align-items: center; gap: 6px; line-height: 26px; }
.erp-label { color: var(--el-text-color-secondary); font-size: 12px; width: 62px; flex: none; }
.erp-sub { color: var(--el-text-color-secondary); font-size: 12px; margin: 0 0 2px 68px; }
</style>
