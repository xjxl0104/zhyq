-- V168: 1) 巡检报告模板与巡检报告记录表；2) 缴费汇总钉钉开票通知配置表；3) 合同基础台账增加开票信息字段
-- ---------------------------------------------------------------------------

-- 1. 巡检报告模板表（四模块各自独立配置，支持多套模板）
CREATE TABLE IF NOT EXISTS pm_routine_report_template (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id       BIGINT       DEFAULT 1,
    module_type     VARCHAR(32)  NOT NULL COMMENT 'EQUIPMENT|PATROL|CLEANING|GREENING',
    name            VARCHAR(128) NOT NULL COMMENT '报告模板名称',
    report_title    VARCHAR(160) DEFAULT '' COMMENT '报告标题模板',
    org_name        VARCHAR(128) DEFAULT '' COMMENT '出具单位/物业公司名称',
    project_name    VARCHAR(128) DEFAULT '' COMMENT '项目/园区名称',
    include_photos  TINYINT      DEFAULT 1 COMMENT '是否附带现场水印照片(1是 0否)',
    include_issues  TINYINT      DEFAULT 1 COMMENT '是否附带异常汇总清单(1是 0否)',
    include_summary TINYINT      DEFAULT 1 COMMENT '是否附带巡检汇总统计(1是 0否)',
    sign_roles      VARCHAR(255) DEFAULT '巡检人,复核人,物业负责人' COMMENT '签字栏位(逗号分隔)',
    footer_note     VARCHAR(255) DEFAULT '' COMMENT '报告页脚说明',
    is_default      TINYINT      DEFAULT 0 COMMENT '是否默认模板(1是 0否)',
    status          TINYINT      DEFAULT 1 COMMENT '1启用 0停用',
    create_by       VARCHAR(64)  DEFAULT 'system',
    create_time     DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)  DEFAULT 'system',
    update_time     DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version         INT          DEFAULT 0,
    deleted         TINYINT      DEFAULT 0,
    KEY idx_pm_rpt_tpl_mod (module_type, status, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='物业巡检报告模板';

-- 2. 巡检报告记录表（支持每天按单选/多选/全选班次生成多个巡检报告）
CREATE TABLE IF NOT EXISTS pm_routine_report (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id       BIGINT       DEFAULT 1,
    module_type     VARCHAR(32)  NOT NULL COMMENT 'EQUIPMENT|PATROL|CLEANING|GREENING',
    report_no       VARCHAR(64)  NOT NULL COMMENT '报告编号',
    report_date     DATE         NOT NULL COMMENT '报告归属日期',
    title           VARCHAR(200) NOT NULL COMMENT '报告标题',
    template_id     BIGINT       DEFAULT NULL COMMENT '使用的报告模板ID',
    template_name   VARCHAR(128) DEFAULT '' COMMENT '使用的报告模板名称',
    task_ids        VARCHAR(500) DEFAULT '' COMMENT '包含的巡检班次ID(逗号分隔)',
    task_count      INT          DEFAULT 0 COMMENT '包含班次数',
    completed_count INT          DEFAULT 0 COMMENT '已完成班次数',
    issue_count     INT          DEFAULT 0 COMMENT '异常项数',
    snapshot_json   LONGTEXT     COMMENT '报告生成时刻完整快照JSON(含班次/检查项/照片/模板配置)',
    creator_name    VARCHAR(64)  DEFAULT '' COMMENT '生成人',
    remark          VARCHAR(255) DEFAULT '' COMMENT '备注',
    create_by       VARCHAR(64)  DEFAULT 'system',
    create_time     DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)  DEFAULT 'system',
    update_time     DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version         INT          DEFAULT 0,
    deleted         TINYINT      DEFAULT 0,
    KEY idx_pm_rpt_mod_date (module_type, report_date, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='物业巡检报告记录';

-- 3. 缴费汇总 - 钉钉开票自动通知配置表
CREATE TABLE IF NOT EXISTS eng_dingtalk_invoice_config (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id     BIGINT       DEFAULT 1,
    enabled       TINYINT      DEFAULT 0 COMMENT '1启用 0停用',
    webhook_url   VARCHAR(512) DEFAULT '' COMMENT '钉钉群机器人Webhook URL',
    secret        VARCHAR(255) DEFAULT '' COMMENT '钉钉机器人加签密钥(选填)',
    at_mobiles    VARCHAR(500) DEFAULT '' COMMENT '@开票同事手机号(逗号分隔)',
    at_all        TINYINT      DEFAULT 0 COMMENT '是否@所有人(1是 0否)',
    title_prefix  VARCHAR(128) DEFAULT '【园区缴费回执·开票通知】' COMMENT '钉钉通知标题前缀',
    remark        VARCHAR(255) DEFAULT '' COMMENT '补充说明',
    create_by     VARCHAR(64)  DEFAULT 'system',
    create_time   DATETIME     DEFAULT CURRENT_TIMESTAMP,
    update_by     VARCHAR(64)  DEFAULT 'system',
    update_time   DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version       INT          DEFAULT 0,
    deleted       TINYINT      DEFAULT 0,
    KEY idx_eng_dt_cfg_tenant (tenant_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='缴费汇总钉钉开票通知配置';

-- 4. 合同基础台账 eng_lease_contract 新增开票信息字段（兼容 MySQL 8.0 幂等加列）
SET @c1 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'invoice_title');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE eng_lease_contract ADD COLUMN invoice_title VARCHAR(128) DEFAULT '''' COMMENT ''开票抬头'' AFTER remark', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;

SET @c2 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'invoice_tax_no');
SET @s2 := IF(@c2 = 0, 'ALTER TABLE eng_lease_contract ADD COLUMN invoice_tax_no VARCHAR(64) DEFAULT '''' COMMENT ''纳税人识别号/税号'' AFTER invoice_title', 'SELECT 1');
PREPARE st2 FROM @s2; EXECUTE st2; DEALLOCATE PREPARE st2;

SET @c3 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'invoice_type');
SET @s3 := IF(@c3 = 0, 'ALTER TABLE eng_lease_contract ADD COLUMN invoice_type VARCHAR(32) DEFAULT '''' COMMENT ''发票类型'' AFTER invoice_tax_no', 'SELECT 1');
PREPARE st3 FROM @s3; EXECUTE st3; DEALLOCATE PREPARE st3;

SET @c4 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'invoice_bank_name');
SET @s4 := IF(@c4 = 0, 'ALTER TABLE eng_lease_contract ADD COLUMN invoice_bank_name VARCHAR(128) DEFAULT '''' COMMENT ''开户银行'' AFTER invoice_type', 'SELECT 1');
PREPARE st4 FROM @s4; EXECUTE st4; DEALLOCATE PREPARE st4;

SET @c5 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'invoice_bank_account');
SET @s5 := IF(@c5 = 0, 'ALTER TABLE eng_lease_contract ADD COLUMN invoice_bank_account VARCHAR(64) DEFAULT '''' COMMENT ''银行账号'' AFTER invoice_bank_name', 'SELECT 1');
PREPARE st5 FROM @s5; EXECUTE st5; DEALLOCATE PREPARE st5;

SET @c6 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'invoice_address');
SET @s6 := IF(@c6 = 0, 'ALTER TABLE eng_lease_contract ADD COLUMN invoice_address VARCHAR(200) DEFAULT '''' COMMENT ''注册地址'' AFTER invoice_bank_account', 'SELECT 1');
PREPARE st6 FROM @s6; EXECUTE st6; DEALLOCATE PREPARE st6;

SET @c7 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'invoice_phone');
SET @s7 := IF(@c7 = 0, 'ALTER TABLE eng_lease_contract ADD COLUMN invoice_phone VARCHAR(64) DEFAULT '''' COMMENT ''注册电话'' AFTER invoice_address', 'SELECT 1');
PREPARE st7 FROM @s7; EXECUTE st7; DEALLOCATE PREPARE st7;

SET @c8 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_lease_contract' AND COLUMN_NAME = 'invoice_email');
SET @s8 := IF(@c8 = 0, 'ALTER TABLE eng_lease_contract ADD COLUMN invoice_email VARCHAR(128) DEFAULT '''' COMMENT ''收票邮箱/通知手机'' AFTER invoice_phone', 'SELECT 1');
PREPARE st8 FROM @s8; EXECUTE st8; DEALLOCATE PREPARE st8;
