<template>
  <view class="page-wrap">
    <view class="wh-topbar"><button class="switch-role pressable" @click="switchRole">切换身份 ›</button></view>
    <WarehouseDashboard :profile="profile" :stats="stats" :loading="loading" :error="error" @open="go" @refresh="load" />
    <view v-if="showingEnabled" class="card notice-strip">
      <text>客户带看核销</text>
      <button size="mini" :disabled="confirmingShowing" @click="scanShowing">扫码</button>
      <button size="mini" :disabled="confirmingShowing" @click="enterShowing">输入带看码</button>
    </view>
    <view v-if="expansionEnabled && expansionCustomers.length" class="card">
      <view>分仓承接客户</view>
      <view v-for="item in expansionCustomers" :key="item.expansionId" class="wh-note">
        <view>{{ item.customerName }} · {{ item.contractNo }}</view>
        <view v-if="item.contact || item.phone">{{ item.contact }} {{ item.phone }}</view>
      </view>
    </view>
    <view v-if="expansionEnabled && profile?.isOwner" class="card notice-strip">
      <view>折价分仓审批</view>
      <view v-if="expansionError" class="wh-error">{{ expansionError }}</view>
      <view v-else-if="!pendingExpansions.length" class="wh-note">暂无待审批分仓</view>
      <view v-for="item in pendingExpansions" :key="item.id" class="wh-note">
        <view>合同编号 {{ item.contractId }} · 成交价 {{ item.dealPrice }} 元/票</view>
        <view>标准价 {{ item.stdPriceSnapshot }} 元/票 · 备案底价 {{ item.whCostFloor }} 元/票</view>
        <button size="mini" :disabled="decidingExpansion" @click="decideExpansion(item.id, true)">批准</button>
        <button size="mini" :disabled="decidingExpansion" @click="decideExpansion(item.id, false)">拒绝</button>
      </view>
      <button size="mini" :disabled="decidingExpansion" @click="loadExpansions">刷新</button>
    </view>

    <button class="wh-secondary sign-out" @click="logout">退出登录</button>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { warehouseApi } from '@/api/warehouse'
import { warehouseToken } from '@/utils/request'
import WarehouseDashboard from '@/components/WarehouseDashboard.vue'

const stats = reactive({})
const profile = ref(null)
const loading = ref(false)
const error = ref('')
const expansionEnabled = ref(false), pendingExpansions = ref([]), expansionError = ref(''), decidingExpansion = ref(false)
const expansionCustomers = ref([])
async function loadExpansions() {
  try {
    expansionEnabled.value = Boolean(profile.value) && (await warehouseApi.expansionEnabled()) === true
    expansionCustomers.value = expansionEnabled.value ? await warehouseApi.expansionCustomers() : []
    pendingExpansions.value = expansionEnabled.value && profile.value?.isOwner ? await warehouseApi.pendingExpansions() : []
    expansionError.value = ''
  } catch (e) { expansionCustomers.value = []; pendingExpansions.value = []; expansionError.value = e.message }
}
function decideExpansion(id, approved) {
  if (decidingExpansion.value) return
  uni.showModal({ title: approved ? '批准分仓' : '拒绝分仓', content: '确认后将记录仓主审批结果。',
    success: async result => {
      if (!result.confirm || decidingExpansion.value) return
      decidingExpansion.value = true
      try { await warehouseApi.decideExpansion(id, approved); await loadExpansions() }
      catch (e) { expansionError.value = e.message }
      finally { decidingExpansion.value = false }
    } })
}

const showingEnabled = ref(false), confirmingShowing = ref(false)
onShow(async () => {
  try { showingEnabled.value = (await warehouseApi.showingEnabled()) === true } catch { showingEnabled.value = false }
})
function scanShowing() {
  uni.scanCode({ onlyFromCamera: true, success: result => confirmShowing(result.result) })
}
function enterShowing() {
  uni.showModal({ title: '输入带看码', editable: true, placeholderText: '粘贴客户带看码',
    success: result => { if (result.confirm) confirmShowing(result.content) } })
}
async function confirmShowing(code) {
  if (confirmingShowing.value || !code?.trim()) return
  confirmingShowing.value = true
  try {
    const result = await warehouseApi.confirmShowing(code.trim())
    uni.showModal({ title: '核销成功', content: '保护至 ' + String(result.protectUntil).slice(0, 10), showCancel: false })
  } catch (e) {
    uni.showModal({ title: '核销失败', content: e.message, showCancel: false })
  } finally { confirmingShowing.value = false }
}

async function load() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  const results = await Promise.allSettled([warehouseApi.dashboard(), warehouseApi.me()])
  if (results[0].status === 'fulfilled') Object.assign(stats, results[0].value)
  profile.value = results[1].status === 'fulfilled' ? results[1].value : null
  void loadExpansions()
  const failed = results.find(result => result.status === 'rejected')
  if (failed) error.value = failed.reason?.message || '工作台信息读取失败，请重试'
  loading.value = false
}

function go(page) {
  uni.navigateTo({ url: '/pages/' + page + '/index' + (page === 'account-security' ? '?role=wh' : '') })
}

// 看板由 reLaunch 打开，左上角只有微信的「首页」按钮；它会回到入口页，
// 入口页见到云仓登录态又跳回看板，形成死循环。隐藏该按钮，改用显式的「切换身份」。
function hideHomeButton() {
  try { uni.hideHomeButton?.() } catch (e) { /* 低版本基础库不支持时忽略 */ }
}

// 只回到身份选择页，不清除云仓登录态；再点「云仓商家」可直接回到看板
function switchRole() {
  uni.reLaunch({ url: '/pages/entry/index?select=1' })
}

function logout() {
  warehouseToken.clear()
  uni.reLaunch({ url: '/pages/entry/index?select=1' })
}

onShow(() => { hideHomeButton(); load() })
</script>

<style scoped>
@import '../../styles/warehouse.css';
.sign-out { margin:32rpx 24rpx; }
.wh-topbar { display:flex; justify-content:flex-end; padding:0 24rpx 12rpx; }
.switch-role { margin:0; padding:10rpx 24rpx; font-size:24rpx; line-height:1.4; color:var(--park-blue); background:var(--glass-bg-strong); border:1rpx solid var(--glass-border); border-radius:999rpx; }
.switch-role::after { border:none; }
</style>
