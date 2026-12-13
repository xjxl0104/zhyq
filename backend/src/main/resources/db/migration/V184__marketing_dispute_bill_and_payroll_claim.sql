ALTER TABLE crm_settlement_dispute
    ADD COLUMN source_bill_id BIGINT NULL COMMENT '分离争议的原服务费账单',
    ADD UNIQUE KEY uk_v3_dispute_source_bill (source_bill_id, settle_month);

ALTER TABLE crm_commission_v3_ledger
    ADD COLUMN receipt_released_at DATETIME(3) NULL COMMENT '实际解冻时间',
    ADD COLUMN payroll_claim_month VARCHAR(7) NULL COMMENT '已纳入或抵扣的直营并表月',
    ADD COLUMN reversal_ref VARCHAR(80) NULL COMMENT '核准冲红的财务凭证号',
    ADD UNIQUE KEY uk_v3_reversal_reference (reversal_of_id, reversal_ref),
    ADD KEY idx_v3_payroll_claim (payroll_claim_month, hold_status, settle_month, payee_role);

CREATE TABLE crm_commission_v3_refund_review (
    referral_order_id BIGINT NOT NULL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    contract_id BIGINT NOT NULL,
    warehouse_id BIGINT NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    review_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    finance_reference VARCHAR(64) NULL,
    reviewed_at DATETIME(3) NULL,
    replay_checked_at DATETIME(3) NULL,
    received_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_v3_refund_contract (tenant_id, contract_id, warehouse_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='已解冻 V3 出库退款待核账明细';
