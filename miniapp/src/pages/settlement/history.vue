<template>
  <view class="withdraw-page">
    <view class="card">
      <view class="section-title">结算支取记录</view>
      <view v-if="history.error" class="muted">{{ history.error }}<button class="btn ghost" :disabled="history.loading" @click="pager.retry()">重新读取记录</button></view>
      <view v-if="history.loading && !list.length" class="muted">正在读取结算支取记录…</view>
      <view v-else-if="!list.length && history.loaded && !history.error" class="muted">暂无结算支取记录。</view>
      <view class="row history-row" v-for="w in list" :key="w.id" @click="openWithdrawal(w.id)">
        <view class="history-details"><view>{{ w.withdrawalNo }}</view><view class="muted">{{ formatTime(w.createTime) }}</view><view v-if="w.rejectReason" class="muted">驳回原因：{{ w.rejectReason }}</view><view v-if="w.payNo" class="muted">付款流水：{{ w.payNo }}</view></view>
        <view class="history-amount"><view class="money">{{ withdrawalAmount(w.netAmount) }}</view><text class="tag" :class="Number(w.status) === 3 ? 'ok' : Number(w.status) === 4 ? 'warn' : ''">{{ withdrawalStage(w) }}</text><button class="record-link" @click.stop="openWithdrawal(w.id)">查看审批进度 ›</button></view>
      </view>
      <button v-if="list.length < history.total" class="btn ghost" :loading="history.loading" :disabled="history.loading" @click="pager.load(false)">加载更多结算支取记录</button>
      <view v-else-if="list.length" class="muted">共 {{ history.total }} 笔，已全部显示</view>
    </view>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, reactive, onUnmounted } from 'vue'
import { onShow, onReachBottom } from '@dcloudio/uni-app'
import { bizApi } from '@/api'
import { createPager } from '@/utils/pagination.mjs'
import { withdrawalStage, withdrawalAmount } from '@/utils/withdrawal-approval.mjs'
const history=reactive({}),pager=createPager(bizApi.withdrawals,history),list=computed(()=>history.records)
function openWithdrawal(id) { if (/^\d+$/.test(String(id))) uni.navigateTo({ url: `/pages/withdrawal-detail/index?id=${id}` }) }
function formatTime(value) { return typeof value === 'string' ? value.replace('T', ' ').slice(0, 16) : '—' }
onShow(()=>pager.load())
onReachBottom(()=>pager.load(false))
onUnmounted(()=>{pager.invalidate()})
</script>
<style scoped>
.withdraw-page { padding-bottom:28rpx }
.history-row { align-items:flex-start; gap:20rpx }
.history-details { min-width:0; overflow-wrap:anywhere }
.history-amount { flex-shrink:0; text-align:right }
</style>
