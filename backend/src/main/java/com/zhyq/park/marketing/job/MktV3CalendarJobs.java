package com.zhyq.park.marketing.job;

import com.zhyq.park.marketing.action.ActionPieceworkService;
import com.zhyq.park.marketing.v3.MktV3CalendarAndTaxOrchestrator;
import com.zhyq.park.marketing.v3.MktV3DailyAccrualService;
import com.zhyq.park.marketing.v3.MktV3OpsSlaAndZhirenGatewayService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Map;

/**
 * V3.1 第八章全域双轨月度总日历与每日双池日结自动调度器。
 *
 * <p>严格对齐《ZHYQ-DEV-MKT-V3.1》CHG-03 裁决时间轴：
 * <ul>
 *   <li>每日 02:30：聚合昨日全量有效出库单执行双池日结（池一折算标单 / 池二真实票数 V_raw × fixed_delta）；</li>
 *   <li>每月 1 日 00:01：仅切换当月预约工分方案（绝不提前拉取云仓评级，避免跨月数据混叠）；</li>
 *   <li>每月 2 日 02:00：上月云仓 S/A/B/C 服务分初评与动作计件初评/15%抽查池调度窗口；</li>
 *   <li>每月 3 日 02:00：上月自拓自接剔除记录与各合同、各仓服务费账单初算；</li>
 *   <li>每月 5 日 23:55：直营动作/过程账单锁单窗口；</li>
 *   <li>每月 8 日 23:55：全国云仓对账锁单拆争议与评级终审窗口；</li>
 *   <li>每月 15 日 24:00：通过实收账单及出库明细核对后解冻；</li>
 *   <li>每月 16 日 09:00：汇总上月自聘直营已实收解冻双池提成并幂等写入 {@code crm_zhiren_outbox} 待推「知人」并表。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "zhyq.marketing.v3.jobs-enabled", havingValue = "true")
public class MktV3CalendarJobs {

    private static final String BUSINESS_ZONE = "Asia/Shanghai";
    private static final ZoneId SHANGHAI = ZoneId.of(BUSINESS_ZONE);

    private final MktV3DailyAccrualService dailyAccrualService;
    private final MktV3CalendarAndTaxOrchestrator calendarOrchestrator;
    private final com.zhyq.park.marketing.finance.MktServiceFeeBillService serviceFeeBills;
    private final com.zhyq.park.marketing.action.S6VerifiedTrueUpService s6TrueUp;

    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.finance-cutover-enabled:false}")
    private boolean financeCutoverEnabled;

    @Autowired(required = false)
    private ActionPieceworkService actionPieceworkService;

    @Autowired(required = false)
    private MktV3OpsSlaAndZhirenGatewayService zhirenGatewayService;

    /** 云仓月度服务分评定开关：默认关闭，开启后 2 日初评、8 日终评才会改写等级与派单开关。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.warehouse-score-eval-enabled:false}")
    private boolean warehouseScoreEvalEnabled;

    @Autowired(required = false)
    private com.zhyq.park.marketing.v3.WarehouseMonthlyScoreService warehouseScoreService;

    /** 自拓自接防套利开关：默认关闭，开启后 3 日 02:00 才生成自拓自接剔除记录。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.self-warehouse-guard-enabled:false}")
    private boolean selfWarehouseGuardEnabled;

    @Autowired(required = false)
    private com.zhyq.park.marketing.v3.SelfWarehouseService selfWarehouseService;

    /** 外部付款开关：默认关闭，开启后 25 日 09:00 才生成外部发放记录。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.external-payout-enabled:false}")
    private boolean externalPayoutEnabled;

    @Autowired(required = false)
    private com.zhyq.park.marketing.v3.ExternalPayoutService externalPayoutService;

    /** 每月 25 日 09:00：为上月已解冻的外部流水生成发放记录；未登记主体、专票对不上或净余额不大于 0 的不发放。 */
    @Scheduled(cron = "0 0 9 25 * ?", zone = BUSINESS_ZONE)
    public void runDay25ExternalPayout() {
        if (!externalPayoutEnabled || externalPayoutService == null) return;
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        Map<String, Object> res = externalPayoutService.prepare(prevMonth, "system");
        log.info("[mkt-v3-job] 25日 09:00 上月 {} 外部发放记录生成完成: {}", prevMonth, res);
    }

    /** 云仓差额履约款开关：默认关闭，开启后 16 日 09:00 才生成履约款付款记录。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.warehouse-payment-enabled:false}")
    private boolean warehousePaymentEnabled;

    @Autowired(required = false)
    private com.zhyq.park.marketing.v3.WarehousePerformancePaymentService warehousePaymentService;

    /** 每月 16 日 09:00：为上月已解冻的云仓履约款生成付款记录；专票对不上或扣除理赔后不大于 0 的不付款。 */
    @Scheduled(cron = "0 0 9 16 * ?", zone = BUSINESS_ZONE)
    public void runDay16WarehousePerformancePayment() {
        if (!warehousePaymentEnabled || warehousePaymentService == null) return;
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        Map<String, Object> res = warehousePaymentService.prepare(prevMonth, "system");
        log.info("[mkt-v3-job] 16日 09:00 上月 {} 云仓差额履约款付款记录生成完成: {}", prevMonth, res);
    }

    /** 换仓到期自动切换开关：默认关闭，开启后每日 00:10 按切换日执行到期的换仓工单。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.relocation-cutover-enabled:false}")
    private boolean relocationCutoverEnabled;

    @Autowired(required = false)
    private com.zhyq.park.marketing.governance.MktScaleBarriersP2Service scaleBarriersService;

    /** 每日 00:10：到了切换日的换仓工单自动把货主承接仓改为新仓。 */
    @Scheduled(cron = "0 10 0 * * ?", zone = BUSINESS_ZONE)
    public void runDueRelocationCutover() {
        if (!relocationCutoverEnabled || scaleBarriersService == null) return;
        Map<String, Object> res = scaleBarriersService.runDueRelocationCutover(LocalDate.now(SHANGHAI));
        log.info("[mkt-v3-job] 换仓到期切换结果: {}", res);
    }

    /** 每日 02:30 执行昨日全量出库单双池日结。 */
    @Scheduled(cron = "0 30 2 * * ?", zone = BUSINESS_ZONE)
    public void runYesterdayDualPoolAccrual() {
        LocalDate yesterday = LocalDate.now(SHANGHAI).minusDays(1);
        Map<String, Object> res = dailyAccrualService.runDailyAccrualBatch(yesterday);
        log.info("[mkt-v3-job] 每日双池日结完成: {}", res);
    }

    /** 云山上午拉取昨日统计后，再重算尚未解冻的昨日台账。 */
    @Scheduled(cron = "0 30 11 * * ?", zone = BUSINESS_ZONE)
    public void refreshYesterdayAfterYunshanSync() {
        runYesterdayDualPoolAccrual();
    }

    @Scheduled(cron = "0 15 12 * * ?", zone = BUSINESS_ZONE)
    public void verifyMatureS6Customers() {
        if (!financeCutoverEnabled) return;
        log.info("[mkt-v3-job] 首月出库定档结果: {}", s6TrueUp.runScheduled(LocalDate.now(SHANGHAI)));
    }

    /** 每月 1 日 00:01：仅切换当月预约工分方案。 */
    @Scheduled(cron = "0 1 0 1 * ?", zone = BUSINESS_ZONE)
    public void runDay1SwitchCommissionPlans() {
        String currentMonth = YearMonth.now(SHANGHAI).toString();
        Map<String, Object> res = calendarOrchestrator.runDay1MonthStart(currentMonth);
        log.info("[mkt-v3-job] 1日 00:01 预约工分方案切换完成: {}", res);
    }

    /** 每月 2 日 02:00：拉取上月完整数据执行云仓 S/A/B/C 初评与动作计件 15% 运营电话抽查池抽取。 */
    @Scheduled(cron = "0 0 2 2 * ?", zone = BUSINESS_ZONE)
    public void runDay2InitialEvaluations() {
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        Map<String, Object> spot = actionPieceworkService == null
                ? Map.of() : actionPieceworkService.generateDay2SpotCheckPool(prevMonth);
        log.info("[mkt-v3-job] 2日 02:00 上月 {} 动作计件15%抽查池完成: {}", prevMonth, spot);
        evaluateWarehouseScores(prevMonth, com.zhyq.park.marketing.v3.WarehouseMonthlyScoreService.STAGE_INITIAL);
    }

    /** 云仓月度服务分评定：仅对已录入评定依据且当月有出库的仓改写等级，其余列入待办。 */
    private void evaluateWarehouseScores(String month, String stage) {
        if (!warehouseScoreEvalEnabled || warehouseScoreService == null) return;
        var outcome = warehouseScoreService.runMonthlyEvaluation(month, stage, null);
        log.info("[mkt-v3-job] {} 云仓服务分{}结果: 已评定 {} 仓，保持终评 {} 仓，待处理 {} 仓：{}",
                month, stage, outcome.evaluated(), outcome.keptFinal(), outcome.pending().size(), outcome.pending());
    }

    /** 每月 3 日 02:00：生成上月自拓自接剔除记录，并初算上月各合同、各仓服务费账单。 */
    @Scheduled(cron = "0 0 2 3 * ?", zone = BUSINESS_ZONE)
    public void runDay3BillPreview() {
        var previous = YearMonth.now(SHANGHAI).minusMonths(1);
        recordSelfWarehouseStatement(previous.toString());
        if (!financeCutoverEnabled) return;
        log.info("[mkt-v3-job] 3日 02:00 对账初算结果: {}", serviceFeeBills.generateV3MonthlyInitial(previous));
    }

    /** 自拓自接剔除记录：按合同、分仓汇总两个池被置零归平台的金额；痕迹无法解析的出库日列入人工核对，不估算。 */
    private void recordSelfWarehouseStatement(String month) {
        if (!selfWarehouseGuardEnabled || selfWarehouseService == null) return;
        var statement = selfWarehouseService.statement(month);
        log.info("[mkt-v3-job] 3日 02:00 {} 自拓自接剔除记录: 合同分仓 {} 组，出库票数 {}，池一置零 {}，池二置零 {}，待人工核对 {} 处",
                month, statement.lines().size(), statement.rawTickets(), statement.zeroedPool1(),
                statement.zeroedPool2(), statement.pendingManualReview());
    }

    /** 每月 5 日 24:00：锁定上月直营动作计件账单并写入知人 Outbox。 */
    @Scheduled(cron = "0 0 0 6 * ?", zone = BUSINESS_ZONE)
    public void runDay5LockDirectBills() {
        if (!financeCutoverEnabled) return;
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        Map<String, Object> locked = actionPieceworkService == null
                ? Map.of() : actionPieceworkService.lockDay5MonthlyActionBillsAndEnqueue(prevMonth, null);
        log.info("[mkt-v3-job] 5日 24:00 上月 {} 直营动作账单锁单并入队知人Outbox完成: {}", prevMonth, locked);
    }

    /** 每月 8 日 24:00：按服务费争议单拆出已记录的争议票，并带当期全部已扣理赔完成云仓评级终评。 */
    @Scheduled(cron = "0 0 0 9 * ?", zone = BUSINESS_ZONE)
    public void runDay8ReconciliationLock() {
        var month = YearMonth.now(SHANGHAI).minusMonths(1);
        if (financeCutoverEnabled) {
            log.info("[mkt-v3-job] 8日 24:00 {} 争议账单拆出 {} 笔", month, calendarOrchestrator.captureMonthlyBillDisputes(month));
        }
        evaluateWarehouseScores(month.toString(), com.zhyq.park.marketing.v3.WarehouseMonthlyScoreService.STAGE_FINAL);
        if (gradeActionService != null) {
            Map<String, Object> grade = gradeActionService.runAfterFinalEvaluation(month.toString(), LocalDate.now(SHANGHAI));
            if (Boolean.TRUE.equals(grade.get("enabled"))) log.info("[mkt-v3-job] 8日 24:00 {} 云仓等级联动结果: {}", month, grade);
        }
    }

    @Autowired(required = false)
    private com.zhyq.park.marketing.governance.WarehouseGradeActionService gradeActionService;

    /** 每月 15 日 24:00：仅解冻对得上已收款凭证及出库明细的上月提成。 */
    @Scheduled(cron = "0 0 0 16 * ?", zone = BUSINESS_ZONE)
    public void runDay15ReceiptPenetration() {
        if (!financeCutoverEnabled) return;
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        log.info("[mkt-v3-job] 15日 24:00 实收穿透结果: {}", dailyAccrualService.releaseConfirmedMonth(prevMonth));
    }

    @Scheduled(cron = "0 0/15 * * * ?", zone = BUSINESS_ZONE)
    public void replayV3Refunds() {
        if (!financeCutoverEnabled) return;
        var result = dailyAccrualService.replayPendingRefunds();
        if (result.get("posted") > 0) log.info("[mkt-v3-job] 跨月退款重算结果: {}", result);
    }

    /** 每月 16 日 09:00：汇总上月自聘直营已实收解冻双池提成写入持久化知人 Outbox。 */
    @Scheduled(cron = "0 0 9 16 * ?", zone = BUSINESS_ZONE)
    public void runDay16EnqueueDirectCommissionOutbox() {
        if (!financeCutoverEnabled) return;
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        Map<String, Object> res = calendarOrchestrator.enqueueDay16DirectCommissionBillsToOutbox(prevMonth);
        log.info("[mkt-v3-job] 16日 09:00 自聘直营双池提成入队知人Outbox完成: {}", res);
    }

    /** V3.1 阶段4：每 15 分钟消费持久化 {@code crm_zhiren_outbox} 待投递账单，支持幂等 ACK 与 5 次失败转死信。 */
    @Scheduled(cron = "0 */15 * * * ?", zone = BUSINESS_ZONE)
    public void runZhirenOutboxDispatchRetry() {
        if (!financeCutoverEnabled || zhirenGatewayService == null) return;
        Map<String, Object> res = zhirenGatewayService.dispatchPendingZhirenOutboxBatch(5);
        int scanned = Integer.parseInt(String.valueOf(res.getOrDefault("scanned", 0)));
        if (scanned > 0) {
            log.info("[mkt-v3-job] 知人Outbox异步投递批次完成: {}", res);
        }
    }
}
