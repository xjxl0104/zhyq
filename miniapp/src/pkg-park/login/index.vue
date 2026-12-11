<template>
  <view class="page-wrap login-page">
    <view class="login-hero">
      <image class="login-icon" src="/static/icons/list-building.png" mode="aspectFit" />
      <view class="login-title">园区服务</view>
      <view class="login-subtitle">物业员工与入驻企业专用。物业员工可直接用 dipark.tech 后台账号密码登录；入驻企业用登记的手机号一键登录。</view>
    </view>

    <view v-if="!choices.length" class="seg-control login-seg">
      <view :class="['seg-item', method === 'password' ? 'active' : '']" @click="method = 'password'; error = ''">账号密码登录</view>
      <view :class="['seg-item', method === 'phone' ? 'active' : '']" @click="method = 'phone'; error = ''">手机号一键登录</view>
    </view>

    <view v-if="!choices.length && method === 'password'" class="card login-card">
      <view class="title">账号密码登录</view>
      <view class="note">使用 dipark.tech 后台的账号和密码。</view>
      <input class="input" v-model="username" :disabled="busy" maxlength="64" placeholder="账号" aria-label="账号" />
      <input class="input" v-model="password" :disabled="busy" password maxlength="64" placeholder="密码" aria-label="密码" @confirm="loginWithPassword" />
      <checkbox-group @change="agreed = $event.detail.value.includes('agree')">
        <view class="agreement">
          <label class="agreement-check"><checkbox value="agree" :checked="agreed" :disabled="busy" color="#3857f5" /><text>我已阅读并同意</text></label>
          <text class="agreement-link" @tap.stop="openPrivacy">《隐私协议》</text>
        </view>
      </checkbox-group>
      <view v-if="error" class="login-error" role="alert">{{ error }}</view>
      <button class="btn" :loading="busy" :disabled="busy || !agreed" @click="loginWithPassword">登录</button>
    </view>

    <view v-else-if="!choices.length" class="card login-card">
      <view class="title">手机号一键登录</view>
      <view class="note">授权微信手机号后，系统会匹配物业后台登记的员工或租户档案。没有档案的手机号无法登录，请先联系物业登记。</view>
      <template v-if="mock">
        <view class="note">开发测试模式</view>
        <input class="input" v-model="testCode" :disabled="busy" placeholder="开发测试标识" aria-label="开发测试标识" />
        <input class="input" v-model="testPhone" type="number" maxlength="11" :disabled="busy" placeholder="手机号（仅开发测试）" aria-label="测试手机号" />
      </template>
      <checkbox-group @change="agreed = $event.detail.value.includes('agree')">
        <view class="agreement">
          <label class="agreement-check"><checkbox value="agree" :checked="agreed" :disabled="busy" color="#3857f5" /><text>我已阅读并同意</text></label>
          <text class="agreement-link" @tap.stop="openPrivacy">《隐私协议》</text>
        </view>
      </checkbox-group>
      <view v-if="error" class="login-error" role="alert">{{ error }}</view>
      <button v-if="mock" class="btn" :loading="busy" :disabled="busy || !agreed" @click="loginWithTestPhone">手机号一键登录</button>
      <button v-else class="btn" open-type="getPhoneNumber" :loading="busy" :disabled="busy || !agreed" @getphonenumber="onPhone">手机号一键登录</button>
    </view>

    <view v-else class="card login-card">
      <view class="title">选择登录身份</view>
      <view class="note">该手机号在园区登记了多个身份，请选择本次使用的身份。</view>
      <view v-for="item in choices" :key="item.token" class="choice" @click="enter(item.token)">
        <text class="choice-label">{{ item.label }}</text>
        <text class="tag">{{ item.kind === 'staff' ? '物业员工' : '入驻企业' }}</text>
      </view>
    </view>

    <button class="identity-link" :disabled="busy" @click="switchIdentity">切换身份</button>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { ref } from 'vue'
import { parkToken } from '@/utils/request'
import { partnerMock as mock } from '@/utils/wechat'
import { getWechatLogin } from '@/utils/wechat'
import { openPrivacy } from '@/utils/agreement'
import { api, switchIdentity } from '../store'

const agreed = ref(false), busy = ref(false), error = ref('')
const testCode = ref(''), testPhone = ref('')
const choices = ref([])
const method = ref('password')
const username = ref(''), password = ref('')

async function loginWithPassword() {
  if (busy.value) return
  error.value = ''
  if (!username.value.trim() || !password.value) { error.value = '请输入账号和密码'; return }
  if (!agreed.value) { error.value = '请先阅读并同意隐私协议'; return }
  busy.value = true
  try {
    const r = await api.post('/auth/password-login', { username: username.value.trim(), password: password.value, agreed: true })
    enter(r.token)
  } catch (e) {
    error.value = e.message || '登录未完成，请重试'
  } finally {
    busy.value = false
  }
}

async function login(phoneAuthorization) {
  if (busy.value) return
  error.value = ''
  if (!agreed.value) { error.value = '请先阅读并同意隐私协议'; return }
  busy.value = true
  try {
    const { code, appId } = await getWechatLogin(mock, testCode.value)
    const result = await api.post('/auth/quick-login', { jsCode: code, appId, agreed: true, ...phoneAuthorization })
    const list = result?.identities || []
    if (!list.length) throw new Error('未找到该手机号的园区档案')
    if (list.length === 1) return enter(list[0].token)
    choices.value = list
  } catch (e) {
    error.value = e.message || '登录未完成，请重试'
  } finally {
    busy.value = false
  }
}

function enter(token) {
  parkToken.set(token)
  uni.reLaunch({ url: '/pkg-park/home/index' })
}

function onPhone(event) {
  const detail = event?.detail || {}
  if (detail.errMsg && !detail.errMsg.endsWith(':ok')) { error.value = '未完成手机号授权，请重新点击登录'; return }
  if (!detail.code) { error.value = '未取得手机号授权，请重新点击登录'; return }
  return login({ phoneCode: detail.code })
}

function loginWithTestPhone() {
  if (!/^1\d{10}$/.test(testPhone.value.trim())) { error.value = '请输入正确的测试手机号'; return }
  return login({ phone: testPhone.value.trim() })
}
</script>

<style scoped>
.login-page { padding: 24rpx 0 56rpx; }
.login-hero { padding: 30rpx 42rpx 12rpx; }
.login-icon { width: 76rpx; height: 76rpx; margin-bottom: 20rpx; display: block; }
.login-title { color: var(--park-ink); font-size: 48rpx; font-weight: 750; }
.login-subtitle { max-width: 600rpx; margin-top: 12rpx; color: #58617d; font-size: 28rpx; line-height: 1.6; }
.login-card { padding: 32rpx; }
.login-seg { margin: 8rpx 24rpx 0; }
.login-card .input { margin-bottom: 18rpx; }
.note { margin: 14rpx 0 24rpx; color: #58617d; font-size: 28rpx; line-height: 1.6; }
.agreement { display: flex; flex-wrap: wrap; align-items: center; margin: 28rpx 0; color: #58617d; font-size: 26rpx; line-height: 1.6; }
.agreement-check { display: flex; align-items: center; gap: 10rpx; }
.agreement-link { padding: 8rpx 0; color: #2e47cc; }
.login-error { margin: 22rpx 0; color: #a3293e; font-size: 28rpx; line-height: 1.6; }
.choice { display: flex; justify-content: space-between; align-items: center; gap: 16rpx; padding: 28rpx 8rpx; border-top: 1rpx solid #eceef3; }
.choice-label { color: var(--park-ink); font-size: 30rpx; font-weight: 600; }
.identity-link { margin-top: 16rpx; padding: 16rpx; color: #58617d; background: transparent; font-size: 28rpx; line-height: 1.5; }
button:focus-visible { outline: 2px solid var(--park-blue); outline-offset: 2px; }
</style>
