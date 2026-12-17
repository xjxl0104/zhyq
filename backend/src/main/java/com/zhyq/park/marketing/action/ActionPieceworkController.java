package com.zhyq.park.marketing.action;

import com.zhyq.park.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/**
 * V3.1 零底薪 S1~S6 过程动作计件引擎控制器（PC 运营控制台 + 小程序动作赚钱台共用）。
 */
@Tag(name = "全民营销V3.1-零底薪S1~S6过程动作计件")
@RestController
@RequestMapping("/crm/marketing/v3/actions")
@RequiredArgsConstructor
public class ActionPieceworkController {

    private final ActionPieceworkService actionService;

    @Operation(summary = "查询 S1~S6 独立计件单价配置表")
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/rules")
    public Result<List<ActionPieceworkEntities.ActionPieceRule>> rules() {
        return Result.ok(actionService.listRules());
    }

    @Operation(summary = "管理员调整某阶段小/中/大单独立单价")
    @PreAuthorize("hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @PutMapping("/rules/{stageCode}")
    public Result<ActionPieceworkEntities.ActionPieceRule> updateRule(
            @PathVariable String stageCode,
            @RequestBody Map<String, Object> body) {
        BigDecimal small = new BigDecimal(String.valueOf(body.get("smallPrice")));
        BigDecimal mid = new BigDecimal(String.valueOf(body.get("midPrice")));
        BigDecimal large = new BigDecimal(String.valueOf(body.get("largePrice")));
        return Result.ok(actionService.updateRule(stageCode, small, mid, large));
    }

    @Operation(summary = "直营 D/M 提交 S1~S5 过程动作（90天三要素去重 + LBS500m + P0扫码核销）")
    @PreAuthorize("isAuthenticated()")
    @PostMapping("/submit")
    public Result<ActionPieceworkEntities.ActionRecord> submit(@RequestBody ActionPieceworkService.SubmitActionCommand cmd) {
        if (cmd != null) actionService.requireActiveDirectStaff(cmd.promoterId());
        return Result.ok(actionService.submitAction(cmd));
    }

    @Operation(summary = "查询动作提报明细列表")
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/records")
    public Result<List<ActionPieceworkEntities.ActionRecord>> records(
            @RequestParam(required = false) String bizMonth,
            @RequestParam(required = false) Long promoterId,
            @RequestParam(required = false) String auditStatus) {
        return Result.ok(actionService.listRecords(bizMonth, promoterId, auditStatus));
    }

    @Operation(summary = "直营经理 M 48h 内审核动作单（管理员/运营可对 M 本人动作及超 48h 动作直接终审）")
    @PreAuthorize("isAuthenticated()")
    @PostMapping("/records/{id}/audit")
    public Result<ActionPieceworkEntities.ActionRecord> audit(
            @PathVariable Long id,
            @RequestBody Map<String, Object> body) {
        Long managerId = body.get("managerId") == null || String.valueOf(body.get("managerId")).isBlank()
                ? null : Long.valueOf(String.valueOf(body.get("managerId")));
        boolean approve = Boolean.TRUE.equals(body.get("approve"));
        String note = body.get("note") == null ? "" : String.valueOf(body.get("note"));
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean isAdminOrOps = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_admin".equals(a.getAuthority()) || "crm:marketing:setting:edit".equals(a.getAuthority()));
        String operator = auth == null ? "管理员" : auth.getName();
        return Result.ok(actionService.auditByManager(id, managerId, approve, note, isAdminOrOps, operator));
    }

    @Operation(summary = "触发 S6 首月真实发货自动定级与 S1~S5 差额补发")
    @PreAuthorize("hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @PostMapping("/s6-trueup")
    public Result<Map<String, Object>> s6TrueUp(@RequestBody Map<String, Object> body) {
        Long customerId = Long.valueOf(String.valueOf(body.get("customerId")));
        Long promoterId = Long.valueOf(String.valueOf(body.get("promoterId")));
        return Result.ok(verifiedTrueUp.trigger(customerId, promoterId));
    }

    @org.springframework.beans.factory.annotation.Autowired
    private S6VerifiedTrueUpService verifiedTrueUp;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ActionEvidenceService evidenceService;

    @Operation(summary = "PC 端上传动作计件证据文件（audio 录音 / image 截图与水印照），返回 file:<id> 引用")
    @PreAuthorize("isAuthenticated()")
    @PostMapping("/evidence/upload")
    public Result<Map<String, Object>> uploadEvidence(
            @RequestParam("file") org.springframework.web.multipart.MultipartFile file,
            @RequestParam("kind") String kind,
            @RequestParam("promoterId") Long promoterId) {
        if (evidenceService == null) {
            throw new com.zhyq.park.common.exception.BizException(503, "证据存储服务未就绪");
        }
        return Result.ok(evidenceService.upload(file, promoterId, kind));
    }

    @Operation(summary = "在线预览/播放动作计件证据文件（录音与图片流）")
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/evidence/file/{fileId}")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> previewEvidenceFile(
            @PathVariable Long fileId) {
        if (evidenceService == null) {
            throw new com.zhyq.park.common.exception.BizException(503, "证据存储服务未就绪");
        }
        var res = evidenceService.loadEvidenceFile(fileId);
        var resource = new org.springframework.core.io.FileSystemResource(res.path());
        return org.springframework.http.ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.parseMediaType(res.contentType()))
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "inline")
                .body(resource);
    }

    @Operation(summary = "查询 90 天三要素去重池（crm_action_dedup_90d）")
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/dedup-90d")
    public Result<List<ActionPieceworkEntities.ActionDedup90d>> dedup90d(
            @RequestParam(required = false) String stageCode,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean activeOnly) {
        return Result.ok(actionService.listDedup90d(stageCode, keyword, activeOnly));
    }

    @Operation(summary = "查询 S6 首月定级补差候选直营客户清单")
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/s6-candidates")
    public Result<List<Map<String, Object>>> s6Candidates() {
        return Result.ok(actionService.listS6Candidates());
    }

    @Operation(summary = "抽取 15% 运营电话抽查池")
    @PreAuthorize("hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @PostMapping("/spot-checks/sample")
    public Result<Map<String, Object>> sampleSpotChecks(@RequestParam(required = false) String bizMonth) {
        String month = (bizMonth == null || bizMonth.isBlank()) ? YearMonth.now().toString() : bizMonth;
        return Result.ok(actionService.generateDay2SpotCheckPool(month));
    }

    @Operation(summary = "查询 15% 运营抽查工单列表")
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/spot-checks")
    public Result<List<ActionPieceworkEntities.ActionSpotCheck>> spotChecks(@RequestParam(required = false) String bizMonth) {
        return Result.ok(actionService.listSpotChecks(bizMonth));
    }

    @Operation(summary = "运营核定抽查结果（造假触发一票否决 + M 2倍倒扣）")
    @PreAuthorize("hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @PostMapping("/spot-checks/{id}/resolve")
    public Result<ActionPieceworkEntities.ActionSpotCheck> resolveSpotCheck(
            @PathVariable Long id,
            @RequestBody Map<String, Object> body) {
        boolean verifiedReal = Boolean.TRUE.equals(body.get("verifiedReal"));
        String checkerName = String.valueOf(body.getOrDefault("checkerName", "运营稽核"));
        String note = String.valueOf(body.getOrDefault("note", ""));
        return Result.ok(actionService.resolveSpotCheck(id, verifiedReal, checkerName, note));
    }

    @Operation(summary = "5日锁单汇总直营月度动作账单（含最低工资托底）并入队知人 Outbox")
    @PreAuthorize("hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @PostMapping("/monthly-ledgers/lock")
    public Result<Map<String, Object>> lockMonthly(
            @RequestParam(required = false) String bizMonth,
            @RequestParam(required = false) BigDecimal minWageFloor) {
        String month = (bizMonth == null || bizMonth.isBlank()) ? YearMonth.now().minusMonths(1).toString() : bizMonth;
        return Result.ok(actionService.lockDay5MonthlyActionBillsAndEnqueue(month, minWageFloor));
    }

    @Operation(summary = "本人本月动作进度：今日提交、待审、已过、已过金额与补差，与明细逐笔一致")
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/my-progress")
    public Result<Map<String, Object>> myProgress(@RequestParam Long promoterId) {
        return Result.ok(actionService.myProgress(promoterId));
    }

    @Operation(summary = "查实造假但工资单已锁定或已推送、须人工冲红追回的清单")
    @PreAuthorize("hasAuthority('crm:marketing:setting:edit') or hasAuthority('crm:marketing:settlement:pay') or hasRole('admin')")
    @GetMapping("/fraud-recoveries")
    public Result<List<Map<String, Object>>> fraudRecoveries(@RequestParam(required = false) String bizMonth) {
        return Result.ok(actionService.pendingFraudRecoveries(bizMonth));
    }

    @Operation(summary = "按月导出直营动作工资单：与已锁定明细逐人逐分一致，供本地发薪或并入工资表")
    @PreAuthorize("hasAuthority('crm:marketing:settlement:pay') or hasAuthority('crm:marketing:setting:edit') or hasRole('admin')")
    @GetMapping("/payslips/export")
    public void exportPayslips(@RequestParam String bizMonth, jakarta.servlet.http.HttpServletResponse response)
            throws java.io.IOException {
        String csv = actionService.payslipsCsv(bizMonth);
        response.setContentType("text/csv; charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=action-payslips-" + bizMonth + ".csv");
        response.getWriter().write(csv);
    }

    @Operation(summary = "查询直营月度动作计件与最低工资托底台账")
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/monthly-ledgers")
    public Result<List<ActionPieceworkEntities.ActionMonthlyLedger>> monthlyLedgers(@RequestParam(required = false) String bizMonth) {
        return Result.ok(actionService.listMonthlyLedgers(bizMonth));
    }
}
