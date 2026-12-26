-- V228:
-- 1. 升级公文模板「滞纳金通知函」与「物业/租金/水电费用催告函」默认标题，引入【费用类别】占位符，
--    确保生成函件时标题直接明确是租金、物业管理费还是水电及垃圾费（清理旧模板中写死的「物业费」或模糊的「逾期费用」）。
-- 2. 清理按月循环账期（LEASE / UTILITY）的租户定制抬头表 eng_notice_header_profile 中误保存的开具日期偏移
--    （issue_date / issue_month_offset / issue_day），避免历史开单日期跨月投射覆盖后续账期开具当天。
-- 完全幂等，不影响已有业务账单、回执及已确认出账记录。

UPDATE oa_document_template
SET title_template = '关于【XXXX年XX月】【费用类别】逾期计收滞纳金的通知函',
    update_time = NOW()
WHERE deleted = 0
  AND category = 'TENANT_OUT'
  AND name = '滞纳金通知函'
  AND title_template NOT LIKE '%【费用类别】%'
  AND title_template NOT LIKE '%{{费用类别}}%';

UPDATE oa_document_template
SET title_template = '关于限期缴清【XXXX年XX月】【费用类别】的催告函',
    update_time = NOW()
WHERE deleted = 0
  AND category = 'TENANT_OUT'
  AND name = '物业/租金/水电费用催告函'
  AND title_template = '关于限期缴清【XXXX年XX月】租赁及相关费用的催告函';

UPDATE eng_notice_header_profile
SET issue_date = NULL,
    issue_month_offset = NULL,
    issue_day = NULL,
    update_time = NOW()
WHERE deleted = 0
  AND scope_type IN ('LEASE', 'UTILITY')
  AND (issue_date IS NOT NULL OR issue_month_offset IS NOT NULL OR issue_day IS NOT NULL);
