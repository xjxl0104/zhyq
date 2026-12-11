<template>
  <view class="page-wrap">
    <view v-if="task" class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view class="grow">
          <view class="hero-tag">{{ task.moduleLabel }} · {{ task.area || '全园' }}</view>
          <view class="task-name">{{ task.name }}{{ task.slot ? ' · ' + task.slot : '' }}</view>
        </view>
        <view class="hero-count"><text class="hero-number">{{ task.done }}</text><text class="of">/{{ task.total }}</text></view>
      </view>
      <!-- 每格一个检查项：白=正常，红=异常，半透明=未打卡 -->
      <view class="cells">
        <view v-for="it in items" :key="it.id" :class="['cell', it.checked ? (it.result === 'ABNORMAL' ? 'bad' : 'ok') : '', openId === it.id ? 'now' : '']" />
      </view>
      <view class="hero-metrics">
        <view><view class="hero-k"><view class="dot white" />正常</view><view class="hero-v">{{ items.filter(i => i.checked && i.result !== 'ABNORMAL').length }}</view></view>
        <view><view class="hero-k"><view class="dot red" />异常</view><view class="hero-v">{{ items.filter(i => i.checked && i.result === 'ABNORMAL').length }}</view></view>
        <view><view class="hero-k"><view class="dot dim" />{{ task.status === 'OVERDUE' ? '已超时' : '截止' }}</view><view class="hero-v small">{{ task.deadline ? fmtTime(task.deadline) : '不限时' }}</view></view>
      </view>
    </view>

    <view v-if="task && task.status === 'COMPLETED'" class="card all-done">
      <text class="tag ok">已完成</text>
      <text class="done-txt">{{ task.issues ? '本班次发现 ' + task.issues + ' 处异常，记得转报修工单' : '本班次全部正常' }}</text>
    </view>

    <view class="section-head"><text class="section-title">检查项 · 每项须现场拍照</text></view>

    <view class="steps">
      <view v-for="(it, idx) in items" :key="it.id" :class="['step', it.checked ? 'is-done' : '', openId === it.id ? 'is-open' : '']">
        <view class="rail"><view class="num">{{ it.checked ? '✓' : idx + 1 }}</view><view v-if="idx < items.length - 1" class="line" /></view>

        <view class="card body" @click="toggle(it)">
          <view class="body-hd">
            <view class="grow">
              <view class="card-title">{{ it.name }}</view>
              <view class="sub">{{ it.point || '' }}</view>
            </view>
            <text v-if="it.checked" :class="['tag', it.result === 'ABNORMAL' ? 'danger' : 'ok']">{{ it.result === 'ABNORMAL' ? '异常' : '正常' }}</text>
            <text v-else-if="openId !== it.id" class="section-link">去打卡 ›</text>
          </view>

          <view v-if="it.checked" class="done-meta">
            <text class="sub">{{ it.capturedBy }} · {{ fmtTime(it.capturedTime) }} · {{ it.photoCount }} 张照片</text>
            <view v-if="it.result === 'ABNORMAL'" class="issue">
              <view class="issue-t">{{ it.issueCategory }}</view>
              <view class="issue-d">{{ it.issueDesc }}</view>
              <view class="issue-foot">
                <text v-if="it.workOrderCode" class="tag neutral">已转工单 {{ it.workOrderCode }}</text>
                <view v-else-if="canToOrder" class="pill-btn pressable" @click.stop="toOrder(it)">转报修工单</view>
              </view>
            </view>
          </view>

          <view v-else-if="openId === it.id" class="form" @click.stop>
            <view v-if="it.standard" class="std"><text class="std-k">检查标准</text>{{ it.standard }}</view>
            <template v-if="canCapture">
              <view class="field-label">现场照片 <text class="hint">至少 {{ it.minPhotos }} 张 · 只能用相机拍</text></view>
              <view class="photos">
                <view v-for="(p, i) in draft(it).photos" :key="i" class="ph">
                  <image class="photo" :src="p.path" mode="aspectFill" @click="preview(it, i)" />
                  <view class="ph-x" @click="draft(it).photos.splice(i, 1)">×</view>
                </view>
                <view v-if="draft(it).photos.length < 9" class="shoot pressable" @click="shoot(it)">
                  <image class="shoot-ico" src="/static/icons/cta-plus-white.png" mode="aspectFit" /><text>拍照</text>
                </view>
              </view>

              <view class="field-label">检查结果</view>
              <view class="seg-control">
                <view :class="['seg-item', draft(it).result === 'NORMAL' ? 'active' : '']" @click="draft(it).result = 'NORMAL'">正常</view>
                <view :class="['seg-item', draft(it).result === 'ABNORMAL' ? 'active bad' : '']" @click="draft(it).result = 'ABNORMAL'">有异常</view>
              </view>
              <template v-if="draft(it).result === 'ABNORMAL'">
                <view class="quick-cats">
                  <view v-for="c in ISSUE_CATS" :key="c" :class="['cat-chip', draft(it).cat === c ? 'cat-on' : '']" @click="draft(it).cat = c">{{ c }}</view>
                </view>
                <input class="input" :value="draft(it).desc" maxlength="200" placeholder="写一下问题，例如：2 号泵压力表读数偏低" @input="draft(it).desc = $event.detail.value" />
              </template>
              <view class="btn submit pressable" @click="submit(it)">{{ draft(it).busy ? '正在上传照片…' : '完成这一项' }}</view>
            </template>
            <view v-else class="sub">你的账号没有巡检打卡权限，请联系主管开通。</view>
          </view>
        </view>
      </view>
    </view>

    <view v-if="!loaded" class="card empty">正在读取…</view>
    <view v-else-if="!items.length" class="card empty">这个班次还没有检查项，请主管在后台巡检模板里添加。</view>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { reactive, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { api, ensureLogin, fmtTime } from '../store'
import { uploadParkPhoto } from '@/utils/request'

const ISSUE_CATS = ['设备故障', '安全隐患', '卫生问题', '绿化问题', '其他异常']
let taskId = ''
const task = ref(null)
const items = ref([])
const canCapture = ref(false)
const canToOrder = ref(false)
const loaded = ref(false)
const openId = ref(null)
const drafts = reactive({})
const draft = it => (drafts[it.id] ||= { photos: [], result: 'NORMAL', cat: '', desc: '', busy: false })

// 每次只展开一项：默认展开第一个没打卡的，打完自动跳到下一项。
function apply(r) {
  task.value = r.task; items.value = r.items || []
  canCapture.value = !!r.canCapture; canToOrder.value = !!r.canToOrder
  if (!items.value.some(i => i.id === openId.value && !i.checked)) openId.value = items.value.find(i => !i.checked)?.id ?? null
}
function toggle(it) { if (!it.checked) openId.value = openId.value === it.id ? null : it.id }

onLoad(q => { taskId = q?.id || '' })
async function load() {
  try {
    if (!(await ensureLogin()) || !taskId) return
    apply(await api.get('/inspections/' + taskId))
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { loaded.value = true }
}
onShow(load)

function shoot(it) {
  uni.chooseMedia({
    count: 1, mediaType: ['image'], sourceType: ['camera'], sizeType: ['compressed'],
    success: r => { const f = r.tempFiles?.[0]; if (f) draft(it).photos.push({ path: f.tempFilePath }) },
  })
}
function preview(it, i) { uni.previewImage({ urls: draft(it).photos.map(p => p.path), current: i }) }

async function submit(it) {
  const d = draft(it)
  if (d.busy) return
  if (d.photos.length < it.minPhotos) return uni.showToast({ title: `还要拍 ${it.minPhotos - d.photos.length} 张照片`, icon: 'none' })
  if (d.result === 'ABNORMAL' && !d.desc.trim()) return uni.showToast({ title: '请写一下发现的问题', icon: 'none' })
  d.busy = true
  try {
    for (const p of d.photos) if (!p.id) p.id = (await uploadParkPhoto(p.path, 'inspection')).id
    const r = await api.post(`/inspections/${taskId}/items/${it.id}`, {
      photoIds: d.photos.map(p => p.id), result: d.result,
      issueCategory: d.result === 'ABNORMAL' ? (d.cat || '其他异常') : null,
      issueDesc: d.result === 'ABNORMAL' ? d.desc.trim() : null,
    })
    delete drafts[it.id]
    apply(r)
    uni.showToast({ title: r.autoCompleted ? '本班次全部完成' : '已打卡', icon: r.autoCompleted ? 'success' : 'none' })
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { d.busy = false }
}

function toOrder(it) {
  uni.showModal({
    title: '转报修工单', content: '把这处异常生成一张物业报修工单，由主管派单处理。',
    success: async r => {
      if (!r.confirm) return
      try { await api.post(`/inspections/items/${it.id}/to-workorder`); uni.showToast({ title: '已生成工单', icon: 'none' }); load() }
      catch (_) { /* 提示已由请求层弹出 */ }
    },
  })
}
</script>

<style>
@import '../park.css';

.grow { flex: 1; min-width: 0; }
.sub { margin-top: 4rpx; font-size: 22rpx; color: var(--park-muted); }
.task-name { position: relative; z-index: 1; margin-top: 14rpx; font-size: 34rpx; font-weight: 700; color: #ffffff; }
.hero-count { position: relative; z-index: 1; flex-shrink: 0; }
.of { font-size: 28rpx; color: rgba(255, 255, 255, 0.6); }
.hero-v.small { font-size: 26rpx; }
.dot.red { background: #ff8a8a; }

/* 检查项格子条 */
.cells { position: relative; z-index: 1; display: flex; gap: 6rpx; margin: 26rpx 0 22rpx; }
.cell { flex: 1; height: 14rpx; border-radius: 6rpx; background: rgba(255, 255, 255, 0.28); }
.cell.ok { background: #ffffff; }
.cell.bad { background: #ff8a8a; }
.cell.now { background: #8fe0d1; }

.all-done { display: flex; align-items: center; gap: 16rpx; }
.done-txt { font-size: 25rpx; color: var(--park-text-2); }

.steps { padding: 0 24rpx 0 12rpx; }
.step { display: flex; gap: 10rpx; }
.rail { width: 52rpx; flex-shrink: 0; display: flex; flex-direction: column; align-items: center; padding-top: 44rpx; }
.num { width: 44rpx; height: 44rpx; border-radius: 50%; background: #ffffff; border: 3rpx solid var(--park-line-strong); color: var(--park-muted); font-size: 22rpx; font-weight: 700; display: flex; align-items: center; justify-content: center; }
.is-open .num { border-color: var(--park-blue); background: var(--park-blue); color: #ffffff; }
.is-done .num { border-color: var(--park-brand); background: var(--park-brand); color: #ffffff; }
.line { flex: 1; width: 3rpx; margin-top: 8rpx; background: var(--park-line-strong); }
.is-done .line { background: #a8dccd; }
.body { flex: 1; min-width: 0; margin: 14rpx 0; padding: 24rpx; }
.is-open .body { border: 2rpx solid rgba(31, 63, 209, 0.28); }
.is-done .body { opacity: 0.86; }
.body-hd { display: flex; align-items: center; gap: 14rpx; }

.done-meta { margin-top: 8rpx; }
.issue { margin-top: 14rpx; padding: 18rpx 20rpx; border-radius: 16rpx; background: var(--park-red-soft); }
.issue-t { font-size: 23rpx; font-weight: 700; color: var(--park-red); }
.issue-d { margin-top: 6rpx; font-size: 25rpx; color: var(--park-ink); line-height: 1.5; }
.issue-foot { display: flex; justify-content: flex-end; margin-top: 12rpx; }

.form { margin-top: 8rpx; }
.std { margin: 12rpx 0 6rpx; padding: 16rpx 18rpx; border-radius: 14rpx; background: var(--park-blue-soft); font-size: 24rpx; color: var(--park-ink); line-height: 1.5; }
.std-k { margin-right: 12rpx; font-weight: 700; color: var(--park-blue); }
.field-label { margin-top: 20rpx; }
.hint { margin-left: 8rpx; font-weight: 400; color: var(--park-subtle); }
.photos { display: flex; flex-wrap: wrap; gap: 14rpx; margin: 10rpx 0 6rpx; }
.ph { position: relative; }
.photo { width: 140rpx; height: 140rpx; border-radius: 16rpx; background: #eef2f7; }
.ph-x { position: absolute; top: -10rpx; right: -10rpx; width: 38rpx; height: 38rpx; border-radius: 50%; background: rgba(13, 21, 48, 0.7); color: #ffffff; font-size: 26rpx; line-height: 36rpx; text-align: center; }
.shoot { width: 140rpx; height: 140rpx; border-radius: 16rpx; background: var(--hero-bg); color: #ffffff; font-size: 22rpx; font-weight: 600; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8rpx; box-shadow: 0 8rpx 18rpx rgba(61, 123, 250, 0.25); }
.shoot-ico { width: 34rpx; height: 34rpx; }
.seg-item.active.bad { color: var(--park-red); }
.quick-cats { margin-top: 18rpx; }
.submit { margin-top: 24rpx; }
.empty { padding: 36rpx 26rpx; text-align: center; color: #8a94aa; font-size: 25rpx; }
</style>
