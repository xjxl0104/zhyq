package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("附件四~六压测：双11单仓90万单逾期回款零垫资与四季度直营ROI全盘对账测试")
class V3Double11StressAndRoiReconciliationTest {

    @Mock V3Mappers.ContractV3ExtMapper contractExtMapper;
    @Mock V3Mappers.ContractSubWarehouseMapper subWhMapper;
    @Mock V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    @Mock V3Mappers.ContractCommissionPlanMapper planMapper;
    @Mock MktV3PersistenceService persistenceService;

    @BeforeAll
    static void initLambda() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, V3Entities.CommissionV3Ledger.class);
        TableInfoHelper.initTableInfo(assistant, V3Entities.ContractSubWarehouse.class);
    }

    @Test
    @DisplayName("1. 附件四极端压测：双11逾期仓90万单10余万绩效100%挂起HOLD_UNPAID，回款仓照发，平台垫资恒等于0.00元")
    void double11NineHundredThousandOrdersZeroAdvanceStressTest() {
        MktV3DailyAccrualService accrual = new MktV3DailyAccrualService(
                contractExtMapper, subWhMapper, ledgerMapper, persistenceService);
        MktV3CalendarAndTaxOrchestrator cal = new MktV3CalendarAndTaxOrchestrator(
                persistenceService, accrual, null, null, null, null, ledgerMapper);

        // 模拟双11峰值：逾期云仓 201 单月 30 天累计发 900,000 单（日均 30,000 单），正常回款仓 202 月发 150,000 单（日均 5,000 单）
        when(persistenceService.resolveWeightsForContractAndMonth(any(), any(), any()))
                .thenReturn(V3DualPoolEngine.defaultTeamWeights("P4_P2_P1"));
        when(subWhMapper.selectList(any())).thenReturn(List.of());
        when(ledgerMapper.selectCount(any())).thenReturn(0L);

        List<V3Entities.CommissionV3Ledger> dbRows = new ArrayList<>();
        when(ledgerMapper.insert(any(V3Entities.CommissionV3Ledger.class))).thenAnswer(inv -> {
            V3Entities.CommissionV3Ledger r = inv.getArgument(0);
            r.setId((long) (dbRows.size() + 1));
            dbRows.add(r);
            return 1;
        });

        int totalOverdueWhOrders = 0;
        BigDecimal totalOverduePool1 = BigDecimal.ZERO;
        for (int day = 1; day <= 30; day++) {
            var sOverdue = accrual.accrueContractDailyShipments(2001L, LocalDate.of(2026, 11, day), List.of(
                    new MktV3DailyAccrualService.WarehouseDailyShipments(201L, 30_000, 0, 0, false)
            ), true);
            totalOverdueWhOrders += sOverdue.totalStdOrders();
            totalOverduePool1 = totalOverduePool1.add(sOverdue.totalPool1());

            accrual.accrueContractDailyShipments(2002L, LocalDate.of(2026, 11, day), List.of(
                    new MktV3DailyAccrualService.WarehouseDailyShipments(202L, 5_000, 0, 0, false)
            ), true);
        }

        assertEquals(900_000, totalOverdueWhOrders);
        // 每日 5000*0.15 + 25000*0.10 = 3250 元，30天池一合计 97,500.00 元（加溢价超10万）
        assertEquals(new BigDecimal("97500.00"), totalOverduePool1);
        assertTrue(dbRows.stream().allMatch(r -> "HOLD_UNPAID".equals(r.getHoldStatus())));

        // 15 号实收核销：合同 2001 逾期未回款 -> 0 行解冻，平台垫资 0.00 元；合同 2002 已回款 -> 正常解冻发放
        Map<String, Object> unpaidRes = cal.runDay15ReceiptPenetration(2001L, "2026-11", false, 2);
        assertEquals("HOLD_UNPAID", unpaidRes.get("holdStatus"));
        assertEquals(0, unpaidRes.get("releasedRows"));
        assertEquals(new BigDecimal("0.00"), unpaidRes.get("platformAdvanceAmount"));
        assertEquals(true, unpaidRes.get("twoMonthOverdueStopShipAlert"));

        when(ledgerMapper.update(isNull(), any())).thenReturn(120);
        Map<String, Object> paidRes = cal.runDay15ReceiptPenetration(2002L, "2026-11", true, 0);
        assertEquals("CUSTOMER_PAID", paidRes.get("holdStatus"));
        assertEquals(120, paidRes.get("releasedRows"));
        assertEquals(new BigDecimal("0.00"), paidRes.get("platformAdvanceAmount"));

        // 自聘员工并薪保护：即使名下含未回款挂起 ¥8,500，基本底薪与过程薪仍 100% 照发，平台不垫付未回款提成
        var payroll = V3DirectKpiAndHrEngine.buildMonthlyPayroll(
                "D3", new BigDecimal("1.00"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("8500.00"));
        assertEquals(new BigDecimal("5040.00"), payroll.basePay());
        assertEquals(new BigDecimal("6300.00"), payroll.totalPayableNow());
        assertEquals(new BigDecimal("8500.00"), payroll.unpaidHoldCommission());
    }

    @Test
    @DisplayName("2. 附件五/六精算对账：自聘 D1 单兵日均1万单（系统单与地推单各半）园区月净利超 1.2 万元")
    void annexFiveDirectSalesSingleSoldierProfitabilityReconciliation() {
        // 系统单 5,000 单/天 + 自主地推 5,000 单/天，月 30 天 = 300,000 单
        var sysDay = V3DualPoolEngine.calcDirectSalesDailySplit(new V3DualPoolEngine.DirectSplitInput(
                V3DualPoolEngine.DirectScenario.SYS_20, 5000,
                new BigDecimal("2.50"), new BigDecimal("2.50"), true, false
        ));
        var selfDay = V3DualPoolEngine.calcDirectSalesDailySplit(new V3DualPoolEngine.DirectSplitInput(
                V3DualPoolEngine.DirectScenario.GROUND_40, 5000,
                new BigDecimal("2.50"), new BigDecimal("2.50"), true, false
        ));

        BigDecimal monthParkGrossRetain = sysDay.platformRetainedTotal()
                .add(selfDay.platformRetainedTotal())
                .multiply(BigDecimal.valueOf(30));
        BigDecimal staffMonthlyCostWithSocial = new BigDecimal("7000.00"); // D1 5,000 + 社保摊销 ~2,000
        BigDecimal parkNetProfit = monthParkGrossRetain.subtract(staffMonthlyCostWithSocial);

        assertTrue(parkNetProfit.compareTo(new BigDecimal("12000.00")) > 0,
                "园区单兵扣除底薪社保后月净利须大于 12,000 元，实算为: " + parkNetProfit);
    }
}
