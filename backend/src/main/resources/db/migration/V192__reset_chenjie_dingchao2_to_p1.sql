-- V192: 按运营要求将陈洁与丁超2的伙伴职级调回 P1（幂等安全，保留岗位变更审计记录）

INSERT INTO crm_position_history (
    tenant_id, project_id, promoter_id, from_code, to_code, reason, operator, note, create_time
)
SELECT
    COALESCE(p.tenant_id, 1),
    p.project_id,
    p.id,
    p.position_code,
    'P1',
    'manual',
    'system',
    '后台运营指定调回P1（V192）',
    NOW()
FROM crm_promoter p
WHERE p.deleted = 0
  AND p.name IN ('陈洁', '丁超2')
  AND p.position_code <> 'P1';

UPDATE crm_promoter
SET position_code = 'P1',
    position_since = NOW(),
    update_time = NOW()
WHERE deleted = 0
  AND name IN ('陈洁', '丁超2')
  AND position_code <> 'P1';
