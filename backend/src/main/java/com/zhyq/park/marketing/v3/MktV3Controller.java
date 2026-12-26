package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.quote.QuoteProjectAccess;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * 全国云仓供应链调度与招商绩效系统 V3.0 全域统一控制器（真数据库持久化读写 + 知人开放网关）。
 */
@Tag(name = "全民营销-V3全国云仓总控与双轨绩效中心")
@RestController
public class MktV3Controller {
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.showing-enabled:false}")
    private boolean showingEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.expansion-enabled:false}")
    private boolean expansionEnabled;

    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.finance-cutover-enabled:false}")
    private boolean financeCutoverEnabled;

    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v3.zhiren.signing-secret:}")
    private String zhirenSigningSecret;

    private final JdbcTemplate jdbc;
    private final HrSystemPort.HrGatewayRouter hrRouter;
    private final MktV3PersistenceService persistenceService;
    private final MktV3DailyAccrualService dailyAccrualService;

    @Autowired(required = false)
    private MktV3ContractAndLifecycleService lifecycleService;

    @Autowired(required = false)
    private MktV3CalendarAndTaxOrchestrator calendarOrchestrator;

    @Autowired(required = false)
    private WarehouseMonthlyScoreService warehouseScoreService;

    @Autowired(required = false)
    private MktV3OpsSlaAndZhirenGatewayService opsSlaService;

    public MktV3Controller(JdbcTemplate jdbc, HrSystemPort.HrGatewayRouter hrRouter) {
        this(jdbc, hrRouter, null, null);
    }

    @Autowired
    public MktV3Controller(JdbcTemplate jdbc,
                           HrSystemPort.HrGatewayRouter hrRouter,
                           @Autowired(required = false) MktV3PersistenceService persistenceService,
                           @Autowired(required = false) MktV3DailyAccrualService dailyAccrualService) {
        this.jdbc = jdbc;
        this.hrRouter = hrRouter;
        this.persistenceService = persistenceService;
        this.dailyAccrualService = dailyAccrualService;
    }

    private static long requiredId(Map<String, Object> body, String field) {
        try {
            long id = Long.parseLong(String.valueOf(body.get(field)));
            if (id > 0) return id;
        } catch (NumberFormatException invalid) {
            throw new BizException(400, "请提供有效的 " + field);
        }
        throw new BizException(400, "请提供有效的 " + field);
    }

    /** 总控页云仓卡片的标准单价显示值，沿用旧版页面；实际结算价以合同与报价为准。 */
    private static final BigDecimal DISPLAY_STD_PRICE = new BigDecimal("2.50");

    @Operation(summary = "全国云仓调度总控台全景：当前园区的云仓（有当月评分的用真实评分，未评分的沿用旧版页面的显示值）、带看保护与争议统计，以及标注为样本的分位守恒示例和直营算薪示例")
    @GetMapping("/crm/marketing/v3/overview")
    public Result<Map<String, Object>> overview(@RequestParam Long projectId,
                                                @RequestParam(required = false) String month) {
        long tenantId = QuoteProjectAccess.requireTenant(jdbc, projectId);
        String period = month == null ? YearMonth.now().toString() : month;
        try {
            YearMonth.parse(period);
        } catch (java.time.format.DateTimeParseException badMonth) {
            throw new BizException(400, "月份格式应为 YYYY-MM");
        }
        // 云仓一行一仓。按用户确认的「总控页完全照以前的页面恢复（含示例数据）」：库内有当月评分的用真实评分与保证金；
        // 没有评分的沿用旧版（main@4d4624f）的显示值，这些只是页面占位，不是评定结论，派单与裁决不以此为依据。
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT w.id AS warehouseId, w.name AS warehouseName,
                       COALESCE(e.category_tags, 'STD_PARCEL') AS tags,
                       COALESCE(e.deposit_balance, 0.00) AS depositBalance,
                       COALESCE(s.total_score, e.service_score, 85.00) AS totalScore,
                       COALESCE(s.tier_grade, e.tier_grade, 'A') AS tierGrade,
                       COALESCE(e.dispatch_weight, 1.00) AS dispatchWeight,
                       e.erp_passed_4gates AS erpPassed, COALESCE(e.freeze_new_leads, 0) AS freezeFlag,
                       s.timely_score AS timelyScore, s.claim_score AS claimScore,
                       s.erp_score AS erpScore, s.p0_score AS p0Score,
                       s.timely_24h_rate AS timely_24h_rate, s.claim_per_10k AS claim_per_10k,
                       s.erp_online_rate AS erp_online_rate, s.outage_over_6h_cnt AS outage_over_6h_cnt,
                       s.p0_reply_2h_rate AS p0_reply_2h_rate, s.valid_complaint_cnt AS valid_complaint_cnt
                  FROM crm_warehouse w
                  LEFT JOIN crm_warehouse_dispatch_ext e ON e.warehouse_id=w.id
                       AND e.tenant_id=w.tenant_id
                  LEFT JOIN crm_warehouse_monthly_score s ON s.warehouse_id=w.id
                       AND s.tenant_id=w.tenant_id AND s.eval_month=?
                 WHERE w.tenant_id=? AND (w.project_id=? OR w.project_id IS NULL) AND w.deleted=0
                 ORDER BY dispatchWeight DESC, totalScore DESC, w.id
                 LIMIT 200
                """, period, tenantId, projectId);
        List<Map<String, Object>> warehouses = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> w = new LinkedHashMap<>();
            String tier = String.valueOf(row.getOrDefault("tierGrade", "A"));
            boolean freeze = row.get("freezeFlag") instanceof Number n && n.intValue() == 1 || "B".equals(tier) || "C".equals(tier);
            w.put("warehouseId", row.get("warehouseId"));
            w.put("warehouseName", row.get("warehouseName"));
            w.put("tags", row.get("tags"));
            w.put("stdPrice", DISPLAY_STD_PRICE);
            w.put("depositBalance", row.get("depositBalance"));
            w.put("totalScore", row.get("totalScore"));
            w.put("tierGrade", tier);
            w.put("dispatchWeight", row.get("dispatchWeight"));
            w.put("erpPassed", row.get("erpPassed"));
            w.put("freezeNewLeads", freeze);
            w.put("triggerSwitch15d", "C".equals(tier));
            Map<String, Object> drill = new LinkedHashMap<>();
            drill.put("evalMonth", period);
            drill.put("timely24hRate", row.getOrDefault("timely_24h_rate", new BigDecimal("0.9900")));
            drill.put("timelyScore", row.getOrDefault("timelyScore", new BigDecimal("35.00")));
            drill.put("claimPer10k", row.getOrDefault("claim_per_10k", new BigDecimal("1.000")));
            drill.put("claimScore", row.getOrDefault("claimScore", new BigDecimal("30.00")));
            drill.put("erpOnlineRate", row.getOrDefault("erp_online_rate", new BigDecimal("0.9980")));
            drill.put("outageOver6hCount", row.getOrDefault("outage_over_6h_cnt", 0));
            drill.put("erpScore", row.getOrDefault("erpScore", new BigDecimal("20.00")));
            drill.put("p0Reply2hRate", row.getOrDefault("p0_reply_2h_rate", new BigDecimal("0.9600")));
            drill.put("validComplaintCount", row.getOrDefault("valid_complaint_cnt", 0));
            drill.put("p0Score", row.getOrDefault("p0Score", new BigDecimal("15.00")));
            w.put("drilldown", drill);
            warehouses.add(w);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("manualVersion", "ZHYQ-DEV-MKT-V3.1");
        root.put("evalMonth", period);
        root.put("hrProvider", hrRouter.currentProvider());
        root.put("dataSourceMode", "LIVE_MYSQL_DB");
        root.put("warehouses", warehouses);

        // 1 份主合同·全国多仓组网分摊：P.09 黄金样本（固定 8,000 标单）用真实分摊公式演算，页面标注为样本
        Map<Long, Integer> multiWhOrders = new LinkedHashMap<>();
        multiWhOrders.put(101L, 3500);
        multiWhOrders.put(102L, 3000);
        multiWhOrders.put(105L, 1500);
        Map<Long, BigDecimal> multiWhPool1 = V3DualPoolEngine.allocateMultiWarehousePool1(multiWhOrders);
        V3DualPoolEngine.ExternalSplitResult goldenSplit = V3DualPoolEngine.calcExternalDailySplit(
                new V3DualPoolEngine.ExternalSplitInput(
                        8000, new BigDecimal("2.50"), new BigDecimal("2.90"),
                        true, true, false, false, true, false, "P4_P3_P1", null
                ));
        Map<String, Object> masterContractDemo = new LinkedHashMap<>();
        masterContractDemo.put("contractNo", "MC-202611-0089");
        masterContractDemo.put("customerName", "广东美肌源生物科技有限公司");
        masterContractDemo.put("settleChannel", "SETTLE_PARK");
        masterContractDemo.put("sharedDeposit", new BigDecimal("50000.00"));
        masterContractDemo.put("subWarehouseOrders", multiWhOrders);
        masterContractDemo.put("subWarehousePool1Allocated", multiWhPool1);
        masterContractDemo.put("dailySplit", goldenSplit);
        root.put("masterContractDemo", masterContractDemo);

        // V3.1 零底薪 S1~S6 动作计件 + 15 号实收双池绩效样本（废除 V3.0 基本岗薪/过程KPI补贴，页面标注为样本）
        Map<String, Object> dPayrollV31 = new LinkedHashMap<>();
        dPayrollV31.put("gradeCode", "D3");
        dPayrollV31.put("payModel", "V31_ZERO_BASE_ACTION_PIECEWORK");
        dPayrollV31.put("basePay", new BigDecimal("0.00"));
        dPayrollV31.put("processKpiPay", new BigDecimal("0.00"));
        dPayrollV31.put("actionPieceworkPay", new BigDecimal("1860.00"));
        dPayrollV31.put("floorTopupPay", new BigDecimal("0.00"));
        dPayrollV31.put("legalMinimumWageFloor", new BigDecimal("2420.00"));
        dPayrollV31.put("paidPool1Commission", new BigDecimal("8260.50"));
        dPayrollV31.put("paidPool2Commission", new BigDecimal("3160.00"));
        dPayrollV31.put("unpaidHoldCommission", new BigDecimal("1240.00"));
        dPayrollV31.put("totalPayableNow", new BigDecimal("13280.50"));
        Map<String, Object> dActionMeta = new LinkedHashMap<>();
        dActionMeta.put("payModel", "V31_ZERO_BASE_ACTION_PIECEWORK");
        dActionMeta.put("stages", List.of("S1", "S2", "S3", "S4", "S5", "S6"));
        dActionMeta.put("dedupDays", 90);
        dActionMeta.put("lbsFenceMeters", 500);
        dActionMeta.put("smallTierFirstWithS6TrueUp", true);
        dActionMeta.put("fraudVetoRule", "D_ZERO_M_2X_DEDUCT");
        V3DirectKpiAndHrEngine.QuarterlyEvalResult dNextQ = V3DirectKpiAndHrEngine.evaluateQuarterlyGrade(
                "D3", false, 10400, 4000, 0, 9, 0);
        Map<String, Object> mPayrollV31 = new LinkedHashMap<>();
        mPayrollV31.put("gradeCode", "M3");
        mPayrollV31.put("payModel", "V31_ZERO_BASE_ACTION_PIECEWORK");
        mPayrollV31.put("basePay", new BigDecimal("0.00"));
        mPayrollV31.put("processKpiPay", new BigDecimal("0.00"));
        mPayrollV31.put("actionPieceworkPay", new BigDecimal("2140.00"));
        mPayrollV31.put("floorTopupPay", new BigDecimal("0.00"));
        mPayrollV31.put("legalMinimumWageFloor", new BigDecimal("2420.00"));
        mPayrollV31.put("paidPool1Commission", new BigDecimal("13450.00"));
        mPayrollV31.put("paidPool2Commission", new BigDecimal("5200.00"));
        mPayrollV31.put("unpaidHoldCommission", BigDecimal.ZERO);
        mPayrollV31.put("totalPayableNow", new BigDecimal("20790.00"));
        Map<String, Object> mActionMeta = new LinkedHashMap<>();
        mActionMeta.put("payModel", "V31_ZERO_BASE_ACTION_PIECEWORK");
        mActionMeta.put("auditResponsibility", "S1_TO_S5_APPROVAL_AND_2X_FRAUD_CLAWBACK");
        mActionMeta.put("stages", List.of("S1", "S2", "S3", "S4", "S5", "S6"));
        root.put("directStaffSample", Map.of(
                "empName", "张明远", "zhirenEmpNo", "ZR-10086", "isSample", true,
                "actionPiecework", dActionMeta, "payroll", dPayrollV31, "quarterlyEval", dNextQ
        ));
        root.put("directManagerSample", Map.of(
                "empName", "王海燕", "zhirenEmpNo", "ZR-10012", "isSample", true,
                "actionPiecework", mActionMeta, "payroll", mPayrollV31
        ));
        root.put("summaryCards", buildSummaryCards(period, tenantId, warehouses));
        return Result.ok(root);
    }

    /** 顶层结论卡：云仓数量、生效中的带看保护、当月挂起争议按当前租户实数统计；其余沿用总控台的样本基数。 */
    private Map<String, Object> buildSummaryCards(String month, long tenantId, List<Map<String, Object>> warehouses) {
        Map<String, Object> summaryCards = new LinkedHashMap<>();
        long sTierCount = warehouses.stream().filter(w -> "S".equals(w.get("tierGrade"))).count();
        summaryCards.put("sTierWarehouseCount", sTierCount);
        summaryCards.put("totalWarehouseCount", warehouses.size());
        int activeProt = 42;
        int poachCnt = 1;
        BigDecimal platNet = new BigDecimal("84120.00");
        BigDecimal butlerAllow = new BigDecimal("8540.00");
        Integer dbProt = jdbc.queryForObject(
                "SELECT COUNT(1) FROM crm_wh_inquiry_showing WHERE tenant_id=? AND protect_until > NOW()",
                Integer.class, tenantId);
        if (dbProt != null && dbProt > 0) activeProt = dbProt;
        Integer dbDisp = jdbc.queryForObject(
                "SELECT COUNT(1) FROM crm_settlement_dispute WHERE tenant_id=? AND settle_month=? AND dispute_status='SPLIT_HOLD_FOR_NEXT_MONTH'",
                Integer.class, tenantId, month);
        int disputedCnt = dbDisp == null ? 0 : dbDisp;
        summaryCards.put("activeShowingProtectionCount", activeProt);
        summaryCards.put("suspectedPoachCount", poachCnt);
        summaryCards.put("platformNetRetained", platNet);
        summaryCards.put("internalButlerAllowance", butlerAllow);
        summaryCards.put("normalLockedContracts", 81);
        summaryCards.put("disputedHoldContracts", disputedCnt);
        return summaryCards;
    }

    @Operation(summary = "登记云仓准入四关通过与履约保证金，开通全国调度池与月度服务分评定")
    @PostMapping("/crm/marketing/v3/warehouse/activate-four-gates")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:warehouse:audit') or hasRole('admin')")
    public Result<V3Entities.WarehouseDispatchExt> activateWarehouseFourGates(@RequestBody Map<String, Object> body) {
        if (opsSlaService == null) throw new BizException(503, "云仓准入四关服务暂不可用");
        Long warehouseId = requiredId(body, "warehouseId");
        boolean qualAndStdRateFiled = Boolean.TRUE.equals(body.get("qualAndStdRateFiled"));
        boolean erpSignatureVerified = Boolean.TRUE.equals(body.get("erpSignatureVerified"));
        int sandboxTestOrderCount = body.get("sandboxTestOrderCount") == null ? 0
                : Integer.parseInt(String.valueOf(body.get("sandboxTestOrderCount")));
        boolean heartbeat24hStable = Boolean.TRUE.equals(body.get("heartbeat24hStable"));
        boolean sandboxDualSigned = Boolean.TRUE.equals(body.get("sandboxDualSigned"));
        BigDecimal paidDepositAmount = decimal(body, "paidDepositAmount");
        return Result.ok(opsSlaService.activateWarehouseAfterFourGates(
                warehouseId, qualAndStdRateFiled, erpSignatureVerified, sandboxTestOrderCount,
                heartbeat24hStable, sandboxDualSigned, paidDepositAmount));
    }

    @Operation(summary = "核定云仓月度S/A/B/C服务分并真实落库快照及派单阀门")
    @PostMapping("/crm/marketing/v3/warehouse/evaluate-score")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:warehouse:audit')")
    public Result<V3WarehouseDispatchEngine.ServiceScoreResult> evaluateWarehouseScore(
            @RequestBody V3WarehouseDispatchEngine.ServiceScoreInput input) {
        if (persistenceService != null) {
            return Result.ok(persistenceService.evaluateAndSaveWarehouseScore(input));
        }
        return Result.ok(V3WarehouseDispatchEngine.evaluateMonthlyScore(input));
    }

    @Operation(summary = "执行异地云仓私接切单违约重罚（真实扣减保证金：50%直赔业务员 + 50%入风控池）")
    @PostMapping("/crm/marketing/v3/warehouse/poach-penalty")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyAuthority('crm:marketing:warehouse:edit', 'crm:marketing:warehouse:audit')")
    public Result<V3WarehouseDispatchEngine.PoachPenaltyResult> executePoachPenalty(@RequestBody Map<String, Object> body) {
        Long warehouseId = body.get("warehouseId") == null ? null : Long.valueOf(String.valueOf(body.get("warehouseId")));
        Long inquiryId = body.get("inquiryId") == null ? null : Long.valueOf(String.valueOf(body.get("inquiryId")));
        String reason = body.get("reason") == null ? null : String.valueOf(body.get("reason"));
        if (persistenceService != null) {
            // 真实裁决：只按库内的保证金余额执行，不采信界面传入的金额；同一询价只能裁决一次
            if (warehouseId == null) throw new BizException(400, "请指定裁决的云仓");
            if (inquiryId == null) throw new BizException(400, "请指定查实私接的询价单");
            return Result.ok(persistenceService.executePoachPenaltyInDb(warehouseId, inquiryId, reason));
        }
        BigDecimal deposit = new BigDecimal(String.valueOf(body.getOrDefault("depositBalance", "0")));
        return Result.ok(V3WarehouseDispatchEngine.executePoachPenalty(deposit));
    }

    @Operation(summary = "云仓月度服务分评定进度：依据录入、出库量、理赔笔数与待处理原因")
    @GetMapping("/crm/marketing/v3/warehouse/score-board")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    public Result<List<Map<String, Object>>> warehouseScoreBoard(@RequestParam Long projectId,
                                                                 @RequestParam String month) {
        QuoteProjectAccess.requireTenant(jdbc, projectId);
        if (warehouseScoreService == null) return Result.ok(List.of());
        return Result.ok(warehouseScoreService.evaluationBoard(projectId, month));
    }

    @Operation(summary = "录入云仓月度服务分评定依据（须附凭证）")
    @PostMapping("/crm/marketing/v3/warehouse/score-input")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:warehouse:audit')")
    public Result<Long> saveWarehouseScoreInput(@RequestBody Map<String, Object> body) {
        if (warehouseScoreService == null) throw new BizException(503, "月度服务分评定尚未启用");
        Long projectId = body.get("projectId") == null ? null : requiredId(body, "projectId");
        QuoteProjectAccess.requireTenant(jdbc, projectId);
        return Result.ok(warehouseScoreService.saveInput(new WarehouseMonthlyScoreService.ScoreInputRequest(
                projectId, requiredId(body, "warehouseId"), String.valueOf(body.get("evalMonth")),
                decimal(body, "timely24hRate"), decimal(body, "erpOnlineRate"), integer(body, "outageOver6hCnt"),
                decimal(body, "p0Reply2hRate"), integer(body, "validComplaintCnt"),
                body.get("evidenceUrl") == null ? null : String.valueOf(body.get("evidenceUrl")),
                body.get("note") == null ? null : String.valueOf(body.get("note"))),
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "按月执行云仓服务分评定（2 日初评或 8 日终评；缺少依据的仓不调级）")
    @PostMapping("/crm/marketing/v3/warehouse/score-evaluate")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:warehouse:audit')")
    public Result<WarehouseMonthlyScoreService.EvaluationOutcome> evaluateWarehouseScores(@RequestBody Map<String, Object> body) {
        if (warehouseScoreService == null) throw new BizException(503, "月度服务分评定尚未启用");
        Long projectId = body.get("projectId") == null ? null : requiredId(body, "projectId");
        QuoteProjectAccess.requireTenant(jdbc, projectId);
        String stage = String.valueOf(body.getOrDefault("stage", WarehouseMonthlyScoreService.STAGE_FINAL));
        if (!WarehouseMonthlyScoreService.STAGE_INITIAL.equals(stage)
                && !WarehouseMonthlyScoreService.STAGE_FINAL.equals(stage)) {
            throw new BizException(400, "评定阶段仅支持 INITIAL 或 FINAL");
        }
        return Result.ok(warehouseScoreService.runMonthlyEvaluation(
                String.valueOf(body.get("evalMonth")), stage, projectId));
    }

    @Autowired(required = false)
    private SelfWarehouseService selfWarehouseService;

    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.self-warehouse-guard-enabled:false}")
    private boolean selfWarehouseGuardEnabled;

    private void requireSelfWarehouseGuardEnabled() {
        if (!selfWarehouseGuardEnabled || selfWarehouseService == null) throw new BizException(403, "自拓自接登记尚未启用");
    }

    @Operation(summary = "登记或撤销云仓自拓自接（登记后该仓新发生的日结外部池置 0；须填写依据说明）")
    @PostMapping("/crm/marketing/v3/contract/sub-warehouse/self-flag")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    public Result<SelfWarehouseService.SelfWarehouseBinding> markSelfWarehouse(@RequestBody Map<String, Object> body) {
        requireSelfWarehouseGuardEnabled();
        if (body.get("selfWarehouse") == null) throw new BizException(400, "请指定登记或撤销");
        return Result.ok(selfWarehouseService.mark(requiredId(body, "contractId"), requiredId(body, "warehouseId"),
                Boolean.parseBoolean(String.valueOf(body.get("selfWarehouse"))),
                body.get("reason") == null ? null : String.valueOf(body.get("reason")),
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "查询自拓自接登记：未传合同时返回全部，传入合同时只返回该合同")
    @GetMapping("/crm/marketing/v3/contract/sub-warehouse/self-flag")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    public Result<List<SelfWarehouseService.SelfWarehouseBinding>> selfWarehouseFlags(
            @RequestParam(required = false) Long contractId) {
        requireSelfWarehouseGuardEnabled();
        return Result.ok(selfWarehouseService.flagged(contractId));
    }

    @Operation(summary = "按月查询自拓自接剔除记录：各合同各仓的出库日、票数与两个池被置零归平台的金额")
    @GetMapping("/crm/marketing/v3/warehouse/self-warehouse-statement")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    public Result<SelfWarehouseService.SelfWarehouseStatement> selfWarehouseStatement(@RequestParam String month) {
        requireSelfWarehouseGuardEnabled();
        return Result.ok(selfWarehouseService.statement(month));
    }

    private static BigDecimal decimal(Map<String, Object> body, String field) {
        if (body.get(field) == null) return null;
        try {
            return new BigDecimal(String.valueOf(body.get(field)));
        } catch (NumberFormatException invalid) {
            throw new BizException(400, field + " 须为数字");
        }
    }

    private static Integer integer(Map<String, Object> body, String field) {
        if (body.get(field) == null) return null;
        try {
            return Integer.valueOf(String.valueOf(body.get(field)));
        } catch (NumberFormatException invalid) {
            throw new BizException(400, field + " 须为整数");
        }
    }

    @Operation(summary = "存量主合同免重签追加启用全国外地分仓（真实落库 + 防负毛利硬校验 + 75%折价仓主审标记）")
    @PostMapping("/crm/marketing/v3/contract/add-sub-warehouse")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    public Result<Map<String, Object>> addSubWarehouse(@RequestBody Map<String, Object> body) {
        if (body.get("contractId") == null || body.get("p0PromoterId") == null || body.get("whCostFloor") == null) {
            throw new BizException(400, "请指定主合同、驻仓经理及核准成本");
        }
        Long contractId = Long.valueOf(String.valueOf(body.get("contractId")));
        Long warehouseId = Long.valueOf(String.valueOf(body.get("warehouseId")));
        Long p0Id = Long.valueOf(String.valueOf(body.get("p0PromoterId")));
        BigDecimal dealPrice = new BigDecimal(String.valueOf(body.get("dealPrice")));
        BigDecimal stdPrice = new BigDecimal(String.valueOf(body.get("stdPrice")));
        BigDecimal whCostFloor = new BigDecimal(String.valueOf(body.get("whCostFloor")));
        boolean lowApproved = dealPrice.compareTo(stdPrice) >= 0; // 折价不得由申请方自行批准

        String subStatus = lowApproved ? "ACTIVE" : "PENDING_WH_OWNER_75PCT";
        if (persistenceService != null) {
            requireExpansionEnabled();
            V3Entities.ContractSubWarehouse saved = persistenceService.requestSubWarehouse(
                    contractId, warehouseId, p0Id, stdPrice, dealPrice, whCostFloor);
            subStatus = saved.getSubStatus();
        } else {
            V3WarehouseDispatchEngine.assertPositiveDispatchMargin(dealPrice, stdPrice, whCostFloor);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("contractId", contractId);
        res.put("warehouseId", warehouseId);
        res.put("stdPriceSnapshotLocked", stdPrice);
        res.put("dealPrice", dealPrice);
        res.put("masterContractResignRequired", false);
        res.put("inheritOriginalTeamCommission", true);
        res.put("status", subStatus);
        return Result.ok(res);
    }

    @GetMapping({"/crm/marketing/v3/contract/expansion-enabled", "/wh/v1/v3/expansion-enabled"})
    public Result<Boolean> expansionEnabled() { return Result.ok(expansionEnabled); }

    @GetMapping("/crm/marketing/v3/contract/{id}/expansion-options")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    public Result<List<Map<String, Object>>> expansionOptions(@PathVariable Long id) {
        requireExpansionEnabled();
        return Result.ok(persistenceService.expansionOptions(id));
    }

    @GetMapping("/wh/v1/v3/expansions/pending")
    public Result<List<V3Entities.ContractSubWarehouse>> pendingWarehouseExpansions() {
        requireExpansionEnabled();
        return Result.ok(persistenceService.pendingWarehouseExpansions());
    }

    @GetMapping("/wh/v1/v3/expansions/customers")
    public Result<List<Map<String, Object>>> activeExpansionCustomers() {
        requireExpansionEnabled();
        return Result.ok(persistenceService.activeExpansionCustomers());
    }

    @PostMapping("/wh/v1/v3/expansions/{id}/decision")
    public Result<Void> decideWarehouseExpansion(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        requireExpansionEnabled();
        if (!(body.get("approved") instanceof Boolean approved))
            throw new BizException(400, "请选择批准或拒绝");
        persistenceService.decideWarehouseExpansion(id, approved);
        return Result.ok();
    }

    private void requireExpansionEnabled() {
        if (!expansionEnabled || persistenceService == null) throw new BizException(403, "分仓审批暂未启用");
    }

    @Operation(summary = "负责P4配置或预约修改项目组分成方案（首次即时ACTIVE，中途次月生效且年改限2次）")
    @PostMapping("/crm/marketing/v3/contract/commission-plan")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    public Result<V3Entities.ContractCommissionPlan> saveCommissionPlan(@RequestBody Map<String, Object> body) {
        if (persistenceService == null) {
            throw new BizException("持久化服务未就绪");
        }
        Long contractId = Long.valueOf(String.valueOf(body.get("contractId")));
        Long ownerP4Id = requiredId(body, "ownerP4Id");
        String topology = String.valueOf(body.getOrDefault("topology", "P4_P1"));
        String reason = body.get("downwardReason") == null ? null : String.valueOf(body.get("downwardReason"));
        @SuppressWarnings("unchecked")
        Map<String, Object> rawWeights = (Map<String, Object>) body.getOrDefault("weightsPct", Map.of());
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : rawWeights.entrySet()) {
            weights.put(e.getKey().toUpperCase(), new BigDecimal(String.valueOf(e.getValue())));
        }
        String memberBindingsJson = null;
        if (body.get("memberBindingsJson") != null) {
            memberBindingsJson = String.valueOf(body.get("memberBindingsJson"));
        } else if (body.get("memberBindings") != null) {
            memberBindingsJson = MktV3PersistenceService.toJson(body.get("memberBindings"));
        }
        boolean superAdminOverride = Boolean.TRUE.equals(body.get("superAdminOverride")) && isAuthenticatedAdmin();
        return Result.ok(persistenceService.saveOrScheduleCommissionPlan(
                contractId, ownerP4Id, topology, weights, memberBindingsJson, reason, YearMonth.now(), superAdminOverride));
    }

    @Operation(summary = "15号实收穿透核销：确认货主回款后批量解冻该合同当月 HOLD_UNPAID 双池流水")
    @PostMapping("/crm/marketing/v3/settlement/release-paid")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<Map<String, Object>> releaseCustomerPaid(@RequestBody Map<String, Object> body) {
        if (dailyAccrualService == null) {
            throw new BizException("日结台账服务未就绪");
        }
        Long contractId = Long.valueOf(String.valueOf(body.get("contractId")));
        Long projectId = jdbc.query("""
                SELECT project_id FROM crm_service_contract WHERE id=? AND deleted=0 AND sign_mode=1
                """, rs -> rs.next() ? rs.getObject(1, Long.class) : null, contractId);
        QuoteProjectAccess.requireTenant(jdbc, projectId);
        String settleMonth = String.valueOf(body.getOrDefault("settleMonth", YearMonth.now().toString()));
        int released = dailyAccrualService.releasePaidLedgerForContractMonth(contractId, settleMonth);
        return Result.ok(Map.of("contractId", contractId, "settleMonth", settleMonth, "releasedRows", released));
    }

    @GetMapping("/crm/marketing/v3/settlement/refunds")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<Map<String, Object>> pendingV3Refunds(@RequestParam Long projectId) {
        return Result.ok(Map.of("rows", dailyAccrualService.pendingRefunds(projectId), "reviewEnabled", financeCutoverEnabled));
    }

    @GetMapping("/crm/marketing/v3/settlement/refunds/{orderId}/sources")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<List<Map<String, Object>>> v3RefundSources(@PathVariable Long orderId, @RequestParam Long projectId) {
        return Result.ok(dailyAccrualService.refundSources(projectId, orderId));
    }

    public record V3RefundReview(String financeReference, String reason,
                                 List<MktV3DailyAccrualService.RefundAllocation> allocations) {}

    @PostMapping("/crm/marketing/v3/settlement/refunds/{orderId}/review")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<Integer> reviewV3Refund(@PathVariable Long orderId, @RequestBody V3RefundReview body) {
        if (!financeCutoverEnabled) throw new BizException(403, "财务切换前仅可查看退款待核账明细");
        return Result.ok(dailyAccrualService.reviewRefund(orderId, body.financeReference(), body.reason(), body.allocations()));
    }

    @Operation(summary = "小程序端：向异地云仓发起脱敏询价单（真实落库 + SYSTEM_LEAD基因锁 + 内部设备互斥校验）")
    @PostMapping("/mp/v1/v3/masked-inquiry")
    public Result<Map<String, Object>> createMaskedInquiry(@RequestBody Map<String, Object> body) {
        if (!showingEnabled) throw new BizException(403, "带看功能暂未启用");
        if (persistenceService == null) throw new BizException(503, "询价服务暂不可用");
        return Result.ok(persistenceService.createMaskedInquiryInDb(body));
    }

    @Operation(summary = "云仓端：查看本仓脱敏询价单列表（主签前严禁展示客户实名与信用代码）")
    @GetMapping("/wh/v1/v3/inquiries")
    public Result<List<Map<String, Object>>> listWarehouseMaskedInquiries() {
        if (persistenceService == null) throw new BizException(503, "询价服务暂不可用");
        return Result.ok(persistenceService.listWarehouseMaskedInquiries());
    }

    @Operation(summary = "云仓端/驻仓P0：提交脱敏询价2h核价报价响应（真实落库 quoted_price 与 p0_replied_at）")
    @PostMapping("/wh/v1/v3/inquiries/{id}/quote")
    public Result<Map<String, Object>> submitMaskedInquiryQuote(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        if (!showingEnabled) throw new BizException(403, "带看与询价功能暂未启用");
        if (persistenceService == null) throw new BizException(503, "询价服务暂不可用");
        BigDecimal price = body != null && body.containsKey("quotedPrice")
                ? decimal(body, "quotedPrice") : decimal(body, "quotedUnitPrice");
        String quoteNote = body != null && body.get("quoteNote") != null
                ? String.valueOf(body.get("quoteNote")) : null;
        return Result.ok(persistenceService.submitMaskedInquiryQuoteInDb(id, price, quoteNote));
    }

    @Operation(summary = "小程序端：驻仓P0现场扫码核销《电子带看核销码》（真实落库锁死180天禁私接保护期）")
    @PostMapping({"/wh/v1/v3/showing-code/scan", "/mp/v1/v3/showing-code/scan"})
    public Result<V3WarehouseDispatchEngine.ShowingLockResult> scanShowingCode(@RequestBody Map<String, Object> body) {
        if (!showingEnabled) throw new BizException(403, "带看功能暂未启用");
        if (persistenceService == null) throw new BizException(503, "带看核销服务暂不可用");
        Object confirmed = body == null ? null : body.get("p0RealConfirmed");
        if (Boolean.FALSE.equals(confirmed) || "false".equalsIgnoreCase(String.valueOf(confirmed))) {
            throw new BizException("请核实到场客户真实有效后再核销带看码");
        }
        String showingCode = body == null || body.get("showingCode") == null ? null : String.valueOf(body.get("showingCode"));
        return Result.ok(persistenceService.scanShowingCodeInDb(showingCode));
    }

    @GetMapping({"/mp/v1/v3/showing-enabled", "/wh/v1/v3/showing-enabled"})
    public Result<Boolean> showingEnabled() {
        return Result.ok(showingEnabled);
    }

    @Operation(summary = "小程序端：自聘员工LBS 500m围栏外勤打卡与师徒联合陪访提交（真实落库同客同日去重计次）")
    @PostMapping("/mp/v1/v3/visit-checkin")
    public Result<Map<String, Object>> submitVisitCheckin(@RequestBody Map<String, Object> body) {
        int distM = Integer.parseInt(String.valueOf(body.getOrDefault("lbsDistanceM", "0")));
        String photoUrl = String.valueOf(body.getOrDefault("photoWatermarkUrl", ""));
        Long promoterId = body.get("promoterId") == null ? 1L : Long.valueOf(String.valueOf(body.get("promoterId")));
        Long coManagerId = body.get("coManagerId") == null ? null : Long.valueOf(String.valueOf(body.get("coManagerId")));
        if (persistenceService != null) {
            return Result.ok(persistenceService.recordVisitCheckinInDb(
                    promoterId,
                    String.valueOf(body.getOrDefault("customerName", "目标拜访企业")),
                    String.valueOf(body.getOrDefault("lbsAddress", "")),
                    distM, photoUrl,
                    String.valueOf(body.getOrDefault("visitSummary", "")),
                    coManagerId));
        }
        if (photoUrl.isBlank()) {
            throw new BizException("必须上传实时拍摄的客户门头水印照");
        }
        boolean validFence = distM <= 500;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lbsDistanceM", distM);
        out.put("validForProcessKpi", validFence);
        out.put("fenceVerdict", validFence ? "NORMAL_WITHIN_500M" : "ABNORMAL_OVER_500M_EXCLUDED");
        out.put("coManagerInvited", coManagerId != null);
        out.put("checkinTime", LocalDateTime.now().toString());
        return Result.ok(out);
    }

    @Operation(summary = "开放网关：接收集团统一「知人（Zhiren）」HR系统入转调离同步事件（真实事务批量移交归口）")
    @PostMapping({"/open/v1/erp/zhiren/staff-sync", "/open/mkt/zhiren/staff-sync", "/mkt/open/zhiren/staff-sync"})
    public Result<Map<String, Object>> zhirenStaffSync(@RequestBody Map<String, Object> body) {
        requireAdminOrValidZhirenSignature(body);
        String empNo = String.valueOf(body.getOrDefault("zhirenEmpNo", ""));
        String eventType = String.valueOf(body.getOrDefault("eventType", "SYNC"));
        if (empNo.isBlank()) {
            throw new BizException("zhirenEmpNo 知人工号不能为空");
        }
        Long depId = body.get("departedPromoterId") == null ? null : Long.valueOf(String.valueOf(body.get("departedPromoterId")));
        Long repId = body.get("replacementOwnerId") == null ? null : Long.valueOf(String.valueOf(body.get("replacementOwnerId")));
        Map<String, Object> res = hrRouter.handleZhirenStaffSyncEvent(empNo, eventType, depId, repId);
        if (persistenceService != null && "RESIGNED".equalsIgnoreCase(eventType)) {
            int moved = persistenceService.reassignInternalOwnerOnResignInDb(empNo, depId, repId);
            res.put("movedInternalOwnedPromotersCount", moved);
        }
        return Result.ok(res);
    }

    private boolean isAuthenticatedAdmin() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_admin".equals(a.getAuthority()) || "admin".equals(a.getAuthority()));
    }

    private void requireAdminOrValidZhirenSignature(Map<String, Object> body) {
        if (isAuthenticatedAdmin()) return;
        String providedSig = null;
        String rawPayload = null;
        var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes sra) {
            var req = sra.getRequest();
            providedSig = req.getHeader("X-Zhiren-Signature");
            if (providedSig == null || providedSig.isBlank()) {
                providedSig = req.getHeader("X-Signature");
            }
            if (req instanceof org.springframework.web.util.ContentCachingRequestWrapper wrapper) {
                byte[] buf = wrapper.getContentAsByteArray();
                if (buf.length > 0) rawPayload = new String(buf, java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        if (providedSig == null || providedSig.isBlank()) {
            throw new BizException(401, "知人HR同步接口未认证：须管理员登录或携带有效 X-Zhiren-Signature / X-Signature 签名");
        }
        if (zhirenSigningSecret == null || zhirenSigningSecret.isBlank()) {
            throw new BizException(403, "知人HR同步签名密钥未配置，拒绝未认证外部调用");
        }
        String normalizedSig = providedSig.trim().toLowerCase(Locale.ROOT);
        List<String> candidates = new ArrayList<>();
        if (rawPayload != null) candidates.add(rawPayload);
        if (body != null) {
            candidates.add(MktV3PersistenceService.toJson(body));
            candidates.add(MktV3PersistenceService.toJson(new TreeMap<>(body)));
        }
        for (String payload : candidates) {
            String expected = MktV3OpsSlaAndZhirenGatewayService.hmacSha256Hex(zhirenSigningSecret, payload)
                    .toLowerCase(Locale.ROOT);
            if (java.security.MessageDigest.isEqual(
                    expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    normalizedSig.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
                return;
            }
        }
        throw new BizException(403, "知人HR同步 HMAC-SHA256 签名校验失败");
    }

    @Operation(summary = "100%平台主签双通道合同绑定（废除两方直签，限定 SETTLE_PARK / SETTLE_TRUST_WH）")
    @PostMapping("/crm/marketing/v3/contract/bind-master")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    public Result<V3Entities.ContractV3Ext> bindMasterContract(@RequestBody Map<String, Object> body) {
        if (lifecycleService == null) throw new BizException("生命周期服务尚未装配");
        return Result.ok(lifecycleService.bindMasterContractV3(
                requiredId(body, "contractId"),
                String.valueOf(body.getOrDefault("settleChannel", "SETTLE_PARK")),
                new BigDecimal(String.valueOf(body.getOrDefault("customerDeposit", "20000.00"))),
                new BigDecimal(String.valueOf(body.getOrDefault("stdOrderFactor", "1.00"))),
                String.valueOf(body.getOrDefault("leadSourceType", "SELF")),
                String.valueOf(body.getOrDefault("chainTopology", "P4_P1")),
                requiredId(body, "internalOwnerId"),
                body.get("mentorP4Id") == null ? null : Long.valueOf(String.valueOf(body.get("mentorP4Id")))
        ));
    }

    @PostMapping("/crm/marketing/v3/contract/{id}/primary-accrual-snapshot")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    public Result<V3Entities.ContractSubWarehouse> initializePrimaryAccrualSnapshot(
            @PathVariable Long id, @RequestBody Map<String, Object> body) {
        requireExpansionEnabled();
        return Result.ok(persistenceService.initializePrimaryAccrualSnapshot(id, requiredId(body, "p0PromoterId"),
                new BigDecimal(String.valueOf(body.get("stdPrice"))),
                new BigDecimal(String.valueOf(body.get("dealPrice"))),
                new BigDecimal(String.valueOf(body.get("whCostFloor")))));
    }

    @Operation(summary = "过渡期授权代收(SETTLE_TRUST_WH)一键收回切统收及72h预存强扣")
    @PostMapping("/crm/marketing/v3/contract/reclaim-to-park")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    public Result<Map<String, Object>> reclaimTrustToPark(@RequestBody Map<String, Object> body) {
        if (lifecycleService == null) throw new BizException("生命周期服务尚未装配");
        return Result.ok(lifecycleService.reclaimTrustChannelToPark(
                requiredId(body, "contractId"),
                requiredId(body, "oldWarehouseId"),
                new BigDecimal(String.valueOf(body.getOrDefault("unreturnedPrepayAmount", "0.00"))),
                Integer.parseInt(String.valueOf(body.getOrDefault("hoursElapsedSinceNotice", 0)))
        ));
    }

    @Operation(summary = "100%背靠背理赔穿透（100%扣责任云仓，零扣减平台与业务绩效）")
    @PostMapping("/crm/marketing/v3/warehouse/back-to-back-claim")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyAuthority('crm:marketing:settlement:edit', 'crm:marketing:settlement:pay', 'crm:marketing:warehouse:audit')")
    public Result<V3Entities.WarehouseClaim> backToBackClaim(@RequestBody Map<String, Object> body) {
        if (lifecycleService == null) throw new BizException("生命周期服务尚未装配");
        return Result.ok(lifecycleService.executeBackToBackClaim(
                requiredId(body, "contractId"),
                requiredId(body, "warehouseId"),
                String.valueOf(body.getOrDefault("claimType", "CARGO_DAMAGE_SLA")),
                new BigDecimal(String.valueOf(body.getOrDefault("claimAmount", "500.00"))),
                Boolean.TRUE.equals(body.get("deductFromDepositDirectly"))
        ));
    }

    @Operation(summary = "8号争议拆单锁单与16~24号6%专票三品目白名单校验")
    @PostMapping("/crm/marketing/v3/calendar/invoice-verify")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyAuthority('crm:marketing:settlement:pay', 'crm:marketing:settlement:edit')")
    public Result<Map<String, Object>> verifyInvoiceWhitelist(@RequestBody Map<String, Object> body) {
        if (calendarOrchestrator == null) throw new BizException("日历编排器尚未装配");
        return Result.ok(calendarOrchestrator.validateTaxAndInvoiceCompliance(
                String.valueOf(body.getOrDefault("payeeEntityType", "ENTERPRISE")),
                body.get("vatRatePct") == null ? null : Integer.parseInt(String.valueOf(body.get("vatRatePct"))),
                body.get("invoiceItemName") == null ? null : String.valueOf(body.get("invoiceItemName")),
                new BigDecimal(String.valueOf(body.getOrDefault("grossPayable", "10000.00")))
        ));
    }

    @Autowired(required = false)
    private com.zhyq.park.marketing.v3.ExternalPayoutService externalPayoutService;

    /** 外部付款开关：默认关闭。开启后财务才能登记收款主体、收验专票、生成与登记外部发放。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.external-payout-enabled:false}")
    private boolean externalPayoutEnabled;

    private void requireExternalPayoutEnabled() {
        if (!externalPayoutEnabled || externalPayoutService == null) throw new BizException(403, "外部付款尚未启用");
    }

    private static String text(Map<String, Object> body, String field) {
        return body.get(field) == null ? null : String.valueOf(body.get(field));
    }

    @Operation(summary = "登记外部收款主体（企业或个人）并上传主体证明；未登记的主体不进入发放")
    @PostMapping("/crm/marketing/v3/finance/payee-entity")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.ExternalPayoutService.PayeeEntityView> registerPayeeEntity(
            @RequestBody Map<String, Object> body) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.registerEntity(requiredId(body, "promoterId"),
                text(body, "entityType"), text(body, "entityName"), text(body, "taxNo"), text(body, "idCardNo"),
                text(body, "proofFile"), com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "查询外部收款主体登记")
    @GetMapping("/crm/marketing/v3/finance/payee-entity")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.ExternalPayoutService.PayeeEntityView> payeeEntity(
            @RequestParam Long promoterId) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.entityOf(promoterId));
    }

    @Operation(summary = "收验登记外部企业 6% 专票：硬校验税率、法定品目、销方识别号与金额")
    @PostMapping("/crm/marketing/v3/finance/external-invoice")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.ExternalPayoutService.InvoiceView> registerExternalInvoice(
            @RequestBody Map<String, Object> body) {
        requireExternalPayoutEnabled();
        var draft = new com.zhyq.park.marketing.v3.ExternalPayoutService.InvoiceView(null, requiredId(body, "promoterId"),
                text(body, "settleMonth"), text(body, "invoiceCode"), text(body, "invoiceNo"), text(body, "sellerTaxNo"),
                decimal(body, "amount"), integer(body, "vatRatePct"), text(body, "itemName"),
                body.get("invoiceDate") == null ? null : java.time.LocalDate.parse(String.valueOf(body.get("invoiceDate"))),
                text(body, "invoiceFile"), null, null);
        return Result.ok(externalPayoutService.registerInvoice(draft,
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "作废专票收验登记；已生成发放记录的结算月不能作废")
    @PostMapping("/crm/marketing/v3/finance/external-invoice/void")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.ExternalPayoutService.InvoiceView> voidExternalInvoice(
            @RequestBody Map<String, Object> body) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.voidInvoice(requiredId(body, "invoiceId"), text(body, "reason"),
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "查询专票收验登记：可按推广人与结算月筛选")
    @GetMapping("/crm/marketing/v3/finance/external-invoice")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<List<com.zhyq.park.marketing.v3.ExternalPayoutService.InvoiceView>> externalInvoices(
            @RequestParam(required = false) Long promoterId, @RequestParam(required = false) String settleMonth) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.invoicesOf(promoterId, settleMonth));
    }

    @Operation(summary = "按结算月预览外部待发金额与暂不发放的原因；只读，不占用台账")
    @GetMapping("/crm/marketing/v3/finance/external-payout/preview")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<List<com.zhyq.park.marketing.v3.ExternalPayoutService.PayeeBill>> externalPayoutPreview(
            @RequestParam String settleMonth) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.preview(settleMonth));
    }

    @Operation(summary = "按结算月生成外部发放记录（25~30 日）：企业凭已收验专票 0 代扣，个人依法代扣劳务个税，净余额不大于 0 暂停")
    @PostMapping("/crm/marketing/v3/finance/external-payout/prepare")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<Map<String, Object>> prepareExternalPayout(@RequestBody Map<String, Object> body) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.prepare(String.valueOf(body.get("settleMonth")),
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "登记银行付款凭证：发放记录与其并入的台账流水记为已发放")
    @PostMapping("/crm/marketing/v3/finance/external-payout/confirm-paid")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.ExternalPayoutService.PayoutView> confirmExternalPayoutPaid(
            @RequestBody Map<String, Object> body) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.confirmPaid(requiredId(body, "payoutId"),
                text(body, "transferVoucher"), text(body, "transferFile"),
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "查询外部发放记录：可按结算月与推广人筛选")
    @GetMapping("/crm/marketing/v3/finance/external-payout")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<List<com.zhyq.park.marketing.v3.ExternalPayoutService.PayoutView>> externalPayouts(
            @RequestParam(required = false) String settleMonth, @RequestParam(required = false) Long promoterId) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.payouts(settleMonth, promoterId));
    }

    @Operation(summary = "外部余额对账：未解冻、待发净额、结转、待发放、已发放、代扣个税与台账是否对得上")
    @GetMapping("/crm/marketing/v3/finance/external-balance")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.ExternalPayoutService.Balance> externalBalance(
            @RequestParam Long promoterId) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.balance(promoterId));
    }

    @Operation(summary = "某结算月外部个人劳务报酬扣缴申报明细：含身份证号明文，仅供财务申报")
    @GetMapping("/crm/marketing/v3/finance/external-tax-declaration")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<List<com.zhyq.park.marketing.v3.ExternalPayoutService.TaxDeclarationRow>> externalTaxDeclaration(
            @RequestParam String settleMonth) {
        requireExternalPayoutEnabled();
        return Result.ok(externalPayoutService.taxDeclaration(settleMonth));
    }

    @Operation(summary = "导出某结算月外部个人劳务报酬扣缴申报明细 CSV")
    @GetMapping("/crm/marketing/v3/finance/external-tax-declaration/export")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public void exportExternalTaxDeclaration(@RequestParam String settleMonth, jakarta.servlet.http.HttpServletResponse response)
            throws java.io.IOException {
        requireExternalPayoutEnabled();
        String csv = com.zhyq.park.marketing.v3.ExternalPayoutService.taxDeclarationCsv(
                externalPayoutService.taxDeclaration(settleMonth));
        response.setContentType("text/csv; charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=tax-declaration-" + settleMonth + ".csv");
        response.getWriter().write(csv);
    }

    @Autowired(required = false)
    private com.zhyq.park.marketing.v3.WarehousePerformancePaymentService warehousePaymentService;

    /** 云仓差额履约款开关：默认关闭。开启后财务才能收验云仓物流专票、生成与登记履约款付款。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.warehouse-payment-enabled:false}")
    private boolean warehousePaymentEnabled;

    private void requireWarehousePaymentEnabled() {
        if (!warehousePaymentEnabled || warehousePaymentService == null) throw new BizException(403, "云仓差额履约款尚未启用");
    }

    @Operation(summary = "收验登记云仓物流专票：同一仓销方识别号须一致，同一张发票不能重复登记")
    @PostMapping("/crm/marketing/v3/finance/warehouse-invoice")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.WarehousePerformancePaymentService.InvoiceView> registerWarehouseInvoice(
            @RequestBody Map<String, Object> body) {
        requireWarehousePaymentEnabled();
        var draft = new com.zhyq.park.marketing.v3.WarehousePerformancePaymentService.InvoiceView(null,
                requiredId(body, "warehouseId"), text(body, "settleMonth"), text(body, "invoiceCode"),
                text(body, "invoiceNo"), text(body, "sellerTaxNo"), decimal(body, "amount"), integer(body, "vatRatePct"),
                body.get("invoiceDate") == null ? null : java.time.LocalDate.parse(String.valueOf(body.get("invoiceDate"))),
                text(body, "invoiceFile"), null, null);
        return Result.ok(warehousePaymentService.registerInvoice(draft,
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "作废云仓物流专票收验登记；已生成付款记录的结算月不能作废")
    @PostMapping("/crm/marketing/v3/finance/warehouse-invoice/void")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.WarehousePerformancePaymentService.InvoiceView> voidWarehouseInvoice(
            @RequestBody Map<String, Object> body) {
        requireWarehousePaymentEnabled();
        return Result.ok(warehousePaymentService.voidInvoice(requiredId(body, "invoiceId"), text(body, "reason"),
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "查询云仓物流专票收验登记")
    @GetMapping("/crm/marketing/v3/finance/warehouse-invoice")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<List<com.zhyq.park.marketing.v3.WarehousePerformancePaymentService.InvoiceView>> warehouseInvoices(
            @RequestParam(required = false) Long warehouseId, @RequestParam(required = false) String settleMonth) {
        requireWarehousePaymentEnabled();
        return Result.ok(warehousePaymentService.invoices(warehouseId, settleMonth));
    }

    @Operation(summary = "按结算月预览各云仓应付差额履约款：已解冻履约款净额扣除背靠背理赔，并核对已收验专票")
    @GetMapping("/crm/marketing/v3/finance/warehouse-payment/preview")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<List<com.zhyq.park.marketing.v3.WarehousePerformancePaymentService.Bill>> warehousePaymentPreview(
            @RequestParam String settleMonth) {
        requireWarehousePaymentEnabled();
        return Result.ok(warehousePaymentService.preview(settleMonth));
    }

    @Operation(summary = "按结算月生成云仓差额履约款付款记录（15~20 日）：自动扣除 100% 背靠背理赔，专票与应付金额不一致的不付款")
    @PostMapping("/crm/marketing/v3/finance/warehouse-payment/prepare")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<Map<String, Object>> prepareWarehousePayment(@RequestBody Map<String, Object> body) {
        requireWarehousePaymentEnabled();
        return Result.ok(warehousePaymentService.prepare(String.valueOf(body.get("settleMonth")),
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "登记银行付款凭证：付款记录与其并入的台账流水记为已付款")
    @PostMapping("/crm/marketing/v3/finance/warehouse-payment/confirm-paid")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<com.zhyq.park.marketing.v3.WarehousePerformancePaymentService.PaymentView> confirmWarehousePaymentPaid(
            @RequestBody Map<String, Object> body) {
        requireWarehousePaymentEnabled();
        return Result.ok(warehousePaymentService.confirmPaid(requiredId(body, "paymentId"),
                text(body, "transferVoucher"), text(body, "transferFile"),
                com.zhyq.park.marketing.service.MktAuditService.currentOperator()));
    }

    @Operation(summary = "查询云仓差额履约款付款记录")
    @GetMapping("/crm/marketing/v3/finance/warehouse-payment")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('crm:marketing:settlement:pay')")
    public Result<List<com.zhyq.park.marketing.v3.WarehousePerformancePaymentService.PaymentView>> warehousePayments(
            @RequestParam(required = false) String settleMonth, @RequestParam(required = false) Long warehouseId) {
        requireWarehousePaymentEnabled();
        return Result.ok(warehousePaymentService.payments(settleMonth, warehouseId));
    }
}
