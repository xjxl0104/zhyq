-- V202:
-- 1) 员工部门与岗位配置表(oa_staff_department / oa_staff_position)，自动同步现有员工已填部门与岗位
-- 2) 员工绩效模板表(oa_staff_perf_template)新增适用部门(department_scope)，自动关联现有保安/保洁/工程模板
-- 注意：严格只增不删，不修改现有 oa_park_staff 员工档案数据
-- ---------------------------------------------------------------------------

-- 1. 员工部门表
CREATE TABLE IF NOT EXISTS oa_staff_department (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id   BIGINT       DEFAULT 1,
    name        VARCHAR(64)  NOT NULL COMMENT '部门名称',
    sort        INT          DEFAULT 100 COMMENT '排序(越小越靠前)',
    remark      VARCHAR(255) DEFAULT '' COMMENT '备注',
    create_by   VARCHAR(64)  DEFAULT 'system',
    create_time DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by   VARCHAR(64)  DEFAULT 'system',
    update_time DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version     INT          DEFAULT 0,
    deleted     TINYINT      DEFAULT 0,
    KEY idx_oa_staff_dept_name (name, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='园区员工部门配置';

-- 2. 员工岗位表
CREATE TABLE IF NOT EXISTS oa_staff_position (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id       BIGINT       DEFAULT 1,
    department_id   BIGINT       NOT NULL COMMENT '所属部门ID(oa_staff_department.id)',
    department_name VARCHAR(64)  DEFAULT '' COMMENT '所属部门名称快照',
    name            VARCHAR(64)  NOT NULL COMMENT '岗位名称',
    sort            INT          DEFAULT 100 COMMENT '排序(越小越靠前)',
    remark          VARCHAR(255) DEFAULT '' COMMENT '备注',
    create_by       VARCHAR(64)  DEFAULT 'system',
    create_time     DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)  DEFAULT 'system',
    update_time     DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version         INT          DEFAULT 0,
    deleted         TINYINT      DEFAULT 0,
    KEY idx_oa_staff_pos_dept (department_id, deleted),
    KEY idx_oa_staff_pos_name (department_name, name, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='园区员工岗位配置';

-- 预置4个默认部门（幂等）
INSERT INTO oa_staff_department (tenant_id, name, sort, remark, create_by)
SELECT 1, '物业管理部', 10, '园区物业综合管理', 'system' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_staff_department WHERE name = '物业管理部' AND deleted = 0);

INSERT INTO oa_staff_department (tenant_id, name, sort, remark, create_by)
SELECT 1, '安保部', 20, '园区安防秩序维护', 'system' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_staff_department WHERE name = '安保部' AND deleted = 0);

INSERT INTO oa_staff_department (tenant_id, name, sort, remark, create_by)
SELECT 1, '工程部', 30, '设施设备与水电运维', 'system' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_staff_department WHERE name = '工程部' AND deleted = 0);

INSERT INTO oa_staff_department (tenant_id, name, sort, remark, create_by)
SELECT 1, '环境部', 40, '保洁绿化与环境卫生', 'system' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_staff_department WHERE name = '环境部' AND deleted = 0);

-- 自动把 oa_park_staff 中已有但未在部门表里的部门同步进来
INSERT INTO oa_staff_department (tenant_id, name, sort, remark, create_by)
SELECT 1, s.department, 100, '从现有员工档案自动同步', 'system'
FROM (
    -- oa_park_staff 是 utf8mb4_0900_ai_ci，新表是 utf8mb4_general_ci，比较前统一排序规则，否则 MySQL 报 1267 Illegal mix of collations
    SELECT DISTINCT TRIM(department) COLLATE utf8mb4_general_ci AS department
    FROM oa_park_staff
    WHERE deleted = 0 AND department IS NOT NULL AND TRIM(department) <> ''
) s
WHERE NOT EXISTS (
    SELECT 1 FROM oa_staff_department d WHERE d.name = s.department AND d.deleted = 0
);

-- 自动把 oa_park_staff 中已有手动填写的 (部门, 岗位) 同步到岗位表
INSERT INTO oa_staff_position (tenant_id, department_id, department_name, name, sort, remark, create_by)
SELECT 1, d.id, d.name, s.position, 100, '从现有员工档案自动同步', 'system'
FROM (
    SELECT DISTINCT TRIM(department) COLLATE utf8mb4_general_ci AS department,
                    TRIM(position) COLLATE utf8mb4_general_ci AS position
    FROM oa_park_staff
    WHERE deleted = 0
      AND department IS NOT NULL AND TRIM(department) <> ''
      AND position IS NOT NULL AND TRIM(position) <> ''
) s
JOIN oa_staff_department d ON d.name = s.department AND d.deleted = 0
WHERE NOT EXISTS (
    SELECT 1 FROM oa_staff_position p
    WHERE p.department_id = d.id AND p.name = s.position AND p.deleted = 0
);

-- 3. 绩效模板表新增 department_scope（适用部门，幂等加列）
SET @col_perf_dept := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'oa_staff_perf_template'
      AND COLUMN_NAME = 'department_scope'
);
SET @sql_perf_dept := IF(@col_perf_dept = 0,
    'ALTER TABLE oa_staff_perf_template ADD COLUMN department_scope VARCHAR(64) DEFAULT '''' COMMENT ''适用部门(留空表示全部部门通用)'' AFTER name',
    'SELECT 1');
PREPARE stmt_perf_dept FROM @sql_perf_dept;
EXECUTE stmt_perf_dept;
DEALLOCATE PREPARE stmt_perf_dept;

-- 安全关联已手动建好的保安/保洁/工程绩效模板到对应部门（仅当 department_scope 为空时）
UPDATE oa_staff_perf_template
SET department_scope = '安保部'
WHERE deleted = 0
  AND (department_scope IS NULL OR TRIM(department_scope) = '')
  AND (name LIKE '%保安%' OR name LIKE '%安保%');

UPDATE oa_staff_perf_template
SET department_scope = '环境部'
WHERE deleted = 0
  AND (department_scope IS NULL OR TRIM(department_scope) = '')
  AND (name LIKE '%保洁%' OR name LIKE '%环境%' OR name LIKE '%清洁%');

UPDATE oa_staff_perf_template
SET department_scope = '工程部'
WHERE deleted = 0
  AND (department_scope IS NULL OR TRIM(department_scope) = '')
  AND (name LIKE '%工程%' OR name LIKE '%电工%' OR name LIKE '%维修%');
