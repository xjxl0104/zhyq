-- V174: 招商业务闭环重构（渠道管理 -> 客户管理 -> 线索管理）+ 修正伙伴中介误归类
-- 0. 将渠道管理中「伙伴」下误按公司名归类的中介机构（如 伙伴(秀全1)/伙伴(秀全2)/广州市伙伴产业服务有限公司）全部迁移至「中介」，并同步客户渠道快照
-- 1. crm_inv_customer 增加客户日常跟进统计字段及迁移溯源字段 migrated_lead_id
-- 2. crm_follow 增加 inv_customer_id，支持客户日常跟进与线索重点跟进双轨同步（lead_id 允许为空）
-- 3. 将原 crm_lead 中录入的历史客户全量幂等迁移至 crm_inv_customer，完整保留历史跟进记录，并清理历史客户条目出线索列表

-- 0) 将原「伙伴」大类下录入的中介公司记录全部迁移至「中介」，并同步关联客户快照
UPDATE crm_channel
SET channel_category = '中介', update_time = NOW()
WHERE deleted = 0 AND channel_category = '伙伴';

UPDATE crm_inv_customer c
JOIN crm_channel ch ON ch.id = c.channel_id
SET c.channel_category = LEFT(ch.channel_category, 32)
WHERE c.deleted = 0 AND ch.deleted = 0;

-- 1) crm_inv_customer 幂等补列
SET @c1 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_inv_customer' AND COLUMN_NAME = 'last_follow_date');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE crm_inv_customer ADD COLUMN last_follow_date DATE NULL COMMENT ''最近跟进日期'' AFTER visited', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;

SET @c2 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_inv_customer' AND COLUMN_NAME = 'follow_count');
SET @s2 := IF(@c2 = 0, 'ALTER TABLE crm_inv_customer ADD COLUMN follow_count INT NOT NULL DEFAULT 0 COMMENT ''累计跟进次数'' AFTER last_follow_date', 'SELECT 1');
PREPARE st2 FROM @s2; EXECUTE st2; DEALLOCATE PREPARE st2;

SET @c3 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_inv_customer' AND COLUMN_NAME = 'next_follow');
SET @s3 := IF(@c3 = 0, 'ALTER TABLE crm_inv_customer ADD COLUMN next_follow DATETIME NULL COMMENT ''下次跟进计划'' AFTER follow_count', 'SELECT 1');
PREPARE st3 FROM @s3; EXECUTE st3; DEALLOCATE PREPARE st3;

SET @c4 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_inv_customer' AND COLUMN_NAME = 'migrated_lead_id');
SET @s4 := IF(@c4 = 0, 'ALTER TABLE crm_inv_customer ADD COLUMN migrated_lead_id BIGINT NULL COMMENT ''迁移自原crm_lead.id'' AFTER remark', 'SELECT 1');
PREPARE st4 FROM @s4; EXECUTE st4; DEALLOCATE PREPARE st4;

-- 2) crm_follow 幂等增加 inv_customer_id 并放开 lead_id 可空（支持客户直接跟进）
SET @c5 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_follow' AND COLUMN_NAME = 'inv_customer_id');
SET @s5 := IF(@c5 = 0, 'ALTER TABLE crm_follow ADD COLUMN inv_customer_id BIGINT NULL COMMENT ''关联招商客户 crm_inv_customer.id'' AFTER lead_id', 'SELECT 1');
PREPARE st5 FROM @s5; EXECUTE st5; DEALLOCATE PREPARE st5;

ALTER TABLE crm_follow MODIFY COLUMN lead_id BIGINT NULL COMMENT '关联线索 crm_lead.id(客户日常跟进可为空)';

SET @idx1 := (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_follow' AND INDEX_NAME = 'idx_follow_inv_customer');
SET @s_idx1 := IF(@idx1 = 0, 'ALTER TABLE crm_follow ADD INDEX idx_follow_inv_customer (inv_customer_id)', 'SELECT 1');
PREPARE st_idx1 FROM @s_idx1; EXECUTE st_idx1; DEALLOCATE PREPARE st_idx1;

-- 3) 若 crm_lead 已指向已删除的 inv_customer_id，先置空以便重新迁移
UPDATE crm_lead l
LEFT JOIN crm_inv_customer c ON c.id = l.inv_customer_id AND c.deleted = 0
SET l.inv_customer_id = NULL
WHERE l.deleted = 0 AND l.inv_customer_id IS NOT NULL AND c.id IS NULL;

-- 3.5) 若此前迁移已按 migrated_lead_id 生成过客户，先回写 inv_customer_id 防止重复插入
UPDATE crm_lead l
JOIN crm_inv_customer c ON c.migrated_lead_id = l.id AND c.deleted = 0
SET l.inv_customer_id = c.id
WHERE l.deleted = 0 AND l.inv_customer_id IS NULL;

-- 4) 先按「公司/姓名 + 手机号」匹配已存在于 crm_inv_customer 的客户，避免重复建档（显式统一排序规则防 utf8mb4_general_ci / utf8mb4_unicode_ci 混用报错）
UPDATE crm_lead l
JOIN crm_inv_customer c
  ON c.deleted = 0
 AND CONVERT(c.name USING utf8mb4) COLLATE utf8mb4_unicode_ci
     = CONVERT(LEFT(COALESCE(NULLIF(TRIM(l.company), ''), NULLIF(TRIM(l.contact), ''), CONCAT('历史客户#', l.id)), 128) USING utf8mb4) COLLATE utf8mb4_unicode_ci
 AND CONVERT(COALESCE(TRIM(c.phone), '') USING utf8mb4) COLLATE utf8mb4_unicode_ci
     = CONVERT(COALESCE(TRIM(l.phone), '') USING utf8mb4) COLLATE utf8mb4_unicode_ci
SET l.inv_customer_id = c.id
WHERE l.deleted = 0 AND l.inv_customer_id IS NULL;

-- 5) 将其余未在客户表中的历史 crm_lead 全量迁移到 crm_inv_customer
SET @zk_seq := COALESCE((SELECT MAX(CAST(SUBSTRING(customer_no, 4) AS UNSIGNED)) FROM crm_inv_customer WHERE customer_no REGEXP '^ZK-[0-9]+$'), 0);
SET @ds_seq := COALESCE((SELECT MAX(CAST(SUBSTRING(customer_no, 4) AS UNSIGNED)) FROM crm_inv_customer WHERE customer_no REGEXP '^DS-[0-9]+$'), 0);

INSERT INTO crm_inv_customer (
    customer_no, biz_type, name, contact, phone, industry, source,
    channel_id, channel_name, channel_category,
    demand_area, coop_mode, budget_price, coop_period, intent_park,
    sales_platforms, product_categories, product_weights, sku_count, daily_orders,
    items_per_parcel, couriers, warehouse_mode, pain_points,
    region, address, lng, lat, visited,
    last_follow_date, follow_count, next_follow,
    grade, owner_name, status, remark, migrated_lead_id,
    tenant_id, create_by, create_time, update_by, update_time, version, deleted
)
SELECT
    CASE WHEN src.biz_type = 'ECOMMERCE'
         THEN CONCAT('DS-', LPAD(@ds_seq + src.rn, 4, '0'))
         ELSE CONCAT('ZK-', LPAD(@zk_seq + src.rn, 4, '0'))
    END AS customer_no,
    src.biz_type,
    LEFT(COALESCE(NULLIF(TRIM(src.company), ''), NULLIF(TRIM(src.contact), ''), CONCAT('历史客户#', src.id)), 128) AS name,
    LEFT(src.contact, 64),
    LEFT(src.phone, 32),
    LEFT(src.goods_type, 64),
    LEFT(src.source, 64),
    src.channel_id,
    LEFT(COALESCE(NULLIF(TRIM(CONVERT(src.channel_name USING utf8mb4) COLLATE utf8mb4_unicode_ci), ''), CONVERT(ch.name USING utf8mb4) COLLATE utf8mb4_unicode_ci), 128),
    LEFT(COALESCE(NULLIF(TRIM(CONVERT(ch.channel_category USING utf8mb4) COLLATE utf8mb4_unicode_ci), ''), CASE WHEN src.channel_id IS NOT NULL THEN '中介' ELSE NULL END), 32),
    LEFT(src.demand_area, 64),
    LEFT(src.coop_mode, 64),
    LEFT(src.budget_price, 64),
    LEFT(src.coop_period, 64),
    LEFT(src.intent_park, 128),
    CASE WHEN JSON_VALID(src.ecommerce_json) THEN LEFT(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(src.ecommerce_json, '$.salesPlatforms')), 'null'), 255) ELSE NULL END,
    CASE WHEN JSON_VALID(src.ecommerce_json) THEN LEFT(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(src.ecommerce_json, '$.productCategories')), 'null'), 255) ELSE NULL END,
    CASE WHEN JSON_VALID(src.ecommerce_json) THEN LEFT(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(src.ecommerce_json, '$.productWeights')), 'null'), 255) ELSE NULL END,
    CASE WHEN JSON_VALID(src.ecommerce_json) THEN LEFT(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(src.ecommerce_json, '$.skuCount')), 'null'), 64) ELSE NULL END,
    LEFT(src.order_volume, 64),
    CASE WHEN JSON_VALID(src.ecommerce_json) THEN LEFT(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(src.ecommerce_json, '$.itemsPerParcel')), 'null'), 64) ELSE NULL END,
    CASE WHEN JSON_VALID(src.ecommerce_json) THEN LEFT(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(src.ecommerce_json, '$.couriers')), 'null'), 255) ELSE NULL END,
    CASE WHEN JSON_VALID(src.ecommerce_json) THEN LEFT(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(src.ecommerce_json, '$.warehouseMode')), 'null'), 64) ELSE NULL END,
    CASE WHEN JSON_VALID(src.ecommerce_json) THEN LEFT(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(src.ecommerce_json, '$.painPoints')), 'null'), 255) ELSE NULL END,
    LEFT(src.region, 128),
    LEFT(src.address, 255),
    src.lng,
    src.lat,
    COALESCE(src.visited, 0),
    src.last_follow_date,
    COALESCE(src.follow_count, 0),
    src.next_follow,
    LEFT(src.grade, 32),
    LEFT(src.owner_name, 64),
    CASE
        WHEN src.status IN (5, 7) THEN 2
        WHEN src.status = 6 THEN 3
        ELSE 1
    END AS status,
    LEFT(
        CASE
            WHEN src.lead_no IS NOT NULL AND TRIM(src.lead_no) <> '' AND src.remark IS NOT NULL AND TRIM(src.remark) <> ''
                THEN CONCAT('[原编号:', TRIM(src.lead_no), '] ', TRIM(src.remark))
            WHEN src.lead_no IS NOT NULL AND TRIM(src.lead_no) <> ''
                THEN CONCAT('[原编号:', TRIM(src.lead_no), ']')
            ELSE src.remark
        END,
        1000
    ) AS remark,
    src.id AS migrated_lead_id,
    COALESCE(src.tenant_id, 1),
    LEFT(COALESCE(src.create_by, 'system'), 32),
    COALESCE(src.create_time, NOW()),
    LEFT(COALESCE(src.update_by, 'system'), 32),
    COALESCE(src.update_time, NOW()),
    1,
    0
FROM (
    SELECT l.*,
           CASE WHEN UPPER(COALESCE(l.lead_category, 'LEASE')) = 'SHIPPING' THEN 'ECOMMERCE' ELSE 'WAREHOUSE_LEASE' END AS biz_type,
           ROW_NUMBER() OVER (
               PARTITION BY CASE WHEN UPPER(COALESCE(l.lead_category, 'LEASE')) = 'SHIPPING' THEN 'ECOMMERCE' ELSE 'WAREHOUSE_LEASE' END
               ORDER BY l.id ASC
           ) AS rn
    FROM crm_lead l
    WHERE l.deleted = 0 AND l.inv_customer_id IS NULL
) src
LEFT JOIN crm_channel ch ON ch.id = src.channel_id AND ch.deleted = 0;

-- 6) 回写迁移生成的客户ID到原 crm_lead，便于完整转移历史跟进记录
UPDATE crm_lead l
JOIN crm_inv_customer c ON c.migrated_lead_id = l.id AND c.deleted = 0
SET l.inv_customer_id = c.id
WHERE l.deleted = 0 AND l.inv_customer_id IS NULL;

-- 7) 将原线索名下全部历史跟进记录关联到迁移后的客户档案（完整保留历史跟进记录）
UPDATE crm_follow f
JOIN crm_lead l ON l.id = f.lead_id
SET f.inv_customer_id = l.inv_customer_id
WHERE f.deleted = 0 AND f.inv_customer_id IS NULL AND l.inv_customer_id IS NOT NULL;

-- 8) 回填客户跟进次数与最近跟进日期
UPDATE crm_inv_customer c
JOIN (
    SELECT inv_customer_id, COUNT(*) AS cnt, MAX(follow_date) AS max_d
    FROM crm_follow
    WHERE deleted = 0 AND inv_customer_id IS NOT NULL
    GROUP BY inv_customer_id
) ff ON ff.inv_customer_id = c.id
SET c.follow_count = GREATEST(COALESCE(c.follow_count, 0), ff.cnt),
    c.last_follow_date = CASE
        WHEN c.last_follow_date IS NULL OR c.last_follow_date < ff.max_d THEN ff.max_d
        ELSE c.last_follow_date
    END
WHERE c.deleted = 0;

-- 9) 将已迁移到客户管理的历史 crm_lead 归档移出线索列表（软删除保留审计，线索管理回归“需求明晰的重点线索”）
UPDATE crm_lead
SET deleted = 1, update_time = NOW()
WHERE deleted = 0 AND inv_customer_id IS NOT NULL;
