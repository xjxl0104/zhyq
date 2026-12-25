-- =====================================================================
-- V220: 统一租金与物业管理费免租/优惠同步口径（依据《物流产业园租金及管理费支付台账(正式版)》）
--   1. 广州昌泰：仅更新免租/补助抵扣及每满12个月5折规则为租金与物业费同步
--      （严格保留线上手工维护的 fixed_monthly_rent / lease_area / 单价 / 保证金，绝不改动！）
--   2. 广东云山：原4份合同(2F/3F/6F/7F) 2027~2040 每年12月免租期物业费同步改为 0（同免），
--      首层B区备注去掉“待确认”字样。
--   3. 广州鑫晨：仅当到期日仍为旧误录值 2041-06-30 时，校准为 6 年期 2032-07-31（72个月）。
--   4. 标记草稿态月度账期 inputs_changed_time，绝不改动已确认出账(CONFIRMED)历史冻结快照。
-- =====================================================================

-- 1) 广州昌泰：仅同步 rules_json（不碰 fixed_monthly_rent / lease_area / rent_unit_price / property_unit_price）
UPDATE eng_lease_contract
SET rules_json = '{"periods":[{"from":"2026-06","to":"2026-07","rentFactor":0,"propertyFactor":0,"remark":"免租期"},{"from":"2026-08","to":"2026-10","rentFactor":0,"propertyFactor":0,"remark":"搬迁补助抵扣租金（物业费同免）"}],"everyPaidMonthsHalfRent":{"paidCount":12,"rentFactor":0.5,"propertyFactor":0.5,"remark":"每交租满12个月，本月租金及物业费按5折收取（0.5个月免租）"}}',
    update_time = NOW()
WHERE deleted = 0
  AND tenant_name LIKE '%昌泰供应链%';

-- 2) 广东云山原 4 份合同(2F/3F/6F/7F)：每年12月免租期物业费同免 (propertyFactor: 1 -> 0)
UPDATE eng_lease_contract
SET rules_json = REPLACE(
        REPLACE(
            rules_json,
            '"annualMonthFree":{"fromYear":2027,"toYear":2040,"month":12,"rentFactor":0,"propertyFactor":1',
            '"annualMonthFree":{"fromYear":2027,"toYear":2040,"month":12,"rentFactor":0,"propertyFactor":0'
        ),
        '租金全免，物业费正常收取',
        '租金及物业费同免'
    ),
    update_time = NOW()
WHERE deleted = 0
  AND tenant_name LIKE '%云山供应链%'
  AND rules_json LIKE '%"annualMonthFree"%';

-- 2b) 广东云山首层B区：清理备注中的“待确认”字样（系数本就是 0/0）
UPDATE eng_lease_contract
SET rules_json = REPLACE(
        REPLACE(
            rules_json,
            '免租期内租金、物业费均按0（合同未另设物业免缴期，待确认）',
            '免租期内租金及物业费同免'
        ),
        '每年12月免租（租金全免；物业费暂按同免处理，待确认）',
        '每年12月免租（租金及物业费同免）'
    ),
    update_time = NOW()
WHERE deleted = 0
  AND tenant_name LIKE '%云山供应链%'
  AND (rules_json LIKE '%待确认%');

-- 3) 广州鑫晨：仅当到期日仍为旧误录值 2041-06-30 时，校准为正式版 6 年期 2032-07-31 (72个月)
UPDATE eng_lease_contract
SET end_date = '2032-07-31',
    total_months = 72,
    update_time = NOW()
WHERE deleted = 0
  AND tenant_name LIKE '%鑫晨供应链%'
  AND end_date = '2041-06-30';

UPDATE biz_contract bc
JOIN eng_lease_contract lc ON lc.biz_contract_id = bc.id AND lc.deleted = 0
SET bc.end_date = '2032-07-31',
    bc.update_time = NOW()
WHERE bc.deleted = 0
  AND lc.tenant_name LIKE '%鑫晨供应链%'
  AND bc.end_date = '2041-06-30';

-- 4) 仅通知草稿账期重算（绝不动 CONFIRMED 历史冻结快照）
UPDATE eng_lease_fee_period
SET inputs_changed_time = NOW()
WHERE deleted = 0
  AND status = 'DRAFT';
