-- =====================================================================
-- V188 云仓差额履约款（对齐 ZHYQ-DEV-MKT-V3.1 第八章月度日历 15 日 24:00 节点）：
--   「15~20 号凭物流专票向统收云仓付差额履约款（自动扣除 100% 背靠背理赔）」。
--   云仓在 V3 台账中的履约款（收款角色 WAREHOUSE）须凭已收验的物流专票支付，
--   应付金额 = 已解冻履约款净额 - 已定责待扣的背靠背理赔。
-- 云仓主数据没有纳税人识别号字段，销方识别号以该仓首次收验的专票为准，
--   同一仓后续专票的销方识别号须与之一致。
-- 手册未规定物流专票的税率与品目，本脚本不设税率与品目的硬校验，税率按实际登记。
-- 本脚本只新增两张表、一列可空字段，不修改、不删除存量数据。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_mkt_warehouse_invoice (
    id              BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id       BIGINT        NOT NULL DEFAULT 1,
    warehouse_id    BIGINT        NOT NULL COMMENT '开票云仓ID',
    settle_month    VARCHAR(7)    NOT NULL COMMENT '专票对应的结算月 YYYY-MM',
    invoice_code    VARCHAR(32)   NOT NULL DEFAULT '' COMMENT '发票代码；全电发票为空串',
    invoice_no      VARCHAR(32)   NOT NULL COMMENT '发票号码',
    seller_tax_no   VARCHAR(32)   NOT NULL COMMENT '销方纳税人识别号',
    amount          DECIMAL(18,2) NOT NULL COMMENT '价税合计金额',
    vat_rate_pct    INT           NOT NULL COMMENT '征收率，按票面登记',
    invoice_date    DATE          NOT NULL,
    invoice_file    VARCHAR(512)  NOT NULL COMMENT '发票影像文件',
    status          VARCHAR(16)   NOT NULL DEFAULT 'VERIFIED' COMMENT 'VERIFIED(已收验)/VOID(已作废，须填原因)',
    void_reason     VARCHAR(255)  NULL,
    registered_by   VARCHAR(64)   NOT NULL,
    registered_at   DATETIME(3)  NOT NULL,
    voided_by       VARCHAR(64)   NULL,
    voided_at       DATETIME(3)   NULL,
    UNIQUE KEY uk_warehouse_invoice_no (tenant_id, invoice_code, invoice_no),
    KEY idx_warehouse_invoice_wh (warehouse_id, settle_month, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='云仓物流专票收验登记';

CREATE TABLE IF NOT EXISTS crm_mkt_warehouse_payment (
    id                BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL DEFAULT 1,
    warehouse_id      BIGINT        NOT NULL,
    settle_month      VARCHAR(7)    NOT NULL COMMENT '付款归属的结算月 YYYY-MM',
    seller_tax_no     VARCHAR(32)   NOT NULL DEFAULT '' COMMENT '本次凭以付款的专票销方识别号',
    source_count      INT           NOT NULL DEFAULT 0 COMMENT '并入的台账流水笔数',
    gross_amount      DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '并入的正向流水合计',
    reversal_amount   DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '并入的负向冲红合计（正数表示抵扣额）',
    claim_deduct_amount DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '本次扣除的背靠背理赔合计',
    payable_amount    DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '应付金额 = 净额 - 理赔扣除',
    carry_over        DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '净额不大于 0 时结转下月的金额（负数或 0）',
    status            VARCHAR(32)   NOT NULL COMMENT 'READY_TO_TRANSFER(待付款)/PAID(已付款)/PAUSED_NEGATIVE_CARRYOVER(余额为负暂停)',
    source_ids_json   TEXT          NULL COMMENT '并入的台账流水ID；暂停时为空',
    claim_ids_json    TEXT          NULL COMMENT '本次扣除的理赔工单ID',
    prepared_by       VARCHAR(64)   NOT NULL,
    prepared_at       DATETIME(3)   NOT NULL,
    transfer_voucher VARCHAR(128)  NULL COMMENT '银行付款凭证号',
    transfer_file     VARCHAR(512)  NULL,
    paid_by           VARCHAR(64)   NULL,
    paid_at           DATETIME(3)   NULL,
    UNIQUE KEY uk_warehouse_payment (warehouse_id, settle_month),
    KEY idx_warehouse_payment_status (tenant_id, status, settle_month)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='云仓差额履约款付款登记与背靠背理赔扣除';

ALTER TABLE crm_warehouse_claim_order
    ADD COLUMN performance_payment_id BIGINT NULL COMMENT '由 V3 差额履约款扣除的付款记录ID(crm_mkt_warehouse_payment.id)';
