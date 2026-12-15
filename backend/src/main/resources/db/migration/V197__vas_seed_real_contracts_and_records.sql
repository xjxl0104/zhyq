-- V197 灌入 08 园区增值看板已核实的真实合同信息与 2026 年 9~12 月实际收支/业务指标数据（幂等）

-- 1) 电梯广告（驰众广告有限公司 / 分众传媒）
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '驰众广告有限公司（分众传媒）',
    contract_no = 'A9-GZYJ20260017 / A9-GZSM20260019',
    contract_start = '2026-10-01',
    contract_end = '2028-09-30',
    contract_amount = 24000.00,
    annual_target = 12000.00,
    billing_terms = '3台LCD(2000元/台/年)+4台2.0数码海报(1500元/台/年)=12000元/年，每半年首月25日前付6000元（当月10日前开票）',
    contact_name = '李永锋',
    contact_phone = '020-66220852',
    remark = '税号913302010749095915（一般纳税人），含场地费/电费/管理费/税费'
WHERE code = 'VAS-02' AND deleted = 0;

-- 2) 停车管理（独立停车场系统）
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '独立停车场系统',
    billing_terms = '独立停车场系统月度收入汇总',
    remark = '按月录入停车场独立系统收入'
WHERE code = 'VAS-03' AND deleted = 0;

-- 3) 光伏电费差价（暂无差价，跟踪消纳电量）
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '园区水电账期',
    billing_terms = '当前暂无差价可赚，仅跟踪月度光伏用电量',
    remark = '暂无差价可赚'
WHERE code = 'VAS-04' AND deleted = 0;

-- 4) 食堂经营（空）
UPDATE vas_project
SET op_status = 'VACANT',
    partner_name = NULL,
    remark = '暂无经营'
WHERE code = 'VAS-05' AND deleted = 0;

-- 5) 地磅管理（黄志伟）
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '黄志伟',
    contract_no = 'DIPARK-地磅租赁-2026001',
    contract_start = '2026-11-20',
    contract_end = '2029-11-19',
    contract_amount = 72000.00,
    annual_target = 24000.00,
    billing_terms = '固定租金2000元/月(每月30日前付)+抽成(≤10吨3元/车、>10吨5元/车，园区租户免收)；履约保证金4000元；无需开票',
    contact_name = '黄志伟',
    contact_phone = '18829975810',
    remark = '1号地磅(100吨/3m×16m)，租期36个月，地磅用电由甲方承担'
WHERE code = 'VAS-06' AND deleted = 0;

-- 6) 快递柜（广州宏铭快运有限公司）
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '广州宏铭快运有限公司',
    contract_no = 'DIPARK-快递柜-2026',
    contract_start = '2026-12-01',
    contract_end = '2029-11-30',
    contract_amount = 9600.00,
    annual_target = 3200.00,
    billing_terms = '3200元/年（按年支付，每期起始3日内转账；收款后10个工作日内开等额增值税发票）',
    contact_name = '广州宏铭快运有限公司',
    contact_phone = '13501514408',
    remark = '3㎡场地投放1组智能快递柜，电费甲方承担，无水费'
WHERE code = 'VAS-07' AND deleted = 0;

-- 7) 外墙广告（空） & 8) 其他介绍费（空）
UPDATE vas_project
SET op_status = 'VACANT',
    partner_name = NULL,
    remark = '空置待招'
WHERE code IN ('VAS-08', 'VAS-09') AND deleted = 0;

-- 9) 室外充电桩（广州好易点数字服务有限公司）
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '广州好易点数字服务有限公司',
    contract_no = 'DIPARK-充电桩用电-2026',
    contract_start = '2026-06-05',
    contract_end = '2034-06-05',
    billing_terms = '用电服务费=实际用电量×(当月供电电价+0.1元/度)；每月15日对账、7日内付款，开具等额服务费发票',
    contact_name = '陈淋',
    contact_phone = '18280066769',
    remark = '8年期，税号91440111MACTQLMD0H'
WHERE code = 'VAS-10' AND deleted = 0;

-- 10) 四害消杀（昕尼（广州）有害生物防治有限公司）
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '昕尼（广州）有害生物防治有限公司',
    contract_no = 'DIPARK-四害消杀-2026',
    contract_start = '2026-09-10',
    contract_end = '2029-09-09',
    billing_terms = '方案一(公区月结)：四害1600元/次+白蚁1380元/次(2980元/月)；方案二(2-7层租户按次)：600元起(四害0.15元/㎡、白蚁0.2元/㎡)',
    contact_name = '冯思博',
    contact_phone = '13580408081',
    remark = '3年期，含人工/药剂/税费，提前5日交工作记录表与合规发票'
WHERE code = 'VAS-11' AND deleted = 0;

-- 11) 园区充电桩（融益新能源科技（广州）有限公司，自建5台7kW交流桩）
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '融益新能源科技（广州）有限公司',
    contract_no = 'DIPARK-园区充电桩-20261201',
    contract_start = '2026-12-02',
    contract_end = '2027-12-01',
    contract_amount = 7091.00,
    billing_terms = '自建5台7kW鸿嘉利交流桩采购安装总价7091元(含1%普票，40%/40%/20%分期付)；使用「充充有电」小程序扫码收费创收',
    contact_name = '汤素丽',
    contact_phone = '13535553446',
    remark = '质保12个月，税号91440101MA5CYMG20G'
WHERE code = 'VAS-12' AND deleted = 0;

-- 12) 鑫晨卫生间
UPDATE vas_project
SET op_status = 'ACTIVE',
    partner_name = '鑫晨',
    remark = '待补充鑫晨卫生间合同明细'
WHERE code = 'VAS-13' AND deleted = 0;

-- ---------------- 写入已核实的 2026 年月度真实数据（幂等） ----------------

-- 停车场收入：9月 3700、10月 4305、11月 2828
INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-09', 3700.00, 0.00, 3700.00, NULL, 'MANUAL', '9月停车场收入'
FROM vas_project p WHERE p.code = 'VAS-03' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-09' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-10', 4305.00, 0.00, 4305.00, NULL, 'MANUAL', '10月停车场收入'
FROM vas_project p WHERE p.code = 'VAS-03' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-10' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-11', 2828.00, 0.00, 2828.00, NULL, 'MANUAL', '11月停车场收入'
FROM vas_project p WHERE p.code = 'VAS-03' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-11' AND r.deleted = 0);

-- 光伏电费差价：10月 21372度、11月 38228度（暂无差价可赚）
INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-10', 0.00, 0.00, 0.00, 21372.00, 'MANUAL', '10月光伏用电21372度，暂无差价可赚'
FROM vas_project p WHERE p.code = 'VAS-04' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-10' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-11', 0.00, 0.00, 0.00, 38228.00, 'MANUAL', '11月光伏用电38228度，暂无差价可赚'
FROM vas_project p WHERE p.code = 'VAS-04' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-11' AND r.deleted = 0);

-- 园区充电桩：12月采购及安装投入成本 7091元
INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-12', 0.00, 7091.00, -7091.00, 5.00, 'MANUAL', '5台7kW交流充电桩采购及安装投入成本(优惠后总价7091元)'
FROM vas_project p WHERE p.code = 'VAS-12' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-12' AND r.deleted = 0);
