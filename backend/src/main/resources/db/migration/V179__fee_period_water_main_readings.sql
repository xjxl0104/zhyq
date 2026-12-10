-- =====================================================================
-- V179 水费账期新增上期总表读数与本期总表读数，自动计算总表用水量（本期 - 上期）
-- =====================================================================

ALTER TABLE eng_fee_period
    ADD COLUMN water_main_prev_reading DECIMAL(16,2) NULL COMMENT '水表上期总表读数(m³)' AFTER electric_price,
    ADD COLUMN water_main_curr_reading DECIMAL(16,2) NULL COMMENT '水表本期总表读数(m³)' AFTER water_main_prev_reading;
