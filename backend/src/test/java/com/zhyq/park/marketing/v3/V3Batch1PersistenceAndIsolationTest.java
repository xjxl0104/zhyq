package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.zhyq.park.common.event.DomainEvent;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.setting.BizSettings;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.job.MktUnfreezeJob;
import com.zhyq.park.marketing.listener.MktLeaseCommissionListener;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.service.*;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("第一批高危止血、物理隔离与 V138~V141 真数据库持久层全链路测试")
class V3Batch1PersistenceAndIsolationTest {

    @Mock V3Mappers.WarehouseDispatchExtMapper whExtMapper;
    @Mock V3Mappers.WarehouseMonthlyScoreMapper whScoreMapper;
    @Mock V3Mappers.WhInquiryShowingMapper showingMapper;
    @Mock V3Mappers.ContractV3ExtMapper contractExtMapper;
    @Mock V3Mappers.ContractSubWarehouseMapper subWhMapper;
    @Mock V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    @Mock V3Mappers.PromoterTrackExtMapper trackExtMapper;
    @Mock V3Mappers.VisitCheckinMapper visitMapper;
    @Mock V3Mappers.ContractCommissionPlanMapper planMapper;
    @Mock V3Mappers.DirectKpiAppealReviewMapper appealMapper;
    @Mock V3Mappers.InternalDeviceMutexGuardMapper mutexMapper;
    @Mock JdbcTemplate jdbc;

    @BeforeAll
    static void initLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        Class<?>[] entities = {
                Customer.class,
                V3Entities.WarehouseDispatchExt.class,
                V3Entities.WarehouseMonthlyScore.class,
                V3Entities.WhInquiryShowing.class,
                V3Entities.ContractV3Ext.class,
                V3Entities.ContractSubWarehouse.class,
                V3Entities.WarehouseClaim.class,
                V3Entities.SettlementDispute.class,
                V3Entities.CommissionV3Ledger.class,
                V3Entities.PromoterTrackExt.class,
                V3Entities.DirectGradeRule.class,
                V3Entities.VisitCheckin.class,
                V3Entities.DirectMonthlyKpi.class,
                V3Entities.DirectPayrollBill.class,
                V3Entities.ContractCommissionPlan.class,
                V3Entities.DirectKpiAppealReview.class,
                V3Entities.InternalDeviceMutexGuard.class
        };
        for (Class<?> entity : entities) {
            TableInfoHelper.initTableInfo(assistant, entity);
        }
    }

    @Test
    @DisplayName("1. V155~V158 四份迁移脚本契约审计：零 ALTER TABLE、UTF8MB4_GENERAL_CI、16 张新表齐备")
    void migrationFilesContractAudit() throws IOException {
        Path migDir = Path.of("src/main/resources/db/migration");
        List<String> files = List.of(
                "V155__wh_service_score_and_anti_poach.sql",
                "V156__master_contract_multi_wh_claim.sql",
                "V157__direct_sales_kpi_and_zhiren_gateway.sql",
                "V158__contract_plan_kpi_appeal_and_device_guard.sql"
        );
        StringBuilder allSql = new StringBuilder();
        for (String f : files) {
            Path p = migDir.resolve(f);
            assertTrue(Files.exists(p), "缺少迁移文件: " + f);
            String sql = Files.readString(p);
            assertFalse(sql.toUpperCase().contains("ALTER TABLE"), f + " 违反零 ALTER 纯增量建表原则");
            assertTrue(sql.contains("utf8mb4_general_ci"), f + " 必须统一使用 utf8mb4_general_ci");
            allSql.append(sql).append("\n");
        }
        List<String> requiredTables = List.of(
                "crm_warehouse_dispatch_ext", "crm_warehouse_monthly_score", "crm_wh_inquiry_showing",
                "crm_contract_v3_ext", "crm_contract_sub_warehouse", "crm_warehouse_claim",
                "crm_settlement_dispute", "crm_commission_v3_ledger", "crm_promoter_track_ext",
                "crm_direct_grade_rule", "crm_visit_checkin", "crm_direct_monthly_kpi",
                "crm_direct_payroll_bill", "crm_contract_commission_plan",
                "crm_direct_kpi_appeal_review", "crm_internal_device_mutex_guard"
        );
        for (String tbl : requiredTables) {
            assertTrue(allSql.toString().contains(tbl), "缺少 V3 扩展表定义: " + tbl);
        }
    }

    @Test
    @DisplayName("2. 高危止血配置契约：生产配置默认关闭 7 天自动解冻与 10 号自动提现，开启云仓严格物理隔离")
    void productionStopBleedingConfigAudit() throws IOException {
        String yml = Files.readString(Path.of("src/main/resources/application.yml"));
        assertTrue(yml.contains("time-based-unfreeze-enabled: ${ZHYQ_MKT_TIME_UNFREEZE_ENABLED:false}"));
        assertTrue(yml.contains("auto-withdraw-enabled: ${ZHYQ_MKT_AUTO_WITHDRAW_ENABLED:false}"));
        assertTrue(yml.contains("strict-cloud-isolation: ${ZHYQ_MKT_V3_STRICT_ISOLATION:true}"));

        MktCommissionService mockComm = Mockito.mock(MktCommissionService.class);
        MktUnfreezeJob prodJob = new MktUnfreezeJob(mockComm, false);
        assertFalse(prodJob.isTimeBasedUnfreezeEnabled());
        prodJob.run();
        verify(mockComm, never()).unfreezeDue(any());
    }

    @Test
    @DisplayName("3. 物理隔离守卫：开启 strictCloudIsolation 后拦截物业租赁计佣与 serviceType=4 厂房报备")
    void strictCloudIsolationBlocksParkLeaseAndReferralType4() {
        MktCommissionService comm = mock(MktCommissionService.class);
        MktLeaseCommissionListener listener = new MktLeaseCommissionListener(
                null, null, null, null, null, null, null, comm, null, null, null, null);
        listener.setStrictCloudIsolation(true);
        listener.onContractApproved(new DomainEvent.ContractApproved(9001L, "CT-9001", 100L, 1L, LocalDateTime.now()));
        verifyNoInteractions(comm);

        CustomerMapper customers = mock(CustomerMapper.class);
        MktPromoterMapper promoters = mock(MktPromoterMapper.class);
        BizSettings settings = mock(BizSettings.class);
        MktCustomerIntakeGuard guard = mock(MktCustomerIntakeGuard.class);
        MktReferralService referralService = new MktReferralService(
                customers, promoters, mock(MktLockService.class), settings,
                mock(MktAuditService.class), mock(MktCustomerAssignmentService.class),
                guard, mock(MktCustomerProgressService.class));
        referralService.setStrictCloudIsolation(true);

        MktPromoter p = new MktPromoter();
        p.setId(10L);
        p.setStatus(1);
        p.setTenantId(1L);
        p.setPhone("13900000001");
        when(promoters.selectForUpdate(10L)).thenReturn(p);
        when(settings.getInt("marketing", "daily_referral_cap", 20)).thenReturn(20);
        when(customers.countReferralsSince(eq(10L), any())).thenReturn(0L);
        when(customers.selectCount(any())).thenReturn(0L);

        BizException ex = assertThrows(BizException.class, () -> referralService.create(10L, Map.of(
                "name", "测试厂房租赁企业",
                "phone", "13800009999",
                "serviceType", 4
        )));
        assertTrue(ex.getMessage().contains("物理隔离"));
    }

    @Test
    @DisplayName("4. 自聘 KPI 细节校准：D1 新签 1 客兜底转正、M4/M5 严查 D3+ 骨干数、D3+ 内部管家资格")
    void calibratedDirectKpiAndButlerQualification() {
        // D1 季度日均仅 500 单，但新签有效履约客户 >= 1 家 -> 达标保 D1
        var d1 = V3DirectKpiAndHrEngine.evaluateQuarterlyGradeDetailed(
                "D1", false, 500, 0, 0, 0, 0, 0, 1);
        assertEquals("D1", d1.nextGrade());

        // M 序列单量与直管总人数(8人)够 M4，但仅有 4 名 D2+ (只有 1 名 D3+) -> 只能核定到 M3，不能升 M4
        var cappedAtM3 = V3DirectKpiAndHrEngine.evaluateQuarterlyGradeDetailed(
                "M3", false, 160_000, 0, 0, 8, 4, 1, 0);
        assertEquals("M3", cappedAtM3.nextGrade());
        // 补齐 4 名 D3+ 骨干后 -> 核定 M4
        var fullM4 = V3DirectKpiAndHrEngine.evaluateQuarterlyGradeDetailed(
                "M3", false, 160_000, 0, 0, 8, 4, 4, 0);
        assertEquals("M4", fullM4.nextGrade());

        assertThrows(BizException.class, () -> V3DirectKpiAndHrEngine.assertQualifiedButlerAssistantD3Plus("D2"));
        assertDoesNotThrow(() -> V3DirectKpiAndHrEngine.assertQualifiedButlerAssistantD3Plus("D3"));
        assertDoesNotThrow(() -> V3DirectKpiAndHrEngine.assertQualifiedButlerAssistantD3Plus("M2"));
    }

    @Test
    void warehouseOwnerCanApproveOnlyOwnProposalAndOnlyOnce() {
        MktV3PersistenceService svc = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);
        var whs = mock(com.zhyq.park.marketing.mapper.MktWarehouseMapper.class);
        var contracts = mock(com.zhyq.park.marketing.mapper.MktServiceContractMapper.class);
        var health = mock(com.zhyq.park.marketing.open.ErpConnectionService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "warehouses", whs);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "contracts", contracts);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "erpConnections", health);
        var wh = new com.zhyq.park.marketing.entity.MktWarehouse();
        wh.setId(5L); wh.setTenantId(1L); wh.setProjectId(9L); wh.setJoinStatus(5);
        var sub = new V3Entities.ContractSubWarehouse();
        sub.setId(4L); sub.setTenantId(1L); sub.setWarehouseId(6L); sub.setContractId(51L);
        sub.setStdPriceSnapshot(new BigDecimal("3.00"));
        sub.setDealPrice(new BigDecimal("2.80"));
        sub.setWhCostFloor(new BigDecimal("2.00"));
        var master = new com.zhyq.park.marketing.entity.MktServiceContract();
        master.setTenantId(1L); master.setProjectId(9L); master.setSignMode(1); master.setStatus(4);
        master.setStartDate(LocalDate.now().minusDays(1)); master.setEndDate(LocalDate.now().plusDays(1));
        master.setSignedAt(LocalDateTime.now().minusDays(1)); master.setEffectiveAt(master.getSignedAt());
        var ext = new V3Entities.WarehouseDispatchExt();
        ext.setTenantId(1L); ext.setTierGrade("A"); ext.setDepositBalance(BigDecimal.TEN); ext.setErpPassed4gates(1);
        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        try {
            security.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    "wh:5:contact:8", "", org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_WH_OWNER")));
            when(whs.selectById(5L)).thenReturn(wh);
            when(subWhMapper.selectById(4L)).thenReturn(sub);
            assertThrows(BizException.class, () -> svc.decideWarehouseExpansion(4L, true));
            verify(subWhMapper, never()).update(isNull(), any());
            sub.setWarehouseId(5L);
            when(contracts.selectById(51L)).thenReturn(master);
            when(whExtMapper.selectById(5L)).thenReturn(ext);
            when(health.canDispatch(eq(wh), any())).thenReturn(true);
            // 审批通过时按主合同真实折算系数校验负毛利
            when(jdbc.queryForList(anyString(), eq(BigDecimal.class), eq(51L), eq(1L)))
                    .thenReturn(java.util.List.of(BigDecimal.ONE));
            when(subWhMapper.update(isNull(), any())).thenReturn(1, 0);
            svc.decideWarehouseExpansion(4L, true);
            assertThrows(BizException.class, () -> svc.decideWarehouseExpansion(4L, true));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void expansionVisibilityRequiresLiveMasterAndAssignedP0OrOwner() {
        var db = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.execute("create table crm_customer(id bigint,tenant_id bigint,project_id bigint,assigned_warehouse_id bigint,"
                + "warehouse_assignment_status int,deleted int,name varchar,contact varchar,phone varchar)");
        db.execute("create table crm_service_contract(id bigint,tenant_id bigint,project_id bigint,warehouse_id bigint,"
                + "customer_id bigint,deleted int,sign_mode int,status int,contract_no varchar,signed_at timestamp,"
                + "effective_at timestamp,start_date date,end_date date)");
        db.execute("create table crm_contract_sub_warehouse(id bigint,tenant_id bigint,contract_id bigint,"
                + "warehouse_id bigint,p0_promoter_id bigint,sub_status varchar,low_price_approved int,effective_at timestamp)");
        db.update("insert into crm_customer values(1,1,7,4,2,0,'Test','Demo','0000')");
        db.update("insert into crm_service_contract values(2,1,7,4,1,0,1,4,'C1',current_timestamp,current_timestamp,"
                + "current_date,dateadd(day,1,current_date))");
        db.update("insert into crm_contract_sub_warehouse values(3,1,2,5,9,'PENDING_WH_OWNER_75PCT',0,current_timestamp)");
        var svc = new MktV3PersistenceService(whExtMapper, whScoreMapper, showingMapper, contractExtMapper,
                subWhMapper, ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, db);
        var whs = mock(com.zhyq.park.marketing.mapper.MktWarehouseMapper.class);
        var contacts = mock(com.zhyq.park.marketing.mapper.MktWarehouseContactMapper.class);
        var staff = mock(MktPromoterMapper.class);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "warehouses", whs);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "contacts", contacts);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "promoters", staff);
        var wh = new com.zhyq.park.marketing.entity.MktWarehouse();
        wh.setId(5L); wh.setTenantId(1L); wh.setProjectId(7L);
        var contact = new com.zhyq.park.marketing.entity.MktWarehouseContact();
        contact.setWarehouseId(5L); contact.setTenantId(1L); contact.setRole("owner"); contact.setStatus(1);
        var p0 = new MktPromoter();
        p0.setTenantId(1L); p0.setPositionCode("P0"); p0.setStatus(1);
        when(whs.selectById(5L)).thenReturn(wh);
        when(contacts.selectById(8L)).thenReturn(contact);
        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        try {
            security.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    "wh:5:contact:8", "", org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_WH_OWNER")));
            assertTrue(svc.activeExpansionCustomers().isEmpty());
            db.update("update crm_contract_sub_warehouse set sub_status='ACTIVE', low_price_approved=1");
            assertEquals("0000", svc.activeExpansionCustomers().get(0).get("phone"));
            security.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    "wh:5:contact:8", "", org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_WH_STAFF")));
            contact.setRole("staff"); contact.setPromoterId(9L);
            when(staff.selectById(9L)).thenReturn(p0);
            assertEquals(1, svc.activeExpansionCustomers().size());
            db.update("update crm_contract_sub_warehouse set p0_promoter_id=10");
            assertTrue(svc.activeExpansionCustomers().isEmpty());
            db.update("update crm_contract_sub_warehouse set p0_promoter_id=9, warehouse_id=6");
            assertTrue(svc.activeExpansionCustomers().isEmpty());
            db.update("update crm_contract_sub_warehouse set warehouse_id=5");
            db.update("update crm_service_contract set end_date=dateadd(day,-1,current_date)");
            assertTrue(svc.activeExpansionCustomers().isEmpty());
            contact.setStatus(0);
            assertThrows(BizException.class, svc::activeExpansionCustomers);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            db.execute("shutdown");
        }
    }

    @Test
    void showingCodeRequiresWarehouseIdentityAndConsumesOnce() {
        MktV3PersistenceService svc = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);
        var whs = mock(com.zhyq.park.marketing.mapper.MktWarehouseMapper.class);
        var contacts = mock(com.zhyq.park.marketing.mapper.MktWarehouseContactMapper.class);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "warehouses", whs);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "contacts", contacts);
        var wh = new com.zhyq.park.marketing.entity.MktWarehouse();
        wh.setTenantId(1L);
        var contact = new com.zhyq.park.marketing.entity.MktWarehouseContact();
        contact.setWarehouseId(5L); contact.setTenantId(1L); contact.setRole("owner"); contact.setStatus(1);
        String code = "SC2-12345678-1234-1234-1234-123456789abc";
        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        try {
            assertThrows(BizException.class, () -> svc.scanShowingCodeInDb(code));
            security.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    "wh:5:contact:8", "", org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_WH_OWNER")));
            when(whs.selectById(5L)).thenReturn(wh);
            when(contacts.selectById(8L)).thenReturn(contact);
            when(showingMapper.update(isNull(), any())).thenReturn(1, 0);
            var result = svc.scanShowingCodeInDb(code);
            assertEquals(result.scannedAt().plusDays(180), result.protectUntil());
            assertThrows(BizException.class, () -> svc.scanShowingCodeInDb(code));
            verify(showingMapper, times(2)).update(isNull(), any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("5. P4 工分配置四道锁持久化：首配免扣额度、下调必填原因、待生效草稿合并、年改 2 次上限与 1 号切换")
    void p4CommissionPlanFourLocksPersistence() {
        MktV3PersistenceService svc = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);

        YearMonth nov = YearMonth.of(2026, 11);
        // 1) 首次建档配价 -> 直接 ACTIVE 且 isInitialPlan=1
        when(planMapper.selectOne(any())).thenReturn(null);
        V3Entities.ContractCommissionPlan initial = svc.saveOrScheduleCommissionPlan(
                889L, 901L, "P4_P2_P1",
                Map.of("P1", new BigDecimal("50"), "P2", new BigDecimal("25")),
                null, nov);
        assertEquals("ACTIVE", initial.getPlanStatus());
        assertEquals(1, initial.getIsInitialPlan());

        // 2) 已有 ACTIVE 时下调 P1 比例但未填原因 -> 硬拦截
        initial.setId(1L);
        when(planMapper.selectOne(any())).thenReturn(initial);
        assertThrows(BizException.class, () -> svc.saveOrScheduleCommissionPlan(
                889L, 901L, "P4_P2_P1",
                Map.of("P1", new BigDecimal("40"), "P2", new BigDecimal("25")),
                "", nov));

        // 3) 填写下调原因后提交 -> 生成次月 1 号生效 PENDING_NEXT_MONTH
        when(planMapper.selectOne(any())).thenReturn(initial, (V3Entities.ContractCommissionPlan) null);
        when(planMapper.selectCount(any())).thenReturn(0L);
        V3Entities.ContractCommissionPlan pending = svc.saveOrScheduleCommissionPlan(
                889L, 901L, "P4_P2_P1",
                Map.of("P1", new BigDecimal("40"), "P2", new BigDecimal("25")),
                "P2承接后续驻场售后", nov);
        assertEquals("PENDING_NEXT_MONTH", pending.getPlanStatus());
        assertEquals("2026-12", pending.getEffectiveMonth());
        assertEquals(0, pending.getIsInitialPlan());

        // 4) 当年已用满 2 次非初始修改 -> 第 3 次硬拦截
        when(planMapper.selectOne(any())).thenReturn(initial, (V3Entities.ContractCommissionPlan) null);
        when(planMapper.selectCount(any())).thenReturn(2L);
        BizException capEx = assertThrows(BizException.class, () -> svc.saveOrScheduleCommissionPlan(
                889L, 901L, "P4_P2_P1",
                Map.of("P1", new BigDecimal("45"), "P2", new BigDecimal("25")),
                "第三次调整", nov));
        assertTrue(capEx.getMessage().contains("已达2次上限"));

        // 5) 次月 1 号原子切换：PENDING_NEXT_MONTH 升为 ACTIVE
        pending.setId(2L);
        when(planMapper.selectList(any())).thenReturn(List.of(pending));
        int switched = svc.switchPendingPlansOnMonthFirst("2026-12");
        assertEquals(1, switched);
        verify(planMapper, times(2)).update(isNull(), any());
    }

    @Test
    @DisplayName("6. 防飞单互斥表、同客同日去重拜访签到与知人 HR 离职一键归口移交")
    void mutexGuardVisitDeduplicationAndZhirenResignReassign() {
        MktV3PersistenceService svc = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);

        // 内部离职未满 180 天员工注册外部账号 -> 硬拦截
        V3Entities.InternalDeviceMutexGuard guard = new V3Entities.InternalDeviceMutexGuard();
        guard.setActiveGuard(1);
        guard.setPhoneHash("13800001111");
        guard.setResignedCooldownUntil(LocalDateTime.now().plusDays(120));
        when(mutexMapper.selectList(any())).thenReturn(List.of(guard));
        assertThrows(BizException.class, () ->
                svc.assertExternalRegistrationNotInternalMutex("13800001111", null, "DEV-FP-01"));

        // 同客同日打卡 2 次 + 另一家打卡 1 次 -> 去重后有效拜访家次为 2 家次
        V3Entities.VisitCheckin v1 = new V3Entities.VisitCheckin();
        v1.setCustomerName("极兔供应链");
        v1.setLbsDistanceM(120);
        v1.setCheckinAt(LocalDateTime.of(2026, 11, 10, 10, 0));
        V3Entities.VisitCheckin v2 = new V3Entities.VisitCheckin();
        v2.setCustomerName("极兔供应链");
        v2.setLbsDistanceM(85);
        v2.setCheckinAt(LocalDateTime.of(2026, 11, 10, 16, 30));
        V3Entities.VisitCheckin v3 = new V3Entities.VisitCheckin();
        v3.setCustomerName("森马服饰电商");
        v3.setLbsDistanceM(310);
        v3.setCheckinAt(LocalDateTime.of(2026, 11, 11, 14, 0));
        when(visitMapper.selectList(any())).thenReturn(List.of(v1, v2, v3));
        assertEquals(2, svc.countDistinctValidVisitsInMonth(501L, YearMonth.of(2026, 11)));

        // 知人离职同步一键移交归口负责人
        when(trackExtMapper.update(isNull(), any())).thenReturn(1, 5);
        when(contractExtMapper.update(isNull(), any())).thenReturn(3);
        int moved = svc.reassignInternalOwnerOnResignInDb("ZR-009", 501L, 601L);
        assertEquals(5, moved);
    }

    @Test
    @DisplayName("7. 生产出库多仓合并累进日结、15 号实收穿透解冻、锁单防篡改与跨月负向冲红")
    void dailyAccrualMultiWhReleaseAndCrossMonthReversal() {
        MktV3PersistenceService persistence = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);
        MktV3DailyAccrualService accrual = new MktV3DailyAccrualService(
                contractExtMapper, subWhMapper, ledgerMapper, persistence);

        V3Entities.ContractV3Ext ext = new V3Entities.ContractV3Ext();
        ext.setContractId(889L);
        ext.setLeadSourceType("SELF");
        ext.setChainTopology("P4_P3_P2_P1");
        ext.setStdOrderFactor(BigDecimal.ONE);
        ext.setInternalOwnerId(301L);
        when(contractExtMapper.selectById(889L)).thenReturn(ext);

        V3Entities.ContractSubWarehouse s1 = new V3Entities.ContractSubWarehouse();
        s1.setWarehouseId(101L);
        s1.setP0PromoterId(701L);
        s1.setStdPriceSnapshot(new BigDecimal("2.50"));
        s1.setDealPrice(new BigDecimal("2.90"));
        V3Entities.ContractSubWarehouse s2 = new V3Entities.ContractSubWarehouse();
        s2.setWarehouseId(102L);
        s2.setP0PromoterId(702L);
        s2.setStdPriceSnapshot(new BigDecimal("2.50"));
        s2.setDealPrice(new BigDecimal("2.90"));
        for (var active : List.of(s1, s2)) {
            active.setSubStatus("ACTIVE");
            active.setLowPriceApproved(1);
            active.setEffectiveAt(LocalDateTime.of(2026, 11, 1, 0, 0));
        }
        var waiting = new V3Entities.ContractSubWarehouse();
        waiting.setWarehouseId(103L);
        waiting.setSubStatus("PENDING_WH_OWNER_75PCT");
        waiting.setLowPriceApproved(0);
        waiting.setEffectiveAt(LocalDateTime.of(2026, 11, 1, 0, 0));
        when(subWhMapper.selectList(any())).thenReturn(List.of(s1, s2, waiting));
        when(planMapper.selectList(any())).thenReturn(List.of());

        List<V3Entities.CommissionV3Ledger> captured = new ArrayList<>();
        when(ledgerMapper.selectCount(any())).thenReturn(0L);
        when(ledgerMapper.insert(any(V3Entities.CommissionV3Ledger.class))).thenAnswer(inv -> {
            V3Entities.CommissionV3Ledger row = inv.getArgument(0);
            row.setId((long) (captured.size() + 1));
            captured.add(row);
            return 1;
        });

        LocalDate bizDate = LocalDate.of(2026, 11, 20);
        // 101 仓 5000 单 + 102 仓 3000 单 + 待审批及无单号数据（均应剔除）= 8,000 单黄金样本
        var summary = accrual.accrueContractDailyShipments(889L, bizDate, List.of(
                new MktV3DailyAccrualService.WarehouseDailyShipments(101L, 5000, 120, 15, false),
                new MktV3DailyAccrualService.WarehouseDailyShipments(102L, 3000, 40, 8, false),
                new MktV3DailyAccrualService.WarehouseDailyShipments(103L, 999, 0, 0, false),
                new MktV3DailyAccrualService.WarehouseDailyShipments(104L, 999, 0, 0, true)
        ), false);

        assertEquals(8000, summary.totalStdOrders());
        assertEquals(new BigDecimal("1050.00"), summary.totalPool1()); // 5000*0.15 + 3000*0.10 = 1050.00
        assertEquals(new BigDecimal("3200.00"), summary.totalPool2()); // 8000 * 0.40 = 3200.00
        assertTrue(captured.stream().allMatch(r -> "HOLD_UNPAID".equals(r.getHoldStatus())));

        // 15 号确认实收后，再尝试原地重算同日流水必须抛异常防篡改
        when(ledgerMapper.selectCount(any())).thenReturn(2L);
        assertThrows(BizException.class, () -> accrual.accrueContractDailyShipments(889L, bizDate, List.of(
                new MktV3DailyAccrualService.WarehouseDailyShipments(101L, 5000, 0, 0, false)
        ), false));

        // 跨月负向冲红生成 REVERSAL 流水，且拒绝二次重复扣回
        V3Entities.CommissionV3Ledger orig = captured.get(0);
        when(ledgerMapper.selectById(orig.getId())).thenReturn(orig);
        when(ledgerMapper.selectCount(any())).thenReturn(0L, 1L);
        V3Entities.CommissionV3Ledger rev = accrual.recordCrossMonthReversalInDb(orig.getId(), "2026-12", "事后退费冲红");
        assertEquals("REVERSAL", rev.getHoldStatus());
        assertEquals(orig.getAmount().negate(), rev.getAmount());
        assertEquals(orig.getId(), rev.getReversalOfId());

        assertThrows(BizException.class, () ->
                accrual.recordCrossMonthReversalInDb(orig.getId(), "2026-12", "重复冲红测试"));
    }

    @Test
    void inquirySplitsErpHeartbeatErrorFromAdmissionGates() {
        MktV3PersistenceService svc = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);
        var whs = mock(com.zhyq.park.marketing.mapper.MktWarehouseMapper.class);
        var custs = mock(com.zhyq.park.crm.mapper.CustomerMapper.class);
        var staff = mock(MktPromoterMapper.class);
        var health = mock(com.zhyq.park.marketing.open.ErpConnectionService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "warehouses", whs);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "customers", custs);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "promoters", staff);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "erpConnections", health);

        var wh = new com.zhyq.park.marketing.entity.MktWarehouse();
        wh.setId(24L); wh.setTenantId(1L); wh.setProjectId(3L); wh.setJoinStatus(5);
        var ext = new V3Entities.WarehouseDispatchExt();
        ext.setWarehouseId(24L); ext.setTenantId(1L); ext.setTierGrade("S");
        ext.setDepositBalance(new BigDecimal("50000.00")); ext.setErpPassed4gates(1); ext.setFreezeNewLeads(0);
        var cust = new com.zhyq.park.crm.entity.Customer();
        cust.setId(901L); cust.setTenantId(1L); cust.setProjectId(3L); cust.setReferrerId(44L);
        cust.setCreditCode("91440101MA59TEST01");
        var promoter = new MktPromoter();
        promoter.setId(44L); promoter.setTenantId(1L); promoter.setProjectId(3L); promoter.setStatus(1);

        when(whExtMapper.selectById(24L)).thenReturn(ext);
        when(whs.selectById(24L)).thenReturn(wh);
        when(custs.selectForUpdate(901L)).thenReturn(cust);
        when(staff.selectById(44L)).thenReturn(promoter);
        when(health.canDispatch(eq(wh), any())).thenReturn(false);

        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        try {
            security.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    com.zhyq.park.marketing.mp.MpAuthService.SUBJECT_PREFIX + "44", "",
                    org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_MP_PROMOTER")));

            BizException heartbeatEx = assertThrows(BizException.class, () ->
                    svc.createMaskedInquiryInDb(Map.of("warehouseId", 24L, "customerId", 901L)));
            assertEquals(409, heartbeatEx.getCode());
            assertTrue(heartbeatEx.getMessage().contains("正式 ERP 心跳已失效"));
            assertFalse(heartbeatEx.getMessage().contains("ERP四关"));

            ext.setTierGrade("B");
            BizException gateEx = assertThrows(BizException.class, () ->
                    svc.createMaskedInquiryInDb(Map.of("warehouseId", 24L, "customerId", 901L)));
            assertEquals(400, gateEx.getCode());
            assertTrue(gateEx.getMessage().contains("ERP四关/保证金>0/未限流/S或A级"));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void warehouseMaskedInquiriesExposeDesensitizedRequirementsAndQuoteNote() {
        MktV3PersistenceService svc = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);
        var whs = mock(com.zhyq.park.marketing.mapper.MktWarehouseMapper.class);
        var custs = mock(com.zhyq.park.crm.mapper.CustomerMapper.class);
        var contacts = mock(com.zhyq.park.marketing.mapper.MktWarehouseContactMapper.class);
        var staff = mock(MktPromoterMapper.class);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "warehouses", whs);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "customers", custs);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "contacts", contacts);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "promoters", staff);

        var wh = new com.zhyq.park.marketing.entity.MktWarehouse();
        wh.setId(24L); wh.setTenantId(1L);
        var contact = new com.zhyq.park.marketing.entity.MktWarehouseContact();
        contact.setId(88L); contact.setTenantId(1L); contact.setWarehouseId(24L); contact.setRole("owner"); contact.setStatus(1);
        var cust = new com.zhyq.park.crm.entity.Customer();
        cust.setId(67L);
        cust.setFulfillmentRequirements("{\"productCategories\":[\"美妆护肤\"],\"dailyOrders\":\"1000-3000\",\"skuCount\":\"50-100\",\"couriers\":[\"顺丰\"],\"productCategoryOther\":\"某秘密品牌\"}");

        var showing = new V3Entities.WhInquiryShowing();
        showing.setId(5L); showing.setTenantId(1L); showing.setWarehouseId(24L); showing.setCustomerId(67L);
        showing.setInquiryNo("INQ-TEST-5"); showing.setMaskedPayload("{\"source\":\"pc_admin\",\"quoteNote\":\"含气泡袋\"}");
        showing.setPoachStatus("NORMAL"); showing.setUnmaskedAfterSign(0);
        showing.setCreatedAt(LocalDateTime.of(2026, 12, 26, 10, 0));

        when(whs.selectById(24L)).thenReturn(wh);
        when(contacts.selectById(88L)).thenReturn(contact);
        when(custs.selectById(67L)).thenReturn(cust);
        when(showingMapper.selectList(any())).thenReturn(List.of(showing));
        when(showingMapper.selectById(5L)).thenReturn(showing);
        when(showingMapper.update(isNull(), any())).thenReturn(1);

        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        try {
            security.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    "wh:24:contact:88", "",
                    org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_WH_USER", "ROLE_WH_OWNER")));

            List<Map<String, Object>> list = svc.listWarehouseMaskedInquiries();
            assertEquals(1, list.size());
            Map<String, Object> item = list.get(0);
            assertEquals("美妆护肤", item.get("category"));
            assertEquals("1000-3000", item.get("estDailyOrders"));
            assertEquals("50-100", item.get("skuCount"));
            assertEquals("含气泡袋", item.get("quoteNote"));
            assertEquals("【平台主签前脱敏货主】", item.get("companyName"));
            @SuppressWarnings("unchecked")
            Map<String, Object> req = (Map<String, Object>) item.get("requirements");
            assertNotNull(req);
            assertEquals(List.of("顺丰"), req.get("couriers"));
            assertFalse(req.containsKey("productCategoryOther"));

            Map<String, Object> quoted = svc.submitMaskedInquiryQuoteInDb(5L, new BigDecimal("3.25"), "含耗材与首重");
            assertEquals(new BigDecimal("3.25"), quoted.get("quotedPrice"));
            assertEquals("含耗材与首重", quoted.get("quoteNote"));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }
}
