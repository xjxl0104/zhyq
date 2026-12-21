<template>
  <view class="page-wrap detail-page">
    <view v-if="error" class="card"><view class="error">{{ error }}</view><button class="btn secondary" @click="load()">重新加载</button></view>
    <view v-if="loading && !c" class="card list-empty">正在读取客户档案…</view>
    <template v-if="c">
      <!-- 顶部档案头卡 -->
      <view class="card hero-card cust-hero">
        <view class="hero-top">
          <view class="hero-avatar">{{ (c.name || '客').slice(0, 1) }}</view>
          <view class="hero-info">
            <view class="hero-name">{{ c.name }}</view>
            <view class="hero-sub">{{ c.brandName ? '品牌：' + c.brandName : '未填写品牌' }}</view>
          </view>
        </view>
        <view class="hero-badges">
          <text class="hero-pill">{{ STATUS[c.status] || '待确认' }}</text>
          <text class="hero-pill">{{ c.grade ? c.grade + ' 级客户' : '未评级' }}</text>
          <text class="hero-pill accent">{{ lockText }}</text>
        </view>
        <view class="hero-contact">
          <text>对接人：{{ c.contact || '未填写' }}</text>
          <text class="tabular">{{ c.phone || '' }}</text>
        </view>
      </view>

      <!-- 2x2 紧凑履约信息矩阵 -->
      <view class="card matrix-card">
        <view class="matrix-grid">
          <view class="matrix-cell">
            <text class="caption">分派云仓</text>
            <text class="matrix-val">{{ c.assignedWarehouseName || '待园区分派' }}</text>
            <button v-if="showingEnabled && c.assignedWarehouseId && c.status !== 2" class="inline-btn" :disabled="issuing" @click="issueShowingCode">生成带看码</button>
            <text v-else-if="showingEnabled && !c.assignedWarehouseId && c.status !== 2" class="caption">待园区分派云仓后可生成电子带看码</text>
            <view v-if="showingQr" class="showing-code">
              <image :src="showingQr" mode="aspectFit" class="showing-qr" />
              <text class="caption">24 小时内可核销一次</text>
              <button class="inline-btn" @click="copyShowingCode">复制带看码</button>
            </view>
          </view>
          <view class="matrix-cell">
            <text class="caption">承接状态</text>
            <text class="matrix-val">{{ ASSIGN[c.warehouseAssignmentStatus || 0] }}</text>
          </view>
          <view class="matrix-cell" v-if="c.intendedWarehouseName">
            <text class="caption">意向云仓</text>
            <text class="matrix-val">{{ c.intendedWarehouseName }}</text>
          </view>
          <view class="matrix-cell">
            <text class="caption">推荐时间</text>
            <text class="matrix-val tabular">{{ String(c.createTime || '').replace('T', ' ').slice(0, 16) || '—' }}</text>
          </view>
        </view>
      </view>

      <CustomerRequirements :requirements="c.requirements || c.fulfillmentRequirements" :demand="c.demand || c.demandArea" :remark="c.remark || c.intakeRemark" />
      <CustomerQuoteDemand v-if="c.quoteIntake?.submittedAt" :intake="c.quoteIntake" show-assessment />
      <view v-else class="card action-row-card">
        <view class="action-copy">
          <view class="title">报价需求</view>
          <view class="caption">生成客户报价意向填写码</view>
        </view>
        <button class="inline-btn" @click="navigateTo('/pages/customer-quote/index?id=' + c.id)">去发起 ›</button>
      </view>

      <view v-if="Number(me.status) === 1" class="card action-row-card">
        <view class="action-copy">
          <view class="title">客户分佣</view>
          <view class="caption">{{ me.positionCode === 'P4' ? '按签约合同查看并配置每单分绩效额' : '查看该客户合同分配给您的每单绩效' }}</view>
        </view>
        <button class="inline-btn" @click="navigateTo('/pages/allocation/index?customerId=' + c.id)">查看 ›</button>
      </view>

      <CustomerProgress :customer="c" />

      <view class="bottom-tools">
        <button class="btn ghost" :disabled="loading" @click="load()">刷新最新进度</button>
        <DeleteCustomerButton :customer="c" :disabled="loading" @deleted="switchTab('/pages/customers/index')" />
      </view>
    </template>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { ref, computed } from 'vue'
import { onLoad, onShow, onHide, onUnload } from '@dcloudio/uni-app'
import { bizApi, meApi, v3WorkbenchApi } from '@/api'
import qrcode from 'qrcode-generator'
import { navigateTo, switchTab } from '@/utils/nav.mjs'
import DeleteCustomerButton from '@/components/DeleteCustomerButton.vue'
import CustomerRequirements from '@/components/CustomerRequirements.vue'
import CustomerQuoteDemand from '@/components/CustomerQuoteDemand.vue'
import CustomerProgress from '@/components/CustomerProgress.vue'
const STATUS = {1:'跟进中',2:'已签约',3:'已流失'}
const ASSIGN = {0:'待分派',1:'待商家确认',2:'已承接',3:'商家已拒绝，等待重新分派'}
const c = ref(null), me = ref({}), error = ref(''), loading = ref(false)
const showingEnabled = ref(false), issuing = ref(false)
const showingQr = ref(''), currentShowingCode = ref('')
let id, refreshTimer, requestSequence = 0, visible = false
onLoad(q => { id = q.id })
onShow(() => {
  visible = true
    v3WorkbenchApi.showingEnabled().then(enabled => { showingEnabled.value = enabled === true }).catch(() => { showingEnabled.value = false })
  load()
  clearInterval(refreshTimer)
  refreshTimer = setInterval(() => load(true), 15000)
})
async function issueShowingCode() {
  if (issuing.value || !c.value?.assignedWarehouseId) return
  issuing.value = true
  try {
    const { showingCode } = await v3WorkbenchApi.issueShowingCode(c.value.id, c.value.assignedWarehouseId)
    const code = qrcode(0, 'M')
    code.addData(showingCode)
    code.make()
    currentShowingCode.value = showingCode
    showingQr.value = code.createDataURL(5, 20)
  } catch (e) {
    uni.showModal({ title: '生成失败', content: e.message, showCancel: false })
  } finally { issuing.value = false }
}
function copyShowingCode() { uni.setClipboardData({ data: currentShowingCode.value }) }
function stopRefresh() { visible = false; requestSequence++; loading.value = false; clearInterval(refreshTimer) }
onHide(stopRefresh)
onUnload(stopRefresh)
async function load(silent = false) {
  if (!id || !visible || loading.value) return
  const sequence = ++requestSequence
  loading.value = true; error.value = ''
  try {
    const result = await Promise.all([bizApi.customer(id), meApi.me()])
    if (visible && sequence === requestSequence) [c.value, me.value] = result
  } catch (e) {
    if (visible && sequence === requestSequence) { if (!silent) c.value = null; error.value = e.message }
  } finally { if (sequence === requestSequence) loading.value = false }
}
const lockText = computed(() => {
  const x = c.value
  if (x.lockStatus === 1 || x.lockStatus === 2) return `锁定，剩余${x.lockDaysLeft}天`
  if (x.lockStatus === 3) return '已成交 · 长期有效'
  return x.lockStatus === 4 ? '已释放' : '未锁定'
})
</script>

<style scoped>
.showing-code { display: flex; flex-direction: column; align-items: center; }
.showing-qr { width: 240rpx; height: 240rpx; }
.cust-hero { padding: 30rpx 28rpx 26rpx; }
.hero-top { display: flex; align-items: center; gap: 20rpx; }
.hero-avatar {
  display: flex; align-items: center; justify-content: center;
  width: 76rpx; height: 76rpx; flex: 0 0 76rpx; border-radius: 22rpx;
  background: rgba(255, 255, 255, 0.16); color: #ffffff;
  font-size: 34rpx; font-weight: 800;
}
.hero-info { flex: 1; min-width: 0; }
.hero-name { font-size: 34rpx; font-weight: 750; color: #ffffff; overflow-wrap: anywhere; }
.hero-sub { margin-top: 6rpx; color: rgba(255, 255, 255, 0.7); font-size: 23rpx; }
.hero-badges { display: flex; flex-wrap: wrap; gap: 10rpx; margin-top: 20rpx; }
.hero-pill {
  padding: 6rpx 16rpx; border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.12); color: rgba(255, 255, 255, 0.92);
  font-size: 21rpx; font-weight: 500;
}
.hero-pill.accent { background: rgba(52, 211, 153, 0.22); color: #a7f3d0; }
.hero-contact {
  display: flex; align-items: center; justify-content: space-between;
  margin-top: 20rpx; padding-top: 18rpx;
  border-top: 1rpx solid rgba(255, 255, 255, 0.12);
  color: rgba(255, 255, 255, 0.85); font-size: 24rpx;
}

.matrix-card { padding: 22rpx 24rpx; }
.matrix-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18rpx 20rpx; }
.matrix-cell { display: flex; flex-direction: column; gap: 6rpx; }
.matrix-val { font-size: 26rpx; font-weight: 600; color: var(--park-ink); overflow-wrap: anywhere; }

.action-row-card { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: 24rpx 26rpx; }
.action-copy { flex: 1; min-width: 0; }
.inline-btn {
  flex-shrink: 0; width: auto; margin: 0; padding: 12rpx 24rpx;
  border-radius: 999rpx; background: var(--park-blue-soft); color: var(--park-blue);
  font-size: 24rpx; font-weight: 600; line-height: 1.4; white-space: nowrap;
}
.bottom-tools { margin: 0 24rpx; }
.error { color: var(--park-red); margin-bottom: 16rpx; }
</style>
