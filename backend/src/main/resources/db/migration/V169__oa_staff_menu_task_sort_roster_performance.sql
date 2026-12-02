-- V169:
-- 1) 员工管理(/oa/staff)调整至「办公管理」下，并作为第一个子菜单
-- 2) 临时任务表 oa_task 新增 sort 排序字段（支持拖拽调整顺序）
-- 3) 新增员工绩效模板表 oa_staff_perf_template 与月度绩效评估表 oa_staff_performance
-- ---------------------------------------------------------------------------

-- 1. 员工管理调整至「办公管理」首个子菜单
SET @office_menu_id := COALESCE(
    (SELECT id FROM (SELECT id FROM sys_menu WHERE name IN ('办公管理', '办公') AND type = 1 AND deleted = 0 ORDER BY id LIMIT 1) t),
    0
);

UPDATE sys_menu
SET parent_id = @office_menu_id,
    sort = 0
WHERE path = '/oa/staff'
  AND deleted = 0
  AND @office_menu_id > 0;

-- 2. oa_task 新增 sort 列（兼容 MySQL 8.0 幂等加列）
SET @col_task_sort := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'oa_task'
      AND COLUMN_NAME = 'sort'
);
SET @sql_task_sort := IF(@col_task_sort = 0,
    'ALTER TABLE oa_task ADD COLUMN sort INT DEFAULT 100 COMMENT ''排序值(越小越靠前)'' AFTER status',
    'SELECT 1');
PREPARE stmt_task_sort FROM @sql_task_sort;
EXECUTE stmt_task_sort;
DEALLOCATE PREPARE stmt_task_sort;

-- 3. 员工绩效评估模板表（支持后续按用户提供的绩效模板灵活配置维度与权重）
CREATE TABLE IF NOT EXISTS oa_staff_perf_template (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id   BIGINT       DEFAULT 1,
    name        VARCHAR(128) NOT NULL COMMENT '绩效模板名称',
    position_scope VARCHAR(128) DEFAULT '' COMMENT '适用岗位(留空表示通用)',
    eval_day    INT          DEFAULT 25 COMMENT '每月评估日(默认25号)',
    total_score INT          DEFAULT 100 COMMENT '满分分值',
    items_json  LONGTEXT     COMMENT '评分维度JSON数组:[{key,name,weight,desc}]',
    is_default  TINYINT      DEFAULT 0 COMMENT '是否默认模板(1是 0否)',
    status      TINYINT      DEFAULT 1 COMMENT '1启用 0停用',
    remark      VARCHAR(255) DEFAULT '' COMMENT '备注',
    create_by   VARCHAR(64)  DEFAULT 'system',
    create_time DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by   VARCHAR(64)  DEFAULT 'system',
    update_time DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version     INT          DEFAULT 0,
    deleted     TINYINT      DEFAULT 0,
    KEY idx_oa_perf_tpl_status (status, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='员工月度绩效评估模板';

-- 4. 员工月度绩效评估记录表（每人每月一条评估记录，按月展示）
CREATE TABLE IF NOT EXISTS oa_staff_performance (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id       BIGINT        DEFAULT 1,
    staff_id        BIGINT        NOT NULL COMMENT '员工ID(oa_park_staff.id)',
    perf_month      VARCHAR(7)    NOT NULL COMMENT '考核月份 YYYY-MM',
    template_id     BIGINT        DEFAULT NULL COMMENT '使用的绩效模板ID',
    template_name   VARCHAR(128)  DEFAULT '' COMMENT '模板名称快照',
    scores_json     LONGTEXT      COMMENT '逐项打分JSON:[{key,name,weight,score,comment}]',
    total_score     DECIMAL(6,2)  DEFAULT 0.00 COMMENT '总分',
    grade           VARCHAR(16)   DEFAULT '' COMMENT '等级:S|A|B|C|D',
    eval_status     VARCHAR(24)   DEFAULT 'DRAFT' COMMENT '状态:DRAFT草稿|SUBMITTED已提交',
    evaluator_name  VARCHAR(64)   DEFAULT '' COMMENT '评估人',
    eval_date       DATE          DEFAULT NULL COMMENT '评估日期(默认当月25日)',
    summary_comment VARCHAR(500)  DEFAULT '' COMMENT '综合评语',
    improvement_plan VARCHAR(500) DEFAULT '' COMMENT '改进建议/下月目标',
    create_by       VARCHAR(64)   DEFAULT 'system',
    create_time     DATETIME      DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)   DEFAULT 'system',
    update_time     DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version         INT           DEFAULT 0,
    deleted         TINYINT       DEFAULT 0,
    KEY idx_oa_perf_month_staff (perf_month, staff_id, deleted),
    KEY idx_oa_perf_staff (staff_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='员工月度绩效评估记录';
