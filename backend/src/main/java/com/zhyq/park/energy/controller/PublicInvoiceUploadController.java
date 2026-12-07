package com.zhyq.park.energy.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.energy.service.PublicInvoiceUploadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * 零配置「钉钉卡片一键传发票」公开免登录入口（SecurityConfig 仅放行本路径，严格校验 HMAC 签名令牌）。
 */
@Tag(name = "公开-钉钉卡片一键传发票")
@RestController
@RequestMapping("/open/invoice-upload")
@RequiredArgsConstructor
public class PublicInvoiceUploadController {

    private final PublicInvoiceUploadService publicInvoiceUploadService;

    @Operation(summary = "按签名令牌读取单张缴费通知单开票信息与已传发票列表")
    @GetMapping("/{token}")
    public Result<Map<String, Object>> getBill(@PathVariable("token") String token) {
        return Result.ok(publicInvoiceUploadService.getBillSummary(token));
    }

    @Operation(summary = "免登录上传电子发票并自动归档至对应缴费通知单")
    @PostMapping(value = "/{token}", consumes = "multipart/form-data")
    public Result<Map<String, Object>> upload(
            @PathVariable("token") String token,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "force", defaultValue = "false") boolean force,
            @RequestParam(value = "uploaderName", required = false) String uploaderName) {
        return Result.ok(publicInvoiceUploadService.uploadInvoice(token, file, force, uploaderName));
    }
}
