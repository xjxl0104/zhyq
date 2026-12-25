-- V224 按 2026年8月 最终版 Excel 缴费通知单精确校准 2026-08 电价(1.0524425)、水表读数与入住/分摊状态（幂等）
-- 1. 电费：南网 153040 度、精确单价 1.0524425 元/度、公摊 24442 度（1~7F 分摊基数 128182.8 度 + 充电桩 148 度 + 8A 267.2 度）
-- 2. 水费：大厦总表 24032 -> 25044 = 1012 m³、单价 5.51 元/m³、21 区租户总用水 562.5 m³、自动公摊 449.5 m³
-- 3. 垃圾费：生活垃圾 2402.78 元、工业垃圾 1854.00 元，1~7F 21 区（91,600 ㎡）全员参与分摊

-- =========================================================
-- 1. 校准 2026-08 账期参数（精确 7 位电价 1.0524425）
-- =========================================================
UPDATE eng_fee_period
SET electric_grid_usage       = 153040.00,
    electric_grid_price       = 1.0524425,
    electric_solar_usage      = 0.00,
    electric_solar_price      = 1.0524425,
    electric_price            = 1.0524425,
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

-- =========================================================
-- 2. 精确核对 2026-08 全部 21 块水表上期/本期读数与用量（合计 562.5 m³）
-- =========================================================
CREATE TEMPORARY TABLE tmp_aug_2026_water (
    area     VARCHAR(64)   NOT NULL,
    prev_val DECIMAL(14,2) NOT NULL,
    curr_val DECIMAL(14,2) NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO tmp_aug_2026_water (area, prev_val, curr_val) VALUES
('1层A区',  23.00,  77.50),
('1层B区',  34.00,  57.00),
('1层C区',  43.00, 143.00),
('2层A区',  63.00, 128.00),
('2层B区',  17.00,  29.00),
('2层C区',  19.00,  30.00),
('3层A区',  99.00, 157.00),
('3层B区',  71.00, 126.00),
('3层C区',  24.00,  38.00),
('4层A区',  28.00,  40.00),
('4层B区',  25.00,  40.00),
('4层C区',  15.00,  26.00),
('5层A区',  17.00,  21.00),
('5层B区',  10.00,  16.00),
('5层C区',  16.00,  24.00),
('6层A区',  24.00,  30.00),
('6层B区',  10.00,  13.00),
('6层C区',  27.00,  85.00),
('7层A区',  25.00,  52.00),
('7层B区',  10.00,  21.00),
('7层C区',   8.00,  17.00);

UPDATE eng_reading r
JOIN eng_meter m
  ON r.meter_id = m.id
 AND m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci
JOIN tmp_aug_2026_water d
  ON m.area COLLATE utf8mb4_unicode_ci = d.area COLLATE utf8mb4_unicode_ci
SET r.prev_reading = d.prev_val,
    r.curr_reading = d.curr_val,
    r.usage_amount = ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2),
    r.occupied     = 1,
    r.fee          = ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1) * 5.5100, 2),
    r.update_by    = 'system',
    r.update_time  = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci;

DROP TEMPORARY TABLE IF EXISTS tmp_aug_2026_water;

-- =========================================================
-- 3. 2026-08 电表全部已入住并按精确电价 1.0524425 重算 fee
-- =========================================================
UPDATE eng_reading r
JOIN eng_meter m
  ON r.meter_id = m.id
 AND m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '电' COLLATE utf8mb4_unicode_ci
SET r.occupied    = 1,
    r.fee         = ROUND(COALESCE(r.usage_amount, 0) * 1.0524425, 2),
    r.update_by   = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci;

-- =========================================================
-- 4. 2026-08 垃圾处理费全员参与分摊（清除任何未入住记录）
-- =========================================================
DELETE FROM eng_garbage_occupied
WHERE period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci;
