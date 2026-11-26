package com.zhyq.park.marketing.quote;

import com.zhyq.park.common.exception.BizException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * STD-02 §3 近 30～90 天真实历史出库单样本自动校准器：
 * 统计真实日均单量、包裹平均 BU、批量占比、7档重量分布、黑吉辽蒙青甘宁7省与新藏流向占比；
 * 实测与客户自报相对偏差 > 20%（或流向绝对偏差 > 3%）时自动覆盖并生成校准回执。
 */
public final class OrderSampleCalibrator {
    private OrderSampleCalibrator() {}

    private static final Set<String> NW7_PROVINCES = Set.of(
            "黑龙江", "黑龙江省", "吉林", "吉林省", "辽宁", "辽宁省",
            "内蒙古", "内蒙古自治区", "青海", "青海省", "甘肃", "甘肃省", "宁夏", "宁夏回族自治区");
    private static final Set<String> XZ_PROVINCES = Set.of("新疆", "新疆维吾尔自治区", "西藏", "西藏自治区");

    public record OrderLine(String orderNo, String shipDate, String sku, int qty, BigDecimal weightKg, String province) {}

    public static Map<String, Object> calibrate(Map<String, Object> currentRequirements, List<Map<String, Object>> sampleRows) {
        if (sampleRows == null || sampleRows.isEmpty()) throw new BizException(400, "请上传至少1条真实历史出库单明细");
        if (sampleRows.size() > 50000) throw new BizException(400, "单次校准样本上限为 50,000 行");

        Map<String, OrderAgg> orders = new LinkedHashMap<>();
        Set<String> dates = new HashSet<>();
        Set<String> skus = new HashSet<>();

        for (Map<String, Object> r : sampleRows) {
            String orderNo = str(r.get("orderNo"));
            if (orderNo == null) throw new BizException(400, "样本行缺少出库单号 orderNo");
            String date = str(r.get("shipDate"));
            if (date != null) dates.add(date.length() >= 10 ? date.substring(0, 10) : date);
            String sku = str(r.get("sku"));
            if (sku != null) skus.add(sku);
            int qty = Math.max(1, intVal(r.get("qty"), 1));
            BigDecimal w = decVal(r.get("weightKg"), new BigDecimal("0.5"));
            String prov = normalizeProvince(str(r.get("province")));

            OrderAgg agg = orders.computeIfAbsent(orderNo, k -> new OrderAgg());
            agg.totalBu += qty;
            if (sku != null) agg.skus.add(sku);
            if (w.compareTo(agg.weightKg) > 0) agg.weightKg = w;
            if (prov != null) agg.province = prov;
        }

        int totalOrders = orders.size();
        int activeDays = Math.max(1, dates.size());
        int realDailyOrders = Math.max(1, Math.round((float) totalOrders / activeDays));

        long totalBuSum = 0;
        Map<String, Integer> comboFreq = new HashMap<>();
        Map<String, Integer> bandCounts = new LinkedHashMap<>();
        for (String b : QuoteRequirements.WEIGHT_BANDS) bandCounts.put(b, 0);
        int nw7Count = 0, xzCount = 0;
        BigDecimal heavySum = BigDecimal.ZERO;
        int heavyCount = 0;

        for (OrderAgg o : orders.values()) {
            totalBuSum += o.totalBu;
            String signature = String.join("+", o.skus) + "#" + o.totalBu;
            comboFreq.merge(signature, 1, Integer::sum);
            String band = classifyBand(o.weightKg);
            bandCounts.merge(band, 1, Integer::sum);
            if (">3".equals(band)) {
                heavySum = heavySum.add(o.weightKg);
                heavyCount++;
            }
            if (o.province != null) {
                if (XZ_PROVINCES.contains(o.province)) xzCount++;
                else if (NW7_PROVINCES.contains(o.province)) nw7Count++;
            }
        }

        int batchOrders = orders.values().stream()
                .filter(o -> comboFreq.getOrDefault(String.join("+", o.skus) + "#" + o.totalBu, 0) >= 5)
                .mapToInt(o -> 1).sum();

        BigDecimal avgBu = BigDecimal.valueOf(totalBuSum).divide(BigDecimal.valueOf(totalOrders), 1, RoundingMode.HALF_UP);
        BigDecimal batchPct = BigDecimal.valueOf(batchOrders * 100.0 / totalOrders).setScale(2, RoundingMode.HALF_UP);
        BigDecimal nw7Pct = BigDecimal.valueOf(nw7Count * 100.0 / totalOrders).setScale(2, RoundingMode.HALF_UP);
        BigDecimal xzPct = BigDecimal.valueOf(xzCount * 100.0 / totalOrders).setScale(2, RoundingMode.HALF_UP);

        Map<String, BigDecimal> weightDist = new LinkedHashMap<>();
        BigDecimal runningSum = BigDecimal.ZERO;
        String largestBand = "0.5-1";
        int maxCnt = -1;
        for (var entry : bandCounts.entrySet()) {
            if (entry.getValue() <= 0) continue;
            if (entry.getValue() > maxCnt) { maxCnt = entry.getValue(); largestBand = entry.getKey(); }
            BigDecimal pct = BigDecimal.valueOf(entry.getValue() * 100.0 / totalOrders).setScale(2, RoundingMode.HALF_UP);
            weightDist.put(entry.getKey(), pct);
            runningSum = runningSum.add(pct);
        }
        if (!weightDist.isEmpty()) {
            BigDecimal diff = BigDecimal.valueOf(100).subtract(runningSum);
            weightDist.put(largestBand, weightDist.get(largestBand).add(diff));
        }

        Map<String, Object> merged = new LinkedHashMap<>(currentRequirements == null ? Map.of() : currentRequirements);
        List<String> overrides = new ArrayList<>();

        checkAndApplyDeviation(merged, "exactDailyOrders", BigDecimal.valueOf(realDailyOrders), "日均有效单量", overrides);
        merged.put("dailyOrders", toDailyRange(realDailyOrders));
        checkAndApplyDeviation(merged, "buPerParcel", avgBu, "包裹平均商品数BU", overrides);
        merged.put("itemsPerParcel", Math.max(1, avgBu.setScale(0, RoundingMode.CEILING).intValue()));
        merged.put("batchPercent", batchPct);
        merged.put("weightDistribution", weightDist);
        merged.put("weightRanges", List.copyOf(weightDist.keySet()));
        if (heavyCount > 0) {
            BigDecimal heavyAvg = heavySum.divide(BigDecimal.valueOf(heavyCount), 2, RoundingMode.HALF_UP);
            if (heavyAvg.compareTo(new BigDecimal("3.01")) < 0) heavyAvg = new BigDecimal("3.50");
            merged.put("heavyWeightKg", heavyAvg);
        }
        if (!skus.isEmpty()) merged.put("exactSkuCount", skus.size());

        Map<String, Object> oldFlow = merged.get("regionFlowPct") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        BigDecimal oldNw = decVal(oldFlow.get("northWest7Pct"), BigDecimal.ZERO);
        if (nw7Pct.subtract(oldNw).abs().compareTo(new BigDecimal("3.0")) > 0) {
            overrides.add("东北西北7省流向占比实测 " + nw7Pct + "% 与原申报 " + oldNw + "% 偏差超 3%，已按实测校准");
        }
        merged.put("regionFlowPct", Map.of("northWest7Pct", nw7Pct, "xzPct", xzPct));

        Map<String, Object> normalized = QuoteRequirements.normalize(merged);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("sampleOrderCount", totalOrders);
        report.put("activeDays", activeDays);
        report.put("measuredDailyOrders", realDailyOrders);
        report.put("measuredBuPerParcel", avgBu);
        report.put("measuredNorthWest7Pct", nw7Pct);
        report.put("measuredXzPct", xzPct);
        report.put("deviationOverrides", overrides);
        report.put("calibratedRequirements", normalized);
        return Collections.unmodifiableMap(report);
    }

    private static void checkAndApplyDeviation(Map<String, Object> target, String key, BigDecimal measured, String label, List<String> notes) {
        BigDecimal declared = decVal(target.get(key), null);
        if (declared != null && declared.signum() > 0) {
            BigDecimal rel = measured.subtract(declared).abs().divide(declared, 4, RoundingMode.HALF_UP);
            if (rel.compareTo(new BigDecimal("0.20")) > 0) {
                notes.add(label + "实测值(" + measured + ")与自报值(" + declared + ")偏差超 20%，已强制采用实测值");
            }
        }
        target.put(key, measured);
    }

    private static String classifyBand(BigDecimal kg) {
        if (kg.compareTo(new BigDecimal("0.3")) <= 0) return "0-0.3";
        if (kg.compareTo(new BigDecimal("0.5")) <= 0) return "0.3-0.5";
        if (kg.compareTo(BigDecimal.ONE) <= 0) return "0.5-1";
        if (kg.compareTo(new BigDecimal("1.5")) <= 0) return "1-1.5";
        if (kg.compareTo(BigDecimal.valueOf(2)) <= 0) return "1.5-2";
        if (kg.compareTo(new BigDecimal("2.5")) <= 0) return "2-2.5";
        if (kg.compareTo(BigDecimal.valueOf(3)) <= 0) return "2.5-3";
        return ">3";
    }

    private static String toDailyRange(int daily) {
        if (daily < 200) return "0-200";
        if (daily < 1000) return "200-1000";
        if (daily < 3000) return "1000-3000";
        if (daily < 5000) return "3000-5000";
        if (daily < 10000) return "5000-10000";
        return ">=10000";
    }

    private static String normalizeProvince(String p) {
        if (p == null) return null;
        for (String k : List.of("黑龙江", "内蒙古", "吉林", "辽宁", "青海", "甘肃", "宁夏", "新疆", "西藏")) {
            if (p.startsWith(k)) return k;
        }
        return p;
    }

    private static String str(Object o) { return o == null || o.toString().isBlank() ? null : o.toString().trim(); }

    private static int intVal(Object o, int def) {
        try { return o == null ? def : new BigDecimal(o.toString().trim()).intValue(); } catch (Exception e) { return def; }
    }

    private static BigDecimal decVal(Object o, BigDecimal def) {
        try { return o == null || o.toString().isBlank() ? def : new BigDecimal(o.toString().trim()); } catch (Exception e) { return def; }
    }

    private static final class OrderAgg {
        int totalBu = 0;
        BigDecimal weightKg = new BigDecimal("0.01");
        String province;
        final Set<String> skus = new TreeSet<>();
    }
}
