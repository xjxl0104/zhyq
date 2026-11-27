package com.zhyq.park.marketing.governance;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.quote.QuoteProjectAccess;
import com.zhyq.park.marketing.service.MktAuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * STD-08 商品 SKU 主数据与 ASN 入仓 2.5% 免抽检引擎（DEV-14）
 * & STD-12 货主禁限寄品一票否决与 L0~L3 月结账期授信风控引擎（DEV-18）。
 */
@Service
@RequiredArgsConstructor
public class MktCustomerSkuAsnCreditService {

    public static final BigDecimal LABEL_UNIT_FEE = new BigDecimal("0.20");
    public static final BigDecimal DEFAULT_INSPECT_UNIT_PRICE = new BigDecimal("0.15");

    private final JdbcTemplate jdbc;
    private final MktAuditService auditService;

    public record SkuEval(
            BigDecimal volumetricWeightKg,
            BigDecimal billableWeightKg,
            String recommendedBoxCode,
            boolean triggersVolumetric) {}

    public record AsnEval(
            int freeInspectQuota,
            int billableInspectQty,
            BigDecimal inspectFee,
            BigDecimal labelFee,
            BigDecimal totalInboundVasFee) {}

    public record CreditEval(
            String creditTier,
            int creditDays,
            BigDecimal capitalCostRatePct,
            String approvalStatus,
            String requiredApproverRole,
            boolean inboundAllowed) {}

    /** 纯函数：STD-08 SKU 体积泡重(/8000)与标准纸箱(1#~10#)智能匹配 */
    public static SkuEval evaluateSkuPure(int weightG, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm) {
        BigDecimal l = pos(lengthCm, 10);
        BigDecimal w = pos(widthCm, 10);
        BigDecimal h = pos(heightCm, 10);
        BigDecimal volCm3 = l.multiply(w).multiply(h);
        BigDecimal volKg = volCm3.divide(BigDecimal.valueOf(8000), 3, RoundingMode.HALF_UP);
        BigDecimal actKg = BigDecimal.valueOf(Math.max(1, weightG)).divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP);
        BigDecimal billKg = actKg.max(volKg);

        double v = volCm3.doubleValue();
        String box;
        if (v <= 1900) box = "10#";
        else if (v <= 2800) box = "9#三层";
        else if (v <= 3300) box = "8#";
        else if (v <= 6000) box = "7#加大";
        else if (v <= 9500) box = "5#";
        else if (v <= 19000) box = "4#";
        else if (v <= 30000) box = "2#";
        else box = "1#五层箱";

        return new SkuEval(volKg, billKg, box, volKg.compareTo(actKg) > 0);
    }

    /** 纯函数：STD-08 ASN 入库抽检 <=2.5% 自动锁死 0.00 元 & 无条码贴标费(0.20元/张)核算 */
    public static AsnEval evaluateAsnPure(int totalQty, int requestedInspectQty, BigDecimal inspectUnitPrice, int missingBarcodeQty) {
        int cleanTotal = Math.max(0, totalQty);
        int reqInsp = Math.max(0, requestedInspectQty);
        int freeQuota = (int) Math.ceil(cleanTotal * 0.025d);
        int billableInsp = Math.max(0, reqInsp - freeQuota);
        BigDecimal unit = inspectUnitPrice == null || inspectUnitPrice.signum() < 0 ? DEFAULT_INSPECT_UNIT_PRICE : inspectUnitPrice;
        BigDecimal inspectFee = billableInsp == 0
                ? new BigDecimal("0.00")
                : unit.multiply(BigDecimal.valueOf(billableInsp)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal labelFee = LABEL_UNIT_FEE.multiply(BigDecimal.valueOf(Math.max(0, missingBarcodeQty)))
                .setScale(2, RoundingMode.HALF_UP);
        return new AsnEval(freeQuota, billableInsp, inspectFee, labelFee, inspectFee.add(labelFee));
    }

    /** 纯函数：STD-12 邮政/航空禁限品一票否决与 L0~L3 月结账期资金占用费联动 */
    public static CreditEval evaluateCreditPure(String hazardStatus, boolean commitmentSigned, int requestedCreditDays) {
        String hz = hazardStatus == null ? "CLEAN" : hazardStatus.trim().toUpperCase(Locale.ROOT);
        if (!"CLEAN".equals(hz) || !commitmentSigned) {
            return new CreditEval("BLOCKED", 0, new BigDecimal("0.00"), "BLOCKED", "STD12_HAZARD_VETO", false);
        }
        return switch (requestedCreditDays) {
            case 0 -> new CreditEval("L0", 0, new BigDecimal("0.00"), "AUTO_APPROVED", "SYSTEM_AUTO", true);
            case 30 -> new CreditEval("L1", 30, new BigDecimal("1.00"), "PENDING_APPROVAL", "FINANCE_DIRECTOR", true);
            case 60 -> new CreditEval("L2", 60, new BigDecimal("2.00"), "PENDING_APPROVAL", "PARK_GM", true);
            case 90 -> new CreditEval("L3", 90, new BigDecimal("3.00"), "PENDING_APPROVAL", "GROUP_RISK_COMMITTEE", true);
            default -> throw new BizException(400, "标准账期仅支持 0(预付7天) / 30 / 60 / 90 天四档");
        };
    }

    @Transactional
    public Map<String, Object> saveSku(long customerId, Long projectId, Map<String, Object> body) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        String skuCode = MktWarehouseInspectionAndSlaService.strIn(body, "skuCode", null);
        String skuName = MktWarehouseInspectionAndSlaService.strIn(body, "skuName", null);
        if (!StringUtils.hasText(skuCode) || !StringUtils.hasText(skuName)) {
            throw new BizException(400, "商品编码 skuCode 与名称 skuName 必填");
        }
        String barcode = MktWarehouseInspectionAndSlaService.strIn(body, "barcode", null);
        int weightG = Math.max(1, MktWarehouseInspectionAndSlaService.intIn(body, "weightG", 200));
        BigDecimal len = MktWarehouseInspectionAndSlaService.decIn(body, "lengthCm", BigDecimal.TEN);
        BigDecimal wid = MktWarehouseInspectionAndSlaService.decIn(body, "widthCm", BigDecimal.TEN);
        BigDecimal hei = MktWarehouseInspectionAndSlaService.decIn(body, "heightCm", BigDecimal.TEN);
        boolean fragile = MktWarehouseInspectionAndSlaService.boolIn(body, "isFragile", false);
        boolean refusePack = MktWarehouseInspectionAndSlaService.boolIn(body, "refuseReinforcePack", false);
        boolean lotManaged = MktWarehouseInspectionAndSlaService.boolIn(body, "isLotManaged", false);

        SkuEval eval = evaluateSkuPure(weightG, len, wid, hei);
        jdbc.update("""
                INSERT INTO crm_customer_sku
                  (tenant_id, project_id, customer_id, sku_code, barcode, sku_name, weight_g,
                   length_cm, width_cm, height_cm, recommended_box_code, volumetric_weight_kg, billable_weight_kg,
                   is_fragile, refuse_reinforce_pack, is_lot_managed)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE
                  barcode=VALUES(barcode), sku_name=VALUES(sku_name), weight_g=VALUES(weight_g),
                  length_cm=VALUES(length_cm), width_cm=VALUES(width_cm), height_cm=VALUES(height_cm),
                  recommended_box_code=VALUES(recommended_box_code),
                  volumetric_weight_kg=VALUES(volumetric_weight_kg),
                  billable_weight_kg=VALUES(billable_weight_kg),
                  is_fragile=VALUES(is_fragile), refuse_reinforce_pack=VALUES(refuse_reinforce_pack),
                  is_lot_managed=VALUES(is_lot_managed)
                """,
                tenantId, projectId, customerId, skuCode, barcode, skuName, weightG,
                len, wid, hei, eval.recommendedBoxCode(), eval.volumetricWeightKg(), eval.billableWeightKg(),
                fragile ? 1 : 0, refusePack ? 1 : 0, lotManaged ? 1 : 0);

        auditService.log("customer.sku.save", "customer", customerId,
                "STD-08 商品主数据建档 " + skuCode + " 推荐箱型 " + eval.recommendedBoxCode());
        return Map.of("skuCode", skuCode, "eval", eval);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listSkus(long customerId, Long projectId) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        return jdbc.query("""
                SELECT * FROM crm_customer_sku WHERE customer_id=? AND tenant_id=? ORDER BY id DESC LIMIT 200
                """, (rs, n) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("skuCode", rs.getString("sku_code"));
            m.put("barcode", rs.getString("barcode"));
            m.put("skuName", rs.getString("sku_name"));
            m.put("weightG", rs.getInt("weight_g"));
            m.put("lengthCm", rs.getBigDecimal("length_cm"));
            m.put("widthCm", rs.getBigDecimal("width_cm"));
            m.put("heightCm", rs.getBigDecimal("height_cm"));
            m.put("recommendedBoxCode", rs.getString("recommended_box_code"));
            m.put("volumetricWeightKg", rs.getBigDecimal("volumetric_weight_kg"));
            m.put("billableWeightKg", rs.getBigDecimal("billable_weight_kg"));
            m.put("isFragile", rs.getInt("is_fragile") == 1);
            m.put("refuseReinforcePack", rs.getInt("refuse_reinforce_pack") == 1);
            m.put("isLotManaged", rs.getInt("is_lot_managed") == 1);
            return m;
        }, customerId, tenantId);
    }

    @Transactional
    public Map<String, Object> createAsn(long customerId, Long projectId, Map<String, Object> body) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        // STD-12 禁限寄品联动硬拦截：若货主命中禁限品一票否决，严禁提交入仓 ASN
        var creditRows = jdbc.queryForList(
                "SELECT hazard_status, commitment_signed FROM crm_customer_credit_profile WHERE customer_id=?", customerId);
        if (!creditRows.isEmpty()) {
            String hz = String.valueOf(creditRows.get(0).get("hazard_status"));
            int signed = ((Number) creditRows.get(0).get("commitment_signed")).intValue();
            if (!"CLEAN".equalsIgnoreCase(hz) || signed != 1) {
                throw new BizException(400, "STD-12 风控硬阻断：该货主命中邮政/航空禁限寄品或未签署合规承诺函，禁止预约入仓");
            }
        }

        String asnNo = MktWarehouseInspectionAndSlaService.strIn(body, "asnNo", null);
        if (!StringUtils.hasText(asnNo)) {
            asnNo = "ASN-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        }
        long warehouseId = MktWarehouseInspectionAndSlaService.intIn(body, "warehouseId", 0);
        if (warehouseId <= 0) throw new BizException(400, "请选择预约入仓云仓");
        LocalDate expectedDate = MktWarehouseInspectionAndSlaService.dateIn(body, "expectedDate");
        if (expectedDate == null) expectedDate = LocalDate.now().plusDays(1);
        String vehicleType = MktWarehouseInspectionAndSlaService.strIn(body, "vehicleType", "4.2M_TRUCK");
        int cartons = Math.max(1, MktWarehouseInspectionAndSlaService.intIn(body, "totalCartons", 1));
        int totalQty = Math.max(1, MktWarehouseInspectionAndSlaService.intIn(body, "totalQty", 100));
        int reqInspect = Math.max(0, MktWarehouseInspectionAndSlaService.intIn(body, "requestedInspectQty", 0));
        BigDecimal unitPrice = MktWarehouseInspectionAndSlaService.decIn(body, "inspectUnitPrice", DEFAULT_INSPECT_UNIT_PRICE);
        int missingBarcode = Math.max(0, MktWarehouseInspectionAndSlaService.intIn(body, "missingBarcodeQty", 0));

        AsnEval eval = evaluateAsnPure(totalQty, reqInspect, unitPrice, missingBarcode);
        try {
            jdbc.update("""
                    INSERT INTO crm_inbound_asn
                      (tenant_id, project_id, asn_no, customer_id, warehouse_id, expected_date, vehicle_type,
                       total_cartons, total_qty, requested_inspect_qty, free_inspect_quota, billable_inspect_qty,
                       inspect_unit_price, inspect_fee, missing_barcode_qty, label_fee, status)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'BOOKED')
                    """,
                    tenantId, projectId, asnNo, customerId, warehouseId, java.sql.Date.valueOf(expectedDate),
                    vehicleType, cartons, totalQty, reqInspect, eval.freeInspectQuota(), eval.billableInspectQty(),
                    unitPrice, eval.inspectFee(), missingBarcode, eval.labelFee());
        } catch (DuplicateKeyException dup) {
            throw new BizException(409, "ASN 预约单号已存在：" + asnNo);
        }
        auditService.log("customer.asn.create", "customer", customerId,
                "STD-08 ASN入仓预约 " + asnNo + " 实收/预约 " + totalQty + "件，抽检费 ¥" + eval.inspectFee());
        return Map.of("asnNo", asnNo, "eval", eval);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listAsns(long customerId, Long projectId) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        return jdbc.query("""
                SELECT a.*, w.name AS warehouseName
                  FROM crm_inbound_asn a
                  LEFT JOIN crm_warehouse w ON w.id=a.warehouse_id
                 WHERE a.customer_id=? AND a.tenant_id=?
                 ORDER BY a.id DESC LIMIT 50
                """, (rs, n) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("asnNo", rs.getString("asn_no"));
            m.put("warehouseId", rs.getLong("warehouse_id"));
            m.put("warehouseName", rs.getString("warehouseName"));
            m.put("expectedDate", String.valueOf(rs.getDate("expected_date")));
            m.put("vehicleType", rs.getString("vehicle_type"));
            m.put("totalCartons", rs.getInt("total_cartons"));
            m.put("totalQty", rs.getInt("total_qty"));
            m.put("requestedInspectQty", rs.getInt("requested_inspect_qty"));
            m.put("freeInspectQuota", rs.getInt("free_inspect_quota"));
            m.put("billableInspectQty", rs.getInt("billable_inspect_qty"));
            m.put("inspectFee", rs.getBigDecimal("inspect_fee"));
            m.put("missingBarcodeQty", rs.getInt("missing_barcode_qty"));
            m.put("labelFee", rs.getBigDecimal("label_fee"));
            m.put("status", rs.getString("status"));
            return m;
        }, customerId, tenantId);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getCreditProfile(long customerId, Long projectId) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        var rows = jdbc.queryForList(
                "SELECT * FROM crm_customer_credit_profile WHERE customer_id=? AND tenant_id=?", customerId, tenantId);
        if (rows.isEmpty()) {
            var def = evaluateCreditPure("CLEAN", true, 0);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("customerId", customerId);
            m.put("initialized", false);
            m.put("hazardStatus", "CLEAN");
            m.put("commitmentSigned", true);
            m.put("licenseCategory", "GENERAL");
            m.put("creditTier", def.creditTier());
            m.put("creditDays", def.creditDays());
            m.put("capitalCostRatePct", def.capitalCostRatePct());
            m.put("creditLimitAmount", new BigDecimal("0.00"));
            m.put("approvalStatus", def.approvalStatus());
            m.put("requiredApproverRole", def.requiredApproverRole());
            m.put("inboundAllowed", def.inboundAllowed());
            return m;
        }
        Map<String, Object> r = rows.get(0);
        String hz = String.valueOf(r.get("hazard_status"));
        boolean signed = ((Number) r.get("commitment_signed")).intValue() == 1;
        int days = ((Number) r.get("credit_days")).intValue();
        var eval = evaluateCreditPure(hz, signed, days);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("customerId", customerId);
        m.put("initialized", true);
        m.put("hazardStatus", hz);
        m.put("commitmentSigned", signed);
        m.put("licenseCategory", r.get("license_category"));
        m.put("licenseNo", r.get("license_no"));
        m.put("licenseExpireDate", r.get("license_expire_date") == null ? null : String.valueOf(r.get("license_expire_date")));
        m.put("creditTier", eval.creditTier());
        m.put("creditDays", eval.creditDays());
        m.put("capitalCostRatePct", eval.capitalCostRatePct());
        m.put("creditLimitAmount", r.get("credit_limit_amount"));
        m.put("approvalStatus", r.get("approval_status"));
        m.put("requiredApproverRole", eval.requiredApproverRole());
        m.put("inboundAllowed", eval.inboundAllowed());
        m.put("remark", r.get("remark"));
        return m;
    }

    @Transactional
    public Map<String, Object> saveCreditProfile(long customerId, Long projectId, Map<String, Object> body) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        String hz = MktWarehouseInspectionAndSlaService.strIn(body, "hazardStatus", "CLEAN");
        boolean signed = MktWarehouseInspectionAndSlaService.boolIn(body, "commitmentSigned", true);
        String licCat = MktWarehouseInspectionAndSlaService.strIn(body, "licenseCategory", "GENERAL");
        String licNo = MktWarehouseInspectionAndSlaService.strIn(body, "licenseNo", null);
        LocalDate licExp = MktWarehouseInspectionAndSlaService.dateIn(body, "licenseExpireDate");
        int days = MktWarehouseInspectionAndSlaService.intIn(body, "creditDays", 0);
        BigDecimal limit = MktWarehouseInspectionAndSlaService.decIn(body, "creditLimitAmount", BigDecimal.ZERO);
        boolean approveNow = MktWarehouseInspectionAndSlaService.boolIn(body, "approveNow", false);
        String remark = MktWarehouseInspectionAndSlaService.strIn(body, "remark", null);

        if (!"GENERAL".equalsIgnoreCase(licCat) && !StringUtils.hasText(licNo)) {
            throw new BizException(400, "STD-12 合规校验：食品/美妆/二类器械类目必须填写有效许可证或备案编号");
        }

        var eval = evaluateCreditPure(hz, signed, days);
        String finalApproval = eval.approvalStatus();
        String approver = null;
        if ("PENDING_APPROVAL".equals(finalApproval) && approveNow) {
            finalApproval = "APPROVED";
            approver = MktAuditService.currentOperator();
        }

        jdbc.update("""
                INSERT INTO crm_customer_credit_profile
                  (customer_id, tenant_id, project_id, hazard_status, commitment_signed, license_category,
                   license_no, license_expire_date, credit_tier, credit_days, capital_cost_rate_pct,
                   credit_limit_amount, approval_status, required_approver_role, approved_by, remark)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE
                  hazard_status=VALUES(hazard_status), commitment_signed=VALUES(commitment_signed),
                  license_category=VALUES(license_category), license_no=VALUES(license_no),
                  license_expire_date=VALUES(license_expire_date), credit_tier=VALUES(credit_tier),
                  credit_days=VALUES(credit_days), capital_cost_rate_pct=VALUES(capital_cost_rate_pct),
                  credit_limit_amount=VALUES(credit_limit_amount), approval_status=VALUES(approval_status),
                  required_approver_role=VALUES(required_approver_role), approved_by=VALUES(approved_by),
                  remark=VALUES(remark)
                """,
                customerId, tenantId, projectId, hz, signed ? 1 : 0, licCat, licNo,
                licExp == null ? null : java.sql.Date.valueOf(licExp),
                eval.creditTier(), eval.creditDays(), eval.capitalCostRatePct(), limit,
                finalApproval, eval.requiredApproverRole(), approver, remark);

        auditService.log("customer.credit.save", "customer", customerId,
                "STD-12 准入授信更新：" + eval.creditTier() + " (+" + eval.capitalCostRatePct() + "%) 状态 " + finalApproval);
        return getCreditProfile(customerId, projectId);
    }

    private static BigDecimal pos(BigDecimal v, double def) {
        return v == null || v.signum() <= 0 ? BigDecimal.valueOf(def) : v;
    }
}
