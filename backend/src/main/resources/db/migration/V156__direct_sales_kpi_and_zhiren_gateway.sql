-- =====================================================================
-- V156 自聘直营双角色五档薪酬（D1~D5拆80:20 / M1~M5岗薪+管理绩效补）、过程管理与「知人」HR网关底座
-- 设计约束：纯新增独立扩展表，零 ALTER 存量表，统一 utf8mb4_general_ci，预置10档薪酬标准种子。
-- =====================================================================

CREATE TABLE IF NOT EXISTS crm_promoter_track_ext (
    promoter_id       BIGINT       NOT NULL PRIMARY KEY COMMENT '1:1 关联 crm_promoter.id',
    tenant_id         BIGINT       NOT NULL DEFAULT 1,
    staff_track       VARCHAR(32)  NOT NULL DEFAULT 'EXT_P' COMMENT 'EXT_P(外部合作P1~P4)/P0_STAFF(驻仓经理)/INT_D(自聘业务)/INT_M(自聘经理)',
    direct_grade      VARCHAR(16)  NULL COMMENT '自聘档级: D1~D5 或 M1~M5',
    internal_owner_id BIGINT       NULL COMMENT '外部P1~P4强制绑定的内部归口责任人(M或D3+) promoter_id, 100%零孤儿',
    mentor_p4_id      BIGINT       NULL COMMENT '独立建制新P4的直属原孵化P4 ID(严格限1层)',
    sys_user_id       BIGINT       NULL COMMENT '自聘员工关联后台 sys_user.id(用于防挂外部亲友号互斥校验)',
    zhiren_emp_no     VARCHAR(64)  NULL COMMENT '集团统一「知人(Zhiren)」HR系统员工工号',
    zhiren_dept_id    VARCHAR(64)  NULL COMMENT '集团知人系统部门ID',
    employment_status VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE(在岗)/RESIGNED(已离职,触发归口自动移交)/BANNED(违纪飞单封禁)',
    updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_zhiren_emp_no (zhiren_emp_no),
    KEY idx_internal_owner (internal_owner_id, staff_track)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='双轨身份、外部零孤儿归口绑定与集团知人工号映射表';

CREATE TABLE IF NOT EXISTS crm_direct_grade_rule (
    grade_code            VARCHAR(16)   NOT NULL PRIMARY KEY COMMENT 'D1~D5 / M1~M5',
    role_type             VARCHAR(16)   NOT NULL COMMENT 'D(直营业务:80%基本+20%过程绩) / M(直营经理:固定岗薪+管理绩效补贴)',
    tier_level            INT           NOT NULL COMMENT '1~5档',
    base_pay              DECIMAL(18,2) NOT NULL COMMENT '固定基本保障岗薪(人民币元/月,不受客户欠款影响正常发放)',
    kpi_base_pay          DECIMAL(18,2) NOT NULL COMMENT '月度过程/管理考核绩效基数(人民币元/月: 业务20% / 经理2k~4k管理补贴)',
    total_fixed_pay       DECIMAL(18,2) NOT NULL COMMENT '月度满额固薪合计(人民币元/月)',
    min_q_daily_orders    INT           NOT NULL COMMENT '季度实收折算日均标单门槛(单/天)',
    pure_direct_exempt_orders INT       NOT NULL DEFAULT 0 COMMENT '业务D纯直拓1.5倍免外部P1人数门槛(单/天)',
    min_active_sub_cnt    INT           NOT NULL DEFAULT 0 COMMENT '业务D需活跃P1人数 / 经理M需直管在岗D人数',
    min_senior_sub_cnt    INT           NOT NULL DEFAULT 0 COMMENT '经理M需包含D2+/D3+骨干人数'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='自聘业务D1~D5与直营经理M1~M5五档薪酬及季度定级标准字典';

INSERT INTO crm_direct_grade_rule
    (grade_code, role_type, tier_level, base_pay, kpi_base_pay, total_fixed_pay, min_q_daily_orders, pure_direct_exempt_orders, min_active_sub_cnt, min_senior_sub_cnt)
VALUES
    ('D1', 'D', 1, 4000.00, 1000.00, 5000.00, 1500,  2250,  0,  0),
    ('D2', 'D', 2, 4480.00, 1120.00, 5600.00, 3500,  5000,  2,  0),
    ('D3', 'D', 3, 5040.00, 1260.00, 6300.00, 7000,  10000, 5,  0),
    ('D4', 'D', 4, 5680.00, 1420.00, 7100.00, 11000, 16000, 8,  0),
    ('D5', 'D', 5, 6400.00, 1600.00, 8000.00, 16000, 24000, 12, 0),
    ('M1', 'M', 1, 4000.00, 2000.00, 6000.00, 10000, 0,     2,  0),
    ('M2', 'M', 2, 4500.00, 2500.00, 7000.00, 22000, 0,     4,  2),
    ('M3', 'M', 3, 5000.00, 3000.00, 8000.00, 38000, 0,     6,  3),
    ('M4', 'M', 4, 5500.00, 3500.00, 9000.00, 58000, 0,     8,  4),
    ('M5', 'M', 5, 6000.00, 4000.00, 10000.00,80000, 0,     10, 5)
ON DUPLICATE KEY UPDATE
    base_pay = VALUES(base_pay),
    kpi_base_pay = VALUES(kpi_base_pay),
    total_fixed_pay = VALUES(total_fixed_pay);

CREATE TABLE IF NOT EXISTS crm_visit_checkin (
    id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    promoter_id        BIGINT        NOT NULL COMMENT '外勤打卡自聘业务员ID',
    customer_name      VARCHAR(128)  NOT NULL COMMENT '拜访目标企业名称',
    lbs_address        VARCHAR(255)  NOT NULL COMMENT '高德逆地理定位地址',
    lbs_distance_m     INT           NOT NULL DEFAULT 0 COMMENT '与目标企业围栏偏差米数(>500m标记异常不计有效分)',
    photo_watermark_url VARCHAR(500) NOT NULL COMMENT '实时门头水印照片URL',
    visit_summary      VARCHAR(1000) NOT NULL COMMENT '结构化拜访纪要(预估日单量/现仓痛点)',
    co_manager_id      BIGINT        NULL COMMENT '师徒同场联合陪访直营经理ID',
    co_confirmed       TINYINT       NOT NULL DEFAULT 0 COMMENT '经理同场确认状态: 0无/待确认 1已同场确认(计入经理月度8次陪访指标)',
    mgr_comment        VARCHAR(500)  NULL COMMENT '直营经理批阅点评内容',
    mgr_comment_at     DATETIME(3)   NULL COMMENT '经理批阅时间(考核48h内批阅率>=90%)',
    checkin_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_visit_promoter_month (promoter_id, checkin_at),
    KEY idx_visit_comgr (co_manager_id, checkin_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='小程序LBS外勤真拜访签到、师徒联合陪访与48h批阅留痕表';

CREATE TABLE IF NOT EXISTS crm_direct_monthly_kpi (
    id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    eval_month         VARCHAR(16)   NOT NULL COMMENT '考核月份 YYYY-MM',
    promoter_id        BIGINT        NOT NULL COMMENT '自聘员工ID',
    grade_code         VARCHAR(16)   NOT NULL COMMENT '当月执行档级 D1~D5 / M1~M5',
    metric1_score      DECIMAL(6,2)  NOT NULL DEFAULT 0.00 COMMENT '指标一得分(满分40: 业务24次拜访 / 经理团队执行率)',
    metric2_score      DECIMAL(6,2)  NOT NULL DEFAULT 0.00 COMMENT '指标二得分(满分35: 业务30min首响+建档 / 经理8次陪访+48h批阅)',
    metric3_score      DECIMAL(6,2)  NOT NULL DEFAULT 0.00 COMMENT '指标三得分(满分25: 业务报价带看+拓P1 / 经理团队破零率+零飞单)',
    fly_order_veto     TINYINT       NOT NULL DEFAULT 0 COMMENT '私飞单一票否决标志: 1则总分与系数强制归0',
    total_score        DECIMAL(6,2)  NOT NULL DEFAULT 0.00 COMMENT '月度过程考核总分(0~100)',
    kpi_grade          VARCHAR(16)   NOT NULL DEFAULT 'A' COMMENT 'A(>=85)/B(70~84)/C(60~69)/D(<60)',
    kpi_coeff          DECIMAL(6,4)  NOT NULL DEFAULT 1.0000 COMMENT '兑现系数 K_kpi: A=1.00, B=score/100, C=0.50, D=0.00',
    locked_at          DATETIME(3)   NULL COMMENT '每月5日审定锁单时间',
    zhiren_sync_status VARCHAR(32)   NOT NULL DEFAULT 'LOCAL_ONLY' COMMENT 'LOCAL_ONLY(一期本地闭环)/PUSHED_OK/PUSH_FAILED',
    raw_evidence_json  JSON          NULL COMMENT 'L3过程分明细证据快照',
    UNIQUE KEY uk_direct_kpi_month (eval_month, promoter_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='自聘月度业务20%过程绩与经理管理补贴KPI核定表';

CREATE TABLE IF NOT EXISTS crm_direct_payroll_bill (
    id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL DEFAULT 1,
    pay_month          VARCHAR(16)   NOT NULL COMMENT '发薪所属月份 YYYY-MM',
    promoter_id        BIGINT        NOT NULL COMMENT '自聘员工ID',
    zhiren_emp_no      VARCHAR(64)   NULL COMMENT '集团知人工号',
    grade_code         VARCHAR(16)   NOT NULL COMMENT '档级 D1~D5 / M1~M5',
    base_pay           DECIMAL(18,2) NOT NULL COMMENT '固定基本保障岗薪(元)',
    process_kpi_pay    DECIMAL(18,2) NOT NULL COMMENT '实得月度过程/管理绩效 = kpi_base_pay * K_kpi(元)',
    pool1_paid_pay     DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '已实收解冻池一提成及归口津贴(元)',
    pool2_paid_pay     DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '已实收解冻池二溢价提成(元)',
    unpaid_hold_amount DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '货主未回款暂挂起提成额(不垫资,回款后并入下期)',
    total_payable      DECIMAL(18,2) NOT NULL COMMENT '本月工资单应发税前总额(元)',
    hr_provider        VARCHAR(32)   NOT NULL DEFAULT 'LOCAL' COMMENT 'LOCAL / ZHIREN',
    zhiren_sync_status VARCHAR(32)   NOT NULL DEFAULT 'LOCAL_READY' COMMENT 'LOCAL_READY / SYNCED / FAILED',
    zhiren_trace_id    VARCHAR(64)   NULL COMMENT '推送知人算薪中心幂等流水号',
    created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_direct_payroll (pay_month, promoter_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='自聘四项合算工资表与集团知人系统推送台账';
