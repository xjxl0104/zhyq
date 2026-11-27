-- =====================================================================
-- V138 云仓平台标准体系 P1 第二批：验仓星级(STD-05) / SLA日报(STD-06) / 背靠背理赔直扣(STD-07) / SKU&ASN免检(STD-08) / 货主禁限品授信闸(STD-12)
-- 设计约束（严格遵循 schema-migration 安全变更防线）：
--   1. 纯新增独立治理与单据表，零 ALTER / DROP / TRUNCATE 存量表。
--   2. 统一 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci。
--   3. 单据号(uk_claim_no / uk_asn_no)与日维度(uk_wh_sla_day)强制唯一业务幂等键。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_warehouse_inspection (
    warehouse_id          BIGINT        NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_warehouse.id',
    tenant_id             BIGINT        NOT NULL DEFAULT 1,
    project_id            BIGINT        NULL,
    veto_license          TINYINT       NOT NULL DEFAULT 1 COMMENT 'VETO-01 独立法人与营业执照存续满1年(1合规 0一票否决)',
    veto_fire_cert        TINYINT       NOT NULL DEFAULT 1 COMMENT 'VETO-02 建筑消防验收/备案凭证(1合规 0一票否决)',
    veto_insurance        TINYINT       NOT NULL DEFAULT 1 COMMENT 'VETO-03 仓储财产一切险有效且足额(1合规 0一票否决)',
    veto_cctv_30d         TINYINT       NOT NULL DEFAULT 1 COMMENT 'VETO-04 打包台高清监控留存>=30天(1合规 0一票否决)',
    veto_wms_scale        TINYINT       NOT NULL DEFAULT 1 COMMENT 'VETO-05 标准WMS与电子秤联动(1合规 0一票否决)',
    insurance_expire_date DATE          NULL COMMENT '仓储财产一切险到期日(<30天黄灯预警, <=0天冻结派单)',
    insured_amount        DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '财产险保额(元)',
    score_facility        INT           NOT NULL DEFAULT 20 COMMENT '硬件场地得分(满分25)',
    score_courier         INT           NOT NULL DEFAULT 20 COMMENT '快递议价力得分(满分25)',
    score_qc              INT           NOT NULL DEFAULT 20 COMMENT '作业动线品控得分(满分25)',
    score_peak            INT           NOT NULL DEFAULT 20 COMMENT '大促峰值弹性得分(满分25)',
    total_inspect_score   INT           NOT NULL DEFAULT 80 COMMENT '现场验仓百分制总分(>=75方可准入)',
    admit_qualified       TINYINT       NOT NULL DEFAULT 1 COMMENT '综合准入裁决(1允许上线 0硬阻断拦截)',
    quarter_tag           VARCHAR(16)   NOT NULL DEFAULT '2026Q4' COMMENT '当前星级评定季度',
    sla_score             DECIMAL(6,2)  NOT NULL DEFAULT 90.00 COMMENT 'SLA时效准确率折算分(权重45%)',
    price_score           DECIMAL(6,2)  NOT NULL DEFAULT 85.00 COMMENT '价卡竞争力折算分(权重25%)',
    low_claim_score       DECIMAL(6,2)  NOT NULL DEFAULT 90.00 COMMENT '低客诉理赔折算分(权重20%)',
    coop_score            DECIMAL(6,2)  NOT NULL DEFAULT 90.00 COMMENT '预付对账配合度折算分(权重10%)',
    star_composite_score  DECIMAL(6,2)  NOT NULL DEFAULT 88.75 COMMENT '季度综合星级分(0~100)',
    star_level            INT           NOT NULL DEFAULT 4 COMMENT '星级档位(5金牌/4优选/3观察/2红牌熔断)',
    dispatch_weight       DECIMAL(5,2)  NOT NULL DEFAULT 1.00 COMMENT '智能派单推荐权重(1.30/1.00/0.50/0.00)',
    inspector             VARCHAR(64)   NULL COMMENT '验仓审核人',
    remark                VARCHAR(500)  NULL COMMENT '验仓与整改备注',
    updated_at            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_wh_insp_scope (tenant_id, project_id, star_level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-05 云仓准入五证一票否决、百分制验仓与季度星级派单权重表';

CREATE TABLE IF NOT EXISTS crm_warehouse_sla_daily (
    id                    BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id             BIGINT        NOT NULL DEFAULT 1,
    project_id            BIGINT        NULL,
    warehouse_id          BIGINT        NOT NULL COMMENT '加盟云仓ID',
    biz_date              DATE          NOT NULL COMMENT '考核业务日期',
    cutoff_orders         INT           NOT NULL DEFAULT 0 COMMENT '16:00截单前有效推单票数',
    cutoff_shipped_orders INT           NOT NULL DEFAULT 0 COMMENT '当日24:00前真实揽收票数(SLA-01红线>=99%)',
    douyin_orders         INT           NOT NULL DEFAULT 0 COMMENT '抖快渠道有效推单票数',
    douyin_24h_collected  INT           NOT NULL DEFAULT 0 COMMENT '抖快24h内真实揽收票数(SLA-02红线>=95%)',
    total_shipped_orders  INT           NOT NULL DEFAULT 0 COMMENT '当日总发货票数',
    wrong_miss_orders     INT           NOT NULL DEFAULT 0 COMMENT '错发漏发串单核实票数(SLA-03准确率>=99.95%)',
    broken_orders         INT           NOT NULL DEFAULT 0 COMMENT '非免责仓内包装破损票数(SLA-04破损率<=0.03%)',
    asn_total_count       INT           NOT NULL DEFAULT 0 COMMENT '当日到仓ASN总单数',
    asn_24h_putaway_count INT           NOT NULL DEFAULT 0 COMMENT '24h内完成清点上架ASN单数(SLA-05>=98%)',
    return_total_count    INT           NOT NULL DEFAULT 0 COMMENT '当日签收客退总单数',
    return_48h_done_count INT           NOT NULL DEFAULT 0 COMMENT '48h内质检重上架客退单数(SLA-06>=95%)',
    peak_exemption        TINYINT       NOT NULL DEFAULT 0 COMMENT '1已提报大促爆单顺延备案',
    all_qualified         TINYINT       NOT NULL DEFAULT 1 COMMENT '1当日核心指标全部达标 0存在未达标红灯项',
    sla_daily_score       DECIMAL(6,2)  NOT NULL DEFAULT 100.00 COMMENT '当日SLA折算得分(0~100)',
    updated_at            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wh_sla_day (warehouse_id, biz_date),
    KEY idx_sla_scope_date (tenant_id, project_id, biz_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-06 仓配服务水平SLA六大红线日报与考核台账表';

CREATE TABLE IF NOT EXISTS crm_warehouse_claim_order (
    id                  BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id           BIGINT        NOT NULL DEFAULT 1,
    project_id          BIGINT        NULL,
    claim_no            VARCHAR(64)   NOT NULL COMMENT '全局唯一理赔工单号',
    warehouse_id        BIGINT        NOT NULL COMMENT '责任核验云仓ID',
    customer_id         BIGINT        NOT NULL COMMENT '申报货主客户ID',
    ref_order_no        VARCHAR(64)   NULL COMMENT '关联出库单号或盘点单号',
    claim_type          VARCHAR(32)   NOT NULL COMMENT 'CLM-LOST-WH/CLM-LOST-EXP/CLM-DMG-STD/CLM-DMG-FRG/CLM-WRONG/CLM-LATE',
    declared_cost       DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '货主申报采购成本或平台罚单金额(元)',
    fragile_refused_pack TINYINT      NOT NULL DEFAULT 0 COMMENT '1玻璃液体裸装且货主拒绝加固(触发保丢不包损免责)',
    evidence_status     VARCHAR(32)   NOT NULL DEFAULT 'CONFIRMED_LIABLE' COMMENT 'PENDING_48H/TIMEOUT_AUTO_LIABLE/CONFIRMED_LIABLE/PROVED_EXEMPT',
    approved_payout     DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '按STD-07封顶与免责规则核定的背靠背赔付金额(元)',
    deduct_status       VARCHAR(32)   NOT NULL DEFAULT 'PENDING_DEDUCT' COMMENT 'EXEMPT/PENDING_DEDUCT/DEDUCTED_IN_SETTLEMENT/MARGIN_DEDUCT_REQUIRED',
    settlement_id       BIGINT        NULL COMMENT '已自动直扣的云仓结算单ID(crm_warehouse_settlement.id)',
    evidence_note       VARCHAR(500)  NULL COMMENT '监控举证与定责说明',
    created_by          VARCHAR(64)   NULL,
    created_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_claim_no (claim_no),
    KEY idx_claim_wh_deduct (warehouse_id, deduct_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-07 仓配异常定责与100%背靠背理赔自动直扣结算单表';

CREATE TABLE IF NOT EXISTS crm_customer_sku (
    id                    BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id             BIGINT        NOT NULL DEFAULT 1,
    project_id            BIGINT        NULL,
    customer_id           BIGINT        NOT NULL COMMENT '货主客户ID',
    sku_code              VARCHAR(64)   NOT NULL COMMENT '货主商品编码',
    barcode               VARCHAR(64)   NULL COMMENT '国际69条码(为空则ASN自动计收0.20元/张贴标费)',
    sku_name              VARCHAR(128)  NOT NULL COMMENT '商品标准名称与规格',
    weight_g              INT           NOT NULL DEFAULT 100 COMMENT '单品含内盒实重(克)',
    length_cm             DECIMAL(10,2) NOT NULL DEFAULT 10.00 COMMENT '外盒长(cm)',
    width_cm              DECIMAL(10,2) NOT NULL DEFAULT 10.00 COMMENT '外盒宽(cm)',
    height_cm             DECIMAL(10,2) NOT NULL DEFAULT 10.00 COMMENT '外盒高(cm)',
    recommended_box_code  VARCHAR(32)   NULL COMMENT '自动匹配推荐的STD-01标箱型号(1#~12#)',
    volumetric_weight_kg  DECIMAL(10,3) NOT NULL DEFAULT 0.125 COMMENT '按/8000预判体积泡重(kg)',
    billable_weight_kg    DECIMAL(10,3) NOT NULL DEFAULT 0.125 COMMENT '单品预判计费重(kg)',
    is_fragile            TINYINT       NOT NULL DEFAULT 0 COMMENT '1易碎/液体/带泵头需独立防护(+1BU)',
    refuse_reinforce_pack TINYINT       NOT NULL DEFAULT 0 COMMENT '1货主签署拒绝加固(自动打标保丢不包损)',
    is_lot_managed        TINYINT       NOT NULL DEFAULT 0 COMMENT '1开启效期批号FEFO强管控',
    created_at            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_cust_sku (customer_id, sku_code),
    KEY idx_sku_scope (tenant_id, project_id, customer_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-08 货主入仓前强制建档商品SKU主数据表';

CREATE TABLE IF NOT EXISTS crm_inbound_asn (
    id                    BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id             BIGINT        NOT NULL DEFAULT 1,
    project_id            BIGINT        NULL,
    asn_no                VARCHAR(64)   NOT NULL COMMENT '全局唯一入仓预约单号',
    customer_id           BIGINT        NOT NULL COMMENT '货主客户ID',
    warehouse_id          BIGINT        NOT NULL COMMENT '预约送达云仓ID',
    expected_date         DATE          NOT NULL COMMENT '预计到仓日期(须提前24h预约)',
    vehicle_type          VARCHAR(32)   NOT NULL DEFAULT '4.2M_TRUCK' COMMENT '送货车型(EXPRESS/4.2M_TRUCK/9.6M_TRUCK)',
    total_cartons         INT           NOT NULL DEFAULT 1 COMMENT '预计/实收总箱数',
    total_qty             INT           NOT NULL DEFAULT 1 COMMENT '实收总件数',
    requested_inspect_qty INT           NOT NULL DEFAULT 0 COMMENT '货主要求抽检件数',
    free_inspect_quota    INT           NOT NULL DEFAULT 0 COMMENT 'STD-08 2.5%免费抽检件数上限 ceil(total_qty*0.025)',
    billable_inspect_qty  INT           NOT NULL DEFAULT 0 COMMENT '超2.5%计费抽检件数',
    inspect_unit_price    DECIMAL(10,4) NOT NULL DEFAULT 0.1500 COMMENT '抽检单价(元/件)',
    inspect_fee           DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '核定入库抽检费(<=2.5%强制锁死0.00元)',
    missing_barcode_qty   INT           NOT NULL DEFAULT 0 COMMENT '无69条码需仓内贴标件数',
    label_fee             DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '无条码贴标费(0.20元/张)',
    status                VARCHAR(24)   NOT NULL DEFAULT 'BOOKED' COMMENT 'BOOKED/PUTAWAY_DONE',
    created_at            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_asn_no (asn_no),
    KEY idx_asn_wh_date (warehouse_id, expected_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-08 ASN入仓送货预约与入库抽检<=2.5%自动免单核算表';

CREATE TABLE IF NOT EXISTS crm_customer_credit_profile (
    customer_id           BIGINT        NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_customer.id',
    tenant_id             BIGINT        NOT NULL DEFAULT 1,
    project_id            BIGINT        NULL,
    hazard_status         VARCHAR(24)   NOT NULL DEFAULT 'CLEAN' COMMENT 'CLEAN合规 / HAZARD_BLOCKED命中邮政航空禁限品一票否决',
    commitment_signed     TINYINT       NOT NULL DEFAULT 1 COMMENT '1已签禁限寄与知识产权合规承诺函',
    license_category      VARCHAR(32)   NOT NULL DEFAULT 'GENERAL' COMMENT 'GENERAL/FOOD/COSMETICS/MED_DEVICE_II',
    license_no            VARCHAR(128)  NULL COMMENT '特殊行业经营许可证/备案编号',
    license_expire_date   DATE          NULL COMMENT '许可证到期日(<30天预警)',
    credit_tier           VARCHAR(16)   NOT NULL DEFAULT 'L0' COMMENT 'L0标准预付7天 / L1月结30天 / L2月结60天 / L3月结90天',
    credit_days           INT           NOT NULL DEFAULT 0 COMMENT '核定账期天数(0/30/60/90)',
    capital_cost_rate_pct DECIMAL(5,2)  NOT NULL DEFAULT 0.00 COMMENT '强制叠加STD-04资金占用费率(0%/1%/2%/3%)',
    credit_limit_amount   DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '最高授信敞口额度上限(元)',
    approval_status       VARCHAR(24)   NOT NULL DEFAULT 'AUTO_APPROVED' COMMENT 'AUTO_APPROVED/PENDING_APPROVAL/APPROVED/BLOCKED',
    required_approver_role VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM_AUTO' COMMENT '要求最低审批角色',
    approved_by           VARCHAR(64)   NULL,
    remark                VARCHAR(500)  NULL,
    updated_at            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_credit_scope (tenant_id, project_id, credit_tier)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='STD-12 货主禁限寄品一票否决与L0~L3月结账期授信风控表';
