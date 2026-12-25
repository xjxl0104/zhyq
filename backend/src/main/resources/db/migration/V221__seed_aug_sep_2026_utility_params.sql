-- V221 根据8月、9月缴费通知单及水电垃圾分摊汇总表，完善 2026-08、2026-09「水电及垃圾费」参数与读数（幂等）
-- 1. 2026-08：电费(南网153040度、单价1.0524、公摊24442度)、水费(总表24032->25044=1012m³、单价5.51、自动公摊449.5m³)、生活垃圾2402.78元、工业垃圾1854.00元；全部已入住
-- 2. 2026-09：电费(南网143360度、单价1.0697、公摊25068.8度)、水费(总表25044->25656=612m³、单价5.51、自动公摊81m³)、生活垃圾2402.78元、工业垃圾0.00元；
--             修正9月1层A区(19m³)与1层B区(32m³)换表归零后的水表上期读数为0，使租户总用水=531m³、公摊=81m³与通知单完全一致

-- =========================================================
-- 1. 2026-08 账期参数（水、电、垃圾）
-- =========================================================
UPDATE eng_fee_period
SET electric_grid_usage       = 153040.00,
    electric_grid_price       = 1.0524,
    electric_solar_usage      = 0.00,
    electric_solar_price      = 1.0524,
    electric_price            = 1.0524,
    electric_public_manual    = 24442.00,
    water_main_prev_reading   = 24032.00,
    water_main_curr_reading   = 25044.00,
    water_total_usage         = 1012.00,
    water_price               = 5.5100,
    water_public_manual       = NULL,
    domestic_garbage_amount   = 2402.78,
    domestic_garbage_note     = '6桶*单价13.35元/桶',
    industrial_garbage_amount = 1854.00,
    industrial_garbage_note   = '1车/月',
    update_by                 = 'system',
    update_time               = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci
  AND deleted = 0;

-- 2026-08 全部已入住并按8月单价重算 fee
UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0
SET r.occupied    = 1,
    r.fee         = ROUND(COALESCE(r.usage_amount, 0) * IF(m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci, 5.5100, 1.0524), 2),
    r.update_by   = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci;

-- =========================================================
-- 2. 2026-09 账期参数（水、电、垃圾）
-- =========================================================
UPDATE eng_fee_period
SET electric_grid_usage       = 143360.00,
    electric_grid_price       = 1.0697,
    electric_solar_usage      = 0.00,
    electric_solar_price      = 1.0697,
    electric_price            = 1.0697,
    electric_public_manual    = 25068.80,
    water_main_prev_reading   = 25044.00,
    water_main_curr_reading   = 25656.00,
    water_total_usage         = 612.00,
    water_price               = 5.5100,
    water_public_manual       = NULL,
    domestic_garbage_amount   = 2402.78,
    domestic_garbage_note     = '6桶*单价13.35元/桶',
    industrial_garbage_amount = 0.00,
    industrial_garbage_note   = '',
    update_by                 = 'system',
    update_time               = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-09' COLLATE utf8mb4_unicode_ci
  AND deleted = 0;

-- 2026-09 1层A区(19m³)与1层B区(32m³)换表归零，上期按0起算以对齐通知单水量(总计531m³、公摊81m³)
UPDATE eng_reading r
JOIN eng_meter m
  ON r.meter_id = m.id
 AND m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci
SET r.prev_reading = 0.00,
    r.usage_amount = ROUND(COALESCE(r.curr_reading, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2),
    r.occupied     = 1,
    r.fee          = ROUND(COALESCE(r.curr_reading, 0) * COALESCE(NULLIF(m.ratio, 0), 1) * 5.5100, 2),
    r.update_by    = 'system',
    r.update_time  = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-09' COLLATE utf8mb4_unicode_ci
  AND m.area COLLATE utf8mb4_unicode_ci IN ('1层A区', '1层B区');

-- 2026-09 全部已入住并按9月单价重算 fee
UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0
SET r.occupied    = 1,
    r.fee         = ROUND(COALESCE(r.usage_amount, 0) * IF(m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci, 5.5100, 1.0697), 2),
    r.update_by   = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-09' COLLATE utf8mb4_unicode_ci;
