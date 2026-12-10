// 园区服务（2.0 首版）：数据先内置在小程序里，园区员工登录与后台接口在下一版接入。
// 所有页面共用这一份响应式状态，报修、登记、派单等操作在本次打开期间即时联动。
import { reactive } from 'vue'

export const TWIN_URL = 'https://dipark.tech/twin-preview'

export const park = reactive({
  intent: null,
  alarms: [
    {
      id: 'ALM-032', floor: '3F', area: '3F 东区 · 消防水压偏低', deviceCode: 'HYD-032',
      pressure: 0.12, threshold: 0.15, detail: '当前 0.12 MPa，低于安全阈值 0.15 MPa', time: '09:38', status: 'pending',
    },
  ],
  vehicles: [
    { id: 'VEH-1209-018', plateNo: '粤A·86K29挂', plateType: 'yellow', typeLabel: '厢式货车', driver: '陈师傅', dock: 'A栋 1F · 06号月台', tenant: '花都 3 号严选云仓', purpose: '云仓装货', enterTime: '09:12', status: 'in' },
    { id: 'VEH-1209-015', plateNo: '粤A·D92816', plateType: 'green', typeLabel: '新能源厢货', driver: '林师傅', dock: 'A栋 1F · 02号月台', tenant: '广州星辰美妆仓', purpose: '快递揽收', enterTime: '08:45', status: 'in' },
  ],
  visitors: [
    { id: 'VIS-1209-01', name: '周先生', plateNo: '粤A·5M702', host: '花都 3 号严选云仓', visitTime: '今日 14:00', status: 'approved' },
  ],
  workOrders: [
    { id: 'WO-1209-009', title: '1F 06月台 · 液压升降平台异响', location: 'A栋 1F 06号装卸月台', reporter: '花都 3 号严选云仓', assignee: '工程李工', eta: '预计 10:30 完工', step: 2, createdAt: '09:05' },
    { id: 'WO-1209-006', title: '5F 北侧货梯门感应器偶发延迟', location: 'A栋 5F 北梯厅', reporter: '园区日常巡检', assignee: '工程王工', eta: '预计 11:20 完工', step: 1, createdAt: '08:20' },
  ],
  bill: {
    month: '12 月水电与物业账单',
    total: 14820,
    items: [
      { name: '物业管理服务费（4F 402）', amount: 8600, pct: 58 },
      { name: '本月用电（4,180 kWh）', amount: 4890, pct: 33 },
      { name: '本月用水与公摊', amount: 880, pct: 6 },
      { name: '园区垃圾清运费', amount: 450, pct: 3 },
    ],
  },
  devices: [
    { code: 'CAM-101', name: '北门主出入口枪机', category: 'camera', floor: '1F', online: true },
    { code: 'CAM-308', name: '3F 东区通道全景监控', category: 'camera', floor: '3F', online: true },
    { code: 'PKG-001', name: '北门 1 号货车道闸', category: 'parking', floor: '1F', online: true },
    { code: 'PKG-002', name: '南门临停车道闸', category: 'parking', floor: '1F', online: true },
    { code: 'HYD-032', name: '3F 东区消防管网水压表', category: 'fire', floor: '3F', online: false },
    { code: 'SMK-512', name: '5F 高标仓光电烟感', category: 'fire', floor: '5F', online: true },
    { code: 'ELV-006', name: '6 号 3 吨高标货梯', category: 'elevator', floor: '1F', online: true },
  ],
})

export function stats() {
  const pendingAlarms = park.alarms.filter(a => a.status === 'pending').length
  return {
    pendingAlarms,
    inParkVehicles: 61 + park.vehicles.filter(v => v.status === 'in').length,
    totalTodayVehicles: 184 + park.vehicles.length,
    activeOrders: park.workOrders.filter(w => w.step < 3).length,
    onlineRate: pendingAlarms > 0 ? '99.4' : '100',
  }
}

export function dispatchAlarm(alarmId) {
  const alarm = park.alarms.find(a => a.id === alarmId)
  if (!alarm) return
  const device = park.devices.find(item => item.code === alarm.deviceCode)
  if (alarm.status === 'pending') {
    alarm.status = 'dispatched'
    if (device) device.online = true
    park.workOrders.unshift({
      id: 'WO-' + String(Date.now()).slice(-5), title: alarm.area, location: `${alarm.floor}（${alarm.deviceCode}）`,
      reporter: '物联告警自动转单', assignee: '值班工程李工', eta: '已接单 · 15 分钟内到场', step: 1, createdAt: '刚刚',
    })
    uni.showToast({ title: '已确认告警并派单', icon: 'success' })
  } else {
    uni.showToast({ title: '该告警已派单处理', icon: 'none' })
  }
}

export function setIntent(intent) { park.intent = intent }
export function consumeIntent() {
  const value = park.intent
  park.intent = null
  return value
}

export const PARK_TABS = [
  { key: 'home', text: '首页', url: '/pkg-park/home/index', icon: '/static/icons/list-building.png' },
  { key: 'vehicle', text: '通行', url: '/pkg-park/vehicle/index', icon: '/static/icons/dock-dispatch.png' },
  { key: 'iot', text: '物联', url: '/pkg-park/iot/index', icon: '/static/icons/list-shield.png' },
  { key: 'property', text: '物业', url: '/pkg-park/property/index', icon: '/static/icons/list-check.png' },
]

// 园区页之间用 redirectTo 切换，保持页面栈只有一层，行为与底部标签一致。
export function goTab(key) {
  const tab = PARK_TABS.find(item => item.key === key)
  if (tab) uni.redirectTo({ url: tab.url })
}
export function openTwin() { uni.navigateTo({ url: '/pkg-park/twin/index' }) }
export function switchIdentity() { uni.reLaunch({ url: '/pages/entry/index?select=1' }) }
