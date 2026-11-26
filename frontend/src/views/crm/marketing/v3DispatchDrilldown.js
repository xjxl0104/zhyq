// 全国云仓供应链调度与双轨招商绩效总控台（V3.0）—— 三层下钻（L1 结论 → L2 判据论证 → L3 五项物证）纯函数装配模块。
// 铁律遵循：
// 1. 卡面（L1）与侧滑抽屉（L2/L3）100% 共用后端 /crm/marketing/v3/overview 同源返回对象，前端零二次口径重算。
// 2. 仅对「评分/占比/守恒裁决/定档系数」等分析结论挂下钻；纯档案流水与操作列表严禁乱挂下钻噪声。
// 3. 全链路零涉传敏感词（严禁出现受限词汇，统一采用「业务服务费 / 拓展绩效 / 结算申领 / 地推货主」合规术语）。

function toNum(v, fallback = 0) {
  const n = Number(v)
  return Number.isFinite(n) ? n : fallback
}

export function fmtMoney(val) {
  return toNum(val, 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

export function fmtPctFromRatio(val, digits = 2) {
  return `${(toNum(val, 0) * 100).toFixed(digits)}%`
}

export function fmtInt(val) {
  return Math.trunc(toNum(val, 0)).toLocaleString('zh-CN')
}

export function buildV3SummaryDrilldownSpecs(overviewInput = {}) {
  const ov = overviewInput && typeof overviewInput === 'object' ? overviewInput : {}
  const evalMonth = ov.evalMonth || '2026-11'
  const sc = ov.summaryCards || {}
  const warehouses = Array.isArray(ov.warehouses) ? ov.warehouses : []
  const demo = ov.masterContractDemo || {}
  const split = demo.dailySplit || {}
  const staffD = ov.directStaffSample || {}
  const mgrM = ov.directManagerSample || {}

  const stamp = `评价账期 ${evalMonth} · 同源接口 GET /crm/marketing/v3/overview`

  // ---------------- 1. 顶层卡 1：全国 S 级优选云仓流量占比 ----------------
  const sCnt = toNum(sc.sTierWarehouseCount, 0)
  const totalWh = toNum(sc.totalWarehouseCount, warehouses.length)
  const cardWhPool = {
    key: 'summary-wh-tier',
    title: '全国入驻云仓 S 级优选池',
    primaryText: `${sCnt} / ${totalWh} 仓`,
    badgeText: sCnt > 0 ? '流量加权 1.5x 派单中' : '待核定 S 级仓',
    badgeType: sCnt > 0 ? 'success' : 'warning',
    footText: '按每月 1 日 4 维履约服务分动态洗牌（C 级自动触发 15 天无损换仓）',
    question: `${evalMonth} 账期内，全国入驻云仓为何有 ${sCnt} 家获评 S 级 1.5x 优先派单权，其余云仓分别处于什么流量开关状态？`,
    engineBadge: '确定性规则精算引擎 V3WarehouseDispatchEngine · 零黑盒大模型介入',
    logicNote: '原样读取后端 evaluateMonthlyScore 同源核定结果：S 级(≥92分) 1.5x 优先派单；A 级(80~91分) 1.0x 正常派单；B 级(65~79分) 冻结新派单限期整改；C 级(<65分) 冻结并触发 15 天无损平滑换仓。',
    rows: warehouses.map(w => ({
      key: `wh-summary-${w.warehouseId}`,
      label: `${w.warehouseName}（${w.tierGrade} 级 · 权重 ${w.dispatchWeight}x）`,
      value: `${fmtMoney(w.totalScore)} 分`,
      verdict: w.triggerSwitch15d
        ? 'C 级红牌：冻结新商机 + 启动 15 天无损换仓'
        : (w.freezeNewLeads ? 'B 级黄牌：暂停新商机派入' : '绿灯正常接单'),
      evidence: {
        raw: JSON.stringify(w.drilldown || w),
        source: `数据表：crm_mkt_wh_service_score_monthly (warehouse_id=${w.warehouseId}) · ${stamp}`,
        formula: `S_wh = 24h揽收(${w.drilldown?.timelyScore ?? 0}) + 万单货损(${w.drilldown?.claimScore ?? 0}) + ERP心跳(${w.drilldown?.erpScore ?? 0}) + P0响应客诉(${w.drilldown?.p0Score ?? 0}) = ${w.totalScore} 分`,
        linkLabel: '前往云仓管理档案核查',
        to: { path: '/crm/marketing/warehouse' },
        transparency: '100% SQL 硬件心跳与工单统计确定性计分（非 AI 估算）'
      }
    }))
  }

  // ---------------- 2. 顶层卡 2：180天电子带看锁与防切单拦截 ----------------
  const activeProt = toNum(sc.activeShowingProtectionCount, 0)
  const poachCnt = toNum(sc.suspectedPoachCount, 0)
  const cardAntiPoach = {
    key: 'summary-anti-poach',
    title: '180 天防切单电子带看锁',
    primaryText: `${fmtInt(activeProt)} 户受控`,
    badgeText: poachCnt > 0 ? `${poachCnt} 起疑似私接预警` : '零私接切单异常',
    badgeType: poachCnt > 0 ? 'danger' : 'success',
    footText: '主签前 100% 脱敏询价 · 查实私接罚没 100% 保证金（50% 直赔业务员）',
    question: '平台如何在手握零自有重资产仓库的前提下，严防异地加盟云仓看仓后绕开平台私签货主？',
    engineBadge: '确定性风控铁闸 V3WarehouseDispatchEngine · 脱敏+带看码+保证金三联锁',
    logicNote: '① 主合同签署前隐藏企业全称与手机号（MASKED_INQUIRY）；② 实地看仓须由驻仓 P0 扫码核销生成 180 天排他保护锁；③ 查实私接立即全额罚没云仓保证金并按 50% : 50% 赔付报备业务员与平台风控池。',
    rows: [
      {
        key: 'poach-active-locks',
        label: '生效中 180 天带看排他锁 (LOCKED_180D)',
        value: `${fmtInt(activeProt)} 户`,
        verdict: '云仓侧企业全称/信用代码/实名手机受控保护',
        evidence: {
          raw: JSON.stringify({ activeShowingProtectionCount: activeProt, maskPolicy: 'MASKED_BEFORE_MASTER_SIGN' }),
          source: `数据表：crm_mkt_wh_inquiry_showing_lock · ${stamp}`,
          formula: '保护截止时间 protect_until = P0 现场扫码核销时间 scanned_at + 180 自然日',
          linkLabel: '前往服务合同主签台账',
          to: { path: '/crm/marketing/contract' },
          transparency: '确定性时间戳排他锁规则（零人工篡改）'
        }
      },
      {
        key: 'poach-alert-row',
        label: '疑似绕平台私接预警记录',
        value: `${fmtInt(poachCnt)} 起`,
        verdict: poachCnt > 0 ? '待执行 100% 保证金 50:50 罚没裁决' : '全网正常履约',
        evidence: {
          raw: JSON.stringify({ suspectedPoachCount: poachCnt, splitRule: '50%业务员直赔 + 50%平台风控池' }),
          source: `数据表：crm_mkt_wh_inquiry_showing_lock + 云山 ERP 店铺指纹巡检 · ${stamp}`,
          formula: '业务员获赔额 = 云仓履约保证金余额 × 50%；平台风控池留存 = 保证金余额 − 业务员获赔额',
          linkLabel: '前往云仓结算与保证金台账',
          to: { path: '/crm/marketing/settlement' },
          transparency: '确定性保证金对半分割契约（0.01 元尾差归平台风控池）'
        }
      }
    ]
  }

  // ---------------- 3. 顶层卡 3：平台净留存与 2% 内部归口管家津贴 ----------------
  const platNet = toNum(sc.platformNetRetained, 0)
  const butlerAllow = toNum(sc.internalButlerAllowance, 0)
  const cardDualTrackMargin = {
    key: 'summary-platform-butler',
    title: '平台净留存与归口管家池',
    primaryText: `¥${fmtMoney(platNet)}`,
    badgeText: `含 2% 归口管家津贴 ¥${fmtMoney(butlerAllow)}`,
    badgeType: 'primary',
    footText: '全部来自原平台固定 15% 切出 2%（外部团队 70% / 65% 分毫未扣）',
    question: '所有外部 P4 机构均强制绑定 1 名自聘 M/D 归口管家，这笔 2% 管家津贴从哪里出？是否侵占外部团队份额？',
    engineBadge: '双池分位守恒引擎 V3DualPoolEngine · 0.01 元严丝合缝',
    logicNote: '平台将原 15% 留存拆分为「13% 平台纯净留存（新立 P4 含 8% 孵化期为 5% 净留+8% 孵化）+ 2% 内部归口管家津贴」，池二同样从平台 20%Δ 拆出 2%Δ 归口津贴，外部团队池 70%/65% 与池二 50%Δ 100% 原样保留。',
    rows: [
      {
        key: 'butler- golden-sample',
        label: 'P.09 黄金样本（8,000单 · P_std=2.50 · P_deal=2.90）日守恒验算',
        value: `¥${fmtMoney(split.contractGross)}`,
        verdict: '云仓履约 + 平台净留 + 归口津贴 + 孵化奖 + P0 + 外部团队 100% 守恒',
        evidence: {
          raw: JSON.stringify(split),
          source: `引擎：V3DualPoolEngine.calcExternalDailySplit (${demo.contractNo || 'MC-202611-0089'}) · ${stamp}`,
          formula: `客户日总应付 ¥${fmtMoney(split.contractGross)} = 云仓实得 ¥${fmtMoney(split.warehouseTotalPay)} + 平台纯净留 ¥${fmtMoney(split.platformNetTotal)} + 归口管家(2%+2%Δ) ¥${fmtMoney(toNum(split.butlerPool1) + toNum(split.butlerPool2))} + 孵化奖 ¥${fmtMoney(split.mentorPool1)} + 驻仓P0 ¥${fmtMoney(toNum(split.p0Pool1) + toNum(split.p0Pool2))} + 外部团队 ¥${fmtMoney(toNum(split.extTeamPool1) + toNum(split.extTeamPool2))}`,
          linkLabel: '前往计费订单明细核查',
          to: { path: '/crm/marketing/order' },
          transparency: '纯数学 BigDecimal(HALF_UP) 分位守恒（尾差锚定平台留存项消除）'
        }
      },
      {
        key: 'butler-allowance-detail',
        label: '当月内部 M/D 归口管家服务津贴汇总',
        value: `¥${fmtMoney(butlerAllow)}`,
        verdict: 'M 独立对接拿 100%；指派下属 D 协管按 D 拿 75% / M 拿 25% 切分',
        evidence: {
          raw: JSON.stringify({ internalButlerAllowance: butlerAllow, splitWhenAssistedByD: '75% D + 25% M' }),
          source: `数据表：crm_mkt_master_contract_wh_alloc + 归口责任快照 · ${stamp}`,
          formula: '归口津贴 = Σ(分摊池一 × 2% + 分仓池二 × 2%)',
          linkLabel: '前往业务人员档案核查',
          to: { path: '/crm/marketing/promoter' },
          transparency: '确定性角色归口映射规则'
        }
      }
    ]
  }

  // ---------------- 4. 顶层卡 4：8号异议分流与 15号实收穿透健康度 ----------------
  const normalCnt = toNum(sc.normalLockedContracts, 0)
  const disputedCnt = toNum(sc.disputedHoldContracts, 0)
  const cardSettlementHealth = {
    key: 'summary-settlement-gate',
    title: '8 号异议分流与 15 号实收穿透',
    primaryText: `${normalCnt} 份正常锁单`,
    badgeText: disputedCnt > 0 ? `${disputedCnt} 份异议单独立挂起` : '全量无异议顺畅流转',
    badgeType: disputedCnt > 0 ? 'warning' : 'success',
    footText: '无异议主合同按时流转不陪绑 · 15 号全模式认 CUSTOMER_PAID 实收解冻',
    question: '部分合同发生退件漏推单量争议或货主逾期欠款时，系统如何防止全盘卡死并严守园区零垫资底线？',
    engineBadge: '双节点结算状态机 V3DirectKpiAndHrEngine · 合同级隔离 + 实收穿透',
    logicNote: '① 每月 8 号 24:00 自动按「主合同」颗粒度分流：无异议合同照常进 10 号开票，仅异议合同挂起；② 每月 15 号 24:00 穿透核验货主回款：仅 CUSTOMER_PAID 解冻发放拓展绩效；自聘基本岗薪与过程绩效按月照发不受客户欠款连坐。',
    rows: [
      {
        key: 'gate-dispute-isolation',
        label: '8 号 24:00 合同级异议隔离分流',
        value: `${normalCnt} 正常 / ${disputedCnt} 挂起`,
        verdict: '单仓争议绝不阻塞同批无异议合同结算',
        evidence: {
          raw: JSON.stringify({ normalLockedContracts: normalCnt, disputedHoldContracts: disputedCnt }),
          source: `数据表：crm_warehouse_settlement (dispute_flag 分流快照) · ${stamp}`,
          formula: '锁单放行率 = 正常锁单合同数 ÷ 应出账主合同总数 × 100%',
          linkLabel: '前往服务费账单台账',
          to: { path: '/crm/marketing/bill' },
          transparency: '合同级布尔隔离状态机（零人工干预阻塞）'
        }
      },
      {
        key: 'gate-direct-payroll-penetration',
        label: '15 号实收穿透下自聘工资单保障（以 D3 样本为例）',
        value: `当期实发 ¥${fmtMoney(staffD.payroll?.totalPayableNow)}`,
        verdict: `未回款挂起 ¥${fmtMoney(staffD.payroll?.unpaidHoldCommission)}（基本薪+过程薪照发）`,
        evidence: {
          raw: JSON.stringify(staffD.payroll || {}),
          source: `数据表：crm_mkt_hr_sync_outbox + 实收穿透快照 · ${stamp}`,
          formula: `当期应发工资 = 基本岗薪 ¥${fmtMoney(staffD.payroll?.basePay)} + 过程绩效 ¥${fmtMoney(staffD.payroll?.processKpiPay)} + 已回款池一 ¥${fmtMoney(staffD.payroll?.paidPool1Commission)} + 已回款池二 ¥${fmtMoney(staffD.payroll?.paidPool2Commission)} = ¥${fmtMoney(staffD.payroll?.totalPayableNow)}`,
          linkLabel: '前往结算申领审核台账',
          to: { path: '/crm/marketing/withdrawal' },
          transparency: '符合劳动法工资保障与业务拓展实收穿透双重合规铁律'
        }
      }
    ]
  }

  return [cardWhPool, cardAntiPoach, cardDualTrackMargin, cardSettlementHealth]
}

export function buildWarehouseSingleDrilldown(wh = {}, evalMonth = '2026-11') {
  const d = wh.drilldown || {}
  return {
    key: `wh-detail-${wh.warehouseId}`,
    title: `${wh.warehouseName || '加盟云仓'} · 月度服务分核定`,
    primaryText: `${fmtMoney(wh.totalScore)} 分（${wh.tierGrade || 'A'} 级）`,
    badgeText: `派单权重 ${wh.dispatchWeight ?? 1}x`,
    badgeType: wh.tierGrade === 'S' ? 'success' : (wh.tierGrade === 'A' ? 'primary' : (wh.tierGrade === 'B' ? 'warning' : 'danger')),
    question: `为什么 ${wh.warehouseName} 在 ${evalMonth} 被评定为 ${wh.tierGrade} 级（${fmtMoney(wh.totalScore)} 分），对应怎样的平台流量调度动作？`,
    engineBadge: '滴滴式四维履约评分引擎 V3WarehouseDispatchEngine',
    logicNote: '满分 100 分 = ① 24h 揽收及时率(35分) + ② 万单货损错漏发率(30分) + ③ ERP 实时心跳在线率(20分) + ④ 驻仓 P0 2h 核价响应与零客诉(15分)。',
    rows: [
      {
        key: `wh-${wh.warehouseId}-timely`,
        label: '① 24h 订单揽收及时率得分（满分 35）',
        value: `${fmtMoney(d.timelyScore)} 分`,
        verdict: `实测揽收率 ${fmtPctFromRatio(d.timely24hRate)}（≥99.0% 满分，每降 0.5% 扣 5 分）`,
        evidence: {
          raw: JSON.stringify({ timely24hRate: d.timely24hRate, timelyScore: d.timelyScore }),
          source: `数据表：crm_mkt_wh_service_score_monthly · 账期 ${evalMonth}`,
          formula: `实测 ${fmtPctFromRatio(d.timely24hRate)} → 核定得分 ${fmtMoney(d.timelyScore)} / 35.00`,
          linkLabel: '前往单量与 ERP 对接台账',
          to: { path: '/crm/marketing/erp' },
          transparency: '基于物流揽收时间戳自动统计'
        }
      },
      {
        key: `wh-${wh.warehouseId}-claim`,
        label: '② 万单货损与错漏发率得分（满分 30）',
        value: `${fmtMoney(d.claimScore)} 分`,
        verdict: `实测万单理赔 ${toNum(d.claimPer10k).toFixed(2)}‰（≤3.0‰ 满分，每超 1‰ 扣 4 分）`,
        evidence: {
          raw: JSON.stringify({ claimPer10k: d.claimPer10k, claimScore: d.claimScore }),
          source: `数据表：crm_mkt_wh_service_score_monthly · 工单理赔核销聚合`,
          formula: `实测 ${toNum(d.claimPer10k).toFixed(2)}‰ → 核定得分 ${fmtMoney(d.claimScore)} / 30.00`,
          linkLabel: '前往云仓管理档案',
          to: { path: '/crm/marketing/warehouse' },
          transparency: '基于售后理赔结案单确定性统计'
        }
      },
      {
        key: `wh-${wh.warehouseId}-erp`,
        label: '③ ERP 实时心跳在线率得分（满分 20）',
        value: `${fmtMoney(d.erpScore)} 分`,
        verdict: `在线率 ${fmtPctFromRatio(d.erpOnlineRate)} · 超 6h 断连 ${fmtInt(d.outageOver6hCount)} 次`,
        evidence: {
          raw: JSON.stringify({ erpOnlineRate: d.erpOnlineRate, outageOver6hCount: d.outageOver6hCount, erpScore: d.erpScore }),
          source: `接口监控：云山/通用 ERP Webhook 心跳巡检日志 · 账期 ${evalMonth}`,
          formula: `20 − 超6h断连(${fmtInt(d.outageOver6hCount)}×8) − 在线未达99.5%扣分 = ${fmtMoney(d.erpScore)} 分（瞒报漏推一票归零）`,
          linkLabel: '前往单量与 ERP 对接监控',
          to: { path: '/crm/marketing/erp' },
          transparency: '每 5 分钟探针心跳确定性记录'
        }
      },
      {
        key: `wh-${wh.warehouseId}-p0`,
        label: '④ 驻仓 P0 2h 脱敏核价响应与客诉得分（满分 15）',
        value: `${fmtMoney(d.p0Score)} 分`,
        verdict: `2h 响应率 ${fmtPctFromRatio(d.p0Reply2hRate)} · 有效客诉 ${fmtInt(d.validComplaintCount)} 起`,
        evidence: {
          raw: JSON.stringify({ p0Reply2hRate: d.p0Reply2hRate, validComplaintCount: d.validComplaintCount, p0Score: d.p0Score }),
          source: `数据表：crm_mkt_wh_inquiry_showing_lock + 客诉台账 · 账期 ${evalMonth}`,
          formula: `2h核价响应分(满分10) + 零有效客诉分(${toNum(d.validComplaintCount) === 0 ? 5 : 0}/5) = ${fmtMoney(d.p0Score)} 分`,
          linkLabel: '前往报价体系台账',
          to: { path: '/crm/marketing/quote-rates' },
          transparency: '询价单接单回执时间戳确定性计算'
        }
      }
    ]
  }
}

export function buildDirectKpiDrilldownSpec(roleSample = {}, roleType = 'D', evalMonth = '2026-11') {
  const kpi = roleSample.kpi || {}
  const pay = roleSample.payroll || {}
  const qEval = roleSample.quarterlyEval || null
  const ev = kpi.drilldownEvidence || {}
  const isM = roleType === 'M'

  return {
    key: `direct-kpi-${roleType}`,
    title: `${roleSample.empName || (isM ? '招商经理' : '招商业务')}（${pay.gradeCode || roleType}）过程绩效与定档下钻`,
    primaryText: `${fmtMoney(kpi.totalScore)} 分（${kpi.kpiGrade || 'A'} 档 · 系数 ${kpi.kpiCoeff ?? '1.0000'}）`,
    badgeText: `过程实发 ¥${fmtMoney(pay.processKpiPay)}`,
    badgeType: 'success',
    question: `${roleSample.empName || '该自聘员工'} 本月过程绩效系数 ${kpi.kpiCoeff ?? '1.0000'} 与下季定档结论是如何从日常打卡、首响 SLA 与陪访物证算出的？`,
    engineBadge: '自聘双角色考核与知人网关引擎 V3DirectKpiAndHrEngine',
    logicNote: isM
      ? '经理 M 采用「基本岗薪 + 管理绩效补贴 × K_kpi」结构：考核团队拜访达标率&30min首响率(40分) + 经理联合陪访&48h日志批阅(35分) + 团队破零率(25分)；直管在岗 D < 2 人自动暂停管理补贴退回对应 D 档。'
      : '业务 D 采用「80% 基本岗薪 + 20% 过程绩效基数 × K_kpi」结构：考核 LBS≤500m 有效拜访(40分) + 系统商机30min首响&新增意向(35分) + 定制报价/带看&拓新散客P1(25分)；纯直营单量达 1.5 倍免考核带人数直升。',
    rows: [
      {
        key: `${roleType}-m1`,
        label: isM ? '维度一：团队拜访达标率与 30min 首响 SLA（满分 40）' : '维度一：LBS ≤ 500m 实地门头打卡拜访（满分 40）',
        value: `${fmtMoney(kpi.metric1Score)} 分`,
        verdict: isM
          ? `团队拜访达标 ${fmtPctFromRatio(ev.teamVisitComplianceRate)} · 团队首响 ${fmtPctFromRatio(ev.teamSla30mRate)}`
          : `有效围栏拜访 ${fmtInt(ev.validLbsVisits)} 家次（满额基准 24 家次）`,
        evidence: {
          raw: JSON.stringify(ev),
          source: `数据表：crm_mkt_staff_visit_log + crm_mkt_staff_monthly_kpi · 账期 ${evalMonth}`,
          formula: isM
            ? `20×团队拜访率 + 20×团队首响率判定 = ${fmtMoney(kpi.metric1Score)} / 40.00`
            : `min(40, ${fmtInt(ev.validLbsVisits)} ÷ 24 × 40) = ${fmtMoney(kpi.metric1Score)} / 40.00`,
          linkLabel: '前往公海线索与跟进记录',
          to: { path: '/crm/marketing/public-sea' },
          transparency: 'LBS 500米电子围栏 + 实时门头水印照硬校验（超距自动剔除）'
        }
      },
      {
        key: `${roleType}-m2`,
        label: isM ? '维度二：经理师徒联合陪访与 48h 日志批阅（满分 35）' : '维度二：外接系统商机 30min 首响率与新增有效商机（满分 35）',
        value: `${fmtMoney(kpi.metric2Score)} 分`,
        verdict: isM
          ? `联合陪访 ${fmtInt(ev.managerCoVisits)} 次 · 48h批阅率 ${fmtPctFromRatio(ev.logReview48hRate)}`
          : `30min 首响率 ${fmtPctFromRatio(ev.firstResp30mRate)} · 新增有效商机 ${fmtInt(ev.newValidLeads)} 户`,
        evidence: {
          raw: JSON.stringify({ metric2Score: kpi.metric2Score }),
          source: `数据表：crm_mkt_staff_visit_log (co_manager_id) + 商机分配流水 · 账期 ${evalMonth}`,
          formula: `维度二核定得分 = ${fmtMoney(kpi.metric2Score)} / 35.00`,
          linkLabel: '前往客户管理跟进台账',
          to: { path: '/crm/marketing/customer' },
          transparency: '系统派单时间戳与陪访双人同框定位自动核验'
        }
      },
      {
        key: `${roleType}-m3`,
        label: isM ? '维度三：直管团队月度破零率（满分 25）' : '维度三：定制报价/带看推进与新增活跃散客 P1（满分 25）',
        value: `${fmtMoney(kpi.metric3Score)} 分`,
        verdict: isM
          ? `下属破零率 ${fmtPctFromRatio(ev.teamOrderBreakingRate)}（≥80% 满分）`
          : `定制报价/带看 ${fmtInt(ev.quoteOrShowingCount)} 次 · 拓新活跃 P1 ${fmtInt(ev.newActiveP1Count)} 人`,
        evidence: {
          raw: JSON.stringify({ metric3Score: kpi.metric3Score, kpiCoeff: kpi.kpiCoeff }),
          source: `数据表：crm_mkt_staff_monthly_kpi + 知人同步箱(${roleSample.zhirenEmpNo || 'ZR'}) · 账期 ${evalMonth}`,
          formula: `总分 ${fmtMoney(kpi.totalScore)} → 对应系数 K_kpi = ${kpi.kpiCoeff}（A≥85为1.0，B按实际得分率，C为0.5，D<60或飞单归0）`,
          linkLabel: '前往报价体系台账',
          to: { path: '/crm/marketing/quote-rates' },
          transparency: '幂等同步集团知人 HR 系统（或本地闭环算薪单）'
        }
      },
      ...(qEval ? [{
        key: `${roleType}-quarter`,
        label: '季度自动定档演进模拟（支持纯直营 1.5x 免带人直升与缓冲降 1 档）',
        value: `${qEval.previousGrade} → ${qEval.nextGrade}`,
        verdict: `折算日均单量 ${fmtInt(qEval.weightedDailyOrders)} 单/天`,
        evidence: {
          raw: JSON.stringify(qEval),
          source: '引擎：V3DirectKpiAndHrEngine.evaluateQuarterlyGrade（每季首月 1 日 02:00 定时任务）',
          formula: '折算日均单量 = 自营单×100% + 直带散客P1×50% + 归口外部P4×20%',
          linkLabel: '前往规则与字典配置',
          to: { path: '/crm/marketing/setting' },
          transparency: '确定性阶梯晋降级算法（新入职 90 天保护期免降档）'
        }
      }] : [])
    ]
  }
}
