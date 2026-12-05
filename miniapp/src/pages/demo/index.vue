<template>
  <view class="page-wrap demo-page">
    <!-- 顶部轻量体验提示条 -->
    <view class="demo-topbar">
      <view class="demo-mode">
        <view class="demo-live-dot" />
        <text>演示示例数据 · 登录后使用真实业务功能</text>
      </view>
      <button class="demo-exit" @click="exit">返回登录</button>
    </view>

    <!-- 角色分段切换 -->
    <view class="seg-control demo-role-switch">
      <button :class="['seg-item', { active: role === 'partner' }]" @click="setRole('partner')">全民营销</button>
      <button :class="['seg-item', { active: role === 'warehouse' }]" @click="setRole('warehouse')">云仓商家</button>
    </view>

    <!-- 胶囊子导航 -->
    <scroll-view class="demo-nav" scroll-x :show-scrollbar="false">
      <view class="demo-nav-content">
        <view v-for="item in sections" :key="item.key" :class="['demo-nav-pill', { active: section === item.key }]" @click="setSection(item.key)">
          <text>{{ item.label }}</text>
        </view>
      </view>
    </scroll-view>

    <!-- 全民营销伙伴端演示 -->
    <template v-if="role === 'partner'">
      <view v-if="section === 'home'">
        <!-- 核心资产可视化主卡 -->
        <view class="card hero-card demo-asset-hero">
          <view class="asset-top">
            <view>
              <view class="hero-label">累计收益（元 · 示例）</view>
              <view class="hero-number">12,860.50</view>
            </view>
            <view class="settle-chip pressable" @click="openWithdraw">结算支取 ›</view>
          </view>
          <view class="demo-stack-bar">
            <view class="bar-seg avail" style="width: 64%" />
            <view class="bar-seg frozen" style="width: 18%" />
            <view class="bar-seg settled" style="width: 18%" />
          </view>
          <view class="asset-foot">
            <view class="asset-col"><text class="asset-k"><text class="d-dot avail" />可支取</text><text class="asset-v">{{ money(available) }}</text></view>
            <view class="asset-col"><text class="asset-k"><text class="d-dot frozen" />冻结中</text><text class="asset-v">2,320.00</text></view>
            <view class="asset-col"><text class="asset-k"><text class="d-dot month" />本月环比</text><text class="asset-v">+18.6%</text></view>
          </view>
        </view>

        <!-- 3 列经营脉搏 -->
        <view class="pulse-grid">
          <view class="pulse-card pressable" @click="setSection('customers')">
            <view class="caption">有效客户</view>
            <view class="pulse-v primary">28</view>
            <view class="pulse-sub">6 家锁定 ›</view>
          </view>
          <view class="pulse-card pressable" @click="setSection('income')">
            <view class="caption">本月预计</view>
            <view class="pulse-v">¥3.2k</view>
            <view class="pulse-sub">双轨计佣 ›</view>
          </view>
          <view class="pulse-card pressable" @click="setSection('team')">
            <view class="caption">团队成员</view>
            <view class="pulse-v">12</view>
            <view class="pulse-sub">P3 顾问 ›</view>
          </view>
        </view>

        <!-- 高频主操作栏 -->
        <view class="demo-cta-bar">
          <button class="demo-cta-main" @click="showAdd = true">＋ 推荐新客户</button>
          <button class="demo-cta-sub" @click="openWithdraw">结算支取</button>
        </view>

        <!-- 近 7 日发货趋势微可视化 -->
        <view class="card mini-viz">
          <view class="viz-head">
            <view class="title">客户发货趋势（近 7 日示例）</view>
            <text class="tag ok">日均 136 单</text>
          </view>
          <view class="mini-bars">
            <view v-for="b in demoTrendBars" :key="b.day" class="mini-bar-col">
              <view class="mini-bar-num">{{ b.val }}</view>
              <view class="mini-bar-fill" :class="{ peak: b.peak }" :style="{ height: b.h + 'rpx' }" />
              <view class="mini-bar-day">{{ b.day }}</view>
            </view>
          </view>
        </view>

        <!-- 无框双色矢量工具栏 -->
        <view class="card dock-card">
          <view class="dock-grid">
            <view v-for="item in partnerActions" :key="item.key" class="dock-item pressable" @click="setSection(item.key)">
              <image class="dock-svg" :src="item.iconSrc" mode="aspectFit" />
              <view class="dock-label">{{ item.label }}</view>
            </view>
          </view>
        </view>

        <!-- 最近动态 -->
        <view class="section-head"><text class="section-title">最近动态</text><text class="caption">示例记录</text></view>
        <view class="card list-pad">
          <view v-for="item in partnerActivity" :key="item.title" class="row act-row">
            <view class="act-left">
              <view class="act-dot" />
              <view class="act-main"><view class="act-title">{{ item.title }}</view><view class="caption">{{ item.time }}</view></view>
            </view>
            <view class="act-amt">{{ item.amount }}</view>
          </view>
        </view>
      </view>

      <!-- 客户列表 -->
      <view v-else-if="section === 'customers'">
        <view class="card pipe-card">
          <view class="pipe-top">
            <view><view class="title">我的客户</view><view class="caption">共 {{ partnerCustomers.length }} 位演示客户</view></view>
            <button class="mini-pill-btn" @click="showAdd = true">＋ 新推荐</button>
          </view>
          <view class="caption" style="margin-top:10rpx">演示提交只会新增到当前页面，退出后自动清空。</view>
        </view>
        <view v-for="customer in partnerCustomers" :key="customer.id" class="card cust-card pressable" @click="selectedCustomer = customer; section = 'customer-detail'">
          <view class="cust-top">
            <view class="cust-avatar">{{ customer.name.slice(0, 1) }}</view>
            <view class="cust-main">
              <view class="cust-name">{{ customer.name }}</view>
              <view class="caption">{{ customer.contact }} · {{ customer.phone }}</view>
            </view>
            <text :class="['tag', customer.statusTone === 'ok' ? 'ok' : customer.statusTone === 'gold' ? 'warn' : '']">{{ customer.status }}</text>
          </view>
          <view class="cust-meta caption">
            <text>{{ customer.service }} · {{ customer.lock }}</text>
            <text class="section-link">详情 ›</text>
          </view>
        </view>
        <view v-if="!partnerCustomers.length" class="card list-empty">还没有演示客户，点击右上角新增一条。</view>
      </view>

      <!-- 客户详情 -->
      <view v-else-if="section === 'customer-detail' && selectedCustomer">
        <view class="card hero-card">
          <view class="detail-top">
            <view>
              <view class="hero-title">{{ selectedCustomer.name }}</view>
              <view class="hero-subtitle">{{ selectedCustomer.contact }} · {{ selectedCustomer.phone }}</view>
            </view>
            <button class="back-pill" @click="section = 'customers'">‹ 列表</button>
          </view>
          <view class="hero-meta" style="margin-top:18rpx">
            <text class="hero-meta-item">{{ selectedCustomer.status }}</text>
            <text class="hero-meta-item">{{ selectedCustomer.lock }}</text>
          </view>
        </view>
        <view class="card">
          <view class="row"><text class="caption">需求类型</text><text class="val-strong">{{ selectedCustomer.service }}</text></view>
          <view class="row"><text class="caption">跟进阶段</text><text class="val-strong">{{ selectedCustomer.stage }}</text></view>
          <view class="row"><text class="caption">更新时间</text><text class="val-strong">{{ selectedCustomer.updated }}</text></view>
          <button class="btn" @click="advanceCustomer(selectedCustomer)">更新跟进进度</button>
        </view>
      </view>

      <!-- 收益明细 -->
      <view v-else-if="section === 'income'">
        <view class="card hero-card">
          <view class="asset-top">
            <view>
              <view class="hero-label">可支取余额（元 · 示例）</view>
              <view class="hero-number">{{ money(available) }}</view>
            </view>
            <view class="settle-chip pressable" @click="openWithdraw">申请结算支取</view>
          </view>
          <view class="hero-subtitle">园区签按单计佣 / 云仓直签按实收平台费计佣（平台保底留存 5%，个人分配上限 95%）。</view>
        </view>
        <view class="card list-pad">
          <view v-for="item in partnerIncome" :key="item.title" class="row">
            <view class="act-main"><view class="act-title">{{ item.title }}</view><view class="caption">{{ item.time }}</view></view>
            <view class="income-val">+{{ item.amount }}</view>
          </view>
        </view>
        <view v-if="withdrawals.length" class="card list-pad">
          <view class="title" style="padding: 16rpx 0 8rpx">结算支取记录（示例）</view>
          <view v-for="item in withdrawals" :key="item.id" class="row">
            <view class="act-main"><view class="act-title">结算支取到 {{ item.account }}</view><view class="caption">{{ item.time }}</view></view>
            <view style="text-align:right"><view class="money">-{{ money(item.amount) }}</view><view class="caption">{{ item.status }}</view></view>
          </view>
        </view>
      </view>

      <!-- 我的团队 -->
      <view v-else-if="section === 'team'">
        <view class="card hero-card team-hero">
          <view class="team-badge">P3</view>
          <view>
            <view class="hero-title" style="font-size:32rpx">P3 团队伙伴（示例）</view>
            <view class="hero-subtitle">称号由所属 P4 设置，每单金额按客户或合同方案约定（平台保底留存 5%）</view>
          </view>
        </view>
        <view class="card list-pad">
          <view v-for="member in partnerTeam" :key="member.name" class="row">
            <view class="act-left">
              <view class="team-avatar">{{ member.name.slice(0, 1) }}</view>
              <view class="act-main"><view class="act-title">{{ member.name }}</view><view class="caption">{{ member.position }} · {{ member.customers }} 位客户</view></view>
            </view>
            <text class="tag">{{ member.score }}</text>
          </view>
        </view>
      </view>

      <!-- 消息通知 -->
      <view v-else>
        <view class="card list-pad">
          <view v-for="item in partnerNotices" :key="item.title" class="row notice-row">
            <view class="notice-dot" :class="item.tone" />
            <view class="act-main">
              <view class="act-title">{{ item.title }}</view>
              <view class="caption">{{ item.time }}</view>
              <view class="notice-copy">{{ item.copy }}</view>
            </view>
          </view>
        </view>
      </view>
    </template>

    <!-- 云仓商家端演示 -->
    <template v-else>
      <WarehouseDashboard v-if="section === 'home'" :profile="warehouseProfile" :stats="warehouseMetrics" @open="openWarehousePreview" />
      <view v-else-if="section === 'warehouse-feature'" class="card">
        <view class="title">{{ previewFeature.title }}</view>
        <view class="caption" style="margin-bottom:14rpx">示例资料</view>
        <view class="row" v-for="field in previewFeature.fields" :key="field[0]"><text class="caption">{{ field[0] }}</text><text class="val-strong">{{ field[1] }}</text></view>
        <button class="btn secondary" @click="setSection('home')">返回云仓看板</button>
      </view>

      <view v-else-if="section === 'orders'">
        <view class="card"><view class="caption">数据来源：云山发货量同步 / 通用 ERP Webhook 接入。</view></view>
        <view v-for="order in warehouseOrders" :key="order.id" class="card order-card">
          <view class="pipe-top"><view class="act-title tabular">{{ order.id }}</view><text :class="['tag', order.tone === 'ok' ? 'ok' : order.tone === 'gold' ? 'warn' : '']">{{ order.status }}</text></view>
          <view class="order-metrics">
            <view><text class="caption">客户</text><view class="val-strong">{{ order.customer }}</view></view>
            <view><text class="caption">发货票数</text><view class="val-strong tabular">{{ order.count }} 单</view></view>
            <view><text class="caption">同步时间</text><view class="val-strong tabular">{{ order.time }}</view></view>
          </view>
          <view v-if="openOrder === order.id" class="order-detail">
            <view class="row"><text class="caption">接入来源</text><text class="val-strong">{{ order.source }}</text></view>
            <view class="row"><text class="caption">物流单号</text><text class="val-strong">{{ order.waybill }}</text></view>
            <view class="row"><text class="caption">计佣口径</text><text class="val-strong">{{ order.rule }}</text></view>
          </view>
          <button class="btn ghost" @click="openOrder = openOrder === order.id ? '' : order.id">{{ openOrder === order.id ? '收起详情' : '查看订单详情' }}</button>
        </view>
      </view>

      <view v-else-if="section === 'erp'">
        <view class="card"><view class="caption">支持云山发货量同步 / 通用 ERP Webhook 接入；沙箱联调通过后联系园区后台切换正式环境并配置货主编码映射。</view></view>
        <view class="card list-pad">
          <view v-for="item in warehouseErp" :key="item.name" class="row">
            <view class="act-left">
              <image class="erp-svg" :src="item.iconSrc" mode="aspectFit" />
              <view class="act-main"><view class="act-title">{{ item.name }}</view><view class="caption">{{ item.desc }}</view></view>
            </view>
            <text :class="['tag', item.tone === 'ok' ? 'ok' : item.tone === 'gold' ? 'warn' : '']">{{ item.status }}</text>
          </view>
        </view>
        <view v-if="erpKey" class="card"><view class="title">演示沙箱凭证</view><view class="row"><text class="caption">应用编号</text><text class="val-strong tabular">{{ erpKey }}</text></view><view class="caption">仅用于当前演示页面，不能用于真实接口签名。</view></view>
        <view style="margin: 0 24rpx"><button class="btn" @click="createErpKey">生成演示沙箱凭证</button></view>
      </view>

      <view v-else-if="section === 'settlement'">
        <view class="card hero-card settle-wh-hero">
          <view class="hero-label">待确认金额（示例）</view>
          <view class="hero-number">¥ {{ settlementPending ? '86,420.00' : '0.00' }}</view>
          <view class="hero-subtitle">已确认 ¥ {{ settlementPending ? '248,600.00' : '335,020.00' }} · 园区签按单计佣 / 云仓直签按实收平台费计佣</view>
        </view>
        <view class="card list-pad">
          <view v-for="item in warehouseSettlement" :key="item.title" class="row">
            <view class="act-main"><view class="act-title">{{ item.title }}</view><view class="caption">{{ item.time }}</view></view>
            <view style="text-align:right"><view class="money">{{ item.amount }}</view><view class="caption">{{ item.status }}</view></view>
          </view>
        </view>
        <view style="margin: 0 24rpx"><button class="btn" @click="confirmSettlement">确认结算</button></view>
      </view>

      <view v-else-if="section === 'onboarding'">
        <view class="card">
          <view class="pipe-top" style="margin-bottom:18rpx"><view class="title">加盟进度</view><text class="tag ok">{{ onboardingDoneCount }} / {{ warehouseTimeline.length }} 已完成</text></view>
          <view v-for="item in warehouseTimeline" :key="item.title" class="timeline-row">
            <view :class="['timeline-dot', item.done ? 'done' : '']">{{ item.done ? '✓' : item.index }}</view>
            <view class="act-main"><view class="act-title">{{ item.title }}</view><view class="caption">{{ item.desc }}</view></view>
            <text :class="['caption', item.done ? 'done-text' : '']">{{ item.done ? '已完成' : '待处理' }}</text>
          </view>
          <button class="btn" @click="advanceOnboarding">模拟推进下一步</button>
        </view>
      </view>

      <view v-else>
        <view class="card list-pad">
          <view v-for="item in warehouseNotices" :key="item.title" class="row notice-row">
            <view class="notice-dot" :class="item.tone" />
            <view class="act-main"><view class="act-title">{{ item.title }}</view><view class="caption">{{ item.time }}</view><view class="notice-copy">{{ item.copy }}</view></view>
          </view>
        </view>
      </view>
    </template>

    <!-- 底部安全说明 -->
    <view class="card demo-boundary">
      <view class="boundary-title">演示示例数据 · 登录后使用真实业务功能</view>
      <view class="caption" style="margin-top:6rpx">不会访问或修改真实账号、客户、订单与收益。当前为体验模式，不会提交数据，退出后自动清空。</view>
    </view>

    <!-- 底部弹窗：模拟结算支取 -->
    <view v-if="showWithdraw" class="demo-sheet-mask" @click="showWithdraw = false">
      <view class="demo-sheet" @click.stop>
        <view class="sheet-handle" />
        <view class="title">模拟申请结算支取</view>
        <view class="caption sheet-note">可支取 ¥ {{ money(available) }}，当前为体验模式，不会提交数据。</view>
        <view class="row"><text class="caption">到账账户</text><text class="val-strong">演示银行卡（尾号 8888）</text></view>
        <input class="input" v-model="withdrawAmount" type="digit" placeholder="结算支取金额（元）*" />
        <button class="btn" @click="submitWithdraw">确认结算支取</button>
        <button class="sheet-cancel" @click="showWithdraw = false">取消</button>
      </view>
    </view>

    <!-- 底部弹窗：模拟推荐客户 -->
    <view v-if="showAdd" class="demo-sheet-mask" @click="showAdd = false">
      <view class="demo-sheet" @click.stop>
        <view class="sheet-handle" />
        <view class="title">模拟推荐客户</view>
        <view class="caption sheet-note">演示数据只在当前页面有效，退出后自动清空。</view>
        <input class="input" v-model="form.name" placeholder="客户公司 / 店铺名称 *" />
        <input class="input" v-model="form.contact" placeholder="联系人" />
        <input class="input" v-model="form.phone" type="number" maxlength="11" placeholder="联系手机 *" />
        <button class="btn" @click="submitDemo">加入演示客户</button>
        <button class="sheet-cancel" @click="showAdd = false">取消</button>
      </view>
    </view>

    <view v-if="notice" class="demo-toast">{{ notice }}</view>
  </view>
</template>

<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import { computed, reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import WarehouseDashboard from '@/components/WarehouseDashboard.vue'

const role = ref('partner')
const section = ref('home')
const selectedCustomer = ref(null)
const showAdd = ref(false)
const notice = ref('')
const form = reactive({ name: '', contact: '', phone: '' })
const available = ref(8240)
const withdrawals = ref([])
const showWithdraw = ref(false)
const withdrawAmount = ref('')
const openOrder = ref('')
const erpKey = ref('')
const STAGES = [
  { stage: '待首次沟通', status: '待跟进', statusTone: 'gold' }, { stage: '方案确认', status: '跟进中', statusTone: 'blue' },
  { stage: '报价确认', status: '跟进中', statusTone: 'blue' }, { stage: '合同生效', status: '已签约', statusTone: 'ok' },
]

const partnerSections = [
  { key: 'home', label: '工作台' }, { key: 'customers', label: '客户' },
  { key: 'income', label: '收益' }, { key: 'team', label: '团队' }, { key: 'notices', label: '消息' },
]
const warehouseSections = [
  { key: 'home', label: '看板' }, { key: 'orders', label: '订单' },
  { key: 'erp', label: 'ERP' }, { key: 'settlement', label: '结算' }, { key: 'onboarding', label: '加盟' }, { key: 'notices', label: '消息' },
]
const demoTrendBars = [
  { day: '周一', val: 98, h: 66 }, { day: '周二', val: 124, h: 84 }, { day: '周三', val: 112, h: 76 },
  { day: '周四', val: 168, h: 114 }, { day: '周五', val: 192, h: 130, peak: true }, { day: '周六', val: 132, h: 90 }, { day: '今日', val: 126, h: 86 },
]
const settlementPending = computed(() => warehouseSettlement.some(item => item.status === '待确认'))
const onboardingDoneCount = computed(() => warehouseTimeline.filter(item => item.done).length)
const sections = computed(() => role.value === 'partner' ? partnerSections : warehouseSections)
const warehouseProfile = { warehouseName: '星河智能仓（示例）', warehouseRole: 'owner', isOwner: true, profileComplete: true }
const warehouseMetrics = { joinStatus: 5, orderMode: 'yunshan', customerCount: 8, pendingCustomers: 2, todayOrders: 126, monthOrders: 2680 }
const previewFeature = ref(null)
const previews = {
  'warehouse-profile': { title:'云仓信息', fields:[['云仓','星河智能仓'],['对接人','周经理']] },
  'warehouse-customers': { title:'客户承接', fields:[['远山生活','已承接 · 价格谈判'],['拾光家居','待确认']] },
  'warehouse-rate-card': { title:'报价体系', fields:[['快递承运商','中通快递'],['首档重量','0–0.3 kg'],['仓内服务','入库、拣货、打包']] },
  'warehouse-staff': { title:'业务员管理', fields:[['周宁','服务中 · 5 家客户'],['林晓','服务中 · 3 家客户']] },
  'warehouse-protection': { title:'保护白名单', fields:[['品牌','远山生活'],['归属','星河智能仓']] },
  'warehouse-contracts': { title:'合同与协议', fields:[['远山生活仓配协议','履约中'],['拾光家居仓配协议','待签署']] },
  'account-security': { title:'账号与密码', fields:[['身份','演示主账号'],['登录手机','138****0000']] }
}
function openWarehousePreview(page) {
  const map = { 'warehouse-orders':'orders','warehouse-erp':'erp','warehouse-settlement':'settlement','warehouse-onboarding':'onboarding','warehouse-apply':'onboarding','warehouse-notice':'notices' }
  if (map[page]) return setSection(map[page])
  if (previews[page]) { previewFeature.value = previews[page]; setSection('warehouse-feature') }
}
onLoad(options => { if (options?.role === 'warehouse') setRole('warehouse') })
const partnerActions = [
  { key: 'customers', label: '推荐客户', iconSrc: '/static/icons/role-partner.png' },
  { key: 'income', label: '收益明细', iconSrc: '/static/icons/dock-wallet.png' },
  { key: 'team', label: '我的团队', iconSrc: '/static/icons/dock-team.png' },
  { key: 'notices', label: '消息通知', iconSrc: '/static/icons/dock-bell.png' },
]
const partnerActivity = [
  { title: '客户「远山生活」进入跟进阶段', time: '今天 10:24', amount: '跟进更新' },
  { title: '园区签客户按单计佣入账（示例）', time: '昨天 16:08', amount: '+1,280.00' },
  { title: '云仓直签实收平台费计佣入账（示例）', time: '9 月 26 日', amount: '+860.00' },
]
const partnerIncome = [
  { title: '远山生活 · 园区签按单计佣', time: '今天 10:24 · 可结算', amount: '1,280.00' },
  { title: '拾光家居 · 云仓直签按实收平台费计佣', time: '昨天 16:08 · 冻结中', amount: '860.00' },
  { title: '禾木食品 · 园区签按单计佣', time: '9 月 25 日 · 已结算', amount: '560.00' },
]
const partnerTeam = [
  { name: '林晓', position: 'P2 伙伴', customers: 8, score: 'P2' }, { name: '周宁', position: 'P1 伙伴', customers: 4, score: 'P1' },
  { name: '陈宇', position: 'P1 伙伴', customers: 3, score: 'P1' }, { name: '赵可', position: 'P1 伙伴', customers: 2, score: 'P1' },
]
const partnerNotices = [
  { title: '客户「远山生活」跟进状态更新', time: '今天 10:24', copy: '客户已完成初次沟通，进入方案确认阶段。', tone: 'blue' },
  { title: '双轨绩效核算说明（示例）', time: '昨天 09:00', copy: '园区签按单计佣 / 云仓直签按实收平台费计佣，月底统一对账结算。', tone: 'gold' },
  { title: '团队新成员加入', time: '9 月 26 日', copy: '林晓已通过邀请码加入团队。', tone: 'cyan' },
]
const warehouseOrders = [
  { id: 'YS20260928018', customer: '远山生活', count: 86, time: '14:20', status: '已同步', tone: 'ok', source: '云山发货量同步', waybill: '按日汇总票数', rule: '园区签按单计佣' },
  { id: 'WH20260928017', customer: '拾光家居', count: 1, time: '13:46', status: '已入库计佣', tone: 'blue', source: '通用 ERP Webhook 接入', waybill: 'YT0000000018', rule: '园区签按单计佣' },
  { id: 'WH20260928016', customer: '禾木食品', count: 1, time: '11:12', status: '沙箱校验', tone: 'gold', source: '通用 ERP Webhook 接入（沙箱）', waybill: 'DEMO00000016', rule: '沙箱仅校验格式不计佣' },
]
const warehouseErp = [
  { iconSrc: '/static/icons/wh-orders.png', name: '云山发货量同步', desc: '园区按日同步客户发货票数，免接口开发', status: '支持接入', tone: 'ok' },
  { iconSrc: '/static/icons/list-erp.png', name: '通用 ERP Webhook 接入', desc: '自助签发沙箱凭证，推送出库订单事件与每小时签名心跳', status: '沙箱联调', tone: 'blue' },
  { iconSrc: '/static/icons/list-check.png', name: '正式上线与货主编码映射', desc: '沙箱自测后由运营后台切换正式环境并关联客户货主编码', status: '待运营切换', tone: 'gold' },
]
const warehouseSettlement = reactive([
  { title: '9 月园区签履约结算单（示例）', time: '账期 09.01 - 09.30 · 按出库单核对', amount: '¥ 52,800.00', status: '待确认' },
  { title: '9 月云仓直签平台服务费账单（示例）', time: '账期 09.01 - 09.30 · 按实收平台费核对', amount: '¥ 33,620.00', status: '待确认' },
  { title: '8 月历史结算单（示例）', time: '已于 09.10 确认完成', amount: '¥ 76,420.00', status: '已结算' },
])
const warehouseTimeline = reactive([
  { index: 1, title: '提交加盟申请', desc: '填写联系人并上传营业执照等资质附件', done: true },
  { index: 2, title: '园区资质审核', desc: '园区运营审核云仓资质与承接能力', done: true },
  { index: 3, title: '入驻第 3 步：订单同步联调', desc: '确认云山发货量同步 / 通用 ERP Webhook 接入并完成联调', done: true },
  { index: 4, title: '签署加盟协议', desc: '线下签署件上传核验（上传盖章协议扫描件）', done: false },
  { index: 5, title: '正式上线运营', desc: '承接分派客户与直签合同备案', done: false },
])
const warehouseNotices = [
  { title: '账单与结算待确认（示例）', time: '今天 09:30', copy: '9 月结算单与平台服务费账单已生成，可在正式账号中核对确认或提出异议。', tone: 'gold' },
  { title: '订单同步联调提示（示例）', time: '昨天 17:20', copy: '通用 ERP Webhook 沙箱自测通过后，请联系园区运营在后台切换正式环境并完成货主编码映射。', tone: 'cyan' },
]
const partnerCustomers = ref([
  { id: 1, name: '远山生活', contact: '王女士', phone: '138****6012', service: '一件代发', status: '跟进中', statusTone: 'blue', stage: '方案确认', lock: '锁定剩 30 天', updated: '今天更新' },
  { id: 2, name: '拾光家居', contact: '李先生', phone: '139****7288', service: '仓储', status: '已签约', statusTone: 'ok', stage: '合同生效', lock: '有效锁定', updated: '昨天更新' },
  { id: 3, name: '禾木食品', contact: '赵女士', phone: '186****4490', service: '仓配一体', status: '待跟进', statusTone: 'gold', stage: '待首次沟通', lock: '未锁定', updated: '9 月 25 日' },
])

function setRole(value) { role.value = value; section.value = 'home'; selectedCustomer.value = null }
function setSection(value) { section.value = value; if (value !== 'customer-detail') selectedCustomer.value = null }
function exit() { uni.reLaunch({ url: '/pages/entry/index' }) }
function submitDemo() {
  if (!form.name.trim()) return toast('请填写客户名称')
  if (!/^1\d{10}$/.test(form.phone.trim())) return toast('请输入正确的演示手机号')
  partnerCustomers.value.unshift({ id: Date.now(), name: form.name.trim(), contact: form.contact.trim() || '待补充', phone: form.phone.slice(0, 3) + '****' + form.phone.slice(-4), service: '一件代发', status: '待跟进', statusTone: 'gold', stage: '待首次沟通', lock: '锁定 3 个月', updated: '刚刚新增' })
  form.name = ''; form.contact = ''; form.phone = ''; showAdd.value = false; toast('已加入演示客户，仅当前页面有效')
}
function money(value) { return Number(value).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) }
function nowLabel() { const d = new Date(); return `今天 ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}` }
function openWithdraw() { withdrawAmount.value = ''; showWithdraw.value = true }
function submitWithdraw() {
  const text = String(withdrawAmount.value).trim()
  if (!/^\d+(\.\d{1,2})?$/.test(text) || Number(text) <= 0) return toast('请输入正确的结算支取金额')
  const amount = Number(text)
  if (amount > available.value) return toast('结算支取金额不能超过可支取余额')
  available.value = Math.round((available.value - amount) * 100) / 100
  withdrawals.value.unshift({ id: Date.now(), account: '演示银行卡（尾号 8888）', amount, time: nowLabel(), status: '审核中' })
  showWithdraw.value = false; toast('当前为体验模式，不会提交数据；已模拟提交结算支取申请')
}
function advanceCustomer(customer) {
  const index = STAGES.findIndex(item => item.stage === customer.stage)
  if (index === STAGES.length - 1) return toast('该客户已签约，演示流程已完成')
  Object.assign(customer, STAGES[index + 1], { updated: '刚刚更新', lock: index + 1 === STAGES.length - 1 ? '有效锁定' : customer.lock })
  toast(`已模拟更新为「${customer.stage}」`)
}
function createErpKey() { erpKey.value = 'DEMO-' + Math.random().toString(36).slice(2, 10).toUpperCase(); toast('已生成演示凭证') }
function confirmSettlement() {
  const pending = warehouseSettlement.filter(item => item.status === '待确认')
  if (!pending.length) return toast('本月结算单已全部确认')
  pending.forEach(item => { item.status = '已结算' }); toast('已模拟确认结算')
}
function advanceOnboarding() {
  const next = warehouseTimeline.find(item => !item.done)
  if (!next) return toast('加盟流程已全部完成')
  next.done = true; toast(`已模拟完成「${next.title}」`)
}
function toast(message) { notice.value = message; setTimeout(() => { notice.value = '' }, 2200) }
</script>

<style scoped>
.demo-page { padding: 12rpx 0 60rpx; overflow-wrap: anywhere; }
.demo-topbar { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; margin: 0 24rpx 16rpx; }
.demo-mode { display: flex; align-items: center; gap: 10rpx; color: var(--park-text-2); font-size: 22rpx; font-weight: 600; }
.demo-live-dot { width: 12rpx; height: 12rpx; flex-shrink: 0; border-radius: 50%; background: #10b981; box-shadow: 0 0 0 6rpx rgba(16, 185, 129, 0.16); }
.demo-exit {
  margin: 0; padding: 8rpx 20rpx; border-radius: 999rpx;
  color: var(--park-text-2); background: #ffffff; border: 1rpx solid var(--park-line-strong);
  font-size: 22rpx; line-height: 1.4; flex-shrink: 0;
}
.demo-role-switch { margin: 0 24rpx 14rpx; }

.demo-nav { width: 100%; margin: 6rpx 0 12rpx; }
.demo-nav-content { display: inline-flex; gap: 10rpx; padding: 0 24rpx; white-space: nowrap; }
.demo-nav-pill {
  display: inline-flex; align-items: center;
  padding: 10rpx 24rpx; border-radius: 999rpx;
  background: #ffffff; border: 1rpx solid var(--park-line);
  color: var(--park-muted); font-size: 24rpx; font-weight: 500;
}
.demo-nav-pill.active { background: var(--park-ink); border-color: var(--park-ink); color: #ffffff; font-weight: 650; }

.demo-asset-hero { padding: 30rpx 28rpx 26rpx; }
.asset-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 14rpx; }
.settle-chip {
  flex-shrink: 0; padding: 10rpx 22rpx; border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.16); border: 1rpx solid rgba(255, 255, 255, 0.22);
  color: #ffffff; font-size: 22rpx; font-weight: 600;
}
.demo-stack-bar { display: flex; height: 12rpx; margin: 12rpx 0 22rpx; border-radius: 999rpx; overflow: hidden; background: rgba(255, 255, 255, 0.14); }
.bar-seg { height: 100%; }
.bar-seg.avail, .d-dot.avail { background: #34d399; }
.bar-seg.frozen, .d-dot.frozen { background: #fbbf24; }
.bar-seg.settled { background: #60a5fa; }
.d-dot.month { background: #93c5fd; }
.d-dot { display: inline-block; width: 10rpx; height: 10rpx; border-radius: 50%; margin-right: 6rpx; }
.asset-foot { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12rpx; padding-top: 18rpx; border-top: 1rpx solid rgba(255, 255, 255, 0.12); }
.asset-col { display: flex; flex-direction: column; gap: 6rpx; }
.asset-k { color: rgba(255, 255, 255, 0.68); font-size: 20rpx; }
.asset-v { color: #ffffff; font-size: 28rpx; font-weight: 700; font-variant-numeric: tabular-nums; }

.pulse-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14rpx; margin: 0 24rpx 16rpx; }
.pulse-card { padding: 20rpx 18rpx; border-radius: 20rpx; background: #ffffff; border: 1rpx solid var(--park-line); }
.pulse-v { margin-top: 8rpx; font-size: 36rpx; font-weight: 750; color: var(--park-ink); font-variant-numeric: tabular-nums; }
.pulse-v.primary { color: var(--park-blue); }
.pulse-sub { margin-top: 6rpx; font-size: 20rpx; color: var(--park-subtle); }

.demo-cta-bar { display: flex; gap: 14rpx; margin: 0 24rpx 16rpx; }
.demo-cta-main {
  flex: 1.5; margin: 0; height: 82rpx; line-height: 82rpx;
  border-radius: 18rpx; background: var(--park-blue); color: #ffffff;
  font-size: 27rpx; font-weight: 650; box-shadow: 0 8rpx 18rpx rgba(37, 99, 235, 0.22);
}
.demo-cta-sub {
  flex: 1; margin: 0; height: 82rpx; line-height: 82rpx;
  border-radius: 18rpx; background: #ffffff; color: var(--park-ink);
  border: 1rpx solid var(--park-line-strong); font-size: 26rpx; font-weight: 600;
}

.mini-viz { padding: 24rpx 26rpx; }
.viz-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 18rpx; }
.mini-bars {
  display: flex; align-items: flex-end; justify-content: space-between; gap: 12rpx;
  height: 196rpx; padding-top: 24rpx; border-bottom: 1rpx solid var(--park-line);
}
.mini-bar-col { flex: 1; display: flex; flex-direction: column; align-items: center; }
.mini-bar-num { font-size: 19rpx; color: var(--park-muted); margin-bottom: 6rpx; font-variant-numeric: tabular-nums; }
.mini-bar-fill { width: 32rpx; border-radius: 8rpx 8rpx 0 0; background: linear-gradient(180deg, #60a5fa, #2563eb); }
.mini-bar-fill.peak { background: linear-gradient(180deg, #34d399, #059669); }
.mini-bar-day { margin-top: 8rpx; font-size: 20rpx; color: var(--park-subtle); }

.dock-card { padding: 24rpx 14rpx; }
.dock-grid { display: flex; justify-content: space-around; }
.dock-item { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 12rpx; }
.dock-svg { width: 50rpx; height: 50rpx; display: block; }
.dock-label { font-size: 22rpx; color: var(--park-text-2); font-weight: 500; }

.list-pad { padding: 8rpx 26rpx; }
.act-row { padding: 18rpx 0; }
.act-left { display: flex; align-items: center; gap: 14rpx; flex: 1; min-width: 0; }
.act-dot { width: 12rpx; height: 12rpx; border-radius: 50%; background: var(--park-blue); flex-shrink: 0; }
.act-main { flex: 1; min-width: 0; }
.act-title { font-size: 26rpx; font-weight: 600; color: var(--park-ink); }
.act-amt { font-size: 25rpx; font-weight: 700; color: var(--park-blue); white-space: nowrap; font-variant-numeric: tabular-nums; }
.income-val { font-size: 28rpx; font-weight: 700; color: var(--park-green); white-space: nowrap; font-variant-numeric: tabular-nums; }

.pipe-card { padding: 24rpx 26rpx; }
.pipe-top { display: flex; align-items: center; justify-content: space-between; gap: 14rpx; }
.mini-pill-btn {
  margin: 0; padding: 0 22rpx; height: 58rpx; line-height: 58rpx;
  border-radius: 999rpx; background: var(--park-blue); color: #ffffff;
  font-size: 23rpx; font-weight: 600;
}
.cust-card { padding: 22rpx 24rpx; margin-top: 14rpx; margin-bottom: 14rpx; }
.cust-top { display: flex; align-items: center; gap: 16rpx; }
.cust-avatar {
  display: flex; align-items: center; justify-content: center;
  width: 64rpx; height: 64rpx; flex: 0 0 64rpx; border-radius: 18rpx;
  background: var(--park-blue-soft); color: var(--park-blue); font-size: 28rpx; font-weight: 750;
}
.cust-main { flex: 1; min-width: 0; }
.cust-name { font-size: 28rpx; font-weight: 700; color: var(--park-ink); }
.cust-meta { display: flex; justify-content: space-between; margin-top: 16rpx; padding-top: 14rpx; border-top: 1rpx solid var(--park-line); }

.detail-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 14rpx; }
.back-pill {
  margin: 0; padding: 0 20rpx; height: 54rpx; line-height: 54rpx;
  border-radius: 999rpx; background: rgba(255, 255, 255, 0.16); color: #ffffff; font-size: 22rpx;
}
.val-strong { font-size: 26rpx; font-weight: 600; color: var(--park-ink); }

.team-hero { display: flex; align-items: center; gap: 20rpx; }
.team-badge {
  display: flex; align-items: center; justify-content: center;
  width: 76rpx; height: 76rpx; flex: 0 0 76rpx; border-radius: 50%;
  background: rgba(255, 255, 255, 0.18); color: #ffffff; font-size: 28rpx; font-weight: 800;
}
.team-avatar {
  display: flex; align-items: center; justify-content: center;
  width: 56rpx; height: 56rpx; flex: 0 0 56rpx; border-radius: 16rpx;
  background: var(--park-blue-soft); color: var(--park-blue); font-size: 24rpx; font-weight: 700;
}

.notice-row { align-items: flex-start; }
.notice-dot { width: 14rpx; height: 14rpx; flex: 0 0 14rpx; margin-top: 10rpx; border-radius: 50%; background: var(--park-blue); }
.notice-dot.gold { background: #f59e0b; }
.notice-dot.cyan { background: #06b6d4; }
.notice-copy { margin-top: 6rpx; color: var(--park-text-2); font-size: 23rpx; line-height: 1.5; }

.order-metrics { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12rpx; margin-top: 18rpx; padding-top: 16rpx; border-top: 1rpx solid var(--park-line); }
.order-detail { margin-top: 12rpx; }
.erp-svg { width: 44rpx; height: 44rpx; flex: 0 0 44rpx; display: block; }
.settle-wh-hero { background: linear-gradient(145deg, #451a03 0%, #92400e 65%, #b45309 100%); }
.timeline-row { display: flex; align-items: flex-start; gap: 16rpx; padding: 16rpx 0; border-bottom: 1rpx solid var(--park-line); }
.timeline-row:last-of-type { border-bottom: 0; }
.timeline-dot {
  display: flex; align-items: center; justify-content: center;
  width: 40rpx; height: 40rpx; flex: 0 0 40rpx; border-radius: 50%;
  border: 2rpx solid var(--park-line-strong); color: var(--park-muted); font-size: 20rpx; font-weight: 700;
}
.timeline-dot.done { background: #10b981; border-color: #10b981; color: #ffffff; }
.done-text { color: var(--park-green); font-weight: 600; }

.demo-boundary { padding: 20rpx 24rpx; background: #f8fafc; }
.boundary-title { font-size: 23rpx; font-weight: 700; color: var(--park-text-2); }
.demo-sheet-mask { position: fixed; inset: 0; z-index: 10; display: flex; align-items: flex-end; background: rgba(15, 23, 42, 0.42); }
.demo-sheet { width: 100%; padding: 20rpx 28rpx 42rpx; border-radius: 28rpx 28rpx 0 0; background: #ffffff; }
.sheet-handle { width: 72rpx; height: 8rpx; margin: 0 auto 22rpx; border-radius: 999rpx; background: #cbd5e1; }
.sheet-note { margin: 8rpx 0 14rpx; }
.sheet-cancel { width: 100%; margin-top: 10rpx; padding: 16rpx; color: var(--park-muted); background: transparent; font-size: 26rpx; line-height: 1.4; }
.demo-toast {
  position: fixed; left: 50%; bottom: 56rpx; z-index: 20;
  width: calc(100% - 48rpx); max-width: 620rpx; padding: 18rpx 24rpx;
  color: #ffffff; border-radius: 999rpx; background: rgba(15, 23, 42, 0.92);
  font-size: 23rpx; transform: translateX(-50%); text-align: center;
}
</style>
