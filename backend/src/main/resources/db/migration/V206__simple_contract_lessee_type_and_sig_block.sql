-- V206: 简易合同支持乙方主体类型（个人 / 公司）动态签章区 + 标准模板升级为 [[签章区]] 双栏正规排版
-- 全程幂等，不影响任何已有合同记录
-- ---------------------------------------------------------------------------

-- 1) ct_simple_contract 幂等新增 lessee_type 字段（PERSONAL=个人，COMPANY=公司）
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ct_simple_contract' AND COLUMN_NAME = 'lessee_type');
SET @s := IF(@c = 0, 'ALTER TABLE ct_simple_contract ADD COLUMN lessee_type VARCHAR(16) NOT NULL DEFAULT ''PERSONAL'' COMMENT ''乙方主体类型:PERSONAL个人 COMPANY公司'' AFTER company_name', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 2) 智能回填已有数据：已填信用代码或名称含公司/商行/中心等企业后缀的自动标记为 COMPANY
UPDATE ct_simple_contract
SET lessee_type = 'COMPANY'
WHERE deleted = 0
  AND lessee_type = 'PERSONAL'
  AND (
    (credit_code IS NOT NULL AND TRIM(credit_code) <> '')
    OR company_name LIKE '%公司%'
    OR company_name LIKE '%企业%'
    OR company_name LIKE '%商行%'
    OR company_name LIKE '%中心%'
    OR company_name LIKE '%经营部%'
    OR company_name LIKE '%工作室%'
    OR company_name LIKE '%事务所%'
  );

-- 3) 幂等升级预置《租赁合同（注册公司标准模板）》的签章段落为 [[签章区]]（双栏正规排版，自动区分个人/公司）
UPDATE ct_contract_template
SET content = CONCAT(
    SUBSTRING_INDEX(content, '甲方（签章）：', 1),
    '[[签章区]]'
)
WHERE deleted = 0
  AND name = '租赁合同（注册公司标准模板）'
  AND content IS NOT NULL
  AND content LIKE '%甲方（签章）：%'
  AND content NOT LIKE '%[[签章区]]%';
