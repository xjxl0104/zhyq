<template>
  <div :class="embedded ? '' : 'page-container'">
    <!-- 先看年月表,点某个月才进入当月明细 -->
    <FeeMonthPicker v-if="!embedded && !month" ref="picker" :kind="isElectric ? 'electric' : 'water'" @select="(m) => (month = m)" @year="(y) => (chartYear = y)" />
    <!-- 年月表下面:全园区月度曲线 + 各租户当月柱状图 -->
    <FeeCharts v-if="!embedded && !month" ref="charts" :kind="isElectric ? 'electric' : 'water'" :year="chartYear" />

    <template v-else-if="month">
      <div v-if="!embedded" class="detail-head">
        <el-button @click="back"><el-icon><ArrowLeft /></el-icon>返回年月表</el-button>
        <h3>{{ monthLabel }} · {{ isElectric ? '电费' : '水费' }}明细</h3>
        <el-tag v-if="locked" type="success">已确认出账（冻结，只读）</el-tag>
        <el-tag v-else-if="period?.noticeStale" type="warning">读数或总量有改动，通知单需重新生成</el-tag>
      </div>

      <!-- 账期与总量:南网/光伏分单价 + 总用电度数 + 综合单价自动核算 -->
      <div v-if="period" class="search-bar">
        <el-form :inline="true" class="electric-header-form">
          <template v-if="isElectric">
            <el-form-item label="南网用电(度)">
              <el-input-number v-model="form.electricGridUsage" :min="0" :precision="2" :controls="false"
                               :disabled="locked" style="width: 128px" />
            </el-form-item>
            <el-form-item label="南网单价(元/度)">
              <el-input-number v-model="form.electricGridPrice" :min="0" :precision="4" :controls="false"
                               :disabled="locked" style="width: 108px" />
            </el-form-item>
            <el-form-item label="光伏用电(度)">
              <el-input-number v-model="form.electricSolarUsage" :min="0" :precision="2" :controls="false"
                               :disabled="locked" style="width: 122px" />
            </el-form-item>
            <el-form-item label="光伏单价(元/度)">
              <el-input-number v-model="form.electricSolarPrice" :min="0" :precision="4" :controls="false"
                               :disabled="locked" style="width: 108px" />
            </el-form-item>
            <el-form-item label="总用电度数(度)">
              <div class="calc-pill" :title="`南网 ${num(form.electricGridUsage, 2)} + 光伏 ${num(form.electricSolarUsage, 2)}`">
                <strong>{{ num(liveElectricTotalUsage, 2) }}</strong>
              </div>
            </el-form-item>
            <el-form-item label="综合单价(元/度)">
              <div class="calc-pill accent" :title="`综合单价 = 总费用 ¥${money(liveElectricTotalCost)} ÷ 总度数 ${num(liveElectricTotalUsage, 2)} 度`">
                <strong>¥{{ liveElectricCompositePriceText }}</strong>
                <span class="calc-pill-sub">总费用 ¥{{ money(liveElectricTotalCost) }}</span>
              </div>
            </el-form-item>
            <el-form-item label="公摊度数">
              <el-input-number v-model="form.electricPublicManual" :min="0" :precision="2" :controls="false"
                               :disabled="locked" placeholder="空=自动算" style="width: 118px" />
            </el-form-item>
          </template>
          <template v-else>
            <el-form-item label="上期总表读数(m³)">
              <el-input-number v-model="form.waterMainPrevReading" :min="0" :precision="2" :controls="false"
                               :disabled="locked" placeholder="上期读数" style="width: 132px" />
            </el-form-item>
            <el-form-item label="本期总表读数(m³)">
              <el-input-number v-model="form.waterMainCurrReading" :min="0" :precision="2" :controls="false"
                               :disabled="locked" placeholder="本期读数" style="width: 132px" />
            </el-form-item>
            <el-form-item label="总表用水量(m³)">
              <div v-if="hasWaterMainReadings" class="calc-pill accent"
                   :title="`总表用水量 = 本期总表读数 ${num(form.waterMainCurrReading, 2)} − 上期总表读数 ${num(form.waterMainPrevReading, 2)}`">
                <strong>{{ num(liveWaterTotalUsage, 2) }}</strong>
                <span class="calc-pill-sub">总费用 ¥{{ money(liveWaterTotalCost) }}</span>
              </div>
              <el-input-number v-else v-model="form.waterTotalUsage" :min="0" :precision="2" :controls="false"
                               :disabled="locked" placeholder="填上下期自动算" style="width: 140px" />
            </el-form-item>
            <el-form-item label="单价(元/m³)">
              <el-input-number v-model="form.waterPrice" :min="0" :precision="4" :controls="false"
                               :disabled="locked" style="width: 110px" />
            </el-form-item>
            <el-form-item label="公摊度数">
              <el-input-number v-model="form.waterPublicManual" :min="0" :precision="2" :controls="false"
                               :disabled="locked" placeholder="空=自动算" style="width: 122px" />
            </el-form-item>
          </template>
          <el-form-item>
            <el-button type="primary" :disabled="locked" :loading="state.saving" @click="saveHeader">保存总量</el-button>
          </el-form-item>
        </el-form>
        <div v-if="isElectric" class="formula-note">
          公式：总用电度数 = 南网用电 + 光伏用电；总费用 = 南网用电 × 南网单价（¥{{ money(liveGridCost) }}）+ 光伏用电 × 光伏单价（¥{{ money(liveSolarCost) }}）= ¥{{ money(liveElectricTotalCost) }}；综合单价 = 总费用 ÷ 总用电度数 = <strong>¥{{ liveElectricCompositePriceText }} 元/度</strong>（点击「保存总量」后，下表电费与公摊费将按综合单价实时重算）。
        </div>
        <div v-else class="formula-note">
          <template v-if="hasWaterMainReadings">
            公式：总表用水量 = 本期总表读数（{{ num(form.waterMainCurrReading, 2) }}）− 上期总表读数（{{ num(form.waterMainPrevReading, 2) }}）= <strong>{{ num(liveWaterTotalUsage, 2) }} m³</strong>；总水费成本 = 总表用水量 × 单价（¥{{ num(form.waterPrice, 4) }}）= <strong>¥{{ money(liveWaterTotalCost) }}</strong>（下月新建账期将自动沿用本期总表读数作为上期读数）。
          </template>
          <template v-else>
            提示：填写「上期总表读数」和「本期总表读数」后，系统将自动计算总表用水量（本期 − 上期）；历史已填的总表用水量（如 1081 m³）在未补录上下期读数前仍保持原值不变。
          </template>
        </div>
      </div>

      <div v-if="sheet" class="summary-grid">
        <div class="summary-item">
          <span>{{ isElectric ? '总用电度数(南网+光伏)' : `总表度数(${sheet.totalSource})` }}</span>
          <strong>{{ num(sheet.total) }}</strong>
        </div>
        <div class="summary-item"><span>扣除用量(参与公摊租户+物业表)</span><strong>{{ num(sheet.submeterUsage) }}</strong></div>
        <div class="summary-item hl"><span>公摊度数</span><strong>{{ num(sheet.publicUsage) }}</strong></div>
        <div class="summary-item"><span>参与公摊租户用量</span><strong>{{ num(sheet.shareBase) }}</strong></div>
        <div class="summary-item">
          <span>{{ isElectric ? '综合单价(总费用/总度数)' : '单价' }}</span>
          <strong>¥{{ num(sheet.price, 4) }}</strong>
        </div>
        <div class="summary-item total"><span>租户应收合计</span><strong>¥{{ money(sheet.totalFee) }}</strong></div>
      </div>
      <el-alert v-for="(w, i) in (sheet?.warnings || [])" :key="i" :title="w" type="warning" :closable="false" show-icon
                style="margin-bottom: 8px" />

      <div class="table-card">
        <div class="toolbar">
          <el-button type="primary" :disabled="locked || !dirtyCount" :loading="savingReadings" @click="saveReadings">
            保存读数<span v-if="dirtyCount">（{{ dirtyCount }} 块表）</span>
          </el-button>
          <el-button :disabled="locked" @click="openMeter(null)"><el-icon><Plus /></el-icon>新增区域/用户</el-button>
          <el-button v-if="!isElectric" :disabled="!period" @click="linkDialogVisible = true">
            <el-icon><Connection /></el-icon>表计关联<span v-if="meterLinks.length">（{{ meterLinks.length }}）</span>
          </el-button>
          <el-button type="primary" plain :disabled="!period" @click="readingSheetVisible = true">
            <el-icon><Document /></el-icon>水电表抄表单
          </el-button>
          <el-button link type="primary" @click="$router.push('/energy/summary')">去缴费汇总生成通知单 →</el-button>
          <span class="toolbar-tip">
            {{ isElectric
              ? '上期读数已锁定（自动沿用上月本期读数），仅录入本期读数即可；保存后前往「缴费汇总」统一生成通知单。公摊度数 = 南网 + 光伏 − 参与公摊租户用量，按用量占比摊回。'
              : '上期读数已锁定（自动沿用上月本期读数），仅录入本期读数即可；保存后前往「缴费汇总」统一生成通知单。公摊度数 = 总表度数 − 参与公摊租户用量，按用量占比摊回。' }}
          </span>
        </div>
        <FeeFilterBar :model="filter" :companies="opts.companies" :floors="opts.floors">
          检索结果 {{ viewRows.length }} / {{ rows.length }} 块表 · 合计 ¥{{ money(viewRows.reduce((s, r) => s + Number(r.totalFee || 0), 0)) }}（表格底部合计行同步汇总）
        </FeeFilterBar>
        <el-table :data="viewRows" v-loading="loading || sheetLoading" border size="small"
                  :row-class-name="rowClass" show-summary :summary-method="summary">
          <el-table-column type="index" label="序号" width="50" />
          <el-table-column prop="area" label="区域" width="85" />
          <el-table-column label="用户名 / 租户" min-width="140" show-overflow-tooltip>
            <template #default="{ row }">
              <div class="cell-main">{{ row.customerName || row.tenantName || '-' }}</div>
              <div v-if="row.tenantName && row.tenantName !== row.customerName" class="cell-sub">{{ row.tenantName }}</div>
              <div v-else-if="!row.tenantRefId && row.meterRole === 'TENANT'" class="cell-sub warn">未关联在租合同</div>
            </template>
          </el-table-column>
          <el-table-column prop="ratio" label="倍率" width="55" align="right" />
          <el-table-column width="115" align="right">
            <template #header>
              <span class="locked-col-head" title="常规表计上期读数已锁定（自动沿用上月本期读数）；11月一楼云帕/云山/中印物流支持手动录入上期读数">
                上期读数<el-icon class="lock-ico"><Lock /></el-icon>
              </span>
            </template>
            <template #default="{ row }">
              <el-input-number v-if="isPrevReadingEditable(row)" v-model="row.prevReading" :precision="2" :controls="false"
                               size="small" placeholder="上期读数" style="width: 100px"
                               @change="() => markDirty(row)" />
              <span v-else class="locked-reading" title="上期读数已锁定，自动沿用上月本期读数">
                {{ row.prevReading == null ? '-' : num(row.prevReading, 2) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="本期读数" width="110" align="right">
            <template #default="{ row }">
              <el-input-number v-model="row.currReading" :precision="2" :controls="false" size="small" :disabled="locked"
                               placeholder="填读数" style="width: 100px" @change="() => markDirty(row)" />
            </template>
          </el-table-column>
          <el-table-column label="本期用量" width="115" align="right">
            <template #default="{ row }">
              <div :title="liveLinkFormula(row) || ''">
                <strong>{{ num(liveUsage(row)) }}</strong>
                <div v-if="liveLinkFormula(row)" class="cell-sub link-note">已关联</div>
              </div>
            </template>
          </el-table-column>
          <!-- 公摊比例 = 本户用量 ÷ 参与公摊租户用量合计;不参与公摊的写「不参与」 -->
          <el-table-column label="公摊比例" width="95" align="right">
            <template #default="{ row }">
              <span v-if="row.sharePublic && row.meterRole === 'TENANT'" class="ratio" :title="`本户用量 ÷ 参与公摊租户用量 = ${Number(row.coefficient || 0).toFixed(6)}`">{{ ratioText(row.coefficient) }}</span>
              <span v-else class="muted">不参与</span>
            </template>
          </el-table-column>
          <el-table-column label="公摊度数" width="95" align="right">
            <template #default="{ row }">{{ num(row.publicUsage) }}</template>
          </el-table-column>
          <el-table-column label="度数+公摊" width="100" align="right">
            <template #default="{ row }">{{ num(row.totalUsage) }}</template>
          </el-table-column>
          <el-table-column :label="isElectric ? '电费' : '水费'" width="100" align="right">
            <template #default="{ row }">¥{{ money(row.fee) }}</template>
          </el-table-column>
          <el-table-column label="公摊费" width="100" align="right">
            <template #default="{ row }">¥{{ money(row.publicFee) }}</template>
          </el-table-column>
          <el-table-column label="合计/元" width="110" align="right">
            <template #default="{ row }"><strong>¥{{ money(row.totalFee) }}</strong></template>
          </el-table-column>
          <el-table-column label="参与公摊" width="85" align="center">
            <template #default="{ row }">
              <el-switch :model-value="row.sharePublic" size="small" :disabled="locked || row.meterRole !== 'TENANT'"
                         @change="(v) => toggleShare(row, v)" />
            </template>
          </el-table-column>
          <el-table-column label="表计编号" min-width="105" show-overflow-tooltip>
            <template #default="{ row }">
              <div>{{ row.code }}</div>
              <div v-if="row.meterRole === 'PROPERTY'" class="cell-sub">物业公司表</div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="100" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="locked" @click="openMeter(row)">修改</el-button>
              <el-button link type="danger" :disabled="locked" @click="removeRow(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="!loading && !sheetLoading && !rows.length" class="empty-tip">
          这个月还没有{{ isElectric ? '电' : '水' }}表。点「新增区域/用户」添加。
        </div>
        <div v-if="dirtyCount" class="dirty-tip">有 {{ dirtyCount }} 块表的读数改了还没保存；保存后公摊与金额会按新读数重算。</div>
      </div>
    </template>

    <FeeMeterDialog v-model="meterDialog.visible" :meter="meterDialog.meter" :default-types="[energyType]"
                    :areas="rows.map(r => r.area)" @saved="afterMeterChange" />
    <MeterLinkDialog v-if="!isElectric" v-model="linkDialogVisible" :energy-type="energyType" :meters="rows"
                     :current-period="period?.period || month || ''" :locked="locked" @saved="afterMeterChange" />
    <MeterReadingSheetDialog v-model="readingSheetVisible" :period="period" :default-energy-type="energyType" />
  </div>
</template>

<script setup>
import { computed, onActivated, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, Connection, Document, Lock, Plus } from '@element-plus/icons-vue'
import { feePeriodApi } from '@/api/energy'
import { useFeePeriod, money, num, BILL_KINDS, applyFilter, filterOptions, floorBandClass } from './feePeriod'
import FeeFilterBar from './components/FeeFilterBar.vue'
import FeeMonthPicker from './components/FeeMonthPicker.vue'
import FeeCharts from './components/FeeCharts.vue'
import FeeMeterDialog from './components/FeeMeterDialog.vue'
import MeterLinkDialog from './components/MeterLinkDialog.vue'
import MeterReadingSheetDialog from './components/MeterReadingSheetDialog.vue'

const props = defineProps({
  embedded: { type: Boolean, default: false },
  embeddedMonth: { type: String, default: '' },
  embeddedEnergyType: { type: String, default: '' }
})
const emit = defineEmits(['period-change'])

const route = useRoute()
// 支持独立路由与嵌入「水电及垃圾费」双模式
const energyType = computed(() => props.embeddedEnergyType || route.meta.energyType || '电')
const isElectric = computed(() => energyType.value === '电')
const billKind = computed(() => (isElectric.value ? BILL_KINDS.electric : BILL_KINDS.water))

const sheet = ref(null)
const rows = ref([])
const meterLinks = ref([])
const sheetLoading = ref(false)
const savingReadings = ref(false)
const readingSheetVisible = ref(false)
const linkDialogVisible = ref(false)
const picker = ref(null)
const charts = ref(null)
const chartYear = ref(new Date().getFullYear())
const dirty = reactive(new Set())
const dirtyCount = computed(() => dirty.size)

const form = reactive({
  electricGridUsage: 0,
  electricGridPrice: 0,
  electricSolarUsage: 0,
  electricSolarPrice: 0,
  electricPrice: 0,
  electricPublicManual: null,
  waterMainPrevReading: null,
  waterMainCurrReading: null,
  waterTotalUsage: null,
  waterPrice: 0,
  waterPublicManual: null
})
const { month, period, loading, state, save, reload, back } = useFeePeriod(async (p) => {
  const fallbackElecPrice = Number(p.electricPrice ?? 0)
  Object.assign(form, {
    electricGridUsage: Number(p.electricGridUsage ?? 0),
    electricGridPrice: p.electricGridPrice != null ? Number(p.electricGridPrice) : fallbackElecPrice,
    electricSolarUsage: Number(p.electricSolarUsage ?? 0),
    electricSolarPrice: p.electricSolarPrice != null ? Number(p.electricSolarPrice) : fallbackElecPrice,
    electricPrice: fallbackElecPrice,
    electricPublicManual: p.electricPublicManual,
    waterPublicManual: p.waterPublicManual,
    waterMainPrevReading: p.waterMainPrevReading != null ? Number(p.waterMainPrevReading) : null,
    waterMainCurrReading: p.waterMainCurrReading != null ? Number(p.waterMainCurrReading) : null,
    waterTotalUsage: p.waterTotalUsage != null ? Number(p.waterTotalUsage) : null,
    waterPrice: p.waterPrice
  })
  await loadSheet()
})

// 水费总表上下期读数公式：总表用水量 = 本期总表读数 − 上期总表读数
const hasWaterMainReadings = computed(() => form.waterMainPrevReading != null && form.waterMainCurrReading != null)
const liveWaterTotalUsage = computed(() => {
  if (!hasWaterMainReadings.value) return Number(form.waterTotalUsage || 0)
  const diff = Number(form.waterMainCurrReading) - Number(form.waterMainPrevReading)
  return diff < 0 ? 0 : Math.round(diff * 100) / 100
})
const liveWaterTotalCost = computed(() => liveWaterTotalUsage.value * Number(form.waterPrice || 0))

// 实时公式：总用电度数 = 南网用电 + 光伏用电；总费用 = 南网用电×南网单价 + 光伏用电×光伏单价；综合单价 = 总费用 / 总度数
const liveElectricTotalUsage = computed(() => {
  const gu = Number(form.electricGridUsage || 0)
  const su = Number(form.electricSolarUsage || 0)
  return Math.round((gu + su) * 100) / 100
})
const liveGridCost = computed(() => Number(form.electricGridUsage || 0) * Number(form.electricGridPrice || 0))
const liveSolarCost = computed(() => Number(form.electricSolarUsage || 0) * Number(form.electricSolarPrice || 0))
const liveElectricTotalCost = computed(() => liveGridCost.value + liveSolarCost.value)
const liveElectricCompositePrice = computed(() => {
  const totalU = liveElectricTotalUsage.value
  if (totalU > 0) {
    return Math.round((liveElectricTotalCost.value / totalU) * 10000) / 10000
  }
  if (Number(form.electricGridPrice || 0) > 0) return Number(form.electricGridPrice)
  if (Number(form.electricSolarPrice || 0) > 0) return Number(form.electricSolarPrice)
  return Number(form.electricPrice || 0)
})
const liveElectricCompositePriceText = computed(() => Number(liveElectricCompositePrice.value || 0).toFixed(4))
const locked = computed(() => period.value?.status === 'CONFIRMED')
const monthLabel = computed(() => (month.value ? `${month.value.slice(0, 4)}年${Number(month.value.slice(5))}月` : ''))

async function loadSheet() {
  if (!period.value) return
  sheetLoading.value = true
  try {
    sheet.value = await feePeriodApi.sheet(period.value.id, energyType.value)
    rows.value = sheet.value.rows || []
    meterLinks.value = sheet.value.meterLinks || []
    dirty.clear()
  } finally {
    sheetLoading.value = false
  }
}
// 嵌入模式下同步外部月份与能源类型（切电/水不退回年月表）
watch(() => props.embeddedMonth, (m) => {
  if (props.embedded) month.value = m || null
}, { immediate: true })
watch(energyType, () => {
  if (props.embedded) {
    if (period.value) loadSheet()
  } else {
    month.value = null
  }
})
watch(period, (p) => { emit('period-change', p) }, { immediate: true })

// keep-alive 回到本页时刷新:年月表上的合计、当月明细都可能被别的页面改过
let firstActivation = true
onActivated(async () => {
  if (props.embedded) return
  if (firstActivation) { firstActivation = false; return }
  if (!month.value) { picker.value?.refresh(); charts.value?.refresh() }
  else { await reload(); await loadSheet() }
})

defineExpose({
  hasDirty: () => dirty.size > 0,
  refresh: async () => { if (month.value) { await reload(); await loadSheet() } }
})

// 比例用百分比显示,保留两位;鼠标放上去看 6 位小数
const ratioText = (v) => `${(Number(v || 0) * 100).toFixed(2)}%`

// 11月1楼（云帕、云山、中印物流）水电费允许手动录入上期读数，其他月份/楼层/租户保持锁定不变
const FIRST_FLOOR_RE = /^\s*(1|一)\s*[层楼Ff]/
const MANUAL_PREV_TENANT_RE = /(云帕|云山|中印)/
function isPrevReadingEditable(row) {
  if (locked.value || !row) return false
  const ym = period.value?.period || month.value || ''
  if (!ym.endsWith('-11')) return false
  if (!FIRST_FLOOR_RE.test(row.area || '')) return false
  const tenantText = `${row.customerName || ''} ${row.tenantName || ''}`
  return MANUAL_PREV_TENANT_RE.test(tenantText)
}

function round2(v) {
  return Math.round(Number(v || 0) * 100) / 100
}

function liveRawUsage(row) {
  if (row.currReading == null || row.prevReading == null) {
    return Number(row.rawUsage ?? row.usage ?? 0)
  }
  const diff = Number(row.currReading) - Number(row.prevReading)
  return diff < 0 ? 0 : round2(diff * Number(row.ratio || 1))
}

// 实时表计关联核算（与后端 FeeNoticeCalculator.applyMeterLinks 同口径）
const liveLinkState = computed(() => {
  const usageMap = new Map()
  const formulaMap = new Map()
  const links = (meterLinks.value || []).filter(l => l && (l.status == null || l.status === 1))
  const byId = new Map()
  const rawMap = new Map()
  for (const r of rows.value) {
    byId.set(r.meterId, r)
    const raw = liveRawUsage(r)
    rawMap.set(r.meterId, raw)
    usageMap.set(r.meterId, raw)
    if (r.linkFormula) formulaMap.set(r.meterId, r.linkFormula)
  }
  if (!links.length) return { usageMap, formulaMap }
  const deltaMap = new Map()
  const notesMap = new Map()
  const labelOf = (r) => `${(r.area || '').trim()} ${(r.customerName || r.tenantName || r.code || '').trim()}`.trim()
  const pctOf = (ratio) => `${round2(Number(ratio || 0) * 100)}%`
  for (const link of links) {
    const src = byId.get(link.sourceMeterId)
    const tgt = byId.get(link.targetMeterId)
    if (!src || !tgt || src.meterId === tgt.meterId) continue
    const ratio = Number(link.ratio ?? 1)
    if (ratio <= 0) continue
    const srcRaw = rawMap.get(src.meterId) || 0
    const transfer = round2(srcRaw * ratio)
    const type = String(link.linkType || '').toUpperCase()
    if (type === 'SPLIT') {
      deltaMap.set(src.meterId, (deltaMap.get(src.meterId) || 0) - transfer)
      deltaMap.set(tgt.meterId, (deltaMap.get(tgt.meterId) || 0) + transfer)
      if (!notesMap.has(src.meterId)) notesMap.set(src.meterId, [])
      if (!notesMap.has(tgt.meterId)) notesMap.set(tgt.meterId, [])
      notesMap.get(src.meterId).push(`分出${pctOf(ratio)}给${labelOf(tgt)}(-${transfer})`)
      notesMap.get(tgt.meterId).push(`含${labelOf(src)}共用表${pctOf(ratio)}(+${transfer})`)
    } else if (type === 'DEDUCT') {
      deltaMap.set(tgt.meterId, (deltaMap.get(tgt.meterId) || 0) - transfer)
      if (!notesMap.has(tgt.meterId)) notesMap.set(tgt.meterId, [])
      const suf = Math.abs(ratio - 1) < 1e-6 ? '' : `×${pctOf(ratio)}`
      notesMap.get(tgt.meterId).push(`扣除${labelOf(src)}${suf}(-${transfer})`)
    }
  }
  for (const [id, notes] of notesMap.entries()) {
    const raw = rawMap.get(id) || 0
    const adjusted = Math.max(0, round2(raw + (deltaMap.get(id) || 0)))
    usageMap.set(id, adjusted)
    formulaMap.set(id, `本表${raw}，${notes.join('，')} = ${adjusted}`)
  }
  return { usageMap, formulaMap }
})

function liveUsage(row) {
  return liveLinkState.value.usageMap.get(row.meterId) ?? liveRawUsage(row)
}

function liveLinkFormula(row) {
  return liveLinkState.value.formulaMap.get(row.meterId) || row.linkFormula || ''
}
function markDirty(row) { dirty.add(row.meterId) }
// 检索:按公司、楼层筛表格;每一层交替深浅色,一眼分清楼层
const filter = reactive({ company: '', floor: '' })
const companyOf = (r) => r.customerName || r.tenantName
const unitOf = (r) => r.area
const opts = computed(() => filterOptions(rows.value, companyOf, unitOf))
const viewRows = computed(() => applyFilter(rows.value, filter, companyOf, unitOf))
const bandClass = computed(() => floorBandClass(rows.value, unitOf))
function rowClass({ row }) {
  const state = dirty.has(row.meterId) ? 'row-dirty' : (row.sharePublic ? '' : 'row-nonshare')
  return `${bandClass.value(row)} ${state}`.trim()
}

async function saveHeader() {
  if (!isElectric.value && hasWaterMainReadings.value
      && Number(form.waterMainCurrReading) < Number(form.waterMainPrevReading)) {
    return ElMessage.error('本期总表读数不能小于上期总表读数')
  }
  const payload = isElectric.value
    ? { ...form, electricPrice: liveElectricCompositePrice.value }
    : { ...form, waterTotalUsage: hasWaterMainReadings.value ? liveWaterTotalUsage.value : form.waterTotalUsage }
  await save(payload)
  if (period.value) {
    form.electricPrice = Number(period.value.electricPrice ?? liveElectricCompositePrice.value)
    if (period.value.electricGridPrice != null) form.electricGridPrice = Number(period.value.electricGridPrice)
    if (period.value.electricSolarPrice != null) form.electricSolarPrice = Number(period.value.electricSolarPrice)
    form.waterMainPrevReading = period.value.waterMainPrevReading != null ? Number(period.value.waterMainPrevReading) : null
    form.waterMainCurrReading = period.value.waterMainCurrReading != null ? Number(period.value.waterMainCurrReading) : null
    form.waterTotalUsage = period.value.waterTotalUsage != null ? Number(period.value.waterTotalUsage) : null
  }
  ElMessage.success(isElectric.value
    ? `已保存，综合单价 ¥${Number(form.electricPrice || 0).toFixed(4)} 元/度，公摊与电费已重算`
    : (hasWaterMainReadings.value
      ? `已保存，总表用水量 ${num(form.waterTotalUsage, 2)} m³（本期 − 上期），公摊与水费已重算`
      : '已保存，公摊已按新总量重算'))
  await loadSheet()
}

async function saveReadings() {
  // 常规行上期读数已锁定，不向后端提交 prevReading；11月1楼云帕/云山/中印物流允许手动提交 prevReading
  const inputs = rows.value.filter(r => dirty.has(r.meterId) && r.currReading != null)
    .map(r => (isPrevReadingEditable(r)
      ? { meterId: r.meterId, prevReading: r.prevReading, currReading: r.currReading }
      : { meterId: r.meterId, currReading: r.currReading }))
  if (!inputs.length) return ElMessage.warning('没有填了本期读数的行')
  savingReadings.value = true
  try {
    const r = await feePeriodApi.saveReadings(period.value.id, inputs)
    ElMessage.success(`已保存 ${r.saved} 块表的读数，下个月的上期读数已自动衔接`)
    await reload()
    await loadSheet()
  } finally {
    savingReadings.value = false
  }
}

async function toggleShare(row, value) {
  await feePeriodApi.meterFlags({ meterId: row.meterId, sharePublic: value ? 1 : 0 })
  row.sharePublic = value
  ElMessage.success(value ? '已加入公摊' : '已设为不参与公摊（只付自身用量）')
  await reload()
  await loadSheet()
}

// 增减区域 / 用户
const meterDialog = reactive({ visible: false, meter: null })
function openMeter(row) {
  meterDialog.meter = row ? { ...row, id: row.meterId, sharePublic: row.sharePublic ? 1 : 0 } : null
  meterDialog.visible = true
}
async function afterMeterChange() {
  await reload()
  await loadSheet()
}
async function removeRow(row) {
  await ElMessageBox.confirm(
    `确定删除「${row.area} ${row.customerName || row.tenantName || ''}」的${energyType.value}表（${row.code}）？\n删除后它不再出现在未出账的月份和以后各月；已确认出账的月份不受影响。`,
    '删除区域/用户', { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' })
  await feePeriodApi.deleteMeters([row.meterId])
  ElMessage.success('已删除，本月的通知单需要重新生成')
  await afterMeterChange()
}

function summary({ columns, data }) {
  const sums = []
  const sum = (f) => data.reduce((s, r) => s + Number(f(r) || 0), 0)
  columns.forEach((col, i) => {
    if (i === 0) { sums[i] = '合计'; return }
    switch (col.label) {
      case '本期用量': sums[i] = num(sum(liveUsage)); break
      // 参与公摊户的比例之和,正常就是 100.00%
      case '公摊比例': sums[i] = ratioText(sum(r => (r.sharePublic && r.meterRole === 'TENANT' ? r.coefficient : 0))); break
      case '公摊度数': sums[i] = num(sum(r => r.publicUsage)); break
      case '度数+公摊': sums[i] = num(sum(r => r.totalUsage)); break
      case '电费': case '水费': sums[i] = '¥' + money(sum(r => r.fee)); break
      case '公摊费': sums[i] = '¥' + money(sum(r => r.publicFee)); break
      case '合计/元': sums[i] = '¥' + money(sum(r => r.totalFee)); break
      default: sums[i] = ''
    }
  })
  return sums
}
</script>

<style scoped>
.detail-head { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.detail-head h3 { margin: 0; font-size: 16px; }
.electric-header-form :deep(.el-form-item) { margin-bottom: 8px; margin-right: 12px; }
.calc-pill {
  display: inline-flex;
  align-items: baseline;
  gap: 8px;
  padding: 0 12px;
  height: 32px;
  line-height: 32px;
  border-radius: 6px;
  background: var(--el-fill-color-light);
  border: 1px solid var(--el-border-color-lighter);
  font-variant-numeric: tabular-nums;
}
.calc-pill.accent {
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary-light-5);
  color: var(--el-color-primary);
}
.calc-pill strong { font-size: 14px; font-weight: 700; }
.calc-pill-sub { font-size: 12px; color: var(--el-text-color-secondary); font-weight: 400; }
.formula-note {
  margin-top: 4px;
  padding: 6px 10px;
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.6;
}
.formula-note strong { color: var(--el-color-primary); }
.toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.toolbar-tip { font-size: 12px; color: var(--el-text-color-secondary); }
.summary-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px; margin-bottom: 12px; }
.summary-item { padding: 10px 14px; border: 1px solid var(--el-border-color-lighter); border-radius: 8px; display: flex; flex-direction: column; gap: 4px; background: var(--el-fill-color-blank); }
.summary-item span { font-size: 12px; color: var(--el-text-color-secondary); }
.summary-item strong { font-size: 17px; font-variant-numeric: tabular-nums; }
.summary-item.hl strong { color: var(--el-color-primary); }
.summary-item.total strong { color: var(--el-color-danger); }
.cell-main { line-height: 1.4; }
.cell-sub { margin-top: 2px; font-size: 12px; line-height: 1.3; color: var(--el-text-color-secondary); }
.cell-sub.warn { color: var(--el-color-warning); }
.cell-sub.link-note { color: var(--el-color-primary); font-size: 11px; }
.empty-tip { text-align: center; color: var(--el-text-color-secondary); padding: 20px 0; font-size: 13px; }
.ratio { font-weight: 600; color: var(--el-color-primary); font-variant-numeric: tabular-nums; }
.muted { color: var(--el-text-color-placeholder); font-size: 12px; }
.dirty-tip { margin-top: 8px; font-size: 12px; color: var(--el-color-warning); }
.locked-col-head { display: inline-flex; align-items: center; gap: 3px; }
.lock-ico { font-size: 12px; color: var(--el-text-color-secondary); }
.locked-reading {
  display: inline-block;
  padding: 2px 6px;
  border-radius: 4px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
  user-select: all;
}
:deep(.row-dirty) td { background: var(--el-color-warning-light-9) !important; }
:deep(.row-nonshare) td { color: var(--el-text-color-secondary); }
</style>
