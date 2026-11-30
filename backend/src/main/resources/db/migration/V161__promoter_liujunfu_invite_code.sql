-- 用户指令(2026-11-30)：全民营销模块将伙伴“刘俊福”的邀请码改为 999999。
-- 安全守卫与幂等性：
--   1) 仅更新未删除伙伴中名为“刘俊福”的记录（优先正常状态、取 id 最小的一条防重名）；
--   2) 若 999999 已被任意记录占用（含已软删记录，遵循唯一索引 uk_promoter_invite），则不做修改，避免迁移报错；
--   3) 邀请码已为 999999 时为空操作，且不影响已绑定的上下级关系（基于 parent_id / path）与历史客户归属（基于 referrer_id）。
UPDATE crm_promoter
SET invite_code = '999999',
    version     = version + 1,
    update_by   = 'migration-v161',
    update_time = NOW()
WHERE deleted = 0
  AND id = (
      SELECT id FROM (
          SELECT id
          FROM crm_promoter
          WHERE TRIM(name) = '刘俊福' AND deleted = 0
          ORDER BY CASE WHEN status = 1 THEN 0 ELSE 1 END, id ASC
          LIMIT 1
      ) t1
  )
  AND invite_code <> '999999'
  AND NOT EXISTS (
      SELECT 1 FROM (
          SELECT id FROM crm_promoter WHERE invite_code = '999999'
      ) t2
  );
