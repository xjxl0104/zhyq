<template>
  <view class="page-wrap customers-page">
    <!-- 顶部客户统计与快捷筛选 -->
    <view class="card pipe-header">
      <view class="pipe-top">
        <view>
          <view class="pipe-title">我的客户</view>
          <view class="caption">共 {{ state.total || list.length }} 位客户 · 已签约 {{ signedCount }} 位</view>
        </view>
        <navigator url="/pages/referral/index" open-type="navigate" hover-class="none">
          <view class="add-pill pressable">＋ 推荐客户</view>
        </navigator>
      </view>
      <view class="filter-strip">
        <view
          v-for="tab in filterTabs"
          :key="tab.key"
          :class="['filter-chip', { active: activeFilter === tab.key }]"
          @click="activeFilter = tab.key"
        >
          {{ tab.label }}
        </view>
      </view>
    </view>

    <view v-if="state.error" class="card">
      <view class="muted">{{ state.error }}</view>
      <button class="btn secondary" :disabled="state.loading" @click="pager.retry()">重新加载</button>
    </view>
    <view v-if="state.loading && !list.length" class="card list-empty">正在读取客户列表…</view>
    <view class="card list-empty" v-if="!filteredList.length && state.loaded && !state.error">
      {{ list.length ? '当前筛选条件下暂无客户' : '还没有推荐客户，点击上方「推荐客户」添加第一位' }}
    </view>

    <!-- 客户卡片列表 -->
    <view
      class="card customer-card pressable"
      v-for="c in filteredList"
      :key="c.id"
      @click="navigateTo('/pages/customer-detail/index?id=' + c.id)"
    >
      <view class="cust-top">
        <view class="cust-avatar">{{ (c.name || '客').slice(0, 1) }}</view>
        <view class="cust-main">
          <view class="cust-name-row">
            <text class="cust-name">{{ c.name }}</text>
            <text v-if="c.grade" class="grade-badge">{{ c.grade }}级</text>
          </view>
          <view class="caption">{{ c.contact || '待补联系人' }} {{ c.phone || '' }}</view>
        </view>
        <text class="tag" :class="lockClass(c)">{{ lockText(c) }}</text>
      </view>
      <view v-if="slaPill(c)" class="sla-strip">
        <text :class="['sla-pill', slaPill(c).urgent ? 'sla-pill--danger' : 'sla-pill--warn']">
          {{ slaPill(c).label }}
        </text>
      </view>
      <view class="cust-foot">
        <text :class="['stage-pill', c.status === 2 ? 'ok' : c.status === 3 ? 'danger' : 'blue']">
          {{ STATUS[c.status] || '跟进中' }}
        </text>
        <text class="detail-hint">查看进度与档案 ›</text>
      </view>
    </view>

    <view v-if="list.length" class="list-footer">
      <button v-if="list.length < state.total" class="btn ghost load-btn" :loading="state.loading" :disabled="state.loading" @click="pager.load(false)">
        加载更多（{{ list.length }}/{{ state.total }}）
      </button>
      <view v-else class="caption">共 {{ state.total }} 位客户，已全部显示</view>
    </view>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { ref, reactive, computed, onUnmounted } from 'vue'
import { onShow, onHide, onReachBottom } from '@dcloudio/uni-app'
import { bizApi } from '@/api'
import { navigateTo } from '@/utils/nav.mjs'
import { createPager } from '@/utils/pagination.mjs'

const STATUS = { 1: '跟进中', 2: '已签约', 3: '已流失' }
const filterTabs = [
  { key: 'all', label: '全部' },
  { key: 'follow', label: '跟进中' },
  { key: 'signed', label: '已签约' },
  { key: 'locked', label: '有效锁定' },
]
const activeFilter = ref('all')
const state = reactive({})
const pager = createPager(bizApi.customers, state)
const list = computed(() => state.records)
const signedCount = computed(() => list.value.filter(c => Number(c.status) === 2).length)
const filteredList = computed(() => {
  if (activeFilter.value === 'follow') return list.value.filter(c => Number(c.status) === 1)
  if (activeFilter.value === 'signed') return list.value.filter(c => Number(c.status) === 2)
  if (activeFilter.value === 'locked') return list.value.filter(c => [1, 2, 3].includes(Number(c.lockStatus)))
  return list.value
})
const lockText = (c) => !c.lockStatus ? '未锁定' : [1, 2].includes(c.lockStatus) ? `剩 ${c.lockDaysLeft} 天` : c.lockStatus === 3 ? '长期有效' : '已释放'
const lockClass = (c) => c.lockStatus === 2 || c.lockStatus === 3 ? 'ok' : c.lockStatus === 1 ? 'warn' : 'neutral'
const slaNowTs = ref(Date.now())
let slaTimer = null
function slaPill(c) {
  const raw = c?.slaDeadlineAt || c?.firstRespDeadline
  if (!raw || c?.firstTouchedAt || Number(c?.status) === 2) return null
  const deadline = new Date(String(raw).replace(' ', 'T')).getTime()
  if (!Number.isFinite(deadline)) return null
  const diffMin = Math.ceil((deadline - slaNowTs.value) / 60000)
  if (diffMin <= 0) {
    return { urgent: true, label: `30分钟首响已超时 ${Math.abs(diffMin)} 分 · SYSTEM_LEAD` }
  }
  return { urgent: diffMin <= 10, label: `30分钟首响倒计时 ${diffMin} 分 · SYSTEM_LEAD` }
}
function stopSlaTimer() {
  if (slaTimer) { clearInterval(slaTimer); slaTimer = null }
}

onShow(() => {
  stopSlaTimer()
  slaNowTs.value = Date.now()
  slaTimer = setInterval(() => { slaNowTs.value = Date.now() }, 30000)
  pager.refresh()
})
onHide(stopSlaTimer)
onReachBottom(() => pager.load(false))
onUnmounted(() => { stopSlaTimer(); pager.invalidate() })
</script>

<style scoped>
.customers-page { padding-bottom: 48rpx; }
.pipe-header { padding: 24rpx 26rpx 22rpx; margin-top: 8rpx; }
.pipe-top { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.pipe-title { font-size: 34rpx; font-weight: 750; color: var(--park-ink); }
.add-pill {
  padding: 12rpx 24rpx; border-radius: 999rpx;
  background: var(--park-blue); color: #ffffff;
  font-size: 24rpx; font-weight: 600;
  box-shadow: 0 6rpx 16rpx rgba(31, 63, 209, 0.2);
}
.filter-strip { display: flex; gap: 10rpx; margin-top: 20rpx; flex-wrap: wrap; }
.filter-chip {
  padding: 10rpx 22rpx; border-radius: 999rpx;
  background: #f1f5f9; color: var(--park-muted);
  font-size: 23rpx; font-weight: 500;
}
.filter-chip.active {
  background: var(--park-ink); color: #ffffff; font-weight: 600;
}

.customer-card { padding: 24rpx; margin-top: 14rpx; margin-bottom: 14rpx; }
.cust-top { display: flex; align-items: center; gap: 18rpx; }
.cust-avatar {
  display: flex; align-items: center; justify-content: center;
  width: 68rpx; height: 68rpx; flex: 0 0 68rpx; border-radius: 20rpx;
  background: #eff6ff; color: var(--park-blue);
  font-size: 30rpx; font-weight: 750;
}
.cust-main { flex: 1; min-width: 0; }
.cust-name-row { display: flex; align-items: center; gap: 10rpx; }
.cust-name {
  font-size: 30rpx; font-weight: 700; color: var(--park-ink);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.grade-badge {
  flex-shrink: 0; padding: 2rpx 10rpx; border-radius: 8rpx;
  background: #f1f5f9; color: var(--park-text-2); font-size: 20rpx; font-weight: 600;
}
.sla-strip { margin-top: 12rpx; }
.sla-pill {
  display: inline-block; padding: 6rpx 16rpx; border-radius: 999rpx;
  font-size: 21rpx; font-weight: 650;
}
.sla-pill--warn { background: #fef3c7; color: #92400e; }
.sla-pill--danger { background: #fee2e2; color: #b91c1c; }
.cust-foot {
  display: flex; align-items: center; justify-content: space-between;
  margin-top: 18rpx; padding-top: 16rpx;
  border-top: 1rpx solid var(--park-line);
}
.stage-pill { font-size: 22rpx; font-weight: 600; }
.stage-pill.blue { color: var(--park-blue); }
.stage-pill.ok { color: var(--park-green); }
.stage-pill.danger { color: var(--park-red); }
.detail-hint { font-size: 22rpx; color: var(--park-subtle); }

.list-footer { margin: 20rpx 24rpx 0; text-align: center; }
.load-btn { margin-top: 0; }
</style>
