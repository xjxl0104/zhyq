-- =====================================================================
-- V143 云仓平台标准体系收官批次(P2/P3 · DEV-20~24)：
--   1. STD-11 15天换仓调度与违约0等待强切工单表 (crm_warehouse_relocation_order)
--   2. STD-13 大促/春节提前30天锁量与旺季调节费1:1传导表 (crm_peak_capacity_lock)
--   3. STD-15 财产险保额覆盖在库货值巡检与隐私禁导审计表 (crm_warehouse_insurance_privacy_audit)
--   4. STD-03/DEV-23 电子签章回调与合同双快照 SHA-256 哈希存证表 (crm_contract_esign_evidence)
--   5. STD-16 平台快递总部统谈集采价卡与级差利润池清分表 (crm_hq_courier_pool_plan)
-- 设计约束：纯新增独立表，零 ALTER / DROP / TRUNCATE 存量表，统一 utf8mb4_unicode_ci。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_warehouse_relocation_order (
    id                        BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id                 BIGINT        NOT NULL DEFAULT 1,
    project_id                BIGINT        NULL,
    reloc_no                  VARCHAR(64)   NOT NULL COMMENT '全局唯一换仓移库调度单号',
    customer_id               BIGINT        NOT NULL COMMENT '货主客户ID',
    from_warehouse_id         BIGINT        NOT NULL COMMENT '迁出原云仓ID',
    to_warehouse_id           BIGINT        NOT NULL COMMENT '迁入新云仓ID',
    reloc_mode                VARCHAR(32)   NOT NULL DEFAULT 'NORMAL_15D' COMMENT 'NORMAL_15D常规提前15天 / BREACH_ZERO_WAIT原仓违约0等待强切',
    notice_days               INT           NOT NULL DEFAULT 15 COMMENT '法定通知等待天数(15或0)',
    cutover_date              DATE          NOT NULL COMMENT '16:00截单与24:00账单切分基准日',
    linehaul_truck_fee        DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '移库干线运输车费(违约强切时由原仓100%承担)',
    inventory_value           DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '清场盘点在库总货值(元)',
    inventory_shortage_amount DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '清场实盘短少金额(元)',
    natural_loss_allowance    DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '千分之一(0.1%)自然免赔额(元)',
    net_shortage_claim        DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '扣除免赔额后原仓应赔盘亏额(元)',
    from_wh_deduct_total      DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '自动挂入原仓结算尾款直扣总额(元)',
    status                    VARCHAR(24)   NOT NULL DEFAULT 'EXECUTING' COMMENT 'EXECUTING/CUTOVER_DONE',
    remark                    VARCHAR(500)  NULL,
    created_at                DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_reloc_no (reloc_no),
    KEY idx_reloc_cust (customer_id, cutover_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-11 园区15天换仓移库与违约0等待强切调度工单表';

CREATE TABLE IF NOT EXISTS crm_peak_capacity_lock (
    id                           BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id                    BIGINT        NOT NULL DEFAULT 1,
    project_id                   BIGINT        NULL,
    lock_no                      VARCHAR(64)   NOT NULL COMMENT '大促产能锁定单号',
    customer_id                  BIGINT        NOT NULL COMMENT '货主客户ID',
    warehouse_id                 BIGINT        NOT NULL COMMENT '承接云仓ID',
    campaign_name                VARCHAR(64)   NOT NULL COMMENT '大促/春节活动名称(如双11/年货节)',
    start_date                   DATE          NOT NULL,
    end_date                     DATE          NOT NULL,
    locked_orders                INT           NOT NULL DEFAULT 1000 COMMENT 'T-30天预测锁定总单量',
    guaranteed_130_cap           INT           NOT NULL DEFAULT 1300 COMMENT '130%云仓必保时效单量上限',
    actual_orders                INT           NOT NULL DEFAULT 0 COMMENT '大促实际推单量',
    deferred_exempt_orders       INT           NOT NULL DEFAULT 0 COMMENT '超130%触发48~72h顺延免责单量',
    peak_surcharge_per_parcel    DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '快递官宣旺季调节费(元/票,如顺丰+0.60)',
    pass_through_surcharge_total DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '1:1零截留穿透调节费总额(元)',
    status                       VARCHAR(24)   NOT NULL DEFAULT 'LOCKED',
    created_at                   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_peak_lock_no (lock_no),
    KEY idx_peak_wh_date (warehouse_id, start_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-13 电商大促与春节提前30天产能锁定及旺季调节费传导表';

CREATE TABLE IF NOT EXISTS crm_warehouse_insurance_privacy_audit (
    id                        BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id                 BIGINT        NOT NULL DEFAULT 1,
    project_id                BIGINT        NULL,
    warehouse_id              BIGINT        NOT NULL COMMENT '加盟云仓ID',
    estimated_pallet_count    DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '在库标准卡板总数',
    avg_pallet_value          DECIMAL(18,2) NOT NULL DEFAULT 10000.00 COMMENT '核定单板平均货值(元)',
    estimated_inventory_value DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '在库预估总货值(元)',
    insured_amount            DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '当前有效仓储财产险保额(元)',
    coverage_gap_amount       DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '保额不足敞口金额(元)',
    coverage_status           VARCHAR(24)   NOT NULL DEFAULT 'COVERED' COMMENT 'COVERED达标 / UNDER_INSURED保额不足限7日增补',
    plaintext_export_blocked  TINYINT       NOT NULL DEFAULT 1 COMMENT '1强制开启消费者明文手机号防导出锁',
    updated_at                DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wh_ins_audit (warehouse_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-15 仓储财产险保额覆盖在库货值巡检与面单隐私禁导锁表';

CREATE TABLE IF NOT EXISTS crm_contract_esign_evidence (
    contract_id          BIGINT        NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_service_contract.id',
    tenant_id            BIGINT        NOT NULL DEFAULT 1,
    project_id           BIGINT        NULL,
    provider             VARCHAR(32)   NOT NULL DEFAULT 'ESIGN' COMMENT '电子签通道(ESIGN/FADADA)',
    flow_id              VARCHAR(64)   NOT NULL COMMENT '电子签签署流程ID',
    sign_status          VARCHAR(32)   NOT NULL DEFAULT 'SIGNED_EFFECTIVE' COMMENT 'SENT/SIGNED_EFFECTIVE',
    sha256_evidence_hash CHAR(64)      NOT NULL COMMENT '合同编号+价卡版本号+报价与价卡双快照JSON的SHA-256数字指纹',
    signed_at            DATETIME      NULL COMMENT '双方盖章完成回调时间',
    updated_at           DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_esign_flow_id (flow_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-03/DEV-23 电子签章回调与合同双快照SHA-256防篡改存证表';

CREATE TABLE IF NOT EXISTS crm_hq_courier_pool_plan (
    id                      BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id               BIGINT        NOT NULL DEFAULT 1,
    project_id              BIGINT        NULL,
    plan_code               VARCHAR(64)   NOT NULL COMMENT '集采方案编码',
    carrier_name            VARCHAR(32)   NOT NULL COMMENT '统谈快递品牌(圆通/中通/极兔/顺丰/邮政)',
    weight_band             VARCHAR(32)   NOT NULL DEFAULT '0-0.5kg' COMMENT '适用重量段与流向',
    hq_base_price           DECIMAL(10,4) NOT NULL DEFAULT 1.5200 COMMENT '平台与快递总部统谈底价 P_HQ (元/票)',
    wh_empower_price        DECIMAL(10,4) NOT NULL DEFAULT 1.6500 COMMENT '授权加盟云仓共享赋能价 P_WH (元/票)',
    unit_spread_delta       DECIMAL(10,4) NOT NULL DEFAULT 0.1300 COMMENT '平台单票集采级差毛利 Δ (元/票)',
    daily_volume_est        INT           NOT NULL DEFAULT 50000 COMMENT '全网汇量预估日发单量(票/天)',
    monthly_profit_pool_est DECIMAL(18,2) NOT NULL DEFAULT 195000.00 COMMENT '月度(30天)规模化集采纯利池(元)',
    prepay_enforced         TINYINT       NOT NULL DEFAULT 1 COMMENT '1强制先充后打接入STD-10预付水池',
    status                  VARCHAR(24)   NOT NULL DEFAULT 'ACTIVE',
    updated_at              DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_hq_courier_plan (plan_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-16 平台快递总部统谈大账号集采价卡与面单级差利润池清分表';
