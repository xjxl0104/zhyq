-- V220 根据6月、7月缴费通知单及水电垃圾分摊表，完善系统「水电及垃圾费」账期参数、7月水表读数及入住状态（幂等）
-- 1. 2026-06：电费(南网58640度、单价1.0820、公摊0)、水费(总表877m³、单价5.51)、生活垃圾1601.86元、工业垃圾0元；5层A/B/C设为未入住
-- 2. 2026-07：补录全部21块分表+总表7月水表读数并衔接8月上期；电费(南网104200度、单价1.1020、公摊0)、水费(总表24032-23511=521m³、单价5.51)、生活垃圾2402.78元、工业垃圾865.20元；1层A/B与5层A设为未入住
-- 3. 2026-08 / 2026-09（仅草稿账期且当前为0时）：补全生活垃圾与工业垃圾总额

-- =========================================================
-- 1. 2026-06 账期参数（水、电、垃圾）
-- =========================================================
UPDATE eng_fee_period
SET electric_grid_usage       = 58640.00,
    electric_grid_price       = 1.0820,
    electric_solar_usage      = 0.00,
    electric_solar_price      = 1.0820,
    electric_price            = 1.0820,
    electric_public_manual    = 0.00,
    water_main_prev_reading   = 22634.00,
    water_main_curr_reading   = 23511.00,
    water_total_usage         = 877.00,
    water_price               = 5.5100,
    water_public_manual       = NULL,
    domestic_garbage_amount   = 1601.86,
    domestic_garbage_note     = '4桶*单价13.35元/桶',
    industrial_garbage_amount = 0.00,
    update_by                 = 'system',
    update_time               = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-06' COLLATE utf8mb4_unicode_ci
  AND deleted = 0;

-- 2026-06 5层A/B/C区未进场（未入住，仅抄表不计费）
UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0
SET r.occupied    = 0,
    r.fee         = 0.00,
    r.update_by   = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-06' COLLATE utf8mb4_unicode_ci
  AND m.area COLLATE utf8mb4_unicode_ci IN ('5层A区', '5层B区', '5层C区');

-- 2026-06 重算已入住水电表 fee
UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0
SET r.fee = IF(
        COALESCE(r.occupied, 1) = 0,
        0.00,
        ROUND(COALESCE(r.usage_amount, 0) * IF(m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci, 5.5100, 1.0820), 2)
    ),
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-06' COLLATE utf8mb4_unicode_ci;

-- =========================================================
-- 2. 2026-07 账期参数（水、电、垃圾）
-- =========================================================
UPDATE eng_fee_period
SET electric_grid_usage       = 104200.00,
    electric_grid_price       = 1.1020,
    electric_solar_usage      = 0.00,
    electric_solar_price      = 1.1020,
    electric_price            = 1.1020,
    electric_public_manual    = 0.00,
    water_main_prev_reading   = 23511.00,
    water_main_curr_reading   = 24032.00,
    water_total_usage         = 521.00,
    water_price               = 5.5100,
    water_public_manual       = NULL,
    domestic_garbage_amount   = 2402.78,
    domestic_garbage_note     = '6桶*单价13.35元/桶',
    industrial_garbage_amount = 865.20,
    industrial_garbage_note   = '2车/月',
    update_by                 = 'system',
    update_time               = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-07' COLLATE utf8mb4_unicode_ci
  AND deleted = 0;

-- 补录 2026-07 全部水表读数（总表 + 1~7楼 21块分表）
CREATE TEMPORARY TABLE tmp_water_2026_07 (
    area      VARCHAR(64)   NOT NULL,
    prev_val  DECIMAL(14,2) NOT NULL,
    curr_val  DECIMAL(14,2) NOT NULL,
    occupied  TINYINT       NOT NULL DEFAULT 1
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO tmp_water_2026_07 (area, prev_val, curr_val, occupied) VALUES
('大厦总表', 23511.00, 24032.00, 1),
('园区总表',  9631.00, 10020.00, 1),
('1层A区',       9.00,    23.00, 0),
('1层B区',      17.00,    34.00, 0),
('1层C区',      14.00,    43.00, 1),
('2层A区',      33.00,    63.00, 1),
('2层B区',      11.00,    17.00, 1),
('2层C区',      11.00,    19.00, 1),
('3层A区',      53.00,    99.00, 1),
('3层B区',      28.00,    71.00, 1),
('3层C区',      12.00,    24.00, 1),
('4层A区',      21.00,    28.00, 1),
('4层B区',      12.00,    25.00, 1),
('4层C区',       7.00,    15.00, 1),
('5层A区',      12.00,    17.00, 0),
('5层B区',       8.00,    10.00, 1),
('5层C区',       8.00,    16.00, 1),
('6层A区',      18.00,    24.00, 1),
('6层B区',       7.00,    10.00, 1),
('6层C区',       6.00,    27.00, 1),
('7层A区',      13.00,    25.00, 1),
('7层B区',       5.00,    10.00, 1),
('7层C区',       5.00,     8.00, 1);

UPDATE eng_reading r
JOIN eng_meter m
  ON r.meter_id = m.id
 AND m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci
JOIN tmp_water_2026_07 d
  ON m.area COLLATE utf8mb4_unicode_ci = d.area COLLATE utf8mb4_unicode_ci
SET r.prev_reading = d.prev_val,
    r.curr_reading = d.curr_val,
    r.usage_amount = ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2),
    r.occupied     = d.occupied,
    r.fee          = IF(d.occupied = 0, 0.00, ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1) * 5.5100, 2)),
    r.read_source  = '补录',
    r.read_time    = '2026-07-31 23:59:00',
    r.update_by    = 'system',
    r.update_time  = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-07' COLLATE utf8mb4_unicode_ci;

INSERT INTO eng_reading (
    meter_id, period, prev_reading, curr_reading, usage_amount, occupied,
    read_source, read_time, fee, tenant_id, create_by, create_time, version, deleted
)
SELECT
    m.id,
    '2026-07',
    d.prev_val,
    d.curr_val,
    ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2),
    d.occupied,
    '补录',
    '2026-07-31 23:59:00',
    IF(d.occupied = 0, 0.00, ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1) * 5.5100, 2)),
    COALESCE(m.tenant_id, 1),
    'system',
    NOW(),
    1,
    0
FROM tmp_water_2026_07 d
JOIN eng_meter m
  ON m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci
 AND m.area COLLATE utf8mb4_unicode_ci = d.area COLLATE utf8mb4_unicode_ci
WHERE NOT EXISTS (
    SELECT 1 FROM eng_reading r
    WHERE r.meter_id = m.id
      AND r.period COLLATE utf8mb4_unicode_ci = '2026-07' COLLATE utf8mb4_unicode_ci
      AND r.deleted = 0
);

-- 2026-07 电表：1层A/B区与5层A区纳入公摊（未入住），其余已入住按单价 1.1020 重算 fee
UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0 AND m.energy_type COLLATE utf8mb4_unicode_ci = '电' COLLATE utf8mb4_unicode_ci
SET r.occupied = IF(m.area COLLATE utf8mb4_unicode_ci IN ('1层A区', '1层B区', '5层A区'), 0, 1),
    r.fee      = IF(m.area COLLATE utf8mb4_unicode_ci IN ('1层A区', '1层B区', '5层A区'), 0.00, ROUND(COALESCE(r.usage_amount, 0) * 1.1020, 2)),
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-07' COLLATE utf8mb4_unicode_ci;

-- 衔接 2026-08 水表上期读数 = 2026-07 本期读数（仅更新草稿账期，且重算 2026-08 水表用量）
UPDATE eng_reading r8
JOIN eng_meter m
  ON r8.meter_id = m.id
 AND m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci
JOIN tmp_water_2026_07 d
  ON m.area COLLATE utf8mb4_unicode_ci = d.area COLLATE utf8mb4_unicode_ci
SET r8.prev_reading = d.curr_val,
    r8.usage_amount = ROUND(GREATEST(COALESCE(r8.curr_reading, 0) - d.curr_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2),
    r8.update_by    = 'system',
    r8.update_time  = NOW()
WHERE r8.deleted = 0
  AND r8.period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci
  AND EXISTS (
      SELECT 1 FROM eng_fee_period p
      WHERE p.period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci
        AND p.status COLLATE utf8mb4_unicode_ci = 'DRAFT' COLLATE utf8mb4_unicode_ci
        AND p.deleted = 0
  );

DROP TEMPORARY TABLE IF EXISTS tmp_water_2026_07;

-- =========================================================
-- 3. 2026-08 / 2026-09 垃圾处理费总额与 8月水总表上期衔接（仅草稿账期）
-- =========================================================
UPDATE eng_fee_period
SET water_main_prev_reading   = COALESCE(water_main_prev_reading, 24032.00),
    water_total_usage         = COALESCE(water_total_usage, IF(water_main_curr_reading IS NOT NULL, GREATEST(water_main_curr_reading - 24032.00, 0), NULL)),
    domestic_garbage_amount   = IF(COALESCE(domestic_garbage_amount, 0) = 0, 2402.78, domestic_garbage_amount),
    domestic_garbage_note     = COALESCE(NULLIF(domestic_garbage_note, ''), '6桶*单价13.35元/桶'),
    industrial_garbage_amount = IF(COALESCE(industrial_garbage_amount, 0) = 0, 4944.00, industrial_garbage_amount),
    industrial_garbage_note   = COALESCE(NULLIF(industrial_garbage_note, ''), '1车/月'),
    update_by                 = 'system',
    update_time               = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci
  AND status COLLATE utf8mb4_unicode_ci = 'DRAFT' COLLATE utf8mb4_unicode_ci
  AND deleted = 0;

UPDATE eng_fee_period
SET domestic_garbage_amount   = IF(COALESCE(domestic_garbage_amount, 0) = 0, 3203.71, domestic_garbage_amount),
    domestic_garbage_note     = COALESCE(NULLIF(domestic_garbage_note, ''), '8桶*单价13.35元/桶'),
    industrial_garbage_amount = IF(COALESCE(industrial_garbage_amount, 0) = 0, 6180.00, industrial_garbage_amount),
    industrial_garbage_note   = COALESCE(NULLIF(industrial_garbage_note, ''), '1车/月'),
    update_by                 = 'system',
    update_time               = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-09' COLLATE utf8mb4_unicode_ci
  AND status COLLATE utf8mb4_unicode_ci = 'DRAFT' COLLATE utf8mb4_unicode_ci
  AND deleted = 0;
