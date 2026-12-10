-- =====================================================================
-- V178 电费账期拆分南网单价与光伏单价，支持综合单价（总费用/总度数）自动核算
-- =====================================================================

ALTER TABLE eng_fee_period
    ADD COLUMN electric_grid_price  DECIMAL(10,4) NULL COMMENT '南网电单价(元/度)' AFTER electric_grid_usage,
    ADD COLUMN electric_solar_price DECIMAL(10,4) NULL COMMENT '光伏电单价(元/度)' AFTER electric_solar_usage;

-- 历史存量账期按原电费单价回填南网单价与光伏单价，确保综合单价与历史数据完全一致
UPDATE eng_fee_period
SET electric_grid_price  = electric_price,
    electric_solar_price = electric_price
WHERE deleted = 0
  AND electric_grid_price IS NULL
  AND electric_solar_price IS NULL;
