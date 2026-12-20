-- V211: 修正历史正式合同分类（原有合同均为租赁合同 LEASE）+ 缴费基础台账增加关联正式物业合同ID（纯增量、绝不改动缴费模块已有数据）

-- 1. 原有正式合同全部属于租赁合同：将 V210 误归类为 PROPERTY 的既有非独立物业合同恢复为 LEASE
UPDATE biz_contract
   SET contract_category = 'LEASE'
 WHERE deleted = 0
   AND contract_category = 'PROPERTY'
   AND UPPER(TRIM(IFNULL(code, ''))) NOT LIKE 'WYFW%'
   AND IFNULL(source, '') <> '物业合同台账初始化';

-- 2. 缴费管理合同基础台账增加关联正式物业合同ID字段（可空，仅用于新建/编辑时关联正式物业合同，不动任何已有缴费数据）
SET @col_cnt = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'property_biz_contract_id');
SET @sql = IF(@col_cnt = 0,
  'ALTER TABLE eng_lease_contract ADD COLUMN property_biz_contract_id BIGINT NULL COMMENT ''关联正式物业合同ID(biz_contract.id)'' AFTER biz_contract_id',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
