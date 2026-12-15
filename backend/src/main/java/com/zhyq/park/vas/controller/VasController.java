package com.zhyq.park.vas.controller;

import com.zhyq.park.common.audit.OperationLog;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.vas.entity.VasMonthlyRecord;
import com.zhyq.park.vas.entity.VasProject;
import com.zhyq.park.vas.service.VasService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.util.List;
import java.util.Map;

@Tag(name = "园区运营-园区增值（多种经营看板）")
@RestController
@RequestMapping("/vas")
@RequiredArgsConstructor
public class VasController {

    private final VasService vasService;

    public record BatchSaveRequest(String period, List<VasService.RecordInput> rows) {}
    public record ExternalSyncRequest(String projectCode, String period, BigDecimal revenue,
                                      BigDecimal cost, BigDecimal metricValue, String remark) {}

    @Operation(summary = "园区增值经营看板（年度/指定月份KPI、12月趋势、各项目排行与空置待招）")
    @GetMapping("/dashboard")
    public Result<VasService.DashboardView> dashboard(
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) String month) {
        int y = year != null ? year : Year.now().getValue();
        return Result.ok(vasService.dashboard(y, month));
    }

    @Operation(summary = "查询增值项目目录（可自由扩展）")
    @GetMapping("/projects")
    public Result<List<VasProject>> listProjects(
            @RequestParam(defaultValue = "true") boolean includeDisabled) {
        return Result.ok(vasService.listProjects(includeDisabled));
    }

    @Operation(summary = "新增或修改增值项目")
    @OperationLog(module = "园区增值", action = "保存增值项目")
    @PostMapping("/projects")
    public Result<VasProject> saveProject(@RequestBody VasProject project) {
        return Result.ok(vasService.saveProject(project));
    }

    @Operation(summary = "删除增值项目")
    @OperationLog(module = "园区增值", action = "删除增值项目")
    @DeleteMapping("/projects/{id}")
    public Result<Void> deleteProject(@PathVariable Long id) {
        vasService.deleteProject(id);
        return Result.ok();
    }

    @Operation(summary = "某月全部增值项目快速填报表")
    @GetMapping("/records/sheet")
    public Result<List<VasService.MonthlySheetRow>> monthlySheet(@RequestParam String period) {
        return Result.ok(vasService.monthlySheet(period));
    }

    @Operation(summary = "批量保存某月增值项目收支数据")
    @OperationLog(module = "园区增值", action = "批量填报月度数据")
    @PostMapping("/records/batch")
    public Result<Map<String, Object>> saveMonthlyBatch(@RequestBody BatchSaveRequest req) {
        int saved = vasService.saveMonthlyBatch(req == null ? null : req.period(), req == null ? null : req.rows());
        return Result.ok(Map.of("saved", saved));
    }

    @Operation(summary = "一键从水电费账期同步当月光伏电费差价")
    @OperationLog(module = "园区增值", action = "同步光伏电费差价")
    @PostMapping("/records/sync-solar")
    public Result<VasMonthlyRecord> syncSolar(@RequestParam String period) {
        return Result.ok(vasService.syncSolarSpread(period));
    }

    @Operation(summary = "外部独立系统（小卖部/停车场/地磅/充电桩等）推送月度汇总数据接口")
    @OperationLog(module = "园区增值", action = "外部系统同步")
    @PostMapping("/records/sync")
    public Result<VasMonthlyRecord> syncExternal(@RequestBody ExternalSyncRequest req) {
        return Result.ok(vasService.syncByProjectCode(
                req.projectCode(), req.period(), req.revenue(), req.cost(), req.metricValue(), req.remark()));
    }

    @Operation(summary = "单项目年度月度历史明细（看板下钻）")
    @GetMapping("/projects/{id}/history")
    public Result<List<VasMonthlyRecord>> projectHistory(
            @PathVariable Long id,
            @RequestParam(required = false) Integer year) {
        int y = year != null ? year : Year.now().getValue();
        return Result.ok(vasService.projectHistory(id, y));
    }

    @Operation(summary = "删除单条月度收入记录")
    @OperationLog(module = "园区增值", action = "删除月度收入记录")
    @DeleteMapping("/records/{id}")
    public Result<Void> deleteRecord(@PathVariable Long id) {
        vasService.deleteRecord(id);
        return Result.ok();
    }

    @Operation(summary = "上传大黄鹅收入 Excel 自动解析并按月汇总到该项目")
    @OperationLog(module = "园区增值", action = "导入大黄鹅收入表")
    @PostMapping(value = "/projects/{id}/import-dahuange", consumes = "multipart/form-data")
    public Result<Map<String, Object>> importDahuange(
            @PathVariable Long id,
            @RequestParam("file") MultipartFile file) {
        return Result.ok(vasService.importDahuangeExcel(id, file));
    }

    @Operation(summary = "导出园区增值年度汇总与月度明细 Excel")
    @GetMapping("/export")
    public ResponseEntity<byte[]> exportExcel(@RequestParam(required = false) Integer year) {
        int y = year != null ? year : Year.now().getValue();
        byte[] body = vasService.exportExcel(y);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(y + "年园区增值创收汇总表.xlsx", StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(body);
    }
}
