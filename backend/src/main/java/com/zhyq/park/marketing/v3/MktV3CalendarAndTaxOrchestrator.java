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
     * 第十三章表 13.1 精确字节级过程 KPI 评分器（自聘业务 D1~D5）：
     * 1. 有效客户拜访 >=20 家次（40分，同客同日仅计1次，每少1次扣2分）；
     * 2. 系统商机 30min 首响率 100%（15分）+ 月度新建有效商机 >=10 个（20分）= 35分；
     * 3. 精准报价/带看 >=5 家（15分）+ 实名新拓外部 P1 >=2 人（10分）= 25分；
     * 飞单/造假一票否决直接 0 分 D 档。
     */
    public V3DirectKpiAndHrEngine.MonthlyKpiResult evaluateExactDirectDProcessKpi(
            int distinctValidVisits,
            BigDecimal firstResponse30mRatePct,
            int monthlyNewValidLeads,
            int monthlyQuoteOrShowings,
            int monthlyVerifiedNewP1,
            boolean flyOrderOrFakeCheckinVeto
    ) {
        if (flyOrderOrFakeCheckinVeto) {
            return new V3DirectKpiAndHrEngine.MonthlyKpiResult(
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "D", BigDecimal.ZERO, Map.of("veto", true));
        }
        int missingVisits = Math.max(0, 20 - distinctValidVisits);
        BigDecimal s1 = BigDecimal.valueOf(Math.max(0, 40 - missingVisits * 2)).setScale(2, RoundingMode.HALF_UP);

        BigDecimal respPart = firstResponse30mRatePct.min(new BigDecimal("100"))
                .multiply(new BigDecimal("0.15")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal leadPart = BigDecimal.valueOf(Math.min(10, Math.max(0, monthlyNewValidLeads)))
                .multiply(new BigDecimal("2.00")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal s2 = respPart.add(leadPart);

        BigDecimal showPart = BigDecimal.valueOf(Math.min(5, Math.max(0, monthlyQuoteOrShowings)))
                .multiply(new BigDecimal("3.00")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal p1Part = BigDecimal.valueOf(Math.min(2, Math.max(0, monthlyVerifiedNewP1)))
                .multiply(new BigDecimal("5.00")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal s3 = showPart.add(p1Part);

        BigDecimal total = s1.add(s2).add(s3);
        return gradeProcessScore(s1, s2, s3, total);
    }

    /**
     * 第十三章表 13.1 精确字节级过程 KPI 评分器（直营经理 M1~M5）：
     * 1. 重点大客师徒联合陪访 >=8 次（35分）；
     * 2. 全组商机 30min 首响率 >=95%（20分）+ 团队拜访日报 48h 内批阅率 >=90%（20分）= 40分；
     * 3. 团队成员破零率 >=75%（15分）+ 团队零违规客诉风控（10分）= 25分。
     */
    public V3DirectKpiAndHrEngine.MonthlyKpiResult evaluateExactManagerMProcessKpi(
            int coVisitConfirmedCount,
            BigDecimal teamFirstResp30mRatePct,
            BigDecimal review48hRatePct,
            BigDecimal memberNonZeroRatePct,
            int teamValidViolationCount,
            boolean flyOrderVeto
    ) {
        if (flyOrderVeto) {
            return new V3DirectKpiAndHrEngine.MonthlyKpiResult(
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "D", BigDecimal.ZERO, Map.of("veto", true));
        }
        BigDecimal s1 = BigDecimal.valueOf(Math.min(8, Math.max(0, coVisitConfirmedCount)))
                .multiply(new BigDecimal("4.375")).setScale(2, RoundingMode.HALF_UP);

        BigDecimal slaPart = teamFirstResp30mRatePct.compareTo(new BigDecimal("95")) >= 0
                ? new BigDecimal("20.00")
                : teamFirstResp30mRatePct.multiply(new BigDecimal("20")).divide(new BigDecimal("95"), 2, RoundingMode.HALF_UP);
        BigDecimal revPart = review48hRatePct.compareTo(new BigDecimal("90")) >= 0
                ? new BigDecimal("20.00")
                : review48hRatePct.multiply(new BigDecimal("15")).divide(new BigDecimal("90"), 2, RoundingMode.HALF_UP);
        BigDecimal s2 = slaPart.add(revPart);

        BigDecimal breakZeroPart = memberNonZeroRatePct.compareTo(new BigDecimal("75")) >= 0
                ? new BigDecimal("15.00")
                : memberNonZeroRatePct.multiply(new BigDecimal("15")).divide(new BigDecimal("75"), 2, RoundingMode.HALF_UP);
        BigDecimal riskPart = teamValidViolationCount == 0 ? new BigDecimal("10.00") : BigDecimal.ZERO;
        BigDecimal s3 = breakZeroPart.add(riskPart);

        BigDecimal total = s1.add(s2).add(s3);
        return gradeProcessScore(s1, s2, s3, total);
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
        // 外部自然人：依法按个人劳务报酬所得代扣代缴个税（严禁无票私账直转）
        BigDecimal taxableIncome = grossPayable.compareTo(new BigDecimal("4000")) <= 0
                ? grossPayable.subtract(new BigDecimal("800")).max(BigDecimal.ZERO)
                : grossPayable.multiply(new BigDecimal("0.80"));
        BigDecimal tax = taxableIncome.multiply(new BigDecimal("0.20")).setScale(2, RoundingMode.HALF_UP);
        return Map.of(
                "payeeEntityType", "INDIVIDUAL",
                "invoiceVerified", false,
                "withholdingTax", tax,
                "netTransferAmount", grossPayable.subtract(tax).setScale(2, RoundingMode.HALF_UP)
        );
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

    private static V3DirectKpiAndHrEngine.MonthlyKpiResult gradeProcessScore(
            BigDecimal s1, BigDecimal s2, BigDecimal s3, BigDecimal total
    ) {
        String grade;
        BigDecimal coeff;
        if (total.compareTo(new BigDecimal("90")) >= 0) {
            grade = "A"; coeff = new BigDecimal("1.00");
        } else if (total.compareTo(new BigDecimal("75")) >= 0) {
            grade = "B"; coeff = new BigDecimal("0.85");
        } else if (total.compareTo(new BigDecimal("60")) >= 0) {
            grade = "C"; coeff = new BigDecimal("0.60");
        } else {
            grade = "D"; coeff = BigDecimal.ZERO;
        }
        return new V3DirectKpiAndHrEngine.MonthlyKpiResult(s1, s2, s3, total, grade, coeff, Map.of());
    }
}
