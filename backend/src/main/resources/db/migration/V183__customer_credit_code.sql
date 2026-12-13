-- Existing customer and public-sea records keep their current identities.
ALTER TABLE crm_customer
    ADD COLUMN credit_code VARCHAR(18) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '统一社会信用代码',
    ADD COLUMN active_credit_code VARCHAR(18) CHARACTER SET ascii COLLATE ascii_bin
        GENERATED ALWAYS AS (CASE WHEN deleted = 0 THEN credit_code ELSE NULL END) STORED,
    ADD UNIQUE KEY uk_customer_tenant_active_credit (tenant_id, active_credit_code);
