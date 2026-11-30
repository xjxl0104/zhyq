// 线索管理的下拉选项，取自《云仓产业园客户信息收集与回访登记表·设置-下拉选项》页。
// 单独成文件：登记表页与跟进记录抽屉都要用，且以后加选项只改这一处。

export const SOURCE_OPTIONS = [
  '电话咨询', '上门到访', '渠道推荐(中介/同行/伙伴)', '朋友介绍/转介绍',
  '线上广告/短视频', '展会/园区活动', '老客户复购', '地图扫街/拜访', '其他'
]

export const CUSTOMER_TYPE_OPTIONS = [
  '意向租仓客户(找仓)',
  '云仓服务商(现有客户-需匹配货源)',
  '货主/电商卖家(需找云仓服务)',
  '其他'
]

export const COOP_MODE_OPTIONS = [
  '仓库整租', '仓库分租/小面积租赁', '云仓仓储外包', '一件代发',
  '仓配一体化', '货主找仓匹配', '云仓找货主匹配', '短期仓/季节仓', '其他'
]

export const GRADE_OPTIONS = ['A-高意向高价值', 'B-中等意向', 'C-低意向/长期培育']

/** 商机阶段与默认完成比例（与后端 LeadService.ST_* 一一对应） */
export const STATUS_OPTIONS = [
  { value: 1, label: '电话咨询', shortLabel: '电话咨询', type: 'info', percent: 15 },
  { value: 2, label: '跟进中', shortLabel: '跟进中', type: 'warning', percent: 30 },
  { value: 3, label: '已约看仓/已对接', shortLabel: '看仓/对接', type: 'primary', percent: 50 },
  { value: 4, label: '已报价/洽谈中', shortLabel: '报价/洽谈', type: 'primary', percent: 70 },
  { value: 5, label: '已签约/已成交', shortLabel: '签约', type: 'success', percent: 90 },
  { value: 7, label: '已入驻/正式发货', shortLabel: '入驻/发货', type: 'success', percent: 100 },
  { value: 6, label: '已流失/暂缓', shortLabel: '流失/暂缓', type: 'danger', percent: 0 }
]

export const FOLLOW_TYPE_OPTIONS = ['电话', '微信/在线沟通', '上门拜访', '邀约看仓', '客户到访', '方案报价', '邮件', '其他']

export const INTENT_CHANGE_OPTIONS = ['明显升温', '持平', '降温', '已成交', '已流失']

// 电商/发货客户及线索独立采集选项（参考云仓行业标准，与全民营销完全独立）
export const ECOM_PLATFORM_OPTIONS = ['天猫', '京东', '拼多多', '抖音', '视频号', '小红书', '有赞', '快手', '跨境电商', '其他']
export const ECOM_CATEGORY_OPTIONS = ['食品饮料', '美妆护肤', '日化清洁', '服装鞋帽', '家居家纺', '母婴用品', '宠物用品', '数码家电', '文体办公', '箱包配饰', '五金汽配', '其他']
export const ECOM_WEIGHT_OPTIONS = ['≤0.3kg', '0.3–0.5kg', '0.5–1kg', '1–2kg', '2–3kg', '≥3kg']
export const ECOM_SKU_OPTIONS = ['0–10个', '10–20个', '20–50个', '50–100个', '100–500个', '≥500个']
export const ECOM_DAILY_ORDER_OPTIONS = ['0–200单', '200–1000单', '1000–3000单', '3000–5000单', '5000–10000单', '≥10000单']
export const ECOM_ITEMS_PER_PARCEL_OPTIONS = ['1件', '2件', '3件', '4件', '5件', '≥6件']
export const ECOM_COURIER_OPTIONS = ['圆通', '中通', '顺丰', '申通', '韵达', '极兔', '京东', '邮政', '德邦/快运', '无指定']
export const ECOM_WAREHOUSE_MODE_OPTIONS = ['自建仓', '外包云仓', '两者都有', '暂未建仓']
export const ECOM_PAIN_POINT_OPTIONS = ['时效慢', '错发漏发多', '大促爆仓', '快递/仓储成本太高', '系统对接难', '售后响应慢', '其他']

export const statusMeta = (v) => STATUS_OPTIONS.find((s) => s.value === v)
export const statusText = (v) => statusMeta(v)?.label || '—'
export const statusType = (v) => statusMeta(v)?.type || 'info'
export const statusPercent = (v, customPct) => {
  if (customPct != null && Number.isFinite(Number(customPct))) return Number(customPct)
  return statusMeta(v)?.percent ?? 15
}

/** 等级标签配色：A 红(最高优先) B 橙 C 灰，便于列表里一眼扫出优先跟进对象 */
export const gradeType = (g) => {
  if (!g) return 'info'
  if (g.startsWith('A')) return 'danger'
  if (g.startsWith('B')) return 'warning'
  return 'info'
}
