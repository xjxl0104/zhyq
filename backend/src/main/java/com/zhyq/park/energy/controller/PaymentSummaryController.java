package com.zhyq.park.energy.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.energy.service.PaymentSummaryAndCarryoverService;
import com.zhyq.park.energy.service.PaymentSummaryAndCarryoverService.CarryoverPreview;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.Map;

@Tag(name = "缴费汇总-收缴总览与跨月超额顺延")
@RestController
@RequestMapping("/energy/payment-summary")
@RequiredArgsConstructor
public class PaymentSummaryController {

    private final PaymentSummaryAndCarryoverService service;

    @Operation(summary = "查询本月及累计总缴费情况汇总、跨月欠费单位与预收结余池")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview(@RequestParam(value = "month", required = false) String month) {
        return Result.ok(service.getOverview(month));
    }

    public record PreviewReq(String mode, Long noticeId, BigDecimal payAmount, String fileName) {}

    @Operation(summary = "预览单笔超额缴费跨月自动顺延分配方案（含预收结余池）")
    @PostMapping("/carryover/preview")
    public Result<CarryoverPreview> previewCarryover(@RequestBody PreviewReq req) {
        return Result.ok(service.previewCarryover(req.mode(), req.noticeId(), req.payAmount(), req.fileName()));
    }

    @Operation(summary = "执行跨月超额顺延核销（挂载区别命名回执副本，结余自动入预收池）")
    @PostMapping(value = "/carryover/execute", consumes = "multipart/form-data")
    public Result<Map<String, Object>> executeCarryover(
            @RequestParam("mode") String mode,
            @RequestParam("noticeId") Long noticeId,
            @RequestParam("payAmount") BigDecimal payAmount,
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "existingFileId", required = false) Long existingFileId) {
        return Result.ok(service.executeCarryover(mode, noticeId, payAmount, file, existingFileId));
    }

    @Operation(summary = "一键将预收结余池余额抵扣至该租户同费种未缴通知单")
    @PostMapping("/credits/{id}/apply")
    public Result<Map<String, Object>> applyCredit(@PathVariable("id") Long id) {
        return Result.ok(service.applyCredit(id));
    }

    @Operation(summary = "查询单张通知单最新实收、缴费与开票状态")
    @GetMapping("/notice-state")
    public Result<Map<String, Object>> noticeState(
            @RequestParam("mode") String mode,
            @RequestParam("noticeId") Long noticeId) {
        return Result.ok(service.getNoticeState(mode, noticeId));
    }

    @Operation(summary = "作废预收结余记录")
    @PostMapping("/credits/{id}/void")
    public Result<Void> voidCredit(@PathVariable("id") Long id) {
        service.voidCredit(id);
        return Result.ok();
    }
}
