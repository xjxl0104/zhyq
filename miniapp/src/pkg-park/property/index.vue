<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <text class="top-title">物业服务</text>
        <text class="pos-pill">租户 / 工程</text>
      </view>
      <view class="pill-btn" @click="repairOpen = true">+ 极速报修</view>
    </view>

    <view class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">{{ park.bill.month }} · 元</view>
          <view class="hero-number">{{ billTotal }}</view>
        </view>
        <view class="hero-pill" @click="billOpen = true">查看明细 ›</view>
      </view>
      <view class="balance-bar">
        <view class="seg-white" style="width: 58%;" />
        <view class="seg-teal" style="width: 33%;" />
        <view class="seg-dim" style="width: 9%;" />
      </view>
      <view class="hero-metrics">
        <view>
          <view class="hero-k"><view class="dot white" />物业费</view>
          <view class="hero-v">8,600</view>
        </view>
        <view>
          <view class="hero-k"><view class="dot teal" />电费</view>
          <view class="hero-v">4,890</view>
        </view>
        <view>
          <view class="hero-k"><view class="dot dim" />水及清运</view>
          <view class="hero-v">1,330</view>
        </view>
      </view>
    </view>

    <view class="card">
      <view class="dock-grid">
        <view class="dock-item" @click="repairOpen = true">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-check.png" mode="aspectFit" /></view>
          <text class="dock-label">极速报修</text>
        </view>
        <view class="dock-item" @click="scanPatrol">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/dock-dispatch.png" mode="aspectFit" /></view>
          <text class="dock-label">扫码巡检</text>
        </view>
        <view class="dock-item" @click="openApply('decoration')">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-shield.png" mode="aspectFit" /></view>
          <text class="dock-label">装修动火</text>
        </view>
        <view class="dock-item" @click="openApply('pass')">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-card.png" mode="aspectFit" /></view>
          <text class="dock-label">物品放行</text>
        </view>
      </view>
    </view>

    <view v-if="applications.length" class="card list-card">
      <view class="card-hd tight">
        <text class="card-title">我的申请</text>
        <text class="tag">{{ applications.length }} 条</text>
      </view>
      <view v-for="a in applications" :key="a.id" class="row">
        <view>
          <view class="row-t">{{ a.typeLabel }} · {{ a.content }}</view>
          <view class="row-s">{{ a.id }} · {{ a.time }}</view>
        </view>
        <text class="tag warn">待物业审核</text>
      </view>
    </view>

    <view class="section-head">
      <text class="section-title">进行中报修工单</text>
      <text class="section-link" @click="repairOpen = true">新增报修 ›</text>
    </view>

    <view v-for="wo in park.workOrders" :key="wo.id" class="card">
      <view class="card-hd tight">
        <text class="card-title">{{ wo.title }}</text>
        <text :class="['tag', wo.step >= 3 ? 'ok' : (wo.step === 2 ? 'warn' : '')]">{{ stepLabels[wo.step] }}</text>
      </view>
      <view class="wo-meta">{{ wo.id }} · {{ wo.location }} · {{ wo.createdAt }}</view>
      <view class="stepper">
        <view v-for="(lbl, idx) in stepLabels" :key="idx" class="step-item">
          <view :class="['step-dot', idx < wo.step ? 'done' : (idx === wo.step ? 'now' : '')]">{{ idx < wo.step ? '✓' : idx + 1 }}</view>
          <text :class="['step-lbl', idx === wo.step ? 'now' : '']">{{ lbl }}</text>
        </view>
      </view>
      <view class="wo-foot">
        <text class="wo-eta">{{ wo.assignee }} · {{ wo.eta }}</text>
        <view v-if="wo.step < 3" class="pill-btn soft" @click="advance(wo)">{{ wo.step === 2 ? '确认验收' : '推进进度' }}</view>
      </view>
    </view>

    <view v-if="repairOpen" class="sheet-mask" @click="repairOpen = false">
      <view class="sheet-panel" @click.stop>
        <view class="sheet-handle" />
        <view class="card-hd">
          <text class="card-title">园区极速报修</text>
          <view class="pill-btn soft" @click="repairOpen = false">关闭</view>
        </view>
        <view class="quick-cats">
          <view class="cat-chip" @click="rTitle = '照明灯管异常'">照明电路</view>
          <view class="cat-chip" @click="rTitle = '装卸平台/货梯异常'">货梯月台</view>
          <view class="cat-chip" @click="rTitle = '卫生间或管道漏水'">给排水</view>
        </view>
        <view class="field">
          <view class="field-label">报修内容</view>
          <input class="input" :value="rTitle" placeholder="例如：3F 东区照明灯管闪烁" @input="rTitle = $event.detail.value" />
        </view>
        <view class="field">
          <view class="field-label">具体位置</view>
          <input class="input" :value="rLocation" @input="rLocation = $event.detail.value" />
        </view>
        <view class="btn" @click="submitRepair">提交报修工单</view>
      </view>
    </view>

    <view v-if="applyType" class="sheet-mask" @click="applyType = ''">
      <view class="sheet-panel" @click.stop>
        <view class="sheet-handle" />
        <view class="card-hd">
          <text class="card-title">{{ applyMeta.title }}</text>
          <view class="pill-btn soft" @click="applyType = ''">关闭</view>
        </view>
        <view class="field">
          <view class="field-label">{{ applyMeta.contentLabel }}</view>
          <input class="input" :value="applyContent" :placeholder="applyMeta.placeholder" @input="applyContent = $event.detail.value" />
        </view>
        <view class="field">
          <view class="field-label">{{ applyMeta.timeLabel }}</view>
          <input class="input" :value="applyTime" placeholder="例如：12 月 12 日 09:00–12:00" @input="applyTime = $event.detail.value" />
        </view>
        <view class="apply-tip">{{ applyMeta.tip }}</view>
        <view class="btn" @click="submitApply">提交申请</view>
      </view>
    </view>

    <view v-if="billOpen" class="sheet-mask" @click="billOpen = false">
      <view class="sheet-panel" @click.stop>
        <view class="sheet-handle" />
        <view class="card-hd">
          <text class="card-title">{{ park.bill.month }}明细</text>
          <view class="pill-btn soft" @click="billOpen = false">关闭</view>
        </view>
        <view v-for="item in park.bill.items" :key="item.name" class="bill-item">
          <view class="bill-item-top">
            <text class="bill-name">{{ item.name }}</text>
            <text class="bill-val">¥ {{ item.amount.toLocaleString('en-US') }}</text>
          </view>
          <view class="bill-bar-bg"><view class="bill-bar-fg" :style="{ width: item.pct + '%' }" /></view>
        </view>
        <view class="btn" @click="confirmBill">确认核对账单</view>
      </view>
    </view>

    <ParkTabs current="property" :badge="s.pendingAlarms" />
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

const stepLabels = ['已报修', '已派单', '维修中', '已验收']
const APPLY = {
  decoration: {
    label: '装修动火', title: '装修 / 动火作业申请', contentLabel: '作业内容与位置', placeholder: '例如：4F 402 隔断改造，需电焊',
    timeLabel: '计划作业时间', tip: '动火作业须持证上岗、配备灭火器并安排专人监护，物业审核通过后方可施工。',
  },
  pass: {
    label: '物品放行', title: '物品出园放行申请', contentLabel: '放行物品与数量', placeholder: '例如：货架 6 组、电脑 2 台',
    timeLabel: '计划出园时间', tip: '物业审核通过后生成放行单，门岗凭放行单核对物品出园。',
  },
}

const s = computed(() => stats())
const billTotal = computed(() => Number(park.bill.total).toLocaleString('en-US') + '.00')
const repairOpen = ref(false)
const billOpen = ref(false)
const rTitle = ref('')
const rLocation = ref('A栋 3F 东区通道')
const applyType = ref('')
const applyContent = ref('')
const applyTime = ref('')
const applications = ref([])
const applyMeta = computed(() => APPLY[applyType.value] || APPLY.pass)

onLoad(query => {
  const intent = consumeIntent()
  const modal = intent?.modal || query?.modal
  if (modal === 'repair') repairOpen.value = true
  if (modal === 'bill') billOpen.value = true
})

function submitRepair() {
  if (!rTitle.value.trim()) return uni.showToast({ title: '请填写报修内容', icon: 'none' })
  park.workOrders.unshift({
    id: 'WO-' + String(Date.now()).slice(-5),
    title: rTitle.value.trim(),
    location: rLocation.value.trim() || 'A栋 公共区域',
    reporter: '园区租户',
    assignee: '待物业派单',
    eta: '预计 15 分钟响应',
    step: 0,
    createdAt: '刚刚',
  })
  rTitle.value = ''
  repairOpen.value = false
  uni.showToast({ title: '报修已提交', icon: 'success' })
}

function advance(wo) {
  if (wo.step >= 3) return
  wo.step += 1
  if (wo.step === 1) {
    wo.assignee = '工程李工'
    wo.eta = '已派单前往现场'
  } else if (wo.step === 2) {
    wo.eta = '维修处理中'
  } else {
    wo.eta = '已完成验收'
  }
  uni.showToast({ title: wo.step === 3 ? '工单已验收完工' : '工单状态已更新', icon: 'success' })
}

function scanPatrol() {
  uni.scanCode({
    success: () => uni.showToast({ title: '巡检打卡成功', icon: 'success' }),
    fail: () => {},
  })
}

function openApply(type) {
  applyType.value = type
  applyContent.value = ''
  applyTime.value = ''
}

function submitApply() {
  if (!applyContent.value.trim()) return uni.showToast({ title: '请填写' + applyMeta.value.contentLabel, icon: 'none' })
  applications.value.unshift({
    id: (applyType.value === 'decoration' ? 'ZX-' : 'FX-') + String(Date.now()).slice(-5),
    typeLabel: applyMeta.value.label,
    content: applyContent.value.trim(),
    time: applyTime.value.trim() || '时间待物业确认',
  })
  applyType.value = ''
  uni.showToast({ title: '申请已提交', icon: 'success' })
}

function confirmBill() {
  billOpen.value = false
  uni.showToast({ title: '账单已核对', icon: 'success' })
}
</script>

<style>
@import '../park.css';

.list-card { padding: 16rpx 26rpx; }
.card-hd.tight { margin-bottom: 8rpx; }
.row-t { font-size: 27rpx; font-weight: 700; color: var(--park-ink); }
.row-s { margin-top: 6rpx; font-size: 22rpx; color: var(--park-muted); }
.apply-tip { margin: 4rpx 0 8rpx; font-size: 22rpx; line-height: 1.6; color: var(--park-muted); }

.wo-meta { font-size: 22rpx; color: var(--park-muted); }
.stepper { display: grid; grid-template-columns: repeat(4, 1fr); margin: 24rpx 0 18rpx; }
.step-item { display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
.step-dot {
  width: 40rpx;
  height: 40rpx;
  border-radius: 50%;
  background: #e5e8f0;
  color: var(--park-muted);
  font-size: 20rpx;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}
.step-dot.done { background: var(--park-brand); color: #ffffff; }
.step-dot.now { background: var(--park-blue); color: #ffffff; box-shadow: 0 0 0 8rpx rgba(31, 63, 209, 0.16); }
.step-lbl { font-size: 21rpx; color: var(--park-muted); }
.step-lbl.now { color: var(--park-blue); font-weight: 700; }
.wo-foot {
  padding-top: 18rpx;
  border-top: 1rpx solid var(--park-line);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
}
.wo-eta { font-size: 23rpx; color: var(--park-muted); }

.quick-cats { display: flex; gap: 12rpx; margin-bottom: 18rpx; }
.cat-chip { padding: 10rpx 20rpx; border-radius: 999rpx; background: var(--park-blue-soft); color: var(--park-blue); font-size: 22rpx; font-weight: 600; }

.bill-item { padding: 16rpx 0; border-bottom: 1rpx solid var(--park-line); }
.bill-item-top { display: flex; justify-content: space-between; margin-bottom: 10rpx; }
.bill-name { font-size: 25rpx; color: var(--park-text-2); }
.bill-val { font-family: var(--font-display); font-size: 30rpx; color: var(--park-ink); }
.bill-bar-bg { height: 10rpx; border-radius: 999rpx; background: #eef1f6; overflow: hidden; }
.bill-bar-fg { height: 100%; border-radius: 999rpx; background: linear-gradient(90deg, #1f3fd1, #3fb8a4); }
</style>
