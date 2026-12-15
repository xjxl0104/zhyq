package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.FeeNoticeItem;
import com.zhyq.park.energy.mapper.FeeNoticeItemMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Operational payment marks and evidence, independent of bill balances and accounting receipts. */
@Service
@RequiredArgsConstructor
public class FeeNoticePaymentService {
    public static final String BIZ_TYPE = "fee_notice_payment";
    public static final String INVOICE_BIZ_TYPE = "fee_notice_invoice";
    private static final List<String> NOTICE_FILE_TYPES = List.of(BIZ_TYPE, INVOICE_BIZ_TYPE);
    private final JdbcTemplate jdbc;
    private final FeeNoticeMapper notices;
    private final FeeNoticeItemMapper items;
    private final SysFileMapper files;
    private final FileStorageService storage;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DingTalkInvoiceNotifyService dingTalkNotify;

    /** Call inside the enclosing write transaction; generation, deletion and uploads use the same lock. */
    public void lockPeriod(Long periodId) {
        if (periodId == null || periodId <= 0 || jdbc.queryForList(
                "SELECT id FROM eng_fee_period WHERE id=? AND deleted=0 FOR UPDATE", Long.class, periodId).isEmpty())
            throw new BizException(404, "缴费账期不存在，请刷新后重试");
    }

    private FeeNotice lockNotice(Long noticeId) {
        if (noticeId == null || noticeId <= 0) throw new BizException(400, "请选择有效的缴费通知单");
        FeeNotice before = notices.selectById(noticeId);
        if (before == null) throw new BizException(404, "通知单已不存在或已重新生成，请刷新后重试");
        lockPeriod(before.getFeePeriodId());
        // A locking current read is required: the initial read may precede a concurrent regeneration.
        FeeNotice current = notices.lockActive(noticeId);
        if (current == null || !Objects.equals(current.getFeePeriodId(), before.getFeePeriodId()))
            throw new BizException(409, "通知单已重新生成，请刷新后重新选择");
        return current;
    }

    public static final int STATUS_UNPAID = 0;
    public static final int STATUS_PAID = 1;
    public static final int STATUS_PARTIAL = 2;

    public static int resolvePaymentStatus(BigDecimal totalDue, BigDecimal receivedAmount, Integer fallbackStatus) {
        if (receivedAmount == null) {
            return fallbackStatus != null ? fallbackStatus : STATUS_UNPAID;
        }
        if (receivedAmount.signum() <= 0) {
            return STATUS_UNPAID;
        }
        // 仅当实收小于应收（差额 >= 0.01）时才为部分缴费；实收 >= 应收一律视为已缴费
        if (totalDue != null && totalDue.subtract(receivedAmount).compareTo(new BigDecimal("0.01")) >= 0) {
            return STATUS_PARTIAL;
        }
        return STATUS_PAID;
    }

    @Transactional(rollbackFor = Exception.class)
    public FeeNotice updateStatus(Long noticeId, Integer status) {
        if (status == null || (status != STATUS_UNPAID && status != STATUS_PAID && status != STATUS_PARTIAL))
            throw new BizException(400, "缴费状态只能选择未缴费、部分缴费或已缴费");
        FeeNotice current = lockNotice(noticeId);
        int prevStatus = current.getPaymentStatus() == null ? STATUS_UNPAID : current.getPaymentStatus();
        notices.update(null, new LambdaUpdateWrapper<FeeNotice>().eq(FeeNotice::getId, noticeId)
                .set(FeeNotice::getPaymentStatus, status));
        current.setPaymentStatus(status);
        current.setItems(items.selectList(new LambdaQueryWrapper<FeeNoticeItem>()
                .eq(FeeNoticeItem::getNoticeId, noticeId).orderByAsc(FeeNoticeItem::getSort)));
        triggerDingTalkOnPaidTransition(prevStatus, current);
        return current;
    }

    @Transactional(rollbackFor = Exception.class)
    public FeeNotice updateStatusAndReceived(Long noticeId, Integer status, BigDecimal receivedAmount) {
        if (status == null || (status != STATUS_UNPAID && status != STATUS_PAID && status != STATUS_PARTIAL))
            throw new BizException(400, "缴费状态只能选择未缴费、部分缴费或已缴费");
        if (receivedAmount != null && receivedAmount.signum() < 0) throw new BizException(400, "实收金额不能为负数");
        FeeNotice current = lockNotice(noticeId);
        int prevStatus = current.getPaymentStatus() == null ? STATUS_UNPAID : current.getPaymentStatus();
        BigDecimal normalized = receivedAmount == null ? null : receivedAmount.setScale(2, RoundingMode.HALF_UP);
        int effectiveStatus = resolvePaymentStatus(current.getTotalDue(), normalized, status);
        notices.update(null, new LambdaUpdateWrapper<FeeNotice>().eq(FeeNotice::getId, noticeId)
                .set(FeeNotice::getPaymentStatus, effectiveStatus)
                .set(FeeNotice::getReceivedAmount, normalized));
        current.setPaymentStatus(effectiveStatus);
        current.setReceivedAmount(normalized);
        current.setItems(items.selectList(new LambdaQueryWrapper<FeeNoticeItem>()
                .eq(FeeNoticeItem::getNoticeId, noticeId).orderByAsc(FeeNoticeItem::getSort)));
        triggerDingTalkOnPaidTransition(prevStatus, current);
        return current;
    }

    /** 手动标记「已缴费 / 部分缴费」且尚未开票时，自动在事务提交后推送钉钉财务开票通知 */
    private void triggerDingTalkOnPaidTransition(int prevStatus, FeeNotice current) {
        if (dingTalkNotify == null || current == null) return;
        int nextStatus = current.getPaymentStatus() == null ? STATUS_UNPAID : current.getPaymentStatus();
        if (prevStatus != STATUS_UNPAID || (nextStatus != STATUS_PAID && nextStatus != STATUS_PARTIAL)) return;
        if (Integer.valueOf(1).equals(current.getInvoiceStatus())) return;
        Runnable send = () -> dingTalkNotify.notifyAfterReceipt(
                "水电及垃圾费", current.getNoticeNo(), current.getPeriod(),
                current.getTenantName(), current.getUnitName(),
                current.getTotalDue(), current.getReceivedAmount(),
                PublicInvoiceUploadTokenService.MODE_UTILITY, current.getId());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { send.run(); }
            });
        } else {
            send.run();
        }
    }

    /** 分笔回执叠加：将本次回执实收累加到已有实收金额，并按应收与实收是否一致自动判定已缴费/部分缴费 */
    @Transactional(rollbackFor = Exception.class)
    public FeeNotice addReceivedAmount(Long noticeId, BigDecimal deltaAmount) {
        if (deltaAmount == null || deltaAmount.signum() < 0) throw new BizException(400, "实收金额不能为负数");
        FeeNotice current = lockNotice(noticeId);
        BigDecimal prev = current.getReceivedAmount() == null ? BigDecimal.ZERO : current.getReceivedAmount();
        BigDecimal cumulative = prev.add(deltaAmount).setScale(2, RoundingMode.HALF_UP);
        int effectiveStatus = resolvePaymentStatus(current.getTotalDue(), cumulative, STATUS_PAID);
        notices.update(null, new LambdaUpdateWrapper<FeeNotice>().eq(FeeNotice::getId, noticeId)
                .set(FeeNotice::getPaymentStatus, effectiveStatus)
                .set(FeeNotice::getReceivedAmount, cumulative));
        current.setPaymentStatus(effectiveStatus);
        current.setReceivedAmount(cumulative);
        current.setItems(items.selectList(new LambdaQueryWrapper<FeeNoticeItem>()
                .eq(FeeNoticeItem::getNoticeId, noticeId).orderByAsc(FeeNoticeItem::getSort)));
        return current;
    }

    @Transactional(rollbackFor = Exception.class)
    public FeeNotice updateInvoiceStatus(Long noticeId, Integer status) {
        if (status == null || (status != 0 && status != 1)) throw new BizException(400, "开票状态只能选择未开票或已开票");
        FeeNotice current = lockNotice(noticeId);
        notices.update(null, new LambdaUpdateWrapper<FeeNotice>().eq(FeeNotice::getId, noticeId)
                .set(FeeNotice::getInvoiceStatus, status));
        current.setInvoiceStatus(status);
        current.setItems(items.selectList(new LambdaQueryWrapper<FeeNoticeItem>()
                .eq(FeeNoticeItem::getNoticeId, noticeId).orderByAsc(FeeNoticeItem::getSort)));
        return current;
    }

    @Transactional(rollbackFor = Exception.class)
    public SysFile upload(MultipartFile file, Long noticeId) {
        return uploadForType(file, noticeId, BIZ_TYPE, null, true);
    }

    @Transactional(rollbackFor = Exception.class)
    public SysFile upload(MultipartFile file, Long noticeId, String displayName) {
        return uploadForType(file, noticeId, BIZ_TYPE, displayName, true);
    }

    @Transactional(rollbackFor = Exception.class)
    public SysFile upload(MultipartFile file, Long noticeId, String displayName, boolean notifyDingTalk) {
        return uploadForType(file, noticeId, BIZ_TYPE, displayName, notifyDingTalk);
    }

    @Transactional(rollbackFor = Exception.class)
    public SysFile uploadInvoice(MultipartFile file, Long noticeId) {
        return uploadForType(file, noticeId, INVOICE_BIZ_TYPE, null, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public SysFile uploadInvoice(MultipartFile file, Long noticeId, String displayName) {
        return uploadForType(file, noticeId, INVOICE_BIZ_TYPE, displayName, false);
    }

    private SysFile uploadForType(MultipartFile file, Long noticeId, String bizType, String displayName, boolean notifyDingTalk) {
        FeeNotice current = lockNotice(noticeId);
        FileStorageService.StoredResult stored = storage.store(file);
        boolean synchronizedTransaction = TransactionSynchronizationManager.isSynchronizationActive();
        if (synchronizedTransaction) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) storage.deletePhysical(stored.storePath());
                }
                @Override public void afterCommit() {
                    if (notifyDingTalk && BIZ_TYPE.equals(bizType) && dingTalkNotify != null) {
                        dingTalkNotify.notifyAfterReceipt(
                                "水电及垃圾费", current.getNoticeNo(), current.getPeriod(),
                                current.getTenantName(), current.getUnitName(),
                                current.getTotalDue(), current.getReceivedAmount(),
                                PublicInvoiceUploadTokenService.MODE_UTILITY, current.getId());
                    }
                }
            });
        }
        SysFile result = new SysFile();
        result.setBizType(bizType); result.setBizId(current.getId());
        result.setTenantId(current.getTenantId());
        result.setOriginalName((displayName != null && !displayName.isBlank()) ? displayName : stored.originalName());
        result.setStorePath(stored.storePath());
        result.setUrl(stored.url()); result.setFileSize(stored.size());
        result.setContentType(stored.contentType()); result.setExt(stored.ext());
        try { files.insert(result); }
        catch (RuntimeException e) {
            if (!synchronizedTransaction) storage.deletePhysical(stored.storePath());
            throw e;
        }
        if (!synchronizedTransaction && notifyDingTalk && BIZ_TYPE.equals(bizType) && dingTalkNotify != null) {
            dingTalkNotify.notifyAfterReceipt(
                    "水电及垃圾费", current.getNoticeNo(), current.getPeriod(),
                    current.getTenantName(), current.getUnitName(),
                    current.getTotalDue(), current.getReceivedAmount(),
                    PublicInvoiceUploadTokenService.MODE_UTILITY, current.getId());
        }
        return result;
    }

    /** Validate before any old notice is deleted, then return all source ids for each new household. */
    public Map<String, List<Long>> prepareRegeneration(List<FeeNotice> oldNotices, List<FeeNotice> replacements) {
        Set<String> newKeys = replacements.stream().map(FeeNoticeCalculator::noticeKey).collect(Collectors.toSet());
        Set<Long> evidenceIds = paymentFiles(oldNotices).stream().map(SysFile::getBizId).collect(Collectors.toSet());
        Map<String, List<Long>> sources = new LinkedHashMap<>();
        for (FeeNotice old : oldNotices) {
            String key = FeeNoticeCalculator.noticeKey(old);
            if (!newKeys.contains(key) && (hasPaymentRecord(old.getPaymentStatus())
                    || Integer.valueOf(1).equals(old.getInvoiceStatus())
                    || evidenceIds.contains(old.getId())))
                throw new BizException(409, "租户“" + old.getTenantName() + "”已有缴费/开票记录或附件，本次生成将移除该租户；请恢复该租户，或先核对并处理标记和附件");
            if (old.getId() != null) sources.computeIfAbsent(key, ignored -> new java.util.ArrayList<>()).add(old.getId());
        }
        return sources;
    }

    public void moveAttachments(Map<String, List<Long>> sources, FeeNotice replacement) {
        List<Long> oldIds = sources.get(FeeNoticeCalculator.noticeKey(replacement));
        if (oldIds == null || oldIds.isEmpty()) return;
        files.update(null, new LambdaUpdateWrapper<SysFile>().in(SysFile::getBizType, NOTICE_FILE_TYPES)
                .in(SysFile::getBizId, oldIds).set(SysFile::getBizId, replacement.getId()));
    }

    public void assertCanDelete(List<FeeNotice> targets) {
        if (targets.stream().anyMatch(n -> hasPaymentRecord(n.getPaymentStatus())
                || Integer.valueOf(1).equals(n.getInvoiceStatus())) || !paymentFiles(targets).isEmpty())
            throw new BizException(409, "通知单已有缴费/开票标记或附件，请先核对，将标记改为未缴/未开票并处理附件后再删除");
    }

    private static boolean hasPaymentRecord(Integer paymentStatus) {
        return Integer.valueOf(STATUS_PAID).equals(paymentStatus) || Integer.valueOf(STATUS_PARTIAL).equals(paymentStatus);
    }

    private List<SysFile> paymentFiles(List<FeeNotice> noticeList) {
        List<Long> ids = noticeList.stream().map(FeeNotice::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) return List.of();
        return files.selectList(new LambdaQueryWrapper<SysFile>().in(SysFile::getBizType, NOTICE_FILE_TYPES).in(SysFile::getBizId, ids));
    }

    static FeeNotice normalizeStatus(FeeNotice notice) {
        if (notice.getPaymentStatus() == null) notice.setPaymentStatus(0);
        if (notice.getInvoiceStatus() == null) notice.setInvoiceStatus(0);
        return notice;
    }
}
