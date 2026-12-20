-- V209: 租客档案升级（入驻时间、多联系人、关联房源、营业执照附件），幂等安全，保留全部历史数据

SET @col_cnt = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'biz_tenant' AND COLUMN_NAME = 'move_in_date');
SET @sql = IF(@col_cnt = 0,
  'ALTER TABLE biz_tenant
     ADD COLUMN move_in_date VARCHAR(32) NULL COMMENT ''入驻时间(如 2026.5)'' AFTER name,
     ADD COLUMN contacts_json TEXT NULL COMMENT ''多联系人JSON [{name,phone,role}]'' AFTER phone,
     ADD COLUMN room_ids_json TEXT NULL COMMENT ''关联房源ID数组JSON'' AFTER project_id,
     ADD COLUMN room_names VARCHAR(500) NULL COMMENT ''关联房源房号汇总'' AFTER room_ids_json,
     ADD COLUMN license_file_id BIGINT NULL COMMENT ''营业执照文件ID'' AFTER credit_code',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
