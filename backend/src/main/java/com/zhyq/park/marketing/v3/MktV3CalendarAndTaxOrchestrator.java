package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * V3.0 第八章 1~30 号月度结算总日历编排器、第十三章过程 KPI 六大管理闭环（陪访双计/48h批阅/48h申诉/5号锁单）
 * 与附件七 6% 增值税专票三大法定品目白名单及公对私打款合规校验服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MktV3CalendarAndTaxOrchestrator {

    /** 附件七 7.3 第1条：外部企业 6% 增值税专用发票三大法定合规品目白名单。 */
    public static final Set<String> VALID_6PCT_INVOICE_ITEMS = Set.of(
            "*现代服务*商务辅助服务费",
            "*现代服务*招商推广服务费",
            "*现代服务*企业管理咨询服务费"
    );

    /** 附件七 7.3 第2条：银行公对私打款摘要禁用词黑名单。 */
    public static final List<String> FORBIDDEN_PAYOUT_MEMO_WORDS = List.of(
            "佣金", "提现", "返点", "分销", "合伙人", "下级", "下线", "拉人头"
    );

    private final MktV3PersistenceService persistenceService;
    private final MktV3DailyAccrualService dailyAccrualService;
    private final V3Mappers.VisitCheckinMapper visitMapper;
    private final V3Mappers.DirectMonthlyKpiMapper kpiMapper;
    private final V3Mappers.DirectKpiAppealReviewMapper appealMapper;
    private final V3Mappers.SettlementDisputeMapper disputeMapper;
    private final V3Mappers.CommissionV3LedgerMapper ledgerMapper;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;
    /** 账本切账日；仅切账日当天及之后的流水（或其冲红）进入并表。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.ledger-cutover-date:}")
    private String ledgerCutoverDate;

    /** V3.1 阶段2：持久化知人 Outbox 表（可选注入以保持既有单测构造兼容）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private V3Mappers.ZhirenOutboxMapper zhirenOutboxMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private V3Mappers.PromoterTrackExtMapper trackExtMapper;

    private record PayrollPayee(Long tenantId, Long promoterId) {}

    /**
     * 第八章图 8-1 节点①：每月 1 日 00:01 自动切换当月预约工分方案并输出日历批次执据。
     */
    @Transactional
    public Map<String, Object> runDay1MonthStart(String targetMonth) {
        int switchedPlans = persistenceService.switchPendingPlansOnMonthFirst(targetMonth);
        return Map.of(
                "calendarNode", "DAY_01_00_01",
                "targetMonth", targetMonth,
                "activatedCommissionPlans", switchedPlans
        );
    }

    /**
     * 统一委托 {@link V3DirectKpiAndHrEngine#calcStaffDMonthlyKpi} 核算（消除两套打架公式；百分比入参自动归一化为 0~1）。
     */
    public V3DirectKpiAndHrEngine.MonthlyKpiResult evaluateExactDirectDProcessKpi(
            int distinctValidVisits,
            BigDecimal firstResponse30mRatePct,
            int monthlyNewValidLeads,
            int monthlyQuoteOrShowings,
            int monthlyVerifiedNewP1,
            boolean flyOrderOrFakeCheckinVeto
    ) {
        BigDecimal rate = firstResponse30mRatePct == null ? BigDecimal.ZERO
                : (firstResponse30mRatePct.compareTo(BigDecimal.ONE) > 0
                ? firstResponse30mRatePct.divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP)
                : firstResponse30mRatePct);
        return V3DirectKpiAndHrEngine.calcStaffDMonthlyKpi(
                distinctValidVisits, rate, monthlyNewValidLeads, monthlyQuoteOrShowings,
                monthlyVerifiedNewP1, flyOrderOrFakeCheckinVeto);
    }

    /**
     * 统一委托 {@link V3DirectKpiAndHrEngine#calcManagerMMonthlyKpi} 核算（消除两套打架公式；百分比入参自动归一化为 0~1）。
     */
    public V3DirectKpiAndHrEngine.MonthlyKpiResult evaluateExactManagerMProcessKpi(
            int coVisitConfirmedCount,
            BigDecimal teamFirstResp30mRatePct,
            BigDecimal review48hRatePct,
            BigDecimal memberNonZeroRatePct,
            int teamValidViolationCount,
            boolean flyOrderVeto
    ) {
        BigDecimal slaRate = normalizePct(teamFirstResp30mRatePct);
        BigDecimal revRate = normalizePct(review48hRatePct);
        BigDecimal breakRate = normalizePct(memberNonZeroRatePct);
        boolean veto = flyOrderVeto || teamValidViolationCount > 0;
        return V3DirectKpiAndHrEngine.calcManagerMMonthlyKpi(
                BigDecimal.ONE, slaRate, coVisitConfirmedCount, revRate, breakRate, veto);
    }

    private static BigDecimal normalizePct(BigDecimal pct) {
        if (pct == null) return BigDecimal.ZERO;
        return pct.compareTo(BigDecimal.ONE) > 0
                ? pct.divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP)
                : pct;
    }

    /** 第十三章 13.2②：师徒同场 GPS 联合陪访双确认（距离差 <=500m 方可双计入业务与经理陪访）。 */
    @Transactional
    public void confirmCoVisitDualCheckin(Long checkinId, Long managerId, int gpsDistanceDiffM) {
        if (gpsDistanceDiffM > 500) {
            throw new BizException("联合陪访校验拦截：经理与下属现场定位距离差超过 500 米，无法确认同场陪访");
        }
        visitMapper.update(null, new LambdaUpdateWrapper<V3Entities.VisitCheckin>()
                .eq(V3Entities.VisitCheckin::getId, checkinId)
                .set(V3Entities.VisitCheckin::getCoManagerId, managerId)
                .set(V3Entities.VisitCheckin::getCoConfirmed, 1));
    }

    /** 第十三章 13.2④：直营经理 48h 内批阅点评下属拜访日报并判定是否达标 48h 时效。 */
    @Transactional
    public boolean reviewVisitLogByManager(Long checkinId, Long managerId, String comment, LocalDateTime reviewedAt) {
        V3Entities.VisitCheckin visit = visitMapper.selectById(checkinId);
        if (visit == null) throw new BizException("拜访签到记录不存在: " + checkinId);
        LocalDateTime now = reviewedAt == null ? LocalDateTime.now() : reviewedAt;
        visitMapper.update(null, new LambdaUpdateWrapper<V3Entities.VisitCheckin>()
                .eq(V3Entities.VisitCheckin::getId, checkinId)
                .set(V3Entities.VisitCheckin::getMgrComment, comment)
                .set(V3Entities.VisitCheckin::getMgrCommentAt, now));
        return visit.getCheckinAt() != null && Duration.between(visit.getCheckinAt(), now).toHours() <= 48;
    }

    /** 第十三章 13.2⑤：2 号过程 KPI 初评生成后 48 小时内员工异常举证申诉与 5 号 24:00 锁单（连拿 2 月 D 档触发预警）。 */
    @Transactional
    public V3Entities.DirectKpiAppealReview submitKpiAppealWithin48h(
            String evalMonth, Long promoterId, LocalDateTime draftAt, LocalDateTime submitAt,
            String evidenceUrls, String appealNote
    ) {
        if (Duration.between(draftAt, submitAt).toHours() > 48) {
            throw new BizException("过程KPI申诉超时拦截：须在每月2号初评出炉后 48 小时内提交客观举证，当前已过申诉窗口");
        }
        V3Entities.DirectKpiAppealReview appeal = new V3Entities.DirectKpiAppealReview();
        appeal.setTenantId(1L);
        appeal.setEvalMonth(evalMonth);
        appeal.setPromoterId(promoterId);
        appeal.setRecordType("KPI_APPEAL_48H");
        appeal.setEvidenceUrls(evidenceUrls);
        appeal.setAppealOrReviewNote(appealNote);
        appeal.setAdjustedScoreDelta(BigDecimal.ZERO);
        appeal.setReviewStatus("PENDING_HR_DIRECTOR");
        appeal.setSubmittedAt(submitAt);
        appealMapper.insert(appeal);
        return appeal;
    }

    @Transactional
    public Map<String, Object> lockProcessKpiOnDay5(
            String evalMonth, Long promoterId, String currentKpiGrade, String previousMonthKpiGrade
    ) {
        kpiMapper.update(null, new LambdaUpdateWrapper<V3Entities.DirectMonthlyKpi>()
                .eq(V3Entities.DirectMonthlyKpi::getEvalMonth, evalMonth)
                .eq(V3Entities.DirectMonthlyKpi::getPromoterId, promoterId)
                .set(V3Entities.DirectMonthlyKpi::getLockedAt, LocalDateTime.now()));
        boolean consecutiveDWarning = "D".equalsIgnoreCase(currentKpiGrade) && "D".equalsIgnoreCase(previousMonthKpiGrade);
        return Map.of(
                "evalMonth", evalMonth,
                "promoterId", promoterId,
                "lockedAt", LocalDateTime.now().toString(),
                "consecutiveTwoMonthDWarning", consecutiveDWarning,
                "action", consecutiveDWarning ? "TRIGGER_DEMOTION_OR_PIP_INTERVIEW" : "LOCKED_NORMAL"
        );
    }

    /**
     * 第八章 8.1③：每月 8 号 24:00「争议拆单锁单」服务 —— 局部存疑拆入争议子单挂起，无争议主单照常进 15 号实收解冻。
     */
    @Transactional
    public Map<String, Object> splitDisputeOrdersOnDay8(
            String settleMonth, Long warehouseId, Long contractId,
            int totalOrders, int disputedOrders, BigDecimal disputedAmount, String reason
    ) {
        if (disputedOrders < 0 || disputedOrders > totalOrders) {
            throw new BizException("争议单量不能小于0或超过当月总出库单量");
        }
        int undisputedOrders = totalOrders - disputedOrders;
        Long disputeId = null;
        if (disputedOrders > 0) {
            V3Entities.SettlementDispute d = new V3Entities.SettlementDispute();
            d.setTenantId(1L);
            d.setSettleMonth(settleMonth);
            d.setWarehouseId(warehouseId);
            d.setContractId(contractId);
            d.setDisputedOrders(disputedOrders);
            d.setDisputedAmount(disputedAmount == null ? BigDecimal.ZERO : disputedAmount);
            d.setDisputeReason(StringUtils.hasText(reason) ? reason : "局部异常退件待三方核实");
            d.setDisputeStatus("SPLIT_HOLD_FOR_NEXT_MONTH");
            d.setCreatedAt(LocalDateTime.now());
            disputeMapper.insert(d);
            disputeId = d.getId();
        }
        return Map.of(
                "settleMonth", settleMonth,
                "contractId", contractId,
                "undisputedLockedOrders", undisputedOrders,
                "disputedSplitOrders", disputedOrders,
                "disputeSubOrderId", disputeId == null ? 0L : disputeId,
                "mainBillProceedsToDay15", true
        );
    }

    /**
     * Capture disputed fee bills with their actual source rows. A retry leaves the first snapshot intact.
     * Day 15 still checks receipts for each warehouse and business date independently.
     */
    @Transactional
    public int captureMonthlyBillDisputes(java.time.YearMonth month) {
        return jdbc.update("""
                INSERT INTO crm_settlement_dispute
                    (tenant_id,settle_month,warehouse_id,contract_id,disputed_orders,disputed_amount,dispute_reason,
                     dispute_status,source_bill_id)
                SELECT b.tenant_id,?,b.warehouse_id,b.contract_id,
                       SUM(GREATEST(COALESCE(o.commission_order_count,1),0)),SUM(l.amount),
                       COALESCE(NULLIF(b.dispute_reason,''),'服务费账单待核对'),
                       'SPLIT_HOLD_FOR_NEXT_MONTH',b.id
                FROM crm_service_fee_bill b
                JOIN crm_service_fee_bill_line l ON l.bill_id=b.id AND l.tenant_id=b.tenant_id AND l.deleted=0
                JOIN crm_referral_order o ON o.id=l.referral_order_id AND o.tenant_id=l.tenant_id
                    AND o.source_id=b.contract_id AND o.warehouse_id=b.warehouse_id AND o.source_type=2 AND o.deleted=0
                WHERE b.deleted=0 AND b.status=5 AND b.period_start<=? AND b.period_end>=?
                  AND o.event_time>=? AND o.event_time<?
                  AND EXISTS (SELECT 1 FROM crm_commission_v3_ledger v WHERE v.tenant_id=b.tenant_id
                      AND v.contract_id=b.contract_id AND v.warehouse_id=b.warehouse_id AND v.settle_month=?
                      AND v.hold_status='HOLD_UNPAID' AND v.biz_date=DATE(o.event_time))
                GROUP BY b.tenant_id,b.warehouse_id,b.contract_id,b.id,b.dispute_reason
                ON DUPLICATE KEY UPDATE source_bill_id=VALUES(source_bill_id)
                """, month.toString(), month.atEndOfMonth(), month.atDay(1),
                month.atDay(1).atStartOfDay(), month.plusMonths(1).atDay(1).atStartOfDay(), month.toString());
    }

    /**
     * 第八章 8.1④：每月 15 号 24:00 实收穿透核销 —— 到账则批量解冻 CUSTOMER_PAID，未到账挂起 HOLD_UNPAID 零垫资。
     */
    @Transactional
    public Map<String, Object> runDay15ReceiptPenetration(
            Long contractId, String settleMonth, boolean customerFundsConfirmed, int consecutiveOverdueMonths
    ) {
        if (!customerFundsConfirmed) {
            boolean suspendShipmentAlert = consecutiveOverdueMonths >= 2;
            return Map.of(
                    "contractId", contractId,
                    "settleMonth", settleMonth,
                    "holdStatus", "HOLD_UNPAID",
                    "releasedRows", 0,
                    "platformAdvanceAmount", new BigDecimal("0.00"),
                    "twoMonthOverdueStopShipAlert", suspendShipmentAlert
            );
        }
        int released = dailyAccrualService.releasePaidLedgerForContractMonth(contractId, settleMonth);
        return Map.of(
                "contractId", contractId,
                "settleMonth", settleMonth,
                "holdStatus", "CUSTOMER_PAID",
                "releasedRows", released,
                "platformAdvanceAmount", new BigDecimal("0.00"),
                "twoMonthOverdueStopShipAlert", false
        );
    }

    /**
     * 第八章 8.1⑤⑥ & 附件七 7.3：16~24 号外部企业 6% 增值税专票三大法定品目白名单硬校验 + 外部个人劳务代扣个税分流。
     */
    public Map<String, Object> validateTaxAndInvoiceCompliance(
            String payeeEntityType, Integer vatRatePct, String invoiceItemName, BigDecimal grossPayable
    ) {
        // 收款主体未登记为企业或个人时不估算、不发放，交财务登记后重试
        if (!"ENTERPRISE".equalsIgnoreCase(payeeEntityType) && !"INDIVIDUAL".equalsIgnoreCase(payeeEntityType)) {
            throw new BizException("收款主体未登记：须先登记为企业或个人，才能核对专票与代扣个税");
        }
        if ("ENTERPRISE".equalsIgnoreCase(payeeEntityType)) {
            if (vatRatePct == null || vatRatePct != 6) {
                throw new BizException("专票税率拦截：外部企业主体须开具等额 6% 增值税专用发票");
            }
            if (!StringUtils.hasText(invoiceItemName) || !VALID_6PCT_INVOICE_ITEMS.contains(invoiceItemName.trim())) {
                throw new BizException("专票品目白名单拦截：发票品目须严格限定为 *现代服务*商务辅助服务费 / 招商推广服务费 / 企业管理咨询服务费");
            }
            return Map.of(
                    "payeeEntityType", "ENTERPRISE",
                    "invoiceVerified", true,
                    "withholdingTax", new BigDecimal("0.00"),
                    "netTransferAmount", grossPayable.setScale(2, RoundingMode.HALF_UP)
            );
        }
        // 外部自然人：依法按个人劳务报酬所得预扣预缴个税（严禁无票私账直转）；
        // 同一人同一次发放并入的全部应付款合并作为一次收入
        BigDecimal tax = LaborTaxWithholding.withholding(grossPayable);
        return Map.of(
                "payeeEntityType", "INDIVIDUAL",
                "invoiceVerified", false,
                "withholdingTax", tax,
                "netTransferAmount", grossPayable.subtract(tax).setScale(2, RoundingMode.HALF_UP)
        );
    }

    /**
     * 25~30 日发放的银行摘要（开发手册第十三章财务凭证红线第 3 条）：{@code YYYY年MM月招商业务绩效报酬}。
     * 结算月格式不合法时拒绝生成，不做任何猜测。
     */
    public static String bankTransferMemo(String payMonth) {
        java.time.YearMonth month = java.time.YearMonth.parse(payMonth);
        return String.format("%04d年%02d月招商业务绩效报酬", month.getYear(), month.getMonthValue());
    }

    /**
     * 第八章 8.1⑥⑦ & 附件七 7.3：25~30 号集中发放批次生成（强制标准打款摘要 + 跨月负向冲红净额抵扣，余额<0自动暂停打款）。
     */
    public Map<String, Object> buildCompliantPayoutVoucher(
            String payMonth, Long payeeId, BigDecimal currentPaidAmount, BigDecimal negativeReversalOffset
    ) {
        String[] ym = payMonth.split("-");
        String memo = ym.length == 2
                ? String.format("%s年%s月招商业务绩效报酬", ym[0], ym[1])
                : payMonth + "招商业务绩效报酬";
        for (String bad : FORBIDDEN_PAYOUT_MEMO_WORDS) {
            if (memo.contains(bad)) {
                throw new BizException("财务凭证合规拦截：打款摘要严禁包含受限字眼 " + bad);
            }
        }
        BigDecimal rev = negativeReversalOffset == null ? BigDecimal.ZERO : negativeReversalOffset;
        if (rev.signum() > 0) rev = rev.negate();
        BigDecimal net = currentPaidAmount.add(rev).setScale(2, RoundingMode.HALF_UP);
        boolean paused = net.signum() <= 0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("payMonth", payMonth);
        out.put("payeeId", payeeId);
        out.put("bankTransferMemo", memo);
        out.put("grossPaidPool", currentPaidAmount);
        out.put("reversalOffset", rev);
        out.put("netPayable", paused ? new BigDecimal("0.00") : net);
        out.put("carryOverDeficitNextMonth", paused ? net : new BigDecimal("0.00"));
        out.put("payoutStatus", paused ? "PAUSED_NEGATIVE_CARRYOVER" : "READY_TO_TRANSFER_25_30");
        return out;
    }

    /**
     * V3.1 阶段2：写入持久化 {@code crm_zhiren_outbox} 发件箱（按 messageId 幂等防重，支持 5 日动作账单与 16 日双池提成推送）。
     */
    @Transactional
    public boolean enqueueZhirenOutboxBill(String messageId, String billType, String endpoint, Map<String, Object> payload) {
        return enqueueZhirenOutboxBill(1L, messageId, billType, endpoint, payload);
    }

    private boolean enqueueZhirenOutboxBill(Long tenantId, String messageId, String billType, String endpoint,
                                           Map<String, Object> payload) {
        if (zhirenOutboxMapper == null || !StringUtils.hasText(messageId)) {
            return false;
        }
        Long dup = zhirenOutboxMapper.selectCount(new LambdaQueryWrapper<V3Entities.ZhirenOutbox>()
                .eq(V3Entities.ZhirenOutbox::getMessageId, messageId));
        if (dup != null && dup > 0) {
            return false;
        }
        String json = MktV3PersistenceService.toJson(payload);
        V3Entities.ZhirenOutbox row = new V3Entities.ZhirenOutbox();
        row.setTenantId(tenantId);
        row.setMessageId(messageId);
        row.setBillType(billType);
        row.setEndpoint(endpoint);
        row.setPayloadJson(json);
        row.setHmacSignature(hmacSha256Hex(json, "zhyq-v31-zhiren-outbox"));
        row.setRetryCount(0);
        row.setSyncStatus("QUEUED_RETRY");
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(LocalDateTime.now());
        try {
            zhirenOutboxMapper.insert(row);
            return true;
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            return false;
        }
    }

    /**
     * V3.1 第八章节点⑤：每月 16 日将自聘直营员工（DIRECT_D / DIRECT_M / INTERNAL_BUTLER）
     * 上月已实收解冻（CUSTOMER_PAID）的双池提成按人汇总并幂等写入 {@code crm_zhiren_outbox} 待推「知人」并表发薪。
     */
    @Transactional
    public Map<String, Object> enqueueDay16DirectCommissionBillsToOutbox(String settleMonth) {
        java.time.YearMonth.parse(settleMonth);
        var payees = new java.util.TreeSet<>(java.util.Comparator.comparing(PayrollPayee::tenantId)
                .thenComparing(PayrollPayee::promoterId));
        List<V3Entities.CommissionV3Ledger> candidates = ledgerMapper.selectList(payrollSources(settleMonth));
        if (candidates == null) candidates = List.of();
        for (var row : candidates) {
            if (row.getTenantId() != null && row.getPayeeId() != null && row.getPayeeId() > 0 && row.getAmount() != null) {
                payees.add(new PayrollPayee(row.getTenantId(), row.getPayeeId()));
            }
        }
        int enqueued = 0;
        int heldForOffset = 0;
        for (var payee : payees) {
            List<V3Entities.CommissionV3Ledger> sources;
            if (jdbc == null) {
                sources = candidates.stream().filter(row -> java.util.Objects.equals(row.getTenantId(), payee.tenantId())
                        && java.util.Objects.equals(row.getPayeeId(), payee.promoterId())).toList();
            } else {
                // Serialize the same person across payroll replays; the lock remains through outbox insert and source claims.
                var owners = jdbc.queryForList("SELECT id FROM crm_promoter WHERE id=? AND tenant_id=? AND deleted=0 FOR UPDATE",
                        Long.class, payee.promoterId(), payee.tenantId());
                if (owners.size() != 1) continue;
                sources = ledgerMapper.selectList(payrollSources(settleMonth)
                        .eq(V3Entities.CommissionV3Ledger::getTenantId, payee.tenantId())
                        .eq(V3Entities.CommissionV3Ledger::getPayeeId, payee.promoterId()).last("FOR UPDATE"));
            }
            if (sources.isEmpty()) continue;
            BigDecimal net = sources.stream().map(V3Entities.CommissionV3Ledger::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (net.signum() < 0) {
                heldForOffset++;
                continue;
            }
            if (net.signum() > 0) {
                String tenantPrefix = Long.valueOf(1L).equals(payee.tenantId()) ? "" : payee.tenantId() + "-";
                String msgId = "ZHIREN-COMM-" + tenantPrefix + settleMonth + "-" + payee.promoterId();
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("settleMonth", settleMonth);
                payload.put("promoterId", payee.promoterId());
                String zhirenEmpNo = resolveZhirenEmpNo(payee.tenantId(), payee.promoterId());
                payload.put("zhirenEmpNo", zhirenEmpNo == null ? "" : zhirenEmpNo);
                // 最低工资托底只补一次：5 日动作工资单已按动作费补足的托底，先由本期提成抵扣，提成单只计超出部分
                BigDecimal floorTopupOffset = floorTopupOffset(payee.promoterId(), settleMonth, net);
                payload.put("commissionAmount", net.subtract(floorTopupOffset).setScale(2, RoundingMode.HALF_UP));
                payload.put("floorTopupOffset", floorTopupOffset);
                payload.put("taxType", "PAYROLL_SALARY");
                if (!enqueueZhirenOutboxBill(payee.tenantId(), msgId, "commission-bill",
                        "/api/zhiren/v1/payroll/commission-bill", payload)) continue;
                enqueued++;
            }
            if (jdbc != null) {
                var ids = sources.stream().map(V3Entities.CommissionV3Ledger::getId).toList();
                for (int from = 0; from < ids.size(); from += 500) {
                    var batch = ids.subList(from, Math.min(ids.size(), from + 500));
                    int updated = ledgerMapper.update(null, new LambdaUpdateWrapper<V3Entities.CommissionV3Ledger>()
                            .in(V3Entities.CommissionV3Ledger::getId, batch)
                            .eq(V3Entities.CommissionV3Ledger::getTenantId, payee.tenantId())
                            .apply("payroll_claim_month IS NULL").setSql("payroll_claim_month={0}", settleMonth));
                    if (updated != batch.size()) throw new BizException("计提来源状态已变化，请重新汇总");
                }
            }
        }
        return Map.of("calendarNode", "DAY_16_ZHIREN_COMMISSION_OUTBOX", "settleMonth", settleMonth,
                "directStaffCount", payees.size(), "outboxEnqueued", enqueued, "heldForOffset", heldForOffset);
    }

    /** 动作计件硬校验开关：默认关闭。开启后 16 日提成单先抵扣 5 日已补发的最低工资托底。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.action-guard-enabled:false}")
    private boolean actionGuardEnabled;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.zhyq.park.marketing.action.ActionPieceworkMappers.ActionMonthlyLedgerMapper actionLedgerMapper;

    /**
     * 本期提成中用于抵扣已发托底差额的部分，不超过提成金额，也不超过 5 日已补发的托底差额。
     * 找不到该月动作工资单或开关关闭时不抵扣。
     */
    private BigDecimal floorTopupOffset(Long promoterId, String settleMonth, BigDecimal net) {
        if (!actionGuardEnabled || actionLedgerMapper == null) return BigDecimal.ZERO;
        var ledger = actionLedgerMapper.selectOne(new LambdaQueryWrapper<com.zhyq.park.marketing.action.ActionPieceworkEntities.ActionMonthlyLedger>()
                .eq(com.zhyq.park.marketing.action.ActionPieceworkEntities.ActionMonthlyLedger::getBizMonth, settleMonth)
                .eq(com.zhyq.park.marketing.action.ActionPieceworkEntities.ActionMonthlyLedger::getPromoterId, promoterId)
                .last("limit 1"));
        if (ledger == null || ledger.getFloorTopupAmount() == null || ledger.getFloorTopupAmount().signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return ledger.getFloorTopupAmount().min(net).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private String resolveZhirenEmpNo(Long tenantId, Long promoterId) {
        if (promoterId == null || promoterId <= 0) return null;
        if (trackExtMapper != null) {
            V3Entities.PromoterTrackExt ext = trackExtMapper.selectById(promoterId);
            if (ext != null && (tenantId == null || java.util.Objects.equals(tenantId, ext.getTenantId()))
                    && StringUtils.hasText(ext.getZhirenEmpNo())) {
                return ext.getZhirenEmpNo().trim();
            }
        }
        if (jdbc != null) {
            try {
                List<String> rows = jdbc.queryForList(
                        "SELECT zhiren_emp_no FROM crm_promoter_track_ext WHERE promoter_id=? AND tenant_id=? LIMIT 1",
                        String.class, promoterId, tenantId);
                if (rows != null && !rows.isEmpty() && StringUtils.hasText(rows.get(0))) {
                    return rows.get(0).trim();
                }
            } catch (Exception ignored) {
                // 隔离单测未建表或未 stub 查询时安全回退
            }
        }
        return null;
    }

    private LambdaQueryWrapper<V3Entities.CommissionV3Ledger> payrollSources(String settleMonth) {
        return new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .le(V3Entities.CommissionV3Ledger::getSettleMonth, settleMonth)
                .in(V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID", "REVERSAL")
                .apply("""
                    (crm_commission_v3_ledger.payee_role IN ('DIRECT_D','DIRECT_M','INTERNAL_BUTLER')
                     OR (crm_commission_v3_ledger.payee_role='ANTI_POACH_COMP' AND EXISTS (
                         SELECT 1 FROM crm_promoter_track_ext t
                         WHERE t.promoter_id=crm_commission_v3_ledger.payee_id
                           AND t.tenant_id=crm_commission_v3_ledger.tenant_id
                           AND t.staff_track IN ('INT_D','INT_M'))))
                    """)
                .apply("payroll_claim_month IS NULL")
                .apply(LedgerCutover.payrollSourceCondition(LedgerCutover.parse(ledgerCutoverDate)))
                .apply("""
                    (hold_status='REVERSAL' OR receipt_released_at IS NOT NULL OR NOT EXISTS (
                        SELECT 1 FROM crm_zhiren_outbox z
                        WHERE z.tenant_id=crm_commission_v3_ledger.tenant_id AND z.bill_type='commission-bill'
                          AND z.message_id=CONCAT('ZHIREN-COMM-',
                              IF(crm_commission_v3_ledger.tenant_id=1,'',CONCAT(crm_commission_v3_ledger.tenant_id,'-')),
                              crm_commission_v3_ledger.settle_month,'-',crm_commission_v3_ledger.payee_id)))
                    """);
    }

    private static String hmacSha256Hex(String payload, String secret) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }
}
