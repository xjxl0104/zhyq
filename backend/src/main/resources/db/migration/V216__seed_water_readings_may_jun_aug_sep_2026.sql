-- V216 补录 2026年5月、6月、8月、9月 水表抄表读数（1~7楼21块水表 + 大厦总表/园区总表，幂等）
-- 说明：
--   1. 5月：7块有读数水表（上期按 0.00 起算）
--   2. 6月：全部21块水表（有5月读数的沿用5月数作上期，其余上期 0.00）
--   3. 8月：全部21块水表（若库中已有7月读数则沿用7月数作上期，否则沿用6月数作上期）
--   4. 9月：全部21块水表（上期沿用8月读数）
--   5. 同步补全大厦总表（6月23511 / 8月25044 / 9月25656）与园区总表（6月9631 / 8月10730 / 9月11238）
--   6. 不修改 eng_meter.last_reading，不影响 2026-10 及后续已确认账期

-- 补全大厦总表读数到 eng_fee_period（仅当尚未填写总表读数时写入）
UPDATE eng_fee_period
SET water_main_curr_reading = 23511.00,
    update_by = 'system',
    update_time = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-06' COLLATE utf8mb4_unicode_ci
  AND deleted = 0
  AND water_main_curr_reading IS NULL;

UPDATE eng_fee_period
SET water_main_curr_reading = 25044.00,
    update_by = 'system',
    update_time = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci
  AND deleted = 0
  AND water_main_curr_reading IS NULL;

UPDATE eng_fee_period
SET water_main_prev_reading = COALESCE(water_main_prev_reading, 25044.00),
    water_main_curr_reading = 25656.00,
    water_total_usage = COALESCE(water_total_usage, 612.00),
    update_by = 'system',
    update_time = NOW()
WHERE period COLLATE utf8mb4_unicode_ci = '2026-09' COLLATE utf8mb4_unicode_ci
  AND deleted = 0
  AND water_main_curr_reading IS NULL;

CREATE TEMPORARY TABLE tmp_water_readings_2026 (
    area      VARCHAR(64)   NOT NULL,
    period    VARCHAR(7)    NOT NULL,
    prev_val  DECIMAL(14,2) NOT NULL,
    curr_val  DECIMAL(14,2) NOT NULL,
    read_time DATETIME      NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO tmp_water_readings_2026 (area, period, prev_val, curr_val, read_time) VALUES
-- 2026-05 (7块水表)
('2层A区', '2026-05', 0.00, 18.00, '2026-05-31 23:59:00'),
('2层B区', '2026-05', 0.00,  3.00, '2026-05-31 23:59:00'),
('2层C区', '2026-05', 0.00,  2.00, '2026-05-31 23:59:00'),
('3层A区', '2026-05', 0.00, 12.00, '2026-05-31 23:59:00'),
('3层B区', '2026-05', 0.00,  2.00, '2026-05-31 23:59:00'),
('3层C区', '2026-05', 0.00,  4.00, '2026-05-31 23:59:00'),
('6层A区', '2026-05', 0.00,  9.00, '2026-05-31 23:59:00'),

-- 2026-06 (总表 + 21块分表)
('大厦总表', '2026-06',  0.00, 23511.00, '2026-06-30 23:59:00'),
('园区总表', '2026-06',  0.00,  9631.00, '2026-06-30 23:59:00'),
('1层A区',   '2026-06',  0.00,     9.00, '2026-06-30 23:59:00'),
('1层B区',   '2026-06',  0.00,    17.00, '2026-06-30 23:59:00'),
('1层C区',   '2026-06',  0.00,    14.00, '2026-06-30 23:59:00'),
('2层A区',   '2026-06', 18.00,    33.00, '2026-06-30 23:59:00'),
('2层B区',   '2026-06',  3.00,    11.00, '2026-06-30 23:59:00'),
('2层C区',   '2026-06',  2.00,    11.00, '2026-06-30 23:59:00'),
('3层A区',   '2026-06', 12.00,    53.00, '2026-06-30 23:59:00'),
('3层B区',   '2026-06',  2.00,    28.00, '2026-06-30 23:59:00'),
('3层C区',   '2026-06',  4.00,    12.00, '2026-06-30 23:59:00'),
('4层A区',   '2026-06',  0.00,    21.00, '2026-06-30 23:59:00'),
('4层B区',   '2026-06',  0.00,    12.00, '2026-06-30 23:59:00'),
('4层C区',   '2026-06',  0.00,     7.00, '2026-06-30 23:59:00'),
('5层A区',   '2026-06',  0.00,    12.00, '2026-06-30 23:59:00'),
('5层B区',   '2026-06',  0.00,     8.00, '2026-06-30 23:59:00'),
('5层C区',   '2026-06',  0.00,     8.00, '2026-06-30 23:59:00'),
('6层A区',   '2026-06',  9.00,    18.00, '2026-06-30 23:59:00'),
('6层B区',   '2026-06',  0.00,     7.00, '2026-06-30 23:59:00'),
('6层C区',   '2026-06',  0.00,     6.00, '2026-06-30 23:59:00'),
('7层A区',   '2026-06',  0.00,    13.00, '2026-06-30 23:59:00'),
('7层B区',   '2026-06',  0.00,     5.00, '2026-06-30 23:59:00'),
('7层C区',   '2026-06',  0.00,     5.00, '2026-06-30 23:59:00'),

-- 2026-08 (总表 + 21块分表；若库中无7月读数则以6月作上期)
('大厦总表', '2026-08', 23511.00, 25044.00, '2026-08-31 23:59:00'),
('园区总表', '2026-08',  9631.00, 10730.00, '2026-08-31 23:59:00'),
('1层A区',   '2026-08',     9.00,    77.50, '2026-08-31 23:59:00'),
('1层B区',   '2026-08',    17.00,    57.00, '2026-08-31 23:59:00'),
('1层C区',   '2026-08',    14.00,   143.00, '2026-08-31 23:59:00'),
('2层A区',   '2026-08',    33.00,   128.00, '2026-08-31 23:59:00'),
('2层B区',   '2026-08',    11.00,    29.00, '2026-08-31 23:59:00'),
('2层C区',   '2026-08',    11.00,    30.00, '2026-08-31 23:59:00'),
('3层A区',   '2026-08',    53.00,   157.00, '2026-08-31 23:59:00'),
('3层B区',   '2026-08',    28.00,   126.00, '2026-08-31 23:59:00'),
('3层C区',   '2026-08',    12.00,    38.00, '2026-08-31 23:59:00'),
('4层A区',   '2026-08',    21.00,    40.00, '2026-08-31 23:59:00'),
('4层B区',   '2026-08',    12.00,    40.00, '2026-08-31 23:59:00'),
('4层C区',   '2026-08',     7.00,    26.00, '2026-08-31 23:59:00'),
('5层A区',   '2026-08',    12.00,    21.00, '2026-08-31 23:59:00'),
('5层B区',   '2026-08',     8.00,    16.00, '2026-08-31 23:59:00'),
('5层C区',   '2026-08',     8.00,    24.00, '2026-08-31 23:59:00'),
('6层A区',   '2026-08',    18.00,    30.00, '2026-08-31 23:59:00'),
('6层B区',   '2026-08',     7.00,    13.00, '2026-08-31 23:59:00'),
('6层C区',   '2026-08',     6.00,    85.00, '2026-08-31 23:59:00'),
('7层A区',   '2026-08',    13.00,    52.00, '2026-08-31 23:59:00'),
('7层B区',   '2026-08',     5.00,    21.00, '2026-08-31 23:59:00'),
('7层C区',   '2026-08',     5.00,    17.00, '2026-08-31 23:59:00'),

-- 2026-09 (总表 + 21块分表，沿用8月读数作上期)
('大厦总表', '2026-09', 25044.00, 25656.00, '2026-09-30 23:59:00'),
('园区总表', '2026-09', 10730.00, 11238.00, '2026-09-30 23:59:00'),
('1层A区',   '2026-09',    77.50,    19.00, '2026-09-30 23:59:00'),
('1层B区',   '2026-09',    57.00,    32.00, '2026-09-30 23:59:00'),
('1层C区',   '2026-09',   143.00,   236.00, '2026-09-30 23:59:00'),
('2层A区',   '2026-09',   128.00,   211.00, '2026-09-30 23:59:00'),
('2层B区',   '2026-09',    29.00,    43.00, '2026-09-30 23:59:00'),
('2层C区',   '2026-09',    30.00,    45.00, '2026-09-30 23:59:00'),
('3层A区',   '2026-09',   157.00,   202.00, '2026-09-30 23:59:00'),
('3层B区',   '2026-09',   126.00,   168.00, '2026-09-30 23:59:00'),
('3层C区',   '2026-09',    38.00,    47.00, '2026-09-30 23:59:00'),
('4层A区',   '2026-09',    40.00,    51.00, '2026-09-30 23:59:00'),
('4层B区',   '2026-09',    40.00,    51.00, '2026-09-30 23:59:00'),
('4层C区',   '2026-09',    26.00,    33.00, '2026-09-30 23:59:00'),
('5层A区',   '2026-09',    21.00,    29.00, '2026-09-30 23:59:00'),
('5层B区',   '2026-09',    16.00,    20.00, '2026-09-30 23:59:00'),
('5层C区',   '2026-09',    24.00,    29.00, '2026-09-30 23:59:00'),
('6层A区',   '2026-09',    30.00,    36.00, '2026-09-30 23:59:00'),
('6层B区',   '2026-09',    13.00,    15.00, '2026-09-30 23:59:00'),
('6层C区',   '2026-09',    85.00,   170.00, '2026-09-30 23:59:00'),
('7层A区',   '2026-09',    52.00,    79.00, '2026-09-30 23:59:00'),
('7层B区',   '2026-09',    21.00,    26.00, '2026-09-30 23:59:00'),
('7层C区',   '2026-09',    17.00,    25.00, '2026-09-30 23:59:00');

-- 1) 更新已存在水表读数（2026-08 若已有非0上期读数则保留，避免覆盖7月衔接值）
UPDATE eng_reading r
JOIN eng_meter m
  ON r.meter_id = m.id
 AND m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci
JOIN tmp_water_readings_2026 d
  ON r.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci
 AND m.area COLLATE utf8mb4_unicode_ci = d.area COLLATE utf8mb4_unicode_ci
SET r.prev_reading = IF(d.period = '2026-08' AND r.prev_reading IS NOT NULL AND r.prev_reading > 0, r.prev_reading, d.prev_val),
    r.curr_reading = d.curr_val,
    r.usage_amount = ROUND(
        GREATEST(d.curr_val - IF(d.period = '2026-08' AND r.prev_reading IS NOT NULL AND r.prev_reading > 0, r.prev_reading, d.prev_val), 0)
        * COALESCE(NULLIF(m.ratio, 0), 1),
        2
    ),
    r.fee = ROUND(
        ROUND(
            GREATEST(d.curr_val - IF(d.period = '2026-08' AND r.prev_reading IS NOT NULL AND r.prev_reading > 0, r.prev_reading, d.prev_val), 0)
            * COALESCE(NULLIF(m.ratio, 0), 1),
            2
        )
        * COALESCE((SELECT p.water_price FROM eng_fee_period p WHERE p.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci AND p.deleted = 0 LIMIT 1), 0),
        2
    ),
    r.read_source = '补录',
    r.read_time = d.read_time,
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0;

-- 2) 插入不存在水表读数
INSERT INTO eng_reading (
    meter_id, period, prev_reading, curr_reading, usage_amount,
    read_source, read_time, fee, tenant_id, create_by, create_time, version, deleted
)
SELECT
    m.id,
    d.period,
    d.prev_val,
    d.curr_val,
    ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2),
    '补录',
    d.read_time,
    ROUND(
        ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2)
        * COALESCE((SELECT p.water_price FROM eng_fee_period p WHERE p.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci AND p.deleted = 0 LIMIT 1), 0),
        2
    ),
    COALESCE(m.tenant_id, 1),
    'system',
    NOW(),
    1,
    0
FROM tmp_water_readings_2026 d
JOIN eng_meter m
  ON m.deleted = 0
 AND m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci
 AND m.area COLLATE utf8mb4_unicode_ci = d.area COLLATE utf8mb4_unicode_ci
WHERE NOT EXISTS (
    SELECT 1 FROM eng_reading r
    WHERE r.meter_id = m.id
      AND r.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci
      AND r.deleted = 0
);

DROP TEMPORARY TABLE IF EXISTS tmp_water_readings_2026;
