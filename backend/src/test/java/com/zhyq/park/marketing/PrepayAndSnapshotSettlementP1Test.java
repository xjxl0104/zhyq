package com.zhyq.park.marketing;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.marketing.entity.*;
import com.zhyq.park.marketing.finance.MktPrepayPoolService;
import com.zhyq.park.marketing.mapper.*;
import com.zhyq.park.marketing.open.ErpEventContract;
import com.zhyq.park.marketing.open.ErpReconciliationService;
import com.zhyq.park.marketing.quote.rate.QuoteCard;
import com.zhyq.park.marketing.service.*;
import com.zhyq.park.marketing.settlement.MktRateSnapshotSettlementCalculator;
import com.zhyq.park.marketing.settlement.MktWarehouseSettlementService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * STD-09 / STD-10 P1 核心回归单测：
 * 1. ERP v1.2 实重/泡重取大、黑吉辽蒙青甘宁 7 省与新藏专列流向识别、每日卡板日快照解析；
 * 2. 预付 7 天资金池最低 2.00 元/单红线、水位分级与负数停单锁判定；
 * 3. 云仓结算单读取签约冻结 QuoteCard 快照逐项核销（含 8% 流向考核补收、坪效达标免仓租、独立套袋 +1 BU）及 MktWarehouseSettlementService 接线。
 */
class PrepayAndSnapshotSettlementP1Test {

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
    void erpV12ParsesVolumetricWeightNw7XzFlowAndPalletDaily() throws Exception {
        String shippedJson = """
                {
                  "event": "order.shipped",
                  "order_no": "OUT-V12-001",
                  "occurred_at": "2026-11-26T15:00:00+08:00",
                  "warehouse_code": "WH-01",
                  "customer_code": "CUST-01",
                  "qty": 3,
                  "packages": 1,
                  "logistics": {
                    "tracking_no": "YT99887766",
                    "carrier": "圆通",
                    "dest_province": "黑龙江省",
                    "actual_weight_kg": 0.420,
                    "length_cm": 40.0,
                    "width_cm": 20.0,
                    "height_cm": 10.0,
                    "box_code": "7#加大",
                    "protective_bu": 2
                  }
                }
                """;
        ErpEventContract.Event ev = ErpEventContract.parseAndValidate(json.readTree(shippedJson));
        assertThat(ev.hasV12ShipmentExt()).isTrue();
        assertThat(ev.isNw7Flow()).isTrue();
        assertThat(ev.isXzFlow()).isFalse();
        // 40 * 20 * 10 / 8000 = 1.000 kg > 实重 0.420 kg
        assertThat(ev.volumetricWeightKg()).isEqualByComparingTo("1.000");
        assertThat(ev.billableWeightKg()).isEqualByComparingTo("1.000");
        assertThat(ev.protectiveBu()).isEqualTo(2);

        String palletJson = """
                {
                  "warehouse_code": "WH-01",
                  "customer_code": "CUST-01",
                  "biz_date": "2026-11-26",
                  "pallet_count": 18.50,
                  "return_order_count": 4,
                  "vas_amount": 36.50,
                  "vas_detail": {"制标贴小标": 200}
                }
                """;
        ErpEventContract.PalletDaily pd = ErpEventContract.parsePalletDaily(json.readTree(palletJson));
        assertThat(pd.bizDate()).isEqualTo(LocalDate.of(2026, 11, 26));
        assertThat(pd.palletCount()).isEqualByComparingTo("18.50");
        assertThat(pd.returnOrderCount()).isEqualTo(4);
        assertThat(pd.vasAmount()).isEqualByComparingTo("36.50");
    }

    @Test
    void prepaySevenDayFloorAndWaterLevelClassificationFollowStd10() {
        // 低于 2.00 元/单时强制按 2.00 兜底：2.00 * 500 * 7 = 7000.00
        assertThat(MktPrepayPoolService.requiredSevenDayDeposit(500, new BigDecimal("1.50"), 7))
                .isEqualByComparingTo("7000.00");
        // 高于 2.00 元/单时按核定综合单价：3.60 * 500 * 7 = 12600.00
        assertThat(MktPrepayPoolService.requiredSevenDayDeposit(500, new BigDecimal("3.60"), 7))
                .isEqualByComparingTo("12600.00");

        // 3 天消耗线 = 500 * 3.00 * 3 = 4500.00
        assertThat(MktPrepayPoolService.classifyWaterLevel(new BigDecimal("5000.00"), 500, new BigDecimal("3.00"), 3))
                .isEqualTo("SAFE");
        assertThat(MktPrepayPoolService.classifyWaterLevel(new BigDecimal("4499.99"), 500, new BigDecimal("3.00"), 3))
                .isEqualTo("WARN_LOW");
        assertThat(MktPrepayPoolService.classifyWaterLevel(new BigDecimal("-0.01"), 500, new BigDecimal("3.00"), 3))
                .isEqualTo("LOCKED_NEGATIVE");
    }

    @Test
    void frozenRateCardCalculatorAppliesNw7SurchargeProtectiveBuAndPalletFreeRentWaiver() throws Exception {
        String cardJson = """
                {
                  "scopeNote": "不含税底价，专票加6%，含7天调价备案",
                  "fields": {
                    "packSingle": 0.50,
                    "packBatch": 0.30,
                    "includedItems": 3,
                    "extraItem": 0.10,
                    "storageDaily": 2.50,
                    "freeTickets": 15,
                    "invoiceSpecial": 6
                  },
                  "services": { "退件回仓上架": 1.50 },
                  "boxSpecs": [
                    { "code": "7#加大", "name": "7#加大箱", "lengthCm": 27, "widthCm": 13, "heightCm": 16, "materialSpec": "170/150/150", "price": 0.74 }
                  ],
                  "auxMaterials": { "bubbleWrap": 0.10 },
                  "stdRules": { "batchMinOrders": 5, "bagCountsAsBu": 1 },
                  "carriers": [
                    {
                      "name": "圆通",
                      "templateType": "tongda",
                      "heavyRule": "labelKg",
                      "rates": { "0-0.3": 1.60, "0.5-1": 2.10 },
                      "xzRates": { "0.5-1": 15.00 },
                      "flowLimitPct": 8,
                      "flowSurchargePerParcel": 0.50
                    }
                  ]
                }
                """;
        QuoteCard card = QuoteCard.parse(json.readTree(cardJson));

        // 构造 1 天账期内 20 票订单，其中 4 票发往黑龙江（占比 20% > 8%，超额 12% = 2.4 票 × 0.50 = 1.20 元补收）
        List<MktReferralOrder> orderList = new ArrayList<>();
        Map<Long, MktRateSnapshotSettlementCalculator.ParcelFact> extMap = new HashMap<>();
        for (long i = 1; i <= 20; i++) {
            MktReferralOrder o = new MktReferralOrder();
            o.setId(i);
            o.setCustomerId(88L);
            o.setWarehouseId(11L);
            o.setQty(3);
            o.setPackages(1);
            orderList.add(o);
            extMap.put(i, new MktRateSnapshotSettlementCalculator.ParcelFact(
                    new BigDecimal("0.80"),
                    i <= 4, // 4 票东北西北流向
                    false,
                    "圆通",
                    "7#加大",
                    1 // 每票 1 个独立套袋防护 -> 3 + 1 = 4 BU -> 超首含 3 BU 续 1 BU (+0.10元)
            ));
        }

        // 在库平均 1.0 板，日均 20 票 -> 坪效 20.00 >= 15 -> 达标自动免仓租！
        var highEffPallet = new MktRateSnapshotSettlementCalculator.PalletSummary(
                new BigDecimal("1.00"), 2, new BigDecimal("5.00"));
        LocalDate day = LocalDate.of(2026, 11, 26);

        var res = MktRateSnapshotSettlementCalculator.calculatePure(
                4L, card, orderList, extMap, highEffPallet,
                day, day, 60, 20, new BigDecimal("200.00"), new BigDecimal("10.00"));

        assertThat(res.snapshotPayload().get("pricingSource")).isEqualTo("STD_RATE_CARD_SNAPSHOT");
        assertThat(res.snapshotPayload().get("freeRentQualified")).isEqualTo(true);
        assertThat((BigDecimal) res.snapshotPayload().get("storageCost")).isEqualByComparingTo("0.00");
        // 快递费：20 * 2.10 = 42.00；流向补收：(20%-8%) * 20 * 0.50 = 1.20
        assertThat((BigDecimal) res.snapshotPayload().get("freightCost")).isEqualByComparingTo("42.00");
        assertThat((BigDecimal) res.snapshotPayload().get("flowSurcharge")).isEqualByComparingTo("1.20");
        // 打包费：批量日均20>=5 -> 首价0.30 + 续1BU*0.10 = 0.40 * 20 = 8.00
        assertThat((BigDecimal) res.snapshotPayload().get("packingCost")).isEqualByComparingTo("8.00");
        // 包材费：(0.74 + 0.10) * 20 = 16.80
        assertThat((BigDecimal) res.snapshotPayload().get("boxMaterialCost")).isEqualByComparingTo("16.80");
        // 客退增值：2 * 1.50 + 5.00 = 8.00；税前合计 = 42 + 1.2 + 8 + 16.8 + 0 + 8 = 76.00；6%专票 = 4.56；应付 = 80.56
        assertThat(res.totalPayable()).isEqualByComparingTo("80.56");

        // 对比低坪效场景：在库 5.0 板，日均 20 票 -> 坪效 4.00 < 15 -> 不免租，收 5 * 2.50 * 1 = 12.50 元仓租
        var lowEffPallet = new MktRateSnapshotSettlementCalculator.PalletSummary(
                new BigDecimal("5.00"), 0, BigDecimal.ZERO);
        var resLowEff = MktRateSnapshotSettlementCalculator.calculatePure(
                4L, card, orderList, extMap, lowEffPallet,
                day, day, 60, 20, new BigDecimal("200.00"), new BigDecimal("10.00"));
        assertThat(resLowEff.snapshotPayload().get("freeRentQualified")).isEqualTo(false);
        assertThat((BigDecimal) resLowEff.snapshotPayload().get("storageCost")).isEqualByComparingTo("12.50");
    }

    @Test
    void settlementServiceUsesFrozenRateCardSnapshotWhenAvailable() {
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
        var snapshotCalc = mock(MktRateSnapshotSettlementCalculator.class);

        MktWarehouseSettlementService svc = new MktWarehouseSettlementService(
                settlements, lines, bills, payments, orders, warehouses, reconcile, reconciliation,
                commissions, notices, commissionRows, billLines, contracts, grades, proofs, audit, json);
        svc.setSnapshotCalculator(snapshotCalc);

        MktWarehouse wh = new MktWarehouse();
        wh.setId(11L);
        wh.setJoinStatus(5);
        wh.setOrderMode("yunshan");
        // 即使未配置旧版 feeModel，只要合同存在冻结标准价卡快照即可精准结算！
        wh.setFeeModel(null);
        when(warehouses.selectOne(any())).thenReturn(wh);
        when(settlements.selectCount(any())).thenReturn(0L);

        MktServiceFeeBill bill = new MktServiceFeeBill();
        bill.setId(20L);
        bill.setContractId(99L);
        bill.setWarehouseId(11L);
        bill.setAmount(new BigDecimal("150.00"));
        when(bills.selectList(any())).thenReturn(List.of(bill));

        MktServiceFeeBillLine bl = new MktServiceFeeBillLine();
        bl.setReferralOrderId(30L);
        when(billLines.selectList(any())).thenReturn(List.of(bl));

        MktReferralOrder ord = new MktReferralOrder();
        ord.setId(30L);
        ord.setWarehouseId(11L);
        ord.setStatus(2);
        ord.setQty(10);
        ord.setPackages(5);
        ord.setPoolAmount(new BigDecimal("8.00"));
        when(orders.selectById(30L)).thenReturn(ord);

        Map<String, Object> snapPayload = Map.of(
                "qty", 10, "packages", 5, "serviceFee", new BigDecimal("150.00"), "commission", new BigDecimal("8.00"),
                "pricingSource", "STD_RATE_CARD_SNAPSHOT", "rateCardVersion", 4L, "totalPayable", new BigDecimal("80.56"));
        when(snapshotCalc.tryComputeFromFrozenSnapshot(any(), any(), any(), any(), any(), anyInt(), anyInt(), any()))
                .thenReturn(Optional.of(new MktRateSnapshotSettlementCalculator.ItemizedCost(new BigDecimal("80.56"), snapPayload)));
        doAnswer(i -> { i.getArgument(0, MktWarehouseSettlement.class).setId(501L); return 1; })
                .when(settlements).insert(any(MktWarehouseSettlement.class));

        MktWarehouseSettlement created = svc.generate(11L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
        assertThat(created.getAmount()).isEqualByComparingTo("80.56");

        ArgumentCaptor<MktWarehouseSettlementLine> lineCaptor = ArgumentCaptor.forClass(MktWarehouseSettlementLine.class);
        verify(lines).insert(lineCaptor.capture());
        assertThat(lineCaptor.getValue().getSnapshotJson()).contains("STD_RATE_CARD_SNAPSHOT", "80.56");
    }
}
