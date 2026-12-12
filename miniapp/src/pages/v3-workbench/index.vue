<template>
  <view class="page-wrap">
    <view class="card">
      <view class="heading">招商工作台</view>
      <view class="muted">只展示当前账号的本月动作记录。计件核验期间，金额仅供核对。</view>
      <view v-if="loading" class="muted">正在读取…</view>
      <view v-else-if="error" class="error">
        {{ error }}
        <button class="btn ghost" @click="load">重新读取</button>
      </view>
      <template v-else>
        <view class="stats">
          <view>待审核<view class="value">{{ pending }}</view></view>
          <view>已通过<view class="value">{{ approved }}</view></view>
          <view>本月记录<view class="value">{{ records.length }}</view></view>
        </view>
        <view v-if="!records.length" class="muted">本月还没有动作记录</view>
        <view v-for="item in records" :key="item.id" class="line">
          <view>
            <view>{{ item.stageCode }} · {{ item.customerName || '客户待核对' }}</view>
            <view class="muted">{{ (item.submittedAt || '').replace('T', ' ').slice(0, 16) }}</view>
          </view>
          <text class="tag">{{ statuses[item.auditStatus] || '待核对' }}</text>
        </view>
      </template>
    </view>
    <view v-if="!loading && !error" class="card">
      <view class="heading">计件规则</view>
      <view class="line muted"><text>动作</text><text>小客 / 中客 / 大客（元）</text></view>
      <view v-for="rule in rules" :key="rule.stageCode" class="line">
        <text>{{ rule.stageCode }} · {{ rule.stageName }}</text>
        <text>{{ rule.smallPrice }} / {{ rule.midPrice }} / {{ rule.largePrice }}</text>
      </view>
      <view v-if="!rules.length" class="muted">暂无生效规则</view>
    </view>
  </view>
</template>
<script>
import { appShareMixin } from '@/utils/share'
export default { mixins: [appShareMixin] }
</script>
<script setup>
import { ref, computed } from 'vue'
import { onShow, onHide, onUnload } from '@dcloudio/uni-app'
import { v3WorkbenchApi } from '@/api'

const records = ref([])
const rules = ref([])
const error = ref('')
const loading = ref(false)
const statuses = { APPROVED: '已通过', PENDING_M_AUDIT: '待审核', REJECTED: '已驳回', FRAUD_VETOED: '核验未通过' }
const pending = computed(() => records.value.filter(r => r.auditStatus === 'PENDING_M_AUDIT').length)
const approved = computed(() => records.value.filter(r => r.auditStatus === 'APPROVED').length)
let request = 0
function clear() {
  request++
  records.value = []
  rules.value = []
}
async function load() {
  clear()
  const seq = request
  loading.value = true
  error.value = ''
  try {
    const [mine, prices] = await Promise.all([v3WorkbenchApi.myActions(), v3WorkbenchApi.actionRules()])
    if (seq !== request) return
    if (!Array.isArray(mine) || !Array.isArray(prices)) throw new Error('数据格式异常')
    records.value = mine
    rules.value = prices.filter(row => Number(row.enabled) === 1)
  } catch {
    if (seq === request) error.value = '未能读取本月记录，请检查登录状态后重试'
  } finally {
    if (seq === request) loading.value = false
  }
}
onShow(load)
onHide(clear)
onUnload(clear)
</script>
<style scoped>
.heading { font-size:34rpx; font-weight:700; margin-bottom:16rpx }
.stats,.line { display:flex; align-items:center; justify-content:space-between; gap:20rpx; padding:24rpx 0 }
.stats { text-align:center; background:#f1f7ff; margin:24rpx 0; border-radius:18rpx; padding:24rpx 32rpx; font-size:25rpx }
.value { font-size:40rpx; color:var(--park-blue); font-weight:700; margin-top:12rpx }
.line { border-top:1rpx solid #e8edf4; font-size:26rpx; overflow-wrap:anywhere }
.line text:last-child { flex-shrink:0 }
</style>
