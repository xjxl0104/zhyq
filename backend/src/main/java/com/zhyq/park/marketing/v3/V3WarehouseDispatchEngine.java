package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全国无限云仓滴滴式服务分（S/A/B/C）流量调度、脱敏询价带看码与防切单罚没引擎（第十、十一章）。
 */
public final class V3WarehouseDispatchEngine {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    /** 货损满分线：3‰ 折合每万单 30 笔。 */
    static final BigDecimal CLAIM_FULL_SCORE_PER_10K = new BigDecimal("30.000");
    /** 货损扣分步长：每超 1‰ 即每万单 10 笔扣 4 分。 */
    static final BigDecimal CLAIM_STEP_PER_10K = new BigDecimal("10.000");
    /** 首档 5,000 标单内每标单的池一业务费（元）。 */
    private static final BigDecimal POOL1_RATE_PER_STD_ORDER = new BigDecimal("0.15");

    private V3WarehouseDispatchEngine() {
    }

    public record ServiceScoreInput(
            Long warehouseId,
            String evalMonth,
            BigDecimal timely24hRate,
            BigDecimal claimPer10k,
            BigDecimal erpOnlineRate,
            int outageOver6hCount,
            boolean concealedOrdersFound,
            BigDecimal p0Reply2hRate,
            int validComplaintCount
    ) {}

    public record ServiceScoreResult(
            Long warehouseId,
            String evalMonth,
            BigDecimal timelyScore,
            BigDecimal claimScore,
            BigDecimal erpScore,
            BigDecimal p0Score,
            BigDecimal totalScore,
            String tierGrade,
            BigDecimal dispatchWeight,
            boolean freezeNewLeads,
            boolean triggerSwitch15d,
            Map<String, Object> drilldownEvidence
    ) {}

    /**
     * 每月 1 日自动核定全国云仓履约服务分 S_wh（满分 100）及流量分级开关，同时产出同源三层下钻证据包。
     */
    public static ServiceScoreResult evaluateMonthlyScore(ServiceScoreInput in) {
        // ① 24h 揽收及时率（满分 35）：>=99.0% 得 35 分；每下降 0.5%(0.005) 扣 5 分
        BigDecimal timelyScore;
        if (in.timely24hRate().compareTo(new BigDecimal("0.9900")) >= 0) {
            timelyScore = new BigDecimal("35.00");
        } else {
            BigDecimal gap = new BigDecimal("0.9900").subtract(in.timely24hRate());
            int steps = gap.divide(new BigDecimal("0.0050"), 0, RoundingMode.CEILING).intValue();
            timelyScore = BigDecimal.valueOf(Math.max(0, 35 - steps * 5)).setScale(2, RoundingMode.HALF_UP);
        }

        // ② 万单货损错漏发率（满分 30）：手册口径 ≤3‰ 即每万单 30 笔以内得 30 分；每超 1‰（每万单 10 笔）扣 4 分
        BigDecimal claimScore;
        if (in.claimPer10k().compareTo(CLAIM_FULL_SCORE_PER_10K) <= 0) {
            claimScore = new BigDecimal("30.00");
        } else {
            int over = in.claimPer10k().subtract(CLAIM_FULL_SCORE_PER_10K)
                    .divide(CLAIM_STEP_PER_10K, 0, RoundingMode.CEILING).intValue();
            claimScore = BigDecimal.valueOf(Math.max(0, 30 - over * 4)).setScale(2, RoundingMode.HALF_UP);
        }

        // ③ ERP 心跳在线率（满分 20）：瞒报漏推查实直接扣 20 分归 0；每次超 6h 断连扣 8 分；低于 99.5% 另扣 4 分
        BigDecimal erpScore;
        if (in.concealedOrdersFound()) {
            erpScore = ZERO;
        } else {
            int deduct = in.outageOver6hCount() * 8 + (in.erpOnlineRate().compareTo(new BigDecimal("0.9950")) < 0 ? 4 : 0);
            erpScore = BigDecimal.valueOf(Math.max(0, 20 - deduct)).setScale(2, RoundingMode.HALF_UP);
        }

        // ④ P0 2h 脱敏核价响应率（10分）+ 零有效客诉（5分）= 满分 15
        BigDecimal p0ReplyPart = in.p0Reply2hRate().compareTo(new BigDecimal("0.9500")) >= 0
                ? new BigDecimal("10.00")
                : in.p0Reply2hRate().multiply(new BigDecimal("10.00")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal complaintPart = in.validComplaintCount() == 0 ? new BigDecimal("5.00") : ZERO;
        BigDecimal p0Score = p0ReplyPart.add(complaintPart).setScale(2, RoundingMode.HALF_UP);

        BigDecimal total = timelyScore.add(claimScore).add(erpScore).add(p0Score).setScale(2, RoundingMode.HALF_UP);
        String tier;
        BigDecimal weight;
        boolean freeze;
        boolean switch15d;
        if (total.compareTo(new BigDecimal("92.00")) >= 0) {
            tier = "S"; weight = new BigDecimal("1.50"); freeze = false; switch15d = false;
        } else if (total.compareTo(new BigDecimal("80.00")) >= 0) {
            tier = "A"; weight = new BigDecimal("1.00"); freeze = false; switch15d = false;
        } else if (total.compareTo(new BigDecimal("65.00")) >= 0) {
            tier = "B"; weight = ZERO; freeze = true; switch15d = false;
        } else {
            tier = "C"; weight = ZERO; freeze = true; switch15d = true;
        }

        Map<String, Object> drill = new LinkedHashMap<>();
        drill.put("evalMonth", in.evalMonth());
        drill.put("timely24hRate", in.timely24hRate());
        drill.put("timelyScore", timelyScore);
        drill.put("claimPer10k", in.claimPer10k());
        drill.put("claimFullScorePer10k", CLAIM_FULL_SCORE_PER_10K);
        drill.put("claimStepPer10k", CLAIM_STEP_PER_10K);
        drill.put("claimScore", claimScore);
        drill.put("erpOnlineRate", in.erpOnlineRate());
        drill.put("outageOver6hCount", in.outageOver6hCount());
        drill.put("erpScore", erpScore);
        drill.put("p0Reply2hRate", in.p0Reply2hRate());
        drill.put("validComplaintCount", in.validComplaintCount());
        drill.put("p0Score", p0Score);
        drill.put("totalScore", total);
        drill.put("tierGrade", tier);

        return new ServiceScoreResult(
                in.warehouseId(), in.evalMonth(),
                timelyScore, claimScore, erpScore, p0Score, total,
                tier, weight, freeze, switch15d, drill
        );
    }

    /**
     * 询价阶段强制脱敏（MASKED_INQUIRY）：主合同未盖章生效前，100% 剔除企业全称、信用代码、店铺名与手机号。
     */
    public static Map<String, Object> buildInquiryViewForWarehouse(
            Map<String, Object> fullDemand, boolean masterContractSigned) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("provinceCity", fullDemand.getOrDefault("provinceCity", "未填省市"));
        out.put("category", fullDemand.getOrDefault("category", "标准电商件"));
        out.put("skuCount", fullDemand.getOrDefault("skuCount", 0));
        out.put("avgWeightKg", fullDemand.getOrDefault("avgWeightKg", "0.50"));
        out.put("estDailyOrders", fullDemand.getOrDefault("estDailyOrders", 1000));
        out.put("packRequirement", fullDemand.getOrDefault("packRequirement", "标准纸箱"));
        if (masterContractSigned) {
            out.put("masked", false);
            out.put("companyName", fullDemand.get("companyName"));
            out.put("creditCode", fullDemand.get("creditCode"));
            out.put("contactPhone", fullDemand.get("contactPhone"));
            out.put("erpShopCode", fullDemand.get("erpShopCode"));
        } else {
            out.put("masked", true);
            out.put("companyName", "【平台主签前脱敏货主】");
            out.put("creditCode", "******************");
            out.put("contactPhone", "***********（签约生效后自动解密）");
            out.put("erpShopCode", "HIDDEN_BEFORE_MASTER_SIGN");
        }
        return out;
    }

    public record ShowingLockResult(String showingCode, LocalDateTime scannedAt, LocalDateTime protectUntil) {}

    /** P0 现场扫码核销《电子带看码》→ 立即锁死该云仓对该货主 180 天禁私接保护期。 */
    public static ShowingLockResult confirmShowingScan(String showingCode, LocalDateTime scanTime) {
        if (showingCode == null || showingCode.isBlank()) {
            throw new BizException("电子带看核销码不能为空");
        }
        LocalDateTime t = scanTime == null ? LocalDateTime.now() : scanTime;
        return new ShowingLockResult(showingCode, t, t.plusDays(180));
    }

    public record PoachPenaltyResult(
            BigDecimal forfeitedDeposit,
            BigDecimal promoterCompensation50Pct,
            BigDecimal platformRiskPool50Pct,
            boolean warehouseBlacklisted,
            String switchModeForExistingClients
    ) {}

    /**
     * 查实异地云仓私接 180 天保护期内询价/带看货主：100% 罚没保证金（50% 直赔原报备业务员 + 50% 归平台风控池）并拉黑强切。
     */
    public static PoachPenaltyResult executePoachPenalty(BigDecimal warehouseDepositBalance) {
        if (warehouseDepositBalance == null || warehouseDepositBalance.signum() <= 0) {
            throw new BizException("云仓履约保证金余额异常，无法执行划扣");
        }
        BigDecimal total = V3DualPoolEngine.round2(warehouseDepositBalance);
        BigDecimal promoterComp = V3DualPoolEngine.round2(total.multiply(new BigDecimal("0.50")));
        BigDecimal platformShare = V3DualPoolEngine.round2(total.subtract(promoterComp));
        return new PoachPenaltyResult(total, promoterComp, platformShare, true, "BREACH_IMMEDIATE");
    }

    /**
     * 派仓与追加分仓防负毛利硬校验：对客成交单价必须 >= 云仓底价 + 单位池一 + 75% 单位池二。
     * 普通中小件折算系数为 1；重货仓请使用带折算系数的重载。
     */
    public static void assertPositiveDispatchMargin(BigDecimal dealPrice, BigDecimal stdPrice, BigDecimal whCostFloor) {
        assertPositiveDispatchMargin(dealPrice, stdPrice, whCostFloor, BigDecimal.ONE);
    }

    /**
     * 带标单折算系数的防负毛利校验。每实票的池一业务费为首档单价乘以折算系数，
     * 折算系数缺失或不合法时直接拒绝，不得按 1 兜底放行。
     */
    public static void assertPositiveDispatchMargin(BigDecimal dealPrice, BigDecimal stdPrice, BigDecimal whCostFloor,
                                                   BigDecimal stdOrderFactor) {
        if (dealPrice == null || stdPrice == null || whCostFloor == null) {
            throw new BizException("价格参数不能为空");
        }
        if (stdOrderFactor == null || stdOrderFactor.compareTo(BigDecimal.ONE) < 0
                || stdOrderFactor.compareTo(new BigDecimal("5.00")) > 0) {
            throw new BizException("标单折算系数缺失或超出 1.00~5.00 范围，无法校验负毛利");
        }
        BigDecimal delta = dealPrice.subtract(stdPrice).max(BigDecimal.ZERO);
        BigDecimal unitPool1 = POOL1_RATE_PER_STD_ORDER.multiply(stdOrderFactor);
        BigDecimal requiredFloor = whCostFloor.add(unitPool1)
                .add(delta.multiply(new BigDecimal("0.75")));
        if (dealPrice.compareTo(requiredFloor) < 0) {
            throw new BizException("负毛利硬拦截：对客成交价(" + dealPrice + ")低于云仓底价与业务池之和(" + requiredFloor.setScale(4, RoundingMode.HALF_UP) + ")");
        }
    }
}
