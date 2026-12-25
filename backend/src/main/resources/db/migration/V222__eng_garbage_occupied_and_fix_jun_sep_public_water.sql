-- V222 独立「垃圾处理费」入住状态表，解耦垃圾费与水电费的「是否入住」开关，并校准 6~9 月水电/垃圾入住状态（幂等）
-- 根因：此前在「垃圾处理费」页切换「是否入住」会直接改 eng_reading.occupied，连带把对应单元的水电表也置为未入住，
--       导致 6 月(1层A/B、6层B/C、7层A/B/C)及 7 月(5层B/C)等「有水电费但暂不分摊垃圾费」的单元被排除出公摊水费分母，
--       进而使公摊水费偏高（如 6 月中印公摊水费由 38.92m³ 偏高至 58.22m³）。

-- =========================================================
-- 1. 新增垃圾处理费独立入住状态表（按账期 + 区域）
-- =========================================================
CREATE TABLE IF NOT EXISTS eng_garbage_occupied (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    period      VARCHAR(7)  NOT NULL COMMENT '账期 YYYY-MM',
    unit        VARCHAR(64) NOT NULL COMMENT '区域/单元名称',
    occupied    TINYINT     NOT NULL DEFAULT 1 COMMENT '1=已入住参与垃圾费分摊 0=未入住暂不分摊',
    update_by   VARCHAR(32) NULL,
    update_time DATETIME    NULL,
    UNIQUE KEY uk_eng_garbage_occ (period, unit)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='垃圾处理费按账期区域入住状态';

-- =========================================================
-- 2. 校准 2026-06 ~ 2026-09 水电表 eng_reading.occupied 与 fee
--    完全对齐缴费通知单公摊水费口径：
--    - 2026-06：仅 5层A/B/C 未入住，其余 18 区全部入住（水公摊分母 232m³，公摊 645m³，中印 38.92m³）
--    - 2026-07：仅 1层A/B、5层A 未入住，其余 18 区全部入住（水公摊分母 262m³，公摊 259m³，中印 28.67m³）
--    - 2026-08：1~7F 全部入住（水公摊分母 562.5m³，公摊 449.5m³，中印 79.91m³）
--    - 2026-09：1~7F 全部入住（水公摊分母 531m³，公摊 81m³，中印 14.19m³）
-- =========================================================
UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0
SET r.occupied = IF(
        m.area COLLATE utf8mb4_unicode_ci IN ('5层A区', '5层B区', '5层C区'),
        0,
        1
    ),
    r.fee = IF(
        m.area COLLATE utf8mb4_unicode_ci IN ('5层A区', '5层B区', '5层C区'),
        0.00,
        ROUND(COALESCE(r.usage_amount, 0) * IF(m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci, 5.5100, 1.0820), 2)
    ),
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-06' COLLATE utf8mb4_unicode_ci;

UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0
SET r.occupied = IF(
        m.area COLLATE utf8mb4_unicode_ci IN ('1层A区', '1层B区', '5层A区'),
        0,
        1
    ),
    r.fee = IF(
        m.area COLLATE utf8mb4_unicode_ci IN ('1层A区', '1层B区', '5层A区'),
        0.00,
        ROUND(COALESCE(r.usage_amount, 0) * IF(m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci, 5.5100, 1.1020), 2)
    ),
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-07' COLLATE utf8mb4_unicode_ci;

UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0
SET r.occupied = 1,
    r.fee = ROUND(COALESCE(r.usage_amount, 0) * IF(m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci, 5.5100, 1.0524), 2),
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-08' COLLATE utf8mb4_unicode_ci;

UPDATE eng_reading r
JOIN eng_meter m ON r.meter_id = m.id AND m.deleted = 0
SET r.occupied = 1,
    r.fee = ROUND(COALESCE(r.usage_amount, 0) * IF(m.energy_type COLLATE utf8mb4_unicode_ci = '水' COLLATE utf8mb4_unicode_ci, 5.5100, 1.0697), 2),
    r.update_by = 'system',
    r.update_time = NOW()
WHERE r.deleted = 0
  AND r.period COLLATE utf8mb4_unicode_ci = '2026-09' COLLATE utf8mb4_unicode_ci;

-- =========================================================
-- 3. 写入 2026-06、2026-07 垃圾处理费独立「暂不分摊(未入住)」清单
--    - 2026-06：1层A/B、5层A/B/C、6层B/C、7层A/B/C 不分摊垃圾费（分摊总面积 48,700㎡，中印 115.12元）
--    - 2026-07：1层A/B、5层A/B/C 不分摊垃圾费（分摊总面积 71,000㎡，中印生活垃圾 118.45元 + 工业垃圾 42.65元）
--    - 2026-08、2026-09：全部参与分摊（默认 occupied = 1）
-- =========================================================
INSERT INTO eng_garbage_occupied (period, unit, occupied, update_by, update_time) VALUES
('2026-06', '1层A区', 0, 'system', NOW()),
('2026-06', '1层B区', 0, 'system', NOW()),
('2026-06', '5层A区', 0, 'system', NOW()),
('2026-06', '5层B区', 0, 'system', NOW()),
('2026-06', '5层C区', 0, 'system', NOW()),
('2026-06', '6层B区', 0, 'system', NOW()),
('2026-06', '6层C区', 0, 'system', NOW()),
('2026-06', '7层A区', 0, 'system', NOW()),
('2026-06', '7层B区', 0, 'system', NOW()),
('2026-06', '7层C区', 0, 'system', NOW()),
('2026-07', '1层A区', 0, 'system', NOW()),
('2026-07', '1层B区', 0, 'system', NOW()),
('2026-07', '5层A区', 0, 'system', NOW()),
('2026-07', '5层B区', 0, 'system', NOW()),
('2026-07', '5层C区', 0, 'system', NOW())
ON DUPLICATE KEY UPDATE
    occupied    = VALUES(occupied),
    update_by   = VALUES(update_by),
    update_time = VALUES(update_time);
