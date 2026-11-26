package com.zhyq.park.marketing.finance;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.quote.QuoteProjectAccess;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.service.MktNoticeService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * STD-10 货主预付 7 天电子水池监控、最低 2.00 元/单预充校验与余额负数自动停单锁服务：
 * 1. 严格遵守 CLAUDE.md 硬约束：业务幂等键(tx_no)唯一 + SQL 原子累加/扣减（严禁先查后改）；
 * 2. 出库扣减后一旦 balance < 0，同一条原子 SQL 立即置位 dispatch_locked=1 并向云仓推送停单指令；
 * 3. 货主实收充值到账使 balance >= 0 后，同一条原子 SQL 自动解除停单锁(dispatch_locked=0)。
 */
@Service
@RequiredArgsConstructor
public class MktPrepayPoolService {

    public static final BigDecimal MIN_PREPAY_UNIT_FLOOR = new BigDecimal("2.00");

    private final JdbcTemplate jdbc;
    private final MktNoticeService noticeService;
    private final MktAuditService auditService;

    /** 计算 STD-10 标准 7 天预存要求总额：max(2.00, estUnitCost) * estDailyOrders * minPrepayDays */
    public static BigDecimal requiredSevenDayDeposit(int estDailyOrders, BigDecimal estUnitCost, int days) {
        BigDecimal unit = estUnitCost == null ? MIN_PREPAY_UNIT_FLOOR : estUnitCost.max(MIN_PREPAY_UNIT_FLOOR);
        return unit.multiply(BigDecimal.valueOf(Math.max(1, estDailyOrders)))
                .multiply(BigDecimal.valueOf(Math.max(1, days)))
                .setScale(2, RoundingMode.HALF_UP);
    }

    public static String classifyWaterLevel(BigDecimal balance, int estDailyOrders, BigDecimal estUnitCost, int warnDays) {
        if (balance == null || balance.signum() < 0) return "LOCKED_NEGATIVE";
        BigDecimal dailyBurn = (estUnitCost == null ? MIN_PREPAY_UNIT_FLOOR : estUnitCost.max(MIN_PREPAY_UNIT_FLOOR))
                .multiply(BigDecimal.valueOf(Math.max(1, estDailyOrders)));
        BigDecimal warnThreshold = dailyBurn.multiply(BigDecimal.valueOf(Math.max(1, warnDays)));
        return balance.compareTo(warnThreshold) < 0 ? "WARN_LOW" : "SAFE";
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listProjectAccounts(Long projectId, String waterStatus) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT c.id AS customerId, c.name AS customerName, c.assigned_warehouse_id AS warehouseId,
                       w.name AS warehouseName,
                       COALESCE(p.balance, 0.00) AS balance,
                       COALESCE(p.est_daily_orders, 100) AS estDailyOrders,
                       COALESCE(p.est_unit_cost, 3.5000) AS estUnitCost,
                       COALESCE(p.min_prepay_days, 7) AS minPrepayDays,
                       COALESCE(p.warn_days, 3) AS warnDays,
                       COALESCE(p.dispatch_locked, 0) AS dispatchLocked,
                       p.lock_reason AS lockReason,
                       p.locked_at AS lockedAt,
                       p.customer_id IS NOT NULL AS initialized
                  FROM crm_customer c
                  LEFT JOIN crm_customer_prepay_account p ON p.customer_id=c.id AND p.tenant_id=c.tenant_id
                  LEFT JOIN crm_warehouse w ON w.id=COALESCE(p.warehouse_id, c.assigned_warehouse_id)
                 WHERE c.tenant_id=? AND c.project_id=? AND c.deleted=0
                   AND (c.biz_line IS NULL OR c.biz_line=2)
                 ORDER BY COALESCE(p.dispatch_locked, 0) DESC, COALESCE(p.balance, 0) ASC, c.id DESC
                 LIMIT 200
                """, (rs, n) -> {
            BigDecimal bal = rs.getBigDecimal("balance");
            int daily = rs.getInt("estDailyOrders");
            BigDecimal unit = rs.getBigDecimal("estUnitCost");
            int minDays = rs.getInt("minPrepayDays");
            int warnDays = rs.getInt("warnDays");
            BigDecimal req7d = requiredSevenDayDeposit(daily, unit, minDays);
            BigDecimal dailyBurn = unit.max(MIN_PREPAY_UNIT_FLOOR).multiply(BigDecimal.valueOf(Math.max(1, daily)));
            BigDecimal coverDays = dailyBurn.signum() > 0 ? bal.divide(dailyBurn, 1, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            String level = rs.getInt("dispatchLocked") == 1 || bal.signum() < 0
                    ? "LOCKED_NEGATIVE" : classifyWaterLevel(bal, daily, unit, warnDays);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("customerId", rs.getLong("customerId"));
            m.put("customerName", rs.getString("customerName"));
            m.put("warehouseId", rs.getObject("warehouseId", Long.class));
            m.put("warehouseName", rs.getString("warehouseName"));
            m.put("initialized", rs.getBoolean("initialized"));
            m.put("balance", bal);
            m.put("estDailyOrders", daily);
            m.put("estUnitCost", unit);
            m.put("required7DayDeposit", req7d);
            m.put("estimatedCoverDays", coverDays);
            m.put("dispatchLocked", rs.getInt("dispatchLocked") == 1);
            m.put("waterLevel", level);
            m.put("lockReason", rs.getString("lockReason"));
            m.put("lockedAt", rs.getTimestamp("lockedAt") == null ? null : rs.getTimestamp("lockedAt").toString());
            return m;
        }, tenantId, projectId);

        if (StringUtils.hasText(waterStatus) && !"ALL".equalsIgnoreCase(waterStatus)) {
            return rows.stream().filter(r -> waterStatus.equalsIgnoreCase(String.valueOf(r.get("waterLevel")))).toList();
        }
        return rows;
    }

    /** 幂等充值入池：校验 txNo 唯一 + SQL 原子累加余额，若余额回正(>=0)自动解除停单锁 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> topup(long customerId, Long projectId, String txNo, BigDecimal amount,
                                     Integer estDailyOrders, BigDecimal estUnitCost, String remark) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        if (!StringUtils.hasText(txNo) || txNo.trim().length() > 64) throw new BizException(400, "充值流水号 txNo 必填且不超过64字");
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2)
            throw new BizException(400, "充值金额须为正数且最多两位小数");

        String cleanTx = txNo.trim();
        var existingTx = jdbc.queryForList(
                "SELECT balance_after FROM crm_customer_prepay_ledger WHERE tx_no=? AND customer_id=?", cleanTx, customerId);
        if (!existingTx.isEmpty()) {
            return getAccountDetail(customerId, projectId);
        }

        ensureAccountInitialized(customerId, tenantId, projectId, estDailyOrders, estUnitCost);

        // SQL 原子累加余额 + 条件自动解封停单锁（balance + amount >= 0 时自动置 dispatch_locked = 0）
        jdbc.update("""
                UPDATE crm_customer_prepay_account
                   SET balance = balance + ?,
                       est_daily_orders = COALESCE(?, est_daily_orders),
                       est_unit_cost = COALESCE(?, est_unit_cost),
                       dispatch_locked = CASE WHEN balance + ? >= 0 THEN 0 ELSE dispatch_locked END,
                       lock_reason = CASE WHEN balance + ? >= 0 THEN NULL ELSE lock_reason END,
                       updated_at = NOW()
                 WHERE customer_id=? AND tenant_id=?
                """, amount, estDailyOrders, estUnitCost, amount, amount, customerId, tenantId);

        BigDecimal after = jdbc.queryForObject(
                "SELECT balance FROM crm_customer_prepay_account WHERE customer_id=? AND tenant_id=?",
                BigDecimal.class, customerId, tenantId);
        try {
            jdbc.update("""
                    INSERT INTO crm_customer_prepay_ledger(customer_id,tenant_id,project_id,tx_no,tx_type,amount,balance_after,remark,operator)
                    VALUES (?,?,?,?,'TOPUP',?,?,?,?)
                    """, customerId, tenantId, projectId, cleanTx, amount, after, remark, MktAuditService.currentOperator());
        } catch (DuplicateKeyException dup) {
            throw new BizException(409, "该充值流水号已被使用：" + cleanTx);
        }
        auditService.log("prepay.topup", "customer", customerId, "预付水池充值 " + amount + " 元，流水号 " + cleanTx);
        return getAccountDetail(customerId, projectId);
    }

    /**
     * ERP 出库事件实时原子扣减（若该客户已开通预付水池）：
     * 一旦扣减后 balance < 0，原子置位 dispatch_locked=1 并向云仓推送停单通知。
     */
    @Transactional
    public boolean deductOnOutboundIfTracked(Long customerId, Long warehouseId, Long projectId, String orderNo, int packages) {
        if (customerId == null || orderNo == null) return false;
        try {
            var rows = jdbc.queryForList("""
                    SELECT tenant_id, est_unit_cost, dispatch_locked
                      FROM crm_customer_prepay_account WHERE customer_id=? FOR UPDATE
                    """, customerId);
            if (rows.isEmpty()) return false; // 未纳入预付水池的老客户或特批月结客户不扣预付池
            long tenantId = ((Number) rows.get(0).get("tenant_id")).longValue();
            BigDecimal unitCost = (BigDecimal) rows.get(0).get("est_unit_cost");
            boolean alreadyLocked = ((Number) rows.get(0).get("dispatch_locked")).intValue() == 1;
            String txNo = "OUT:" + warehouseId + ":" + orderNo;
            Integer dup = jdbc.queryForObject("SELECT COUNT(1) FROM crm_customer_prepay_ledger WHERE tx_no=?", Integer.class, txNo);
            if (dup != null && dup > 0) return alreadyLocked;

            BigDecimal deduct = unitCost.max(MIN_PREPAY_UNIT_FLOOR)
                    .multiply(BigDecimal.valueOf(Math.max(1, packages))).setScale(2, RoundingMode.HALF_UP);
            jdbc.update("""
                    UPDATE crm_customer_prepay_account
                       SET balance = balance - ?,
                           dispatch_locked = CASE WHEN balance - ? < 0 THEN 1 ELSE dispatch_locked END,
                           lock_reason = CASE WHEN balance - ? < 0 THEN CONCAT('预付余额转负触发STD-10自动停单锁(触发单号:', ?, ')') ELSE lock_reason END,
                           locked_at = CASE WHEN balance - ? < 0 AND dispatch_locked=0 THEN NOW() ELSE locked_at END,
                           updated_at = NOW()
                     WHERE customer_id=?
                    """, deduct, deduct, deduct, orderNo, deduct, customerId);

            BigDecimal after = jdbc.queryForObject("SELECT balance FROM crm_customer_prepay_account WHERE customer_id=?", BigDecimal.class, customerId);
            jdbc.update("""
                    INSERT INTO crm_customer_prepay_ledger(customer_id,tenant_id,project_id,tx_no,tx_type,amount,balance_after,ref_order_no,remark,operator)
                    VALUES (?,?,?,?,'OUTBOUND_DEDUCT',?,?,?,?, 'erp_auto')
                    """, customerId, tenantId, projectId, txNo, deduct.negate(), after, orderNo, "出库实时预扣 " + packages + " 票");

            boolean nowLocked = after != null && after.signum() < 0;
            if (nowLocked && !alreadyLocked && warehouseId != null) {
                noticeService.push(warehouseId, "prepay.stop_order", "货主余额转负·立即停单",
                        "客户 #" + customerId + " 预付水池余额已降至 " + after + " 元(<0)，请按 C2 第八条在30分钟内锁定打单发货！",
                        "customer", customerId);
            }
            return nowLocked;
        } catch (DataAccessException ignored) {
            return false;
        }
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAccountDetail(long customerId, Long projectId) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        List<Map<String, Object>> all = listProjectAccounts(projectId, "ALL");
        Map<String, Object> summary = all.stream()
                .filter(r -> Objects.equals(((Number) r.get("customerId")).longValue(), customerId))
                .findFirst()
                .orElseThrow(() -> new BizException(404, "客户不存在或不属于当前园区"));
        List<Map<String, Object>> ledger = jdbc.query("""
                SELECT tx_no AS txNo, tx_type AS txType, amount, balance_after AS balanceAfter,
                       ref_order_no AS refOrderNo, remark, operator, created_at AS createdAt
                  FROM crm_customer_prepay_ledger
                 WHERE customer_id=? AND tenant_id=?
                 ORDER BY id DESC LIMIT 50
                """, (rs, n) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("txNo", rs.getString("txNo"));
            m.put("txType", rs.getString("txType"));
            m.put("amount", rs.getBigDecimal("amount"));
            m.put("balanceAfter", rs.getBigDecimal("balanceAfter"));
            m.put("refOrderNo", rs.getString("refOrderNo"));
            m.put("remark", rs.getString("remark"));
            m.put("operator", rs.getString("operator"));
            m.put("createdAt", String.valueOf(rs.getTimestamp("createdAt")));
            return m;
        }, customerId, tenantId);
        Map<String, Object> out = new LinkedHashMap<>(summary);
        out.put("ledger", ledger);
        return out;
    }

    private void ensureAccountInitialized(long customerId, long tenantId, Long projectId,
                                          Integer estDailyOrders, BigDecimal estUnitCost) {
        var cust = jdbc.queryForList(
                "SELECT assigned_warehouse_id FROM crm_customer WHERE id=? AND tenant_id=? AND project_id=? AND deleted=0 FOR UPDATE",
                customerId, tenantId, projectId);
        if (cust.isEmpty()) throw new BizException(404, "客户不存在或不属于当前园区");
        Long whId = cust.get(0).get("assigned_warehouse_id") instanceof Number n ? n.longValue() : null;
        int daily = estDailyOrders != null && estDailyOrders > 0 ? estDailyOrders : 100;
        BigDecimal unit = estUnitCost != null && estUnitCost.signum() > 0 ? estUnitCost : new BigDecimal("3.5000");
        jdbc.update("""
                INSERT IGNORE INTO crm_customer_prepay_account
                  (customer_id, tenant_id, project_id, warehouse_id, balance, est_daily_orders, est_unit_cost, min_prepay_days, warn_days, dispatch_locked)
                VALUES (?, ?, ?, ?, 0.00, ?, ?, 7, 3, 0)
                """, customerId, tenantId, projectId, whId, daily, unit);
    }
}
