<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <text class="top-title">车辆通行</text>
        <text class="pos-pill">入园登记</text>
      </view>
      <text class="tag">在场 {{ s.inParkVehicles }} 辆</text>
    </view>

    <view class="seg-control">
      <view :class="['seg-item', sub === 'register' ? 'active' : '']" @click="sub = 'register'">进出登记</view>
      <view :class="['seg-item', sub === 'visitor' ? 'active' : '']" @click="sub = 'visitor'">访客预约</view>
      <view :class="['seg-item', sub === 'gate' ? 'active' : '']" @click="sub = 'gate'">门岗核销</view>
    </view>

    <view v-if="sub === 'register'" class="card">
      <view class="card-hd">
        <text class="card-title">车辆入园登记</text>
        <text class="tag ok">24h 通行码</text>
      </view>
      <view class="plate-types">
        <view :class="['pt-btn', 'pt-yellow', plateType === 'yellow' ? 'on' : '']" @click="choosePlate('yellow')">黄牌货车</view>
        <view :class="['pt-btn', 'pt-green', plateType === 'green' ? 'on' : '']" @click="choosePlate('green')">绿牌电车</view>
        <view :class="['pt-btn', 'pt-blue', plateType === 'blue' ? 'on' : '']" @click="choosePlate('blue')">蓝牌小车</view>
      </view>
      <view :class="['real-plate', 'plate-' + plateType]">
        <input class="plate-input" :value="plateNo" maxlength="10" @input="plateNo = $event.detail.value" />
        <text class="plate-badge">{{ plateType === 'yellow' ? '货车' : (plateType === 'green' ? '新能源' : '临停车') }}</text>
      </view>
      <view class="field">
        <view class="field-label">目的楼栋 / 装卸月台</view>
        <picker mode="selector" :range="docks" :value="dockIdx" @change="dockIdx = Number($event.detail.value)">
          <view class="input picker-val">{{ docks[dockIdx] }} ▾</view>
        </picker>
      </view>
      <view class="grid-2">
        <view class="field">
          <view class="field-label">对接云仓 / 企业</view>
          <input class="input" :value="tenant" @input="tenant = $event.detail.value" />
        </view>
        <view class="field">
          <view class="field-label">司机姓名</view>
          <input class="input" :value="driver" @input="driver = $event.detail.value" />
        </view>
      </view>
      <view :class="['btn', lastIssued ? 'ok' : '']" @click="register">
        {{ lastIssued ? '✓ 通行码已生效 · 继续登记' : '确认入园登记 · 生成通行码' }}
      </view>
      <view :class="['ticket', lastIssued ? 'ticket-active' : '']">
        <view class="qr-mock"><view class="qr-inner">{{ lastIssued ? 'PASS' : '待生成' }}</view></view>
        <view class="ticket-info">
          <view class="ticket-title">{{ lastIssued ? lastIssued.plateNo + ' · 可扫码入园' : '电子入园通行票据' }}</view>
          <view class="ticket-sub">{{ lastIssued ? '单号 ' + lastIssued.id + ' · 已同步门岗' : '提交后立即生成通行码，门岗扫码记录入场与离场。' }}</view>
        </view>
      </view>
    </view>

    <template v-else-if="sub === 'visitor'">
      <view class="card">
        <view class="card-hd">
          <text class="card-title">新增访客预约</text>
          <text class="tag neutral">支持随行车牌</text>
        </view>
        <view class="grid-2">
          <view class="field">
            <view class="field-label">访客姓名</view>
            <input class="input" :value="vName" placeholder="如：林总" @input="vName = $event.detail.value" />
          </view>
          <view class="field">
            <view class="field-label">联系手机</view>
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
            <input class="input" :value="vHost" @input="vHost = $event.detail.value" />
          </view>
        </view>
        <view class="btn" @click="addVisitor">提交预约 · 生成通行码</view>
      </view>
      <view class="card list-card">
        <view class="card-hd tight">
          <text class="card-title">今日预约记录</text>
          <text class="tag">{{ park.visitors.length }} 条</text>
        </view>
        <view v-for="v in park.visitors" :key="v.id" class="row">
          <view>
            <view class="row-t">{{ v.name }} · {{ v.plateNo }}</view>
            <view class="row-s">{{ v.host }} · {{ v.visitTime }}</view>
          </view>
          <text class="tag ok">已通过</text>
        </view>
      </view>
    </template>

    <template v-else>
      <view class="pulse-grid">
        <view class="pulse-card pulse-card--accent">
          <view class="pulse-label">当前在场</view>
          <view class="pulse-val primary">{{ s.inParkVehicles }}</view>
        </view>
        <view class="pulse-card">
          <view class="pulse-label">今日登记</view>
          <view class="pulse-val">{{ park.vehicles.length }}</view>
        </view>
        <view class="pulse-card">
          <view class="pulse-label">今日总车次</view>
          <view class="pulse-val">{{ s.totalTodayVehicles }}</view>
        </view>
      </view>
      <view class="card list-card">
        <view class="card-hd tight">
          <text class="card-title">在场车辆核销</text>
          <view class="pill-btn soft" @click="gateScan">扫码核验</view>
        </view>
        <view v-for="v in park.vehicles" :key="v.id" class="row">
          <view>
            <view :class="['plate-mini', 'pm-' + v.plateType]">{{ v.plateNo }}</view>
            <view class="row-s">{{ v.dock }} · {{ v.driver }} · {{ v.enterTime }}</view>
          </view>
          <view v-if="v.status === 'in'" class="pill-btn" @click="checkout(v)">核销离场</view>
          <text v-else class="tag ok">已离场</text>
        </view>
      </view>
    </template>

    <ParkTabs current="vehicle" :badge="s.pendingAlarms" />
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import ParkTabs from '../components/ParkTabs.vue'
import { park, stats, consumeIntent } from '../store'

const DEFAULTS = { yellow: '粤A·86K29挂', green: '粤A·D92816', blue: '粤A·5M702' }
const docks = ['A栋 1F · 06号月台', 'A栋 1F · 02号月台', 'A栋 地面临停区', 'B栋 快递装卸区']

const s = computed(() => stats())
const sub = ref('register')
const plateType = ref('yellow')
const plateNo = ref(DEFAULTS.yellow)
const dockIdx = ref(0)
const tenant = ref('花都 3 号严选云仓')
const driver = ref('陈师傅')
const lastIssued = ref(null)
const vName = ref('')
const vPhone = ref('')
const vPlate = ref('')
const vHost = ref('花都 3 号严选云仓')

onLoad(query => {
  const intent = consumeIntent()
  const target = intent?.sub || query?.sub
  if (['register', 'visitor', 'gate'].includes(target)) sub.value = target
})

function choosePlate(type) {
  plateType.value = type
  plateNo.value = DEFAULTS[type]
}

function register() {
  const type = plateType.value
  const record = {
    id: 'VEH-' + String(Date.now()).slice(-6),
    plateNo: plateNo.value.trim() || DEFAULTS[type],
    plateType: type,
    typeLabel: type === 'yellow' ? '厢式货车' : (type === 'green' ? '新能源车' : '小型客车'),
    driver: driver.value.trim() || '陈师傅',
    dock: docks[dockIdx.value],
    tenant: tenant.value.trim() || '花都 3 号严选云仓',
    purpose: '云仓装货',
    enterTime: '刚刚',
    status: 'in',
  }
  park.vehicles.unshift(record)
  lastIssued.value = record
  uni.showToast({ title: '通行码已生效', icon: 'success' })
}

function addVisitor() {
  if (!vName.value.trim()) return uni.showToast({ title: '请填写访客姓名', icon: 'none' })
  if (vPhone.value && !/^1\d{10}$/.test(vPhone.value)) return uni.showToast({ title: '请填写 11 位手机号', icon: 'none' })
  park.visitors.unshift({
    id: 'VIS-' + String(Date.now()).slice(-4),
    name: vName.value.trim(),
    plateNo: vPlate.value.trim() || '无随行车辆',
    host: vHost.value.trim() || '花都 3 号严选云仓',
    visitTime: '今日 15:00',
    status: 'approved',
  })
  vName.value = ''
  vPhone.value = ''
  vPlate.value = ''
  uni.showToast({ title: '已生成访客通行码', icon: 'success' })
}

function checkout(vehicle) {
  vehicle.status = 'out'
  uni.showToast({ title: `${vehicle.plateNo} 已核销离场`, icon: 'none' })
}

function gateScan() {
  uni.scanCode({
    success: () => uni.showToast({ title: '核验通过，准予放行', icon: 'success' }),
    fail: () => {},
  })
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
</style>
