-- V213: 云仓服务合同保证金收缴确认与物业财务 fin_bill 解耦，在合同页面独立收缴确认

SET @c1 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_service_contract' AND COLUMN_NAME = 'deposit_paid_amount');
SET @sql = IF(@c1 = 0,
  'ALTER TABLE crm_service_contract ADD COLUMN deposit_paid_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT ''已收缴保证金金额(元)'' AFTER deposit',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @c2 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_service_contract' AND COLUMN_NAME = 'deposit_paid_at');
SET @sql = IF(@c2 = 0,
  'ALTER TABLE crm_service_contract ADD COLUMN deposit_paid_at DATETIME NULL COMMENT ''保证金收缴确认时间'' AFTER deposit_paid_amount',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @c3 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_service_contract' AND COLUMN_NAME = 'deposit_confirmed_by');
SET @sql = IF(@c3 = 0,
  'ALTER TABLE crm_service_contract ADD COLUMN deposit_confirmed_by VARCHAR(64) NULL COMMENT ''保证金收缴确认人'' AFTER deposit_paid_at',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @c4 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_service_contract' AND COLUMN_NAME = 'deposit_confirm_remark');
SET @sql = IF(@c4 = 0,
  'ALTER TABLE crm_service_contract ADD COLUMN deposit_confirm_remark VARCHAR(255) NULL COMMENT ''保证金收缴备注/流水凭证'' AFTER deposit_confirmed_by',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 历史已在 fin_bill 收齐的云仓合同保证金，自动回填为已收缴确认（兼容存量数据与 S6 定级）
UPDATE crm_service_contract c
  JOIN fin_bill b
    ON b.contract_id = c.id
   AND b.tenant_id = c.tenant_id
   AND b.deleted = 0
   AND b.source = 'mkt_service'
   AND b.direction = 1
   AND b.fee_type = '保证金'
   AND b.billing_key = CONCAT('mkt_service:', c.id, ':first')
   AND b.status = 5
   AND b.paid_amount >= c.deposit
   SET c.deposit_paid_amount = b.paid_amount,
       c.deposit_paid_at = COALESCE(b.update_time, NOW()),
       c.deposit_confirmed_by = COALESCE(b.update_by, 'system'),
       c.deposit_confirm_remark = '历史保证金收款自动回填'
 WHERE c.deleted = 0
   AND c.deposit > 0
   AND c.deposit_paid_at IS NULL;

-- 清理此前自动开入物业财务 fin_bill 但尚未收款的云仓合同保证金空账单，避免污染 04 财务模块
UPDATE fin_bill
   SET deleted = 1,
       update_by = 'V213_decouple',
       update_time = NOW()
 WHERE deleted = 0
   AND source = 'mkt_service'
   AND fee_type = '保证金'
   AND status = 3
   AND COALESCE(paid_amount, 0) = 0;

