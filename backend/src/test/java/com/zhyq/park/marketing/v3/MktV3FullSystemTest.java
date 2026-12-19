package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 全国云仓供应链调度与招商绩效系统 V3.0 黄金精算、运力调度、防切单、双轨定级与知人网关全覆盖回归测试（18项门禁）。
 */
class MktV3FullSystemTest {

    @Test
    void wp1_v138ToV140MigrationsZeroAlterAndCollationCompliant() throws Exception {
        for (String path : List.of(
                "/db/migration/V155__wh_service_score_and_anti_poach.sql",
                "/db/migration/V156__master_contract_multi_wh_claim.sql",
                "/db/migration/V157__direct_sales_kpi_and_zhiren_gateway.sql")) {
            try (InputStream in = MktV3FullSystemTest.class.getResourceAsStream(path)) {
                assertNotNull(in, "缺少迁移文件: " + path);
                String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertFalse(sql.toUpperCase().contains("ALTER TABLE "), path + " 严禁 ALTER 存量核心表，保障镜像回滚安全");
                assertTrue(sql.contains("COLLATE=utf8mb4_general_ci"), path + " 必须统一使用 utf8mb4_general_ci");
            }
        }
    }

    @Test
    void p09_goldenUnitTestCase8000OrdersSpinOffP4PennyExactConservation() {
        // P.09 5.3 黄金单元测试用例：8,000单，标准价2.50，成交价2.90（Δ=0.40），新立P4+P3+P1(60:20:20)，原孵化P4活跃
        var res = V3DualPoolEngine.calcExternalDailySplit(new V3DualPoolEngine.ExternalSplitInput(
                8000, new BigDecimal("2.50"), new BigDecimal("2.90"),
                true, true, false, false, true, false, "P4_P3_P1", null
        ));

        assertEquals(new BigDecimal("23200.00"), res.contractGross());
        assertEquals(new BigDecimal("1050.00"), res.pool1Total());
        assertEquals(new BigDecimal("3200.00"), res.pool2Total());

        // 1. 加盟云仓：18,950.00 + 800.00 = 19,750.00
        assertEquals(new BigDecimal("18950.00"), res.warehouseBasePay());
        assertEquals(new BigDecimal("800.00"), res.warehouseBonusPay());
        assertEquals(new BigDecimal("19750.00"), res.warehouseTotalPay());

        // 2. 总控平台净留存（扣2%归口后）：105.00(10%) + 736.00(23%Δ) = 841.00
        assertEquals(new BigDecimal("105.00"), res.platformNetPool1());
        assertEquals(new BigDecimal("736.00"), res.platformNetPool2());
        assertEquals(new BigDecimal("841.00"), res.platformNetTotal());

        // 3. 内部归口管家（自聘 M/D）：21.00(2%) + 64.00(2%Δ) = 85.00
        assertEquals(new BigDecimal("21.00"), res.butlerPool1());
        assertEquals(new BigDecimal("64.00"), res.butlerPool2());
        assertEquals(new BigDecimal("85.00"), res.butlerTotal());

        // 4. 原孵化方 P4：84.00(8%)
        assertEquals(new BigDecimal("84.00"), res.mentorP4Pool1());

        // 5. 驻仓 P0：157.50(15%) + 160.00(5%Δ) = 317.50
        assertEquals(new BigDecimal("157.50"), res.p0Pool1());
        assertEquals(new BigDecimal("160.00"), res.p0Pool2());
        assertEquals(new BigDecimal("317.50"), res.p0Total());

        // 6~8. 外部新立P4团队池 682.50(65%) -> P1 409.50 + P3 136.50 + 新P4 136.50；池二 P1 1,120.00(35%Δ) + P3 320.00(10%Δ)
        assertEquals(new BigDecimal("682.50"), res.extTeamPool1());
        assertEquals(new BigDecimal("409.50"), res.extMembersPool1().get("P1"));
        assertEquals(new BigDecimal("136.50"), res.extMembersPool1().get("P3"));
        assertEquals(new BigDecimal("136.50"), res.extMembersPool1().get("P4"));
        assertEquals(new BigDecimal("1120.00"), res.directPromoterPool2());
        assertEquals(new BigDecimal("320.00"), res.upperSupervisorPool2());

        // 全链路 8 主体总和 == 23,200.00 元（0.00 分位误差）
        BigDecimal sumAll = res.warehouseTotalPay()
                .add(res.platformNetTotal())
                .add(res.butlerTotal())
                .add(res.mentorP4Pool1())
                .add(res.p0Total())
                .add(res.extTeamPool1())
                .add(res.directPromoterPool2())
                .add(res.upperSupervisorPool2());
        assertEquals(new BigDecimal("23200.00"), sumAll);
    }

    @Test
    void multiWarehouseNetworkAggregatesProgressiveTierAndAssignsPennyRemainderToLargest() {
        Map<Long, Integer> whOrders = new LinkedHashMap<>();
        whOrders.put(1L, 3000);
        whOrders.put(2L, 3000);
        whOrders.put(3L, 3000);
        // 合 9,000 单 -> B_day = 5000*0.15 + 4000*0.10 = 1,150.00；1150 / 3 = 383.33，余 0.01 归最小ID最大单量仓 1L -> 383.34
        Map<Long, BigDecimal> alloc = V3DualPoolEngine.allocateMultiWarehousePool1(whOrders);
        assertEquals(new BigDecimal("383.34"), alloc.get(1L));
        assertEquals(new BigDecimal("383.33"), alloc.get(2L));
        assertEquals(new BigDecimal("383.33"), alloc.get(3L));
        BigDecimal total = alloc.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(new BigDecimal("1150.00"), total);
    }

    @Test
    void publicSeaLeadDiscountsOnlyPool1WhilePool2AndP0StayFull() {
        var res = V3DualPoolEngine.calcExternalDailySplit(new V3DualPoolEngine.ExternalSplitInput(
                2000, new BigDecimal("2.50"), new BigDecimal("2.70"),
                false, false, true, false, false, false, "P4_SOLO", null
        ));
        // B_day = 300.00; P0 = 15% = 45.00(不折半); 外部70%*0.5 = 105.00; 归口2%*0.5 = 3.00; 平台净留 = 147.00
        assertEquals(new BigDecimal("45.00"), res.p0Pool1());
        assertEquals(new BigDecimal("105.00"), res.extTeamPool1());
        assertEquals(new BigDecimal("3.00"), res.butlerPool1());
        // Ex_day = 400.00; P4单人直拓无督导拿满 35%Δ = 140.00（绝不乘0.5），无督导10%Δ回流平台 -> 平台净留 33%Δ = 132.00
        assertEquals(new BigDecimal("140.00"), res.directPromoterPool2());
        assertEquals(new BigDecimal("0.00"), res.upperSupervisorPool2());
        assertEquals(new BigDecimal("132.00"), res.platformNetPool2());

        // 即使调用方误传 hasUpperSupervisor=true，P4_SOLO 仍不得发放 10%Δ 督导奖
        var soloGuard = V3DualPoolEngine.calcExternalDailySplit(new V3DualPoolEngine.ExternalSplitInput(
                2000, new BigDecimal("2.50"), new BigDecimal("2.70"),
                false, false, false, false, true, false, "P4_SOLO", null
        ));
        assertEquals(new BigDecimal("0.00"), soloGuard.upperSupervisorPool2());
    }

    @Test
    void directSalesAllScenariosIncludingIndependentScatterP1Pool2Conserve100Percent() {
        // 场景③ 直带独立散客P1：3,000单，标准2.50，成交2.70（池一450，池二600）
        var s3 = V3DualPoolEngine.calcDirectSalesDailySplit(new V3DualPoolEngine.DirectSplitInput(
                V3DualPoolEngine.DirectScenario.COACH_SCATTER_P1, 3000,
                new BigDecimal("2.50"), new BigDecimal("2.70"), true, false
        ));
        // 散客P1: 450*49%(220.50) + 600*35%(210.00) = 430.50
        // 业务D: 450*6%(27.00) + 600*7%(42.00) = 69.00；经理M: 450*2%(9.00) + 600*3%(18.00) = 27.00
        assertEquals(new BigDecimal("430.50"), s3.scatterP1Total());
        assertEquals(new BigDecimal("69.00"), s3.staffDTotal());
        assertEquals(new BigDecimal("27.00"), s3.managerMTotal());
        BigDecimal totalGross = s3.warehouseTotalPay().add(s3.p0Total()).add(s3.staffDTotal())
                .add(s3.managerMTotal()).add(s3.scatterP1Total()).add(s3.platformRetainedTotal());
        assertEquals(new BigDecimal("8100.00"), totalGross);
    }

    @Test
    void warehouseServiceScoreEvaluatesSABCAndTriggersTrafficControl() {
        var s = V3WarehouseDispatchEngine.evaluateMonthlyScore(new V3WarehouseDispatchEngine.ServiceScoreInput(
                1L, "2026-11", new BigDecimal("0.995"), new BigDecimal("1.5"),
                new BigDecimal("0.999"), 0, false, new BigDecimal("0.98"), 0));
        assertEquals("S", s.tierGrade());
        assertEquals(new BigDecimal("100.00"), s.totalScore());
        assertEquals(new BigDecimal("1.50"), s.dispatchWeight());
        assertFalse(s.freezeNewLeads());

        var c = V3WarehouseDispatchEngine.evaluateMonthlyScore(new V3WarehouseDispatchEngine.ServiceScoreInput(
                2L, "2026-11", new BigDecimal("0.960"), new BigDecimal("45.0"),
                new BigDecimal("0.970"), 2, false, new BigDecimal("0.60"), 2));
        assertEquals("C", c.tierGrade());
        assertTrue(c.freezeNewLeads());
        assertTrue(c.triggerSwitch15d());
    }

    @Test
    void claimRateUsesManualThreePerThousandAndDeductsFourPerExtraThousandth() {
        java.util.function.Function<BigDecimal, BigDecimal> claimScore = rate -> V3WarehouseDispatchEngine
                .evaluateMonthlyScore(new V3WarehouseDispatchEngine.ServiceScoreInput(
                        3L, "2026-11", new BigDecimal("0.995"), rate,
                        new BigDecimal("0.999"), 0, false, new BigDecimal("0.98"), 0)).claimScore();

        // 3‰ 即每万单 30 笔仍为满分，不再按每万单 3 笔误判
        assertEquals(new BigDecimal("30.00"), claimScore.apply(new BigDecimal("30.000")));
        assertEquals(new BigDecimal("30.00"), claimScore.apply(new BigDecimal("9.000")));
        // 每超 1‰ 即每万单 10 笔扣 4 分，不足一档按一档计
        assertEquals(new BigDecimal("26.00"), claimScore.apply(new BigDecimal("30.001")));
        assertEquals(new BigDecimal("26.00"), claimScore.apply(new BigDecimal("40.000")));
        assertEquals(new BigDecimal("22.00"), claimScore.apply(new BigDecimal("40.001")));
        assertEquals(new BigDecimal("0.00"), claimScore.apply(new BigDecimal("105.000")));
    }

    @Test
    void antiPoachingThreeLocksMaskBeforeSignLock180DaysAndSplitForfeiture5050() {
        Map<String, Object> raw = Map.of(
                "companyName", "广东美肌源生物科技有限公司",
                "creditCode", "91440101MA59XXXXXX",
                "contactPhone", "13800138000",
                "provinceCity", "广东广州",
                "estDailyOrders", 3500
        );
        Map<String, Object> masked = V3WarehouseDispatchEngine.buildInquiryViewForWarehouse(raw, false);
        assertEquals(Boolean.TRUE, masked.get("masked"));
        assertFalse(String.valueOf(masked.get("companyName")).contains("美肌源"));
        assertFalse(String.valueOf(masked.get("contactPhone")).contains("13800138000"));

        Map<String, Object> unmasked = V3WarehouseDispatchEngine.buildInquiryViewForWarehouse(raw, true);
        assertEquals("13800138000", unmasked.get("contactPhone"));

        LocalDateTime scanAt = LocalDateTime.of(2026, 11, 26, 10, 0);
        var lock = V3WarehouseDispatchEngine.confirmShowingScan("SC-9901", scanAt);
        assertEquals(scanAt.plusDays(180), lock.protectUntil());

        var pen = V3WarehouseDispatchEngine.executePoachPenalty(new BigDecimal("80000.00"));
        assertEquals(new BigDecimal("40000.00"), pen.promoterCompensation50Pct());
        assertEquals(new BigDecimal("40000.00"), pen.platformRiskPool50Pct());
        assertTrue(pen.warehouseBlacklisted());
    }

    @Test
    void negativeMarginDispatchIsHardBlocked() {
        assertThrows(BizException.class, () -> V3WarehouseDispatchEngine.assertPositiveDispatchMargin(
                new BigDecimal("1.90"), new BigDecimal("2.50"), new BigDecimal("1.80")));
        assertDoesNotThrow(() -> V3WarehouseDispatchEngine.assertPositiveDispatchMargin(
                new BigDecimal("2.50"), new BigDecimal("2.50"), new BigDecimal("2.10")));
    }

    @Test
    void negativeMarginCheckUsesRealOrderFactorInsteadOfFixedFifteenCents() {
        // 底价 2.00、平价 2.20：折算系数 2 时每实票池一为 0.30，须拦截；系数 1 时 0.15，可放行
        assertThrows(BizException.class, () -> V3WarehouseDispatchEngine.assertPositiveDispatchMargin(
                new BigDecimal("2.20"), new BigDecimal("2.20"), new BigDecimal("2.00"), new BigDecimal("2.00")));
        assertDoesNotThrow(() -> V3WarehouseDispatchEngine.assertPositiveDispatchMargin(
                new BigDecimal("2.20"), new BigDecimal("2.20"), new BigDecimal("2.00"), BigDecimal.ONE));
        // 折算系数缺失或超出范围时不得按 1 兜底放行
        assertThrows(BizException.class, () -> V3WarehouseDispatchEngine.assertPositiveDispatchMargin(
                new BigDecimal("9.00"), new BigDecimal("2.20"), new BigDecimal("2.00"), null));
        assertThrows(BizException.class, () -> V3WarehouseDispatchEngine.assertPositiveDispatchMargin(
                new BigDecimal("9.00"), new BigDecimal("2.20"), new BigDecimal("2.00"), new BigDecimal("6.00")));
        assertThrows(BizException.class, () -> V3WarehouseDispatchEngine.assertPositiveDispatchMargin(
                new BigDecimal("9.00"), new BigDecimal("2.20"), new BigDecimal("2.00"), new BigDecimal("0.50")));
    }

    @Test
    void quarterlyGradingSupportsCrossJumpPureDirectExemptAndManagerSubsidySuspension() {
        // D1 纯直拓达 16,500 单/天（>= D4 纯直拓豁免线 16,000），即使 0 名 P1 也跨档直升 D4
        var jump = V3DirectKpiAndHrEngine.evaluateQuarterlyGrade("D1", false, 16500, 0, 0, 0, 0);
        assertEquals("D4", jump.nextGrade());

        // D4 业绩下滑仅够 D1，单季缓冲最多降 1 档至 D3
        var buffered = V3DirectKpiAndHrEngine.evaluateQuarterlyGrade("D4", false, 2000, 0, 0, 0, 0);
        assertEquals("D3", buffered.nextGrade());

        // M3 直管在岗 D 跌至 1 人（<2人），暂停管理补贴退回 D 档
        var revert = V3DirectKpiAndHrEngine.evaluateQuarterlyGrade("M3", false, 8000, 2000, 10000, 1, 0);
        assertTrue(revert.subsidySuspendedRevertToD());
        assertTrue(revert.nextGrade().startsWith("D"));
    }

    @Test
    void monthlyProcessKpiFlyOrderVetoHoldUnpaidPayrollAndZhirenGatewayIdempotency() {
        // 私飞单一票否决归 0
        var veto = V3DirectKpiAndHrEngine.calcStaffDMonthlyKpi(30, BigDecimal.ONE, 20, 10, 5, true);
        assertEquals(new BigDecimal("0.0000"), veto.kpiCoeff());

        // 货主未回款挂起时，自聘基本薪与过程绩效照常足额发放
        var slip = V3DirectKpiAndHrEngine.buildMonthlyPayroll(
                "M2", new BigDecimal("1.0000"), new BigDecimal("5000.00"), new BigDecimal("1000.00"), new BigDecimal("3200.00"));
        assertEquals(new BigDecimal("4500.00"), slip.basePay());
        assertEquals(new BigDecimal("2500.00"), slip.processKpiPay());
        assertEquals(new BigDecimal("13000.00"), slip.totalPayableNow());
        assertEquals(new BigDecimal("3200.00"), slip.unpaidHoldCommission());

        // 跨月负向冲红与飞单基因拦截
        var rev = V3DirectKpiAndHrEngine.buildCrossMonthReversal(99L, new BigDecimal("500.00"), new BigDecimal("300.00"));
        assertEquals(new BigDecimal("-500.00"), rev.negativeAmount());
        assertEquals("PAUSED_NEGATIVE_BALANCE", rev.holdStatus());

        assertThrows(BizException.class, () -> V3DirectKpiAndHrEngine.assertLeadSourceAllowedForTrack("SYSTEM_LEAD", "EXT_P"));

        // 知人网关幂等校验与离职归口自动移交
        var router = new HrSystemPort.HrGatewayRouter("zhiren");
        var ack1 = router.dispatchCommissionBill("ZR-10086", "2026-11", new BigDecimal("8000"), new BigDecimal("2000"));
        var ack2 = router.dispatchCommissionBill("ZR-10086", "2026-11", new BigDecimal("8000"), new BigDecimal("2000"));
        assertEquals(ack1.traceId(), ack2.traceId());
        assertEquals("SYNCED_TO_ZHIREN", ack1.status());

        var syncRes = router.handleZhirenStaffSyncEvent("ZR-10086", "RESIGNED", 501L, 502L);
        assertEquals(502L, syncRes.get("reassignedInternalOwnerId"));
        assertEquals(Boolean.TRUE, syncRes.get("externalTeamRightsUntouched"));
    }
}
