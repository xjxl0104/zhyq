package com.zhyq.park.marketing.v3;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 外部个人劳务报酬所得预扣预缴个人所得税（开发手册第八章 25~30 日节点：外部个人依法代扣劳务个税）。
 *
 * <p>按《国家税务总局关于全面实施新个人所得税法若干征管衔接问题的公告》（2018 年第 56 号）与
 * 《个人所得税扣缴申报管理办法（试行）》（2018 年第 61 号）的劳务报酬预扣预缴规则：</p>
 * <ul>
 *   <li>预扣预缴应纳税所得额：每次收入不超过 4,000 元的，减除费用 800 元；4,000 元以上的，减除 20% 的费用。</li>
 *   <li>预扣预缴税额：应纳税所得额不超过 20,000 元的按 20%；超过 20,000 元至 50,000 元的部分按 30%，速算扣除数 2,000 元；
 *       超过 50,000 元的部分按 40%，速算扣除数 7,000 元。</li>
 * </ul>
 *
 * <p>同一人同一次发放并入的全部应付款合并作为一次收入计算。这是预扣预缴，不是年度汇算，
 * 个人次年综合所得汇算时多退少补，系统不处理汇算。</p>
 */
public final class LaborTaxWithholding {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal THRESHOLD_4000 = new BigDecimal("4000");
    private static final BigDecimal THRESHOLD_20000 = new BigDecimal("20000");
    private static final BigDecimal THRESHOLD_50000 = new BigDecimal("50000");

    private LaborTaxWithholding() {}

    /** 预扣计算的各项金额，供申报明细与对账使用；应纳税所得额为 0 时不产生税款。 */
    public record Bracket(BigDecimal taxableIncome, int taxRatePct, BigDecimal quickDeduction, BigDecimal tax) {}

    public static Bracket bracket(BigDecimal income) {
        if (income == null || income.signum() <= 0) {
            return new Bracket(ZERO, 20, BigDecimal.ZERO, ZERO);
        }
        BigDecimal taxable = income.compareTo(THRESHOLD_4000) <= 0
                ? income.subtract(new BigDecimal("800"))
                : income.multiply(new BigDecimal("0.80"));
        if (taxable.signum() <= 0) return new Bracket(ZERO, 20, BigDecimal.ZERO, ZERO);
        taxable = taxable.setScale(2, RoundingMode.HALF_UP);
        BigDecimal rate;
        BigDecimal quickDeduction;
        int ratePct;
        if (taxable.compareTo(THRESHOLD_20000) <= 0) {
            rate = new BigDecimal("0.20");
            ratePct = 20;
            quickDeduction = BigDecimal.ZERO;
        } else if (taxable.compareTo(THRESHOLD_50000) <= 0) {
            rate = new BigDecimal("0.30");
            ratePct = 30;
            quickDeduction = new BigDecimal("2000");
        } else {
            rate = new BigDecimal("0.40");
            ratePct = 40;
            quickDeduction = new BigDecimal("7000");
        }
        BigDecimal tax = taxable.multiply(rate).subtract(quickDeduction).setScale(2, RoundingMode.HALF_UP).max(ZERO);
        return new Bracket(taxable, ratePct, quickDeduction.setScale(2, RoundingMode.HALF_UP), tax);
    }

    /** 每次收入应预扣预缴的劳务报酬个人所得税；收入不大于 0 时不产生税款。 */
    public static BigDecimal withholding(BigDecimal income) {
        return bracket(income).tax();
    }
}
