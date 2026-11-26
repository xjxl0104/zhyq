package com.zhyq.park.marketing.quote.rate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.quote.OrderSampleCalibrator;
import com.zhyq.park.marketing.quote.QuoteRequirements;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

/**
 * STD-00 ～ STD-04 核心标准规则单元测试（覆盖套袋折算+1BU、三大快递模版、30天订单校准、90天3%账期成本与韩束负毛利硬阻断）。
 */
class CloudWarehouseStandardsP0Test {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void std01RejectsFuzzyWordsAndParsesThreeCourierTemplatesBoxesAndTieredServices() throws Exception {
        JsonNode fuzzy = json.readTree("""
                {"scopeNote":"偏远地区面议","fields":{"packBatch":0.3},"carriers":[],"services":{}}
                """);
        assertThatThrownBy(() -> QuoteCard.parse(fuzzy)).isInstanceOf(BizException.class)
                .hasMessageContaining("严禁填写");

        JsonNode v2Card = json.readTree("""
                {
                  "scopeNote":"不含税结算底价，专票加6%，有效期90天",
                  "fields":{"packSingle":0.6,"packBatch":0.3,"includedItems":3,"extraItem":0.1,
                            "storageDaily":2.5,"freeTickets":15,"highVolume":5000,"highStorageDaily":2.0,"highFreeTickets":12,
                            "invoiceNormal":3,"invoiceSpecial":6},
                  "boxSpecs":[{"code":"7#加大","name":"7#加大加强箱","lengthCm":27,"widthCm":13,"heightCm":16,"materialSpec":"170/150/150","price":0.74}],
                  "auxMaterials":{"bubbleWrap":0.10,"gourdFilm":0.05,"pumpCap":0.15},
                  "tieredServices":{"成品组套":{"includedBu":2,"firstPrice":0.60,"extraBuPrice":0.10,"freeNote":"不含贴码"}},
                  "stdRules":{"batchMinOrders":350,"batchMinPercent":70,"bagCountsAsBu":1,"prepayDays":7,"prepayMinPerOrder":2},
                  "services":{"退件回仓上架":1.5,"发货后拦截":0.5,"入库抽检":0},
                  "carriers":[
                    {"name":"圆通","templateType":"tongda","rates":{"0-0.3":1.6,"0.3-0.5":1.8,"0.5-1":2.1,"1-1.5":2.8,"1.5-2":3.3,"2-2.5":3.8,"2.5-3":4.3},
                     "xzRates":{"0-0.3":15,"0.5-1":15},"heavyLabelFee":3.5,"heavyPerKg":1.5,"xzHeavyLabelFee":5,"xzHeavyPerKg":12,
                     "flowLimitPct":8,"flowSurchargePerParcel":0.5,"volumetricDivisor":8000},
                    {"name":"顺丰","templateType":"sfTiered","rates":{"0-0.3":5.0},"volumetricDivisor":6000,"peakSurchargePerParcel":0.6,
                     "sfTiers":[{"regionGroup":"mainland","minOrders":2000,"maxOrders":999999,"first1Kg":5.0,"step1To3Kg":1.5,"first3Kg":7.5,"step3To20Kg":4.5}]},
                    {"name":"邮政","templateType":"emsZone","rates":{"0-0.3":2.2},"volumetricDivisor":8000,"remoteVolumetricDivisor":5000,
                     "emsZones":[{"zone":1,"provinces":"广东","rates":{"0-0.5":2.2,"0.5-1":3.0},"over10KgPerKg":2.5,"volumetricDivisor":8000}]}
                  ]
                }
                """);
        QuoteCard parsed = QuoteCard.parse(v2Card);
        assertThat(parsed.boxSpecs()).hasSize(1);
        assertThat(parsed.boxSpecs().get(0).volumetricKg(BigDecimal.valueOf(8000))).isEqualByComparingTo("0.702");
        assertThat(parsed.carriers()).hasSize(3);
        assertThat(parsed.tieredServices().get("成品组套").extraBuPrice()).isEqualByComparingTo("0.10");
    }

    @Test
    void std02ProtectiveBagsAddToBillableBuAnd90DayCreditAddsThreePercentAndHanshuNegativeMarginIsHardBlocked() throws Exception {
        QuoteCard card = QuoteCard.parse(json.readTree("""
                {
                  "scopeNote":"花都一号仓标准底价",
                  "fields":{"packSingle":0.6,"packBatch":0.3,"includedItems":3,"extraItem":0.1,
                            "storageDaily":2.5,"freeTickets":15,"highVolume":5000,"highStorageDaily":2.0,"highFreeTickets":12,
                            "invoiceNormal":3,"invoiceSpecial":6},
                  "boxSpecs":[{"code":"7#加大","name":"7#加大","lengthCm":27,"widthCm":13,"heightCm":16,"materialSpec":"170/150/150","price":0.74}],
                  "auxMaterials":{"bubbleWrap":0.10,"gourdFilm":0.05},
                  "services":{},
                  "carriers":[{"name":"圆通","rates":{"0-0.3":1.6,"0.3-0.5":1.7,"0.5-1":2.1,"1-1.5":2.9,"1.5-2":2.9,"2-2.5":3.8,"2.5-3":4.3},
                               "xzRates":{"0-0.3":15,"0.5-1":15},"flowLimitPct":8,"flowSurchargePerParcel":0.5}]
                }
                """));

        Map<String, Object> normalized = QuoteRequirements.normalize(Map.ofEntries(
                Map.entry("exactDailyOrders", 4200),
                Map.entry("buPerParcel", 3),
                Map.entry("protectiveBagCount", 2), // 3 BU + 2 套袋 = 5 计费 BU -> 超 3 BU 加 0.20 元
                Map.entry("batchPercent", 90),
                Map.entry("palletCount", 200), // 4200 / 200 = 21 >= 15 免仓租
                Map.entry("boxSpecCode", "7#加大"),
                Map.entry("regionFlowPct", Map.of("northWest7Pct", 14, "xzPct", 0)), // 超 8% 共 6% * 0.5 = 0.03 元/票
                Map.entry("creditDays", 90), // 强制 +3% 资金成本
                Map.entry("waiveLienRight", true),
                Map.entry("invoice", "开增值税专票"),
                Map.entry("kaBundles", List.of(
                        Map.of("name", "韩束个护-美白身体乳69.9", "weightBand", "0.5-1", "boxSizeCm", "220*175*130",
                                "skuCount", 2, "buCount", 2, "cartonPrice", "0.74", "auxPrice", "0.15", "proposedPrice", "3.20")
                ))));

        assertThat((BigDecimal) normalized.get("billableBu")).isEqualByComparingTo("5");
        assertThat((BigDecimal) normalized.get("creditFeeRate")).isEqualByComparingTo("0.03");

        Map<String, Object> wb = QuoteCalculator.actuarialWorkbook(card, json.valueToTree(normalized), 15000);
        assertThat(wb.get("billableBu")).isEqualTo(new BigDecimal("5"));
        assertThat((BigDecimal) wb.get("flowSurchargePerParcel")).isEqualByComparingTo("0.0300");
        assertThat(wb.get("freeRentQualified")).isEqualTo(true);
        // 韩束套组原报 3.20 低于含税+3%资金费全成本 -> 触发系统强阻断 hardBlocked=true
        assertThat(wb.get("hardBlocked")).isEqualTo(true);
        assertThat((BigDecimal) wb.get("minNetMargin")).isLessThan(BigDecimal.ZERO);
        @SuppressWarnings("unchecked")
        List<String> flags = (List<String>) wb.get("redlineFlags");
        assertThat(flags).contains("R1_CREDIT_TERM_90D", "R5_WAIVE_STATUTORY_LIEN");
    }

    @Test
    void std02OrderSampleCalibratorOverridesBiasedDeclarationsOverTwentyPercent() {
        Map<String, Object> declared = Map.of(
                "exactDailyOrders", 2000,
                "buPerParcel", 1,
                "regionFlowPct", Map.of("northWest7Pct", 2, "xzPct", 0));

        List<Map<String, Object>> orders = List.of(
                Map.of("orderNo", "O1", "shipDate", "2026-11-01", "sku", "S1", "qty", 4, "weightKg", "0.65", "province", "黑龙江省"),
                Map.of("orderNo", "O2", "shipDate", "2026-11-01", "sku", "S1", "qty", 4, "weightKg", "0.72", "province", "广东省"),
                Map.of("orderNo", "O3", "shipDate", "2026-11-01", "sku", "S2", "qty", 4, "weightKg", "1.25", "province", "甘肃省"),
                Map.of("orderNo", "O4", "shipDate", "2026-11-01", "sku", "S2", "qty", 4, "weightKg", "0.40", "province", "浙江省")
        );

        Map<String, Object> report = OrderSampleCalibrator.calibrate(declared, orders);
        assertThat((BigDecimal) report.get("measuredBuPerParcel")).isEqualByComparingTo("4.0");
        assertThat((BigDecimal) report.get("measuredNorthWest7Pct")).isEqualByComparingTo("50.00");
        @SuppressWarnings("unchecked")
        List<String> overrides = (List<String>) report.get("deviationOverrides");
        assertThat(overrides).anyMatch(s -> s.contains("包裹平均商品数BU")).anyMatch(s -> s.contains("东北西北7省流向占比"));
    }
}
