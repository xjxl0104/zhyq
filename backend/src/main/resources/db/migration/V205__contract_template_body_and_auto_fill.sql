-- V205: 合同模板正文与自动填充能力（支持注册公司批量签租赁合同及正式合同套用模板）
-- 全程幂等加列与幂等预置，不影响任何现有合同或模板数据
-- ---------------------------------------------------------------------------

-- 1) ct_contract_template 增补模板正文与默认值字段
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_contract_template' AND COLUMN_NAME = 'content');
SET @s := IF(@c = 0, 'ALTER TABLE ct_contract_template ADD COLUMN content LONGTEXT NULL COMMENT ''合同模板正文(支持{{占位符}}与[[租金表]])'' AFTER remark', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_contract_template' AND COLUMN_NAME = 'default_lessor');
SET @s := IF(@c = 0, 'ALTER TABLE ct_contract_template ADD COLUMN default_lessor VARCHAR(128) NULL COMMENT ''默认出租人(甲方)'' AFTER content', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_contract_template' AND COLUMN_NAME = 'default_address_prefix');
SET @s := IF(@c = 0, 'ALTER TABLE ct_contract_template ADD COLUMN default_address_prefix VARCHAR(255) NULL COMMENT ''默认房屋坐落地址前缀'' AFTER default_lessor', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_contract_template' AND COLUMN_NAME = 'default_usage');
SET @s := IF(@c = 0, 'ALTER TABLE ct_contract_template ADD COLUMN default_usage VARCHAR(64) NULL COMMENT ''默认租赁用途(如仓配)'' AFTER default_address_prefix', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_contract_template' AND COLUMN_NAME = 'is_default');
SET @s := IF(@c = 0, 'ALTER TABLE ct_contract_template ADD COLUMN is_default TINYINT NOT NULL DEFAULT 0 COMMENT ''是否该分类默认模板:1是 0否'' AFTER default_usage', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 2) ct_simple_contract 增补注册公司租赁合同变动字段及正文快照
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'template_id');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN template_id BIGINT NULL COMMENT ''关联使用的合同模板ID'' AFTER project_id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'lessor_name');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN lessor_name VARCHAR(128) NULL COMMENT ''出租人(甲方)'' AFTER company_name', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'lessor_legal_rep');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN lessor_legal_rep VARCHAR(64) NULL COMMENT ''甲方法定代表人'' AFTER lessor_name', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'lessor_phone');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN lessor_phone VARCHAR(32) NULL COMMENT ''甲方联系电话'' AFTER lessor_legal_rep', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'id_card_no');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN id_card_no VARCHAR(32) NULL COMMENT ''乙方身份证号'' AFTER contact_phone', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'property_cert_no');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN property_cert_no VARCHAR(128) NULL COMMENT ''房地产权证号码'' AFTER reg_address', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'usage_purpose');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN usage_purpose VARCHAR(64) NULL COMMENT ''租赁用途'' AFTER property_cert_no', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'rent_area');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN rent_area DECIMAL(12,2) NULL COMMENT ''建筑/使用面积(平方米)'' AFTER usage_purpose', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'monthly_rent');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN monthly_rent DECIMAL(14,2) NULL COMMENT ''月租金额(小写,元)'' AFTER end_date', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'monthly_rent_upper');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN monthly_rent_upper VARCHAR(128) NULL COMMENT ''月租金额(人民币大写)'' AFTER monthly_rent', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'deposit');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN deposit DECIMAL(14,2) NULL COMMENT ''保证金(元)'' AFTER monthly_rent_upper', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'sign_date');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN sign_date DATE NULL COMMENT ''签订日期'' AFTER deposit', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'copies');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN copies INT NULL DEFAULT 2 COMMENT ''合同一式份数'' AFTER sign_date', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'rendered_content');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN rendered_content LONGTEXT NULL COMMENT ''自动填充生成的合同正文'' AFTER remark', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 3) biz_contract(正式合同表) 同步支持套用模板正文与自动填充快照
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'biz_contract' AND COLUMN_NAME = 'template_id');
SET @s := IF(@c = 0, 'ALTER TABLE biz_contract ADD COLUMN template_id BIGINT NULL COMMENT ''关联使用的合同模板ID'' AFTER project_id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'biz_contract' AND COLUMN_NAME = 'lessor_name');
SET @s := IF(@c = 0, 'ALTER TABLE biz_contract ADD COLUMN lessor_name VARCHAR(128) NULL COMMENT ''出租人(甲方)'' AFTER template_id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'biz_contract' AND COLUMN_NAME = 'property_cert_no');
SET @s := IF(@c = 0, 'ALTER TABLE biz_contract ADD COLUMN property_cert_no VARCHAR(128) NULL COMMENT ''房地产权证号码'' AFTER lease_scope', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'biz_contract' AND COLUMN_NAME = 'usage_purpose');
SET @s := IF(@c = 0, 'ALTER TABLE biz_contract ADD COLUMN usage_purpose VARCHAR(64) NULL COMMENT ''租赁用途'' AFTER property_cert_no', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'biz_contract' AND COLUMN_NAME = 'rendered_content');
SET @s := IF(@c = 0, 'ALTER TABLE biz_contract ADD COLUMN rendered_content LONGTEXT NULL COMMENT ''自动填充生成的合同正文'' AFTER remark', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 4) 幂等预置标准《租赁合同（注册公司标准模板）》（参考 租赁合同_112.docx 全文）
INSERT INTO ct_contract_template (
    name, category, version_tag, applicable_scope, status, sort, remark,
    content, default_lessor, default_address_prefix, default_usage, is_default,
    tenant_id, create_by, create_time, update_by, update_time, version, deleted
)
SELECT
    '租赁合同（注册公司标准模板）',
    '简易合同',
    'V1.0',
    '适用于园区工商注册公司/仓配小微单元批量签署房屋租赁合同，自动填充房号、租期、面积、租金大小写等变动信息',
    1,
    1,
    '依据园区标准租赁合同（112房范本）预置，含完整十三条条款、标准租金表与甲乙双方签章区',
    CONCAT(
        '租赁合同', '\n',
        '第一条  合同当事人', '\n',
        '出租人（甲方）：{{lessorName}}', '\n',
        '承租人（乙方）：{{lesseeName}}', '\n',
        '根据国家、省、市有关法律、法规及有关规定，甲乙双方本着平等、自愿的原则，经协商一致订立本合同，并共同遵守。', '\n',
        '第二条  甲方同意将坐落于{{propertyAddress}}的房地产（房地产权证号码{{propertyCertNo}}）出租给乙方作{{usagePurpose}}用途使用，建筑（或使用）面积{{rentArea}}平方米。该房屋产权清晰、无权属纠纷、符合消防与安全标准，可合法用于{{usagePurpose}}用途。', '\n',
        '第三条  甲乙双方协定的租赁期限、租金情况如下：', '\n',
        '[[租金表]]', '\n',
        '注：1、期限超过20年的，超过部分无效。', '\n',
        '2、上述租金金额含物业管理费。', '\n',
        '租金按月结算。乙方应于本合同签订之日内向甲方支付首月（当月）租金，此后每月30日前支付下一个月租金，均以转账方式支付给甲方。甲方应提供合法有效的收款账户与发票。', '\n',
        '第四条  乙方向甲方交纳（人民币）{{deposit}}元保证金，甲方应在租赁期满或解除合同之日将保证金无息全额退回乙方（退回乙方、抵偿租金）。', '\n',
        '第五条  双方的主要职责：', '\n',
        '1．甲乙双方应当履行《中华人民共和国民法典》、《广东省城镇房屋租赁条例》、《广州市房屋租赁管理规定》等有关法律法规的规定和义务。', '\n',
        '2．甲乙双方应当协助、配合有关部门做好房屋租赁、房屋安全、消防安全、治安、计划生育及生产销售假冒伪劣商品的查处工作。', '\n',
        '第六条  甲方的权利和义务：', '\n',
        '1．依照合同约定将房屋及设备交付乙方使用。', '\n',
        '2．甲方应负的修缮责任：负责房屋主体结构、外墙、屋顶、水电主线路、消防设施的维修与保养，确保房屋可正常安全使用。', '\n',
        '3．租赁期间转让该房屋时，须提前 3 个月（不少于3个月）书面通知乙方；乙方在同等条件下享有优先购买权。抵押该房屋须提前 30 日书面通知乙方，不得影响乙方正常使用。', '\n',
        '4．发现乙方擅自改变房屋结构、用途致使租赁物受到损失的，或者乙方未按本合同约定的时间足额支付租金的，甲方可解除合同并收回房屋。甲方解除合同的，乙方应立即腾退房屋，并结清租金、水电费及违约金。', '\n',
        '第七条  乙方的权利和义务：', '\n',
        '1．按本合同约定的时间足额交纳租金及水电费，不得以任何理由拖延、暂缓或拒付。', '\n',
        '2．乙方应负的修缮责任：负责自身使用造成的损坏、内部小件维修、自用设备维护，不承担主体结构与固有设施老化维修。', '\n',
        '3．租赁期届满，应将原承租房屋交回甲方；如需继续承租房屋，应提前 30 日与甲方协商，双方另行签订合同。', '\n',
        '4．乙方不得因甲方的维修事项或其他任何原因暂缓、拖欠或抵扣租金；乙方认为甲方未履行维修义务的，应书面通知甲方，不影响其按期足额支付租金的义务。', '\n',
        '第八条  其他约定：', '\n',
        '1．逾期付款违约金：乙方逾期支付租金的，每逾期一日，按逾期未付金额的0.05%向甲方支付违约金，不设宽限期。乙方未按本合同约定的时间支付租金的，甲方有权解除合同，违约金不影响甲方解除合同的权利。', '\n',
        '2．水电费：租赁期内的水费、电费由乙方承担，按各自独立计量表读数据实结算，乙方应按甲方通知的时间支付。', '\n',
        '3．禁止转租：乙方不得将房屋或其任何部分转租、分租或出借给第三方使用，不得以其他任何方式交由第三方占有使用。乙方违反的，甲方有权解除合同并收回房屋，乙方应赔偿由此给甲方造成的损失。', '\n',
        '第九条  甲乙任何一方未能履行本合同条款或者违反有关法律、法规，经催告后在合理期限内仍未履行的，造成的损失由责任方承担。', '\n',
        '第十条  在租赁期内，如遇不可抗力，致使合同无法履行时，甲乙双方应按有关法律规定及时协商处理。', '\n',
        '第十一条  本合同一式{{copies}}份，甲乙双方各持一份，具有同等法律效力。', '\n',
        '第十二条  本合同在履行中如发生争议，双方应协商解决，协商不成时，依法向租赁物业所在地广州市花都区人民法院起诉，或向{{arbitrationCommission}}仲裁委员会申请仲裁。', '\n',
        '第十三条  本合同自双方签字之日起生效。', '\n',
        '\n',
        '甲方（签章）：{{lessorName}}', '\n',
        '法定代表人：{{lessorLegalRep}}', '\n',
        '联系电话：{{lessorPhone}}', '\n',
        '日期：{{signDateCn}}', '\n',
        '\n',
        '乙方（签章）：{{lesseeName}}', '\n',
        '姓名：{{contactName}}', '\n',
        '身份证：{{idCardNo}}', '\n',
        '联系电话：{{contactPhone}}', '\n',
        '日期：{{signDateCn}}'
    ),
    '广州市昌记供应链有限公司',
    '广州市花都区炭步镇茶塘路5号',
    '仓配',
    1,
    1, 'system', NOW(), 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM ct_contract_template
    WHERE deleted = 0 AND name = '租赁合同（注册公司标准模板）'
);
