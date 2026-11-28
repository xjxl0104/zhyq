-- =====================================================================
-- V157 补齐预约工分计划表、48h过程KPI申诉与周复盘表及内部员工实名设备指纹互斥表
-- 设计约束：纯新增独立扩展表，零 ALTER 存量核心表，统一 utf8mb4_general_ci，金额 DECIMAL 明示元。
-- 对应《ZHYQ-DEV-MKT-V3.0》第 5.4/5.5 节(P.09)、第 12.2 节(P.16)、第 13.2 节(P.17)
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_contract_commission_plan (
    id                  BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id           BIGINT        NOT NULL DEFAULT 1,
    contract_id         BIGINT        NOT NULL COMMENT '所属平台总控主合同ID',
    owner_p4_id         BIGINT        NOT NULL COMMENT '负责统筹配价的 P4 事业部总监 promoter_id',
    chain_topology      VARCHAR(32)   NOT NULL DEFAULT 'P4_P1' COMMENT '8种项目协同形态编码(P4_SOLO/P4_P1/P4_P2/P4_P3/P4_P2_P1/P4_P3_P1/P4_P3_P2/P4_P3_P2_P1)',
    member_weights_json JSON          NOT NULL COMMENT '在场成员分成比例JSON(如 {"P1":60,"P3":20,"P4":20}, 空缺层隐藏, 非P4和<=100)',
    member_bindings_json JSON         NULL COMMENT '岗位代码与实际在场 promoter_id 映射JSON',
    plan_status         VARCHAR(32)   NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE(当前生效)/PENDING_NEXT_MONTH(预约次月1号生效)/ARCHIVED(历史月份归档快照)',
    effective_month     VARCHAR(16)   NOT NULL COMMENT '生效起始月份 YYYY-MM(跨月补推单按业务日所属月匹配快照)',
    is_initial_plan     TINYINT       NOT NULL DEFAULT 1 COMMENT '1首次建档配价(即时生效不耗年度修改额度) 0中途修改',
    change_year         INT           NOT NULL DEFAULT 2026 COMMENT '提交修改所属自然年(单合同每年自主修改上限2次)',
    downward_reason     VARCHAR(500)  NULL COMMENT '下调任一项目成员分成时必填的调整原因(同步推送变更通知)',
    created_by          VARCHAR(64)   NULL,
    created_at          DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at          DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_plan_contract_month (contract_id, plan_status, effective_month),
    KEY idx_plan_pending_switch (plan_status, effective_month)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='负责P4单项目绩效工分方案、次月1号切换与年改2次管控表';

CREATE TABLE IF NOT EXISTS crm_direct_kpi_appeal_review (
    id                      BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id               BIGINT        NOT NULL DEFAULT 1,
    eval_month              VARCHAR(16)   NOT NULL COMMENT '考核月份 YYYY-MM',
    promoter_id             BIGINT        NOT NULL COMMENT '申诉人或周复盘提交经理 promoter_id',
    record_type             VARCHAR(32)   NOT NULL COMMENT 'KPI_APPEAL_48H(2号初评后48h异常申诉)/WEEKLY_TEAM_REVIEW(经理周例会复盘纪要)/CONSECUTIVE_D_ALERT(连拿2月D档待岗预警)',
    evidence_urls           VARCHAR(1000) NULL COMMENT '异常举证材料URL列表',
    appeal_or_review_note   VARCHAR(1000) NOT NULL COMMENT '申诉说明或周例会复盘纪要正文',
    adjusted_score_delta    DECIMAL(6,2)  NOT NULL DEFAULT 0.00 COMMENT '复核审定补正分值(人民币/分值修正)',
    review_status           VARCHAR(32)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING(待审)/APPROVED(已采纳修正)/REJECTED(维持初评)/ARCHIVED(已归档)',
    reviewer_id             BIGINT        NULL COMMENT '复核审批人ID',
    submitted_at            DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    reviewed_at             DATETIME(3)   NULL,
    KEY idx_kpi_appeal_month (tenant_id, eval_month, record_type, review_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='月度过程KPI 48h异常申诉复核、经理周例会复盘与连续D档预警表';

CREATE TABLE IF NOT EXISTS crm_internal_device_mutex_guard (
    id                  BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id           BIGINT       NOT NULL DEFAULT 1,
    sys_user_id         BIGINT       NOT NULL COMMENT '内部自聘员工 sys_user.id',
    phone_hash          VARCHAR(128) NOT NULL COMMENT '实名手机号标准值或摘要(硬拦截注册外部P1~P4)',
    id_card_hash        VARCHAR(128) NULL COMMENT '身份证号摘要(硬拦截注册外部P1~P4)',
    device_fingerprint  VARCHAR(128) NULL COMMENT '常用登录设备指纹(防同机切亲友外部号代报私飞单)',
    resigned_cooldown_until DATETIME(3) NULL COMMENT '离职后180天内仍禁止注册外部合作序列截止时间',
    active_guard        TINYINT      NOT NULL DEFAULT 1 COMMENT '1拦截生效中 0已解除',
    updated_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_internal_phone_guard (tenant_id, phone_hash),
    KEY idx_internal_idcard_guard (tenant_id, id_card_hash),
    KEY idx_internal_device_guard (tenant_id, device_fingerprint)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='防飞单铁闸二：内部自聘员工手机/身份证/设备指纹禁注外部号互斥表';
