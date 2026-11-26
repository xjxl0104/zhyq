package com.zhyq.park.marketing.settlement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.entity.MktServiceFeeBill;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.marketing.quote.rate.QuoteCard;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * STD-10 云仓月度结算单“按合同冻结价卡快照”自动逐项核销计算器（终结 GAP-06 结算与价卡两张皮）：
 * 1. 优先读取 crm_contract_std_snapshot 签约冻结的 QuoteCard 快照（老合同不受后续云仓调价影响）；
 * 2. 结合 ERP v1.2 回传的包裹实重/泡重、收货省份、纸箱型号与每日在库卡板快照，逐项精算：
 *    - 快递重量段运费（内地29省 vs 新藏专列，实重与泡重取大）
 *    - 东北西北(黑吉辽蒙青甘宁)超 8% 流向考核补收费（+0.50元/票）
 *    - 含 BU（+独立套袋防护折算）仓内打包操作费
 *    - 标准纸箱与辅料费
 *    - 阶梯卡板仓租（自动计算期内日均坪效，达标 >=15 或 >=12 当期仓租自动核销为 0 元！）
 *    - 客退入库与增值费 + 增值税专票税点折算
 * 3. 若历史旧合同未绑定标准 QuoteCard 快照，返回 Optional.empty() 无缝兼容原有 perOrder/perItem 结算逻辑。
 */
@Service
@RequiredArgsConstructor
public class MktRateSnapshotSettlementCalculator {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public record ItemizedCost(
            BigDecimal totalPayable,
            Map<String, Object> snapshotPayload) {}

    public record ParcelFact(
            BigDecimal billableWeightKg,
            boolean isNw7Flow,
            boolean isXzFlow,
            String carrierName,
            String boxCode,
            int protectiveBu) {}

    public Optional<ItemizedCost> tryComputeFromFrozenSnapshot(
            MktServiceFeeBill bill,
            List<MktReferralOrder> orders,
            LocalDate start,
            LocalDate end,
            MktWarehouse warehouse,
            int totalQty,
            int totalPackages,
            BigDecimal totalCommissions) {
        if (bill == null || bill.getContractId() == null || orders == null || orders.isEmpty()) {
            return Optional.empty();
        }
        FrozenCard frozen = loadContractFrozenCard(bill.getContractId());
        if (frozen == null || (frozen.card().fields().isEmpty() && frozen.card().carriers().isEmpty())) {
            return Optional.empty();
        }
        Map<Long, ParcelFact> extMap = loadParcelExtensions(orders);
        PalletSummary palletSummary = loadPeriodPalletSummary(warehouse.getId(), orders.get(0).getCustomerId(), start, end);

        return Optional.of(calculatePure(
                frozen.version(), frozen.card(), orders, extMap, palletSummary,
                start, end, totalQty, totalPackages, bill.getAmount(), totalCommissions));
    }

    /** 纯函数精算核销核心（便于确定性单元测试覆盖每一分钱） */
    public static ItemizedCost calculatePure(
            long rateCardVersion,
            QuoteCard card,
            List<MktReferralOrder> orders,
            Map<Long, ParcelFact> extMap,
            PalletSummary palletSummary,
            LocalDate start,
            LocalDate end,
            int totalQty,
            int totalPackages,
            BigDecimal serviceFeeIncome,
            BigDecimal totalCommissions) {

        long periodDays = Math.max(1L, ChronoUnit.DAYS.between(start, end) + 1);
        BigDecimal dailyAvgOrders = BigDecimal.valueOf(orders.size())
                .divide(BigDecimal.valueOf(periodDays), 2, RoundingMode.HALF_UP);

        var f = card.fields();
        BigDecimal batchMinOrders = card.stdRules().getOrDefault("batchMinOrders", BigDecimal.valueOf(350));
        boolean isBatch = dailyAvgOrders.compareTo(batchMinOrders) >= 0;
        BigDecimal basePackUnit = isBatch
                ? f.getOrDefault("packBatch", f.getOrDefault("packSingle", new BigDecimal("0.30")))
                : f.getOrDefault("packSingle", f.getOrDefault("packBatch", new BigDecimal("0.60")));
        BigDecimal incBu = f.getOrDefault("includedItems", BigDecimal.valueOf(3));
        BigDecimal extraBuUnit = f.getOrDefault("extraItem", new BigDecimal("0.10"));
        boolean bagAsBu = card.stdRules().getOrDefault("bagCountsAsBu", BigDecimal.ONE).signum() > 0;

        BigDecimal freightCost = BigDecimal.ZERO;
        BigDecimal packingCost = BigDecimal.ZERO;
        BigDecimal boxMaterialCost = BigDecimal.ZERO;
        int nw7Parcels = 0;

        QuoteCard.Carrier defaultCarrier = card.carriers().isEmpty() ? null : card.carriers().get(0);

        for (MktReferralOrder o : orders) {
            int pkgs = Math.max(1, o.getPackages() == null ? 1 : o.getPackages());
            int qty = Math.max(0, o.getQty() == null ? 0 : o.getQty());
            ParcelFact ext = extMap.get(o.getId());
            int protBu = ext == null ? 0 : Math.max(0, ext.protectiveBu());
            if (ext != null && ext.isNw7Flow()) nw7Parcels += pkgs;

            // 1. 仓内打包操作费（首价 * 票数 + 超首含BU续件费）
            BigDecimal orderBillableBu = BigDecimal.valueOf(qty + (bagAsBu ? protBu : 0));
            BigDecimal allowedBu = incBu.multiply(BigDecimal.valueOf(pkgs));
            BigDecimal extraBu = orderBillableBu.subtract(allowedBu).max(BigDecimal.ZERO);
            packingCost = packingCost.add(basePackUnit.multiply(BigDecimal.valueOf(pkgs))).add(extraBu.multiply(extraBuUnit));

            // 2. 纸箱与辅料费
            boxMaterialCost = boxMaterialCost.add(resolveBoxUnitPrice(card, ext == null ? null : ext.boxCode())
                    .multiply(BigDecimal.valueOf(pkgs)));

            // 3. 快递运费（匹配承运商 + 内地/新藏 + 重量段）
            QuoteCard.Carrier carrier = matchCarrier(card, ext == null ? null : ext.carrierName(), defaultCarrier);
            if (carrier != null) {
                BigDecimal weightKg = ext != null && ext.billableWeightKg() != null
                        ? ext.billableWeightKg() : new BigDecimal("0.50");
                BigDecimal unitFreight = computeSingleParcelFreight(carrier, weightKg, ext != null && ext.isXzFlow());
                freightCost = freightCost.add(unitFreight.multiply(BigDecimal.valueOf(pkgs)));
            }
        }

        // 4. 东北西北 7 省流向超 8% 考核补收
        BigDecimal flowSurcharge = BigDecimal.ZERO;
        if (defaultCarrier != null && totalPackages > 0) {
            BigDecimal limitPct = defaultCarrier.flowLimitPct() != null ? defaultCarrier.flowLimitPct() : BigDecimal.valueOf(8);
            BigDecimal surchargeUnit = defaultCarrier.flowSurchargePerParcel() != null
                    ? defaultCarrier.flowSurchargePerParcel() : new BigDecimal("0.50");
            BigDecimal actualNwPct = BigDecimal.valueOf(nw7Parcels * 100.0 / totalPackages);
            if (actualNwPct.compareTo(limitPct) > 0) {
                BigDecimal excessRatio = actualNwPct.subtract(limitPct).movePointLeft(2);
                flowSurcharge = excessRatio.multiply(BigDecimal.valueOf(totalPackages))
                        .multiply(surchargeUnit).setScale(4, RoundingMode.HALF_UP);
            }
        }

        // 5. 阶梯卡板仓租（按日均坪效自动核销免租！）
        BigDecimal avgPallets = palletSummary == null ? BigDecimal.ZERO : palletSummary.avgPallets();
        BigDecimal highVol = f.getOrDefault("highVolume", BigDecimal.valueOf(5000));
        boolean highTier = dailyAvgOrders.compareTo(highVol) >= 0;
        BigDecimal freeEff = highTier ? f.getOrDefault("highFreeTickets", BigDecimal.valueOf(12))
                : f.getOrDefault("freeTickets", BigDecimal.valueOf(15));
        BigDecimal unitStore = highTier ? f.getOrDefault("highStorageDaily", f.getOrDefault("storageDaily", BigDecimal.valueOf(2)))
                : f.getOrDefault("storageDaily", new BigDecimal("2.50"));
        BigDecimal dailyAvgParcels = BigDecimal.valueOf(totalPackages).divide(BigDecimal.valueOf(periodDays), 2, RoundingMode.HALF_UP);
        BigDecimal actualEff = avgPallets.signum() > 0
                ? dailyAvgParcels.divide(avgPallets, 2, RoundingMode.HALF_UP) : BigDecimal.valueOf(999);
        boolean freeRent = avgPallets.signum() == 0 || actualEff.compareTo(freeEff) >= 0;
        BigDecimal storageCost = freeRent ? BigDecimal.ZERO
                : avgPallets.multiply(unitStore).multiply(BigDecimal.valueOf(periodDays));

        // 6. 客退入库与增值费
        BigDecimal returnRate = card.services().getOrDefault("退件回仓上架", new BigDecimal("1.50"));
        int returnCount = palletSummary == null ? 0 : palletSummary.returnOrderCount();
        BigDecimal vasAmount = palletSummary == null ? BigDecimal.ZERO : palletSummary.vasAmount();
        BigDecimal returnAndVasCost = returnRate.multiply(BigDecimal.valueOf(returnCount)).add(vasAmount);

        // 7. 专票税点折算
        BigDecimal preTaxTotal = freightCost.add(flowSurcharge).add(packingCost).add(boxMaterialCost).add(storageCost).add(returnAndVasCost);
        BigDecimal taxPct = f.getOrDefault("invoiceSpecial", BigDecimal.ZERO);
        BigDecimal taxAmount = preTaxTotal.multiply(taxPct.movePointLeft(2));
        BigDecimal totalPayable = preTaxTotal.add(taxAmount).setScale(2, RoundingMode.HALF_UP);

        Map<String, Object> snap = new LinkedHashMap<>();
        // 保留原有 4 个对账一致性守卫键（兼容 assertSettlementOrdersValid）
        snap.put("qty", totalQty);
        snap.put("packages", totalPackages);
        snap.put("serviceFee", serviceFeeIncome);
        snap.put("commission", totalCommissions);
        // 新增 STD-10 价卡快照分项核销证据树
        snap.put("pricingSource", "STD_RATE_CARD_SNAPSHOT");
        snap.put("rateCardVersion", rateCardVersion);
        snap.put("freightCost", freightCost.setScale(2, RoundingMode.HALF_UP));
        snap.put("flowSurcharge", flowSurcharge.setScale(2, RoundingMode.HALF_UP));
        snap.put("nw7Parcels", nw7Parcels);
        snap.put("packingCost", packingCost.setScale(2, RoundingMode.HALF_UP));
        snap.put("boxMaterialCost", boxMaterialCost.setScale(2, RoundingMode.HALF_UP));
        snap.put("avgPallets", avgPallets);
        snap.put("actualPalletEfficiency", actualEff);
        snap.put("freeRentQualified", freeRent);
        snap.put("storageCost", storageCost.setScale(2, RoundingMode.HALF_UP));
        snap.put("returnAndVasCost", returnAndVasCost.setScale(2, RoundingMode.HALF_UP));
        snap.put("taxAmount", taxAmount.setScale(2, RoundingMode.HALF_UP));
        snap.put("totalPayable", totalPayable);

        return new ItemizedCost(totalPayable, Collections.unmodifiableMap(snap));
    }

    public record PalletSummary(BigDecimal avgPallets, int returnOrderCount, BigDecimal vasAmount) {}
    private record FrozenCard(long version, QuoteCard card) {}

    private static BigDecimal resolveBoxUnitPrice(QuoteCard card, String boxCode) {
        if ("CUST".equalsIgnoreCase(boxCode)) return BigDecimal.ZERO;
        if (boxCode != null && !boxCode.isBlank()) {
            for (var b : card.boxSpecs()) {
                if (b.code().equalsIgnoreCase(boxCode) && b.price() != null) {
                    BigDecimal aux = card.auxMaterials().getOrDefault("bubbleWrap", BigDecimal.ZERO)
                            .add(card.auxMaterials().getOrDefault("gourdFilm", BigDecimal.ZERO));
                    return b.price().add(aux);
                }
            }
        }
        return card.fields().getOrDefault("material", BigDecimal.ZERO);
    }

    private static QuoteCard.Carrier matchCarrier(QuoteCard card, String name, QuoteCard.Carrier fallback) {
        if (name != null && !name.isBlank()) {
            for (var c : card.carriers()) if (c.name().equals(name)) return c;
        }
        return fallback;
    }

    private static BigDecimal computeSingleParcelFreight(QuoteCard.Carrier c, BigDecimal kg, boolean isXz) {
        String band = classifyBand(kg);
        if (">3".equals(band)) {
            if (isXz && c.xzHeavyLabelFee() != null && c.xzHeavyPerKg() != null) {
                return c.xzHeavyLabelFee().add(kg.setScale(0, RoundingMode.CEILING).multiply(c.xzHeavyPerKg()));
            }
            if ("firstStep".equals(c.heavyRule()) && c.heavyFirstKg() != null && c.heavyFirstFee() != null
                    && c.heavyStepKg() != null && c.heavyStepFee() != null) {
                BigDecimal steps = kg.subtract(c.heavyFirstKg()).max(BigDecimal.ZERO).divide(c.heavyStepKg(), 0, RoundingMode.CEILING);
                return c.heavyFirstFee().add(steps.multiply(c.heavyStepFee()));
            }
            if (c.heavyLabelFee() != null && c.heavyPerKg() != null) {
                return c.heavyLabelFee().add(kg.setScale(0, RoundingMode.CEILING).multiply(c.heavyPerKg()));
            }
            return BigDecimal.ZERO;
        }
        if (isXz && c.xzRates().containsKey(band)) return c.xzRates().get(band);
        return c.rates().getOrDefault(band, c.rates().values().stream().findFirst().orElse(BigDecimal.ZERO));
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

    private FrozenCard loadContractFrozenCard(Long contractId) {
        try {
            var rows = jdbc.query("""
                    SELECT rate_card_version, CAST(rate_card_snapshot AS CHAR CHARACTER SET utf8mb4)
                      FROM crm_contract_std_snapshot
                     WHERE contract_id=? AND rate_card_snapshot IS NOT NULL
                    """, (rs, n) -> {
                try {
                    JsonNode node = json.readTree(rs.getString(2));
                    QuoteCard parsed = QuoteCard.parse(node);
                    return new FrozenCard(rs.getLong(1), parsed);
                } catch (Exception e) { return null; }
            }, contractId);
            return rows.stream().filter(Objects::nonNull).findFirst().orElse(null);
        } catch (DataAccessException e) {
            return null;
        }
    }

    private Map<Long, ParcelFact> loadParcelExtensions(List<MktReferralOrder> orders) {
        Map<Long, ParcelFact> map = new HashMap<>();
        try {
            for (MktReferralOrder o : orders) {
                if (o.getId() == null) continue;
                var list = jdbc.query("""
                        SELECT billable_weight_kg, is_nw7_flow, is_xz_flow, carrier_name, box_code, protective_bu
                          FROM crm_erp_shipment_ext WHERE order_id=?
                        """, (rs, n) -> new ParcelFact(
                        rs.getBigDecimal("billable_weight_kg"),
                        rs.getInt("is_nw7_flow") == 1,
                        rs.getInt("is_xz_flow") == 1,
                        rs.getString("carrier_name"),
                        rs.getString("box_code"),
                        rs.getInt("protective_bu")), o.getId());
                if (!list.isEmpty()) map.put(o.getId(), list.get(0));
            }
        } catch (DataAccessException ignored) {}
        return map;
    }

    private PalletSummary loadPeriodPalletSummary(Long warehouseId, Long customerId, LocalDate start, LocalDate end) {
        if (warehouseId == null || customerId == null) return new PalletSummary(BigDecimal.ZERO, 0, BigDecimal.ZERO);
        try {
            var list = jdbc.query("""
                    SELECT COALESCE(AVG(pallet_count), 0) AS avg_p,
                           COALESCE(SUM(return_order_count), 0) AS sum_r,
                           COALESCE(SUM(vas_amount), 0) AS sum_v
                      FROM crm_warehouse_pallet_daily
                     WHERE warehouse_id=? AND customer_id=? AND biz_date BETWEEN ? AND ?
                    """, (rs, n) -> new PalletSummary(
                    rs.getBigDecimal("avg_p").setScale(2, RoundingMode.HALF_UP),
                    rs.getInt("sum_r"),
                    rs.getBigDecimal("sum_v")), warehouseId, customerId, java.sql.Date.valueOf(start), java.sql.Date.valueOf(end));
            return list.isEmpty() ? new PalletSummary(BigDecimal.ZERO, 0, BigDecimal.ZERO) : list.get(0);
        } catch (DataAccessException e) {
            return new PalletSummary(BigDecimal.ZERO, 0, BigDecimal.ZERO);
        }
    }
}
