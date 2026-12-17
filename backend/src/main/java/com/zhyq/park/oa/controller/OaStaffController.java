package com.zhyq.park.oa.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffDepartment;
import com.zhyq.park.oa.entity.OaStaffPerfTemplate;
import com.zhyq.park.oa.entity.OaStaffPosition;
import com.zhyq.park.oa.entity.OaStaffShift;
import com.zhyq.park.oa.entity.OaStaffShiftConfig;
import com.zhyq.park.oa.service.OaStaffIdCardOcrService;
import com.zhyq.park.oa.service.OaStaffOrgService;
import com.zhyq.park.oa.service.OaStaffPerformanceService;
import com.zhyq.park.oa.service.OaStaffRosterService;
import com.zhyq.park.oa.service.OaStaffService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/**
 * 办公管理 - 员工管理（员工信息 + 月度排班表/可视化分析 + 月度绩效管理）。
 */
@Tag(name = "办公管理-员工管理与排班绩效")
@RestController
@RequestMapping("/oa/staff")
@RequiredArgsConstructor
public class OaStaffController {

    private final OaStaffService service;
    private final OaStaffRosterService rosterService;
    private final OaStaffPerformanceService performanceService;
    private final OaStaffOrgService orgService;
    private final OaStaffIdCardOcrService idCardOcrService;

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

    // ---- 部门与岗位管理 ----

    @Operation(summary = "查询部门与岗位树（自动包含现有员工已填部门/岗位）")
    @GetMapping("/org/tree")
    public Result<List<Map<String, Object>>> listOrgTree() {
        return Result.ok(orgService.listOrgTree());
    }

    @Operation(summary = "新增或修改部门")
    @PostMapping("/org/departments")
    public Result<OaStaffDepartment> saveDepartment(@RequestBody OaStaffDepartment req) {
        return Result.ok(orgService.saveDepartment(req));
    }

    @Operation(summary = "删除部门")
    @DeleteMapping("/org/departments/{id}")
    public Result<Void> deleteDepartment(@PathVariable Long id) {
        orgService.deleteDepartment(id);
        return Result.ok();
    }

    @Operation(summary = "新增或修改岗位")
    @PostMapping("/org/positions")
    public Result<OaStaffPosition> savePosition(@RequestBody OaStaffPosition req) {
        return Result.ok(orgService.savePosition(req));
    }

    @Operation(summary = "删除岗位")
    @DeleteMapping("/org/positions/{id}")
    public Result<Void> deletePosition(@PathVariable Long id) {
        orgService.deletePosition(id);
        return Result.ok();
    }

    // ---- 身份证照片 OCR 自动识别 ----

    @Operation(summary = "按已上传文件ID识别身份证号")
    @PostMapping("/idcard/ocr")
    public Result<OaStaffIdCardOcrService.IdCardOcrResult> ocrIdCardByFileId(@RequestBody Map<String, Object> body) {
        Long fileId = body != null && body.get("fileId") != null ? Long.valueOf(String.valueOf(body.get("fileId"))) : null;
        return Result.ok(idCardOcrService.recognizeByFileId(fileId));
    }

    @Operation(summary = "批量识别所有已上传身份证照片但尚未填身份证号的员工并自动回填")
    @PostMapping("/idcard/batch-ocr")
    public Result<Map<String, Object>> batchOcrIdCards() {
        return Result.ok(idCardOcrService.batchRecognizeMissingIdCards());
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

    // ---- 月度排班矩阵、上传导入、导出与可视化分析 ----

    @Operation(summary = "查询月度排班矩阵与可视化分析(默认当月，支持切换任意月份)")
    @GetMapping("/roster/monthly")
    public Result<Map<String, Object>> getMonthlyRoster(
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String unitName,
            @RequestParam(required = false) String position,
            @RequestParam(required = false) String keyword) {
        return Result.ok(rosterService.getMonthlyRoster(month, unitName, position, keyword));
    }

    @Operation(summary = "手动或拖拽上传排班表(支持Excel/CSV及单月/多月工作簿)")
    @PostMapping(value = "/roster/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<Map<String, Object>> importRoster(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String unitName) {
        return Result.ok(rosterService.importRosterFile(file, month, unitName));
    }

    @Operation(summary = "导出月度排班表或下载标准排班模板(.xlsx)")
    @GetMapping("/roster/export")
    public ResponseEntity<byte[]> exportRoster(
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String unitName,
            @RequestParam(required = false) String position,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "false") boolean templateOnly) {
        String ym = (month != null && !month.isBlank()) ? month.trim() : YearMonth.now().toString();
        byte[] bytes = rosterService.exportMonthlyRosterExcel(ym, unitName, position, keyword, templateOnly);
        String filename = templateOnly ? ("标准排班表导入模板_" + ym + ".xlsx") : ("员工排班表_" + ym + ".xlsx");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + URLEncoder.encode(filename, StandardCharsets.UTF_8))
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    @Operation(summary = "复制上月排班到目标月份")
    @PostMapping("/roster/copy-prev-month")
    public Result<Map<String, Integer>> copyPrevMonth(@RequestBody(required = false) OaStaffRosterService.CopyMonthReq req) {
        return Result.ok(Map.of("count", rosterService.copyPreviousMonth(req)));
    }

    @Operation(summary = "查询排班班次工作时间配置（早班/晚班/机动班）")
    @GetMapping("/roster/shift-configs")
    public Result<List<OaStaffShiftConfig>> listShiftConfigs() {
        return Result.ok(rosterService.listShiftConfigs());
    }

    @Operation(summary = "保存排班班次工作时间配置（早班/晚班/机动班）")
    @PutMapping("/roster/shift-configs")
    public Result<List<OaStaffShiftConfig>> saveShiftConfigs(@RequestBody List<OaStaffShiftConfig> req) {
        return Result.ok(rosterService.saveShiftConfigs(req));
    }

    @Operation(summary = "添加排班人员到指定月份（支持从员工表选取或快速新建员工）")
    @PostMapping("/roster/members/add")
    public Result<OaParkStaff> addRosterMember(@RequestBody OaStaffRosterService.AddRosterMemberReq req) {
        return Result.ok(rosterService.addRosterMember(req));
    }

    @Operation(summary = "将员工移出指定月份排班表（不影响员工档案与次月默认排班名单）")
    @PostMapping("/roster/members/remove")
    public Result<Void> removeRosterMember(@RequestBody OaStaffRosterService.RemoveRosterMemberReq req) {
        rosterService.removeRosterMember(req);
        return Result.ok();
    }

    @Operation(summary = "重置指定月份排班名单为员工信息表默认在职人员")
    @PostMapping("/roster/members/reset")
    public Result<Void> resetRosterMembers(@RequestBody OaStaffRosterService.ResetRosterMembersReq req) {
        rosterService.resetRosterMembers(req == null ? null : req.month());
        return Result.ok();
    }

    // ---- 员工月度绩效管理（每月25日评估） ----

    @Operation(summary = "绩效评估模板列表")
    @GetMapping("/performance/templates")
    public Result<List<Map<String, Object>>> listPerfTemplates() {
        return Result.ok(performanceService.listTemplates());
    }

    @Operation(summary = "保存绩效评估模板")
    @PostMapping("/performance/templates")
    public Result<Map<String, Object>> savePerfTemplate(@RequestBody OaStaffPerfTemplate req) {
        return Result.ok(performanceService.saveTemplate(req));
    }

    @Operation(summary = "删除绩效评估模板")
    @DeleteMapping("/performance/templates/{id}")
    public Result<Void> deletePerfTemplate(@PathVariable Long id) {
        performanceService.deleteTemplate(id);
        return Result.ok();
    }

    @Operation(summary = "查询某月员工绩效评估总览(默认当月，含25日评估提醒与排班出勤参考)")
    @GetMapping("/performance/monthly")
    public Result<Map<String, Object>> getMonthlyPerformance(
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String unitName,
            @RequestParam(required = false) String position,
            @RequestParam(required = false) String keyword) {
        return Result.ok(performanceService.getMonthlyBoard(month, unitName, position, keyword));
    }

    @Operation(summary = "线上保存或提交员工月度绩效评估")
    @PostMapping("/performance/evaluate")
    public Result<Map<String, Object>> saveEvaluation(@RequestBody OaStaffPerformanceService.SaveEvalReq req) {
        return Result.ok(performanceService.saveEvaluation(req));
    }

    @Operation(summary = "导出某月员工绩效汇总表(.xlsx)")
    @GetMapping("/performance/export")
    public ResponseEntity<byte[]> exportPerformance(
            @RequestParam(required = false) String month,
            @RequestParam(required = false) String unitName,
            @RequestParam(required = false) String position,
            @RequestParam(required = false) String keyword) {
        String ym = (month != null && !month.isBlank()) ? month.trim() : YearMonth.now().toString();
        byte[] bytes = performanceService.exportMonthlyExcel(ym, unitName, position, keyword);
        String filename = "员工月度绩效汇总_" + ym + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + URLEncoder.encode(filename, StandardCharsets.UTF_8))
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }
}
