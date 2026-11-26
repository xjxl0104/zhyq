package com.zhyq.park.marketing.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.finance.MktPrepayPoolService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Tag(name = "全民营销-STD-10货主预付7天资金池与负数停单风控")
@RestController
@RequestMapping("/crm/marketing/customer")
@RequiredArgsConstructor
public class MktPrepayPoolController {

    private final MktPrepayPoolService prepayPoolService;

    @Operation(summary = "园区货主预付7天资金水位与停单锁监控列表")
    @PreAuthorize("hasAuthority('crm:marketing:customer:query')")
    @GetMapping("/prepay-pool/list")
    public Result<List<Map<String, Object>>> list(@RequestParam Long projectId,
                                                  @RequestParam(required = false, defaultValue = "ALL") String waterLevel) {
        return Result.ok(prepayPoolService.listProjectAccounts(projectId, waterLevel));
    }

    @Operation(summary = "读取单个客户预付水池详情与原子变动流水")
    @PreAuthorize("hasAuthority('crm:marketing:customer:query')")
    @GetMapping("/{customerId}/prepay-pool")
    public Result<Map<String, Object>> detail(@PathVariable long customerId, @RequestParam Long projectId) {
        return Result.ok(prepayPoolService.getAccountDetail(customerId, projectId));
    }

    @Operation(summary = "登记货主预付充值(幂等txNo + 余额回正自动解封停单锁)")
    @PreAuthorize("hasAuthority('crm:marketing:customer:edit')")
    @PostMapping("/{customerId}/prepay-topup")
    public Result<Map<String, Object>> topup(@PathVariable long customerId,
                                             @RequestParam Long projectId,
                                             @RequestBody TopupReq req) {
        return Result.ok(prepayPoolService.topup(customerId, projectId, req.txNo(), req.amount(),
                req.estDailyOrders(), req.estUnitCost(), req.remark()));
    }

    public record TopupReq(String txNo, BigDecimal amount, Integer estDailyOrders, BigDecimal estUnitCost, String remark) {}
}
