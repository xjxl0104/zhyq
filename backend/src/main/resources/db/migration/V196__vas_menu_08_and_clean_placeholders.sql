-- V196 调整「园区增值看板」为第 08 位大模块，并清理预置的占位合作方与说明文本，确保初始数据全清零
UPDATE sys_menu
SET name = '园区增值看板', parent_id = 0, sort = 75
WHERE path = '/ops/value-added' AND deleted = 0;

UPDATE vas_project
SET partner_name = NULL,
    remark = CASE WHEN op_status = 'VACANT' THEN '空置待招' ELSE NULL END,
    annual_target = 0.00
WHERE deleted = 0
  AND contract_no IS NULL
  AND contract_amount IS NULL;
