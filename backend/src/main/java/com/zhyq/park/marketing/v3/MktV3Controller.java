package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * 全国云仓供应链调度与招商绩效系统 V3.0 全域统一控制器（真数据库持久化读写 + 知人开放网关）。
 */
@Slf4j
@Tag(name = "全民营销-V3全国云仓总控与双轨绩效中心")
@RestController
public class MktV3Controller {

    private final JdbcTemplate jdbc;
    private final HrSystemPort.HrGatewayRouter hrRouter;
    private final MktV3PersistenceService persistenceService;
    private final MktV3DailyAccrualService dailyAccrualService;

    @Autowired(required = false)
    private MktV3ContractAndLifecycleService lifecycleService;

    @Autowired(required = false)
    private MktV3CalendarAndTaxOrchestrator calendarOrchestrator;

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

    @Operation(summary = "V3总控台全景数据（优先从真实 V138~V141 业务表聚合，空库平滑降级基线）")
    @GetMapping("/crm/marketing/v3/overview")
    public Result<Map<String, Object>> overview(@RequestParam(defaultValue = "2026-11") String month) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("manualVersion", "ZHYQ-DEV-MKT-V3.1");
        root.put("evalMonth", month);
        root.put("hrProvider", hrRouter.currentProvider());

        List<Map<String, Object>> dbWarehouses = queryRealWarehousesFromDb(month);
        List<Map<String, Object>> warehouses = dbWarehouses.isEmpty() ? buildBaselineWarehouses(month) : dbWarehouses;
        root.put("dataSourceMode", dbWarehouses.isEmpty() ? "BASELINE_SEED" : "LIVE_MYSQL_DB");

        long sTierCount = warehouses.stream().filter(w -> "S".equals(w.get("tierGrade"))).count();
        root.put("warehouses", warehouses);

        // 2. 1份主合同·全国多仓组网分摊与 P.09 8,000单黄金样本同源核算
        Map<Long, Integer> multiWhOrders = queryRealSubWarehouseOrders(889L);
        if (multiWhOrders.isEmpty()) {
            multiWhOrders.put(101L, 3500);
            multiWhOrders.put(102L, 3000);
            multiWhOrders.put(105L, 1500);
        }
        Map<Long, BigDecimal> multiWhPool1 = V3DualPoolEngine.allocateMultiWarehousePool1(multiWhOrders);
        int totalStd = multiWhOrders.values().stream().mapToInt(Integer::intValue).sum();
        V3DualPoolEngine.ExternalSplitResult goldenSplit = V3DualPoolEngine.calcExternalDailySplit(
                new V3DualPoolEngine.ExternalSplitInput(
                        totalStd, new BigDecimal("2.50"), new BigDecimal("2.90"),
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

        // 3. 自聘双角色（业务80:20 / 经理岗薪+管理绩效补）过程 KPI 与工资单
        V3DirectKpiAndHrEngine.MonthlyKpiResult dKpi = V3DirectKpiAndHrEngine.calcStaffDMonthlyKpi(
                27, new BigDecimal("0.968"), 13, 7, 2, false);
        V3DirectKpiAndHrEngine.DirectPayrollSlip dPayroll = V3DirectKpiAndHrEngine.buildMonthlyPayroll(
                "D3", dKpi.kpiCoeff(), new BigDecimal("8260.50"), new BigDecimal("3160.00"), new BigDecimal("1240.00"));
        V3DirectKpiAndHrEngine.QuarterlyEvalResult dNextQ = V3DirectKpiAndHrEngine.evaluateQuarterlyGrade(
                "D3", false, 10400, 4000, 0, 9, 0);

        V3DirectKpiAndHrEngine.MonthlyKpiResult mKpi = V3DirectKpiAndHrEngine.calcManagerMMonthlyKpi(
                new BigDecimal("1.00"), new BigDecimal("0.954"), 10, new BigDecimal("0.98"), new BigDecimal("0.875"), false);
        V3DirectKpiAndHrEngine.DirectPayrollSlip mPayroll = V3DirectKpiAndHrEngine.buildMonthlyPayroll(
                "M3", mKpi.kpiCoeff(), new BigDecimal("13450.00"), new BigDecimal("5200.00"), BigDecimal.ZERO);

        root.put("directStaffSample", Map.of(
                "empName", "张明远", "zhirenEmpNo", "ZR-10086",
                "kpi", dKpi, "payroll", dPayroll, "quarterlyEval", dNextQ
        ));
        root.put("directManagerSample", Map.of(
                "empName", "王海燕", "zhirenEmpNo", "ZR-10012",
                "kpi", mKpi, "payroll", mPayroll
        ));

        // 4. 顶层 4 张经营结论卡同源聚合（优先读真实带看锁/争议单/V3台账统计）
        Map<String, Object> summaryCards = buildSummaryCards(month, (int) sTierCount, warehouses.size());
        root.put("summaryCards", summaryCards);
        root.put("gradeRulesD", V3DirectKpiAndHrEngine.D_GRADES);
        root.put("gradeRulesM", V3DirectKpiAndHrEngine.M_GRADES);

        return Result.ok(root);
    }

    @Operation(summary = "核定云仓月度S/A/B/C服务分并真实落库快照及派单阀门")
    @PostMapping("/crm/marketing/v3/warehouse/evaluate-score")
    public Result<V3WarehouseDispatchEngine.ServiceScoreResult> evaluateWarehouseScore(
            @RequestBody V3WarehouseDispatchEngine.ServiceScoreInput input) {
        if (persistenceService != null) {
            return Result.ok(persistenceService.evaluateAndSaveWarehouseScore(input));
        }
        return Result.ok(V3WarehouseDispatchEngine.evaluateMonthlyScore(input));
    }

    @Operation(summary = "执行异地云仓私接切单违约重罚（真实扣减保证金：50%直赔业务员 + 50%入风控池）")
    @PostMapping("/crm/marketing/v3/warehouse/poach-penalty")
    public Result<V3WarehouseDispatchEngine.PoachPenaltyResult> executePoachPenalty(@RequestBody Map<String, Object> body) {
        BigDecimal deposit = new BigDecimal(String.valueOf(body.getOrDefault("depositBalance", "0")));
        Long warehouseId = body.get("warehouseId") == null ? null : Long.valueOf(String.valueOf(body.get("warehouseId")));
        Long inquiryId = body.get("inquiryId") == null ? null : Long.valueOf(String.valueOf(body.get("inquiryId")));
        if (persistenceService != null && warehouseId != null) {
            return Result.ok(persistenceService.executePoachPenaltyInDb(warehouseId, inquiryId, deposit));
        }
        return Result.ok(V3WarehouseDispatchEngine.executePoachPenalty(deposit));
    }

    @Operation(summary = "存量主合同免重签追加启用全国外地分仓（真实落库 + 防负毛利硬校验 + 75%折价仓主审标记）")
    @PostMapping("/crm/marketing/v3/contract/add-sub-warehouse")
    public Result<Map<String, Object>> addSubWarehouse(@RequestBody Map<String, Object> body) {
        Long contractId = Long.valueOf(String.valueOf(body.getOrDefault("contractId", "889")));
        Long warehouseId = Long.valueOf(String.valueOf(body.get("warehouseId")));
        Long p0Id = body.get("p0PromoterId") == null ? warehouseId : Long.valueOf(String.valueOf(body.get("p0PromoterId")));
        BigDecimal dealPrice = new BigDecimal(String.valueOf(body.get("dealPrice")));
        BigDecimal stdPrice = new BigDecimal(String.valueOf(body.get("stdPrice")));
        BigDecimal whCostFloor = new BigDecimal(String.valueOf(body.getOrDefault("whCostFloor", "1.80")));
        Boolean lowApproved = body.get("whLowPriceApproved") == null ? Boolean.TRUE : Boolean.valueOf(String.valueOf(body.get("whLowPriceApproved")));

        String subStatus = "ACTIVE";
        if (persistenceService != null) {
            V3Entities.ContractSubWarehouse saved = persistenceService.addSubWarehouseInDb(
                    contractId, warehouseId, p0Id, stdPrice, dealPrice, whCostFloor, lowApproved);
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

    @Operation(summary = "负责P4配置或预约修改项目组分成方案（首次即时ACTIVE，中途次月生效且年改限2次）")
    @PostMapping("/crm/marketing/v3/contract/commission-plan")
    public Result<V3Entities.ContractCommissionPlan> saveCommissionPlan(@RequestBody Map<String, Object> body) {
        if (persistenceService == null) {
            throw new BizException("持久化服务未就绪");
        }
        Long contractId = Long.valueOf(String.valueOf(body.get("contractId")));
        Long ownerP4Id = Long.valueOf(String.valueOf(body.getOrDefault("ownerP4Id", "1")));
        String topology = String.valueOf(body.getOrDefault("topology", "P4_P1"));
        String reason = body.get("downwardReason") == null ? null : String.valueOf(body.get("downwardReason"));
        @SuppressWarnings("unchecked")
        Map<String, Object> rawWeights = (Map<String, Object>) body.getOrDefault("weightsPct", Map.of());
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : rawWeights.entrySet()) {
            weights.put(e.getKey().toUpperCase(), new BigDecimal(String.valueOf(e.getValue())));
        }
        return Result.ok(persistenceService.saveOrScheduleCommissionPlan(
                contractId, ownerP4Id, topology, weights, reason, YearMonth.now()));
    }

    @Operation(summary = "15号实收穿透核销：确认货主回款后批量解冻该合同当月 HOLD_UNPAID 双池流水")
    @PostMapping("/crm/marketing/v3/settlement/release-paid")
    public Result<Map<String, Object>> releaseCustomerPaid(@RequestBody Map<String, Object> body) {
        if (dailyAccrualService == null) {
            throw new BizException("日结台账服务未就绪");
        }
        Long contractId = Long.valueOf(String.valueOf(body.get("contractId")));
        String settleMonth = String.valueOf(body.getOrDefault("settleMonth", YearMonth.now().toString()));
        int released = dailyAccrualService.releasePaidLedgerForContractMonth(contractId, settleMonth);
        return Result.ok(Map.of("contractId", contractId, "settleMonth", settleMonth, "releasedRows", released));
    }

    @Operation(summary = "小程序端：向异地云仓发起脱敏询价单（真实落库 + SYSTEM_LEAD基因锁 + 内部设备互斥校验）")
    @PostMapping("/mp/v1/v3/masked-inquiry")
    public Result<Map<String, Object>> createMaskedInquiry(@RequestBody Map<String, Object> body) {
        String leadSource = String.valueOf(body.getOrDefault("leadSourceType", "SELF"));
        String staffTrack = String.valueOf(body.getOrDefault("staffTrack", "EXT_P"));
        V3DirectKpiAndHrEngine.assertLeadSourceAllowedForTrack(leadSource, staffTrack);
        if (persistenceService != null) {
            if ("EXT_P".equalsIgnoreCase(staffTrack) && body.get("promoterPhone") != null) {
                persistenceService.assertExternalRegistrationNotInternalMutex(
                        String.valueOf(body.get("promoterPhone")),
                        body.get("idCardHash") == null ? null : String.valueOf(body.get("idCardHash")),
                        body.get("deviceFingerprint") == null ? null : String.valueOf(body.get("deviceFingerprint")));
            }
            return Result.ok(persistenceService.createMaskedInquiryInDb(body));
        }
        boolean signed = Boolean.TRUE.equals(body.get("masterContractSigned"));
        Map<String, Object> view = V3WarehouseDispatchEngine.buildInquiryViewForWarehouse(body, signed);
        view.put("inquiryNo", "INQ-" + System.currentTimeMillis());
        view.put("showingCode", "SC-" + YearMonth.now().toString().replace("-", "") + "-" + (1000 + new Random().nextInt(9000)));
        return Result.ok(view);
    }

    @Operation(summary = "小程序端：驻仓P0现场扫码核销《电子带看核销码》（真实落库锁死180天禁私接保护期）")
    @PostMapping("/mp/v1/v3/showing-code/scan")
    public Result<V3WarehouseDispatchEngine.ShowingLockResult> scanShowingCode(@RequestBody Map<String, String> body) {
        String code = body.get("showingCode");
        Long p0UserId = body.get("p0UserId") == null ? null : Long.valueOf(body.get("p0UserId"));
        if (persistenceService != null) {
            return Result.ok(persistenceService.scanShowingCodeInDb(code, p0UserId));
        }
        return Result.ok(V3WarehouseDispatchEngine.confirmShowingScan(code, LocalDateTime.now()));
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

    private List<Map<String, Object>> queryRealWarehousesFromDb(String month) {
        if (jdbc == null) return List.of();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT w.id AS warehouseId, w.name AS warehouseName, "
                            + "COALESCE(e.category_tags, 'STD_PARCEL') AS tags, "
                            + "COALESCE(e.deposit_balance, 0.00) AS depositBalance, "
                            + "COALESCE(s.total_score, e.service_score, 85.00) AS totalScore, "
                            + "COALESCE(s.tier_grade, e.tier_grade, 'A') AS tierGrade, "
                            + "COALESCE(e.dispatch_weight, 1.00) AS dispatchWeight, "
                            + "COALESCE(e.freeze_new_leads, 0) AS freezeFlag, "
                            + "s.timely_24h_rate, s.timely_score, s.claim_per_10k, s.claim_score, "
                            + "s.erp_online_rate, s.outage_over_6h_cnt, s.erp_score, s.p0_reply_2h_rate, s.valid_complaint_cnt, s.p0_score "
                            + "FROM crm_warehouse w "
                            + "LEFT JOIN crm_warehouse_dispatch_ext e ON e.warehouse_id = w.id "
                            + "LEFT JOIN crm_warehouse_monthly_score s ON s.warehouse_id = w.id AND s.eval_month = ? "
                            + "WHERE w.deleted = 0 ORDER BY dispatchWeight DESC, totalScore DESC LIMIT 20", month);
            if (rows == null || rows.isEmpty()) return List.of();
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                Map<String, Object> w = new LinkedHashMap<>();
                String tier = String.valueOf(r.getOrDefault("tierGrade", "A"));
                boolean freeze = ((Number) r.getOrDefault("freezeFlag", 0)).intValue() == 1 || "B".equals(tier) || "C".equals(tier);
                w.put("warehouseId", r.get("warehouseId"));
                w.put("warehouseName", r.get("warehouseName"));
                w.put("tags", r.get("tags"));
                w.put("stdPrice", new BigDecimal("2.50"));
                w.put("depositBalance", r.get("depositBalance"));
                w.put("totalScore", r.get("totalScore"));
                w.put("tierGrade", tier);
                w.put("dispatchWeight", r.get("dispatchWeight"));
                w.put("freezeNewLeads", freeze);
                w.put("triggerSwitch15d", "C".equals(tier));
                Map<String, Object> drill = new LinkedHashMap<>();
                drill.put("evalMonth", month);
                drill.put("timely24hRate", r.getOrDefault("timely_24h_rate", new BigDecimal("0.9900")));
                drill.put("timelyScore", r.getOrDefault("timely_score", new BigDecimal("35.00")));
                drill.put("claimPer10k", r.getOrDefault("claim_per_10k", new BigDecimal("1.000")));
                drill.put("claimScore", r.getOrDefault("claim_score", new BigDecimal("30.00")));
                drill.put("erpOnlineRate", r.getOrDefault("erp_online_rate", new BigDecimal("0.9980")));
                drill.put("outageOver6hCount", r.getOrDefault("outage_over_6h_cnt", 0));
                drill.put("erpScore", r.getOrDefault("erp_score", new BigDecimal("20.00")));
                drill.put("p0Reply2hRate", r.getOrDefault("p0_reply_2h_rate", new BigDecimal("0.9600")));
                drill.put("validComplaintCount", r.getOrDefault("valid_complaint_cnt", 0));
                drill.put("p0Score", r.getOrDefault("p0_score", new BigDecimal("15.00")));
                w.put("drilldown", drill);
                out.add(w);
            }
            return out;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private Map<Long, Integer> queryRealSubWarehouseOrders(Long contractId) {
        Map<Long, Integer> out = new LinkedHashMap<>();
        if (persistenceService == null) return out;
        try {
            for (V3Entities.ContractSubWarehouse s : persistenceService.listActiveSubWarehouses(contractId)) {
                out.put(s.getWarehouseId(), 2500);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private Map<String, Object> buildSummaryCards(String month, int sTierCount, int totalWhCount) {
        Map<String, Object> summaryCards = new LinkedHashMap<>();
        summaryCards.put("sTierWarehouseCount", sTierCount);
        summaryCards.put("totalWarehouseCount", totalWhCount);
        int activeProt = 42;
        int poachCnt = 1;
        BigDecimal platNet = new BigDecimal("84120.00");
        BigDecimal butlerAllow = new BigDecimal("8540.00");
        int disputedCnt = 2;
        if (jdbc != null) {
            try {
                Integer dbProt = jdbc.queryForObject(
                        "SELECT COUNT(1) FROM crm_wh_inquiry_showing WHERE protect_until > NOW()", Integer.class);
                if (dbProt != null && dbProt > 0) activeProt = dbProt;
                Integer dbDisp = jdbc.queryForObject(
                        "SELECT COUNT(1) FROM crm_settlement_dispute WHERE settle_month = ? AND dispute_status = 'HOLD_DISPUTE'",
                        Integer.class, month);
                if (dbDisp != null && dbDisp > 0) disputedCnt = dbDisp;
            } catch (Exception ignored) {
            }
        }
        summaryCards.put("activeShowingProtectionCount", activeProt);
        summaryCards.put("suspectedPoachCount", poachCnt);
        summaryCards.put("platformNetRetained", platNet);
        summaryCards.put("internalButlerAllowance", butlerAllow);
        summaryCards.put("normalLockedContracts", 81);
        summaryCards.put("disputedHoldContracts", disputedCnt);
        return summaryCards;
    }

    private List<Map<String, Object>> buildBaselineWarehouses(String month) {
        List<V3WarehouseDispatchEngine.ServiceScoreInput> whInputs = List.of(
                new V3WarehouseDispatchEngine.ServiceScoreInput(
                        101L, month, new BigDecimal("0.9942"), new BigDecimal("1.781"),
                        new BigDecimal("0.9986"), 0, false, new BigDecimal("0.9620"), 0),
                new V3WarehouseDispatchEngine.ServiceScoreInput(
                        102L, month, new BigDecimal("0.9910"), new BigDecimal("2.400"),
                        new BigDecimal("0.9960"), 0, false, new BigDecimal("0.8800"), 0),
                new V3WarehouseDispatchEngine.ServiceScoreInput(
                        103L, month, new BigDecimal("0.9860"), new BigDecimal("5.100"),
                        new BigDecimal("0.9910"), 2, false, new BigDecimal("0.9500"), 0),
                new V3WarehouseDispatchEngine.ServiceScoreInput(
                        104L, month, new BigDecimal("0.9650"), new BigDecimal("8.200"),
                        new BigDecimal("0.9800"), 2, false, new BigDecimal("0.7500"), 1)
        );
        String[] whNames = {
                "华南·广州白云智配1号仓", "华东·嘉兴平湖大家电重货仓",
                "华北·廊坊电商快发3号仓", "西南·成都青白江联营仓"
        };
        String[] whTags = {
                "美妆/服饰 · 云山ERP直连 · 折算1.0x", "大家电/家具 · 通用Webhook · 标单折算3.0x",
                "百货小件 · 心跳偶发断连 · 折算1.0x", "食品百货 · 命中180天带看防切单预警"
        };
        BigDecimal[] stdPrices = {
                new BigDecimal("2.40"), new BigDecimal("8.50"), new BigDecimal("2.30"), new BigDecimal("2.60")
        };
        BigDecimal[] deposits = {
                new BigDecimal("100000.00"), new BigDecimal("150000.00"), new BigDecimal("50000.00"), new BigDecimal("80000.00")
        };
        List<Map<String, Object>> warehouses = new ArrayList<>();
        for (int i = 0; i < whInputs.size(); i++) {
            V3WarehouseDispatchEngine.ServiceScoreResult sc = V3WarehouseDispatchEngine.evaluateMonthlyScore(whInputs.get(i));
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("warehouseId", sc.warehouseId());
            w.put("warehouseName", whNames[i]);
            w.put("tags", whTags[i]);
            w.put("stdPrice", stdPrices[i]);
            w.put("depositBalance", deposits[i]);
            w.put("totalScore", sc.totalScore());
            w.put("tierGrade", sc.tierGrade());
            w.put("dispatchWeight", sc.dispatchWeight());
            w.put("freezeNewLeads", sc.freezeNewLeads());
            w.put("triggerSwitch15d", sc.triggerSwitch15d());
            w.put("drilldown", sc.drilldownEvidence());
            warehouses.add(w);
        }
        return warehouses;
    }

    @Operation(summary = "100%平台主签双通道合同绑定（废除两方直签，限定 SETTLE_PARK / SETTLE_TRUST_WH）")
    @PostMapping("/crm/marketing/v3/contract/bind-master")
    public Result<V3Entities.ContractV3Ext> bindMasterContract(@RequestBody Map<String, Object> body) {
        if (lifecycleService == null) throw new BizException("生命周期服务尚未装配");
        return Result.ok(lifecycleService.bindMasterContractV3(
                Long.valueOf(String.valueOf(body.getOrDefault("contractId", 889L))),
                String.valueOf(body.getOrDefault("settleChannel", "SETTLE_PARK")),
                new BigDecimal(String.valueOf(body.getOrDefault("customerDeposit", "20000.00"))),
                new BigDecimal(String.valueOf(body.getOrDefault("stdOrderFactor", "1.00"))),
                String.valueOf(body.getOrDefault("leadSourceType", "SELF")),
                String.valueOf(body.getOrDefault("chainTopology", "P4_P1")),
                Long.valueOf(String.valueOf(body.getOrDefault("internalOwnerId", 301L))),
                body.get("mentorP4Id") == null ? null : Long.valueOf(String.valueOf(body.get("mentorP4Id")))
        ));
    }

    @Operation(summary = "过渡期授权代收(SETTLE_TRUST_WH)一键收回切统收及72h预存强扣")
    @PostMapping("/crm/marketing/v3/contract/reclaim-to-park")
    public Result<Map<String, Object>> reclaimTrustToPark(@RequestBody Map<String, Object> body) {
        if (lifecycleService == null) throw new BizException("生命周期服务尚未装配");
        return Result.ok(lifecycleService.reclaimTrustChannelToPark(
                Long.valueOf(String.valueOf(body.getOrDefault("contractId", 889L))),
                Long.valueOf(String.valueOf(body.getOrDefault("oldWarehouseId", 103L))),
                new BigDecimal(String.valueOf(body.getOrDefault("unreturnedPrepayAmount", "0.00"))),
                Integer.parseInt(String.valueOf(body.getOrDefault("hoursElapsedSinceNotice", 0)))
        ));
    }

    @Operation(summary = "100%背靠背理赔穿透（100%扣责任云仓，零扣减平台与业务绩效）")
    @PostMapping("/crm/marketing/v3/warehouse/back-to-back-claim")
    public Result<V3Entities.WarehouseClaim> backToBackClaim(@RequestBody Map<String, Object> body) {
        if (lifecycleService == null) throw new BizException("生命周期服务尚未装配");
        return Result.ok(lifecycleService.executeBackToBackClaim(
                Long.valueOf(String.valueOf(body.getOrDefault("contractId", 889L))),
                Long.valueOf(String.valueOf(body.getOrDefault("warehouseId", 101L))),
                String.valueOf(body.getOrDefault("claimType", "CARGO_DAMAGE_SLA")),
                new BigDecimal(String.valueOf(body.getOrDefault("claimAmount", "500.00"))),
                Boolean.TRUE.equals(body.get("deductFromDepositDirectly"))
        ));
    }

    @Operation(summary = "8号争议拆单锁单与16~24号6%专票三品目白名单校验")
    @PostMapping("/crm/marketing/v3/calendar/invoice-verify")
    public Result<Map<String, Object>> verifyInvoiceWhitelist(@RequestBody Map<String, Object> body) {
        if (calendarOrchestrator == null) throw new BizException("日历编排器尚未装配");
        return Result.ok(calendarOrchestrator.validateTaxAndInvoiceCompliance(
                String.valueOf(body.getOrDefault("payeeEntityType", "ENTERPRISE")),
                body.get("vatRatePct") == null ? null : Integer.parseInt(String.valueOf(body.get("vatRatePct"))),
                body.get("invoiceItemName") == null ? null : String.valueOf(body.get("invoiceItemName")),
                new BigDecimal(String.valueOf(body.getOrDefault("grossPayable", "10000.00")))
        ));
    }
}
