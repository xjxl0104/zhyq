package com.zhyq.park.marketing;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.marketing.entity.*;
import com.zhyq.park.marketing.governance.MktBackToBackClaimService;
import com.zhyq.park.marketing.governance.MktCustomerSkuAsnCreditService;
import com.zhyq.park.marketing.governance.MktWarehouseInspectionAndSlaService;
import com.zhyq.park.marketing.mapper.*;
import com.zhyq.park.marketing.open.ErpReconciliationService;
import com.zhyq.park.marketing.service.*;
import com.zhyq.park.marketing.settlement.MktWarehouseSettlementService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * V138 SQL 合规守卫 + P1 第二批（STD-05/06/07/08/12 · DEV-11~14 & DEV-18）全链路回归单测。
 */
class V138AndFulfillmentGovernanceP1Test {

    private final ObjectMapper json = new ObjectMapper();

    @BeforeAll
    static void initMybatisTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> type : List.of(
                MktWarehouseSettlement.class, MktWarehouseSettlementLine.class,
                MktServiceFeeBill.class, MktServiceFeeBillLine.class,
                MktReferralOrder.class, MktWarehouse.class, MktErpReconcileSnapshot.class)) {
            TableInfoHelper.initTableInfo(assistant, type);
        }
    }

    @Test
    void v142MigrationIsPurelyAdditiveWithZeroAlterAndUtf8mb4UnicodeCi() throws Exception {
        Path p = Path.of("src/main/resources/db/migration/V142__cloud_warehouse_fulfillment_governance_p1.sql");
        if (!Files.exists(p)) {
            p = Path.of("backend/src/main/resources/db/migration/V142__cloud_warehouse_fulfillment_governance_p1.sql");
        }
        assertThat(Files.exists(p)).isTrue();
        String sql = Files.readString(p, StandardCharsets.UTF_8);
        String upper = sql.replaceAll("(?m)^\\s*--.*$", "").toUpperCase(Locale.ROOT);
        assertThat(upper).contains(
                "CREATE TABLE IF NOT EXISTS CRM_WAREHOUSE_INSPECTION",
                "CREATE TABLE IF NOT EXISTS CRM_WAREHOUSE_SLA_DAILY",
                "CREATE TABLE IF NOT EXISTS CRM_WAREHOUSE_CLAIM_ORDER",
                "CREATE TABLE IF NOT EXISTS CRM_CUSTOMER_SKU",
                "CREATE TABLE IF NOT EXISTS CRM_INBOUND_ASN",
                "CREATE TABLE IF NOT EXISTS CRM_CUSTOMER_CREDIT_PROFILE",
                "UNIQUE KEY UK_CLAIM_NO",
                "UNIQUE KEY UK_ASN_NO",
                "UNIQUE KEY UK_WH_SLA_DAY"
        );
        assertThat(upper).doesNotContain("ALTER TABLE", "DROP TABLE", "TRUNCATE TABLE");
        assertThat(sql).contains("utf8mb4_unicode_ci");
    }

    @Test
    void std05AndStd06EvaluateInspectionStarWeightAndSlaRedlines() {
        LocalDate today = LocalDate.of(2026, 11, 27);
        // 五星金牌仓：五证全过 + 验仓 82 分(>=75) + 保单有效 + 季度综合分 >= 90 -> 5星 1.30x
        var fiveStar = MktWarehouseInspectionAndSlaService.evaluateInspectionPure(
                true, true, true, true, true, today.plusDays(90), today,
                22, 21, 20, 19,
                new BigDecimal("95"), new BigDecimal("90"), new BigDecimal("90"), new BigDecimal("90"));
        assertThat(fiveStar.admitQualified()).isTrue();
        assertThat(fiveStar.totalInspectScore()).isEqualTo(82);
        assertThat(fiveStar.starLevel()).isEqualTo(5);
        assertThat(fiveStar.dispatchWeight()).isEqualByComparingTo("1.30");

        // 消防缺失一票否决 -> 禁止上线且派单权重熔断为 0.00x
        var fireVeto = MktWarehouseInspectionAndSlaService.evaluateInspectionPure(
                true, false, true, true, true, today.plusDays(90), today,
                24, 24, 24, 24,
                new BigDecimal("95"), new BigDecimal("95"), new BigDecimal("95"), new BigDecimal("95"));
        assertThat(fireVeto.admitQualified()).isFalse();
        assertThat(fireVeto.dispatchWeight()).isEqualByComparingTo("0.00");

        // SLA 红线校验：16:00 推单 1000 揽收 980 (98.00% < 99%) -> cutoffQualified=false
        var slaFail = MktWarehouseInspectionAndSlaService.evaluateSlaPure(
                1000, 980, 500, 485, 1000, 0, 0, false);
        assertThat(slaFail.cutoffQualified()).isFalse();
        assertThat(slaFail.douyinQualified()).isTrue();
        assertThat(slaFail.allQualified()).isFalse();
    }

    @Test
    void std07BackToBackClaimEnforces500CapGlassExemptionAndDirectSettlementDeduction() {
        // 1. 常规在途丢件申报 680 元 -> 触发 500 元封顶
        var capped = MktBackToBackClaimService.evaluateClaimPure(
                "CLM-LOST-EXP", new BigDecimal("680.00"), false, "TIMEOUT_AUTO_LIABLE");
        assertThat(capped.approvedPayout()).isEqualByComparingTo("500.00");
        assertThat(capped.deductStatus()).isEqualTo("PENDING_DEDUCT");

        // 2. 玻璃/液体裸装拒加固 -> 保丢不包损 0.00 元免责
        var glassExempt = MktBackToBackClaimService.evaluateClaimPure(
                "CLM-DMG-FRG", new BigDecimal("320.00"), true, "TIMEOUT_AUTO_LIABLE");
        assertThat(glassExempt.approvedPayout()).isEqualByComparingTo("0.00");
        assertThat(glassExempt.deductStatus()).isEqualTo("EXEMPT");

        // 3. 验证 MktWarehouseSettlementService 生成结算单时自动从应付云仓款中 100% 背靠背直扣，且对账守卫兼容通过！
        var settlements = mock(MktWarehouseSettlementMapper.class);
        var lines = mock(MktWarehouseSettlementLineMapper.class);
        var bills = mock(MktServiceFeeBillMapper.class);
        var payments = mock(MktDirectSignPaymentMapper.class);
        var orders = mock(MktReferralOrderMapper.class);
        var warehouses = mock(MktWarehouseMapper.class);
        var reconcile = mock(MktErpReconcileSnapshotMapper.class);
        var reconciliation = mock(ErpReconciliationService.class);
        var commissions = mock(MktCommissionService.class);
        var notices = mock(MktNoticeService.class);
        var commissionRows = mock(MktPromoterCommissionMapper.class);
        var billLines = mock(MktServiceFeeBillLineMapper.class);
        var contracts = mock(MktServiceContractMapper.class);
        var grades = mock(MktCustomerGradeMapper.class);
        var proofs = mock(MktPaymentProofService.class);
        var audit = mock(MktAuditService.class);
        var claimSvc = mock(MktBackToBackClaimService.class);

        MktWarehouseSettlementService svc = new MktWarehouseSettlementService(
                settlements, lines, bills, payments, orders, warehouses, reconcile, reconciliation,
                commissions, notices, commissionRows, billLines, contracts, grades, proofs, audit, json);
        svc.setClaimService(claimSvc);

        MktWarehouse wh = new MktWarehouse();
        wh.setId(11L);
        wh.setJoinStatus(5);
        wh.setOrderMode("yunshan");
        wh.setFeeModel("{\"perOrder\":3.00,\"perItem\":0.50}");
        when(warehouses.selectOne(any())).thenReturn(wh);
        when(settlements.selectCount(any())).thenReturn(0L);

        MktServiceFeeBill bill = new MktServiceFeeBill();
        bill.setId(20L);
        bill.setWarehouseId(11L);
        bill.setStatus(4);
        bill.setAmount(new BigDecimal("1200.00"));
        when(bills.selectList(any())).thenReturn(List.of(bill));

        MktServiceFeeBillLine bl = new MktServiceFeeBillLine();
        bl.setReferralOrderId(30L);
        when(billLines.selectList(any())).thenReturn(List.of(bl));

        MktReferralOrder ord = new MktReferralOrder();
        ord.setId(30L);
        ord.setWarehouseId(11L);
        ord.setStatus(2);
        ord.setPackages(200);
        ord.setQty(400);
        ord.setPoolAmount(new BigDecimal("50.00"));
        when(orders.selectById(30L)).thenReturn(ord);

        // 原应付云仓 = 200*3.00 + 400*0.50 = 800.00 元；存在一笔 500.00 元已定责理赔单 -> 实付直扣为 300.00 元！
        when(claimSvc.lockPendingClaims(11L)).thenReturn(
                List.of(new MktBackToBackClaimService.PendingClaimRow(77L, "CLM-01", new BigDecimal("500.00"))));
        doAnswer(i -> { i.getArgument(0, MktWarehouseSettlement.class).setId(801L); return 1; })
                .when(settlements).insert(any(MktWarehouseSettlement.class));

        var created = svc.generate(11L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
        assertThat(created.getAmount()).isEqualByComparingTo("300.00");

        ArgumentCaptor<MktWarehouseSettlementLine> lineCap = ArgumentCaptor.forClass(MktWarehouseSettlementLine.class);
        verify(lines).insert(lineCap.capture());
        assertThat(lineCap.getValue().getAmount()).isEqualByComparingTo("300.00");
        assertThat(lineCap.getValue().getSnapshotJson()).contains("claimDeductAmount", "500.00", "CLM-01");
        verify(claimSvc).markClaimsDeducted(List.of(77L), List.of(), 801L);
    }

    @Test
    void std08AndStd12VerifyAsnFreeInspectBoundaryAndHazardCreditGate() {
        // 1. SKU 26*15*14 = 5460 cm³ -> 泡重 0.683 kg > 实重 0.520 kg，推荐 7#加大标箱
        var sku = MktCustomerSkuAsnCreditService.evaluateSkuPure(
                520, new BigDecimal("26"), new BigDecimal("15"), new BigDecimal("14"));
        assertThat(sku.volumetricWeightKg()).isEqualByComparingTo("0.683");
        assertThat(sku.billableWeightKg()).isEqualByComparingTo("0.683");
        assertThat(sku.recommendedBoxCode()).isEqualTo("7#加大");

        // 2. ASN 实收 2000 件 -> 2.5% 免检额 = 50 件：抽检 50 件时锁死 0.00 元；抽检 150 件时仅对超额 100 件收 15.00 元
        var asnFree = MktCustomerSkuAsnCreditService.evaluateAsnPure(2000, 50, new BigDecimal("0.15"), 0);
        assertThat(asnFree.freeInspectQuota()).isEqualTo(50);
        assertThat(asnFree.inspectFee()).isEqualByComparingTo("0.00");

        var asnOver = MktCustomerSkuAsnCreditService.evaluateAsnPure(2000, 150, new BigDecimal("0.15"), 10);
        assertThat(asnOver.billableInspectQty()).isEqualTo(100);
        assertThat(asnOver.inspectFee()).isEqualByComparingTo("15.00");
        assertThat(asnOver.labelFee()).isEqualByComparingTo("2.00");

        // 3. STD-12 禁限品一票否决与 L2 60天月结 +2.0% 资金费
        var blocked = MktCustomerSkuAsnCreditService.evaluateCreditPure("HAZARD_BLOCKED", true, 0);
        assertThat(blocked.inboundAllowed()).isFalse();
        assertThat(blocked.approvalStatus()).isEqualTo("BLOCKED");

        var l2 = MktCustomerSkuAsnCreditService.evaluateCreditPure("CLEAN", true, 60);
        assertThat(l2.creditTier()).isEqualTo("L2");
        assertThat(l2.capitalCostRatePct()).isEqualByComparingTo("2.00");
        assertThat(l2.requiredApproverRole()).isEqualTo("PARK_GM");
    }
}
