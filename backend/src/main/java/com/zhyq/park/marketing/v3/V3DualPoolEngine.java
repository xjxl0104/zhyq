package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全国云仓供应链调度与招商绩效系统 V3.0 核心双池精算引擎（纯函数 · 0.01 元分位守恒）。
 *
 * <p>严格对齐《ZHYQ-DEV-MKT-V3.0》第四、五、十一、十二章：
 * <ul>
 *   <li>大件重货仓标单折算：{@code V_day = round(V_raw * std_order_factor)}，系数范围 [1.00, 5.00]；</li>
 *   <li>一单主签·全国多仓合并累进：前 5,000 单 0.15 元/单 + 超出部分 0.10 元/单，按分仓单量占比分摊，尾差归最大单量仓；</li>
 *   <li>外部 P0~P4 双池：直辖 P4 按 13%台净+2%归口+15%P0+70%团队；新立 P4 按 10%台净+2%归口+8%单层孵化+15%P0+65%团队；</li>
 *   <li>公海线索折算：{@code k_src = 0.50} 仅折算外部池一基础池，池二超额议价 Δ 与 P0 15% 恒定不折半；</li>
 *   <li>自聘四场景：系统单 20%(16+4)、地推 40%(33+7)、直带散客 P1(池一8%+49% / 池二35%P1+10%带教D7+M3)、归口外部 P4(2%+2%Δ)。</li>
 * </ul>
 */
public final class V3DualPoolEngine {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal TIER1_LIMIT = new BigDecimal("5000");
    private static final BigDecimal RATE_TIER1 = new BigDecimal("0.15");
    private static final BigDecimal RATE_TIER2 = new BigDecimal("0.10");

    private V3DualPoolEngine() {
    }

    /** 大件重货仓标单折算（系数 1.00 ~ 5.00）。 */
    public static int calcConvertedOrders(int rawOrders, BigDecimal stdOrderFactor) {
        if (rawOrders < 0) {
            throw new BizException("有效出库单量不能为负数");
        }
        BigDecimal factor = stdOrderFactor == null ? BigDecimal.ONE : stdOrderFactor;
        if (factor.compareTo(BigDecimal.ONE) < 0 || factor.compareTo(new BigDecimal("5.00")) > 0) {
            throw new BizException("标单折算系数须在 1.00 ~ 5.00 之间");
        }
        return BigDecimal.valueOf(rawOrders).multiply(factor).setScale(0, RoundingMode.HALF_UP).intValueExact();
    }

    /** 分段超额累进池一日总额：B_day = min(V, 5000)*0.15 + max(0, V-5000)*0.10。 */
    public static BigDecimal calcProgressivePool1(int stdOrders) {
        if (stdOrders <= 0) {
            return ZERO;
        }
        BigDecimal v = BigDecimal.valueOf(stdOrders);
        BigDecimal tier1 = v.min(TIER1_LIMIT).multiply(RATE_TIER1);
        BigDecimal tier2 = v.subtract(TIER1_LIMIT).max(BigDecimal.ZERO).multiply(RATE_TIER2);
        return round2(tier1.add(tier2));
    }

    /**
     * 1份主合同·全国多仓合并折算单量算 5,000 单累进，再按各分仓单量占比分摊池一 B_i（分位尾差归当日最大单量分仓）。
     */
    public static Map<Long, BigDecimal> allocateMultiWarehousePool1(Map<Long, Integer> warehouseStdOrders) {
        Map<Long, BigDecimal> result = new LinkedHashMap<>();
        if (warehouseStdOrders == null || warehouseStdOrders.isEmpty()) {
            return result;
        }
        int totalOrders = 0;
        Long maxWhId = null;
        int maxOrders = -1;
        for (Map.Entry<Long, Integer> e : warehouseStdOrders.entrySet()) {
            int ord = Math.max(0, e.getValue() == null ? 0 : e.getValue());
            totalOrders += ord;
            if (ord > maxOrders || (ord == maxOrders && (maxWhId == null || e.getKey() < maxWhId))) {
                maxOrders = ord;
                maxWhId = e.getKey();
            }
        }
        BigDecimal totalPool1 = calcProgressivePool1(totalOrders);
        if (totalOrders == 0 || totalPool1.signum() == 0) {
            warehouseStdOrders.keySet().forEach(k -> result.put(k, ZERO));
            return result;
        }
        BigDecimal allocated = ZERO;
        BigDecimal totBd = BigDecimal.valueOf(totalOrders);
        for (Map.Entry<Long, Integer> e : warehouseStdOrders.entrySet()) {
            int ord = Math.max(0, e.getValue() == null ? 0 : e.getValue());
            BigDecimal share = round2(totalPool1.multiply(BigDecimal.valueOf(ord)).divide(totBd, 6, RoundingMode.HALF_UP));
            result.put(e.getKey(), share);
            allocated = allocated.add(share);
        }
        BigDecimal diff = totalPool1.subtract(allocated);
        if (diff.signum() != 0 && maxWhId != null) {
            result.put(maxWhId, round2(result.get(maxWhId).add(diff)));
        }
        return result;
    }

    /** 附表 5.2A：全部 8 种外部项目协同形态默认建议权重（%，总和=100，出资源者拿大头）。 */
    public static Map<String, BigDecimal> defaultTeamWeights(String topology) {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        String code = topology == null ? "P4_P1" : topology.trim().toUpperCase();
        switch (code) {
            case "P4_SOLO" -> m.put("P4", bd("100"));
            case "P4_P1" -> { m.put("P1", bd("70")); m.put("P4", bd("30")); }
            case "P4_P2" -> { m.put("P2", bd("75")); m.put("P4", bd("25")); }
            case "P4_P3" -> { m.put("P3", bd("80")); m.put("P4", bd("20")); }
            case "P4_P2_P1" -> { m.put("P1", bd("60")); m.put("P2", bd("20")); m.put("P4", bd("20")); }
            case "P4_P3_P1" -> { m.put("P1", bd("60")); m.put("P3", bd("20")); m.put("P4", bd("20")); }
            case "P4_P3_P2" -> { m.put("P2", bd("65")); m.put("P3", bd("15")); m.put("P4", bd("20")); }
            case "P4_P3_P2_P1" -> { m.put("P1", bd("55")); m.put("P2", bd("10")); m.put("P3", bd("15")); m.put("P4", bd("20")); }
            default -> throw new BizException("未知项目协同形态编码: " + topology);
        }
        return m;
    }

    /** V3.1 CHG-02：8 种外部项目协同形态下，池二 10%Δ 督导岗唯一归属（永远发给主拓岗最近一位直接上级；P4 单岗返回 null 归平台）。 */
    public static String resolvePool2SupervisorRole(String topology) {
        String code = topology == null ? "P4_P1" : topology.trim().toUpperCase();
        return switch (code) {
            case "P4_SOLO" -> null;
            case "P4_P1", "P4_P2", "P4_P3" -> "P4";
            case "P4_P3_P1", "P4_P3_P2" -> "P3";
            case "P4_P2_P1", "P4_P3_P2_P1" -> "P2";
            default -> throw new BizException("未知项目协同形态编码: " + topology);
        };
    }

    public record ExternalSplitInput(
            int stdOrders,
            int rawOrders,
            BigDecimal stdPrice,
            BigDecimal dealPrice,
            boolean spinOffNewP4,
            boolean mentorSideActive,
            boolean publicSeaLead,
            boolean selfWarehouseArbitrage,
            boolean hasUpperSupervisor,
            boolean butlerAssistedByD,
            String topology,
            Map<String, BigDecimal> customTeamWeightsPct
    ) {
        /** 兼容常规 1.0x 标单场景（rawOrders 默认等于 stdOrders）。 */
        public ExternalSplitInput(
                int stdOrders,
                BigDecimal stdPrice,
                BigDecimal dealPrice,
                boolean spinOffNewP4,
                boolean mentorSideActive,
                boolean publicSeaLead,
                boolean selfWarehouseArbitrage,
                boolean hasUpperSupervisor,
                boolean butlerAssistedByD,
                String topology,
                Map<String, BigDecimal> customTeamWeightsPct
        ) {
            this(stdOrders, stdOrders, stdPrice, dealPrice, spinOffNewP4, mentorSideActive,
                    publicSeaLead, selfWarehouseArbitrage, hasUpperSupervisor, butlerAssistedByD,
                    topology, customTeamWeightsPct);
        }
    }

    public record ExternalSplitResult(
            BigDecimal contractGross,
            BigDecimal pool1Total,
            BigDecimal pool2Total,
            BigDecimal warehouseBasePay,
            BigDecimal warehouseBonusPay,
            BigDecimal warehouseTotalPay,
            BigDecimal platformNetPool1,
            BigDecimal platformNetPool2,
            BigDecimal platformNetTotal,
            BigDecimal butlerPool1,
            BigDecimal butlerPool2,
            BigDecimal butlerDShare,
            BigDecimal butlerMShare,
            BigDecimal butlerTotal,
            BigDecimal mentorP4Pool1,
            BigDecimal p0Pool1,
            BigDecimal p0Pool2,
            BigDecimal p0Total,
            BigDecimal extTeamPool1,
            Map<String, BigDecimal> extMembersPool1,
            BigDecimal directPromoterPool2,
            BigDecimal upperSupervisorPool2
    ) {}

    /**
     * 外部 P0~P4 事业部合同日结精确分账（含 2%+2%Δ 内部归口管家津贴、8% 单层孵化与公海 50% 折算边界）。
     */
    public static ExternalSplitResult calcExternalDailySplit(ExternalSplitInput in) {
        if (in.stdOrders() <= 0) {
            return new ExternalSplitResult(ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO,
                    ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, Map.of(), ZERO, ZERO);
        }
        // V3.1 CHG-01 防穿仓铁律：池一按折算标单 stdOrders(V_day) 算累进；合同额与池二溢价严格按真实出库票数 rawOrders(V_raw) 算
        int effectiveRaw = in.rawOrders() > 0 ? in.rawOrders() : in.stdOrders();
        BigDecimal vRaw = BigDecimal.valueOf(effectiveRaw);
        BigDecimal stdGross = round2(in.stdPrice().multiply(vRaw));
        BigDecimal contractGross = round2(in.dealPrice().multiply(vRaw));
        BigDecimal bDay = calcProgressivePool1(in.stdOrders());
        BigDecimal delta = in.dealPrice().subtract(in.stdPrice()).max(BigDecimal.ZERO);
        BigDecimal exDay = round2(delta.multiply(vRaw));

        // 云仓自拓自接防套利硬拦截：外部池、孵化池与归口津贴置 0，仅保留云仓本金与 P0/平台结算。
        // 生产日结不经由本方法分账，实际生效的实现是 MktV3DailyAccrualService.splitWarehouse；两处比例须保持一致。
        if (in.selfWarehouseArbitrage()) {
            BigDecimal whBase = round2(stdGross.subtract(bDay));
            BigDecimal exWh = round2(exDay.multiply(bd("0.25")));
            BigDecimal p01 = round2(bDay.multiply(bd("0.15")));
            BigDecimal p02 = round2(exDay.multiply(bd("0.05")));
            BigDecimal plat1 = round2(bDay.subtract(p01));
            BigDecimal plat2 = round2(exDay.subtract(exWh).subtract(p02));
            return new ExternalSplitResult(
                    contractGross, bDay, exDay, whBase, exWh, round2(whBase.add(exWh)),
                    plat1, plat2, round2(plat1.add(plat2)),
                    ZERO, ZERO, ZERO, ZERO, ZERO, ZERO,
                    p01, p02, round2(p01.add(p02)),
                    ZERO, Map.of(), ZERO, ZERO
            );
        }

        // k_src 仅折算池一基础池，池二超额议价 Δ 与 P0 15% 恒定不折半
        BigDecimal kSrc = in.publicSeaLead() ? bd("0.50") : BigDecimal.ONE;
        BigDecimal p0Pool1 = round2(bDay.multiply(bd("0.15")));
        BigDecimal teamRate = in.spinOffNewP4() ? bd("0.65") : bd("0.70");
        BigDecimal extTeamPool1 = round2(bDay.multiply(teamRate).multiply(kSrc));
        BigDecimal mentorPool1 = (in.spinOffNewP4() && in.mentorSideActive())
                ? round2(bDay.multiply(bd("0.08")).multiply(kSrc))
                : ZERO;
        BigDecimal butlerPool1 = round2(bDay.multiply(bd("0.02")).multiply(kSrc));
        BigDecimal platNetPool1 = round2(bDay.subtract(p0Pool1).subtract(extTeamPool1).subtract(mentorPool1).subtract(butlerPool1));

        // 团队池内部按在场岗位比例切分，负责 P4 拿减法残差确保 0.00 分位误差
        Map<String, BigDecimal> weights = (in.customTeamWeightsPct() != null && !in.customTeamWeightsPct().isEmpty())
                ? in.customTeamWeightsPct()
                : defaultTeamWeights(in.topology());
        Map<String, BigDecimal> memberSplits = new LinkedHashMap<>();
        BigDecimal nonP4Sum = ZERO;
        BigDecimal weightSumNonP4 = ZERO;
        for (Map.Entry<String, BigDecimal> e : weights.entrySet()) {
            if (!"P4".equalsIgnoreCase(e.getKey())) {
                weightSumNonP4 = weightSumNonP4.add(e.getValue());
                BigDecimal mAmt = round2(extTeamPool1.multiply(e.getValue()).divide(HUNDRED, 6, RoundingMode.HALF_UP));
                memberSplits.put(e.getKey().toUpperCase(), mAmt);
                nonP4Sum = nonP4Sum.add(mAmt);
            }
        }
        if (weightSumNonP4.compareTo(HUNDRED) > 0) {
            throw new BizException("项目组非P4成员比例之和不能超过100%");
        }
        BigDecimal p4Residual = round2(extTeamPool1.subtract(nonP4Sum));
        memberSplits.put("P4", p4Residual);

        // 池二（超额议价 Δ，100% 全额计发不折半）
        BigDecimal whBonus = round2(exDay.multiply(bd("0.25")));
        BigDecimal p0Pool2 = round2(exDay.multiply(bd("0.05")));
        BigDecimal directPool2 = round2(exDay.multiply(bd("0.35")));
        boolean effectiveUpper = resolvePool2SupervisorRole(in.topology()) != null && in.hasUpperSupervisor();
        BigDecimal upperPool2 = effectiveUpper ? round2(exDay.multiply(bd("0.10"))) : ZERO;
        BigDecimal butlerPool2 = round2(exDay.multiply(bd("0.02")));
        BigDecimal platNetPool2 = round2(exDay.subtract(whBonus).subtract(p0Pool2).subtract(directPool2).subtract(upperPool2).subtract(butlerPool2));

        BigDecimal butlerTotal = round2(butlerPool1.add(butlerPool2));
        BigDecimal butlerD = in.butlerAssistedByD() ? round2(butlerTotal.multiply(bd("0.75"))) : ZERO;
        BigDecimal butlerM = round2(butlerTotal.subtract(butlerD));

        BigDecimal whBase = round2(stdGross.subtract(bDay));
        BigDecimal whTotal = round2(whBase.add(whBonus));
        BigDecimal platTotal = round2(platNetPool1.add(platNetPool2));
        BigDecimal p0Total = round2(p0Pool1.add(p0Pool2));

        return new ExternalSplitResult(
                contractGross, bDay, exDay,
                whBase, whBonus, whTotal,
                platNetPool1, platNetPool2, platTotal,
                butlerPool1, butlerPool2, butlerD, butlerM, butlerTotal,
                mentorPool1,
                p0Pool1, p0Pool2, p0Total,
                extTeamPool1, memberSplits,
                directPool2, upperPool2
        );
    }

    public enum DirectScenario {
        /** ① 接外接系统商机：15%系统+15%P0+50%回收+16%D+4%M */
        SYS_20,
        /** ② 自主地推/陌拜商机：15%系统+15%P0+30%回收+33%D+7%M */
        GROUND_40,
        /** ③ 直带独立散客P1（无外部P4）：池一15+15+13+6%D+2%M+49%P1；池二25%仓+25%台+5%P0+35%P1+7%D+3%M */
        COACH_SCATTER_P1
    }

    public record DirectSplitInput(
            DirectScenario scenario,
            int stdOrders,
            int rawOrders,
            BigDecimal stdPrice,
            BigDecimal dealPrice,
            boolean hasManagerM,
            boolean managerPersonalSolo
    ) {
        /** 兼容常规 1.0x 标单场景（rawOrders 默认等于 stdOrders）。 */
        public DirectSplitInput(
                DirectScenario scenario,
                int stdOrders,
                BigDecimal stdPrice,
                BigDecimal dealPrice,
                boolean hasManagerM,
                boolean managerPersonalSolo
        ) {
            this(scenario, stdOrders, stdOrders, stdPrice, dealPrice, hasManagerM, managerPersonalSolo);
        }
    }

    public record DirectSplitResult(
            BigDecimal pool1Total,
            BigDecimal pool2Total,
            BigDecimal warehouseTotalPay,
            BigDecimal p0Total,
            BigDecimal staffDTotal,
            BigDecimal managerMTotal,
            BigDecimal scatterP1Total,
            BigDecimal platformRetainedTotal
    ) {}

    /** 自聘直营双角色（D/M）及直带独立散客 P1 场景精确分账（100% 金额守恒；池二按真实出库票数 rawOrders 防穿仓）。 */
    public static DirectSplitResult calcDirectSalesDailySplit(DirectSplitInput in) {
        if (in.stdOrders() <= 0) {
            return new DirectSplitResult(ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO);
        }
        int effectiveRaw = in.rawOrders() > 0 ? in.rawOrders() : in.stdOrders();
        BigDecimal vRaw = BigDecimal.valueOf(effectiveRaw);
        BigDecimal stdGross = round2(in.stdPrice().multiply(vRaw));
        BigDecimal bDay = calcProgressivePool1(in.stdOrders());
        BigDecimal delta = in.dealPrice().subtract(in.stdPrice()).max(BigDecimal.ZERO);
        BigDecimal exDay = round2(delta.multiply(vRaw));

        DirectPoolShares shares = splitDirectPools(in.scenario(), bDay, exDay, in.hasManagerM(), in.managerPersonalSolo());
        return new DirectSplitResult(
                bDay, exDay,
                round2(stdGross.subtract(bDay).add(shares.warehouseBonus())),
                shares.p0Base().add(shares.p0Bonus()),
                shares.dBase().add(shares.dBonus()),
                shares.mBase().add(shares.mBonus()),
                shares.p1Base().add(shares.p1Bonus()),
                shares.platformBase().add(shares.platformBonus())
        );
    }

    record DirectPoolShares(BigDecimal warehouseBonus, BigDecimal p0Base, BigDecimal p0Bonus,
                            BigDecimal dBase, BigDecimal dBonus, BigDecimal mBase, BigDecimal mBonus,
                            BigDecimal p1Base, BigDecimal p1Bonus, BigDecimal platformBase, BigDecimal platformBonus) {}

    /** 分仓已分得的池一和按真实票数计算的池二，使用与试算相同的分账规则。 */
    static DirectPoolShares splitDirectPools(DirectScenario scenario, BigDecimal bDay, BigDecimal exDay,
                                            boolean hasManagerM, boolean managerPersonalSolo) {
        BigDecimal whBonus = round2(exDay.multiply(bd("0.25")));
        BigDecimal p01 = round2(bDay.multiply(bd("0.15")));
        BigDecimal p02 = round2(exDay.multiply(bd("0.05")));

        BigDecimal d1 = ZERO, m1 = ZERO, p1Base = ZERO;
        BigDecimal d2 = ZERO, m2 = ZERO, p1Bonus = ZERO;

        if (scenario == DirectScenario.SYS_20) {
            if (managerPersonalSolo) {
                m1 = round2(bDay.multiply(bd("0.20")));
                m2 = round2(exDay.multiply(bd("0.25")));
            } else {
                d1 = round2(bDay.multiply(bd("0.16")));
                m1 = hasManagerM ? round2(bDay.multiply(bd("0.04"))) : ZERO;
                d2 = round2(exDay.multiply(bd("0.20")));
                m2 = hasManagerM ? round2(exDay.multiply(bd("0.05"))) : ZERO;
            }
        } else if (scenario == DirectScenario.GROUND_40) {
            if (managerPersonalSolo) {
                m1 = round2(bDay.multiply(bd("0.40")));
                m2 = round2(exDay.multiply(bd("0.25")));
            } else {
                d1 = round2(bDay.multiply(bd("0.33")));
                m1 = hasManagerM ? round2(bDay.multiply(bd("0.07"))) : ZERO;
                d2 = round2(exDay.multiply(bd("0.20")));
                m2 = hasManagerM ? round2(exDay.multiply(bd("0.05"))) : ZERO;
            }
        } else if (scenario == DirectScenario.COACH_SCATTER_P1) {
            p1Base = round2(bDay.multiply(bd("0.49")));
            if (managerPersonalSolo) {
                m1 = round2(bDay.multiply(bd("0.08")));
            } else {
                d1 = round2(bDay.multiply(bd("0.06")));
                m1 = hasManagerM ? round2(bDay.multiply(bd("0.02"))) : ZERO;
            }

            p1Bonus = round2(exDay.multiply(bd("0.35")));
            if (managerPersonalSolo) {
                m2 = round2(exDay.multiply(bd("0.10")));
            } else {
                d2 = round2(exDay.multiply(bd("0.07")));
                m2 = hasManagerM ? round2(exDay.multiply(bd("0.03"))) : ZERO;
            }
        }

        BigDecimal plat1 = round2(bDay.subtract(p01).subtract(d1).subtract(m1).subtract(p1Base));
        BigDecimal plat2 = round2(exDay.subtract(whBonus).subtract(p02).subtract(d2).subtract(m2).subtract(p1Bonus));

        return new DirectPoolShares(whBonus, p01, p02, d1, d2, m1, m2, p1Base, p1Bonus, plat1, plat2);
    }

    public static BigDecimal round2(BigDecimal v) {
        return (v == null ? ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }
}
