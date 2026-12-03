-- V171: 合同基础台账 eng_lease_contract 开票信息增加纳税人类型（一般纳税人 / 小规模纳税人）
SET @c_tp := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'eng_lease_contract'
      AND COLUMN_NAME = 'invoice_taxpayer_type'
);
SET @s_tp := IF(
    @c_tp = 0,
    'ALTER TABLE eng_lease_contract ADD COLUMN invoice_taxpayer_type VARCHAR(32) DEFAULT '''' COMMENT ''纳税人类型(一般纳税人/小规模纳税人)'' AFTER invoice_type',
    'SELECT 1'
);
PREPARE st_tp FROM @s_tp;
EXECUTE st_tp;
DEALLOCATE PREPARE st_tp;
