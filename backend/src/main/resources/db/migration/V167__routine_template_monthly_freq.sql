-- V167: 巡检模板支持「每月一次」(MONTHLY) 频率模式，新增 month_day 字段（兼容 MySQL 8.0 幂等加列）
SET @col_month_day := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'pm_routine_template'
      AND COLUMN_NAME = 'month_day'
);

SET @sql_month_day := IF(@col_month_day = 0,
    'ALTER TABLE pm_routine_template ADD COLUMN month_day INT DEFAULT 1 COMMENT ''每月执行日期(1-31,仅MONTHLY模式有效)'' AFTER weekdays',
    'SELECT 1');
PREPARE stmt_month_day FROM @sql_month_day;
EXECUTE stmt_month_day;
DEALLOCATE PREPARE stmt_month_day;
