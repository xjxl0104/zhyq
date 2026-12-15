-- MySQL 8。使用只读账号在目标库副本执行。只输出结构和版本，不输出客户或账务数据。
SELECT DATABASE() AS selected_schema, VERSION() AS mysql_version,
       @@collation_server AS server_collation, @@collation_database AS schema_collation;

-- 空白库会显示缺表。旧库按实际版本核对，禁止仅根据这份清单直接修改表结构。
WITH comparisons AS (
  SELECT 'V90' AS migration, 'crm_erp_unmapped' AS left_table, 'order_no' AS left_col,
         'crm_erp_order_state' AS right_table, 'order_no' AS right_col
  UNION ALL SELECT 'V90','crm_erp_event_inbox','order_no','crm_erp_order_state','order_no'
  UNION ALL SELECT 'V144','biz_tenant','name','eng_lease_contract','tenant_name'
  UNION ALL SELECT 'V144','biz_contract','code','eng_lease_contract','agreement_no'
)
SELECT c.*, a.collation_name AS left_collation, b.collation_name AS right_collation,
       CASE WHEN a.column_name IS NULL OR b.column_name IS NULL THEN 'MISSING'
            WHEN a.collation_name = b.collation_name THEN 'MATCH'
            ELSE 'REVIEW' END AS comparison_status
FROM comparisons c
LEFT JOIN information_schema.columns a ON a.table_schema = DATABASE()
 AND a.table_name = c.left_table AND a.column_name = c.left_col
LEFT JOIN information_schema.columns b ON b.table_schema = DATABASE()
 AND b.table_name = c.right_table AND b.column_name = c.right_col;

-- 以下仅用于已有默认 Flyway 历史表的库。自定义表名时按部署配置替换。
SELECT installed_rank, version, script, checksum, success
FROM flyway_schema_history
WHERE version IN ('90','144','179','180','181','182','183') OR success = 0
ORDER BY installed_rank;

-- 仅限已成功执行 V157 的库。V182 会无条件将全表这三列置零，包含自定义档位。
SELECT COUNT(*) AS grade_count,
       COUNT(CASE WHEN base_pay <> 0 OR kpi_base_pay <> 0 OR total_fixed_pay <> 0 THEN 1 END) AS nonzero_grades
FROM crm_direct_grade_rule;
