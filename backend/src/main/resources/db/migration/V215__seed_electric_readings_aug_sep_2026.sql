-- V215 补录 2026年8月、9月 电表抄表读数（1~7楼21块30倍电表 + 室外充电桩1倍 + 8楼A/B区80倍电表，幂等）
-- 说明：
--   1. 8月：21块1~7楼电表沿用7月抄表数作上期；室外充电桩(148.00)与8楼A区(3.34)上期按0.00起算
--   2. 9月：全部24块电表（8楼B区首次抄表5.86上期0.00，其余23块沿用8月抄表数作上期）
--   3. 不修改 eng_meter.last_reading，不影响 2026-10 及后续已确认账期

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
    SELECT '2026-08' AS period, '2026-08-01' AS p_start, '2026-08-31' AS p_end
    UNION ALL SELECT '2026-09', '2026-09-01', '2026-09-30'
) v
WHERE NOT EXISTS (
    SELECT 1 FROM eng_fee_period p
    WHERE p.period COLLATE utf8mb4_unicode_ci = v.period COLLATE utf8mb4_unicode_ci
      AND p.deleted = 0
);

CREATE TEMPORARY TABLE tmp_elec_readings_2026_08_09 (
    short_code VARCHAR(32) NOT NULL,
    period     VARCHAR(7)  NOT NULL,
    prev_val   DECIMAL(14,2) NOT NULL,
    curr_val   DECIMAL(14,2) NOT NULL,
    read_time  DATETIME NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO tmp_elec_readings_2026_08_09 (short_code, period, prev_val, curr_val, read_time) VALUES
-- 2026-08 (1~7楼 21块 + 8-01-01 共22块按编号匹配)
('1-01-01', '2026-08', 216.03,  439.92, '2026-08-31 23:59:00'),
('1-02-01', '2026-08',  67.38,  105.23, '2026-08-31 23:59:00'),
('1-03-01', '2026-08',  94.45,  124.53, '2026-08-31 23:59:00'),
('2-01-01', '2026-08', 533.74, 1172.07, '2026-08-31 23:59:00'),
('2-02-01', '2026-08', 275.57,  671.88, '2026-08-31 23:59:00'),
('2-03-01', '2026-08', 216.02,  543.62, '2026-08-31 23:59:00'),
('3-01-01', '2026-08', 639.29, 1106.06, '2026-08-31 23:59:00'),
('3-02-01', '2026-08', 279.59,  459.12, '2026-08-31 23:59:00'),
('3-03-01', '2026-08', 195.68,  381.70, '2026-08-31 23:59:00'),
('4-01-01', '2026-08', 532.47,  911.81, '2026-08-31 23:59:00'),
('4-02-01', '2026-08', 338.43,  595.22, '2026-08-31 23:59:00'),
('4-03-01', '2026-08', 303.16,  488.01, '2026-08-31 23:59:00'),
('5-01-01', '2026-08',  66.49,   95.32, '2026-08-31 23:59:00'),
('5-02-01', '2026-08',  58.57,  186.22, '2026-08-31 23:59:00'),
('5-03-01', '2026-08',  30.81,   65.14, '2026-08-31 23:59:00'),
('6-01-01', '2026-08', 360.92,  476.43, '2026-08-31 23:59:00'),
('6-02-01', '2026-08',  46.45,   81.31, '2026-08-31 23:59:00'),
('6-03-01', '2026-08', 138.56,  432.91, '2026-08-31 23:59:00'),
('7-01-01', '2026-08',  69.31,  175.99, '2026-08-31 23:59:00'),
('7-02-01', '2026-08',  74.09,  181.28, '2026-08-31 23:59:00'),
('7-03-01', '2026-08',  44.70,  160.70, '2026-08-31 23:59:00'),
('8-01-01', '2026-08',   0.00,    3.34, '2026-08-31 23:59:00'),

-- 2026-09 (1~7楼 21块 + 8-01-01 + 8-02-01 共23块按编号匹配)
('1-01-01', '2026-09',  439.92,  711.42, '2026-09-30 23:59:00'),
('1-02-01', '2026-09',  105.23,  234.05, '2026-09-30 23:59:00'),
('1-03-01', '2026-09',  124.53,  146.16, '2026-09-30 23:59:00'),
('2-01-01', '2026-09', 1172.07, 1640.73, '2026-09-30 23:59:00'),
('2-02-01', '2026-09',  671.88, 1045.68, '2026-09-30 23:59:00'),
('2-03-01', '2026-09',  543.62,  822.64, '2026-09-30 23:59:00'),
('3-01-01', '2026-09', 1106.06, 1503.75, '2026-09-30 23:59:00'),
('3-02-01', '2026-09',  459.12,  582.91, '2026-09-30 23:59:00'),
('3-03-01', '2026-09',  381.70,  539.86, '2026-09-30 23:59:00'),
('4-01-01', '2026-09',  911.81, 1186.69, '2026-09-30 23:59:00'),
('4-02-01', '2026-09',  595.22,  732.80, '2026-09-30 23:59:00'),
('4-03-01', '2026-09',  488.01,  548.70, '2026-09-30 23:59:00'),
('5-01-01', '2026-09',   95.32,  122.95, '2026-09-30 23:59:00'),
('5-02-01', '2026-09',  186.22,  305.61, '2026-09-30 23:59:00'),
('5-03-01', '2026-09',   65.14,   79.65, '2026-09-30 23:59:00'),
('6-01-01', '2026-09',  476.43,  571.55, '2026-09-30 23:59:00'),
('6-02-01', '2026-09',   81.31,  126.91, '2026-09-30 23:59:00'),
('6-03-01', '2026-09',  432.91,  849.29, '2026-09-30 23:59:00'),
('7-01-01', '2026-09',  175.99,  421.61, '2026-09-30 23:59:00'),
('7-02-01', '2026-09',  181.28,  311.52, '2026-09-30 23:59:00'),
('7-03-01', '2026-09',  160.70,  284.15, '2026-09-30 23:59:00'),
('8-01-01', '2026-09',    3.34,    4.91, '2026-09-30 23:59:00'),
('8-02-01', '2026-09',    0.00,    5.86, '2026-09-30 23:59:00');

-- 1) 按电表编号更新已存在记录
UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0 AND m.energy_type COLLATE utf8mb4_unicode_ci = '电' COLLATE utf8mb4_unicode_ci
JOIN tmp_elec_readings_2026_08_09 d
  ON r.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci
 AND (m.code COLLATE utf8mb4_unicode_ci = CONCAT('DB-', d.short_code) COLLATE utf8mb4_unicode_ci
      OR m.code COLLATE utf8mb4_unicode_ci = d.short_code COLLATE utf8mb4_unicode_ci)
SET r.prev_reading = d.prev_val,
    r.curr_reading = d.curr_val,
    r.usage_amount = ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2),
    r.fee = ROUND(
        ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2)
        * COALESCE((SELECT p.electric_price FROM eng_fee_period p WHERE p.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci AND p.deleted = 0 LIMIT 1), 0),
        2
    ),
    r.read_source = '补录',
    r.read_time = d.read_time,
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0;

-- 2) 按电表编号插入不存在记录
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
        * COALESCE((SELECT p.electric_price FROM eng_fee_period p WHERE p.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci AND p.deleted = 0 LIMIT 1), 0),
        2
    ),
    COALESCE(m.tenant_id, 1),
    'system',
    NOW(),
    1,
    0
FROM tmp_elec_readings_2026_08_09 d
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

-- 3) 室外充电桩（1倍，表号7497）：按室外/充电桩/好易点精确匹配单块电表
CREATE TEMPORARY TABLE tmp_outdoor_ev_2026_08_09 (
    period    VARCHAR(7)    NOT NULL,
    prev_val  DECIMAL(14,2) NOT NULL,
    curr_val  DECIMAL(14,2) NOT NULL,
    read_time DATETIME      NOT NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO tmp_outdoor_ev_2026_08_09 (period, prev_val, curr_val, read_time) VALUES
('2026-08',   0.00, 148.00, '2026-08-31 23:59:00'),
('2026-09', 148.00, 420.00, '2026-09-30 23:59:00');

UPDATE eng_reading r
JOIN (
    SELECT id, ratio, tenant_id FROM eng_meter
    WHERE deleted = 0
      AND energy_type COLLATE utf8mb4_unicode_ci = '电' COLLATE utf8mb4_unicode_ci
      AND (area COLLATE utf8mb4_unicode_ci = '室外' COLLATE utf8mb4_unicode_ci
           OR customer_name COLLATE utf8mb4_unicode_ci LIKE '%好易点%' COLLATE utf8mb4_unicode_ci
           OR customer_name COLLATE utf8mb4_unicode_ci LIKE '%充电桩%' COLLATE utf8mb4_unicode_ci
           OR name COLLATE utf8mb4_unicode_ci LIKE '%充电桩%' COLLATE utf8mb4_unicode_ci)
    ORDER BY id ASC LIMIT 1
) m ON r.meter_id = m.id
JOIN tmp_outdoor_ev_2026_08_09 d
  ON r.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci
SET r.prev_reading = d.prev_val,
    r.curr_reading = d.curr_val,
    r.usage_amount = ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2),
    r.fee = ROUND(
        ROUND(GREATEST(d.curr_val - d.prev_val, 0) * COALESCE(NULLIF(m.ratio, 0), 1), 2)
        * COALESCE((SELECT p.electric_price FROM eng_fee_period p WHERE p.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci AND p.deleted = 0 LIMIT 1), 0),
        2
    ),
    r.read_source = '补录',
    r.read_time = d.read_time,
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0;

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
        * COALESCE((SELECT p.electric_price FROM eng_fee_period p WHERE p.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci AND p.deleted = 0 LIMIT 1), 0),
        2
    ),
    COALESCE(m.tenant_id, 1),
    'system',
    NOW(),
    1,
    0
FROM tmp_outdoor_ev_2026_08_09 d
JOIN (
    SELECT id, ratio, tenant_id FROM eng_meter
    WHERE deleted = 0
      AND energy_type COLLATE utf8mb4_unicode_ci = '电' COLLATE utf8mb4_unicode_ci
      AND (area COLLATE utf8mb4_unicode_ci = '室外' COLLATE utf8mb4_unicode_ci
           OR customer_name COLLATE utf8mb4_unicode_ci LIKE '%好易点%' COLLATE utf8mb4_unicode_ci
           OR customer_name COLLATE utf8mb4_unicode_ci LIKE '%充电桩%' COLLATE utf8mb4_unicode_ci
           OR name COLLATE utf8mb4_unicode_ci LIKE '%充电桩%' COLLATE utf8mb4_unicode_ci)
    ORDER BY id ASC LIMIT 1
) m ON 1 = 1
WHERE NOT EXISTS (
    SELECT 1 FROM eng_reading r
    WHERE r.meter_id = m.id
      AND r.period COLLATE utf8mb4_unicode_ci = d.period COLLATE utf8mb4_unicode_ci
      AND r.deleted = 0
);

DROP TEMPORARY TABLE IF EXISTS tmp_outdoor_ev_2026_08_09;
DROP TEMPORARY TABLE IF EXISTS tmp_elec_readings_2026_08_09;
