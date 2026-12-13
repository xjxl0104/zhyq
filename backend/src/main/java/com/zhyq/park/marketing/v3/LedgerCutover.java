package com.zhyq.park.marketing.v3;

import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 账本切账日：V3 双池账本与原佣金账本的分界。
 *
 * <p>切账日当天及之后发生的出库订单只进入 V3 双池账本，之前的订单只进入原佣金账本。
 * V3 的出账、实收解冻与并表取行均只处理切账日当天及之后的流水，使一张出库订单只从一个账本付款。
 *
 * <p>系统正式上线前不存在需要留在原佣金账本的历史出库，{@code application.yml} 把切账日固定为 2000-01-01，
 * 实际效果是全部出库自始只进入 V3 双池账本，没有只作影子核算的流水。
 * 未配置切账日时各处判定保持原行为，主仓出库会同时进入两个账本，因此运行环境不得删去这项配置。</p>
 */
public final class LedgerCutover {

    private LedgerCutover() {}

    /** 解析配置值；格式不合法时视为未配置并交由调用方记录。 */
    public static Optional<LocalDate> parse(String configured) {
        if (!StringUtils.hasText(configured)) return Optional.empty();
        try {
            return Optional.of(LocalDate.parse(configured.trim()));
        } catch (java.time.format.DateTimeParseException invalid) {
            return Optional.empty();
        }
    }

    public static boolean valid(String configured) {
        return !StringUtils.hasText(configured) || parse(configured).isPresent();
    }

    /** 业务时间是否落在 V3 账本。未配置切账日时恒为真，保持原行为。 */
    public static boolean onV3Ledger(LocalDateTime eventTime, Optional<LocalDate> cutover) {
        if (cutover.isEmpty()) return true;
        return eventTime != null && !eventTime.toLocalDate().isBefore(cutover.get());
    }

    public static boolean onV3Ledger(LocalDate bizDate, Optional<LocalDate> cutover) {
        if (cutover.isEmpty()) return true;
        return bizDate != null && !bizDate.isBefore(cutover.get());
    }

    /**
     * 并表取行条件：按「有效来源业务日」判断流水归属哪个账本。
     *
     * <p>冲红行的业务日是冲红当天而不是原出库日，若只看自身业务日，
     * 切账日后冲销切账日前影子流水的那笔负数会被并入工资，而对应的正数走的是原佣金账本，造成少发。
     * 因此冲红行以被冲原行的业务日为准；原行缺失时该行不并表，交人工核对。
     */
    public static String payrollSourceCondition(Optional<LocalDate> cutover) {
        if (cutover.isEmpty()) return "1=1";
        return String.format("""
                (CASE WHEN crm_commission_v3_ledger.reversal_of_id IS NULL THEN crm_commission_v3_ledger.biz_date
                      ELSE (SELECT o.biz_date FROM crm_commission_v3_ledger o
                            WHERE o.id=crm_commission_v3_ledger.reversal_of_id)
                 END)>='%s'""", cutover.get());
    }
}
