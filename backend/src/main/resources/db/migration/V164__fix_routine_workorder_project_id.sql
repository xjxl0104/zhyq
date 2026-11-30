-- =====================================================================
-- V164: 修复巡检异常一键转报修工单缺失 project_id / sla_resolve_min 导致
--       在「物业报修」列表查不到对应工单（如 GD1796056394100）的历史数据问题
-- =====================================================================

-- 1) 回填缺失 project_id 的工单到默认项目（取首个有效项目）
UPDATE pm_work_order w
SET w.project_id = COALESCE(
    (SELECT p.id FROM biz_project p WHERE p.deleted = 0 ORDER BY p.id ASC LIMIT 1),
    1
)
WHERE w.deleted = 0
  AND w.project_id IS NULL;

-- 2) 回填缺失整改时限（默认 7 天 = 10080 分钟）
UPDATE pm_work_order
SET sla_resolve_min = 10080
WHERE deleted = 0
  AND sla_resolve_min IS NULL;

-- 3) 把巡检转单对应的现场水印照片同步复制一份归属到 work_order，确保工单详情可查看现场照片
INSERT INTO sys_file (
    tenant_id, biz_type, biz_id, original_name, store_path, url,
    file_size, content_type, ext, create_by, create_time, update_by, update_time, deleted
)
SELECT
    f.tenant_id,
    'work_order' AS biz_type,
    ti.work_order_id AS biz_id,
    f.original_name,
    f.store_path,
    f.url,
    f.file_size,
    f.content_type,
    f.ext,
    f.create_by,
    NOW(),
    f.update_by,
    NOW(),
    0
FROM pm_routine_task_item ti
JOIN sys_file f
  ON f.biz_type = 'pm_routine_photo'
 AND f.biz_id = ti.id
 AND f.deleted = 0
WHERE ti.deleted = 0
  AND ti.work_order_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sys_file wf
      WHERE wf.biz_type = 'work_order'
        AND wf.biz_id = ti.work_order_id
        AND wf.store_path = f.store_path
        AND wf.deleted = 0
  );

-- 修正新复制 sys_file 的下载 url 为自身 id
UPDATE sys_file
SET url = CONCAT('/api/file/download/', id)
WHERE biz_type = 'work_order'
  AND deleted = 0
  AND (url IS NULL OR url <> CONCAT('/api/file/download/', id));
