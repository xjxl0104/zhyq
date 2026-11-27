package com.zhyq.park.marketing.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.governance.MktBackToBackClaimService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * STD-07 仓配异常定责与 100% 背靠背理赔直扣结算单接口（挂载在 /crm/marketing/settlement/** 自动对齐 BusinessRouteAccess）。
 */
@Tag(name = "云仓标准治理-100%背靠背理赔直扣")
@RestController
@RequestMapping("/crm/marketing/settlement")
@RequiredArgsConstructor
public class MktBackToBackClaimController {

    private final MktBackToBackClaimService claimService;

    @Operation(summary = "查询 STD-07 背靠背理赔工单与结算直扣台账")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:query')")
    @GetMapping("/claims")
    public Result<List<Map<String, Object>>> list(@RequestParam Long projectId,
                                                  @RequestParam(required = false) Long warehouseId) {
        return Result.ok(claimService.listClaims(projectId, warehouseId));
    }

    @Operation(summary = "登记 STD-07 异常理赔定责单（自动按500元封顶/保丢不包损核算并挂待结算直扣）")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:edit')")
    @PostMapping("/claims")
    public Result<Map<String, Object>> create(@RequestParam Long projectId,
                                              @RequestBody Map<String, Object> body) {
        return Result.ok(claimService.createOrUpdateClaim(projectId, body));
    }
}
