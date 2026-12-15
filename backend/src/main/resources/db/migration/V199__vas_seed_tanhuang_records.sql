-- V199 灌入「小卖部 · 弹簧机」(VAS-01B) 2026年6~11月实际收入与支付手续费汇总（幂等）

UPDATE vas_project
SET partner_name = '弹簧机运营商（汇付渠道）',
    billing_terms = '汇付T+1结算，总流水扣减支付手续费后为实际结算净入账',
    metric_label = '有交易天次',
    metric_unit = '天',
    remark = '支持直接上传弹簧机导出的 .xls/.xlsx 收入账单自动按月汇总'
WHERE code = 'VAS-01B' AND deleted = 0;

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-06', 2570.50, 15.50, 2555.00, 8.00, 'MANUAL', '6月弹簧机账单(刘俊添)：总流水2570.50，手续费15.50，实际结算2555.00'
FROM vas_project p WHERE p.code = 'VAS-01B' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-06' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-07', 22430.30, 136.24, 22294.06, 31.00, 'MANUAL', '7月弹簧机账单(刘俊添)：总流水22430.30，手续费136.24，实际结算22294.06'
FROM vas_project p WHERE p.code = 'VAS-01B' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-07' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-08', 38192.40, 234.01, 37958.39, 31.00, 'MANUAL', '8月弹簧机账单合并(刘俊添23485.96+邱温雅14472.43)：总流水38192.40，手续费234.01，实际结算37958.39'
FROM vas_project p WHERE p.code = 'VAS-01B' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-08' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-09', 38621.30, 236.50, 38384.80, 30.00, 'MANUAL', '9月弹簧机账单(邱温雅)：总流水38621.30，手续费236.50，实际结算38384.80'
FROM vas_project p WHERE p.code = 'VAS-01B' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-09' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-10', 35163.80, 215.50, 34948.30, 31.00, 'MANUAL', '10月弹簧机账单(邱温雅)：总流水35163.80，手续费215.50，实际结算34948.30'
FROM vas_project p WHERE p.code = 'VAS-01B' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-10' AND r.deleted = 0);

INSERT INTO vas_monthly_record (project_id, period, revenue, cost, net_profit, metric_value, source_type, remark)
SELECT p.id, '2026-11', 19490.00, 120.01, 19369.99, 30.00, 'MANUAL', '11月弹簧机账单(邱温雅)：总流水19490.00，手续费120.01，实际结算19369.99'
FROM vas_project p WHERE p.code = 'VAS-01B' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM vas_monthly_record r WHERE r.project_id = p.id AND r.period = '2026-11' AND r.deleted = 0);
