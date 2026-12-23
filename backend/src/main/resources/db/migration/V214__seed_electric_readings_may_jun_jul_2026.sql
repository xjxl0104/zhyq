-- V214 补录 2026年5月、6月、7月 电表抄表读数（21块30倍动力电表，幂等）
-- 说明：
--   1. 5月：录入了 8 块有读数电表（上期按 0.00 起算，本期为5月抄表数）
--   2. 6月：全部 21 块电表（有5月读数的沿用5月数作上期，其余上期 0.00，本期为6月抄表数；6月本期读数合计 2123.59）
--   3. 7月：全部 21 块电表（上期全部沿用6月抄表数，本期为7月抄表数；7月本期读数合计 4581.71）
--   4. 不修改 eng_meter.last_reading，不影响 2026-08 及后续已确认账期

INSERT INTO eng_fee_period (
    project_id, period, period_start, period_end, status, park_name, notice_prefix,
    electric_grid_usage, electric_solar_usage, electric_price, water_price,
    domestic_garbage_amount, industrial_garbage_amount,
    tenant_id, create_by, create_time, version, deleted
)
SELECT
    NULL, v.period, v.p_start, v.p_end, 'DRAFT', 'DIPARK数智云仓产业园', 'DIPARK',
    0, 0, 0, 0,
    0, 0,
    1, 'system', NOW(), 1, 0
FROM (
    SELECT '2026-05' AS period, '2026-05-01' AS p_start, '2026-05-31' AS p_end
    UNION ALL SELECT '2026-06', '2026-06-01', '2026-06-30'
    UNION ALL SELECT '2026-07', '2026-07-01', '2026-07-31'
) v
WHERE NOT EXISTS (
    SELECT 1 FROM eng_fee_period p
    WHERE p.period COLLATE utf8mb4_unicode_ci = v.period COLLATE utf8mb4_unicode_ci
      AND p.deleted = 0
);

CREATE TEMPORARY TABLE tmp_elec_readings_2026_05_07 (
    short_code VARCHAR(32) NOT NULL,
    period     VARCHAR(7)  NOT NULL,
    prev_val   DECIMAL(14,2) NOT NULL,
    curr_val   DECIMAL(14,2) NOT NULL,
    read_time  DATETIME NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO tmp_elec_readings_2026_05_07 (short_code, period, prev_val, curr_val, read_time) VALUES
-- 2026-05 (8块表)
('1-01-01', '2026-05', 0.00,  50.88, '2026-05-31 23:59:00'),
('2-01-01', '2026-05', 0.00,  50.07, '2026-05-31 23:59:00'),
('2-02-01', '2026-05', 0.00,  65.90, '2026-05-31 23:59:00'),
('2-03-01', '2026-05', 0.00,  18.97, '2026-05-31 23:59:00'),
('3-01-01', '2026-05', 0.00, 117.77, '2026-05-31 23:59:00'),
('3-02-01', '2026-05', 0.00,  22.98, '2026-05-31 23:59:00'),
('3-03-01', '2026-05', 0.00,  17.57, '2026-05-31 23:59:00'),
('6-01-01', '2026-05', 0.00, 138.54, '2026-05-31 23:59:00'),

-- 2026-06 (21块表，合计 2123.59)
('1-01-01', '2026-06',  50.88, 115.57, '2026-06-30 23:59:00'),
('1-02-01', '2026-06',   0.00,  44.43, '2026-06-30 23:59:00'),
('1-03-01', '2026-06',   0.00,  70.90, '2026-06-30 23:59:00'),
('2-01-01', '2026-06',  50.07, 163.11, '2026-06-30 23:59:00'),
('2-02-01', '2026-06',  65.90,  95.97, '2026-06-30 23:59:00'),
('2-03-01', '2026-06',  18.97,  46.49, '2026-06-30 23:59:00'),
('3-01-01', '2026-06', 117.77, 327.03, '2026-06-30 23:59:00'),
('3-02-01', '2026-06',  22.98, 127.61, '2026-06-30 23:59:00'),
('3-03-01', '2026-06',  17.57,  74.29, '2026-06-30 23:59:00'),
('4-01-01', '2026-06',   0.00, 237.86, '2026-06-30 23:59:00'),
('4-02-01', '2026-06',   0.00, 159.19, '2026-06-30 23:59:00'),
('4-03-01', '2026-06',   0.00, 141.55, '2026-06-30 23:59:00'),
('5-01-01', '2026-06',   0.00,  40.49, '2026-06-30 23:59:00'),
('5-02-01', '2026-06',   0.00,  29.85, '2026-06-30 23:59:00'),
('5-03-01', '2026-06',   0.00,  27.90, '2026-06-30 23:59:00'),
('6-01-01', '2026-06', 138.54, 251.37, '2026-06-30 23:59:00'),
('6-02-01', '2026-06',   0.00,  36.85, '2026-06-30 23:59:00'),
('6-03-01', '2026-06',   0.00,  27.71, '2026-06-30 23:59:00'),
('7-01-01', '2026-06',   0.00,  34.17, '2026-06-30 23:59:00'),
('7-02-01', '2026-06',   0.00,  44.91, '2026-06-30 23:59:00'),
('7-03-01', '2026-06',   0.00,  26.34, '2026-06-30 23:59:00'),

-- 2026-07 (21块表，合计 4581.71)
('1-01-01', '2026-07', 115.57, 216.03, '2026-07-31 23:59:00'),
('1-02-01', '2026-07',  44.43,  67.38, '2026-07-31 23:59:00'),
('1-03-01', '2026-07',  70.90,  94.45, '2026-07-31 23:59:00'),
('2-01-01', '2026-07', 163.11, 533.74, '2026-07-31 23:59:00'),
('2-02-01', '2026-07',  95.97, 275.57, '2026-07-31 23:59:00'),
('2-03-01', '2026-07',  46.49, 216.02, '2026-07-31 23:59:00'),
('3-01-01', '2026-07', 327.03, 639.29, '2026-07-31 23:59:00'),
('3-02-01', '2026-07', 127.61, 279.59, '2026-07-31 23:59:00'),
('3-03-01', '2026-07',  74.29, 195.68, '2026-07-31 23:59:00'),
('4-01-01', '2026-07', 237.86, 532.47, '2026-07-31 23:59:00'),
('4-02-01', '2026-07', 159.19, 338.43, '2026-07-31 23:59:00'),
('4-03-01', '2026-07', 141.55, 303.16, '2026-07-31 23:59:00'),
('5-01-01', '2026-07',  40.49,  66.49, '2026-07-31 23:59:00'),
('5-02-01', '2026-07',  29.85,  58.57, '2026-07-31 23:59:00'),
('5-03-01', '2026-07',  27.90,  30.81, '2026-07-31 23:59:00'),
('6-01-01', '2026-07', 251.37, 360.92, '2026-07-31 23:59:00'),
('6-02-01', '2026-07',  36.85,  46.45, '2026-07-31 23:59:00'),
('6-03-01', '2026-07',  27.71, 138.56, '2026-07-31 23:59:00'),
('7-01-01', '2026-07',  34.17,  69.31, '2026-07-31 23:59:00'),
('7-02-01', '2026-07',  44.91,  74.09, '2026-07-31 23:59:00'),
('7-03-01', '2026-07',  26.34,  44.70, '2026-07-31 23:59:00');

-- 1) 已存在同表同月抄表记录时更新
UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0 AND m.energy_type COLLATE utf8mb4_unicode_ci = '电' COLLATE utf8mb4_unicode_ci
JOIN tmp_elec_readings_2026_05_07 d
  ON r.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci
 AND (m.code COLLATE utf8mb4_unicode_ci = CONCAT('DB-', d.short_code) COLLATE utf8mb4_unicode_ci
      OR m.code COLLATE utf8mb4_unicode_ci = d.short_code COLLATE utf8mb4_unicode_ci)
SET r.prev_reading = d.prev_val,
    r.curr_reading = d.curr_val,
    r.usage_amount = ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 30), 2),
    r.fee = ROUND(
        ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 30), 2)
        * COALESCE((SELECT p.electric_price FROM eng_fee_period p WHERE p.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci AND p.deleted = 0 LIMIT 1), 0),
        2
    ),
    r.read_source = '补录',
    r.read_time = d.read_time,
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0;

-- 2) 不存在时插入
INSERT INTO eng_reading (
    meter_id, period, prev_reading, curr_reading, usage_amount,
    read_source, read_time, fee, tenant_id, create_by, create_time, version, deleted
)
SELECT
    m.id,
    d.period,
    d.prev_val,
    d.curr_val,
    ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 30), 2),
    '补录',
    d.read_time,
    ROUND(
        ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 30), 2)
        * COALESCE((SELECT p.electric_price FROM eng_fee_period p WHERE p.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci AND p.deleted = 0 LIMIT 1), 0),
        2
    ),
    COALESCE(m.tenant_id, 1),
    'system',
    NOW(),
    1,
    0
FROM tmp_elec_readings_2026_05_07 d
JOIN eng_meter m
  ON m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '电' COLLATE utf8mb4_unicode_ci
 AND (m.code COLLATE utf8mb4_unicode_ci = CONCAT('DB-', d.short_code) COLLATE utf8mb4_unicode_ci
      OR m.code COLLATE utf8mb4_unicode_ci = d.short_code COLLATE utf8mb4_unicode_ci)
WHERE NOT EXISTS (
    SELECT 1 FROM eng_reading r
    WHERE r.meter_id = m.id
      AND r.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci
      AND r.deleted = 0
);

DROP TEMPORARY TABLE IF EXISTS tmp_elec_readings_2026_05_07;
