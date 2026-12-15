-- V198 小卖部拆分为三台/三类机器（大黄鹅、弹簧机、元气森林），并灌入大黄鹅 2026年8~11月实际收入与手续费明细（幂等）

-- 1) 原 VAS-01 升级为「小卖部 · 大黄鹅」，避免与总小卖部重复统计
UPDATE vas_project
SET name = '小卖部 · 大黄鹅',
    partner_name = '大黄鹅智能货柜（机构100058452）',
    billing_terms = '微信/支付宝扫码销售收入，扣减交易手续费与算法识别费后为实际净入账',
    metric_label = '有交易天数',
    metric_unit = '天',
    sort_order = 10,
    remark = '支持直接上传大黄鹅「资金明细汇总」Excel 自动按月解析汇总'
WHERE code = 'VAS-01' AND deleted = 0;

-- 2) 新增「小卖部 · 弹簧机」
INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-01B', '小卖部 · 弹簧机', 'VENUE', 'EXTERNAL_MANUAL', 'ACTIVE', '弹簧机独立后台', '月度订单', '单', 0.00, 12, '独立弹簧机后台，支持月报或爬虫同步'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-01B' AND deleted = 0);

-- 3) 新增「小卖部 · 元气森林」
INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-01C', '小卖部 · 元气森林', 'VENUE', 'EXTERNAL_MANUAL', 'ACTIVE', '元气森林手机端APP', '月度销量', '瓶', 0.00, 14, '手机端APP，暂手工填报，待后续有网页端再接入爬取'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-01C' AND deleted = 0);

-- 4) 灌入「小卖部 · 大黄鹅」2026年8月~11月实际收支（与大黄鹅账户余额 13808.28 逐分一致）
INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-08', 1630.20, 39.91, 1590.29, 17.00, 'MANUAL', '微信1493.80+支付宝144.50-退款8.10；手续费及算法费39.91，实际净入账1590.29'
FROM vas_project p WHERE p.code = 'VAS-01' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-08' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-09', 3302.50, 79.21, 3223.29, 30.00, 'MANUAL', '微信3053.10+支付宝249.40；手续费及算法费79.21，实际净入账3223.29'
FROM vas_project p WHERE p.code = 'VAS-01' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-09' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-10', 6684.90, 144.51, 6540.39, 31.00, 'MANUAL', '微信6335.50+支付宝349.40；手续费及算法费144.51，实际净入账6540.39'
FROM vas_project p WHERE p.code = 'VAS-01' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-10' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-11', 2515.10, 60.79, 2454.31, 16.00, 'MANUAL', '截至11-21：微信2355.40+支付宝160.70-退款1.00；手续费及算法费60.79，实际净入账2454.31'
FROM vas_project p WHERE p.code = 'VAS-01' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-11' AND r.deleted = 0);
