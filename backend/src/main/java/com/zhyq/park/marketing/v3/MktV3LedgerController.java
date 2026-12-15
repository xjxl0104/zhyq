package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;

/**
 * 阶段 C：V3.1 全系统底层沉淀数据后台台账统一只读与运维操作控制器。
 * 覆盖 5 张核心业务底层表：
 * 1) crm_commission_v3_ledger（V3 双池分账与跨仓退款冲红明细）
 * 2) crm_settlement_dispute（8 日争议拆单子单台账）
 * 3) crm_wh_inquiry_showing（脱敏询价、带看核销码与 180 天防挖墙脚锁台账）
 * 4) crm_zhiren_outbox（知人发薪 Outbox 队列监控与重试）
 * 5) crm_internal_device_mutex_guard（内部直营设备/手机互斥红线库）
 */
@Tag(name = "全民营销V3.1-底层沉淀数据台账中心")
@RestController
@RequestMapping("/crm/marketing/v3/ledgers")
@RequiredArgsConstructor
public class MktV3LedgerController {

    private final JdbcTemplate jdbc;

    @Operation(summary = "V3 双池分账与冲红明细台账（crm_commission_v3_ledger）")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:query') or hasAuthority('crm:marketing:commission:query') or hasRole('admin')")
    @GetMapping("/commission")
    public Result<Map<String, Object>> commissionLedger(
            @RequestParam(required = false) String settleMonth,
            @RequestParam(required = false) String poolType,
            @RequestParam(required = false) String holdStatus,
            @RequestParam(required = false) String keyword) {
        StringBuilder sql = new StringBuilder("""
                SELECT l.id, l.biz_date AS bizDate, l.settle_month AS settleMonth,
                       l.contract_id AS contractId, c.contract_no AS contractNo,
                       l.warehouse_id AS warehouseId, w.name AS warehouseName,
                       l.payee_role AS payeeRole, l.payee_id AS payeeId, p.name AS payeeName,
                       l.pool_type AS poolType, l.amount, l.hold_status AS holdStatus,
                       l.reversal_of_id AS reversalOfId, l.calc_trace_json AS calcTraceJson,
                       l.created_at AS createdAt
                  FROM crm_commission_v3_ledger l
                  LEFT JOIN crm_service_contract c ON c.id = l.contract_id
                  LEFT JOIN crm_warehouse w ON w.id = l.warehouse_id
                  LEFT JOIN crm_promoter p ON p.id = l.payee_id
                 WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(settleMonth)) {
            sql.append(" AND l.settle_month = ?");
            args.add(settleMonth.trim());
        }
        if (StringUtils.hasText(poolType)) {
            sql.append(" AND l.pool_type = ?");
            args.add(poolType.trim());
        }
        if (StringUtils.hasText(holdStatus)) {
            sql.append(" AND l.hold_status = ?");
            args.add(holdStatus.trim());
        }
        if (StringUtils.hasText(keyword)) {
            String like = "%" + keyword.trim() + "%";
            sql.append(" AND (c.contract_no LIKE ? OR w.name LIKE ? OR p.name LIKE ? OR CAST(l.payee_id AS CHAR) LIKE ?)");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY l.id DESC LIMIT 200");
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());

        BigDecimal pool1Total = BigDecimal.ZERO;
        BigDecimal pool2Total = BigDecimal.ZERO;
        BigDecimal releasedTotal = BigDecimal.ZERO;
        BigDecimal holdTotal = BigDecimal.ZERO;
        BigDecimal reversalTotal = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            BigDecimal amt = toDecimal(r.get("amount"));
            String pt = String.valueOf(r.getOrDefault("poolType", ""));
            String hs = String.valueOf(r.getOrDefault("holdStatus", ""));
            if (amt.signum() < 0) reversalTotal = reversalTotal.add(amt);
            if (pt.contains("POOL1")) pool1Total = pool1Total.add(amt);
            else if (pt.contains("POOL2")) pool2Total = pool2Total.add(amt);
            if ("RELEASED".equalsIgnoreCase(hs) || "PAID".equalsIgnoreCase(hs)) releasedTotal = releasedTotal.add(amt);
            else if (hs.toUpperCase().contains("HOLD")) holdTotal = holdTotal.add(amt);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", rows);
        out.put("summary", Map.of(
                "count", rows.size(),
                "pool1Total", pool1Total,
                "pool2Total", pool2Total,
                "releasedTotal", releasedTotal,
                "holdTotal", holdTotal,
                "reversalTotal", reversalTotal
        ));
        return Result.ok(out);
    }

    @Operation(summary = "8 日争议拆单子单台账（crm_settlement_dispute）")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:query') or hasAuthority('crm:marketing:commission:query') or hasRole('admin')")
    @GetMapping("/disputes")
    public Result<List<Map<String, Object>>> disputes(
            @RequestParam(required = false) String settleMonth,
            @RequestParam(required = false) String disputeStatus) {
        StringBuilder sql = new StringBuilder("""
                SELECT d.id, d.settle_month AS settleMonth,
                       d.warehouse_id AS warehouseId, w.name AS warehouseName,
                       d.contract_id AS contractId, c.contract_no AS contractNo,
                       d.disputed_orders AS disputedOrders, d.disputed_amount AS disputedAmount,
                       d.dispute_reason AS disputeReason, d.dispute_status AS disputeStatus,
                       d.created_at AS createdAt
                  FROM crm_settlement_dispute d
                  LEFT JOIN crm_warehouse w ON w.id = d.warehouse_id
                  LEFT JOIN crm_service_contract c ON c.id = d.contract_id
                 WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(settleMonth)) {
            sql.append(" AND d.settle_month = ?");
            args.add(settleMonth.trim());
        }
        if (StringUtils.hasText(disputeStatus)) {
            sql.append(" AND d.dispute_status = ?");
            args.add(disputeStatus.trim());
        }
        sql.append(" ORDER BY d.id DESC LIMIT 200");
        return Result.ok(jdbc.queryForList(sql.toString(), args.toArray()));
    }

    @Operation(summary = "核清 8 日争议拆单子单并标记转次月多退少补")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:pay') or hasRole('admin')")
    @PostMapping("/disputes/{id}/resolve")
    public Result<Void> resolveDispute(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        String note = body == null || body.get("note") == null ? "运营核清转次月多退少补" : String.valueOf(body.get("note")).trim();
        int updated = jdbc.update(
                "UPDATE crm_settlement_dispute SET dispute_status = 'RESOLVED', dispute_reason = CONCAT(COALESCE(dispute_reason, ''), ' | ', ?) WHERE id = ?",
                note, id);
        if (updated == 0) throw new BizException(404, "争议单不存在: " + id);
        return Result.ok();
    }

    @Operation(summary = "脱敏询价、带看核销码与 180 天防挖墙脚锁台账（crm_wh_inquiry_showing）")
    @PreAuthorize("hasAuthority('crm:marketing:customer:query') or hasAuthority('crm:marketing:warehouse:query') or hasRole('admin')")
    @GetMapping("/showings")
    public Result<List<Map<String, Object>>> showings(
            @RequestParam(required = false) String poachStatus,
            @RequestParam(required = false) String keyword) {
        StringBuilder sql = new StringBuilder("""
                SELECT s.id, s.inquiry_no AS inquiryNo, s.customer_id AS customerId, cu.name AS customerName,
                       s.credit_code AS creditCode, s.warehouse_id AS warehouseId, w.name AS warehouseName,
                       s.promoter_id AS promoterId, pr.name AS promoterName,
                       s.internal_owner_id AS internalOwnerId, s.quoted_price AS quotedPrice,
                       s.p0_replied_at AS p0RepliedAt, s.showing_code AS showingCode,
                       s.p0_scanned_at AS p0ScannedAt, s.p0_real_confirmed AS p0RealConfirmed,
                       s.protect_until AS protectUntil, s.unmasked_after_sign AS unmaskedAfterSign,
                       s.poach_status AS poachStatus, s.forfeited_deposit AS forfeitedDeposit,
                       s.promoter_comp_amount AS promoterCompAmount, s.platform_risk_amount AS platformRiskAmount,
                       s.created_at AS createdAt
                  FROM crm_wh_inquiry_showing s
                  LEFT JOIN crm_customer cu ON cu.id = s.customer_id
                  LEFT JOIN crm_warehouse w ON w.id = s.warehouse_id
                  LEFT JOIN crm_promoter pr ON pr.id = s.promoter_id
                 WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(poachStatus)) {
            sql.append(" AND s.poach_status = ?");
            args.add(poachStatus.trim());
        }
        if (StringUtils.hasText(keyword)) {
            String like = "%" + keyword.trim() + "%";
            sql.append(" AND (s.inquiry_no LIKE ? OR s.showing_code LIKE ? OR cu.name LIKE ? OR w.name LIKE ? OR s.credit_code LIKE ?)");
            for (int i = 0; i < 5; i++) args.add(like);
        }
        sql.append(" ORDER BY s.id DESC LIMIT 200");
        return Result.ok(jdbc.queryForList(sql.toString(), args.toArray()));
    }

    @Operation(summary = "知人发薪 Outbox 队列监控台账（crm_zhiren_outbox）")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:query') or hasAuthority('crm:marketing:promoter:query') or hasRole('admin')")
    @GetMapping("/zhiren-outbox")
    public Result<List<Map<String, Object>>> zhirenOutbox(
            @RequestParam(required = false) String syncStatus,
            @RequestParam(required = false) String billType) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, message_id AS messageId, bill_type AS billType, endpoint,
                       payload_json AS payloadJson, retry_count AS retryCount,
                       sync_status AS syncStatus, last_error AS lastError,
                       created_at AS createdAt, updated_at AS updatedAt
                  FROM crm_zhiren_outbox
                 WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(syncStatus)) {
            sql.append(" AND sync_status = ?");
            args.add(syncStatus.trim());
        }
        if (StringUtils.hasText(billType)) {
            sql.append(" AND bill_type = ?");
            args.add(billType.trim());
        }
        sql.append(" ORDER BY id DESC LIMIT 200");
        return Result.ok(jdbc.queryForList(sql.toString(), args.toArray()));
    }

    @Operation(summary = "重置失败的知人 Outbox 消息为待重推状态")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:pay') or hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @PostMapping("/zhiren-outbox/{id}/retry")
    public Result<Void> retryZhirenOutbox(@PathVariable Long id) {
        int updated = jdbc.update(
                "UPDATE crm_zhiren_outbox SET sync_status = 'PENDING', retry_count = COALESCE(retry_count, 0) + 1, last_error = NULL, updated_at = NOW() WHERE id = ?",
                id);
        if (updated == 0) throw new BizException(404, "Outbox 记录不存在: " + id);
        return Result.ok();
    }

    @Operation(summary = "内部直营设备/手机互斥红线库（crm_internal_device_mutex_guard）")
    @PreAuthorize("hasAuthority('crm:marketing:setting:query') or hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @GetMapping("/mutex-guards")
    public Result<List<Map<String, Object>>> mutexGuards(
            @RequestParam(required = false) Boolean activeOnly,
            @RequestParam(required = false) String keyword) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, sys_user_id AS sysUserId, phone_hash AS phoneHash,
                       id_card_hash AS idCardHash, device_fingerprint AS deviceFingerprint,
                       resigned_cooldown_until AS resignedCooldownUntil,
                       active_guard AS activeGuard, updated_at AS updatedAt
                  FROM crm_internal_device_mutex_guard
                 WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (Boolean.TRUE.equals(activeOnly)) {
            sql.append(" AND active_guard = 1");
        }
        if (StringUtils.hasText(keyword)) {
            String like = "%" + keyword.trim() + "%";
            sql.append(" AND (CAST(sys_user_id AS CHAR) LIKE ? OR phone_hash LIKE ? OR device_fingerprint LIKE ?)");
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY id DESC LIMIT 200");
        return Result.ok(jdbc.queryForList(sql.toString(), args.toArray()));
    }

    private static BigDecimal toDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        try { return v == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(v)); }
        catch (Exception e) { return BigDecimal.ZERO; }
    }
}
