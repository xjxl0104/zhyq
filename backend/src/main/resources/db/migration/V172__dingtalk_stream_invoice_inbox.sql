-- V172: 方案A - 钉钉企业内部应用机器人(Stream长连接模式)自动收票配置与收票收件箱表

-- 1. eng_dingtalk_invoice_config 幂等扩展 Stream 机器人收票字段（兼容 MySQL 8.0）
SET @c_dt1 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_dingtalk_invoice_config' AND COLUMN_NAME = 'stream_enabled');
SET @s_dt1 := IF(@c_dt1 = 0, 'ALTER TABLE eng_dingtalk_invoice_config ADD COLUMN stream_enabled TINYINT DEFAULT 0 COMMENT ''启用钉钉Stream自动收票机器人(1启用 0停用)'' AFTER remark', 'SELECT 1');
PREPARE st_dt1 FROM @s_dt1; EXECUTE st_dt1; DEALLOCATE PREPARE st_dt1;

SET @c_dt2 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_dingtalk_invoice_config' AND COLUMN_NAME = 'app_key');
SET @s_dt2 := IF(@c_dt2 = 0, 'ALTER TABLE eng_dingtalk_invoice_config ADD COLUMN app_key VARCHAR(128) DEFAULT '''' COMMENT ''钉钉企业内部应用 ClientId / AppKey'' AFTER stream_enabled', 'SELECT 1');
PREPARE st_dt2 FROM @s_dt2; EXECUTE st_dt2; DEALLOCATE PREPARE st_dt2;

SET @c_dt3 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_dingtalk_invoice_config' AND COLUMN_NAME = 'app_secret');
SET @s_dt3 := IF(@c_dt3 = 0, 'ALTER TABLE eng_dingtalk_invoice_config ADD COLUMN app_secret VARCHAR(255) DEFAULT '''' COMMENT ''钉钉企业内部应用 ClientSecret / AppSecret'' AFTER app_key', 'SELECT 1');
PREPARE st_dt3 FROM @s_dt3; EXECUTE st_dt3; DEALLOCATE PREPARE st_dt3;

SET @c_dt4 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_dingtalk_invoice_config' AND COLUMN_NAME = 'robot_code');
SET @s_dt4 := IF(@c_dt4 = 0, 'ALTER TABLE eng_dingtalk_invoice_config ADD COLUMN robot_code VARCHAR(128) DEFAULT '''' COMMENT ''钉钉机器人 RobotCode(留空默认同AppKey)'' AFTER app_secret', 'SELECT 1');
PREPARE st_dt4 FROM @s_dt4; EXECUTE st_dt4; DEALLOCATE PREPARE st_dt4;

SET @c_dt5 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'eng_dingtalk_invoice_config' AND COLUMN_NAME = 'allowed_conversation_ids');
SET @s_dt5 := IF(@c_dt5 = 0, 'ALTER TABLE eng_dingtalk_invoice_config ADD COLUMN allowed_conversation_ids VARCHAR(1000) DEFAULT '''' COMMENT ''允许收票的会话ID(逗号分隔，留空不限制)'' AFTER robot_code', 'SELECT 1');
PREPARE st_dt5 FROM @s_dt5; EXECUTE st_dt5; DEALLOCATE PREPARE st_dt5;

-- 2. 钉钉自动收票收件箱/归档日志表
CREATE TABLE IF NOT EXISTS eng_dingtalk_invoice_inbox (
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id            BIGINT         DEFAULT 1,
    msg_id               VARCHAR(160)   DEFAULT '' COMMENT '钉钉消息+附件幂等键',
    conversation_id      VARCHAR(160)   DEFAULT '' COMMENT '钉钉群或单聊会话ID',
    conversation_title   VARCHAR(200)   DEFAULT '' COMMENT '钉钉群名称或单聊标识',
    sender_nick          VARCHAR(100)   DEFAULT '' COMMENT '发送人昵称',
    sender_staff_id      VARCHAR(128)   DEFAULT '' COMMENT '发送人钉钉StaffId',
    session_webhook      VARCHAR(512)   DEFAULT '' COMMENT '临时回复Webhook',
    source_type          VARCHAR(32)    DEFAULT 'DINGTALK_STREAM' COMMENT 'DINGTALK_STREAM|MANUAL_TEST',
    original_file_name   VARCHAR(255)   DEFAULT '' COMMENT '接收到的原始文件名',
    staged_file_id       BIGINT         DEFAULT NULL COMMENT '暂存在sys_file中的原件ID',
    message_hint         VARCHAR(500)   DEFAULT '' COMMENT '附带的群消息文字/备注线索',
    extracted_buyer      VARCHAR(200)   DEFAULT '' COMMENT 'AI识别购买方',
    extracted_seller     VARCHAR(200)   DEFAULT '' COMMENT 'AI识别销售方',
    extracted_amount     DECIMAL(14, 2) DEFAULT NULL COMMENT 'AI识别含税金额',
    extracted_invoice_no VARCHAR(100)   DEFAULT '' COMMENT 'AI识别发票号码',
    extracted_period     VARCHAR(32)    DEFAULT '' COMMENT 'AI/线索识别出的账期(YYYY-MM)',
    source_method        VARCHAR(64)    DEFAULT '' COMMENT '提取引擎(PDF_TEXT/OFD_XML/RAPID_OCR/OCR+DEEPSEEK)',
    match_status         VARCHAR(32)    DEFAULT 'PENDING_REVIEW' COMMENT 'AUTO_ARCHIVED|AMBIGUOUS|PENDING_REVIEW|MANUAL_BOUND|IGNORED',
    matched_mode         VARCHAR(16)    DEFAULT '' COMMENT 'lease|utility',
    matched_notice_id    BIGINT         DEFAULT NULL COMMENT '归档的目标通知单ID',
    matched_notice_no    VARCHAR(100)   DEFAULT '' COMMENT '归档的目标通知单号',
    matched_period       VARCHAR(32)    DEFAULT '' COMMENT '归档账期(YYYY-MM)',
    matched_tenant_name  VARCHAR(200)   DEFAULT '' COMMENT '归档租户名称',
    matched_category     VARCHAR(64)    DEFAULT '' COMMENT '费用类型(租金/物业管理费/水电及垃圾费)',
    archived_file_id     BIGINT         DEFAULT NULL COMMENT '最终归档到通知单的sys_file.id',
    candidates_json      LONGTEXT       COMMENT '候选通知单列表JSON(用于群内数字回复或页面一键绑定)',
    reason               VARCHAR(500)   DEFAULT '' COMMENT '核对结果或差异说明',
    create_by            VARCHAR(64)    DEFAULT 'system',
    create_time          DATETIME       DEFAULT CURRENT_TIMESTAMP,
    update_by            VARCHAR(64)    DEFAULT 'system',
    update_time          DATETIME       DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version              INT            DEFAULT 0,
    deleted              TINYINT        DEFAULT 0,
    KEY idx_dt_inv_inbox_status (match_status, deleted, create_time),
    KEY idx_dt_inv_inbox_msgid (msg_id, deleted),
    KEY idx_dt_inv_inbox_conv (conversation_id, sender_staff_id, match_status, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='缴费汇总钉钉自动收票收件箱与归档记录';
