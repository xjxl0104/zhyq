package com.zhyq.park.marketing.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.governance.MktCustomerSkuAsnCreditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * STD-08 货主 SKU 主数据与 ASN 入仓 2.5% 免抽检 & STD-12 禁限品与月结授信接口
 * （挂载在 /crm/marketing/customer/** 自动对齐 BusinessRouteAccess）。
 */
@Tag(name = "云仓标准治理-货主SKU/ASN与准入授信")
@RestController
@RequestMapping("/crm/marketing/customer")
@RequiredArgsConstructor
public class MktCustomerStdGovernanceController {

    private final MktCustomerSkuAsnCreditService service;

    @Operation(summary = "查询客户 STD-08 已建档商品 SKU 主数据")
    @PreAuthorize("hasAuthority('crm:marketing:customer:query')")
    @GetMapping("/{customerId}/skus")
    public Result<List<Map<String, Object>>> listSkus(@PathVariable long customerId,
                                                      @RequestParam Long projectId) {
        return Result.ok(service.listSkus(customerId, projectId));
    }

    @Operation(summary = "新增或更新客户 STD-08 商品 SKU 主数据（自动算泡重并匹配标箱）")
    @PreAuthorize("hasAuthority('crm:marketing:customer:edit')")
    @PostMapping("/{customerId}/skus")
    public Result<Map<String, Object>> saveSku(@PathVariable long customerId,
                                               @RequestParam Long projectId,
                                               @RequestBody Map<String, Object> body) {
        return Result.ok(service.saveSku(customerId, projectId, body));
    }

    @Operation(summary = "查询客户 STD-08 ASN 入仓预约单列表")
    @PreAuthorize("hasAuthority('crm:marketing:customer:query')")
    @GetMapping("/{customerId}/asns")
    public Result<List<Map<String, Object>>> listAsns(@PathVariable long customerId,
                                                      @RequestParam Long projectId) {
        return Result.ok(service.listAsns(customerId, projectId));
    }

    @Operation(summary = "创建客户 STD-08 ASN 入仓预约单（自动按<=2.5%免收抽检费并联动禁限品拦截）")
    @PreAuthorize("hasAuthority('crm:marketing:customer:edit')")
    @PostMapping("/{customerId}/asns")
    public Result<Map<String, Object>> createAsn(@PathVariable long customerId,
                                                 @RequestParam Long projectId,
                                                 @RequestBody Map<String, Object> body) {
        return Result.ok(service.createAsn(customerId, projectId, body));
    }

    @Operation(summary = "读取客户 STD-12 禁限寄品合规与 L0~L3 月结授信档案")
    @PreAuthorize("hasAuthority('crm:marketing:customer:query')")
    @GetMapping("/{customerId}/credit-profile")
    public Result<Map<String, Object>> getCredit(@PathVariable long customerId,
                                                 @RequestParam Long projectId) {
        return Result.ok(service.getCreditProfile(customerId, projectId));
    }

    @Operation(summary = "保存/特批客户 STD-12 禁限寄品核验与 L0~L3 月结授信档案")
    @PreAuthorize("hasAuthority('crm:marketing:customer:edit')")
    @PutMapping("/{customerId}/credit-profile")
    public Result<Map<String, Object>> saveCredit(@PathVariable long customerId,
                                                  @RequestParam Long projectId,
                                                  @RequestBody Map<String, Object> body) {
        return Result.ok(service.saveCreditProfile(customerId, projectId, body));
    }
}
