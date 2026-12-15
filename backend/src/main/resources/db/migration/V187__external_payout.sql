-- =====================================================================
-- V187 外部付款（对齐 ZHYQ-DEV-MKT-V3.1 第八章月度日历 16 日与 25~30 日节点、
--      第十三章财务凭证红线第 2、3 条）：
--   16~24 号收验外部企业 6% 专票；25~30 号双轨集中发放：外部企业 6% 专票 0 代扣、
--   外部个人依法代扣劳务个税；银行摘要 YYYY年MM月招商业务绩效报酬；
--   跨月冲红后净余额为负时暂停打款并结转下月。
--   收款主体是企业还是个人，系统没有可自动判定的依据，由财务凭主体证明在后台登记；
--   未登记的主体不进入发放。
-- 本脚本只新增三张表，不修改、不删除存量数据。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_mkt_payee_entity (
    id              BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id       BIGINT        NOT NULL DEFAULT 1,
    promoter_id     BIGINT        NOT NULL COMMENT '收款主体对应的推广人ID',
    entity_type     VARCHAR(16)   NOT NULL COMMENT 'ENTERPRISE(外部企业)/INDIVIDUAL(外部个人)',
    entity_name     VARCHAR(128)  NOT NULL COMMENT '企业名称或个人姓名，须与主体证明一致',
    tax_no          VARCHAR(32)   NULL COMMENT '企业统一社会信用代码；个人主体为空',
    id_no_enc       VARCHAR(255)  NULL COMMENT '个人身份证号 AES-GCM 密文；企业主体为空',
    id_no_masked    VARCHAR(16)   NULL COMMENT '个人身份证号脱敏值，仅供展示',
    proof_file      VARCHAR(512)  NOT NULL COMMENT '主体证明文件：企业营业执照或个人身份证照片',
    registered_by   VARCHAR(64)   NOT NULL COMMENT '登记的财务操作人',
    registered_at   DATETIME(3)  NOT NULL,
    UNIQUE KEY uk_payee_entity_promoter (promoter_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='外部收款主体登记（财务后台登记并上传主体证明）';

CREATE TABLE IF NOT EXISTS crm_mkt_external_invoice (
    id              BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id       BIGINT        NOT NULL DEFAULT 1,
    promoter_id     BIGINT        NOT NULL COMMENT '开票企业对应的推广人ID',
    settle_month    VARCHAR(7)    NOT NULL COMMENT '专票对应的结算月 YYYY-MM',
    invoice_code    VARCHAR(32)   NOT NULL DEFAULT '' COMMENT '发票代码；全电发票为空串',
    invoice_no      VARCHAR(32)   NOT NULL COMMENT '发票号码',
    seller_tax_no   VARCHAR(32)   NOT NULL COMMENT '销方纳税人识别号，须与登记的收款企业一致',
    amount          DECIMAL(18,2) NOT NULL COMMENT '价税合计金额',
    vat_rate_pct    INT           NOT NULL COMMENT '征收率，外部企业须为 6',
    item_name       VARCHAR(64)   NOT NULL COMMENT '货物或应税劳务名称，须为三大法定品目之一',
    invoice_date    DATE          NOT NULL,
    invoice_file    VARCHAR(512)  NOT NULL COMMENT '发票影像文件',
    status          VARCHAR(16)   NOT NULL DEFAULT 'VERIFIED' COMMENT 'VERIFIED(已收验)/VOID(已作废，须填原因)',
    void_reason     VARCHAR(255)  NULL,
    registered_by   VARCHAR(64)   NOT NULL COMMENT '收验登记的财务操作人',
    registered_at   DATETIME(3)  NOT NULL,
    voided_by       VARCHAR(64)   NULL,
    voided_at       DATETIME(3)   NULL,
    UNIQUE KEY uk_external_invoice_no (tenant_id, invoice_code, invoice_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='外部企业 6% 增值税专用发票收验登记';

CREATE TABLE IF NOT EXISTS crm_mkt_external_payout (
    id               BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL DEFAULT 1,
    promoter_id      BIGINT        NOT NULL,
    settle_month     VARCHAR(7)    NOT NULL COMMENT '本次发放归属的结算月 YYYY-MM',
    entity_type      VARCHAR(16)   NOT NULL COMMENT '发放时登记的收款主体类型',
    source_count     INT           NOT NULL DEFAULT 0 COMMENT '本次发放并入的台账流水笔数',
    gross_amount     DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '并入的正向流水合计',
    reversal_amount  DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '并入的负向冲红合计（正数表示抵扣额）',
    withholding_tax  DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '代扣劳务个税；企业主体为 0',
    net_transfer     DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '应实付金额',
    carry_over       DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '净余额为负时结转下月的金额（负数）',
    bank_transfer_memo VARCHAR(64) NOT NULL COMMENT '银行摘要：YYYY年MM月招商业务绩效报酬',
    status           VARCHAR(32)   NOT NULL COMMENT 'READY_TO_TRANSFER(待发放)/PAID(已发放)/PAUSED_NEGATIVE_CARRYOVER(余额为负暂停)',
    source_ids_json  TEXT          NULL COMMENT '本次发放并入的台账流水ID；暂停时不并入，为空',
    prepared_by      VARCHAR(64)   NOT NULL,
    prepared_at      DATETIME(3)   NOT NULL,
    transfer_voucher VARCHAR(128)  NULL COMMENT '银行付款凭证号',
    transfer_file    VARCHAR(512)  NULL COMMENT '银行回单文件',
    paid_by          VARCHAR(64)   NULL,
    paid_at          DATETIME(3)   NULL,
    UNIQUE KEY uk_external_payout (promoter_id, settle_month),
    KEY idx_external_payout_status (tenant_id, status, settle_month)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='外部双轨集中发放登记与余额结转';
