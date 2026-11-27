// 全国云仓调度与双轨招商移动工作台（V3.0）纯函数内核
// 覆盖：多角色视角（自聘D / 外部P / 驻仓P0）、脱敏询价与电子带看码180天防切单锁、
// LBS 500m 围栏打卡与联合陪访校验、季度档级与过程分三层下钻、15号实收穿透核算单。
// 严守零涉传敏感词红线。

export const V3_ROLES = [
  { code: 'DIRECT_D', label: '园区自聘业务 D', badge: '80:20 薪酬 · 可接系统单' },
  { code: 'DIRECT_M', label: '直营经理 M 督导', badge: '岗薪+管理绩效补 · 陪访/48h批阅/审P1' },
  { code: 'EXT_P', label: '外部招商业务 P', badge: '70%/65% 团队池 · 自拓/公海' },
  { code: 'WH_P0', label: '驻仓履约经理 P0', badge: '恒定 15%+5%Δ · 扫码核销' }
]

export const VALID_6PCT_INVOICE_ITEMS = [
  '*现代服务*商务辅助服务费',
  '*现代服务*招商推广服务费',
  '*现代服务*企业管理咨询服务费'
]

export function validateManagerCoVisitConfirm(gpsDiffMeters) {
  const diff = Number(gpsDiffMeters)
  if (!Number.isFinite(diff) || diff < 0 || diff > 500) {
    return { ok: false, message: '同场陪访校验拦截：经理与下属现场定位距离差须 ≤ 500 米方可双计指标' }
  }
  return { ok: true, message: `同场GPS核验通过（距离差 ${diff}m ≤ 500m），已同步计入业务拜访与经理月度陪访（≥8次）指标！` }
}

export function validateP4MobilePlanChange(usedChangesYear, isDownward, downwardReason) {
  if (Number(usedChangesYear) >= 2) {
    return { ok: false, message: '修改额度拦截：本合同当年自主调整已达 2 次上限，请联系园区超级管理员审批' }
  }
  if (isDownward && !String(downwardReason || '').trim()) {
    return { ok: false, message: '比例下调提示：调低项目组成员分成比例时必须填写客观调整原因' }
  }
  return { ok: true, message: '已保存为次月 1 号 00:01 自动生效方案（本月反复修改草稿仅计 1 次额度）' }
}

export function validateMaskedInquiryDraft(draft = {}, roleCode = 'DIRECT_D') {
  const leadSource = String(draft.leadSourceType || 'SELF').toUpperCase()
  if (roleCode === 'EXT_P' && leadSource === 'SYSTEM_LEAD') {
    return {
      ok: false,
      error: '外接系统商机基因锁拦截：仅限园区自聘业务人员跟进，外部账号严禁代报飞单'
    }
  }
  if (!String(draft.category || '').trim()) {
    return { ok: false, error: '请填写货品标准类目（如美妆护肤/大家电）' }
  }
  const orders = Number(draft.estDailyOrders || 0)
  if (!Number.isFinite(orders) || orders <= 0) {
    return { ok: false, error: '预估日均发单量须大于 0' }
  }
  return { ok: true, error: '' }
}

export function buildLocalMaskedPreview(draft = {}, masterSigned = false) {
  const codeSuffix = String(draft.seedCode || '8826').padStart(4, '0')
  return {
    masked: !masterSigned,
    companyDisplay: masterSigned ? (draft.companyName || '已签约实名货主') : '【平台主签前脱敏货主】',
    phoneDisplay: masterSigned ? (draft.contactPhone || '') : '***********（主合同盖章生效后自动解密）',
    category: draft.category || '美妆护肤',
    estDailyOrders: Number(draft.estDailyOrders || 3000),
    packRequirement: draft.packRequirement || '三层加硬瓦楞箱',
    showingCode: `SC-202611-${codeSuffix}`,
    protectDays: 180
  }
}

export function evaluateLbsCheckin(distanceMeters, hasWatermarkPhoto, coManagerId = null) {
  const dist = Number(distanceMeters)
  if (!hasWatermarkPhoto) {
    return {
      ok: false,
      validForKpi: false,
      verdictText: '打卡拦截：必须现场实时拍摄带时间定位水印的门头照'
    }
  }
  if (!Number.isFinite(dist) || dist < 0) {
    return { ok: false, validForKpi: false, verdictText: '定位距离异常，请重新获取定位' }
  }
  const withinFence = dist <= 500
  return {
    ok: true,
    validForKpi: withinFence,
    coVisited: Boolean(coManagerId),
    verdictText: withinFence
      ? `围栏核验通过（距客户 ${dist}m ≤ 500m），已计入本月有效过程拜访${coManagerId ? '（含经理联合陪访）' : ''}`
      : `超距预警（距客户 ${dist}m > 500m）：允许存档跟进记录，但不计入月度过程绩效分`
  }
}

export function buildMobileKpiDrilldown(roleCode = 'DIRECT_D') {
  if (roleCode === 'DIRECT_M') {
    return {
      title: '直营经理 M3 · 管理绩效补与团队督导下钻',
      l1Summary: '过程分 95.00（A档 · 系数 1.00）· 季度核定 M3 (¥5,000+¥3,000)',
      l2Note: '师徒联合陪访≥8次(35分) + 全组30min首响≥95%&48h批阅≥90%(40分) + 团队破零率≥75%&零违规(25分)',
      l3Rows: [
        {
          label: '重点大客师徒同场 GPS 陪访',
          val: '35.00 分（9 / 8 次）',
          formula: '同单双确认且双人 GPS 距离差 ≤ 500m 方计入有效陪访',
          source: 'crm_visit_checkin (co_confirmed=1)'
        },
        {
          label: '下属拜访日报 48h 内批阅率',
          val: '20.00 分（94.2% ≥ 90%）',
          formula: '(mgr_comment_at - checkin_at ≤ 48h 条数) ÷ 团队拜访总数',
          source: 'crm_visit_checkin 批阅时间戳实算'
        }
      ]
    }
  }
  if (roleCode === 'WH_P0') {
    return {
      title: '驻仓经理 P0 · 履约服务分与核价响应下钻',
      l1Summary: '95.00 分（S 级优选仓 · 流量加权 1.5x）',
      l2Note: '24h揽收率(35分) + 万单货损(30分) + ERP心跳在线(20分) + P0 2h脱敏核价响应与零客诉(15分)',
      l3Rows: [
        {
          label: '2h 脱敏核价响应率',
          val: '10.00 / 10 分',
          formula: '本月接收 38 笔询价单，2h 内回复 37 笔（97.37% ≥ 95% 满分线）',
          source: 'crm_mkt_wh_inquiry_showing_lock 接单时间戳聚合'
        },
        {
          label: '电子带看码核销锁客数',
          val: '14 户生效中',
          formula: '扫码核销即锁死 180 天禁私接排他保护期（违约私接罚没 100% 保证金）',
          source: 'crm_mkt_wh_inquiry_showing_lock (status=LOCKED_180D)'
        }
      ]
    }
  }
  if (roleCode === 'EXT_P') {
    return {
      title: '外部招商专员 · 8种组队分成与实收解冻下钻',
      l1Summary: '本月已回款解冻 ¥14,820.00 · 待回款暂挂 ¥1,650.00',
      l2Note: '池一共享 70%（新立 P4 孵化期为 65%）+ 池二超额议价共享 50%Δ；公海商机仅池一按 0.50 折算，池二不打折',
      l3Rows: [
        {
          label: '一单主签·多仓合并累进池一分成',
          val: '¥8,420.00',
          formula: '主合同全国 3 仓合并折算单量先算 5,000 单阶梯，再按角色签约权重切分',
          source: 'crm_mkt_master_contract_wh_alloc + 15日实收穿透快照'
        },
        {
          label: '池二超额议价奖励（50%Δ 团队池）',
          val: '¥6,400.00',
          formula: '(成交价 P_deal - 核定标准价 P_std) × 实收出库标单 × 50% × 个人角色占比',
          source: 'crm_referral_order 锁死快照同源核算'
        }
      ]
    }
  }
  return {
    title: '自聘业务 D3 · 80:20 过程绩效与季定档下钻',
    l1Summary: '过程分 100.00（A档 · 系数 1.0000）· 季末预计直升 D4',
    l2Note: '80% 基本岗薪(¥5,040) + 20% 过程绩效(¥1,260×K_kpi)；纯直营日均单量达 1.5 倍免考核带人数直升',
    l3Rows: [
      {
        label: 'LBS ≤ 500m 有效实地拜访（满分 40）',
        val: '40.00 分（27 / 24 家次）',
        formula: 'min(40, 27 ÷ 24 × 40) = 40.00 分（超 500m 异常打卡已自动剔除）',
        source: 'crm_mkt_staff_visit_log 电子围栏硬核验'
      },
      {
        label: '系统商机 30min 首响率与新增意向（满分 35）',
        val: '35.00 分（首响 96.8% · 新增 13 户）',
        formula: '首响 ≥ 95%(20分) + 新增有效商机 ≥ 12户(15分) = 35.00 分',
        source: 'crm_mkt_staff_monthly_kpi 实时聚合'
      },
      {
        label: '15日实收穿透工资合算明细',
        val: '当期应发 ¥17,720.50',
        formula: '基本薪 ¥5,040 + 过程薪 ¥1,260 + 已回款池一 ¥8,260.50 + 已回款池二 ¥3,160（货主未回款 ¥1,240 暂挂起，不扣减基本薪与过程薪）',
        source: 'crm_mkt_hr_sync_outbox（支持一键切换集团知人 HR 系统）'
      }
    ]
  }
}
