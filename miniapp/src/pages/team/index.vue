<template>
  <view class="page-wrap team-page">
    <view v-if="error" class="card"><view class="error-text" role="alert">{{ error }}</view><button class="btn secondary" :disabled="loading || !!savingMemberId" @click="load">重新加载</button></view>
    <view v-if="loading && !loaded" class="card muted">正在读取团队成员…</view>
    <view v-if="loaded" class="card">
      <view class="row team-heading"><text class="title">{{ canManage ? '邀请体系成员' : '直属成员' }} {{ list.length }} 人</text>
        <button class="text-button" @click="navigateTo('/pages/allocation/index')">客户分佣 ›</button></view>
      <view v-if="canManage" class="team-note">显示邀请体系内的正常成员。您可以设置 P1–P3 称号，金额仍按客户单独配置。P4 称号由后台管理。</view>
      <view v-if="!list.length" class="team-note">还没有可显示的成员。朋友通过您的邀请码注册后会加入团队。</view>
      <view class="row member-row" v-for="member in list" :key="member.id">
        <view class="member-info"><view class="member-name">{{ member.name || '未命名伙伴' }}<text class="tag" :class="member.loginable === false ? 'warn' : 'ok'"> {{ member.loginable === false ? '不可登录' : '可登录' }}</text></view><view class="team-note">{{ member.positionCode }} · {{ member.positionName || positionName(member.positionCode) }}<text v-if="member.joinTime"> · {{ member.joinTime.slice(0, 10) }}</text></view><view v-if="member.loginable === false && String(member.id) !== String(me.id)" class="team-note"><text class="position-action" @click="setPhone(member)">补录手机号后才能登录 ›</text></view></view>
        <picker v-if="canManage && member.positionCode !== 'P4' && String(member.id) !== String(me.id)" :range="positionOptions" :value="positionIndex(member.positionCode)" :disabled="loading || !!savingMemberId || !positions.length" @change="event => changePosition(member, event)">
          <view class="position-action" :class="{ 'is-disabled': loading || !!savingMemberId }">{{ String(savingMemberId) === String(member.id) ? '保存中…' : '设置称号 ›' }}</view>
        </picker>
        <text v-else-if="member.positionCode === 'P4'" class="team-note">P4 · 后台管理</text>
        <text v-else class="tag" :class="member.status === 1 ? 'ok' : 'warn'">{{ member.status === 1 ? '正常' : '冻结' }}</text>
      </view>
      <view v-if="savedMessage" class="success-text" role="status">{{ savedMessage }}</view>
    </view>
    <button v-if="['P2', 'P3', 'P4'].includes(me.positionCode) && Number(me.status) === 1" class="btn secondary" @click="navigateTo('/pages/shipments/index?scope=team')">查看团队发货量</button>
    <button class="btn" @click="navigateTo('/pages/team-add/index')">新增团队成员</button>
    <button class="btn secondary" @click="switchTab('/pages/me/index')">查看我的邀请码</button>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { meApi, pricingApi } from '@/api'
import { navigateTo, switchTab } from '@/utils/nav.mjs'
const POS = { P0: '驻仓客户经理', P1: '招商专员', P2: '高级招商主管', P3: '资深招商经理', P4: '招商事业部总监' }
const CODES = ['P1', 'P2', 'P3']
const positions = ref([])
const positionOptions = computed(() => positions.value.map(({ code, name }) => `${code} · ${name}`))
const list = ref([]), me = ref({}), loading = ref(false), loaded = ref(false)
const savingMemberId = ref(''), error = ref(''), savedMessage = ref('')
const canManage = computed(() => me.value.positionCode === 'P4' && Number(me.value.status) === 1)
const positionName = code => positions.value.find(position => position.code === code)?.name || POS[code] || code
const positionIndex = code => Math.max(0, positions.value.findIndex(position => position.code === code))

onShow(load)
async function load() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    me.value = await meApi.me()
    if (canManage.value) {
      const [members, options] = await Promise.all([pricingApi.team(), pricingApi.positions()])
      list.value = members
      positions.value = options.filter(position => CODES.includes(position.code))
    } else {
      list.value = await meApi.team()
      positions.value = []
    }
    loaded.value = true
  } catch (failure) {
    error.value = failure.message || '团队读取失败，请重新加载'
  } finally {
    loading.value = false
  }
}
async function setPhone(member) {
  if (loading.value || savingMemberId.value) return
  const input = await new Promise(resolve => uni.showModal({
    title: `${member.name || '成员'}的手机号`, editable: true, placeholderText: '请输入 11 位手机号',
    confirmText: '保存', cancelText: '取消', success: result => resolve(result.confirm ? String(result.content || '').trim() : null), fail: () => resolve(null)
  }))
  if (input === null) return
  if (!/^1\d{10}$/.test(input)) { error.value = '请输入 11 位手机号'; return }
  savingMemberId.value = member.id
  error.value = ''
  savedMessage.value = ''
  try {
    await meApi.setMemberPhone(member.id, input)
    await load()
    savedMessage.value = `${member.name || '成员'}已补录手机号，该手机号微信登录后即可使用`
  } catch (failure) {
    error.value = failure.message || '手机号保存失败，请重试'
  } finally {
    savingMemberId.value = ''
  }
}
async function changePosition(member, event) {
  if (!canManage.value || member.positionCode === 'P4' || loading.value || savingMemberId.value || String(member.id) === String(me.value.id)) return
  const code = positions.value[Number(event.detail.value)]?.code
  if (!CODES.includes(code) || code === member.positionCode) return
  const authorityNotice = '称号调整不会自动套用任何固定绩效金额。'
  const confirmed = await new Promise(resolve => uni.showModal({
    title: '确认设置成员称号', content: `将 ${member.name || '该成员'} 设置为 ${code} · ${positionName(code)}？${authorityNotice}`,
    confirmText: '确认设置', cancelText: '取消', success: result => resolve(result.confirm), fail: () => resolve(false)
  }))
  if (!confirmed || !canManage.value || savingMemberId.value) return
  savingMemberId.value = member.id
  error.value = ''
  savedMessage.value = ''
  try {
    await pricingApi.setPosition(member.id, code)
    member.positionCode = code
    member.positionName = positionName(code)
    await load()
    savedMessage.value = `${member.name || '成员'}的称号已设置为 ${code}`
    uni.showToast({ title: '称号已更新', icon: 'success' })
  } catch (failure) {
    error.value = failure.message || '称号保存失败，请重试'
  } finally {
    savingMemberId.value = ''
  }
}
</script>

<style scoped>
.team-heading { flex-wrap: wrap; gap: 12rpx; padding-top: 0; }
.team-heading .title { font-size: 30rpx; }
.team-note { margin-top: 10rpx; color: #56627d; font-size: 24rpx; line-height: 1.6; }
.member-row { align-items: flex-start; gap: 18rpx; }
.member-info { min-width: 0; flex: 1; }
.member-name { font-size: 28rpx; font-weight: 600; word-break: break-all; }
.text-button { margin: 0; padding: 8rpx 0; background: transparent; color: var(--park-blue); font-size: 24rpx; line-height: 48rpx; }
.position-action { padding: 12rpx 0 12rpx 12rpx; color: var(--park-blue); font-size: 24rpx; line-height: 1.5; white-space: nowrap; }
.is-disabled { color: #66718b; opacity: .65; }
.error-text { color: #a93145; line-height: 1.6; }
.success-text { margin-top: 20rpx; color: #116b56; font-size: 25rpx; line-height: 1.6; }
</style>
