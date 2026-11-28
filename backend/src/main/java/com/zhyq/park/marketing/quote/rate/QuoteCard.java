package com.zhyq.park.marketing.quote.rate;

import com.fasterxml.jackson.databind.JsonNode;
import com.zhyq.park.common.exception.BizException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * STD-01 云仓标准在线报价卡模型（兼容 V1 + V133 分区细目 tariff + STD-01 标准纸箱/辅料/首续BU增值）：
 * 统一填报不含税结算底价 + 普/专票税点，支持三大快递异构模版、详细省级关税表 tariff、
 * 1#~10# 标准纸箱规格表、防护辅料单价表与首续 BU 增值服务表；三态封闭严禁填“面议/看货定”。
 */
public record QuoteCard(
        String scopeNote,
        Map<String, BigDecimal> fields,
        List<Carrier> carriers,
        Map<String, BigDecimal> services,
        Map<String, Map<String, String>> tariff,
        List<BoxSpec> boxSpecs,
        Map<String, BigDecimal> auxMaterials,
        Map<String, TieredService> tieredServices,
        Map<String, BigDecimal> stdRules) {

    public QuoteCard(String scopeNote, Map<String, BigDecimal> fields, List<Carrier> carriers, Map<String, BigDecimal> services) {
        this(scopeNote, fields, carriers, services, Map.of(), List.of(), Map.of(), Map.of(), Map.of());
    }

    public QuoteCard(String scopeNote, Map<String, BigDecimal> fields, List<Carrier> carriers,
                     Map<String, BigDecimal> services, Map<String, Map<String, String>> tariff) {
        this(scopeNote, fields, carriers, services, tariff == null ? Map.of() : tariff, List.of(), Map.of(), Map.of(), Map.of());
    }

    public QuoteCard(String scopeNote, Map<String, BigDecimal> fields, List<Carrier> carriers,
                     Map<String, BigDecimal> services, List<BoxSpec> boxSpecs,
                     Map<String, BigDecimal> auxMaterials, Map<String, TieredService> tieredServices,
                     Map<String, BigDecimal> stdRules) {
        this(scopeNote, fields, carriers, services, Map.of(), boxSpecs, auxMaterials, tieredServices, stdRules);
    }

    public record BoxSpec(String code, String name, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm,
                          String materialSpec, BigDecimal price) {
        public BigDecimal volumetricKg(BigDecimal divisor) {
            if (lengthCm == null || widthCm == null || heightCm == null || divisor == null || divisor.signum() <= 0) return BigDecimal.ZERO;
            return lengthCm.multiply(widthCm).multiply(heightCm).divide(divisor, 3, RoundingMode.HALF_UP);
        }
    }

    public record TieredService(BigDecimal includedBu, BigDecimal firstPrice, BigDecimal extraBuPrice, String freeNote) {}

    public record SfTier(String regionGroup, Integer minOrders, Integer maxOrders,
                         BigDecimal first1Kg, BigDecimal step1To3Kg, BigDecimal first3Kg, BigDecimal step3To20Kg) {}

    public record EmsZone(Integer zone, String provinces, Map<String, BigDecimal> rates,
                          BigDecimal over10KgPerKg, Integer volumetricDivisor) {}

    public record Carrier(
            String name,
            Map<String, BigDecimal> rates,
            BigDecimal heavyLabelFee,
            BigDecimal heavyPerKg,
            String scopeNote,
            String heavyRule,
            BigDecimal heavyFirstKg,
            BigDecimal heavyFirstFee,
            BigDecimal heavyStepKg,
            BigDecimal heavyStepFee,
            BigDecimal heavyMaxKg,
            String templateType,
            Map<String, BigDecimal> xzRates,
            BigDecimal xzHeavyLabelFee,
            BigDecimal xzHeavyPerKg,
            Map<String, BigDecimal> provinceHeavyPerKg,
            BigDecimal flowLimitPct,
            BigDecimal flowSurchargePerParcel,
            Integer volumetricDivisor,
            Integer remoteVolumetricDivisor,
            BigDecimal peakSurchargePerParcel,
            List<SfTier> sfTiers,
            List<EmsZone> emsZones) {

        public Carrier(String name, Map<String, BigDecimal> rates, BigDecimal heavyLabelFee,
                       BigDecimal heavyPerKg, String scopeNote, String heavyRule, BigDecimal heavyFirstKg,
                       BigDecimal heavyFirstFee, BigDecimal heavyStepKg, BigDecimal heavyStepFee, BigDecimal heavyMaxKg) {
            this(name, rates, heavyLabelFee, heavyPerKg, scopeNote, heavyRule, heavyFirstKg, heavyFirstFee,
                    heavyStepKg, heavyStepFee, heavyMaxKg, "tongda", Map.of(), null, null, Map.of(),
                    null, null, null, null, null, List.of(), List.of());
        }

        BigDecimal heavyPrice(BigDecimal kg) {
            if (heavyMaxKg != null && kg.compareTo(heavyMaxKg) > 0) return null;
            if ("firstStep".equals(heavyRule)) {
                if (heavyFirstKg == null) return null;
                BigDecimal steps = kg.subtract(heavyFirstKg).max(BigDecimal.ZERO).divide(heavyStepKg, 0, RoundingMode.CEILING);
                return heavyFirstFee.add(steps.multiply(heavyStepFee));
            }
            return heavyLabelFee == null ? null : heavyLabelFee.add(kg.setScale(0, RoundingMode.CEILING).multiply(heavyPerKg));
        }

        BigDecimal xzHeavyPrice(BigDecimal kg) {
            if (xzHeavyLabelFee == null || xzHeavyPerKg == null) return heavyPrice(kg);
            return xzHeavyLabelFee.add(kg.setScale(0, RoundingMode.CEILING).multiply(xzHeavyPerKg));
        }
    }

    public record Column(String key, String label, String unit) {}

    static final List<Column> FIELDS = List.of(
            new Column("packSingle", "散单打包", "元/票"), new Column("packBatch", "同款批量打包", "元/票"),
            new Column("includedItems", "每票打包包含件数(BU)", "BU"), new Column("extraItem", "超出含BU后续件", "元/BU"),
            new Column("material", "仓供标准包材基准", "元/票"), new Column("storageDaily", "常规仓租", "元/板位/天"),
            new Column("freeTickets", "常规免租坪效（可留空）", "票/板位/天"),
            new Column("highVolume", "高单量仓租起点（可留空）", "票/天"),
            new Column("highStorageDaily", "高单量仓租", "元/板位/天"),
            new Column("highFreeTickets", "高单量免租坪效（可留空）", "票/板位/天"),
            new Column("invoiceNormal", "普通发票加价（已含税填0）", "%"), new Column("invoiceSpecial", "专票加价（已含税填0）", "%"));

    static final List<Column> WEIGHTS = List.of(
            new Column("0-0.3", "≤0.3 kg", "元/票"), new Column("0.3-0.5", "＞0.3至0.5 kg", "元/票"),
            new Column("0.5-1", "＞0.5至1 kg", "元/票"), new Column("1-1.5", "＞1至1.5 kg", "元/票"),
            new Column("1.5-2", "＞1.5至2 kg", "元/票"), new Column("2-2.5", "＞2至2.5 kg", "元/票"),
            new Column("2.5-3", "＞2.5至3 kg", "元/票"));

    static final List<Column> EMS_WEIGHTS = List.of(
            new Column("0-0.5", "0-0.5 kg", "元/票"), new Column("0.5-1", "0-0.5~1 kg", "元/票"),
            new Column("1-2", "1-2 kg", "元/票"), new Column("2-3", "2-3 kg", "元/票"),
            new Column("3-4", "3-4 kg", "元/票"), new Column("4-5", "4-5 kg", "元/票"),
            new Column("5-6", "5-6 kg", "元/票"), new Column("6-7", "6-7 kg", "元/票"),
            new Column("7-8", "7-8 kg", "元/票"), new Column("8-9", "8-9 kg", "元/票"),
            new Column("9-10", "9-10 kg", "元/票"));

    static final List<String> COURIERS = List.of("圆通", "中通", "顺丰", "申通", "韵达", "极兔", "京东", "邮政");

    static final List<Column> SERVICES = List.of(
            svc("收货清点上架", "箱"), svc("仓方装卸货", "板"), svc("入库抽检", "件"), svc("外观或效期全检", "件"),
            svc("额外盘点", "件"), svc("批次或残次品挑选", "件"), svc("成品组套", "套"), svc("称重组套", "套"),
            svc("礼盒定制组装", "套"), svc("拆套还原单品", "套"), svc("制标贴大标", "张"), svc("制标贴小标", "张"),
            svc("增扫溯源码", "单"), svc("折飞机盒", "个"), svc("折异形纸盒", "个"), svc("十字封箱", "箱"),
            svc("单件防护", "件"), svc("整箱防护", "箱"), svc("整托防护", "托"), svc("退件回仓上架", "单"),
            svc("发货后拦截", "单"), svc("残次品报废", "吨"), svc("纸箱或周转箱回收", "个"), svc("整箱调拨或退仓", "箱"),
            svc("整板调拨或退仓", "板"), svc("拼箱调拨或退仓", "箱"), svc("随货带走卡板", "板"));

    static final List<Column> AUX_MATERIALS = List.of(
            new Column("bubbleWrap", "气泡膜填充", "元/票"),
            new Column("gourdFilm", "葫芦膜填充", "元/票"),
            new Column("airColumn", "珍珠棉/气柱袋护套", "元/个"),
            new Column("pumpCap", "乳液泵头保护套", "元/个"),
            new Column("customerLossPct", "客供包材仓内损耗率", "%"));

    static final List<Column> STD_RULES = List.of(
            new Column("batchMinOrders", "批量单日均票量起点", "单/天"),
            new Column("batchMinPercent", "批量单占比起点", "%"),
            new Column("bagCountsAsBu", "独立套袋/泵头套折算BU开关(1开启)", "BU"),
            new Column("prepayDays", "标准预付款覆盖天数", "天"),
            new Column("prepayMinPerOrder", "最低面单包材预充单价", "元/单"));

    static final List<Column> PROVINCE_HEAVY_GROUPS = List.of(
            new Column("gd", "本省(如广东)", "元/kg"),
            new Column("south", "华南周边(闽桂赣湘)", "元/kg"),
            new Column("eastCentral", "华东华中(沪浙苏皖鄂琼)", "元/kg"),
            new Column("northSouthwest", "华北西南(豫鲁冀晋川渝贵云陕)", "元/kg"),
            new Column("bjTj", "京津直辖", "元/kg"),
            new Column("northEast", "东北三省(黑吉辽)", "元/kg"),
            new Column("qingGanNingMeng", "西北内蒙(青甘宁蒙)", "元/kg"));

    static final List<Map<String, Object>> BOX_PRESETS = List.of(
            Map.of("code", "1#", "name", "1#五层标箱", "lengthCm", 32.5, "widthCm", 14.0, "heightCm", 37.5, "materialSpec", "140/110/90/130/120"),
            Map.of("code", "2#", "name", "2#五层标箱", "lengthCm", 40.0, "widthCm", 15.0, "heightCm", 30.0, "materialSpec", "140/110/90/130/120"),
            Map.of("code", "3#", "name", "3#五层标箱", "lengthCm", 35.0, "widthCm", 25.0, "heightCm", 33.0, "materialSpec", "140/110/90/130/120"),
            Map.of("code", "4#", "name", "4#五层标箱", "lengthCm", 35.0, "widthCm", 19.0, "heightCm", 28.0, "materialSpec", "140/110/90/130/120"),
            Map.of("code", "5#", "name", "5#五层标箱", "lengthCm", 29.0, "widthCm", 17.0, "heightCm", 19.0, "materialSpec", "140/110/90/130/120"),
            Map.of("code", "6#", "name", "6#五层标箱", "lengthCm", 26.0, "widthCm", 15.0, "heightCm", 18.0, "materialSpec", "140/110/90/130/120"),
            Map.of("code", "7#加大", "name", "7#加大加强箱(美妆主力)", "lengthCm", 27.0, "widthCm", 13.0, "heightCm", 16.0, "materialSpec", "170/150/150"),
            Map.of("code", "8#", "name", "8#五层标箱", "lengthCm", 21.0, "widthCm", 9.0, "heightCm", 17.0, "materialSpec", "140/110/90/130/120"),
            Map.of("code", "9#三层", "name", "新9#三层标箱", "lengthCm", 19.5, "widthCm", 10.5, "heightCm", 13.5, "materialSpec", "150/140/150"),
            Map.of("code", "10#", "name", "10#迷你三层箱", "lengthCm", 17.5, "widthCm", 9.5, "heightCm", 11.5, "materialSpec", "150/140/150"));

    private static Column svc(String s, String unit) { return new Column(s, s, "元/" + unit); }

    public static Map<String, Object> schema() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("fields", FIELDS);
        map.put("weights", WEIGHTS);
        map.put("emsWeights", EMS_WEIGHTS);
        map.put("services", SERVICES);
        map.put("couriers", COURIERS);
        map.put("tariff", QuoteTariff.SECTIONS);
        map.put("auxMaterials", AUX_MATERIALS);
        map.put("stdRules", STD_RULES);
        map.put("provinceHeavyGroups", PROVINCE_HEAVY_GROUPS);
        map.put("boxPresets", BOX_PRESETS);
        return Collections.unmodifiableMap(map);
    }

    public static QuoteCard empty() {
        return new QuoteCard("", Map.of(), List.of(), Map.of(), Map.of(), List.of(), Map.of(), Map.of(), Map.of());
    }

    private static void rejectFuzzyWords(String text) {
        if (text.contains("面议") || text.contains("看货定")) {
            throw bad("标准价卡实行三态封闭制，严禁填写“面议/看货定”，免费填0，不提供留空");
        }
    }

    public static QuoteCard parse(JsonNode root) {
        keys(root, Set.of("scopeNote", "fields", "carriers", "services", "tariff", "boxSpecs", "auxMaterials", "tieredServices", "stdRules"));
        String scope = text(root.path("scopeNote"), 500);
        if (scope.isEmpty()) throw bad("请注明报价适用范围、有效期及附加费用");
        rejectFuzzyWords(scope);

        var fields = numbers(root.path("fields"), FIELDS);
        for (String key : List.of("invoiceNormal", "invoiceSpecial"))
            if (fields.containsKey(key) && fields.get(key).compareTo(BigDecimal.valueOf(100)) > 0) throw bad("税率须在0至100之间");
        for (String key : List.of("includedItems", "highVolume"))
            if (fields.containsKey(key) && fields.get(key).stripTrailingZeros().scale() > 0) throw bad("件数或票量须为整数");
        if (fields.containsKey("highVolume") && fields.get("highVolume").signum() == 0) throw bad("高单量起点须为正数");
        if ((fields.containsKey("highFreeTickets") || fields.containsKey("highStorageDaily")) && !fields.containsKey("highVolume"))
            throw bad("请填写高单量仓租的起始票数");

        var services = numbers(root.path("services"), SERVICES);
        var tariff = QuoteTariff.parse(root.path("tariff"));
        var auxMaterials = numbers(root.path("auxMaterials"), AUX_MATERIALS);
        var stdRules = numbers(root.path("stdRules"), STD_RULES);
        var boxSpecs = parseBoxes(root.path("boxSpecs"));
        var tieredServices = parseTieredServices(root.path("tieredServices"));

        var carriers = new ArrayList<Carrier>();
        Set<String> names = new HashSet<>();
        JsonNode raw = root.path("carriers");
        if (!raw.isArray() || raw.size() > 32) throw bad("快递价卡须为列表，最多32家");
        for (var c : raw) {
            keys(c, Set.of("name", "scopeNote", "rates", "heavyLabelFee", "heavyPerKg", "heavyRule",
                    "heavyFirstKg", "heavyFirstFee", "heavyStepKg", "heavyStepFee", "heavyMaxKg",
                    "templateType", "xzRates", "xzHeavyLabelFee", "xzHeavyPerKg", "provinceHeavyPerKg",
                    "flowLimitPct", "flowSurchargePerParcel", "volumetricDivisor", "remoteVolumetricDivisor",
                    "peakSurchargePerParcel", "sfTiers", "emsZones"));
            String name = text(c.path("name"), 32);
            if (name.isEmpty() || Set.of("无", "其他").contains(name) || !names.add(name)) throw bad("请填写不同的实际承运商名称");
            String cScope = text(c.path("scopeNote"), 500);
            rejectFuzzyWords(cScope);

            var rates = numbers(c.path("rates"), WEIGHTS);
            var xzRates = numbers(c.path("xzRates"), WEIGHTS);
            var provinceHeavy = numbers(c.path("provinceHeavyPerKg"), PROVINCE_HEAVY_GROUPS);
            var label = number(c.path("heavyLabelFee"));
            var kg = number(c.path("heavyPerKg"));
            var xzLabel = number(c.path("xzHeavyLabelFee"));
            var xzKg = number(c.path("xzHeavyPerKg"));
            if ((xzLabel == null) != (xzKg == null)) throw bad("新藏超过3kg的面单费与公斤价需同时填写");

            String rule = text(c.path("heavyRule"), 16);
            if (rule.isEmpty()) rule = "labelKg";
            if (!Set.of("labelKg", "firstStep").contains(rule)) throw bad("不支持的重货计价方式");
            if ("labelKg".equals(rule) && (label == null) != (kg == null)) throw bad("超过3kg的面单费与公斤价需同时填写");

            var firstKg = number(c.path("heavyFirstKg"));
            var firstFee = number(c.path("heavyFirstFee"));
            var stepKg = number(c.path("heavyStepKg"));
            var stepFee = number(c.path("heavyStepFee"));
            var max = number(c.path("heavyMaxKg"));
            if ("firstStep".equals(rule) && (firstKg == null || firstKg.signum() <= 0 || firstFee == null || stepKg == null || stepKg.signum() <= 0 || stepFee == null))
                throw bad("请填写完整的首续重规则，首重、续重步长须大于0");
            if (max != null && (max.compareTo(BigDecimal.valueOf(3)) <= 0 || ("firstStep".equals(rule) && max.compareTo(firstKg) < 0)))
                throw bad("重货上限须大于3kg，且不得小于首重");

            String tpl = text(c.path("templateType"), 16);
            if (tpl.isEmpty()) tpl = "tongda";
            if (!Set.of("tongda", "sfTiered", "emsZone").contains(tpl)) throw bad("不支持的快递价卡模版类型");

            var flowLimit = number(c.path("flowLimitPct"));
            var flowAdd = number(c.path("flowSurchargePerParcel"));
            if (flowLimit != null && flowLimit.compareTo(BigDecimal.valueOf(100)) > 0) throw bad("流向免补占比上限须在0至100之间");

            Integer volDiv = positiveInt(c.path("volumetricDivisor"), 20000);
            Integer remVolDiv = positiveInt(c.path("remoteVolumetricDivisor"), 20000);
            var peakAdd = number(c.path("peakSurchargePerParcel"));
            var sfTiers = parseSfTiers(c.path("sfTiers"));
            var emsZones = parseEmsZones(c.path("emsZones"));

            carriers.add(new Carrier(name, rates, label, kg, cScope, rule, firstKg, firstFee, stepKg, stepFee, max,
                    tpl, xzRates, xzLabel, xzKg, provinceHeavy, flowLimit, flowAdd, volDiv, remVolDiv, peakAdd, sfTiers, emsZones));
        }
        return new QuoteCard(scope, fields, List.copyOf(carriers), services, tariff, boxSpecs, auxMaterials, tieredServices, stdRules);
    }

    private static List<BoxSpec> parseBoxes(JsonNode arr) {
        if (arr == null || arr.isMissingNode() || arr.isNull()) return List.of();
        if (!arr.isArray() || arr.size() > 32) throw bad("标准纸箱规格最多32项");
        List<BoxSpec> list = new ArrayList<>();
        Set<String> codes = new HashSet<>();
        for (JsonNode b : arr) {
            keys(b, Set.of("code", "name", "lengthCm", "widthCm", "heightCm", "materialSpec", "price"));
            String code = text(b.path("code"), 24);
            if (code.isEmpty() || !codes.add(code)) throw bad("纸箱编码必填且不可重复");
            list.add(new BoxSpec(code, text(b.path("name"), 64), number(b.path("lengthCm")),
                    number(b.path("widthCm")), number(b.path("heightCm")), text(b.path("materialSpec"), 64), number(b.path("price"))));
        }
        return List.copyOf(list);
    }

    private static Map<String, TieredService> parseTieredServices(JsonNode obj) {
        if (obj == null || obj.isMissingNode() || obj.isNull()) return Map.of();
        Set<String> allowed = new HashSet<>(SERVICES.stream().map(Column::key).toList());
        keys(obj, allowed);
        Map<String, TieredService> map = new LinkedHashMap<>();
        for (Column col : SERVICES) {
            JsonNode item = obj.path(col.key());
            if (item.isMissingNode() || item.isNull()) continue;
            keys(item, Set.of("includedBu", "firstPrice", "extraBuPrice", "freeNote"));
            String note = text(item.path("freeNote"), 120);
            rejectFuzzyWords(note);
            map.put(col.key(), new TieredService(number(item.path("includedBu")), number(item.path("firstPrice")),
                    number(item.path("extraBuPrice")), note));
        }
        return Collections.unmodifiableMap(map);
    }

    private static List<SfTier> parseSfTiers(JsonNode arr) {
        if (arr == null || arr.isMissingNode() || arr.isNull()) return List.of();
        if (!arr.isArray() || arr.size() > 36) throw bad("顺丰阶梯最多36行");
        List<SfTier> out = new ArrayList<>();
        for (JsonNode row : arr) {
            keys(row, Set.of("regionGroup", "minOrders", "maxOrders", "first1Kg", "step1To3Kg", "first3Kg", "step3To20Kg"));
            String rg = text(row.path("regionGroup"), 24);
            if (!Set.of("mainland", "northWest").contains(rg)) throw bad("顺丰区域分组须为 mainland 或 northWest");
            Integer min = positiveOrZeroInt(row.path("minOrders"), 10000000);
            Integer max = positiveInt(row.path("maxOrders"), 10000000);
            out.add(new SfTier(rg, min == null ? 0 : min, max, number(row.path("first1Kg")),
                    number(row.path("step1To3Kg")), number(row.path("first3Kg")), number(row.path("step3To20Kg"))));
        }
        return List.copyOf(out);
    }

    private static List<EmsZone> parseEmsZones(JsonNode arr) {
        if (arr == null || arr.isMissingNode() || arr.isNull()) return List.of();
        if (!arr.isArray() || arr.size() > 8) throw bad("邮政分区最多8区");
        List<EmsZone> out = new ArrayList<>();
        for (JsonNode row : arr) {
            keys(row, Set.of("zone", "provinces", "rates", "over10KgPerKg", "volumetricDivisor"));
            Integer z = positiveInt(row.path("zone"), 8);
            if (z == null) throw bad("邮政区号必填");
            Map<String, BigDecimal> zRates = new LinkedHashMap<>();
            JsonNode rNode = row.path("rates");
            if (rNode != null && rNode.isObject()) {
                Set<String> allowedKeys = Set.of("0-0.5", "0.5-1", "1-2", "2-3", "3-4", "4-5", "5-6", "6-7", "7-8", "8-9", "9-10");
                keys(rNode, allowedKeys);
                for (String k : allowedKeys) {
                    BigDecimal v = number(rNode.path(k));
                    if (v != null) zRates.put(k, v);
                }
            }
            out.add(new EmsZone(z, text(row.path("provinces"), 200), zRates,
                    number(row.path("over10KgPerKg")), positiveInt(row.path("volumetricDivisor"), 20000)));
        }
        return List.copyOf(out);
    }

    private static Integer positiveInt(JsonNode v, int max) {
        BigDecimal n = number(v);
        if (n == null) return null;
        if (n.stripTrailingZeros().scale() > 0 || n.signum() <= 0 || n.intValue() > max) throw bad("参数须为有效正整数");
        return n.intValue();
    }

    private static Integer positiveOrZeroInt(JsonNode v, int max) {
        BigDecimal n = number(v);
        if (n == null) return null;
        if (n.stripTrailingZeros().scale() > 0 || n.signum() < 0 || n.intValue() > max) throw bad("参数须为非负整数");
        return n.intValue();
    }

    private static Map<String, BigDecimal> numbers(JsonNode obj, List<Column> allowed) {
        if (obj.isMissingNode() || obj.isNull()) return Map.of();
        keys(obj, new HashSet<>(allowed.stream().map(Column::key).toList()));
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (Column c : allowed) {
            var n = number(obj.path(c.key()));
            if (n != null) result.put(c.key(), n);
        }
        return result;
    }

    static BigDecimal number(JsonNode v) {
        if (v.isMissingNode() || v.isNull() || v.isTextual() && v.asText().isBlank()) return null;
        String raw = v.asText().trim();
        rejectFuzzyWords(raw);
        if (!(v.isTextual() || v.isNumber()) || !raw.matches("[0-9]{1,8}(\\.[0-9]{1,4})?"))
            throw bad("金额或数量须为非负数，最多四位小数");
        return new BigDecimal(raw);
    }

    private static String text(JsonNode v, int max) {
        if (v.isMissingNode() || v.isNull()) return "";
        if (!v.isTextual() || v.textValue().length() > max) throw bad("文本格式错误或过长");
        return v.textValue().trim();
    }

    private static void keys(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) throw bad("价卡格式错误");
        node.fieldNames().forEachRemaining(k -> { if (!allowed.contains(k)) throw bad("不支持的价卡字段：" + k); });
    }

    public static BizException bad(String msg) { return new BizException(400, msg); }
}
