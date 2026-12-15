<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <text class="top-title">{{ isStaff ? '门岗' : '访客与车辆' }}</text>
        <text v-if="me" class="pos-pill">{{ me.org }}</text>
      </view>
      <text v-if="caps.vehicles" class="tag">在场 {{ ov.inPark ?? '—' }} 辆</text>
    </view>

    <view class="seg-control">
      <view v-for="t in tabs" :key="t.key" :class="['seg-item', sub === t.key ? 'active' : '']" @click="sub = t.key">{{ t.text }}</view>
    </view>

    <view v-if="sub === 'register'" class="card">
      <view class="card-hd">
        <text class="card-title">车辆入场登记</text>
        <text class="tag ok">同步后台停车记录</text>
      </view>
      <view class="plate-types">
        <view :class="['pt-btn', 'pt-yellow', plateType === 'yellow' ? 'on' : '']" @click="plateType = 'yellow'">黄牌货车</view>
        <view :class="['pt-btn', 'pt-green', plateType === 'green' ? 'on' : '']" @click="plateType = 'green'">绿牌电车</view>
        <view :class="['pt-btn', 'pt-blue', plateType === 'blue' ? 'on' : '']" @click="plateType = 'blue'">蓝牌小车</view>
      </view>
      <view :class="['real-plate', 'plate-' + plateType]">
        <input class="plate-input" :value="plateNo" maxlength="10" placeholder="粤A·12345" @input="plateNo = $event.detail.value" />
        <text class="plate-badge">{{ plateType === 'yellow' ? '货车' : (plateType === 'green' ? '新能源' : '小车') }}</text>
      </view>
      <view class="field">
        <view class="field-label">车辆类型</view>
        <picker mode="selector" :range="ownerLabels" :value="ownerIdx" @change="ownerIdx = Number($event.detail.value)">
          <view class="input picker-val">{{ ownerLabels[ownerIdx] }} ▾</view>
        </picker>
      </view>
      <view :class="['btn', lastIssued ? 'ok' : '']" @click="register">{{ busy ? '提交中…' : (lastIssued ? '✓ 已登记入场 · 继续登记' : '确认入场登记') }}</view>
      <view :class="['ticket', lastIssued ? 'ticket-active' : '']">
        <view class="qr-mock"><view class="qr-inner">{{ lastIssued ? '在场' : '待登记' }}</view></view>
        <view class="ticket-info">
          <view class="ticket-title">{{ lastIssued ? lastIssued.plateNo + ' · 已入场' : '入场记录' }}</view>
          <view class="ticket-sub">{{ lastIssued ? '记录号 ' + lastIssued.id + ' · ' + fmtTime(lastIssued.enterTime) : '登记后写入后台停车记录，离场时在“门岗核销”结算。' }}</view>
        </view>
      </view>
    </view>

    <template v-else-if="sub === 'visitor'">
      <view class="card">
        <view class="card-hd">
          <text class="card-title">新增访客 / 车辆预约</text>
          <text class="tag neutral">支持随行车牌</text>
        </view>
        <view class="grid-2">
          <view class="field">
            <view class="field-label">访客 / 司机姓名</view>
            <input class="input" :value="vName" placeholder="如：林先生" @input="vName = $event.detail.value" />
          </view>
          <view class="field">
            <view class="field-label">联系手机（选填）</view>
            <input class="input" type="number" maxlength="11" :value="vPhone" placeholder="11 位手机号" @input="vPhone = $event.detail.value" />
          </view>
        </view>
        <view class="grid-2">
          <view class="field">
            <view class="field-label">随行车牌（选填）</view>
            <input class="input" :value="vPlate" placeholder="如：粤A·5M702" @input="vPlate = $event.detail.value" />
          </view>
          <view class="field">
            <view class="field-label">被访企业</view>
            <input v-if="me && me.kind === 'staff'" class="input" :value="vHost" placeholder="被访企业或部门" @input="vHost = $event.detail.value" />
            <view v-else class="input picker-val">{{ me ? me.org : '' }}</view>
          </view>
        </view>
        <view class="grid-2">
          <view class="field">
            <view class="field-label">到访日期</view>
            <picker mode="date" :start="todayStr" :value="vDate" @change="vDate = $event.detail.value">
              <view class="input picker-val">{{ vDate }} ▾</view>
            </picker>
          </view>
          <view class="field">
            <view class="field-label">到访时间</view>
            <picker mode="time" :value="vTime" @change="vTime = $event.detail.value">
              <view class="input picker-val">{{ vTime }} ▾</view>
            </picker>
          </view>
        </view>
        <view class="field">
          <view class="field-label">来访事由（选填）</view>
          <input class="input" :value="vRemark" placeholder="如：提货 / 商务洽谈" @input="vRemark = $event.detail.value" />
        </view>
        <view class="btn" @click="addVisitor">{{ busy ? '提交中…' : '提交预约' }}</view>
      </view>
      <view class="card list-card">
        <view class="card-hd tight">
          <text class="card-title">{{ me && me.kind === 'tenant' ? '本企业预约记录' : '预约记录' }}</text>
          <text class="tag">{{ visitors.length }} 条</text>
        </view>
        <view v-for="v in visitors" :key="v.id" class="row">
          <view>
            <view class="row-t">{{ v.name }}{{ v.plateNo ? ' · ' + v.plateNo : '' }}</view>
            <view class="row-s">{{ v.host }} · {{ fmtTime(v.visitTime) }}{{ v.remark ? ' · ' + v.remark : '' }}</view>
          </view>
          <view class="row-ops">
            <view v-if="v.canOperate && v.status === 1" class="pill-btn" @click="visitorAction(v, 'checkin')">签到</view>
            <view v-else-if="v.canOperate && v.status === 2" class="pill-btn" @click="visitorAction(v, 'leave')">离场</view>
            <view v-if="v.status === 1" class="pill-btn soft" @click="visitorAction(v, 'cancel')">取消</view>
            <text v-if="v.status !== 1" :class="['tag', v.status === 4 ? 'neutral' : 'ok']">{{ VISITOR_STATUS[v.status] }}</text>
          </view>
        </view>
        <view v-if="loaded && !visitors.length" class="empty">暂无预约</view>
      </view>
    </template>

    <template v-else>
      <view class="pulse-grid">
        <view class="pulse-card pulse-card--accent">
          <view class="pulse-label">当前在场</view>
          <view class="pulse-val primary">{{ ov.inPark ?? '—' }}</view>
        </view>
        <view class="pulse-card">
          <view class="pulse-label">今日入园</view>
          <view class="pulse-val">{{ ov.todayVehicles ?? '—' }}</view>
        </view>
        <view class="pulse-card">
          <view class="pulse-label">近期记录</view>
          <view class="pulse-val">{{ vehicles.length }}</view>
        </view>
      </view>
      <view class="card list-card">
        <view class="card-hd tight">
          <text class="card-title">车辆进出记录</text>
          <text class="section-link" @click="onlyIn = !onlyIn">{{ onlyIn ? '只看在场 ✓' : '只看在场' }}</text>
        </view>
        <view v-for="v in shownVehicles" :key="v.id" class="row">
          <view>
            <view :class="['plate-mini', plateClass(v.plateNo)]">{{ v.plateNo }}</view>
            <view class="row-s">{{ OWNER[v.ownerType] || v.ownerType || '临时' }} · {{ fmtTime(v.enterTime) }} 入园{{ v.leaveTime ? ' · ' + fmtTime(v.leaveTime) + ' 离场' : '' }}{{ v.fee != null && v.status === 2 ? ' · ¥' + v.fee : '' }}</view>
          </view>
          <view v-if="v.status === 1 && caps.vehicleLeave" class="pill-btn" @click="checkout(v)">核销离场</view>
          <text v-else :class="['tag', v.status === 1 ? '' : 'ok']">{{ v.status === 1 ? '在场' : '已离场' }}</text>
        </view>
        <view v-if="loaded && !shownVehicles.length" class="empty">暂无车辆记录</view>
      </view>
    </template>

    <ParkTabs current="vehicle" />
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, ref } from 'vue'
import { onLoad, onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import ParkTabs from '../components/ParkTabs.vue'
import { park, api, caps, isStaff, ensureLogin, consumeIntent, fmtTime, today, VISITOR_STATUS } from '../store'

const OWNER = { temp: '临时车辆', visitor: '访客车辆', staff: '员工车辆' }
const ownerKeys = Object.keys(OWNER)
const ownerLabels = ownerKeys.map(k => OWNER[k])

const me = computed(() => park.me)
const tabs = computed(() => [
  caps.value.vehicleEnter && { key: 'register', text: '入场登记' },
  { key: 'visitor', text: '访客预约' },
  caps.value.vehicles && { key: 'gate', text: '门岗核销' },
].filter(Boolean))
const sub = ref('visitor')
let wanted = ''
const ov = ref({})
const vehicles = ref([])
const visitors = ref([])
const loaded = ref(false)
const busy = ref(false)
const onlyIn = ref(false)
const shownVehicles = computed(() => vehicles.value.filter(v => !onlyIn.value || v.status === 1))

const plateType = ref('yellow')
const plateNo = ref('')
const ownerIdx = ref(0)
const lastIssued = ref(null)

const todayStr = today()
const vName = ref(''), vPhone = ref(''), vPlate = ref(''), vHost = ref(''), vRemark = ref('')
const vDate = ref(todayStr), vTime = ref('14:00')

onLoad(query => {
  const intent = consumeIntent()
  wanted = intent?.sub || query?.sub || ''
})

async function load() {
  try {
    if (!(await ensureLogin())) return
    const keys = tabs.value.map(t => t.key)
    if (wanted && keys.includes(wanted)) sub.value = wanted
    else if (!keys.includes(sub.value)) sub.value = keys[0]
    wanted = ''
    const [o, vs, vh] = await Promise.all([
      caps.value.vehicles ? api.get('/overview') : Promise.resolve({}),
      api.get('/visitors'),
      caps.value.vehicles ? api.get('/vehicles') : Promise.resolve([]),
    ])
    ov.value = o; visitors.value = vs; vehicles.value = vh
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { loaded.value = true; uni.stopPullDownRefresh() }
}
onShow(load)
onPullDownRefresh(load)

// 8 位为新能源绿牌，带“挂”的按货车黄牌显示，其余按蓝牌。
function plateClass(plate = '') {
  if (/挂$/.test(plate)) return 'pm-yellow'
  return plate.length === 8 ? 'pm-green' : 'pm-blue'
}

async function register() {
  if (busy.value) return
  if (!plateNo.value.trim()) return uni.showToast({ title: '请填写车牌号', icon: 'none' })
  busy.value = true
  try {
    lastIssued.value = await api.post('/vehicles', { plateNo: plateNo.value.trim(), ownerType: ownerKeys[ownerIdx.value] })
    plateNo.value = ''
    uni.showToast({ title: '已登记入场', icon: 'success' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { busy.value = false }
}

async function addVisitor() {
  if (busy.value) return
  if (!vName.value.trim()) return uni.showToast({ title: '请填写访客姓名', icon: 'none' })
  if (vPhone.value && !/^1\d{10}$/.test(vPhone.value)) return uni.showToast({ title: '请填写 11 位手机号', icon: 'none' })
  busy.value = true
  try {
    await api.post('/visitors', {
      name: vName.value.trim(), phone: vPhone.value.trim(), plateNo: vPlate.value.trim(),
      host: vHost.value.trim(), remark: vRemark.value.trim(), visitTime: `${vDate.value} ${vTime.value}`,
    })
    vName.value = ''; vPhone.value = ''; vPlate.value = ''; vRemark.value = ''
    uni.showToast({ title: '预约已提交', icon: 'success' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { busy.value = false }
}

async function visitorAction(v, action) {
  const label = { checkin: '签到', leave: '离场', cancel: '取消预约' }[action]
  if (action === 'cancel') {
    const r = await uni.showModal({ title: '取消预约', content: `确认取消 ${v.name} 的预约？` })
    if (!r.confirm) return
  }
  try {
    await api.post(`/visitors/${v.id}/${action}`)
    uni.showToast({ title: label + '成功', icon: 'success' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
}

async function checkout(v) {
  const r = await uni.showModal({ title: '核销离场', content: `确认 ${v.plateNo} 离场？系统将按停车规则试算费用。` })
  if (!r.confirm) return
  try {
    const out = await api.post(`/vehicles/${v.id}/leave`)
    uni.showToast({ title: `${out.plateNo} 已离场${out.fee != null ? ' · ¥' + out.fee : ''}`, icon: 'none' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
}
</script>

<style>
@import '../park.css';

.list-card { padding: 16rpx 26rpx; }
.card-hd.tight { margin-bottom: 8rpx; }

.plate-types { display: grid; grid-template-columns: repeat(3, 1fr); gap: 12rpx; margin-bottom: 18rpx; }
.pt-btn {
  height: 62rpx;
  line-height: 62rpx;
  text-align: center;
  border-radius: 14rpx;
  font-size: 23rpx;
  font-weight: 700;
  opacity: 0.6;
  border: 2rpx solid transparent;
}
.pt-btn.on { opacity: 1; transform: scale(1.02); box-shadow: 0 4rpx 14rpx rgba(13, 21, 48, 0.14); }
.pt-yellow { background: #ffd644; color: #0d1530; border-color: rgba(13, 21, 48, 0.45); }
.pt-green { background: linear-gradient(180deg, #effcf5, #3fb8a4); color: #0a261e; border-color: rgba(10, 38, 30, 0.35); }
.pt-blue { background: linear-gradient(135deg, #1f3fd1, #3d7bfa); color: #ffffff; }

.real-plate {
  height: 108rpx;
  border-radius: 18rpx;
  padding: 0 28rpx;
  margin-bottom: 20rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.plate-yellow { background: linear-gradient(180deg, #ffd644 0%, #f2b818 100%); color: #0d1530; border: 3rpx solid rgba(13, 21, 48, 0.65); }
.plate-green { background: linear-gradient(180deg, #f3fcf7 0%, #bfead4 48%, #3fb8a4 100%); color: #0a261e; border: 3rpx solid rgba(10, 38, 30, 0.5); }
.plate-blue { background: linear-gradient(135deg, #1f3fd1 0%, #3d7bfa 100%); color: #ffffff; border: 3rpx solid rgba(255, 255, 255, 0.72); }
.plate-input { flex: 1; font-size: 42rpx; font-weight: 800; letter-spacing: 3rpx; color: inherit; }
.plate-badge { padding: 6rpx 16rpx; border-radius: 10rpx; font-size: 21rpx; font-weight: 700; background: rgba(13, 21, 48, 0.16); }

.grid-2 { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; }
.picker-val { line-height: 78rpx; }

.ticket {
  margin-top: 22rpx;
  padding: 20rpx;
  border-radius: 18rpx;
  background: rgba(255, 255, 255, 0.76);
  border: 2rpx dashed var(--park-line-strong);
  display: flex;
  align-items: center;
  gap: 20rpx;
}
.ticket-active { background: var(--park-green-soft); border-color: var(--park-brand); }
.qr-mock {
  width: 108rpx;
  height: 108rpx;
  border-radius: 14rpx;
  background: #ffffff;
  border: 2rpx solid var(--park-line);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.qr-inner {
  width: 82rpx;
  height: 82rpx;
  border-radius: 10rpx;
  background: var(--ico-tile);
  color: var(--park-blue);
  font-size: 20rpx;
  font-weight: 800;
  display: flex;
  align-items: center;
  justify-content: center;
}
.ticket-info { flex: 1; min-width: 0; }
.ticket-title { font-size: 27rpx; font-weight: 700; color: var(--park-ink); }
.ticket-sub { margin-top: 6rpx; font-size: 22rpx; color: var(--park-muted); }

.row-t { font-size: 27rpx; font-weight: 700; color: var(--park-ink); }
.row-s { margin-top: 6rpx; font-size: 22rpx; color: var(--park-muted); }
.plate-mini { display: inline-block; padding: 4rpx 14rpx; border-radius: 8rpx; font-size: 24rpx; font-weight: 800; }
.pm-yellow { background: #ffd644; color: #0d1530; }
.pm-green { background: #bfead4; color: #0a261e; }
.pm-blue { background: #1f3fd1; color: #ffffff; }
.row-ops { display: flex; align-items: center; gap: 10rpx; flex-shrink: 0; }
.empty { padding: 24rpx 0; text-align: center; color: #8a94aa; font-size: 26rpx; }
</style>
