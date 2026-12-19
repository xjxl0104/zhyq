<template>
  <div :class="embedded ? 'v3-supervision-page' : 'page-container v3-supervision-page'" data-testid="v3-direct-supervision">
    <header class="sup-hero">
      <div>
        <div class="sup-badges">
          <span class="sup-pill sup-pill--gold">直营督导 V3.1</span>
          <span class="sup-pill">零底薪 S1~S6 动作计件 + 劳动法最低工资托底 + 双池实收提成</span>
          <span class="sup-pill">HR网关：{{ hrProvider === 'zhiren' ? '集团知人(Zhiren)直连' : '本地闭环算薪(支持热切知人)' }}</span>
        </div>
        <h1 class="sup-title">园区自聘直营过程督导、S1~S6 动作计件与知人算薪中心</h1>
        <p class="sup-sub">小单先行(3/7/12/8/70元)· S6首月发货自动定级补差 · 90天三要素去重 · LBS≤500m · M 48h审核(10%~15%督导津贴)· 15%抽查一票否决</p>
      </div>
      <div class="sup-actions">
        <el-date-picker
          v-model="evalMonth"
          type="month"
          value-format="YYYY-MM"
          :clearable="false"
          size="small"
          style="width: 128px"
          aria-label="督导账期"
          @change="loadActionConsole"
        />
        <el-button size="small" :loading="loading" @click="loadActionConsole">刷新</el-button>
        <el-button size="small" type="success" plain :loading="exporting" data-testid="btn-export-payroll" @click="exportPayrollCsv">
          导出动作工资单
        </el-button>
        <el-button size="small" type="primary" plain @click="$router.push('/crm/marketing/v3-dispatch')">
          返回全国调度总控 ›
        </el-button>
      </div>
    </header>

    <!-- 顶层督导核心指标卡（100% 源自后端实时台账，支持 L1→L2→L3 透明下钻） -->
    <section class="sup-kpi-grid" aria-label="直营过程督导核心指标">
      <article v-for="card in kpiCards" :key="card.key" class="sup-kpi-card" :data-testid="`sup-card-${card.key}`">
        <div class="sup-kpi-top">
          <span class="sup-kpi-title">{{ card.title }}</span>
          <button type="button" class="sup-drill-btn" :data-testid="`sup-drill-${card.key}`" @click="openDrilldown(card)">
            三层下钻 ›
          </button>
        </div>
        <div class="sup-kpi-val-row">
          <span class="sup-kpi-val">{{ card.value }}</span>
          <el-tag :type="card.tagType" size="small">{{ card.badge }}</el-tag>
        </div>
        <p class="sup-kpi-foot">{{ card.foot }}</p>
      </article>
    </section>

    <el-alert
      v-if="actionConsoleError"
      type="error"
      show-icon
      :closable="true"
      style="margin-bottom: 12px"
      :title="actionConsoleError"
    />

    <!-- 当前生效 S1~S6 单价基线条（来自后端 actionRules） -->
    <div v-if="actionRules.length" class="sup-rule-strip">
      <span class="sup-rule-head">生效计件规则：</span>
      <el-tag v-for="r in actionRules" :key="r.stageCode" size="small" effect="plain" type="info">
        {{ r.stageCode }} {{ r.stageName }} · 小¥{{ r.smallPrice }} / 中¥{{ r.midPrice ?? '-' }} / 大¥{{ r.largePrice ?? '-' }}
      </el-tag>
    </div>

    <el-tabs v-model="activeTab" class="sup-tabs" data-testid="sup-tabs">
      <!-- Tab 1: S1~S6 动作督办榜与 48h 经理审核 -->
      <el-tab-pane :label="`① 动作督办与48h审核 (${actionRecords.length})`" name="board">
        <div class="sup-panel">
          <div class="sup-panel-head">
            <div>
              <h3>直营团队 S1~S6 过程动作红黄绿灯督办榜</h3>
              <p>绿灯达标（已通过审核）· 黄灯待审（待经理 48h 核验）· 红灯预警（15% 抽查查实造假一票否决或转化率熔断）</p>
            </div>
            <div class="sup-filter-inline">
              <el-select v-model="recordFilter.stageCode" placeholder="全部阶段" clearable size="small" style="width: 112px">
                <el-option v-for="s in ['S1','S2','S3','S4','S5','S6']" :key="s" :label="s" :value="s" />
              </el-select>
              <el-select v-model="recordFilter.auditStatus" placeholder="全部状态" clearable size="small" style="width: 145px">
                <el-option label="待经理48h审核" value="PENDING_M_AUDIT" />
                <el-option label="绿灯达标" value="APPROVED" />
                <el-option label="已驳回" value="REJECTED" />
                <el-option label="90天零元重复" value="ZERO_DUPLICATE" />
                <el-option label="红灯预警(造假否决)" value="FRAUD_VETOED" />
              </el-select>
            </div>
          </div>

          <div class="sup-table-wrap">
            <el-table :data="filteredRecords" v-loading="loading" border stripe size="small" empty-text="当前账期暂无动作提报记录">
              <el-table-column label="预警灯" width="108">
                <template #default="{ row }">
                  <el-tag :type="recordLamp(row).type" effect="dark" size="small">{{ recordLamp(row).label }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="stageCode" label="阶段" width="68" align="center">
                <template #default="{ row }"><el-tag size="small">{{ row.stageCode }}</el-tag></template>
              </el-table-column>
              <el-table-column label="提交人" width="115">
                <template #default="{ row }">{{ staffLabel(row.promoterId) }}</template>
              </el-table-column>
              <el-table-column prop="customerName" label="客户 / 品牌" min-width="150">
                <template #default="{ row }">
                  <div>{{ row.customerName || '—' }}</div>
                  <div v-if="row.brandShopName" class="sup-sub-cell">{{ row.brandShopName }}</div>
                </template>
              </el-table-column>
              <el-table-column prop="contactPhone" label="决策人电话" width="122" />
              <el-table-column label="核验物证" width="140">
                <template #default="{ row }">
                  <span v-if="row.gpsDistanceM != null">LBS {{ row.gpsDistanceM }}m</span>
                  <span v-else-if="row.showingCode">核销码 {{ row.showingCode }}</span>
                  <span v-else-if="row.trueupTier">S6定级 {{ row.trueupTier }}</span>
                  <span v-else class="sup-sub-cell">常规举证</span>
                </template>
              </el-table-column>
              <el-table-column label="先行 / 补差(元)" width="130" align="right">
                <template #default="{ row }">
                  <button type="button" class="sup-link-btn" @click="openRowDrilldown(row)">
                    ¥{{ fmtAmt(row.basePaidAmount) }}
                    <span v-if="Number(row.trueupDiffAmount) > 0"> +¥{{ fmtAmt(row.trueupDiffAmount) }}</span> ›
                  </button>
                </template>
              </el-table-column>
              <el-table-column prop="submittedAt" label="提交时间" width="155" />
              <el-table-column label="48h 审核操作" width="175" fixed="right">
                <template #default="{ row }">
                  <template v-if="row.auditStatus === 'PENDING_M_AUDIT'">
                    <el-button link type="success" size="small" :data-testid="`btn-audit-pass-${row.id}`" @click="doAuditAction(row, true)">
                      通过
                    </el-button>
                    <el-button link type="danger" size="small" :data-testid="`btn-audit-reject-${row.id}`" @click="doAuditAction(row, false)">
                      驳回
                    </el-button>
                  </template>
                  <el-button link type="primary" size="small" @click="openRowDrilldown(row)">溯源</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 2: 2号 15% 运营电话抽查与造假一票否决 -->
      <el-tab-pane :label="`② 15% 运营抽查与否决 (${actionSpotChecks.length})`" name="spot">
        <div class="sup-panel">
          <div class="sup-panel-head">
            <div>
              <h3>每月 2 号按人抽取 15% 运营电话回访核验（查实造假触发整月归零 + M 2 倍倒扣）</h3>
              <p>所有抽查工单均落库审计；锁单后查实造假将自动进入财务冲红追回清单</p>
            </div>
            <div class="sup-filter-inline">
              <el-tag type="warning">账期：{{ evalMonth }}</el-tag>
              <el-button
                size="small"
                type="warning"
                plain
                :loading="busyAction"
                data-testid="btn-sample-spot"
                @click="runSampleSpotChecks"
              >
                抽取 15% 运营抽查池
              </el-button>
            </div>
          </div>

          <div class="sup-table-wrap">
            <el-table :data="actionSpotChecks" v-loading="loading" border stripe size="small" empty-text="当前账期暂无待抽查工单">
              <el-table-column prop="id" label="工单ID" width="76" />
              <el-table-column prop="actionRecordId" label="动作ID" width="80" />
              <el-table-column label="提交人" width="115">
                <template #default="{ row }">{{ staffLabel(row.promoterId) }}</template>
              </el-table-column>
              <el-table-column label="审核经理 M" width="115">
                <template #default="{ row }">{{ row.managerId ? staffLabel(row.managerId) : '—' }}</template>
              </el-table-column>
              <el-table-column label="抽查状态" width="138">
                <template #default="{ row }">
                  <el-tag size="small" :type="spotTagType(row.checkStatus)">{{ spotStatusLabel(row.checkStatus) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="checkerName" label="核查人" width="100" />
              <el-table-column prop="checkNote" label="核查备注" min-width="190" />
              <el-table-column label="核验定性" width="180" fixed="right">
                <template #default="{ row }">
                  <template v-if="row.checkStatus === 'PENDING'">
                    <el-button link type="success" size="small" :data-testid="`btn-spot-real-${row.id}`" @click="doResolveSpotCheck(row, true)">
                      真实有效
                    </el-button>
                    <el-button link type="danger" size="small" :data-testid="`btn-spot-fraud-${row.id}`" @click="doResolveSpotCheck(row, false)">
                      查实造假否决
                    </el-button>
                  </template>
                  <span v-else class="sup-sub-cell">已定性</span>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 3: 5日锁单、月度动作台账与知人 Outbox -->
      <el-tab-pane :label="`③ 5日锁单台账与知人 Outbox (${actionLedgers.length})`" name="payroll">
        <div class="sup-panel">
          <div class="sup-panel-head">
            <div>
              <h3>每月 5 日锁单汇总（零底薪计件 + 劳动法最低工资托底 + 运营总监解冻 + 知人 Outbox）</h3>
              <p>当月应发 = MAX(当地最低工资标准, 个人动作费 + S6首月补差 + M督导津贴 − 造假倒扣) + 15日实收双池提成</p>
            </div>
            <div class="sup-filter-inline">
              <el-button size="small" type="primary" :loading="busyAction" data-testid="btn-lock-day5" @click="runLockDay5Actions">
                5日锁单并入队知人
              </el-button>
              <el-button size="small" plain :loading="syncingZhiren" data-testid="btn-sync-zhiren" @click="refreshZhirenOutbox">
                刷新知人同步箱
              </el-button>
            </div>
          </div>

          <el-alert
            v-if="syncFeedback"
            type="success"
            show-icon
            :closable="true"
            style="margin-bottom: 12px"
            :title="syncFeedback"
          />

          <div class="sup-table-wrap" style="margin-bottom: 18px">
            <el-table :data="actionLedgers" v-loading="loading" border stripe size="small" empty-text="当前账期暂无月度动作台账，请在 5 日执行锁单汇总">
              <el-table-column label="人员" width="120">
                <template #default="{ row }">{{ staffLabel(row.promoterId) }}</template>
              </el-table-column>
              <el-table-column prop="staffTrack" label="轨道" width="84" />
              <el-table-column label="个人动作费" width="108" align="right">
                <template #default="{ row }">¥{{ fmtAmt(row.selfActionAmount) }}</template>
              </el-table-column>
              <el-table-column label="S6首月补差" width="108" align="right">
                <template #default="{ row }">¥{{ fmtAmt(row.s6TrueupAmount) }}</template>
              </el-table-column>
              <el-table-column label="M督导津贴" width="104" align="right">
                <template #default="{ row }">¥{{ fmtAmt(row.mgrAllowanceAmount) }}</template>
              </el-table-column>
              <el-table-column label="造假倒扣" width="96" align="right">
                <template #default="{ row }">¥{{ fmtAmt(row.fraudPenaltyAmount) }}</template>
              </el-table-column>
              <el-table-column label="最低工资线" width="104" align="right">
                <template #default="{ row }">¥{{ fmtAmt(row.minWageFloor) }}</template>
              </el-table-column>
              <el-table-column label="托底补足" width="98" align="right">
                <template #default="{ row }">¥{{ fmtAmt(row.floorTopupAmount) }}</template>
              </el-table-column>
              <el-table-column label="5日锁单应发" width="114" align="right">
                <template #default="{ row }"><b>¥{{ fmtAmt(row.finalPayableAmount) }}</b></template>
              </el-table-column>
              <el-table-column label="风控状态" width="112">
                <template #default="{ row }">
                  <el-tag v-if="Number(row.fraudVetoed) === 1" size="small" type="danger">红灯预警·造假</el-tag>
                  <el-tag v-else-if="Number(row.conversionFrozen) === 1" size="small" type="warning">转化率熔断</el-tag>
                  <el-tag v-else size="small" type="success">绿灯达标</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="ledgerStatus" label="台账状态" width="115" />
              <el-table-column label="风控解冻" width="125" fixed="right">
                <template #default="{ row }">
                  <el-button
                    v-if="Number(row.conversionFrozen) === 1"
                    link
                    type="warning"
                    size="small"
                    :data-testid="`btn-unfreeze-${row.id}`"
                    @click="doUnfreezeLedger(row)"
                  >
                    运营总监解冻
                  </el-button>
                  <span v-else class="sup-sub-cell">—</span>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <h4 class="sup-sub-title">知人 (Zhiren) 算薪同步箱 Outbox（{{ zhirenOutboxRows.length }} 条）</h4>
          <div class="sup-table-wrap">
            <el-table :data="zhirenOutboxRows" v-loading="syncingZhiren" border stripe size="small" empty-text="当前账期暂无知人同步箱记录">
              <el-table-column prop="id" label="ID" width="70" />
              <el-table-column prop="bizMonth" label="账期" width="95" />
              <el-table-column label="员工" width="120">
                <template #default="{ row }">{{ row.empName || row.zhirenEmpNo || staffLabel(row.promoterId) }}</template>
              </el-table-column>
              <el-table-column prop="eventType" label="事件类型" width="130" />
              <el-table-column label="同步状态" width="110">
                <template #default="{ row }">
                  <el-tag size="small" :type="outboxTagType(row.syncStatus || row.status)">
                    {{ row.syncStatus || row.status || 'PENDING' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="errorMsg" label="回执 / 异常说明" min-width="200">
                <template #default="{ row }">{{ row.errorMsg || row.responseMsg || '—' }}</template>
              </el-table-column>
              <el-table-column label="操作" width="100" fixed="right">
                <template #default="{ row }">
                  <el-button
                    v-if="(row.syncStatus || row.status) !== 'SYNCED' && (row.syncStatus || row.status) !== 'SUCCESS'"
                    link
                    type="primary"
                    size="small"
                    :data-testid="`btn-retry-outbox-${row.id}`"
                    @click="doRetryOutbox(row)"
                  >
                    重试推送
                  </el-button>
                  <span v-else class="sup-sub-cell">已同步</span>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 三层下钻抽屉（L1结论 -> L2公式 -> L3底层物证，全部基于后端实时记录装配） -->
    <el-drawer
      v-model="drillDrawer.visible"
      :title="drillDrawer.title"
      :size="isMobile ? '94%' : '540px'"
      append-to-body
    >
      <div v-if="drillDrawer.spec" class="sup-drill-body" data-testid="sup-drill-drawer">
        <div class="sup-drill-sec">
          <h4>L1 · 当前督导核定结论</h4>
          <div class="sup-drill-highlight">{{ drillDrawer.spec.l1Conclusion }}</div>
        </div>
        <div class="sup-drill-sec">
          <h4>L2 · 精确计分公式与扣分规则</h4>
          <p class="sup-formula">{{ drillDrawer.spec.l2Formula }}</p>
        </div>
        <div class="sup-drill-sec">
          <h4>L3 · 底层签到水印、GPS 围栏与关联单据物证</h4>
          <ul class="sup-evidence-list">
            <li v-for="(ev, idx) in drillDrawer.spec.l3Evidence" :key="idx">{{ ev }}</li>
          </ul>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { marketingV3Api } from '@/api/marketingV3'
import { mktDirectStaffApi } from '@/api/marketing'
import { useProjectStore } from '@/stores/project'

defineProps({ embedded: { type: Boolean, default: false } })
const project = useProjectStore()
const evalMonth = ref(new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit' }).format(new Date()))
const activeTab = ref('board')
const hrProvider = ref('local')
const loading = ref(false)
const busyAction = ref(false)
const exporting = ref(false)
const syncingZhiren = ref(false)
const syncFeedback = ref('')
const isMobile = ref(typeof window !== 'undefined' ? window.innerWidth <= 768 : false)

function onResize() {
  if (typeof window !== 'undefined') isMobile.value = window.innerWidth <= 768
}

const directOptions = ref([])
const actionRules = ref([])
const actionRecords = ref([])
const actionSpotChecks = ref([])
const actionLedgers = ref([])
const zhirenOutboxRows = ref([])
const actionConsoleError = ref('')
const recordFilter = reactive({ stageCode: '', auditStatus: '' })

function fmtAmt(v) {
  const n = Number(v || 0)
  return Number.isFinite(n) ? n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) : '0.00'
}

function staffLabel(id) {
  if (!id) return '—'
  const hit = directOptions.value.find(o => Number(o.promoterId) === Number(id))
  return hit ? hit.label : `#${id}`
}

function recordLamp(row) {
  if (row.auditStatus === 'FRAUD_VETOED') return { type: 'danger', label: '红灯预警' }
  if (row.auditStatus === 'APPROVED') return { type: 'success', label: '绿灯达标' }
  if (row.auditStatus === 'PENDING_M_AUDIT') return { type: 'warning', label: '黄灯待审' }
  if (row.auditStatus === 'REJECTED') return { type: 'info', label: '已驳回' }
  return { type: 'info', label: '90天重复' }
}

function spotStatusLabel(st) {
  return { PENDING: '待回访核验', VERIFIED_REAL: '核定真实有效', FRAUD_CONFIRMED: '查实造假否决' }[st] || st
}

function spotTagType(st) {
  return { PENDING: 'warning', VERIFIED_REAL: 'success', FRAUD_CONFIRMED: 'danger' }[st] || 'info'
}

function outboxTagType(st) {
  if (st === 'SYNCED' || st === 'SUCCESS') return 'success'
  if (st === 'FAILED') return 'danger'
  return 'warning'
}

const filteredRecords = computed(() => actionRecords.value.filter(r => {
  if (recordFilter.stageCode && r.stageCode !== recordFilter.stageCode) return false
  if (recordFilter.auditStatus && r.auditStatus !== recordFilter.auditStatus) return false
  return true
}))

const approvedCount = computed(() => actionRecords.value.filter(r => r.auditStatus === 'APPROVED').length)
const pendingAuditCount = computed(() => actionRecords.value.filter(r => r.auditStatus === 'PENDING_M_AUDIT').length)
const fraudCount = computed(() =>
  actionRecords.value.filter(r => r.auditStatus === 'FRAUD_VETOED').length +
  actionLedgers.value.filter(l => Number(l.conversionFrozen) === 1).length
)
const nonDupTotal = computed(() => actionRecords.value.filter(r => r.auditStatus !== 'ZERO_DUPLICATE').length)
const passRateText = computed(() => nonDupTotal.value > 0 ? `${((approvedCount.value / nonDupTotal.value) * 100).toFixed(1)}%` : '0.0%')
const pendingSpotCount = computed(() => actionSpotChecks.value.filter(s => s.checkStatus === 'PENDING').length)
const totalPayableAmount = computed(() =>
  actionLedgers.value.reduce((sum, l) => sum + Number(l.finalPayableAmount || 0), 0)
)
const totalFloorTopup = computed(() =>
  actionLedgers.value.reduce((sum, l) => sum + Number(l.floorTopupAmount || 0), 0)
)
const totalApprovedMoney = computed(() =>
  actionRecords.value
    .filter(r => r.auditStatus === 'APPROVED')
    .reduce((sum, r) => sum + Number(r.basePaidAmount || 0) + Number(r.trueupDiffAmount || 0), 0)
)

const kpiCards = computed(() => [
  {
    key: 'greenRate',
    title: '动作审核绿灯达标率',
    value: passRateText.value,
    badge: `绿灯达标 ${approvedCount.value} · 红灯预警 ${fraudCount.value}`,
    tagType: fraudCount.value > 0 ? 'danger' : 'success',
    foot: `账期 ${evalMonth.value} 有效提报 ${nonDupTotal.value} 笔 · 90天去重拦截自动标零`,
    l1Conclusion: `${evalMonth.value} 账期共录入 ${actionRecords.value.length} 笔动作（去重后有效 ${nonDupTotal.value} 笔），绿灯达标 ${approvedCount.value} 笔，红灯预警 ${fraudCount.value} 笔。`,
    l2Formula: '动作达标率 = 已审核通过笔数 ÷ (提报总数 − 90天零元重复笔数) × 100%；小单先行 S1~S5(3/7/12/8/70元) + S6首月真实发货定级补差',
    l3Evidence: [
      `已通过动作累计金额 ¥${fmtAmt(totalApprovedMoney.value)}（含 S6 首月补差）`,
      'S3 现场拜访须通过相机实时水印照 + LBS ≤ 500m 围栏硬校验，超距自动拦截不计件',
      'S5 看仓须经驻仓 P0 现场扫码核实真实决策人并回传核销码'
    ]
  },
  {
    key: 'review48h',
    title: '待经理 48h 审核动作',
    value: `${pendingAuditCount.value} 笔`,
    badge: pendingAuditCount.value > 0 ? '需 48h 内核验' : '当前已清零',
    tagType: pendingAuditCount.value > 0 ? 'warning' : 'success',
    foot: 'M 48h 审核下属动作享 10%~15% 团队督导津贴（无陪访费）',
    l1Conclusion: `${evalMonth.value} 账期当前待经理 48 小时内核验的动作共 ${pendingAuditCount.value} 笔，已完成审核通过 ${approvedCount.value} 笔。`,
    l2Formula: '经理审核权责 = 48h 内查验 S1 录音 / S2 十项画像与截图 / S3 水印照与定位 / S4 报价 / S5 核销码；本人动作由上级或运营终审',
    l3Evidence: [
      '系统强制防自审：经理不可审核本人提交的动作记录',
      '若 15% 抽查发现造假，审核放行经理须承担 2 倍连带倒扣'
    ]
  },
  {
    key: 'spotChecks',
    title: '15% 运营抽查与否决',
    value: `${pendingSpotCount.value} / ${actionSpotChecks.value.length}`,
    badge: pendingSpotCount.value > 0 ? '待电话回访' : '抽查队列已核清',
    tagType: pendingSpotCount.value > 0 ? 'warning' : 'primary',
    foot: '每月 2 号按人随机抽取 15% 动作工单进行电话复核',
    l1Conclusion: `${evalMonth.value} 账期抽查工单总数 ${actionSpotChecks.value.length} 笔，待回访 ${pendingSpotCount.value} 笔。`,
    l2Formula: '抽查一票否决：查实虚假动作即标记 FRAUD_VETOED，当月提交人动作费清零，审批经理 2 倍倒扣',
    l3Evidence: actionSpotChecks.value.length
      ? actionSpotChecks.value.slice(0, 4).map(s => `工单 #${s.id} · 动作 #${s.actionRecordId} · 状态 ${spotStatusLabel(s.checkStatus)}`)
      : ['当前账期尚未抽取 15% 运营抽查工单，可在下方「15% 运营抽查与否决」页签一键抽取']
  },
  {
    key: 'payrollFloor',
    title: '5日锁单应发与最低工资托底',
    value: `¥${fmtAmt(totalPayableAmount.value)}`,
    badge: `托底补足 ¥${fmtAmt(totalFloorTopup.value)}`,
    tagType: 'success',
    foot: `月度台账 ${actionLedgers.value.length} 人 · 知人 Outbox ${zhirenOutboxRows.value.length} 条`,
    l1Conclusion: `${evalMonth.value} 账期已汇总 ${actionLedgers.value.length} 名直营人员月度动作台账，5 日锁单应发合计 ¥${fmtAmt(totalPayableAmount.value)}，最低工资托底补足 ¥${fmtAmt(totalFloorTopup.value)}。`,
    l2Formula: '当月应发 = MAX(当地最低工资标准, 个人动作费 + S6首月补差 + M督导津贴 − 造假倒扣)；第 3 月转化率熔断须运营总监实名解冻',
    l3Evidence: [
      `知人同步箱当前记录 ${zhirenOutboxRows.value.length} 条，支持失败单据幂等重试`,
      '未回款双池提成按 15 号实收穿透原则暂挂，不影响劳动法最低工资托底保障'
    ]
  }
])

const drillDrawer = reactive({ visible: false, title: '', spec: null })
function openDrilldown(card) {
  drillDrawer.title = `${card.title} · 三层透明溯源`
  drillDrawer.spec = card
  drillDrawer.visible = true
}

function openRowDrilldown(row) {
  let evLines = []
  if (row.evidenceJson) {
    try {
      const ev = JSON.parse(row.evidenceJson)
      if (ev.callDurationSec != null) evLines.push(`通话时长：${ev.callDurationSec} 秒 · 录音引用：${ev.callRecording || '未上传'}`)
      if (ev.deviceLocation) evLines.push(`设备实时坐标：${ev.deviceLocation.longitude}, ${ev.deviceLocation.latitude}（${ev.deviceLocation.recordedAt || ''}）`)
      if (Array.isArray(ev.watermarkPhotos)) evLines.push(`现场水印照数量：${ev.watermarkPhotos.length} 张`)
      if (ev.quoteSummary) evLines.push(`定制报价说明：${ev.quoteSummary}`)
    } catch {
      evLines.push(`原始证据记录：${String(row.evidenceJson).slice(0, 120)}`)
    }
  }
  if (row.gpsDistanceM != null) evLines.push(`服务端球面测距：${row.gpsDistanceM} 米（要求 ≤ 500 米）`)
  if (row.showingCode) evLines.push(`驻仓 P0 扫码核销码：${row.showingCode}`)
  if (row.mAuditNote) evLines.push(`审核备注：${row.mAuditNote}`)
  if (!evLines.length) evLines.push('该动作暂无附加物证字段')

  drillDrawer.title = `动作 #${row.id}（${row.stageCode}）· 三层透明溯源`
  drillDrawer.spec = {
    l1Conclusion: `${staffLabel(row.promoterId)} 提交的 ${row.stageCode} 动作（客户：${row.customerName || '—'}），当前状态：${recordLamp(row).label}，先行 ¥${fmtAmt(row.basePaidAmount)} + 补差 ¥${fmtAmt(row.trueupDiffAmount)}。`,
    l2Formula: 'V3.1 零底薪计件：小单先行入库，90天三要素去重，M 48h审核，S6 首月真实发货满 30 天按真实日均单量自动定级补差。',
    l3Evidence: evLines
  }
  drillDrawer.visible = true
}

async function loadActionConsole() {
  loading.value = true
  actionConsoleError.value = ''
  try {
    const [rulesRes, recRes, spotRes, ledRes] = await Promise.all([
      marketingV3Api.actionRules?.(),
      marketingV3Api.actionRecords?.({ bizMonth: evalMonth.value }),
      marketingV3Api.actionSpotChecks?.({ bizMonth: evalMonth.value }),
      marketingV3Api.actionLedgers?.({ bizMonth: evalMonth.value })
    ])
    actionRules.value = rulesRes?.data || rulesRes || []
    actionRecords.value = recRes?.data || recRes || []
    actionSpotChecks.value = spotRes?.data || spotRes || []
    actionLedgers.value = ledRes?.data || ledRes || []
  } catch (_) {
    actionRecords.value = []
    actionSpotChecks.value = []
    actionLedgers.value = []
    actionConsoleError.value = '动作记录、抽查与台账读取失败：请检查网络或权限后刷新重试'
  } finally {
    loading.value = false
  }
  await refreshZhirenOutbox(true)
}

async function refreshZhirenOutbox(silent = false) {
  if (typeof marketingV3Api.v3ZhirenOutbox !== 'function') return
  syncingZhiren.value = true
  try {
    const res = await marketingV3Api.v3ZhirenOutbox({ bizMonth: evalMonth.value })
    const raw = res?.data || res || []
    zhirenOutboxRows.value = Array.isArray(raw) ? raw : (raw.records || [])
    if (!silent) {
      syncFeedback.value = `已同步 ${evalMonth.value} 账期知人(Zhiren) Outbox 共 ${zhirenOutboxRows.value.length} 条记录。`
    }
  } catch (err) {
    zhirenOutboxRows.value = []
    if (!silent) {
      ElMessage.error(err?.message || '知人同步箱读取失败')
    }
  } finally {
    syncingZhiren.value = false
  }
}

async function runAction(task, successMessage) {
  busyAction.value = true
  try {
    await task()
    if (successMessage) ElMessage.success(successMessage)
  } catch (err) {
    ElMessage.error(err?.message || '操作未执行')
  } finally {
    busyAction.value = false
  }
  await loadActionConsole()
}

async function doAuditAction(row, approve) {
  let note = approve ? '经理48h核验通过' : '证据不足驳回'
  if (!approve) {
    try {
      const { value } = await ElMessageBox.prompt('请填写驳回原因（写入审核留痕）', '驳回动作', {
        inputPattern: /\S+/,
        inputErrorMessage: '驳回原因不能为空'
      })
      note = value.trim()
    } catch {
      return
    }
  }
  await runAction(
    () => marketingV3Api.auditAction(row.id, { approve, note }),
    approve ? '已审核通过' : '已驳回该动作'
  )
}

async function runSampleSpotChecks() {
  await runAction(async () => {
    const res = await marketingV3Api.sampleSpotChecks(evalMonth.value)
    const d = res?.data || res || {}
    ElMessage.success(`已完成 15% 抽查池抽取：本次新增 ${d.sampledCount ?? 0} 条待抽查工单`)
  })
}

async function doResolveSpotCheck(row, verifiedReal) {
  await runAction(
    () => marketingV3Api.resolveSpotCheck(row.id, {
      verifiedReal,
      checkerName: '运营稽核',
      note: verifiedReal ? '电话核实真实有效' : '查实虚假动作，触发一票否决与M 2倍倒扣'
    }),
    verifiedReal ? '已核定真实有效' : '已触发造假一票否决与M 2倍倒扣'
  )
}

async function runLockDay5Actions() {
  await runAction(async () => {
    const res = await marketingV3Api.lockActionLedgers(evalMonth.value)
    const d = res?.data || res || {}
    ElMessage.success(`已完成 ${evalMonth.value} 5日锁单并入队知人 Outbox（涉及 ${d.staffCount ?? 0} 人，新入队 ${d.enqueuedOutbox ?? 0} 条）`)
  })
}

async function doUnfreezeLedger(row) {
  let reason = ''
  try {
    const { value } = await ElMessageBox.prompt('请填写运营总监解冻审批理由（写入审计日志）', '运营总监解冻转化率熔断', {
      inputPattern: /\S+/,
      inputErrorMessage: '解冻原因不能为空'
    })
    reason = value.trim()
  } catch {
    return
  }
  await runAction(
    () => marketingV3Api.unfreezeActionLedger(row.id, reason),
    '已完成运营总监解冻'
  )
}

async function doRetryOutbox(row) {
  await runAction(
    () => marketingV3Api.retryV3ZhirenOutbox(row.id),
    `已重新提交知人 Outbox #${row.id}`
  )
}

async function exportPayrollCsv() {
  exporting.value = true
  try {
    const blob = await marketingV3Api.exportActionPayslips(evalMonth.value)
    if (typeof Blob !== 'undefined' && typeof URL !== 'undefined' && URL.createObjectURL) {
      const url = URL.createObjectURL(blob instanceof Blob ? blob : new Blob([blob], { type: 'text/csv;charset=utf-8;' }))
      const link = document.createElement('a')
      link.href = url
      link.download = `直营动作计件工资表-${evalMonth.value}.csv`
      link.click()
      URL.revokeObjectURL(url)
    }
    ElMessage.success(`已导出 ${evalMonth.value} 直营动作计件工资表`)
  } catch (err) {
    ElMessage.error(err?.message || '导出失败（请先完成 5 日锁单）')
  } finally {
    exporting.value = false
  }
}

onMounted(async () => {
  if (typeof window !== 'undefined') window.addEventListener('resize', onResize)
  try {
    directOptions.value = (await mktDirectStaffApi.options?.()) || []
  } catch {
    directOptions.value = []
  }
  try {
    if (project.currentProjectId) {
      const res = await marketingV3Api.overview(evalMonth.value, project.currentProjectId)
      const data = res?.data || res || {}
      if (data.hrProvider) hrProvider.value = data.hrProvider
    }
  } catch {
    // 忽略概览读取异常，继续加载动作台账
  }
  await loadActionConsole()
})

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') window.removeEventListener('resize', onResize)
})
</script>

<style scoped>
.v3-supervision-page { display: flex; flex-direction: column; gap: 16px; }
.sup-hero {
  background: linear-gradient(135deg, #0f172a 0%, #1e40af 100%);
  color: #fff;
  padding: 18px 22px;
  border-radius: 12px;
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 14px;
}
.sup-badges { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
.sup-pill {
  background: rgba(255, 255, 255, 0.14);
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
}
.sup-pill--gold { background: #f59e0b; color: #0f172a; font-weight: 800; }
.sup-title { margin: 0 0 6px; font-size: 20px; font-weight: 800; }
.sup-sub { margin: 0; font-size: 13px; color: #cbd5e1; }
.sup-actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.sup-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 960px) {
  .sup-kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 560px) {
  .sup-kpi-grid { grid-template-columns: 1fr; }
}
.sup-kpi-card {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 14px 16px;
}
.sup-kpi-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.sup-kpi-title { font-size: 13px; color: #475569; font-weight: 700; }
.sup-drill-btn, .sup-link-btn {
  border: none;
  background: none;
  color: #2563eb;
  font-weight: 700;
  cursor: pointer;
  padding: 0;
  font-size: 12.5px;
}
.sup-kpi-val-row { display: flex; align-items: baseline; justify-content: space-between; margin: 10px 0 6px; gap: 8px; flex-wrap: wrap; }
.sup-kpi-val { font-size: 22px; font-weight: 900; color: #0f172a; }
.sup-kpi-foot { margin: 0; font-size: 12px; color: #64748b; }
.sup-rule-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 10px 14px;
}
.sup-rule-head { font-size: 12.5px; font-weight: 700; color: #334155; }
.sup-panel { background: #fff; border: 1px solid #e2e8f0; border-radius: 10px; padding: 16px; }
.sup-panel-head { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.sup-panel-head h3 { margin: 0 0 4px; font-size: 15px; color: #0f172a; }
.sup-panel-head p { margin: 0; font-size: 12.5px; color: #64748b; }
.sup-filter-inline { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.sup-table-wrap { width: 100%; overflow-x: auto; }
.sup-sub-cell { font-size: 12px; color: #94a3b8; }
.sup-sub-title { margin: 10px 0 10px; font-size: 14px; font-weight: 700; color: #0f172a; }
.sup-drill-body { display: flex; flex-direction: column; gap: 16px; }
.sup-drill-sec h4 { margin: 0 0 8px; font-size: 14px; color: #0f172a; }
.sup-drill-highlight { background: #eff6ff; border-left: 4px solid #2563eb; padding: 10px 12px; border-radius: 6px; font-size: 13px; color: #1e3a8a; }
.sup-formula { background: #f8fafc; border: 1px solid #e2e8f0; padding: 10px 12px; border-radius: 6px; font-family: monospace; font-size: 12.5px; margin: 0; }
.sup-evidence-list { margin: 0; padding-left: 18px; color: #334155; font-size: 13px; line-height: 1.7; }
</style>
