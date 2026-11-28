<template>
  <section class="quote-wb">
    <div class="wb-hd">
      <div>
        <h3>📊 云仓标准需求画像与双模式防亏精算工作簿（STD-02 / STD-04）</h3>
        <p class="muted">
          <span v-if="state?.submittedAt"><strong>{{ assignmentStages[assignmentStatus] }}</strong> · 最新画像快照：{{ String(state.submittedAt).replace('T', ' ') }}</span>
          <span v-else-if="state?.stage === 'lead'">线索客户（推荐伙伴可在小程序标为意向，或由运营直接在 Sheet 3 录入精准画像）</span>
          <span v-else-if="state?.stage === 'project_required'">该客户尚未关联园区，确认归属后才能匹配本园区的云仓</span>
          <span v-else>等待客户扫码提交或由运营在 Sheet 3 录入标准发货画像</span>
        </p>
      </div>
      <div class="hd-actions">
        <el-button size="small" :loading="loading" @click="load">刷新报价</el-button>
      </div>
    </div>

    <el-alert v-if="failure" type="error" :title="failure" :closable="false" class="mb-8" />

    <div v-if="state?.stage === 'project_required'" class="wb-pane">
      <el-alert type="warning" :closable="false" title="该客户尚未关联园区，确认归属后才能匹配本园区的云仓。" class="mb-8" />
      <el-button v-if="effectiveCanEdit" :loading="loading" @click="confirmProject">
        确认归属 {{ projectName || ('园区 #' + projectId) }}
      </el-button>
    </div>

    <template v-else>
      <div class="wb-tabs">
        <button type="button" :class="{ active: tab === 's3' }" @click="tab = 's3'">
          Sheet 3 · STD-02 客户发货画像采集与订单校准表
        </button>
        <button type="button" :class="{ active: tab === 's4' }" @click="tab = 's4'">
          Sheet 4 · STD-04 双模式对外报价 &amp; KA防亏精算表
        </button>
      </div>

      <div v-show="tab === 's3'" class="wb-pane">
        <div class="pane-bar">
          <span class="muted">白底蓝框格可直接修改；固化规则：<strong>每单品独立套袋/气泡袋/泵头套自动 +1 计费 BU</strong>，月结强制加 1%~3% 资金成本。</span>
          <div v-if="effectiveCanEdit" class="bar-btns">
            <el-button size="small" @click="fillHanshuSample">载入韩束KA套组实测案例</el-button>
            <el-button size="small" type="primary" :loading="savingDemand" @click="saveDemand">保存画像并触发精算</el-button>
          </div>
        </div>

        <div class="table-scroll">
          <table class="wb-grid">
            <thead>
              <tr>
                <th>维度</th>
                <th>标准采集字段</th>
                <th style="width:240px">填报值（白底蓝框）</th>
                <th>单位</th>
                <th>系统自动派生核验结果 (fx)</th>
              </tr>
            </thead>
            <tbody>
              <tr>
                <td rowspan="2"><strong>规模与批量</strong></td>
                <td>预估日均有效单量</td>
                <td class="cell-edit"><input v-model.number="demandForm.exactDailyOrders" class="in-num" type="number" min="1" :disabled="!effectiveCanEdit" /></td>
                <td>单/天</td>
                <td class="cell-fx">{{ Number(demandForm.exactDailyOrders || 0) >= 350 ? '≥350单达批量线' : '<350散单' }} ｜ {{ Number(demandForm.exactDailyOrders || 0) >= 5000 ? '≥5000高单量档' : '<5000常规档' }}</td>
              </tr>
              <tr>
                <td>同款批量单占比</td>
                <td class="cell-edit"><input v-model.number="demandForm.batchPercent" class="in-num" type="number" min="0" max="100" :disabled="!effectiveCanEdit" /></td>
                <td>%</td>
                <td class="cell-fx">散单占比 {{ Math.max(0, 100 - Number(demandForm.batchPercent || 0)) }}%</td>
              </tr>
              <tr>
                <td rowspan="2"><strong>包裹 BU 折算</strong></td>
                <td>包裹平均商品数 BU（pcs/单）</td>
                <td class="cell-edit"><input v-model.number="demandForm.buPerParcel" class="in-num" type="number" min="1" step="0.5" :disabled="!effectiveCanEdit" /></td>
                <td>BU/票</td>
                <td rowspan="2" class="cell-fx">
                  <strong>合计计费 {{ totalBillableBu }} BU/票</strong>（超首3BU续件 +{{ Math.max(0, totalBillableBu - 3).toFixed(1) }} BU）
                </td>
              </tr>
              <tr>
                <td>需独立套袋/气泡袋/泵头套个数</td>
                <td class="cell-edit"><input v-model.number="demandForm.protectiveBagCount" class="in-num" type="number" min="0" step="1" :disabled="!effectiveCanEdit" /></td>
                <td>个/票</td>
              </tr>
              <tr>
                <td rowspan="2"><strong>流向与卡板</strong></td>
                <td>黑吉辽蒙青甘宁 7 省流向占比</td>
                <td class="cell-edit"><input v-model.number="demandForm.northWest7Pct" class="in-num" type="number" min="0" max="100" step="0.5" :disabled="!effectiveCanEdit" /></td>
                <td>%</td>
                <td class="cell-fx" :class="{ danger: Number(demandForm.northWest7Pct || 0) > 8 }">
                  {{ Number(demandForm.northWest7Pct || 0) > 8 ? `超8%红线 → 补收 +¥${(((demandForm.northWest7Pct - 8) / 100) * 0.5).toFixed(3)}/票` : '≤8% 免收流向补差' }}
                </td>
              </tr>
              <tr>
                <td>预计在库卡板数 / 新藏占比(%)</td>
                <td class="cell-edit">
                  <div style="display:flex;gap:4px">
                    <input v-model.number="demandForm.palletCount" class="in-num" type="number" min="0" placeholder="卡板数" :disabled="!effectiveCanEdit" />
                    <input v-model.number="demandForm.xzPct" class="in-num" type="number" min="0" max="100" step="0.5" placeholder="新藏%" :disabled="!effectiveCanEdit" />
                  </div>
                </td>
                <td>板 / %</td>
                <td class="cell-fx">实测坪效 {{ palletEffText }}</td>
              </tr>
              <tr>
                <td><strong>账期与税票</strong></td>
                <td>结算账期诉求 &amp; 开票类型</td>
                <td class="cell-edit">
                  <div style="display:flex;gap:4px">
                    <select v-model.number="demandForm.creditDays" class="in-sel" :disabled="!effectiveCanEdit">
                      <option :value="0">预付7天(0%)</option>
                      <option :value="30">月结30天(+1%)</option>
                      <option :value="60">月结60天(+2%)</option>
                      <option :value="90">月结90天(+3%)</option>
                    </select>
                    <select v-model="demandForm.invoice" class="in-sel" :disabled="!effectiveCanEdit">
                      <option value="开增值税专票">6%专票</option>
                      <option value="开普通发票">普票</option>
                      <option value="不开票">不开票</option>
                    </select>
                  </div>
                </td>
                <td>—</td>
                <td class="cell-fx">强制资金费率 {{ (demandForm.creditDays / 30).toFixed(0) }}%</td>
              </tr>
              <tr>
                <td><strong>非标红线项</strong></td>
                <td>客户特殊霸王条款勾选检测</td>
                <td colspan="2">
                  <label class="chk"><input v-model="demandForm.waiveVolumetric" type="checkbox" :disabled="!effectiveCanEdit" /> 免计泡</label>
                  <label class="chk"><input v-model="demandForm.lockPricePenaltyClause" type="checkbox" :disabled="!effectiveCanEdit" /> 全年锁价罚10%</label>
                  <label class="chk"><input v-model="demandForm.waiveLienRight" type="checkbox" :disabled="!effectiveCanEdit" /> 放弃留置权</label>
                </td>
                <td class="cell-fx" :class="{ danger: hasRedlineFlags }">
                  {{ hasRedlineFlags ? '触发 STD-03 非标红线特批闸' : '全部符合平台标准条款' }}
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <div v-show="tab === 's4'" class="wb-pane">
        <div v-if="state?.submittedAt" class="advice-box">
          <h4>AI 比价报告</h4>
          <p v-if="comparison">
            园区上线 {{ comparison.warehouses.length }} 家 · 已维护价卡 {{ cardCount }} 家 · 本次有可比报价 {{ quotedCount }} 家。
            <strong v-if="quotedCount === 1">仅一家云仓有可比报价，暂无跨仓比价。</strong>
          </p>
          <p>{{ advice?.message || (loading ? '正在读取…' : '等待评估') }}</p>
          <ol v-if="advice?.suggestions?.length"><li v-for="line in advice.suggestions" :key="line">{{ line }}</li></ol>
          <el-button v-if="effectiveCanEdit && advice?.status === 'failed'" size="small" :loading="loading" @click="retryAdvice">重新评估</el-button>
          <div v-if="lowest" class="lowest-bar">
            <strong>票价核对参考：</strong>{{ lowest.warehouse }} · {{ lowest.offer.carrier }}，{{ range(lowest.offer, 'perParcel', '元/票') }}
          </div>
        </div>

        <p v-if="!comparison?.warehouses?.length" class="muted">请先在 Sheet 3 保存客户报价需求，并确保当前园区已有上线加盟云仓。</p>

        <template v-else>
          <div class="pane-bar">
            <div class="bar-btns">
              <select v-model="selectedWhIdx" class="in-sel" style="width:210px">
                <option v-for="(wh, idx) in comparison.warehouses" :key="wh.warehouseId" :value="idx">
                  承接仓方案 {{ idx + 1 }}：{{ wh.warehouseName }} (v{{ wh.version }})
                </option>
              </select>
              <button type="button" class="mode-btn" :class="{ active: quoteMode === 'std' }" @click="quoteMode = 'std'">
                表4-A 标准通达配重量段报价表
              </button>
              <button type="button" class="mode-btn" :class="{ active: quoteMode === 'ka' }" @click="quoteMode = 'ka'">
                表4-B KA爆品套组防亏精算表 ({{ currentActuarial?.kaBundleSheet?.length || 0 }})
              </button>
            </div>
            <el-tag v-if="currentActuarial?.hardBlocked" type="danger" effect="dark">
              🚫 存在负毛利套组，系统已硬阻断合同签署
            </el-tag>
            <el-tag v-else-if="currentActuarial?.ready" type="success">✅ 保本校验通过</el-tag>
          </div>

          <div v-if="quoteMode === 'std'" class="table-scroll">
            <table class="wb-grid">
              <thead>
                <tr>
                  <th>计费重量段</th>
                  <th>快递底价(fx)</th>
                  <th>流向补收(fx)</th>
                  <th>含BU操作(fx)</th>
                  <th>纸箱辅料(fx)</th>
                  <th>仓租分摊(fx)</th>
                  <th>税费+资金费(fx)</th>
                  <th>保本底线(fx)</th>
                  <th>平台服务费</th>
                  <th>对外标准一口价</th>
                  <th>下钻</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="r in currentActuarial?.stdWeightSheet || []" :key="r.weightBand">
                  <td><strong>{{ r.weightLabel }}</strong></td>
                  <td class="cell-fx">{{ fmt(r.freightBase) }}</td>
                  <td class="cell-fx">{{ fmt(r.flowSurcharge, 3) }}</td>
                  <td class="cell-fx">{{ fmt(r.opFee) }}</td>
                  <td class="cell-fx">{{ fmt(r.boxAndAux) }}</td>
                  <td class="cell-fx">{{ fmt(r.rentPerOrder, 3) }}</td>
                  <td class="cell-fx">{{ fmt(Number(r.taxAmount || 0) + Number(r.creditCapitalCost || 0), 3) }}</td>
                  <td class="cell-fx"><strong>{{ fmt(r.breakEvenCost, 3) }}</strong></td>
                  <td class="cell-fx">{{ fmt(r.platformServiceFee) }}</td>
                  <td class="cell-fx price-hl">¥ {{ fmt(r.stdQuotePrice) }}</td>
                  <td><button type="button" class="drill-link" @click="openDrillStd(r)">下钻 ›</button></td>
                </tr>
              </tbody>
            </table>
          </div>

          <div v-else class="table-scroll">
            <table class="wb-grid">
              <thead>
                <tr>
                  <th>KA 爆品套组名称</th>
                  <th>重量段 / 外箱</th>
                  <th>SKU / 计费BU</th>
                  <th>快递底价</th>
                  <th>含BU操作</th>
                  <th>加强箱+辅料</th>
                  <th>税+仓租+资金费</th>
                  <th>保本底线(fx)</th>
                  <th>拟报一口价</th>
                  <th>单票净毛利(fx)</th>
                  <th>硬风控状态 / 下钻</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="(r, idx) in currentActuarial?.kaBundleSheet || []"
                  :key="idx"
                  :class="{ 'row-blocked': r.hardBlocked }"
                >
                  <td><strong>{{ r.name }}</strong></td>
                  <td>{{ r.weightBand }} <span class="muted">{{ r.boxSizeCm }}</span></td>
                  <td class="cell-fx">{{ r.skuCount }} / {{ r.billableBu }}BU</td>
                  <td class="cell-fx">{{ fmt(r.freightBase) }}</td>
                  <td class="cell-fx">{{ fmt(r.opFee, 3) }}</td>
                  <td class="cell-fx">{{ fmt(r.packAndAux) }}</td>
                  <td class="cell-fx">{{ fmt(r.taxRentCapOverhead, 3) }}</td>
                  <td class="cell-fx"><strong>{{ fmt(r.breakEvenCost, 3) }}</strong></td>
                  <td class="cell-fx">{{ fmt(r.proposedPrice) }}</td>
                  <td class="cell-fx" :class="{ danger: r.hardBlocked, ok: !r.hardBlocked }">
                    {{ Number(r.netMargin) >= 0 ? '+' : '' }}{{ fmt(r.netMargin, 3) }}
                  </td>
                  <td>
                    <el-tag :type="r.hardBlocked ? 'danger' : 'success'" size="small">
                      {{ r.hardBlocked ? '🚫 负毛利强阻断' : '✅ 保本放行' }}
                    </el-tag>
                    <button type="button" class="drill-link" @click="openDrillKa(r)">下钻 ›</button>
                  </td>
                </tr>
                <tr v-if="!currentActuarial?.kaBundleSheet?.length">
                  <td colspan="11" style="text-align:center;padding:18px" class="muted">
                    当前未录入 KA 套组明细（可在 Sheet 3 点击「载入韩束KA套组实测案例」体验防亏硬阻断）
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <div class="wh-assign-list">
            <article v-for="(warehouse, index) in comparison.warehouses" :key="warehouse.warehouseId" class="wh-assign-card">
              <div class="wh-assign-hd">
                <strong>方案 {{ index + 1 }} · {{ warehouse.warehouseName }}</strong>
                <el-button
                  v-if="canAssign && [0, 3].includes(assignmentStatus)"
                  size="small"
                  type="primary"
                  plain
                  :disabled="assignmentStatus === 0 && (!advice || advice.status === 'pending')"
                  @click="$emit('assign', warehouse.warehouseId)"
                >
                  选择此仓分配
                </el-button>
              </div>
              <details v-if="warehouse.stageRates?.length">
                <summary>通达配条件套餐报价</summary>
                <dl>
                  <template v-for="line in warehouse.stageRates" :key="line.weight">
                    <dt>{{ line.weight }}</dt>
                    <dd>{{ line.rate }} {{ line.unit }}</dd>
                  </template>
                </dl>
              </details>
            </article>
          </div>
        </template>
      </div>
    </template>

    <el-drawer v-model="drill.open" :title="drill.title" size="min(480px, 94vw)" append-to-body>
      <div v-if="drill.data" class="drill-body">
        <div class="drill-card">
          <h4>【L1 裁决结论层】</h4>
          <p>{{ drill.data.l1 }}</p>
        </div>
        <div class="drill-card">
          <h4>【L2 九项成本公式拆解层】</h4>
          <ul>
            <li v-for="(line, i) in drill.data.l2" :key="i">{{ line }}</li>
          </ul>
        </div>
        <div class="drill-card">
          <h4>【L3 标准与价卡快照物证层】</h4>
          <p>{{ drill.data.l3 }}</p>
        </div>
      </div>
    </el-drawer>
  </section>
</template>

<script setup>
import { ref, reactive, computed, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { hasPermission } from '@/utils/permission'
import { quoteApi } from '@/api/warehouseQuotes'

const props = defineProps({
  customerId: { type: [Number, String], required: true },
  projectId: { type: [Number, String], required: true },
  projectName: { type: String, default: '' },
  canEdit: { type: Boolean, default: undefined },
  canAssign: { type: Boolean, default: false },
  assignmentStatus: { type: Number, default: 0 }
})
const emit = defineEmits(['assign', 'project-confirmed'])
const assignmentStages = { 0: '待后台分配', 1: '已分配 · 等待云仓承接', 2: '云仓已承接', 3: '云仓已拒绝 · 待重新分配' }
const effectiveCanEdit = computed(() => props.canEdit !== undefined ? props.canEdit : hasPermission('crm:marketing:customer:edit'))

const tab = ref('s4'), quoteMode = ref('std'), selectedWhIdx = ref(0)
const state = ref(null), comparison = ref(null), advice = ref(null)
const loading = ref(false), savingDemand = ref(false), failure = ref('')
const drill = reactive({ open: false, title: '', data: null })

const demandForm = reactive({
  exactDailyOrders: 4200,
  batchPercent: 90,
  buPerParcel: 3,
  protectiveBagCount: 1,
  northWest7Pct: 14,
  xzPct: 0.5,
  palletCount: 400,
  creditDays: 0,
  invoice: '开增值税专票',
  boxSpecCode: '7#加大',
  waiveVolumetric: false,
  lockPricePenaltyClause: false,
  waiveLienRight: false,
  kaBundles: []
})

const totalBillableBu = computed(() => Number(demandForm.buPerParcel || 1) + Number(demandForm.protectiveBagCount || 0))
const palletEffText = computed(() => {
  const p = Number(demandForm.palletCount || 0), d = Number(demandForm.exactDailyOrders || 0)
  if (p <= 0) return '0 卡板（免仓租）'
  const eff = (d / p).toFixed(1)
  const req = d >= 5000 ? 12 : 15
  return `${eff} 票/板/天（${Number(eff) >= req ? '≥' + req + ' 免仓租' : '<' + req + ' 需分摊仓租'}）`
})
const hasRedlineFlags = computed(() =>
  Number(demandForm.creditDays) > 0 || demandForm.waiveVolumetric || demandForm.lockPricePenaltyClause || demandForm.waiveLienRight
)

const currentWarehouse = computed(() => comparison.value?.warehouses?.[selectedWhIdx.value] || null)
const currentActuarial = computed(() => currentWarehouse.value?.actuarial || null)

const cardCount = computed(() => (comparison.value?.warehouses || []).filter(w => w.version > 0).length)
const quotedCount = computed(() => (comparison.value?.warehouses || []).filter(w => w.version > 0 && (w.stageRates?.length || (w.offers || []).some(o =>
  o.status !== 'missing' && (o.perParcelMin != null || o.unitPrices?.freightMin != null || o.unitPrices?.handlingMin != null || o.storageMonthlyMin != null || o.selectedServiceRates?.some(r => r.rate != null))))).length)

const lowest = computed(() => {
  const quoted = (comparison.value?.warehouses || []).flatMap(warehouse => (warehouse.offers || [])
    .filter(offer => offer.perParcelMin != null && offer.perParcelMax != null && !offer.regionalCoveragePartial && offer.capacityFit !== 'exceeded')
    .map(offer => ({ warehouseId: warehouse.warehouseId, warehouse: warehouse.warehouseName, offer })))
  if (new Set(quoted.map(q => q.warehouseId)).size < 2) return null
  return quoted.sort((a, b) => Number(a.offer.perParcelMax) - Number(b.offer.perParcelMax) || Number(a.offer.perParcelMin) - Number(b.offer.perParcelMin))[0]
})

function fmt(val, digits = 2) {
  const n = Number(val)
  return Number.isFinite(n) ? n.toFixed(digits) : '—'
}

function range(row, key, unit) {
  const low = row?.[key + 'Min'], high = row?.[key + 'Max']
  if (low == null || high == null) return '待确认'
  return (Number(low) === Number(high) ? String(low) : low + '–' + high) + ' ' + unit
}

function hydrateDemandForm(req = {}) {
  if (!req || !Object.keys(req).length) return
  if (req.exactDailyOrders != null) demandForm.exactDailyOrders = Number(req.exactDailyOrders)
  if (req.batchPercent != null) demandForm.batchPercent = Number(req.batchPercent)
  if (req.buPerParcel != null) demandForm.buPerParcel = Number(req.buPerParcel)
  else if (req.itemsPerParcel != null) demandForm.buPerParcel = Number(req.itemsPerParcel)
  if (req.protectiveBagCount != null) demandForm.protectiveBagCount = Number(req.protectiveBagCount)
  if (req.palletCount != null) demandForm.palletCount = Number(req.palletCount)
  if (req.regionFlowPct?.northWest7Pct != null) demandForm.northWest7Pct = Number(req.regionFlowPct.northWest7Pct)
  if (req.regionFlowPct?.xzPct != null) demandForm.xzPct = Number(req.regionFlowPct.xzPct)
  if (req.creditDays != null) demandForm.creditDays = Number(req.creditDays)
  if (req.invoice) demandForm.invoice = req.invoice
  demandForm.waiveVolumetric = !!req.waiveVolumetric
  demandForm.lockPricePenaltyClause = !!req.lockPricePenaltyClause
  demandForm.waiveLienRight = !!req.waiveLienRight
  demandForm.kaBundles = Array.isArray(req.kaBundles) ? req.kaBundles : []
  if (demandForm.kaBundles.length) quoteMode.value = 'ka'
}

function fillHanshuSample() {
  demandForm.exactDailyOrders = 4500
  demandForm.creditDays = 90
  demandForm.invoice = '开增值税专票'
  demandForm.waiveVolumetric = true
  demandForm.lockPricePenaltyClause = true
  demandForm.waiveLienRight = true
  demandForm.kaBundles = [
    { name: '韩束个护-美白身体乳69.9', weightBand: '0.5-1', boxSizeCm: '220*175*130', skuCount: 2, buCount: 2, cartonPrice: 0.74, auxPrice: 0.15, proposedPrice: 3.20 },
    { name: '韩束-金刚侠面膜99', weightBand: '0.5-1', boxSizeCm: '270*140*110', skuCount: 3, buCount: 7, cartonPrice: 0.74, auxPrice: 0.15, proposedPrice: 3.30 },
    { name: '韩束功效-玻色因喷雾99', weightBand: '0.3-0.5', boxSizeCm: '186*128*61', skuCount: 2, buCount: 4, cartonPrice: 0.31, auxPrice: 0.10, proposedPrice: 2.85 },
    { name: '韩束-PDRN胶原棒289', weightBand: '0.5-1', boxSizeCm: '240*210*160', skuCount: 4, buCount: 8, cartonPrice: 1.10, auxPrice: 0.20, proposedPrice: 3.40 }
  ]
  ElMessage.info('已载入韩束 KA 爆品套组与 90天账期样本，点击「保存画像并触发精算」查看防亏拦截')
}

async function saveDemand() {
  if (savingDemand.value) return
  savingDemand.value = true; failure.value = ''
  try {
    const payload = {
      ...(state.value?.requirements || {}),
      exactDailyOrders: Number(demandForm.exactDailyOrders || 1000),
      dailyOrders: Number(demandForm.exactDailyOrders) >= 5000 ? '5000-10000' : '1000-3000',
      batchPercent: Number(demandForm.batchPercent || 80),
      buPerParcel: Number(demandForm.buPerParcel || 1),
      itemsPerParcel: Math.max(1, Math.round(Number(demandForm.buPerParcel || 1))),
      protectiveBagCount: Number(demandForm.protectiveBagCount || 0),
      palletCount: Number(demandForm.palletCount || 0),
      weightRanges: ['0-0.3', '0.3-0.5', '0.5-1', '1-1.5', '1.5-2'],
      materialProviders: ['云仓提供'],
      regionFlowPct: { northWest7Pct: Number(demandForm.northWest7Pct || 0), xzPct: Number(demandForm.xzPct || 0) },
      creditDays: Number(demandForm.creditDays || 0),
      invoice: demandForm.invoice,
      boxSpecCode: demandForm.boxSpecCode,
      waiveVolumetric: demandForm.waiveVolumetric,
      lockPricePenaltyClause: demandForm.lockPricePenaltyClause,
      waiveLienRight: demandForm.waiveLienRight,
      kaBundles: demandForm.kaBundles
    }
    await quoteApi.saveIntake(props.customerId, props.projectId, payload)
    ElMessage.success('客户发货画像已保存并完成全成本精算')
    tab.value = 's4'
    if (demandForm.kaBundles.length) quoteMode.value = 'ka'
    await load()
  } catch (e) { failure.value = e.message || '保存客户画像失败' }
  finally { savingDemand.value = false }
}

function openDrillStd(r) {
  drill.title = `重量段三层成本下钻 · ${r.weightLabel}`
  drill.data = {
    l1: `对外标准一口价 ¥${fmt(r.stdQuotePrice)} /票（保本红线 ¥${fmt(r.breakEvenCost, 3)} + 平台标准服务费 ¥${fmt(r.platformServiceFee)}）`,
    l2: [
      `① 加权快递底价：¥${fmt(r.freightBase, 3)}`,
      `② 东北西北>8%流向考核补收：¥${fmt(r.flowSurcharge, 3)}`,
      `③ 含 BU 打包操作费（${totalBillableBu.value} BU）：¥${fmt(r.opFee, 3)}`,
      `④ 标准纸箱与辅料定额：¥${fmt(r.boxAndAux, 3)}`,
      `⑤ 仓租每单分摊：¥${fmt(r.rentPerOrder, 3)}`,
      `⑥ 票种税费折算：¥${fmt(r.taxAmount, 3)}`,
      `⑦ 账期资金占用成本：¥${fmt(r.creditCapitalCost, 3)}`
    ],
    l3: `引用云仓价卡快照：${currentWarehouse.value?.warehouseName} v${currentWarehouse.value?.version}（STD-01/STD-04 认证算法）`
  }
  drill.open = true
}

function openDrillKa(r) {
  drill.title = `KA套组防亏下钻 · ${r.name}`
  drill.data = {
    l1: `拟报一口价 ¥${fmt(r.proposedPrice)} vs 保本底线 ¥${fmt(r.breakEvenCost, 3)} → 净毛利 ${Number(r.netMargin) >= 0 ? '+' : ''}${fmt(r.netMargin, 3)} 元/单（${r.hardBlocked ? '🚫 负毛利系统强阻断' : '✅ 合规可签'}）`,
    l2: [
      `① 快递底价（${r.weightBand}）：¥${fmt(r.freightBase)}`,
      `② 含 BU 打包操作（${r.skuCount} SKU / ${r.billableBu} BU）：¥${fmt(r.opFee, 3)}`,
      `③ 指定外箱(${r.boxSizeCm || '标箱'})与辅料：¥${fmt(r.packAndAux)}`,
      `④ 税差 + 仓租分摊 + 流向补收 + 账期资金费：¥${fmt(r.taxRentCapOverhead, 3)}`,
      `⑤ 建议保本含服务费标准价：¥${fmt(r.suggestedStdPrice)}`
    ],
    l3: `风控铁律依据：ZHYQ-STD-04 §1（单票净毛利 < 0 严禁生成或签署服务合同，无特批绕过口子）`
  }
  drill.open = true
}

let disposed = false, timer
async function refreshAdvice() {
  const response = await quoteApi.advice(props.customerId, props.projectId)
  if (disposed) return
  advice.value = response
  if (response?.status === 'pending') timer = setTimeout(() => refreshAdvice().catch(e => { if (!disposed) failure.value = e.message || '刷新评估结果失败，请点击刷新报价' }), 6000)
}

async function retryAdvice() {
  if (loading.value) return
  failure.value = ''; loading.value = true
  try { await quoteApi.retry(props.customerId, props.projectId); if (!disposed) await refreshAdvice() }
  catch (e) { if (!disposed) failure.value = e.message || '发起重新评估失败' }
  finally { loading.value = false }
}

async function confirmProject() {
  if (loading.value) return
  failure.value = ''; loading.value = true
  try { await quoteApi.confirmProject(props.customerId, props.projectId); if (!disposed) emit('project-confirmed') }
  catch (e) { if (!disposed) failure.value = e.message || '归属确认失败' }
  finally { loading.value = false }
}

async function load() {
  if (loading.value) return
  clearTimeout(timer); failure.value = ''; loading.value = true
  try {
    state.value = await quoteApi.intake(props.customerId, props.projectId)
    if (state.value?.stage === 'project_required') return
    if (state.value?.submittedAt && !disposed) {
      hydrateDemandForm(state.value.requirements)
      comparison.value = await quoteApi.comparison(props.customerId, props.projectId)
      await refreshAdvice()
      tab.value = 's4'
    } else {
      tab.value = 's3'
    }
  } catch (e) { failure.value = e.message || '读取报价失败' }
  finally { loading.value = false }
}

onMounted(load)
onBeforeUnmount(() => { disposed = true; clearTimeout(timer) })
</script>

<style scoped>
.quote-wb { margin: 14px 0; border: 1px solid #94a3b8; border-radius: 8px; overflow: hidden; background: #fff; }
.wb-hd { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; padding: 10px 12px; background: #f8fafc; border-bottom: 1px solid #cbd5e1; }
.wb-hd h3 { margin: 0; font-size: 14px; }
.wb-hd p { margin: 3px 0 0; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.mb-8 { margin: 8px; }
.wb-tabs { display: flex; overflow-x: auto; gap: 4px; padding: 5px 10px 0; background: #e2e8f0; border-bottom: 1px solid #cbd5e1; }
.wb-tabs button { border: 1px solid #94a3b8; border-bottom: 0; background: #cbd5e1; color: #334155; padding: 6px 12px; font-size: 12px; font-weight: 700; border-radius: 5px 5px 0 0; cursor: pointer; white-space: nowrap; }
.wb-tabs button.active { background: #fff; color: #1d4ed8; box-shadow: inset 0 2px 0 #1d4ed8; }
.wb-pane { padding: 10px 12px; }
.pane-bar { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 8px; }
.bar-btns { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
.table-scroll { width: 100%; overflow-x: auto; }
.wb-grid { width: 100%; border-collapse: collapse; min-width: 680px; font-size: 12px; }
.wb-grid th, .wb-grid td { border: 1px solid #cbd5e1; padding: 6px 8px; vertical-align: middle; }
.wb-grid thead th { background: #f1f5f9; font-weight: 700; white-space: nowrap; }
.cell-edit { background: #fff; padding: 2px 4px !important; box-shadow: inset 0 0 0 1.2px #93c5fd; }
.in-num { width: 100%; height: 25px; border: 0; outline: none; text-align: right; font-weight: 600; color: #1e3a8a; font-family: monospace; background: transparent; }
.in-sel { height: 26px; border: 1px solid #94a3b8; border-radius: 4px; font-size: 12px; padding: 0 6px; background: #fff; }
.cell-fx { background: #f8fafc; font-family: monospace; font-weight: 600; text-align: right; }
.cell-fx.danger { color: #dc2626; font-weight: 700; }
.cell-fx.ok { color: #16a34a; font-weight: 700; }
.price-hl { color: #1d4ed8; font-weight: 800; }
.row-blocked td { background: #fef2f2 !important; }
.chk { margin-right: 10px; font-size: 12px; cursor: pointer; }
.mode-btn { height: 26px; border: 1px solid #94a3b8; background: #f1f5f9; border-radius: 4px; font-size: 12px; font-weight: 600; padding: 0 10px; cursor: pointer; }
.mode-btn.active { background: #1d4ed8; border-color: #1d4ed8; color: #fff; }
.drill-link { border: 0; background: transparent; color: #1d4ed8; font-weight: 700; font-size: 11.5px; cursor: pointer; }
.advice-box { margin-bottom: 10px; padding: 8px 10px; background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 6px; font-size: 12.5px; }
.advice-box h4 { margin: 0 0 4px; font-size: 13px; }
.advice-box p { margin: 4px 0; }
.advice-box ol { margin: 4px 0; padding-left: 20px; }
.lowest-bar { margin-top: 8px; padding: 6px 10px; background: #eff6ff; border-radius: 4px; font-size: 12px; }
.wh-assign-list { display: grid; gap: 8px; margin-top: 10px; }
.wh-assign-card { padding: 8px 10px; border: 1px solid #e2e8f0; border-radius: 6px; background: #f8fafc; font-size: 12.5px; }
.wh-assign-hd { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.drill-card { border: 1px solid #cbd5e1; border-radius: 6px; padding: 10px 12px; margin-bottom: 10px; background: #f8fafc; font-size: 12.5px; }
.drill-card h4 { margin: 0 0 6px; font-size: 13px; }
.drill-card ul { margin: 0; padding-left: 18px; }
</style>
