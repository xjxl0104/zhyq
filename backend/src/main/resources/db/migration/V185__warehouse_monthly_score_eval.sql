-- =====================================================================
-- V185 云仓月度服务分评定（对齐 ZHYQ-DEV-MKT-V3.1 第十章 10.1）
--   1) 月评分快照记录评定阶段：MANUAL 手工 / INITIAL 2日初评 / FINAL 8日终评；
--   2) 新增按仓按月的评定依据录入表。揽收及时率、ERP 心跳在线率、断连次数、
--      P0 核价响应率与有效客诉在库内没有自动采集点，须由运营按月录入并附凭证；
--      货损理赔笔数由系统按月自动汇总。缺少依据的仓当月不自动调级。
-- 本脚本只新增列与表，不修改、不删除存量数据。
-- =====================================================================

ALTER TABLE crm_warehouse_monthly_score
    ADD COLUMN eval_stage VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL 手工核定 / INITIAL 2日初评 / FINAL 8日终评';

CREATE TABLE IF NOT EXISTS crm_warehouse_score_input (
    id                  BIGINT         NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id           BIGINT         NOT NULL,
    project_id          BIGINT         NOT NULL,
    warehouse_id        BIGINT         NOT NULL COMMENT '关联 crm_warehouse.id',
    eval_month          VARCHAR(7)     NOT NULL COMMENT '评定所属月份 YYYY-MM',
    timely_24h_rate     DECIMAL(8,4)   NOT NULL COMMENT '24h 内真实揽收及时率(0~1)',
    erp_online_rate    DECIMAL(8,4)   NOT NULL COMMENT 'ERP 签名心跳在线率(0~1)',
    outage_over_6h_cnt INT            NOT NULL DEFAULT 0 COMMENT '当月超 6 小时断连次数',
    p0_reply_2h_rate   DECIMAL(8,4)   NOT NULL COMMENT '驻仓 P0 对脱敏询价 2h 内核价反馈率(0~1)',
    valid_complaint_cnt INT          NOT NULL DEFAULT 0 COMMENT '当月有效服务投诉笔数',
    evidence_url       VARCHAR(500)  NOT NULL COMMENT '评定依据凭证（报表或截图）',
    note               VARCHAR(255)  NULL,
    entered_by         VARCHAR(64)   NOT NULL,
    entered_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_wh_score_input (warehouse_id, eval_month),
    KEY idx_wh_score_input_month (tenant_id, eval_month)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='云仓月度服务分评定依据录入表';
