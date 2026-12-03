package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceInbox;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.mapper.EngDingtalkInvoiceInboxMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.service.NoticeDocumentAiService.CrossPeriodCandidateView;
import com.zhyq.park.energy.service.NoticeDocumentAiService.CrossPeriodInvoiceResult;
import com.zhyq.park.energy.service.NoticeDocumentAiService.ExtractedFields;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 方案A：钉钉自动收票收件箱 & 跨账期智能归档服务。
 * - 接收来自钉钉 Stream 机器人（群聊 @机器人 / 单聊直发）或本地测试上传的发票原件；
 * - 自动嗅探真实扩展名（PDF/OFD/JPG/PNG/WEBP）并暂存至 sys_file；
 * - 调用 NoticeDocumentAiService.matchInvoiceAcrossAllPeriods 在全系统所有账期的「未开票单据池」中核对归档；
 * - 唯一命中直接入库并标记「已开票」；多账期重单支持在钉钉群直接回复 1/2/3 或在收件箱界面一键绑定。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DingTalkInvoiceInboxService {

    public static final String BIZ_TYPE_INBOX = "DINGTALK_INVOICE_INBOX";
    public static final String STATUS_AUTO_ARCHIVED = "AUTO_ARCHIVED";
    public static final String STATUS_AMBIGUOUS = "AMBIGUOUS";
    public static final String STATUS_PENDING_REVIEW = "PENDING_REVIEW";
    public static final String STATUS_MANUAL_BOUND = "MANUAL_BOUND";
    public static final String STATUS_IGNORED = "IGNORED";

    private static final Pattern CHOICE_PATTERN = Pattern.compile("^(?:选|选择|回复|确认|绑定|#)?\\s*([1-9])\\s*$");

    private final EngDingtalkInvoiceInboxMapper inboxMapper;
    private final NoticeDocumentAiService aiService;
    private final LeaseFeeNoticeMapper leaseNoticeMapper;
    private final FeeNoticeMapper feeNoticeMapper;
    private final LeaseFeePaymentService leaseFeePayments;
    private final FeeNoticePaymentService feeNoticePayments;
    private final FileStorageService storageService;
    private final SysFileMapper sysFileMapper;
    private final ObjectMapper objectMapper;

    public record IncomingInvoiceRequest(
            String msgId,
            String conversationId,
            String conversationTitle,
            String senderNick,
            String senderStaffId,
            String sessionWebhook,
            String sourceType,
            String originalFileName,
            String contentType,
            byte[] bytes,
            String messageHint
    ) {}

    public record ProcessOutcome(
            EngDingtalkInvoiceInbox inbox,
            boolean duplicateSkipped,
            String replyTitle,
            String replyMarkdown
    ) {}

    public record ReplyOutcome(
            boolean handled,
            EngDingtalkInvoiceInbox inbox,
            String replyTitle,
            String replyMarkdown
    ) {}

    @Transactional(rollbackFor = Exception.class)
    public ProcessOutcome processIncomingInvoice(IncomingInvoiceRequest req) {
        if (req == null || req.bytes() == null || req.bytes().length == 0) {
            throw new BizException("收到的发票文件为空");
        }
        // 幂等去重（防止钉钉 Stream 重试导致同一条消息重复入库）
        if (StringUtils.hasText(req.msgId())) {
            EngDingtalkInvoiceInbox existed = inboxMapper.selectOne(new LambdaQueryWrapper<EngDingtalkInvoiceInbox>()
                    .eq(EngDingtalkInvoiceInbox::getMsgId, req.msgId().trim())
                    .last("LIMIT 1"));
            if (existed != null) {
                return new ProcessOutcome(existed, true, "发票已处理", buildReplyMarkdown(existed, parseCandidates(existed.getCandidatesJson())));
            }
        }

        String normalizedName = ensureValidFileName(req.originalFileName(), req.bytes());
        String contentType = resolveContentType(normalizedName, req.contentType());

        // 1. 暂存原件到 sys_file（便于预览与后续一键绑定，无需重复下载）
        MultipartFile stagedMultipart = aiService.createInMemoryFile(normalizedName, contentType, req.bytes());
        FileStorageService.StoredResult stored = storageService.store(stagedMultipart);
        SysFile stagedFile = new SysFile();
        stagedFile.setBizType(BIZ_TYPE_INBOX);
        stagedFile.setBizId(0L);
        stagedFile.setOriginalName(normalizedName);
        stagedFile.setStorePath(stored.storePath());
        stagedFile.setUrl(stored.url());
        stagedFile.setExt(stored.ext());
        stagedFile.setContentType(stored.contentType());
        stagedFile.setFileSize(stored.size());
        sysFileMapper.insert(stagedFile);

        // 2. 跨账期「未开票池」AI 自动核对与归档
        CrossPeriodInvoiceResult match = aiService.matchInvoiceAcrossAllPeriods(
                req.bytes(), normalizedName, contentType, req.messageHint());

        // 3. 记录收件箱流水
        EngDingtalkInvoiceInbox row = new EngDingtalkInvoiceInbox();
        row.setMsgId(safe(req.msgId()));
        row.setConversationId(safe(req.conversationId()));
        row.setConversationTitle(safe(req.conversationTitle()));
        row.setSenderNick(safe(req.senderNick()));
        row.setSenderStaffId(safe(req.senderStaffId()));
        row.setSessionWebhook(safe(req.sessionWebhook()));
        row.setSourceType(StringUtils.hasText(req.sourceType()) ? req.sourceType().trim() : "DINGTALK_STREAM");
        row.setOriginalFileName(normalizedName);
        row.setStagedFileId(stagedFile.getId());
        row.setMessageHint(truncate(safe(req.messageHint()), 480));

        ExtractedFields ex = match.extracted();
        if (ex != null) {
            row.setExtractedBuyer(truncate(safe(ex.buyerName()), 190));
            row.setExtractedSeller(truncate(safe(ex.sellerName()), 190));
            row.setExtractedAmount(ex.taxInclusiveAmount());
            row.setExtractedInvoiceNo(truncate(safe(ex.invoiceNo()), 95));
            row.setSourceMethod(truncate(safe(ex.sourceMethod()), 60));
        }
        row.setExtractedPeriod(truncate(safe(match.effectivePeriodHint()), 30));
        row.setMatchStatus(match.status());
        row.setMatchedMode(safe(match.mode()));
        row.setMatchedNoticeId(match.matchedNoticeId());
        row.setMatchedNoticeNo(safe(match.matchedNoticeNo()));
        row.setMatchedPeriod(safe(match.matchedPeriod()));
        row.setMatchedTenantName(truncate(safe(match.matchedTenantName()), 190));
        row.setMatchedCategory(truncate(safe(match.matchedCategory()), 60));
        row.setArchivedFileId(match.archivedFileId());
        row.setCandidatesJson(toJson(match.candidates()));
        row.setReason(truncate(safe(match.reason()), 480));
        inboxMapper.insert(row);

        // 回写 sys_file.bizId = inbox.id
        stagedFile.setBizId(row.getId());
        sysFileMapper.updateById(stagedFile);

        String title = STATUS_AUTO_ARCHIVED.equals(row.getMatchStatus())
                ? "✅ 发票已自动归档"
                : (STATUS_AMBIGUOUS.equals(row.getMatchStatus()) ? "⚠️ 请确认发票归属账期" : "⚠️ 发票待人工核对");
        return new ProcessOutcome(row, false, title, buildReplyMarkdown(row, match.candidates()));
    }

    /**
     * 处理群聊/单聊中的数字确认回复（如 "1" / "2"），用于快速解决 AMBIGUOUS 多账期重单。
     */
    @Transactional(rollbackFor = Exception.class)
    public ReplyOutcome handleDisambiguationReply(
            String conversationId,
            String senderStaffId,
            String senderNick,
            String rawText) {
        Integer choice = parseChoiceNumber(rawText);
        if (choice == null) {
            return new ReplyOutcome(false, null, null, null);
        }
        List<EngDingtalkInvoiceInbox> pending = inboxMapper.selectList(
                new LambdaQueryWrapper<EngDingtalkInvoiceInbox>()
                        .eq(EngDingtalkInvoiceInbox::getMatchStatus, STATUS_AMBIGUOUS)
                        .eq(StringUtils.hasText(conversationId), EngDingtalkInvoiceInbox::getConversationId, conversationId)
                        .orderByDesc(EngDingtalkInvoiceInbox::getId)
                        .last("LIMIT 10"));
        if (pending.isEmpty()) {
            return new ReplyOutcome(false, null, null, null);
        }
        EngDingtalkInvoiceInbox target = pending.stream()
                .filter(p -> StringUtils.hasText(senderStaffId) && senderStaffId.equals(p.getSenderStaffId()))
                .findFirst()
                .orElse(pending.get(0));

        List<CrossPeriodCandidateView> candidates = parseCandidates(target.getCandidatesJson());
        if (choice < 1 || choice > candidates.size()) {
            String md = "### ⚠️ 序号超出范围\n\n当前待确认发票共有 **" + candidates.size()
                    + "** 个候选通知单，请回复 `1` ~ `" + candidates.size() + "` 之间的数字。";
            return new ReplyOutcome(true, target, "序号超出范围", md);
        }

        CrossPeriodCandidateView picked = candidates.get(choice - 1);
        EngDingtalkInvoiceInbox bound = bindInboxItem(target.getId(), picked.mode(), picked.noticeId());
        String md = "### ✅ 已按您的选择归档发票\n\n"
                + "- **确认人**：" + (StringUtils.hasText(senderNick) ? senderNick.trim() : "群成员") + "\n"
                + "- **归属账期**：**" + safe(bound.getMatchedPeriod()) + "**\n"
                + "- **费用类型**：" + safe(bound.getMatchedCategory()) + "\n"
                + "- **租户名称**：" + safe(bound.getMatchedTenantName()) + "\n"
                + "- **通知单号**：" + safe(bound.getMatchedNoticeNo()) + "\n"
                + "- **开票状态**：已自动更新为 **已开票**\n";
        return new ReplyOutcome(true, bound, "✅ 发票已确认归档", md);
    }

    /** 在系统界面或群内数字回复时，将暂存原件一键绑定归档至目标通知单 */
    @Transactional(rollbackFor = Exception.class)
    public EngDingtalkInvoiceInbox bindInboxItem(Long inboxId, String mode, Long noticeId) {
        if (inboxId == null || noticeId == null || noticeId <= 0) {
            throw new BizException("请选择要绑定的收票记录和目标缴费通知单");
        }
        EngDingtalkInvoiceInbox inbox = inboxMapper.selectById(inboxId);
        if (inbox == null) {
            throw new BizException(404, "收票记录不存在");
        }
        if (inbox.getStagedFileId() == null) {
            throw new BizException("该收票记录缺少暂存原件，无法绑定");
        }
        SysFile staged = sysFileMapper.selectById(inbox.getStagedFileId());
        if (staged == null) {
            throw new BizException("暂存的发票原件文件不存在或已被清理");
        }
        byte[] bytes;
        try {
            Path path = storageService.resolveExisting(staged.getStorePath());
            bytes = Files.readAllBytes(path);
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("读取暂存发票原件失败: " + e.getMessage());
        }

        String normMode = NoticeDocumentAiService.MODE_LEASE.equalsIgnoreCase(mode)
                ? NoticeDocumentAiService.MODE_LEASE : NoticeDocumentAiService.MODE_UTILITY;
        String noticeNo;
        String tenantName;
        String category;
        String periodText;
        BigDecimal fallbackAmount;
        if (NoticeDocumentAiService.MODE_LEASE.equals(normMode)) {
            LeaseFeeNotice n = leaseNoticeMapper.selectById(noticeId);
            if (n == null) throw new BizException(404, "目标租金/物业管理费通知单不存在");
            noticeNo = n.getNoticeNo();
            tenantName = n.getTenantName();
            category = "RENT".equalsIgnoreCase(n.getFeeCategory()) ? "租金" : "物业管理费";
            periodText = n.getPeriod();
            fallbackAmount = n.getTotalDue();
        } else {
            FeeNotice n = feeNoticeMapper.selectById(noticeId);
            if (n == null) throw new BizException(404, "目标水电/垃圾费通知单不存在");
            noticeNo = n.getNoticeNo();
            tenantName = n.getTenantName();
            category = "水电/垃圾费";
            periodText = n.getPeriod();
            fallbackAmount = n.getTotalDue();
        }

        BigDecimal amt = inbox.getExtractedAmount() != null ? inbox.getExtractedAmount() : fallbackAmount;
        String stdName = aiService.buildStandardInvoiceFileName(periodText, tenantName, category, amt, inbox.getOriginalFileName());
        MultipartFile mf = aiService.createInMemoryFile(stdName, staged.getContentType(), bytes);

        SysFile archived = NoticeDocumentAiService.MODE_LEASE.equals(normMode)
                ? leaseFeePayments.uploadInvoice(mf, noticeId, stdName)
                : feeNoticePayments.uploadInvoice(mf, noticeId, stdName);
        if (NoticeDocumentAiService.MODE_LEASE.equals(normMode)) {
            leaseFeePayments.updateInvoiceStatus(noticeId, 1);
        } else {
            feeNoticePayments.updateInvoiceStatus(noticeId, 1);
        }

        inbox.setMatchStatus(STATUS_MANUAL_BOUND);
        inbox.setMatchedMode(normMode);
        inbox.setMatchedNoticeId(noticeId);
        inbox.setMatchedNoticeNo(safe(noticeNo));
        inbox.setMatchedPeriod(safe(periodText));
        inbox.setMatchedTenantName(truncate(safe(tenantName), 190));
        inbox.setMatchedCategory(category);
        inbox.setArchivedFileId(archived != null ? archived.getId() : null);
        inbox.setReason("已人工确认并归档至【" + safe(periodText) + " " + category + " · " + safe(noticeNo) + "】，开票状态已更新为「已开票」");
        inboxMapper.updateById(inbox);
        return inboxMapper.selectById(inbox.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public EngDingtalkInvoiceInbox ignoreInboxItem(Long inboxId) {
        EngDingtalkInvoiceInbox inbox = inboxMapper.selectById(inboxId);
        if (inbox == null) throw new BizException(404, "收票记录不存在");
        inbox.setMatchStatus(STATUS_IGNORED);
        inbox.setReason("已人工标记忽略（不归档）");
        inboxMapper.updateById(inbox);
        return inboxMapper.selectById(inbox.getId());
    }

    public List<Map<String, Object>> listInbox(String status) {
        LambdaQueryWrapper<EngDingtalkInvoiceInbox> qw = new LambdaQueryWrapper<EngDingtalkInvoiceInbox>()
                .orderByDesc(EngDingtalkInvoiceInbox::getId)
                .last("LIMIT 120");
        if (StringUtils.hasText(status) && !"ALL".equalsIgnoreCase(status.trim())) {
            if ("PENDING".equalsIgnoreCase(status.trim())) {
                qw.in(EngDingtalkInvoiceInbox::getMatchStatus, List.of(STATUS_AMBIGUOUS, STATUS_PENDING_REVIEW));
            } else {
                qw.eq(EngDingtalkInvoiceInbox::getMatchStatus, status.trim().toUpperCase(Locale.ROOT));
            }
        }
        List<EngDingtalkInvoiceInbox> rows = inboxMapper.selectList(qw);
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (EngDingtalkInvoiceInbox r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("sourceType", r.getSourceType());
            m.put("conversationTitle", r.getConversationTitle());
            m.put("senderNick", r.getSenderNick());
            m.put("originalFileName", r.getOriginalFileName());
            m.put("stagedFileId", r.getStagedFileId());
            m.put("messageHint", r.getMessageHint());
            m.put("extractedBuyer", r.getExtractedBuyer());
            m.put("extractedSeller", r.getExtractedSeller());
            m.put("extractedAmount", r.getExtractedAmount());
            m.put("extractedInvoiceNo", r.getExtractedInvoiceNo());
            m.put("extractedPeriod", r.getExtractedPeriod());
            m.put("sourceMethod", r.getSourceMethod());
            m.put("matchStatus", r.getMatchStatus());
            m.put("matchedMode", r.getMatchedMode());
            m.put("matchedNoticeId", r.getMatchedNoticeId());
            m.put("matchedNoticeNo", r.getMatchedNoticeNo());
            m.put("matchedPeriod", r.getMatchedPeriod());
            m.put("matchedTenantName", r.getMatchedTenantName());
            m.put("matchedCategory", r.getMatchedCategory());
            m.put("archivedFileId", r.getArchivedFileId());
            m.put("candidates", parseCandidates(r.getCandidatesJson()));
            m.put("reason", r.getReason());
            m.put("createTime", r.getCreateTime());
            out.add(m);
        }
        return out;
    }

    public long countPending() {
        Long cnt = inboxMapper.selectCount(new LambdaQueryWrapper<EngDingtalkInvoiceInbox>()
                .in(EngDingtalkInvoiceInbox::getMatchStatus, List.of(STATUS_AMBIGUOUS, STATUS_PENDING_REVIEW)));
        return cnt == null ? 0L : cnt;
    }

    /** 本地测试跨账期自动收票（走与钉钉群收票完全相同的匹配和归档链路） */
    @Transactional(rollbackFor = Exception.class)
    public ProcessOutcome testAutoMatch(MultipartFile file, String hint) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请上传要测试的发票文件");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new BizException("读取测试文件失败");
        }
        return processIncomingInvoice(new IncomingInvoiceRequest(
                "TEST-" + UUID.randomUUID().toString().replace("-", ""),
                "LOCAL_TEST",
                "本地跨账期自动收票测试",
                "当前操作员",
                "",
                "",
                "MANUAL_TEST",
                file.getOriginalFilename(),
                file.getContentType(),
                bytes,
                hint
        ));
    }

    // ------------------------------------------------------------------ 辅助方法

    /** 解析用户在群内回复的候选序号（支持 "1" / "选2" / "#3" / "@机器人 2"） */
    public static Integer parseChoiceNumber(String rawText) {
        if (!StringUtils.hasText(rawText)) return null;
        String cleaned = rawText.replaceAll("@\\S+", " ").trim();
        Matcher m = CHOICE_PATTERN.matcher(cleaned);
        if (!m.find()) return null;
        return Integer.parseInt(m.group(1));
    }

    /** 嗅探魔数补全真实扩展名，解决钉钉下载文件无后缀或 .file 后缀导致识别失败的问题 */
    public static String ensureValidFileName(String originalName, byte[] bytes) {
        String base = StringUtils.hasText(originalName) ? originalName.trim() : "dingtalk_invoice";
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_");
        String ext = FileStorageService.extOf(base);
        String sniffed = sniffExtension(bytes);
        if (!StringUtils.hasText(ext) || "file".equals(ext) || "bin".equals(ext) || "dat".equals(ext) || "tmp".equals(ext)) {
            int dot = base.lastIndexOf('.');
            String stem = (dot > 0) ? base.substring(0, dot) : base;
            return stem + "." + (StringUtils.hasText(sniffed) ? sniffed : "pdf");
        }
        return base;
    }

    public static String sniffExtension(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return "";
        // %PDF
        if (bytes[0] == 0x25 && bytes[1] == 0x50 && bytes[2] == 0x44 && bytes[3] == 0x46) return "pdf";
        // PNG
        if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47) return "png";
        // JPEG
        if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) return "jpg";
        // WEBP (RIFF....WEBP)
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return "webp";
        // ZIP / OFD (PK..)
        if (bytes[0] == 0x50 && bytes[1] == 0x4B) return "ofd";
        return "";
    }

    private static String resolveContentType(String fileName, String given) {
        if (StringUtils.hasText(given) && !"application/octet-stream".equalsIgnoreCase(given)) return given;
        String ext = FileStorageService.extOf(fileName);
        return switch (ext) {
            case "pdf" -> "application/pdf";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "ofd" -> "application/ofd";
            default -> "application/octet-stream";
        };
    }

    public String buildReplyMarkdown(EngDingtalkInvoiceInbox row, List<CrossPeriodCandidateView> candidates) {
        StringBuilder md = new StringBuilder();
        if (STATUS_AUTO_ARCHIVED.equals(row.getMatchStatus())) {
            md.append("### ✅ 发票已自动归档至缴费汇总\n\n");
            md.append("- **归属账期**：**").append(safe(row.getMatchedPeriod())).append("**\n");
            md.append("- **费用类型**：").append(safe(row.getMatchedCategory())).append("\n");
            md.append("- **租户/购方**：").append(safe(row.getMatchedTenantName())).append("\n");
            md.append("- **通知单号**：").append(safe(row.getMatchedNoticeNo())).append("\n");
            if (row.getExtractedAmount() != null) {
                md.append("- **价税合计**：**¥").append(fmtMoney(row.getExtractedAmount())).append("**\n");
            }
            if (StringUtils.hasText(row.getExtractedInvoiceNo())) {
                md.append("- **发票号码**：").append(row.getExtractedInvoiceNo()).append("\n");
            }
            md.append("- **开票状态**：已自动更新为 **已开票**\n");
            return md.toString();
        }
        if (STATUS_AMBIGUOUS.equals(row.getMatchStatus())) {
            md.append("### ⚠️ 检测到多张同金额未开票通知单，请确认账期\n\n");
            md.append("- **文件**：").append(safe(row.getOriginalFileName())).append("\n");
            if (StringUtils.hasText(row.getExtractedBuyer())) {
                md.append("- **购买方**：").append(row.getExtractedBuyer()).append("\n");
            }
            if (row.getExtractedAmount() != null) {
                md.append("- **价税合计**：¥").append(fmtMoney(row.getExtractedAmount())).append("\n");
            }
            md.append("\n**候选通知单**：\n");
            for (int i = 0; i < candidates.size(); i++) {
                CrossPeriodCandidateView c = candidates.get(i);
                md.append(i + 1).append(". `").append(safe(c.period())).append("` ")
                        .append(safe(c.category())).append(" · ").append(safe(c.noticeNo()))
                        .append("（¥").append(fmtMoney(c.totalDue())).append("）\n");
            }
            md.append("\n> 请直接 **@机器人 回复对应序号（如 `1` 或 `2`）** 立即完成归档，或前往系统「缴费汇总 → 钉钉收票箱」一键绑定。\n");
            return md.toString();
        }
        md.append("### ⚠️ 发票未自动归档，已暂存「钉钉收票箱」\n\n");
        md.append("- **文件**：").append(safe(row.getOriginalFileName())).append("\n");
        if (StringUtils.hasText(row.getExtractedBuyer())) {
            md.append("- **识别购买方**：").append(row.getExtractedBuyer()).append("\n");
        }
        if (StringUtils.hasText(row.getExtractedSeller())) {
            md.append("- **识别销售方**：").append(row.getExtractedSeller()).append("\n");
        }
        if (row.getExtractedAmount() != null) {
            md.append("- **识别含税金额**：¥").append(fmtMoney(row.getExtractedAmount())).append("\n");
        }
        md.append("- **原因**：").append(safe(row.getReason())).append("\n");
        md.append("\n> 原件已自动保存在系统，无需重复上传；请前往「缴费汇总 → 钉钉收票箱」核对并一键绑定对应通知单。\n");
        return md.toString();
    }

    private List<CrossPeriodCandidateView> parseCandidates(String json) {
        if (!StringUtils.hasText(json)) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<CrossPeriodCandidateView>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private String toJson(Object obj) {
        if (obj == null) return "[]";
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static String fmtMoney(BigDecimal v) {
        return v == null ? "-" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) return s == null ? "" : s;
        return s.substring(0, max);
    }
}
