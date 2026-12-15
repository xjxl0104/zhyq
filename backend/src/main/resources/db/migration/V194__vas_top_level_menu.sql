-- V194 将「园区增值」提升为独立一级大模块（不挂在园区运营下）
UPDATE sys_menu
SET parent_id = 0, sort = 75
WHERE path = '/ops/value-added' AND deleted = 0;
