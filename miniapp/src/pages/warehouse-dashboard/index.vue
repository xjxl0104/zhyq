<template>
  <view class="page-wrap">
    <view class="wh-topbar"><button class="switch-role pressable" @click="switchRole">切换身份 ›</button></view>
    <WarehouseDashboard :profile="profile" :stats="stats" :loading="loading" :error="error" @open="go" @refresh="load" />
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

async function load() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  const results = await Promise.allSettled([warehouseApi.dashboard(), warehouseApi.me()])
  if (results[0].status === 'fulfilled') Object.assign(stats, results[0].value)
  profile.value = results[1].status === 'fulfilled' ? results[1].value : null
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
