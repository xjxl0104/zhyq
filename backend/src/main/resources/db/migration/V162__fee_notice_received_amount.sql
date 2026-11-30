-- 水电/垃圾费通知单 与 租金/物业管理费通知单 新增「实收金额」字段（由 AI 回执识别自动写入或人工核对登记）
SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'eng_fee_notice'
      AND COLUMN_NAME = 'received_amount'
);
SET @sql := IF(@col_exists = 0,
    'ALTER TABLE eng_fee_notice ADD COLUMN received_amount DECIMAL(14,2) NULL COMMENT ''回执实收金额(AI识别或人工核对登记)'' AFTER total_due',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'eng_lease_fee_notice'
      AND COLUMN_NAME = 'received_amount'
);
SET @sql := IF(@col_exists = 0,
    'ALTER TABLE eng_lease_fee_notice ADD COLUMN received_amount DECIMAL(14,2) NULL COMMENT ''回执实收金额(AI识别或人工核对登记)'' AFTER total_due',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
