-- V210: 正式合同区分「租赁合同 (LEASE)」与「物业合同 (PROPERTY)」（幂等安全，保留全部历史数据）

SET @col_cnt = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'biz_contract' AND COLUMN_NAME = 'contract_category');
SET @sql = IF(@col_cnt = 0,
  'ALTER TABLE biz_contract ADD COLUMN contract_category VARCHAR(24) NOT NULL DEFAULT ''LEASE'' COMMENT ''正式合同分类: LEASE=租赁合同 / PROPERTY=物业合同'' AFTER contract_type',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 仅对特征明确属于物业合同的历史记录自动归类为 PROPERTY，其余保留为 LEASE
UPDATE biz_contract
   SET contract_category = 'PROPERTY'
 WHERE deleted = 0
   AND contract_category = 'LEASE'
   AND (
     UPPER(IFNULL(code, '')) LIKE '%WY%'
     OR IFNULL(remark, '') LIKE '%物业合同%'
     OR IFNULL(remark, '') LIKE '%物业服务%'
     OR (COALESCE(rent_price, 0) = 0 AND COALESCE(property_price, 0) > 0)
   );
