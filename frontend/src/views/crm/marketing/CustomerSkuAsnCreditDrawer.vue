<template>
  <el-drawer
    :model-value="modelValue"
    :title="`📦 货主入仓与授信在线标准工作簿 · ${customer?.name || ''}`"
    size="min(940px, 96vw)"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="sheet-tabs">
      <button type="button" :class="{ active: activeTab === 'sh9' }" @click="activeTab = 'sh9'">
        Sheet 9 · SKU 主数据与 ASN 2.5%免检单 (STD-08)
      </button>
      <button type="button" :class="{ active: activeTab === 'sh10' }" @click="activeTab = 'sh10'">
        Sheet 10 · 禁限寄品与 L0~L3 月结授信闸 (STD-12)
      </button>
    </div>

    <div class="fx-bar">
      <span class="fx-tag">fx</span>
      <span>
        {{ activeTab === 'sh9'
          ? 'STD-08 公式：计费抽检件数 = max(0, 实际抽检件数 - ceil(ASN实收总件数 × 2.5%)) ｜ ≤2.5% 强制锁死抽检费 = ¥0.00 ｜ 无69码贴标 ¥0.20/张'
          : 'STD-12 公式：禁限寄品一票否决阻断入仓 ｜ 月结 30/60/90 天强制叠加 +1% / +2% / +3% 资金占用成本并触发分级授信特批' }}
      </span>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="mb" />

    <!-- ==================== Sheet 9: SKU & ASN ==================== -->
    <div v-if="activeTab === 'sh9'" v-loading="loading">
      <h4 class="sub-hd">A 区：商品 SKU 主数据建档（自动预判 /8000 泡重并推荐 1#~10# 标准纸箱）</h4>
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>商品编码</th>
              <th>69条码</th>
              <th>商品名称</th>
              <th>实重(g)</th>
              <th>长/宽/高(cm)</th>
              <th>易碎/拒加固</th>
              <th>fx 预判计费重与推荐标箱</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td><input v-model="skuForm.skuCode" class="cell-in" placeholder="SKU-001" /></td>
              <td><input v-model="skuForm.barcode" class="cell-in" placeholder="690123456" /></td>
              <td><input v-model="skuForm.skuName" class="cell-in" placeholder="韩束红蛮腰礼盒" /></td>
              <td><input v-model.number="skuForm.weightG" type="number" min="1" class="cell-in" style="width:80px" /></td>
              <td class="dim-cell">
                <input v-model.number="skuForm.lengthCm" type="number" class="cell-in" />
                <input v-model.number="skuForm.widthCm" type="number" class="cell-in" />
                <input v-model.number="skuForm.heightCm" type="number" class="cell-in" />
              </td>
              <td>
                <select v-model="skuForm.refuseReinforcePack" class="cell-in">
                  <option :value="false">标准防护</option>
                  <option :value="true">裸装拒加固(保丢不包损)</option>
                </select>
              </td>
              <td class="fx-td">{{ liveSkuPreview }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" size="small" :loading="saving" @click="submitSku">保存 SKU 档案</el-button>
      </div>

      <el-table v-if="skus.length" :data="skus" size="small" border stripe class="mb">
        <el-table-column prop="skuCode" label="SKU编码" width="120" />
        <el-table-column prop="skuName" label="商品名称" min-width="150" />
        <el-table-column prop="weightG" label="实重(g)" width="85" />
        <el-table-column prop="volumetricWeightKg" label="泡重(kg)" width="95" />
        <el-table-column prop="billableWeightKg" label="计费重(kg)" width="100" />
        <el-table-column prop="recommendedBoxCode" label="推荐标箱" width="105" />
      </el-table>

      <h4 class="sub-hd">B 区：ASN 入仓送货预约单（入库抽检 ≤ 2.5% 系统自动免收抽检费）</h4>
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>预约云仓ID</th>
              <th>到仓日期</th>
              <th>总箱数</th>
              <th>实收/预约总件数</th>
              <th>要求抽检件数</th>
              <th>无条码贴标件数</th>
              <th>fx 2.5%免检与贴标费自动核算</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td><input v-model.number="asnForm.warehouseId" type="number" class="cell-in" style="width:90px" /></td>
              <td><input v-model="asnForm.expectedDate" type="date" class="cell-in" /></td>
              <td><input v-model.number="asnForm.totalCartons" type="number" min="1" class="cell-in" style="width:80px" /></td>
              <td><input v-model.number="asnForm.totalQty" type="number" min="1" class="cell-in" style="width:105px" /></td>
              <td><input v-model.number="asnForm.requestedInspectQty" type="number" min="0" class="cell-in" style="width:105px" /></td>
              <td><input v-model.number="asnForm.missingBarcodeQty" type="number" min="0" class="cell-in" style="width:105px" /></td>
              <td class="fx-td">{{ liveAsnPreview }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" size="small" :loading="saving" @click="submitAsn">提交 ASN 入仓预约单</el-button>
      </div>

      <el-table :data="asns" size="small" border stripe empty-text="暂无 ASN 入仓预约记录">
        <el-table-column prop="asnNo" label="ASN单号" width="145" />
        <el-table-column prop="expectedDate" label="预计到仓" width="110" />
        <el-table-column prop="totalQty" label="总件数" width="85" />
        <el-table-column prop="freeInspectQuota" label="2.5%免检额" width="100" />
        <el-table-column prop="inspectFee" label="核定抽检费(元)" width="120" align="right" />
        <el-table-column prop="labelFee" label="无码贴标费(元)" width="120" align="right" />
      </el-table>
    </div>

    <!-- ==================== Sheet 10: STD-12 禁限寄品与月结授信闸 ==================== -->
    <div v-if="activeTab === 'sh10'" v-loading="loading">
      <div class="wb-scroll">
        <table class="wb-grid">
          <thead>
            <tr>
              <th>#</th>
              <th>STD-12 风控科目</th>
              <th style="width:240px">蓝框录入核验结果</th>
              <th>fx 系统裁决与资金占用费联动</th>
            </tr>
          </thead>
          <tbody>
            <tr :class="{ 'row-blocked': credit.hazardStatus !== 'CLEAN' }">
              <td class="rn">1</td>
              <td>国家邮政与航空禁限寄品排查（易燃喷雾/危化酒精/裸电芯）</td>
              <td>
                <select v-model="credit.hazardStatus" class="cell-in">
                  <option value="CLEAN">合规常规商品（已签承诺函）</option>
                  <option value="HAZARD_BLOCKED">命中禁限寄危化品（一票否决）</option>
                </select>
              </td>
              <td class="fx-td">{{ credit.hazardStatus === 'CLEAN' ? '🟢 准许入仓' : '🔴 严禁入仓·同步拦截 ASN 预约' }}</td>
            </tr>
            <tr>
              <td class="rn">2</td>
              <td>经营品类与特殊许可证编号（食品/美妆/二类器械必填）</td>
              <td class="dim-cell">
                <select v-model="credit.licenseCategory" class="cell-in">
                  <option value="GENERAL">普通日百服饰</option>
                  <option value="COSMETICS">美妆个护备案</option>
                  <option value="FOOD">预包装食品许可</option>
                  <option value="MED_DEVICE_II">二类医疗器械</option>
                </select>
                <input v-model="credit.licenseNo" class="cell-in" placeholder="许可证/备案号" />
              </td>
              <td class="fx-td">{{ credit.licenseCategory === 'GENERAL' ? '免特殊证照' : (credit.licenseNo ? '🟢 证照已留档' : '🟡 须补齐备案编号') }}</td>
            </tr>
            <tr>
              <td class="rn">3</td>
              <td>结算账期档位（95%客户默认 L0 预存7天水池）</td>
              <td>
                <select v-model.number="credit.creditDays" class="cell-in">
                  <option :value="0">L0 标准预存7天 (0账期)</option>
                  <option :value="30">L1 白银月结 30 天</option>
                  <option :value="60">L2 黄金月结 60 天</option>
                  <option :value="90">L3 钻石特批 90 天</option>
                </select>
              </td>
              <td class="fx-td">{{ liveCreditPreview }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="action-bar">
        <el-button type="primary" :loading="saving" @click="submitCredit">保存 STD-12 准入与账期授信档案</el-button>
      </div>
    </div>
  </el-drawer>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { quoteApi } from '@/api/warehouseQuotes'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  customer: { type: Object, default: null },
  projectId: { type: [Number, String], default: null }
})
const emit = defineEmits(['update:modelValue', 'updated'])

const activeTab = ref('sh9')
const loading = ref(false)
const saving = ref(false)
const error = ref('')

const skus = ref([])
const asns = ref([])

const skuForm = reactive({
  skuCode: 'SKU-HS-01',
  barcode: '6923450657812',
  skuName: '韩束红蛮腰水乳礼盒',
  weightG: 520,
  lengthCm: 26,
  widthCm: 15,
  heightCm: 14,
  refuseReinforcePack: false
})

const asnForm = reactive({
  warehouseId: 1,
  expectedDate: new Date(Date.now() + 86400000).toISOString().slice(0, 10),
  totalCartons: 40,
  totalQty: 2000,
  requestedInspectQty: 50,
  missingBarcodeQty: 0
})

const credit = reactive({
  hazardStatus: 'CLEAN',
  commitmentSigned: true,
  licenseCategory: 'GENERAL',
  licenseNo: '',
  creditDays: 0,
  creditLimitAmount: 0
})

const liveSkuPreview = computed(() => {
  const volCm3 = Number(skuForm.lengthCm || 0) * Number(skuForm.widthCm || 0) * Number(skuForm.heightCm || 0)
  const volKg = volCm3 / 8000
  const actKg = Number(skuForm.weightG || 0) / 1000
  const box = volCm3 <= 1900 ? '10#' : volCm3 <= 2800 ? '9#三层' : volCm3 <= 3300 ? '8#' : volCm3 <= 6000 ? '7#加大' : '5#以上'
  return `泡重 ${volKg.toFixed(3)}kg ｜ 计费重 ${Math.max(actKg, volKg).toFixed(3)}kg → 推荐 ${box}`
})

const liveAsnPreview = computed(() => {
  const tot = Math.max(0, Number(asnForm.totalQty || 0))
  const freeQ = Math.ceil(tot * 0.025)
  const billInsp = Math.max(0, Number(asnForm.requestedInspectQty || 0) - freeQ)
  const inspFee = billInsp * 0.15
  const lblFee = Math.max(0, Number(asnForm.missingBarcodeQty || 0)) * 0.20
  return `免检额 ${freeQ} 件 (2.5%) → 抽检费 ¥${inspFee.toFixed(2)} + 贴标费 ¥${lblFee.toFixed(2)}`
})

const liveCreditPreview = computed(() => {
  const d = Number(credit.creditDays || 0)
  if (d === 0) return '🟢 L0 预付7天 (+0.0% 资金费 · 系统自动放行)'
  if (d === 30) return '🟡 L1 月结30天 (强制 +1.0% 资金占用费 · 需财务总监审批)'
  if (d === 60) return '🟡 L2 月结60天 (强制 +2.0% 资金占用费 · 需园区总经理审批)'
  return '🔴 L3 月结90天 (强制 +3.0% 资金占用费 · 需集团风控委联签)'
})

async function loadAll() {
  if (!props.customer?.id || !props.projectId) return
  loading.value = true
  error.value = ''
  try {
    asnForm.warehouseId = props.customer.assignedWarehouseId || 1
    const [skuList, asnList, cProf] = await Promise.all([
      quoteApi.customerSkus(props.customer.id, props.projectId),
      quoteApi.customerAsns(props.customer.id, props.projectId),
      quoteApi.customerCreditProfile(props.customer.id, props.projectId)
    ])
    skus.value = skuList || []
    asns.value = asnList || []
    Object.assign(credit, cProf)
  } catch (e) {
    error.value = e?.message || '客户标准档案加载失败'
  } finally {
    loading.value = false
  }
}

async function submitSku() {
  if (!props.customer?.id || !props.projectId) return
  saving.value = true
  try {
    await quoteApi.saveCustomerSku(props.customer.id, props.projectId, { ...skuForm })
    skus.value = await quoteApi.customerSkus(props.customer.id, props.projectId)
    ElMessage.success('SKU 主数据已保存并完成智能配箱')
  } catch (e) {
    error.value = e?.message || 'SKU 保存失败'
  } finally {
    saving.value = false
  }
}

async function submitAsn() {
  if (!props.customer?.id || !props.projectId) return
  saving.value = true
  error.value = ''
  try {
    await quoteApi.createCustomerAsn(props.customer.id, props.projectId, { ...asnForm })
    asns.value = await quoteApi.customerAsns(props.customer.id, props.projectId)
    ElMessage.success('ASN 入仓预约已生成（≤2.5%抽检费已自动免除）')
  } catch (e) {
    error.value = e?.message || 'ASN 提交失败'
  } finally {
    saving.value = false
  }
}

async function submitCredit() {
  if (!props.customer?.id || !props.projectId) return
  saving.value = true
  error.value = ''
  try {
    const saved = await quoteApi.saveCustomerCreditProfile(props.customer.id, props.projectId, { ...credit })
    Object.assign(credit, saved)
    ElMessage.success('STD-12 货主准入与授信风控档案已保存')
    emit('updated', saved)
  } catch (e) {
    error.value = e?.message || '授信档案保存失败'
  } finally {
    saving.value = false
  }
}

watch(
  () => [props.modelValue, props.customer?.id, props.projectId],
  ([vis]) => { if (vis) loadAll() },
  { immediate: true }
)
</script>

<style scoped>
.sheet-tabs { display: flex; gap: 6px; border-bottom: 1px solid #cbd5e1; padding-bottom: 6px; margin-bottom: 8px; }
.sheet-tabs button {
  border: 1px solid #94a3b8; background: #e2e8f0; color: #334155; padding: 6px 12px;
  border-radius: 6px; font-size: 12px; font-weight: 700; cursor: pointer;
}
.sheet-tabs button.active { background: #1d4ed8; border-color: #1d4ed8; color: #fff; }
.fx-bar {
  display: flex; align-items: center; gap: 8px; padding: 7px 10px; margin-bottom: 10px;
  background: #f8fafc; border: 1px solid #cbd5e1; border-radius: 6px; font-size: 12px;
}
.fx-tag { background: #1d4ed8; color: #fff; font-weight: 800; font-style: italic; padding: 1px 7px; border-radius: 4px; }
.wb-scroll { overflow-x: auto; margin-bottom: 8px; }
.wb-grid { width: 100%; border-collapse: collapse; min-width: 700px; font-size: 12px; }
.wb-grid th, .wb-grid td { border: 1px solid #cbd5e1; padding: 6px 8px; text-align: left; }
.wb-grid th { background: #f1f5f9; font-weight: 700; white-space: nowrap; }
.rn { width: 32px; text-align: center; background: #f1f5f9; font-weight: 600; }
.fx-td { background: #f8fafc; font-weight: 700; color: #0f172a; }
.row-blocked td { background: #fef2f2 !important; color: #991b1b; }
.cell-in { width: 100%; height: 28px; padding: 0 6px; border: 1.5px solid #60a5fa; border-radius: 4px; background: #fff; font-size: 12px; }
.dim-cell { display: flex; gap: 4px; }
.action-bar { display: flex; justify-content: flex-end; margin: 8px 0 12px; }
.sub-hd { margin: 10px 0 6px; font-size: 13.5px; color: #1e293b; }
.mb { margin-bottom: 10px; }
</style>
