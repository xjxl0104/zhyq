package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.FeePeriod;
import com.zhyq.park.energy.entity.LeaseContract;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.entity.LeaseFeePeriod;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.FeePeriodMapper;
import com.zhyq.park.energy.mapper.LeaseContractMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseFeePeriodMapper;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 缴费汇总 AI 自动识别核准服务：
 * - 租户缴费回执（RECEIPT）：严格核对 支付单位名称、接收单位名称、接收单位账号、支付金额 与缴费通知单完全一致，
 *   全部一致且唯一命中时自动上传进对应通知单的「缴费」资料并更新缴费状态为「已缴费」；
 * - 发票（INVOICE）：严格核对 购买方名称、销售方名称（数智云仓/昌记）、发票含税金额（价税合计） 与缴费通知单完全一致，
 *   全部一致且唯一命中时自动上传进对应通知单的「发票」资料并更新开票状态为「已开票」；
 * - 任意项无法识别、存在差异或无法唯一匹配时，绝不写入任何通知单，返回详细核对差异提醒人工核对。
 */
@Service
@RequiredArgsConstructor
public class NoticeDocumentAiService {

    public static final String DOC_RECEIPT = "RECEIPT";
    public static final String DOC_INVOICE = "INVOICE";
    public static final String MODE_UTILITY = "utility";
    public static final String MODE_LEASE = "lease";

    private final FeePeriodMapper feePeriodMapper;
    private final FeeNoticeMapper feeNoticeMapper;
    private final LeaseFeePeriodMapper leasePeriodMapper;
    private final LeaseFeeNoticeMapper leaseNoticeMapper;
    private final FeeNoticePaymentService feeNoticePayments;
    private final LeaseFeePaymentService leaseFeePayments;
    private final ObjectMapper objectMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LeaseContractMapper leaseContractMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LeaseFeeService leaseFeeService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SysFileMapper sysFileMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private FileStorageService fileStorageService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RapidOcrEngine rapidOcr;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DingTalkInvoiceNotifyService dingTalkNotify;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PaymentSummaryAndCarryoverService carryoverService;

    @Value("${zhyq.ai.vision-api-url:${ZHYQ_AI_VISION_URL:}}")
    private String visionApiUrl;
    @Value("${zhyq.ai.vision-api-key:${ZHYQ_AI_VISION_KEY:}}")
    private String visionApiKey;
    @Value("${zhyq.ai.vision-model:${ZHYQ_AI_VISION_MODEL:qwen-vl-max}}")
    private String visionModel;

    /** 复用系统已配置的 DeepSeek 模型（ZHYQ_QUOTE_AI_*），用于将 OCR/PDF 原始文本精准结构化提取 */
    @Value("${zhyq.ai.text-api-url:${ZHYQ_QUOTE_AI_URL:}}")
    private String deepseekApiUrl;
    @Value("${zhyq.ai.text-api-key:${ZHYQ_QUOTE_AI_KEY:}}")
    private String deepseekApiKey;
    @Value("${zhyq.ai.text-model:${ZHYQ_QUOTE_AI_MODEL:deepseek-flash}}")
    private String deepseekModel;

    public record ExtractedFields(
            String payerName,
            String payeeName,
            String payeeAccount,
            BigDecimal amount,
            String buyerName,
            String sellerName,
            BigDecimal taxInclusiveAmount,
            String invoiceNo,
            String billingPeriod, // 摘要/备注/品名中明确注明的账期(YYYY-MM)，可为空
            String docDate,       // 记账日期/交易日期/开票日期(YYYY-MM-DD)，可为空
            String sourceMethod,
            String diagnostic     // OCR/解析诊断信息(仅异常或空文本时填充)
    ) {}

    public record CheckItem(String label, boolean passed, String expected, String actual) {}

    public record VerifyResult(
            String status, // AUTO_APPROVED | MANUAL_BOUND | MANUAL_REVIEW
            String fileName,
            String docType,
            Long matchedNoticeId,
            String matchedNoticeNo,
            String matchedTenantName,
            String matchedCategory,
            Long fileId,
            String reason,
            ExtractedFields extracted,
            List<CheckItem> checks
    ) {}

    public record CrossPeriodCandidateView(
            String mode,           // lease | utility
            Long noticeId,
            String noticeNo,
            String period,
            String tenantName,
            String unitName,
            String category,
            BigDecimal totalDue,
            BigDecimal receivedAmount,
            Integer invoiceStatus,
            String summary
    ) {}

    public record CrossPeriodInvoiceResult(
            String status,         // AUTO_ARCHIVED | AMBIGUOUS | PENDING_REVIEW
            String fileName,
            String mode,
            Long matchedNoticeId,
            String matchedNoticeNo,
            String matchedPeriod,
            String matchedTenantName,
            String matchedCategory,
            Long archivedFileId,
            String effectivePeriodHint,
            String reason,
            ExtractedFields extracted,
            List<CrossPeriodCandidateView> candidates
    ) {}

    private record GlobalNoticeCandidate(
            String mode,
            NoticeCandidate candidate,
            String unitName,
            Integer invoiceStatus
    ) {}

    record NoticeCandidate(
            Long id,
            String noticeNo,
            String tenantName,
            String category,
            String period,
            String expectedPayeeName,
            String expectedPaymentAccount,
            Set<String> expectedAccountsDigits,
            BigDecimal totalDue,
            BigDecimal receivedAmount
    ) {
        NoticeCandidate(Long id, String noticeNo, String tenantName, String category, String period,
                        String expectedPayeeName, String expectedPaymentAccount,
                        Set<String> expectedAccountsDigits, BigDecimal totalDue) {
            this(id, noticeNo, tenantName, category, period, expectedPayeeName,
                    expectedPaymentAccount, expectedAccountsDigits, totalDue, null);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public VerifyResult verifyAndUpload(MultipartFile file, String mode, String docType, Long periodId) {
        return verifyAndUpload(file, mode, docType, periodId, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public VerifyResult verifyAndUpload(MultipartFile file, String mode, String docType, Long periodId, String ocrText) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请上传有效的文件");
        }
        String normMode = MODE_LEASE.equalsIgnoreCase(mode) ? MODE_LEASE : MODE_UTILITY;
        String normDoc = DOC_INVOICE.equalsIgnoreCase(docType) ? DOC_INVOICE : DOC_RECEIPT;
        String fileName = file.getOriginalFilename() == null ? "未命名文件" : file.getOriginalFilename();

        List<NoticeCandidate> candidates = loadCandidates(normMode, periodId);
        if (candidates.isEmpty()) {
            return manualReview(fileName, normDoc, null, "当前账期尚未生成缴费通知单，请先生成通知单后再上传核准", List.of());
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new BizException("读取上传文件失败");
        }
        MultipartFile reusableFile = new InMemoryMultipartFile(
                file.getName(), fileName, file.getContentType(), bytes);

        ExtractionBundle bundle = extractFieldsWithRaw(bytes, fileName, normDoc, ocrText);
        if (DOC_RECEIPT.equals(normDoc)) {
            ExtractedFields initialFields = recoverReceiptFromCandidates(bundle.rawText(), candidates, bundle.fields());
            VerifyResult first = matchAndApplyReceipt(reusableFile, fileName, normMode, candidates, initialFields);
            if ("MANUAL_REVIEW".equals(first.status()) && shouldRetryWithDeepSeek(bundle)) {
                ExtractedFields ds = callDeepSeekExtract(bundle.rawText(), DOC_RECEIPT);
                if (ds != null) {
                    ExtractedFields refined = recoverReceiptFromCandidates(
                            bundle.rawText(), candidates, mergeExtracted(initialFields, ds));
                    VerifyResult second = matchAndApplyReceipt(reusableFile, fileName, normMode, candidates, refined);
                    if (!"MANUAL_REVIEW".equals(second.status()) || countPassed(second) > countPassed(first)) {
                        return second;
                    }
                }
            }
            return first;
        }
        ExtractedFields initialInv = recoverInvoiceFromCandidates(bundle.rawText(), candidates, bundle.fields());
        VerifyResult first = matchAndApplyInvoice(reusableFile, fileName, normMode, candidates, initialInv);
        if ("MANUAL_REVIEW".equals(first.status()) && shouldRetryWithDeepSeek(bundle)) {
            ExtractedFields ds = callDeepSeekExtract(bundle.rawText(), DOC_INVOICE);
            if (ds != null) {
                ExtractedFields refined = recoverInvoiceFromCandidates(
                        bundle.rawText(), candidates, mergeExtracted(initialInv, ds));
                VerifyResult second = matchAndApplyInvoice(reusableFile, fileName, normMode, candidates, refined);
                if (!"MANUAL_REVIEW".equals(second.status()) || countPassed(second) > countPassed(first)) {
                    return second;
                }
            }
        }
        return first;
    }

    private record ExtractionBundle(ExtractedFields fields, String rawText) {}

    private boolean shouldRetryWithDeepSeek(ExtractionBundle bundle) {
        if (bundle == null || !StringUtils.hasText(bundle.rawText()) || bundle.rawText().trim().length() < 10) {
            return false;
        }
        if (bundle.fields() != null && "OCR+DEEPSEEK".equals(bundle.fields().sourceMethod())) {
            return false;
        }
        return StringUtils.hasText(deepseekApiUrl) && StringUtils.hasText(deepseekApiKey);
    }

    private static int countPassed(VerifyResult r) {
        if (r == null || r.checks() == null) return 0;
        return (int) r.checks().stream().filter(CheckItem::passed).count();
    }

    /** 人工核对后手动绑定回执/发票至指定通知单并自动更新缴费/开票状态 */
    @Transactional(rollbackFor = Exception.class)
    public VerifyResult manualBind(MultipartFile file, String mode, String docType, Long noticeId) {
        return manualBind(file, mode, docType, noticeId, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public VerifyResult manualBind(MultipartFile file, String mode, String docType, Long noticeId, BigDecimal receivedAmount) {
        if (file == null || file.isEmpty()) throw new BizException("请上传有效的文件");
        if (noticeId == null || noticeId <= 0) throw new BizException("请选择要绑定的缴费通知单");
        String normMode = MODE_LEASE.equalsIgnoreCase(mode) ? MODE_LEASE : MODE_UTILITY;
        String normDoc = DOC_INVOICE.equalsIgnoreCase(docType) ? DOC_INVOICE : DOC_RECEIPT;
        String fileName = file.getOriginalFilename() == null ? "未命名文件" : file.getOriginalFilename();

        String noticeNo;
        String tenantName;
        String unitName;
        String category;
        String periodText;
        BigDecimal fallbackAmount;
        BigDecimal existingReceived;
        if (MODE_LEASE.equals(normMode)) {
            LeaseFeeNotice n = leaseNoticeMapper.selectById(noticeId);
            if (n == null) throw new BizException(404, "目标租金/物业费通知单不存在，请刷新后重试");
            noticeNo = n.getNoticeNo();
            tenantName = n.getTenantName();
            unitName = n.getUnitName();
            category = "RENT".equalsIgnoreCase(n.getFeeCategory()) ? "租金" : "物业管理费";
            periodText = n.getPeriod();
            fallbackAmount = scale2(n.getTotalDue());
            existingReceived = n.getReceivedAmount() == null ? BigDecimal.ZERO : scale2(n.getReceivedAmount());
        } else {
            FeeNotice n = feeNoticeMapper.selectById(noticeId);
            if (n == null) throw new BizException(404, "目标水电/垃圾费通知单不存在，请刷新后重试");
            noticeNo = n.getNoticeNo();
            tenantName = n.getTenantName();
            unitName = n.getUnitName();
            category = "水电/垃圾费";
            periodText = n.getPeriod();
            fallbackAmount = scale2(n.getTotalDue());
            existingReceived = n.getReceivedAmount() == null ? BigDecimal.ZERO : scale2(n.getReceivedAmount());
        }

        SysFile saved;
        if (DOC_RECEIPT.equals(normDoc)) {
            BigDecimal rec = (receivedAmount != null && receivedAmount.signum() >= 0) ? scale2(receivedAmount) : null;
            BigDecimal remainingNeed = fallbackAmount.subtract(existingReceived).max(BigDecimal.ZERO);
            // 超额回执自动走跨月顺延 & 预收结余池引擎：本月满额标记「已缴费」，超出部分自动顺延下月或入预收结余池
            if (carryoverService != null && rec != null
                    && rec.compareTo(remainingNeed.add(new BigDecimal("0.005"))) > 0) {
                Map<String, Object> co = carryoverService.executeCarryover(normMode, noticeId, rec, file, null);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> applied = (List<Map<String, Object>>) co.getOrDefault("applied", List.of());
                Map<String, Object> firstStep = applied.isEmpty() ? null : applied.get(0);
                Long firstFileId = firstStep != null && firstStep.get("fileId") instanceof Number num ? num.longValue() : null;
                String firstFileName = firstStep != null && firstStep.get("fileName") != null
                        ? String.valueOf(firstStep.get("fileName")) : fileName;
                String coSummary = String.valueOf(co.getOrDefault("summaryText", ""));
                return new VerifyResult(
                        "MANUAL_BOUND", firstFileName, DOC_RECEIPT,
                        noticeId, noticeNo, tenantName, category,
                        firstFileId,
                        "检测到超额回执（¥" + rec + "），已自动核销并顺延：" + coSummary,
                        null, List.of()
                );
            }
            String stdName = buildStandardFileName(periodText, tenantName, category, "回执", rec != null ? rec : fallbackAmount, fileName);
            saved = MODE_LEASE.equals(normMode)
                    ? leaseFeePayments.upload(file, noticeId, stdName, false)
                    : feeNoticePayments.upload(file, noticeId, stdName, false);
            BigDecimal cumulative = rec;
            Integer newStatus = FeeNoticePaymentService.STATUS_PAID;
            if (MODE_LEASE.equals(normMode)) {
                if (rec != null) {
                    LeaseFeeNotice upd = leaseFeePayments.addReceivedAmount(noticeId, rec);
                    if (upd != null) {
                        cumulative = upd.getReceivedAmount();
                        newStatus = upd.getPaymentStatus();
                    }
                } else {
                    LeaseFeeNotice upd = leaseFeePayments.updateStatus(noticeId, FeeNoticePaymentService.STATUS_PAID);
                    if (upd != null) newStatus = upd.getPaymentStatus();
                }
            } else {
                if (rec != null) {
                    FeeNotice upd = feeNoticePayments.addReceivedAmount(noticeId, rec);
                    if (upd != null) {
                        cumulative = upd.getReceivedAmount();
                        newStatus = upd.getPaymentStatus();
                    }
                } else {
                    FeeNotice upd = feeNoticePayments.updateStatus(noticeId, FeeNoticePaymentService.STATUS_PAID);
                    if (upd != null) newStatus = upd.getPaymentStatus();
                }
            }
            boolean dtSent = dingTalkNotify != null && dingTalkNotify.notifyAfterReceipt(
                    category, noticeNo, periodText, tenantName, unitName, fallbackAmount,
                    cumulative != null ? cumulative : fallbackAmount,
                    normMode, noticeId);
            String dtSuffix = dtSent ? "，已自动推送钉钉开票通知" : "";
            String statusLabel = Integer.valueOf(FeeNoticePaymentService.STATUS_PARTIAL).equals(newStatus) ? "部分缴费" : "已缴费";
            String amtText = rec != null
                    ? (cumulative != null && cumulative.compareTo(rec) > 0
                        ? "，本次实收 ¥" + rec + "（累计实收 ¥" + cumulative + "），缴费状态已更新为「" + statusLabel + "」"
                        : "，记录实收 ¥" + rec + "，缴费状态已更新为「" + statusLabel + "」")
                    : "，缴费状态已更新为「" + statusLabel + "」";
            return new VerifyResult(
                    "MANUAL_BOUND", stdName, DOC_RECEIPT,
                    noticeId, noticeNo, tenantName, category,
                    saved != null ? saved.getId() : null,
                    "已人工核对并手动绑定回执（已自动命名）" + amtText + dtSuffix,
                    null, List.of()
            );
        } else {
            String stdName = buildStandardFileName(periodText, tenantName, category, "发票", fallbackAmount, fileName);
            saved = MODE_LEASE.equals(normMode)
                    ? leaseFeePayments.uploadInvoice(file, noticeId, stdName)
                    : feeNoticePayments.uploadInvoice(file, noticeId, stdName);
            if (MODE_LEASE.equals(normMode)) {
                leaseFeePayments.updateInvoiceStatus(noticeId, 1);
            } else {
                feeNoticePayments.updateInvoiceStatus(noticeId, 1);
            }
            return new VerifyResult(
                    "MANUAL_BOUND", stdName, DOC_INVOICE,
                    noticeId, noticeNo, tenantName, category,
                    saved != null ? saved.getId() : null,
                    "已人工核对并手动绑定发票（已自动命名），开票状态已更新为「已开票」",
                    null, List.of()
            );
        }
    }

    /** 保证金回执/收据一键拖拽上传 + OCR + DeepSeek 自动识别核准（RENT=租金保证金 / PROPERTY=物业保证金） */
    @Transactional(rollbackFor = Exception.class)
    public VerifyResult verifyAndUploadDeposit(MultipartFile file, String category, String ocrText) {
        if (file == null || file.isEmpty()) throw new BizException("请上传有效的文件");
        if (leaseContractMapper == null || leaseFeeService == null || sysFileMapper == null || fileStorageService == null) {
            throw new BizException("保证金识别服务未就绪");
        }
        boolean isRent = !"PROPERTY".equalsIgnoreCase(category);
        String catLabel = isRent ? "租金保证金" : "物业保证金";
        String fileName = file.getOriginalFilename() == null ? "未命名文件" : file.getOriginalFilename();

        LeaseFeeService.DepositNoticeConfig cfg = leaseFeeService.getDepositConfig();
        String expectedPayee = isRent ? cfg.rentPayeeName() : cfg.propertyPayeeName();
        String expectedAcc = isRent ? cfg.rentPaymentAccount() : cfg.propertyPaymentAccount();
        Set<String> expectedAccDigits = extractAccountNumbers(expectedAcc);

        // 按租户合并有效合同（与保证金汇总通知单口径一致）
        List<LeaseContract> contracts = leaseContractMapper.selectList(new LambdaQueryWrapper<LeaseContract>()
                .eq(LeaseContract::getStatus, 1)
                .orderByAsc(LeaseContract::getSeqNo).orderByAsc(LeaseContract::getId));
        Map<String, List<LeaseContract>> byTenant = new LinkedHashMap<>();
        for (LeaseContract c : contracts) {
            if (!StringUtils.hasText(c.getTenantName())) continue;
            byTenant.computeIfAbsent(c.getTenantName().trim(), k -> new ArrayList<>()).add(c);
        }
        List<NoticeCandidate> candidates = new ArrayList<>();
        Map<Long, List<LeaseContract>> groupByPrimaryId = new LinkedHashMap<>();
        int seq = 0;
        for (Map.Entry<String, List<LeaseContract>> e : byTenant.entrySet()) {
            BigDecimal sumDue = BigDecimal.ZERO;
            for (LeaseContract c : e.getValue()) {
                BigDecimal d = isRent ? c.getRentDeposit() : c.getPropertyDeposit();
                if (d != null && d.signum() > 0) sumDue = sumDue.add(d);
            }
            if (sumDue.signum() <= 0) continue;
            seq++;
            LeaseContract primary = e.getValue().get(0);
            String noticeNo = (StringUtils.hasText(cfg.noticePrefix()) ? cfg.noticePrefix() : "DIPARK")
                    + "-" + (isRent ? "ZJBZJ" : "WYBZJ") + "-" + String.format("%02d", seq);
            candidates.add(new NoticeCandidate(
                    primary.getId(), noticeNo, e.getKey(), catLabel, "保证金",
                    expectedPayee, expectedAcc, expectedAccDigits, scale2(sumDue), null
            ));
            groupByPrimaryId.put(primary.getId(), e.getValue());
        }
        if (candidates.isEmpty()) {
            return manualReview(fileName, DOC_RECEIPT, null, "当前暂无待收" + catLabel + "记录", List.of());
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception ex) {
            throw new BizException("读取上传文件失败");
        }
        MultipartFile reusable = new InMemoryMultipartFile(file.getName(), fileName, file.getContentType(), bytes);
        ExtractionBundle bundle = extractFieldsWithRaw(bytes, fileName, DOC_RECEIPT, ocrText);
        ExtractedFields initial = recoverReceiptFromCandidates(bundle.rawText(), candidates, bundle.fields());
        VerifyResult first = matchAndApplyDeposit(reusable, fileName, isRent, catLabel, candidates, groupByPrimaryId, initial);
        if ("MANUAL_REVIEW".equals(first.status()) && shouldRetryWithDeepSeek(bundle)) {
            ExtractedFields ds = callDeepSeekExtract(bundle.rawText(), DOC_RECEIPT);
            if (ds != null) {
                ExtractedFields refined = recoverReceiptFromCandidates(
                        bundle.rawText(), candidates, mergeExtracted(initial, ds));
                VerifyResult second = matchAndApplyDeposit(reusable, fileName, isRent, catLabel, candidates, groupByPrimaryId, refined);
                if (!"MANUAL_REVIEW".equals(second.status()) || countPassed(second) > countPassed(first)) {
                    return second;
                }
            }
        }
        return first;
    }

    private VerifyResult matchAndApplyDeposit(MultipartFile file, String fileName, boolean isRent, String catLabel,
                                              List<NoticeCandidate> candidates,
                                              Map<Long, List<LeaseContract>> groupByPrimaryId,
                                              ExtractedFields ex) {
        if (ex == null || (!StringUtils.hasText(ex.payerName()) && !StringUtils.hasText(ex.payeeName())
                && !StringUtils.hasText(ex.payeeAccount()) && ex.amount() == null)) {
            String diag = (ex != null && StringUtils.hasText(ex.diagnostic())) ? "（诊断：" + ex.diagnostic() + "）" : "";
            return manualReview(fileName, DOC_RECEIPT, ex,
                    "无法从该文件提取清晰保证金收据文字，请在下方手动绑定对应租户" + diag, List.of());
        }
        List<NoticeCandidate> fullMatches = new ArrayList<>();
        NoticeCandidate best = null;
        List<CheckItem> bestChecks = List.of();
        int bestScore = -1;
        for (NoticeCandidate c : candidates) {
            List<CheckItem> checks = evaluateReceipt(c, ex);
            int passed = (int) checks.stream().filter(CheckItem::passed).count();
            if (passed == checks.size()) fullMatches.add(c);
            int score = passed + (nameMatches(c.tenantName(), ex.payerName()) ? 2 : 0);
            if (score > bestScore) { bestScore = score; best = c; bestChecks = checks; }
        }
        if (fullMatches.size() == 1) {
            NoticeCandidate hit = fullMatches.get(0);
            BigDecimal recAmt = scale2(ex.amount());
            String stdName = buildStandardFileName("保证金", hit.tenantName(), catLabel, "回执", recAmt, fileName);
            SysFile saved = saveDepositReceiptFile(file, isRent, hit.id(), stdName);
            applyDepositPaymentToGroup(groupByPrimaryId.getOrDefault(hit.id(), List.of()), isRent, recAmt);
            return new VerifyResult(
                    "AUTO_APPROVED", stdName, DOC_RECEIPT,
                    hit.id(), hit.noticeNo(), hit.tenantName(), catLabel,
                    saved != null ? saved.getId() : null,
                    "AI 核对全部一致，已自动归档" + catLabel + "回执（已自动命名）、记录实缴 ¥" + recAmt + " 并标记为「已缴纳」",
                    ex, evaluateReceipt(hit, ex)
            );
        }
        if (fullMatches.size() > 1) {
            return manualReview(fileName, DOC_RECEIPT, ex,
                    "命中多份相同金额的保证金通知单，请人工核对后手动绑定", evaluateReceipt(fullMatches.get(0), ex));
        }
        return manualReview(fileName, DOC_RECEIPT, ex,
                buildMismatchSummary(best, bestChecks, catLabel + "回执与台账不完全一致，请人工核对"), bestChecks);
    }

    /** 人工核对后手动绑定保证金回执至指定合同，同步更新该租户对应保证金已缴金额与状态 */
    @Transactional(rollbackFor = Exception.class)
    public VerifyResult manualBindDeposit(MultipartFile file, String category, Long contractId, BigDecimal receivedAmount) {
        if (file == null || file.isEmpty()) throw new BizException("请上传有效的文件");
        if (contractId == null || contractId <= 0) throw new BizException("请选择要绑定的租户合同");
        boolean isRent = !"PROPERTY".equalsIgnoreCase(category);
        String catLabel = isRent ? "租金保证金" : "物业保证金";
        LeaseContract target = leaseContractMapper.selectById(contractId);
        if (target == null) throw new BizException(404, "目标合同不存在");

        List<LeaseContract> group = leaseContractMapper.selectList(new LambdaQueryWrapper<LeaseContract>()
                .eq(LeaseContract::getStatus, 1)
                .eq(LeaseContract::getTenantName, target.getTenantName())
                .orderByAsc(LeaseContract::getSeqNo).orderByAsc(LeaseContract::getId));
        if (group.isEmpty()) group = List.of(target);
        BigDecimal totalDue = group.stream()
                .map(c -> isRent ? c.getRentDeposit() : c.getPropertyDeposit())
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal rec = (receivedAmount != null && receivedAmount.signum() >= 0) ? scale2(receivedAmount) : scale2(totalDue);
        String fileName = file.getOriginalFilename() == null ? "未命名文件" : file.getOriginalFilename();
        String stdName = buildStandardFileName("保证金", target.getTenantName(), catLabel, "回执", rec, fileName);
        SysFile saved = saveDepositReceiptFile(file, isRent, group.get(0).getId(), stdName);
        applyDepositPaymentToGroup(group, isRent, rec);
        return new VerifyResult(
                "MANUAL_BOUND", stdName, DOC_RECEIPT,
                group.get(0).getId(), target.getAgreementNo() != null ? target.getAgreementNo() : ("HT-" + target.getId()),
                target.getTenantName(), catLabel,
                saved != null ? saved.getId() : null,
                "已人工核对并手动绑定" + catLabel + "回执（已自动命名），已更新实缴 ¥" + rec,
                null, List.of()
        );
    }

    private SysFile saveDepositReceiptFile(MultipartFile file, boolean isRent, Long contractId, String displayName) {
        FileStorageService.StoredResult stored = fileStorageService.store(file);
        SysFile sf = new SysFile();
        sf.setBizType(isRent ? "lease_deposit_rent_receipt" : "lease_deposit_property_receipt");
        sf.setBizId(contractId);
        sf.setOriginalName((displayName != null && !displayName.isBlank()) ? displayName : stored.originalName());
        sf.setStorePath(stored.storePath());
        sf.setUrl(stored.url());
        sf.setFileSize(stored.size());
        sf.setContentType(stored.contentType());
        sf.setExt(stored.ext());
        sysFileMapper.insert(sf);
        return sf;
    }

    private void applyDepositPaymentToGroup(List<LeaseContract> group, boolean isRent, BigDecimal totalReceived) {
        if (group == null || group.isEmpty()) return;
        BigDecimal remain = totalReceived == null ? BigDecimal.ZERO : totalReceived;
        java.time.LocalDate today = java.time.LocalDate.now();
        for (int i = 0; i < group.size(); i++) {
            LeaseContract c = group.get(i);
            BigDecimal due = isRent ? c.getRentDeposit() : c.getPropertyDeposit();
            if (due == null || due.signum() <= 0) continue;
            BigDecimal alloc = (i == group.size() - 1) ? remain : remain.min(due);
            if (alloc.signum() < 0) alloc = BigDecimal.ZERO;
            remain = remain.subtract(alloc);
            int st = alloc.compareTo(due) >= 0 ? 2 : (alloc.signum() > 0 ? 1 : 0);
            LeaseFeeService.DepositUpdate upd = isRent
                    ? new LeaseFeeService.DepositUpdate(null, null, null, st, alloc, today, c.getPropertyDepositStatus(), c.getPropertyDepositPaid(), c.getPropertyDepositPaidDate(), c.getDepositRemark())
                    : new LeaseFeeService.DepositUpdate(null, null, null, c.getRentDepositStatus(), c.getRentDepositPaid(), c.getRentDepositPaidDate(), st, alloc, today, c.getDepositRemark());
            leaseFeeService.updateDeposit(c.getId(), upd);
        }
    }

    /** 统一生成规范归档文件名，例如：2026年11月_广东分享智联供应链管理有限公司_租金回执_56400.00元.jpg */
    static String buildStandardFileName(String period, String tenantName, String categoryLabel,
                                        String docLabel, BigDecimal amount, String originalName) {
        String ext = FileStorageService.extOf(originalName);
        String suffix = StringUtils.hasText(ext) ? ("." + ext) : "";
        String pLabel = formatPeriodLabel(period);
        String tenant = sanitizeFilePart(StringUtils.hasText(tenantName) ? tenantName : "未命名单位");
        String cat = sanitizeFilePart(StringUtils.hasText(categoryLabel) ? categoryLabel : "缴费");
        String kind = sanitizeFilePart(StringUtils.hasText(docLabel) ? docLabel : "回执");
        String amtPart = amount != null ? ("_" + scale2(amount).toPlainString() + "元") : "";
        String prefix = StringUtils.hasText(pLabel) ? (pLabel + "_") : "";
        String base = prefix + tenant + "_" + cat + kind + amtPart;
        if (base.length() > 140) base = base.substring(0, 140);
        return base + suffix;
    }

    private static String formatPeriodLabel(String period) {
        if (!StringUtils.hasText(period)) return "";
        String s = period.trim();
        if (s.matches("\\d{4}-\\d{2}")) {
            return s.substring(0, 4) + "年" + Integer.parseInt(s.substring(5, 7)) + "月";
        }
        return sanitizeFilePart(s);
    }

    private static String sanitizeFilePart(String s) {
        if (!StringUtils.hasText(s)) return "";
        return s.trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "");
    }

    private List<NoticeCandidate> loadCandidates(String mode, Long periodId) {
        List<NoticeCandidate> out = new ArrayList<>();
        if (MODE_LEASE.equals(mode)) {
            LeaseFeePeriod p = leasePeriodMapper.selectById(periodId);
            if (p == null) throw new BizException(404, "租金/物业费账期不存在");
            List<LeaseFeeNotice> notices = leaseNoticeMapper.selectList(new LambdaQueryWrapper<LeaseFeeNotice>()
                    .eq(LeaseFeeNotice::getLeasePeriodId, periodId)
                    .orderByAsc(LeaseFeeNotice::getSort).orderByAsc(LeaseFeeNotice::getId));
            for (LeaseFeeNotice n : notices) {
                boolean isRent = "RENT".equalsIgnoreCase(n.getFeeCategory());
                String payee = firstNonBlank(n.getPayeeName(), isRent ? p.getRentPayeeName() : p.getPropertyPayeeName());
                String acc = firstNonBlank(n.getPaymentAccount(), isRent ? p.getRentPaymentAccount() : p.getPropertyPaymentAccount());
                out.add(new NoticeCandidate(
                        n.getId(), n.getNoticeNo(), n.getTenantName(),
                        isRent ? "租金" : "物业管理费",
                        p.getPeriod(),
                        payee, acc, extractAccountNumbers(acc), scale2(n.getTotalDue()),
                        scale2(n.getReceivedAmount())
                ));
            }
        } else {
            FeePeriod p = feePeriodMapper.selectById(periodId);
            if (p == null) throw new BizException(404, "水电/垃圾费账期不存在");
            List<FeeNotice> notices = feeNoticeMapper.selectList(new LambdaQueryWrapper<FeeNotice>()
                    .eq(FeeNotice::getFeePeriodId, periodId)
                    .orderByAsc(FeeNotice::getSort).orderByAsc(FeeNotice::getId));
            for (FeeNotice n : notices) {
                String ovAcc = readOverrideField(n.getHeaderOverrideJson(), "paymentAccount");
                String acc = firstNonBlank(ovAcc, p.getPaymentAccount());
                String payee = extractPayeeNameFromAccountText(acc);
                out.add(new NoticeCandidate(
                        n.getId(), n.getNoticeNo(), n.getTenantName(),
                        "水电/垃圾费",
                        p.getPeriod(),
                        payee, acc, extractAccountNumbers(acc), scale2(n.getTotalDue()),
                        scale2(n.getReceivedAmount())
                ));
            }
        }
        return out;
    }

    private VerifyResult matchAndApplyReceipt(MultipartFile file, String fileName, String mode,
                                              List<NoticeCandidate> candidates, ExtractedFields ex) {
        if (ex == null || (!StringUtils.hasText(ex.payerName()) && !StringUtils.hasText(ex.payeeName())
                && !StringUtils.hasText(ex.payeeAccount()) && ex.amount() == null)) {
            String diag = (ex != null && StringUtils.hasText(ex.diagnostic())) ? "（诊断：" + ex.diagnostic() + "）" : "";
            return manualReview(fileName, DOC_RECEIPT, ex,
                    "无法从该文件提取清晰回执文字，请在下方手动绑定对应通知单" + diag, List.of());
        }

        List<NoticeCandidate> fullMatches = new ArrayList<>();
        NoticeCandidate bestByTenant = null;
        List<CheckItem> bestChecks = List.of();
        int bestScore = -1;

        for (NoticeCandidate c : candidates) {
            List<CheckItem> checks = evaluateReceipt(c, ex);
            int passed = (int) checks.stream().filter(CheckItem::passed).count();
            boolean allPassed = passed == checks.size();
            if (allPassed) {
                fullMatches.add(c);
            }
            boolean tenantHit = nameMatches(c.tenantName(), ex.payerName());
            int score = passed + (tenantHit ? 2 : 0);
            if (score > bestScore) {
                bestScore = score;
                bestByTenant = c;
                bestChecks = checks;
            }
        }

        if (fullMatches.size() == 1) {
            NoticeCandidate hit = fullMatches.get(0);
            BigDecimal recAmt = scale2(ex.amount());
            BigDecimal currentRec = BigDecimal.ZERO;
            Integer currentPaySt = FeeNoticePaymentService.STATUS_UNPAID;
            if (MODE_LEASE.equals(mode)) {
                LeaseFeeNotice cur = leaseNoticeMapper.selectById(hit.id());
                if (cur != null) {
                    if (cur.getReceivedAmount() != null) currentRec = scale2(cur.getReceivedAmount());
                    if (cur.getPaymentStatus() != null) currentPaySt = cur.getPaymentStatus();
                }
            } else {
                FeeNotice cur = feeNoticeMapper.selectById(hit.id());
                if (cur != null) {
                    if (cur.getReceivedAmount() != null) currentRec = scale2(cur.getReceivedAmount());
                    if (cur.getPaymentStatus() != null) currentPaySt = cur.getPaymentStatus();
                }
            }
            BigDecimal dueAmt = scale2(hit.totalDue());
            BigDecimal remainingNeed = dueAmt.subtract(currentRec).max(BigDecimal.ZERO);
            // 防止对已全额缴清的通知单重复上传同一笔回执时误触发顺延/结余池
            boolean alreadyPaidFull = (dueAmt.signum() > 0 && remainingNeed.compareTo(new BigDecimal("0.01")) < 0)
                    || (dueAmt.signum() == 0 && Integer.valueOf(FeeNoticePaymentService.STATUS_PAID).equals(currentPaySt));
            if (alreadyPaidFull) {
                return manualReview(fileName, DOC_RECEIPT, ex,
                        "该通知单（" + hit.noticeNo() + " · " + hit.tenantName() + "）已处于「已缴费」状态（已收 ¥"
                                + currentRec + "），疑似重复上传回执，已拦截未写入。如确属新增预收款或跨月顺延，请在下方手动绑定。",
                        evaluateReceipt(hit, ex));
            }
            if (carryoverService != null && recAmt != null
                    && recAmt.compareTo(remainingNeed.add(new BigDecimal("0.005"))) > 0) {
                Map<String, Object> co = carryoverService.executeCarryover(mode, hit.id(), recAmt, file, null);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> applied = (List<Map<String, Object>>) co.getOrDefault("applied", List.of());
                Map<String, Object> firstStep = applied.isEmpty() ? null : applied.get(0);
                Long firstFileId = firstStep != null && firstStep.get("fileId") instanceof Number num ? num.longValue() : null;
                String firstFileName = firstStep != null && firstStep.get("fileName") != null
                        ? String.valueOf(firstStep.get("fileName")) : fileName;
                String coSummary = String.valueOf(co.getOrDefault("summaryText", ""));
                return new VerifyResult(
                        "AUTO_APPROVED", firstFileName, DOC_RECEIPT,
                        hit.id(), hit.noticeNo(), hit.tenantName(), hit.category(),
                        firstFileId,
                        "AI 核对通过并触发超额自动顺延：" + coSummary,
                        ex, evaluateReceipt(hit, ex)
                );
            }
            String stdName = buildStandardFileName(hit.period(), hit.tenantName(), hit.category(), "回执", recAmt, fileName);
            SysFile saved = MODE_LEASE.equals(mode)
                    ? leaseFeePayments.upload(file, hit.id(), stdName, false)
                    : feeNoticePayments.upload(file, hit.id(), stdName, false);
            String unitName = "";
            BigDecimal cumulative = recAmt;
            Integer newStatus = FeeNoticePaymentService.STATUS_PAID;
            if (MODE_LEASE.equals(mode)) {
                LeaseFeeNotice updated = leaseFeePayments.addReceivedAmount(hit.id(), recAmt);
                if (updated != null) {
                    if (updated.getUnitName() != null) unitName = updated.getUnitName();
                    if (updated.getReceivedAmount() != null) cumulative = updated.getReceivedAmount();
                    if (updated.getPaymentStatus() != null) newStatus = updated.getPaymentStatus();
                }
            } else {
                FeeNotice updated = feeNoticePayments.addReceivedAmount(hit.id(), recAmt);
                if (updated != null) {
                    if (updated.getUnitName() != null) unitName = updated.getUnitName();
                    if (updated.getReceivedAmount() != null) cumulative = updated.getReceivedAmount();
                    if (updated.getPaymentStatus() != null) newStatus = updated.getPaymentStatus();
                }
            }
            boolean dtSent = dingTalkNotify != null && dingTalkNotify.notifyAfterReceipt(
                    hit.category(), hit.noticeNo(), hit.period(), hit.tenantName(), unitName, hit.totalDue(), cumulative,
                    mode, hit.id());
            String dtSuffix = dtSent ? "，已自动推送钉钉开票通知" : "";
            String statusLabel = Integer.valueOf(FeeNoticePaymentService.STATUS_PARTIAL).equals(newStatus) ? "部分缴费" : "已缴费";
            String amtDetail = (cumulative != null && recAmt != null && cumulative.compareTo(recAmt) > 0)
                    ? "、本次实收 ¥" + recAmt + "（累计实收 ¥" + cumulative + "）"
                    : "、记录实收 ¥" + recAmt;
            return new VerifyResult(
                    "AUTO_APPROVED", stdName, DOC_RECEIPT,
                    hit.id(), hit.noticeNo(), hit.tenantName(), hit.category(),
                    saved != null ? saved.getId() : null,
                    "AI 核对全部一致，已自动上传回执（" + stdName + "）" + amtDetail + " 并标记为「" + statusLabel + "」" + dtSuffix,
                    ex, evaluateReceipt(hit, ex)
            );
        }

        if (fullMatches.size() > 1) {
            return manualReview(fileName, DOC_RECEIPT, ex,
                    "命中多张金额与收付款信息相同的通知单，为避免归错账单，请人工核对后手动上传",
                    evaluateReceipt(fullMatches.get(0), ex));
        }

        String detail = buildMismatchSummary(bestByTenant, bestChecks, "回执信息与通知单不完全一致，请人工核对");
        return manualReview(fileName, DOC_RECEIPT, ex, detail, bestChecks);
    }

    private VerifyResult matchAndApplyInvoice(MultipartFile file, String fileName, String mode,
                                              List<NoticeCandidate> candidates, ExtractedFields ex) {
        if (ex == null || (!StringUtils.hasText(ex.buyerName()) && !StringUtils.hasText(ex.sellerName())
                && ex.taxInclusiveAmount() == null)) {
            String diag = (ex != null && StringUtils.hasText(ex.diagnostic())) ? "（诊断：" + ex.diagnostic() + "）" : "";
            return manualReview(fileName, DOC_INVOICE, ex,
                    "无法从该文件提取清晰发票信息，请在下方手动绑定对应通知单" + diag, List.of());
        }

        List<NoticeCandidate> fullMatches = new ArrayList<>();
        NoticeCandidate bestByBuyer = null;
        List<CheckItem> bestChecks = List.of();
        int bestScore = -1;

        for (NoticeCandidate c : candidates) {
            List<CheckItem> checks = evaluateInvoice(c, ex);
            int passed = (int) checks.stream().filter(CheckItem::passed).count();
            boolean allPassed = passed == checks.size();
            if (allPassed) {
                fullMatches.add(c);
            }
            boolean buyerHit = nameMatches(c.tenantName(), ex.buyerName());
            int score = passed + (buyerHit ? 2 : 0);
            if (score > bestScore) {
                bestScore = score;
                bestByBuyer = c;
                bestChecks = checks;
            }
        }

        if (fullMatches.size() == 1) {
            NoticeCandidate hit = fullMatches.get(0);
            BigDecimal invAmt = scale2(ex.taxInclusiveAmount());
            String stdName = buildStandardFileName(hit.period(), hit.tenantName(), hit.category(), "发票", invAmt != null ? invAmt : hit.totalDue(), fileName);
            SysFile saved = MODE_LEASE.equals(mode)
                    ? leaseFeePayments.uploadInvoice(file, hit.id(), stdName)
                    : feeNoticePayments.uploadInvoice(file, hit.id(), stdName);
            if (MODE_LEASE.equals(mode)) {
                leaseFeePayments.updateInvoiceStatus(hit.id(), 1);
            } else {
                feeNoticePayments.updateInvoiceStatus(hit.id(), 1);
            }
            return new VerifyResult(
                    "AUTO_APPROVED", stdName, DOC_INVOICE,
                    hit.id(), hit.noticeNo(), hit.tenantName(), hit.category(),
                    saved != null ? saved.getId() : null,
                    "AI 核对全部一致，已自动上传发票（" + stdName + "）并标记为「已开票」",
                    ex, evaluateInvoice(hit, ex)
            );
        }

        if (fullMatches.size() > 1) {
            return manualReview(fileName, DOC_INVOICE, ex,
                    "命中多张金额与购销方相同的通知单，为避免归错发票，请人工核对后手动上传",
                    evaluateInvoice(fullMatches.get(0), ex));
        }

        String detail = buildMismatchSummary(bestByBuyer, bestChecks, "发票信息与通知单不完全一致，请人工核对");
        return manualReview(fileName, DOC_INVOICE, ex, detail, bestChecks);
    }

    // ------------------------------------------------------------------ 跨账期全库「未开票池」AI 自动收票（钉钉群机器人专用）

    /**
     * 跨账期自动收票：从全系统所有账期（租金/物业费 + 水电/垃圾费）的「未开票通知单池」中自动识别并匹配发票：
     * 1. 解析购买方、销售方、含税金额、发票号码以及发票内备注账期；
     * 2. 同时提取群消息文字/文件名中的通知单号或账期线索（可选，绝大多数场景不需要人工输入）；
     * 3. 全库未开票池唯一命中 -> 立即归档至目标通知单并标记「已开票」；
     * 4. 若同租户同金额多账期均未开票 -> 先按线索账期/单号收窄；仍有多条则返回 AMBIGUOUS 候选列表供群内回复 1/2 或收件箱一键绑定；
     * 5. 若全库仅命中已开票通知单 -> 明确提示疑似重复发送，绝不重复归档。
     */
    @Transactional(rollbackFor = Exception.class)
    public CrossPeriodInvoiceResult matchInvoiceAcrossAllPeriods(
            byte[] bytes,
            String fileName,
            String contentType,
            String messageHint) {
        if (bytes == null || bytes.length == 0) {
            throw new BizException("发票文件内容为空");
        }
        String safeName = StringUtils.hasText(fileName) ? fileName.trim() : "dingtalk_invoice.pdf";
        MultipartFile reusableFile = new InMemoryMultipartFile("file", safeName, contentType, bytes);

        List<GlobalNoticeCandidate> allGlobal = loadAllGlobalCandidates();
        List<GlobalNoticeCandidate> uninvoiced = allGlobal.stream()
                .filter(g -> !Integer.valueOf(1).equals(g.invoiceStatus()))
                .toList();
        List<GlobalNoticeCandidate> alreadyInvoiced = allGlobal.stream()
                .filter(g -> Integer.valueOf(1).equals(g.invoiceStatus()))
                .toList();
        List<NoticeCandidate> allNoticeCandidates = allGlobal.stream().map(GlobalNoticeCandidate::candidate).toList();

        ExtractionBundle bundle = extractFieldsWithRaw(bytes, safeName, DOC_INVOICE, null);
        ExtractedFields ex = recoverInvoiceFromCandidates(bundle.rawText(), allNoticeCandidates, bundle.fields());
        CrossPeriodInvoiceResult first = resolveCrossPeriodInvoice(reusableFile, safeName, messageHint, uninvoiced, alreadyInvoiced, ex);
        if (!"AUTO_ARCHIVED".equals(first.status()) && shouldRetryWithDeepSeek(bundle)) {
            ExtractedFields ds = callDeepSeekExtract(bundle.rawText(), DOC_INVOICE);
            if (ds != null) {
                ExtractedFields refined = recoverInvoiceFromCandidates(
                        bundle.rawText(), allNoticeCandidates, mergeExtracted(ex, ds));
                CrossPeriodInvoiceResult second = resolveCrossPeriodInvoice(
                        reusableFile, safeName, messageHint, uninvoiced, alreadyInvoiced, refined);
                if ("AUTO_ARCHIVED".equals(second.status())
                        || ("AMBIGUOUS".equals(second.status()) && "PENDING_REVIEW".equals(first.status()))) {
                    return second;
                }
            }
        }
        return first;
    }

    /** 列出全系统所有未开票通知单（用于钉钉收票收件箱手工绑定下拉检索） */
    public List<CrossPeriodCandidateView> listAllUninvoicedNotices(String keyword) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        return loadAllGlobalCandidates().stream()
                .filter(g -> !Integer.valueOf(1).equals(g.invoiceStatus()))
                .filter(g -> kw.isEmpty()
                        || safeLower(g.candidate().tenantName()).contains(kw)
                        || safeLower(g.candidate().noticeNo()).contains(kw)
                        || safeLower(g.candidate().period()).contains(kw)
                        || safeLower(g.unitName()).contains(kw)
                        || safeLower(g.candidate().category()).contains(kw))
                .limit(200)
                .map(g -> toCandidateView(g, null))
                .toList();
    }

    public String buildStandardInvoiceFileName(String period, String tenantName, String category, BigDecimal amount, String originalName) {
        return buildStandardFileName(period, tenantName, category, "发票", amount, originalName);
    }

    public MultipartFile createInMemoryFile(String fileName, String contentType, byte[] bytes) {
        return new InMemoryMultipartFile("file", fileName, contentType, bytes);
    }

    /** 单张通知单内快速识别回执文件金额（支持 JPG/PNG/PDF/OFD，用于「缴费资料与状态」弹窗上传即识别填数与改名，绝不阻断上传）。 */
    public Map<String, Object> inspectReceiptFile(MultipartFile file, String mode, Long noticeId) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请上传有效的文件");
        }
        String fileName = file.getOriginalFilename() == null ? "receipt.jpg" : file.getOriginalFilename();
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new BizException("读取上传文件失败");
        }
        List<NoticeCandidate> candidates = loadSingleNoticeCandidate(mode, noticeId);
        ExtractionBundle bundle = extractFieldsWithRaw(bytes, fileName, DOC_RECEIPT, null);
        ExtractedFields fields = recoverReceiptFromCandidates(bundle.rawText(), candidates, bundle.fields());
        if ((fields == null || fields.amount() == null) && shouldRetryWithDeepSeek(bundle)) {
            ExtractedFields ds = callDeepSeekExtract(bundle.rawText(), DOC_RECEIPT);
            if (ds != null) {
                fields = recoverReceiptFromCandidates(bundle.rawText(), candidates, mergeExtracted(fields, ds));
            }
        }
        BigDecimal amt = fields != null ? fields.amount() : null;
        if (amt == null) {
            amt = parseReceiptAmountFromFileName(fileName);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("amount", amt);
        out.put("payerName", fields == null ? null : fields.payerName());
        out.put("payeeName", fields == null ? null : fields.payeeName());
        out.put("payeeAccount", fields == null ? null : fields.payeeAccount());
        out.put("sourceMethod", fields == null ? null : fields.sourceMethod());
        out.put("diagnostic", fields == null ? null : fields.diagnostic());
        if (!candidates.isEmpty() && amt != null) {
            NoticeCandidate c = candidates.get(0);
            out.put("suggestedName", buildStandardFileName(c.period(), c.tenantName(), c.category(), "回执", amt, fileName));
        }
        return out;
    }

    /**
     * 批量重新识别已有回执文件的金额、回填实收金额与缴费状态，并将未按规范命名的回执自动改名。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reconcileExistingReceipts(String mode, Long periodId) {
        if (sysFileMapper == null || fileStorageService == null) {
            throw new BizException("文件服务未就绪");
        }
        String normMode = MODE_LEASE.equalsIgnoreCase(mode) ? MODE_LEASE : MODE_UTILITY;
        String bizType = MODE_LEASE.equals(normMode) ? LeaseFeePaymentService.BIZ_TYPE : FeeNoticePaymentService.BIZ_TYPE;

        List<NoticeCandidate> targets = new ArrayList<>();
        if (periodId != null && periodId > 0) {
            targets.addAll(loadCandidates(normMode, periodId));
        } else if (MODE_LEASE.equals(normMode)) {
            for (LeaseFeePeriod p : leasePeriodMapper.selectList(
                    new LambdaQueryWrapper<LeaseFeePeriod>().orderByDesc(LeaseFeePeriod::getPeriod))) {
                targets.addAll(loadCandidates(MODE_LEASE, p.getId()));
            }
        } else {
            for (FeePeriod p : feePeriodMapper.selectList(
                    new LambdaQueryWrapper<FeePeriod>().orderByDesc(FeePeriod::getPeriod))) {
                targets.addAll(loadCandidates(MODE_UTILITY, p.getId()));
            }
        }

        int scannedNotices = 0;
        int updatedNotices = 0;
        int renamedFiles = 0;
        int unrecognizedFiles = 0;
        List<Map<String, Object>> details = new ArrayList<>();

        for (NoticeCandidate c : targets) {
            List<SysFile> receiptFiles = sysFileMapper.selectList(
                    new LambdaQueryWrapper<SysFile>()
                            .eq(SysFile::getBizType, bizType)
                            .eq(SysFile::getBizId, c.id())
                            .orderByAsc(SysFile::getId));
            if (receiptFiles.isEmpty()) continue;
            scannedNotices++;

            BigDecimal recognizedSum = BigDecimal.ZERO;
            int recognizedFileCount = 0;
            List<String> noticeFileNotes = new ArrayList<>();
            boolean anyFileRenamed = false;

            for (SysFile sf : receiptFiles) {
                String origName = StringUtils.hasText(sf.getOriginalName()) ? sf.getOriginalName().trim() : ("receipt-" + sf.getId());
                boolean alreadyStd = isStandardizedReceiptFileName(origName);
                BigDecimal fileAmt = parseReceiptAmountFromFileName(origName);

                // 若文件名尚无有效金额、或尚未规范命名、或通知单实收仍为空，则重新解析文件内容
                if (fileAmt == null || !alreadyStd || c.receivedAmount() == null) {
                    byte[] bytes = readStoredFileBytes(sf.getStorePath());
                    if (bytes != null && bytes.length > 0) {
                        ExtractionBundle bundle = extractFieldsWithRaw(bytes, origName, DOC_RECEIPT, null);
                        ExtractedFields fx = recoverReceiptFromCandidates(bundle.rawText(), List.of(c), bundle.fields());
                        if ((fx == null || fx.amount() == null) && shouldRetryWithDeepSeek(bundle)) {
                            ExtractedFields ds = callDeepSeekExtract(bundle.rawText(), DOC_RECEIPT);
                            if (ds != null) {
                                fx = recoverReceiptFromCandidates(bundle.rawText(), List.of(c), mergeExtracted(fx, ds));
                            }
                        }
                        if (fx != null && fx.amount() != null && fx.amount().signum() > 0) {
                            fileAmt = scale2(fx.amount());
                        }
                    }
                }

                if (fileAmt != null && fileAmt.signum() > 0) {
                    recognizedSum = recognizedSum.add(fileAmt);
                    recognizedFileCount++;
                    // 若尚非规范名称（且不是顺延分摊特殊后缀），自动规范化改名
                    if (!alreadyStd && !origName.contains("【")) {
                        String newName = buildStandardFileName(c.period(), c.tenantName(), c.category(), "回执", fileAmt, origName);
                        if (!newName.equals(origName)) {
                            sf.setOriginalName(newName);
                            sysFileMapper.updateById(sf);
                            renamedFiles++;
                            anyFileRenamed = true;
                            noticeFileNotes.add(origName + " → " + newName);
                        }
                    }
                } else {
                    unrecognizedFiles++;
                    noticeFileNotes.add("未识别金额：" + origName);
                }
            }

            if (recognizedFileCount > 0) {
                recognizedSum = scale2(recognizedSum);
                boolean needsAmountUpdate = c.receivedAmount() == null
                        || scale2(c.receivedAmount()).subtract(recognizedSum).abs().compareTo(new BigDecimal("0.01")) >= 0;
                if (needsAmountUpdate) {
                    if (MODE_LEASE.equals(normMode)) {
                        leaseFeePayments.updateStatusAndReceived(c.id(), FeeNoticePaymentService.STATUS_PAID, recognizedSum);
                    } else {
                        feeNoticePayments.updateStatusAndReceived(c.id(), FeeNoticePaymentService.STATUS_PAID, recognizedSum);
                    }
                    updatedNotices++;
                }
                if (needsAmountUpdate || anyFileRenamed) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("noticeId", c.id());
                    row.put("noticeNo", c.noticeNo());
                    row.put("tenantName", c.tenantName());
                    row.put("period", c.period());
                    row.put("totalDue", c.totalDue());
                    row.put("beforeReceived", c.receivedAmount());
                    row.put("recognizedReceived", recognizedSum);
                    row.put("fileNotes", noticeFileNotes);
                    details.add(row);
                }
            } else {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("noticeId", c.id());
                row.put("noticeNo", c.noticeNo());
                row.put("tenantName", c.tenantName());
                row.put("period", c.period());
                row.put("totalDue", c.totalDue());
                row.put("beforeReceived", c.receivedAmount());
                row.put("recognizedReceived", null);
                row.put("fileNotes", noticeFileNotes);
                details.add(row);
            }
        }

        // 若识别出超额实收，同步跑一次超额梳理（顺延/入预收结余池）
        if (carryoverService != null && updatedNotices > 0) {
            carryoverService.reconcileExistingOverpaidNotices();
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scannedNotices", scannedNotices);
        res.put("updatedNotices", updatedNotices);
        res.put("renamedFiles", renamedFiles);
        res.put("unrecognizedFiles", unrecognizedFiles);
        res.put("details", details);
        return res;
    }

    private List<NoticeCandidate> loadSingleNoticeCandidate(String mode, Long noticeId) {
        if (noticeId == null || noticeId <= 0) return List.of();
        if (MODE_LEASE.equalsIgnoreCase(mode)) {
            LeaseFeeNotice n = leaseNoticeMapper.selectById(noticeId);
            if (n == null) return List.of();
            LeaseFeePeriod p = n.getLeasePeriodId() != null ? leasePeriodMapper.selectById(n.getLeasePeriodId()) : null;
            boolean isRent = "RENT".equalsIgnoreCase(n.getFeeCategory());
            String payee = firstNonBlank(n.getPayeeName(), p == null ? "" : (isRent ? p.getRentPayeeName() : p.getPropertyPayeeName()));
            String acc = firstNonBlank(n.getPaymentAccount(), p == null ? "" : (isRent ? p.getRentPaymentAccount() : p.getPropertyPaymentAccount()));
            return List.of(new NoticeCandidate(n.getId(), n.getNoticeNo(), n.getTenantName(), isRent ? "租金" : "物业管理费",
                    firstNonBlank(n.getPeriod(), p == null ? "" : p.getPeriod()),
                    payee, acc, extractAccountNumbers(acc), scale2(n.getTotalDue()), scale2(n.getReceivedAmount())));
        }
        FeeNotice n = feeNoticeMapper.selectById(noticeId);
        if (n == null) return List.of();
        FeePeriod p = n.getFeePeriodId() != null ? feePeriodMapper.selectById(n.getFeePeriodId()) : null;
        String ovAcc = readOverrideField(n.getHeaderOverrideJson(), "paymentAccount");
        String acc = firstNonBlank(ovAcc, p == null ? "" : p.getPaymentAccount());
        return List.of(new NoticeCandidate(n.getId(), n.getNoticeNo(), n.getTenantName(), "水电/垃圾费",
                firstNonBlank(n.getPeriod(), p == null ? "" : p.getPeriod()),
                extractPayeeNameFromAccountText(acc), acc, extractAccountNumbers(acc), scale2(n.getTotalDue()), scale2(n.getReceivedAmount())));
    }

    private byte[] readStoredFileBytes(String storePath) {
        if (!StringUtils.hasText(storePath) || fileStorageService == null) return null;
        try {
            return java.nio.file.Files.readAllBytes(fileStorageService.resolveExisting(storePath));
        } catch (Exception e) {
            return null;
        }
    }

    static BigDecimal parseReceiptAmountFromFileName(String name) {
        if (!StringUtils.hasText(name)) return null;
        String base = name.replaceFirst("【.*$", "");
        Matcher m = Pattern.compile("(?:回执|预收结余)[_\\-\\s]*([0-9]+(?:\\.[0-9]{1,2})?)\\s*元?").matcher(base);
        if (m.find()) {
            BigDecimal v = parseDecimal(m.group(1));
            return (v != null && v.signum() > 0) ? v : null;
        }
        return null;
    }

    static boolean isStandardizedReceiptFileName(String name) {
        if (!StringUtils.hasText(name)) return false;
        return name.trim().matches("^(?:\\d{4}年\\d{1,2}月|\\d{4}-\\d{2})_.+_.*回执_[0-9]+\\.[0-9]{2}元(?:【.*)?\\.[a-zA-Z0-9]+$");
    }

    /** 轻量提取发票关键字段（购买方/销售方/价税合计/发票号码），用于钉钉免登录传票防传错单校验，绝不抛出异常阻塞上传。 */
    public ExtractedFields quickInspectInvoice(byte[] bytes, String fileName) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            String safeName = StringUtils.hasText(fileName) ? fileName.trim() : "invoice.pdf";
            ExtractionBundle bundle = extractFieldsWithRaw(bytes, safeName, DOC_INVOICE, null);
            return bundle == null ? null : bundle.fields();
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<GlobalNoticeCandidate> loadAllGlobalCandidates() {
        List<GlobalNoticeCandidate> out = new ArrayList<>();

        Map<Long, LeaseFeePeriod> leasePeriodMap = new LinkedHashMap<>();
        for (LeaseFeePeriod p : leasePeriodMapper.selectList(
                new LambdaQueryWrapper<LeaseFeePeriod>().orderByDesc(LeaseFeePeriod::getPeriod).orderByDesc(LeaseFeePeriod::getId))) {
            leasePeriodMap.put(p.getId(), p);
        }
        List<LeaseFeeNotice> leaseNotices = leaseNoticeMapper.selectList(
                new LambdaQueryWrapper<LeaseFeeNotice>().orderByDesc(LeaseFeeNotice::getPeriod).orderByAsc(LeaseFeeNotice::getSort).orderByAsc(LeaseFeeNotice::getId));
        for (LeaseFeeNotice n : leaseNotices) {
            LeaseFeePeriod p = leasePeriodMap.get(n.getLeasePeriodId());
            boolean isRent = "RENT".equalsIgnoreCase(n.getFeeCategory());
            String payee = firstNonBlank(n.getPayeeName(),
                    p == null ? "" : (isRent ? p.getRentPayeeName() : p.getPropertyPayeeName()));
            String acc = firstNonBlank(n.getPaymentAccount(),
                    p == null ? "" : (isRent ? p.getRentPaymentAccount() : p.getPropertyPaymentAccount()));
            String period = firstNonBlank(n.getPeriod(), p == null ? "" : p.getPeriod());
            NoticeCandidate nc = new NoticeCandidate(
                    n.getId(), n.getNoticeNo(), n.getTenantName(),
                    isRent ? "租金" : "物业管理费",
                    period, payee, acc, extractAccountNumbers(acc),
                    scale2(n.getTotalDue()), scale2(n.getReceivedAmount())
            );
            out.add(new GlobalNoticeCandidate(MODE_LEASE, nc, n.getUnitName(), n.getInvoiceStatus()));
        }

        Map<Long, FeePeriod> feePeriodMap = new LinkedHashMap<>();
        for (FeePeriod p : feePeriodMapper.selectList(
                new LambdaQueryWrapper<FeePeriod>().orderByDesc(FeePeriod::getPeriod).orderByDesc(FeePeriod::getId))) {
            feePeriodMap.put(p.getId(), p);
        }
        List<FeeNotice> feeNotices = feeNoticeMapper.selectList(
                new LambdaQueryWrapper<FeeNotice>().orderByDesc(FeeNotice::getPeriod).orderByAsc(FeeNotice::getSort).orderByAsc(FeeNotice::getId));
        for (FeeNotice n : feeNotices) {
            FeePeriod p = feePeriodMap.get(n.getFeePeriodId());
            String ovAcc = readOverrideField(n.getHeaderOverrideJson(), "paymentAccount");
            String acc = firstNonBlank(ovAcc, p == null ? "" : p.getPaymentAccount());
            String payee = extractPayeeNameFromAccountText(acc);
            String period = firstNonBlank(n.getPeriod(), p == null ? "" : p.getPeriod());
            NoticeCandidate nc = new NoticeCandidate(
                    n.getId(), n.getNoticeNo(), n.getTenantName(),
                    "水电/垃圾费",
                    period, payee, acc, extractAccountNumbers(acc),
                    scale2(n.getTotalDue()), scale2(n.getReceivedAmount())
            );
            out.add(new GlobalNoticeCandidate(MODE_UTILITY, nc, n.getUnitName(), n.getInvoiceStatus()));
        }

        out.sort((a, b) -> {
            int cmp = firstNonBlank(b.candidate().period()).compareTo(firstNonBlank(a.candidate().period()));
            if (cmp != 0) return cmp;
            return Long.compare(a.candidate().id() == null ? 0L : a.candidate().id(),
                    b.candidate().id() == null ? 0L : b.candidate().id());
        });
        return out;
    }

    private CrossPeriodInvoiceResult resolveCrossPeriodInvoice(
            MultipartFile reusableFile,
            String fileName,
            String messageHint,
            List<GlobalNoticeCandidate> uninvoiced,
            List<GlobalNoticeCandidate> alreadyInvoiced,
            ExtractedFields ex) {
        String hintNoticeNo = firstNonBlank(extractNoticeNoHint(messageHint), extractNoticeNoHint(fileName));
        String hintPeriod = firstNonBlank(
                extractPeriodHint(messageHint),
                extractPeriodHint(fileName),
                ex != null ? ex.billingPeriod() : null);

        if (ex == null || (!StringUtils.hasText(ex.buyerName()) && !StringUtils.hasText(ex.sellerName())
                && ex.taxInclusiveAmount() == null)) {
            String diag = (ex != null && StringUtils.hasText(ex.diagnostic())) ? "（诊断：" + ex.diagnostic() + "）" : "";
            return new CrossPeriodInvoiceResult(
                    "PENDING_REVIEW", fileName, null, null, null, null, null, null, null, hintPeriod,
                    "无法从该发票中提取清晰的购销方或含税金额，已暂存到「钉钉收票箱」待人工绑定" + diag,
                    ex, List.of());
        }

        List<GlobalNoticeCandidate> fullMatches = new ArrayList<>();
        List<GlobalNoticeCandidate> tenantRelated = new ArrayList<>();
        GlobalNoticeCandidate bestCandidate = null;
        List<CheckItem> bestChecks = List.of();
        int bestScore = -1;

        for (GlobalNoticeCandidate g : uninvoiced) {
            List<CheckItem> checks = evaluateInvoice(g.candidate(), ex);
            int passed = (int) checks.stream().filter(CheckItem::passed).count();
            if (passed == checks.size()) {
                fullMatches.add(g);
            }
            boolean buyerHit = nameMatches(g.candidate().tenantName(), ex.buyerName());
            if (buyerHit) {
                tenantRelated.add(g);
            }
            int score = passed + (buyerHit ? 2 : 0)
                    + (StringUtils.hasText(hintPeriod) && hintPeriod.equals(g.candidate().period()) ? 1 : 0);
            if (score > bestScore) {
                bestScore = score;
                bestCandidate = g;
                bestChecks = checks;
            }
        }

        // 优先用消息/文件名中的精确通知单号收窄
        if (fullMatches.size() > 1 && StringUtils.hasText(hintNoticeNo)) {
            List<GlobalNoticeCandidate> byNo = fullMatches.stream()
                    .filter(g -> hintNoticeNo.equalsIgnoreCase(firstNonBlank(g.candidate().noticeNo())))
                    .toList();
            if (!byNo.isEmpty()) {
                fullMatches = byNo;
            }
        }
        // 其次用账期线索（消息文字 > 文件名 > 发票备注/品名账期）收窄
        if (fullMatches.size() > 1 && StringUtils.hasText(hintPeriod)) {
            List<GlobalNoticeCandidate> byPeriod = fullMatches.stream()
                    .filter(g -> hintPeriod.equals(firstNonBlank(g.candidate().period())))
                    .toList();
            if (!byPeriod.isEmpty()) {
                fullMatches = byPeriod;
            }
        }

        // 唯一命中未开票通知单 -> 自动归档并标记已开票
        if (fullMatches.size() == 1) {
            GlobalNoticeCandidate hit = fullMatches.get(0);
            NoticeCandidate c = hit.candidate();
            BigDecimal invAmt = scale2(ex.taxInclusiveAmount());
            String stdName = buildStandardFileName(c.period(), c.tenantName(), c.category(), "发票",
                    invAmt != null ? invAmt : c.totalDue(), fileName);
            SysFile saved = MODE_LEASE.equals(hit.mode())
                    ? leaseFeePayments.uploadInvoice(reusableFile, c.id(), stdName)
                    : feeNoticePayments.uploadInvoice(reusableFile, c.id(), stdName);
            if (MODE_LEASE.equals(hit.mode())) {
                leaseFeePayments.updateInvoiceStatus(c.id(), 1);
            } else {
                feeNoticePayments.updateInvoiceStatus(c.id(), 1);
            }
            return new CrossPeriodInvoiceResult(
                    "AUTO_ARCHIVED", stdName, hit.mode(),
                    c.id(), c.noticeNo(), c.period(), c.tenantName(), c.category(),
                    saved != null ? saved.getId() : null,
                    firstNonBlank(hintPeriod, c.period()),
                    "AI 核对购销方与含税金额全部一致，已自动归档至【" + c.period() + " " + c.category() + " · " + c.noticeNo() + "】并标记为「已开票」",
                    ex,
                    List.of(toCandidateView(hit, "已自动归档"))
            );
        }

        // 命中多张未开票通知单（例如同一租户多个月金额相同且都未开票，且未提供账期线索）
        if (fullMatches.size() > 1) {
            List<CrossPeriodCandidateView> candViews = fullMatches.stream()
                    .limit(6)
                    .map(g -> toCandidateView(g, "购销方与含税金额全部一致（待确认归属账期）"))
                    .toList();
            return new CrossPeriodInvoiceResult(
                    "AMBIGUOUS", fileName, null, null, null, null, ex.buyerName(), null, null, hintPeriod,
                    "检测到 " + fullMatches.size() + " 张未开票通知单的购销方与金额均完全一致，为避免归错账期，请回复对应序号（1~" + candViews.size() + "）或在系统「钉钉收票箱」中一键确认",
                    ex, candViews
            );
        }

        // 未开票池未命中 -> 检查是否命中了已开票单据（防止重复发同一张发票）
        List<GlobalNoticeCandidate> dupInvoiced = alreadyInvoiced.stream()
                .filter(g -> {
                    List<CheckItem> checks = evaluateInvoice(g.candidate(), ex);
                    return checks.stream().allMatch(CheckItem::passed);
                })
                .toList();
        if (!dupInvoiced.isEmpty()) {
            GlobalNoticeCandidate dup = dupInvoiced.stream()
                    .filter(g -> StringUtils.hasText(hintPeriod) && hintPeriod.equals(g.candidate().period()))
                    .findFirst()
                    .orElse(dupInvoiced.get(0));
            NoticeCandidate c = dup.candidate();
            return new CrossPeriodInvoiceResult(
                    "PENDING_REVIEW", fileName, dup.mode(),
                    c.id(), c.noticeNo(), c.period(), c.tenantName(), c.category(), null, hintPeriod,
                    "该发票与【" + c.period() + " " + c.category() + " · " + c.noticeNo() + "】一致，但该通知单已处于「已开票」状态，疑似重复发送，未重复归档（如有需要请在「钉钉收票箱」手动绑定）",
                    ex,
                    List.of(toCandidateView(dup, "该通知单已开票"))
            );
        }

        // 否则返回最相近的未开票候选与详细差异说明
        String detail = buildMismatchSummary(
                bestCandidate != null ? bestCandidate.candidate() : null,
                bestChecks,
                "在全账期未开票通知单中未找到购销方与金额完全一致的单据，已暂存到「钉钉收票箱」待人工绑定");
        List<CrossPeriodCandidateView> nearCandidates = (tenantRelated.isEmpty() && bestCandidate != null
                ? List.of(bestCandidate)
                : tenantRelated).stream()
                .limit(6)
                .map(g -> toCandidateView(g, "同租户未开票通知单"))
                .toList();
        return new CrossPeriodInvoiceResult(
                "PENDING_REVIEW", fileName, null, null, null, null, ex.buyerName(), null, null, hintPeriod,
                detail, ex, nearCandidates
        );
    }

    private CrossPeriodCandidateView toCandidateView(GlobalNoticeCandidate g, String summary) {
        NoticeCandidate c = g.candidate();
        return new CrossPeriodCandidateView(
                g.mode(), c.id(), c.noticeNo(), c.period(), c.tenantName(), g.unitName(),
                c.category(), c.totalDue(), c.receivedAmount(), g.invoiceStatus(), summary);
    }

    private static String safeLower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    /** 从群消息文字或文件名中提取账期 YYYY-MM（支持 2026-12 / 2026年12月 / 2026.12 / 202612 / 12月） */
    public static String extractPeriodHint(String text) {
        if (!StringUtils.hasText(text)) return null;
        Matcher full = Pattern.compile("(20\\d{2})\\s*[-/年._]\\s*(0?[1-9]|1[0-2])(?:\\s*月)?(?!\\d)").matcher(text);
        if (full.find()) {
            int y = Integer.parseInt(full.group(1));
            int m = Integer.parseInt(full.group(2));
            return String.format("%04d-%02d", y, m);
        }
        Matcher compact = Pattern.compile("(?<!\\d)(20\\d{2})(0[1-9]|1[0-2])(?!\\d)").matcher(text);
        if (compact.find()) {
            int y = Integer.parseInt(compact.group(1));
            int m = Integer.parseInt(compact.group(2));
            return String.format("%04d-%02d", y, m);
        }
        Matcher monthOnly = Pattern.compile("(?<!\\d)(1[0-2]|0?[1-9])\\s*月份?").matcher(text);
        if (monthOnly.find()) {
            int y = java.time.LocalDate.now().getYear();
            int m = Integer.parseInt(monthOnly.group(1));
            return String.format("%04d-%02d", y, m);
        }
        return null;
    }

    /** 从群消息文字或文件名中提取通知单号（如 DIPARK-WY-202612-03 / SD-202612-01） */
    public static String extractNoticeNoHint(String text) {
        if (!StringUtils.hasText(text)) return null;
        Matcher m = Pattern.compile("(?i)(DIPARK-[A-Z]+-\\d{6}-\\d+|[A-Z]{2,8}-\\d{6}-\\d+)").matcher(text);
        return m.find() ? m.group(1).toUpperCase(Locale.ROOT) : null;
    }

    static List<CheckItem> evaluateReceipt(NoticeCandidate c, ExtractedFields ex) {
        List<CheckItem> checks = new ArrayList<>();
        boolean payerOk = nameMatches(c.tenantName(), ex.payerName());
        checks.add(new CheckItem("支付单位名称", payerOk, c.tenantName(), nvl(ex.payerName())));

        boolean payeeOk = payeeNameMatches(c.expectedPayeeName(), ex.payeeName());
        checks.add(new CheckItem("接收单位名称", payeeOk, nvl(c.expectedPayeeName()), nvl(ex.payeeName())));

        boolean accOk = accountMatches(c.expectedAccountsDigits(), ex.payeeAccount());
        String expAccStr = c.expectedAccountsDigits().isEmpty() ? "(未配置收款账号)" : String.join(" / ", c.expectedAccountsDigits());
        String actualAccDisplay = formatActualAccount(ex.payeeAccount());
        checks.add(new CheckItem("接收单位账号", accOk, expAccStr, actualAccDisplay));

        BigDecimal remainingDue = (c.totalDue() != null && c.receivedAmount() != null && c.receivedAmount().signum() > 0)
                ? scale2(c.totalDue().subtract(c.receivedAmount()))
                : null;
        boolean matchesFull = ex.amount() != null && c.totalDue() != null
                && scale2(ex.amount()).compareTo(scale2(c.totalDue())) == 0;
        boolean matchesRemaining = ex.amount() != null && remainingDue != null && remainingDue.signum() > 0
                && scale2(ex.amount()).compareTo(remainingDue) == 0;
        boolean amtOk = matchesFull || matchesRemaining;
        String expAmtText = c.totalDue() == null ? "-"
                : (remainingDue != null && remainingDue.signum() > 0
                    ? "¥" + scale2(c.totalDue()) + "（剩余待付 ¥" + remainingDue + "）"
                    : "¥" + scale2(c.totalDue()));
        checks.add(new CheckItem("支付金额", amtOk,
                expAmtText,
                ex.amount() == null ? "(未识别)" : "¥" + scale2(ex.amount())));
        return checks;
    }

    static List<CheckItem> evaluateInvoice(NoticeCandidate c, ExtractedFields ex) {
        List<CheckItem> checks = new ArrayList<>();
        boolean buyerOk = nameMatches(c.tenantName(), ex.buyerName());
        checks.add(new CheckItem("购买方名称", buyerOk, c.tenantName(), nvl(ex.buyerName())));

        boolean sellerEntityOk = isAllowedIssuer(ex.sellerName());
        boolean sellerMatchesNotice = StringUtils.hasText(c.expectedPayeeName())
                ? payeeNameMatches(c.expectedPayeeName(), ex.sellerName())
                : sellerEntityOk;
        boolean sellerOk = sellerEntityOk && sellerMatchesNotice;
        checks.add(new CheckItem("销售方名称", sellerOk,
                StringUtils.hasText(c.expectedPayeeName()) ? c.expectedPayeeName() : "数智云仓 / 昌记",
                nvl(ex.sellerName())));

        boolean amtOk = ex.taxInclusiveAmount() != null && c.totalDue() != null
                && scale2(ex.taxInclusiveAmount()).compareTo(scale2(c.totalDue())) == 0;
        checks.add(new CheckItem("发票含税金额", amtOk,
                c.totalDue() == null ? "-" : "¥" + scale2(c.totalDue()),
                ex.taxInclusiveAmount() == null ? "(未识别)" : "¥" + scale2(ex.taxInclusiveAmount())));

        if (c.receivedAmount() != null) {
            boolean receiptMatch = ex.taxInclusiveAmount() != null
                    && scale2(ex.taxInclusiveAmount()).compareTo(scale2(c.receivedAmount())) == 0;
            checks.add(new CheckItem("发票与回执实收", receiptMatch,
                    "回执实收 ¥" + scale2(c.receivedAmount()),
                    ex.taxInclusiveAmount() == null ? "(未识别)" : "¥" + scale2(ex.taxInclusiveAmount())));
        }
        return checks;
    }

    private String buildMismatchSummary(NoticeCandidate best, List<CheckItem> checks, String fallback) {
        if (checks == null || checks.isEmpty()) return fallback;
        List<String> failed = checks.stream()
                .filter(i -> !i.passed())
                .map(i -> i.label() + "不一致（识别：" + i.actual() + "，通知单：" + i.expected() + "）")
                .toList();
        if (failed.isEmpty()) return fallback;
        String prefix = best != null && StringUtils.hasText(best.noticeNo())
                ? "核对参考通知单 " + best.noticeNo() + "（" + best.tenantName() + "）："
                : "";
        return prefix + String.join("；", failed) + "。请人工核对后手动上传。";
    }

    private VerifyResult manualReview(String fileName, String docType, ExtractedFields ex, String reason, List<CheckItem> checks) {
        return new VerifyResult("MANUAL_REVIEW", fileName, docType, null, null, null, null, null, reason, ex, checks);
    }

    // ------------------------------------------------------------------ 文本 & 视觉提取

    private ExtractionBundle extractFieldsWithRaw(byte[] bytes, String fileName, String docType, String ocrText) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        String text = "";
        String method = "TEXT";
        if (lower.endsWith(".pdf")) {
            text = extractPdfText(bytes);
            method = "PDF_TEXT";
        } else if (lower.endsWith(".ofd")) {
            text = extractOfdText(bytes);
            method = "OFD_XML";
        }

        ExtractedFields parsed = null;
        if (StringUtils.hasText(text) && text.trim().length() >= 15) {
            parsed = DOC_RECEIPT.equals(docType)
                    ? parseReceiptText(text, method)
                    : parseInvoiceText(text, method);
            if (isComplete(parsed, docType)) {
                return new ExtractionBundle(parsed, text);
            }
        }

        // 图片（JPG/PNG/WEBP/BMP）或扫描件 PDF：优先走后端 RapidOCR (PaddleOCR PP-OCRv4 中文表格引擎)
        String rapidText = "";
        String rapidErr = null;
        if (rapidOcr != null) {
            boolean isImage = lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                    || lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".bmp");
            if (isImage) {
                String ext = lower.substring(lower.lastIndexOf('.') + 1);
                RapidOcrEngine.OcrOutput out = rapidOcr.recognizeDetailed(bytes, ext);
                rapidText = out.text();
                rapidErr = out.error();
            } else if (lower.endsWith(".pdf") && (!StringUtils.hasText(text) || text.trim().length() < 15)) {
                byte[] png = renderPdfFirstPagePng(bytes);
                if (png != null && png.length > 0) {
                    RapidOcrEngine.OcrOutput out = rapidOcr.recognizeDetailed(png, "png");
                    rapidText = out.text();
                    rapidErr = out.error();
                }
            }
        } else {
            rapidErr = "RapidOcrEngine 未注入";
        }

        String bestOcrText = StringUtils.hasText(rapidText) ? rapidText : (ocrText == null ? "" : ocrText);
        String combinedText = StringUtils.hasText(bestOcrText) ? bestOcrText : text;
        if (StringUtils.hasText(bestOcrText) && bestOcrText.trim().length() >= 10) {
            ExtractedFields fromOcr = DOC_RECEIPT.equals(docType)
                    ? parseReceiptText(bestOcrText, StringUtils.hasText(rapidText) ? "RAPID_OCR" : "OCR")
                    : parseInvoiceText(bestOcrText, StringUtils.hasText(rapidText) ? "RAPID_OCR" : "OCR");
            parsed = mergeExtracted(parsed, fromOcr);
            if (isComplete(parsed, docType)) {
                return new ExtractionBundle(parsed, combinedText);
            }
        }

        // 若有 OCR/PDF/OFD 原文但正则未完整抽出字段，调用系统已接入的 DeepSeek 模型做结构化提取
        if (StringUtils.hasText(combinedText) && combinedText.trim().length() >= 10
                && StringUtils.hasText(deepseekApiUrl) && StringUtils.hasText(deepseekApiKey)) {
            ExtractedFields ds = callDeepSeekExtract(combinedText, docType);
            if (ds != null) {
                parsed = mergeExtracted(parsed, ds);
                if (isComplete(parsed, docType)) {
                    return new ExtractionBundle(parsed, combinedText);
                }
            }
        }

        // 扫描件/图片或文本不完整时，若配置了视觉 AI 模型则调用多模态识别兜底
        if (StringUtils.hasText(visionApiUrl) && StringUtils.hasText(visionApiKey)) {
            byte[] imgBytes = null;
            String mime = "image/png";
            if (lower.endsWith(".png")) { imgBytes = bytes; mime = "image/png"; }
            else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) { imgBytes = bytes; mime = "image/jpeg"; }
            else if (lower.endsWith(".webp")) { imgBytes = bytes; mime = "image/webp"; }
            else if (lower.endsWith(".pdf")) { imgBytes = renderPdfFirstPagePng(bytes); mime = "image/png"; }
            if (imgBytes != null && imgBytes.length > 0) {
                ExtractedFields ai = callVisionAi(imgBytes, mime, docType);
                if (ai != null) return new ExtractionBundle(mergeExtracted(parsed, ai), combinedText);
            }
        }
        if (parsed == null && StringUtils.hasText(rapidErr)) {
            return new ExtractionBundle(
                    new ExtractedFields(null, null, null, null, null, null, null, null, null, null, "NONE", rapidErr),
                    combinedText);
        }
        return new ExtractionBundle(parsed, combinedText);
    }

    private boolean isComplete(ExtractedFields ex, String docType) {
        if (ex == null) return false;
        if (DOC_RECEIPT.equals(docType)) {
            return StringUtils.hasText(ex.payerName()) && StringUtils.hasText(ex.payeeName())
                    && StringUtils.hasText(ex.payeeAccount()) && ex.amount() != null;
        }
        return StringUtils.hasText(ex.buyerName()) && StringUtils.hasText(ex.sellerName())
                && ex.taxInclusiveAmount() != null;
    }

    private ExtractedFields mergeExtracted(ExtractedFields a, ExtractedFields b) {
        if (a == null) return b;
        if (b == null) return a;
        return new ExtractedFields(
                firstNonBlank(b.payerName(), a.payerName()),
                firstNonBlank(b.payeeName(), a.payeeName()),
                firstNonBlank(b.payeeAccount(), a.payeeAccount()),
                b.amount() != null ? b.amount() : a.amount(),
                firstNonBlank(b.buyerName(), a.buyerName()),
                firstNonBlank(b.sellerName(), a.sellerName()),
                b.taxInclusiveAmount() != null ? b.taxInclusiveAmount() : a.taxInclusiveAmount(),
                firstNonBlank(b.invoiceNo(), a.invoiceNo()),
                firstNonBlank(b.billingPeriod(), a.billingPeriod()),
                firstNonBlank(b.docDate(), a.docDate()),
                firstNonBlank(b.sourceMethod(), a.sourceMethod()),
                firstNonBlank(b.diagnostic(), a.diagnostic())
        );
    }

    static String extractPdfText(byte[] bytes) {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setStartPage(1);
            stripper.setEndPage(Math.min(doc.getNumberOfPages(), 3));
            return stripper.getText(doc);
        } catch (Exception e) {
            return "";
        }
    }

    static String extractOfdText(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (!entry.isDirectory() && name.endsWith(".xml")) {
                    String xml = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                    String stripped = xml
                            .replaceAll("<[^>]+>", " ")
                            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                            .replace("&quot;", "\"").replace("&apos;", "'")
                            .replaceAll("[ \\t\\x0B\\f]+", " ");
                    sb.append(stripped).append('\n');
                }
            }
        } catch (Exception ignored) {
        }
        return sb.toString();
    }

    private byte[] renderPdfFirstPagePng(byte[] pdfBytes) {
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            if (doc.getNumberOfPages() == 0) return null;
            BufferedImage img = new PDFRenderer(doc).renderImageWithDPI(0, 150);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ImageIO.write(img, "png", baos);
            return baos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private ExtractedFields callDeepSeekExtract(String rawText, String docType) {
        try {
            String trimmed = normalizeOcrText(rawText);
            if (trimmed.length() > 6000) trimmed = trimmed.substring(0, 6000);
            String sysPrompt = DOC_RECEIPT.equals(docType)
                    ? "从银行回单文本提取纯JSON（无markdown）：{\"payerName\":\"付款单位全称\",\"payeeName\":\"收款单位全称\",\"payeeAccount\":\"收款账号纯数字\",\"amount\":\"金额如99000.00\"}。剔除双栏表头杂字（如收/付/款/人），无则填null。"
                    : "从电子发票文本提取纯JSON（无markdown）：{\"buyerName\":\"购买方全称\",\"sellerName\":\"销售方全称\",\"taxInclusiveAmount\":\"价税合计小写如99000.00\",\"invoiceNo\":\"发票号码\"}。剔除表头杂字，无则填null。";
            String modelName = StringUtils.hasText(deepseekModel) ? deepseekModel.trim() : "deepseek-flash";
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", modelName);
            body.put("temperature", 0);
            body.put("max_tokens", "deepseek-flash".equals(modelName) ? 4096 : 768);
            body.put("messages", List.of(
                    Map.of("role", "system", "content", sysPrompt),
                    Map.of("role", "user", "content", trimmed)
            ));
            String reqJson = objectMapper.writeValueAsString(body);
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(deepseekApiUrl.trim()))
                    .timeout(Duration.ofSeconds(40))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + deepseekApiKey.trim())
                    .POST(HttpRequest.BodyPublishers.ofString(reqJson, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) return null;
            JsonNode root = objectMapper.readTree(resp.body());
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            int l = content.indexOf('{'), r = content.lastIndexOf('}');
            if (l < 0 || r <= l) return null;
            JsonNode j = objectMapper.readTree(content.substring(l, r + 1));
            return new ExtractedFields(
                    cleanExtractedName(jsonStr(j, "payerName")),
                    cleanExtractedName(jsonStr(j, "payeeName")),
                    digitsOnly(jsonStr(j, "payeeAccount")),
                    parseDecimal(jsonStr(j, "amount")),
                    cleanExtractedName(jsonStr(j, "buyerName")),
                    cleanExtractedName(jsonStr(j, "sellerName")),
                    parseDecimal(jsonStr(j, "taxInclusiveAmount")),
                    jsonStr(j, "invoiceNo"),
                    null,
                    null,
                    "OCR+DEEPSEEK",
                    null
            );
        } catch (Exception e) {
            return null;
        }
    }

    private ExtractedFields callVisionAi(byte[] imgBytes, String mime, String docType) {
        try {
            String dataUri = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(imgBytes);
            String prompt = DOC_RECEIPT.equals(docType)
                    ? "你是财务审核助手。请从这张银行缴费回执图片中严格提取以下字段并只返回纯JSON（不要markdown代码块）："
                      + "{\"payerName\":\"付款人/支付单位全称\",\"payeeName\":\"收款人/接收单位全称\",\"payeeAccount\":\"收款人银行账号纯数字\",\"amount\":\"支付金额数字(如34983.86)\"}。看不清的字段填null。"
                    : "你是财务审核助手。请从这张发票图片中严格提取以下字段并只返回纯JSON（不要markdown代码块）："
                      + "{\"buyerName\":\"购买方名称全称\",\"sellerName\":\"销售方名称全称\",\"taxInclusiveAmount\":\"价税合计(小写)含税金额数字(如34983.86)\",\"invoiceNo\":\"发票号码\"}。看不清的字段填null。";

            Map<String, Object> body = Map.of(
                    "model", visionModel,
                    "temperature", 0,
                    "messages", List.of(Map.of(
                            "role", "user",
                            "content", List.of(
                                    Map.of("type", "text", "text", prompt),
                                    Map.of("type", "image_url", "image_url", Map.of("url", dataUri))
                            )
                    ))
            );
            String reqJson = objectMapper.writeValueAsString(body);
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(visionApiUrl))
                    .timeout(Duration.ofSeconds(45))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + visionApiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(reqJson, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) return null;
            JsonNode root = objectMapper.readTree(resp.body());
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            int l = content.indexOf('{'), r = content.lastIndexOf('}');
            if (l < 0 || r <= l) return null;
            JsonNode j = objectMapper.readTree(content.substring(l, r + 1));
            return new ExtractedFields(
                    jsonStr(j, "payerName"),
                    jsonStr(j, "payeeName"),
                    digitsOnly(jsonStr(j, "payeeAccount")),
                    parseDecimal(jsonStr(j, "amount")),
                    jsonStr(j, "buyerName"),
                    jsonStr(j, "sellerName"),
                    parseDecimal(jsonStr(j, "taxInclusiveAmount")),
                    jsonStr(j, "invoiceNo"),
                    null,
                    null,
                    "AI_VISION",
                    null
            );
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 结构化正则解析（纯函数）

    private static final Pattern PAYER_NAME_PAT = Pattern.compile(
            "(?:付款人名称|付款户名|付款方户名|付款方名称|付款人全称|付款账户名称|付款账户名|付款账号户名|付款人户名|付方户名|付方名称|付方账户名|付款单位名称|付款单位|支付方|支付单位|转出户名|转出账户名|出账户名|汇款人名称|汇款人|汇款户名|扣款户名|本方户名|本方名称|借方户名|付款人|付款方)[:： \\t]+([^\\r\\n]+)");
    private static final Pattern PAYEE_NAME_PAT = Pattern.compile(
            "(?:收款人名称|收款户名|收款方户名|收款方名称|收款人全称|收款账户名称|收款账户名|收款账号户名|收款人户名|收方户名|收方名称|收方账户名|收款单位名称|收款单位|接收单位|转入户名|转入账户名|入账户名|贷方户名|对方户名|对方名称|对方单位|收款人|收款方)[:： \\t]+([^\\r\\n]+)");
    private static final Pattern PAYER_LABEL_ONLY_PAT = Pattern.compile(
            "^(?:付款人名称|付款户名|付款方户名|付款方名称|付款人全称|付款账户名称|付款账户名|付款账号户名|付款人户名|付方户名|付方名称|付款单位名称|付款单位|转出户名|转出账户|出账户名|汇款人名称|汇款人|扣款户名|本方户名|借方户名|付款人|付款方|付款账户)[:：]?$");
    private static final Pattern PAYEE_LABEL_ONLY_PAT = Pattern.compile(
            "^(?:收款人名称|收款户名|收款方户名|收款方名称|收款人全称|收款账户名称|收款账户名|收款账号户名|收款人户名|收方户名|收方名称|收款单位名称|收款单位|转入户名|转入账户|入账户名|贷方户名|对方户名|对方名称|对方单位|收款人|收款方|收款账户)[:：]?$");
    private static final Pattern PAYEE_ACC_PAT = Pattern.compile(
            "(?:收款人账号|收款账号|收款方账号|收方账号|收款银行账号|收款人账户|收款方账户|收款账户|转入账号|入账账号|贷方账号|对方账号|收款卡号)[:：\\s]+([0-9*＊\\s\\-]{8,36})");
    private static final Pattern GENERIC_NAME_PAT = Pattern.compile(
            "(?:户[ \\t]*名|账户名称|全称|名[ \\t]*称)[:： \\t]+([^\\r\\n]+)");
    private static final Pattern GENERIC_ACC_PAT = Pattern.compile(
            "(?:账[ \\t]*号|银行账号|卡号)[:： \\t]+([0-9*＊ \\-]{8,36})");
    private static final Pattern RECEIPT_AMT_PAT = Pattern.compile(
            "(?:交易金额|汇款金额|付款金额|支付金额|转账金额|本次付款金额|实付金额|小写金额|金额[（(]小写[）)]|小写|金\\s*额)[:：\\s]*(?:RMB|CNY|人民币)?\\s*[-+－]?\\s*[¥￥Y羊]?\\s*[-+－]?\\s*([0-9,]+(?:\\.[0-9]{1,2})?)");
    private static final Pattern YEN_AMT_PAT = Pattern.compile("(?:[-+－]?\\s*(?:[¥￥]|RMB|CNY|人民币)\\s*[-+－]?|[-－]|Y\\s*(?=[0-9]{1,3}(?:,[0-9]{3})+\\.[0-9]{2}))\\s*([0-9,]+\\.[0-9]{2})");
    private static final Pattern YUAN_AMT_PAT = Pattern.compile("(?<!\\d)([0-9,]+\\.[0-9]{2})\\s*元");
    private static final Pattern STATUS_AMT_PAT = Pattern.compile(
            "(?:转账成功|交易成功|汇款成功|付款成功|支付成功|网银支付|银行处理中|处理中|已受理|已汇出|交易完成|交易详情)[\\s\\S]{0,60}?[-+－]?\\s*[¥￥]?\\s*([0-9,]+\\.[0-9]{2})(?!\\d)");
    private static final Pattern CMB_ROLE_LINE_PAT = Pattern.compile("^(付|收)(?:[:：\\s]+(.+))?$");

    private static final Pattern INVOICE_BUYER_PAT = Pattern.compile(
            "购\\s*买\\s*方[\\s\\S]{0,80}?名\\s*称[:：\\s]+([^\\r\\n]+)");
    private static final Pattern INVOICE_SELLER_PAT = Pattern.compile(
            "销\\s*售\\s*方[\\s\\S]{0,80}?名\\s*称[:：\\s]+([^\\r\\n]+)");
    private static final Pattern INVOICE_NAME_LINE_PAT = Pattern.compile(
            "名\\s*称[:：\\s]+([^\\r\\n]+)");
    private static final Pattern INVOICE_TOTAL_PAT = Pattern.compile(
            "(?:价税合计|（小写）|\\(小写\\)|小写)[^\\r\\n0-9]{0,30}[¥￥]?\\s*([0-9,]+\\.[0-9]{2})");
    private static final Pattern INVOICE_NO_PAT = Pattern.compile(
            "(?:发票号码|号码)[:：\\s]*(\\d{8,20})");

    /** 清理 OCR 文本中中文字符之间的单个多余空格、全角金额分隔符与数字间多余空格，保留换行与双栏多空格分隔 */
    static String normalizeOcrText(String raw) {
        if (raw == null) return "";
        String s = raw.replace('\u00A0', ' ').replace('　', ' ');
        // 规范全角数字逗号/句点与金额小数点间意外空格（如 56，400.00 / 56,400 . 00）
        s = s.replaceAll("(\\d)，(\\d{3})", "$1,$2");
        s = s.replaceAll("(\\d)[．。](\\d{2})(?!\\d)", "$1.$2");
        s = s.replaceAll("([0-9,])[ \\t]*\\.[ \\t]*(\\d{2})(?!\\d)", "$1.$2");
        // 仅折叠相邻汉字间的单个空格（绝不跨换行，也保留 2+ 空格作为左右双栏分隔）
        s = s.replaceAll("([\\u4e00-\\u9fa5]) ([\\u4e00-\\u9fa5])", "$1$2");
        s = s.replaceAll("([\\u4e00-\\u9fa5]) ([\\u4e00-\\u9fa5])", "$1$2");
        // 折叠汉字与中文括号/冒号间的单个水平空格
        s = s.replaceAll("([\\u4e00-\\u9fa5]) ([（()）:：])", "$1$2");
        s = s.replaceAll("([（(]) ([\\u4e00-\\u9fa5])", "$1$2");
        s = s.replaceAll("([:：])[ \\t]+", "$1");
        return s;
    }

    static ExtractedFields parseReceiptText(String rawText, String method) {
        String text = normalizeOcrText(rawText);
        String payer = extractNamedFieldWithWrap(PAYER_NAME_PAT, text);
        String payee = extractNamedFieldWithWrap(PAYEE_NAME_PAT, text);
        String payeeAcc = normalizeAccountToken(firstGroup(PAYEE_ACC_PAT, text));

        // 兼容招商银行手机银行等 App「网银支付/转账详情」排版：上一行为企业全称，下一行为「付 1209****002」或「收 6600********」
        if (!StringUtils.hasText(payer) || !StringUtils.hasText(payee) || !StringUtils.hasText(payeeAcc)) {
            String[] lines = text.split("\\r?\\n");
            for (int i = 1; i < lines.length; i++) {
                Matcher rm = CMB_ROLE_LINE_PAT.matcher(lines[i].trim());
                if (!rm.matches()) continue;
                String role = rm.group(1);
                String tail = rm.group(2) == null ? "" : rm.group(2).trim();
                String prevEntity = findWrappedEntityAbove(lines, i - 1);
                if ("付".equals(role) && !StringUtils.hasText(payer) && StringUtils.hasText(prevEntity)) {
                    payer = prevEntity;
                } else if ("收".equals(role)) {
                    if (!StringUtils.hasText(payee) && StringUtils.hasText(prevEntity)
                            && !normName(prevEntity).equals(normName(payer))) {
                        payee = prevEntity;
                    }
                    if (!StringUtils.hasText(payeeAcc) && StringUtils.hasText(tail)) {
                        String tok = normalizeAccountToken(tail);
                        if (tok.length() >= 8) {
                            payeeAcc = tok;
                        }
                    }
                }
            }
        }

        // 兼容农行/招行/建行等手机银行回单截图：长企业名称因换行落在「收款方户名/付款方户名」标签的上一行或下一行
        if (!StringUtils.hasText(payer)) {
            payer = findAdjacentEntityName(text, PAYER_LABEL_ONLY_PAT, payee);
        }
        if (!StringUtils.hasText(payee)) {
            payee = findAdjacentEntityName(text, PAYEE_LABEL_ONLY_PAT, payer);
        }

        // 兜底：国内主流网银回单常采用左右双栏排版（「付款人 | 收款人」下各有一行「户名：...」「账号：...」）
        if (!StringUtils.hasText(payer) || !StringUtils.hasText(payee)) {
            List<String> genericNames = new ArrayList<>();
            Matcher m = GENERIC_NAME_PAT.matcher(text);
            while (m.find()) {
                String seg = m.group(1);
                for (String part : seg.split("(?:户[ \\t]*名|账户名称|全称|名[ \\t]*称)[:： \\t]+")) {
                    String c = cleanExtractedName(part);
                    if (StringUtils.hasText(c) && c.length() >= 4) {
                        genericNames.add(c);
                    }
                }
            }
            if (genericNames.size() >= 2) {
                if (!StringUtils.hasText(payer)) payer = genericNames.get(0);
                if (!StringUtils.hasText(payee)) payee = genericNames.get(1);
            }
        }
        if (!StringUtils.hasText(payeeAcc)) {
            List<String> genericAccs = new ArrayList<>();
            Matcher m = GENERIC_ACC_PAT.matcher(text);
            while (m.find()) {
                String tok = normalizeAccountToken(m.group(1));
                int digitLen = digitsOnly(tok).length();
                if (digitLen >= 8 && digitLen <= 30) {
                    genericAccs.add(tok);
                }
            }
            if (genericAccs.size() >= 2) {
                payeeAcc = genericAccs.get(1);
            } else if (genericAccs.size() == 1) {
                payeeAcc = genericAccs.get(0);
            }
        }

        BigDecimal amt = parseDecimal(firstGroup(RECEIPT_AMT_PAT, text));
        if (amt == null) {
            amt = parseDecimal(firstGroup(YEN_AMT_PAT, text));
        }
        if (amt == null) {
            amt = parseDecimal(firstGroup(YUAN_AMT_PAT, text));
        }
        if (amt == null) {
            amt = parseDecimal(firstGroup(STATUS_AMT_PAT, text));
        }
        if (amt == null) {
            amt = extractChineseUpperAmount(text);
        }
        return new ExtractedFields(payer, payee, payeeAcc, amt, null, null, null, null, null, null, method, null);
    }

    static ExtractedFields parseInvoiceText(String rawText, String method) {
        String text = normalizeOcrText(rawText);
        String buyer = null;
        String seller = null;

        // 处理数电票/专票常见的双栏同行排版：「名称：购买方公司   名称：销售方公司」
        Matcher nm = INVOICE_NAME_LINE_PAT.matcher(text);
        List<String> names = new ArrayList<>();
        while (nm.find()) {
            String segment = nm.group(1);
            String[] parts = segment.split("名\\s*称[:：\\s]+");
            for (String p : parts) {
                String cleaned = cleanExtractedName(p);
                if (StringUtils.hasText(cleaned) && cleaned.length() >= 3) {
                    names.add(cleaned);
                }
            }
        }

        String byBuyerBlock = cleanExtractedName(firstGroup(INVOICE_BUYER_PAT, text));
        String bySellerBlock = cleanExtractedName(firstGroup(INVOICE_SELLER_PAT, text));

        if (StringUtils.hasText(byBuyerBlock) && StringUtils.hasText(bySellerBlock)
                && !normName(byBuyerBlock).equals(normName(bySellerBlock))) {
            buyer = byBuyerBlock;
            seller = bySellerBlock;
        } else if (names.size() >= 2) {
            buyer = names.get(0);
            seller = names.get(1);
        } else {
            buyer = firstNonBlank(byBuyerBlock, names.isEmpty() ? null : names.get(0));
            seller = bySellerBlock;
        }

        BigDecimal total = parseDecimal(firstGroup(INVOICE_TOTAL_PAT, text));
        if (total == null) {
            // 兜底：取文档中最大的 ¥ 金额（价税合计通常为整张发票最大含税总额）
            Matcher ym = YEN_AMT_PAT.matcher(text);
            while (ym.find()) {
                BigDecimal v = parseDecimal(ym.group(1));
                if (v != null && (total == null || v.compareTo(total) > 0)) {
                    total = v;
                }
            }
        }
        String invoiceNo = firstGroup(INVOICE_NO_PAT, text);
        return new ExtractedFields(null, null, null, null, buyer, seller, total, invoiceNo, null, null, method, null);
    }

    /** 匹配常见中国主体名称后缀后紧粘的双栏竖排表头杂字（如「...有限公司收」「...有限公司|付」） */
    private static final Pattern CORP_SUFFIX_TRAILING_NOISE_PAT = Pattern.compile(
            "^(.{2,60}?(?:有限责任公司|股份有限公司|有限公司|集团有限公司|分公司|合伙企业|经营部|服务中心|商行|事务所|研究院|工作室|中心)(?:[（(][^）)]{1,16}[）)])?)(?:[|｜¦\\s]*(?:收款?人?|付款?人?|购买?方?|销售?方?|户名?|账号?|开户行?|纳税人.*|统一社会.*|[收付款人购买销售方户账税行|｜¦]))+$");

    /**
     * 手机银行/企业网银窄屏截图中长企业名称常在「有限公司」前折行（如「广东分享智联供应链管理有\n限公司」），
     * 命中标签后若当前行未以完整主体后缀结尾，自动向下一行拼接短续行片段。
     */
    private static String extractNamedFieldWithWrap(Pattern pat, String text) {
        if (!StringUtils.hasText(text)) return null;
        Matcher m = pat.matcher(text);
        if (!m.find()) return null;
        String first = cleanExtractedName(m.group(1));
        if (!StringUtils.hasText(first)) return null;
        if (endsWithCompleteEntitySuffix(first)) return first;
        int endPos = m.end();
        if (endPos < text.length()) {
            int nl = text.indexOf('\n', endPos);
            int nextStart = (nl >= 0) ? nl + 1 : endPos;
            if (nextStart < text.length()) {
                int nextEnd = text.indexOf('\n', nextStart);
                String nextLine = (nextEnd >= 0 ? text.substring(nextStart, nextEnd) : text.substring(nextStart)).trim();
                String cleanedNext = nextLine.replaceAll("[\\s|｜¦]+", "");
                if (!cleanedNext.isEmpty() && cleanedNext.length() <= 14
                        && !cleanedNext.matches(".*(?:账号|卡号|开户行|金额|时间|日期|流水|附言|摘要|备注|成功|回单|余额|手续费).*")
                        && !cleanedNext.matches(".*\\d{4,}.*")) {
                    String joined = cleanExtractedName(first + cleanedNext);
                    if (StringUtils.hasText(joined) && endsWithCompleteEntitySuffix(joined)) {
                        return joined;
                    }
                }
            }
        }
        return first;
    }

    private static boolean endsWithCompleteEntitySuffix(String s) {
        if (!StringUtils.hasText(s)) return false;
        return s.endsWith("有限公司") || s.endsWith("股份有限公司") || s.endsWith("有限责任公司")
                || s.endsWith("分公司") || s.endsWith("合伙企业") || s.endsWith("经营部")
                || s.endsWith("服务中心") || s.endsWith("商行") || s.endsWith("事务所")
                || s.endsWith("研究院") || s.endsWith("工作室") || s.endsWith("中心");
    }

    /**
     * 基于 OCR 原文的安全兜底恢复（绝不编造任何未出现在图中的内容）：
     * 当银行截图使用非常规排版/折行/省略标签导致正则漏提时，仅在去空白 OCR 原文中**原样出现**候选通知单的
     * 完整企业名称、完整/掩码收款账号或独立精确金额时补齐缺失项；仍交由 evaluateReceipt 执行四项严格核对。
     */
    static ExtractedFields recoverReceiptFromCandidates(String rawText, List<NoticeCandidate> candidates, ExtractedFields ex) {
        if (!StringUtils.hasText(rawText) || candidates == null || candidates.isEmpty()) return ex;
        String compact = normName(rawText);
        if (compact.length() < 8) return ex;
        String payer = ex == null ? null : ex.payerName();
        String payee = ex == null ? null : ex.payeeName();
        String payeeAcc = ex == null ? null : ex.payeeAccount();
        BigDecimal amount = ex == null ? null : ex.amount();

        // 若已提取的付款人/收款人未命中任何候选（多为长名称折行截断），检查原文是否完整包含某候选名称
        final String origPayer = payer;
        boolean payerHitsAny = StringUtils.hasText(origPayer) && candidates.stream().anyMatch(c -> nameMatches(c.tenantName(), origPayer));
        if (!payerHitsAny) {
            List<String> matchedTenants = candidates.stream()
                    .map(NoticeCandidate::tenantName)
                    .filter(StringUtils::hasText)
                    .map(String::trim)
                    .distinct()
                    .filter(name -> compact.contains(normName(name)))
                    .toList();
            if (matchedTenants.size() == 1) {
                payer = matchedTenants.get(0);
            }
        }

        final String origPayee = payee;
        boolean payeeHitsAny = StringUtils.hasText(origPayee) && candidates.stream().anyMatch(c -> payeeNameMatches(c.expectedPayeeName(), origPayee));
        if (!payeeHitsAny) {
            final String curPayerNorm = normName(payer);
            List<String> matchedPayees = candidates.stream()
                    .map(NoticeCandidate::expectedPayeeName)
                    .filter(StringUtils::hasText)
                    .map(String::trim)
                    .distinct()
                    .filter(name -> !normName(name).equals(curPayerNorm) && compact.contains(normName(name)))
                    .toList();
            if (matchedPayees.size() == 1) {
                payee = matchedPayees.get(0);
            }
        }

        final String origPayeeAcc = payeeAcc;
        boolean accHitsAny = StringUtils.hasText(origPayeeAcc) && candidates.stream().anyMatch(c -> accountMatches(c.expectedAccountsDigits(), origPayeeAcc));
        if (!accHitsAny) {
            String rawNoSep = rawText.replaceAll("[ \\t\\-]", "");
            List<String> matchedAccs = candidates.stream()
                    .flatMap(c -> c.expectedAccountsDigits().stream())
                    .distinct()
                    .filter(acc -> acc.length() >= 10 && rawNoSep.contains(acc))
                    .toList();
            if (matchedAccs.size() == 1) {
                payeeAcc = matchedAccs.get(0);
            } else {
                // 检查截图中是否存在掩码账号（如 4405****0277 或 招行APP 6600********）
                Matcher masked = Pattern.compile("(?<!\\d)(\\d{4,10}[*＊]{2,14}\\d{0,8})(?!\\d)").matcher(rawNoSep);
                while (masked.find()) {
                    String tok = masked.group(1).replace('＊', '*');
                    if (candidates.stream().anyMatch(c -> accountMatches(c.expectedAccountsDigits(), tok))) {
                        payeeAcc = tok;
                        break;
                    }
                }
            }
        }

        if (amount == null) {
            // 仅当未提取到任何金额时，从原文本独立出现的带两位小数金额中匹配唯一候选金额（绝不覆盖已识别金额）
            String normalizedText = normalizeOcrText(rawText);
            List<BigDecimal> literalAmts = new ArrayList<>();
            Matcher m = Pattern.compile("(?<!\\d)([0-9]{1,3}(?:,[0-9]{3})+\\.[0-9]{2}|[0-9]+\\.[0-9]{2})(?!\\d)").matcher(normalizedText);
            while (m.find()) {
                BigDecimal v = parseDecimal(m.group(1));
                if (v != null && v.signum() > 0) literalAmts.add(v);
            }
            if (literalAmts.size() == 1) {
                amount = literalAmts.get(0);
            } else if (literalAmts.size() > 1) {
                List<BigDecimal> hits = literalAmts.stream()
                        .distinct()
                        .filter(v -> candidates.stream().anyMatch(c -> c.totalDue() != null && scale2(c.totalDue()).compareTo(v) == 0))
                        .toList();
                if (hits.size() == 1) {
                    amount = hits.get(0);
                }
            }
        }

        if (ex == null && !StringUtils.hasText(payer) && !StringUtils.hasText(payee) && !StringUtils.hasText(payeeAcc) && amount == null) {
            return null;
        }
        return new ExtractedFields(
                payer, payee, payeeAcc, amount,
                ex == null ? null : ex.buyerName(),
                ex == null ? null : ex.sellerName(),
                ex == null ? null : ex.taxInclusiveAmount(),
                ex == null ? null : ex.invoiceNo(),
                ex == null ? null : ex.billingPeriod(),
                ex == null ? null : ex.docDate(),
                ex == null ? "OCR_RECOVERED" : ex.sourceMethod(),
                ex == null ? null : ex.diagnostic()
        );
    }

    static ExtractedFields recoverInvoiceFromCandidates(String rawText, List<NoticeCandidate> candidates, ExtractedFields ex) {
        if (!StringUtils.hasText(rawText) || candidates == null || candidates.isEmpty()) return ex;
        String compact = normName(rawText);
        if (compact.length() < 8) return ex;
        String buyer = ex == null ? null : ex.buyerName();
        String seller = ex == null ? null : ex.sellerName();
        final String origBuyer = buyer;
        boolean buyerHits = StringUtils.hasText(origBuyer) && candidates.stream().anyMatch(c -> nameMatches(c.tenantName(), origBuyer));
        if (!buyerHits) {
            List<String> matched = candidates.stream()
                    .map(NoticeCandidate::tenantName).filter(StringUtils::hasText).map(String::trim).distinct()
                    .filter(name -> compact.contains(normName(name))).toList();
            if (matched.size() == 1) buyer = matched.get(0);
        }
        boolean sellerHits = StringUtils.hasText(seller) && isAllowedIssuer(seller);
        if (!sellerHits) {
            final String curBuyerNorm = normName(buyer);
            List<String> matched = candidates.stream()
                    .map(NoticeCandidate::expectedPayeeName).filter(StringUtils::hasText).map(String::trim).distinct()
                    .filter(name -> !normName(name).equals(curBuyerNorm) && compact.contains(normName(name))).toList();
            if (matched.size() == 1) seller = matched.get(0);
        }
        if (ex == null) return null;
        return new ExtractedFields(
                ex.payerName(), ex.payeeName(), ex.payeeAccount(), ex.amount(),
                buyer, seller, ex.taxInclusiveAmount(), ex.invoiceNo(),
                ex.billingPeriod(), ex.docDate(), ex.sourceMethod(), ex.diagnostic()
        );
    }

    static String normalizeAccountToken(String raw) {
        if (!StringUtils.hasText(raw)) return "";
        String s = raw.replace('＊', '*').replaceAll("[^0-9*]", "");
        return s;
    }

    static boolean accountMatches(Set<String> expectedAccountsDigits, String actualRaw) {
        if (expectedAccountsDigits == null || expectedAccountsDigits.isEmpty() || !StringUtils.hasText(actualRaw)) {
            return false;
        }
        String tok = normalizeAccountToken(actualRaw);
        if (!tok.contains("*")) {
            return tok.length() >= 8 && expectedAccountsDigits.contains(tok);
        }
        // 兼容手机银行截图掩码账号：
        // 1) 首尾均保留（如 4405****0277）：要求首尾各至少 4 位数字严格匹配
        // 2) 招行/网银尾部全脱敏（如 6600********）：要求前缀至少 4 位数字且掩码星号至少 4 个，匹配账号前缀
        int firstStar = tok.indexOf('*');
        int lastStar = tok.lastIndexOf('*');
        int starCount = 0;
        for (int i = 0; i < tok.length(); i++) {
            if (tok.charAt(i) == '*') starCount++;
        }
        String prefix = digitsOnly(tok.substring(0, firstStar));
        String suffix = digitsOnly(tok.substring(lastStar + 1));
        if (prefix.length() < 4) return false;
        if (suffix.isEmpty()) {
            if (starCount < 4) return false;
            return expectedAccountsDigits.stream()
                    .anyMatch(exp -> exp.length() >= prefix.length() + 4 && exp.startsWith(prefix));
        }
        if (suffix.length() < 4) return false;
        return expectedAccountsDigits.stream()
                .anyMatch(exp -> exp.length() >= prefix.length() + suffix.length()
                        && exp.startsWith(prefix) && exp.endsWith(suffix));
    }

    /** 查找上一行（最多向上拼接 2 行折行）是否构成完整企业主体名称 */
    private static String findWrappedEntityAbove(String[] lines, int idx) {
        if (idx < 0 || idx >= lines.length) return null;
        String cur = cleanExtractedName(lines[idx]);
        if (looksLikeEntityName(cur)) return cur;
        if (idx - 1 >= 0) {
            String prev = cleanExtractedName(lines[idx - 1]);
            String combined = cleanExtractedName((prev == null ? "" : prev) + lines[idx].trim().replaceAll("[\\s|｜¦]+", ""));
            if (looksLikeEntityName(combined)) return combined;
        }
        return null;
    }

    /** 兜底从大写金额（如「伍万陆仟肆佰元整」）解析数字金额 */
    static BigDecimal extractChineseUpperAmount(String text) {
        if (!StringUtils.hasText(text)) return null;
        Matcher m = Pattern.compile("([零壹贰叁肆伍陆柒捌玖拾佰仟万亿两]+[元圆](?:[零壹贰叁肆伍陆柒捌玖]+角)?(?:[零壹贰叁肆伍陆柒捌玖]+分)?整?)")
                .matcher(text);
        if (!m.find()) return null;
        return parseChineseUpperNumber(m.group(1));
    }

    private static BigDecimal parseChineseUpperNumber(String raw) {
        if (!StringUtils.hasText(raw)) return null;
        try {
            String s = raw.replace("整", "").replace('圆', '元').trim();
            int yuanIdx = s.indexOf('元');
            String intPart = yuanIdx >= 0 ? s.substring(0, yuanIdx) : s;
            String decPart = yuanIdx >= 0 && yuanIdx + 1 < s.length() ? s.substring(yuanIdx + 1) : "";

            long total = 0L;
            long section = 0L;
            long curDigit = 0L;
            for (int i = 0; i < intPart.length(); i++) {
                char ch = intPart.charAt(i);
                int val = cnDigitValue(ch);
                if (val >= 0) {
                    curDigit = val;
                } else if (ch == '拾') {
                    section += (curDigit == 0 ? 1 : curDigit) * 10L;
                    curDigit = 0L;
                } else if (ch == '佰') {
                    section += curDigit * 100L;
                    curDigit = 0L;
                } else if (ch == '仟') {
                    section += curDigit * 1000L;
                    curDigit = 0L;
                } else if (ch == '万') {
                    section += curDigit;
                    total += (section == 0 ? 1 : section) * 10000L;
                    section = 0L;
                    curDigit = 0L;
                } else if (ch == '亿') {
                    section += curDigit;
                    total += (section == 0 ? 1 : section) * 100000000L;
                    section = 0L;
                    curDigit = 0L;
                }
            }
            total += section + curDigit;

            long cents = 0L;
            for (int i = 0; i < decPart.length(); i++) {
                char ch = decPart.charAt(i);
                int val = cnDigitValue(ch);
                if (val >= 0) {
                    if (i + 1 < decPart.length()) {
                        char unit = decPart.charAt(i + 1);
                        if (unit == '角') { cents += val * 10L; i++; }
                        else if (unit == '分') { cents += val; i++; }
                    }
                }
            }
            BigDecimal result = BigDecimal.valueOf(total).add(BigDecimal.valueOf(cents, 2)).setScale(2, RoundingMode.HALF_UP);
            return result.signum() > 0 ? result : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static int cnDigitValue(char ch) {
        return switch (ch) {
            case '零' -> 0;
            case '壹' -> 1;
            case '贰', '两' -> 2;
            case '叁' -> 3;
            case '肆' -> 4;
            case '伍' -> 5;
            case '陆' -> 6;
            case '柒' -> 7;
            case '捌' -> 8;
            case '玖' -> 9;
            default -> -1;
        };
    }

    private static String formatActualAccount(String raw) {
        String tok = normalizeAccountToken(raw);
        return StringUtils.hasText(tok) ? tok : "(未识别)";
    }

    /** 当银行回单标签独占一行（如农行企业掌银「收款方户名」）时，从相邻上下行寻找企业名称 */
    private static String findAdjacentEntityName(String text, Pattern labelOnlyPat, String excludeName) {
        if (!StringUtils.hasText(text)) return null;
        String[] lines = text.split("\\r?\\n");
        String normExclude = normName(excludeName);
        for (int i = 0; i < lines.length; i++) {
            String cur = lines[i].trim();
            if (!labelOnlyPat.matcher(cur).matches()) continue;
            // 优先查下一行，再查上一行（手机回单右栏长户名常因折行略偏上或略偏下）
            int[] offsets = {1, -1, 2, -2};
            for (int off : offsets) {
                int idx = i + off;
                if (idx < 0 || idx >= lines.length) continue;
                String cand = cleanExtractedName(lines[idx]);
                if (looksLikeEntityName(cand) && (normExclude.isEmpty() || !normName(cand).equals(normExclude))) {
                    return cand;
                }
            }
        }
        return null;
    }

    private static boolean looksLikeEntityName(String s) {
        if (!StringUtils.hasText(s) || s.length() < 4 || s.length() > 60) return false;
        if (s.matches(".*\\d{5,}.*")) return false;
        if (s.contains("银行") || s.contains("交易成功") || s.contains("电子回单") || s.contains("转账")
                || s.contains("户名") || s.contains("账号") || s.contains("金额") || s.contains("时间")
                || s.contains("二维码") || s.contains("掌银")) {
            return false;
        }
        return s.contains("公司") || s.contains("中心") || s.contains("经营部") || s.contains("商行")
                || s.contains("企业") || s.contains("事务所") || s.contains("研究院") || s.contains("工作室")
                || s.contains("工厂");
    }

    static String cleanExtractedName(String raw) {
        if (!StringUtils.hasText(raw)) return null;
        String s = raw.trim();
        // 清理首尾表格边框/括号噪声符号
        s = s.replaceAll("^[|｜¦\\[\\]【】\\s:：]+", "").replaceAll("[|｜¦\\[\\]【】\\s]+$", "");
        // 截断同一行后续标签（如「收款人名称：」「户名：」「销售方信息」「纳税人识别号：」「账号：」「开户行：」）
        s = s.replaceFirst("[ \\t]+(?:收款人|付款人|收款方|付款方|收方|付方|购方|销方|买方|卖方|户名|账户名称|纳税人识别号|统一社会信用代码|账号|开户行|开户银行|银行账号|销售方|购买方|名称|税号|金额|币种|摘要|用途|备注|附言).*$", "");
        s = s.replaceFirst("(?:收款人名称|收款户名|户名|销售方信息|销售方|购买方信息|购买方|纳税人识别号|统一社会信用代码|开户行|账号)[:：]?.*$", "");
        // 截断双栏回单/发票中间竖排表头残字（如「广州好易点数字服务有限公司 收」「... 付」「... 收 款」）
        s = s.replaceFirst("[ \\t]+(?:收|付|款|人|购|买|销|售|方|户|名|账|号|税|行|金|额)(?:[ \\t]+(?:收|付|款|人|购|买|销|售|方|户|名|账|号|税|行|金|额))*$", "");
        // 截断无空格紧粘在企业标准后缀后面的竖排表头残字（如「广州好易点数字服务有限公司收」）
        Matcher m = CORP_SUFFIX_TRAILING_NOISE_PAT.matcher(s);
        if (m.matches()) {
            s = m.group(1);
        }
        s = s.replaceAll("[|｜¦\\s]+$", "").trim();
        if (s.length() < 3 || "收款人".equals(s) || "付款人".equals(s)) return null;
        return s;
    }

    static String extractPayeeNameFromAccountText(String accountText) {
        if (!StringUtils.hasText(accountText)) return "";
        Matcher m = Pattern.compile("(?:户名|收款单位|账户名称|开户名称|单位名称)[:：\\s]+([^\\r\\n/，,]+)").matcher(accountText);
        if (m.find()) {
            return cleanExtractedName(m.group(1));
        }
        for (String line : accountText.split("[\\r\\n/]+")) {
            String t = line.trim();
            if (t.contains("有限公司") || t.contains("昌记") || t.contains("数智云仓")) {
                return cleanExtractedName(t);
            }
        }
        return "";
    }

    static Set<String> extractAccountNumbers(String text) {
        Set<String> set = new LinkedHashSet<>();
        if (!StringUtils.hasText(text)) return set;
        Matcher m = Pattern.compile("(?<!\\d)(?:\\d[\\s\\-]?){10,30}(?!\\d)").matcher(text);
        while (m.find()) {
            String d = digitsOnly(m.group());
            if (d.length() >= 10 && d.length() <= 30) {
                set.add(d);
            }
        }
        return set;
    }

    static boolean nameMatches(String expected, String actual) {
        String e = normName(expected);
        String a = normName(actual);
        return !e.isEmpty() && e.equals(a);
    }

    static boolean payeeNameMatches(String expected, String actual) {
        String e = normName(expected);
        String a = normName(actual);
        if (e.isEmpty() || a.isEmpty()) return false;
        return e.equals(a);
    }

    static boolean isAllowedIssuer(String sellerName) {
        String s = normName(sellerName);
        if (s.isEmpty()) return false;
        return s.contains("数智云仓") || s.contains("昌记");
    }

    static String normName(String s) {
        if (s == null) return "";
        return s.trim()
                .replace('（', '(')
                .replace('）', ')')
                .replaceAll("[\\s　]+", "");
    }

    static String digitsOnly(String s) {
        return s == null ? "" : s.replaceAll("\\D+", "");
    }

    private static BigDecimal parseDecimal(String s) {
        if (!StringUtils.hasText(s)) return null;
        try {
            return new BigDecimal(s.replace(",", "").trim()).setScale(2, RoundingMode.HALF_UP);
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal scale2(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String firstGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String firstNonBlank(String... arr) {
        for (String s : arr) {
            if (StringUtils.hasText(s)) return s.trim();
        }
        return "";
    }

    private static String nvl(String s) {
        return StringUtils.hasText(s) ? s.trim() : "(未识别)";
    }

    private static String jsonStr(JsonNode j, String key) {
        JsonNode n = j.path(key);
        if (n.isMissingNode() || n.isNull()) return null;
        String v = n.asText("").trim();
        return v.isEmpty() || "null".equalsIgnoreCase(v) ? null : v;
    }

    private String readOverrideField(String json, String key) {
        if (!StringUtils.hasText(json)) return "";
        try {
            JsonNode n = objectMapper.readTree(json).path(key);
            return n.isMissingNode() || n.isNull() ? "" : n.asText("");
        } catch (Exception e) {
            return "";
        }
    }

    /** 基于已读取字节数组的可重复落盘 MultipartFile，避免部分容器上 getBytes() 后 transferTo() 流耗尽报错 */
    private static final class InMemoryMultipartFile implements MultipartFile {
        private final String name;
        private final String originalFilename;
        private final String contentType;
        private final byte[] content;

        private InMemoryMultipartFile(String name, String originalFilename, String contentType, byte[] content) {
            this.name = name == null ? "file" : name;
            this.originalFilename = originalFilename;
            this.contentType = contentType;
            this.content = content == null ? new byte[0] : content;
        }

        @Override public String getName() { return name; }
        @Override public String getOriginalFilename() { return originalFilename; }
        @Override public String getContentType() { return contentType; }
        @Override public boolean isEmpty() { return content.length == 0; }
        @Override public long getSize() { return content.length; }
        @Override public byte[] getBytes() { return content; }
        @Override public java.io.InputStream getInputStream() { return new ByteArrayInputStream(content); }
        @Override public void transferTo(java.io.File dest) throws java.io.IOException {
            java.nio.file.Files.write(dest.toPath(), content);
        }
    }
}
