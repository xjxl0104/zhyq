-- V214: 门禁梯控组织管理（按组织配置权限/录人自动赋权）、连续未打卡自动失效规则、租户门禁自助账号与入员审核队列
-- 完全幂等，不影响存量数据。

CREATE TABLE IF NOT EXISTS iot_access_org (
    id                       BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    org_name                 VARCHAR(128)  NOT NULL COMMENT '组织名称（如：云山供应链、物业工程部、临时施工队）',
    hik_org_index_code       VARCHAR(128)  NULL     COMMENT '绑定的海康组织编码',
    parent_hik_org_code      VARCHAR(128)  NULL     COMMENT '海康父级组织编码',
    tenant_ref_id            BIGINT        NULL     COMMENT '关联园区入驻企业ID(biz_tenant.id)',
    tenant_name              VARCHAR(128)  NULL     COMMENT '关联入驻企业名称',
    door_codes_json          TEXT          NULL     COMMENT '组织默认门禁点JSON数组',
    door_names               VARCHAR(1000) NULL     COMMENT '组织默认门禁点名称汇总',
    floor_codes_json         TEXT          NULL     COMMENT '组织默认梯控楼层通道JSON数组',
    floor_names              VARCHAR(1000) NULL     COMMENT '组织默认梯控楼层汇总',
    default_valid_days       INT           NOT NULL DEFAULT 365 COMMENT '默认授权有效天数',
    follow_contract_end      TINYINT       NOT NULL DEFAULT 1 COMMENT '关联企业时是否默认跟随合同到期日',
    default_worker_type      VARCHAR(24)   NOT NULL DEFAULT 'REGULAR' COMMENT '默认人员类型：REGULAR=正式员工 | TEMP=临时工',
    inactivity_days_override INT           NULL     COMMENT '连续未打卡失效天数覆盖：NULL跟随全局，0=本组织免检，>0按此天数',
    status                   TINYINT       NOT NULL DEFAULT 1 COMMENT '1=启用 | 0=停用',
    remark                   VARCHAR(255)  NULL,
    tenant_id                BIGINT        NOT NULL DEFAULT 1,
    create_by                VARCHAR(64)   NULL,
    create_time              DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by                VARCHAR(64)   NULL,
    update_time              DATETIME      NULL ON UPDATE CURRENT_TIMESTAMP,
    version                  INT           NOT NULL DEFAULT 1,
    deleted                  TINYINT       NOT NULL DEFAULT 0,
    KEY idx_iot_access_org_tenant (tenant_ref_id),
    KEY idx_iot_access_org_hik (hik_org_index_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='门禁梯控组织及默认权限模板';

CREATE TABLE IF NOT EXISTS iot_access_inactivity_rule (
    id                BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    enabled           TINYINT       NOT NULL DEFAULT 1 COMMENT '1=开启自动巡检失效 | 0=关闭',
    inactive_days     INT           NOT NULL DEFAULT 7 COMMENT '连续N天未打卡自动失效',
    apply_scope       VARCHAR(24)   NOT NULL DEFAULT 'ALL' COMMENT 'ALL=全部人员 | TEMP_ONLY=仅临时工',
    last_scan_time    DATETIME      NULL     COMMENT '最近巡检时间',
    last_scan_summary VARCHAR(500)  NULL     COMMENT '最近巡检摘要',
    tenant_id         BIGINT        NOT NULL DEFAULT 1,
    create_by         VARCHAR(64)   NULL,
    create_time       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by         VARCHAR(64)   NULL,
    update_time       DATETIME      NULL ON UPDATE CURRENT_TIMESTAMP,
    version           INT           NOT NULL DEFAULT 1,
    deleted           TINYINT       NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='门禁梯控连续未打卡自动失效规则';

INSERT IGNORE INTO iot_access_inactivity_rule (id, enabled, inactive_days, apply_scope, tenant_id, create_by)
VALUES (1, 1, 7, 'ALL', 1, 'system');

CREATE TABLE IF NOT EXISTS iot_access_tenant_account (
    id              BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_ref_id   BIGINT        NOT NULL COMMENT '关联园区入驻企业ID(biz_tenant.id)',
    tenant_name     VARCHAR(128)  NOT NULL COMMENT '入驻企业名称',
    org_ref_id      BIGINT        NOT NULL COMMENT '绑定的门禁组织ID(iot_access_org.id)',
    username        VARCHAR(64)   NOT NULL COMMENT '租户自助端登录账号',
    password_hash   VARCHAR(255)  NOT NULL COMMENT 'BCrypt密码哈希',
    contact_name    VARCHAR(64)   NULL     COMMENT '企业门禁负责人姓名',
    contact_phone   VARCHAR(32)   NULL     COMMENT '负责人手机号',
    status          TINYINT       NOT NULL DEFAULT 1 COMMENT '1=正常 | 0=停用',
    last_login_time DATETIME      NULL     COMMENT '最近登录时间',
    remark          VARCHAR(255)  NULL,
    tenant_id       BIGINT        NOT NULL DEFAULT 1,
    create_by       VARCHAR(64)   NULL,
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)   NULL,
    update_time     DATETIME      NULL ON UPDATE CURRENT_TIMESTAMP,
    version         INT           NOT NULL DEFAULT 1,
    deleted         TINYINT       NOT NULL DEFAULT 0,
    UNIQUE KEY uk_iot_access_tenant_acct_user (username),
    KEY idx_iot_access_tenant_acct_tenant (tenant_ref_id),
    KEY idx_iot_access_tenant_acct_org (org_ref_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户门禁自助录入账号';

CREATE TABLE IF NOT EXISTS iot_access_enroll_request (
    id                BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_account_id BIGINT        NOT NULL COMMENT '提交的租户账号ID',
    tenant_ref_id     BIGINT        NOT NULL COMMENT '关联入驻企业ID',
    tenant_name       VARCHAR(128)  NOT NULL COMMENT '企业名称',
    org_ref_id        BIGINT        NOT NULL COMMENT '目标门禁组织ID',
    org_name          VARCHAR(128)  NOT NULL COMMENT '目标门禁组织名称',
    request_type      VARCHAR(24)   NOT NULL DEFAULT 'ENROLL' COMMENT 'ENROLL=新人录入 | RESTORE=申请恢复 | FREEZE=离职停权',
    person_id         VARCHAR(128)  NULL     COMMENT '关联或审核生成后的海康personId',
    person_name       VARCHAR(128)  NOT NULL COMMENT '员工姓名',
    phone_no          VARCHAR(64)   NULL     COMMENT '手机号',
    gender            VARCHAR(8)    NULL     DEFAULT '1' COMMENT '1男 2女 0未知',
    job_no            VARCHAR(64)   NULL     COMMENT '工号',
    certificate_no    VARCHAR(64)   NULL     COMMENT '身份证号',
    card_no           VARCHAR(64)   NULL     COMMENT '门禁卡号',
    worker_type       VARCHAR(24)   NOT NULL DEFAULT 'REGULAR' COMMENT 'REGULAR=正式员工 | TEMP=临时工',
    face_data_base64  MEDIUMTEXT    NULL     COMMENT '压缩后的人脸照片Base64',
    remark            VARCHAR(255)  NULL     COMMENT '租户提交备注',
    status            VARCHAR(24)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING=待园区确认 | APPROVED=已通过 | REJECTED=已驳回',
    review_remark     VARCHAR(255)  NULL     COMMENT '园区审核意见',
    reviewed_by       VARCHAR(64)   NULL     COMMENT '审核人',
    reviewed_at       DATETIME      NULL     COMMENT '审核时间',
    sync_status       VARCHAR(32)   NULL     COMMENT '下发结果状态',
    sync_message      VARCHAR(500)  NULL     COMMENT '下发回执说明',
    tenant_id         BIGINT        NOT NULL DEFAULT 1,
    create_by         VARCHAR(64)   NULL,
    create_time       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by         VARCHAR(64)   NULL,
    update_time       DATETIME      NULL ON UPDATE CURRENT_TIMESTAMP,
    version           INT           NOT NULL DEFAULT 1,
    deleted           TINYINT       NOT NULL DEFAULT 0,
    KEY idx_iot_enroll_req_status (status),
    KEY idx_iot_enroll_req_tenant (tenant_ref_id),
    KEY idx_iot_enroll_req_org (org_ref_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户自助门禁录入/恢复/停权审核队列';

-- 幂等扩展 iot_access_grant 字段（组织归属、正式/临时工、免检开关、最近打卡时间、自动失效信息）
DROP PROCEDURE IF EXISTS sp_v214_alter_iot_access_grant;
DELIMITER $$
CREATE PROCEDURE sp_v214_alter_iot_access_grant()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'iot_access_grant' AND COLUMN_NAME = 'org_ref_id') THEN
        ALTER TABLE iot_access_grant ADD COLUMN org_ref_id BIGINT NULL COMMENT '所属门禁组织ID(iot_access_org.id)' AFTER org_name;
        ALTER TABLE iot_access_grant ADD KEY idx_iot_access_grant_org (org_ref_id);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'iot_access_grant' AND COLUMN_NAME = 'worker_type') THEN
        ALTER TABLE iot_access_grant ADD COLUMN worker_type VARCHAR(24) NOT NULL DEFAULT 'REGULAR' COMMENT 'REGULAR=正式员工 | TEMP=临时工' AFTER tenant_name;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'iot_access_grant' AND COLUMN_NAME = 'inactivity_exempt') THEN
        ALTER TABLE iot_access_grant ADD COLUMN inactivity_exempt TINYINT NOT NULL DEFAULT 0 COMMENT '1=免检连续未打卡自动失效' AFTER worker_type;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'iot_access_grant' AND COLUMN_NAME = 'last_pass_time') THEN
        ALTER TABLE iot_access_grant ADD COLUMN last_pass_time DATETIME NULL COMMENT '最近一次门禁/梯控打卡时间' AFTER end_time;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'iot_access_grant' AND COLUMN_NAME = 'auto_expired_at') THEN
        ALTER TABLE iot_access_grant ADD COLUMN auto_expired_at DATETIME NULL COMMENT '连续未打卡自动失效时间' AFTER last_pass_time;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'iot_access_grant' AND COLUMN_NAME = 'auto_expire_reason') THEN
        ALTER TABLE iot_access_grant ADD COLUMN auto_expire_reason VARCHAR(255) NULL COMMENT '自动失效原因说明' AFTER auto_expired_at;
    END IF;
END$$
DELIMITER ;
CALL sp_v214_alter_iot_access_grant();
DROP PROCEDURE IF EXISTS sp_v214_alter_iot_access_grant;
