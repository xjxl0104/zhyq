-- =====================================================================
-- V165: 支持云山云仓授权目录查看与跨名称显式手动绑定（带审计记录）
--       未手动确认的历史名称不一致映射仍保持拦截，避免误绑。
-- =====================================================================

ALTER TABLE crm_yunshan_volume_map
    ADD COLUMN manual_bind_confirmed TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否经管理员显式确认跨名称手动绑定(1=是 0=否)' AFTER parent_warehouse_name,
    ADD COLUMN manual_bind_reason VARCHAR(255) DEFAULT NULL COMMENT '跨名称手动绑定说明(如ERP内为简称/店铺名/关联主体)' AFTER manual_bind_confirmed;
