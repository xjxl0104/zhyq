-- =====================================================================
-- V152 云仓平台标准体系 P0 底座：价卡不可变历史版本与7天备案锁、合同标准快照与红线守卫表、C1~C5标准模板预置
-- 设计约束（严格遵循 schema-migration 防线）：
--   1. 纯新增独立快照/版本扩展表，零 ALTER 存量核心表（crm_customer / crm_service_contract / crm_quote_rate_card）。
--   2. 统一 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci。
--   3. 金额字段统一 DECIMAL(18,4) 明示单位（元/单），枚举 VARCHAR 留足 >=3 倍安全裕量。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_quote_rate_card_version (
    id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    warehouse_id       BIGINT        NOT NULL COMMENT '关联 crm_warehouse.id',
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    project_id         BIGINT        NOT NULL COMMENT '所属园区项目ID',
    version            BIGINT        NOT NULL COMMENT '不可变递增价卡版本号 v1, v2...',
    filing_status      VARCHAR(32)   NOT NULL DEFAULT 'EFFECTIVE' COMMENT 'EFFECTIVE(已生效)/FILING_7D(提前7天备案公示中)/SUPERSEDED(历史归档快照)',
    card_json          JSON          NOT NULL COMMENT 'STD-01 标准价卡完整快照(不含税底价+税点+快递模版+标箱+首续BU增值)',
    deviation_warnings JSON          NULL COMMENT '同园区云仓中位数偏离超±30%预警项明细',
    submitted_by       VARCHAR(64)   NULL COMMENT '提交人标识',
    submitted_role     VARCHAR(32)   NOT NULL DEFAULT 'ADMIN' COMMENT 'ADMIN(园区运营)/WH_OWNER(云仓主账号)',
    submitted_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '版本提交时间',
    effective_at       DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '正式生效时间(存量云仓自主调价为提交+7天)',
    UNIQUE KEY uk_rate_card_ver (warehouse_id, tenant_id, project_id, version),
    KEY idx_rate_card_eff (tenant_id, project_id, warehouse_id, filing_status, effective_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='STD-01 云仓标准价卡不可变版本历史与7天调价备案表';

CREATE TABLE IF NOT EXISTS crm_contract_std_snapshot (
    contract_id           BIGINT        NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_service_contract.id',
    tenant_id             BIGINT        NOT NULL DEFAULT 1,
    project_id            BIGINT        NULL COMMENT '所属园区项目ID',
    customer_id           BIGINT        NOT NULL COMMENT '货主客户ID',
    warehouse_id          BIGINT        NULL COMMENT '初始履约云仓ID',
    rate_card_version     BIGINT        NULL COMMENT '签约锁定的云仓价卡版本号(老合同锁死此快照)',
    rate_card_snapshot    JSON          NULL COMMENT '签约冻结的 STD-01 云仓价卡JSON快照',
    demand_snapshot       JSON          NULL COMMENT '签约冻结的 STD-02 客户需求画像JSON快照',
    quote_snapshot        JSON          NULL COMMENT '签约冻结的 STD-04 对外报价与九项成本精算JSON快照',
    quote_mode            VARCHAR(32)   NOT NULL DEFAULT 'STD_WEIGHT' COMMENT 'STD_WEIGHT(标准通达配重量段)/KA_BUNDLE(KA爆品套组一口价)',
    min_net_margin        DECIMAL(18,4) NULL COMMENT '全表最低单票净毛利(元/单,小于0系统硬阻断禁签)',
    credit_days           INT           NOT NULL DEFAULT 0 COMMENT '约定账期天数(0=标准预付7天,30/60/90=特批月结)',
    credit_fee_rate       DECIMAL(8,4)  NOT NULL DEFAULT 0.0000 COMMENT '强制加计账期资金占用费率(0/0.01/0.02/0.03)',
    redline_flags         JSON          NULL COMMENT '触发的 STD-03 五道非标霸王条款红线编码列表[R1..R5]',
    redline_approved      TINYINT       NOT NULL DEFAULT 0 COMMENT '0无非标或待特批 1已获园区负责人特批并落实对冲条件',
    redline_approver      VARCHAR(64)   NULL COMMENT '非标红线特批人',
    redline_approval_note VARCHAR(500)  NULL COMMENT '非标对冲条件核验说明(如已收2个月保证金/已取云仓背靠背锁价函)',
    created_at            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_contract_std_scope (tenant_id, project_id, customer_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='STD-03/04 服务合同绑定的价卡报价双快照与五道红线守卫表';

-- 幂等回填存量已录入的云仓价卡至历史版本快照表
INSERT INTO crm_quote_rate_card_version (warehouse_id, tenant_id, project_id, version, filing_status, card_json, submitted_by, submitted_role, submitted_at, effective_at)
SELECT r.warehouse_id, r.tenant_id, r.project_id, r.version, 'EFFECTIVE', r.card_json, 'system_backfill', 'ADMIN', r.updated_at, r.updated_at
FROM crm_quote_rate_card r
WHERE NOT EXISTS (
    SELECT 1 FROM crm_quote_rate_card_version v
    WHERE v.warehouse_id = r.warehouse_id AND v.tenant_id = r.tenant_id AND v.project_id = r.project_id AND v.version = r.version
);

-- 幂等预置 C1～C5 平台标准合同模板至 crm_contract_template（name <= 64 字符，variables 为合法 JSON 数组）
INSERT INTO crm_contract_template (name, service_type, tpl_version, body, variables, status, project_id, tenant_id, create_by, create_time, version, deleted)
SELECT t.nm, t.stype, 1, t.bdy, t.vars, 1, NULL, 1, 'system', NOW(), 1, 0
FROM (
    SELECT 'C1-园区云仓仓配一体化服务主合同-V1' AS nm, 3 AS stype,
           '【ZHYQ-TPL-C1-V1.0 · 100%园区主签标准合同】\n甲方（存货委托方）：{{customerName}}（信用代码：{{customerCreditCode}}）\n乙方（园区总控平台）：{{parkEntityName}}\n初始履约云仓：{{warehouseName}}（绑定价卡快照 v{{rateCardVersion}}）\n一、计量口径：执行 STD-00 字典；包裹内商品数 BU 含单品独立套袋/气泡袋/泵头套自动 +1 BU 折算。\n二、计费与结算：绑定 STD-04 报价快照 {{quoteSnapshotId}}；默认预付 7 天单量款（最低 2.00 元/单预充面单，余额转负自动停单锁单）；特批月结 {{creditDays}} 天已含 {{creditFeeRate}}% 账期资金占用费。\n三、计泡与流向：实重与体积泡重（通达兔/8000、顺丰/6000、邮政四五区/5000）取大；黑吉辽蒙青甘宁 7 省超 8% 部分补收 0.50 元/票。\n四、SLA与理赔：16:00前正常单当日发出率≥99%（抖音≥95%）；非易碎完好包装快递丢损单票上限≤500元，玻璃易碎及液体膏体保丢不包损；禁限寄违规罚款100%归甲方。\n五、调度与留置：乙方享提前15天书面通知平滑换仓权；逾期欠费超15日乙方依法对在库货物享有《民法典》商事留置权（完整十六条全文见 docs/standards/contracts/C1）。' AS bdy,
           JSON_ARRAY('contractNo','signDate','customerName','customerCreditCode','parkEntityName','warehouseName','rateCardVersion','quoteSnapshotId','creditDays','creditFeeRate','startDate','endDate') AS vars
    UNION ALL
    SELECT 'C2-加盟云仓合作与背靠背履约主协议-V1', 3,
           '【ZHYQ-TPL-C2-V1.0 · 加盟云仓100%背靠背履约主协议】\n甲方（园区平台）：{{parkEntityName}} ｜ 乙方（加盟履约云仓）：{{warehouseCompanyName}}（{{warehouseName}}）\n一、总控定位：客户合同100%由甲方主签；乙方先通ERP沙箱四关后上线（断连>6h自动暂停新派单）。\n二、价卡铁律：统一按 STD-01 在线表填报不含税结算底价+税点，表外零收费；调价须提前7天备案公示且仅适用新签客户，存量客户永久锁定签约价卡快照。\n三、100%背靠背穿透：当日发≥99.2%（抖音≥95.5%）、错漏≤0.03%；仓内丢损罚单与快递先行赔付100%背靠背直扣应付结算款或履约保证金（{{depositAmount}}元）。\n四、防跳单高压线：严禁向货主暴露底价或私签诱导绕开园区，违约没收全部保证金并按年交易额30%（保底10万元/户）追偿；无条件配合15天常规换仓及违约0等待强切移库（完整十三条全文见 docs/standards/contracts/C2）。',
           JSON_ARRAY('agreementNo','signDate','parkEntityName','warehouseCompanyName','warehouseName','depositAmount','startDate','endDate')
    UNION ALL
    SELECT 'C3-过渡期三方资金监管代收补充协议-V1', 3,
           '【ZHYQ-TPL-C3-V1.0 · SETTLE_TRUST_WH 过渡监管协议】适用于系统预付水池切换前存量小微货主，三方确认账单同源核对，园区平台享有提前7个自然日书面通知一键收回园区统收专户（SETTLE_PARK）的不可撤销权利。',
           JSON_ARRAY('contractNo','customerName','parkEntityName','warehouseName','signDate')
    UNION ALL
    SELECT 'C4-外部招商推广服务合作协议-V1', 2,
           '【ZHYQ-TPL-C4-V1.0 · 商事推广合作协议】甲乙双方为平等商事合作关系（非劳动关系）；报备客户直锁90天；严格按终端货主实收回款到账后解冻计发推广服务费；全端严守合规岗位称谓与宣传红线。',
           JSON_ARRAY('promoterName','positionCode','signDate','parkEntityName')
    UNION ALL
    SELECT 'C5-标准报价确认及换仓调价补充单-V1', 3,
           '【ZHYQ-TPL-C5-V1.0 · 结构化补充单】挂载于原主合同 {{contractNo}} 项下，用于确认特种礼盒组装定额、电商大促/春节临时资源调节费传导或15天换仓承接仓切换日（{{effectiveDate}}）。',
           JSON_ARRAY('contractNo','customerName','effectiveDate','changeSummary')
) t
WHERE NOT EXISTS (
    SELECT 1 FROM crm_contract_template existing WHERE existing.name COLLATE utf8mb4_general_ci = t.nm COLLATE utf8mb4_general_ci AND existing.tpl_version = 1
);
