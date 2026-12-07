-- V176: 园区公文管理全面升级（4大业务分类 + 固定模板库 + 红头/文号规则配置 + 线下拖拽自动编号归档）
-- 1. 扩展 oa_document 支持 4 大分类(TENANT_OUT/INTERNAL/TENANT_IN/GOV_IN)、来源模式(ONLINE/OFFLINE)、主送对象、对方原文号、模板/印章/红头关联
-- 2. 新增 oa_document_config 配置表（默认红头与落款：DIPARK数智云仓产业园物业服务中心）
-- 3. 新增 oa_document_template 公文模板表并预置 12 套高频园区规范模板

SET @c1 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'category');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE oa_document ADD COLUMN category VARCHAR(24) NOT NULL DEFAULT ''TENANT_OUT'' COMMENT ''公文分类:TENANT_OUT对租户发文/INTERNAL内部通知/TENANT_IN租户致函/GOV_IN行政收函'' AFTER doc_type', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;

SET @c2 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'source_mode');
SET @s2 := IF(@c2 = 0, 'ALTER TABLE oa_document ADD COLUMN source_mode VARCHAR(16) NOT NULL DEFAULT ''ONLINE'' COMMENT ''录入方式:ONLINE在线起草/OFFLINE线下上传'' AFTER category', 'SELECT 1');
PREPARE st2 FROM @s2; EXECUTE st2; DEALLOCATE PREPARE st2;

SET @c3 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'recipient');
SET @s3 := IF(@c3 = 0, 'ALTER TABLE oa_document ADD COLUMN recipient VARCHAR(200) NULL COMMENT ''主送对象(租户/全体租户/内部部门)'' AFTER from_unit', 'SELECT 1');
PREPARE st3 FROM @s3; EXECUTE st3; DEALLOCATE PREPARE st3;

SET @c4 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'orig_doc_no');
SET @s4 := IF(@c4 = 0, 'ALTER TABLE oa_document ADD COLUMN orig_doc_no VARCHAR(100) NULL COMMENT ''对方原文号(收函选填)'' AFTER recipient', 'SELECT 1');
PREPARE st4 FROM @s4; EXECUTE st4; DEALLOCATE PREPARE st4;

SET @c5 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'template_id');
SET @s5 := IF(@c5 = 0, 'ALTER TABLE oa_document ADD COLUMN template_id BIGINT NULL COMMENT ''使用模板ID'' AFTER orig_doc_no', 'SELECT 1');
PREPARE st5 FROM @s5; EXECUTE st5; DEALLOCATE PREPARE st5;

SET @c6 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'doc_date');
SET @s6 := IF(@c6 = 0, 'ALTER TABLE oa_document ADD COLUMN doc_date DATE NULL COMMENT ''成文/收文日期'' AFTER template_id', 'SELECT 1');
PREPARE st6 FROM @s6; EXECUTE st6; DEALLOCATE PREPARE st6;

SET @c7 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'deadline');
SET @s7 := IF(@c7 = 0, 'ALTER TABLE oa_document ADD COLUMN deadline DATE NULL COMMENT ''处理截止日期(收函选填)'' AFTER doc_date', 'SELECT 1');
PREPARE st7 FROM @s7; EXECUTE st7; DEALLOCATE PREPARE st7;

SET @c8 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'red_header_org');
SET @s8 := IF(@c8 = 0, 'ALTER TABLE oa_document ADD COLUMN red_header_org VARCHAR(128) NULL COMMENT ''红头及落款单位'' AFTER deadline', 'SELECT 1');
PREPARE st8 FROM @s8; EXECUTE st8; DEALLOCATE PREPARE st8;

SET @c9 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'seal_id');
SET @s9 := IF(@c9 = 0, 'ALTER TABLE oa_document ADD COLUMN seal_id BIGINT NULL COMMENT ''电子印章ID(可选)'' AFTER red_header_org', 'SELECT 1');
PREPARE st9 FROM @s9; EXECUTE st9; DEALLOCATE PREPARE st9;

SET @c10 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'reply_to_id');
SET @s10 := IF(@c10 = 0, 'ALTER TABLE oa_document ADD COLUMN reply_to_id BIGINT NULL COMMENT ''关联原收函ID(复函追溯)'' AFTER seal_id', 'SELECT 1');
PREPARE st10 FROM @s10; EXECUTE st10; DEALLOCATE PREPARE st10;

SET @c11 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'oa_document' AND COLUMN_NAME = 'remark');
SET @s11 := IF(@c11 = 0, 'ALTER TABLE oa_document ADD COLUMN remark VARCHAR(500) NULL COMMENT ''备注'' AFTER reply_to_id', 'SELECT 1');
PREPARE st11 FROM @s11; EXECUTE st11; DEALLOCATE PREPARE st11;

-- 兼容旧数据分类回填
UPDATE oa_document
SET category = CASE WHEN doc_type = '收文' THEN 'TENANT_IN' ELSE 'TENANT_OUT' END,
    red_header_org = COALESCE(red_header_org, 'DIPARK数智云仓产业园物业服务中心'),
    doc_date = COALESCE(doc_date, DATE(create_time))
WHERE deleted = 0;

CREATE TABLE IF NOT EXISTS oa_document_config (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    red_header_org    VARCHAR(128) NOT NULL DEFAULT 'DIPARK数智云仓产业园物业服务中心' COMMENT '红头抬头名称',
    sign_org          VARCHAR(128) NOT NULL DEFAULT 'DIPARK数智云仓产业园物业服务中心' COMMENT '落款单位名称',
    prefix_tenant_out VARCHAR(32)  NOT NULL DEFAULT 'DP租发' COMMENT '对租户发文文号前缀',
    prefix_internal   VARCHAR(32)  NOT NULL DEFAULT 'DP内通' COMMENT '内部通知文号前缀',
    prefix_tenant_in  VARCHAR(32)  NOT NULL DEFAULT 'DP租函' COMMENT '租户致函文号前缀',
    prefix_gov_in     VARCHAR(32)  NOT NULL DEFAULT 'DP政函' COMMENT '行政收函文号前缀',
    tenant_id         BIGINT       NOT NULL DEFAULT 1,
    create_by         VARCHAR(32)  NULL,
    create_time       DATETIME     NULL,
    update_by         VARCHAR(32)  NULL,
    update_time       DATETIME     NULL,
    version           INT          NOT NULL DEFAULT 1,
    deleted           TINYINT      NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='园区公文红头与文号规则配置';

INSERT INTO oa_document_config (red_header_org, sign_org, prefix_tenant_out, prefix_internal, prefix_tenant_in, prefix_gov_in, tenant_id, create_by, create_time, version, deleted)
SELECT 'DIPARK数智云仓产业园物业服务中心', 'DIPARK数智云仓产业园物业服务中心', 'DP租发', 'DP内通', 'DP租函', 'DP政函', 1, 'system', NOW(), 1, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_config WHERE deleted = 0);

CREATE TABLE IF NOT EXISTS oa_document_template (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    category          VARCHAR(24)  NOT NULL COMMENT 'TENANT_OUT对租户发文 / INTERNAL内部通知',
    name              VARCHAR(100) NOT NULL COMMENT '模板名称',
    title_template    VARCHAR(200) NOT NULL COMMENT '默认公文标题',
    default_recipient VARCHAR(200) NULL     COMMENT '默认主送对象',
    content_template  TEXT         NOT NULL COMMENT '正文模板内容',
    sort              INT          NOT NULL DEFAULT 10,
    tenant_id         BIGINT       NOT NULL DEFAULT 1,
    create_by         VARCHAR(32)  NULL,
    create_time       DATETIME     NULL,
    update_by         VARCHAR(32)  NULL,
    update_time       DATETIME     NULL,
    version           INT          NOT NULL DEFAULT 1,
    deleted           TINYINT      NOT NULL DEFAULT 0,
    KEY idx_doc_tpl_cat (category, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='园区公文固定模板库';

-- 预置 7 套「对租户发文」模板 + 5 套「内部通知」模板（幂等防重）
INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'TENANT_OUT', '停水/停电/设备检修通知', '关于园区停水停电及设备检修的通知', '园区各承租单位',
'各承租单位：\n\n    因园区设施设备定期维护检修需要，物业服务中心定于【XXXX年XX月XX日 XX:XX 至 XX:XX】对【具体区域/楼栋】实施【停电/停水/电梯维保/消防联动测试】作业。\n\n    一、影响范围：【填写受影响的楼栋/仓区/设备】。\n    二、注意事项：请贵单位提前做好作业排班、设备断电保护及备用蓄水等准备工作，检修期间请勿随意操作相关阀门与配电开关。\n    三、如检修提前完成，将即时恢复供应，不再另行通知。由此带来的不便，敬请谅解！\n\n    如有疑问，请联系园区物业服务中心24小时值班电话：【填写联系电话】。\n\n    特此通知。',
10, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'TENANT_OUT' AND name = '停水/停电/设备检修通知');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'TENANT_OUT', '节假日放假及安全提示', '关于【节日名称】放假安排及园区安全防范的通知', '园区全体租户',
'园区各承租单位：\n\n    【节日名称】将至，为确保节日期间园区安全稳定有序，现将有关事项通知如下：\n\n    一、放假时间：【XXXX年XX月XX日至XX月XX日】，共【X】天，物业服务中心24小时安排专人值班巡查。\n    二、安全自查要求：请各单位在离园前认真检查仓库及办公区域水、电、气总闸关闭情况，严禁电动车及锂电池在室内充电，确保消防通道畅通。\n    三、值班及加班报备：节日期间需正常发货或加班作业的单位，请于【XX月XX日】前向物业服务中心报备留守负责人及联系方式。\n\n    预祝各单位节日愉快、生意兴隆！\n\n    特此通知。',
20, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'TENANT_OUT' AND name = '节假日放假及安全提示');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'TENANT_OUT', '物业/租金/水电费用催告函', '关于限期缴清【XXXX年XX月】租赁及相关费用的催告函', '【填写租户公司全称】',
'【填写租户公司全称】：\n\n    根据双方签署的《园区房屋租赁合同》（合同编号：【填写合同编号】）约定，贵司承租的【填写房号/仓区】截至【XXXX年XX月XX日】尚欠以下费用：\n\n    1、租金：人民币【XXXX.XX】元（所属账期：【XXXX-XX】）；\n    2、物业管理费：人民币【XXXX.XX】元；\n    3、水电及垃圾处理费：人民币【XXXX.XX】元；\n    以上合计人民币【XXXX.XX】元。\n\n    请贵司于收到本函之日起【3】个工作日内（即【XXXX年XX月XX日】前）将上述款项足额汇入合同指定账户，并将付款回单发送至物业财务核销。逾期未缴的，我司将依据合同约定计收违约金并保留采取进一步履约措施的权利。\n\n    感谢贵司的理解与配合！\n\n    特此函告。',
30, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'TENANT_OUT' AND name = '物业/租金/水电费用催告函');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'TENANT_OUT', '消防及安全隐患整改通知书', '消防及安全隐患限期整改通知书', '【填写租户公司全称】',
'【填写租户公司全称】：\n\n    园区物业安全巡查人员于【XXXX年XX月XX日】对贵司承租区域（【填写房号/仓区】）进行安全检查时，发现存在以下安全隐患：\n\n    1、【具体隐患描述，如：货物堆放遮挡消火栓/占用消防通道/私拉乱接电线】；\n    2、【其他隐患描述】。\n\n    上述行为违反了园区安全管理规定及消防法规要求，存在重大安全风险。请贵司务必于【XXXX年XX月XX日】前完成全部整改，并通知物业服务中心现场复查验收。\n\n    如逾期未整改或整改不合格，由此引发的一切安全事故及行政处罚责任均由贵司自行承担。\n\n    特此通知。',
40, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'TENANT_OUT' AND name = '消防及安全隐患整改通知书');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'TENANT_OUT', '合同违约告知函', '关于贵司违反租赁合同约定的告知函', '【填写租户公司全称】',
'【填写租户公司全称】：\n\n    贵司承租本园区【填写房号/仓区】期间，经核实存在以下违约情形：【填写具体违约事实与对应合同条款】。\n\n    现正式向贵司发出书面告知，请于【XXXX年XX月XX日】前予以纠正并书面回复整改结果。逾期未处理的，我司将严格按照双方合同约定追究违约责任。\n\n    特此函告。',
50, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'TENANT_OUT' AND name = '合同违约告知函');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'TENANT_OUT', '退租验收及场地交割通知', '关于【填写租户名称】退租验收及场地交割事项的通知', '【填写租户公司全称】',
'【填写租户公司全称】：\n\n    贵司承租的【填写房号/仓区】租赁期限将于【XXXX年XX月XX日】届满（或按协商日期退租）。为顺利办理退租交割及保证金结算，请配合完成以下事项：\n\n    一、场地腾空与复原：请于【XXXX年XX月XX日】前清空全部货物及杂物，恢复场地、门窗、地面及消防设施完好；\n    二、现场抄表与验收：请提前2个工作日预约物业工程人员现场核对水电底数并签署《退租场地交割确认单》；\n    三、费用结清：结清全部租金、物业费、水电及垃圾费后，我司将按合同约定办理押金退还手续。\n\n    特此通知。',
60, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'TENANT_OUT' AND name = '退租验收及场地交割通知');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'TENANT_OUT', '通用致租户函 / 复函', '关于【填写具体事项】的函', '【填写租户公司全称】',
'【填写租户公司全称】：\n\n    贵司来函（或关于【事项背景】事宜）已收悉。经园区物业服务中心研究，现就相关事项函复/告知如下：\n\n    一、【正文要点一】；\n    二、【正文要点二】。\n\n    如仍有需协调事宜，请随时与物业服务中心联系。\n\n    特此函复。',
70, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'TENANT_OUT' AND name = '通用致租户函 / 复函');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'INTERNAL', '内部工作管理通知', '关于【填写管理事项】的内部通知', '园区各部门、全体员工',
'园区各部门、全体员工：\n\n    为进一步提升园区运营服务水平与规范内部管理，经研究决定，现就【填写事项】通知如下：\n\n    一、执行要求：【填写具体工作标准及分工】；\n    二、实施时间：自【XXXX年XX月XX日】起正式执行；\n    三、监督考核：由【填写责任部门】负责日常检查与落实跟进。\n\n    请各部门认真传达并严格执行。\n\n    特此通知。',
10, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'INTERNAL' AND name = '内部工作管理通知');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'INTERNAL', '园区工作会议纪要', '【XXXX年XX月】园区运营工作例会纪要', '各部门负责人、全体参会人员',
'一、会议时间：【XXXX年XX月XX日 XX:XX】\n二、会议地点：【填写会议室】\n三、主持人：【姓名】    参会人员：【填写参会人员】\n\n四、会议议定事项：\n    1、【事项一及责任人、完成时限】；\n    2、【事项二及责任人、完成时限】；\n    3、【事项三及责任人、完成时限】。\n\n五、工作要求：\n    请各责任部门对照议定事项抓紧落实，下次例会逐项通报进展。',
20, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'INTERNAL' AND name = '园区工作会议纪要');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'INTERNAL', '排班与值班调整通知', '关于【月份/节假日】值班及排班安排的通知', '安保部、工程部、客服部全体员工',
'各相关部门：\n\n    结合园区近期运营与安保工作实际，现对【XXXX年XX月】排班及值班安排明确如下：\n\n    一、排班原则：严格执行交接班制度，确保24小时在岗履职；\n    二、重点巡查：加强防火门、配电房、消控室及夜间车辆进出查验；\n    三、应急联络：遇突发事件须第一时间上报当班主管并按预案处置。\n\n    具体排班表详见系统「员工管理 → 排班表」模块，请按时到岗。',
30, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'INTERNAL' AND name = '排班与值班调整通知');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'INTERNAL', '安全/卫生专项检查通报', '关于【月份/专项名称】园区安全与环境专项检查情况的通报', '园区各部门',
'各部门：\n\n    【XXXX年XX月XX日】，园区运营团队组织开展了【专项检查名称】，现将检查情况通报如下：\n\n    一、总体情况：【简要概述检查覆盖范围与亮点】；\n    二、存在问题：【列出待整改项及对应责任区域】；\n    三、整改要求：请相关责任人于【XXXX年XX月XX日】前完成闭环整改并拍照上传系统复核。\n\n    特此通报。',
40, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'INTERNAL' AND name = '安全/卫生专项检查通报');

INSERT INTO oa_document_template (category, name, title_template, default_recipient, content_template, sort, tenant_id, create_by, create_time, version, deleted)
SELECT 'INTERNAL', '通用内部通告', '关于【填写主题】的通告', '全体员工',
'全体员工：\n\n    【填写通告正文内容】。\n\n    特此通告。',
50, 1, 'system', NOW(), 1, 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM oa_document_template WHERE deleted = 0 AND category = 'INTERNAL' AND name = '通用内部通告');
