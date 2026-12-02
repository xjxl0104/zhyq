package com.zhyq.park.energy.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceConfig;
import com.zhyq.park.energy.service.DingTalkInvoiceNotifyService;
import com.zhyq.park.energy.service.NoticeDocumentAiService;
import com.zhyq.park.energy.service.NoticeDocumentAiService.VerifyResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.Map;

@Tag(name = "缴费汇总-AI回执与发票自动识别核准")
@RestController
@RequestMapping("/energy/notice-ai")
@RequiredArgsConstructor
public class NoticeDocumentAiController {

    private final NoticeDocumentAiService aiService;
    private final DingTalkInvoiceNotifyService dingTalkService;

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

    @Operation(summary = "保存缴费汇总钉钉开票自动通知配置")
    @PutMapping("/dingtalk-config")
    public Result<EngDingtalkInvoiceConfig> saveDingTalkConfig(@RequestBody EngDingtalkInvoiceConfig req) {
        return Result.ok(dingTalkService.saveConfig(req));
    }

    @Operation(summary = "发送一条钉钉开票通知测试消息")
    @PostMapping("/dingtalk-test")
    public Result<Map<String, Object>> testDingTalkConfig(@RequestBody(required = false) EngDingtalkInvoiceConfig req) {
        return Result.ok(dingTalkService.sendTest(req));
    }
}
