package com.zhyq.park.marketing.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.zhyq.park.common.exception.BizException;

import java.math.BigDecimal;
import java.util.*;

/**
 * STD-02 客户发货需求画像采集与规范化校验器（V2 兼容 V1 + 外部 AI 评估投影）：
 * 固化包裹内商品数 BU + 独立套袋/气泡袋/泵头套自动折算 +1 BU、重量段占比=100%、全国流向占比、
 * 结算账期（0/30/60/90天 → 强制 0%/1%/2%/3% 资金占用费率）及 KA 爆品套组一口价明细输入。
 */
public final class QuoteRequirements {
    private QuoteRequirements() {}

    static final List<String> SERVICES = List.of("收货清点上架", "仓方装卸货", "入库抽检", "外观或效期全检", "额外盘点", "批次或残次品挑选",
            "成品组套", "称重组套", "礼盒定制组装", "拆套还原单品", "制标贴大标", "制标贴小标", "增扫溯源码", "折飞机盒", "折异形纸盒", "十字封箱",
            "单件防护", "整箱防护", "整托防护", "退件回仓上架", "发货后拦截", "残次品报废", "纸箱或周转箱回收",
            "整箱调拨或退仓", "整板调拨或退仓", "拼箱调拨或退仓", "随货带走卡板");

    static final List<String> WEIGHT_BANDS = List.of("0-0.3", "0.3-0.5", "0.5-1", "1-1.5", "1.5-2", "2-2.5", "2.5-3", ">3");

    static final List<String> SPECIAL_ATTRS = List.of(
            "常规普货", "玻璃易碎", "液体膏体乳液", "带泵头喷头", "粉末", "内置电池", "需效期批次管理", "高货值(>500元)");

    private static final Map<String, List<String>> COLLECTIONS = Map.of(
            "salesPlatforms", List.of("天猫", "京东", "拼多多", "有赞", "抖音", "视频号", "以上都有", "其他"),
            "productCategories", List.of("食品饮料", "美妆护肤", "日化清洁", "服装鞋帽", "家居家纺", "母婴用品", "宠物用品", "数码家电", "文体办公", "箱包配饰", "五金汽配", "其他"),
            "couriers", List.of("圆通", "中通", "顺丰", "申通", "韵达", "极兔", "京东", "邮政", "其他", "无"),
            "weightRanges", WEIGHT_BANDS,
            "materialProviders", List.of("客户提供", "云仓提供", "两者皆可"),
            "erpSystems", List.of("旺店通", "聚水潭", "管家婆", "管易云", "万里牛", "其他"),
            "specialAttrs", SPECIAL_ATTRS,
            "services", SERVICES);

    private static final Map<String, List<String>> CHOICES = Map.of(
            "skuCount", List.of("0-10", "10-20", "20-50", "50-100", "100-500", ">=500"),
            "dailyOrders", List.of("0-200", "200-1000", "1000-3000", "3000-5000", "5000-10000", ">=10000"),
            "peakOrders", List.of("0-200", "200-1000", "1000-3000", "3000-5000", "5000-10000", "10000-30000", "30000-50000", ">=50000"),
            "invoice", List.of("不开票", "开普通发票", "开增值税专票", "待确认"),
            "tempZone", List.of("常温", "恒温阴凉(15-25℃)", "冷藏"));

    private static final Map<String, String> OTHER = Map.of(
            "salesPlatformOther", "salesPlatforms",
            "productCategoryOther", "productCategories",
            "courierOther", "couriers",
            "erpOther", "erpSystems");

    /** Only standard options and numeric workload may be compared by the external AI.
     * Never include other/custom names, remarks, contact details or free-text quantities. */
    public static Map<String, Object> assessmentProfile(JsonNode demand) {
        var profile = new TreeMap<String, Object>();
        for (var field : COLLECTIONS.entrySet()) {
            if ("specialAttrs".equals(field.getKey())) continue;
            var selected = new ArrayList<String>();
            for (var value : demand.path(field.getKey())) {
                if (value.isTextual() && field.getValue().contains(value.textValue()) && !"其他".equals(value.textValue())) {
                    selected.add(value.textValue());
                } else if (value.isTextual() && "其他".equals(value.textValue())) {
                    selected.add(value.textValue());
                }
            }
            if (!selected.isEmpty()) profile.put(field.getKey(), selected);
        }
        for (var field : CHOICES.entrySet()) {
            if ("tempZone".equals(field.getKey())) continue;
            String choice = demand.path(field.getKey()).asText("");
            if (field.getValue().contains(choice)) profile.put(field.getKey(), choice);
        }
        for (String key : List.of("palletCount", "heavyWeightKg", "itemsPerParcel", "batchPercent")) {
            if (demand.path(key).isNumber()) profile.put(key, demand.path(key).decimalValue());
        }
        return profile;
    }

    public static Map<String, Object> normalize(Object raw) {
        if (!(raw instanceof Map<?, ?> fields)) throw bad("请填写报价需求");
        Map<String, Object> result = new TreeMap<>();
        for (var entry : COLLECTIONS.entrySet()) {
            Object value = fields.get(entry.getKey());
            if (value == null) continue;
            if (!(value instanceof List<?> list) || list.size() > entry.getValue().size()
                    || list.stream().anyMatch(v -> !(v instanceof String) || !entry.getValue().contains(v))
                    || new HashSet<>(list).size() != list.size()) throw bad("报价选项无效或重复");
            if (!list.isEmpty()) result.put(entry.getKey(), entry.getValue().stream().filter(list::contains).toList());
        }
        if (selected(result, "couriers", "无") && ((List<?>) result.get("couriers")).size() > 1)
            throw bad("未指定快递时，请只选“无”");
        for (var entry : OTHER.entrySet()) {
            if (!selected(result, entry.getValue(), "其他")) continue;
            String value = text(fields.get(entry.getKey()), 100);
            if (value == null) throw bad("请补充“其他”选项名称");
            result.put(entry.getKey(), value);
        }
        for (var entry : CHOICES.entrySet()) {
            String value = text(fields.get(entry.getKey()), 40);
            if (value == null) continue;
            if (!entry.getValue().contains(value)) throw bad("请选择有效的报价区间或开票要求");
            result.put(entry.getKey(), value);
        }
        number(fields, result, "palletCount", 0, 10000000, 2);
        BigDecimal items = number(fields, result, "itemsPerParcel", 1, 100000, 0);
        BigDecimal bu = number(fields, result, "buPerParcel", 1, 100000, 1);
        BigDecimal bags = number(fields, result, "protectiveBagCount", 0, 1000, 0);
        if (bu != null || bags != null) {
            BigDecimal baseBu = bu != null ? bu : (items != null ? items : BigDecimal.ONE);
            BigDecimal addBu = bags != null ? bags : BigDecimal.ZERO;
            result.put("billableBu", baseBu.add(addBu));
        }

        number(fields, result, "exactDailyOrders", 1, 10000000, 0);
        number(fields, result, "exactSkuCount", 1, 1000000, 0);
        number(fields, result, "batchPercent", 0, 100, 2);
        number(fields, result, "returnRatePct", 0, 100, 2);
        number(fields, result, "boxCostOverride", 0, 1000, 4);

        if (fields.get("weightDistribution") != null) {
            if (!(fields.get("weightDistribution") instanceof Map<?, ?> dist)) throw bad("重量分布占比格式不正确");
            Map<String, BigDecimal> distOut = new LinkedHashMap<>();
            BigDecimal sum = BigDecimal.ZERO;
            for (var e : dist.entrySet()) {
                if (!(e.getKey() instanceof String k) || !WEIGHT_BANDS.contains(k)) throw bad("不支持的重量区间：" + e.getKey());
                BigDecimal pct = parseBoundedDecimal(e.getValue(), 0, 100, 2);
                if (pct != null && pct.signum() > 0) {
                    distOut.put(k, pct);
                    sum = sum.add(pct);
                }
            }
            if (!distOut.isEmpty()) {
                if (sum.subtract(BigDecimal.valueOf(100)).abs().compareTo(new BigDecimal("0.05")) > 0)
                    throw bad("重量分布各项占比合计须为 100%");
                result.put("weightDistribution", distOut);
                if (!result.containsKey("weightRanges")) result.put("weightRanges", List.copyOf(distOut.keySet()));
            }
        }

        if (selected(result, "weightRanges", ">3")) {
            BigDecimal heavy = number(fields, result, "heavyWeightKg", 3, 1000000, 3);
            if (heavy != null && heavy.compareTo(BigDecimal.valueOf(3)) <= 0) throw bad("超重包裹重量应大于3公斤");
        }

        if (fields.get("regionFlowPct") != null) {
            if (!(fields.get("regionFlowPct") instanceof Map<?, ?> flow)) throw bad("流向占比格式不正确");
            Map<String, BigDecimal> flowOut = new TreeMap<>();
            BigDecimal nw = parseBoundedDecimal(flow.get("northWest7Pct"), 0, 100, 2);
            BigDecimal xz = parseBoundedDecimal(flow.get("xzPct"), 0, 100, 2);
            if (nw != null) flowOut.put("northWest7Pct", nw);
            if (xz != null) flowOut.put("xzPct", xz);
            BigDecimal combined = (nw == null ? BigDecimal.ZERO : nw).add(xz == null ? BigDecimal.ZERO : xz);
            if (combined.compareTo(BigDecimal.valueOf(100)) > 0) throw bad("东北西北与新藏流向占比合计不得超过 100%");
            if (!flowOut.isEmpty()) result.put("regionFlowPct", flowOut);
        }

        if (fields.get("creditDays") != null) {
            BigDecimal cd = parseBoundedDecimal(fields.get("creditDays"), 0, 90, 0);
            if (cd != null) {
                int days = cd.intValue();
                if (!Set.of(0, 30, 60, 90).contains(days)) throw bad("结算账期仅支持 0(预付7天)、30、60、90 天");
                result.put("creditDays", days);
                result.put("creditFeeRate", switch (days) {
                    case 30 -> new BigDecimal("0.01");
                    case 60 -> new BigDecimal("0.02");
                    case 90 -> new BigDecimal("0.03");
                    default -> BigDecimal.ZERO;
                });
            }
        }

        for (String key : List.of("boxSpecCode", "weightMix", "packingNote")) {
            String value = text(fields.get(key), key.equals("boxSpecCode") ? 32 : 500);
            if (value != null) result.put(key, value);
        }
        for (String boolKey : List.of("waiveVolumetric", "lockPricePenaltyClause", "forceUpgradeCourierKpi", "waiveLienRight")) {
            if (fields.get(boolKey) instanceof Boolean b && b) result.put(boolKey, true);
        }

        if (fields.get("kaBundles") != null) {
            result.put("kaBundles", normalizeKaBundles(fields.get("kaBundles")));
        }

        if (fields.get("serviceQuantities") != null) {
            if (!(fields.get("serviceQuantities") instanceof Map<?, ?> rows)) throw bad("增值服务用量格式不正确");
            Map<String, String> quantities = new TreeMap<>();
            for (String key : List.of("inbound", "packing", "returns")) {
                String value = text(rows.get(key), 300);
                if (value != null) quantities.put(key, value);
            }
            if (!quantities.isEmpty()) {
                if (!result.containsKey("services")) throw bad("请先勾选对应的增值服务");
                result.put( "serviceQuantities", quantities);
            }
        }
        if (result.isEmpty()) throw bad("请至少填写一项报价需求");
        return result;
    }

    private static List<Map<String, Object>> normalizeKaBundles(Object raw) {
        if (!(raw instanceof List<?> rows) || rows.size() > 50) throw bad("KA套组清单格式错误，最多50个套组");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object r : rows) {
            if (!(r instanceof Map<?, ?> m)) throw bad("KA套组行格式错误");
            String name = text(m.get("name"), 100);
            String band = text(m.get("weightBand"), 16);
            if (name == null || band == null || !WEIGHT_BANDS.contains(band)) throw bad("KA套组名称与有效重量段必填");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("weightBand", band);
            String boxSize = text(m.get("boxSizeCm"), 40);
            if (boxSize != null) item.put("boxSizeCm", boxSize);
            BigDecimal sku = parseBoundedDecimal(m.get("skuCount"), 1, 100, 0);
            BigDecimal bu = parseBoundedDecimal(m.get("buCount"), 1, 500, 0);
            BigDecimal bags = parseBoundedDecimal(m.get("protectiveCount"), 0, 100, 0);
            BigDecimal carton = parseBoundedDecimal(m.get("cartonPrice"), 0, 100, 4);
            BigDecimal aux = parseBoundedDecimal(m.get("auxPrice"), 0, 100, 4);
            BigDecimal proposed = parseBoundedDecimal(m.get("proposedPrice"), 0, 1000, 4);
            item.put("skuCount", sku == null ? BigDecimal.ONE : sku);
            item.put("buCount", bu == null ? BigDecimal.ONE : bu);
            if (bags != null) item.put("protectiveCount", bags);
            if (carton != null) item.put("cartonPrice", carton);
            if (aux != null) item.put("auxPrice", aux);
            if (proposed != null) item.put("proposedPrice", proposed);
            out.add(item);
        }
        return List.copyOf(out);
    }

    private static boolean selected(Map<String, Object> rows, String key, String option) {
        return rows.get(key) instanceof List<?> list && list.contains(option);
    }

    private static String text(Object raw, int limit) {
        if (raw == null) return null;
        if (!(raw instanceof String value) || value.length() > limit) throw bad("报价文字格式或长度不正确");
        return value.isBlank() ? null : value.strip();
    }

    private static BigDecimal number(Map<?, ?> src, Map<String, Object> result, String key, int min, int max, int scale) {
        BigDecimal n = parseBoundedDecimal(src.get(key), min, max, scale);
        if (n != null) result.put(key, n);
        return n;
    }

    private static BigDecimal parseBoundedDecimal(Object value, int min, int max, int scale) {
        if (value == null || value instanceof String s && s.isBlank()) return null;
        String literal = value.toString().trim();
        if (!(value instanceof String || value instanceof Number) || !literal.matches("[0-9]{1,9}(?:\\.[0-9]{1,6})?"))
            throw bad("数量、重量或占比须为有效数字");
        BigDecimal n = new BigDecimal(literal).stripTrailingZeros();
        if (n.scale() > scale || n.compareTo(BigDecimal.valueOf(min)) < 0 || n.compareTo(BigDecimal.valueOf(max)) > 0)
            throw bad("数量、重量或占比超出有效范围");
        if (n.scale() < 0) n = n.setScale(0);
        return n;
    }

    private static BizException bad(String message) { return new BizException(400, message); }
}
