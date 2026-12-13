package com.zhyq.park.marketing.v3;

import com.zhyq.park.marketing.entity.MktReferralOrder;

/**
 * 出库量的统一取数口径（两池统一按出库单核算）。
 *
 * <p>出库单、票、件是三个不同的数：出库单按唯一出库单号计，同一出库单拆成多个包裹仍计 1 单；票按独立快递面单计；件是包裹内的商品件数。
 * 业务口径确认为两池统一按出库单核算，包裹数与商品件数都不参与出库量，任何情况下都不得拿件数兜底。</p>
 *
 * <p>两种口径：</p>
 * <ul>
 *   <li>{@link #COMMISSION_ORDER_COUNT}：取计佣单量 {@code commission_order_count}（缺失按 1），与历史行为一致。</li>
 *   <li>{@link #UNIQUE_OUTBOUND_ORDER}：ERP 逐单出库的一条唯一出库单号计 1 单。云山发货量汇总单（单号 YS- 前缀）一条代表多票且没有逐单数据，
 *       仍取计佣单量；包裹数缺失的行无法确认是否逐单推送，同样保持原取数。</li>
 * </ul>
 *
 * <p>Java 与 SQL 两套表达式必须保持等价，日结、实收解冻与退款重放都只从这里取口径。</p>
 */
public final class OrderBasis {

    /** 取计佣单量。 */
    public static final String COMMISSION_ORDER_COUNT = "COMMISSION_ORDER_COUNT";

    /** ERP 逐单出库：一条唯一出库单号计 1 单。 */
    public static final String UNIQUE_OUTBOUND_ORDER = "UNIQUE_OUTBOUND_ORDER";

    private static final String YUNSHAN_PREFIX = "YS-";

    private OrderBasis() {}

    public static boolean isUniqueOrder(String basis) {
        return UNIQUE_OUTBOUND_ORDER.equals(basis);
    }

    /** 一条出库记录折合的出库单数：池一折算与池二溢价的共同基数。 */
    public static int count(MktReferralOrder order, boolean byUniqueOrder) {
        return perOrderPushed(order, byUniqueOrder) ? 1 : legacy(order);
    }

    /** 出库单数的 SQL 表达式；{@code alias} 为订单表别名（含结尾的点，可空）。 */
    public static String countSql(String alias, boolean byUniqueOrder) {
        String legacy = legacySql(alias);
        if (!byUniqueOrder) return legacy;
        return "(CASE WHEN COALESCE(" + alias + "source_no,'') NOT LIKE 'YS-%' AND COALESCE(" + alias + "packages,0)>0"
                + " THEN 1 ELSE " + legacy + " END)";
    }

    private static String legacySql(String alias) {
        return "COALESCE(" + alias + "commission_order_count, 1)";
    }

    private static boolean perOrderPushed(MktReferralOrder order, boolean byUniqueOrder) {
        return byUniqueOrder && order != null && order.getPackages() != null && order.getPackages() > 0
                && (order.getSourceNo() == null || !order.getSourceNo().startsWith(YUNSHAN_PREFIX));
    }

    private static int legacy(MktReferralOrder order) {
        if (order == null) return 0;
        Integer count = order.getCommissionOrderCount();
        return count == null ? 1 : count;
    }
}
