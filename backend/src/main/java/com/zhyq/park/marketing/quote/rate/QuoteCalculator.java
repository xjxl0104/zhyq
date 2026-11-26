package com.zhyq.park.marketing.quote.rate;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * STD-04 平台价格精算引擎（兼容 V1 区间比价 + V2 九项全成本防亏精算工作簿）：
 * 1. 保留 offers(...) 原有契约不变，确保历史比价与单测 100% 零回归；
 * 2. 新增 actuarialWorkbook(...)：输出「模式A 标准通达配重量段报价表」与「模式B KA爆品套组一口价防亏精算表」，
 *    覆盖加权运费、东北西北>8%流向补收、含BU(+套袋折算)操作费、标箱辅料、坪效仓租每单分摊、理赔预提、
 *    票种税点折算、30/60/90天(1%/2%/3%)账期资金占用费、平台累进服务费(≤5000单 0.15 / >5000单 0.10)，
 *    并对单票净毛利 < 0 执行系统强阻断（hardBlocked=true）及五道非标红线扫描。
 */
public final class QuoteCalculator {
    private QuoteCalculator() {}

    private static final BigDecimal ZERO = BigDecimal.ZERO, ONE = BigDecimal.ONE, HUNDRED = BigDecimal.valueOf(100);

    private record Amount(BigDecimal low, BigDecimal high) {
        static Amount exact(BigDecimal n) { return n == null ? null : new Amount(n, n); }
        static Amount bounds(Collection<BigDecimal> values) { return new Amount(Collections.min(values), Collections.max(values)); }
        Amount times(BigDecimal n) { return new Amount(low.multiply(n), high.multiply(n)); }
        Amount plus(Amount other) { return new Amount(low.add(other.low), high.add(other.high)); }
        boolean exact() { return low.compareTo(high) == 0; }
    }

    public static List<Map<String, Object>> offers(QuoteCard card, JsonNode demand) {
        return offers(card, demand, null);
    }

    public static List<Map<String, Object>> offers(QuoteCard card, JsonNode demand, Integer dailyCapacity) {
        var named = new LinkedHashSet<>(options(demand, "couriers"));
        named.remove("无");
        if (named.remove("其他") && !demand.path("courierOther").asText("").isBlank())
            named.add(demand.path("courierOther").asText().trim());
        var byName = new LinkedHashMap<String, QuoteCard.Carrier>();
        card.carriers().forEach(c -> byName.put(c.name(), c));
        if (named.isEmpty()) named.addAll(byName.keySet());
        if (named.isEmpty()) named.add("待匹配快递");
        return named.stream().map(name -> offer(card, demand, name, byName.get(name), dailyCapacity)).toList();
    }

    private static Map<String, Object> offer(QuoteCard card, JsonNode d, String name, QuoteCard.Carrier carrier, Integer dailyCapacity) {
        var missing = new ArrayList<String>();
        var notes = new ArrayList<String>();
        var fields = card.fields();
        var prices = new LinkedHashMap<String, Object>();
        Amount pack = packing(card, fields, d, missing), materials = materials(card, fields, d, missing);
        Amount freight = freight(carrier, d, missing), storage = storage(fields, d, missing);
        BigDecimal tax = taxFactor(fields, d.path("invoice").asText(""), missing);
        var services = new ArrayList<Map<String, Object>>();
        boolean extraQty = false;
        for (String service : options(d, "services")) {
            var def = QuoteCard.SERVICES.stream().filter(s -> s.key().equals(service)).findFirst();
            if (def.isEmpty()) { missing.add("未配置增值服务：" + service); extraQty = true; continue; }
            var rate = card.services().get(service);
            var line = new LinkedHashMap<String, Object>();
            line.put("label", service); line.put("unit", def.get().unit()); line.put("rate", rate);
            services.add(line);
            if (rate == null) { missing.add("增值服务未报价：" + service); extraQty = true; }
            else if (rate.signum() > 0) { extraQty = true; missing.add("确认增值用量：" + service + "（" + def.get().unit() + "）"); }
        }
        putRange(prices, "handling", pack);
        putRange(prices, "materials", materials);
        putRange(prices, "freight", freight);
        Amount parcel = pack == null || materials == null || freight == null || tax == null
                ? null : pack.plus(materials).plus(freight).times(tax);
        Amount billedStorage = storage == null || tax == null ? null : storage.times(tax);
        var result = new LinkedHashMap<String, Object>();
        result.put("carrier", name);
        result.put("status", carrier == null ? "missing" : missing.isEmpty() ? "estimate" : "partial");
        putRange(result, "perParcel", parcel);
        putRange(result, "storageMonthly", billedStorage);
        result.put("storageMonthly", billedStorage != null && billedStorage.exact() ? money(billedStorage.low) : null);
        result.put("extrasMonthly", extraQty ? null : ZERO);
        result.put("selectedServiceRates", services);
        result.put("unitPrices", prices);
        result.put("taxFactor", tax);
        result.put("missing", missing);
        result.put("dailyCapacity", dailyCapacity);
        noteCapacity(d, dailyCapacity, notes);
        notes.add("票价为仓内打包、标准包材和单一快递合计；仓租按30天另列，增值另列。");
        notes.add("运费按所选实重档的一般地区协议价估算；泡货、旺季、偏远附加和特约条款需按价卡核对。");
        if (!d.path("weightMix").asText("").isBlank() || options(d, "weightRanges").size() > 1)
            notes.add("重量分布以区间展示；未按自由文字占比推算全国平均价。");
        result.put("notes", notes);
        result.put("scopeNote", String.join("；", java.util.stream.Stream.of(card.scopeNote(), carrier == null ? "" : carrier.scopeNote()).filter(x -> !x.isBlank()).toList()));
        return result;
    }

    /**
     * STD-04 双模式防亏精算工作簿计算入口（供 Sheet 4、合同红线闸及 L1/L2/L3 下钻直接调用）
     */
    public static Map<String, Object> actuarialWorkbook(QuoteCard card, JsonNode d, Integer dailyCapacity) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (card.fields().isEmpty() && card.carriers().isEmpty()) {
            out.put("ready", false);
            return out;
        }
        var f = card.fields();
        BigDecimal daily = resolveDailyOrders(d);
        BigDecimal batchPct = decimalOrDefault(d, "batchPercent", BigDecimal.valueOf(80));
        BigDecimal batchMinOrders = card.stdRules().getOrDefault("batchMinOrders", BigDecimal.valueOf(350));
        BigDecimal batchMinPct = card.stdRules().getOrDefault("batchMinPercent", BigDecimal.valueOf(70));
        boolean isBatchQualified = daily.compareTo(batchMinOrders) >= 0 && batchPct.compareTo(batchMinPct) > 0;

        // 1. 计费 BU（含独立套袋/气泡袋/泵头套自动 +1 BU 固化规则）
        BigDecimal rawBu = decimal(d, "buPerParcel");
        if (rawBu == null) rawBu = decimalOrDefault(d, "itemsPerParcel", ONE);
        BigDecimal bags = decimalOrDefault(d, "protectiveBagCount", ZERO);
        boolean bagAsBu = card.stdRules().getOrDefault("bagCountsAsBu", ONE).signum() > 0;
        BigDecimal billableBu = rawBu.add(bagAsBu ? bags : ZERO);
        BigDecimal incBu = f.getOrDefault("includedItems", BigDecimal.valueOf(3));
        BigDecimal extraRate = f.getOrDefault("extraItem", new BigDecimal("0.10"));
        BigDecimal basePack = isBatchQualified
                ? f.getOrDefault("packBatch", f.getOrDefault("packSingle", new BigDecimal("0.30")))
                : f.getOrDefault("packSingle", f.getOrDefault("packBatch", new BigDecimal("0.60")));
        BigDecimal extraBuFee = billableBu.subtract(incBu).max(ZERO).multiply(extraRate);
        BigDecimal opFee = money(basePack.add(extraBuFee));

        // 2. 纸箱与防护辅料成本
        BigDecimal boxCost = resolveBoxAndAuxCost(card, f, d);

        // 3. 阶梯坪效与每单仓租分摊
        BigDecimal pallets = decimalOrDefault(d, "palletCount", ZERO);
        BigDecimal highVol = f.getOrDefault("highVolume", BigDecimal.valueOf(5000));
        boolean highTier = daily.compareTo(highVol) >= 0;
        BigDecimal freeEff = highTier ? f.getOrDefault("highFreeTickets", BigDecimal.valueOf(12))
                : f.getOrDefault("freeTickets", BigDecimal.valueOf(15));
        BigDecimal unitStore = highTier ? f.getOrDefault("highStorageDaily", f.getOrDefault("storageDaily", BigDecimal.valueOf(2)))
                : f.getOrDefault("storageDaily", new BigDecimal("2.5"));
        BigDecimal actualEff = pallets.signum() > 0 ? daily.divide(pallets, 2, RoundingMode.HALF_UP) : BigDecimal.valueOf(999);
        boolean freeRent = pallets.signum() == 0 || actualEff.compareTo(freeEff) >= 0;
        BigDecimal rentPerOrder = freeRent || daily.signum() == 0 ? ZERO
                : pallets.multiply(unitStore).divide(daily, 4, RoundingMode.HALF_UP);

        // 4. 易碎/液体理赔风险预提 + 税点 + 账期资金占用成本 + 平台超额累进服务费
        List<String> specialAttrs = options(d, "specialAttrs");
        boolean fragileOrLiquid = specialAttrs.contains("玻璃易碎") || specialAttrs.contains("液体膏体乳液");
        BigDecimal claimProvision = fragileOrLiquid ? new BigDecimal("0.0200") : ZERO;

        String invoice = d.path("invoice").asText("开增值税专票");
        BigDecimal taxPct = "不开票".equals(invoice) ? ZERO
                : ("开普通发票".equals(invoice) ? f.getOrDefault("invoiceNormal", BigDecimal.valueOf(3))
                : f.getOrDefault("invoiceSpecial", BigDecimal.valueOf(6)));
        BigDecimal taxRate = taxPct.movePointLeft(2);

        int creditDays = d.path("creditDays").asInt(0);
        BigDecimal creditFeeRate = switch (creditDays) {
            case 30 -> new BigDecimal("0.01");
            case 60 -> new BigDecimal("0.02");
            case 90 -> new BigDecimal("0.03");
            default -> ZERO;
        };

        // V2.7 第一章：≤5,000单 0.15元/单，>5,000单超额部分 0.10元/单
        BigDecimal platFee = computePlatformServiceFee(daily);

        // 5. 主承运商选择与流向超比例补收计算
        QuoteCard.Carrier primary = selectPrimaryCarrier(card, d);
        BigDecimal nw7Pct = decimalOrDefault(d.path("regionFlowPct"), "northWest7Pct", ZERO);
        BigDecimal xzPct = decimalOrDefault(d.path("regionFlowPct"), "xzPct", ZERO);
        BigDecimal flowLimit = primary != null && primary.flowLimitPct() != null ? primary.flowLimitPct() : BigDecimal.valueOf(8);
        BigDecimal flowUnit = primary != null && primary.flowSurchargePerParcel() != null ? primary.flowSurchargePerParcel() : new BigDecimal("0.50");
        BigDecimal flowSurcharge = nw7Pct.compareTo(flowLimit) > 0
                ? nw7Pct.subtract(flowLimit).movePointLeft(2).multiply(flowUnit).setScale(4, RoundingMode.HALF_UP) : ZERO;

        // 6. 生成模式 A：标准通达配重量段报价表
        List<Map<String, Object>> stdSheet = new ArrayList<>();
        if (primary != null) {
            for (QuoteCard.Column band : QuoteCard.WEIGHTS) {
                BigDecimal mainRate = primary.rates().get(band.key());
                if (mainRate == null) continue;
                BigDecimal xzRate = primary.xzRates().getOrDefault(band.key(), mainRate);
                BigDecimal blendedExp = mainRate.multiply(HUNDRED.subtract(xzPct)).add(xzRate.multiply(xzPct)).movePointLeft(2);
                if (primary.peakSurchargePerParcel() != null) blendedExp = blendedExp.add(primary.peakSurchargePerParcel());
                BigDecimal preTax = blendedExp.add(flowSurcharge).add(opFee).add(boxCost).add(rentPerOrder).add(claimProvision);
                BigDecimal taxAmt = preTax.multiply(taxRate);
                BigDecimal capAmt = preTax.add(taxAmt).multiply(creditFeeRate);
                BigDecimal breakEven = money(preTax.add(taxAmt).add(capAmt));
                BigDecimal stdOutPrice = breakEven.add(platFee).setScale(2, RoundingMode.CEILING);

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("weightBand", band.key());
                row.put("weightLabel", band.label());
                row.put("freightBase", money(blendedExp));
                row.put("flowSurcharge", flowSurcharge);
                row.put("opFee", opFee);
                row.put("boxAndAux", money(boxCost));
                row.put("rentPerOrder", rentPerOrder);
                row.put("taxAmount", money(taxAmt));
                row.put("creditCapitalCost", money(capAmt));
                row.put("breakEvenCost", breakEven);
                row.put("platformServiceFee", platFee);
                row.put("stdQuotePrice", stdOutPrice);
                stdSheet.add(row);
            }
        }

        // 7. 生成模式 B：KA 爆品套组一口价防亏精算表 & 负毛利强阻断判定
        List<Map<String, Object>> kaSheet = new ArrayList<>();
        boolean anyHardBlocked = false;
        BigDecimal minNetMargin = null;
        JsonNode kaArr = d.path("kaBundles");
        if (kaArr.isArray() && primary != null) {
            for (JsonNode item : kaArr) {
                String band = item.path("weightBand").asText("0.5-1");
                BigDecimal exp = primary.rates().getOrDefault(band, new BigDecimal("2.10"));
                BigDecimal itemBu = decimalOrDefault(item, "buCount", ONE)
                        .add(bagAsBu ? decimalOrDefault(item, "protectiveCount", ZERO) : ZERO);
                BigDecimal itemOp = money(basePack.add(itemBu.subtract(incBu).max(ZERO).multiply(extraRate)));
                BigDecimal itemPack = decimalOrDefault(item, "cartonPrice", boxCost)
                        .add(decimalOrDefault(item, "auxPrice", ZERO));
                BigDecimal preTax = exp.add(flowSurcharge).add(itemOp).add(itemPack).add(rentPerOrder).add(claimProvision);
                BigDecimal taxAmt = preTax.multiply(taxRate);
                BigDecimal capAmt = preTax.add(taxAmt).multiply(creditFeeRate);
                BigDecimal breakEven = money(preTax.add(taxAmt).add(capAmt));
                BigDecimal suggested = breakEven.add(platFee).setScale(2, RoundingMode.CEILING);
                BigDecimal proposed = decimal(item, "proposedPrice");
                if (proposed == null) proposed = suggested;
                BigDecimal margin = money(proposed.subtract(breakEven));
                boolean blocked = margin.signum() < 0;
                if (blocked) anyHardBlocked = true;
                if (minNetMargin == null || margin.compareTo(minNetMargin) < 0) minNetMargin = margin;
                BigDecimal pool2Delta = proposed.subtract(suggested).max(ZERO);

                Map<String, Object> r = new LinkedHashMap<>();
                r.put("name", item.path("name").asText(""));
                r.put("weightBand", band);
                r.put("boxSizeCm", item.path("boxSizeCm").asText(""));
                r.put("skuCount", item.path("skuCount").asInt(1));
                r.put("billableBu", itemBu);
                r.put("freightBase", money(exp));
                r.put("opFee", itemOp);
                r.put("packAndAux", money(itemPack));
                r.put("taxRentCapOverhead", money(taxAmt.add(rentPerOrder).add(capAmt).add(flowSurcharge).add(claimProvision)));
                r.put("breakEvenCost", breakEven);
                r.put("suggestedStdPrice", suggested);
                r.put("proposedPrice", money(proposed));
                r.put("netMargin", margin);
                r.put("pool2Delta", money(pool2Delta));
                r.put("hardBlocked", blocked);
                kaSheet.add(r);
            }
        }

        // 8. STD-03 五道非标合同霸王条款红线扫描
        List<String> redlines = detectContractRedlines(d, creditDays);

        out.put("ready", true);
        out.put("carrier", primary == null ? null : primary.name());
        out.put("dailyOrders", daily);
        out.put("billableBu", billableBu);
        out.put("isBatchQualified", isBatchQualified);
        out.put("actualPalletEfficiency", actualEff);
        out.put("freeRentThreshold", freeEff);
        out.put("freeRentQualified", freeRent);
        out.put("rentPerOrder", rentPerOrder);
        out.put("flowSurchargePerParcel", flowSurcharge);
        out.put("creditDays", creditDays);
        out.put("creditFeeRate", creditFeeRate);
        out.put("platformServiceFee", platFee);
        out.put("hardBlocked", anyHardBlocked);
        out.put("minNetMargin", minNetMargin);
        out.put("redlineFlags", redlines);
        out.put("stdWeightSheet", stdSheet);
        out.put("kaBundleSheet", kaSheet);
        return Collections.unmodifiableMap(out);
    }

    public static List<String> detectContractRedlines(JsonNode d, int creditDays) {
        List<String> flags = new ArrayList<>();
        if (creditDays > 0) flags.add("R1_CREDIT_TERM_" + creditDays + "D");
        if (d.path("waiveVolumetric").asBoolean(false)) flags.add("R2_WAIVE_VOLUMETRIC");
        if (d.path("lockPricePenaltyClause").asBoolean(false)) flags.add("R3_LOCK_PRICE_PENALTY");
        if (d.path("forceUpgradeCourierKpi").asBoolean(false)) flags.add("R4_STRICT_KPI_UPGRADE_COURIER");
        if (d.path("waiveLienRight").asBoolean(false)) flags.add("R5_WAIVE_STATUTORY_LIEN");
        return List.copyOf(flags);
    }

    static BigDecimal computePlatformServiceFee(BigDecimal dailyOrders) {
        if (dailyOrders == null || dailyOrders.compareTo(BigDecimal.valueOf(5000)) <= 0) {
            return new BigDecimal("0.1500");
        }
        BigDecimal firstPart = BigDecimal.valueOf(5000).multiply(new BigDecimal("0.15"));
        BigDecimal excessPart = dailyOrders.subtract(BigDecimal.valueOf(5000)).multiply(new BigDecimal("0.10"));
        return firstPart.add(excessPart).divide(dailyOrders, 4, RoundingMode.HALF_UP);
    }

    private static QuoteCard.Carrier selectPrimaryCarrier(QuoteCard card, JsonNode d) {
        List<String> wanted = options(d, "couriers");
        for (String w : wanted) {
            for (var c : card.carriers()) if (c.name().equals(w)) return c;
        }
        return card.carriers().isEmpty() ? null : card.carriers().get(0);
    }

    private static BigDecimal resolveDailyOrders(JsonNode d) {
        BigDecimal exact = decimal(d, "exactDailyOrders");
        if (exact != null && exact.signum() > 0) return exact;
        var bounds = dailyBounds(d.path("dailyOrders").asText("1000-3000"));
        if (bounds[1] == null) return bounds[0].max(BigDecimal.valueOf(10000));
        return bounds[0].add(bounds[1]).divide(BigDecimal.valueOf(2), 0, RoundingMode.HALF_UP).max(ONE);
    }

    private static BigDecimal resolveBoxAndAuxCost(QuoteCard card, Map<String, BigDecimal> f, JsonNode d) {
        if (options(d, "materialProviders").equals(List.of("客户提供"))) return ZERO;
        BigDecimal override = decimal(d, "boxCostOverride");
        if (override != null) return override;
        String boxCode = d.path("boxSpecCode").asText("");
        if (!boxCode.isBlank()) {
            for (var b : card.boxSpecs()) {
                if (b.code().equals(boxCode) && b.price() != null) {
                    BigDecimal aux = card.auxMaterials().getOrDefault("bubbleWrap", ZERO)
                            .add(card.auxMaterials().getOrDefault("gourdFilm", ZERO));
                    return b.price().add(aux);
                }
            }
        }
        return f.getOrDefault("material", ZERO);
    }

    private static void noteCapacity(JsonNode demand, Integer dailyCapacity, List<String> notes) {
        if (dailyCapacity == null) {
            notes.add("云仓尚未登记日处理能力，接单前需核对产能。");
            return;
        }
        for (var field : Map.of("dailyOrders", "日均单量", "peakOrders", "大促单量").entrySet()) {
            String range = demand.path(field.getKey()).asText("");
            if (range.isEmpty()) continue;
            var bounds = dailyBounds(range);
            var capacity = BigDecimal.valueOf(dailyCapacity);
            if (bounds[0].compareTo(capacity) > 0) {
                notes.add(field.getValue() + "下限已超过云仓登记的日处理能力（" + dailyCapacity + "单/天）。");
            } else if (bounds[1] == null || bounds[1].compareTo(capacity) > 0) {
                notes.add(field.getValue() + "可能超过云仓登记的日处理能力（" + dailyCapacity + "单/天），请核对实际单量与排班。");
            }
        }
    }

    private static Amount packing(QuoteCard card, Map<String, BigDecimal> f, JsonNode d, List<String> missing) {
        BigDecimal batch = f.get("packBatch"), single = f.get("packSingle"), percent = decimal(d, "batchPercent");
        Amount pack;
        if (percent != null && percent.signum() == 0) pack = Amount.exact(single);
        else if (percent != null && percent.compareTo(HUNDRED) == 0) pack = Amount.exact(batch);
        else if (batch == null || single == null) pack = null;
        else if (percent == null) pack = Amount.bounds(List.of(batch, single));
        else pack = Amount.exact(batch.multiply(percent).add(single.multiply(HUNDRED.subtract(percent))).movePointLeft(2));
        if (pack == null) { missing.add("缺少适用的批量或散单打包价"); return null; }

        BigDecimal perParcel = decimal(d, "billableBu");
        if (perParcel == null) perParcel = decimal(d, "itemsPerParcel");
        BigDecimal included = f.get("includedItems"), extra = f.get("extraItem");
        if (extra != null && extra.signum() == 0) return pack;
        if (included == null || perParcel == null) { missing.add("缺少每票商品件数或价卡包含件数"); return null; }
        BigDecimal extraCount = perParcel.subtract(included);
        if (extraCount.signum() <= 0) return pack;
        if (extra == null) { missing.add("缺少续件价格"); return null; }
        return pack.plus(Amount.exact(extraCount.multiply(extra)));
    }

    private static Amount materials(QuoteCard card, Map<String, BigDecimal> f, JsonNode d, List<String> missing) {
        List<String> who = options(d, "materialProviders");
        if (who.equals(List.of("客户提供"))) return Amount.exact(ZERO);
        if (who.isEmpty()) { missing.add("需确认包材由谁提供"); return null; }
        BigDecimal unit = f.get("material");
        if (unit == null && !d.path("boxSpecCode").asText("").isBlank()) {
            unit = resolveBoxAndAuxCost(card, f, d);
        }
        if (unit == null) { missing.add("缺少仓供标准包材单价"); return null; }
        if (who.contains("客户提供") && unit.signum() != 0) { missing.add("双方供材，需确认仓供部分的实际成本"); return null; }
        return Amount.exact(unit);
    }

    private static Amount freight(QuoteCard.Carrier carrier, JsonNode d, List<String> missing) {
        if (carrier == null) { missing.add("该仓未提供此快递价卡"); return null; }
        List<String> weights = options(d, "weightRanges");
        if (weights.isEmpty()) { missing.add("客户未勾选重量档"); return null; }
        var prices = new ArrayList<BigDecimal>();
        for (String weight : weights) {
            BigDecimal value = carrier.rates().get(weight);
            if (">3".equals(weight)) {
                var kg = decimal(d, "heavyWeightKg");
                if (kg == null || kg.compareTo(BigDecimal.valueOf(3)) <= 0) { missing.add("超过3kg需提供典型重量"); continue; }
                value = carrier.heavyPrice(kg);
            }
            if (value == null) missing.add(carrier.name() + "未报价：" + weight + "kg");
            else prices.add(value);
        }
        if (prices.size() != weights.size()) return null;

        // 若客户已提供精确重量段占比 weightDistribution，计算精确加权运费（含东北西北>8%流向超标补收）
        JsonNode dist = d.path("weightDistribution");
        if (dist.isObject() && dist.size() > 0) {
            BigDecimal weighted = ZERO;
            BigDecimal xzPct = decimalOrDefault(d.path("regionFlowPct"), "xzPct", ZERO);
            for (String weight : weights) {
                BigDecimal pct = decimalOrDefault(dist, weight, ZERO);
                BigDecimal mainVal = ">3".equals(weight) ? carrier.heavyPrice(decimal(d, "heavyWeightKg")) : carrier.rates().get(weight);
                BigDecimal xzVal = ">3".equals(weight) ? carrier.xzHeavyPrice(decimal(d, "heavyWeightKg")) : carrier.xzRates().getOrDefault(weight, mainVal);
                BigDecimal blended = mainVal.multiply(HUNDRED.subtract(xzPct)).add(xzVal.multiply(xzPct)).movePointLeft(2);
                weighted = weighted.add(blended.multiply(pct).movePointLeft(2));
            }
            BigDecimal nw7 = decimalOrDefault(d.path("regionFlowPct"), "northWest7Pct", ZERO);
            BigDecimal limit = carrier.flowLimitPct() != null ? carrier.flowLimitPct() : BigDecimal.valueOf(8);
            BigDecimal add = carrier.flowSurchargePerParcel() != null ? carrier.flowSurchargePerParcel() : new BigDecimal("0.50");
            if (nw7.compareTo(limit) > 0) weighted = weighted.add(nw7.subtract(limit).movePointLeft(2).multiply(add));
            return Amount.exact(weighted);
        }
        return Amount.bounds(prices);
    }

    private static Amount storage(Map<String, BigDecimal> f, JsonNode d, List<String> missing) {
        BigDecimal pallets = decimal(d, "palletCount");
        if (pallets == null) { missing.add("缺少预计在库板位数"); return null; }
        if (pallets.signum() == 0) return Amount.exact(ZERO);
        var bounds = dailyBounds(d.path("dailyOrders").asText(""));
        var threshold = f.get("highVolume");
        var prices = new ArrayList<BigDecimal>();
        boolean complete = true;
        if (threshold == null || bounds[0].compareTo(threshold) < 0) {
            var max = threshold == null ? bounds[1] : threshold.subtract(ONE);
            if (bounds[1] != null && max != null) max = max.min(bounds[1]);
            complete = storageTier(f.get("storageDaily"), f.get("freeTickets"), bounds[0], max, pallets, prices);
        }
        if (threshold != null && (bounds[1] == null || bounds[1].compareTo(threshold) >= 0))
            complete = storageTier(f.get("highStorageDaily"), f.get("highFreeTickets"), bounds[0].max(threshold), bounds[1], pallets, prices) && complete;
        if (!complete || prices.isEmpty()) { missing.add("缺少适用仓租单价"); return null; }
        return Amount.bounds(prices).times(pallets.multiply(BigDecimal.valueOf(30)));
    }

    private static boolean storageTier(BigDecimal price, BigDecimal free, BigDecimal low, BigDecimal high, BigDecimal pallets, List<BigDecimal> result) {
        BigDecimal required = free == null ? null : free.multiply(pallets);
        if (required != null && (high == null || high.compareTo(required) >= 0)) result.add(ZERO);
        if (required == null || low.compareTo(required) < 0) {
            if (price == null) return false;
            result.add(price);
        }
        return true;
    }

    private static BigDecimal[] dailyBounds(String range) {
        if (range.matches(">=\\d{1,8}")) return new BigDecimal[]{new BigDecimal(range.substring(2)), null};
        if (range.matches("\\d{1,8}-\\d{1,8}")) {
            var a = range.split("-");
            return new BigDecimal[]{new BigDecimal(a[0]), new BigDecimal(a[1]).subtract(ONE)};
        }
        return new BigDecimal[]{ZERO, null};
    }

    private static BigDecimal taxFactor(Map<String, BigDecimal> f, String invoice, List<String> missing) {
        if ("不开票".equals(invoice)) return ONE;
        String key = switch (invoice) {
            case "开普通发票" -> "invoiceNormal";
            case "开增值税专票" -> "invoiceSpecial";
            default -> "";
        };
        if (key.isEmpty()) { missing.add("开票要求待确认"); return null; }
        var pct = f.get(key);
        if (pct == null) { missing.add("所选票种的含税口径待核"); return null; }
        return ONE.add(pct.movePointLeft(2));
    }

    private static void putRange(Map<String, Object> map, String key, Amount value) {
        map.put(key + "Min", value == null ? null : money(value.low));
        map.put(key + "Max", value == null ? null : money(value.high));
    }

    private static BigDecimal money(BigDecimal n) { return n.setScale(4, RoundingMode.HALF_UP); }

    private static BigDecimal decimal(JsonNode n, String key) {
        JsonNode v = n.path(key);
        return v.isNumber() ? v.decimalValue() : null;
    }

    private static BigDecimal decimalOrDefault(JsonNode n, String key, BigDecimal def) {
        BigDecimal d = n == null ? null : decimal(n, key);
        return d == null ? def : d;
    }

    private static List<String> options(JsonNode n, String key) {
        var values = new ArrayList<String>();
        n.path(key).forEach(v -> values.add(v.asText()));
        return values;
    }
}
