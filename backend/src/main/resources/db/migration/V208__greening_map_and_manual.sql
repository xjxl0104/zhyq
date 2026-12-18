-- V208: 绿化养护升级：苗木室外图纸定位坐标 + 可编辑四季养护手册（幂等，不动已有数据）

SET @col_cnt = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'pm_greening_plant' AND COLUMN_NAME = 'map_floor_id');
SET @sql = IF(@col_cnt = 0,
  'ALTER TABLE pm_greening_plant
     ADD COLUMN map_floor_id BIGINT NULL COMMENT ''定位室外图纸所属楼层ID'' AFTER zone_name,
     ADD COLUMN map_plan_file_id BIGINT NULL COMMENT ''定位室外图纸文件ID'' AFTER map_floor_id,
     ADD COLUMN map_x DECIMAL(10,8) NULL COMMENT ''室外图纸主定位X(0~1)'' AFTER map_plan_file_id,
     ADD COLUMN map_y DECIMAL(10,8) NULL COMMENT ''室外图纸主定位Y(0~1)'' AFTER map_x,
     ADD COLUMN map_points_json TEXT NULL COMMENT ''室外图纸多点位标注JSON'' AFTER map_y',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS pm_greening_manual (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 1,
  manual_key VARCHAR(64) NOT NULL DEFAULT 'DEFAULT',
  content_json LONGTEXT NOT NULL COMMENT '四季养护手册完整JSON',
  update_by VARCHAR(64) NULL,
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT NOT NULL DEFAULT 0,
  UNIQUE KEY uk_greening_manual_key (tenant_id, manual_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='绿化四季养护手册配置表';
