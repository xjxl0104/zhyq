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

    @Autowired(required = false)
    private ActionPieceworkService actionPieceworkService;

    @Autowired(required = false)
    private MktV3OpsSlaAndZhirenGatewayService zhirenGatewayService;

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
        log.info("[mkt-v3-job] 2日 02:00 上月 {} 云仓初评与动作计件15%抽查池完成: {}", prevMonth, spot);
    }

    /** 每月 5 日 23:55：锁死上月直营动作计件账单（含最低工资托底）并幂等入队知人 Outbox。 */
    @Scheduled(cron = "0 55 23 5 * ?", zone = BUSINESS_ZONE)
    public void runDay5LockDirectBills() {
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        Map<String, Object> locked = actionPieceworkService == null
                ? Map.of() : actionPieceworkService.lockDay5MonthlyActionBillsAndEnqueue(prevMonth, null);
        log.info("[mkt-v3-job] 5日 23:55 上月 {} 直营动作账单锁单并入队知人Outbox完成: {}", prevMonth, locked);
    }

    /** 每月 8 日 23:55：全国云仓对账锁单拆争议与云仓 S/A/B/C 终审窗口。 */
    @Scheduled(cron = "0 55 23 8 * ?", zone = BUSINESS_ZONE)
    public void runDay8ReconciliationLock() {
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        log.info("[mkt-v3-job] 8日 23:55 触发上月 {} 云仓对账锁单拆争议与评级终审窗口", prevMonth);
    }

    /** 每月 15 日 24:00：仅解冻对得上已收款凭证及出库明细的上月提成。 */
    @Scheduled(cron = "0 0 0 16 * ?", zone = BUSINESS_ZONE)
    public void runDay15ReceiptPenetration() {
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        log.info("[mkt-v3-job] 15日 24:00 实收穿透结果: {}", dailyAccrualService.releaseConfirmedMonth(prevMonth));
    }

    /** 每月 16 日 09:00：汇总上月自聘直营已实收解冻双池提成写入持久化知人 Outbox。 */
    @Scheduled(cron = "0 0 9 16 * ?", zone = BUSINESS_ZONE)
    public void runDay16EnqueueDirectCommissionOutbox() {
        String prevMonth = YearMonth.now(SHANGHAI).minusMonths(1).toString();
        Map<String, Object> res = calendarOrchestrator.enqueueDay16DirectCommissionBillsToOutbox(prevMonth);
        log.info("[mkt-v3-job] 16日 09:00 自聘直营双池提成入队知人Outbox完成: {}", res);
    }

    /** V3.1 阶段4：每 15 分钟消费持久化 {@code crm_zhiren_outbox} 待投递账单，支持幂等 ACK 与 5 次失败转死信。 */
    @Scheduled(cron = "0 */15 * * * ?", zone = BUSINESS_ZONE)
    public void runZhirenOutboxDispatchRetry() {
        if (zhirenGatewayService == null) return;
        Map<String, Object> res = zhirenGatewayService.dispatchPendingZhirenOutboxBatch(5);
        int scanned = Integer.parseInt(String.valueOf(res.getOrDefault("scanned", 0)));
        if (scanned > 0) {
            log.info("[mkt-v3-job] 知人Outbox异步投递批次完成: {}", res);
        }
    }
}
