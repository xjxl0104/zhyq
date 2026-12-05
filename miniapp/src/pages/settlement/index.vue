<template>
  <view class="page-wrap settle-page">
    <view v-if="error" class="card" role="alert"><view class="muted">{{ error }}</view><button class="btn secondary" :disabled="loading" @click="load">重新加载</button></view>
    <view v-if="loading && !data" class="card list-empty">正在读取结算数据…</view>
    <template v-if="data">
      <!-- 顶部可支取资产主卡 -->
      <view class="card hero-card settle-hero">
        <view class="settle-top">
          <view>
            <view class="hero-label">可支取余额（元）</view>
            <view class="hero-number">{{ money(totals.withdrawable) }}</view>
          </view>
          <button class="hero-btn pressable" @click="go('/pages/withdraw/index')">去支取 ›</button>
        </view>
        <view class="hero-meta">
          <text class="hero-meta-item">累计绩效 {{ money(totals.total) }}</text>
          <text v-if="schedule.nextAutoWithdraw" class="hero-meta-item">下次自动支取 {{ schedule.nextAutoWithdraw }}</text>
        </view>
      </view>

      <!-- 资金流转可视化卡片 -->
      <view class="card flow-card">
        <view class="card-head">
          <text class="title">资金流转构成</text>
          <text class="caption">单位：元</text>
        </view>
        <view class="flow-bar">
          <view v-for="s in segments" :key="s.key" :class="['flow-seg', s.tone]" :style="{ width: s.percent + '%' }" />
        </view>
        <view class="flow-grid">
          <view v-for="s in segments" :key="s.key" class="flow-item">
            <view class="flow-label"><text :class="['dot', s.tone]" />{{ s.label }}</view>
            <view class="flow-amount">{{ money(s.amount) }}</view>
          </view>
        </view>
        <!-- 折叠式结算规则说明，减少常驻占屏 -->
        <view class="rule-toggle pressable" @click="showRules = !showRules">
          <text class="caption">查看 6 步结算时间节点</text>
          <text class="section-link">{{ showRules ? '收起 ▴' : '展开 ▾' }}</text>
        </view>
        <view v-if="showRules" class="steps">
          <view v-for="(step, i) in steps" :key="step.title" class="step">
            <view class="step-index">{{ i + 1 }}</view>
            <view class="step-main"><view class="step-title">{{ step.title }}</view><view class="step-desc">{{ step.desc }}</view></view>
          </view>
        </view>
      </view>

      <!-- 按合同结算 -->
      <view class="section-head"><text class="section-title">按合同结算</text><text class="caption">点击查看每月明细</text></view>
      <view v-if="!data.contracts.length" class="card list-empty">还没有出库绩效，客户发货后会按合同展示</view>
      <view v-for="c in data.contracts" :key="c.contractId" class="card contract-card pressable" @click="openContract(c)">
        <view class="contract-head">
          <view class="contract-main">
            <view class="contract-name">{{ c.customerName || '未命名客户' }}</view>
            <view class="caption">{{ c.contractNo || '合同 #' + c.contractId }} · {{ c.monthCount }} 个月 · {{ c.tickets }} 票</view>
          </view>
          <view class="contract-total">
            <view class="money c-amt">{{ money(c.total) }}</view>
            <view class="section-link">每月 ›</view>
          </view>
        </view>
        <view class="mini-bar">
          <view class="flow-seg withdrawable" :style="{ width: shares(c).settled + '%' }" />
          <view class="flow-seg settleable" :style="{ width: shares(c).settleable + '%' }" />
          <view class="flow-seg frozen" :style="{ width: shares(c).frozen + '%' }" />
        </view>
        <view class="contract-foot caption">
          <text>已结算 {{ money(c.settled) }}</text>
          <text>待结算 {{ money(c.settleable) }}</text>
          <text>冻结 {{ money(c.frozen) }}</text>
        </view>
      </view>

      <!-- 最近结算支取 -->
      <view class="section-head"><text class="section-title">最近结算支取</text><text class="section-link" @click="go('/pages/withdraw/index')">全部记录 ›</text></view>
      <view class="card">
        <view v-if="!data.withdrawals.length" class="muted">暂无结算支取记录。{{ withdrawalSchedule }}</view>
        <view v-for="w in data.withdrawals" :key="w.id" class="row wd-row">
          <view class="wd-main">
            <view class="wd-time">{{ String(w.createTime || '').replace('T', ' ').slice(0, 16) }}</view>
            <view class="caption">{{ w.withdrawalNo }}</view>
            <view v-if="w.rejectReason" class="reject-note">驳回原因：{{ w.rejectReason }}</view>
          </view>
          <view class="wd-side">
            <view class="money">{{ money(w.amount) }}</view>
            <text :class="['tag', Number(w.status) === 3 ? 'ok' : Number(w.status) === 4 ? 'warn' : '']">{{ statusText(w) }}</text>
            <button class="record-link" @click="openWithdrawal(w.id)">审批进度 ›</button>
          </view>
        </view>
      </view>
    </template>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'
export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, ref } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { settlementApi } from '@/api'
import { money, flowSegments, settleShares, withdrawalStatusText, withdrawalScheduleText, scheduleSteps } from '@/utils/settlement.mjs'

const data = ref(null), error = ref(''), loading = ref(false), showRules = ref(false)
const totals = computed(() => data.value?.totals || {})
const schedule = computed(() => data.value?.schedule || {})
const segments = computed(() => flowSegments(totals.value))
const steps = computed(() => scheduleSteps(schedule.value))
const withdrawalSchedule = computed(() => withdrawalScheduleText(schedule.value))
const shares = settleShares
const statusText = withdrawalStatusText
const go = url => uni.navigateTo({ url })
function openContract(c) { go(`/pages/settlement/contract?id=${encodeURIComponent(c.contractId)}`) }
function openWithdrawal(id) { if (/^\d+$/.test(String(id))) go(`/pages/withdrawal-detail/index?id=${id}`) }
let seq = 0
async function load() {
  const current = ++seq
  loading.value = true; error.value = ''
  try { const res = await settlementApi.overview(); if (current === seq) data.value = res }
  catch (e) { if (current === seq) error.value = e.message || '结算数据读取失败，请重试' }
  finally { if (current === seq) { loading.value = false; uni.stopPullDownRefresh() } }
}
onShow(load)
onPullDownRefresh(load)
</script>

<style scoped>
.settle-page { padding-bottom: 48rpx; }
.settle-hero { padding: 30rpx 28rpx 26rpx; }
.settle-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
.hero-btn {
  margin: 0; width: auto; padding: 0 26rpx; height: 64rpx; line-height: 64rpx;
  color: #0f172a; background: #ffffff; border-radius: 999rpx;
  font-size: 24rpx; font-weight: 700; flex-shrink: 0; white-space: nowrap;
}

.flow-card { padding: 26rpx; }
.card-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 18rpx; }
.flow-bar, .mini-bar { display: flex; height: 18rpx; overflow: hidden; border-radius: 999rpx; background: #eef2f7; }
.mini-bar { height: 12rpx; margin-top: 18rpx; }
.flow-seg { height: 100%; }
.frozen { background: #f59e0b; }
.settleable { background: #3b82f6; }
.withdrawable { background: #10b981; }
.withdrawing { background: #06b6d4; }
.withdrawn { background: #94a3b8; }
.flow-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 18rpx 12rpx; margin-top: 22rpx; }
.flow-label { display: flex; align-items: center; gap: 8rpx; color: var(--park-muted); font-size: 22rpx; }
.dot { display: inline-block; width: 12rpx; height: 12rpx; border-radius: 50%; flex-shrink: 0; }
.flow-amount { margin-top: 6rpx; color: var(--park-ink); font-size: 28rpx; font-weight: 700; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }

.rule-toggle {
  display: flex; align-items: center; justify-content: space-between;
  margin-top: 22rpx; padding-top: 18rpx; border-top: 1rpx solid var(--park-line);
}
.steps { margin-top: 12rpx; }
.step { display: flex; gap: 16rpx; padding: 14rpx 0; }
.step + .step { border-top: 1rpx solid var(--park-line); }
.step-index {
  flex-shrink: 0; width: 40rpx; height: 40rpx; color: var(--park-blue);
  border-radius: 50%; background: var(--park-blue-soft);
  font-size: 22rpx; font-weight: 700; line-height: 40rpx; text-align: center;
}
.step-title { color: var(--park-ink); font-size: 26rpx; font-weight: 650; }
.step-desc { margin-top: 4rpx; color: var(--park-muted); font-size: 23rpx; line-height: 1.55; }

.contract-card { padding: 24rpx; margin-top: 14rpx; margin-bottom: 14rpx; }
.contract-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
.contract-main { min-width: 0; flex: 1; }
.contract-name { color: var(--park-ink); font-size: 29rpx; font-weight: 700; overflow-wrap: anywhere; }
.contract-total { flex-shrink: 0; text-align: right; }
.c-amt { font-size: 32rpx; }
.contract-foot { display: flex; flex-wrap: wrap; gap: 8rpx 22rpx; margin-top: 14rpx; }

.wd-row { align-items: flex-start; gap: 16rpx; }
.wd-main { min-width: 0; flex: 1; overflow-wrap: anywhere; }
.wd-time { font-size: 26rpx; font-weight: 600; color: var(--park-ink); }
.reject-note { margin-top: 6rpx; color: var(--park-red); font-size: 22rpx; }
.wd-side { flex-shrink: 0; text-align: right; }
.record-link { margin: 10rpx 0 0; padding: 0; font-size: 23rpx; line-height: 1.6; color: var(--park-blue); background: transparent; }
</style>
