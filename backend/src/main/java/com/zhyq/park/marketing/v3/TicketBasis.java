package com.zhyq.park.marketing.v3;

import com.zhyq.park.marketing.entity.MktReferralOrder;

/**
 * 出库单、票、件的统一取数口径（开发手册 STD-00 与审计口径②）。
 *
 * <p>一单两包五件分别记 1 个出库单、2 票、5 件：池一按唯一有效出库单折算，池二按票数核算，件数只用于服务费与仓成本，
 * 任何出库量都不得拿件数兜底。</p>
 *
 * <p>两种口径：</p>
 * <ul>
 *   <li>{@link #LEGACY}：单数与票数都取计佣单量 {@code commission_order_count}（缺失按 1），与历史行为一致。</li>
 *   <li>{@link #PACKAGE}：ERP 逐单出库的单数记 1、票数取包裹数 {@code packages}；云山发货量汇总单（单号 YS- 前缀）
 *       一条代表 N 票且没有逐单数据，单数与票数仍取计佣单量。包裹数缺失的行没有拆分依据，同样保持原取数。</li>
 * </ul>
 *
 * <p>Java 与 SQL 两套表达式必须保持等价，日结、实收解冻与退款重放都只从这里取口径。</p>
 */
public final class TicketBasis {

    /** 单数与票数都取计佣单量。 */
    public static final String LEGACY = "COMMISSION_ORDER_COUNT";

    /** ERP 逐单出库：单数记 1，票数取包裹数。 */
    public static final String PACKAGE = "PACKAGE";

    private static final String YUNSHAN_PREFIX = "YS-";

    private TicketBasis() {}

    public static boolean isPackage(String basis) {
        return PACKAGE.equals(basis);
    }

    /** 出库单数：池一的折算基数。 */
    public static int orders(MktReferralOrder order, boolean byPackage) {
        return perOrderWithPackages(order, byPackage) ? 1 : legacy(order);
    }

    /** 票数：池二的核算基数。 */
    public static int tickets(MktReferralOrder order, boolean byPackage) {
        return perOrderWithPackages(order, byPackage) ? Math.max(0, order.getPackages()) : legacy(order);
    }

    /** 出库单数的 SQL 表达式；{@code alias} 为订单表别名（含结尾的点，可空）。 */
    public static String ordersSql(String alias, boolean byPackage) {
        return perOrderCase(alias, byPackage, "1");
    }

    /** 票数的 SQL 表达式；{@code alias} 为订单表别名（含结尾的点，可空）。 */
    public static String ticketsSql(String alias, boolean byPackage) {
        return perOrderCase(alias, byPackage, alias + "packages");
    }

    private static String perOrderCase(String alias, boolean byPackage, String perOrderValue) {
        if (!byPackage) return legacySql(alias);
        return "(CASE WHEN COALESCE(" + alias + "source_no,'') NOT LIKE 'YS-%' AND COALESCE(" + alias + "packages,0)>0"
                + " THEN " + perOrderValue + " ELSE " + legacySql(alias) + " END)";
    }

    private static String legacySql(String alias) {
        return "COALESCE(" + alias + "commission_order_count, 1)";
    }

    private static boolean perOrderWithPackages(MktReferralOrder order, boolean byPackage) {
        return byPackage && order != null && order.getPackages() != null && order.getPackages() > 0
                && (order.getSourceNo() == null || !order.getSourceNo().startsWith(YUNSHAN_PREFIX));
    }

    private static int legacy(MktReferralOrder order) {
        if (order == null) return 0;
        Integer count = order.getCommissionOrderCount();
        return count == null ? 1 : count;
    }
}
