// 结算结算支取页的纯计算：金额格式、资金流转占比、柱状图高度、结算支取状态文案。
import { withdrawalApplicationTime } from './withdrawal.mjs'
const n = v => { const x = Number(v); return Number.isFinite(x) ? x : 0 }
export const money = v => n(v).toFixed(2)

/** 资金流转的五段（顺序即流转顺序），percent 为占五段合计的比例，合计为 0 时全为 0。 */
export function flowSegments(totals = {}) {
  const segs = [
    { key: 'frozen', label: '冻结中', tone: 'frozen', amount: n(totals.frozen) },
    { key: 'settleable', label: '待结算', tone: 'settleable', amount: n(totals.settleable) },
    { key: 'withdrawable', label: '可支取', tone: 'withdrawable', amount: n(totals.withdrawable) },
    { key: 'withdrawing', label: '结算支取审批中', tone: 'withdrawing', amount: n(totals.withdrawing) },
    { key: 'withdrawn', label: '已支取', tone: 'withdrawn', amount: n(totals.withdrawn) },
  ]
  const sum = segs.reduce((s, x) => s + Math.max(0, x.amount), 0)
  return segs.map(x => ({ ...x, percent: sum > 0 ? Math.round(Math.max(0, x.amount) / sum * 1000) / 10 : 0 }))
}

/** 按最大值把数值换成柱高（rpx），非零值至少 4，零值为 0。 */
export function barHeights(values, maxHeight = 220) {
  const max = Math.max(0, ...values.map(n))
  return values.map(v => (max <= 0 || n(v) <= 0) ? 0 : Math.max(4, Math.round(n(v) / max * maxHeight)))
}

/** 合同/月份的结算进度：已结算、待结算、冻结三段百分比。 */
export function settleShares(row = {}) {
  const total = n(row.settled) + n(row.settleable) + n(row.frozen)
  if (total <= 0) return { settled: 0, settleable: 0, frozen: 0 }
  const pct = v => Math.round(n(v) / total * 1000) / 10
  return { settled: pct(row.settled), settleable: pct(row.settleable), frozen: pct(row.frozen) }
}

export const WITHDRAW_STATUS = { 1: '审批中', 2: '审批通过·待打款', 3: '已打款', 4: '已驳回' }
export function withdrawalStatusText(w = {}) {
  const base = WITHDRAW_STATUS[w.status] || '处理中'
  if (Number(w.status) === 1 && w.approval?.assigneeName) return `待${w.approval.assigneeName}审批`
  return Number(w.status) === 1 && w.nodeName ? `${base}（${w.nodeName}）` : base
}

/** 申请窗口与自动结算支取规则统一以服务端返回为准，缺少规则时不承诺随时开放。 */
export function withdrawalScheduleText(schedule = {}) {
  const policy = schedule.rules || schedule.withdrawalRules || {}
  const raw = schedule.autoWithdrawDay
  const day = Number(raw)
  const validDay = (typeof raw === 'number' || (typeof raw === 'string' && raw.trim() !== '')) && Number.isInteger(day) && day >= 0 && day <= 31
  const configuredAuto = typeof policy.autoWithdraw === 'string' ? policy.autoWithdraw.trim() : ''
  const automatic = configuredAuto || (validDay ? (day > 0 ? `每月 ${day} 日按系统规则自动提交结算支取申请` : '未开启自动结算支取') : '自动结算支取安排以结算支取页规则为准')
  return `${automatic}；手动申请时间：${withdrawalApplicationTime(policy)}。`
}
/** 时间节点说明（与后台自动任务一致）。 */
export function scheduleSteps(schedule = {}) {
  const raw = schedule.freezeDays
  const days = Number(raw)
  const freeze = (typeof raw === 'number' || (typeof raw === 'string' && raw.trim() !== '')) && Number.isInteger(days) && days >= 0 ? days : 7
  return [
    { title: '客户发货', desc: '按发货日生成绩效' },
    { title: `冻结 ${freeze} 天`, desc: '发货满冻结期自动解冻' },
    { title: '自动结算', desc: `每天 ${schedule.settleTime?.replace('每天 ', '') || '02:00'} 结算已结束月份的已解冻绩效，计入可支取余额` },
    { title: '自动结算支取', desc: withdrawalScheduleText(schedule) },
    { title: '结算支取审批', desc: '由指定审批人核对结算支取申请，详情可查看审批人及处理进度' },
    { title: '打款到账', desc: schedule.rules?.arrivalTime || '审批通过后由财务打款' },
  ]
}
