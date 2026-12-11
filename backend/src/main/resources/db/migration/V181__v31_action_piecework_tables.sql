-- =====================================================================
-- V181 全国云仓 V3.1 阶段 3：零底薪 S1~S6 过程动作计件引擎 5 张核心表
-- 严格对齐《ZHYQ-DEV-MKT-V3.1》第十二~十三章：
--   1) 小单先行、S6首月真实日均出库定级自动补差（不限户数、无陪访费）；
--   2) 四道防刷红线：90天三要素去重、LBS500m+M48h+P0扫码+15%抽查、一票否决、第3月转化率熔断；
--   3) 劳动法最低工资托底冲抵计算 + 知人 Outbox 月度算薪。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_action_piece_rule (
    id                 BIGINT         NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT         NOT NULL DEFAULT 1,
    stage_code         VARCHAR(16)    NOT NULL COMMENT 'S1/S2/S3/S4/S5/S6',
    stage_name         VARCHAR(64)    NOT NULL COMMENT '动作阶段名称',
    small_price        DECIMAL(10,2)  NOT NULL COMMENT '小客(200~999单/日)独立单价(元) - S1~S5即做即核先行价',
    mid_price          DECIMAL(10,2)  NOT NULL COMMENT '中客(1000~2999单/日)独立单价(元) - S6首月定级补差目标价',
    large_price        DECIMAL(10,2)  NOT NULL COMMENT '大客(>=3000单/日)独立单价(元) - S6首月定级补差目标价',
    require_lbs_500m   TINYINT        NOT NULL DEFAULT 0 COMMENT '是否强制LBS<=500m水印打卡',
    require_m_audit    TINYINT        NOT NULL DEFAULT 1 COMMENT '是否需直营经理M 48h审核',
    require_p0_scan    TINYINT        NOT NULL DEFAULT 0 COMMENT '是否强制驻仓P0扫码核销(SHOWING_CODE)',
    enabled            TINYINT        NOT NULL DEFAULT 1,
    updated_at         DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_action_rule_stage (tenant_id, stage_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='V3.1 零底薪S1~S6过程动作独立计件单价配置表';

INSERT INTO crm_action_piece_rule
    (tenant_id, stage_code, stage_name, small_price, mid_price, large_price, require_lbs_500m, require_m_audit, require_p0_scan)
VALUES
    (1, 'S1', '有效电话摸底建档',       3.00,   4.00,    5.00, 0, 1, 0),
    (1, 'S2', '微信建联+10项深度画像',  7.00,   9.00,   10.00, 0, 1, 0),
    (1, 'S3', '有效现场拜访',          12.00,  17.00,   20.00, 1, 1, 0),
    (1, 'S4', '定制报价与比价方案',     8.00,  10.00,   15.00, 0, 1, 0),
    (1, 'S5', '有效邀约实地看仓',      70.00, 160.00,  250.00, 0, 1, 1),
    (1, 'S6', '正式入仓首月达标破冰奖', 500.00, 800.00, 1000.00, 0, 0, 0)
ON DUPLICATE KEY UPDATE
    stage_name = VALUES(stage_name),
    small_price = VALUES(small_price),
    mid_price = VALUES(mid_price),
    large_price = VALUES(large_price);

CREATE TABLE IF NOT EXISTS crm_action_record (
    id                 BIGINT         NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT         NOT NULL DEFAULT 1,
    biz_month          VARCHAR(7)     NOT NULL COMMENT '归属月份 yyyy-MM',
    promoter_id        BIGINT         NOT NULL COMMENT '提交人直营D或M的crm_promoter.id',
    manager_id         BIGINT         NULL     COMMENT '审核直营经理M的crm_promoter.id',
    customer_id        BIGINT         NULL     COMMENT '关联客户ID',
    customer_name      VARCHAR(128)   NOT NULL COMMENT '客户/公司名称',
    brand_shop_name    VARCHAR(128)   NULL     COMMENT '品牌/主店铺名称',
    credit_code        VARCHAR(64)    NULL     COMMENT '统一社会信用代码',
    contact_phone      VARCHAR(32)    NOT NULL COMMENT '决策人联系电话',
    stage_code         VARCHAR(16)    NOT NULL COMMENT 'S1/S2/S3/S4/S5/S6',
    evidence_json      JSON           NULL     COMMENT '通话录音/10项画像/LBS水印照/报价单/SHOWING_CODE凭证',
    gps_distance_m     INT            NULL     COMMENT '现场拜访GPS距离差(米)',
    showing_code       VARCHAR(64)    NULL     COMMENT 'S5实地看仓核销码',
    p0_confirmed       TINYINT        NOT NULL DEFAULT 0 COMMENT 'S5驻仓P0是否核销确认',
    base_paid_amount   DECIMAL(10,2)  NOT NULL DEFAULT 0.00 COMMENT '小单先行核发金额(元)',
    trueup_tier        VARCHAR(16)    NULL     COMMENT 'S6首月定级结果: SMALL/MID/LARGE',
    trueup_diff_amount DECIMAL(10,2)  NOT NULL DEFAULT 0.00 COMMENT 'S6首月定级补差金额(元)',
    audit_status       VARCHAR(24)    NOT NULL DEFAULT 'PENDING_M_AUDIT' COMMENT 'PENDING_M_AUDIT/APPROVED/REJECTED/FRAUD_VETOED',
    m_audit_note       VARCHAR(255)   NULL,
    m_audited_at       DATETIME       NULL,
    submitted_at       DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_action_rec_month_prom (tenant_id, biz_month, promoter_id, stage_code),
    KEY idx_action_rec_cust (tenant_id, customer_id, stage_code),
    KEY idx_action_rec_mgr (tenant_id, manager_id, audit_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='V3.1 零底薪S1~S6过程动作计件提报与审核明细表';

CREATE TABLE IF NOT EXISTS crm_action_dedup_90d (
    id                 BIGINT         NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT         NOT NULL DEFAULT 1,
    dedup_key_type     VARCHAR(16)    NOT NULL COMMENT 'CREDIT_CODE / PHONE / BRAND_SHOP',
    dedup_key_value    VARCHAR(128)   NOT NULL COMMENT '归一化去重键值',
    stage_code         VARCHAR(16)    NOT NULL COMMENT 'S1~S6',
    first_promoter_id  BIGINT         NOT NULL,
    action_record_id   BIGINT         NOT NULL,
    lock_until         DATETIME       NOT NULL COMMENT '90天防重复计费截止时间',
    created_at         DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_action_dedup (tenant_id, dedup_key_type, dedup_key_value, stage_code),
    KEY idx_action_dedup_until (lock_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='V3.1 全平台90天三要素动作去重池';

CREATE TABLE IF NOT EXISTS crm_action_spot_check (
    id                 BIGINT         NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT         NOT NULL DEFAULT 1,
    biz_month          VARCHAR(7)     NOT NULL,
    action_record_id   BIGINT         NOT NULL,
    promoter_id        BIGINT         NOT NULL,
    manager_id         BIGINT         NULL,
    check_status       VARCHAR(24)    NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/VERIFIED_REAL/FRAUD_CONFIRMED',
    checker_name       VARCHAR(64)    NULL,
    check_note         VARCHAR(500)   NULL,
    checked_at         DATETIME       NULL,
    created_at         DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_spot_check_rec (action_record_id),
    KEY idx_spot_check_month (tenant_id, biz_month, check_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='V3.1 运营每月2日15%电话抽查工单表';

CREATE TABLE IF NOT EXISTS crm_action_monthly_ledger (
    id                   BIGINT         NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id            BIGINT         NOT NULL DEFAULT 1,
    biz_month            VARCHAR(7)     NOT NULL,
    promoter_id          BIGINT         NOT NULL,
    staff_track          VARCHAR(16)    NOT NULL COMMENT 'INT_D / INT_M',
    self_action_amount   DECIMAL(12,2)  NOT NULL DEFAULT 0.00 COMMENT '本人S1~S6合格动作费(含小单先行)',
    s6_trueup_amount     DECIMAL(12,2)  NOT NULL DEFAULT 0.00 COMMENT 'S6首月发货定级补差总额',
    mgr_allowance_rate   DECIMAL(6,4)   NOT NULL DEFAULT 0.0000 COMMENT 'M团队督导津贴比例(0.1000~0.1500)',
    mgr_allowance_amount DECIMAL(12,2)  NOT NULL DEFAULT 0.00 COMMENT 'M团队合格动作督导津贴(元)',
    fraud_penalty_amount DECIMAL(12,2)  NOT NULL DEFAULT 0.00 COMMENT '造假一票否决或M 2倍倒扣金额(元)',
    min_wage_floor       DECIMAL(10,2)  NOT NULL DEFAULT 2420.00 COMMENT '当地法定最低工资标准托底额(元)',
    floor_topup_amount   DECIMAL(12,2)  NOT NULL DEFAULT 0.00 COMMENT '劳动法最低工资托底补足额(当动作+提成<最低工资时触发)',
    final_payable_amount DECIMAL(12,2)  NOT NULL DEFAULT 0.00 COMMENT '5日锁单推送知人动作实发总额(元)',
    conversion_frozen    TINYINT        NOT NULL DEFAULT 0 COMMENT '第3月起连续2月动作费>=3000且0签约转化率熔断标记',
    fraud_vetoed         TINYINT        NOT NULL DEFAULT 0 COMMENT '当月是否触发造假一票否决',
    ledger_status        VARCHAR(24)    NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/LOCKED_DAY5/PUSHED_ZHIREN',
    locked_at            DATETIME       NULL,
    updated_at           DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_action_ledger_month (tenant_id, biz_month, promoter_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='V3.1 直营零底薪月度动作计件与最低工资托底台账';
