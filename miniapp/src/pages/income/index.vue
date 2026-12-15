<template>
  <view class="page-wrap income-page">
    <!-- 顶部筛选与快捷结算入口 -->
    <view class="card ledger-head">
      <view class="income-heading">
        <view>
          <view class="title">收益明细</view>
          <view class="caption">{{ state.total ? `共 ${state.total} 条记录` : '按客户履约与出库实时核算' }}</view>
        </view>
        <view class="head-actions">
          <button class="income-refresh" :disabled="state.loading" @click="load">{{ state.loading ? '刷新中' : '刷新' }}</button>
          <view class="settle-link pressable" @click="openSettlement">结算支取 ›</view>
        </view>
      </view>
      <view class="income-filters">
        <button
          v-for="filter in FILTERS"
          :key="filter.value"
          :class="['filter-pill', { active: status === filter.value }]"
          :aria-label="filter.label + '收益'"
          @click="changeStatus(filter.value)"
        >{{ filter.label }}</button>
      </view>
    </view>

    <!-- 已加载小计可视化条 -->
    <view v-if="list.length && !state.error" class="summary-strip">
      <text class="caption">当前显示 {{ list.length }} 条</text>
      <text class="subtotal">本页合计 {{ loadedSubtotal }} 元</text>
    </view>

    <view v-if="state.error" class="card" role="alert">
      <view class="title">{{ list.length ? '更多收益暂未加载' : '收益暂未加载' }}</view>
      <view class="income-message income-error">{{ state.error }}</view>
      <button class="btn secondary" :disabled="state.loading" :loading="state.loading" @click="pager.retry()">{{ list.length ? '重试加载更多' : '重新加载收益' }}</button>
    </view>
    <view v-if="state.loading && !list.length" class="card list-empty" role="status">正在加载收益，请稍候…</view>
    <view v-else-if="!list.length && state.loaded && !state.error" class="card empty-box" role="status">
      <view class="title">{{ status ? '暂无' + selectedLabel + '收益' : '暂未产生绩效' }}</view>
      <view class="income-message">{{ status ? '当前筛选下没有记录，可查看全部收益。' : '客户完成合同履约或产生有效出库订单后，绩效会按约定生成。已有业务但未显示收益，可联系园区运营核对。' }}</view>
      <button v-if="status" class="btn secondary" @click="changeStatus('')">查看全部收益</button>
      <button v-else class="btn secondary" @click="load">刷新收益</button>
    </view>

    <!-- 财务账单卡片列表 -->
    <view class="card ledger-item" v-for="c in list" :key="c.id">
      <view class="item-top">
        <view class="item-left">
          <view :class="['src-dot', 'src-' + (c.sourceType || 0)]" />
          <view class="income-details">
            <view class="income-name">{{ c.customerName || '客户' }} · {{ SRC[c.sourceType] || '绩效' }}</view>
            <view v-if="c.pricingId || c.amountPerOrder != null" class="rule-copy">
              {{ formatPerOrder(c.amountPerOrder) }} 元／单 × {{ c.orderCount ?? '—' }} 单
            </view>
            <view v-else class="rule-copy">
              {{ c.grade ? c.grade + '级 ' : '' }}{{ c.poolFactor ?? '—' }}{{ c.sourceType === 1 ? '个月' : '%' }} × 级差 {{ c.diffPct ?? '—' }}%（份额 {{ c.sharePct ?? '—' }}%）
            </view>
          </view>
        </view>
        <view class="income-value">
          <view class="money amt" :class="{ 'income-negative': c.sign === -1 }">{{ incomeAmount(c.amount) }}</view>
          <text class="tag" :class="c.status === 1 ? 'warn' : c.status >= 2 && c.status <= 4 ? 'ok' : 'neutral'">{{ STATUS[c.status] || '待确认' }}</text>
        </view>
      </view>
      <view class="item-foot caption">
        <text>{{ incomeTime(c.time) }}</text>
        <text v-if="c.sourceType === 2 && c.eventTime">发货 {{ incomeTime(c.eventTime, true) }}</text>
        <text v-if="c.status === 1 && c.unfreezeAt" class="unfreeze">预计 {{ incomeTime(c.unfreezeAt, true) }} 解冻</text>
      </view>
    </view>

    <view v-if="list.length && !state.error" class="list-footer">
      <button v-if="list.length < state.total" class="btn ghost load-btn" :loading="state.loading" :disabled="state.loading" @click="pager.load(false)">加载更多收益</button>
      <view v-else class="caption">共 {{ state.total }} 条，已全部显示</view>
    </view>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { ref, reactive, computed, onUnmounted } from 'vue'
import { onShow, onReachBottom } from '@dcloudio/uni-app'
import { bizApi } from '@/api'
import { navigateTo } from '@/utils/nav.mjs'
import { createPager } from '@/utils/pagination.mjs'
import { formatPerOrder } from '@/utils/pricing.mjs'
import { incomeFilters, incomePage, incomeAmount, incomeTime } from '@/utils/income.mjs'
const FILTERS = [{ value: '', label: '全部' }, { value: '1', label: '冻结' }, { value: '2', label: '可结算' }, { value: '3', label: '已结算' }, { value: '4', label: '已支取' }]
const STATUS = { 1: '冻结', 2: '可结算', 3: '已结算', 4: '已支取', 5: '作废' }
const SRC = { 1: '园区入驻', 2: '出库单', 3: '平台费', 4: '签约奖' }
const state = reactive({}), status = ref('')
const pager = createPager(async params => incomePage(await bizApi.commissions(params)), state)
const list = computed(() => state.records)
const selectedLabel = computed(() => FILTERS.find(filter => filter.value === status.value)?.label || '')
const loadedSubtotal = computed(() => {
  const sum = list.value.reduce((acc, item) => acc + (Number(item?.amount) || 0), 0)
  return sum.toFixed(3)
})
function load() { return pager.load(true, incomeFilters(status.value)) }
function changeStatus(value) { if (status.value === value) return; status.value = value; return load() }
function openSettlement() { navigateTo('/pages/settlement/index') }
onShow(load)
onReachBottom(() => pager.load(false))
onUnmounted(pager.invalidate)
</script>

<style scoped>
.ledger-head { padding: 24rpx 26rpx 22rpx; margin-top: 8rpx; }
.income-heading { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.head-actions { display: flex; align-items: center; gap: 12rpx; }
.income-refresh {
  margin: 0; width: auto; padding: 8rpx 16rpx; border-radius: 999rpx;
  color: var(--park-muted); background: #f1f5f9;
  font-size: 22rpx; line-height: 1.4; white-space: nowrap;
}
.settle-link {
  padding: 10rpx 20rpx; border-radius: 999rpx;
  background: var(--park-blue-soft); color: var(--park-blue);
  font-size: 22rpx; font-weight: 600;
}
.income-filters { display: flex; flex-wrap: wrap; gap: 10rpx; margin-top: 20rpx; }
.filter-pill {
  margin: 0; min-height: 60rpx; padding: 0 22rpx;
  border-radius: 999rpx; background: #f1f5f9; color: var(--park-muted);
  font-size: 23rpx; font-weight: 500; line-height: 60rpx;
}
.filter-pill.active { background: var(--park-ink); color: #ffffff; font-weight: 600; }

.summary-strip {
  display: flex; align-items: center; justify-content: space-between;
  margin: 14rpx 28rpx 4rpx;
}
.subtotal { font-size: 24rpx; font-weight: 700; color: var(--park-ink); font-variant-numeric: tabular-nums; }

.ledger-item { padding: 24rpx; margin-top: 14rpx; margin-bottom: 14rpx; }
.item-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
.item-left { display: flex; align-items: flex-start; gap: 14rpx; flex: 1; min-width: 0; }
.src-dot { width: 12rpx; height: 36rpx; flex: 0 0 12rpx; margin-top: 4rpx; border-radius: 999rpx; background: var(--park-blue); }
.src-dot.src-2 { background: #10b981; }
.src-dot.src-3 { background: #0891b2; }
.src-dot.src-4 { background: #f59e0b; }
.income-details { flex: 1; min-width: 0; }
.income-name { font-size: 28rpx; font-weight: 700; color: var(--park-ink); overflow-wrap: anywhere; }
.rule-copy { margin-top: 8rpx; color: var(--park-muted); font-size: 23rpx; line-height: 1.5; overflow-wrap: anywhere; }
.income-value { flex-shrink: 0; text-align: right; }
.amt { font-size: 32rpx; color: var(--park-green); }
.income-negative { color: var(--park-red); }
.income-value .tag { margin-top: 10rpx; }
.item-foot {
  display: flex; flex-wrap: wrap; gap: 8rpx 20rpx;
  margin-top: 16rpx; padding-top: 14rpx;
  border-top: 1rpx solid var(--park-line);
}
.unfreeze { color: #b45309; }
.empty-box { text-align: left; }
.income-message { margin-top: 10rpx; color: var(--park-muted); font-size: 24rpx; line-height: 1.6; overflow-wrap: anywhere; }
.income-error { color: var(--park-red); }
.list-footer { margin: 20rpx 24rpx 0; text-align: center; }
.load-btn { margin-top: 0; }
</style>
