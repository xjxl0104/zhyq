-- =====================================================================
-- V186 云仓自拓自接登记（对齐 ZHYQ-DEV-MKT-V3.1 第八章 3 日节点：
--      云仓自拓自接 is_self_warehouse=1 外部池置 0）
--   仓表与推荐人表之间没有归属关联，系统无法自动判定某个仓是否为
--   合同开发商自有仓。因此由运营凭依据把「自拓自接」登记到具体的
--   合同与分仓绑定上，并保留登记人、时间与依据说明。
--   标记挂在绑定而非仓上：同一个仓服务其他开发商的客户时照常计酬。
-- 本脚本只新增列并取默认值 0，不修改、不删除存量数据。
-- =====================================================================

ALTER TABLE crm_contract_sub_warehouse
    ADD COLUMN is_self_warehouse TINYINT NOT NULL DEFAULT 0 COMMENT '自拓自接：1 该仓为合同开发商自有仓，外部池置 0';

ALTER TABLE crm_contract_sub_warehouse
    ADD COLUMN self_warehouse_reason VARCHAR(255) NULL COMMENT '登记或撤销自拓自接的依据说明';

ALTER TABLE crm_contract_sub_warehouse
    ADD COLUMN self_warehouse_by VARCHAR(64) NULL COMMENT '最近一次登记或撤销的操作人';

ALTER TABLE crm_contract_sub_warehouse
    ADD COLUMN self_warehouse_at DATETIME(3) NULL COMMENT '最近一次登记或撤销的时间';
