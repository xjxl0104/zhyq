<template>
  <el-drawer
    :model-value="modelValue"
    title="🚀 云仓规模化调度、隐私安全与快递总部集采在线工作簿 (Sheet 11 ~ Sheet 15)"
    size="min(1020px, 96vw)"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="sheet-tabs">
      <button type="button" :class="{ active: activeTab === 'sh11' }" @click="activeTab = 'sh11'">Sheet 11 · 15天换仓与0等待强切</button>
      <button type="button" :class="{ active: activeTab === 'sh12' }" @click="activeTab = 'sh12'">Sheet 12 · 大促30天锁量与旺季传导</button>
      <button type="button" :class="{ active: activeTab === 'sh13' }" @click="activeTab = 'sh13'">Sheet 13 · 保额巡检与隐私脱敏锁</button>
      <button type="button" :class="{ active: activeTab === 'sh14' }" @click="activeTab = 'sh14'">Sheet 14 · 电子签 SHA-256 存证</button>
      <button type="button" :class="{ active: activeTab === 'sh15' }" @click="activeTab = 'sh15'">Sheet 15 · 快递总部统谈集采池</button>
    </div>

    <div class="fx-bar">
      <span class="fx-tag">fx</span>
      <span>{{ formulaText }}</span>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="mb" />

    <!-- ==================== Sheet 11: STD-11 换仓移库与违约0等待强切 ==================== -->
    <div v-if="activeTab === 'sh11'" v-loading="loading">
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>客户ID</th>
              <th>迁出原仓ID</th>
              <th>迁入新仓ID</th>
              <th>调度模式 (STD-11)</th>
              <th>移库干线运费(元)</th>
              <th>在库总货值(元)</th>
              <th>实盘短少额(元)</th>
              <th>fx 原仓尾款自动直扣裁决</th>
            </tr>
          </thead>
          <tbody>
            <tr :class="{ 'row-blocked': relocForm.relocMode === 'BREACH_ZERO_WAIT' }">
              <td><input v-model.number="relocForm.customerId" type="number" class="cell-in" /></td>
              <td><input v-model.number="relocForm.fromWarehouseId" type="number" class="cell-in" /></td>
              <td><input v-model.number="relocForm.toWarehouseId" type="number" class="cell-in" /></td>
              <td>
                <select v-model="relocForm.relocMode" class="cell-in">
                  <option value="NORMAL_15D">常规提前15天通知</option>
                  <option value="BREACH_ZERO_WAIT">违约红牌·0等待强切</option>
                </select>
              </td>
              <td><input v-model.number="relocForm.linehaulTruckFee" type="number" class="cell-in" /></td>
              <td><input v-model.number="relocForm.inventoryValue" type="number" class="cell-in" /></td>
              <td><input v-model.number="relocForm.inventoryShortageAmount" type="number" class="cell-in" /></td>
              <td class="fx-td">{{ liveRelocPreview }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitReloc">下达换仓调度单（违约车费与超额盘亏自动挂原仓直扣）</el-button>
      </div>
      <el-table :data="relocs" size="small" border stripe empty-text="暂无换仓移库调度单">
        <el-table-column prop="relocNo" label="调度单号" width="145" />
        <el-table-column prop="relocMode" label="模式" width="150" />
        <el-table-column prop="noticeDays" label="等待期(天)" width="95" />
        <el-table-column prop="cutoverDate" label="切换基准日" width="115" />
        <el-table-column prop="fromWhDeductTotal" label="原仓合计直扣(元)" align="right" />
      </el-table>

      <!-- 第十章 10.1 云仓等级联动 -->
      <div class="grade-title">等级联动：B 级 15 天整改单 / C 级熔断换仓</div>
      <div class="action-bar">
        <span class="grade-hint">按某个月的终评结果执行：B 级下发整改单，C 级为名下客户生成换仓计划。</span>
        <input v-model="gradeEvalMonth" type="month" class="cell-in" />
        <el-button :loading="saving" :disabled="!gradeEvalMonth" @click="runGradeActions">执行等级联动</el-button>
      </div>
      <el-table :data="gradeBoard.rectifications" size="small" border stripe empty-text="暂无整改单">
        <el-table-column prop="warehouseName" label="云仓" min-width="120" />
        <el-table-column prop="evalMonth" label="评定月份" width="95" />
        <el-table-column prop="totalScore" label="终评分" width="80" align="right" />
        <el-table-column prop="deadlineDate" label="整改截止日" width="115" />
        <el-table-column label="状态" width="170">
          <template #default="{ row }">{{ row.status === 'RESTORED' ? `已恢复（${row.restoredMonth} ${row.restoredScore} 分）` : '整改中，已冻结新客派单' }}</template>
        </el-table-column>
      </el-table>
      <el-table :data="gradeBoard.relocationPlans" size="small" border stripe empty-text="暂无换仓计划" class="mb">
        <el-table-column prop="warehouseName" label="熔断仓" min-width="110" />
        <el-table-column prop="customerName" label="客户" min-width="120" />
        <el-table-column prop="evalMonth" label="评定月份" width="95" />
        <el-table-column prop="planCutoverDate" label="计划切换日" width="110" />
        <el-table-column label="迁入新仓" min-width="260">
          <template #default="{ row }">
            <span v-if="row.status === 'ISSUED'">已下达换仓工单 #{{ row.relocationOrderId }}</span>
            <template v-else>
              <select v-model.number="planTargets[row.id]" class="cell-in">
                <option :value="null">请选择新仓</option>
                <option v-for="wh in targetsFor(row.warehouseId)" :key="wh.warehouseId" :value="wh.warehouseId">
                  {{ wh.warehouseName }}（{{ wh.tierGrade }} 级 {{ wh.serviceScore }} 分）
                </option>
              </select>
              <el-button size="small" :loading="saving" :disabled="!planTargets[row.id]" @click="issuePlan(row)">下达换仓工单</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <div class="grade-title">已到期换仓工单中仍挂在原仓的合同分仓</div>
      <el-table :data="contractSwitches" size="small" border stripe empty-text="没有待切换的合同分仓">
        <el-table-column prop="relocNo" label="换仓工单" width="150" />
        <el-table-column prop="customerName" label="客户" min-width="120" />
        <el-table-column label="原仓 → 新仓" width="130">
          <template #default="{ row }">{{ row.fromWarehouseId }} → {{ row.toWarehouseId }}</template>
        </el-table-column>
        <el-table-column label="新仓标准价 / 成交价 / 结算底价（元/单）" min-width="330">
          <template #default="{ row }">
            <input v-model.number="switchForms[row.subWarehouseId].stdPrice" type="number" step="0.01" placeholder="标准价" class="cell-in price-in" />
            <input v-model.number="switchForms[row.subWarehouseId].dealPrice" type="number" step="0.01" placeholder="成交价" class="cell-in price-in" />
            <input v-model.number="switchForms[row.subWarehouseId].whCostFloor" type="number" step="0.01" placeholder="结算底价" class="cell-in price-in" />
          </template>
        </el-table-column>
        <el-table-column label="驻仓客户经理ID" width="150">
          <template #default="{ row }">
            <input v-model.number="switchForms[row.subWarehouseId].newP0PromoterId" type="number" class="cell-in" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="130">
          <template #default="{ row }">
            <el-button size="small" :loading="saving" @click="switchContract(row)">办理切换</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- ==================== Sheet 12: STD-13 大促30天锁量 ==================== -->
    <div v-if="activeTab === 'sh12'" v-loading="loading">
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>大促活动</th>
              <th>T-30预测锁量(单)</th>
              <th>实际推单量(单)</th>
              <th>快递旺季调节费(元/票)</th>
              <th>fx 130%必保边界与1:1穿透总额</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td><input v-model="peakForm.campaignName" class="cell-in" /></td>
              <td><input v-model.number="peakForm.lockedOrders" type="number" class="cell-in" /></td>
              <td><input v-model.number="peakForm.actualOrders" type="number" class="cell-in" /></td>
              <td><input v-model.number="peakForm.peakSurchargePerParcel" type="number" step="0.1" class="cell-in" /></td>
              <td class="fx-td">{{ livePeakPreview }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitPeak">生成大促锁量与旺季传导补充单</el-button>
      </div>
      <el-table :data="peaks" size="small" border stripe empty-text="暂无大促锁量记录">
        <el-table-column prop="lockNo" label="锁量单号" width="145" />
        <el-table-column prop="campaignName" label="活动" width="130" />
        <el-table-column prop="lockedOrders" label="锁量" width="100" />
        <el-table-column prop="guaranteed130Cap" label="130%上限" width="110" />
        <el-table-column prop="deferredExemptOrders" label="顺延免责单" width="110" />
        <el-table-column prop="passThroughSurchargeTotal" label="1:1传导总额(元)" align="right" />
      </el-table>
    </div>

    <!-- ==================== Sheet 13: STD-15 保额巡检与隐私脱敏锁 ==================== -->
    <div v-if="activeTab === 'sh13'">
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>云仓ID</th>
              <th>在库卡板数</th>
              <th>单板均价(元)</th>
              <th>有效保额(元)</th>
              <th>收件人姓名样例</th>
              <th>收件人手机样例</th>
              <th>fx 保额敞口与掩码脱敏输出</th>
            </tr>
          </thead>
          <tbody>
            <tr :class="{ 'row-blocked': livePrivacy.gap > 0 }">
              <td><input v-model.number="privForm.warehouseId" type="number" class="cell-in" /></td>
              <td><input v-model.number="privForm.estimatedPalletCount" type="number" class="cell-in" /></td>
              <td><input v-model.number="privForm.avgPalletValue" type="number" class="cell-in" /></td>
              <td><input v-model.number="privForm.insuredAmount" type="number" class="cell-in" /></td>
              <td><input v-model="privForm.sampleName" class="cell-in" /></td>
              <td><input v-model="privForm.samplePhone" class="cell-in" /></td>
              <td class="fx-td">{{ livePrivacy.text }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitPrivacyAudit">执行保额巡检存证（明文手机号批量导出全局硬阻断）</el-button>
      </div>
    </div>

    <!-- ==================== Sheet 14: DEV-23 电子签 SHA-256 双快照存证 ==================== -->
    <div v-if="activeTab === 'sh14'">
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>服务合同ID</th>
              <th>电子签通道</th>
              <th>fx 最新生成的合同+双快照 SHA-256 防篡改数字指纹</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td style="width:150px"><input v-model.number="esignForm.contractId" type="number" class="cell-in" /></td>
              <td style="width:180px">
                <select v-model="esignForm.provider" class="cell-in">
                  <option value="ESIGN">e签宝企业电子章</option>
                  <option value="FADADA">法大大电子签章</option>
                </select>
              </td>
              <td class="fx-td"><code>{{ esignResult?.sha256EvidenceHash || '点击下方按钮对当前合同与冻结价卡快照固化 SHA-256 哈希指纹' }}</code></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitEsign">固化双快照 SHA-256 防篡改电子签存证</el-button>
      </div>
    </div>

    <!-- ==================== Sheet 15: STD-16 快递总部统谈集采级差清分 ==================== -->
    <div v-if="activeTab === 'sh15'" v-loading="loading">
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>集采编码</th>
              <th>快递品牌</th>
              <th>总部集采底价 P_HQ(元)</th>
              <th>云仓赋能价 P_WH(元)</th>
              <th>全网汇量日发单量</th>
              <th>fx 平台级差毛利 Δ 与月度利润池</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td><input v-model="hqForm.planCode" class="cell-in" /></td>
              <td><input v-model="hqForm.carrierName" class="cell-in" /></td>
              <td><input v-model.number="hqForm.hqBasePrice" type="number" step="0.01" class="cell-in" /></td>
              <td><input v-model.number="hqForm.whEmpowerPrice" type="number" step="0.01" class="cell-in" /></td>
              <td><input v-model.number="hqForm.dailyVolumeEst" type="number" class="cell-in" /></td>
              <td class="fx-td">{{ liveHqPreview }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitHqPlan">保存总部统谈集采价卡并核算利润池</el-button>
      </div>
      <el-table :data="hqPlans" size="small" border stripe empty-text="暂无快递总部集采方案">
        <el-table-column prop="planCode" label="方案编码" width="145" />
        <el-table-column prop="carrierName" label="品牌" width="90" />
        <el-table-column prop="hqBasePrice" label="P_HQ底价" width="105" />
        <el-table-column prop="whEmpowerPrice" label="P_WH赋能价" width="110" />
        <el-table-column prop="unitSpreadDelta" label="单票级差 Δ" width="110" />
        <el-table-column prop="monthlyProfitPoolEst" label="月度利润池(元)" align="right" />
      </el-table>
    </div>
  </el-drawer>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { quoteApi } from '@/api/warehouseQuotes'
import { marketingV3Api } from '@/api/marketingV3'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  projectId: { type: [Number, String], default: null }
})
const emit = defineEmits(['update:modelValue'])

const activeTab = ref('sh11')
const loading = ref(false)
const saving = ref(false)
const error = ref('')

const relocs = ref([])
const peaks = ref([])
const hqPlans = ref([])
const esignResult = ref(null)

const relocForm = reactive({
  customerId: 88,
  fromWarehouseId: 1,
  toWarehouseId: 2,
  relocMode: 'BREACH_ZERO_WAIT',
  linehaulTruckFee: 3800,
  inventoryValue: 500000,
  inventoryShortageAmount: 1200
})

const peakForm = reactive({
  customerId: 88,
  warehouseId: 1,
  campaignName: '双11峰值锁量',
  lockedOrders: 20000,
  actualOrders: 24000,
  peakSurchargePerParcel: 0.6
})

const privForm = reactive({
  warehouseId: 1,
  estimatedPalletCount: 245,
  avgPalletValue: 10000,
  insuredAmount: 2000000,
  sampleName: '张晓雯',
  samplePhone: '13826495678'
})

const esignForm = reactive({ contractId: 1, provider: 'ESIGN' })

const gradeBoard = ref({ rectifications: [], relocationPlans: [] })
const contractSwitches = ref([])
const gradeEvalMonth = ref('')
const planTargets = reactive({})
const switchForms = reactive({})
const targetCache = reactive({})
async function targetsFor(warehouseId) {
  if (!targetCache[warehouseId]) {
    targetCache[warehouseId] = await marketingV3Api.gradeActionTargets(warehouseId, props.projectId)
  }
  return targetCache[warehouseId]
}
async function loadGradeActions() {
  const [board, switches] = await Promise.all([
    marketingV3Api.gradeActionBoard(props.projectId),
    marketingV3Api.pendingContractSwitches(props.projectId)
  ])
  gradeBoard.value = board || { rectifications: [], relocationPlans: [] }
  contractSwitches.value = switches || []
  for (const row of contractSwitches.value) {
    if (!switchForms[row.subWarehouseId]) {
      switchForms[row.subWarehouseId] = { stdPrice: null, dealPrice: null, whCostFloor: null, newP0PromoterId: null }
    }
  }
  const pending = (gradeBoard.value.relocationPlans || []).filter(row => row.status === 'PENDING_TARGET')
  await Promise.all([...new Set(pending.map(row => row.warehouseId))].map(targetsFor))
}
async function runGradeActions() {
  saving.value = true
  error.value = ''
  try {
    const res = await marketingV3Api.runGradeActions(gradeEvalMonth.value)
    if (!res?.enabled) throw new Error('云仓等级联动未启用（zhyq.marketing.v31.grade-action-enabled）')
    ElMessage.success(`${res.evalMonth}：新增整改单 ${res.rectificationNotices}，恢复 ${res.restoredNotices}，新增换仓计划 ${res.relocationPlans}`)
    await loadGradeActions()
  } catch (e) {
    error.value = e?.message || '等级联动执行失败'
  } finally { saving.value = false }
}
async function issuePlan(row) {
  saving.value = true
  error.value = ''
  try {
    const res = await marketingV3Api.issueRelocationPlan(row.id, planTargets[row.id])
    ElMessage.success(`已下达换仓工单 #${res.relocationOrderId}`)
    await loadGradeActions()
    relocs.value = await quoteApi.relocations(props.projectId)
  } catch (e) {
    error.value = e?.message || '下达失败'
  } finally { saving.value = false }
}
async function switchContract(row) {
  const form = switchForms[row.subWarehouseId]
  saving.value = true
  error.value = ''
  try {
    await marketingV3Api.switchRelocationContract(row.relocationId, {
      toWarehouseId: row.toWarehouseId, contractId: row.contractId, subWarehouseId: row.subWarehouseId, ...form
    })
    ElMessage.success('合同分仓已切换，主合同未重签')
    delete switchForms[row.subWarehouseId]
    await loadGradeActions()
  } catch (e) {
    error.value = e?.message || '切换失败'
  } finally { saving.value = false }
}

const hqForm = reactive({
  planCode: 'HQ-YTO-05KG',
  carrierName: '圆通',
  hqBasePrice: 1.52,
  whEmpowerPrice: 1.65,
  dailyVolumeEst: 50000
})

const formulaText = computed(() => ({
  sh11: 'STD-11 公式：切换生效日 = 违约强切? 0等待立即执行(干线车费原仓100%承担) : T+15天 ｜ 盘亏赔额 = max(0, 盘亏 - 货值×0.1%)',
  sh12: 'STD-13 公式：必保时效上限 = T-30锁量 × 130% ｜ 超130%部分顺延48~72h免责 ｜ 旺季调节费按原票原价 1:1 零截留穿透',
  sh13: 'STD-15 公式：保额敞口 = max(0, 在库总货值 - 有效保额) ｜ 收件人默认掩码张*/138****5678 且严禁明文批量导出',
  sh14: 'DEV-23 公式：SHA256(contractNo + "|" + rateCardVersion + "|" + quoteSnapshot + "|" + rateCardSnapshot)',
  sh15: 'STD-16 公式：单票集采级差毛利 Δ = P_WH - P_HQ ｜ 月度集采纯利池 = Δ × 日均单量 × 30天'
}[activeTab.value]))

const liveRelocPreview = computed(() => {
  const allow = Number(relocForm.inventoryValue || 0) * 0.001
  const netLoss = Math.max(0, Number(relocForm.inventoryShortageAmount || 0) - allow)
  const breach = relocForm.relocMode === 'BREACH_ZERO_WAIT'
  const totalDeduct = (breach ? Number(relocForm.linehaulTruckFee || 0) : 0) + netLoss
  return `${breach ? '🔴 0天等待强切' : '🟢 T+15天平稳切换'} ｜ 原仓尾款直扣 ¥${totalDeduct.toFixed(2)} (免赔额 ¥${allow.toFixed(2)})`
})

const livePeakPreview = computed(() => {
  const cap = Math.round(Math.max(1, Number(peakForm.lockedOrders || 1)) * 1.3)
  const over = Math.max(0, Number(peakForm.actualOrders || 0) - cap)
  const totalFee = Number(peakForm.actualOrders || 0) * Number(peakForm.peakSurchargePerParcel || 0)
  return `130%上限 ${cap} 单 (${over > 0 ? `超限 ${over} 单顺延免责` : '全量必保时效'}) ｜ 1:1穿透调节费 ¥${totalFee.toFixed(2)}`
})

const livePrivacy = computed(() => {
  const estInv = Number(privForm.estimatedPalletCount || 0) * Number(privForm.avgPalletValue || 0)
  const gap = Math.max(0, estInv - Number(privForm.insuredAmount || 0))
  const nm = String(privForm.sampleName || '').trim()
  const ph = String(privForm.samplePhone || '').trim()
  const mName = nm ? nm[0] + '*'.repeat(Math.max(1, nm.length - 1)) : '*'
  const mPhone = ph.length >= 7 ? ph.slice(0, 3) + '****' + ph.slice(-4) : '****'
  return {
    gap,
    text: `${gap > 0 ? `🔴 保额敞口 ¥${gap.toFixed(0)}` : '🟢 保额足额覆盖'} ｜ 脱敏：${mName} / ${mPhone} (🔒禁明文导出)`
  }
})

const liveHqPreview = computed(() => {
  const delta = Number(hqForm.whEmpowerPrice || 0) - Number(hqForm.hqBasePrice || 0)
  const monthly = delta * Number(hqForm.dailyVolumeEst || 0) * 30
  return `单票级差 +¥${delta.toFixed(2)}/票 → 月度集采纯利池 ¥${monthly.toFixed(2)}`
})

async function loadLists() {
  if (!props.projectId) return
  loading.value = true
  error.value = ''
  try {
    const [r, p, h] = await Promise.all([
      quoteApi.relocations(props.projectId),
      quoteApi.peakLocks(props.projectId),
      quoteApi.hqCourierPlans(props.projectId)
    ])
    relocs.value = r || []
    peaks.value = p || []
    hqPlans.value = h || []
    await loadGradeActions()
  } catch (e) {
    error.value = e?.message || '规模化工作簿数据读取失败'
  } finally {
    loading.value = false
  }
}

async function submitReloc() {
  if (!props.projectId) return
  saving.value = true
  try {
    await quoteApi.createRelocation(props.projectId, { ...relocForm })
    relocs.value = await quoteApi.relocations(props.projectId)
    ElMessage.success('换仓调度单已生成并联动原仓结算直扣')
  } catch (e) { error.value = e?.message || '操作失败' } finally { saving.value = false }
}

async function submitPeak() {
  if (!props.projectId) return
  saving.value = true
  try {
    await quoteApi.createPeakLock(props.projectId, { ...peakForm })
    peaks.value = await quoteApi.peakLocks(props.projectId)
    ElMessage.success('大促锁量与旺季传导单已保存')
  } catch (e) { error.value = e?.message || '操作失败' } finally { saving.value = false }
}

async function submitPrivacyAudit() {
  if (!props.projectId) return
  saving.value = true
  try {
    await quoteApi.auditInsurancePrivacy(props.projectId, { ...privForm })
    ElMessage.success('保额覆盖与隐私脱敏巡检结果已存档')
  } catch (e) { error.value = e?.message || '操作失败' } finally { saving.value = false }
}

async function submitEsign() {
  saving.value = true
  try {
    esignResult.value = await quoteApi.sealContractEsign(esignForm.contractId, esignForm.provider)
    ElMessage.success('合同与双快照 SHA-256 防篡改存证已固化')
  } catch (e) { error.value = e?.message || '存证固化失败' } finally { saving.value = false }
}

async function submitHqPlan() {
  if (!props.projectId) return
  saving.value = true
  try {
    await quoteApi.saveHqCourierPlan(props.projectId, { ...hqForm })
    hqPlans.value = await quoteApi.hqCourierPlans(props.projectId)
    ElMessage.success('快递总部统谈集采价卡与级差利润池已保存')
  } catch (e) { error.value = e?.message || '保存失败' } finally { saving.value = false }
}

watch(() => [props.modelValue, props.projectId], ([vis]) => { if (vis) loadLists() }, { immediate: true })
</script>

<style scoped>
.sheet-tabs { display: flex; gap: 6px; overflow-x: auto; border-bottom: 1px solid #cbd5e1; padding-bottom: 6px; margin-bottom: 8px; }
.sheet-tabs button {
  border: 1px solid #94a3b8; background: #e2e8f0; color: #334155; padding: 6px 11px;
  border-radius: 6px; font-size: 12px; font-weight: 700; cursor: pointer; white-space: nowrap;
}
.sheet-tabs button.active { background: #1d4ed8; border-color: #1d4ed8; color: #fff; }
.fx-bar {
  display: flex; align-items: center; gap: 8px; padding: 7px 10px; margin-bottom: 10px;
  background: #f8fafc; border: 1px solid #cbd5e1; border-radius: 6px; font-size: 12px;
}
.fx-tag { background: #1d4ed8; color: #fff; font-weight: 800; font-style: italic; padding: 1px 7px; border-radius: 4px; }
.wb-scroll { overflow-x: auto; margin-bottom: 8px; }
.wb-grid { width: 100%; border-collapse: collapse; min-width: 760px; font-size: 12px; }
.wb-grid th, .wb-grid td { border: 1px solid #cbd5e1; padding: 6px 8px; text-align: left; }
.wb-grid th { background: #f1f5f9; font-weight: 700; white-space: nowrap; }
.fx-td { background: #f8fafc; font-weight: 700; color: #0f172a; }
.row-blocked td { background: #fef2f2 !important; color: #991b1b; }
.cell-in { width: 100%; height: 28px; padding: 0 6px; border: 1.5px solid #60a5fa; border-radius: 4px; background: #fff; font-size: 12px; }
.action-bar { display: flex; justify-content: flex-end; margin: 8px 0 12px; }
.mb { margin-bottom: 10px; }
.grade-title { font-weight: 600; margin: 14px 0 8px; }
.grade-hint { margin-right: 12px; color: var(--el-text-color-secondary); }
.price-in { width: 92px; margin-right: 6px; }
</style>
