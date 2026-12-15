-- V195 园区增值项目补充对应合同字段，并将菜单重命名为「园区增值看板」
ALTER TABLE vas_project
    ADD COLUMN contract_no     VARCHAR(64)   NULL COMMENT '合同编号' AFTER partner_name,
    ADD COLUMN contract_start  DATE          NULL COMMENT '合同开始日期' AFTER contract_no,
    ADD COLUMN contract_end    DATE          NULL COMMENT '合同结束日期' AFTER contract_start,
    ADD COLUMN contract_amount DECIMAL(14,2) NULL COMMENT '合同金额(元)' AFTER contract_end,
    ADD COLUMN billing_terms   VARCHAR(255)  NULL COMMENT '收费标准/分成约定（如月租5000元、流水30%分成）' AFTER contract_amount,
    ADD COLUMN contact_name    VARCHAR(64)   NULL COMMENT '联系人' AFTER billing_terms,
    ADD COLUMN contact_phone   VARCHAR(32)   NULL COMMENT '联系电话' AFTER contact_name;

UPDATE sys_menu
SET name = '园区增值看板', parent_id = 0, sort = 85
WHERE path = '/ops/value-added' AND deleted = 0;
