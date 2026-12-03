-- V170:
-- 1) 月度排班人员调整表 oa_staff_roster_member（支持按月增减排班人员，未调整的月份如次月默认取员工信息表在职人员）
-- 2) 排班班次工作时间配置表 oa_staff_shift_config（支持自定义早班、晚班、机动班等工作时间段）
-- ---------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS oa_staff_roster_member (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id    BIGINT      DEFAULT 1,
    roster_month VARCHAR(7)  NOT NULL COMMENT '排班月份 YYYY-MM',
    staff_id     BIGINT      NOT NULL COMMENT '员工ID(oa_park_staff.id)',
    member_mode  VARCHAR(16) NOT NULL DEFAULT 'INCLUDED' COMMENT 'INCLUDED加入当月排班 | EXCLUDED移出当月排班',
    sort_order   INT         DEFAULT 100 COMMENT '当月显示顺序',
    create_by    VARCHAR(64) DEFAULT 'system',
    create_time  DATETIME    DEFAULT CURRENT_TIMESTAMP,
    update_by    VARCHAR(64) DEFAULT 'system',
    update_time  DATETIME    DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version      INT         DEFAULT 0,
    deleted      TINYINT     DEFAULT 0,
    KEY idx_oa_roster_mem_month (roster_month, deleted),
    KEY idx_oa_roster_mem_staff (roster_month, staff_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='月度排班人员增减记录';

CREATE TABLE IF NOT EXISTS oa_staff_shift_config (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id   BIGINT       DEFAULT 1,
    shift_code  VARCHAR(24)  NOT NULL COMMENT 'MORNING早班|NIGHT晚班|FLEX机动班|DAY白班|EVENING中班',
    shift_name  VARCHAR(32)  NOT NULL COMMENT '班次名称',
    short_label VARCHAR(8)   NOT NULL COMMENT '简写标识(早/晚/机)',
    start_time  VARCHAR(8)   DEFAULT '' COMMENT '上班时间 HH:mm',
    end_time    VARCHAR(8)   DEFAULT '' COMMENT '下班时间 HH:mm',
    sort_order  INT          DEFAULT 10 COMMENT '显示顺序',
    enabled     TINYINT      DEFAULT 1 COMMENT '1启用 0停用',
    remark      VARCHAR(255) DEFAULT '' COMMENT '备注',
    create_by   VARCHAR(64)  DEFAULT 'system',
    create_time DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by   VARCHAR(64)  DEFAULT 'system',
    update_time DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version     INT          DEFAULT 0,
    deleted     TINYINT      DEFAULT 0,
    KEY idx_oa_shift_cfg_code (shift_code, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='排班班次工作时间配置';
