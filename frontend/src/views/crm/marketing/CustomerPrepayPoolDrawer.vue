<template>
  <el-drawer
    :model-value="modelValue"
    :title="customer ? `💧 STD-10 预付7天资金水池 · ${customer.name}` : '💧 STD-10 货主预付7天资金水池与负数停单锁总览'"
    size="min(880px, 96vw)"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="wb-formula-bar">
      <span class="fx-badge">fx</span>
      <span class="fx-text">
        STD-10 刚性规则：7天标准预存 = max(2.00, 核定单票单价) × 日均单量 × 7天 ｜ 可用余额 &lt; 3天消耗黄灯预警 ｜ 余额 &lt; 0 元原子置锁自动停单，充值回正自动解封
      </span>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon class="mb" />

    <!-- 单客户精细水池与实收充值入池 -->
    <template v-if="customer">
      <div v-loading="loading">
        <div v-if="detail" class="pool-kpi-grid">
          <div class="kpi-box" :class="levelClass(detail.waterLevel)">
            <div class="kpi-label">当前可用预付余额</div>
            <div class="kpi-val">¥{{ fmt(detail.balance) }}</div>
            <div class="kpi-sub">水位状态：{{ levelLabel(detail.waterLevel) }}（约够发 {{ detail.estimatedCoverDays ?? 0 }} 天）</div>
          </div>
          <div class="kpi-box">
            <div class="kpi-label">7天标准预存红线（≥2.00元/单）</div>
            <div class="kpi-val">¥{{ fmt(detail.required7DayDeposit) }}</div>
            <div class="kpi-sub">日均 {{ detail.estDailyOrders }} 单 × 核定 ¥{{ fmt(detail.estUnitCost) }}/单 × 7天</div>
          </div>
          <div class="kpi-box" :class="detail.dispatchLocked ? 'is-locked' : 'is-safe'">
            <div class="kpi-label">WMS 打单放行状态</div>
            <div class="kpi-val">{{ detail.dispatchLocked ? '🔴 余额转负·停单锁死' : '🟢 正常放单履约' }}</div>
            <div class="kpi-sub">{{ detail.lockReason || '出库单实时原子扣减监控中（C1 第七条 / C2 第八条）' }}</div>
          </div>
        </div>

        <el-card shadow="never" class="topup-card">
          <template #header>
            <div class="card-head">
              <strong>登记货主实收预付款充值（txNo 唯一幂等 · 回正自动解封停单锁）</strong>
              <el-tag size="small" type="info">承接云仓：{{ detail?.warehouseName || '待分派' }}</el-tag>
            </div>
          </template>
          <el-form v-if="canTopup" :inline="true" label-position="top" class="topup-form">
            <el-form-item label="实收银行/收款流水号 (txNo)" required>
              <el-input v-model="form.txNo" maxlength="64" placeholder="如 BANK-20261127-001" style="width:210px" />
            </el-form-item>
            <el-form-item label="实收充值金额 (元)" required>
              <el-input v-model="form.amount" inputmode="decimal" placeholder="正数金额，如 5000.00" style="width:155px" />
            </el-form-item>
            <el-form-item label="核定日均单量 (单/天)">
              <el-input-number v-model="form.estDailyOrders" :min="1" :max="500000" controls-position="right" style="width:135px" />
            </el-form-item>
            <el-form-item label="核定综合单价 (元/单)">
              <el-input v-model="form.estUnitCost" inputmode="decimal" placeholder="≥2.00" style="width:125px" />
            </el-form-item>
            <el-form-item label="备注说明">
              <el-input v-model="form.remark" maxlength="120" placeholder="首充7天水池 / 周度续充" style="width:190px" />
            </el-form-item>
            <el-form-item label="操作">
              <el-button type="primary" :loading="submitting" @click="submitTopup">确认入池并刷新锁态</el-button>
            </el-form-item>
          </el-form>
          <p v-else class="readonly-tip">当前账号仅具查看权限；需财务收款或客户编辑权限方可登记实收充值入池。</p>
        </el-card>

        <h4 class="sec-title">最近 50 笔原子变动与出库扣减流水（crm_customer_prepay_ledger）</h4>
        <el-table :data="detail?.ledger || []" size="small" border stripe empty-text="暂无预付资金流水，登记首笔7天预付款后自动激活出库实时扣减">
          <el-table-column prop="txNo" label="幂等流水号" min-width="165" show-overflow-tooltip />
          <el-table-column label="变动类型" width="115">
            <template #default="{ row }">
              <el-tag :type="row.txType === 'TOPUP' ? 'success' : 'warning'" size="small">
                {{ TX_LABELS[row.txType] || row.txType }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="变动金额(元)" width="120" align="right">
            <template #default="{ row }">
              <span :class="Number(row.amount) >= 0 ? 'pos-num' : 'neg-num'">
                {{ Number(row.amount) >= 0 ? '+' : '' }}{{ fmt(row.amount) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="变动后余额(元)" width="130" align="right">
            <template #default="{ row }">{{ fmt(row.balanceAfter) }}</template>
          </el-table-column>
          <el-table-column prop="refOrderNo" label="关联单号" width="140" show-overflow-tooltip />
          <el-table-column prop="remark" label="说明" min-width="150" show-overflow-tooltip />
          <el-table-column prop="createdAt" label="入账时间" width="160" />
        </el-table>
      </div>
    </template>

    <!-- 全园区预付水池监控总表 -->
    <template v-else>
      <div class="filter-row">
        <el-radio-group v-model="waterFilter" size="small" @change="loadOverview">
          <el-radio-button value="ALL">全部货主</el-radio-button>
          <el-radio-button value="LOCKED_NEGATIVE">🔴 负数停单锁定</el-radio-button>
          <el-radio-button value="WARN_LOW">🟡 低于3天预警</el-radio-button>
          <el-radio-button value="SAFE">🟢 水位安全</el-radio-button>
        </el-radio-group>
        <el-button size="small" :loading="loading" @click="loadOverview">刷新水位</el-button>
      </div>
      <el-table :data="accounts" v-loading="loading" size="small" border stripe empty-text="当前园区暂无云仓货主预付水池记录">
        <el-table-column prop="customerName" label="货主客户" min-width="150" />
        <el-table-column prop="warehouseName" label="承接云仓" min-width="130">
          <template #default="{ row }">{{ row.warehouseName || '待分派' }}</template>
        </el-table-column>
        <el-table-column label="可用余额(元)" width="125" align="right">
          <template #default="{ row }">
            <strong :class="Number(row.balance) < 0 ? 'neg-num' : ''">{{ fmt(row.balance) }}</strong>
          </template>
        </el-table-column>
        <el-table-column label="7天标准预存(元)" width="135" align="right">
          <template #default="{ row }">{{ fmt(row.required7DayDeposit) }}</template>
        </el-table-column>
        <el-table-column prop="estimatedCoverDays" label="预计够发(天)" width="110" align="right" />
        <el-table-column label="水位与停单锁" width="155">
          <template #default="{ row }">
            <el-tag :type="levelTag(row.waterLevel)" size="small">{{ levelLabel(row.waterLevel) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="lockReason" label="停单原因 / 状态说明" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ row.lockReason || (row.initialized ? '实时扣减正常' : '待首笔7天预充激活') }}</template>
        </el-table-column>
      </el-table>
    </template>
  </el-drawer>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { quoteApi } from '@/api/warehouseQuotes'
import { hasPermission } from '@/utils/permission'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  customer: { type: Object, default: null },
  projectId: { type: [Number, String], default: null }
})
const emit = defineEmits(['update:modelValue', 'updated'])

const TX_LABELS = {
  TOPUP: '实收充值',
  OUTBOUND_DEDUCT: '出库预扣',
  REFUND_REVERT: '撤单退回',
  ADJUST: '财务调账'
}

const canTopup = computed(() => hasPermission('crm:marketing:bill:pay') || hasPermission('crm:marketing:customer:edit'))
const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const detail = ref(null)
const accounts = ref([])
const waterFilter = ref('ALL')

const form = reactive({
  txNo: '',
  amount: '',
  estDailyOrders: 100,
  estUnitCost: '3.50',
  remark: ''
})

const fmt = v => Number(v || 0).toFixed(2)
const levelLabel = lv => ({
  LOCKED_NEGATIVE: '🔴 余额<0·停单锁死',
  WARN_LOW: '🟡 <3天·续充预警',
  SAFE: '🟢 水位安全'
}[lv] || lv)
const levelTag = lv => ({ LOCKED_NEGATIVE: 'danger', WARN_LOW: 'warning', SAFE: 'success' }[lv] || 'info')
const levelClass = lv => ({ LOCKED_NEGATIVE: 'is-locked', WARN_LOW: 'is-warn', SAFE: 'is-safe' }[lv] || '')

async function loadDetail() {
  if (!props.customer?.id || !props.projectId) return
  loading.value = true
  error.value = ''
  try {
    const d = await quoteApi.prepayPoolDetail(props.customer.id, props.projectId)
    detail.value = d
    form.estDailyOrders = Number(d.estDailyOrders || 100)
    form.estUnitCost = String(Number(d.estUnitCost || 3.5).toFixed(2))
  } catch (e) {
    error.value = e?.message || '预付水池详情加载失败'
  } finally {
    loading.value = false
  }
}

async function loadOverview() {
  if (!props.projectId) return
  loading.value = true
  error.value = ''
  try {
    accounts.value = await quoteApi.prepayPoolList(props.projectId, waterFilter.value)
  } catch (e) {
    error.value = e?.message || '预付水池监控列表加载失败'
  } finally {
    loading.value = false
  }
}

async function submitTopup() {
  if (!props.customer?.id || !props.projectId) return
  if (!form.txNo.trim()) return ElMessage.warning('请填写实收银行/收款流水号')
  if (!/^\d+(\.\d{1,2})?$/.test(String(form.amount).trim()) || Number(form.amount) <= 0) {
    return ElMessage.warning('充值金额须为正数且最多两位小数')
  }
  submitting.value = true
  error.value = ''
  try {
    detail.value = await quoteApi.topupPrepayPool(props.customer.id, props.projectId, {
      txNo: form.txNo.trim(),
      amount: String(form.amount).trim(),
      estDailyOrders: form.estDailyOrders,
      estUnitCost: String(form.estUnitCost || '3.50').trim(),
      remark: form.remark.trim() || 'STD-10 预付水池实收充值'
    })
    form.txNo = ''
    form.amount = ''
    ElMessage.success('充值已原子入池，停单锁状态已同步刷新')
    emit('updated', detail.value)
  } catch (e) {
    error.value = e?.message || '充值入池失败'
  } finally {
    submitting.value = false
  }
}

watch(
  () => [props.modelValue, props.customer?.id, props.projectId],
  ([vis]) => {
    if (!vis) return
    if (props.customer?.id) loadDetail()
    else loadOverview()
  },
  { immediate: true }
)
</script>

<style scoped>
.wb-formula-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  margin-bottom: 12px;
  background: #f8fafc;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  font-size: 12px;
  color: #334155;
}
.fx-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 1px 7px;
  border-radius: 4px;
  background: #1d4ed8;
  color: #fff;
  font-style: italic;
  font-weight: 700;
}
.mb { margin-bottom: 12px; }
.pool-kpi-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
.kpi-box {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 12px 14px;
  background: #fff;
}
.kpi-box.is-safe { border-color: #86efac; background: #f0fdf4; }
.kpi-box.is-warn { border-color: #fde047; background: #fefce8; }
.kpi-box.is-locked { border-color: #fca5a5; background: #fef2f2; }
.kpi-label { font-size: 12px; color: #64748b; }
.kpi-val { font-size: 20px; font-weight: 700; margin: 4px 0; color: #0f172a; font-variant-numeric: tabular-nums; }
.kpi-sub { font-size: 12px; color: #475569; line-height: 1.4; }
.topup-card { margin-bottom: 16px; }
.card-head { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.sec-title { margin: 12px 0 8px; font-size: 14px; color: #1e293b; }
.pos-num { color: #15803d; font-weight: 600; }
.neg-num { color: #dc2626; font-weight: 700; }
.readonly-tip { color: #64748b; font-size: 13px; margin: 0; }
.filter-row { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; flex-wrap: wrap; gap: 8px; }
</style>
