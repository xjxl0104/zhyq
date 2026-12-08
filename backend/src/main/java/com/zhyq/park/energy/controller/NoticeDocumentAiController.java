package com.zhyq.park.energy.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceConfig;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceInbox;
import com.zhyq.park.energy.service.DingTalkInvoiceInboxService;
import com.zhyq.park.energy.service.DingTalkInvoiceNotifyService;
import com.zhyq.park.energy.service.DingTalkStreamRobotService;
import com.zhyq.park.energy.service.NoticeDocumentAiService;
import com.zhyq.park.energy.service.PublicInvoiceUploadTokenService;
import com.zhyq.park.energy.service.NoticeDocumentAiService.CrossPeriodCandidateView;
import com.zhyq.park.energy.service.NoticeDocumentAiService.VerifyResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Tag(name = "缴费汇总-AI回执与发票自动识别核准")
@RestController
@RequestMapping("/energy/notice-ai")
@RequiredArgsConstructor
public class NoticeDocumentAiController {

    private final NoticeDocumentAiService aiService;
    private final DingTalkInvoiceNotifyService dingTalkService;
    private final DingTalkStreamRobotService streamRobotService;
    private final DingTalkInvoiceInboxService inboxService;
    private final PublicInvoiceUploadTokenService uploadTokenService;

    @Operation(summary = "上传租户缴费回执或发票并由AI自动识别核准")
    @PostMapping(value = "/verify-upload", consumes = "multipart/form-data")
    public Result<VerifyResult> verifyUpload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("mode") String mode,
            @RequestParam("docType") String docType,
            @RequestParam("periodId") Long periodId,
            @RequestParam(value = "ocrText", required = false) String ocrText) {
        return Result.ok(aiService.verifyAndUpload(file, mode, docType, periodId, ocrText));
    }

    @Operation(summary = "人工核对后手动绑定回执或发票到指定通知单")
    @PostMapping(value = "/manual-bind", consumes = "multipart/form-data")
    public Result<VerifyResult> manualBind(
            @RequestParam("file") MultipartFile file,
            @RequestParam("mode") String mode,
            @RequestParam("docType") String docType,
            @RequestParam("noticeId") Long noticeId,
            @RequestParam(value = "receivedAmount", required = false) BigDecimal receivedAmount) {
        return Result.ok(aiService.manualBind(file, mode, docType, noticeId, receivedAmount));
    }

    @Operation(summary = "单张通知单上传回执时快速识别实收金额与规范文件名（不阻断手动修改）")
    @PostMapping(value = "/inspect-receipt", consumes = "multipart/form-data")
    public Result<Map<String, Object>> inspectReceipt(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "mode", defaultValue = "utility") String mode,
            @RequestParam(value = "noticeId", required = false) Long noticeId) {
        return Result.ok(aiService.inspectReceiptFile(file, mode, noticeId));
    }

    @Operation(summary = "批量识别已有回执金额、回填实收与缴费状态，并将非规范文件自动改名")
    @PostMapping("/reconcile-existing-receipts")
    public Result<Map<String, Object>> reconcileExistingReceipts(
            @RequestParam(value = "mode", defaultValue = "utility") String mode,
            @RequestParam(value = "periodId", required = false) Long periodId) {
        return Result.ok(aiService.reconcileExistingReceipts(mode, periodId));
    }

    @Operation(summary = "上传保证金回执/收据并由AI自动识别核准（RENT=租金保证金 / PROPERTY=物业保证金）")
    @PostMapping(value = "/deposit/verify-upload", consumes = "multipart/form-data")
    public Result<VerifyResult> verifyDepositUpload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("category") String category,
            @RequestParam(value = "ocrText", required = false) String ocrText) {
        return Result.ok(aiService.verifyAndUploadDeposit(file, category, ocrText));
    }

    @Operation(summary = "人工核对后手动绑定保证金回执到指定租户合同")
    @PostMapping(value = "/deposit/manual-bind", consumes = "multipart/form-data")
    public Result<VerifyResult> manualBindDeposit(
            @RequestParam("file") MultipartFile file,
            @RequestParam("category") String category,
            @RequestParam("contractId") Long contractId,
            @RequestParam(value = "receivedAmount", required = false) BigDecimal receivedAmount) {
        return Result.ok(aiService.manualBindDeposit(file, category, contractId, receivedAmount));
    }

    // ---- 钉钉开票自动通知配置 ----

    @Operation(summary = "查询缴费汇总钉钉开票自动通知配置")
    @GetMapping("/dingtalk-config")
    public Result<EngDingtalkInvoiceConfig> getDingTalkConfig() {
        return Result.ok(dingTalkService.getConfig());
    }

    @Operation(summary = "保存缴费汇总钉钉开票自动通知与Stream收票机器人配置")
    @PutMapping("/dingtalk-config")
    public Result<EngDingtalkInvoiceConfig> saveDingTalkConfig(@RequestBody EngDingtalkInvoiceConfig req) {
        EngDingtalkInvoiceConfig saved = dingTalkService.saveConfig(req);
        streamRobotService.reloadAndReconnect();
        return Result.ok(saved);
    }

    @Operation(summary = "发送一条钉钉开票通知测试消息")
    @PostMapping("/dingtalk-test")
    public Result<Map<String, Object>> testDingTalkConfig(@RequestBody(required = false) EngDingtalkInvoiceConfig req) {
        return Result.ok(dingTalkService.sendTest(req));
    }

    // ---- 方案A：钉钉 Stream 自动收票机器人 & 收票收件箱 ----

    @Operation(summary = "查询钉钉 Stream 收票机器人在线状态与待确认数量")
    @GetMapping("/dingtalk-stream/status")
    public Result<Map<String, Object>> getDingTalkStreamStatus() {
        return Result.ok(streamRobotService.getStatus());
    }

    @Operation(summary = "手动触发钉钉 Stream 收票机器人重新连接")
    @PostMapping("/dingtalk-stream/reconnect")
    public Result<Map<String, Object>> reconnectDingTalkStream() {
        return Result.ok(streamRobotService.reloadAndReconnect());
    }

    @Operation(summary = "测试钉钉企业内部应用 AppKey/AppSecret 及 Stream 通道连通性")
    @PostMapping("/dingtalk-stream/test")
    public Result<Map<String, Object>> testDingTalkStream(@RequestBody(required = false) EngDingtalkInvoiceConfig req) {
        return Result.ok(streamRobotService.testCredentials(req));
    }

    @Operation(summary = "查询钉钉自动收票收件箱记录")
    @GetMapping("/dingtalk-inbox")
    public Result<List<Map<String, Object>>> listDingTalkInbox(
            @RequestParam(value = "status", required = false) String status) {
        return Result.ok(inboxService.listInbox(status));
    }

    @Operation(summary = "查询全账期所有未开票通知单（用于收票箱手工一键绑定）")
    @GetMapping("/dingtalk-inbox/uninvoiced-notices")
    public Result<List<CrossPeriodCandidateView>> listUninvoicedNotices(
            @RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(aiService.listAllUninvoicedNotices(keyword));
    }

    @Operation(summary = "将收票箱中暂存的发票原件一键绑定至指定缴费通知单并标记已开票")
    @PostMapping("/dingtalk-inbox/{id}/bind")
    public Result<EngDingtalkInvoiceInbox> bindDingTalkInbox(
            @PathVariable("id") Long id,
            @RequestBody Map<String, Object> body) {
        String mode = body.get("mode") == null ? "lease" : String.valueOf(body.get("mode"));
        Long noticeId = body.get("noticeId") == null ? null : Long.valueOf(String.valueOf(body.get("noticeId")));
        return Result.ok(inboxService.bindInboxItem(id, mode, noticeId));
    }

    @Operation(summary = "将收票箱记录标记为忽略")
    @PostMapping("/dingtalk-inbox/{id}/ignore")
    public Result<EngDingtalkInvoiceInbox> ignoreDingTalkInbox(@PathVariable("id") Long id) {
        return Result.ok(inboxService.ignoreInboxItem(id));
    }

    @Operation(summary = "生成指定缴费通知单的免登录传发票直达链接（用于钉钉/微信发给财务）")
    @GetMapping("/public-invoice-link")
    public Result<Map<String, Object>> createPublicInvoiceLink(
            @RequestParam("mode") String mode,
            @RequestParam("noticeId") Long noticeId) {
        String token = uploadTokenService.createToken(mode, noticeId);
        String url = uploadTokenService.buildPublicUploadUrl(mode, noticeId);
        return Result.ok(Map.of("token", token, "url", url));
    }

    @Operation(summary = "本地上传发票测试全账期未开票池自动匹配归档（走与钉钉群收票相同引擎）")
    @PostMapping(value = "/dingtalk-inbox/test-upload", consumes = "multipart/form-data")
    public Result<Map<String, Object>> testDingTalkInboxUpload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "hint", required = false) String hint) {
        DingTalkInvoiceInboxService.ProcessOutcome out = inboxService.testAutoMatch(file, hint);
        return Result.ok(Map.of(
                "inbox", out.inbox(),
                "replyTitle", out.replyTitle(),
                "replyMarkdown", out.replyMarkdown()
        ));
    }
}
