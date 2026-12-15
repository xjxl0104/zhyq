package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.entity.LeaseFeeNoticeItem;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeItemMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class LeaseFeePaymentService {
    public static final String BIZ_TYPE = "lease_fee_notice_payment";
    public static final String INVOICE_BIZ_TYPE = "lease_fee_notice_invoice";
    private static final List<String> NOTICE_FILE_TYPES = List.of(BIZ_TYPE, INVOICE_BIZ_TYPE);

    private final JdbcTemplate jdbc;
    private final LeaseFeeNoticeMapper notices;
    private final LeaseFeeNoticeItemMapper items;
    private final SysFileMapper files;
    private final FileStorageService storage;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DingTalkInvoiceNotifyService dingTalkNotify;

    public void lockPeriod(Long periodId) {
        if (periodId == null || periodId <= 0 || jdbc.queryForList(
                "SELECT id FROM eng_lease_fee_period WHERE id=? AND deleted=0 FOR UPDATE", Long.class, periodId).isEmpty()) {
            throw new BizException(404, "租金/物业费账期不存在，请刷新后重试");
        }
    }

    private LeaseFeeNotice lockNotice(Long noticeId) {
        if (noticeId == null || noticeId <= 0) throw new BizException(400, "请选择有效的缴费通知单");
        LeaseFeeNotice before = notices.selectById(noticeId);
        if (before == null) throw new BizException(404, "通知单已不存在或已重新生成，请刷新后重试");
        lockPeriod(before.getLeasePeriodId());
        LeaseFeeNotice current = notices.lockActive(noticeId);
        if (current == null || !Objects.equals(current.getLeasePeriodId(), before.getLeasePeriodId())) {
            throw new BizException(409, "通知单已重新生成，请刷新后重新选择");
        }
        return current;
    }

    public static final int STATUS_UNPAID = 0;
    public static final int STATUS_PAID = 1;
    public static final int STATUS_PARTIAL = 2;

    @Transactional(rollbackFor = Exception.class)
    public LeaseFeeNotice updateStatus(Long noticeId, Integer status) {
        if (status == null || (status != STATUS_UNPAID && status != STATUS_PAID && status != STATUS_PARTIAL))
            throw new BizException(400, "缴费状态只能选择未缴费、部分缴费或已缴费");
        LeaseFeeNotice current = lockNotice(noticeId);
        int prevStatus = current.getPaymentStatus() == null ? STATUS_UNPAID : current.getPaymentStatus();
        notices.update(null, new LambdaUpdateWrapper<LeaseFeeNotice>()
                .eq(LeaseFeeNotice::getId, noticeId).set(LeaseFeeNotice::getPaymentStatus, status));
        current.setPaymentStatus(status);
        current.setItems(items.selectList(new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                .eq(LeaseFeeNoticeItem::getNoticeId, noticeId).orderByAsc(LeaseFeeNoticeItem::getSort)));
        triggerDingTalkOnPaidTransition(prevStatus, current);
        return current;
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseFeeNotice updateStatusAndReceived(Long noticeId, Integer status, BigDecimal receivedAmount) {
        if (status == null || (status != STATUS_UNPAID && status != STATUS_PAID && status != STATUS_PARTIAL))
            throw new BizException(400, "缴费状态只能选择未缴费、部分缴费或已缴费");
        if (receivedAmount != null && receivedAmount.signum() < 0) throw new BizException(400, "实收金额不能为负数");
        LeaseFeeNotice current = lockNotice(noticeId);
        int prevStatus = current.getPaymentStatus() == null ? STATUS_UNPAID : current.getPaymentStatus();
        BigDecimal normalized = receivedAmount == null ? null : receivedAmount.setScale(2, RoundingMode.HALF_UP);
        int effectiveStatus = FeeNoticePaymentService.resolvePaymentStatus(current.getTotalDue(), normalized, status);
        notices.update(null, new LambdaUpdateWrapper<LeaseFeeNotice>()
                .eq(LeaseFeeNotice::getId, noticeId)
                .set(LeaseFeeNotice::getPaymentStatus, effectiveStatus)
                .set(LeaseFeeNotice::getReceivedAmount, normalized));
        current.setPaymentStatus(effectiveStatus);
        current.setReceivedAmount(normalized);
        current.setItems(items.selectList(new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                .eq(LeaseFeeNoticeItem::getNoticeId, noticeId).orderByAsc(LeaseFeeNoticeItem::getSort)));
        triggerDingTalkOnPaidTransition(prevStatus, current);
        return current;
    }

    /** 物业管理费等非租金通知单手动标记已缴费/部分缴费且未开票时，自动在事务提交后推送钉钉开票通知 */
    private void triggerDingTalkOnPaidTransition(int prevStatus, LeaseFeeNotice current) {
        if (dingTalkNotify == null || current == null) return;
        if (DingTalkInvoiceNotifyService.isRentCategory(current.getFeeCategory())) return;
        int nextStatus = current.getPaymentStatus() == null ? STATUS_UNPAID : current.getPaymentStatus();
        if (prevStatus != STATUS_UNPAID || (nextStatus != STATUS_PAID && nextStatus != STATUS_PARTIAL)) return;
        if (Integer.valueOf(1).equals(current.getInvoiceStatus())) return;
        Runnable send = () -> dingTalkNotify.notifyAfterReceipt(
                current.getFeeCategory(), current.getNoticeNo(), current.getPeriod(),
                current.getTenantName(), current.getUnitName(),
                current.getTotalDue(), current.getReceivedAmount(),
                PublicInvoiceUploadTokenService.MODE_LEASE, current.getId());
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
    public LeaseFeeNotice addReceivedAmount(Long noticeId, BigDecimal deltaAmount) {
        if (deltaAmount == null || deltaAmount.signum() < 0) throw new BizException(400, "实收金额不能为负数");
        LeaseFeeNotice current = lockNotice(noticeId);
        BigDecimal prev = current.getReceivedAmount() == null ? BigDecimal.ZERO : current.getReceivedAmount();
        BigDecimal cumulative = prev.add(deltaAmount).setScale(2, RoundingMode.HALF_UP);
        int effectiveStatus = FeeNoticePaymentService.resolvePaymentStatus(current.getTotalDue(), cumulative, STATUS_PAID);
        notices.update(null, new LambdaUpdateWrapper<LeaseFeeNotice>()
                .eq(LeaseFeeNotice::getId, noticeId)
                .set(LeaseFeeNotice::getPaymentStatus, effectiveStatus)
                .set(LeaseFeeNotice::getReceivedAmount, cumulative));
        current.setPaymentStatus(effectiveStatus);
        current.setReceivedAmount(cumulative);
        current.setItems(items.selectList(new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                .eq(LeaseFeeNoticeItem::getNoticeId, noticeId).orderByAsc(LeaseFeeNoticeItem::getSort)));
        return current;
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseFeeNotice updateInvoiceStatus(Long noticeId, Integer status) {
        if (status == null || (status != 0 && status != 1)) throw new BizException(400, "开票状态只能选择未开票或已开票");
        LeaseFeeNotice current = lockNotice(noticeId);
        notices.update(null, new LambdaUpdateWrapper<LeaseFeeNotice>()
                .eq(LeaseFeeNotice::getId, noticeId).set(LeaseFeeNotice::getInvoiceStatus, status));
        current.setInvoiceStatus(status);
        current.setItems(items.selectList(new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                .eq(LeaseFeeNoticeItem::getNoticeId, noticeId).orderByAsc(LeaseFeeNoticeItem::getSort)));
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
        LeaseFeeNotice current = lockNotice(noticeId);
        FileStorageService.StoredResult stored = storage.store(file);
        boolean sync = TransactionSynchronizationManager.isSynchronizationActive();
        if (sync) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) storage.deletePhysical(stored.storePath());
                }
                @Override public void afterCommit() {
                    if (notifyDingTalk && BIZ_TYPE.equals(bizType) && dingTalkNotify != null) {
                        dingTalkNotify.notifyAfterReceipt(
                                current.getFeeCategory(), current.getNoticeNo(), current.getPeriod(),
                                current.getTenantName(), current.getUnitName(),
                                current.getTotalDue(), current.getReceivedAmount(),
                                PublicInvoiceUploadTokenService.MODE_LEASE, current.getId());
                    }
                }
            });
        }
        SysFile result = new SysFile();
        result.setBizType(bizType);
        result.setBizId(current.getId());
        result.setTenantId(current.getTenantId());
        result.setOriginalName((displayName != null && !displayName.isBlank()) ? displayName : stored.originalName());
        result.setStorePath(stored.storePath());
        result.setUrl(stored.url());
        result.setFileSize(stored.size());
        result.setContentType(stored.contentType());
        result.setExt(stored.ext());
        try {
            files.insert(result);
        } catch (RuntimeException e) {
            if (!sync) storage.deletePhysical(stored.storePath());
            throw e;
        }
        if (!sync && notifyDingTalk && BIZ_TYPE.equals(bizType) && dingTalkNotify != null) {
            dingTalkNotify.notifyAfterReceipt(
                    current.getFeeCategory(), current.getNoticeNo(), current.getPeriod(),
                    current.getTenantName(), current.getUnitName(),
                    current.getTotalDue(), current.getReceivedAmount(),
                    PublicInvoiceUploadTokenService.MODE_LEASE, current.getId());
        }
        return result;
    }

    public Map<String, List<Long>> prepareRegeneration(List<LeaseFeeNotice> oldNotices, List<LeaseFeeNotice> replacements) {
        Set<String> newKeys = replacements.stream().map(LeaseFeeCalculator::noticeKey).collect(Collectors.toSet());
        Set<Long> evidenceIds = paymentFiles(oldNotices).stream().map(SysFile::getBizId).collect(Collectors.toSet());
        Map<String, List<Long>> sources = new LinkedHashMap<>();
        for (LeaseFeeNotice old : oldNotices) {
            String key = LeaseFeeCalculator.noticeKey(old);
            if (!newKeys.contains(key) && (hasPaymentRecord(old.getPaymentStatus())
                    || Integer.valueOf(1).equals(old.getInvoiceStatus())
                    || evidenceIds.contains(old.getId()))) {
                throw new BizException(409, "租户「" + old.getTenantName() + "」已有缴费/开票记录或附件，本次生成将移除该通知单；请先核对并处理标记和附件");
            }
            if (old.getId() != null) {
                sources.computeIfAbsent(key, ignored -> new ArrayList<>()).add(old.getId());
            }
        }
        return sources;
    }

    public void moveAttachments(Map<String, List<Long>> sources, LeaseFeeNotice replacement) {
        List<Long> oldIds = sources.get(LeaseFeeCalculator.noticeKey(replacement));
        if (oldIds == null || oldIds.isEmpty()) return;
        files.update(null, new LambdaUpdateWrapper<SysFile>().in(SysFile::getBizType, NOTICE_FILE_TYPES)
                .in(SysFile::getBizId, oldIds).set(SysFile::getBizId, replacement.getId()));
    }

    public void assertCanDelete(List<LeaseFeeNotice> targets) {
        if (targets.stream().anyMatch(n -> hasPaymentRecord(n.getPaymentStatus())
                || Integer.valueOf(1).equals(n.getInvoiceStatus())) || !paymentFiles(targets).isEmpty()) {
            throw new BizException(409, "通知单已有缴费/开票标记或附件，请先将标记改回未缴/未开票并处理附件后再删除");
        }
    }

    private static boolean hasPaymentRecord(Integer paymentStatus) {
        return Integer.valueOf(STATUS_PAID).equals(paymentStatus) || Integer.valueOf(STATUS_PARTIAL).equals(paymentStatus);
    }

    private List<SysFile> paymentFiles(List<LeaseFeeNotice> list) {
        List<Long> ids = list.stream().map(LeaseFeeNotice::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) return List.of();
        return files.selectList(new LambdaQueryWrapper<SysFile>()
                .in(SysFile::getBizType, NOTICE_FILE_TYPES).in(SysFile::getBizId, ids));
    }

    static LeaseFeeNotice normalizeStatus(LeaseFeeNotice n) {
        if (n.getPaymentStatus() == null) n.setPaymentStatus(0);
        if (n.getInvoiceStatus() == null) n.setInvoiceStatus(0);
        return n;
    }
}
