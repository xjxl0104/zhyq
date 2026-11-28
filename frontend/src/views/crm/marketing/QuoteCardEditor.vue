<template>
  <div v-loading="busy" class="wb-editor">
    <el-alert v-if="error" :title="error" type="error" :closable="false" class="mb-8" />
    <el-button v-if="error" size="small" @click="load">重新读取最新版本</el-button>

    <template v-if="card">
      <div class="wb-bar">
        <div class="wb-meta">
          <el-tag type="success" size="small">当前生效版本 v{{ version }}</el-tag>
          <el-tag v-if="pendingFiling" type="warning" size="small">
            备案公示中 v{{ pendingFiling.version }}（{{ pendingFiling.effectiveAt?.slice(0, 16) }} 生效）
          </el-tag>
          <span class="muted">货币：人民币（不含税底价）· 免费填 0 · 不提供留空 · 严禁填“面议”</span>
        </div>
        <div class="wb-legend">
          <span><i class="dot edit" />白底蓝框：可填底价</span>
          <span><i class="dot fx" />灰底 fx：含专票自动折算</span>
        </div>
      </div>

      <el-alert
        v-if="deviationWarnings.length"
        type="warning"
        :closable="false"
        title="同园区云仓中位数偏离超 ±30% 复核提醒"
        :description="deviationWarnings.join('；')"
        class="mb-8"
      />

      <div class="fx-bar">
        <span class="fx-ref">{{ fxRef }}</span>
        <span class="fx-sym">fx</span>
        <span class="fx-txt">{{ fxText }}</span>
      </div>

      <div class="sheet-tabs">
        <button :class="{ active: activeSheet === 's1' }" type="button" @click="activeSheet = 's1'">
          Sheet 1 · 仓内打包、坪效仓租与 27 项增值表
        </button>
        <button :class="{ active: activeSheet === 's2' }" type="button" @click="activeSheet = 's2'">
          Sheet 2 · 三大快递模版与 1#~10# 标准纸箱表
        </button>
        <button v-if="schema.tariff?.length" :class="{ active: activeSheet === 'tariff' }" type="button" @click="activeSheet = 'tariff'">
          Sheet 3 · 省级分区细目报价表
        </button>
        <button :class="{ active: activeSheet === 's3' }" type="button" @click="openHistorySheet">
          Sheet 4 · 历史版本快照与 7 天备案记录
        </button>
      </div>

      <div v-show="activeSheet === 's1'" class="sheet-pane">
        <div class="scope-row">
          <label>全局适用范围、有效期(≥90天)及补充约定 *</label>
          <el-input
            v-model="card.scopeNote"
            :disabled="busy || !editable"
            maxlength="500"
            placeholder="例：不含税结算底价，专票加6%/普票加3%，有效期90天，预付7天单量款余额负数停单"
          />
        </div>
        <div class="sheet-scroll">
          <table class="sheet-grid">
            <thead>
              <tr>
                <th style="width:42px">#</th>
                <th>标准科目名称</th>
                <th>计费单位</th>
                <th>平台统一计量口径（STD-00 固化）</th>
                <th style="width:130px">不含税底价(填)</th>
                <th style="width:120px">含专票底价(fx)</th>
              </tr>
            </thead>
            <tbody>
              <tr class="grp"><td colspan="6">一、2C 仓内打包操作、阶梯坪效免租仓租与开票税点</td></tr>
              <tr
                v-for="(col, idx) in schema.fields || []"
                :key="col.key"
                @click="setFx('S1!E' + (idx + 2), `${col.label}（${col.unit}）：不含税填报值 × (1 + 专票税率 ${specTaxPct}%)`)"
              >
                <td class="rn">{{ idx + 1 }}</td>
                <td><strong>{{ col.label }}</strong></td>
                <td>{{ col.unit }}</td>
                <td class="muted">{{ fieldRuleDesc(col.key) }}</td>
                <td class="cell-edit">
                  <input
                    v-model="card.fields[col.key]"
                    class="cell-in"
                    type="number"
                    min="0"
                    step="0.05"
                    :disabled="busy || !editable"
                    placeholder="待填"
                  />
                </td>
                <td class="cell-fx">{{ withSpecTax(card.fields[col.key], col.unit) }}</td>
              </tr>

              <tr class="grp"><td colspan="6">二、27 项标准库内增值与销退逆向服务表（表外严禁收费 · 支持成品组套首续 BU）</td></tr>
              <tr
                v-for="(svc, sIdx) in schema.services || []"
                :key="svc.key"
                @click="setFx('S1!SVC' + (sIdx + 1), `${svc.label}（${svc.unit}）：免费填 0，不提供留空`)"
              >
                <td class="rn">{{ (schema.fields?.length || 0) + sIdx + 1 }}</td>
                <td><strong>{{ svc.label }}</strong></td>
                <td>{{ svc.unit }}</td>
                <td class="muted">
                  <template v-if="svc.key === '成品组套'">
                    首含
                    <input v-model="ensureTiered('成品组套').includedBu" class="mini-in" type="number" min="1" :disabled="!editable" />
                    BU，超量每 BU 加
                    <input v-model="ensureTiered('成品组套').extraBuPrice" class="mini-in" type="number" step="0.05" min="0" :disabled="!editable" />
                    元
                  </template>
                  <template v-else>{{ serviceRuleDesc(svc.key) }}</template>
                </td>
                <td class="cell-edit">
                  <input
                    v-model="card.services[svc.key]"
                    class="cell-in"
                    type="number"
                    min="0"
                    step="0.05"
                    :disabled="busy || !editable"
                    placeholder="留空=不提供"
                  />
                </td>
                <td class="cell-fx">{{ withSpecTax(card.services[svc.key], svc.unit) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <div v-show="activeSheet === 's2'" class="sheet-pane">
        <div class="sub-head">
          <strong>一、快递承运商标准底表（支持通达兔新藏与 8% 流向考核补收 / 顺丰阶梯 / 邮政五区分抛）</strong>
          <el-button v-if="editable" size="small" type="primary" plain @click="addCarrier">+ 添加承运商行</el-button>
        </div>

        <div v-for="(carrier, cIdx) in card.carriers" :key="cIdx" class="carrier-sheet">
          <div class="carrier-bar">
            <div class="carrier-left">
              <el-select
                v-model="carrier.name"
                filterable
                allow-create
                default-first-option
                size="small"
                style="width: 150px"
                placeholder="选择承运商"
                :disabled="!editable"
                @change="autoPresetTemplate(carrier)"
              >
                <el-option v-for="nm in schema.couriers || []" :key="nm" :label="nm" :value="nm" />
              </el-select>
              <el-select v-model="carrier.templateType" size="small" style="width: 190px" :disabled="!editable">
                <el-option label="模版① 通达兔(内地+新藏+流向8%)" value="tongda" />
                <el-option label="模版② 顺丰(单量阶梯+计泡6000)" value="sfTiered" />
                <el-option label="模版③ 邮政(五区+5000/8000分抛)" value="emsZone" />
              </el-select>
              <span class="inline-kv">
                计泡分母 /<input v-model="carrier.volumetricDivisor" class="mini-in" style="width:56px" type="number" :disabled="!editable" placeholder="8000" />
              </span>
              <span v-if="carrier.templateType === 'tongda'" class="inline-kv">
                东北西北免补上限 <input v-model="carrier.flowLimitPct" class="mini-in" type="number" :disabled="!editable" placeholder="8" />%
                超标补收 <input v-model="carrier.flowSurchargePerParcel" class="mini-in" type="number" step="0.1" :disabled="!editable" placeholder="0.50" />元/票
              </span>
              <span v-if="carrier.templateType === 'sfTiered'" class="inline-kv">
                旺季调节费 +<input v-model="carrier.peakSurchargePerParcel" class="mini-in" type="number" step="0.1" :disabled="!editable" placeholder="0.60" />元/票
              </span>
              <span v-if="carrier.templateType === 'emsZone'" class="inline-kv">
                四五区计泡 /<input v-model="carrier.remoteVolumetricDivisor" class="mini-in" style="width:56px" type="number" :disabled="!editable" placeholder="5000" />
              </span>
            </div>
            <el-button v-if="editable" link type="danger" @click="card.carriers.splice(cIdx, 1)">移除承运商</el-button>
          </div>

          <div class="sheet-scroll">
            <table class="sheet-grid">
              <thead>
                <tr>
                  <th>区域档位</th>
                  <th v-for="w in schema.weights || []" :key="w.key">{{ w.label }}</th>
                  <th>&gt;3kg 计费方式</th>
                  <th>&gt;3kg 参数1</th>
                  <th>&gt;3kg 参数2</th>
                </tr>
              </thead>
              <tbody>
                <tr>
                  <td><strong>内地 29 省基准价</strong></td>
                  <td v-for="w in schema.weights || []" :key="w.key" class="cell-edit">
                    <input v-model="carrier.rates[w.key]" class="cell-in" type="number" min="0" step="0.05" :disabled="!editable" />
                  </td>
                  <td>
                    <select v-model="carrier.heavyRule" class="plain-sel" :disabled="!editable">
                      <option value="labelKg">面单+整kg</option>
                      <option value="firstStep">首重+续重</option>
                    </select>
                  </td>
                  <td class="cell-edit">
                    <input
                      v-if="carrier.heavyRule !== 'firstStep'"
                      v-model="carrier.heavyLabelFee"
                      class="cell-in"
                      type="number"
                      step="0.1"
                      placeholder="面单费"
                      :disabled="!editable"
                    />
                    <input v-else v-model="carrier.heavyFirstFee" class="cell-in" type="number" step="0.5" placeholder="首重费" :disabled="!editable" />
                  </td>
                  <td class="cell-edit">
                    <input
                      v-if="carrier.heavyRule !== 'firstStep'"
                      v-model="carrier.heavyPerKg"
                      class="cell-in"
                      type="number"
                      step="0.1"
                      placeholder="元/kg"
                      :disabled="!editable"
                    />
                    <input v-else v-model="carrier.heavyStepFee" class="cell-in" type="number" step="0.5" placeholder="续重费" :disabled="!editable" />
                  </td>
                </tr>
                <tr v-if="carrier.templateType === 'tongda'">
                  <td><strong>新疆 / 西藏专列价</strong></td>
                  <td v-for="w in schema.weights || []" :key="w.key" class="cell-edit">
                    <input v-model="carrier.xzRates[w.key]" class="cell-in" type="number" min="0" step="0.5" :disabled="!editable" placeholder="如15" />
                  </td>
                  <td class="muted">新藏&gt;3kg</td>
                  <td class="cell-edit"><input v-model="carrier.xzHeavyLabelFee" class="cell-in" type="number" placeholder="面单5" :disabled="!editable" /></td>
                  <td class="cell-edit"><input v-model="carrier.xzHeavyPerKg" class="cell-in" type="number" placeholder="12/kg" :disabled="!editable" /></td>
                </tr>
              </tbody>
            </table>
          </div>
          <div v-if="carrier.heavyRule === 'firstStep'" class="step-extra">
            <span>首重起点(kg)：<input v-model="carrier.heavyFirstKg" class="mini-in" type="number" step="0.1" :disabled="!editable" placeholder="3.1" /></span>
            <span>续重步长(kg)：<input v-model="carrier.heavyStepKg" class="mini-in" type="number" step="0.5" :disabled="!editable" placeholder="0.5" /></span>
            <span>最高限重(kg)：<input v-model="carrier.heavyMaxKg" class="mini-in" type="number" :disabled="!editable" placeholder="20" /></span>
          </div>
          <div class="scope-inline">
            <input v-model="carrier.scopeNote" class="full-note" maxlength="500" :disabled="!editable" placeholder="承运商补充说明（如理赔上限≤500元，玻璃液体保丢不包损）" />
          </div>
        </div>

        <div class="sub-head" style="margin-top: 14px">
          <strong>二、1#~10# 标准纸箱规格尺寸表与常用防护辅料价目表</strong>
          <el-button v-if="editable && !card.boxSpecs.length" size="small" @click="loadBoxPresets">一键载入 1#~10# 标准箱规模板</el-button>
        </div>
        <div class="sheet-scroll">
          <table class="sheet-grid">
            <thead>
              <tr>
                <th>箱号编码</th>
                <th>标准箱型名称</th>
                <th>外径长×宽×高 (cm)</th>
                <th>瓦楞材质配比</th>
                <th>折算泡重(/8000 fx)</th>
                <th style="width:130px">不含税单价(元/个)</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="box in card.boxSpecs" :key="box.code">
                <td><strong>{{ box.code }}</strong></td>
                <td>{{ box.name }}</td>
                <td class="mono">{{ box.lengthCm }} × {{ box.widthCm }} × {{ box.heightCm }}</td>
                <td class="muted">{{ box.materialSpec }}</td>
                <td class="cell-fx">{{ calcVolKg(box) }} kg</td>
                <td class="cell-edit">
                  <input v-model="box.price" class="cell-in" type="number" min="0" step="0.05" :disabled="!editable" placeholder="待填" />
                </td>
              </tr>
              <tr class="grp"><td colspan="6">常用防护辅料定额（气泡膜 / 葫芦膜 / 气柱袋 / 泵头保护套）</td></tr>
              <tr v-for="aux in schema.auxMaterials || []" :key="aux.key">
                <td><code>{{ aux.key }}</code></td>
                <td><strong>{{ aux.label }}</strong></td>
                <td colspan="2" class="muted">按客户防护要求选配（独立套袋/泵头套动作自动折算 +1 BU）</td>
                <td>{{ aux.unit }}</td>
                <td class="cell-edit">
                  <input v-model="card.auxMaterials[aux.key]" class="cell-in" type="number" min="0" step="0.05" :disabled="!editable" placeholder="待填" />
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <div v-if="schema.tariff?.length" v-show="activeSheet === 'tariff'" class="sheet-pane">
        <QuoteTariffEditor :sections="schema.tariff" :cells="card.tariff" :editable="editable" />
      </div>

      <div v-show="activeSheet === 's3'" class="sheet-pane">
        <div class="sheet-scroll">
          <table class="sheet-grid">
            <thead>
              <tr>
                <th>版本号</th>
                <th>备案状态</th>
                <th>提交角色 / 操作人</th>
                <th>提交时间</th>
                <th>正式生效时间</th>
                <th>同业偏离预警记录</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="v in versionRows" :key="v.version">
                <td><strong>v{{ v.version }}</strong></td>
                <td>
                  <el-tag :type="v.filingStatus === 'EFFECTIVE' ? 'success' : v.filingStatus === 'FILING_7D' ? 'warning' : 'info'" size="small">
                    {{ v.filingStatus === 'EFFECTIVE' ? '当前生效' : v.filingStatus === 'FILING_7D' ? '7天公示备案中' : '历史冻结快照' }}
                  </el-tag>
                </td>
                <td>{{ v.submittedRole }} · {{ v.submittedBy || '-' }}</td>
                <td>{{ v.submittedAt?.slice(0, 19) }}</td>
                <td>{{ v.effectiveAt?.slice(0, 19) }}</td>
                <td class="muted">{{ (v.deviationWarnings || []).join('；') || '无异常偏离' }}</td>
              </tr>
              <tr v-if="!versionRows.length">
                <td colspan="6" style="text-align:center;padding:20px" class="muted">暂无历史备案版本记录</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <div v-if="editable" class="wb-footer">
        <el-button type="primary" :loading="busy" @click="save">保存标准报价工作簿（生成新快照版本）</el-button>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { hasPermission } from '@/utils/permission'
import QuoteTariffEditor from './QuoteTariffEditor.vue'
import { quoteApi } from '@/api/warehouseQuotes'

const props = defineProps({
  warehouseId: { type: [Number, String], required: true },
  projectId: { type: [Number, String], required: true }
})
const editable = computed(() => hasPermission('crm:marketing:warehouse:edit'))
const busy = ref(false), error = ref(''), card = ref(null), schema = ref({}), version = ref(0)
const pendingFiling = ref(null), deviationWarnings = ref([]), versionRows = ref([])
const activeSheet = ref('s1')
const fxRef = ref('S1!E2'), fxText = ref('点击任意表格行查看 STD-00/01 标准计费规则与含税折算公式')

const specTaxPct = computed(() => Number(card.value?.fields?.invoiceSpecial || 0))

function setFx(refCode, txt) { fxRef.value = refCode; fxText.value = txt }

function withSpecTax(val, unit = '') {
  if (val === '' || val == null || unit === '%' || unit.includes('票/')) return '—'
  const n = Number(val)
  if (!Number.isFinite(n)) return '—'
  return (n * (1 + specTaxPct.value / 100)).toFixed(3)
}

function calcVolKg(box) {
  const v = (Number(box.lengthCm || 0) * Number(box.widthCm || 0) * Number(box.heightCm || 0)) / 8000
  return v.toFixed(2)
}

function fieldRuleDesc(key) {
  return ({
    packSingle: '日均 <350单 或 批量占比 ≤70% 适用；含卡片/小样(≤50 SKU)',
    packBatch: '日均 ≥350单 且 批量占比 >70% 适用；独立套袋/泵头套自动 +1 BU',
    includedItems: '首价默认包含商品数 BU（标准 3 BU）',
    extraItem: '超出首含 BU 后每增加 1 BU 加收操作费',
    material: '未选具体箱号时的默认标准包材兜底价',
    storageDaily: '日均 <5000单 常规卡板日租（1.2×1.0×1.5m）',
    freeTickets: '单卡板日出票数 ≥ 此值当月免收仓租（标准 15）',
    highVolume: '高单量阶梯起点单量（标准 5000 单/天）',
    highStorageDaily: '达高单量起点后的优惠卡板日租（标准 2.0 元）',
    highFreeTickets: '高单量档免仓租坪效线（标准 12 票/板/天）',
    invoiceNormal: '在不含税底价基础上开普票加收税点%',
    invoiceSpecial: '在不含税底价基础上开增值税专票加收税点%（标准 6%）'
  })[key] || '按 STD-01 平台统一规则执行'
}

function serviceRuleDesc(key) {
  if (key === '入库抽检') return '入库常规抽检 ≤2.5% 强制免费（填 0）'
  if (key === '额外盘点') return '每季度 1 次常规全盘免费，超频次按此单价计'
  if (key === '退件回仓上架') return '含签收、拆包清点、登记与良品上架，禁叠加挑选费'
  return '按实际发生作业量据实结算，未发生不收费'
}

function ensureTiered(serviceName) {
  card.value.tieredServices ||= {}
  card.value.tieredServices[serviceName] ||= { includedBu: 2, firstPrice: card.value.services?.[serviceName] ?? 0.6, extraBuPrice: 0.1, freeNote: '' }
  return card.value.tieredServices[serviceName]
}

function normalizeLoadedCard(rawCard, rawSchema) {
  const c = rawCard || {}
  return {
    scopeNote: c.scopeNote || '',
    tariff: JSON.parse(JSON.stringify(c.tariff || {})),
    fields: { ...(c.fields || {}) },
    services: { ...(c.services || {}) },
    auxMaterials: { ...(c.auxMaterials || {}) },
    tieredServices: JSON.parse(JSON.stringify(c.tieredServices || {})),
    stdRules: { batchMinOrders: 350, batchMinPercent: 70, bagCountsAsBu: 1, prepayDays: 7, prepayMinPerOrder: 2, ...(c.stdRules || {}) },
    boxSpecs: (c.boxSpecs?.length ? c.boxSpecs : (rawSchema?.boxPresets || [])).map(b => ({ ...b, price: b.price ?? '' })),
    carriers: (c.carriers || []).map(item => ({
      heavyRule: 'labelKg',
      templateType: item.templateType || (item.name === '顺丰' ? 'sfTiered' : item.name === '邮政' ? 'emsZone' : 'tongda'),
      volumetricDivisor: item.volumetricDivisor ?? (item.name === '顺丰' ? 6000 : 8000),
      remoteVolumetricDivisor: item.remoteVolumetricDivisor ?? (item.name === '邮政' ? 5000 : ''),
      flowLimitPct: item.flowLimitPct ?? 8,
      flowSurchargePerParcel: item.flowSurchargePerParcel ?? 0.5,
      ...item,
      rates: { ...(item.rates || {}) },
      xzRates: { ...(item.xzRates || {}) }
    }))
  }
}

function display(result) {
  schema.value = result.schema || {}
  version.value = result.version || 0
  pendingFiling.value = result.pendingFiling || null
  deviationWarnings.value = result.deviationWarnings || []
  card.value = normalizeLoadedCard(result.card, schema.value)
}

function loadBoxPresets() {
  card.value.boxSpecs = (schema.value.boxPresets || []).map(b => ({ ...b, price: '' }))
}

function addCarrier() {
  card.value.carriers.push({
    name: '', templateType: 'tongda', heavyRule: 'labelKg',
    volumetricDivisor: 8000, flowLimitPct: 8, flowSurchargePerParcel: 0.5,
    rates: {}, xzRates: {}, scopeNote: ''
  })
}

function autoPresetTemplate(carrier) {
  if (carrier.name === '顺丰') { carrier.templateType = 'sfTiered'; carrier.volumetricDivisor = 6000; carrier.heavyRule = 'firstStep' }
  else if (carrier.name === '邮政') { carrier.templateType = 'emsZone'; carrier.volumetricDivisor = 8000; carrier.remoteVolumetricDivisor = 5000 }
  else { carrier.templateType = 'tongda'; carrier.volumetricDivisor = 8000 }
}

async function openHistorySheet() {
  activeSheet.value = 's3'
  try { versionRows.value = await quoteApi.versions(props.warehouseId, props.projectId) } catch { versionRows.value = [] }
}

function cleanNumberMap(obj) {
  const out = {}
  for (const [k, v] of Object.entries(obj || {})) {
    if (v !== '' && v != null && Number.isFinite(Number(v))) out[k] = Number(v)
  }
  return out
}

function buildPayload() {
  const src = card.value
  const carriers = src.carriers.map(c => {
    const row = {
      name: (c.name || '').trim(),
      templateType: c.templateType || 'tongda',
      heavyRule: c.heavyRule || 'labelKg',
      scopeNote: (c.scopeNote || '').trim(),
      rates: cleanNumberMap(c.rates),
      xzRates: cleanNumberMap(c.xzRates)
    }
    const numKeys = c.heavyRule === 'firstStep'
      ? ['heavyFirstKg', 'heavyFirstFee', 'heavyStepKg', 'heavyStepFee', 'heavyMaxKg']
      : ['heavyLabelFee', 'heavyPerKg', 'heavyMaxKg']
    for (const k of [...numKeys, 'xzHeavyLabelFee', 'xzHeavyPerKg', 'flowLimitPct', 'flowSurchargePerParcel', 'volumetricDivisor', 'remoteVolumetricDivisor', 'peakSurchargePerParcel']) {
      if (c[k] !== '' && c[k] != null && Number.isFinite(Number(c[k]))) row[k] = Number(c[k])
    }
    return row
  })
  const boxSpecs = (src.boxSpecs || [])
    .filter(b => b.code && b.price !== '' && b.price != null)
    .map(b => ({ code: b.code, name: b.name, lengthCm: Number(b.lengthCm), widthCm: Number(b.widthCm), heightCm: Number(b.heightCm), materialSpec: b.materialSpec || '', price: Number(b.price) }))
  const tieredServices = {}
  for (const [k, t] of Object.entries(src.tieredServices || {})) {
    if (t && (t.includedBu != null || t.extraBuPrice != null)) {
      tieredServices[k] = {
        includedBu: t.includedBu !== '' && t.includedBu != null ? Number(t.includedBu) : undefined,
        firstPrice: src.services[k] !== '' && src.services[k] != null ? Number(src.services[k]) : undefined,
        extraBuPrice: t.extraBuPrice !== '' && t.extraBuPrice != null ? Number(t.extraBuPrice) : undefined,
        freeNote: t.freeNote || ''
      }
    }
  }
  return {
    scopeNote: (src.scopeNote || '').trim(),
    ...(src.tariff && Object.keys(src.tariff).length ? { tariff: src.tariff } : {}),
    fields: cleanNumberMap(src.fields),
    services: cleanNumberMap(src.services),
    auxMaterials: cleanNumberMap(src.auxMaterials),
    stdRules: cleanNumberMap(src.stdRules),
    boxSpecs,
    tieredServices,
    carriers
  }
}

async function load() {
  busy.value = true; error.value = ''
  try { display(await quoteApi.card(props.warehouseId, props.projectId)) }
  catch (e) { error.value = e.message || '价卡加载失败' }
  finally { busy.value = false }
}

async function save() {
  if (busy.value || !editable.value) return
  busy.value = true; error.value = ''
  try {
    const draft = buildPayload()
    display(await quoteApi.save(props.warehouseId, props.projectId, { version: version.value, card: draft }))
    ElMessage.success('标准报价工作簿已保存并生成不可变快照')
  } catch (e) { error.value = e.message || '价卡保存失败' }
  finally { busy.value = false }
}

onMounted(load)
</script>

<style scoped>
.mb-8 { margin-bottom: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
.wb-bar { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; padding: 8px 10px; background: #f8fafc; border: 1px solid #cbd5e1; border-radius: 6px 6px 0 0; }
.wb-meta, .wb-legend { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; font-size: 12px; }
.dot { display: inline-block; width: 11px; height: 11px; border-radius: 2px; margin-right: 4px; vertical-align: -1px; }
.dot.edit { background: #fff; border: 1.5px solid #2563eb; }
.dot.fx { background: #e2e8f0; border: 1px solid #94a3b8; }
.fx-bar { display: flex; align-items: center; gap: 8px; padding: 5px 10px; background: #fff; border-left: 1px solid #cbd5e1; border-right: 1px solid #cbd5e1; font-size: 12px; }
.fx-ref { background: #dbeafe; color: #1d4ed8; font-weight: 700; padding: 1px 6px; border-radius: 4px; font-family: monospace; }
.fx-sym { font-style: italic; font-weight: 700; color: #64748b; }
.fx-txt { color: #1e293b; overflow-x: auto; white-space: nowrap; }
.sheet-tabs { display: flex; overflow-x: auto; gap: 4px; padding: 5px 8px 0; background: #e2e8f0; border: 1px solid #cbd5e1; }
.sheet-tabs button { border: 1px solid #94a3b8; border-bottom: 0; background: #cbd5e1; color: #334155; padding: 6px 12px; font-size: 12px; font-weight: 600; border-radius: 5px 5px 0 0; cursor: pointer; white-space: nowrap; }
.sheet-tabs button.active { background: #fff; color: #1d4ed8; box-shadow: inset 0 2px 0 #1d4ed8; }
.sheet-pane { border: 1px solid #cbd5e1; border-top: 0; padding: 10px; background: #fff; }
.scope-row { display: flex; flex-direction: column; gap: 4px; margin-bottom: 10px; font-size: 12px; font-weight: 600; }
.sheet-scroll { width: 100%; overflow-x: auto; }
.sheet-grid { width: 100%; border-collapse: collapse; min-width: 680px; font-size: 12px; }
.sheet-grid th, .sheet-grid td { border: 1px solid #cbd5e1; padding: 6px 8px; vertical-align: middle; }
.sheet-grid thead th { background: #f1f5f9; font-weight: 700; text-align: center; white-space: nowrap; }
.sheet-grid tr.grp td { background: #e2e8f0; font-weight: 700; }
.rn { text-align: center; background: #f8fafc; color: #64748b; }
.cell-edit { background: #fff; padding: 2px 4px !important; box-shadow: inset 0 0 0 1.2px #93c5fd; }
.cell-in { width: 100%; height: 26px; border: 0; outline: none; text-align: right; font-weight: 600; color: #1e3a8a; background: transparent; font-family: monospace; }
.cell-fx { background: #f8fafc; text-align: right; font-weight: 600; font-family: monospace; color: #0f172a; }
.mini-in { width: 48px; height: 22px; border: 1px solid #93c5fd; border-radius: 3px; text-align: center; font-weight: 600; }
.sub-head { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
.carrier-sheet { border: 1px solid #94a3b8; border-radius: 6px; margin-bottom: 10px; overflow: hidden; }
.carrier-bar { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; padding: 6px 10px; background: #eff6ff; border-bottom: 1px solid #cbd5e1; }
.carrier-left { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; font-size: 12px; }
.inline-kv { display: inline-flex; align-items: center; gap: 4px; }
.plain-sel { height: 26px; border: 1px solid #cbd5e1; border-radius: 4px; font-size: 12px; }
.step-extra { display: flex; flex-wrap: wrap; gap: 12px; padding: 6px 10px; background: #f8fafc; font-size: 12px; border-top: 1px solid #e2e8f0; }
.scope-inline { padding: 4px 8px; background: #fff; border-top: 1px solid #e2e8f0; }
.full-note { width: 100%; height: 26px; border: 0; outline: none; font-size: 12px; }
.wb-footer { margin-top: 12px; display: flex; justify-content: flex-end; }
</style>
