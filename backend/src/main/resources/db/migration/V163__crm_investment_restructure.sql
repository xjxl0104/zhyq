-- V163__crm_investment_restructure.sql
-- 招商板块全面重构（严格独立于全民营销板块，绝不共用或耦合 crm_customer / crm_promoter）：
--   1. 渠道管理（原中介管理 crm_channel）：补充渠道大类（中介/同行/伙伴）及高德地图定位经纬度；
--   2. 新增独立「招商客户管理」表 crm_inv_customer（租仓客户 / 电商客户双轨，关联渠道管理 crm_channel）；
--   3. 线索管理 crm_lead：补充线索类别（LEASE 租仓线索 / SHIPPING 发货线索）、阶段完成比例、关联客户、发货需求 JSON 及高德地图定位；
--   4. 新增「招商地图-产业园考察台账」表 crm_map_park（涵盖全广州市产业园建筑/运营/使用性质/租金信息）；
--   5. 更新招商菜单结构：渠道管理 → 客户管理 → 线索管理 → 招商地图 → 招商分析，下线意向客户/销售计划/渠道中介返佣。

-- 1) crm_channel 增加渠道大类与地图定位字段
SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_channel' AND COLUMN_NAME = 'channel_category');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_channel ADD COLUMN channel_category VARCHAR(32) NULL COMMENT ''渠道大类:中介/同行/伙伴'' AFTER agency_type', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_channel' AND COLUMN_NAME = 'lng');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_channel ADD COLUMN lng DECIMAL(11,7) NULL COMMENT ''经度(高德GCJ-02)'' AFTER address', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_channel' AND COLUMN_NAME = 'lat');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_channel ADD COLUMN lat DECIMAL(10,7) NULL COMMENT ''纬度(高德GCJ-02)'' AFTER lng', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 历史中介数据回填渠道大类
UPDATE crm_channel
SET channel_category = CASE
    WHEN agency_type LIKE '%同行%' THEN '同行'
    WHEN agency_type LIKE '%伙伴%' OR name LIKE '%伙伴%' THEN '伙伴'
    ELSE '中介'
END
WHERE (channel_category IS NULL OR channel_category = '') AND deleted = 0;

-- 2) 独立招商客户表 crm_inv_customer（与全民营销 crm_customer 完全隔离）
CREATE TABLE IF NOT EXISTS crm_inv_customer (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    customer_no        VARCHAR(32)   NULL COMMENT '客户编号 ZK-0001(租仓) / DS-0001(电商)',
    biz_type           VARCHAR(20)   NOT NULL DEFAULT 'WAREHOUSE_LEASE' COMMENT 'WAREHOUSE_LEASE=租仓客户, ECOMMERCE=电商客户',
    name               VARCHAR(128)  NOT NULL COMMENT '客户公司/店铺名称',
    brand_name         VARCHAR(128)  NULL COMMENT '品牌名称',
    contact            VARCHAR(64)   NULL COMMENT '联系人',
    contact_position   VARCHAR(64)   NULL COMMENT '对接人职位',
    phone              VARCHAR(32)   NULL COMMENT '联系电话',
    wechat             VARCHAR(64)   NULL COMMENT '微信号',
    industry           VARCHAR(64)   NULL COMMENT '行业/主营类目',
    source             VARCHAR(64)   NULL COMMENT '客户来源',
    channel_id         BIGINT        NULL COMMENT '来源渠道 crm_channel.id（非空表示由该渠道引荐）',
    channel_name       VARCHAR(128)  NULL COMMENT '来源渠道名称快照',
    channel_category   VARCHAR(32)   NULL COMMENT '来源渠道大类:中介/同行/伙伴',
    -- 租仓客户字段
    demand_area        VARCHAR(64)   NULL COMMENT '需求面积(㎡)',
    coop_mode          VARCHAR(64)   NULL COMMENT '意向合作方式',
    budget_price       VARCHAR(64)   NULL COMMENT '心理价位/预算',
    coop_period        VARCHAR(64)   NULL COMMENT '意向租期/合作周期',
    intent_park        VARCHAR(128)  NULL COMMENT '意向园区/区域',
    -- 电商/云仓发货客户字段（独立采集，不关联全民营销）
    sales_platforms    VARCHAR(255)  NULL COMMENT '销售平台',
    product_categories VARCHAR(255)  NULL COMMENT '销售品类',
    product_weights    VARCHAR(255)  NULL COMMENT '产品重量段及占比',
    sku_count          VARCHAR(64)   NULL COMMENT 'SKU数量段',
    daily_orders       VARCHAR(64)   NULL COMMENT '日均单量段',
    items_per_parcel   VARCHAR(64)   NULL COMMENT '平均包裹件数',
    couriers           VARCHAR(255)  NULL COMMENT '指定快递承运商',
    warehouse_mode     VARCHAR(64)   NULL COMMENT '目前仓配方式',
    current_couriers   VARCHAR(255)  NULL COMMENT '目前合作快递',
    pain_points        VARCHAR(255)  NULL COMMENT '核心痛点',
    -- 定位与拜访
    region             VARCHAR(128)  NULL COMMENT '所在地区',
    address            VARCHAR(255)  NULL COMMENT '详细地址',
    lng                DECIMAL(11,7) NULL COMMENT '经度(高德GCJ-02)',
    lat                DECIMAL(10,7) NULL COMMENT '纬度(高德GCJ-02)',
    visited            TINYINT       NOT NULL DEFAULT 0 COMMENT '是否已拜访 0否 1是',
    grade              VARCHAR(32)   NULL COMMENT '客户等级 A/B/C',
    owner_name         VARCHAR(64)   NULL COMMENT '对接负责人',
    status             TINYINT       NOT NULL DEFAULT 1 COMMENT '1跟进中 2已签约 3已暂缓/流失',
    remark             VARCHAR(1000) NULL COMMENT '备注',
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    create_by          VARCHAR(32),
    create_time        DATETIME,
    update_by          VARCHAR(32),
    update_time        DATETIME,
    version            INT           NOT NULL DEFAULT 1,
    deleted            TINYINT       NOT NULL DEFAULT 0,
    UNIQUE KEY uk_inv_customer_no (customer_no),
    KEY idx_inv_cust_biz (biz_type, status),
    KEY idx_inv_cust_channel (channel_id),
    KEY idx_inv_cust_geo (lng, lat)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='招商板块独立客户管理表(租仓客户/电商客户)';

-- 3) crm_lead 增加租仓/发货分类、关联招商客户、进度比例、发货需求JSON、是否拜访与地图定位
SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'lead_category');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN lead_category VARCHAR(16) NOT NULL DEFAULT ''LEASE'' COMMENT ''LEASE=租仓线索, SHIPPING=发货线索'' AFTER lead_no', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'inv_customer_id');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN inv_customer_id BIGINT NULL COMMENT ''关联招商客户 crm_inv_customer.id'' AFTER channel_id', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'channel_name');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN channel_name VARCHAR(128) NULL COMMENT ''关联渠道名称'' AFTER inv_customer_id', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'stage_percent');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN stage_percent INT NOT NULL DEFAULT 15 COMMENT ''商机阶段完成比例(0-100)'' AFTER status', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'visited');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN visited TINYINT NOT NULL DEFAULT 0 COMMENT ''是否已拜访 0否 1是'' AFTER stage_percent', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'ecommerce_json');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN ecommerce_json TEXT NULL COMMENT ''发货线索电商需求JSON'' AFTER remark', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'address');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN address VARCHAR(255) NULL COMMENT ''详细地址'' AFTER region', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'lng');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN lng DECIMAL(11,7) NULL COMMENT ''经度(高德GCJ-02)'' AFTER address', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_lead' AND COLUMN_NAME = 'lat');
SET @sql := IF(@col = 0, 'ALTER TABLE crm_lead ADD COLUMN lat DECIMAL(10,7) NULL COMMENT ''纬度(高德GCJ-02)'' AFTER lng', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 历史线索按状态初始化阶段完成比例
UPDATE crm_lead
SET stage_percent = CASE status
    WHEN 1 THEN 15
    WHEN 2 THEN 30
    WHEN 3 THEN 50
    WHEN 4 THEN 70
    WHEN 5 THEN 90
    WHEN 7 THEN 100
    WHEN 6 THEN 0
    ELSE 15
END
WHERE deleted = 0;

-- 4) 招商地图：全广州市产业园考察台账表
CREATE TABLE IF NOT EXISTS crm_map_park (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    park_name          VARCHAR(128)  NOT NULL COMMENT '产业园/仓库名称',
    district           VARCHAR(64)   NULL COMMENT '所属行政区(广州各区)',
    address            VARCHAR(255)  NULL COMMENT '详细地址',
    lng                DECIMAL(11,7) NOT NULL COMMENT '经度(高德GCJ-02)',
    lat                DECIMAL(10,7) NOT NULL COMMENT '纬度(高德GCJ-02)',
    -- 建筑信息
    total_area         VARCHAR(64)   NULL COMMENT '总建筑面积(㎡)',
    vacant_area        VARCHAR(64)   NULL COMMENT '可租/空置面积(㎡)',
    building_structure VARCHAR(64)   NULL COMMENT '建筑结构(单层钢构/多层坡道/多层电梯/高标库等)',
    floor_height       VARCHAR(64)   NULL COMMENT '层高(米)',
    floor_load         VARCHAR(64)   NULL COMMENT '地面承重(吨/㎡)',
    fire_grade         VARCHAR(64)   NULL COMMENT '消防等级(丙一/丙二/丁类)',
    loading_dock       VARCHAR(64)   NULL COMMENT '装卸月台/雨棚配置',
    -- 运营与使用性质
    usage_nature       VARCHAR(64)   NULL COMMENT '使用性质(物流仓储/电商云仓/生产制造/综合产业园/冷链等)',
    operator_name      VARCHAR(128)  NULL COMMENT '运营方/业主单位',
    contact_name       VARCHAR(64)   NULL COMMENT '园区联系人',
    contact_phone      VARCHAR(32)   NULL COMMENT '联系电话',
    occupancy_rate     VARCHAR(32)   NULL COMMENT '出租率',
    main_tenants       VARCHAR(255)  NULL COMMENT '主要入驻企业/业态',
    -- 租金情况
    rent_price         VARCHAR(64)   NULL COMMENT '租金报价(元/㎡·月)',
    property_fee       VARCHAR(64)   NULL COMMENT '物业管理费(元/㎡·月)',
    min_lease_area     VARCHAR(64)   NULL COMMENT '起租面积(㎡)',
    rent_free_policy   VARCHAR(128)  NULL COMMENT '免租期/优惠政策',
    -- 考察情况
    visit_status       TINYINT       NOT NULL DEFAULT 1 COMMENT '1已考察 0待考察',
    visit_date         DATE          NULL COMMENT '考察日期',
    visitor_name       VARCHAR(64)   NULL COMMENT '考察人',
    advantage_desc     VARCHAR(500)  NULL COMMENT '优势亮点',
    remark             VARCHAR(1000) NULL COMMENT '考察备注',
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    create_by          VARCHAR(32),
    create_time        DATETIME,
    update_by          VARCHAR(32),
    update_time        DATETIME,
    version            INT           NOT NULL DEFAULT 1,
    deleted            TINYINT       NOT NULL DEFAULT 0,
    KEY idx_map_park_district (district),
    KEY idx_map_park_geo (lng, lat)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='招商地图-广州市产业园考察台账';

-- 5) 更新 sys_menu 招商子菜单（渠道管理 -> 客户管理 -> 线索管理 -> 招商地图 -> 招商分析；停用意向客户/销售计划/渠道中介返佣）
UPDATE sys_menu SET name = '渠道管理', sort = 1 WHERE path = '/crm/channel' AND deleted = 0;
UPDATE sys_menu SET sort = 3 WHERE path = '/crm/lead' AND deleted = 0;
UPDATE sys_menu SET sort = 5 WHERE path = '/crm/analysis' AND deleted = 0;
UPDATE sys_menu SET status = 0 WHERE path IN ('/crm/customer', '/crm/plan', '/crm/commission') AND deleted = 0;

SET @crm_parent := (SELECT parent_id FROM (SELECT parent_id FROM sys_menu WHERE path = '/crm/channel' AND deleted = 0 LIMIT 1) t);

INSERT INTO sys_menu (parent_id, name, type, path, perm, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT COALESCE(@crm_parent, 20), '客户管理', 2, '/crm/inv-customer', 'crm:invCustomer:query', 2, 1, 1, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/crm/inv-customer' AND deleted = 0);

INSERT INTO sys_menu (parent_id, name, type, path, perm, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT COALESCE(@crm_parent, 20), '招商地图', 2, '/crm/map', 'crm:map:query', 4, 1, 1, 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/crm/map' AND deleted = 0);

-- 既有拥有渠道管理或线索管理权限的角色，自动继承「客户管理」与「招商地图」菜单权限
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, m_new.id
FROM sys_role_menu rm
JOIN sys_menu m_old ON m_old.id = rm.menu_id AND m_old.path IN ('/crm/channel', '/crm/lead') AND m_old.deleted = 0
JOIN sys_menu m_new ON m_new.path IN ('/crm/inv-customer', '/crm/map') AND m_new.deleted = 0;
