-- V166: 1) 园区运营下设「员工管理」(员工信息 + 排班表)；2) 巡检任务支持多巡检人班次现场选择
-- ---------------------------------------------------------------------------

-- 1. 园区员工信息表
CREATE TABLE IF NOT EXISTS oa_park_staff (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id             BIGINT       DEFAULT 1,
    staff_no              VARCHAR(32)  DEFAULT '' COMMENT '工号',
    name                  VARCHAR(64)  NOT NULL COMMENT '姓名',
    gender                VARCHAR(16)  DEFAULT '' COMMENT '性别',
    unit_name             VARCHAR(128) DEFAULT '' COMMENT '单位名称',
    department            VARCHAR(64)  DEFAULT '' COMMENT '部门/班组',
    position              VARCHAR(64)  DEFAULT '' COMMENT '岗位',
    phone                 VARCHAR(32)  DEFAULT '' COMMENT '手机号',
    emergency_contact     VARCHAR(64)  DEFAULT '' COMMENT '紧急联系人',
    emergency_phone       VARCHAR(32)  DEFAULT '' COMMENT '紧急联系电话',
    id_card_no            VARCHAR(32)  DEFAULT '' COMMENT '身份证号',
    id_card_front_file_id BIGINT       DEFAULT NULL COMMENT '身份证人像面文件ID',
    id_card_front_url     VARCHAR(255) DEFAULT '' COMMENT '身份证人像面URL',
    id_card_back_file_id  BIGINT       DEFAULT NULL COMMENT '身份证国徽面文件ID',
    id_card_back_url      VARCHAR(255) DEFAULT '' COMMENT '身份证国徽面URL',
    entry_date            DATE         DEFAULT NULL COMMENT '入职日期',
    employment_type       VARCHAR(32)  DEFAULT 'FULL_TIME' COMMENT '用工类型:FULL_TIME全职|OUTSOURCE外包|TEMP临时',
    work_status           VARCHAR(24)  DEFAULT 'ON_DUTY' COMMENT '在职状态:ON_DUTY在职|LEAVE请假|RESIGNED离职',
    remark                VARCHAR(255) DEFAULT '' COMMENT '备注',
    create_by             VARCHAR(64)  DEFAULT 'system',
    create_time           DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by             VARCHAR(64)  DEFAULT 'system',
    update_time           DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version               INT          DEFAULT 0,
    deleted               TINYINT      DEFAULT 0,
    KEY idx_oa_staff_unit_status (unit_name, work_status, deleted),
    KEY idx_oa_staff_phone (phone, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='园区运营员工信息';

-- 2. 员工排班表
CREATE TABLE IF NOT EXISTS oa_staff_shift (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id   BIGINT       DEFAULT 1,
    staff_id    BIGINT       NOT NULL COMMENT '员工ID',
    shift_date  DATE         NOT NULL COMMENT '排班日期',
    shift_code  VARCHAR(24)  NOT NULL COMMENT '班次编码:MORNING早班|DAY白班|EVENING中班|NIGHT夜班|REST休息|LEAVE请假',
    shift_name  VARCHAR(32)  DEFAULT '' COMMENT '班次名称',
    start_time  VARCHAR(8)   DEFAULT '' COMMENT '开始时间HH:mm',
    end_time    VARCHAR(8)   DEFAULT '' COMMENT '结束时间HH:mm',
    post_area   VARCHAR(128) DEFAULT '' COMMENT '执勤区域/点位',
    remark      VARCHAR(255) DEFAULT '' COMMENT '备注',
    create_by   VARCHAR(64)  DEFAULT 'system',
    create_time DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by   VARCHAR(64)  DEFAULT 'system',
    update_time DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version     INT          DEFAULT 0,
    deleted     TINYINT      DEFAULT 0,
    KEY idx_oa_shift_staff_date (staff_id, shift_date, deleted),
    KEY idx_oa_shift_date (shift_date, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='园区员工排班表';

-- 3. 菜单与权限点：园区运营 -> 员工管理 (/oa/staff)
SET @ops_parent := COALESCE(
    (SELECT parent_id FROM (SELECT parent_id FROM sys_menu WHERE name IN ('办公管理', '办公') AND type = 1 AND deleted = 0 ORDER BY id LIMIT 1) t),
    0
);

INSERT INTO sys_menu (parent_id, name, type, path, component, icon, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT @ops_parent, '员工管理', 2, '/oa/staff', 'oa/StaffManage', 'UserFilled', 6, 1, 1, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/oa/staff' AND deleted = 0);

SET @staff_menu_id := COALESCE(
    (SELECT id FROM (SELECT id FROM sys_menu WHERE path = '/oa/staff' AND deleted = 0 ORDER BY id LIMIT 1) t),
    0
);

INSERT INTO sys_menu (parent_id, name, type, perm, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT @staff_menu_id, '员工与排班-查询', 3, 'oa:staff:query', 1, 0, 1, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perm = 'oa:staff:query' AND deleted = 0);

INSERT INTO sys_menu (parent_id, name, type, perm, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT @staff_menu_id, '员工与排班-新增', 3, 'oa:staff:add', 2, 0, 1, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perm = 'oa:staff:add' AND deleted = 0);

INSERT INTO sys_menu (parent_id, name, type, perm, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT @staff_menu_id, '员工与排班-编辑', 3, 'oa:staff:edit', 3, 0, 1, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perm = 'oa:staff:edit' AND deleted = 0);

INSERT INTO sys_menu (parent_id, name, type, perm, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT @staff_menu_id, '员工与排班-删除', 3, 'oa:staff:delete', 4, 0, 1, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perm = 'oa:staff:delete' AND deleted = 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.deleted = 0 AND (m.path = '/oa/staff' OR m.perm LIKE 'oa:staff:%')
WHERE r.deleted = 0
  AND (
      r.code = 'admin'
      OR EXISTS (
          SELECT 1 FROM sys_role_menu rm_task
          JOIN sys_menu m_task ON m_task.id = rm_task.menu_id AND m_task.deleted = 0 AND m_task.path = '/oa/task'
          WHERE rm_task.role_id = r.id
      )
  )
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = m.id);

-- 4. 巡检任务支持多巡检人（班次点进去选择多人，兼容 MySQL 8.0 幂等加列）
SET @col_ins_ids := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'pm_routine_task'
      AND COLUMN_NAME = 'inspector_ids'
);

SET @sql_ins_ids := IF(@col_ins_ids = 0,
    'ALTER TABLE pm_routine_task ADD COLUMN inspector_ids VARCHAR(255) DEFAULT '''' COMMENT ''多个巡检人ID逗号分隔'' AFTER inspector_id',
    'SELECT 1');
PREPARE stmt_ins_ids FROM @sql_ins_ids;
EXECUTE stmt_ins_ids;
DEALLOCATE PREPARE stmt_ins_ids;

ALTER TABLE pm_routine_task
    MODIFY COLUMN inspector_name VARCHAR(255) DEFAULT '',
    MODIFY COLUMN inspector_phone VARCHAR(128) DEFAULT '',
    MODIFY COLUMN inspector_position VARCHAR(128) DEFAULT '';
