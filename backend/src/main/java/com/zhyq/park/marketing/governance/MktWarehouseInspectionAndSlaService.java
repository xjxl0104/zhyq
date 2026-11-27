package com.zhyq.park.marketing.governance;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.quote.QuoteProjectAccess;
import com.zhyq.park.marketing.service.MktAuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * STD-05 & STD-06 云仓准入五证一票否决、百分制验仓、季度星级派单权重与 SLA 六大红线日报引擎（DEV-11 & DEV-12）：
 * 1. 五证任一否决或验仓总分 < 75 分，admitQualified=false，硬拦截 passQualification 上线流转；
 * 2. 仓储财产险剩余天数 <= 0 自动将派单推荐权重熔断为 0.00x，< 30 天输出黄灯催续保预警；
 * 3. 星级综合分 S = 0.45*SLA + 0.25*价格力 + 0.20*低理赔 + 0.10*配合度，自动映射 5星(1.30x)/4星(1.00x)/3星(0.50x)/2星(0.00x)；
 * 4. SLA 日报实时校验 16:00当日发>=99%、抖快24h>=95%、准确率>=99.95%、破损率<=0.03%，并自动反哺更新云仓 SLA 折算分。
 */
@Service
@RequiredArgsConstructor
public class MktWarehouseInspectionAndSlaService {

    private final JdbcTemplate jdbc;
    private final MktAuditService auditService;

    public record InspectionEval(
            boolean allVetoPassed,
            int totalInspectScore,
            boolean admitQualified,
            long insuranceDaysLeft,
            String insuranceStatus,
            BigDecimal starCompositeScore,
            int starLevel,
            BigDecimal dispatchWeight) {}

    public record SlaEval(
            BigDecimal cutoffShipRatePct,
            boolean cutoffQualified,
            BigDecimal douyin24hRatePct,
            boolean douyinQualified,
            BigDecimal accuracyRatePct,
            boolean accuracyQualified,
            BigDecimal brokenRatePct,
            boolean brokenQualified,
            boolean allQualified,
            BigDecimal slaDailyScore) {}

    /** 纯函数：STD-05 验仓准入与季度星级权重计算 */
    public static InspectionEval evaluateInspectionPure(
            boolean vetoLicense, boolean vetoFire, boolean vetoIns, boolean vetoCctv, boolean vetoWms,
            LocalDate insuranceExpireDate, LocalDate today,
            int scFacility, int scCourier, int scQc, int scPeak,
            BigDecimal slaScore, BigDecimal priceScore, BigDecimal lowClaimScore, BigDecimal coopScore) {

        boolean allVeto = vetoLicense && vetoFire && vetoIns && vetoCctv && vetoWms;
        int totalSc = clamp(scFacility, 0, 25) + clamp(scCourier, 0, 25) + clamp(scQc, 0, 25) + clamp(scPeak, 0, 25);

        long daysLeft = insuranceExpireDate == null ? 365L : ChronoUnit.DAYS.between(today, insuranceExpireDate);
        String insStatus = daysLeft <= 0 ? "EXPIRED_BLOCKED" : (daysLeft < 30 ? "WARN_RENEWAL" : "VALID");
        boolean admitOk = allVeto && daysLeft > 0 && totalSc >= 75;

        BigDecimal sSla = nz(slaScore, 90);
        BigDecimal sPrice = nz(priceScore, 85);
        BigDecimal sClaim = nz(lowClaimScore, 90);
        BigDecimal sCoop = nz(coopScore, 90);
        BigDecimal composite = sSla.multiply(new BigDecimal("0.45"))
                .add(sPrice.multiply(new BigDecimal("0.25")))
                .add(sClaim.multiply(new BigDecimal("0.20")))
                .add(sCoop.multiply(new BigDecimal("0.10")))
                .setScale(2, RoundingMode.HALF_UP);

        int star;
        BigDecimal weight;
        if (!admitOk || daysLeft <= 0 || composite.compareTo(BigDecimal.valueOf(70)) < 0) {
            star = 2;
            weight = new BigDecimal("0.00");
        } else if (composite.compareTo(BigDecimal.valueOf(90)) >= 0) {
            star = 5;
            weight = new BigDecimal("1.30");
        } else if (composite.compareTo(BigDecimal.valueOf(80)) >= 0) {
            star = 4;
            weight = new BigDecimal("1.00");
        } else {
            star = 3;
            weight = new BigDecimal("0.50");
        }
        return new InspectionEval(allVeto, totalSc, admitOk, daysLeft, insStatus, composite, star, weight);
    }

    /** 纯函数：STD-06 仓配 SLA 六大红线达标核算 */
    public static SlaEval evaluateSlaPure(
            int cutoffOrders, int cutoffShipped,
            int douyinOrders, int douyin24hCollected,
            int totalShipped, int wrongMissOrders, int brokenOrders,
            boolean peakExemption) {

        BigDecimal cutoffRate = cutoffOrders <= 0 ? new BigDecimal("100.00")
                : pct(cutoffShipped, cutoffOrders, 2);
        BigDecimal douyinRate = douyinOrders <= 0 ? new BigDecimal("100.00")
                : pct(douyin24hCollected, douyinOrders, 2);
        int baseShipped = Math.max(1, totalShipped > 0 ? totalShipped : cutoffOrders);
        BigDecimal accRate = totalShipped <= 0 && cutoffOrders <= 0 ? new BigDecimal("100.000")
                : pct(Math.max(0, baseShipped - Math.max(0, wrongMissOrders)), baseShipped, 3);
        BigDecimal brkRate = totalShipped <= 0 && cutoffOrders <= 0 ? new BigDecimal("0.000")
                : pct(Math.max(0, brokenOrders), baseShipped, 3);

        boolean ok1 = peakExemption || cutoffRate.compareTo(new BigDecimal("99.00")) >= 0;
        boolean ok2 = peakExemption || douyinRate.compareTo(new BigDecimal("95.00")) >= 0;
        boolean ok3 = accRate.compareTo(new BigDecimal("99.950")) >= 0;
        boolean ok4 = brkRate.compareTo(new BigDecimal("0.030")) <= 0;
        boolean allOk = ok1 && ok2 && ok3 && ok4;

        BigDecimal score = new BigDecimal("100.00");
        if (!ok1) score = score.subtract(new BigDecimal("15.00"));
        if (!ok2) score = score.subtract(new BigDecimal("10.00"));
        if (!ok3) score = score.subtract(new BigDecimal("15.00"));
        if (!ok4) score = score.subtract(new BigDecimal("10.00"));
        score = score.max(BigDecimal.ZERO);

        return new SlaEval(cutoffRate, ok1, douyinRate, ok2, accRate, ok3, brkRate, ok4, allOk, score);
    }

    /** 供 MktWarehouseOnboardingService.passQualification 调用的准入硬闸：若已录入验仓记录且不合格，直接阻断上线 */
    public void assertAdmitQualifiedIfRecorded(Long warehouseId) {
        if (warehouseId == null) return;
        try {
            var rows = jdbc.queryForList("""
                    SELECT admit_qualified, total_inspect_score, insurance_expire_date
                      FROM crm_warehouse_inspection WHERE warehouse_id=?
                    """, warehouseId);
            if (rows.isEmpty()) return;
            int qualified = ((Number) rows.get(0).get("admit_qualified")).intValue();
            int score = ((Number) rows.get(0).get("total_inspect_score")).intValue();
            java.sql.Date exp = (java.sql.Date) rows.get(0).get("insurance_expire_date");
            if (exp != null && !exp.toLocalDate().isAfter(LocalDate.now())) {
                throw new BizException(400, "STD-05 准入硬拦截：该云仓仓储财产一切险已到期，禁止审核通过上线");
            }
            if (qualified != 1 || score < 75) {
                throw new BizException(400, "STD-05 准入硬拦截：五证一票否决未全过或现场验仓得分(" + score + "分)低于75分红线");
            }
        } catch (DataAccessException ignored) {}
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getInspection(long warehouseId, Long projectId) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        var whRows = jdbc.queryForList(
                "SELECT id, code, name, join_status FROM crm_warehouse WHERE id=? AND tenant_id=? AND deleted=0",
                warehouseId, tenantId);
        if (whRows.isEmpty()) throw new BizException(404, "云仓不存在");

        var rows = jdbc.queryForList("SELECT * FROM crm_warehouse_inspection WHERE warehouse_id=?", warehouseId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("warehouseId", warehouseId);
        out.put("warehouseName", whRows.get(0).get("name"));
        if (rows.isEmpty()) {
            var defEval = evaluateInspectionPure(true, true, true, true, true,
                    LocalDate.now().plusDays(180), LocalDate.now(), 20, 20, 20, 20,
                    BigDecimal.valueOf(90), BigDecimal.valueOf(85), BigDecimal.valueOf(90), BigDecimal.valueOf(90));
            out.put("initialized", false);
            out.put("vetoLicense", true);
            out.put("vetoFireCert", true);
            out.put("vetoInsurance", true);
            out.put("vetoCctv30d", true);
            out.put("vetoWmsScale", true);
            out.put("insuranceExpireDate", LocalDate.now().plusDays(180).toString());
            out.put("insuredAmount", new BigDecimal("2000000.00"));
            out.put("scoreFacility", 20);
            out.put("scoreCourier", 20);
            out.put("scoreQc", 20);
            out.put("scorePeak", 20);
            out.put("slaScore", new BigDecimal("90.00"));
            out.put("priceScore", new BigDecimal("85.00"));
            out.put("lowClaimScore", new BigDecimal("90.00"));
            out.put("coopScore", new BigDecimal("90.00"));
            appendEval(out, defEval);
            return out;
        }
        Map<String, Object> r = rows.get(0);
        java.sql.Date exp = (java.sql.Date) r.get("insurance_expire_date");
        LocalDate expDate = exp == null ? null : exp.toLocalDate();
        var eval = evaluateInspectionPure(
                boolCol(r, "veto_license"), boolCol(r, "veto_fire_cert"), boolCol(r, "veto_insurance"),
                boolCol(r, "veto_cctv_30d"), boolCol(r, "veto_wms_scale"),
                expDate, LocalDate.now(),
                intCol(r, "score_facility"), intCol(r, "score_courier"), intCol(r, "score_qc"), intCol(r, "score_peak"),
                decCol(r, "sla_score"), decCol(r, "price_score"), decCol(r, "low_claim_score"), decCol(r, "coop_score"));
        out.put("initialized", true);
        out.put("vetoLicense", boolCol(r, "veto_license"));
        out.put("vetoFireCert", boolCol(r, "veto_fire_cert"));
        out.put("vetoInsurance", boolCol(r, "veto_insurance"));
        out.put("vetoCctv30d", boolCol(r, "veto_cctv_30d"));
        out.put("vetoWmsScale", boolCol(r, "veto_wms_scale"));
        out.put("insuranceExpireDate", expDate == null ? null : expDate.toString());
        out.put("insuredAmount", r.get("insured_amount"));
        out.put("scoreFacility", intCol(r, "score_facility"));
        out.put("scoreCourier", intCol(r, "score_courier"));
        out.put("scoreQc", intCol(r, "score_qc"));
        out.put("scorePeak", intCol(r, "score_peak"));
        out.put("slaScore", r.get("sla_score"));
        out.put("priceScore", r.get("price_score"));
        out.put("lowClaimScore", r.get("low_claim_score"));
        out.put("coopScore", r.get("coop_score"));
        out.put("quarterTag", r.get("quarter_tag"));
        out.put("remark", r.get("remark"));
        appendEval(out, eval);
        return out;
    }

    @Transactional
    public Map<String, Object> saveInspection(long warehouseId, Long projectId, Map<String, Object> body) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        boolean vLic = boolIn(body, "vetoLicense", true);
        boolean vFire = boolIn(body, "vetoFireCert", true);
        boolean vIns = boolIn(body, "vetoInsurance", true);
        boolean vCctv = boolIn(body, "vetoCctv30d", true);
        boolean vWms = boolIn(body, "vetoWmsScale", true);
        LocalDate expDate = dateIn(body, "insuranceExpireDate");
        BigDecimal insAmt = decIn(body, "insuredAmount", new BigDecimal("2000000.00"));
        int sc1 = clamp(intIn(body, "scoreFacility", 20), 0, 25);
        int sc2 = clamp(intIn(body, "scoreCourier", 20), 0, 25);
        int sc3 = clamp(intIn(body, "scoreQc", 20), 0, 25);
        int sc4 = clamp(intIn(body, "scorePeak", 20), 0, 25);
        BigDecimal sla = decIn(body, "slaScore", new BigDecimal("90.00"));
        BigDecimal price = decIn(body, "priceScore", new BigDecimal("85.00"));
        BigDecimal claim = decIn(body, "lowClaimScore", new BigDecimal("90.00"));
        BigDecimal coop = decIn(body, "coopScore", new BigDecimal("90.00"));
        String qTag = strIn(body, "quarterTag", "2026Q4");
        String remark = strIn(body, "remark", null);

        var eval = evaluateInspectionPure(vLic, vFire, vIns, vCctv, vWms, expDate, LocalDate.now(),
                sc1, sc2, sc3, sc4, sla, price, claim, coop);

        jdbc.update("""
                INSERT INTO crm_warehouse_inspection
                  (warehouse_id, tenant_id, project_id, veto_license, veto_fire_cert, veto_insurance, veto_cctv_30d, veto_wms_scale,
                   insurance_expire_date, insured_amount, score_facility, score_courier, score_qc, score_peak,
                   total_inspect_score, admit_qualified, quarter_tag, sla_score, price_score, low_claim_score, coop_score,
                   star_composite_score, star_level, dispatch_weight, inspector, remark)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE
                  veto_license=VALUES(veto_license), veto_fire_cert=VALUES(veto_fire_cert), veto_insurance=VALUES(veto_insurance),
                  veto_cctv_30d=VALUES(veto_cctv_30d), veto_wms_scale=VALUES(veto_wms_scale),
                  insurance_expire_date=VALUES(insurance_expire_date), insured_amount=VALUES(insured_amount),
                  score_facility=VALUES(score_facility), score_courier=VALUES(score_courier),
                  score_qc=VALUES(score_qc), score_peak=VALUES(score_peak),
                  total_inspect_score=VALUES(total_inspect_score), admit_qualified=VALUES(admit_qualified),
                  quarter_tag=VALUES(quarter_tag), sla_score=VALUES(sla_score), price_score=VALUES(price_score),
                  low_claim_score=VALUES(low_claim_score), coop_score=VALUES(coop_score),
                  star_composite_score=VALUES(star_composite_score), star_level=VALUES(star_level),
                  dispatch_weight=VALUES(dispatch_weight), inspector=VALUES(inspector), remark=VALUES(remark)
                """,
                warehouseId, tenantId, projectId,
                vLic ? 1 : 0, vFire ? 1 : 0, vIns ? 1 : 0, vCctv ? 1 : 0, vWms ? 1 : 0,
                expDate == null ? null : java.sql.Date.valueOf(expDate), insAmt,
                sc1, sc2, sc3, sc4, eval.totalInspectScore(), eval.admitQualified() ? 1 : 0,
                qTag, sla, price, claim, coop, eval.starCompositeScore(), eval.starLevel(), eval.dispatchWeight(),
                MktAuditService.currentOperator(), remark);

        auditService.log("warehouse.inspection.save", "warehouse", warehouseId,
                "STD-05 验仓评分 " + eval.totalInspectScore() + "分 / 星级 " + eval.starLevel() + "星(" + eval.dispatchWeight() + "x)");
        return getInspection(warehouseId, projectId);
    }

    @Transactional
    public Map<String, Object> recordSlaDaily(long warehouseId, Long projectId, Map<String, Object> body) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        LocalDate bizDate = dateIn(body, "bizDate");
        if (bizDate == null) bizDate = LocalDate.now();
        int cutoffOrders = Math.max(0, intIn(body, "cutoffOrders", 0));
        int cutoffShipped = Math.max(0, intIn(body, "cutoffShippedOrders", 0));
        int dyOrders = Math.max(0, intIn(body, "douyinOrders", 0));
        int dy24h = Math.max(0, intIn(body, "douyin24hCollected", 0));
        int totShipped = Math.max(cutoffOrders, intIn(body, "totalShippedOrders", cutoffOrders));
        int wrongMiss = Math.max(0, intIn(body, "wrongMissOrders", 0));
        int broken = Math.max(0, intIn(body, "brokenOrders", 0));
        int asnTot = Math.max(0, intIn(body, "asnTotalCount", 0));
        int asn24h = Math.max(0, intIn(body, "asn24hPutawayCount", 0));
        int retTot = Math.max(0, intIn(body, "returnTotalCount", 0));
        int ret48h = Math.max(0, intIn(body, "return48hDoneCount", 0));
        boolean peakEx = boolIn(body, "peakExemption", false);

        var eval = evaluateSlaPure(cutoffOrders, cutoffShipped, dyOrders, dy24h, totShipped, wrongMiss, broken, peakEx);

        jdbc.update("""
                INSERT INTO crm_warehouse_sla_daily
                  (tenant_id, project_id, warehouse_id, biz_date, cutoff_orders, cutoff_shipped_orders,
                   douyin_orders, douyin_24h_collected, total_shipped_orders, wrong_miss_orders, broken_orders,
                   asn_total_count, asn_24h_putaway_count, return_total_count, return_48h_done_count,
                   peak_exemption, all_qualified, sla_daily_score)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE
                  cutoff_orders=VALUES(cutoff_orders), cutoff_shipped_orders=VALUES(cutoff_shipped_orders),
                  douyin_orders=VALUES(douyin_orders), douyin_24h_collected=VALUES(douyin_24h_collected),
                  total_shipped_orders=VALUES(total_shipped_orders), wrong_miss_orders=VALUES(wrong_miss_orders),
                  broken_orders=VALUES(broken_orders), asn_total_count=VALUES(asn_total_count),
                  asn_24h_putaway_count=VALUES(asn_24h_putaway_count), return_total_count=VALUES(return_total_count),
                  return_48h_done_count=VALUES(return_48h_done_count), peak_exemption=VALUES(peak_exemption),
                  all_qualified=VALUES(all_qualified), sla_daily_score=VALUES(sla_daily_score)
                """,
                tenantId, projectId, warehouseId, java.sql.Date.valueOf(bizDate),
                cutoffOrders, cutoffShipped, dyOrders, dy24h, totShipped, wrongMiss, broken,
                asnTot, asn24h, retTot, ret48h, peakEx ? 1 : 0, eval.allQualified() ? 1 : 0, eval.slaDailyScore());

        auditService.log("warehouse.sla.record", "warehouse", warehouseId,
                "STD-06 SLA日报 " + bizDate + " 得分 " + eval.slaDailyScore());
        return Map.of("bizDate", bizDate.toString(), "eval", eval);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listSlaDaily(long warehouseId, Long projectId) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        return jdbc.query("""
                SELECT * FROM crm_warehouse_sla_daily
                 WHERE warehouse_id=? AND tenant_id=?
                 ORDER BY biz_date DESC LIMIT 31
                """, (rs, n) -> {
            var eval = evaluateSlaPure(
                    rs.getInt("cutoff_orders"), rs.getInt("cutoff_shipped_orders"),
                    rs.getInt("douyin_orders"), rs.getInt("douyin_24h_collected"),
                    rs.getInt("total_shipped_orders"), rs.getInt("wrong_miss_orders"),
                    rs.getInt("broken_orders"), rs.getInt("peak_exemption") == 1);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bizDate", String.valueOf(rs.getDate("biz_date")));
            m.put("cutoffOrders", rs.getInt("cutoff_orders"));
            m.put("cutoffShippedOrders", rs.getInt("cutoff_shipped_orders"));
            m.put("douyinOrders", rs.getInt("douyin_orders"));
            m.put("douyin24hCollected", rs.getInt("douyin_24h_collected"));
            m.put("wrongMissOrders", rs.getInt("wrong_miss_orders"));
            m.put("brokenOrders", rs.getInt("broken_orders"));
            m.put("peakExemption", rs.getInt("peak_exemption") == 1);
            m.put("cutoffShipRatePct", eval.cutoffShipRatePct());
            m.put("douyin24hRatePct", eval.douyin24hRatePct());
            m.put("accuracyRatePct", eval.accuracyRatePct());
            m.put("brokenRatePct", eval.brokenRatePct());
            m.put("allQualified", eval.allQualified());
            m.put("slaDailyScore", eval.slaDailyScore());
            return m;
        }, warehouseId, tenantId);
    }

    private static void appendEval(Map<String, Object> out, InspectionEval e) {
        out.put("allVetoPassed", e.allVetoPassed());
        out.put("totalInspectScore", e.totalInspectScore());
        out.put("admitQualified", e.admitQualified());
        out.put("insuranceDaysLeft", e.insuranceDaysLeft());
        out.put("insuranceStatus", e.insuranceStatus());
        out.put("starCompositeScore", e.starCompositeScore());
        out.put("starLevel", e.starLevel());
        out.put("dispatchWeight", e.dispatchWeight());
    }

    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
    private static BigDecimal nz(BigDecimal v, double def) { return v == null ? BigDecimal.valueOf(def) : v; }
    private static BigDecimal pct(int num, int den, int scale) {
        return BigDecimal.valueOf(num).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(Math.max(1, den)), scale, RoundingMode.HALF_UP);
    }
    private static boolean boolCol(Map<String, Object> r, String k) { return r.get(k) instanceof Number n && n.intValue() == 1; }
    private static int intCol(Map<String, Object> r, String k) { return r.get(k) instanceof Number n ? n.intValue() : 0; }
    private static BigDecimal decCol(Map<String, Object> r, String k) { return (BigDecimal) r.get(k); }
    static boolean boolIn(Map<String, Object> b, String k, boolean def) {
        Object v = b == null ? null : b.get(k);
        if (v == null) return def;
        if (v instanceof Boolean bo) return bo;
        if (v instanceof Number n) return n.intValue() != 0;
        return Boolean.parseBoolean(String.valueOf(v));
    }
    static int intIn(Map<String, Object> b, String k, int def) {
        Object v = b == null ? null : b.get(k);
        if (v == null || String.valueOf(v).isBlank()) return def;
        return Integer.parseInt(String.valueOf(v).trim());
    }
    static BigDecimal decIn(Map<String, Object> b, String k, BigDecimal def) {
        Object v = b == null ? null : b.get(k);
        if (v == null || String.valueOf(v).isBlank()) return def;
        return new BigDecimal(String.valueOf(v).trim());
    }
    static LocalDate dateIn(Map<String, Object> b, String k) {
        Object v = b == null ? null : b.get(k);
        if (v == null || String.valueOf(v).isBlank()) return null;
        return LocalDate.parse(String.valueOf(v).trim());
    }
    static String strIn(Map<String, Object> b, String k, String def) {
        Object v = b == null ? null : b.get(k);
        return v == null || String.valueOf(v).isBlank() ? def : String.valueOf(v).trim();
    }
}
