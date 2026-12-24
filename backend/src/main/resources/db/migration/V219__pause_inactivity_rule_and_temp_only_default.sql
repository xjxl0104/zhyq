-- V219: 紧急修复未打卡自动失效规则默认配置：默认暂停自动巡检并将默认适用范围调整为 TEMP_ONLY（仅临时工），
-- 防止历史迁入的正式员工被误判停权；管理员确认临时工名单并核对规则后可随时在页面重新开启。

UPDATE iot_access_inactivity_rule
SET enabled = 0,
    apply_scope = 'TEMP_ONLY',
    last_scan_summary = CONCAT(COALESCE(last_scan_summary, ''), '（系统已安全暂停自动巡检并切为仅临时工模式，请核对后重新开启）')
WHERE id = 1;
