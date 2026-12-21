package com.zhyq.park.energy.service;

import com.zhyq.park.energy.entity.EngLateFeeConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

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
}
