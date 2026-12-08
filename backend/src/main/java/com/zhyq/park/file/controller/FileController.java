package com.zhyq.park.file.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.config.MyMetaObjectHandler;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.file.FileAccessRule;
import com.zhyq.park.property.service.WorkOrderPhotoService;
import com.zhyq.park.file.FileAttachRule;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import com.zhyq.park.file.service.FileDownloadTicketService;
import com.zhyq.park.energy.service.FeeNoticePaymentService;
import com.zhyq.park.energy.service.LeaseFeePaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Tag(name = "文件上传")
@RestController
@RequestMapping("/file")
@RequiredArgsConstructor
public class FileController {

    private final com.zhyq.park.marketing.service.MktDocumentRetentionService marketingRetention;
    private final com.zhyq.park.marketing.service.MktDocumentAccessService marketingAccess;
    private final FileStorageService storageService;
    private final SysFileMapper fileMapper;
    private final FileDownloadTicketService downloadTickets;
    private final FeeNoticePaymentService feeNoticePayments;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LeaseFeePaymentService leaseFeePayments;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.zhyq.park.energy.service.PaymentSummaryAndCarryoverService carryoverService;

    @Operation(summary = "上传单文件")
    @PostMapping("/upload")
    public Result<SysFile> upload(@RequestParam("file") MultipartFile file,
                                  @RequestParam(required = false) String bizType,
                                  @RequestParam(required = false) Long bizId) {
        return Result.ok(save(file, bizType, bizId));
    }

    @Operation(summary = "批量上传")
    @PostMapping("/upload-batch")
    public Result<List<SysFile>> uploadBatch(@RequestParam("files") MultipartFile[] files,
                                             @RequestParam(required = false) String bizType,
                                             @RequestParam(required = false) Long bizId) {
        List<SysFile> list = new ArrayList<>();
        for (MultipartFile f : files) {
            list.add(save(f, bizType, bizId));
        }
        return Result.ok(list);
    }

    @Operation(summary = "查业务对象附件列表")
    @GetMapping("/list")
    public Result<List<SysFile>> list(@RequestParam String bizType,
                                      @RequestParam Long bizId) {
        marketingAccess.read(bizType);
        return Result.ok(fileMapper.selectList(new LambdaQueryWrapper<SysFile>()
            .eq(SysFile::getBizType, bizType)
            .eq(SysFile::getBizId, bizId)
            .orderByDesc(SysFile::getId)));
    }

    @Operation(summary = "删除附件(仅上传者本人或 admin)")
    @DeleteMapping("/{id}")
    public Result<Void> remove(@PathVariable Long id) {
        SysFile f = fileMapper.selectById(id);
        if (f != null) {
            if (!FileAccessRule.canDelete(f, MyMetaObjectHandler.currentOperator(), isAdmin())) {
                throw new BizException(403, "仅上传者本人或管理员可删除该附件");
            }
            marketingAccess.write(f.getBizType());
            marketingRetention.assertDeletable(f);
            if (isWorkOrderEvidence(f.getBizType())) {
                // 与提交照片的条件关联互斥，避免提交后并发删除验收凭据。
                int removed = fileMapper.delete(new LambdaQueryWrapper<SysFile>()
                        .eq(SysFile::getId, id).eq(SysFile::getBizType, f.getBizType())
                        .isNull(SysFile::getBizId));
                if (removed != 1) throw new BizException("已提交的工单照片需保留，不可删除");
            } else {
                fileMapper.deleteById(id);          // 逻辑删除
            }
            storageService.deletePhysical(f.getStorePath());
            if (carryoverService != null) {
                carryoverService.onReceiptFileDeleted(f);
            }
        }
        return Result.ok();
    }

    @Operation(summary = "登录用户申请浏览器下载凭证")
    @PostMapping("/download-ticket/{id}")
    public ResponseEntity<Result<DownloadTicket>> createDownloadTicket(@PathVariable Long id) {
        SysFile file = fileMapper.selectById(id);
        if (file == null) throw new BizException("附件不存在");
        marketingAccess.read(file);
        // 在页面交接给浏览器前提示失效附件，避免把错误响应保存成合同文件。
        storageService.resolveExisting(file.getStorePath());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(Result.ok(new DownloadTicket(downloadTickets.issue(id))));
    }

    public record DownloadTicket(String ticket) {}

    @Operation(summary = "用一次性凭证交由浏览器直接下载附件")
    @GetMapping("/browser-download/{id}")
    public ResponseEntity<Resource> browserDownload(@PathVariable Long id,
            @RequestParam(required = false) String ticket) {
        if (!downloadTickets.consume(id, ticket)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }
        try {
            return downloadResource(id, false);
        } catch (BizException e) {
            // 签发后文件被删除：返回真实 HTTP 错误，浏览器会把它视为下载失败。
            return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore()).build();
        }
    }

    @Operation(summary = "鉴权读取附件(用于图片预览等二进制请求)")
    @GetMapping("/download/{id}")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        return downloadResource(id, true);
    }

    private ResponseEntity<Resource> downloadResource(Long id, boolean authorize) {
        SysFile f = fileMapper.selectById(id);
        if (f == null) {
            throw new BizException("附件不存在");
        }
        if (authorize) marketingAccess.read(f);
        Resource resource = new FileSystemResource(storageService.resolveExisting(f.getStorePath()));
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(f.getContentType());
        } catch (Exception e) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(f.getOriginalName() == null ? "file" : f.getOriginalName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(mediaType)
                .body(resource);
    }

    private static boolean isAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_admin".equals(a.getAuthority()));
    }

    @Operation(summary = "批量关联附件到业务对象(先传后回填:仅回填 bizId 为空的记录)")
    @PostMapping("/attach")
    public Result<Integer> attach(@RequestBody AttachRequest req) {
        if (req == null || req.getBizType() == null || req.getBizType().isBlank()
                || req.getBizId() == null || req.getFileIds() == null || req.getFileIds().isEmpty()) {
            return Result.ok(0);
        }
        if (isWorkOrderEvidence(req.getBizType()))
            throw new BizException("工单现场照片请随对应流程一并提交");
        if (isNoticeDirectEvidence(req.getBizType()))
            throw new BizException(400, "缴费/发票附件请在对应通知单中直接上传");
        marketingAccess.write(req.getBizType());
        int attached = 0;
        for (Long fileId : req.getFileIds()) {
            SysFile f = fileMapper.selectById(fileId);
            if (f == null || !FileAttachRule.canAttach(f)) {
                continue;                    // 不存在或已关联 → 跳过,防越权覆盖
            }
            if (isWorkOrderEvidence(f.getBizType()))
                throw new BizException("工单现场照片不可转为其他业务附件");
            if (isNoticeDirectEvidence(f.getBizType()))
                throw new BizException(400, "缴费/发票附件不能转为其他业务附件");
            marketingAccess.attach(f, req.getBizType());
            attached += fileMapper.update(null, new LambdaUpdateWrapper<SysFile>()
                    .eq(SysFile::getId, f.getId()).isNull(SysFile::getBizId)
                    .set(SysFile::getBizType, req.getBizType()).set(SysFile::getBizId, req.getBizId()));
        }
        return Result.ok(attached);
    }

    /** 关联请求体 */
    public static class AttachRequest {
        private String bizType;
        private Long bizId;
        private List<Long> fileIds;

        public String getBizType() { return bizType; }
        public void setBizType(String bizType) { this.bizType = bizType; }
        public Long getBizId() { return bizId; }
        public void setBizId(Long bizId) { this.bizId = bizId; }
        public List<Long> getFileIds() { return fileIds; }
        public void setFileIds(List<Long> fileIds) { this.fileIds = fileIds; }
    }

    private SysFile save(MultipartFile file, String bizType, Long bizId) {
        if ((bizType == null || bizType.isBlank()) && bizId != null)
            throw new BizException("未指定业务类型的附件不能关联业务对象");
        marketingAccess.write(bizType);
        if (FeeNoticePaymentService.BIZ_TYPE.equals(bizType)) return feeNoticePayments.upload(file, bizId);
        if (FeeNoticePaymentService.INVOICE_BIZ_TYPE.equals(bizType)) return feeNoticePayments.uploadInvoice(file, bizId);
        if (LeaseFeePaymentService.BIZ_TYPE.equals(bizType) && leaseFeePayments != null) return leaseFeePayments.upload(file, bizId);
        if (LeaseFeePaymentService.INVOICE_BIZ_TYPE.equals(bizType) && leaseFeePayments != null) return leaseFeePayments.uploadInvoice(file, bizId);
        String photoMime = null;
        if (isWorkOrderEvidence(bizType)) {
            if (bizId != null) throw new BizException("工单现场照片请随对应流程一并提交");
            photoMime = WorkOrderPhotoService.validateUpload(file);
        }
        FileStorageService.StoredResult r = storageService.store(file);
        SysFile sf = new SysFile();
        sf.setBizType(bizType);
        sf.setBizId(bizId);
        sf.setOriginalName(r.originalName());
        sf.setStorePath(r.storePath());
        sf.setUrl(r.url());
        sf.setFileSize(r.size());
        sf.setContentType(photoMime == null ? r.contentType() : photoMime);
        sf.setExt(r.ext());
        fileMapper.insert(sf);
        return sf;
    }

    private static boolean isWorkOrderEvidence(String bizType) {
        return WorkOrderPhotoService.BIZ_TYPE.equals(bizType)
                || WorkOrderPhotoService.VERIFY_BIZ_TYPE.equals(bizType);
    }

    private static boolean isNoticeDirectEvidence(String bizType) {
        return FeeNoticePaymentService.BIZ_TYPE.equals(bizType)
                || FeeNoticePaymentService.INVOICE_BIZ_TYPE.equals(bizType)
                || LeaseFeePaymentService.BIZ_TYPE.equals(bizType)
                || LeaseFeePaymentService.INVOICE_BIZ_TYPE.equals(bizType);
    }
}
