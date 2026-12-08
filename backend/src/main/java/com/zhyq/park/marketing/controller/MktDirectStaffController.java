package com.zhyq.park.marketing.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.service.MktDirectStaffService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 全民营销 · 直营管理（直营经理 M1–M5 / 直营业务 D1–D5）及 P1–P4 强制绑定直营归口管理接口。
 */
@Tag(name = "全民营销-直营管理")
@RestController
@RequestMapping("/crm/marketing/direct-staff")
@RequiredArgsConstructor
public class MktDirectStaffController {

    private final MktDirectStaffService directStaffService;

    @Operation(summary = "直营管理人员列表（直营经理 M1-M5 / 直营业务 D1-D5）")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/list")
    public Result<List<MktDirectStaffService.DirectStaffVO>> list(
            @RequestParam(required = false) String staffTrack,
            @RequestParam(required = false) String directGrade,
            @RequestParam(required = false) String keyword) {
        return Result.ok(directStaffService.listDirectStaff(staffTrack, directGrade, keyword));
    }

    @Operation(summary = "在职直营管理人员下拉选项（供 P1-P4 绑定）")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/options")
    public Result<List<MktDirectStaffService.DirectOption>> options() {
        return Result.ok(directStaffService.listActiveOptions());
    }

    @Operation(summary = "M1-M5 / D1-D5 直营等级字典")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/grade-rules")
    public Result<List<V3Entities.DirectGradeRule>> gradeRules() {
        return Result.ok(directStaffService.listGradeRules());
    }

    @Operation(summary = "查询未绑定有效直营管理人员的 P1-P4 伙伴列表")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/unbound-partners")
    public Result<List<MktDirectStaffService.BoundPartnerVO>> unboundPartners() {
        return Result.ok(directStaffService.listUnboundPartners());
    }

    @Operation(summary = "查询某直营人员名下绑定的 P1-P4 伙伴列表")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/{promoterId}/bound-partners")
    public Result<List<MktDirectStaffService.BoundPartnerVO>> boundPartners(@PathVariable Long promoterId) {
        return Result.ok(directStaffService.listBoundPartners(promoterId));
    }

    @Operation(summary = "管理员新增直营人员或将现有档案指定为直营经理(M1-M5)/直营业务(D1-D5)")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping
    public Result<MktDirectStaffService.DirectStaffVO> createOrDesignate(
            @RequestBody MktDirectStaffService.CreateDirectStaffReq req) {
        return Result.ok(directStaffService.createOrDesignate(req));
    }

    public record UpdateGradeReq(String directGrade, String zhirenEmpNo, String reason) {}

    @Operation(summary = "管理员手动调整直营人员等级（M1-M5 / D1-D5）")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PutMapping("/{promoterId}/grade")
    public Result<Void> updateGrade(@PathVariable Long promoterId, @RequestBody UpdateGradeReq req) {
        directStaffService.updateDirectGrade(promoterId,
                req == null ? null : req.directGrade(),
                req == null ? null : req.zhirenEmpNo(),
                req == null ? null : req.reason());
        return Result.ok();
    }

    public record UpdateStatusReq(String employmentStatus, Long replacementOwnerId, String reason) {}

    @Operation(summary = "调整直营人员在职状态（停用时若名下有 P1-P4 伙伴须指定接任人一键移交）")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{promoterId}/status")
    public Result<Map<String, Object>> updateStatus(@PathVariable Long promoterId, @RequestBody UpdateStatusReq req) {
        int transferred = directStaffService.updateEmploymentStatus(promoterId,
                req == null ? null : req.employmentStatus(),
                req == null ? null : req.replacementOwnerId(),
                req == null ? null : req.reason());
        return Result.ok(Map.of("transferredPartners", transferred));
    }

    public record BindReq(Long promoterId, Long directOwnerId, String reason) {}

    @Operation(summary = "为单个 P1-P4 伙伴绑定或更换归口直营管理人员")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/bind")
    public Result<Void> bind(@RequestBody BindReq req) {
        directStaffService.bindDirectOwner(
                req == null ? null : req.promoterId(),
                req == null ? null : req.directOwnerId(),
                req == null ? null : req.reason());
        return Result.ok();
    }

    public record BatchBindReq(List<Long> promoterIds, Long directOwnerId, String reason) {}

    @Operation(summary = "批量为多个 P1-P4 伙伴绑定归口直营管理人员")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/batch-bind")
    public Result<Map<String, Object>> batchBind(@RequestBody BatchBindReq req) {
        int boundCount = directStaffService.batchBindDirectOwner(
                req == null ? null : req.promoterIds(),
                req == null ? null : req.directOwnerId(),
                req == null ? null : req.reason());
        return Result.ok(Map.of("boundCount", boundCount));
    }
}
