-- V204: 员工信息表 oa_park_staff 新增无犯罪记录证明附件字段（幂等加列，不影响现有员工数据）
-- ---------------------------------------------------------------------------

SET @col_no_crime_fid := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'oa_park_staff'
      AND COLUMN_NAME = 'no_crime_file_id'
);
SET @sql_no_crime_fid := IF(@col_no_crime_fid = 0,
    'ALTER TABLE oa_park_staff ADD COLUMN no_crime_file_id BIGINT DEFAULT NULL COMMENT ''无犯罪记录证明文件ID'' AFTER id_card_back_url',
    'SELECT 1');
PREPARE stmt_no_crime_fid FROM @sql_no_crime_fid;
EXECUTE stmt_no_crime_fid;
DEALLOCATE PREPARE stmt_no_crime_fid;

SET @col_no_crime_url := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'oa_park_staff'
      AND COLUMN_NAME = 'no_crime_url'
);
SET @sql_no_crime_url := IF(@col_no_crime_url = 0,
    'ALTER TABLE oa_park_staff ADD COLUMN no_crime_url VARCHAR(255) DEFAULT '''' COMMENT ''无犯罪记录证明URL'' AFTER no_crime_file_id',
    'SELECT 1');
PREPARE stmt_no_crime_url FROM @sql_no_crime_url;
EXECUTE stmt_no_crime_url;
DEALLOCATE PREPARE stmt_no_crime_url;
