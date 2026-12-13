package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.action.ActionPieceworkMappers;
import com.zhyq.park.marketing.mapper.MktPositionMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 第十四章 14.2 节全部服务端门禁「真实 SQL 建表 + 零 Mock MyBatis 穿透」集成测试（T92 + 第四批收尾验证）。
 * 直接将 V155–158、V180–181 真实迁移脚本加载至内存 SQL 引擎（MySQL 兼容模式），通过真实 SqlSession 读写营销扩展表。
 */
@DisplayName("第14.2节全量服务端门禁：V138~V141真实SQL建表零Mock穿透与第四批收尾集成测试")
class V3Section14RealSqlGateIntegrationTest {

    private static SqlSessionFactory sqlSessionFactory;
    private static JdbcTemplate jdbcTemplate;
    private SqlSession session;

    @BeforeAll
    static void bootRealDatabaseWithMarketingMigrations() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:v3_real_sql_gate;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");

        jdbcTemplate = new JdbcTemplate(ds);

        // 加载并执行真实的 V155–158、V180–181、V185–186 迁移脚本（转换为标准兼容 DDL 执行真实物理建表与唯一键约束）
        for (String mig : List.of(
                "V155__wh_service_score_and_anti_poach.sql",
                "V156__master_contract_multi_wh_claim.sql",
                "V157__direct_sales_kpi_and_zhiren_gateway.sql",
                "V158__contract_plan_kpi_appeal_and_device_guard.sql",
                "V180__v31_fixed_delta_zhiren_outbox_and_convergence.sql",
                "V181__v31_action_piecework_tables.sql",
                "V185__warehouse_monthly_score_eval.sql",
                "V186__contract_sub_warehouse_self_warehouse.sql"
        )) {
            String rawSql = Files.readString(Path.of("src/main/resources/db/migration", mig));
            String normalized = normalizeMysqlDdlForEmbeddedSql(rawSql);
            for (String stmt : normalized.split(";")) {
                String trimmed = stmt.trim();
                if (!trimmed.isEmpty()) {
                    jdbcTemplate.execute(trimmed);
                }
            }
        }

        // 建立存量 crm_position 与 crm_promoter 完整列结构供 T07/T08 真实 SQL 验证
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS crm_position (id BIGINT AUTO_INCREMENT PRIMARY KEY, code VARCHAR(32), name VARCHAR(64), level INT DEFAULT 1, promote_amount DECIMAL(18,2), promote_orders INT, demote_enabled INT DEFAULT 0, sort INT DEFAULT 1, status INT DEFAULT 1, remark VARCHAR(255), project_id BIGINT DEFAULT 1, tenant_id BIGINT DEFAULT 1, create_by VARCHAR(64), create_time DATETIME, update_by VARCHAR(64), update_time DATETIME, version INT DEFAULT 0, deleted INT DEFAULT 0)");
        jdbcTemplate.execute("INSERT INTO crm_position(code, name, deleted) VALUES ('P0','旧驻仓员',0),('P1','银牌合伙人',0),('P4','钻石合伙人',0)");
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS crm_promoter (id BIGINT AUTO_INCREMENT PRIMARY KEY, openid VARCHAR(64), unionid VARCHAR(64), phone VARCHAR(32), name VARCHAR(64), avatar VARCHAR(255), invite_code VARCHAR(32), parent_id BIGINT, path VARCHAR(255), position_code VARCHAR(32), position_since DATETIME, status INT DEFAULT 1, is_internal INT DEFAULT 0, agreement_version VARCHAR(32), agreed_at DATETIME, id_verified INT DEFAULT 0, bind_time DATETIME, invite_deadline DATETIME, last_login DATETIME, register_ip VARCHAR(64), device_id VARCHAR(64), source VARCHAR(32), remark VARCHAR(255), project_id BIGINT DEFAULT 1, tenant_id BIGINT DEFAULT 1, create_by VARCHAR(64), create_time DATETIME, update_by VARCHAR(64), update_time DATETIME, version INT DEFAULT 0, deleted INT DEFAULT 0)");
        jdbcTemplate.execute("INSERT INTO crm_promoter(id, tenant_id, name, phone, position_code, status, deleted) VALUES (801, 1, '历史外部顾问A', '13900010001', 'P1', 1, 0), (802, 1, '历史外部总监B', '13900010002', 'P4', 1, 0)");

        MybatisSqlSessionFactoryBean factoryBean = new MybatisSqlSessionFactoryBean();
        factoryBean.setDataSource(ds);
        com.baomidou.mybatisplus.core.MybatisConfiguration cfg = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        cfg.setMapUnderscoreToCamelCase(true);
        cfg.addMapper(ActionPieceworkMappers.ActionPieceRuleMapper.class);
        cfg.addMapper(MktPositionMapper.class);
        cfg.addMapper(MktPromoterMapper.class);
        for (Class<?> inner : V3Mappers.class.getDeclaredClasses()) {
            if (inner.isInterface()) {
                cfg.addMapper(inner);
            }
        }
        factoryBean.setConfiguration(cfg);
        sqlSessionFactory = factoryBean.getObject();
    }

    private static String normalizeMysqlDdlForEmbeddedSql(String sql) {
        StringBuilder clean = new StringBuilder();
        for (String line : sql.split("\n")) {
            String t = line.trim();
            if (t.startsWith("--") || t.isEmpty()) continue;
            clean.append(line).append("\n");
        }
        return clean.toString()
                .replaceAll("(?i)ON UPDATE CURRENT_TIMESTAMP(\\(\\d+\\))?", "")
                .replaceAll("(?i)COMMENT\\s*=\\s*'[^']*'", "")
                .replaceAll("(?i)COMMENT\\s+'[^']*'", "")
                .replaceAll("(?i)ENGINE=InnoDB[^;]*", "");
    }

    @Test
    void queriesAllSixRealActionRulesIncludingTheLbsFlag() {
        var rules = session.getMapper(ActionPieceworkMappers.ActionPieceRuleMapper.class).selectList(null);
        assertEquals(6, rules.size());
        for (var rule : rules) {
            assertEquals("S3".equals(rule.getStageCode()) ? 1 : 0, rule.getRequireLbs500m());
        }
    }

    @BeforeEach
    void openSession() {
        session = sqlSessionFactory.openSession(true);
    }

    @AfterEach
    void closeSession() {
        if (session != null) session.close();
    }

    @Test
    @DisplayName("1. 零Mock真SQL穿透：云仓四关准入初始化 -> S级服务分落库 -> P4工分年改2次锁 -> 多仓合并日结 -> 15号解冻 -> 跨月冲红")
    void fullLifecycleRealSqlZeroMockPenetration() {
        var whExtMapper = session.getMapper(V3Mappers.WarehouseDispatchExtMapper.class);
        var whScoreMapper = session.getMapper(V3Mappers.WarehouseMonthlyScoreMapper.class);
        var showingMapper = session.getMapper(V3Mappers.WhInquiryShowingMapper.class);
        var contractExtMapper = session.getMapper(V3Mappers.ContractV3ExtMapper.class);
        var subWhMapper = session.getMapper(V3Mappers.ContractSubWarehouseMapper.class);
        var claimMapper = session.getMapper(V3Mappers.WarehouseClaimMapper.class);
        var ledgerMapper = session.getMapper(V3Mappers.CommissionV3LedgerMapper.class);
        var trackExtMapper = session.getMapper(V3Mappers.PromoterTrackExtMapper.class);
        var visitMapper = session.getMapper(V3Mappers.VisitCheckinMapper.class);
        var planMapper = session.getMapper(V3Mappers.ContractCommissionPlanMapper.class);
        var appealMapper = session.getMapper(V3Mappers.DirectKpiAppealReviewMapper.class);
        var mutexMapper = session.getMapper(V3Mappers.InternalDeviceMutexGuardMapper.class);
        var promoterMapper = session.getMapper(MktPromoterMapper.class);

        MktV3PersistenceService persistence = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbcTemplate);
        MktV3DailyAccrualService accrual = new MktV3DailyAccrualService(
                contractExtMapper, subWhMapper, ledgerMapper, persistence);
        MktV3ContractAndLifecycleService lifecycle = new MktV3ContractAndLifecycleService(
                contractExtMapper, subWhMapper, whExtMapper, claimMapper,
                showingMapper, ledgerMapper, trackExtMapper, promoterMapper, persistence);
        MktV3OpsSlaAndZhirenGatewayService opsSla = new MktV3OpsSlaAndZhirenGatewayService(whExtMapper, persistence);

        // 1) T34 云仓四关准入硬门禁：少于 3 笔测试单拦截；过四关且实缴 10 万保证金后真实写入 crm_warehouse_dispatch_ext 赋 A 级 85 分
        assertThrows(BizException.class, () -> opsSla.activateWarehouseAfterFourGates(
                301L, true, true, 2, true, true, new BigDecimal("100000")));
        V3Entities.WarehouseDispatchExt wh301 = opsSla.activateWarehouseAfterFourGates(
                301L, true, true, 3, true, true, new BigDecimal("100000.00"));
        assertEquals("A", wh301.getTierGrade());
        assertEquals(new BigDecimal("85.00"), whExtMapper.selectById(301L).getServiceScore());

        // 2) T35 大促豁免与瞒报扣满20分真实落库 crm_warehouse_monthly_score
        var promoScore = opsSla.collectAndEvaluateMonthlyScore(
                301L, "2026-11", new BigDecimal("0.9750"), new BigDecimal("1.50"),
                new BigDecimal("0.9980"), 0, false, new BigDecimal("0.9600"), 0, true);
        assertEquals("S", promoScore.tierGrade());
        assertEquals("S", whExtMapper.selectById(301L).getTierGrade());

        // 3) T38 ERP 心跳超 6 小时断连熔断自动将真库 freeze_new_leads 置为 1
        opsSla.checkErpHeartbeat6hOutageAndPause(301L, LocalDateTime.now().minusHours(7), LocalDateTime.now());
        assertEquals(1, whExtMapper.selectById(301L).getFreezeNewLeads());

        // 4) T42 & T44 真库绑定 100% 平台主签合同 + 追加 2 家全国分仓 + P4 工分四道锁
        lifecycle.bindMasterContractV3(5001L, "SETTLE_PARK", new BigDecimal("30000.00"),
                new BigDecimal("1.50"), "SELF", "P4_P2_P1", 601L, null);
        persistence.addSubWarehouseInDb(5001L, 301L, 701L, new BigDecimal("2.50"), new BigDecimal("2.90"), new BigDecimal("1.95"), true);
        persistence.addSubWarehouseInDb(5001L, 302L, 702L, new BigDecimal("2.50"), new BigDecimal("2.70"), new BigDecimal("1.95"), true);

        persistence.saveOrScheduleCommissionPlan(5001L, 802L, "P4_P2_P1",
                Map.of("P1", new BigDecimal("55"), "P2", new BigDecimal("25")), null, YearMonth.of(2026, 11));
        persistence.saveOrScheduleCommissionPlan(5001L, 802L, "P4_P2_P1",
                Map.of("P1", new BigDecimal("50"), "P2", new BigDecimal("25")), "第一次下调含说明", YearMonth.of(2026, 11));
        assertEquals(1, persistence.switchPendingPlansOnMonthFirst("2026-12"));

        jdbcTemplate.update("UPDATE crm_contract_sub_warehouse SET effective_at = ? WHERE contract_id = ?",
                LocalDateTime.of(2026, 11, 1, 0, 0), 5001L);

        // 5) 多仓大件折算(1.5x)真实写入 crm_commission_v3_ledger -> 15 号穿透解冻 -> 跨月冲红
        var sum = accrual.accrueContractDailyShipments(5001L, LocalDate.of(2026, 11, 22), List.of(
                new MktV3DailyAccrualService.WarehouseDailyShipments(301L, 4000, 0, 5, false),
                new MktV3DailyAccrualService.WarehouseDailyShipments(302L, 2000, 0, 2, false)
        ), false);
        assertEquals(9000, sum.totalStdOrders()); // (4000+2000) * 1.50 = 9000 标单

        int released = accrual.releasePaidLedgerForContractMonth(5001L, "2026-11");
        assertTrue(released > 0);
        Long anyLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM crm_commission_v3_ledger WHERE contract_id = 5001 LIMIT 1", Long.class);
        var rev = accrual.recordCrossMonthReversalInDb(anyLedgerId, "2026-12", "真实SQL跨月冲红验证");
        assertTrue(rev.getAmount().signum() < 0);
    }

    @Test
    @DisplayName("2. 第四批收尾门禁真SQL验证：职务字典合规迁移(T07)、孤儿补绑(T08)、杂费剥离(T11)、7天调价锁(T14)、脱敏与知人HMAC(T29/T65)")
    void batch4TailGatesRealSqlVerification() {
        var positionMapper = session.getMapper(MktPositionMapper.class);
        var promoterMapper = session.getMapper(MktPromoterMapper.class);
        var trackExtMapper = session.getMapper(V3Mappers.PromoterTrackExtMapper.class);
        var contractExtMapper = session.getMapper(V3Mappers.ContractV3ExtMapper.class);
        var whExtMapper = session.getMapper(V3Mappers.WarehouseDispatchExtMapper.class);

        MktV3OrderMeteringAndRateGuardService metering = new MktV3OrderMeteringAndRateGuardService(
                positionMapper, promoterMapper, trackExtMapper, contractExtMapper);

        // T07 标准职称迁移（清除“银牌/钻石合伙人”）
        int migrated = metering.migrateStandardPositionDictionary();
        assertTrue(migrated >= 3);
        String p4Title = jdbcTemplate.queryForObject("SELECT name FROM crm_position WHERE code='P4'", String.class);
        assertEquals("招商事业部总监", p4Title);

        // T08 扫描外部无主孤儿账号并批量绑定默认内部归口管家 #601
        int boundCount = metering.scanAndBindOrphanExternalPromoters(601L);
        assertEquals(2, boundCount);
        assertEquals(601L, trackExtMapper.selectById(801L).getInternalOwnerId());

        // T10 & T11 包裹边界过滤 + 五项非单量杂费剥离
        var filtered = metering.filterValidOutboundParcels(List.of(
                new MktV3OrderMeteringAndRateGuardService.RawOutboundParcel("O1", "SF1001", "SHIPPED", 100),
                new MktV3OrderMeteringAndRateGuardService.RawOutboundParcel("O2", "SF1002", "CANCELLED_BEFORE_SHIP", 20),
                new MktV3OrderMeteringAndRateGuardService.RawOutboundParcel("O3", "", "SHIPPED", 15),
                new MktV3OrderMeteringAndRateGuardService.RawOutboundParcel("O4", "SF1004", "RETURNED_AFTER_SHIP", 10)
        ));
        assertEquals(110, filtered.validRawOrders());
        assertEquals(20, filtered.strippedCancelledCount());
        assertEquals(15, filtered.strippedMissingTrackingCount());
        assertEquals(10, filtered.retainedAfterShipReturnedCount());

        BigDecimal pureDeal = metering.stripNonBaseSurchargesToPureDealPrice(
                new BigDecimal("350.00"), new BigDecimal("20.00"), new BigDecimal("15.00"),
                new BigDecimal("10.00"), new BigDecimal("10.00"), new BigDecimal("5.00"), 100);
        assertEquals(new BigDecimal("2.9000"), pureDeal);

        // T14 标准价卡调价未满 7 天对新客拦截，老客永久走签约锁死快照
        LocalDateTime approved = LocalDateTime.of(2026, 11, 20, 10, 0);
        assertEquals(new BigDecimal("2.40"), metering.resolveApplicableStdPriceWith7DayFiling(
                true, new BigDecimal("2.40"), new BigDecimal("2.40"), new BigDecimal("2.80"), approved, approved.plusDays(2)));
        assertThrows(BizException.class, () -> metering.resolveApplicableStdPriceWith7DayFiling(
                false, null, new BigDecimal("2.40"), new BigDecimal("2.80"), approved, approved.plusDays(3)));
        assertEquals(new BigDecimal("2.80"), metering.resolveApplicableStdPriceWith7DayFiling(
                false, null, new BigDecimal("2.40"), new BigDecimal("2.80"), approved, approved.plusDays(8)));

        // T21 识别 P4+P1 空缺 P3/P2 自动隐藏且残差精准等于 100%
        Map<String, Object> plan = metering.buildTopologyAwareCommissionPlan(
                Set.of("P4", "P1"), Map.of("P1", new BigDecimal("68.50")));
        assertEquals("P4_P1", plan.get("topology"));
        @SuppressWarnings("unchecked")
        Map<String, BigDecimal> weights = (Map<String, BigDecimal>) plan.get("weightsPct");
        assertEquals(new BigDecimal("31.50"), weights.get("P4"));

        // T29 云仓端未确认渠道来源拦截 & 未主签强制脱敏 + T65 知人 HMAC 签名 Outbox 队列
        MktV3OpsSlaAndZhirenGatewayService ops = new MktV3OpsSlaAndZhirenGatewayService(whExtMapper, null);
        assertThrows(BizException.class, () -> ops.sanitizeForWarehouseEndpoint(
                Map.of("companyName", "真实企业"), false, false));
        Map<String, Object> masked = ops.sanitizeForWarehouseEndpoint(
                Map.of("companyName", "真实企业", "contactPhone", "13800009999"), false, true);
        assertEquals(true, masked.get("masked"));
        assertEquals("***********", masked.get("contactPhone"));

        var outboxMsg = ops.dispatchOrEnqueueZhirenBill(
                "commission-bill", Map.of("empNo", "ZR-201", "amount", "5100.00"), "secret-key-2026", false);
        assertEquals("QUEUED_OUTBOX_RETRY", outboxMsg.status());
        assertEquals(64, outboxMsg.hmacSignature().length());
        assertEquals(1, ops.pendingZhirenOutboxSize());
    }
}
