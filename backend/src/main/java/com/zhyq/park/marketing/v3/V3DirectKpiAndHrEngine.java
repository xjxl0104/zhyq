package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 园区自聘直营双角色五档薪酬定级（D1~D5拆80:20 / M1~M5岗薪+管理绩效补）、月度过程KPI算分、
 * 防飞单三铁闸、15号实收穿透工资合算及跨月负向冲红核心引擎（第八、十二、十三章）。
 */
public final class V3DirectKpiAndHrEngine {

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private V3DirectKpiAndHrEngine() {
    }

    public record GradeSpec(
            String gradeCode, String roleType, int level,
            BigDecimal basePay, BigDecimal kpiBasePay, BigDecimal totalFixedPay,
            int minDailyOrders, int pureDirectExemptOrders, int minActiveSubCnt, int minSeniorSubCnt
    ) {}

    public static final List<GradeSpec> D_GRADES = List.of(
            new GradeSpec("D1", "D", 1, bd("4000.00"), bd("1000.00"), bd("5000.00"), 1500, 2250, 0, 0),
            new GradeSpec("D2", "D", 2, bd("4480.00"), bd("1120.00"), bd("5600.00"), 3500, 5000, 2, 0),
            new GradeSpec("D3", "D", 3, bd("5040.00"), bd("1260.00"), bd("6300.00"), 7000, 10000, 5, 0),
            new GradeSpec("D4", "D", 4, bd("5680.00"), bd("1420.00"), bd("7100.00"), 11000, 16000, 8, 0),
            new GradeSpec("D5", "D", 5, bd("6400.00"), bd("1600.00"), bd("8000.00"), 16000, 24000, 12, 0)
    );

    public static final List<GradeSpec> M_GRADES = List.of(
            new GradeSpec("M1", "M", 1, bd("4000.00"), bd("2000.00"), bd("6000.00"), 10000, 0, 2, 0),
            new GradeSpec("M2", "M", 2, bd("4500.00"), bd("2500.00"), bd("7000.00"), 22000, 0, 4, 2),
            new GradeSpec("M3", "M", 3, bd("5000.00"), bd("3000.00"), bd("8000.00"), 38000, 0, 6, 3),
            new GradeSpec("M4", "M", 4, bd("5500.00"), bd("3500.00"), bd("9000.00"), 58000, 0, 8, 4),
            new GradeSpec("M5", "M", 5, bd("6000.00"), bd("4000.00"), bd("10000.00"), 80000, 0, 10, 5)
    );

    public static GradeSpec findGrade(String code) {
        for (GradeSpec g : D_GRADES) if (g.gradeCode().equalsIgnoreCase(code)) return g;
        for (GradeSpec g : M_GRADES) if (g.gradeCode().equalsIgnoreCase(code)) return g;
        throw new BizException("未知自聘档级: " + code);
    }

    /** 季度实收折算日均单量：自营单 100% + 直带散客P1 50% + 归口外部P4 20%。 */
    public static int calcWeightedQuarterlyDailyOrders(int directSelfDaily, int scatterP1Daily, int dockedP4Daily) {
        return Math.round(directSelfDaily + scatterP1Daily * 0.50f + dockedP4Daily * 0.20f);
    }

    public record QuarterlyEvalResult(
            String previousGrade,
            String nextGrade,
            int weightedDailyOrders,
            boolean subsidySuspendedRevertToD,
            GradeSpec resolvedSpec
    ) {}

    /**
     * 每季首月 1 日自动定级（完整对齐第十二章表 12.1 全部双指标细则）：
     * D1支持季签>=1户保底；M2/M3校验>=2/3名D2+，M4/M5校验>=4/5名D3+；直管D<2人暂停管理补贴退回D档。
     */
    public static QuarterlyEvalResult evaluateQuarterlyGrade(
            String currentGrade,
            boolean within90dEntryProtection,
            int directSelfDaily,
            int scatterP1Daily,
            int dockedP4Daily,
            int activeSubCount,
            int seniorSubCount
    ) {
        return evaluateQuarterlyGradeDetailed(
                currentGrade, within90dEntryProtection,
                directSelfDaily, scatterP1Daily, dockedP4Daily,
                activeSubCount, seniorSubCount, seniorSubCount, 0
        );
    }

    public static QuarterlyEvalResult evaluateQuarterlyGradeDetailed(
            String currentGrade,
            boolean within90dEntryProtection,
            int directSelfDaily,
            int scatterP1Daily,
            int dockedP4Daily,
            int activeSubCount,
            int d2PlusSubCount,
            int d3PlusSubCount,
            int quarterlyNewSignedClients
    ) {
        GradeSpec cur = findGrade(currentGrade);
        int weightedOrders = calcWeightedQuarterlyDailyOrders(directSelfDaily, scatterP1Daily, dockedP4Daily);

        if ("M".equals(cur.roleType())) {
            if (activeSubCount < 2) {
                GradeSpec fallbackD = matchHighestD(weightedOrders, directSelfDaily, 0);
                return new QuarterlyEvalResult(currentGrade, fallbackD.gradeCode(), weightedOrders, true, fallbackD);
            }
            int qualifiedLevel = 0;
            for (GradeSpec m : M_GRADES) {
                boolean seniorOk = m.level() <= 3
                        ? d2PlusSubCount >= m.minSeniorSubCnt()
                        : d3PlusSubCount >= m.minSeniorSubCnt();
                if (weightedOrders >= m.minDailyOrders() && activeSubCount >= m.minActiveSubCnt() && seniorOk) {
                    qualifiedLevel = m.level();
                }
            }
            int finalLevel = resolveNextLevel(cur.level(), qualifiedLevel, within90dEntryProtection);
            GradeSpec next = M_GRADES.get(finalLevel - 1);
            return new QuarterlyEvalResult(currentGrade, next.gradeCode(), weightedOrders, false, next);
        } else {
            GradeSpec matched = matchHighestD(weightedOrders, directSelfDaily, activeSubCount);
            boolean d1BaseOk = weightedOrders >= D_GRADES.get(0).minDailyOrders() || quarterlyNewSignedClients >= 1;
            int qualifiedLevel = (!d1BaseOk && activeSubCount == 0 && matched.level() == 1) ? 0 : matched.level();
            int finalLevel = resolveNextLevel(cur.level(), qualifiedLevel, within90dEntryProtection);
            GradeSpec next = D_GRADES.get(finalLevel - 1);
            return new QuarterlyEvalResult(currentGrade, next.gradeCode(), weightedOrders, false, next);
        }
    }

    /** 第十二章场景④：内部归口人须为 M1~M5 直营经理，或由经理指派具备 D3 及以上资格的资深直营业务协管。 */
    public static void assertQualifiedButlerAssistantD3Plus(String assistantGradeCode) {
        GradeSpec spec = findGrade(assistantGradeCode);
        if ("M".equals(spec.roleType())) {
            return;
        }
        if (!"D".equals(spec.roleType()) || spec.level() < 3) {
            throw new BizException("归口协管资格拦截：协管成建制外部P4事业部须具备 D3 及以上直营业务或 M 经理资格，当前为 " + assistantGradeCode);
        }
    }

    private static GradeSpec matchHighestD(int weightedOrders, int directSelfDaily, int activeP1Count) {
        GradeSpec best = D_GRADES.get(0);
        for (GradeSpec d : D_GRADES) {
            boolean standardOk = weightedOrders >= d.minDailyOrders() && activeP1Count >= d.minActiveSubCnt();
            boolean pureDirectExemptOk = directSelfDaily >= d.pureDirectExemptOrders();
            if (standardOk || pureDirectExemptOk) {
                best = d;
            }
        }
        return best;
    }

    private static int resolveNextLevel(int curLevel, int qualifiedLevel, boolean protectedNewHire) {
        if (qualifiedLevel >= curLevel) {
            return Math.min(5, Math.max(1, qualifiedLevel)); // 达标保级或跨档直升
        }
        if (protectedNewHire) {
            return curLevel; // 90天入职保护期不降档
        }
        return Math.max(1, curLevel - 1); // 缓冲最多降 1 档
    }

    public record MonthlyKpiResult(
            BigDecimal metric1Score,
            BigDecimal metric2Score,
            BigDecimal metric3Score,
            BigDecimal totalScore,
            String kpiGrade,
            BigDecimal kpiCoeff,
            Map<String, Object> drilldownEvidence
    ) {}

    /** 业务 D 月度 20% 过程绩效自动算分（LBS<=500m拜访24次=40分 + 30min首响95%&12户=35分 + 报价6次&拓P1 2人=25分）。 */
    public static MonthlyKpiResult calcStaffDMonthlyKpi(
            int validLbsVisits,
            BigDecimal firstResp30mRate,
            int newValidLeads,
            int quoteOrShowingCount,
            int newActiveP1Count,
            boolean flyOrderViolation
    ) {
        if (flyOrderViolation) {
            return vetoedKpi();
        }
        int missVisits = Math.max(0, 24 - validLbsVisits);
        BigDecimal m1 = bd(String.valueOf(Math.max(0, 40 - missVisits * 2)));

        BigDecimal slaPart = firstResp30mRate.compareTo(bd("0.95")) >= 0
                ? bd("15.00") : V3DualPoolEngine.round2(firstResp30mRate.multiply(bd("15.00")));
        BigDecimal leadPart = newValidLeads >= 12
                ? bd("20.00") : V3DualPoolEngine.round2(bd("20.00").multiply(BigDecimal.valueOf(newValidLeads)).divide(bd("12"), 4, RoundingMode.HALF_UP));
        BigDecimal m2 = slaPart.add(leadPart);

        BigDecimal quotePart = quoteOrShowingCount >= 6
                ? bd("15.00") : V3DualPoolEngine.round2(bd("15.00").multiply(BigDecimal.valueOf(quoteOrShowingCount)).divide(bd("6"), 4, RoundingMode.HALF_UP));
        BigDecimal p1Part = newActiveP1Count >= 2
                ? bd("10.00") : bd(String.valueOf(Math.max(0, newActiveP1Count * 5)));
        BigDecimal m3 = quotePart.add(p1Part);

        return finalizeKpi(m1, m2, m3, Map.of(
                "validLbsVisits", validLbsVisits,
                "firstResp30mRate", firstResp30mRate,
                "newValidLeads", newValidLeads,
                "quoteOrShowingCount", quoteOrShowingCount,
                "newActiveP1Count", newActiveP1Count
        ));
    }

    /** 经理 M 月度管理补贴（2k~4k 直作绩效，零重复拆分）自动算分（私飞单一票否决归 0）。 */
    public static MonthlyKpiResult calcManagerMMonthlyKpi(
            BigDecimal teamVisitComplianceRate,
            BigDecimal teamSla30mRate,
            int managerCoVisits,
            BigDecimal logReview48hRate,
            BigDecimal teamOrderBreakingRate,
            boolean anyFlyOrderInTeam
    ) {
        if (anyFlyOrderInTeam) {
            return vetoedKpi();
        }
        BigDecimal m1 = (teamVisitComplianceRate.compareTo(bd("1.00")) >= 0 ? bd("20.00") : V3DualPoolEngine.round2(teamVisitComplianceRate.multiply(bd("20.00"))))
                .add(teamSla30mRate.compareTo(bd("0.95")) >= 0 ? bd("20.00") : V3DualPoolEngine.round2(teamSla30mRate.multiply(bd("20.00"))));
        BigDecimal m2 = (managerCoVisits >= 8 ? bd("20.00") : V3DualPoolEngine.round2(bd("20.00").multiply(BigDecimal.valueOf(managerCoVisits)).divide(bd("8"), 4, RoundingMode.HALF_UP)))
                .add(logReview48hRate.compareTo(bd("0.90")) >= 0 ? bd("15.00") : V3DualPoolEngine.round2(logReview48hRate.multiply(bd("15.00"))));
        BigDecimal m3 = (teamOrderBreakingRate.compareTo(bd("0.75")) >= 0 ? bd("15.00") : V3DualPoolEngine.round2(teamOrderBreakingRate.multiply(bd("15.00"))))
                .add(bd("10.00"));
        return finalizeKpi(m1, m2, m3, Map.of(
                "teamVisitComplianceRate", teamVisitComplianceRate,
                "teamSla30mRate", teamSla30mRate,
                "managerCoVisits", managerCoVisits,
                "logReview48hRate", logReview48hRate,
                "teamOrderBreakingRate", teamOrderBreakingRate
        ));
    }

    private static MonthlyKpiResult vetoedKpi() {
        return new MonthlyKpiResult(ZERO, ZERO, ZERO, ZERO, "D", new BigDecimal("0.0000"),
                Map.of("flyOrderVeto", true, "reason", "触发私飞单红线一票否决归零"));
    }

    private static MonthlyKpiResult finalizeKpi(BigDecimal m1, BigDecimal m2, BigDecimal m3, Map<String, Object> ev) {
        BigDecimal total = V3DualPoolEngine.round2(m1.add(m2).add(m3)).min(bd("100.00"));
        String grade;
        BigDecimal coeff;
        if (total.compareTo(bd("85.00")) >= 0) {
            grade = "A"; coeff = new BigDecimal("1.0000");
        } else if (total.compareTo(bd("70.00")) >= 0) {
            grade = "B"; coeff = total.divide(bd("100"), 4, RoundingMode.HALF_UP);
        } else if (total.compareTo(bd("60.00")) >= 0) {
            grade = "C"; coeff = new BigDecimal("0.5000");
        } else {
            grade = "D"; coeff = new BigDecimal("0.0000");
        }
        Map<String, Object> drill = new LinkedHashMap<>(ev);
        drill.put("metric1Score", m1);
        drill.put("metric2Score", m2);
        drill.put("metric3Score", m3);
        drill.put("totalScore", total);
        drill.put("kpiGrade", grade);
        drill.put("kpiCoeff", coeff);
        return new MonthlyKpiResult(m1, m2, m3, total, grade, coeff, drill);
    }

    /** 防飞单铁闸 1：外接系统线索（SYSTEM_LEAD）严禁外部 P1~P4 报备认领。 */
    public static void assertLeadSourceAllowedForTrack(String leadSourceType, String staffTrack) {
        if ("SYSTEM_LEAD".equalsIgnoreCase(leadSourceType) && "EXT_P".equalsIgnoreCase(staffTrack)) {
            throw new BizException("外接系统商机(SYSTEM_LEAD)基因锁拦截：仅限园区自聘直营人员跟进，严禁外部号代报飞单");
        }
    }

    /** 防飞单铁闸 2：内部 sys_user 实名手机号/身份证互斥硬拦截，严禁注册外部 P1~P4。 */
    public static void assertNotInternalStaffRegisteringExternal(boolean existsInSysUser) {
        if (existsInSysUser) {
            throw new BizException("内部员工实名互斥硬拦截：在职自聘员工手机号/身份证严禁注册外部合作序列");
        }
    }

    public record DirectPayrollSlip(
            String gradeCode,
            BigDecimal basePay,
            BigDecimal processKpiPay,
            BigDecimal paidPool1Commission,
            BigDecimal paidPool2Commission,
            BigDecimal unpaidHoldCommission,
            BigDecimal totalPayableNow
    ) {}

    /**
     * 自聘四项合算工资单（15号实收穿透解冻）：
     * 货主未回款部分计入 unpaidHoldCommission 暂挂起不垫资；固定基本岗薪与月度过程绩效不受客户欠款影响正常按月计发。
     */
    public static DirectPayrollSlip buildMonthlyPayroll(
            String gradeCode,
            BigDecimal kpiCoeff,
            BigDecimal paidPool1,
            BigDecimal paidPool2,
            BigDecimal unpaidHold
    ) {
        GradeSpec spec = findGrade(gradeCode);
        BigDecimal kpiPay = V3DualPoolEngine.round2(spec.kpiBasePay().multiply(kpiCoeff));
        BigDecimal p1 = V3DualPoolEngine.round2(paidPool1);
        BigDecimal p2 = V3DualPoolEngine.round2(paidPool2);
        BigDecimal hold = V3DualPoolEngine.round2(unpaidHold);
        BigDecimal payable = V3DualPoolEngine.round2(spec.basePay().add(kpiPay).add(p1).add(p2));
        return new DirectPayrollSlip(gradeCode, spec.basePay(), kpiPay, p1, p2, hold, payable);
    }

    public record ReversalEntry(Long originalLedgerId, BigDecimal negativeAmount, String holdStatus, BigDecimal nextNetPayable) {}

    /** 跨月服务费退费/错绑：原月快照严禁篡改，生成负向冲红流水抵扣下月待发池（余额<0则暂停打款待补正）。 */
    public static ReversalEntry buildCrossMonthReversal(Long originalLedgerId, BigDecimal originalPositiveAmount, BigDecimal currentPendingPool) {
        if (originalLedgerId == null || originalPositiveAmount == null || originalPositiveAmount.signum() <= 0) {
            throw new BizException("原正向结算流水金额非法，无法生成负向冲红");
        }
        BigDecimal neg = V3DualPoolEngine.round2(originalPositiveAmount).negate();
        BigDecimal netAfter = V3DualPoolEngine.round2((currentPendingPool == null ? ZERO : currentPendingPool).add(neg));
        String status = netAfter.signum() < 0 ? "PAUSED_NEGATIVE_BALANCE" : "OFFSET_READY";
        return new ReversalEntry(originalLedgerId, neg, status, netAfter);
    }

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }
}
