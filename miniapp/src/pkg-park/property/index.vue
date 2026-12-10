<template>
  <view class="page-wrap">
    <view class="top-strip">
      <view class="top-left">
        <text class="top-title">物业服务</text>
        <text v-if="me" class="pos-pill">{{ me.org }}</text>
      </view>
      <view class="pill-btn" @click="openRepair">+ 极速报修</view>
    </view>

    <view v-if="caps.bills" class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">{{ me && me.kind === 'staff' ? '全园待收账款' : '本企业待缴' }} · 元</view>
          <view class="hero-number">{{ fmtMoney(bill.unpaid) }}</view>
        </view>
        <view class="hero-pill" @click="billOpen = true">查看明细 ›</view>
      </view>
      <view class="hero-metrics">
        <view>
          <view class="hero-k"><view class="dot white" />待缴账单</view>
          <view class="hero-v">{{ unpaidBills.length }}</view>
        </view>
        <view>
          <view class="hero-k"><view class="dot teal" />逾期</view>
          <view class="hero-v">{{ bill.overdue || 0 }}</view>
        </view>
        <view>
          <view class="hero-k"><view class="dot dim" />进行中工单</view>
          <view class="hero-v">{{ openOrders }}</view>
        </view>
      </view>
    </view>
    <view v-else class="hero-card">
      <image class="hero-mark" src="/static/icons/hero-di.png" mode="aspectFit" />
      <view class="hero-head">
        <view>
          <view class="hero-tag">进行中工单 · 单</view>
          <view class="hero-number">{{ openOrders }}</view>
        </view>
        <view class="hero-pill" @click="openRepair">新增报修 ›</view>
      </view>
      <view class="hero-metrics">
        <view><view class="hero-k"><view class="dot white" />待派单</view><view class="hero-v">{{ countStatus(1) }}</view></view>
        <view><view class="hero-k"><view class="dot teal" />处理中</view><view class="hero-v">{{ countStatus(2) + countStatus(3) }}</view></view>
        <view><view class="hero-k"><view class="dot dim" />待验收</view><view class="hero-v">{{ countStatus(4) }}</view></view>
      </view>
    </view>

    <view class="card">
      <view class="dock-grid">
        <view class="dock-item" @click="openRepair">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-check.png" mode="aspectFit" /></view>
          <text class="dock-label">极速报修</text>
        </view>
        <view v-if="canApply('decoration')" class="dock-item" @click="openApply('decoration')">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-building.png" mode="aspectFit" /></view>
          <text class="dock-label">装修报批</text>
        </view>
        <view v-if="canApply('hotwork')" class="dock-item" @click="openApply('hotwork')">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-shield.png" mode="aspectFit" /></view>
          <text class="dock-label">动火作业</text>
        </view>
        <view v-if="canApply('pass')" class="dock-item" @click="openApply('pass')">
          <view class="dock-ico-wrap"><image class="dock-img" src="/static/icons/list-card.png" mode="aspectFit" /></view>
          <text class="dock-label">物品放行</text>
        </view>
      </view>
    </view>

    <view v-if="applications.length" class="card list-card">
      <view class="card-hd tight">
        <text class="card-title">{{ me && me.kind === 'staff' ? '待审批申请' : '我的申请' }}</text>
        <text class="tag">{{ applications.length }} 条</text>
      </view>
      <view v-for="a in applications" :key="a.key" class="row">
        <view>
          <view class="row-t">{{ a.type }} · {{ a.content }}</view>
          <view class="row-s">{{ a.no }}{{ a.area ? ' · ' + a.area : '' }}{{ a.date ? ' · ' + a.date : '' }}{{ me && me.kind === 'staff' && a.org ? ' · ' + a.org : '' }}</view>
        </view>
        <text :class="['tag', a.pending ? 'warn' : 'ok']">{{ a.status }}</text>
      </view>
    </view>

    <view class="section-head">
      <text class="section-title">{{ me && me.kind === 'staff' ? '进行中工单' : '我的报修' }}</text>
      <text class="section-link" @click="openRepair">新增报修 ›</text>
    </view>
    <view v-for="wo in orders" :key="wo.id" class="card">
      <view class="card-hd tight">
        <text class="card-title">{{ wo.title }}</text>
        <text :class="['tag', wo.status >= 5 ? 'ok' : (wo.status === 4 ? 'warn' : '')]">{{ ORDER_STATUS[wo.status] }}</text>
      </view>
      <view class="wo-meta">{{ wo.code }}{{ wo.location ? ' · ' + wo.location : '' }} · {{ fmtTime(wo.createTime) }}{{ me && me.kind === 'staff' && wo.reporter ? ' · ' + wo.reporter : '' }}</view>
      <view v-if="wo.status <= 5" class="stepper">
        <view v-for="(lbl, idx) in stepLabels" :key="idx" class="step-item">
          <view :class="['step-dot', idx < step(wo) ? 'done' : (idx === step(wo) ? 'now' : '')]">{{ idx < step(wo) ? '✓' : idx + 1 }}</view>
          <text :class="['step-lbl', idx === step(wo) ? 'now' : '']">{{ lbl }}</text>
        </view>
      </view>
      <view class="wo-foot">
        <text class="wo-eta">{{ wo.assignee ? '处理人：' + wo.assignee : (wo.status === 1 ? '等待物业派单' : '') }}</text>
        <view v-if="wo.canVerify" class="pill-btn soft" @click="verify(wo)">确认验收</view>
      </view>
    </view>
    <view v-if="loaded && !orders.length" class="card empty">暂无工单，遇到问题可点“极速报修”。</view>

    <view v-if="repairOpen" class="sheet-mask" @click="repairOpen = false">
      <view class="sheet-panel" @click.stop>
        <view class="sheet-handle" />
        <view class="card-hd">
          <text class="card-title">园区极速报修</text>
          <view class="pill-btn soft" @click="repairOpen = false">关闭</view>
        </view>
        <view class="quick-cats">
          <view v-for="c in CATS" :key="c" :class="['cat-chip', rCategory === c ? 'cat-on' : '']" @click="rCategory = rCategory === c ? '' : c">{{ c }}</view>
        </view>
        <view class="field">
          <view class="field-label">报修内容</view>
          <input class="input" :value="rTitle" maxlength="100" placeholder="例如：3F 东区照明灯管闪烁" @input="rTitle = $event.detail.value" />
        </view>
        <view class="field">
          <view class="field-label">具体位置</view>
          <input class="input" :value="rLocation" maxlength="100" placeholder="例如：A栋 3F 东区通道" @input="rLocation = $event.detail.value" />
        </view>
        <view class="field urgent-row">
          <view class="field-label">紧急报修</view>
          <switch :checked="rUrgent" color="#1f3fd1" @change="rUrgent = $event.detail.value" />
        </view>
        <view class="btn" @click="submitRepair">{{ busy ? '提交中…' : '提交报修工单' }}</view>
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
          <input class="input" :value="aContent" maxlength="200" :placeholder="applyMeta.placeholder" @input="aContent = $event.detail.value" />
        </view>
        <view v-if="applyType === 'pass'" class="grid-2">
          <view class="field">
            <view class="field-label">数量（选填）</view>
            <input class="input" type="number" :value="aQty" placeholder="如：6" @input="aQty = $event.detail.value" />
          </view>
          <view class="field">
            <view class="field-label">运输车牌（选填）</view>
            <input class="input" :value="aPlate" placeholder="如：粤A·86K29" @input="aPlate = $event.detail.value" />
          </view>
        </view>
        <view v-else class="field">
          <view class="field-label">作业区域</view>
          <input class="input" :value="aArea" maxlength="100" placeholder="如：A栋 4F 402" @input="aArea = $event.detail.value" />
        </view>
        <view class="grid-2">
          <view class="field">
            <view class="field-label">{{ applyType === 'pass' ? '出园日期' : '开始日期' }}</view>
            <picker mode="date" :start="todayStr" :value="aStart" @change="aStart = $event.detail.value">
              <view class="input picker-val">{{ aStart }} ▾</view>
            </picker>
          </view>
          <view v-if="applyType !== 'pass'" class="field">
            <view class="field-label">结束日期</view>
            <picker mode="date" :start="aStart" :value="aEnd" @change="aEnd = $event.detail.value">
              <view class="input picker-val">{{ aEnd }} ▾</view>
            </picker>
          </view>
        </view>
        <view class="apply-tip">{{ applyMeta.tip }}</view>
        <view class="btn" @click="submitApply">{{ busy ? '提交中…' : '提交申请' }}</view>
      </view>
    </view>

    <view v-if="billOpen" class="sheet-mask" @click="billOpen = false">
      <view class="sheet-panel" @click.stop>
        <view class="sheet-handle" />
        <view class="card-hd">
          <text class="card-title">{{ me && me.kind === 'staff' ? '待收账单' : '账单明细' }}</text>
          <view class="pill-btn soft" @click="billOpen = false">关闭</view>
        </view>
        <scroll-view scroll-y class="bill-scroll">
          <view v-for="b in bill.bills || []" :key="b.id" class="bill-item">
            <view class="bill-item-top">
              <text class="bill-name">{{ me && me.kind === 'staff' ? b.tenantName + ' · ' : '' }}{{ b.feeType || '费用' }}{{ b.periodStart ? ' · ' + b.periodStart + (b.periodEnd ? ' 至 ' + b.periodEnd : '') : '' }}</text>
              <text class="bill-val">¥ {{ fmtMoney(b.status === 5 ? b.amount : b.outstanding) }}</text>
            </view>
            <view class="bill-sub">
              <text :class="['tag', b.status === 5 ? 'ok' : (b.status === 6 ? 'danger' : 'warn')]">{{ b.statusLabel }}</text>
              <text>{{ b.dueDate ? '缴费期限 ' + b.dueDate : '' }}{{ Number(b.lateFee) > 0 ? ' · 含滞纳金 ¥' + fmtMoney(b.lateFee) : '' }}</text>
            </view>
          </view>
          <view v-if="!(bill.bills || []).length" class="empty">暂无账单</view>
        </scroll-view>
        <view class="apply-tip">如需缴费或对账单有疑问，请联系园区物业财务。</view>
      </view>
    </view>

    <ParkTabs current="property" />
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
import { park, api, caps, ensureLogin, consumeIntent, fmtTime, fmtMoney, today, ORDER_STATUS } from '../store'

const stepLabels = ['已报修', '已派单', '维修中', '待验收', '已完成']
const CATS = ['照明电路', '货梯月台', '给排水', '门禁消防', '其他']
const APPLY = {
  decoration: {
    title: '装修报批申请', contentLabel: '装修内容', placeholder: '例如：402 隔断改造、地面翻新',
    tip: '提交后由物业审批，审批通过后方可进场施工。',
  },
  hotwork: {
    title: '动火作业申请', contentLabel: '动火作业内容', placeholder: '例如：货架加固电焊作业',
    tip: '动火作业须持证上岗、配备灭火器并安排专人监护，物业审批通过后方可施工。',
  },
  pass: {
    title: '物品出园放行申请', contentLabel: '放行物品', placeholder: '例如：货架、办公电脑',
    tip: '提交后生成放行单，门岗凭放行单核对物品出园。',
  },
}

const me = computed(() => park.me)
const orders = ref([])
const applications = ref([])
const bill = ref({})
const loaded = ref(false)
const busy = ref(false)
const openOrders = computed(() => orders.value.filter(o => o.status >= 1 && o.status <= 4).length)
const unpaidBills = computed(() => (bill.value.bills || []).filter(b => [3, 4, 6].includes(b.status)))
const countStatus = s => orders.value.filter(o => o.status === s).length
const step = wo => Math.min(4, Math.max(0, (wo.status || 1) - 1))
// 租户都可申请；员工须有后台对应审批菜单权限（与接口口径一致）。
const canApply = type => me.value?.kind === 'tenant' || (type === 'pass' ? caps.value.passAll : caps.value.decorationAll)

const repairOpen = ref(false)
const billOpen = ref(false)
const rTitle = ref(''), rLocation = ref(''), rCategory = ref(''), rUrgent = ref(false)
const todayStr = today()
const applyType = ref('')
const aContent = ref(''), aArea = ref(''), aQty = ref(''), aPlate = ref(''), aStart = ref(todayStr), aEnd = ref(todayStr)
const applyMeta = computed(() => APPLY[applyType.value] || APPLY.pass)
let pendingModal = ''

onLoad(query => {
  const intent = consumeIntent()
  pendingModal = intent?.modal || query?.modal || ''
})

async function load() {
  try {
    if (!(await ensureLogin())) return
    const [wo, ap, b] = await Promise.all([
      api.get('/workorders'),
      api.get('/applications'),
      caps.value.bills ? api.get('/bills') : Promise.resolve({}),
    ])
    orders.value = wo; applications.value = ap; bill.value = b
    if (pendingModal === 'repair') repairOpen.value = true
    if (pendingModal === 'bill' && caps.value.bills) billOpen.value = true
    if (pendingModal === 'apply' && canApply('decoration')) openApply('decoration')
    pendingModal = ''
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { loaded.value = true; uni.stopPullDownRefresh() }
}
onShow(load)
onPullDownRefresh(load)

function openRepair() { repairOpen.value = true }

async function submitRepair() {
  if (busy.value) return
  if (!rTitle.value.trim()) return uni.showToast({ title: '请填写报修内容', icon: 'none' })
  busy.value = true
  try {
    const r = await api.post('/repairs', {
      title: rTitle.value.trim(), location: rLocation.value.trim(), category: rCategory.value, urgent: rUrgent.value,
    })
    rTitle.value = ''; rUrgent.value = false
    repairOpen.value = false
    uni.showToast({ title: '已提交 ' + r.code, icon: 'none' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { busy.value = false }
}

async function verify(wo) {
  const scores = [5, 4, 3, 2, 1]
  try {
    const { tapIndex } = await uni.showActionSheet({ itemList: ['非常满意', '满意', '一般', '不满意', '很不满意'] })
    await api.post(`/workorders/${wo.id}/verify`, { score: scores[tapIndex] })
    uni.showToast({ title: '已确认验收', icon: 'success' })
    load()
  } catch (_) { /* 取消选择或提示已由请求层弹出 */ }
}

function openApply(type) {
  applyType.value = type
  aContent.value = ''; aArea.value = ''; aQty.value = ''; aPlate.value = ''
  aStart.value = todayStr; aEnd.value = todayStr
}

async function submitApply() {
  if (busy.value) return
  if (!aContent.value.trim()) return uni.showToast({ title: '请填写' + applyMeta.value.contentLabel, icon: 'none' })
  busy.value = true
  try {
    const r = await api.post('/applications', {
      type: applyType.value, content: aContent.value.trim(), area: aArea.value.trim(),
      qty: aQty.value, plateNo: aPlate.value.trim(), startDate: aStart.value,
      endDate: applyType.value === 'pass' ? '' : aEnd.value,
    })
    applyType.value = ''
    uni.showToast({ title: '已提交 ' + r.no, icon: 'none' })
    load()
  } catch (_) { /* 提示已由请求层弹出 */ }
  finally { busy.value = false }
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
.stepper { display: grid; grid-template-columns: repeat(5, 1fr); margin: 24rpx 0 18rpx; }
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

.quick-cats { display: flex; flex-wrap: wrap; gap: 12rpx; margin-bottom: 18rpx; }
.cat-on { background: var(--park-blue); color: #ffffff; }
.grid-2 { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14rpx; }
.picker-val { line-height: 78rpx; }
.urgent-row { display: flex; align-items: center; justify-content: space-between; }
.empty { padding: 28rpx; text-align: center; color: #8a94aa; font-size: 26rpx; }
.bill-scroll { max-height: 760rpx; }
.bill-sub { display: flex; align-items: center; gap: 12rpx; margin-top: 8rpx; font-size: 22rpx; color: var(--park-muted); }
.cat-chip { padding: 10rpx 20rpx; border-radius: 999rpx; background: var(--park-blue-soft); color: var(--park-blue); font-size: 22rpx; font-weight: 600; }

.bill-item { padding: 16rpx 0; border-bottom: 1rpx solid var(--park-line); }
.bill-item-top { display: flex; justify-content: space-between; margin-bottom: 10rpx; }
.bill-name { font-size: 25rpx; color: var(--park-text-2); }
.bill-val { font-family: var(--font-display); font-size: 30rpx; color: var(--park-ink); }
.bill-bar-bg { height: 10rpx; border-radius: 999rpx; background: #eef1f6; overflow: hidden; }
.bill-bar-fg { height: 100%; border-radius: 999rpx; background: linear-gradient(90deg, #1f3fd1, #3fb8a4); }
</style>
