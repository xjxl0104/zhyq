package com.zhyq.park.marketing.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.governance.MktScaleBarriersP2Service;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 云仓标准体系收官规模化壁垒接口（DEV-20~24，挂载在 /crm/marketing/warehouse/scale/** 自动对齐 BusinessRouteAccess）。
 */
@Tag(name = "云仓标准治理-换仓大促隐私存证与快递集采")
@RestController
@RequestMapping("/crm/marketing/warehouse/scale")
@RequiredArgsConstructor
public class MktScaleBarriersP2Controller {

    private final MktScaleBarriersP2Service service;
    private final com.zhyq.park.marketing.governance.WarehouseGradeActionService gradeActionService;
    private final com.zhyq.park.marketing.action.ActionEvidenceService evidenceService;

    @Operation(summary = "第十章 10.1 云仓等级联动待处理清单：整改中的整改单与待指定新仓的换仓计划")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/grade-actions/board")
    public Result<Map<String, Object>> gradeActionBoard(@RequestParam(required = false) Long projectId) {
        return Result.ok(gradeActionService.pendingBoard(projectId));
    }

    @Operation(summary = "第十章 10.1 按某个月的终评结果执行等级联动：B 级下发整改单，C 级生成换仓计划")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/grade-actions/run")
    public Result<Map<String, Object>> runGradeActions(@RequestParam String evalMonth,
                                                      @RequestParam(required = false) String today) {
        return Result.ok(gradeActionService.runAfterFinalEvaluation(evalMonth,
                today == null || today.isBlank() ? java.time.LocalDate.now() : java.time.LocalDate.parse(today)));
    }

    @Operation(summary = "第十章 10.1 可作为迁入新仓的云仓：已过四关、S 或 A 级、未冻结、实缴保证金大于 0")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/grade-actions/target-warehouses")
    public Result<List<Map<String, Object>>> eligibleTargetWarehouses(@RequestParam Long fromWarehouseId,
                                                                       @RequestParam(required = false) Long projectId) {
        return Result.ok(gradeActionService.eligibleTargetWarehouses(fromWarehouseId, projectId));
    }

    @Operation(summary = "第十章 10.1 为换仓计划指定迁入新仓并下达换仓工单")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/grade-actions/relocation-plans/{id}/issue")
    public Result<Map<String, Object>> issueRelocationPlan(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        long toWarehouseId = body.get("toWarehouseId") == null ? 0L : Long.parseLong(String.valueOf(body.get("toWarehouseId")));
        if (toWarehouseId <= 0) throw new com.zhyq.park.common.exception.BizException(400, "请选择迁入新仓");
        return Result.ok(gradeActionService.assignTargetAndIssue(id, toWarehouseId));
    }

    @Operation(summary = "已到期换仓工单中仍挂在原仓的合同分仓清单，由运营确认价格与驻仓客户经理后办理切换")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/grade-actions/pending-contract-switches")
    public Result<List<Map<String, Object>>> pendingContractSwitches(@RequestParam(required = false) Long projectId) {
        return Result.ok(gradeActionService.pendingContractSwitches(projectId));
    }

    @Operation(summary = "办理合同分仓切换：原仓分仓迁出，按确认的新仓价格与驻仓客户经理新开分仓，主合同不重签")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/grade-actions/relocations/{id}/switch-contract")
    public Result<Map<String, Object>> switchContract(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(gradeActionService.switchContract(id, body));
    }

    @Operation(summary = "查询客户地址坐标（现场动作按此坐标核对实时定位）")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/customer-location/{customerId}")
    public Result<Map<String, Object>> customerLocation(@PathVariable Long customerId) {
        return Result.ok(evidenceService.customerLocation(customerId));
    }

    @Operation(summary = "运营用地图选点登记客户地址坐标")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PutMapping("/customer-location/{customerId}")
    public Result<Map<String, Object>> saveCustomerLocation(@PathVariable Long customerId,
                                                            @RequestBody Map<String, Object> body) {
        BigDecimal longitude = decimal(body.get("longitude"));
        BigDecimal latitude = decimal(body.get("latitude"));
        if (longitude == null || latitude == null) {
            throw new com.zhyq.park.common.exception.BizException(400, "请在地图上选择客户地址");
        }
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return Result.ok(evidenceService.saveCustomerLocation(customerId, longitude, latitude,
                authentication == null ? null : String.valueOf(authentication.getName())));
    }

    private static BigDecimal decimal(Object value) {
        if (value == null || String.valueOf(value).trim().isEmpty()) return null;
        try {
            return new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException notNumber) {
            throw new com.zhyq.park.common.exception.BizException(400, "坐标须为数字");
        }
    }

    @Operation(summary = "STD-11 查询换仓移库与0等待强切调度工单")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/relocations")
    public Result<List<Map<String, Object>>> listRelocations(@RequestParam Long projectId) {
        return Result.ok(service.listRelocations(projectId));
    }

    @Operation(summary = "STD-11 下达15天换仓或违约0等待强切工单（自动联动原仓尾款直扣）")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/relocations")
    public Result<Map<String, Object>> createRelocation(@RequestParam Long projectId,
                                                        @RequestBody Map<String, Object> body) {
        return Result.ok(service.createRelocationOrder(projectId, body));
    }

    @Operation(summary = "STD-11 执行已到切换日的换仓工单：货主承接仓改为新仓，合同分仓切换列入待确认")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/relocations/cutover-due")
    public Result<Map<String, Object>> cutoverDueRelocations(@RequestParam(required = false) String today) {
        return Result.ok(service.runDueRelocationCutover(
                today == null || today.isBlank() ? java.time.LocalDate.now() : java.time.LocalDate.parse(today)));
    }

    @Operation(summary = "STD-13 查询大促/春节提前30天产能锁定单")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/peak-locks")
    public Result<List<Map<String, Object>>> listPeakLocks(@RequestParam Long projectId) {
        return Result.ok(service.listPeakLocks(projectId));
    }

    @Operation(summary = "STD-13 提交大促提前30天锁量单与旺季调节费1:1传导核算")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/peak-locks")
    public Result<Map<String, Object>> createPeakLock(@RequestParam Long projectId,
                                                      @RequestBody Map<String, Object> body) {
        return Result.ok(service.createPeakLock(projectId, body));
    }

    @Operation(summary = "STD-15 巡检仓储财产险保额覆盖在库货值并校验收件人隐私脱敏禁导锁")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/insurance-privacy-audit")
    public Result<Map<String, Object>> auditInsurancePrivacy(@RequestParam Long projectId,
                                                             @RequestBody Map<String, Object> body) {
        return Result.ok(service.auditInsuranceAndPrivacy(projectId, body));
    }

    @Operation(summary = "DEV-23 生成/验真服务合同及价卡双快照 SHA-256 电子签防篡改存证")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit') or hasAuthority('crm:marketing:contract:edit')")
    @PostMapping("/esign-seal/{contractId}")
    public Result<Map<String, Object>> sealEsign(@PathVariable long contractId,
                                                 @RequestParam(defaultValue = "ESIGN") String provider) {
        return Result.ok(service.sealContractEsignEvidence(contractId, provider));
    }

    @Operation(summary = "STD-16 查询平台快递总部统谈大账号集采方案与级差利润池")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/hq-courier-plans")
    public Result<List<Map<String, Object>>> listHqPlans(@RequestParam Long projectId) {
        return Result.ok(service.listHqCourierPlans(projectId));
    }

    @Operation(summary = "STD-16 保存平台快递总部统谈集采价卡并精算级差利润池")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/hq-courier-plans")
    public Result<Map<String, Object>> saveHqPlan(@RequestParam Long projectId,
                                                  @RequestBody Map<String, Object> body) {
        return Result.ok(service.saveHqCourierPlan(projectId, body));
    }
}
