-- V173 集包管理菜单:挂在「园区运营」下(与应用中心同级),默认授权 admin 角色,其他角色由管理员在角色管理里勾选。
INSERT INTO sys_menu (parent_id, name, type, path, component, icon, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT COALESCE((SELECT parent_id FROM sys_menu WHERE path = '/app/center' AND deleted = 0 ORDER BY id LIMIT 1), 0),
       '集包管理', 2, '/ops/jibao', 'ops/Jibao', 'Van', 11, 1, 1, 1, 'system', NOW(), 1, 0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/ops/jibao' AND deleted = 0);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.deleted = 0 AND m.path = '/ops/jibao'
WHERE r.deleted = 0 AND r.code = 'admin'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = m.id);
