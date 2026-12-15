<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <text class="top-title">我的工单</text>
        <text class="pos-pill">{{ mineOnly ? '派给我的' : '园区进行中' }}</text>
      </view>
    </view>

    <view class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">手上工单 · 单</view>
          <view class="hero-number">{{ loaded ? mine.length : '—' }}</view>
        </view>
        <view v-if="firstAccept" class="hero-pill pressable" @click="act(firstAccept, 'accept')">接最急一单 ›</view>
      </view>
      <!-- 三段式：待接单 / 处理中 / 已到场 -->
      <view class="balance-bar">
        <view class="seg-danger" :style="{ width: bar.accept + '%' }" />
        <view class="seg-white" :style="{ width: bar.doing + '%' }" />
        <view class="seg-teal" :style="{ width: bar.arrived + '%' }" />
      </view>
      <view class="hero-metrics">
        <view><view class="hero-k"><view class="dot red" />待接单</view><view class="hero-v">{{ count.accept }}</view></view>
        <view><view class="hero-k"><view class="dot white" />处理中</view><view class="hero-v">{{ count.doing }}</view></view>
        <view><view class="hero-k"><view class="dot teal" />已到场</view><view class="hero-v">{{ count.arrived }}</view></view>
      </view>
    </view>

    <view v-if="caps.workordersAll" class="seg-control">
      <view :class="['seg-item', mineOnly ? 'active' : '']" @click="mineOnly = true">派给我的 {{ mine.length }}</view>
      <view :class="['seg-item', !mineOnly ? 'active' : '']" @click="mineOnly = false">园区进行中 {{ orders.length }}</view>
    </view>

    <view v-for="w in shown" :key="w.id" :class="['card', 'wo', w.urgency === 3 ? 'hot' : '']">
      <view class="card-hd tight">
        <text class="card-title">{{ w.urgency === 3 ? '【急】' : '' }}{{ w.title }}</text>
        <text :class="['tag', w.status === 2 ? 'warn' : w.status === 4 ? 'ok' : '']">{{ w.status === 3 && w.arrived ? '已到场' : ORDER_STATUS[w.status] }}</text>
      </view>
      <view class="wo-where">{{ w.location || '位置未填' }}</view>
      <view class="wo-meta">{{ w.reporter ? w.reporter + ' · ' : '' }}{{ fmtTime(w.createTime) }} · {{ w.code }}{{ !w.mine && w.assignee ? ' · 处理人 ' + w.assignee : '' }}</view>

      <!-- 与“报修申请”页一致的步骤条 -->
      <view class="stepper">
        <view v-for="(lbl, idx) in TRACK" :key="idx" class="step-item">
          <view :class="['step-dot', idx < stage(w) ? 'done' : (idx === stage(w) ? 'now' : '')]">{{ idx < stage(w) ? '✓' : idx + 1 }}</view>
          <text :class="['step-lbl', idx === stage(w) ? 'now' : '']">{{ lbl }}</text>
        </view>
      </view>

      <view v-if="w.canAccept || w.canArrive || w.canFinish" class="wo-foot">
        <view v-if="w.canArrive" class="pill-btn soft pressable" @click="act(w, 'arrive')">我已到场</view>
        <view v-if="w.canAccept" class="pill-btn pressable" @click="act(w, 'accept')">接单</view>
        <view v-if="w.canFinish" class="pill-btn pressable" @click="openFinish(w)">拍照完工</view>
      </view>
    </view>
    <view v-if="loaded && !shown.length" class="card empty">{{ mineOnly ? '暂时没有派给你的工单，主管派单后会出现在这里。' : '园区暂无进行中的工单' }}</view>
    <view v-if="!loaded" class="card empty">正在读取…</view>

    <view v-if="finishing" class="sheet-mask" @click="finishing = null">
      <view class="sheet-panel" @click.stop>
        <view class="sheet-handle" />
        <view class="card-hd">
          <text class="card-title">拍照完工</text>
          <view class="pill-btn soft" @click="finishing = null">关闭</view>
        </view>
        <view class="wo-meta">{{ finishing.title }} · {{ finishing.location || '' }}</view>
        <view class="field-label">处理后的现场照片（至少 1 张）</view>
        <view class="photos">
          <view v-for="(p, i) in photos" :key="i" class="ph">
            <image class="photo" :src="p.path" mode="aspectFill" />
            <view class="ph-x" @click="photos.splice(i, 1)">×</view>
          </view>
          <view v-if="photos.length < 9" class="shoot pressable" @click="shoot">
            <image class="shoot-ico" src="/static/icons/cta-plus-white.png" mode="aspectFit" /><text>拍照</text>
          </view>
        </view>
        <view class="field">
          <view class="field-label">处理说明（选填）</view>
          <input class="input" :value="content" maxlength="200" placeholder="例如：更换灯管 2 支，已恢复照明" @input="content = $event.detail.value" />
        </view>
        <view class="btn pressable" @click="finish">{{ busy ? '正在上传…' : '提交，等报修人验收' }}</view>
      </view>
    </view>

    <ParkTabs current="orders" :badge="count.accept" />
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, ref } from 'vue'
import { onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import ParkTabs from '../components/ParkTabs.vue'
import { api, caps, ensureLogin, fmtTime, ORDER_STATUS } from '../store'
import { uploadParkPhoto } from '@/utils/request'

const TRACK = ['待接单', '已接单', '已到场', '待验收']
const orders = ref([])
const loaded = ref(false)
const mineOnly = ref(true)
const mine = computed(() => orders.value.filter(o => o.mine))
// 急单和待接单在前，其余按时间（后端已倒序）。
const rank = o => (o.urgency === 3 ? 0 : 2) + (o.status === 2 ? 0 : 1)
const shown = computed(() => (mineOnly.value ? mine.value : orders.value).slice().sort((a, b) => rank(a) - rank(b)))
const stage = w => (w.status <= 2 ? 0 : w.status === 3 ? (w.arrived ? 2 : 1) : 3)
const firstAccept = computed(() => shown.value.find(o => o.canAccept))
const count = computed(() => ({
  accept: mine.value.filter(o => o.status === 2).length,
  doing: mine.value.filter(o => o.status === 3 && !o.arrived).length,
  arrived: mine.value.filter(o => o.status === 3 && o.arrived).length,
}))
const bar = computed(() => {
  const t = mine.value.length || 1
  const p = n => Math.round(n * 100 / t)
  return { accept: p(count.value.accept), doing: p(count.value.doing), arrived: p(count.value.arrived) }
})

async function load() {
  try {
    if (!(await ensureLogin())) return
    orders.value = await api.get('/workorders')
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { loaded.value = true; uni.stopPullDownRefresh() }
}
onShow(load)
onPullDownRefresh(load)

let acting = false
async function act(w, action) {
  if (acting) return
  acting = true
  try {
    await api.post(`/workorders/${w.id}/${action}`)
    uni.showToast({ title: action === 'accept' ? '已接单' : '已登记到场', icon: 'none' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { acting = false }
}

const finishing = ref(null)
const photos = ref([])
const content = ref('')
const busy = ref(false)
function openFinish(w) { finishing.value = w; photos.value = []; content.value = '' }
function shoot() {
  uni.chooseMedia({
    count: 1, mediaType: ['image'], sourceType: ['camera', 'album'], sizeType: ['compressed'],
    success: r => { const f = r.tempFiles?.[0]; if (f) photos.value.push({ path: f.tempFilePath }) },
  })
}
async function finish() {
  if (busy.value) return
  if (!photos.value.length) return uni.showToast({ title: '请至少拍一张现场照片', icon: 'none' })
  busy.value = true
  try {
    for (const p of photos.value) if (!p.id) p.id = (await uploadParkPhoto(p.path, 'finish')).id
    await api.post(`/workorders/${finishing.value.id}/finish`, { content: content.value, photoIds: photos.value.map(p => p.id) })
    finishing.value = null
    uni.showToast({ title: '已提交，等待验收', icon: 'none' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { busy.value = false }
}
</script>

<style>
@import '../park.css';

.dot.red { background: #ff8a8a; }
.card-hd.tight { margin-bottom: 8rpx; }
.wo.hot { border-left: 6rpx solid var(--park-red); }
.wo-where { font-size: 26rpx; font-weight: 600; color: var(--park-text-2); }
.wo-meta { margin-top: 6rpx; font-size: 22rpx; color: var(--park-muted); }
.wo-foot { display: flex; justify-content: flex-end; gap: 14rpx; margin-top: 18rpx; }

/* 步骤条：与报修申请页同款 */
.stepper { display: flex; justify-content: space-between; margin-top: 20rpx; padding-top: 18rpx; border-top: 1rpx solid var(--park-line); }
.step-item { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
.step-dot { width: 40rpx; height: 40rpx; border-radius: 50%; background: #eef2f7; color: var(--park-subtle); font-size: 21rpx; font-weight: 700; display: flex; align-items: center; justify-content: center; }
.step-dot.done { background: var(--park-brand); color: #ffffff; }
.step-dot.now { background: var(--park-blue); color: #ffffff; box-shadow: 0 0 0 6rpx rgba(31, 63, 209, 0.15); }
.step-lbl { font-size: 21rpx; color: var(--park-subtle); }
.step-lbl.now { color: var(--park-blue); font-weight: 700; }

.photos { display: flex; flex-wrap: wrap; gap: 14rpx; margin: 10rpx 0 18rpx; }
.ph { position: relative; }
.photo { width: 140rpx; height: 140rpx; border-radius: 16rpx; background: #eef2f7; }
.ph-x { position: absolute; top: -10rpx; right: -10rpx; width: 38rpx; height: 38rpx; border-radius: 50%; background: rgba(13, 21, 48, 0.7); color: #ffffff; font-size: 26rpx; line-height: 36rpx; text-align: center; }
.shoot { width: 140rpx; height: 140rpx; border-radius: 16rpx; background: var(--hero-bg); color: #ffffff; font-size: 22rpx; font-weight: 600; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8rpx; }
.shoot-ico { width: 34rpx; height: 34rpx; }
.empty { padding: 36rpx 26rpx; text-align: center; color: #8a94aa; font-size: 25rpx; }
</style>
