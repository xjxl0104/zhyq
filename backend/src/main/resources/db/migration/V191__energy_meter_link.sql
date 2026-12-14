-- 表计用量关联规则：支持共用表按比例分摊（SPLIT）与父表扣减子表（DEDUCT）
-- 用于解决一楼云帕、云山、中印物流三家共用两个水表的月度用量自动核算，同时保持其他表计、历史已出账月份与系统其他逻辑不变。

CREATE TABLE IF NOT EXISTS eng_meter_link (
    id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    source_meter_id BIGINT       NOT NULL COMMENT '来源表计ID（提供原始读数差值的表）',
    target_meter_id BIGINT       NOT NULL COMMENT '目标表计ID（接收分摊或扣减调整的表）',
    link_type       VARCHAR(16)  NOT NULL COMMENT 'SPLIT=按比例分摊(源表留1-ratio,目标表加ratio) / DEDUCT=扣减(目标表减去源表用量*ratio)',
    ratio           DECIMAL(8,4) NOT NULL DEFAULT 1.0000 COMMENT '比例（0~1，如 0.5000=50%，1.0000=100%）',
    effective_from  VARCHAR(7)   NULL     COMMENT '生效起始账期 yyyy-MM（为空表示所有未冻结草稿账期生效）',
    remark          VARCHAR(255) NULL     COMMENT '规则说明',
    status          TINYINT      NOT NULL DEFAULT 1 COMMENT '1=启用 0=停用',
    tenant_id       BIGINT       NOT NULL DEFAULT 1,
    create_by       VARCHAR(64)  NULL,
    create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)  NULL,
    update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version         INT          NOT NULL DEFAULT 0,
    deleted         TINYINT      NOT NULL DEFAULT 0,
    INDEX idx_eng_meter_link_source (source_meter_id),
    INDEX idx_eng_meter_link_target (target_meter_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='表计用量关联规则（共用表分摊/子表扣减）';

-- 默认初始化一楼三家水表关联规则（2026-11 起生效，仅匹配 1 楼水表，不关联 2 楼及以上水表，幂等安全）
-- 规则 1：一楼A区云帕水表（与一楼B区云山共用表）原始用量按 50% 分摊给一楼B区云山水表（云帕留 50%，云山加 50%）
INSERT INTO eng_meter_link (source_meter_id, target_meter_id, link_type, ratio, effective_from, remark, status)
SELECT src.id, tgt.id, 'SPLIT', 0.5000, '2026-11', '一楼A区云帕与一楼B区云山共用表，各占50%', 1
FROM (
    SELECT id FROM eng_meter
    WHERE deleted = 0 AND status = 1 AND energy_type = '水' AND meter_role = 'TENANT'
      AND (area LIKE '1层%' OR area LIKE '1楼%' OR area LIKE '一层%' OR area LIKE '一楼%')
      AND COALESCE(customer_name, name, '') LIKE '%云帕%'
    ORDER BY CASE WHEN area LIKE '%A%' OR area LIKE '%a%' THEN 0 ELSE 1 END, id ASC LIMIT 1
) src
JOIN (
    SELECT id FROM eng_meter
    WHERE deleted = 0 AND status = 1 AND energy_type = '水' AND meter_role = 'TENANT'
      AND (area LIKE '1层%' OR area LIKE '1楼%' OR area LIKE '一层%' OR area LIKE '一楼%')
      AND COALESCE(customer_name, name, '') LIKE '%云山%'
    ORDER BY CASE WHEN area LIKE '%B%' OR area LIKE '%b%' THEN 0 ELSE 1 END, id ASC LIMIT 1
) tgt ON src.id <> tgt.id
WHERE NOT EXISTS (
    SELECT 1 FROM eng_meter_link l
    WHERE l.deleted = 0 AND l.source_meter_id = src.id AND l.target_meter_id = tgt.id AND l.link_type = 'SPLIT'
);

-- 规则 2：一楼C区中印物流水表扣除一楼B区云山水表原始用量（100% 扣减，不涉及二楼云山水表）
INSERT INTO eng_meter_link (source_meter_id, target_meter_id, link_type, ratio, effective_from, remark, status)
SELECT src.id, tgt.id, 'DEDUCT', 1.0000, '2026-11', '一楼C区中印物流总表扣除一楼B区云山水表用量', 1
FROM (
    SELECT id FROM eng_meter
    WHERE deleted = 0 AND status = 1 AND energy_type = '水' AND meter_role = 'TENANT'
      AND (area LIKE '1层%' OR area LIKE '1楼%' OR area LIKE '一层%' OR area LIKE '一楼%')
      AND COALESCE(customer_name, name, '') LIKE '%云山%'
    ORDER BY CASE WHEN area LIKE '%B%' OR area LIKE '%b%' THEN 0 ELSE 1 END, id ASC LIMIT 1
) src
JOIN (
    SELECT id FROM eng_meter
    WHERE deleted = 0 AND status = 1 AND energy_type = '水' AND meter_role = 'TENANT'
      AND (area LIKE '1层%' OR area LIKE '1楼%' OR area LIKE '一层%' OR area LIKE '一楼%')
      AND COALESCE(customer_name, name, '') LIKE '%中印%'
    ORDER BY CASE WHEN area LIKE '%C%' OR area LIKE '%c%' THEN 0 ELSE 1 END, id ASC LIMIT 1
) tgt ON src.id <> tgt.id
WHERE NOT EXISTS (
    SELECT 1 FROM eng_meter_link l
    WHERE l.deleted = 0 AND l.source_meter_id = src.id AND l.target_meter_id = tgt.id AND l.link_type = 'DEDUCT'
);
