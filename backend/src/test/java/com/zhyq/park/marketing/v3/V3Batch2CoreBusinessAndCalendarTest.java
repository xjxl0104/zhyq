package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.MktPositionHistory;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.mapper.MktPositionHistoryMapper;
import com.zhyq.park.marketing.mapper.MktPositionMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktReferralOrderMapper;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.service.MktCustomerProgressService;
import com.zhyq.park.marketing.service.MktPositionReviewService;
import com.zhyq.park.marketing.service.MktReferralService;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("第二批核心业务状态机：P1~P4晋升授牌、7阶脱敏派仓、双通道主签、换仓理赔与1~30号总日历测试")
class V3Batch2CoreBusinessAndCalendarTest {

    @Mock MktPromoterMapper promoterMapper;
    @Mock MktPositionMapper positionMapper;
    @Mock MktPositionHistoryMapper historyMapper;
    @Mock MktReferralOrderMapper orderMapper;
    @Mock MktAuditService auditService;
    @Mock ApplicationEventPublisher eventPublisher;
    @Mock CustomerMapper customerMapper;
    @Mock JdbcTemplate jdbc;

    @Mock V3Mappers.ContractV3ExtMapper contractExtMapper;
    @Mock V3Mappers.ContractSubWarehouseMapper subWhMapper;
    @Mock V3Mappers.WarehouseDispatchExtMapper whExtMapper;
    @Mock V3Mappers.WarehouseMonthlyScoreMapper whScoreMapper;
    @Mock V3Mappers.WarehouseClaimMapper claimMapper;
    @Mock V3Mappers.WhInquiryShowingMapper showingMapper;
    @Mock V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    @Mock V3Mappers.PromoterTrackExtMapper trackExtMapper;
    @Mock V3Mappers.VisitCheckinMapper visitMapper;
    @Mock V3Mappers.DirectMonthlyKpiMapper kpiMapper;
    @Mock V3Mappers.DirectKpiAppealReviewMapper appealMapper;
    @Mock V3Mappers.SettlementDisputeMapper disputeMapper;
    @Mock V3Mappers.ContractCommissionPlanMapper planMapper;
    @Mock V3Mappers.InternalDeviceMutexGuardMapper mutexMapper;

    @BeforeAll
    static void initMpCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        Class<?>[] classes = {
                Customer.class, MktPromoter.class, MktPositionHistory.class, MktReferralOrder.class,
                V3Entities.ContractV3Ext.class, V3Entities.ContractSubWarehouse.class,
                V3Entities.WarehouseDispatchExt.class, V3Entities.WarehouseMonthlyScore.class,
                V3Entities.WarehouseClaim.class, V3Entities.WhInquiryShowing.class,
                V3Entities.CommissionV3Ledger.class, V3Entities.PromoterTrackExt.class,
                V3Entities.VisitCheckin.class, V3Entities.DirectMonthlyKpi.class,
                V3Entities.DirectKpiAppealReview.class, V3Entities.SettlementDispute.class,
                V3Entities.ContractCommissionPlan.class, V3Entities.InternalDeviceMutexGuard.class
        };
        for (Class<?> c : classes) {
            TableInfoHelper.initTableInfo(assistant, c);
        }
    }

    @Test
    @DisplayName("1. P1→P2→P3 自动晋升、P4 独立建制授牌(单层 mentor_p4_id + 必绑归口管家)与 8% 侧翼月度活跃重核")
    void externalPromotionAndP4CharterAndSideWingCheck() {
        MktPositionReviewService svc = new MktPositionReviewService(
                promoterMapper, positionMapper, historyMapper, orderMapper, auditService, eventPublisher);
        svc.setTrackExtMapper(trackExtMapper);

        MktPromoter p1 = new MktPromoter();
        p1.setId(11L);
        p1.setPositionCode("P1");
        when(promoterMapper.update(isNull(), any())).thenReturn(1);
        assertTrue(svc.evaluateAndPromoteV3(p1, 1, 5000L)); // >=1户 -> P2

        MktPromoter p2 = new MktPromoter();
        p2.setId(12L);
        p2.setPositionCode("P2");
        assertTrue(svc.evaluateAndPromoteV3(p2, 3, 150_000L)); // >=3户且90天>=15万单 -> P3

        // P4 授牌：未绑内部归口人或单量不足 45 万单必须拦截
        assertThrows(BizException.class, () ->
                svc.grantIndependentP4Charter(12L, 6, 450_000L, 900L, null, "缺归口人"));
        assertThrows(BizException.class, () ->
                svc.grantIndependentP4Charter(12L, 5, 400_000L, 900L, 301L, "单量不足"));

        MktPromoter p3 = new MktPromoter();
        p3.setId(13L);
        p3.setTenantId(1L);
        p3.setPositionCode("P3");
        when(promoterMapper.selectById(13L)).thenReturn(p3);
        when(trackExtMapper.selectById(13L)).thenReturn(null);
        svc.grantIndependentP4Charter(13L, 6, 480_000L, 900L, 301L, "晋升独立事业部");
        verify(trackExtMapper).insert(argThat((V3Entities.PromoterTrackExt ext) ->
                Long.valueOf(900L).equals(ext.getMentorP4Id()) && Long.valueOf(301L).equals(ext.getInternalOwnerId())));

        assertTrue(MktPositionReviewService.isMentorSideWingActiveThisMonth(3000, 0));
        assertTrue(MktPositionReviewService.isMentorSideWingActiveThisMonth(200, 1));
        assertFalse(MktPositionReviewService.isMentorSideWingActiveThisMonth(2999, 0));
        assertEquals(808L, MktPositionReviewService.resolveEffectiveWarehouseP0(null, 808L, 101L));
    }

    @Test
    @DisplayName("2. 商机 0%→100% 七阶状态机：20%拦截B/C仓、75%折价驳回自动退回20%、100%主签方解密")
    void sevenStageLeadMachineAndSourceGeneLock() {
        MktCustomerProgressService progress = new MktCustomerProgressService(customerMapper, jdbc);
        Customer c = new Customer();
        c.setId(77L);
        c.setTenantId(1L);
        c.setVersion(1);
        when(customerMapper.selectForUpdate(77L)).thenReturn(c);
        when(customerMapper.update(isNull(), any())).thenReturn(1);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        // 20% 选仓：B/C 级云仓硬拦截
        assertThrows(BizException.class, () -> progress.advanceV3SevenStage(
                77L, 20, "B", null, null, null));
        var s20 = progress.advanceV3SevenStage(77L, 20, "S", null, null, null);
        assertEquals(20, s20.resolvedPercentage());
        assertTrue(s20.maskedForWarehouse());

        // P_deal(2.20) < P_std(2.50) 且仓主未批 -> 卡在 75% 待批
        var s75Wait = progress.advanceV3SevenStage(
                77L, 85, "S", new BigDecimal("2.50"), new BigDecimal("2.20"), null);
        assertEquals(75, s75Wait.resolvedPercentage());

        // 仓主驳回低价 -> 自动退回 20% 重新选仓
        var sRollback = progress.advanceV3SevenStage(
                77L, 75, "S", new BigDecimal("2.50"), new BigDecimal("2.20"), false);
        assertEquals(20, sRollback.resolvedPercentage());

        // 100% 主签完成 -> 正式解密
        var s100 = progress.advanceV3SevenStage(
                77L, 100, "S", new BigDecimal("2.50"), new BigDecimal("2.50"), true);
        assertEquals(100, s100.resolvedPercentage());
        assertFalse(s100.maskedForWarehouse());

        // SYSTEM_LEAD 永久基因锁拦截外部报备 & 30天公海冷却锁
        MktReferralService ref = new MktReferralService(
                customerMapper, promoterMapper, null, null, auditService, null, null, progress);
        assertThrows(BizException.class, () -> ref.assertV3SourceGeneAndCooldownSafe(
                "EXT_P", "SYSTEM_LEAD", "13800001111", null, null, null));
        assertThrows(BizException.class, () -> ref.assertV3SourceGeneAndCooldownSafe(
                "EXT_P", "SELF", "13800001111", null, null, LocalDateTime.now().minusDays(10)));
    }

    @Test
    @DisplayName("3. 100%平台主签双通道、72h预存扣保证金、0等待强切、背靠背理赔、五步退仓90天锁与违纪BANNED冲销")
    void dualChannelContractSwitchClaimExitAndPersonnelBan() {
        MktV3PersistenceService persistence = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);
        MktV3ContractAndLifecycleService svc = new MktV3ContractAndLifecycleService(
                contractExtMapper, subWhMapper, whExtMapper, claimMapper,
                showingMapper, ledgerMapper, trackExtMapper, promoterMapper, persistence);

        // 废除两方直签
        assertThrows(BizException.class, () -> svc.bindMasterContractV3(
                901L, "DIRECT_2PARTY", new BigDecimal("10000"), BigDecimal.ONE, "SELF", "P4_P1", 301L, null));

        V3Entities.ContractV3Ext ext = svc.bindMasterContractV3(
                901L, "SETTLE_TRUST_WH", new BigDecimal("20000"), new BigDecimal("1.50"), "SELF", "P4_P2_P1", 301L, 900L);
        assertEquals("SETTLE_TRUST_WH", ext.getSettleChannel());

        // 72h 拒退预存款 -> 一键收回统收并强扣旧仓保证金
        when(contractExtMapper.selectById(901L)).thenReturn(ext);
        V3Entities.WarehouseDispatchExt oldWh = new V3Entities.WarehouseDispatchExt();
        oldWh.setWarehouseId(103L);
        oldWh.setDepositBalance(new BigDecimal("50000.00"));
        when(whExtMapper.selectById(103L)).thenReturn(oldWh);

        Map<String, Object> reclaimed = svc.reclaimTrustChannelToPark(
                901L, 103L, new BigDecimal("12000.00"), 75);
        assertEquals("SETTLE_PARK", reclaimed.get("newSettleChannel"));
        assertEquals(true, reclaimed.get("forceDeductedOldWhDeposit"));
        assertEquals(new BigDecimal("12000.00"), reclaimed.get("deductedAmount"));

        // 五步退仓：未双签两清确认单硬拦截；双签后置 TERMINATED 并锁 90 天原团队延续保护
        assertThrows(BizException.class, () ->
                svc.completeFiveStepWarehouseExit(901L, false, LocalDateTime.now()));
        LocalDateTime exitNow = LocalDateTime.of(2026, 11, 27, 10, 0);
        Map<String, Object> exitRes = svc.completeFiveStepWarehouseExit(901L, true, exitNow);
        assertEquals("TERMINATED", exitRes.get("exitStatus"));
        ext.setCooldownUntil(exitNow.plusDays(90));
        assertTrue(svc.mustRetainOriginalTeamOnResign(901L, exitNow.plusDays(45)));
        assertFalse(svc.mustRetainOriginalTeamOnResign(901L, exitNow.plusDays(91)));

        // 归口管家指派 D3 协管：按 1.5%(75%) + 0.5%(25%) 拆账，且 20% 计入考评单量
        Map<String, Object> butler = svc.calcButlerSplitAndOrderCredit(
                new BigDecimal("21.00"), new BigDecimal("64.00"), 601L, 503L, "D3", 8000);
        assertEquals(new BigDecimal("63.75"), butler.get("assistantDShare_1_5Pct"));
        assertEquals(new BigDecimal("21.25"), butler.get("managerMShare_0_5Pct"));
        assertEquals(1600, butler.get("creditedQuarterlyDailyOrders_20Pct"));

        // 违纪飞单 BANNED：立即作废全部 HOLD_UNPAID 待发流水
        when(ledgerMapper.update(isNull(), any())).thenReturn(6);
        Map<String, Object> banned = svc.handlePersonnelExitTransition(88L, "BANNED", null, "查实私飞单");
        assertEquals(6, banned.get("voidedUnpaidLedgerRows"));
    }

    @Test
    @DisplayName("4. 1~30号总日历：表13.1精确算分、48h申诉、8号争议拆单、6%专票三品目白名单与负余额暂停打款")
    void calendarDay1ToDay30ProcessAppealDisputeAndTaxCompliance() {
        MktV3PersistenceService persistence = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);
        MktV3DailyAccrualService accrual = new MktV3DailyAccrualService(
                contractExtMapper, subWhMapper, ledgerMapper, persistence);
        MktV3CalendarAndTaxOrchestrator cal = new MktV3CalendarAndTaxOrchestrator(
                persistence, accrual, visitMapper, kpiMapper, appealMapper, disputeMapper, ledgerMapper);

        // 统一后的唯一规则源算分：拜访 22 家次(少2次扣4分=36) + 首响100%(15) + 新建12户(20) + 报价6家(15) + 拓P1 2人(10) = 96 分 A 档
        var dKpi = cal.evaluateExactDirectDProcessKpi(22, new BigDecimal("100"), 12, 6, 2, false);
        assertEquals(new BigDecimal("96.00"), dKpi.totalScore());
        assertEquals("A", dKpi.kpiGrade());

        // V3.1 CHG-01 防穿仓断言：大件仓 factor=3.0 (100实发单=300标单)，单票溢价 Δ=1.00 元，池一按300标单算(45.00)，池二必须按100实发单算(100.00而非300.00)
        var bulkySplit = V3DualPoolEngine.calcExternalDailySplit(new V3DualPoolEngine.ExternalSplitInput(
                300, 100, new BigDecimal("10.00"), new BigDecimal("11.00"),
                false, false, false, false, true, false, "P4_P1", null));
        assertEquals(new BigDecimal("45.00"), bulkySplit.pool1Total());
        assertEquals(new BigDecimal("100.00"), bulkySplit.pool2Total());
        assertEquals("P4", V3DualPoolEngine.resolvePool2SupervisorRole("P4_P1"));
        assertEquals("P2", V3DualPoolEngine.resolvePool2SupervisorRole("P4_P3_P2_P1"));
        assertNull(V3DualPoolEngine.resolvePool2SupervisorRole("P4_SOLO"));

        // 48h 申诉超时拦截 vs 窗口内放行；连拿 2 月 D 档预警
        LocalDateTime draftAt = LocalDateTime.of(2026, 11, 2, 8, 0);
        assertThrows(BizException.class, () -> cal.submitKpiAppealWithin48h(
                "2026-10", 501L, draftAt, draftAt.plusHours(50), "https://img/1.png", "超时申诉"));
        var appeal = cal.submitKpiAppealWithin48h(
                "2026-10", 501L, draftAt, draftAt.plusHours(24), "https://img/1.png", "高德漂移举证");
        assertEquals("PENDING_HR_DIRECTOR", appeal.getReviewStatus());

        Map<String, Object> lockRes = cal.lockProcessKpiOnDay5("2026-10", 501L, "D", "D");
        assertEquals(true, lockRes.get("consecutiveTwoMonthDWarning"));

        // 8 号争议拆单：240,000 单中 120 单存疑拆出，239,880 单照常进 15 号实收核销
        Map<String, Object> split = cal.splitDisputeOrdersOnDay8(
                "2026-11", 101L, 889L, 240_000, 120, new BigDecimal("348.00"), "异常退件核实");
        assertEquals(239_880, split.get("undisputedLockedOrders"));
        assertEquals(true, split.get("mainBillProceedsToDay15"));

        // 16~24 号 6% 专票三大品目白名单：非白名单品目硬拦截，白名单 0 代扣
        assertThrows(BizException.class, () -> cal.validateTaxAndInvoiceCompliance(
                "ENTERPRISE", 6, "*餐饮服务*餐费", new BigDecimal("10000.00")));
        Map<String, Object> vatOk = cal.validateTaxAndInvoiceCompliance(
                "ENTERPRISE", 6, "*现代服务*招商推广服务费", new BigDecimal("10000.00"));
        assertEquals(new BigDecimal("10000.00"), vatOk.get("netTransferAmount"));

        // 25~30 号标准摘要与跨月负向冲红抵扣：冲红大于当月待发时自动暂停打款结转下月
        Map<String, Object> pausedVoucher = cal.buildCompliantPayoutVoucher(
                "2026-11", 901L, new BigDecimal("1200.00"), new BigDecimal("-1500.00"));
        assertEquals("2026年11月招商业务绩效报酬", pausedVoucher.get("bankTransferMemo"));
        assertEquals("PAUSED_NEGATIVE_CARRYOVER", pausedVoucher.get("payoutStatus"));
        assertEquals(new BigDecimal("0.00"), pausedVoucher.get("netPayable"));
        assertEquals(new BigDecimal("-300.00"), pausedVoucher.get("carryOverDeficitNextMonth"));
    }

    @Test
    @DisplayName("5. V3.1 阶段2：直营 DIRECT_SOLO 与散客 SCATTER_P1 双池日结分位守恒（含 fixed_delta 防穿仓）")
    void stage2DirectAndScatterDailyAccrualConservation() {
        MktV3PersistenceService persistence = new MktV3PersistenceService(
                whExtMapper, whScoreMapper, showingMapper, contractExtMapper, subWhMapper,
                ledgerMapper, trackExtMapper, visitMapper, planMapper, appealMapper, mutexMapper, jdbc);
        MktV3DailyAccrualService accrual = new MktV3DailyAccrualService(
                contractExtMapper, subWhMapper, ledgerMapper, persistence);

        // 构造直营自拓 DIRECT_SOLO 合同：factor=2.0，100 实发单 = 200 标单，池一=30.00；fixed_delta=1.00，池二必须按 100 实发单=100.00
        V3Entities.ContractV3Ext ext = new V3Entities.ContractV3Ext();
        ext.setContractId(9901L);
        ext.setStdOrderFactor(new BigDecimal("2.00"));
        ext.setChainTopology("DIRECT_SOLO");
        ext.setLeadSourceType("SELF");
        ext.setInternalOwnerId(601L);
        when(contractExtMapper.selectById(9901L)).thenReturn(ext);

        V3Entities.ContractSubWarehouse sub = new V3Entities.ContractSubWarehouse();
        sub.setContractId(9901L);
        sub.setWarehouseId(101L);
        sub.setP0PromoterId(701L);
        sub.setStdPriceSnapshot(new BigDecimal("3.00"));
        sub.setDealPrice(new BigDecimal("4.00"));
        sub.setFixedDelta(new BigDecimal("1.0000"));
        sub.setSubStatus("ACTIVE");
        sub.setLowPriceApproved(1);
        sub.setEffectiveAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        when(subWhMapper.selectList(any())).thenReturn(List.of(sub));
        when(ledgerMapper.selectCount(any())).thenReturn(0L);

        List<V3Entities.CommissionV3Ledger> captured = new java.util.ArrayList<>();
        when(ledgerMapper.insert(any(V3Entities.CommissionV3Ledger.class))).thenAnswer(inv -> {
            captured.add(inv.getArgument(0));
            return 1;
        });

        var summary = accrual.accrueContractDailyShipments(
                9901L,
                java.time.LocalDate.of(2026, 12, 10),
                List.of(new MktV3DailyAccrualService.WarehouseDailyShipments(101L, 100, 0, 0, false)),
                true
        );

        assertEquals(200, summary.totalStdOrders());
        assertEquals(new BigDecimal("30.00"), summary.totalPool1());
        assertEquals(new BigDecimal("100.00"), summary.totalPool2());
        assertTrue(captured.stream().anyMatch(r -> "BASE_POOL1".equals(r.getPoolType())
                && "DIRECT_D".equals(r.getPayeeRole()) && Long.valueOf(601).equals(r.getPayeeId())
                && new BigDecimal("9.90").equals(r.getAmount())));
        BigDecimal sumP1 = captured.stream()
                .filter(r -> "BASE_POOL1".equals(r.getPoolType()))
                .map(V3Entities.CommissionV3Ledger::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumP2 = captured.stream()
                .filter(r -> "BONUS_POOL2".equals(r.getPoolType()))
                .map(V3Entities.CommissionV3Ledger::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(new BigDecimal("30.00"), sumP1);
        assertEquals(new BigDecimal("100.00"), sumP2);
        assertTrue(captured.stream().anyMatch(r -> "DIRECT_D".equals(r.getPayeeRole()) && Long.valueOf(601L).equals(r.getPayeeId())));
    }
}
