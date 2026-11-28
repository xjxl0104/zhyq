-- =====================================================================
-- V153 云仓平台标准体系 P1 核心：ERP v1.2 重量/流向/箱号/卡板扩展表 & 预付7天负数停单水池表
-- 设计约束（严格遵循 schema-migration 防线）：
--   1. 纯新增独立扩展与台账表，零 ALTER 存量核心表（crm_referral_order / crm_warehouse_settlement / crm_customer）。
--   2. 统一 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci。
--   3. 资金流水强制 uk_prepay_tx_no 唯一业务幂等键 + SQL 原子更新。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_erp_shipment_ext (
    order_id             BIGINT        NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_referral_order.id',
    tenant_id            BIGINT        NOT NULL DEFAULT 1,
    project_id           BIGINT        NULL,
    warehouse_id         BIGINT        NOT NULL COMMENT '加盟云仓ID',
    customer_id          BIGINT        NOT NULL COMMENT '货主客户ID',
    order_no             VARCHAR(64)   NOT NULL COMMENT '唯一出库单号',
    carrier_name         VARCHAR(32)   NULL COMMENT '实际承运快递名称(如圆通/中通/顺丰/邮政)',
    dest_province        VARCHAR(32)   NULL COMMENT '收货标准省份',
    is_nw7_flow          TINYINT       NOT NULL DEFAULT 0 COMMENT '1属于黑吉辽蒙青甘宁7省受控流向(超8%补0.5元/票)',
    is_xz_flow           TINYINT       NOT NULL DEFAULT 0 COMMENT '1属于新疆/西藏专列流向',
    actual_weight_kg     DECIMAL(10,3) NULL COMMENT '电子秤实测毛重(kg)',
    length_cm            DECIMAL(10,2) NULL COMMENT '外箱长(cm)',
    width_cm             DECIMAL(10,2) NULL COMMENT '外箱宽(cm)',
    height_cm            DECIMAL(10,2) NULL COMMENT '外箱高(cm)',
    volumetric_weight_kg DECIMAL(10,3) NULL COMMENT '按承运商计泡系数折算泡重(kg)',
    billable_weight_kg   DECIMAL(10,3) NULL COMMENT '实重与泡重取大后的计费重量(kg)',
    box_code             VARCHAR(32)   NULL COMMENT '使用的仓供标箱编码(1#~12# 或 CUST 客供)',
    protective_bu        INT           NOT NULL DEFAULT 0 COMMENT '单品独立套袋/气泡袋/泵头套防护个数(自动+1BU/个)',
    created_at           DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_erp_ext_wh_order (warehouse_id, order_no),
    KEY idx_erp_ext_cust (warehouse_id, customer_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='STD-09 ERP v1.2 出库单实重泡重流向箱号扩展明细表';

CREATE TABLE IF NOT EXISTS crm_warehouse_pallet_daily (
    id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    project_id         BIGINT        NULL,
    warehouse_id       BIGINT        NOT NULL COMMENT '加盟云仓ID',
    customer_id        BIGINT        NOT NULL COMMENT '货主客户ID',
    biz_date           DATE          NOT NULL COMMENT '业务快照日期',
    pallet_count       DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '当日峰值在库标准卡板数(1.2x1.0x1.5m)',
    return_order_count INT           NOT NULL DEFAULT 0 COMMENT '当日拆包上架B2C客退单数',
    vas_amount         DECIMAL(18,4) NOT NULL DEFAULT 0.0000 COMMENT '当日已确认增值作业不含税总额(元)',
    vas_detail_json    JSON          NULL COMMENT '增值作业分项明细JSON',
    updated_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wh_cust_pallet_day (warehouse_id, customer_id, biz_date),
    KEY idx_pallet_day_scope (tenant_id, project_id, biz_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='STD-09/10 云仓每日在库卡板与客退增值日快照表(用于坪效免租核销)';

CREATE TABLE IF NOT EXISTS crm_customer_prepay_account (
    customer_id      BIGINT        NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_customer.id',
    tenant_id        BIGINT        NOT NULL DEFAULT 1,
    project_id       BIGINT        NULL,
    warehouse_id     BIGINT        NULL COMMENT '当前主承接云仓ID',
    balance          DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '当前可用预付余额(元,转负立即自动停单)',
    est_daily_orders INT           NOT NULL DEFAULT 100 COMMENT '核定预估日均单量(单/天)',
    est_unit_cost    DECIMAL(18,4) NOT NULL DEFAULT 3.5000 COMMENT '核定单票预估综合单价(元/单,最低按2.00计预充线)',
    min_prepay_days  INT           NOT NULL DEFAULT 7 COMMENT '标准预存覆盖天数(STD-10默认7天)',
    warn_days        INT           NOT NULL DEFAULT 3 COMMENT '续充黄灯预警天数(默认3天)',
    dispatch_locked  TINYINT       NOT NULL DEFAULT 0 COMMENT '0正常放单 1可用余额<0触发自动停单锁',
    lock_reason      VARCHAR(255)  NULL COMMENT '停单锁定原因',
    locked_at        DATETIME      NULL COMMENT '最近触发停单锁时间',
    updated_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_prepay_scope_lock (tenant_id, project_id, dispatch_locked)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='STD-10 货主预付7天资金水池与余额负数自动停单锁表';

CREATE TABLE IF NOT EXISTS crm_customer_prepay_ledger (
    id            BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    customer_id   BIGINT        NOT NULL COMMENT '货主客户ID',
    tenant_id     BIGINT        NOT NULL DEFAULT 1,
    project_id    BIGINT        NULL,
    tx_no         VARCHAR(64)   NOT NULL COMMENT '全局唯一业务幂等流水号',
    tx_type       VARCHAR(32)   NOT NULL COMMENT 'TOPUP(充值)/OUTBOUND_DEDUCT(出库扣减)/REFUND_REVERT(撤单退回)/ADJUST(调账)',
    amount        DECIMAL(18,2) NOT NULL COMMENT '本次变动金额(元,充值正数/扣减负数)',
    balance_after DECIMAL(18,2) NOT NULL COMMENT '变动后账户余额快照(元)',
    ref_order_no  VARCHAR(64)   NULL COMMENT '关联出库单号或收款单号',
    remark        VARCHAR(255)  NULL COMMENT '备注说明',
    operator      VARCHAR(64)   NULL COMMENT '操作人或系统标识',
    created_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_prepay_tx_no (tx_no),
    KEY idx_prepay_cust_time (customer_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='STD-10 货主预付资金池幂等原子变动流水表';
