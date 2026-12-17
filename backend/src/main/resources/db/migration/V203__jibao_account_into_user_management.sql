-- V203 集包账号并入「系统管理 → 用户管理」：去掉「园区生态 → 集包账号」菜单入口。
-- 只改 sys_menu 两行的元数据，不删任何数据，sys_role_menu / sys_user_menu 授权原样保留；可重复执行。
-- 林总（linzong）的 ops:jibao-account:manage 权限行保持 deleted=0、status=1，后端接口权限不变；
-- 他在侧边栏看到「用户管理」由前端 permissionTree 把该权限归到 /system/user 实现，不授予任何 system:user:* 权限。

-- 1) 权限行挂到用户管理菜单下（只改 parent_id），菜单管理与权限树里归到用户管理
SET @user_menu_id = (SELECT id FROM sys_menu WHERE deleted = 0 AND TRIM(LEADING '/' FROM path) = 'system/user' ORDER BY id LIMIT 1);
UPDATE sys_menu
SET parent_id = @user_menu_id, update_by = 'system', update_time = NOW()
WHERE deleted = 0 AND perm = 'ops:jibao-account:manage' AND @user_menu_id IS NOT NULL
  AND NOT (parent_id <=> @user_menu_id);

-- 2) 停用并隐藏原页面菜单行（与 V81 下线部门/岗位菜单同一写法），旧路由由前端重定向到 /system/user?type=jibao
UPDATE sys_menu
SET visible = 0, status = 0, update_by = 'system', update_time = NOW()
WHERE deleted = 0 AND type = 2 AND TRIM(LEADING '/' FROM path) = 'ops/jibao-account'
  AND (perm IS NULL OR perm = '');
