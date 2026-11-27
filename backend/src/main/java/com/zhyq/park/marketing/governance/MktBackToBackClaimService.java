package com.zhyq.park.marketing.governance;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.quote.QuoteProjectAccess;
import com.zhyq.park.marketing.service.MktAuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * STD-07 仓配异常界定与 100% 背靠背理赔自动直扣结算款引擎（DEV-13）：
 * 1. 非保价在途丢件 / 常规标箱破损单票封顶 500.00 元；超时未发平台罚单单票封顶 50.00 元；
 * 2. 玻璃/液体裸装且货主签署拒绝加固（CLM-DMG-FRG 或 fragileRefusedPack=true）及 48h 内提供完整无误监控（PROVED_EXEMPT）自动判 0.00 元免责；
 * 3. 已定责理赔单在 MktWarehouseSettlementService.generate 时自动行锁(FOR UPDATE)并从应付云仓款中 100% 背靠背直扣，平台零垫资敞口。
 */
@Service
@RequiredArgsConstructor
public class MktBackToBackClaimService {

    public static final BigDecimal PARCEL_CLAIM_CAP = new BigDecimal("500.00");
    public static final BigDecimal LATE_FINE_CAP = new BigDecimal("50.00");

    private final JdbcTemplate jdbc;
    private final MktAuditService auditService;

    public record ClaimRuling(BigDecimal approvedPayout, String deductStatus, String rulingReason) {}

    public record PendingClaimRow(long id, String claimNo, BigDecimal approvedPayout) {}

    /** 纯函数：STD-07 六类异常定责与封顶核算 */
    public static ClaimRuling evaluateClaimPure(
            String claimType, BigDecimal declaredCost, boolean fragileRefusedPack, String evidenceStatus) {
        BigDecimal cost = declaredCost == null || declaredCost.signum() < 0
                ? BigDecimal.ZERO : declaredCost.setScale(2, RoundingMode.HALF_UP);
        String ev = evidenceStatus == null ? "CONFIRMED_LIABLE" : evidenceStatus.trim().toUpperCase(Locale.ROOT);
        String type = claimType == null ? "CLM-DMG-STD" : claimType.trim().toUpperCase(Locale.ROOT);

        if ("PROVED_EXEMPT".equals(ev)) {
            return new ClaimRuling(new BigDecimal("0.00"), "EXEMPT", "云仓48h内提供连贯无误装箱监控，免除仓方责任");
        }
        if ("CLM-DMG-FRG".equals(type) || (fragileRefusedPack && type.startsWith("CLM-DMG"))) {
            return new ClaimRuling(new BigDecimal("0.00"), "EXEMPT", "STD-07 保丢不包损：玻璃/液体裸装且货主拒绝加固，破损免赔");
        }
        if ("PENDING_48H".equals(ev)) {
            return new ClaimRuling(new BigDecimal("0.00"), "PENDING_EVIDENCE", "等待云仓48h举证倒计时中");
        }

        return switch (type) {
            case "CLM-LOST-EXP", "CLM-DMG-STD" -> {
                BigDecimal capped = cost.min(PARCEL_CLAIM_CAP);
                String note = cost.compareTo(PARCEL_CLAIM_CAP) > 0
                        ? "触发非保价单票500元封顶，核定背靠背直扣 ¥" + capped
                        : "按核实采购成本100%背靠背直扣 ¥" + capped;
                yield new ClaimRuling(capped, capped.signum() > 0 ? "PENDING_DEDUCT" : "EXEMPT", note);
            }
            case "CLM-LATE" -> {
                BigDecimal capped = cost.min(LATE_FINE_CAP);
                yield new ClaimRuling(capped, capped.signum() > 0 ? "PENDING_DEDUCT" : "EXEMPT",
                        "16:00前推单超时平台罚单背靠背转嫁（单票上限50元）");
            }
            case "CLM-LOST-WH", "CLM-WRONG" ->
                    new ClaimRuling(cost, cost.signum() > 0 ? "PENDING_DEDUCT" : "EXEMPT",
                            "仓内盘亏/错漏串单由云仓100%背靠背承担");
            default -> throw new BizException(400, "不支持的理赔异常类型：" + type);
        };
    }

    @Transactional
    public Map<String, Object> createOrUpdateClaim(Long projectId, Map<String, Object> body) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        String claimNo = MktWarehouseInspectionAndSlaService.strIn(body, "claimNo", null);
        if (!StringUtils.hasText(claimNo)) {
            claimNo = "CLM-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        }
        long warehouseId = MktWarehouseInspectionAndSlaService.intIn(body, "warehouseId", 0);
        long customerId = MktWarehouseInspectionAndSlaService.intIn(body, "customerId", 0);
        if (warehouseId <= 0 || customerId <= 0) throw new BizException(400, "请选择关联云仓与货主客户");

        String claimType = MktWarehouseInspectionAndSlaService.strIn(body, "claimType", "CLM-DMG-STD");
        BigDecimal declared = MktWarehouseInspectionAndSlaService.decIn(body, "declaredCost", BigDecimal.ZERO);
        boolean fragileRefused = MktWarehouseInspectionAndSlaService.boolIn(body, "fragileRefusedPack", false);
        String evStatus = MktWarehouseInspectionAndSlaService.strIn(body, "evidenceStatus", "TIMEOUT_AUTO_LIABLE");
        String refOrderNo = MktWarehouseInspectionAndSlaService.strIn(body, "refOrderNo", null);
        String note = MktWarehouseInspectionAndSlaService.strIn(body, "evidenceNote", null);

        ClaimRuling ruling = evaluateClaimPure(claimType, declared, fragileRefused, evStatus);
        String finalNote = StringUtils.hasText(note) ? note + "｜" + ruling.rulingReason() : ruling.rulingReason();

        try {
            jdbc.update("""
                    INSERT INTO crm_warehouse_claim_order
                      (tenant_id, project_id, claim_no, warehouse_id, customer_id, ref_order_no,
                       claim_type, declared_cost, fragile_refused_pack, evidence_status,
                       approved_payout, deduct_status, evidence_note, created_by)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    tenantId, projectId, claimNo, warehouseId, customerId, refOrderNo,
                    claimType, declared, fragileRefused ? 1 : 0, evStatus,
                    ruling.approvedPayout(), ruling.deductStatus(), finalNote, MktAuditService.currentOperator());
        } catch (DuplicateKeyException dup) {
            throw new BizException(409, "理赔工单号已存在：" + claimNo);
        }

        auditService.log("warehouse.claim.create", "warehouse", warehouseId,
                "STD-07 理赔单 " + claimNo + " 核定赔付 " + ruling.approvedPayout() + " 元(" + ruling.deductStatus() + ")");
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("claimNo", claimNo);
        res.put("approvedPayout", ruling.approvedPayout());
        res.put("deductStatus", ruling.deductStatus());
        res.put("rulingReason", ruling.rulingReason());
        return res;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listClaims(Long projectId, Long warehouseId) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        String sql = """
                SELECT c.*, w.name AS warehouseName, cu.name AS customerName
                  FROM crm_warehouse_claim_order c
                  LEFT JOIN crm_warehouse w ON w.id=c.warehouse_id
                  LEFT JOIN crm_customer cu ON cu.id=c.customer_id
                 WHERE c.tenant_id=? AND (? IS NULL OR c.warehouse_id=?)
                 ORDER BY c.id DESC LIMIT 100
                """;
        return jdbc.query(sql, (rs, n) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getLong("id"));
            m.put("claimNo", rs.getString("claim_no"));
            m.put("warehouseId", rs.getLong("warehouse_id"));
            m.put("warehouseName", rs.getString("warehouseName"));
            m.put("customerId", rs.getLong("customer_id"));
            m.put("customerName", rs.getString("customerName"));
            m.put("refOrderNo", rs.getString("ref_order_no"));
            m.put("claimType", rs.getString("claim_type"));
            m.put("declaredCost", rs.getBigDecimal("declared_cost"));
            m.put("fragileRefusedPack", rs.getInt("fragile_refused_pack") == 1);
            m.put("evidenceStatus", rs.getString("evidence_status"));
            m.put("approvedPayout", rs.getBigDecimal("approved_payout"));
            m.put("deductStatus", rs.getString("deduct_status"));
            m.put("settlementId", rs.getObject("settlement_id", Long.class));
            m.put("evidenceNote", rs.getString("evidence_note"));
            m.put("createdAt", String.valueOf(rs.getTimestamp("created_at")));
            return m;
        }, tenantId, warehouseId, warehouseId);
    }

    /** 供结算生成事务锁取该云仓所有待直扣理赔单 */
    public List<PendingClaimRow> lockPendingClaims(Long warehouseId) {
        if (warehouseId == null) return List.of();
        try {
            return jdbc.query("""
                    SELECT id, claim_no, approved_payout
                      FROM crm_warehouse_claim_order
                     WHERE warehouse_id=? AND deduct_status='PENDING_DEDUCT' AND approved_payout > 0
                     ORDER BY id ASC FOR UPDATE
                    """, (rs, n) -> new PendingClaimRow(
                    rs.getLong("id"), rs.getString("claim_no"), rs.getBigDecimal("approved_payout")), warehouseId);
        } catch (DataAccessException e) {
            return List.of();
        }
    }

    /** 结算单入库后原子回写理赔单直扣状态与关联 settlement_id */
    public void markClaimsDeducted(List<Long> deductedIds, List<Long> marginRequiredIds, Long settlementId) {
        try {
            for (Long id : deductedIds) {
                jdbc.update("""
                        UPDATE crm_warehouse_claim_order
                           SET deduct_status='DEDUCTED_IN_SETTLEMENT', settlement_id=?, updated_at=NOW()
                         WHERE id=? AND deduct_status='PENDING_DEDUCT'
                        """, settlementId, id);
            }
            for (Long id : marginRequiredIds) {
                jdbc.update("""
                        UPDATE crm_warehouse_claim_order
                           SET deduct_status='MARGIN_DEDUCT_REQUIRED', settlement_id=?, updated_at=NOW()
                         WHERE id=? AND deduct_status='PENDING_DEDUCT'
                        """, settlementId, id);
            }
        } catch (DataAccessException ignored) {}
    }
}
