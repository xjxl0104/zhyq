<template>
  <el-drawer
    :model-value="modelValue"
    :title="warehouse ? `📋 云仓履约标准在线工作簿 · ${warehouse.name}` : '⚖️ STD-07 仓配异常与 100% 背靠背理赔直扣总台账'"
    size="min(980px, 96vw)"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <!-- 顶部多 Sheet 标签栏 -->
    <div class="sheet-tabs">
      <button v-if="warehouse" type="button" :class="{ active: activeTab === 'sh6' }" @click="activeTab = 'sh6'">
        Sheet 6 · 验仓评分与星级权重 (STD-05)
      </button>
      <button v-if="warehouse" type="button" :class="{ active: activeTab === 'sh7' }" @click="activeTab = 'sh7'">
        Sheet 7 · 仓配 SLA 六大红线日报 (STD-06)
      </button>
      <button type="button" :class="{ active: activeTab === 'sh8' }" @click="activeTab = 'sh8'">
        Sheet 8 · 100% 背靠背理赔直扣结算 (STD-07)
      </button>
    </div>

    <!-- fx 公式栏 -->
    <div class="fx-bar">
      <span class="fx-tag">fx</span>
      <span>{{ formulaText }}</span>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="mb" />

    <!-- ==================== Sheet 6: STD-05 验仓与季度星级 ==================== -->
    <div v-if="activeTab === 'sh6' && warehouse" v-loading="loading">
      <div class="kpi-row">
        <div class="kpi-cell" :class="liveInspect.admitOk ? 'is-ok' : 'is-bad'">
          <div class="lbl">准入综合裁决</div>
          <div class="val">{{ liveInspect.admitOk ? '🟢 达标允许上线' : '🔴 硬阻断禁止上线' }}</div>
        </div>
        <div class="kpi-cell" :class="liveInspect.totalScore >= 75 ? 'is-ok' : 'is-bad'">
          <div class="lbl">现场验仓百分制得分</div>
          <div class="val">{{ liveInspect.totalScore }} / 100 分</div>
        </div>
        <div class="kpi-cell" :class="liveInspect.starLevel >= 4 ? 'is-ok' : (liveInspect.starLevel === 3 ? 'is-warn' : 'is-bad')">
          <div class="lbl">季度综合星级分</div>
          <div class="val">{{ liveInspect.composite.toFixed(2) }} 分 ({{ liveInspect.starLevel }}星)</div>
        </div>
        <div class="kpi-cell">
          <div class="lbl">智能派单推荐权重</div>
          <div class="val">{{ liveInspect.weight }}x</div>
        </div>
      </div>

      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>#</th>
              <th>模块</th>
              <th>标准核验项</th>
              <th style="width:170px">蓝框录入实测值</th>
              <th>红线阈值</th>
              <th>fx 系统自动判定</th>
            </tr>
          </thead>
          <tbody>
            <tr :class="{ 'row-blocked': !insp.vetoFireCert }">
              <td class="rn">1</td>
              <td><code>VETO-02</code></td>
              <td>建筑消防验收 / 备案凭证（丙二类及以上）</td>
              <td>
                <select v-model="insp.vetoFireCert" class="cell-in">
                  <option :value="true">已核验有效凭证</option>
                  <option :value="false">缺失 / 未过消防</option>
                </select>
              </td>
              <td>一票否决</td>
              <td class="fx-td">{{ insp.vetoFireCert ? '🟢 合规' : '🔴 一票否决拦截' }}</td>
            </tr>
            <tr :class="{ 'row-blocked': !insp.vetoCctv30d }">
              <td class="rn">2</td>
              <td><code>VETO-04</code></td>
              <td>打包台独立高清录像留存 ≥ 30 天（理赔举证必备）</td>
              <td>
                <select v-model="insp.vetoCctv30d" class="cell-in">
                  <option :value="true">全覆盖留存≥30天</option>
                  <option :value="false">无独立监控/不足30天</option>
                </select>
              </td>
              <td>一票否决</td>
              <td class="fx-td">{{ insp.vetoCctv30d ? '🟢 合规' : '🔴 一票否决拦截' }}</td>
            </tr>
            <tr>
              <td class="rn">3</td>
              <td><code>VETO-03</code></td>
              <td>仓储财产一切险到期日（保额 ≥ 在库货值 100%）</td>
              <td><input v-model="insp.insuranceExpireDate" type="date" class="cell-in" /></td>
              <td>&lt;30天黄灯 / ≤0停派</td>
              <td class="fx-td">{{ liveInspect.insNote }}</td>
            </tr>
            <tr>
              <td class="rn">4</td>
              <td>硬件场地</td>
              <td>环氧地坪、防雨月台、重型货架编码、防鼠挡板</td>
              <td><input v-model.number="insp.scoreFacility" type="number" min="0" max="25" class="cell-in" /></td>
              <td>满分 25</td>
              <td class="fx-td">计入验仓总分</td>
            </tr>
            <tr>
              <td class="rn">5</td>
              <td>快递议价</td>
              <td>≥3家通达驻仓直发、0.5kg 底价处同城均值 ±10%</td>
              <td><input v-model.number="insp.scoreCourier" type="number" min="0" max="25" class="cell-in" /></td>
              <td>满分 25</td>
              <td class="fx-td">计入验仓总分</td>
            </tr>
            <tr>
              <td class="rn">6</td>
              <td>动线品控</td>
              <td>波次拣选 PDA 二次复核、异常与客退隔离专区</td>
              <td><input v-model.number="insp.scoreQc" type="number" min="0" max="25" class="cell-in" /></td>
              <td>满分 25</td>
              <td class="fx-td">计入验仓总分</td>
            </tr>
            <tr>
              <td class="rn">7</td>
              <td>峰值弹性</td>
              <td>大促 2.5~3 倍临时劳务储备证明、驻仓客服 30min 响应</td>
              <td><input v-model.number="insp.scorePeak" type="number" min="0" max="25" class="cell-in" /></td>
              <td>满分 25</td>
              <td class="fx-td">计入验仓总分</td>
            </tr>
            <tr>
              <td class="rn">8</td>
              <td>季度评定</td>
              <td>SLA折算分 (45%权重，与 Sheet 7 联动)</td>
              <td><input v-model.number="insp.slaScore" type="number" min="0" max="100" class="cell-in" /></td>
              <td>≥90 金牌五星</td>
              <td class="fx-td">综合星级分 {{ liveInspect.composite.toFixed(2) }} → 权重 {{ liveInspect.weight }}x</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitInspection">保存 STD-05 验仓评分与星级权重</el-button>
      </div>
    </div>

    <!-- ==================== Sheet 7: STD-06 SLA 考核日报 ==================== -->
    <div v-if="activeTab === 'sh7' && warehouse" v-loading="loading">
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>考核日期</th>
              <th>16:00前推单</th>
              <th>当日揽收(≥99%)</th>
              <th>抖快推单</th>
              <th>24h揽收(≥95%)</th>
              <th>错漏串单</th>
              <th>破损单(≤0.03%)</th>
              <th>fx 实时判定</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td><input v-model="slaForm.bizDate" type="date" class="cell-in" /></td>
              <td><input v-model.number="slaForm.cutoffOrders" type="number" min="0" class="cell-in" /></td>
              <td><input v-model.number="slaForm.cutoffShippedOrders" type="number" min="0" class="cell-in" /></td>
              <td><input v-model.number="slaForm.douyinOrders" type="number" min="0" class="cell-in" /></td>
              <td><input v-model.number="slaForm.douyin24hCollected" type="number" min="0" class="cell-in" /></td>
              <td><input v-model.number="slaForm.wrongMissOrders" type="number" min="0" class="cell-in" /></td>
              <td><input v-model.number="slaForm.brokenOrders" type="number" min="0" class="cell-in" /></td>
              <td class="fx-td">{{ liveSlaText }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitSla">登记当日 SLA 实绩并核算红线</el-button>
      </div>

      <h4 class="sub-hd">最近 31 天 SLA 履约考核日报流水</h4>
      <el-table :data="slaRows" size="small" border stripe empty-text="暂无 SLA 日报记录">
        <el-table-column prop="bizDate" label="业务日期" width="115" />
        <el-table-column label="16:00当日揽收率" width="135"><template #default="{row}">{{ row.cutoffShipRatePct }}%</template></el-table-column>
        <el-table-column label="抖快24h揽收率" width="130"><template #default="{row}">{{ row.douyin24hRatePct }}%</template></el-table-column>
        <el-table-column label="发货准确率" width="120"><template #default="{row}">{{ row.accuracyRatePct }}%</template></el-table-column>
        <el-table-column label="包装破损率" width="120"><template #default="{row}">{{ row.brokenRatePct }}%</template></el-table-column>
        <el-table-column prop="slaDailyScore" label="当日得分" width="95" />
        <el-table-column label="考核结论" min-width="140">
          <template #default="{row}">
            <el-tag :type="row.allQualified ? 'success' : 'danger'" size="small">{{ row.allQualified ? '🟢 全项达标' : '🔴 存在未达标红灯' }}</el-tag>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- ==================== Sheet 8: STD-07 100% 背靠背理赔直扣 ==================== -->
    <div v-if="activeTab === 'sh8'" v-loading="loading">
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>云仓ID</th>
              <th>货主客户ID</th>
              <th>异常类型 (STD-07)</th>
              <th>申报成本/罚单(元)</th>
              <th>48h 监控举证状态</th>
              <th>fx 核定背靠背赔额</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td><input v-model.number="claimForm.warehouseId" type="number" class="cell-in" :disabled="!!warehouse" /></td>
              <td><input v-model.number="claimForm.customerId" type="number" class="cell-in" placeholder="客户ID" /></td>
              <td>
                <select v-model="claimForm.claimType" class="cell-in">
                  <option value="CLM-LOST-EXP">快递在途丢件 (上限500元)</option>
                  <option value="CLM-DMG-STD">常规商品破损 (上限500元)</option>
                  <option value="CLM-DMG-FRG">玻璃/液体拒加固 (保丢不包损)</option>
                  <option value="CLM-LATE">16:00前推单超时罚单 (上限50元)</option>
                  <option value="CLM-WRONG">错发漏发串单 (100%承担)</option>
                </select>
              </td>
              <td><input v-model.number="claimForm.declaredCost" type="number" min="0" step="0.01" class="cell-in" /></td>
              <td>
                <select v-model="claimForm.evidenceStatus" class="cell-in">
                  <option value="TIMEOUT_AUTO_LIABLE">逾48h未举证·自动判仓全责</option>
                  <option value="CONFIRMED_LIABLE">核实属云仓责任</option>
                  <option value="PROVED_EXEMPT">提供完整无误监控·免责</option>
                </select>
              </td>
              <td class="fx-td">{{ liveClaimPreview }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitClaim">生成定责工单（结算生成时自动 100% 背靠背直扣）</el-button>
      </div>

      <h4 class="sub-hd">STD-07 理赔定责与云仓结算单直扣明细表（crm_warehouse_claim_order）</h4>
      <el-table :data="claimRows" size="small" border stripe empty-text="暂无异常理赔工单">
        <el-table-column prop="claimNo" label="理赔单号" width="145" />
        <el-table-column label="云仓 / 货主" min-width="150">
          <template #default="{row}">{{ row.warehouseName || `#${row.warehouseId}` }} / {{ row.customerName || `客户#${row.customerId}` }}</template>
        </el-table-column>
        <el-table-column prop="claimType" label="类型" width="125" />
        <el-table-column prop="declaredCost" label="申报额(元)" width="100" align="right" />
        <el-table-column prop="approvedPayout" label="核定直扣(元)" width="110" align="right" />
        <el-table-column label="直扣状态" width="165">
          <template #default="{row}">
            <el-tag :type="row.deductStatus === 'EXEMPT' ? 'success' : (row.deductStatus === 'DEDUCTED_IN_SETTLEMENT' ? 'primary' : 'danger')" size="small">
              {{ DEDUCT_LABELS[row.deductStatus] || row.deductStatus }}{{ row.settlementId ? ` (#${row.settlementId})` : '' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="evidenceNote" label="定责与封顶依据" min-width="200" show-overflow-tooltip />
      </el-table>
    </div>
  </el-drawer>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { quoteApi } from '@/api/warehouseQuotes'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  warehouse: { type: Object, default: null },
  projectId: { type: [Number, String], default: null },
  defaultTab: { type: String, default: 'sh6' }
})
const emit = defineEmits(['update:modelValue', 'updated'])

const DEDUCT_LABELS = {
  EXEMPT: '免责 0元',
  PENDING_DEDUCT: '待结算自动直扣',
  DEDUCTED_IN_SETTLEMENT: '已在结算单直扣',
  MARGIN_DEDUCT_REQUIRED: '超额转扣保证金'
}

const activeTab = ref('sh6')
const loading = ref(false)
const saving = ref(false)
const error = ref('')

const insp = reactive({
  vetoLicense: true,
  vetoFireCert: true,
  vetoInsurance: true,
  vetoCctv30d: true,
  vetoWmsScale: true,
  insuranceExpireDate: new Date(Date.now() + 180 * 86400000).toISOString().slice(0, 10),
  insuredAmount: 2000000,
  scoreFacility: 21,
  scoreCourier: 21,
  scoreQc: 20,
  scorePeak: 19,
  slaScore: 91,
  priceScore: 86,
  lowClaimScore: 90,
  coopScore: 90
})

const slaForm = reactive({
  bizDate: new Date().toISOString().slice(0, 10),
  cutoffOrders: 1000,
  cutoffShippedOrders: 995,
  douyinOrders: 400,
  douyin24hCollected: 388,
  wrongMissOrders: 0,
  brokenOrders: 0
})
const slaRows = ref([])

const claimForm = reactive({
  warehouseId: null,
  customerId: 1,
  claimType: 'CLM-LOST-EXP',
  declaredCost: 680,
  evidenceStatus: 'TIMEOUT_AUTO_LIABLE'
})
const claimRows = ref([])

const formulaText = computed(() => ({
  sh6: 'STD-05 公式：准入 = 五证一票否决全过 AND 验仓分 ≥ 75 ｜ 星级分 S = 0.45×SLA + 0.25×价格力 + 0.20×低理赔 + 0.10×配合度',
  sh7: 'STD-06 公式：16:00截单当日揽收 ≥ 99.00% ｜ 抖快24h揽收 ≥ 95.00% ｜ 发货准确率 ≥ 99.95% ｜ 包装破损率 ≤ 0.03%',
  sh8: 'STD-07 公式：核定赔额 = 免责? 0 : min(500.00, 采购成本) ｜ 云仓结算生成时自动行锁并将待扣赔款 100% 背靠背从应付云仓款直扣'
}[activeTab.value]))

const liveInspect = computed(() => {
  const totalScore = [insp.scoreFacility, insp.scoreCourier, insp.scoreQc, insp.scorePeak]
    .reduce((s, v) => s + Math.max(0, Math.min(25, Number(v || 0))), 0)
  const daysLeft = insp.insuranceExpireDate
    ? Math.round((new Date(insp.insuranceExpireDate).getTime() - Date.now()) / 86400000)
    : 180
  const allVeto = insp.vetoLicense && insp.vetoFireCert && insp.vetoInsurance && insp.vetoCctv30d && insp.vetoWmsScale
  const admitOk = allVeto && daysLeft > 0 && totalScore >= 75
  const composite = Number(insp.slaScore || 0) * 0.45 + Number(insp.priceScore || 0) * 0.25 + Number(insp.lowClaimScore || 0) * 0.20 + Number(insp.coopScore || 0) * 0.10
  let starLevel = 4, weight = '1.00'
  if (!admitOk || daysLeft <= 0 || composite < 70) { starLevel = 2; weight = '0.00' }
  else if (composite >= 90) { starLevel = 5; weight = '1.30' }
  else if (composite < 80) { starLevel = 3; weight = '0.50' }
  const insNote = daysLeft <= 0 ? '🔴 已过期·冻结派单' : (daysLeft < 30 ? `🟡 剩 ${daysLeft} 天·催续保` : `🟢 有效 (剩 ${daysLeft} 天)`)
  return { totalScore, admitOk, composite, starLevel, weight, insNote }
})

const liveSlaText = computed(() => {
  const r1 = slaForm.cutoffOrders > 0 ? (slaForm.cutoffShippedOrders / slaForm.cutoffOrders * 100) : 100
  const r2 = slaForm.douyinOrders > 0 ? (slaForm.douyin24hCollected / slaForm.douyinOrders * 100) : 100
  const base = Math.max(1, slaForm.cutoffOrders)
  const brk = (slaForm.brokenOrders / base * 100)
  const ok = r1 >= 99 && r2 >= 95 && brk <= 0.03 && slaForm.wrongMissOrders / base <= 0.0005
  return `${ok ? '🟢 达标' : '🔴 触红线'} (当日发 ${r1.toFixed(2)}% / 抖快 ${r2.toFixed(2)}%)`
})

const liveClaimPreview = computed(() => {
  if (claimForm.evidenceStatus === 'PROVED_EXEMPT') return '¥0.00 (监控无误免责)'
  if (claimForm.claimType === 'CLM-DMG-FRG') return '¥0.00 (玻璃液体拒加固·保丢不包损)'
  const c = Math.max(0, Number(claimForm.declaredCost || 0))
  if (claimForm.claimType === 'CLM-LATE') return `¥${Math.min(50, c).toFixed(2)} (罚单上限50)`
  if (['CLM-LOST-EXP', 'CLM-DMG-STD'].includes(claimForm.claimType)) {
    return `¥${Math.min(500, c).toFixed(2)}${c > 500 ? ' (触发500封顶)' : ''}`
  }
  return `¥${c.toFixed(2)}`
})

async function loadAll() {
  if (!props.projectId) return
  loading.value = true
  error.value = ''
  try {
    if (props.warehouse?.id) {
      claimForm.warehouseId = props.warehouse.id
      const [iData, sList, cList] = await Promise.all([
        quoteApi.warehouseInspection(props.warehouse.id, props.projectId),
        quoteApi.warehouseSlaList(props.warehouse.id, props.projectId),
        quoteApi.claimList(props.projectId, props.warehouse.id)
      ])
      Object.assign(insp, iData)
      slaRows.value = sList || []
      claimRows.value = cList || []
    } else {
      activeTab.value = 'sh8'
      claimRows.value = await quoteApi.claimList(props.projectId)
    }
  } catch (e) {
    error.value = e?.message || '工作簿数据加载失败'
  } finally {
    loading.value = false
  }
}

async function submitInspection() {
  if (!props.warehouse?.id || !props.projectId) return
  saving.value = true
  try {
    const saved = await quoteApi.saveWarehouseInspection(props.warehouse.id, props.projectId, { ...insp })
    Object.assign(insp, saved)
    ElMessage.success('验仓评分与季度星级派单权重已保存')
    emit('updated', saved)
  } catch (e) {
    error.value = e?.message || '保存失败'
  } finally {
    saving.value = false
  }
}

async function submitSla() {
  if (!props.warehouse?.id || !props.projectId) return
  saving.value = true
  try {
    await quoteApi.saveWarehouseSla(props.warehouse.id, props.projectId, { ...slaForm })
    slaRows.value = await quoteApi.warehouseSlaList(props.warehouse.id, props.projectId)
    ElMessage.success('当日 SLA 实绩已登记')
  } catch (e) {
    error.value = e?.message || '登记失败'
  } finally {
    saving.value = false
  }
}

async function submitClaim() {
  if (!props.projectId || !claimForm.warehouseId || !claimForm.customerId) {
    return ElMessage.warning('请填写云仓ID与货主客户ID')
  }
  saving.value = true
  try {
    await quoteApi.createClaim(props.projectId, { ...claimForm })
    claimRows.value = await quoteApi.claimList(props.projectId, props.warehouse?.id)
    ElMessage.success('背靠背理赔单已生成，将在下次云仓结算时自动直扣')
    emit('updated')
  } catch (e) {
    error.value = e?.message || '理赔单创建失败'
  } finally {
    saving.value = false
  }
}

watch(
  () => [props.modelValue, props.warehouse?.id, props.projectId, props.defaultTab],
  ([vis]) => {
    if (!vis) return
    activeTab.value = props.warehouse?.id ? props.defaultTab : 'sh8'
    loadAll()
  },
  { immediate: true }
)
</script>

<style scoped>
.sheet-tabs { display: flex; gap: 6px; overflow-x: auto; border-bottom: 1px solid #cbd5e1; padding-bottom: 6px; margin-bottom: 8px; }
.sheet-tabs button {
  border: 1px solid #94a3b8; background: #e2e8f0; color: #334155; padding: 6px 12px;
  border-radius: 6px; font-size: 12px; font-weight: 700; cursor: pointer; white-space: nowrap;
}
.sheet-tabs button.active { background: #1d4ed8; border-color: #1d4ed8; color: #fff; }
.fx-bar {
  display: flex; align-items: center; gap: 8px; padding: 7px 10px; margin-bottom: 10px;
  background: #f8fafc; border: 1px solid #cbd5e1; border-radius: 6px; font-size: 12px;
}
.fx-tag { background: #1d4ed8; color: #fff; font-weight: 800; font-style: italic; padding: 1px 7px; border-radius: 4px; }
.kpi-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px; margin-bottom: 10px; }
.kpi-cell { border: 1px solid #cbd5e1; border-radius: 6px; padding: 8px 10px; background: #fff; }
.kpi-cell.is-ok { border-color: #86efac; background: #f0fdf4; }
.kpi-cell.is-warn { border-color: #fde047; background: #fefce8; }
.kpi-cell.is-bad { border-color: #fca5a5; background: #fef2f2; }
.kpi-cell .lbl { font-size: 11.5px; color: #64748b; }
.kpi-cell .val { font-size: 17px; font-weight: 800; margin-top: 2px; font-variant-numeric: tabular-nums; }
.wb-scroll { overflow-x: auto; margin-bottom: 10px; }
.wb-grid { width: 100%; border-collapse: collapse; min-width: 720px; font-size: 12px; }
.wb-grid th, .wb-grid td { border: 1px solid #cbd5e1; padding: 6px 8px; text-align: left; }
.wb-grid th { background: #f1f5f9; font-weight: 700; white-space: nowrap; }
.rn { width: 32px; text-align: center; background: #f1f5f9; color: #64748b; font-weight: 600; }
.fx-td { background: #f8fafc; font-weight: 700; color: #0f172a; }
.row-blocked td { background: #fef2f2 !important; color: #991b1b; }
.cell-in { width: 100%; height: 28px; padding: 0 6px; border: 1.5px solid #60a5fa; border-radius: 4px; background: #fff; font-size: 12px; }
.action-bar { display: flex; justify-content: flex-end; margin: 10px 0 14px; }
.sub-hd { margin: 12px 0 8px; font-size: 13.5px; color: #1e293b; }
.mb { margin-bottom: 10px; }
</style>
