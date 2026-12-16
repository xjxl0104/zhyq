-- V200 园区生态 · 集包账号：让指定人员（林总 linzong）新建/编辑“仅集包管理”类账号（如楚微）。
-- 只新增菜单与授权，不改动已有数据；可重复执行。

-- 1) 页面菜单，与集包管理同一父级
INSERT INTO sys_menu (parent_id, name, type, path, component, icon, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT COALESCE((SELECT parent_id FROM sys_menu WHERE path = '/ops/jibao' AND deleted = 0 ORDER BY id LIMIT 1), 0),
       '集包账号', 2, '/ops/jibao-account', 'ops/JibaoAccount', 'UserFilled', 12, 1, 1, 1, 'system', NOW(), 1, 0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/ops/jibao-account' AND deleted = 0);

-- 2) 操作权限：新建/编辑集包账号
INSERT INTO sys_menu (parent_id, name, type, path, component, perm, icon, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT (SELECT id FROM sys_menu WHERE path = '/ops/jibao-account' AND deleted = 0 ORDER BY id LIMIT 1),
       '集包账号-新建编辑', 3, NULL, NULL, 'ops:jibao-account:manage', NULL, 1, 1, 1, 1, 'system', NOW(), 1, 0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perm = 'ops:jibao-account:manage' AND deleted = 0);

-- 3) 超级管理员角色默认拥有
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.deleted = 0 AND (m.path = '/ops/jibao-account' OR m.perm = 'ops:jibao-account:manage')
WHERE r.deleted = 0 AND r.code = 'admin'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = m.id);

-- 4) 林总（linzong）直接授权
INSERT INTO sys_user_menu (user_id, menu_id)
SELECT u.id, m.id
FROM sys_user u
JOIN sys_menu m ON m.deleted = 0 AND (m.path = '/ops/jibao-account' OR m.perm = 'ops:jibao-account:manage')
WHERE u.deleted = 0 AND u.username = 'linzong'
  AND NOT EXISTS (SELECT 1 FROM sys_user_menu x WHERE x.user_id = u.id AND x.menu_id = m.id);
