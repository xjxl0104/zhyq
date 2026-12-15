<template>
  <view class="page-wrap me-page">
    <view v-if="error" class="card"><text class="error">{{ error }}</text><button class="btn secondary" @click="load">重新加载</button></view>
    <view v-if="loading && !me" class="card list-empty">正在读取个人资料…</view>

    <template v-if="me">
      <!-- 顶部精致个人名片卡 -->
      <view class="card hero-card me-hero">
        <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
        <view class="me-top" @click="go('/pages/profile/index')">
          <view class="me-avatar">{{ (me.name || '伙').slice(0, 1) }}</view>
          <view class="me-info">
            <view class="me-name-row">
              <text class="me-name">{{ me.name || '招商专员' }}</text>
              <text class="me-pos">{{ me.positionName || POS[me.positionCode] || me.positionCode || 'P1' }}</text>
            </view>
            <view class="me-phone">{{ me.phone || '联系电话待补充 · 点击完善' }}</view>
          </view>
          <text class="me-edit">资料 ›</text>
        </view>
        <view class="invite-strip">
          <view>
            <view class="invite-k">我的邀请码</view>
            <view class="invite-v tabular">{{ me.inviteCode || '—' }}</view>
          </view>
          <view class="invite-actions">
            <button class="invite-btn" @click="copy(me.inviteCode)">复制</button>
            <button class="invite-btn light" @click="go('/pages/invite/index')">海报 ›</button>
          </view>
        </view>
      </view>

      <!-- 历史账号补绑邀请码 -->
      <view v-if="!me.hasParent && me.inviteDeadline" class="card bind-card">
        <view class="title">补填上级邀请码</view>
        <view class="caption" style="margin-top:8rpx">历史账号可在 {{ me.inviteDeadline.slice(0, 10) }} 前补填一次邀请码。</view>
        <view class="bind-row">
          <input class="input bind-input" v-model="invite" maxlength="8" placeholder="输入上级邀请码" aria-label="上级邀请码" />
          <button class="bind-btn" :disabled="busy" @click="bindInvite">绑定</button>
        </view>
      </view>

      <!-- 收款资料：默认折叠摘要 -->
      <view class="card payout-card">
        <view class="payout-head" @click="showAccount = !showAccount">
          <view class="payout-ico-wrap">
            <image class="payout-ico" src="/static/icons/list-card.png" mode="aspectFit" />
          </view>
          <view class="payout-left">
            <view class="title">收款资料</view>
            <view class="caption" v-if="account.submitted">
              {{ account.realName }} · {{ TYPES[account.accountType - 1] }} 尾号 {{ account.accountTail }}
            </view>
            <view class="caption" v-else>审核通过后即可申请结算支取</view>
          </view>
          <view class="payout-right">
            <text :class="['tag', account.reviewStatus === 1 ? 'ok' : account.reviewStatus === 2 ? 'danger' : 'warn']">{{ accountLabel }}</text>
            <text class="payout-toggle">{{ showAccount ? '收起 ▴' : (account.submitted ? '修改 ▾' : '去填写 ▾') }}</text>
          </view>
        </view>
        <view v-if="account.reviewReason" class="review-note">审核说明：{{ account.reviewReason }}</view>

        <view v-if="showAccount" class="payout-form">
          <view class="form-note">提交后由园区人工审核，修改资料需重新审核。</view>
          <input class="input" v-model="acc.realName" maxlength="80" placeholder="收款人真实姓名" aria-label="真实姓名" />
          <input class="input" v-model="acc.idNo" maxlength="18" placeholder="身份证号（加密存储）" aria-label="身份证号" />
          <picker :range="TYPES" :value="acc.accountType - 1" @change="acc.accountType = Number($event.detail.value) + 1">
            <view class="input">收款方式：{{ TYPES[acc.accountType - 1] }}</view>
          </picker>
          <input class="input" v-model="acc.accountNo" maxlength="100" placeholder="收款账号（加密存储）" aria-label="收款账号" />
          <input v-if="acc.accountType === 2" class="input" v-model="acc.bankName" maxlength="120" placeholder="开户行" aria-label="开户行" />
          <view v-if="formError" class="error">{{ formError }}</view>
          <view class="form-actions">
            <button class="btn" :loading="busy" :disabled="busy" @click="saveAccount">提交审核</button>
            <button class="btn ghost" :disabled="busy" @click="showAccount = false">取消</button>
          </view>
        </view>
      </view>

      <!-- 分组菜单 1：业务与管理（无框线性矢量图标） -->
      <view class="section-head"><text class="section-title">业务与管理</text></view>
      <view class="card menu-card">
        <button v-if="approvalAccess.canApproveWithdrawals === true" class="menu-row" @click="go('/pages/withdrawal-approvals/index')">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/list-check.png" mode="aspectFit" />
            <text class="menu-name">结算支取审批</text>
          </view>
          <text class="menu-sub">{{ approvalAccess.approverName || '审批待办' }} ›</text>
        </button>
        <button v-if="me.superAdmin" class="menu-row" @click="go('/pages/admin-accounts/index')">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/list-settings.png" mode="aspectFit" />
            <text class="menu-name">账号管理</text>
          </view>
          <text class="menu-sub">超级管理员 ›</text>
        </button>
        <button class="menu-row" @click="go(shipmentEntry.url)">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/list-chart.png" mode="aspectFit" />
            <text class="menu-name">{{ shipmentEntry.title }}</text>
          </view>
          <text class="menu-sub">{{ shipmentEntry.description }} ›</text>
        </button>
        <button class="menu-row" @click="go('/pages/team/index')">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/list-users.png" mode="aspectFit" />
            <text class="menu-name">我的团队</text>
          </view>
          <text class="menu-sub">成员管理 ›</text>
        </button>
        <button class="menu-row" @click="go('/pages/position/index')">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/list-award.png" mode="aspectFit" />
            <text class="menu-name">我的称号</text>
          </view>
          <text class="menu-sub">{{ me.positionCode || '查看' }} ›</text>
        </button>
        <button v-if="Number(me.status) === 1" class="menu-row" @click="go('/pages/allocation/index')">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/list-pie.png" mode="aspectFit" />
            <text class="menu-name">客户分佣</text>
          </view>
          <text class="menu-sub">{{ me.positionCode === 'P4' ? '分佣管理' : '我的每单金额' }} ›</text>
        </button>
      </view>

      <!-- 分组菜单 2：账户与设置 -->
      <view class="section-head"><text class="section-title">账户与设置</text></view>
      <view class="card menu-card">
        <button class="menu-row" @click="go('/pages/profile/index')">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/list-user.png" mode="aspectFit" />
            <text class="menu-name">个人信息</text>
          </view>
          <text class="menu-sub">{{ me.phone ? '查看 / 修改' : '去补充' }} ›</text>
        </button>
        <button class="menu-row" @click="go('/pages/account-security/index?role=mp')">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/list-lock.png" mode="aspectFit" />
            <text class="menu-name">账号与密码</text>
          </view>
          <text class="menu-sub">设置密码登录 ›</text>
        </button>
        <button class="menu-row" @click="go('/pages/notices/index')">
          <view class="menu-left">
            <image class="menu-ico" src="/static/icons/bell-slate.png" mode="aspectFit" />
            <text class="menu-name">消息通知</text>
          </view>
          <text class="menu-sub">›</text>
        </button>
      </view>

      <view class="logout-wrap">
        <button class="logout-btn" @click="logout">切换身份 / 退出登录</button>
      </view>
    </template>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { ref, reactive, computed } from 'vue'
import { onShow, onHide, onUnload } from '@dcloudio/uni-app'
import { authApi, meApi, withdrawalApprovalApi } from '@/api'
import { token } from '@/utils/request'
import { shipmentNavigation } from '@/utils/shipments.mjs'
const POS = { P0:'驻仓客户经理', P1:'招商专员', P2:'高级招商主管', P3:'资深招商经理', P4:'招商事业部总监' }
const TYPES = ['微信', '银行卡', '支付宝']
const me = ref(null), account = ref({}), loading = ref(false), busy = ref(false), error = ref(''), formError = ref(''), invite = ref(''), showAccount = ref(false)
const shipmentEntry = computed(() => shipmentNavigation(me.value))
const approvalAccess = ref({})
let approvalRequest = 0
async function loadApprovalAccess() {
  const request = ++approvalRequest
  approvalAccess.value = {}
  try {
    const result = await withdrawalApprovalApi.capability()
    if (request === approvalRequest) approvalAccess.value = result || {}
  } catch (_) { /* Approval entry stays hidden unless the server grants access. */ }
}
function clearApprovalAccess() { approvalRequest++; approvalAccess.value = {} }
const acc = reactive({ realName:'', idNo:'', accountType:2, accountNo:'', bankName:'' })
const accountLabel = computed(() => !account.value.submitted ? '未提交' : ({0:'待审核',1:'已通过',2:'已退回'}[account.value.reviewStatus] || '待审核'))
async function load() {
  loading.value = true; error.value = ''
  try { [me.value, account.value] = await Promise.all([meApi.me(), meApi.accountStatus()]) }
  catch (e) { error.value = e.message }
  finally { loading.value = false }
}
onShow(load)
onShow(loadApprovalAccess)
onHide(clearApprovalAccess)
onUnload(clearApprovalAccess)
const copy = data => uni.setClipboardData({ data })
const go = url => uni.navigateTo({ url })
async function bindInvite() {
  if (busy.value) return
  busy.value = true
  try { await authApi.bindInvite(invite.value.trim()); uni.showToast({title:'已绑定'}); await load() }
  catch (e) { error.value = e.message } finally { busy.value = false }
}
async function saveAccount() {
  if (busy.value) return
  formError.value = ''
  if (!acc.realName.trim() || !acc.idNo.trim() || !acc.accountNo.trim()) { formError.value = '请填写姓名、身份证号和收款账号'; return }
  busy.value = true
  try {
    await meApi.account(acc); uni.showToast({ title:'已提交审核' }); showAccount.value = false
    acc.idNo = ''; acc.accountNo = ''; await load()
  } catch (e) { formError.value = e.message } finally { busy.value = false }
}
function logout() { token.clear(); uni.reLaunch({url:'/pages/entry/index?select=1'}) }
</script>

<style scoped>
.me-hero { padding: 30rpx 28rpx 26rpx; }
.me-top { display: flex; align-items: center; gap: 20rpx; }
.me-avatar {
  display: flex; align-items: center; justify-content: center;
  width: 84rpx; height: 84rpx; flex: 0 0 84rpx; border-radius: 50%;
  background: rgba(255, 255, 255, 0.16); border: 1rpx solid rgba(255, 255, 255, 0.22);
  color: #ffffff; font-size: 34rpx; font-weight: 700;
}
.me-info { flex: 1; min-width: 0; }
.me-name-row { display: flex; align-items: center; gap: 12rpx; flex-wrap: wrap; }
.me-name { font-size: 34rpx; font-weight: 750; color: #ffffff; }
.me-pos {
  padding: 4rpx 14rpx; border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.16); color: #b5eee3;
  font-size: 20rpx; font-weight: 600;
}
.me-phone { margin-top: 8rpx; color: rgba(255, 255, 255, 0.72); font-size: 23rpx; }
.me-edit { color: rgba(255, 255, 255, 0.78); font-size: 23rpx; flex-shrink: 0; }

.invite-strip {
  display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
  margin-top: 24rpx; padding: 18rpx 22rpx;
  border-radius: 18rpx; background: rgba(255, 255, 255, 0.1);
  border: 1rpx solid rgba(255, 255, 255, 0.14);
}
.invite-k { color: rgba(255, 255, 255, 0.68); font-size: 20rpx; }
.invite-v { margin-top: 4rpx; color: #ffffff; font-size: 30rpx; font-weight: 750; letter-spacing: 2rpx; }
.invite-actions { display: flex; gap: 10rpx; }
.invite-btn {
  margin: 0; padding: 0 22rpx; width: auto; height: 56rpx; line-height: 56rpx;
  border-radius: 999rpx; background: #ffffff; color: #0f172a;
  font-size: 22rpx; font-weight: 700; white-space: nowrap; flex-shrink: 0;
}
.invite-btn.light { background: rgba(255, 255, 255, 0.18); color: #ffffff; }

.bind-card { padding: 24rpx; }
.bind-row { display: flex; gap: 12rpx; margin-top: 16rpx; }
.bind-input { flex: 1; margin: 0; min-height: 76rpx; line-height: 76rpx; }
.bind-btn {
  flex-shrink: 0; margin: 0; width: auto; padding: 0 28rpx; height: 76rpx; line-height: 76rpx;
  border-radius: 16rpx; background: var(--park-blue); color: #ffffff; font-size: 25rpx; font-weight: 600; white-space: nowrap;
}

.payout-card { padding: 24rpx 26rpx; }
.payout-head { display: flex; align-items: center; gap: 18rpx; }
.payout-ico-wrap {
  display: flex; align-items: center; justify-content: center;
  width: 72rpx; height: 72rpx; flex: 0 0 72rpx; border-radius: 16rpx;
  background: var(--ico-tile);
}
.payout-ico { width: 40rpx; height: 40rpx; display: block; }
.payout-left { flex: 1; min-width: 0; }
.payout-right { display: flex; flex-direction: column; align-items: flex-end; gap: 8rpx; flex-shrink: 0; }
.payout-toggle { color: var(--park-blue); font-size: 22rpx; font-weight: 600; }
.review-note {
  margin-top: 16rpx; padding: 14rpx 18rpx; border-radius: 12rpx;
  background: var(--park-red-soft); color: var(--park-red); font-size: 23rpx; line-height: 1.5;
}
.payout-form { margin-top: 20rpx; padding-top: 20rpx; border-top: 1rpx solid var(--park-line); }
.form-actions { margin-top: 8rpx; }

.menu-card { padding: 6rpx 26rpx; margin-top: 8rpx; }
.menu-row {
  display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
  width: 100%; margin: 0;
  background: transparent; padding: 26rpx 0; text-align: left;
  font-size: 28rpx; line-height: 1.4;
  border-bottom: 1rpx solid var(--park-line); border-radius: 0;
}
.menu-row:last-child { border-bottom: 0; }
.menu-left { display: flex; align-items: center; gap: 18rpx; min-width: 0; }
.menu-ico { width: 36rpx; height: 36rpx; flex: 0 0 36rpx; display: block; }
.menu-name { color: var(--park-ink); font-weight: 500; }
.menu-sub { color: var(--park-muted); font-size: 24rpx; white-space: nowrap; }

.logout-wrap { margin: 28rpx 24rpx 0; }
.logout-btn {
  width: 100%;
  height: 84rpx; line-height: 84rpx; border-radius: 18rpx;
  background: var(--glass-bg-strong); border: 1rpx solid var(--glass-border);
  -webkit-backdrop-filter: var(--glass-blur); backdrop-filter: var(--glass-blur);
  color: var(--park-muted); font-size: 26rpx; font-weight: 600;
}
.error { color: var(--park-red); line-height: 1.6; margin: 14rpx 0; }
</style>
