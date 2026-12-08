-- =====================================================================
-- V177 全民营销升级:
--   1) P0~P4 岗位称号更新:
--      P4 = 招商事业部总监 / P3 = 资深招商经理 / P2 = 高级招商主管 / P1 = 招商专员 / P0 = 驻仓客户经理
--   2) crm_position 扩展自动升级条件与默认分佣标准字段 (P1->P2->P3->P4)
--   3) crm_service_contract 新增签约时伙伴职级与分佣标准快照字段 (升级前老合同不变, 升级后新合同按新标准)
--   4) sys_menu 新增「直营管理」菜单 (/crm/marketing/direct-mgmt) 并授权给管理员及营销角色
-- =====================================================================

-- 1) 确保 P0~P4 均存在并更新为新称号
INSERT INTO crm_position (code, name, sort, share_pct, share_min_pct, lock_cap, promote_amount, promote_orders, team_counted, demote_enabled, status, tenant_id, create_by, create_time, version, deleted)
SELECT 'P0', '驻仓客户经理', 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 'system', NOW(), 1, 0
WHERE NOT EXISTS (SELECT 1 FROM crm_position WHERE code = 'P0' AND deleted = 0);

UPDATE crm_position SET name = '驻仓客户经理'   WHERE code = 'P0' AND deleted = 0;
UPDATE crm_position SET name = '招商专员'       WHERE code = 'P1' AND deleted = 0;
UPDATE crm_position SET name = '高级招商主管'   WHERE code = 'P2' AND deleted = 0;
UPDATE crm_position SET name = '资深招商经理'   WHERE code = 'P3' AND deleted = 0;
UPDATE crm_position SET name = '招商事业部总监' WHERE code = 'P4' AND deleted = 0;

-- 2) 扩展 crm_position 自动晋升条件与各职级分佣标准字段
ALTER TABLE crm_position
    ADD COLUMN promote_clients          INT           NOT NULL DEFAULT 0    COMMENT '自动升级门槛:在履约客户数',
    ADD COLUMN promote_orders_90d       BIGINT        NOT NULL DEFAULT 0    COMMENT '自动升级门槛:近90天有效出库单量',
    ADD COLUMN auto_promote_enabled     TINYINT       NOT NULL DEFAULT 1    COMMENT '是否开启达标自动升级(1开启 0关闭)',
    ADD COLUMN default_commission_rate  DECIMAL(6,2)  NOT NULL DEFAULT 0.00 COMMENT '该职级默认分佣标准比例%(新签合同继承快照)',
    ADD COLUMN default_per_order_amount DECIMAL(14,3) NULL                  COMMENT '该职级默认每单分佣标准(元/单,可选参考)';

UPDATE crm_position SET promote_clients = 0, promote_orders_90d = 0,      auto_promote_enabled = 0, default_commission_rate = 15.00,  default_per_order_amount = 0.020 WHERE code = 'P0' AND deleted = 0;
UPDATE crm_position SET promote_clients = 0, promote_orders_90d = 0,      auto_promote_enabled = 0, default_commission_rate = 50.00,  default_per_order_amount = NULL  WHERE code = 'P1' AND deleted = 0;
UPDATE crm_position SET promote_clients = 1, promote_orders_90d = 30000,  auto_promote_enabled = 1, default_commission_rate = 70.00,  default_per_order_amount = NULL  WHERE code = 'P2' AND deleted = 0;
UPDATE crm_position SET promote_clients = 3, promote_orders_90d = 150000, auto_promote_enabled = 1, default_commission_rate = 85.00,  default_per_order_amount = NULL  WHERE code = 'P3' AND deleted = 0;
UPDATE crm_position SET promote_clients = 6, promote_orders_90d = 450000, auto_promote_enabled = 1, default_commission_rate = 100.00, default_per_order_amount = NULL  WHERE code = 'P4' AND deleted = 0;

-- 3) 服务合同增加签约职级与分佣标准不可变快照字段 (升级前老合同不变, 升级后新合同按新标准)
ALTER TABLE crm_service_contract
    ADD COLUMN partner_position_snapshot    VARCHAR(16)  NULL COMMENT '签约时成交伙伴职级快照(P0~P4),伙伴升级后本合同保持原标准不变',
    ADD COLUMN commission_rate_snapshot     DECIMAL(6,2) NULL COMMENT '签约时成交伙伴职级分佣标准比例快照(%)',
    ADD COLUMN commission_chain_snapshot    TEXT         NULL COMMENT '签约时分佣链路与阶梯不可变JSON快照',
    ADD COLUMN commission_standard_locked_at DATETIME    NULL COMMENT '合同分佣标准快照锁定时间';

-- 回填存量已签合同的签约职级快照(避免新升级影响既有老合同)
UPDATE crm_service_contract c
JOIN crm_promoter p ON p.id = c.partner_id
SET c.partner_position_snapshot = p.position_code,
    c.commission_rate_snapshot = COALESCE(
        (SELECT pos.default_commission_rate
           FROM crm_position pos
          WHERE pos.code COLLATE utf8mb4_unicode_ci = p.position_code COLLATE utf8mb4_unicode_ci
            AND pos.deleted = 0
          LIMIT 1),
        CASE p.position_code
            WHEN 'P4' THEN 100.00
            WHEN 'P3' THEN 85.00
            WHEN 'P2' THEN 70.00
            WHEN 'P1' THEN 50.00
            WHEN 'P0' THEN 15.00
            ELSE 50.00
        END
    ),
    c.commission_standard_locked_at = COALESCE(c.effective_at, c.signed_at, c.create_time, NOW())
WHERE c.deleted = 0
  AND c.partner_id IS NOT NULL
  AND c.partner_position_snapshot IS NULL;

-- 4) 新增「直营管理」菜单并授权给管理员与营销相关角色
INSERT INTO sys_menu (parent_id, name, type, path, component, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT COALESCE((SELECT parent_id FROM sys_menu WHERE path = '/crm/marketing/promoter' AND deleted = 0 ORDER BY id LIMIT 1), 0),
       '直营管理', 2, '/crm/marketing/direct-mgmt', 'crm/marketing/DirectManagement', 12, 1, 1, 1, 'system', NOW(), 1, 0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/crm/marketing/direct-mgmt' AND deleted = 0);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.path = '/crm/marketing/direct-mgmt' AND m.deleted = 0
WHERE r.code IN ('admin', 'mkt_ops', 'mkt_sales', 'mkt_finance') AND r.deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.id AND rm.menu_id = m.id
  );
