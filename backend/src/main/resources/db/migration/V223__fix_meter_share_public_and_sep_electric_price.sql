-- V223 校准 1~7 层租户水电表参与公摊标识(share_public=1)及 2026-09 精确电价(1.0696573)，使 9 月份应收与 Excel 缴费通知单对齐（幂等）
-- 根因：
--   1. 生产库 5层A/B/C 水表的全局字段 eng_meter.share_public 此前被设为 0，导致 5层(昌泰/鑫晨)公摊水费为 0
--      且其 17m³ 用水未从总表 612m³ 中扣除，使公摊水池从 81m³ 膨胀到 98m³，其余各户公摊水费每吨多摊 ¥0.21。
--   2. Excel 9 月电费单价为 7 位小数 1.0696573，此前 DECIMAL(10,4) 截断为 1.0697 导致全园电费多出 ¥6.12。

-- =========================================================
-- 1. 恢复 1~7 层全部 21 个区域租户水电表 share_public = 1
--    （室外充电桩、8层A/B区保持不参与公摊 share_public = 0）
-- =========================================================
UPDATE eng_meter
SET share_public = 1,
    update_by    = 'system',
    update_time  = NOW()
WHERE deleted = 0
  AND status = 1
  AND meter_role COLLATE utf8mb4_unicode_ci = 'TENANT' COLLATE utf8mb4_unicode_ci
  AND area COLLATE utf8mb4_unicode_ci IN (
      '1层A区', '1层B区', '1层C区',
      '2层A区', '2层B区', '2层C区',
      '3层A区', '3层B区', '3层C区',
      '4层A区', '4层B区', '4层C区',
      '5层A区', '5层B区', '5层C区',
      '6层A区', '6层B区', '6层C区',
      '7层A区', '7层B区', '7层C区'
  );

-- =========================================================
-- 2. 扩展电价与通知单单价精度至 DECIMAL(12,7)，保留 Excel 7 位小数单价
-- =========================================================
ALTER TABLE eng_fee_period
    MODIFY COLUMN electric_price       DECIMAL(12,7) NOT NULL DEFAULT 0 COMMENT '电费单价 元/度',
    MODIFY COLUMN electric_grid_price  DECIMAL(12,7) NULL COMMENT '南网电单价(元/度)',
    MODIFY COLUMN electric_solar_price DECIMAL(12,7) NULL COMMENT '光伏电单价(元/度)';

ALTER TABLE eng_fee_notice_item
    MODIFY COLUMN unit_price DECIMAL(12,7) NULL;

-- =========================================================
-- 3. 按 9 月份 Excel 通知单精确单价 1.0696573 更新 2026-09 账期并重算电费读数 fee
-- =========================================================
UPDATE eng_fee_period
SET electric_grid_price  = 1.0696573,
    electric_solar_price = 1.0696573,
    electric_price       = 1.0696573,
    update_by            = 'system',
    update_time          = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-09' COLLATE utf8mb4_unicode_ci
  AND deleted = 0;

UPDATE eng_reading r
JOIN eng_meter m
  ON r.meter_id = m.id
 AND m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '电' COLLATE utf8mb4_unicode_ci
SET r.fee         = ROUND(COALESCE(r.usage_amount, 0) * 1.0696573, 2),
    r.update_by   = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-09' COLLATE utf8mb4_unicode_ci;
