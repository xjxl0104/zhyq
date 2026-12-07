package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceInbox;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.LeaseContract;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.mapper.EngDingtalkInvoiceInboxMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseContractMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.service.NoticeDocumentAiService.ExtractedFields;
import com.zhyq.park.energy.service.PublicInvoiceUploadTokenService.ParsedToken;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * 零配置「钉钉卡片一键传发票」公开业务服务。
 * - 校验 HMAC 签名令牌，仅暴露当前单张账单的开票摘要；
 * - 接收发票原件（PDF / OFD / 图片），执行轻量防错单校验（不阻塞），自动标准命名挂载并标记「已开票」；
 * - 同步写入钉钉收票箱归档记录，并向钉钉群推送一条简短的「发票已归档」回执。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublicInvoiceUploadService {

    private static final long MAX_FILE_SIZE_BYTES = 30L * 1024L * 1024L;
    private static final Set<String> ALLOWED_EXTS = Set.of(
            "pdf", "ofd", "jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif"
    );
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final PublicInvoiceUploadTokenService tokenService;
    private final FeeNoticeMapper feeNoticeMapper;
    private final LeaseFeeNoticeMapper leaseNoticeMapper;
    private final LeaseContractMapper leaseContractMapper;
    private final FeeNoticePaymentService feeNoticePayments;
    private final LeaseFeePaymentService leaseFeePayments;
    private final SysFileMapper sysFileMapper;
    private final NoticeDocumentAiService aiService;
    private final EngDingtalkInvoiceInboxMapper inboxMapper;

    @Autowired(required = false)
    private DingTalkInvoiceNotifyService dingTalkNotify;

    private record BillSnapshot(
            String mode,
            Long noticeId,
            String noticeNo,
            String period,
            String categoryLabel,
            String tenantName,
            String unitName,
            BigDecimal totalDue,
            BigDecimal receivedAmount,
            Integer paymentStatus,
            Integer invoiceStatus
    ) {}

    public Map<String, Object> getBillSummary(String token) {
        ParsedToken parsed = tokenService.parseAndVerify(token);
        BillSnapshot bill = loadBill(parsed);
        LeaseContract contract = findContractWithInvoiceInfo(bill.tenantName());
        List<Map<String, Object>> existing = loadExistingInvoices(bill.mode(), bill.noticeId());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mode", bill.mode());
        m.put("noticeId", bill.noticeId());
        m.put("noticeNo", safe(bill.noticeNo()));
        m.put("period", safe(bill.period()));
        m.put("category", bill.categoryLabel());
        m.put("tenantName", safe(bill.tenantName()));
        m.put("unitName", safe(bill.unitName()));
        m.put("totalDue", bill.totalDue());
        m.put("receivedAmount", bill.receivedAmount());
        m.put("paymentStatus", bill.paymentStatus());
        m.put("invoiceStatus", bill.invoiceStatus() == null ? 0 : bill.invoiceStatus());
        m.put("expiresAt", LocalDateTime.ofInstant(Instant.ofEpochSecond(parsed.expiresAtEpochSec()), SHANGHAI));
        if (contract != null) {
            m.put("invoiceTitle", safe(contract.getInvoiceTitle()));
            m.put("invoiceTaxNo", safe(contract.getInvoiceTaxNo()));
            m.put("invoiceTaxpayerType", safe(contract.getInvoiceTaxpayerType()));
            m.put("invoiceType", safe(contract.getInvoiceType()));
            m.put("invoiceBankName", safe(contract.getInvoiceBankName()));
            m.put("invoiceBankAccount", safe(contract.getInvoiceBankAccount()));
            m.put("invoiceAddress", safe(contract.getInvoiceAddress()));
            m.put("invoicePhone", safe(contract.getInvoicePhone()));
            m.put("invoiceEmail", safe(contract.getInvoiceEmail()));
        }
        m.put("existingInvoices", existing);
        return m;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> uploadInvoice(String token, MultipartFile file, boolean force, String uploaderName) {
        ParsedToken parsed = tokenService.parseAndVerify(token);
        BillSnapshot bill = loadBill(parsed);

        if (file == null || file.isEmpty()) {
            throw new BizException("请选择要上传的发票文件（支持 PDF / OFD / 图片）");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new BizException("单个发票文件不能超过 30MB");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new BizException("读取上传文件失败，请重试");
        }
        if (bytes.length == 0) {
            throw new BizException("上传的文件内容为空");
        }
        String origName = ensureAllowedInvoiceFile(file.getOriginalFilename(), bytes);
        String contentType = StringUtils.hasText(file.getContentType()) ? file.getContentType() : guessContentType(origName);

        // 轻量防错单校验（提取失败绝不拦截上传）
        ExtractedFields ex = aiService.quickInspectInvoice(bytes, origName);
        if (!force && ex != null) {
            LeaseContract contract = findContractWithInvoiceInfo(bill.tenantName());
            String mismatchWarn = detectObviousMismatch(bill, contract, ex);
            if (StringUtils.hasText(mismatchWarn)) {
                Map<String, Object> warnResp = new LinkedHashMap<>();
                warnResp.put("status", "NEED_CONFIRM");
                warnResp.put("warning", mismatchWarn);
                warnResp.put("extractedBuyer", safe(ex.buyerName()));
                warnResp.put("extractedSeller", safe(ex.sellerName()));
                warnResp.put("extractedAmount", ex.taxInclusiveAmount());
                warnResp.put("extractedInvoiceNo", safe(ex.invoiceNo()));
                return warnResp;
            }
        }

        BigDecimal refAmount = (ex != null && ex.taxInclusiveAmount() != null)
                ? ex.taxInclusiveAmount()
                : (bill.totalDue() != null ? bill.totalDue() : bill.receivedAmount());
        String stdName = aiService.buildStandardInvoiceFileName(
                bill.period(), bill.tenantName(), bill.categoryLabel(), refAmount, origName);
        MultipartFile reusable = aiService.createInMemoryFile(origName, contentType, bytes);

        SysFile saved;
        if (PublicInvoiceUploadTokenService.MODE_LEASE.equals(bill.mode())) {
            saved = leaseFeePayments.uploadInvoice(reusable, bill.noticeId(), stdName);
            leaseFeePayments.updateInvoiceStatus(bill.noticeId(), 1);
        } else {
            saved = feeNoticePayments.uploadInvoice(reusable, bill.noticeId(), stdName);
            feeNoticePayments.updateInvoiceStatus(bill.noticeId(), 1);
        }

        String actor = StringUtils.hasText(uploaderName) ? uploaderName.trim() : "钉钉卡片传票";
        recordInboxAudit(bill, saved, origName, ex, actor);

        if (dingTalkNotify != null) {
            dingTalkNotify.notifyInvoiceUploaded(
                    bill.categoryLabel(), bill.noticeNo(), bill.period(),
                    bill.tenantName(), stdName, refAmount, actor);
        }

        Map<String, Object> ok = new LinkedHashMap<>();
        ok.put("status", "UPLOADED");
        ok.put("fileId", saved != null ? saved.getId() : null);
        ok.put("fileName", saved != null ? saved.getOriginalName() : stdName);
        ok.put("invoiceStatus", 1);
        ok.put("extractedBuyer", ex == null ? "" : safe(ex.buyerName()));
        ok.put("extractedAmount", ex == null ? null : ex.taxInclusiveAmount());
        ok.put("extractedInvoiceNo", ex == null ? "" : safe(ex.invoiceNo()));
        ok.put("existingInvoices", loadExistingInvoices(bill.mode(), bill.noticeId()));
        ok.put("message", "发票已成功归档至「" + safe(bill.period()) + " " + safe(bill.tenantName()) + "（" + bill.categoryLabel() + "）」并自动标记为已开票");
        return ok;
    }

    private void recordInboxAudit(BillSnapshot bill, SysFile saved, String origName, ExtractedFields ex, String actor) {
        try {
            EngDingtalkInvoiceInbox row = new EngDingtalkInvoiceInbox();
            row.setSourceType("DINGTALK_CARD_LINK");
            row.setSenderNick(truncate(actor, 60));
            row.setOriginalFileName(truncate(origName, 240));
            row.setStagedFileId(saved != null ? saved.getId() : null);
            row.setArchivedFileId(saved != null ? saved.getId() : null);
            if (ex != null) {
                row.setExtractedBuyer(truncate(safe(ex.buyerName()), 190));
                row.setExtractedSeller(truncate(safe(ex.sellerName()), 190));
                row.setExtractedAmount(ex.taxInclusiveAmount());
                row.setExtractedInvoiceNo(truncate(safe(ex.invoiceNo()), 95));
                row.setSourceMethod(truncate(safe(ex.sourceMethod()), 60));
            }
            row.setExtractedPeriod(truncate(safe(bill.period()), 30));
            row.setMatchStatus(DingTalkInvoiceInboxService.STATUS_AUTO_ARCHIVED);
            row.setMatchedMode(bill.mode());
            row.setMatchedNoticeId(bill.noticeId());
            row.setMatchedNoticeNo(truncate(safe(bill.noticeNo()), 60));
            row.setMatchedPeriod(truncate(safe(bill.period()), 30));
            row.setMatchedTenantName(truncate(safe(bill.tenantName()), 190));
            row.setMatchedCategory(truncate(safe(bill.categoryLabel()), 60));
            row.setReason("通过钉钉通知卡片一键直传并自动归档");
            inboxMapper.insert(row);
        } catch (Exception e) {
            log.warn("Failed to record public invoice upload audit row: {}", e.getMessage());
        }
    }

    /** 轻量防错单校验：仅当清晰识别出金额或抬头与当前账单存在明显偏差时返回确认提示。 */
    static String detectObviousMismatch(BillSnapshot bill, LeaseContract contract, ExtractedFields ex) {
        List<String> warns = new ArrayList<>();

        if (ex.taxInclusiveAmount() != null) {
            BigDecimal invAmt = ex.taxInclusiveAmount();
            boolean matchesDue = bill.totalDue() != null && bill.totalDue().subtract(invAmt).abs().compareTo(new BigDecimal("1.00")) <= 0;
            boolean matchesRec = bill.receivedAmount() != null && bill.receivedAmount().subtract(invAmt).abs().compareTo(new BigDecimal("1.00")) <= 0;
            if (!matchesDue && !matchesRec && (bill.totalDue() != null || bill.receivedAmount() != null)) {
                BigDecimal expected = bill.receivedAmount() != null && bill.receivedAmount().compareTo(BigDecimal.ZERO) > 0
                        ? bill.receivedAmount() : bill.totalDue();
                warns.add("发票识别金额为 ¥" + fmtMoney(invAmt) + "，与当前账单金额 ¥" + fmtMoney(expected) + " 不一致");
            }
        }

        if (StringUtils.hasText(ex.buyerName())) {
            String buyerNorm = normalizeOrg(ex.buyerName());
            String tenantNorm = normalizeOrg(bill.tenantName());
            String titleNorm = contract != null ? normalizeOrg(contract.getInvoiceTitle()) : "";
            boolean buyerMatchesTenant = hasNameOverlap(buyerNorm, tenantNorm);
            boolean buyerMatchesTitle = StringUtils.hasText(titleNorm) && hasNameOverlap(buyerNorm, titleNorm);
            if (buyerNorm.length() >= 3 && !buyerMatchesTenant && !buyerMatchesTitle) {
                warns.add("发票购买方识别为「" + ex.buyerName().trim() + "」，与本账单租户「" + safe(bill.tenantName()) + "」不一致");
            }
        }

        return warns.isEmpty() ? null : String.join("；", warns) + "。请核对是否选错文件；如确认无误（如分次开票或抬头别名），点击下方确认继续上传。";
    }

    private static boolean hasNameOverlap(String a, String b) {
        if (!StringUtils.hasText(a) || !StringUtils.hasText(b)) return false;
        if (a.contains(b) || b.contains(a)) return true;
        int overlap = 0;
        for (int i = 0; i < a.length(); i++) {
            if (b.indexOf(a.charAt(i)) >= 0) overlap++;
        }
        return overlap >= Math.min(4, Math.min(a.length(), b.length()));
    }

    private static String normalizeOrg(String s) {
        if (!StringUtils.hasText(s)) return "";
        return s.trim()
                .replaceAll("[\\s（）()【】\\[\\]·•\\-_.,，。:：]", "")
                .replace("有限责任公司", "")
                .replace("股份有限公司", "")
                .replace("有限公司", "")
                .toLowerCase(Locale.ROOT);
    }

    private BillSnapshot loadBill(ParsedToken parsed) {
        if (PublicInvoiceUploadTokenService.MODE_LEASE.equals(parsed.mode())) {
            LeaseFeeNotice n = leaseNoticeMapper.selectById(parsed.noticeId());
            if (n == null) {
                throw new BizException(404, "该缴费通知单不存在或已被重新生成，请使用最新通知卡片");
            }
            return new BillSnapshot(
                    PublicInvoiceUploadTokenService.MODE_LEASE,
                    n.getId(),
                    n.getNoticeNo(),
                    n.getPeriod(),
                    DingTalkInvoiceNotifyService.normalizeCategoryLabel(n.getFeeCategory()),
                    n.getTenantName(),
                    n.getUnitName(),
                    n.getTotalDue(),
                    n.getReceivedAmount(),
                    n.getPaymentStatus(),
                    n.getInvoiceStatus()
            );
        }
        FeeNotice n = feeNoticeMapper.selectById(parsed.noticeId());
        if (n == null) {
            throw new BizException(404, "该水电垃圾费通知单不存在或已被重新生成，请使用最新通知卡片");
        }
        return new BillSnapshot(
                PublicInvoiceUploadTokenService.MODE_UTILITY,
                n.getId(),
                n.getNoticeNo(),
                n.getPeriod(),
                "水电及垃圾费",
                n.getTenantName(),
                n.getUnitName(),
                n.getTotalDue(),
                n.getReceivedAmount(),
                n.getPaymentStatus(),
                n.getInvoiceStatus()
        );
    }

    private LeaseContract findContractWithInvoiceInfo(String tenantName) {
        if (!StringUtils.hasText(tenantName)) return null;
        List<LeaseContract> list = leaseContractMapper.selectList(
                new LambdaQueryWrapper<LeaseContract>()
                        .eq(LeaseContract::getTenantName, tenantName.trim())
                        .orderByDesc(LeaseContract::getStatus)
                        .orderByDesc(LeaseContract::getId));
        if (list.isEmpty()) return null;
        return list.stream()
                .filter(c -> StringUtils.hasText(c.getInvoiceTitle()) || StringUtils.hasText(c.getInvoiceTaxNo()))
                .findFirst()
                .orElse(list.get(0));
    }

    private List<Map<String, Object>> loadExistingInvoices(String mode, Long noticeId) {
        String bizType = PublicInvoiceUploadTokenService.MODE_LEASE.equals(mode)
                ? LeaseFeePaymentService.INVOICE_BIZ_TYPE
                : FeeNoticePaymentService.INVOICE_BIZ_TYPE;
        List<SysFile> files = sysFileMapper.selectList(
                new LambdaQueryWrapper<SysFile>()
                        .eq(SysFile::getBizType, bizType)
                        .eq(SysFile::getBizId, noticeId)
                        .orderByDesc(SysFile::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (SysFile f : files) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", f.getId());
            item.put("originalName", safe(f.getOriginalName()));
            item.put("fileSize", f.getFileSize());
            item.put("ext", safe(f.getExt()));
            item.put("createTime", f.getCreateTime());
            out.add(item);
        }
        return out;
    }

    private static String ensureAllowedInvoiceFile(String originalName, byte[] bytes) {
        String name = StringUtils.hasText(originalName) ? originalName.trim() : "";
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        if (ALLOWED_EXTS.contains(ext)) {
            return name;
        }
        String sniffed = sniffExt(bytes);
        if (sniffed != null) {
            return (StringUtils.hasText(name) ? name : "invoice") + "." + sniffed;
        }
        throw new BizException("仅支持上传 PDF、OFD 或常见图片格式的电子发票");
    }

    private static String sniffExt(byte[] b) {
        if (b == null || b.length < 4) return null;
        if (b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') return "pdf";
        if (b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4) return "ofd";
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return "jpg";
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
        return null;
    }

    private static String guessContentType(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".ofd")) return "application/ofd";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    private static String fmtMoney(BigDecimal v) {
        return v == null ? "0.00" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
