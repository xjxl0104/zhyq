-- V211: 缴费管理 -> 滞纳金管理（动态日计息、手动消除、关联缴费回执、催款函/滞纳金通知函跟踪）
-- 完全幂等，不影响存量账期、通知单与回执数据。

CREATE TABLE IF NOT EXISTS eng_late_fee_config (
    id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    daily_rate         DECIMAL(10,6) NOT NULL DEFAULT 0.000500 COMMENT '日滞纳金率，默认万分之五(0.05%/天)',
    reminder_day       INT           NOT NULL DEFAULT 1        COMMENT '催款函触发天数（超期第N天）',
    penalty_notice_day INT           NOT NULL DEFAULT 7        COMMENT '滞纳金通知函触发天数（延误第N天）',
    start_after_days   INT           NOT NULL DEFAULT 0        COMMENT '免计宽限天数（0=超期第1天起动态计息）',
    calc_basis         VARCHAR(24)   NOT NULL DEFAULT 'ARREARS' COMMENT '计息基数：ARREARS=未缴欠费本金 / TOTAL_DUE=原应收总额',
    remark             VARCHAR(255)  NULL,
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    create_by          VARCHAR(64)   NULL,
    create_time        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by          VARCHAR(64)   NULL,
    update_time        DATETIME      NULL ON UPDATE CURRENT_TIMESTAMP,
    version            INT           NOT NULL DEFAULT 1,
    deleted            TINYINT       NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='滞纳金全局规则配置';

INSERT INTO eng_late_fee_config (id, daily_rate, reminder_day, penalty_notice_day, start_after_days, calc_basis, remark, tenant_id, create_by, create_time, version, deleted)
SELECT 1, 0.000500, 1, 7, 0, 'ARREARS', '超期第1天发催款函，延误第7天发滞纳金通知函，默认按日万分之五动态计息', 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM eng_late_fee_config WHERE id = 1);

CREATE TABLE IF NOT EXISTS eng_late_fee_record (
    id                       BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    notice_mode              VARCHAR(16)   NOT NULL COMMENT 'lease(租金/物业费) | utility(水电及垃圾费)',
    notice_id                BIGINT        NOT NULL COMMENT '关联通知单ID',
    fee_category             VARCHAR(24)   NULL     COMMENT 'RENT | PROPERTY | UTILITY',
    period                   VARCHAR(16)   NULL     COMMENT '所属账期 yyyy-MM',
    tenant_name              VARCHAR(128)  NULL     COMMENT '租户名称',
    due_date_override        DATE          NULL     COMMENT '单笔自定义付款截止日（为空则取账期/抬头截止日）',
    daily_rate_override      DECIMAL(10,6) NULL     COMMENT '单笔自定义日利率（为空则取全局日利率）',
    waived                   TINYINT       NOT NULL DEFAULT 0 COMMENT '是否已手动消除滞纳金：0否 1是',
    waived_amount            DECIMAL(14,2) NULL     COMMENT '消除时的滞纳金金额快照',
    waived_by                VARCHAR(64)   NULL     COMMENT '消除操作人',
    waived_time              DATETIME      NULL     COMMENT '消除时间',
    waived_reason            VARCHAR(255)  NULL     COMMENT '手动消除原因',
    reminder_sent            TINYINT       NOT NULL DEFAULT 0 COMMENT '是否已发催款函：0否 1是',
    reminder_sent_time       DATETIME      NULL     COMMENT '催款函发出时间',
    reminder_doc_id          BIGINT        NULL     COMMENT '关联公文ID(催款函)',
    penalty_notice_sent      TINYINT       NOT NULL DEFAULT 0 COMMENT '是否已发滞纳金通知函：0否 1是',
    penalty_notice_sent_time DATETIME      NULL     COMMENT '滞纳金通知函发出时间',
    penalty_notice_doc_id    BIGINT        NULL     COMMENT '关联公文ID(滞纳金通知函)',
    remark                   VARCHAR(255)  NULL,
    tenant_id                BIGINT        NOT NULL DEFAULT 1,
    create_by                VARCHAR(64)   NULL,
    create_time              DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by                VARCHAR(64)   NULL,
    update_time              DATETIME      NULL ON UPDATE CURRENT_TIMESTAMP,
    version                  INT           NOT NULL DEFAULT 1,
    deleted                  TINYINT       NOT NULL DEFAULT 0,
    UNIQUE KEY uk_late_fee_notice (notice_mode, notice_id),
    KEY idx_late_fee_tenant (tenant_name),
    KEY idx_late_fee_waived (waived)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='每笔应付款项滞纳金消除、定制规则与发函跟踪表';

-- 在「缴费管理」下注册「滞纳金管理」菜单并授予已有缴费汇总权限的角色
INSERT INTO sys_menu (parent_id, name, type, path, component, icon, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT COALESCE((SELECT parent_id FROM sys_menu WHERE path = '/energy/summary' AND deleted = 0 ORDER BY id LIMIT 1), 0),
       '滞纳金管理', 2, '/energy/late-fee', 'energy/LateFeeManage', 'AlarmClock', 65, 1, 1, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/energy/late-fee' AND deleted = 0);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, m.id
FROM sys_role_menu rm
JOIN sys_menu src ON src.id = rm.menu_id AND src.deleted = 0 AND src.path = '/energy/summary'
JOIN sys_menu m ON m.deleted = 0 AND m.path = '/energy/late-fee'
WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = m.id);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.deleted = 0 AND m.path = '/energy/late-fee'
WHERE r.deleted = 0 AND r.code = 'admin'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = m.id);

-- 补充「滞纳金通知函」红头公文模板，方便从滞纳金管理一键套打/签发
INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'TENANT_OUT', '滞纳金通知函', '关于【XXXX年XX月】逾期费用计收滞纳金的通知函', '【填写租户公司全称】',
'【填写租户公司全称】：\n\n    贵司承租本园区【填写房号/仓区】应付【XXXX-XX】账期【费用类别】共计人民币【XXXX.XX】元，约定付款截止日为【XXXX-XX-XX】。我司已于逾期初期向贵司发出催款提示，但截至【XXXX-XX-XX】，贵司仍未足额结清上述款项，尚欠本金人民币【XXXX.XX】元，已逾期【X】天。\n\n    根据双方签署合同关于逾期付款违约责任的约定，自逾期之日起按日【万分之五】计收滞纳金。截至本日，累计应计滞纳金为人民币【XXXX.XX】元（按日动态累计，每日新增约人民币【XX.XX】元）。\n\n    请贵司务必于收到本函后【3】个工作日内将上述欠费本金及滞纳金一并汇入合同指定账户，并将银行付款回单发送至园区物业财务核销。如贵司对金额有异议或确有特殊情况，请及时与物业服务中心联系协商。\n\n    特此函告。',
35, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'TENANT_OUT' AND name = '滞纳金通知函');
