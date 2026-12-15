-- =====================================================================
-- V189 云仓等级联动（对齐 ZHYQ-DEV-MKT-V3.1 第十章 10.1 第 2 条）
--   B 级(65~79) 自动冻结新客派单并下发 15 天整改单，复测达 80 分恢复；
--   C 级(<65) 触发熔断，启动 15 天移库换仓。
-- 1) 新增整改单表：月度终评为 B 级的仓，每仓每月一张，记录整改截止日与复测结果。
-- 2) 新增换仓计划表：月度终评为 C 级的仓，该仓名下每个客户生成一条待运营指定新仓的换仓计划；
--    运营指定新仓后下达正式换仓工单。迁入新仓须由运营按区域、品类确定，系统不代为选择。
-- 本脚本只新增表，不修改、不删除存量数据。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_warehouse_rectification (
    id               BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL DEFAULT 1,
    warehouse_id     BIGINT        NOT NULL COMMENT '终评为 B 级的云仓',
    eval_month       VARCHAR(7)    NOT NULL COMMENT '触发整改的评定月份 YYYY-MM',
    total_score      DECIMAL(6,2)   NOT NULL COMMENT '触发时的月度服务分',
    deadline_date    DATE          NOT NULL COMMENT '整改截止日（终评日起 15 天）',
    status           VARCHAR(16)   NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN 整改中 / RESTORED 复测达 80 分已恢复',
    restored_month   VARCHAR(7)    NULL COMMENT '复测达 80 分的评定月份',
    restored_score   DECIMAL(6,2)   NULL COMMENT '复测达 80 分时的服务分',
    created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wh_rectification (warehouse_id, eval_month),
    KEY idx_wh_rectification_status (status, deadline_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='B 级云仓 15 天限期整改单';

CREATE TABLE IF NOT EXISTS crm_warehouse_relocation_plan (
    id                   BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id            BIGINT      NOT NULL DEFAULT 1,
    warehouse_id         BIGINT      NOT NULL COMMENT '终评为 C 级的熔断仓（迁出原仓）',
    eval_month           VARCHAR(7)  NOT NULL COMMENT '触发熔断的评定月份 YYYY-MM',
    customer_id          BIGINT      NOT NULL COMMENT '仍在原仓承接的客户',
    plan_cutover_date    DATE        NOT NULL COMMENT '计划切换基准日（终评日起 15 天）',
    status               VARCHAR(24) NOT NULL DEFAULT 'PENDING_TARGET' COMMENT 'PENDING_TARGET 待指定新仓 / ISSUED 已下达换仓工单',
    relocation_order_id  BIGINT      NULL COMMENT '下达后的换仓工单 crm_warehouse_relocation_order.id',
    issued_at            DATETIME    NULL,
    created_at           DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_reloc_plan (warehouse_id, eval_month, customer_id),
    KEY idx_reloc_plan_status (status, warehouse_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='C 级云仓熔断后的换仓计划（待运营指定新仓）';
