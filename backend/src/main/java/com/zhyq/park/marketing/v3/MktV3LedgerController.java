package com.zhyq.park.marketing.v3;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.YearMonth;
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

    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.core.env.Environment environment;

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
            if ("CUSTOMER_PAID".equalsIgnoreCase(hs) || "PAID_OUT".equalsIgnoreCase(hs)) releasedTotal = releasedTotal.add(amt);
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

    @Operation(summary = "PC后台签发脱敏询价与电子带看核销码（SC2-...）")
    @PreAuthorize("hasAuthority('crm:marketing:customer:edit') or hasRole('admin')")
    @PostMapping("/showings/issue")
    public Result<Map<String, Object>> issueShowingCode(@RequestBody Map<String, Object> body) {
        Long customerId = body.get("customerId") == null ? null : Long.valueOf(String.valueOf(body.get("customerId")));
        Long warehouseId = body.get("warehouseId") == null ? null : Long.valueOf(String.valueOf(body.get("warehouseId")));
        Long promoterId = body.get("promoterId") == null || String.valueOf(body.get("promoterId")).isBlank()
                ? null : Long.valueOf(String.valueOf(body.get("promoterId")));
        if (customerId == null || warehouseId == null) {
            throw new BizException(400, "签发带看核销码必须选择客户和目标云仓");
        }
        List<Map<String, Object>> custRows = jdbc.queryForList(
                "SELECT id, tenant_id, name, credit_code, referrer_id, fulfillment_requirements FROM crm_customer WHERE id = ? AND deleted = 0",
                customerId);
        if (custRows.isEmpty()) throw new BizException(404, "客户不存在: " + customerId);
        Map<String, Object> cust = custRows.get(0);
        List<Map<String, Object>> whRows = jdbc.queryForList(
                "SELECT id, name, join_status FROM crm_warehouse WHERE id = ? AND deleted = 0", warehouseId);
        if (whRows.isEmpty()) throw new BizException(404, "云仓不存在: " + warehouseId);
        long resolvedPromoterId = promoterId != null ? promoterId
                : (cust.get("referrer_id") == null ? 0L : ((Number) cust.get("referrer_id")).longValue());
        long tenantId = cust.get("tenant_id") == null ? 1L : ((Number) cust.get("tenant_id")).longValue();
        String creditCode = cust.get("credit_code") == null ? null : String.valueOf(cust.get("credit_code"));
        String inquiryNo = "INQ-" + java.util.UUID.randomUUID().toString().replace("-", "");
        String showingCode = "SC2-" + java.util.UUID.randomUUID();
        Map<String, Object> maskedMap = new LinkedHashMap<>();
        maskedMap.put("source", "pc_admin");
        maskedMap.put("masked", true);
        Map<String, Object> safeReq = com.zhyq.park.marketing.service.MktCustomerAssignmentService.maskedRequirements(
                cust.get("fulfillment_requirements") == null ? null : String.valueOf(cust.get("fulfillment_requirements")));
        if (safeReq != null) {
            if (safeReq.get("productCategories") instanceof List<?> cats && !cats.isEmpty()) {
                maskedMap.put("category", String.join("、", cats.stream().map(String::valueOf).toList()));
            }
            if (safeReq.get("dailyOrders") != null) maskedMap.put("estDailyOrders", String.valueOf(safeReq.get("dailyOrders")));
            if (safeReq.get("skuCount") != null) maskedMap.put("skuCount", String.valueOf(safeReq.get("skuCount")));
        }
        String maskedPayloadJson = com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService.toJson(maskedMap);
        jdbc.update("""
                INSERT INTO crm_wh_inquiry_showing
                  (tenant_id, inquiry_no, customer_id, credit_code, warehouse_id, promoter_id,
                   masked_payload, showing_code, p0_real_confirmed, unmasked_after_sign, poach_status,
                   forfeited_deposit, promoter_comp_amount, platform_risk_amount, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 'NORMAL', 0, 0, 0, NOW())
                """, tenantId, inquiryNo, customerId, creditCode, warehouseId, resolvedPromoterId, maskedPayloadJson, showingCode);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inquiryNo", inquiryNo);
        out.put("showingCode", showingCode);
        out.put("customerId", customerId);
        out.put("customerName", cust.get("name"));
        out.put("warehouseId", warehouseId);
        out.put("warehouseName", whRows.get(0).get("name"));
        out.put("promoterId", resolvedPromoterId);
        return Result.ok(out);
    }

    @Operation(summary = "PC后台登记驻仓P0现场扫码核销确认（锁死180天保护期并置p0_real_confirmed=1）")
    @PreAuthorize("hasAuthority('crm:marketing:customer:edit') or hasAuthority('crm:marketing:warehouse:audit') or hasRole('admin')")
    @PostMapping("/showings/{id}/confirm-scan")
    public Result<Map<String, Object>> confirmShowingScan(@PathVariable Long id) {
        int updated = jdbc.update("""
                UPDATE crm_wh_inquiry_showing
                   SET p0_real_confirmed = 1,
                       p0_scanned_at = COALESCE(p0_scanned_at, NOW()),
                       protect_until = COALESCE(protect_until, DATE_ADD(NOW(), INTERVAL 180 DAY))
                 WHERE id = ? AND poach_status = 'NORMAL'
                """, id);
        if (updated == 0) throw new BizException(404, "带看记录不存在或状态不可核销: " + id);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT id, showing_code AS showingCode, p0_real_confirmed AS p0RealConfirmed, p0_scanned_at AS p0ScannedAt, protect_until AS protectUntil FROM crm_wh_inquiry_showing WHERE id = ?",
                id);
        return Result.ok(row);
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
                "UPDATE crm_zhiren_outbox SET sync_status = 'QUEUED_RETRY', retry_count = COALESCE(retry_count, 0) + 1, last_error = NULL, updated_at = NOW() WHERE id = ?",
                id);
        if (updated == 0) throw new BizException(404, "Outbox 记录不存在: " + id);
        return Result.ok();
    }

    @Operation(summary = "导出 16 日直营员工双池提成发薪明细 CSV（UTF-8 BOM，对应知人 commission-bill）")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:pay') or hasAuthority('crm:marketing:settlement:query') or hasRole('admin')")
    @GetMapping("/direct-payroll/export")
    public void exportDirectPayrollCsv(@RequestParam String settleMonth, HttpServletResponse response) throws IOException {
        String month;
        try {
            month = YearMonth.parse(settleMonth == null ? "" : settleMonth.trim()).toString();
        } catch (Exception ex) {
            throw new BizException(400, "结算月格式须为 YYYY-MM");
        }
        List<Map<String, Object>> outboxRows = jdbc.queryForList("""
                SELECT id, message_id AS messageId, payload_json AS payloadJson,
                       sync_status AS syncStatus, created_at AS createdAt
                  FROM crm_zhiren_outbox
                 WHERE bill_type = 'commission-bill'
                   AND message_id LIKE ?
                 ORDER BY id ASC
                """, "ZHIREN-COMM-%" + month + "-%");

        List<Map<String, Object>> matched = new ArrayList<>();
        Set<Long> promoterIds = new LinkedHashSet<>();
        for (Map<String, Object> row : outboxRows) {
            String json = row.get("payloadJson") == null ? "" : String.valueOf(row.get("payloadJson"));
            try {
                JsonNode node = JSON.readTree(json);
                if (!month.equals(node.path("settleMonth").asText(""))) continue;
                long pid = node.path("promoterId").asLong(0L);
                if (pid > 0) promoterIds.add(pid);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("messageId", row.get("messageId"));
                item.put("promoterId", pid);
                item.put("zhirenEmpNo", node.path("zhirenEmpNo").asText(""));
                item.put("commissionAmount", node.path("commissionAmount").asText("0.00"));
                item.put("floorTopupOffset", node.path("floorTopupOffset").asText("0.00"));
                item.put("taxType", node.path("taxType").asText("PAYROLL_SALARY"));
                item.put("syncStatus", row.get("syncStatus"));
                item.put("createdAt", row.get("createdAt"));
                matched.add(item);
            } catch (Exception ignored) {
                // 跳过无法解析的异常报文行
            }
        }

        Map<Long, Map<String, Object>> staffInfo = new HashMap<>();
        if (!promoterIds.isEmpty()) {
            String ph = String.join(",", Collections.nCopies(promoterIds.size(), "?"));
            List<Map<String, Object>> infoRows = jdbc.queryForList(
                    "SELECT p.id, p.name, t.zhiren_emp_no AS zhirenEmpNo, t.staff_track AS staffTrack, t.direct_grade AS directGrade "
                            + "FROM crm_promoter p LEFT JOIN crm_promoter_track_ext t ON t.promoter_id = p.id "
                            + "WHERE p.id IN (" + ph + ")",
                    promoterIds.toArray());
            for (Map<String, Object> info : infoRows) {
                Object idVal = info.get("id");
                if (idVal instanceof Number n) staffInfo.put(n.longValue(), info);
            }
        }

        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("结算月,消息流水号,员工ID,知人工号,员工姓名,直营轨道,直营职级,应发双池提成(元),最低工资托底抵扣(元),计税口径,同步状态,创建时间\r\n");
        for (Map<String, Object> item : matched) {
            long pid = ((Number) item.get("promoterId")).longValue();
            Map<String, Object> info = staffInfo.getOrDefault(pid, Map.of());
            String empNo = String.valueOf(item.getOrDefault("zhirenEmpNo", ""));
            if (!StringUtils.hasText(empNo) && info.get("zhirenEmpNo") != null) {
                empNo = String.valueOf(info.get("zhirenEmpNo"));
            }
            csv.append(csvCell(month)).append(',')
                    .append(csvCell(item.get("messageId"))).append(',')
                    .append(pid).append(',')
                    .append(csvCell(empNo)).append(',')
                    .append(csvCell(info.get("name"))).append(',')
                    .append(csvCell(info.get("staffTrack"))).append(',')
                    .append(csvCell(info.get("directGrade"))).append(',')
                    .append(csvCell(item.get("commissionAmount"))).append(',')
                    .append(csvCell(item.get("floorTopupOffset"))).append(',')
                    .append(csvCell(item.get("taxType"))).append(',')
                    .append(csvCell(item.get("syncStatus"))).append(',')
                    .append(csvCell(item.get("createdAt"))).append("\r\n");
        }
        response.setContentType("text/csv; charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=direct-commission-payroll-" + month + ".csv");
        response.getWriter().write(csv.toString());
    }

    private static String csvCell(Object value) {
        String text = value == null ? "" : String.valueOf(value);
        return text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0
                ? "\"" + text.replace("\"", "\"\"") + "\"" : text;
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

    @Operation(summary = "阶段 D：V3.1 全部灰度开关实时生效状态与环境就绪自检")
    @PreAuthorize("hasAuthority('crm:marketing:setting:query') or hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @GetMapping("/feature-flags")
    public Result<Map<String, Object>> featureFlags() {
        List<Map<String, Object>> flags = new ArrayList<>();
        flags.add(flagItem("批次1·动作与过程", "zhyq.marketing.v31.action-guard-enabled", "ZHYQ_MARKETING_V31_ACTION_GUARD_ENABLED",
                "动作计件硬证据与防刷校验", "直营管理 → 动作计件",
                "开启后强制校验证据（S1录音≥90s/S2十项画像+双截图/S3距客户≤500m+水印照）、90天零元重复、按人15%抽查与单次托底"));
        flags.add(flagItem("批次1·动作与过程", "zhyq.marketing.v31.showing-enabled", "ZHYQ_MARKETING_V31_SHOWING_ENABLED",
                "脱敏询价与电子带看核销", "客户 → 询价带看与180天锁",
                "开启后启用脱敏询价单、SHOWING_CODE、驻仓P0现场扫码确认与180天防私接锁"));
        flags.add(flagItem("批次1·动作与过程", "zhyq.marketing.v31.dispatch-gate-enabled", "ZHYQ_MARKETING_V31_DISPATCH_GATE_ENABLED",
                "云仓派单四关与S/A级准入闸", "客户 → 分派云仓",
                "开启后分派云仓强制校验ERP四关已过、非B/C级未冻结、实缴保证金>0"));
        flags.add(flagItem("批次1·动作与过程", "zhyq.marketing.v31.expansion-enabled", "ZHYQ_MARKETING_V31_EXPANSION_ENABLED",
                "主合同全国多仓扩容分仓", "合同 → 服务合同",
                "开启后允许一份园区主合同免重签直接新增全国多地分仓协议"));

        flags.add(flagItem("批次2·云仓治理", "zhyq.marketing.v31.warehouse-score-eval-enabled", "ZHYQ_MARKETING_V31_WAREHOUSE_SCORE_EVAL_ENABLED",
                "云仓月度服务分评定(3‰口径)", "云仓 → 云仓服务分评定",
                "开启后启用每月2日初评、8日终评与五项评定依据录入"));
        flags.add(flagItem("批次2·云仓治理", "zhyq.marketing.v31.grade-action-enabled", "ZHYQ_MARKETING_V31_GRADE_ACTION_ENABLED",
                "云仓B级整改与C级换仓联动", "云仓 → 服务分评定Tab②",
                "开启后B级自动下发15天整改单并停派新客，C级自动生成换仓计划"));
        flags.add(flagItem("批次2·云仓治理", "zhyq.marketing.v31.relocation-cutover-enabled", "ZHYQ_MARKETING_V31_RELOCATION_CUTOVER_ENABLED",
                "换仓工单到期自动切换分仓", "云仓 → 换仓调度",
                "开启后换仓工单到期时允许办理合同分仓平滑切换（主合同不重签）"));
        flags.add(flagItem("批次2·云仓治理", "zhyq.marketing.v31.poach-penalty-enabled", "ZHYQ_MARKETING_V31_POACH_PENALTY_ENABLED",
                "私接挖墙脚保证金罚没裁决", "云仓 / 调度总控",
                "开启后查实私接按库内实缴保证金真实罚没并赔付受损伙伴"));
        flags.add(flagItem("批次2·云仓治理", "zhyq.marketing.v31.erp-offline-alert-enabled", "ZHYQ_MARKETING_V31_ERP_OFFLINE_ALERT_ENABLED",
                "云仓ERP超6小时断连告警", "云仓 → ERP对接",
                "开启后定时巡检ERP心跳，超6小时断连自动记入月度扣分依据"));

        flags.add(flagItem("批次3·账务与发放", "zhyq.marketing.v31.finance-cutover-enabled", "ZHYQ_MARKETING_V31_FINANCE_CUTOVER_ENABLED",
                "V3.1月度财务总日历切账", "结算 → V3双池与争议台账",
                "开启后全面启用3日出账、8日争议拆单、15日按仓按日实收穿透解冻"));
        flags.add(flagItem("批次3·账务与发放", "zhyq.marketing.v31.external-payout-enabled", "ZHYQ_MARKETING_V31_EXTERNAL_PAYOUT_ENABLED",
                "外部6%专票与劳务个税集中发放", "结算 → 外部发放与履约款",
                "开启后启用外部收款主体登记、6%专票三大品目校验与个人三档劳务个税预扣"));
        flags.add(flagItem("批次3·账务与发放", "zhyq.marketing.v31.warehouse-payment-enabled", "ZHYQ_MARKETING_V31_WAREHOUSE_PAYMENT_ENABLED",
                "云仓物流专票与差额履约款付款", "结算 → 外部发放与履约款",
                "开启后启用云仓物流专票收验与扣背靠背理赔后付差额履约款"));
        flags.add(flagItem("批次3·账务与发放", "zhyq.marketing.v31.self-warehouse-guard-enabled", "ZHYQ_MARKETING_V31_SELF_WAREHOUSE_GUARD_ENABLED",
                "云仓自拓自接外部佣金置零", "云仓 → 自拓自接登记",
                "开启后标记为自拓自接的分仓在日结时自动将外部推广池置为0（按需启用）"));

        flags.add(flagItem("批次4·严控合规", "zhyq.marketing.v31.require-referral-credit-code", "ZHYQ_MARKETING_V31_REQUIRE_REFERRAL_CREDIT_CODE",
                "报备客户强制校验统一信用代码", "客户 → 外部/直营客户管理",
                "开启后报备新客户须填18位统一信用代码用于全平台防撞"));
        flags.add(flagItem("批次4·严控合规", "zhyq.marketing.v31.require-paid-contract-deposit", "ZHYQ_MARKETING_V31_REQUIRE_PAID_CONTRACT_DEPOSIT",
                "合同生效前强制校验保证金实缴", "合同 → 服务合同",
                "开启后合同须收到实缴保证金后方可正式生效与计佣"));

        String cutoverDate = environment == null ? "2000-01-01"
                : environment.getProperty("zhyq.marketing.v31.ledger-cutover-date", "2000-01-01");
        long enabledCount = flags.stream().filter(f -> Boolean.TRUE.equals(f.get("enabled"))).count();

        Map<String, Object> readiness = new LinkedHashMap<>();
        readiness.put("directStaffCount", safeCount("SELECT COUNT(*) FROM crm_promoter_track_ext WHERE staff_track IN ('INT_D','INT_M') AND employment_status='ACTIVE'"));
        readiness.put("externalPartnerCount", safeCount("SELECT COUNT(*) FROM crm_promoter WHERE deleted=0 AND status=1 AND position_code IN ('P1','P2','P3','P4')"));
        readiness.put("onlineWarehouseCount", safeCount("SELECT COUNT(*) FROM crm_warehouse WHERE deleted=0 AND status=1"));
        readiness.put("actionRuleCount", safeCount("SELECT COUNT(*) FROM crm_action_piece_rule WHERE enabled=1"));
        readiness.put("ledgerCutoverDate", cutoverDate);
        readiness.put("enabledFlagCount", enabledCount);
        readiness.put("totalFlagCount", flags.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("flags", flags);
        out.put("readiness", readiness);
        return Result.ok(out);
    }

    private Map<String, Object> flagItem(String batch, String key, String envName, String name, String module, String desc) {
        boolean enabled = environment != null && Boolean.parseBoolean(environment.getProperty(key, "false"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("batch", batch);
        m.put("key", key);
        m.put("envName", envName);
        m.put("name", name);
        m.put("module", module);
        m.put("desc", desc);
        m.put("enabled", enabled);
        return m;
    }

    private long safeCount(String sql) {
        try {
            Long v = jdbc.queryForObject(sql, Long.class);
            return v == null ? 0L : v;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static BigDecimal toDecimal(Object v) {
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        try { return v == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(v)); }
        catch (Exception e) { return BigDecimal.ZERO; }
    }
}
