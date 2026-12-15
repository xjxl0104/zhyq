-- V193 园区增值（多种经营/增值创收）可自由扩展看板模块
-- 1) vas_project: 增值项目目录（预置 13 项，支持页面自由新增/排序/启停/标记空置待招）
-- 2) vas_monthly_record: 各项目月度收支与经营指标汇总（支持外部系统月报填报、本系统光伏差价自动同步及外部 API 推送）
-- 3) 挂载左侧「园区运营 -> 园区增值」菜单（/ops/value-added）

CREATE TABLE IF NOT EXISTS vas_project (
    id              BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    code            VARCHAR(32)   NOT NULL COMMENT '项目编码（唯一）',
    name            VARCHAR(100)  NOT NULL COMMENT '增值项目名称',
    category        VARCHAR(32)   NOT NULL DEFAULT 'OTHER' COMMENT '分类：VENUE=场地承包 / TRAFFIC=流量计量分成 / ENERGY_SPREAD=能源差价 / COMMISSION=佣金服务 / OTHER=其他',
    data_source     VARCHAR(32)   NOT NULL DEFAULT 'EXTERNAL_MANUAL' COMMENT '数据来源：EXTERNAL_MANUAL=外部系统月报 / INTERNAL_SOLAR=水电账期光伏差价自动同步 / EXTERNAL_API=外部接口同步',
    op_status       VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE' COMMENT '经营状态：ACTIVE=在营 / VACANT=空置待招 / DISABLED=停用',
    partner_name    VARCHAR(128)  NULL     COMMENT '合作方 / 承包方 / 外部系统名称',
    metric_label    VARCHAR(64)   NULL     COMMENT '核心业务指标名称（如：车次、过磅吨位、充电度数）',
    metric_unit     VARCHAR(24)   NULL     COMMENT '业务指标单位（如：次、吨、度、笔）',
    annual_target   DECIMAL(14,2) NOT NULL DEFAULT 0.00 COMMENT '年度创收目标(元)',
    sort_order      INT           NOT NULL DEFAULT 100 COMMENT '排序号',
    remark          VARCHAR(500)  NULL     COMMENT '备注说明',
    tenant_id       BIGINT        NOT NULL DEFAULT 1,
    create_by       VARCHAR(64)   NULL,
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)   NULL,
    update_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version         INT           NOT NULL DEFAULT 0,
    deleted         TINYINT       NOT NULL DEFAULT 0,
    INDEX idx_vas_project_code (code),
    INDEX idx_vas_project_status (op_status, sort_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='园区增值项目目录（可自由扩展）';

CREATE TABLE IF NOT EXISTS vas_monthly_record (
    id              BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    project_id      BIGINT        NOT NULL COMMENT '关联 vas_project.id',
    period          VARCHAR(7)    NOT NULL COMMENT '所属月份 yyyy-MM',
    revenue         DECIMAL(14,2) NOT NULL DEFAULT 0.00 COMMENT '本月创收/收入(元)',
    cost            DECIMAL(14,2) NOT NULL DEFAULT 0.00 COMMENT '本月成本/支出(元)',
    net_profit      DECIMAL(14,2) NOT NULL DEFAULT 0.00 COMMENT '本月净收益(元)=收入-成本',
    metric_value    DECIMAL(14,2) NULL     COMMENT '核心业务指标数值（如车次/度数/吨位）',
    source_type     VARCHAR(24)   NOT NULL DEFAULT 'MANUAL' COMMENT '来源：MANUAL=手工月报 / AUTO_SOLAR=光伏同步 / API=外部推送',
    remark          VARCHAR(500)  NULL     COMMENT '月度说明/对账备注',
    tenant_id       BIGINT        NOT NULL DEFAULT 1,
    create_by       VARCHAR(64)   NULL,
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)   NULL,
    update_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version         INT           NOT NULL DEFAULT 0,
    deleted         TINYINT       NOT NULL DEFAULT 0,
    INDEX idx_vas_record_period (period),
    INDEX idx_vas_record_project_period (project_id, period)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='园区增值月度收支与经营指标';

-- 预置 13 项园区增值业务（幂等插入）
INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-01', '小卖部', 'VENUE', 'EXTERNAL_MANUAL', 'ACTIVE', '独立小卖部系统', '月度流水', '元', 0, 10, '小卖部独立系统月度看板汇总'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-01' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-02', '电梯广告', 'VENUE', 'EXTERNAL_MANUAL', 'VACANT', '', '点位数', '个', 0, 20, '当前空置待招'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-02' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-03', '停车管理', 'TRAFFIC', 'EXTERNAL_MANUAL', 'ACTIVE', '独立停车场系统', '入场车次', '次', 0, 30, '停车场独立系统月度汇总'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-03' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-04', '光伏电费差价', 'ENERGY_SPREAD', 'INTERNAL_SOLAR', 'ACTIVE', '园区水电账期自动核算', '光伏用电量', '度', 0, 40, '支持一键从水电费账期自动同步光伏用电量与单价差价'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-04' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-05', '食堂经营', 'VENUE', 'EXTERNAL_MANUAL', 'VACANT', '', '档口数', '个', 0, 50, '当前空置待招'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-05' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-06', '地磅管理', 'TRAFFIC', 'EXTERNAL_MANUAL', 'ACTIVE', '独立地磅系统', '过磅车次', '次', 0, 60, '地磅独立系统月度汇总'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-06' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-07', '快递柜', 'VENUE', 'EXTERNAL_MANUAL', 'ACTIVE', '快递柜合作方', '柜体数', '组', 0, 70, '快递柜场地/分成收益'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-07' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-08', '外墙广告', 'VENUE', 'EXTERNAL_MANUAL', 'VACANT', '', '广告位', '处', 0, 80, '当前空置待招'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-08' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-09', '其他介绍费（保险、消杀）', 'COMMISSION', 'EXTERNAL_MANUAL', 'ACTIVE', '合作服务商', '成单笔数', '笔', 0, 90, '保险、消杀等增值介绍费汇总'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-09' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-10', '室外充电桩', 'TRAFFIC', 'EXTERNAL_MANUAL', 'ACTIVE', '独立充电桩系统', '充电电量', '度', 0, 100, '室外充电桩独立系统月度汇总'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-10' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-11', '四害消杀', 'COMMISSION', 'EXTERNAL_MANUAL', 'ACTIVE', '消杀服务商', '服务频次', '次', 0, 110, '园区四害消杀增值服务'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-11' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-12', '园区充电桩', 'TRAFFIC', 'EXTERNAL_MANUAL', 'ACTIVE', '独立充电桩系统', '充电电量', '度', 0, 120, '园区充电桩独立系统月度汇总'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-12' AND deleted = 0);

INSERT INTO vas_project (code, name, category, data_source, op_status, partner_name, metric_label, metric_unit, annual_target, sort_order, remark)
SELECT 'VAS-13', '鑫晨卫生间', 'VENUE', 'EXTERNAL_MANUAL', 'ACTIVE', '鑫晨', '月度结算', '月', 0, 130, '鑫晨卫生间场地/配套增值项'
WHERE NOT EXISTS (SELECT 1 FROM vas_project WHERE code = 'VAS-13' AND deleted = 0);

-- 菜单挂在「园区运营」下，默认授权 admin 及已有「缴费汇总」权限的角色
INSERT INTO sys_menu (parent_id, name, type, path, component, icon, sort, visible, status, tenant_id, create_by, create_time, version, deleted)
SELECT COALESCE((SELECT parent_id FROM sys_menu WHERE path = '/app/center' AND deleted = 0 ORDER BY id LIMIT 1), 0),
       '园区增值', 2, '/ops/value-added', 'ops/ValueAddedHub', 'TrendCharts', 12, 1, 1, 1, 'system', NOW(), 1, 0
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE path = '/ops/value-added' AND deleted = 0);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT r.id, m.id
FROM sys_role r
JOIN sys_menu m ON m.deleted = 0 AND m.path = '/ops/value-added'
WHERE r.deleted = 0
  AND (
      r.code = 'admin'
      OR EXISTS (
          SELECT 1 FROM sys_role_menu rm
          JOIN sys_menu sm ON sm.id = rm.menu_id AND sm.deleted = 0
          WHERE rm.role_id = r.id AND sm.path = '/energy/summary'
      )
  )
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.id AND x.menu_id = m.id);
