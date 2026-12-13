package com.zhyq.park.marketing.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.governance.MktScaleBarriersP2Service;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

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
