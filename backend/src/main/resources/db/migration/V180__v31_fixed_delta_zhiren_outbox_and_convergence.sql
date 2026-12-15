-- =====================================================================
-- V180 全国云仓 V3.1 阶段 0 架构止血与收口增量迁移
-- 对应《ZHYQ-DEV-MKT-V3.1》CHG-01 / CHG-06 / 第十三章 / 第十四章：
--   1) crm_contract_sub_warehouse 新增 fixed_delta (方案A签约锁定单票固定溢价Δ)
--   2) crm_wh_inquiry_showing 新增 p0_real_confirmed (S5实地看仓P0真实性第三方背书)
--   3) crm_warehouse_claim 新增 source_claim_order_id (收敛 V159 重复理赔表至唯一主台账)
--   4) 新增持久化表 crm_zhiren_outbox (替代内存队列，保障集团知人HR可靠重试投递)
-- =====================================================================

ALTER TABLE crm_contract_sub_warehouse
    ADD COLUMN fixed_delta DECIMAL(18,4) NOT NULL DEFAULT 0.0000
        COMMENT 'V3.1方案A签约锁定单票固定溢价Δ(元/单,池二严格按真实出库票数V_raw×fixed_delta核算)'
        AFTER deal_price;

UPDATE crm_contract_sub_warehouse
SET fixed_delta = GREATEST(0.0000, deal_price - std_price_snapshot)
WHERE fixed_delta = 0.0000 AND deal_price > std_price_snapshot;

ALTER TABLE crm_wh_inquiry_showing
    ADD COLUMN p0_real_confirmed TINYINT NOT NULL DEFAULT 0
        COMMENT 'V3.1 S5实地看仓第三方背书: 驻仓P0确认客户真实有需求非凑数(0未确认 1已确认)'
        AFTER p0_scanned_at;

ALTER TABLE crm_warehouse_claim
    ADD COLUMN source_claim_order_id BIGINT NULL
        COMMENT '收敛关联V159上游理赔工单ID(crm_warehouse_claim_order.id)'
        AFTER claim_no;

CREATE TABLE IF NOT EXISTS crm_zhiren_outbox (
    id              BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id       BIGINT        NOT NULL DEFAULT 1,
    message_id      VARCHAR(64)   NOT NULL COMMENT '幂等消息流水号',
    bill_type       VARCHAR(32)   NOT NULL COMMENT 'action-bill / commission-bill / grade-change',
    endpoint        VARCHAR(128)  NOT NULL COMMENT '目标知人网关相对路径',
    payload_json    JSON          NOT NULL COMMENT '原始推送JSON报文',
    hmac_signature  VARCHAR(128)  NOT NULL COMMENT 'HMAC-SHA256 签名摘要',
    retry_count     INT           NOT NULL DEFAULT 0 COMMENT '已重试次数',
    sync_status     VARCHAR(32)   NOT NULL DEFAULT 'QUEUED_RETRY' COMMENT 'QUEUED_RETRY / DELIVERED_ACK / DEAD_LETTER',
    last_error      VARCHAR(500)  NULL COMMENT '最近一次投递失败原因',
    created_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_zhiren_outbox_msg (message_id),
    KEY idx_zhiren_outbox_status (tenant_id, sync_status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='V3.1 集团知人HR可靠重试Outbox持久化队列表';
