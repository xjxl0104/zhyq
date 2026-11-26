package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * 全国云仓供应链调度与招商绩效系统 V3.0 全域统一控制器（管理后台 + 微信小程序 + 集团知人HR开放网关）。
 */
@Slf4j
@Tag(name = "全民营销-V3全国云仓总控与双轨绩效中心")
@RestController
@RequiredArgsConstructor
public class MktV3Controller {

    private final JdbcTemplate jdbc;
    private final HrSystemPort.HrGatewayRouter hrRouter;

    @Operation(summary = "V3总控台全景数据（含云仓S/A/B/C服务分、一单多仓组网、双轨归口、知人网关与同源L1/L2/L3下钻包）")
    @GetMapping("/crm/marketing/v3/overview")
    public Result<Map<String, Object>> overview(@RequestParam(defaultValue = "2026-11") String month) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("manualVersion", "ZHYQ-DEV-MKT-V3.0");
        root.put("evalMonth", month);
        root.put("hrProvider", hrRouter.currentProvider());

        // 1. 全国云仓 S/A/B/C 动态服务分实时评估与同源下钻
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
        int sTierCount = 0;
        for (int i = 0; i < whInputs.size(); i++) {
            V3WarehouseDispatchEngine.ServiceScoreResult sc = V3WarehouseDispatchEngine.evaluateMonthlyScore(whInputs.get(i));
            if ("S".equals(sc.tierGrade())) sTierCount++;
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
        root.put("warehouses", warehouses);

        // 2. 1份主合同·全国多仓组网分摊与 P.09 8,000单黄金样本同源核算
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

        // 4. 顶层 4 张经营结论卡同源下钻对象
        Map<String, Object> summaryCards = new LinkedHashMap<>();
        summaryCards.put("sTierWarehouseCount", sTierCount);
        summaryCards.put("totalWarehouseCount", warehouses.size());
        summaryCards.put("activeShowingProtectionCount", 42);
        summaryCards.put("suspectedPoachCount", 1);
        summaryCards.put("platformNetRetained", new BigDecimal("84120.00"));
        summaryCards.put("internalButlerAllowance", new BigDecimal("8540.00"));
        summaryCards.put("normalLockedContracts", 81);
        summaryCards.put("disputedHoldContracts", 2);
        root.put("summaryCards", summaryCards);
        root.put("gradeRulesD", V3DirectKpiAndHrEngine.D_GRADES);
        root.put("gradeRulesM", V3DirectKpiAndHrEngine.M_GRADES);

        return Result.ok(root);
    }

    @Operation(summary = "核定云仓月度S/A/B/C服务分并返回同源三层下钻证据")
    @PostMapping("/crm/marketing/v3/warehouse/evaluate-score")
    public Result<V3WarehouseDispatchEngine.ServiceScoreResult> evaluateWarehouseScore(
            @RequestBody V3WarehouseDispatchEngine.ServiceScoreInput input) {
        return Result.ok(V3WarehouseDispatchEngine.evaluateMonthlyScore(input));
    }

    @Operation(summary = "执行异地云仓私接切单违约重罚（100%罚没保证金：50%直赔业务员 + 50%入风控池）")
    @PostMapping("/crm/marketing/v3/warehouse/poach-penalty")
    public Result<V3WarehouseDispatchEngine.PoachPenaltyResult> executePoachPenalty(@RequestBody Map<String, Object> body) {
        BigDecimal deposit = new BigDecimal(String.valueOf(body.getOrDefault("depositBalance", "0")));
        return Result.ok(V3WarehouseDispatchEngine.executePoachPenalty(deposit));
    }

    @Operation(summary = "存量主合同免重签追加启用全国外地分仓（含防负毛利硬校验）")
    @PostMapping("/crm/marketing/v3/contract/add-sub-warehouse")
    public Result<Map<String, Object>> addSubWarehouse(@RequestBody Map<String, Object> body) {
        BigDecimal dealPrice = new BigDecimal(String.valueOf(body.get("dealPrice")));
        BigDecimal stdPrice = new BigDecimal(String.valueOf(body.get("stdPrice")));
        BigDecimal whCostFloor = new BigDecimal(String.valueOf(body.getOrDefault("whCostFloor", "1.80")));
        V3WarehouseDispatchEngine.assertPositiveDispatchMargin(dealPrice, stdPrice, whCostFloor);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("contractId", body.get("contractId"));
        res.put("warehouseId", body.get("warehouseId"));
        res.put("stdPriceSnapshotLocked", stdPrice);
        res.put("dealPrice", dealPrice);
        res.put("masterContractResignRequired", false);
        res.put("inheritOriginalTeamCommission", true);
        res.put("status", "ACTIVE");
        return Result.ok(res);
    }

    @Operation(summary = "小程序端：向异地云仓发起脱敏询价单（主签前100%隐藏货主企业名与实名手机号）")
    @PostMapping("/mp/v1/v3/masked-inquiry")
    public Result<Map<String, Object>> createMaskedInquiry(@RequestBody Map<String, Object> body) {
        String leadSource = String.valueOf(body.getOrDefault("leadSourceType", "SELF"));
        String staffTrack = String.valueOf(body.getOrDefault("staffTrack", "EXT_P"));
        V3DirectKpiAndHrEngine.assertLeadSourceAllowedForTrack(leadSource, staffTrack);
        boolean signed = Boolean.TRUE.equals(body.get("masterContractSigned"));
        Map<String, Object> view = V3WarehouseDispatchEngine.buildInquiryViewForWarehouse(body, signed);
        view.put("inquiryNo", "INQ-" + System.currentTimeMillis());
        view.put("showingCode", "SC-" + YearMonth.now().toString().replace("-", "") + "-" + (1000 + new Random().nextInt(9000)));
        return Result.ok(view);
    }

    @Operation(summary = "小程序端：驻仓P0现场扫码核销《电子带看核销码》（锁死180天禁私接保护期）")
    @PostMapping("/mp/v1/v3/showing-code/scan")
    public Result<V3WarehouseDispatchEngine.ShowingLockResult> scanShowingCode(@RequestBody Map<String, String> body) {
        return Result.ok(V3WarehouseDispatchEngine.confirmShowingScan(body.get("showingCode"), LocalDateTime.now()));
    }

    @Operation(summary = "小程序端：自聘员工LBS 500m围栏外勤打卡与师徒联合陪访提交")
    @PostMapping("/mp/v1/v3/visit-checkin")
    public Result<Map<String, Object>> submitVisitCheckin(@RequestBody Map<String, Object> body) {
        int distM = Integer.parseInt(String.valueOf(body.getOrDefault("lbsDistanceM", "0")));
        String photoUrl = String.valueOf(body.getOrDefault("photoWatermarkUrl", ""));
        if (photoUrl.isBlank()) {
            throw new BizException("必须上传实时拍摄的客户门头水印照");
        }
        boolean validFence = distM <= 500;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lbsDistanceM", distM);
        out.put("validForProcessKpi", validFence);
        out.put("fenceVerdict", validFence ? "NORMAL_WITHIN_500M" : "ABNORMAL_OVER_500M_EXCLUDED");
        out.put("coManagerInvited", body.get("coManagerId") != null);
        out.put("checkinTime", LocalDateTime.now().toString());
        return Result.ok(out);
    }

    @Operation(summary = "开放网关：接收集团统一「知人（Zhiren）」HR系统入转调离同步事件（离职自动移交归口）")
    @PostMapping({"/open/v1/erp/zhiren/staff-sync", "/open/mkt/zhiren/staff-sync"})
    public Result<Map<String, Object>> zhirenStaffSync(@RequestBody Map<String, Object> body) {
        String empNo = String.valueOf(body.getOrDefault("zhirenEmpNo", ""));
        String eventType = String.valueOf(body.getOrDefault("eventType", "SYNC"));
        if (empNo.isBlank()) {
            throw new BizException("zhirenEmpNo 知人工号不能为空");
        }
        Long depId = body.get("departedPromoterId") == null ? null : Long.valueOf(String.valueOf(body.get("departedPromoterId")));
        Long repId = body.get("replacementOwnerId") == null ? null : Long.valueOf(String.valueOf(body.get("replacementOwnerId")));
        return Result.ok(hrRouter.handleZhirenStaffSyncEvent(empNo, eventType, depId, repId));
    }
}
