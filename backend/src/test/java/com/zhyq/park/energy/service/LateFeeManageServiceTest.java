package com.zhyq.park.energy.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.energy.entity.EngLateFeeConfig;
import com.zhyq.park.energy.entity.LeaseContract;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.entity.LeaseFeePeriod;
import com.zhyq.park.energy.entity.NoticeHeaderProfile;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LateFeeManageServiceTest {

    @Test
    void calculatesDynamicLateFeeAndWarningStagesAccurately() {
        BigDecimal totalDue = new BigDecimal("100000.00");
        BigDecimal arrears = new BigDecimal("100000.00");
        BigDecimal dailyRate = new BigDecimal("0.000500"); // 万分之五 = 50元/天
        LocalDate due = LocalDate.of(2026, 11, 30);

        // 超期第1天：催款函阶段，动态滞纳金 = 50.00
        var day1 = LateFeeManageService.calculateLateFee(
                totalDue, arrears, due, LocalDate.of(2026, 12, 1),
                dailyRate, 1, 7, 0, EngLateFeeConfig.BASIS_ARREARS, false, false);
        assertEquals(1, day1.overdueDays());
        assertEquals(new BigDecimal("50.00"), day1.dailyIncrement());
        assertEquals(new BigDecimal("50.00"), day1.effectiveLateFee());
        assertEquals(LateFeeManageService.STAGE_REMINDER, day1.stage());

        // 延误第7天：滞纳金通知函阶段，动态滞纳金 = 350.00
        var day7 = LateFeeManageService.calculateLateFee(
                totalDue, arrears, due, LocalDate.of(2026, 12, 7),
                dailyRate, 1, 7, 0, EngLateFeeConfig.BASIS_ARREARS, false, false);
        assertEquals(7, day7.overdueDays());
        assertEquals(new BigDecimal("350.00"), day7.effectiveLateFee());
        assertEquals(LateFeeManageService.STAGE_PENALTY, day7.stage());

        // 手动消除：保留原计算快照但当前应收滞纳金归零
        var waived = LateFeeManageService.calculateLateFee(
                totalDue, arrears, due, LocalDate.of(2026, 12, 7),
                dailyRate, 1, 7, 0, EngLateFeeConfig.BASIS_ARREARS, true, false);
        assertEquals(new BigDecimal("350.00"), waived.calculatedLateFee());
        assertEquals(new BigDecimal("0.00"), waived.effectiveLateFee());
        assertEquals(LateFeeManageService.STAGE_WAIVED, waived.stage());
    }

    @Test
    void supportsPartialPaymentAndSettledReceiptRecords() {
        BigDecimal totalDue = new BigDecimal("80000.00");
        BigDecimal partialArrears = new BigDecimal("20000.00");
        BigDecimal dailyRate = new BigDecimal("0.000500");
        LocalDate due = LocalDate.of(2026, 11, 30);

        // 部分缴费后按欠费本金 20,000 计息（10元/天 × 10天 = 100.00）
        var partial = LateFeeManageService.calculateLateFee(
                totalDue, partialArrears, due, LocalDate.of(2026, 12, 10),
                dailyRate, 1, 7, 0, EngLateFeeConfig.BASIS_ARREARS, false, false);
        assertEquals(new BigDecimal("10.00"), partial.dailyIncrement());
        assertEquals(new BigDecimal("100.00"), partial.effectiveLateFee());

        // 已上传回执结清：锁定在回执上传日，不再产生新滞纳金
        var settled = LateFeeManageService.calculateLateFee(
                totalDue, BigDecimal.ZERO, due, LocalDate.of(2026, 12, 5),
                dailyRate, 1, 7, 0, EngLateFeeConfig.BASIS_ARREARS, false, true);
        assertEquals(5, settled.overdueDays());
        assertEquals(new BigDecimal("0.00"), settled.effectiveLateFee());
        assertEquals(LateFeeManageService.STAGE_SETTLED, settled.stage());
    }

    @Test
    void resolvesContractCollectionTimingDueDateForXinchenAndYunshan() {
        // 鑫晨：当月30日前收取下个月租金 -> 2026-11 截止日应为 2026-10-30（2026-12-26 计逾期 57 天）
        LocalDate xinchenNov = LeaseFeeCalculator.resolveContractDueDate(YearMonth.of(2026, 11), "当月30日前收取下个月租金");
        assertEquals(LocalDate.of(2026, 10, 30), xinchenNov);

        // 2月不足30天时自动收敛到2月28日
        LocalDate xinchenMar = LeaseFeeCalculator.resolveContractDueDate(YearMonth.of(2026, 3), "当月30日前收取下个月租金");
        assertEquals(LocalDate.of(2026, 2, 28), xinchenMar);

        // 2027-01 截止日为 2026-12-30
        LocalDate changtaiJan = LeaseFeeCalculator.resolveContractDueDate(YearMonth.of(2027, 1), "当月30日前收取下个月租金");
        assertEquals(LocalDate.of(2026, 12, 30), changtaiJan);

        // 云山：当月13号前缴纳当月租金 -> 2026-11 截止日为 2026-11-13
        LocalDate yunshanNov = LeaseFeeCalculator.resolveContractDueDate(YearMonth.of(2026, 11), "当月13号前缴纳当月租金");
        assertEquals(LocalDate.of(2026, 11, 13), yunshanNov);

        // 多合同优先选取正式非「待确认」的多数收款时点
        LeaseContract c1 = new LeaseContract();
        c1.setUnitName("第二层");
        c1.setCollectionTiming("当月13号前缴纳当月租金");
        LeaseContract c2 = new LeaseContract();
        c2.setUnitName("首层B区");
        c2.setCollectionTiming("暂按当月30日前收取下个月租金（待确认）");
        assertEquals("当月13号前缴纳当月租金",
                LeaseFeeCalculator.pickTenantCollectionTiming(List.of(c1, c2), "第二层、首层B区"));
        assertEquals("暂按当月30日前收取下个月租金（待确认）",
                LeaseFeeCalculator.pickTenantCollectionTiming(List.of(c1, c2), "首层B区"));

        // resolveDueDate：无租户定制抬头时，合同约定(2026-10-30)优先于账期默认月末(2026-11-30)
        LateFeeManageService svc = new LateFeeManageService(
                null, null, null, null, null, null, null, null, null, null, null, new ObjectMapper());
        var dueInfo = svc.resolveDueDate("2026-11", null, null, xinchenNov, LocalDate.of(2026, 11, 30), true);
        assertEquals(LocalDate.of(2026, 10, 30), dueInfo.date());
        assertEquals("合同约定", dueInfo.source());

        // 若单张通知单抬头仅复制了账期默认月末 2026-11-30，不应覆盖合同约定 2026-10-30
        var copiedDefault = svc.resolveDueDate("2026-11", "{\"dueDate\":\"2026-11-30\"}", null,
                xinchenNov, LocalDate.of(2026, 11, 30), true);
        assertEquals(LocalDate.of(2026, 10, 30), copiedDefault.date());

        // 若单张通知单显式改过其他截止日（如 2026-11-15），则单张通知单抬头优先
        var customNotice = svc.resolveDueDate("2026-11", "{\"dueDate\":\"2026-11-15\"}", null,
                xinchenNov, LocalDate.of(2026, 11, 30), true);
        assertEquals(LocalDate.of(2026, 11, 15), customNotice.date());
        assertEquals("通知单抬头", customNotice.source());
    }

    @Test
    void tenantHeaderProfileDoesNotLockIssueDateAcrossMonths() {
        NoticeHeaderProfileService svc = new NoticeHeaderProfileService(
                null, null, null, null, null, new ObjectMapper());
        LeaseFeePeriod period = new LeaseFeePeriod();
        period.setPeriod("2027-01");
        period.setNoticePrefix("DIPARK");
        period.setIssueDate(LocalDate.of(2026, 12, 26));

        LeaseFeeNotice notice = new LeaseFeeNotice();
        notice.setFeeCategory("RENT");
        notice.setNoticeNo("DIPARK-ZJ-202701-02");

        NoticeHeaderProfile profile = new NoticeHeaderProfile();
        profile.setIssueDate(LocalDate.of(2026, 12, 2));
        profile.setIssueMonthOffset(-1);
        profile.setIssueDay(2);
        profile.setDueDate(LocalDate.of(2026, 12, 30));
        profile.setDueMonthOffset(-1);
        profile.setDueDay(30);

        svc.applyToLeaseNotice(period, notice, profile);
        assertNotNull(notice.getHeaderOverrideJson());
        assertTrue(notice.getHeaderOverrideJson().contains("\"dueDate\":\"2026-12-30\""));
        assertFalse(notice.getHeaderOverrideJson().contains("issueDate"),
                "定制抬头不应跨月注入旧开具日期，避免覆盖账期开单当天");
    }
}
