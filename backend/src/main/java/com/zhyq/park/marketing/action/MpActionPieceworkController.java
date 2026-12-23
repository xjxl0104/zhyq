package com.zhyq.park.marketing.action;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.mp.MpAuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/**
 * 小程序端（ROLE_MP）V3.1 零底薪 S1~S6 过程动作计件接口：
 * 严格路由在 /mp/v1/** 下以通过 BusinessRouteAccess，提交人/审核人身份一律从 JWT 服务端解析，防伪造。
 */
@Tag(name = "小程序端-V3.1零底薪S1~S6动作计件")
@RestController
@RequestMapping("/mp/v1/actions")
@RequiredArgsConstructor
@PreAuthorize("hasRole('MP')")
public class MpActionPieceworkController {

    private final ActionPieceworkService actionService;
    private final ActionEvidenceService evidenceService;

    @Operation(summary = "查询 S1~S6 独立计件单价表")
    @GetMapping("/rules")
    public Result<List<ActionPieceworkEntities.ActionPieceRule>> rules() {
        return Result.ok(actionService.listRules());
    }

    @Operation(summary = "提交 S1~S5 过程动作（服务端自动绑定当前登录人 promoterId）")
    @PostMapping("/submit")
    public Result<ActionPieceworkEntities.ActionRecord> submit(@RequestBody Map<String, Object> body) {
        Long me = MpAuthService.currentPromoterId();
        actionService.requireActiveDirectStaff(me);
        Long customerId = parseOptionalLong(body.get("customerId"), "customerId");
        String customerName = body.get("customerName") == null ? "" : String.valueOf(body.get("customerName"));
        String brandShopName = body.get("brandShopName") == null ? null : String.valueOf(body.get("brandShopName"));
        String creditCode = body.get("creditCode") == null ? null : String.valueOf(body.get("creditCode"));
        String contactPhone = body.get("contactPhone") == null ? "" : String.valueOf(body.get("contactPhone"));
        String stageCode = body.get("stageCode") == null ? "S3" : String.valueOf(body.get("stageCode"));
        Integer gpsDistanceM = parseOptionalInt(body.get("gpsDistanceM"), "gpsDistanceM");
        String showingCode = body.get("showingCode") == null ? null : String.valueOf(body.get("showingCode"));
        @SuppressWarnings("unchecked")
        Map<String, Object> evidence = body.get("evidence") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        return Result.ok(actionService.submitAction(new ActionPieceworkService.SubmitActionCommand(
                me, customerId, customerName, brandShopName, creditCode, contactPhone, stageCode, gpsDistanceM, showingCode, evidence)));
    }

    @Operation(summary = "上传动作证据文件（图片或通话录音），返回文件引用；提交动作时填入对应的证据项")
    @PostMapping(value = "/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<Map<String, Object>> uploadEvidence(@RequestParam("file") org.springframework.web.multipart.MultipartFile file,
                                                     @RequestParam(defaultValue = "image") String kind) {
        Long me = MpAuthService.currentPromoterId();
        actionService.requireActiveDirectStaff(me);
        return Result.ok(evidenceService.upload(file, me, kind));
    }

    @Operation(summary = "在线预览/播放动作计件证据文件（录音与图片流，仅限本人或直属上级 M 访问）")
    @GetMapping("/evidence/file/{fileId}")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> previewEvidenceFile(
            @PathVariable Long fileId) {
        Long me = MpAuthService.currentPromoterId();
        actionService.requireActiveDirectStaff(me);
        var res = evidenceService.loadEvidenceFileForPromoter(fileId, me);
        var resource = new org.springframework.core.io.FileSystemResource(res.path());
        return org.springframework.http.ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(res.contentType()))
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        "inline; filename=\"" + res.safeFilename(fileId) + "\"")
                .body(resource);
    }

    @Operation(summary = "查询本人可见客户的地址坐标；未登记时现场动作不能提交")
    @GetMapping("/customer-location/{customerId}")
    public Result<Map<String, Object>> customerLocation(@PathVariable Long customerId) {
        return Result.ok(evidenceService.customerLocationFor(customerId, MpAuthService.currentPromoterId()));
    }

    @Operation(summary = "查看本人当月动作提报明细")
    @GetMapping("/mine")
    public Result<List<ActionPieceworkEntities.ActionRecord>> mine(@RequestParam(required = false) String bizMonth) {
        Long me = MpAuthService.currentPromoterId();
        String month = (bizMonth == null || bizMonth.isBlank()) ? YearMonth.now().toString() : bizMonth;
        return Result.ok(actionService.listRecords(month, me, null));
    }

    @Operation(summary = "本人本月动作进度：今日提交、待审、已过、已过金额与补差，与明细逐笔一致")
    @GetMapping("/my-progress")
    public Result<java.util.Map<String, Object>> myProgress() {
        return Result.ok(actionService.myProgress(MpAuthService.currentPromoterId()));
    }

    @Operation(summary = "直营经理 M 查看本团队待 48h 审核动作单列表")
    @GetMapping("/pending-audit")
    public Result<List<ActionPieceworkEntities.ActionRecord>> pendingAudit() {
        return Result.ok(actionService.listPendingAuditForManager(MpAuthService.currentPromoterId()));
    }

    @Operation(summary = "直营经理 M 查看待审动作单并审核")
    @PostMapping("/{id}/audit")
    public Result<ActionPieceworkEntities.ActionRecord> audit(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Long managerId = MpAuthService.currentPromoterId();
        actionService.requireActiveDirectStaff(managerId);
        boolean approve = body != null && Boolean.TRUE.equals(body.get("approve"));
        String note = (body == null || body.get("note") == null) ? "" : String.valueOf(body.get("note"));
        return Result.ok(actionService.auditByManager(id, managerId, approve, note));
    }

    private static Long parseOptionalLong(Object raw, String field) {
        if (raw == null) return null;
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) return null;
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException ex) {
            throw new BizException(400, "参数格式无效: " + field);
        }
    }

    private static Integer parseOptionalInt(Object raw, String field) {
        if (raw == null) return null;
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) return null;
        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException ex) {
            throw new BizException(400, "参数格式无效: " + field);
        }
    }
}
