-- =====================================================================
-- V137 全国云仓滴滴式服务分（S/A/B/C）流量调度与异地防切单三铁闸底座
-- 设计约束（严格遵循 schema-migration 防线与 V136 规范）：
--   1. 纯新增独立扩展/快照表，零 ALTER 存量核心表，确保镜像回滚 100% 兼容零风险。
--   2. 统一 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci。
--   3. 金额统一 DECIMAL(18,2)/DECIMAL(18,4) 明示单位（人民币元），枚举 VARCHAR 留足 >=3 倍安全裕量。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_warehouse_dispatch_ext (
    warehouse_id       BIGINT        NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_warehouse.id',
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    project_id         BIGINT        NOT NULL DEFAULT 1 COMMENT '所属总控项目ID',
    region_code        VARCHAR(32)   NOT NULL DEFAULT 'SOUTH_CN' COMMENT '区域编码: SOUTH_CN/EAST_CN/NORTH_CN/SW_CN/CENTRAL_CN',
    category_tags      VARCHAR(255)  NOT NULL DEFAULT 'STD_PARCEL' COMMENT '优势类目标签逗号分隔: STD_PARCEL,APPAREL,BEAUTY,BULKY_HEAVY,COLD_CHAIN',
    deposit_balance    DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '实缴云仓履约保证金可用余额(人民币元)',
    service_score      DECIMAL(6,2)  NOT NULL DEFAULT 85.00 COMMENT '最新月度履约服务分 S_wh(0~100, 新入驻默认85分A级)',
    tier_grade         VARCHAR(16)   NOT NULL DEFAULT 'A' COMMENT '流量等级: S(>=92)/A(80~91)/B(65~79)/C(<65)',
    dispatch_weight    DECIMAL(6,2)  NOT NULL DEFAULT 1.00 COMMENT '选仓推荐曝光权重: S=1.50, A=1.00, B=0.00, C=0.00',
    freeze_new_leads   TINYINT       NOT NULL DEFAULT 0 COMMENT '0正常接新商机 1自动冻结新商机派单(B/C级或保证金不足)',
    erp_passed_4gates  TINYINT       NOT NULL DEFAULT 1 COMMENT '是否通过ERP沙箱四关验收: 0未通过 1已通过',
    updated_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_wh_disp_tier (tenant_id, tier_grade, freeze_new_leads)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='全国云仓服务分等级、保证金与派单流量开关扩展表';

CREATE TABLE IF NOT EXISTS crm_warehouse_monthly_score (
    id                  BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    warehouse_id        BIGINT        NOT NULL COMMENT '关联 crm_warehouse.id',
    tenant_id           BIGINT        NOT NULL DEFAULT 1,
    eval_month          VARCHAR(16)   NOT NULL COMMENT '考评所属月份 YYYY-MM',
    timely_24h_rate     DECIMAL(8,4)  NOT NULL DEFAULT 1.0000 COMMENT '24h内真实揽收及时率(0~1, >=0.9900满分35)',
    timely_score        DECIMAL(6,2)  NOT NULL DEFAULT 35.00 COMMENT '揽收及时率得分(满分35)',
    claim_per_10k       DECIMAL(8,3)  NOT NULL DEFAULT 0.000 COMMENT '万单货损错漏发理赔笔数(<=3.000满分30)',
    claim_score         DECIMAL(6,2)  NOT NULL DEFAULT 30.00 COMMENT '货损率得分(满分30)',
    erp_online_rate     DECIMAL(8,4)  NOT NULL DEFAULT 1.0000 COMMENT 'ERP签名心跳在线率(>=0.9950且0超6h断连满分20)',
    outage_over_6h_cnt  INT           NOT NULL DEFAULT 0 COMMENT '超6小时断连次数(每次扣8分)',
    erp_score           DECIMAL(6,2)  NOT NULL DEFAULT 20.00 COMMENT 'ERP心跳得分(满分20)',
    p0_reply_2h_rate    DECIMAL(8,4)  NOT NULL DEFAULT 1.0000 COMMENT '驻仓P0对脱敏询价2h内核价反馈率(>=0.9500得10分)',
    valid_complaint_cnt INT           NOT NULL DEFAULT 0 COMMENT '当月有效服务投诉笔数(0笔得5分)',
    p0_score            DECIMAL(6,2)  NOT NULL DEFAULT 15.00 COMMENT 'P0响应与零客诉得分(满分15)',
    total_score         DECIMAL(6,2)  NOT NULL DEFAULT 100.00 COMMENT '月度服务分总分 S_wh(0~100)',
    tier_grade          VARCHAR(16)   NOT NULL DEFAULT 'S' COMMENT '核定等级: S/A/B/C',
    raw_evidence_json   JSON          NULL COMMENT 'L3原始取数证据快照(供三层下钻同源读取零重算)',
    evaluated_at        DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_wh_month_score (warehouse_id, eval_month),
    KEY idx_wh_score_month (tenant_id, eval_month, tier_grade)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='滴滴式全国云仓月度S/A/B/C服务分四维考评快照表';

CREATE TABLE IF NOT EXISTS crm_wh_inquiry_showing (
    id                     BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id              BIGINT        NOT NULL DEFAULT 1,
    inquiry_no             VARCHAR(64)   NOT NULL COMMENT '脱敏询价单编号',
    customer_id            BIGINT        NOT NULL COMMENT '关联货主ID(主签生效前对云仓隐藏实名)',
    credit_code            VARCHAR(64)   NOT NULL COMMENT '货主统一社会信用代码(防撞与私接巡检锚点)',
    warehouse_id           BIGINT        NOT NULL COMMENT '目标询价/带看云仓ID',
    promoter_id            BIGINT        NOT NULL COMMENT '主拓报备业务岗ID(私接罚没时享50%直赔)',
    internal_owner_id      BIGINT        NULL COMMENT '内部归口责任人M/D ID',
    masked_payload         JSON          NOT NULL COMMENT '向云仓/P0展示的脱敏需求JSON(仅省市/品类/SKU/均重/日单量,零企业名与电话)',
    quoted_price           DECIMAL(18,4) NULL COMMENT '驻仓P0反馈单票报价(人民币元/单)',
    p0_replied_at          DATETIME(3)   NULL COMMENT 'P0核价回复时间(考核2h SLA)',
    showing_code           VARCHAR(64)   NULL COMMENT '实地看仓一次性动态电子核销码',
    p0_scan_user_id        BIGINT        NULL COMMENT '扫码核销接待的驻仓P0用户ID',
    p0_scanned_at          DATETIME(3)   NULL COMMENT '现场扫码核销时间(生成法律留痕)',
    protect_until          DATETIME(3)   NULL COMMENT '180天禁私接保护截止时间(扫码后+180天)',
    unmasked_after_sign    TINYINT       NOT NULL DEFAULT 0 COMMENT '0未主签严禁解密 1主合同盖章生效后已向云仓解密实名',
    poach_status           VARCHAR(32)   NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL/SUSPECTED_POACH/PENALIZED_BLACKLISTED',
    forfeited_deposit      DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '查实私接罚没云仓保证金总额(人民币元)',
    promoter_comp_amount   DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '50%直赔原报备业务员金额(人民币元)',
    platform_risk_amount   DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '50%划归平台风控池金额(人民币元)',
    created_at             DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_inquiry_no (inquiry_no),
    UNIQUE KEY uk_showing_code (showing_code),
    KEY idx_showing_protect (warehouse_id, credit_code, protect_until, poach_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='异地云仓脱敏询价单、电子带看核销码与180天防切单罚没台账';
