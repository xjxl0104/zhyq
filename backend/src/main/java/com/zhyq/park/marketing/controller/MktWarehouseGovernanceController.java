package com.zhyq.park.marketing.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.governance.MktWarehouseInspectionAndSlaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * STD-05 云仓准入验仓与星级权重 & STD-06 仓配 SLA 日报考核接口（挂载在 /crm/marketing/warehouse/** 自动对齐 BusinessRouteAccess）。
 */
@Tag(name = "云仓标准治理-验仓星级与SLA考核")
@RestController
@RequestMapping("/crm/marketing/warehouse")
@RequiredArgsConstructor
public class MktWarehouseGovernanceController {

    private final MktWarehouseInspectionAndSlaService service;

    @Operation(summary = "读取云仓 STD-05 五证一票否决、百分制验仓与季度星级派单权重")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/{warehouseId}/std-inspection")
    public Result<Map<String, Object>> getInspection(@PathVariable long warehouseId,
                                                     @RequestParam Long projectId) {
        return Result.ok(service.getInspection(warehouseId, projectId));
    }

    @Operation(summary = "保存云仓 STD-05 验仓评分与季度星级参数")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PutMapping("/{warehouseId}/std-inspection")
    public Result<Map<String, Object>> saveInspection(@PathVariable long warehouseId,
                                                      @RequestParam Long projectId,
                                                      @RequestBody Map<String, Object> body) {
        return Result.ok(service.saveInspection(warehouseId, projectId, body));
    }

    @Operation(summary = "查询云仓 STD-06 最近31天仓配SLA日报考核台账")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:query')")
    @GetMapping("/{warehouseId}/std-sla")
    public Result<List<Map<String, Object>>> listSla(@PathVariable long warehouseId,
                                                     @RequestParam Long projectId) {
        return Result.ok(service.listSlaDaily(warehouseId, projectId));
    }

    @Operation(summary = "登记/更新云仓 STD-06 当日仓配SLA六大红线实绩")
    @PreAuthorize("hasAuthority('crm:marketing:warehouse:edit')")
    @PostMapping("/{warehouseId}/std-sla")
    public Result<Map<String, Object>> saveSla(@PathVariable long warehouseId,
                                               @RequestParam Long projectId,
                                               @RequestBody Map<String, Object> body) {
        return Result.ok(service.recordSlaDaily(warehouseId, projectId, body));
    }
}
