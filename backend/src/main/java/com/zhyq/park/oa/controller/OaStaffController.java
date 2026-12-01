package com.zhyq.park.oa.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffShift;
import com.zhyq.park.oa.service.OaStaffService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 园区运营 - 员工管理（员工信息 + 排班表）。
 */
@Tag(name = "园区运营-员工管理与排班")
@RestController
@RequestMapping("/oa/staff")
@RequiredArgsConstructor
public class OaStaffController {

    private final OaStaffService service;

    @Operation(summary = "员工信息列表")
    @GetMapping("/list")
    public Result<List<OaParkStaff>> listStaff(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String unitName,
            @RequestParam(required = false) String position,
            @RequestParam(required = false) String workStatus) {
        return Result.ok(service.listStaff(keyword, unitName, position, workStatus));
    }

    @Operation(summary = "新增或修改员工信息")
    @PostMapping
    public Result<OaParkStaff> saveStaff(@RequestBody OaParkStaff req) {
        return Result.ok(service.saveStaff(req));
    }

    @Operation(summary = "删除员工信息")
    @DeleteMapping("/{id}")
    public Result<Void> deleteStaff(@PathVariable Long id) {
        service.deleteStaff(id);
        return Result.ok();
    }

    @Operation(summary = "查询排班矩阵")
    @GetMapping("/roster")
    public Result<Map<String, Object>> getRoster(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) String unitName,
            @RequestParam(required = false) String position,
            @RequestParam(required = false) String keyword) {
        return Result.ok(service.getRoster(startDate, endDate, unitName, position, keyword));
    }

    @Operation(summary = "保存单个班次排班")
    @PostMapping("/roster/shift")
    public Result<OaStaffShift> saveShift(@RequestBody OaStaffService.ShiftSaveReq req) {
        return Result.ok(service.saveShift(req));
    }

    @Operation(summary = "批量排班")
    @PostMapping("/roster/batch")
    public Result<Map<String, Integer>> batchAssign(@RequestBody OaStaffService.BatchShiftReq req) {
        return Result.ok(Map.of("count", service.batchAssignShifts(req)));
    }

    @Operation(summary = "复制上周排班到本周")
    @PostMapping("/roster/copy-prev-week")
    public Result<Map<String, Integer>> copyPrevWeek(@RequestBody(required = false) OaStaffService.CopyWeekReq req) {
        return Result.ok(Map.of("count", service.copyPreviousWeek(req)));
    }
}
