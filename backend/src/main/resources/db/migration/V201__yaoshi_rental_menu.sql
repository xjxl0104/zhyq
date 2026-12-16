-- V201 园区生态 · 曜石租赁：嵌入 rent.vvaix.com（曜石智能租赁公司系统，worland 仓库，账号独立）。
-- 只新增菜单并授予超级管理员角色，其他人由管理员在用户/角色管理里勾选；可重复执行。
INSERT INTO sys_menu (parent_id, name, type, path, component, icon, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT COALESCE((SELECT parent_id FROM sys_menu WHERE path = '/ops/jibao' AND deleted = 0 ORDER BY id LIMIT 1), 0),
       '曜石租赁', 2, '/ops/yaoshi', 'ops/Yaoshi', 'Key', 14, 1, 1, 1, 'system', NOW(), 1, 0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/ops/yaoshi' AND deleted = 0);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.deleted = 0 AND m.path = '/ops/yaoshi'
WHERE r.deleted = 0 AND r.code = 'admin'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = m.id);
