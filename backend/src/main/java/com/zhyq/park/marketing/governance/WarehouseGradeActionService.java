package com.zhyq.park.marketing.governance;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.v3.MktV3ContractAndLifecycleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 云仓等级联动（开发手册第十章 10.1 第 2 条）：
 * <ul>
 *   <li>B 级（65~79 分）：自动冻结新客派单，并下发 15 天整改单；之后的月度终评达到 80 分时，整改单记为已恢复。</li>
 *   <li>C 级（65 分以下）：触发熔断，该仓名下仍在承接的每个客户生成一条换仓计划，计划切换日为终评日起 15 天。
 *       迁入新仓须由运营按区域与品类指定，系统不代为选择；指定后下达正式换仓工单。</li>
 * </ul>
 * 开关 {@code zhyq.marketing.v31.grade-action-enabled} 默认关闭。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WarehouseGradeActionService {

    public static final String RESTORE_SCORE = "80.00";
    public static final String PLAN_PENDING_TARGET = "PENDING_TARGET";
    public static final String PLAN_ISSUED = "ISSUED";

    private final JdbcTemplate jdbc;
    private final MktAuditService auditService;
    private final MktV3ContractAndLifecycleService lifecycleService;
    private final MktScaleBarriersP2Service scaleBarriersService;

    /** 等级联动开关：默认关闭。 */
    @Value("${zhyq.marketing.v31.grade-action-enabled:false}")
    private boolean gradeActionEnabled;

    /** 纯函数：与派单引擎同一组分档。 */
    public static String gradeOf(BigDecimal totalScore) {
        BigDecimal total = totalScore == null ? BigDecimal.ZERO : totalScore;
        if (total.compareTo(new BigDecimal("92.00")) >= 0) return "S";
        if (total.compareTo(new BigDecimal("80.00")) >= 0) return "A";
        if (total.compareTo(new BigDecimal("65.00")) >= 0) return "B";
        return "C";
    }

    /** 纯函数：整改截止日与计划切换日都是触发日起 15 天。 */
    public static LocalDate plusNoticeDays(LocalDate triggerDate) {
        return triggerDate.plusDays(15);
    }

    /**
     * 某个月度终评完成后的等级联动。只读取该月已完成的终评结果，未完成终评的仓不处理。
     * 同一仓同一月的整改单、同一仓同一月同一客户的换仓计划都只生成一次。
     */
    @Transactional
    public Map<String, Object> runAfterFinalEvaluation(String evalMonth, LocalDate today) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", gradeActionEnabled);
        result.put("evalMonth", evalMonth);
        if (!gradeActionEnabled) {
            result.put("rectificationNotices", 0);
            result.put("restoredNotices", 0);
            result.put("relocationPlans", 0);
            result.put("skippedCustomers", 0);
            return result;
        }
        YearMonth month = YearMonth.parse(evalMonth);
        List<Map<String, Object>> finals = jdbc.queryForList("""
                SELECT s.warehouse_id, s.total_score
                  FROM crm_warehouse_monthly_score s
                 WHERE s.eval_month=? AND s.eval_stage='FINAL'
                 ORDER BY s.warehouse_id
                """, month.toString());
        int notices = 0;
        int restored = 0;
        int plans = 0;
        int skipped = 0;
        for (Map<String, Object> row : finals) {
            long warehouseId = ((Number) row.get("warehouse_id")).longValue();
            BigDecimal score = (BigDecimal) row.get("total_score");
            String grade = gradeOf(score);
            if ("B".equals(grade)) {
                notices += openRectification(warehouseId, month.toString(), score, today);
            } else if (score.compareTo(new BigDecimal(RESTORE_SCORE)) >= 0) {
                restored += restoreRectification(warehouseId, month.toString(), score);
            }
            if ("C".equals(grade)) {
                int[] createdAndSkipped = createRelocationPlans(warehouseId, month.toString(), today);
                plans += createdAndSkipped[0];
                skipped += createdAndSkipped[1];
            }
        }
        result.put("rectificationNotices", notices);
        result.put("restoredNotices", restored);
        result.put("relocationPlans", plans);
        result.put("skippedCustomers", skipped);
        log.info("[grade-action] {} 终评等级联动：新增整改单 {}，恢复 {}，新增换仓计划 {}，已有在途换仓的客户 {}",
                evalMonth, notices, restored, plans, skipped);
        return result;
    }

    private int openRectification(long warehouseId, String evalMonth, BigDecimal score, LocalDate today) {
        Integer existing = jdbc.queryForObject(
                "SELECT COUNT(*) FROM crm_warehouse_rectification WHERE warehouse_id=? AND eval_month=?",
                Integer.class, warehouseId, evalMonth);
        if (existing != null && existing > 0) return 0;
        jdbc.update("""
                INSERT INTO crm_warehouse_rectification
                  (warehouse_id, eval_month, total_score, deadline_date, status, created_at, updated_at)
                VALUES (?,?,?,?, 'OPEN', NOW(), NOW())
                """, warehouseId, evalMonth, score, java.sql.Date.valueOf(plusNoticeDays(today)));
        auditService.log("warehouse.rectification.open", "warehouse", warehouseId,
                "第十章 10.1：" + evalMonth + " 月度终评 " + score + " 分为 B 级，已冻结新客派单并下发 15 天整改单，整改截止日 "
                        + plusNoticeDays(today));
        return 1;
    }

    private int restoreRectification(long warehouseId, String evalMonth, BigDecimal score) {
        return jdbc.update("""
                UPDATE crm_warehouse_rectification
                   SET status='RESTORED', restored_month=?, restored_score=?, updated_at=NOW()
                 WHERE warehouse_id=? AND status='OPEN' AND eval_month<?
                """, evalMonth, score, warehouseId, evalMonth);
    }

    /** 返回 {新增计划数, 因已有在途换仓而未生成计划的客户数}。 */
    private int[] createRelocationPlans(long warehouseId, String evalMonth, LocalDate today) {
        int created = 0;
        int skipped = 0;
        List<Map<String, Object>> customers = jdbc.queryForList(
                "SELECT id FROM crm_customer WHERE assigned_warehouse_id=? AND deleted=0 ORDER BY id", warehouseId);
        for (Map<String, Object> customer : customers) {
            long customerId = ((Number) customer.get("id")).longValue();
            if (hasOpenRelocation(warehouseId, customerId)) {
                skipped++;
                continue;
            }
            Integer duplicate = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM crm_warehouse_relocation_plan
                     WHERE warehouse_id=? AND eval_month=? AND customer_id=?
                    """, Integer.class, warehouseId, evalMonth, customerId);
            if (duplicate != null && duplicate > 0) {
                skipped++;
                continue;
            }
            jdbc.update("""
                    INSERT INTO crm_warehouse_relocation_plan
                      (warehouse_id, eval_month, customer_id, plan_cutover_date, status, created_at)
                    VALUES (?,?,?,?,'PENDING_TARGET', NOW())
                    """, warehouseId, evalMonth, customerId, java.sql.Date.valueOf(plusNoticeDays(today)));
            created++;
        }
        if (created > 0) {
            auditService.log("warehouse.relocation.plan", "warehouse", warehouseId,
                    "第十章 10.1：" + evalMonth + " 月度终评低于 65 分为 C 级，已触发熔断，为 " + created
                            + " 个客户生成换仓计划，计划切换日 " + plusNoticeDays(today) + "，待运营指定新仓后下达换仓工单");
        }
        return new int[]{created, skipped};
    }

    /** 该客户在该仓是否已有未完成的换仓工单。 */
    private boolean hasOpenRelocation(long warehouseId, long customerId) {
        Integer open = jdbc.queryForObject("""
                SELECT COUNT(*) FROM crm_warehouse_relocation_order
                 WHERE from_warehouse_id=? AND customer_id=? AND status<>'CUTOVER_DONE'
                """, Integer.class, warehouseId, customerId);
        return open != null && open > 0;
    }

    /** 待处理清单：整改中的整改单与待指定新仓的换仓计划；指定项目时只取该项目。 */
    public Map<String, Object> pendingBoard(Long projectId) {
        List<Map<String, Object>> rectifications = jdbc.query("""
                SELECT r.id, r.warehouse_id AS warehouseId, w.name AS warehouseName, r.eval_month AS evalMonth,
                       r.total_score AS totalScore, r.deadline_date AS deadlineDate, r.status, r.restored_month AS restoredMonth,
                       r.restored_score AS restoredScore
                  FROM crm_warehouse_rectification r
                  JOIN crm_warehouse w ON w.id=r.warehouse_id
                  LEFT JOIN crm_warehouse_dispatch_ext e ON e.warehouse_id=r.warehouse_id
                 WHERE (? IS NULL OR e.project_id=? OR e.project_id IS NULL OR e.project_id=0)
                 ORDER BY r.status, r.deadline_date, r.id
                """, (rs, n) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", rs.getLong("id"));
            row.put("warehouseId", rs.getLong("warehouseId"));
            row.put("warehouseName", rs.getString("warehouseName"));
            row.put("evalMonth", rs.getString("evalMonth"));
            row.put("totalScore", rs.getBigDecimal("totalScore"));
            row.put("deadlineDate", String.valueOf(rs.getDate("deadlineDate")));
            row.put("status", rs.getString("status"));
            row.put("restoredMonth", rs.getString("restoredMonth"));
            row.put("restoredScore", rs.getBigDecimal("restoredScore"));
            return row;
        }, projectId, projectId);
        List<Map<String, Object>> plans = jdbc.query("""
                SELECT p.id, p.warehouse_id AS warehouseId, w.name AS warehouseName, p.eval_month AS evalMonth,
                       p.customer_id AS customerId, c.name AS customerName, p.plan_cutover_date AS planCutoverDate,
                       p.status, p.relocation_order_id AS relocationOrderId
                  FROM crm_warehouse_relocation_plan p
                  JOIN crm_warehouse w ON w.id=p.warehouse_id
                  LEFT JOIN crm_customer c ON c.id=p.customer_id
                  LEFT JOIN crm_warehouse_dispatch_ext e ON e.warehouse_id=p.warehouse_id
                 WHERE (? IS NULL OR e.project_id=? OR e.project_id IS NULL OR e.project_id=0)
                 ORDER BY p.status, p.plan_cutover_date, p.id
                """, (rs, n) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", rs.getLong("id"));
            row.put("warehouseId", rs.getLong("warehouseId"));
            row.put("warehouseName", rs.getString("warehouseName"));
            row.put("evalMonth", rs.getString("evalMonth"));
            row.put("customerId", rs.getLong("customerId"));
            row.put("customerName", rs.getString("customerName"));
            row.put("planCutoverDate", String.valueOf(rs.getDate("planCutoverDate")));
            row.put("status", rs.getString("status"));
            row.put("relocationOrderId", rs.getObject("relocationOrderId") == null ? null : rs.getLong("relocationOrderId"));
            return row;
        }, projectId, projectId);
        Map<String, Object> board = new LinkedHashMap<>();
        board.put("enabled", gradeActionEnabled);
        board.put("rectifications", rectifications);
        board.put("relocationPlans", plans);
        return board;
    }

    /**
     * 运营为换仓计划指定迁入新仓并下达换仓工单。新仓须为 S 或 A 级、未冻结新客、已过准入四关且实缴保证金大于 0，
     * 且不能是原仓。下达后工单按下达日起算 15 天通知期。
     */
    @Transactional
    public Map<String, Object> assignTargetAndIssue(long planId, long toWarehouseId) {
        requireEnabled();
        List<Map<String, Object>> plans = jdbc.queryForList(
                "SELECT * FROM crm_warehouse_relocation_plan WHERE id=? FOR UPDATE", planId);
        if (plans.isEmpty()) throw new BizException(404, "换仓计划不存在");
        Map<String, Object> plan = plans.get(0);
        if (!PLAN_PENDING_TARGET.equals(String.valueOf(plan.get("status")))) {
            throw new BizException(409, "该换仓计划已下达换仓工单，不能重复下达");
        }
        long warehouseId = ((Number) plan.get("warehouse_id")).longValue();
        long customerId = ((Number) plan.get("customer_id")).longValue();
        if (toWarehouseId == warehouseId) throw new BizException(400, "迁入新仓不能是熔断的原仓");
        requireEligibleTarget(toWarehouseId);
        List<Long> project = jdbc.queryForList(
                "SELECT COALESCE(project_id, 0) FROM crm_warehouse_dispatch_ext WHERE warehouse_id=?", Long.class, warehouseId);
        long projectId = project.isEmpty() ? 0L : project.get(0);
        if (projectId <= 0) throw new BizException(409, "原仓未登记所属园区，不能下达换仓工单");

        scaleBarriersService.createRelocationOrder(projectId, Map.of(
                "customerId", customerId,
                "fromWarehouseId", warehouseId,
                "toWarehouseId", toWarehouseId,
                "relocMode", "NORMAL_15D",
                "remark", "C 级熔断换仓：" + plan.get("eval_month") + " 月度终评触发"));
        List<Long> orderIds = jdbc.queryForList(
                "SELECT id FROM crm_warehouse_relocation_order WHERE from_warehouse_id=? AND customer_id=? AND to_warehouse_id=? ORDER BY id DESC LIMIT 1",
                Long.class, warehouseId, customerId, toWarehouseId);
        if (orderIds.isEmpty()) throw new IllegalStateException("换仓工单下达后未能读取工单号");
        long orderId = orderIds.get(0);
        jdbc.update("""
                UPDATE crm_warehouse_relocation_plan
                   SET status='ISSUED', relocation_order_id=?, issued_at=NOW()
                 WHERE id=? AND status='PENDING_TARGET'
                """, orderId, planId);
        auditService.log("warehouse.relocation.plan.issue", "warehouse", warehouseId,
                "换仓计划 #" + planId + " 已指定新仓 " + toWarehouseId + " 并下达换仓工单 #" + orderId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("planId", planId);
        result.put("relocationOrderId", orderId);
        result.put("toWarehouseId", toWarehouseId);
        return result;
    }

    /**
     * 已到期的换仓工单中，货主生效的合同分仓仍挂在原仓的清单，由运营逐条确认新仓的标准价、成交价、
     * 备案结算底价与驻仓客户经理后办理合同分仓切换。
     */
    public List<Map<String, Object>> pendingContractSwitches(Long projectId) {
        return jdbc.query("""
                SELECT r.id AS relocationId, r.reloc_no AS relocNo, r.customer_id AS customerId, c.name AS customerName,
                       r.from_warehouse_id AS fromWarehouseId, r.to_warehouse_id AS toWarehouseId,
                       s.id AS subWarehouseId, s.contract_id AS contractId
                  FROM crm_warehouse_relocation_order r
                  JOIN crm_contract_sub_warehouse s
                    ON s.warehouse_id=r.from_warehouse_id AND s.sub_status='ACTIVE'
                  JOIN crm_service_contract k
                    ON k.id=s.contract_id AND k.customer_id=r.customer_id AND k.deleted=0
                  LEFT JOIN crm_customer c ON c.id=r.customer_id
                  LEFT JOIN crm_warehouse_dispatch_ext e ON e.warehouse_id=r.from_warehouse_id
                 WHERE r.status='CUTOVER_DONE' AND (? IS NULL OR e.project_id=? OR e.project_id IS NULL OR e.project_id=0)
                 ORDER BY r.cutover_date, r.id, s.id
                """, (rs, n) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("relocationId", rs.getLong("relocationId"));
            row.put("relocNo", rs.getString("relocNo"));
            row.put("customerId", rs.getLong("customerId"));
            row.put("customerName", rs.getString("customerName"));
            row.put("fromWarehouseId", rs.getLong("fromWarehouseId"));
            row.put("toWarehouseId", rs.getLong("toWarehouseId"));
            row.put("subWarehouseId", rs.getLong("subWarehouseId"));
            row.put("contractId", rs.getLong("contractId"));
            return row;
        }, projectId, projectId);
    }

    /**
     * 办理合同分仓切换：原仓分仓记为已迁出，按运营确认的新仓价格与驻仓客户经理新开分仓，主合同不重签。
     * 新仓须与换仓工单一致；价格与驻仓客户经理由运营逐项填写，不沿用原仓的值。
     */
    @Transactional
    public Map<String, Object> switchContract(long relocationId, Map<String, Object> body) {
        requireEnabled();
        List<Map<String, Object>> orders = jdbc.queryForList(
                "SELECT * FROM crm_warehouse_relocation_order WHERE id=?", relocationId);
        if (orders.isEmpty()) throw new BizException(404, "换仓工单不存在");
        Map<String, Object> order = orders.get(0);
        long toWarehouseId = MktWarehouseInspectionAndSlaService.intIn(body, "toWarehouseId", 0);
        if (toWarehouseId != ((Number) order.get("to_warehouse_id")).longValue()) {
            throw new BizException(400, "迁入新仓须与换仓工单一致");
        }
        long contractId = MktWarehouseInspectionAndSlaService.intIn(body, "contractId", 0);
        long p0PromoterId = MktWarehouseInspectionAndSlaService.intIn(body, "newP0PromoterId", 0);
        if (contractId <= 0 || p0PromoterId <= 0) throw new BizException(400, "请指定合同与迁入新仓的驻仓客户经理");
        BigDecimal stdPrice = decimalIn(body, "stdPrice", "新仓标准价");
        BigDecimal dealPrice = decimalIn(body, "dealPrice", "新仓成交价");
        BigDecimal whCostFloor = decimalIn(body, "whCostFloor", "新仓备案结算底价");
        long customerId = ((Number) order.get("customer_id")).longValue();
        long fromWarehouseId = ((Number) order.get("from_warehouse_id")).longValue();
        Integer active = jdbc.queryForObject("""
                SELECT COUNT(*) FROM crm_contract_sub_warehouse s
                  JOIN crm_service_contract c ON c.id=s.contract_id AND c.customer_id=? AND c.deleted=0
                 WHERE s.id=? AND s.contract_id=? AND s.warehouse_id=? AND s.sub_status='ACTIVE'
                """, Integer.class, customerId, MktWarehouseInspectionAndSlaService.intIn(body, "subWarehouseId", 0),
                contractId, fromWarehouseId);
        if (active == null || active != 1) {
            throw new BizException(409, "该合同分仓不在待切换清单中：须是该客户在原仓履约中的分仓");
        }
        var next = lifecycleService.switchWarehouseSmooth15d(
                contractId, fromWarehouseId, toWarehouseId, p0PromoterId, stdPrice, dealPrice, whCostFloor);
        auditService.log("warehouse.relocation.contract-switch", "warehouse", fromWarehouseId,
                "换仓工单 " + order.get("reloc_no") + "：主合同 " + contractId + " 的原仓分仓已迁出，新仓 " + toWarehouseId
                        + " 新开分仓 #" + next.getId() + "，标准价 " + stdPrice + "，成交价 " + dealPrice
                        + "，驻仓客户经理 " + p0PromoterId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("relocationId", relocationId);
        result.put("contractId", contractId);
        result.put("fromWarehouseId", fromWarehouseId);
        result.put("toWarehouseId", toWarehouseId);
        result.put("newSubWarehouseId", next.getId());
        result.put("masterContractResignRequired", false);
        return result;
    }

    private void requireEnabled() {
        if (!gradeActionEnabled) {
            throw new BizException(403, "云仓等级联动未启用（zhyq.marketing.v31.grade-action-enabled）");
        }
    }

    private static BigDecimal decimalIn(Map<String, Object> body, String key, String label) {
        Object raw = body == null ? null : body.get(key);
        if (raw == null || String.valueOf(raw).trim().isEmpty()) {
            throw new BizException(400, "请填写" + label);
        }
        BigDecimal value;
        try {
            value = new BigDecimal(String.valueOf(raw).trim());
        } catch (NumberFormatException notNumber) {
            throw new BizException(400, label + "须为数字");
        }
        if (value.signum() <= 0) throw new BizException(400, label + "须大于 0");
        return value;
    }

    /** 迁入新仓准入：已过准入四关、S 或 A 级、未冻结新客、实缴保证金大于 0。 */
    private void requireEligibleTarget(long toWarehouseId) {
        Integer eligible = jdbc.queryForObject("""
                SELECT COUNT(*) FROM crm_warehouse_dispatch_ext
                 WHERE warehouse_id=? AND erp_passed_4gates=1 AND tier_grade IN ('S','A')
                   AND COALESCE(freeze_new_leads,0)=0 AND COALESCE(deposit_balance,0)>0
                """, Integer.class, toWarehouseId);
        if (eligible == null || eligible != 1) {
            throw new BizException(409, "迁入新仓不符合准入：须已过准入四关、为 S 或 A 级、未冻结新客且实缴保证金大于 0");
        }
    }

    /** 新仓准入清单：供运营在页面选择，口径与下达前的核对一致。 */
    public List<Map<String, Object>> eligibleTargetWarehouses(long fromWarehouseId, Long projectId) {
        return jdbc.query("""
                SELECT e.warehouse_id AS warehouseId, w.name AS warehouseName, e.tier_grade AS tierGrade,
                       e.service_score AS serviceScore, e.deposit_balance AS depositBalance
                  FROM crm_warehouse_dispatch_ext e
                  JOIN crm_warehouse w ON w.id=e.warehouse_id
                 WHERE e.warehouse_id<>? AND e.erp_passed_4gates=1 AND e.tier_grade IN ('S','A')
                   AND COALESCE(e.freeze_new_leads,0)=0 AND COALESCE(e.deposit_balance,0)>0
                   AND (? IS NULL OR e.project_id=? OR e.project_id IS NULL OR e.project_id=0)
                 ORDER BY e.tier_grade DESC, e.service_score DESC, e.warehouse_id
                """, (rs, n) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("warehouseId", rs.getLong("warehouseId"));
            row.put("warehouseName", rs.getString("warehouseName"));
            row.put("tierGrade", rs.getString("tierGrade"));
            row.put("serviceScore", rs.getBigDecimal("serviceScore"));
            row.put("depositBalance", rs.getBigDecimal("depositBalance"));
            return row;
        }, fromWarehouseId, projectId, projectId);
    }
}
