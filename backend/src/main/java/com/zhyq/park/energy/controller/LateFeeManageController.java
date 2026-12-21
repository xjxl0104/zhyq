package com.zhyq.park.energy.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.energy.entity.EngLateFeeConfig;
import com.zhyq.park.energy.entity.EngLateFeeRecord;
import com.zhyq.park.energy.service.LateFeeManageService;
import com.zhyq.park.energy.service.LateFeeManageService.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

@Tag(name = "缴费管理-滞纳金管理")
@RestController
@RequestMapping("/energy/late-fee")
@RequiredArgsConstructor
public class LateFeeManageController {

    private final LateFeeManageService service;

    @Operation(summary = "查询滞纳金动态台账（含催款/滞纳金函阶段、手动消除状态与关联缴费回执）")
    @GetMapping("/list")
    public Result<Map<String, Object>> list(
            @RequestParam(required = false) String feeCategory,
            @RequestParam(required = false) String stage,
            @RequestParam(required = false) String receiptFilter,
            @RequestParam(required = false) String period,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "false") boolean includeNotOverdue,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOfDate
    ) {
        return Result.ok(service.listLateFees(feeCategory, stage, receiptFilter, period, keyword, includeNotOverdue, asOfDate));
    }

    @Operation(summary = "获取滞纳金规则配置")
    @GetMapping("/config")
    public Result<EngLateFeeConfig> getConfig() {
        return Result.ok(service.getConfig());
    }

    @Operation(summary = "更新滞纳金规则配置（日利率、催款函/滞纳金函天数等）")
    @PutMapping("/config")
    public Result<EngLateFeeConfig> updateConfig(@RequestBody ConfigUpdateReq req) {
        return Result.ok(service.updateConfig(req));
    }

    @Operation(summary = "手动消除滞纳金（支持单笔与批量）")
    @PostMapping("/waive")
    public Result<Map<String, Object>> waive(@RequestBody WaiveReq req) {
        int count = service.waive(req);
        return Result.ok(Map.of("waivedCount", count));
    }

    @Operation(summary = "撤销手动消除并恢复动态计息")
    @PostMapping("/restore")
    public Result<Void> restore(@RequestBody NoticeKey key) {
        service.restore(key.mode(), key.noticeId());
        return Result.ok();
    }

    @Operation(summary = "调整单笔款项的付款截止日或专属日利率")
    @PostMapping("/override")
    public Result<EngLateFeeRecord> override(@RequestBody OverrideReq req) {
        return Result.ok(service.updateOverride(req));
    }

    @Operation(summary = "登记催款函/滞纳金通知函发出记录（可选同步生成公文草稿）")
    @PostMapping("/letter")
    public Result<Map<String, Object>> recordLetter(@RequestBody LetterReq req) {
        return Result.ok(service.recordLetter(req));
    }
}
