-- =====================================================================
-- V155 100%平台主签总控、一单全国多仓智能分仓组网、背靠背理赔与双池穿透冲红台账
-- 设计约束：纯新增独立扩展表，零 ALTER 存量表，统一 utf8mb4_general_ci，金额 DECIMAL 明示元单位。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_contract_v3_ext (
    contract_id            BIGINT        NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_service_contract.id',
    tenant_id              BIGINT        NOT NULL DEFAULT 1,
    settle_channel         VARCHAR(32)   NOT NULL DEFAULT 'SETTLE_PARK' COMMENT 'SETTLE_PARK(平台统收统结)/SETTLE_TRUST_WH(过渡期三方授权代收)',
    customer_deposit       DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '货主交平台公户共享履约押金(人民币元)',
    std_order_factor       DECIMAL(6,2)  NOT NULL DEFAULT 1.00 COMMENT '大件重货仓标单折算系数(1.00~5.00)',
    lead_source_type       VARCHAR(32)   NOT NULL DEFAULT 'SELF' COMMENT 'SELF(自拓100%)/PUBLIC_SEA_AD(外部公海池一50%)/SYSTEM_LEAD(直营20%)/GROUND_PUSH(直营地推40%)',
    chain_topology         VARCHAR(32)   NOT NULL DEFAULT 'P4_P1' COMMENT '8种项目协同形态编码或直营场景编码',
    internal_owner_id      BIGINT        NULL COMMENT '内部归口管家M/D ID(外部合同100%必绑)',
    mentor_p4_id           BIGINT        NULL COMMENT '新立P4直属单层原孵化P4 ID(限1层享8%)',
    plan_change_count_year INT           NOT NULL DEFAULT 0 COMMENT '本自然年负责P4已提交修改工分方案次数(上限2次)',
    cooldown_until         DATETIME(3)   NULL COMMENT '退仓终止后90天归属延续冷却截止时间',
    updated_at             DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='平台主签双结算通道、大件折算与归口扩展表';

CREATE TABLE IF NOT EXISTS crm_contract_sub_warehouse (
    id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    contract_id        BIGINT        NOT NULL COMMENT '所属平台总控主合同ID(增开新分仓免重签主合同)',
    warehouse_id       BIGINT        NOT NULL COMMENT '启用的全国区域作业云仓ID',
    p0_promoter_id     BIGINT        NOT NULL COMMENT '本分仓绑定驻仓客户经理P0 ID(无子员工仓主兼任)',
    std_price_snapshot DECIMAL(18,4) NOT NULL COMMENT '启用锁死的本仓标准价快照 P_std_i(元/单,防旺季涨价吞溢价)',
    deal_price         DECIMAL(18,4) NOT NULL COMMENT '本分仓核定主签成交价 P_deal_i(元/单)',
    wh_cost_floor      DECIMAL(18,4) NOT NULL DEFAULT 0.0000 COMMENT '本仓备案结算底价(元/单,派仓硬校验防负毛利)',
    low_price_approved TINYINT       NOT NULL DEFAULT 1 COMMENT '折价(<标准价)时云仓负责人审批状态: 0待批 1已批准',
    sub_status         VARCHAR(32)   NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE(履约中)/SWITCHING_15D(15天换仓过渡中)/SWITCHED_OUT(已迁出)',
    switch_mode        VARCHAR(32)   NULL COMMENT 'NORMAL_15D(常规提前15天通知)/BREACH_IMMEDIATE(极端违约0等待强切)',
    switched_from_wh   BIGINT        NULL COMMENT '换仓前原旧云仓ID(原前端业务归属100%保留不变)',
    effective_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_contract_wh_active (contract_id, warehouse_id),
    KEY idx_sub_wh_status (tenant_id, warehouse_id, sub_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='1份主合同·全国多仓智能分仓组网与15天换仓记录表';

CREATE TABLE IF NOT EXISTS crm_warehouse_claim (
    id               BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL DEFAULT 1,
    claim_no         VARCHAR(64)   NOT NULL COMMENT '背靠背理赔单号',
    contract_id      BIGINT        NOT NULL COMMENT '主合同ID',
    warehouse_id     BIGINT        NOT NULL COMMENT '实际责任云仓ID(100%背靠背穿透承担)',
    claim_type       VARCHAR(32)   NOT NULL COMMENT 'DAMAGE(破损)/LOST(盘亏丢件)/WRONG_SHIP(错漏发)/OVERTIME_FINE(超时平台罚单)',
    claim_amount     DECIMAL(18,2) NOT NULL COMMENT '核定理赔金额(人民币元,绝不扣减平台费与前端业务绩效)',
    deduct_source    VARCHAR(32)   NOT NULL DEFAULT 'SETTLE_DEDUCT' COMMENT 'SETTLE_DEDUCT(扣应付云仓差额款)/DEPOSIT_DEDUCT(硬扣云仓履约保证金)',
    claim_status     VARCHAR(32)   NOT NULL DEFAULT 'DEDUCTED' COMMENT 'PENDING/DEDUCTED',
    created_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_wh_claim_no (claim_no),
    KEY idx_wh_claim_month (warehouse_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='货损错漏发超时罚单100%背靠背穿透理赔表';

CREATE TABLE IF NOT EXISTS crm_settlement_dispute (
    id               BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL DEFAULT 1,
    settle_month     VARCHAR(16)   NOT NULL COMMENT '结算月份 YYYY-MM',
    warehouse_id     BIGINT        NOT NULL COMMENT '云仓ID',
    contract_id      BIGINT        NOT NULL COMMENT '存在单量/映射争议的局部合同ID',
    disputed_orders  INT           NOT NULL DEFAULT 0 COMMENT '争议差异标单数',
    disputed_amount  DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '拆出单独挂起的争议金额(人民币元,无争议主单照常进15号结算)',
    dispute_reason   VARCHAR(500)  NOT NULL COMMENT '争议原因说明',
    dispute_status   VARCHAR(32)   NOT NULL DEFAULT 'HOLD_DISPUTE' COMMENT 'HOLD_DISPUTE(挂起核查中)/RESOLVED_NEXT_MONTH(已核清并入次月)',
    created_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_dispute_month (tenant_id, settle_month, dispute_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='8号锁单局部争议拆单挂起表(不卡全仓主单发放)';

CREATE TABLE IF NOT EXISTS crm_commission_v3_ledger (
    id               BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id        BIGINT        NOT NULL DEFAULT 1,
    biz_date         DATE          NOT NULL COMMENT '出库业务日期',
    settle_month     VARCHAR(16)   NOT NULL COMMENT '所属结算月 YYYY-MM',
    contract_id      BIGINT        NOT NULL COMMENT '主合同ID',
    warehouse_id     BIGINT        NOT NULL COMMENT '作业分仓ID',
    payee_role       VARCHAR(32)   NOT NULL COMMENT 'WAREHOUSE/PLATFORM_NET/INTERNAL_BUTLER/MENTOR_P4/P0/EXT_TEAM/INT_D/INT_M',
    payee_id         BIGINT        NOT NULL DEFAULT 0 COMMENT '收款主体ID(0代表总控平台净留池)',
    pool_type        VARCHAR(32)   NOT NULL COMMENT 'BASE_POOL1(基础池)/BONUS_POOL2(超额议价池)/REVERSAL_OFFSET(跨月负向冲红)',
    amount           DECIMAL(18,2) NOT NULL COMMENT '分账金额(人民币元,负向冲红时为负数)',
    hold_status      VARCHAR(32)   NOT NULL DEFAULT 'HOLD_UNPAID' COMMENT 'HOLD_UNPAID(货主未回款挂起)/CUSTOMER_PAID(实收已解冻)/PAID_OUT(已发放)/REVERSAL(负向冲红)',
    reversal_of_id   BIGINT        NULL COMMENT '跨月撤单退费时关联的原历史流水ID(原月快照严禁篡改)',
    calc_trace_json  JSON          NULL COMMENT 'L3计算公式与实参留痕',
    created_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_v3_ledger_month (tenant_id, settle_month, hold_status, payee_role),
    KEY idx_v3_ledger_reversal (reversal_of_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='V3双轨双池日结、实收穿透解冻与跨月负向冲红总台账';
