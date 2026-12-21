package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.service.MktPaymentProofService;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 云仓月度 S/A/B/C 服务分评定（手册第十章 10.1：每月 2 日初评、8 日对账锁单后终评）。
 *
 * <p>四维指标中，货损错漏发理赔笔数由系统按仓、按月从背靠背理赔台账自动汇总；
 * 揽收及时率、ERP 心跳在线率、超 6 小时断连次数、P0 核价响应率和有效客诉
 * 在库内没有自动采集点，必须由运营按月录入并附凭证。缺少依据或当月无出库的仓
 * 不自动评定，等级保持原状并列入待办，不以默认满分代替真实数据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WarehouseMonthlyScoreService {

    public static final String STAGE_INITIAL = "INITIAL";
    public static final String STAGE_FINAL = "FINAL";
    static final String CONCEALED_ORDERS_MARKER = "[CONCEALED_ORDERS_FOUND]";
    private static final BigDecimal FULL_SCORE_PER_10K = new BigDecimal("30.000");

    private final JdbcTemplate jdbc;
    private final V3Mappers.WarehouseScoreInputMapper inputMapper;
    private final MktV3PersistenceService persistenceService;
    private final MktPaymentProofService proofs;
    private final MktAuditService audit;

    /** 待核定的录入请求（支持可选 concealedOrdersFound 标记以触发 ERP 瞒报漏推 -20 分归零惩罚）。 */
    public record ScoreInputRequest(
            Long projectId, Long warehouseId, String evalMonth,
            BigDecimal timely24hRate, BigDecimal erpOnlineRate, Integer outageOver6hCnt,
            BigDecimal p0Reply2hRate, Integer validComplaintCnt,
            String evidenceUrl, String note, Boolean concealedOrdersFound) {
        public ScoreInputRequest(
                Long projectId, Long warehouseId, String evalMonth,
                BigDecimal timely24hRate, BigDecimal erpOnlineRate, Integer outageOver6hCnt,
                BigDecimal p0Reply2hRate, Integer validComplaintCnt,
                String evidenceUrl, String note) {
            this(projectId, warehouseId, evalMonth, timely24hRate, erpOnlineRate, outageOver6hCnt,
                    p0Reply2hRate, validComplaintCnt, evidenceUrl, note, null);
        }
    }

    public record ClaimFacts(int orders, int claims) {
        BigDecimal perTenThousand() {
            return orders <= 0 ? BigDecimal.ZERO
                    : BigDecimal.valueOf(claims).multiply(new BigDecimal("10000"))
                            .divide(BigDecimal.valueOf(orders), 3, RoundingMode.HALF_UP);
        }
    }

    public record EvaluationOutcome(String evalMonth, String stage, int evaluated, int keptFinal,
                                    List<Map<String, Object>> pending) {}

    /** 上月有双池计提流水的仓；指定项目时只取该项目。 */
    List<Long> warehousesWithSettlement(String evalMonth, Long projectId) {
        return jdbc.queryForList("""
                SELECT DISTINCT l.warehouse_id
                FROM crm_commission_v3_ledger l
                JOIN crm_warehouse_dispatch_ext e
                  ON e.warehouse_id=l.warehouse_id AND e.tenant_id=l.tenant_id AND e.erp_passed_4gates=1
                WHERE l.settle_month=? AND l.warehouse_id IS NOT NULL AND (? IS NULL OR e.project_id=? OR e.project_id IS NULL OR e.project_id=0)
                ORDER BY l.warehouse_id
                """, Long.class, evalMonth, projectId, projectId);
    }

    /** 当月有效出库单量（按计佣单量求和）与已扣货损、丢件、错漏发理赔笔数（含未收敛至主台账的上游理赔工单）。 */
    ClaimFacts claimFacts(long warehouseId, YearMonth month) {
        var start = month.atDay(1).atStartOfDay();
        var end = month.plusMonths(1).atDay(1).atStartOfDay();
        Integer orders = jdbc.queryForObject("""
                SELECT COALESCE(SUM(COALESCE(commission_order_count, 1)), 0) FROM crm_referral_order
                WHERE warehouse_id=? AND deleted=0 AND status IN (2,3)
                  AND event_time>=? AND event_time<?
                """, Integer.class, warehouseId, start, end);
        Integer claims = jdbc.queryForObject("""
                SELECT COUNT(*) FROM crm_warehouse_claim
                WHERE warehouse_id=? AND claim_status IN ('DEDUCTED','PENETRATED_DEDUCTED')
                  AND claim_type IN ('DAMAGE','LOST','WRONG_SHIP')
                  AND created_at>=? AND created_at<?
                """, Integer.class, warehouseId, start, end);
        Integer unlinkedOrderClaims = jdbc.queryForObject("""
                SELECT COUNT(*) FROM crm_warehouse_claim_order o
                WHERE o.warehouse_id=?
                  AND o.deduct_status IN ('PENDING_DEDUCT','DEDUCTED_IN_SETTLEMENT','MARGIN_DEDUCT_REQUIRED')
                  AND o.evidence_status<>'PROVED_EXEMPT'
                  AND o.claim_type IN ('CLM-LOST-WH','CLM-LOST-EXP','CLM-DMG-STD','CLM-DMG-FRG','CLM-WRONG','DAMAGE','LOST','WRONG_SHIP')
                  AND o.created_at>=? AND o.created_at<?
                  AND NOT EXISTS (SELECT 1 FROM crm_warehouse_claim c WHERE c.source_claim_order_id=o.id)
                """, Integer.class, warehouseId, start, end);
        int totalClaims = (claims == null ? 0 : claims) + (unlinkedOrderClaims == null ? 0 : unlinkedOrderClaims);
        return new ClaimFacts(orders == null ? 0 : orders, totalClaims);
    }

    V3Entities.WarehouseScoreInput findInput(long warehouseId, String evalMonth) {
        return inputMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<V3Entities.WarehouseScoreInput>()
                .eq(V3Entities.WarehouseScoreInput::getWarehouseId, warehouseId)
                .eq(V3Entities.WarehouseScoreInput::getEvalMonth, evalMonth)
                .last("LIMIT 1"));
    }

    String scoreStage(long warehouseId, String evalMonth) {
        List<String> stages = jdbc.queryForList("""
                SELECT eval_stage FROM crm_warehouse_monthly_score
                WHERE warehouse_id=? AND eval_month=? LIMIT 1
                """, String.class, warehouseId, evalMonth);
        return stages.isEmpty() ? null : stages.get(0);
    }

    /**
     * 对指定月份执行评级。初评不会覆盖已完成的终评；终评带当期全部已扣理赔重算并同步派单流量开关。
     * 逐仓独立处理，一仓异常不阻断其他仓。
     */
    public EvaluationOutcome runMonthlyEvaluation(String evalMonth, String stage, Long projectId) {
        YearMonth month = parseMonth(evalMonth);
        if (!STAGE_INITIAL.equals(stage) && !STAGE_FINAL.equals(stage)) {
            throw new BizException(400, "评定阶段仅支持 INITIAL 或 FINAL");
        }
        int evaluated = 0;
        int keptFinal = 0;
        List<Map<String, Object>> pending = new ArrayList<>();
        for (Long warehouseId : warehousesWithSettlement(month.toString(), projectId)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("warehouseId", warehouseId);
            try {
                if (STAGE_INITIAL.equals(stage) && STAGE_FINAL.equals(scoreStage(warehouseId, month.toString()))) {
                    keptFinal++;
                    item.put("reason", "FINAL_ALREADY_LOCKED");
                    pending.add(item);
                    continue;
                }
                V3Entities.WarehouseScoreInput input = findInput(warehouseId, month.toString());
                if (input == null) {
                    item.put("reason", "MISSING_SCORE_INPUT");
                    pending.add(item);
                    continue;
                }
                ClaimFacts facts = claimFacts(warehouseId, month);
                if (facts.orders() <= 0) {
                    item.put("reason", "NO_MONTHLY_SHIPMENT");
                    pending.add(item);
                    continue;
                }
                persistenceService.evaluateAndSaveWarehouseScore(new V3WarehouseDispatchEngine.ServiceScoreInput(
                        warehouseId, month.toString(), input.getTimely24hRate(), facts.perTenThousand(),
                        input.getErpOnlineRate(), input.getOutageOver6hCnt() == null ? 0 : input.getOutageOver6hCnt(),
                        isConcealedOrdersFound(input), input.getP0Reply2hRate(),
                        input.getValidComplaintCnt() == null ? 0 : input.getValidComplaintCnt()), stage);
                evaluated++;
            } catch (BizException ex) {
                item.put("reason", ex.getMessage());
                pending.add(item);
                log.warn("云仓 {} 的 {} 服务分评定未完成：{}", warehouseId, month, ex.getMessage());
            }
        }
        return new EvaluationOutcome(month.toString(), stage, evaluated, keptFinal, pending);
    }

    /** 运营按月录入评定依据；同一仓同一月重复录入覆盖原值并更新录入人和时间。 */
    @Transactional
    public Long saveInput(ScoreInputRequest request, String operator) {
        if (request == null || request.warehouseId() == null || request.warehouseId() <= 0) {
            throw new BizException(400, "请指定云仓");
        }
        YearMonth month = parseMonth(request.evalMonth());
        requireRate(request.timely24hRate(), "24h 揽收及时率");
        requireRate(request.erpOnlineRate(), "ERP 心跳在线率");
        requireRate(request.p0Reply2hRate(), "P0 核价响应率");
        requireCount(request.outageOver6hCnt(), "超 6 小时断连次数");
        requireCount(request.validComplaintCnt(), "有效客诉笔数");
        if (!StringUtils.hasText(request.evidenceUrl()) || request.evidenceUrl().length() > 500) {
            throw new BizException("请上传评定依据凭证，地址不超过 500 字");
        }
        String resolvedNote = encodeConcealedFlagIntoNote(request.note(), request.concealedOrdersFound());
        if (resolvedNote != null && resolvedNote.length() > 255) {
            throw new BizException("备注不能超过 255 字");
        }
        List<Map<String, Object>> warehouses = jdbc.queryForList("""
                SELECT w.tenant_id, w.project_id, e.erp_passed_4gates
                FROM crm_warehouse w
                LEFT JOIN crm_warehouse_dispatch_ext e ON e.warehouse_id=w.id AND e.tenant_id=w.tenant_id
                WHERE w.id=? AND w.deleted=0
                """, request.warehouseId());
        if (warehouses.size() != 1) throw new BizException(404, "云仓不存在");
        Map<String, Object> warehouse = warehouses.get(0);
        Long tenantId = ((Number) warehouse.get("tenant_id")).longValue();
        Object rawProj = warehouse.get("project_id");
        Long projectOfWarehouse = rawProj == null ? null : ((Number) rawProj).longValue();
        if (request.projectId() != null && projectOfWarehouse != null && !Objects.equals(projectOfWarehouse, request.projectId())) {
            throw new BizException(403, "该云仓不属于当前项目");
        }
        Long resolvedProjectId = projectOfWarehouse != null ? projectOfWarehouse : (request.projectId() != null ? request.projectId() : 1L);
        if (warehouse.get("erp_passed_4gates") == null
                || ((Number) warehouse.get("erp_passed_4gates")).intValue() != 1) {
            throw new BizException("云仓尚未完成准入四关，不能录入月度评定依据");
        }
        proofs.require(request.evidenceUrl(), "mkt_wh_score", request.warehouseId());

        String monthKey = month.toString();
        V3Entities.WarehouseScoreInput existing = findInput(request.warehouseId(), monthKey);
        V3Entities.WarehouseScoreInput row = existing == null ? new V3Entities.WarehouseScoreInput() : existing;
        row.setTenantId(tenantId);
        row.setProjectId(resolvedProjectId);
        row.setWarehouseId(request.warehouseId());
        row.setEvalMonth(monthKey);
        row.setTimely24hRate(request.timely24hRate());
        row.setErpOnlineRate(request.erpOnlineRate());
        row.setOutageOver6hCnt(request.outageOver6hCnt() == null ? 0 : request.outageOver6hCnt());
        row.setP0Reply2hRate(request.p0Reply2hRate());
        row.setValidComplaintCnt(request.validComplaintCnt() == null ? 0 : request.validComplaintCnt());
        row.setEvidenceUrl(request.evidenceUrl());
        row.setNote(resolvedNote);
        row.setEnteredBy(StringUtils.hasText(operator) ? operator : "system");
        row.setEnteredAt(java.time.LocalDateTime.now());
        try {
            if (existing == null) inputMapper.insert(row);
            else inputMapper.updateById(row);
        } catch (DuplicateKeyException concurrent) {
            V3Entities.WarehouseScoreInput latest = findInput(request.warehouseId(), monthKey);
            if (latest == null) throw concurrent;
            row.setId(latest.getId());
            inputMapper.updateById(row);
        }
        audit.log("warehouse.score.input", "warehouse_score_input", request.warehouseId(),
                "录入 " + monthKey + " 月度评定依据");
        return row.getId();
    }

    /** 指定项目与月份各仓的评定进度：是否已录入依据、是否已出结果、是否待处理。 */
    public List<Map<String, Object>> evaluationBoard(Long projectId, String evalMonth) {
        YearMonth month = parseMonth(evalMonth);
        List<Map<String, Object>> board = new ArrayList<>();
        for (Long warehouseId : warehousesWithSettlement(month.toString(), projectId)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("warehouseId", warehouseId);
            V3Entities.WarehouseScoreInput input = findInput(warehouseId, month.toString());
            ClaimFacts facts = claimFacts(warehouseId, month);
            item.put("inputEntered", input != null);
            item.put("concealedOrdersFound", isConcealedOrdersFound(input));
            item.put("monthlyOrders", facts.orders());
            item.put("confirmedClaims", facts.claims());
            item.put("claimPer10k", facts.perTenThousand());
            item.put("claimFullScorePer10k", FULL_SCORE_PER_10K);
            item.put("scoreStage", scoreStage(warehouseId, month.toString()));
            if (input == null) item.put("pendingReason", "MISSING_SCORE_INPUT");
            else if (facts.orders() <= 0) item.put("pendingReason", "NO_MONTHLY_SHIPMENT");
            board.add(item);
        }
        return board;
    }

    static boolean isConcealedOrdersFound(V3Entities.WarehouseScoreInput input) {
        return input != null && StringUtils.hasText(input.getNote())
                && input.getNote().contains(CONCEALED_ORDERS_MARKER);
    }

    private static String encodeConcealedFlagIntoNote(String note, Boolean concealedOrdersFound) {
        String trimmed = note == null ? null : note.trim();
        if (Boolean.TRUE.equals(concealedOrdersFound)) {
            if (!StringUtils.hasText(trimmed)) return CONCEALED_ORDERS_MARKER;
            return trimmed.contains(CONCEALED_ORDERS_MARKER) ? trimmed : CONCEALED_ORDERS_MARKER + " " + trimmed;
        }
        if (Boolean.FALSE.equals(concealedOrdersFound) && StringUtils.hasText(trimmed)
                && trimmed.contains(CONCEALED_ORDERS_MARKER)) {
            String stripped = trimmed.replace(CONCEALED_ORDERS_MARKER, "").trim();
            return stripped.isEmpty() ? null : stripped;
        }
        return note;
    }

    private static void requireRate(BigDecimal value, String label) {
        if (value == null || value.signum() < 0 || value.compareTo(BigDecimal.ONE) > 0 || value.scale() > 4) {
            throw new BizException(label + "须为 0 到 1 之间、最多四位小数");
        }
    }

    private static void requireCount(Integer value, String label) {
        if (value != null && value < 0) throw new BizException(label + "不能为负数");
    }

    static YearMonth parseMonth(String month) {
        if (!StringUtils.hasText(month)) throw new BizException(400, "请指定评定月份");
        try {
            return YearMonth.parse(month.trim());
        } catch (java.time.format.DateTimeParseException invalid) {
            throw new BizException(400, "月份格式应为 YYYY-MM");
        }
    }
}
