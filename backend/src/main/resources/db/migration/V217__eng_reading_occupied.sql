-- V217 水电抄表记录增加「是否入住」标识（1=已入住正常计费，0=未入住仅抄表不计费）
-- 已有记录（含 10月、11月及历史账期）默认 1（已入住），不影响任何历史已确认数据

ALTER TABLE eng_reading
    ADD COLUMN occupied TINYINT NOT NULL DEFAULT 1
        COMMENT '是否入住:1=已入住(正常计费) 0=未入住(仅抄表不计费)' AFTER usage_amount;
