package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.EngPaymentCredit;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.FeePeriod;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.entity.LeaseFeePeriod;
import com.zhyq.park.energy.mapper.EngPaymentCreditMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.FeePeriodMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseFeePeriodMapper;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 缴费汇总核心聚合与跨月超额顺延/预收结余池引擎：
 * 1. 本月缴费情况 & 全部已出账账期总缴费情况汇总（仅统计已生成缴费通知单的记录）；
 * 2. 同租户同费种（水电冲水电 / 租金冲租金 / 物业冲物业）超额缴费 FIFO 自动顺延至后续已出账月份，
 *    自动按应收核销并标记「已缴费 / 部分缴费」，同时为每个月份挂载独立回执副本并以清晰名称区分；
 * 3. 所有已出账月份均结清后若仍有超额结余，自动进入「预收结余池」(eng_payment_credit)，
 *    待下月生成新缴费通知单时自动/一键抵扣并挂载区分命名的回执。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentSummaryAndCarryoverService {

    public static final String MODE_LEASE = "lease";
    public static final String MODE_UTILITY = "utility";
    public static final String CAT_UTILITY = "UTILITY";
    public static final String CAT_RENT = "RENT";
    public static final String CAT_PROPERTY = "PROPERTY";
    public static final String BIZ_TYPE_CREDIT_RECEIPT = "payment_credit_pool";

    private static final BigDecimal EPS = new BigDecimal("0.005");
    private static final DateTimeFormatter YM_FMT = DateTimeFormatter.ofPattern("yyyy-MM");

    private final FeePeriodMapper feePeriodMapper;
    private final FeeNoticeMapper feeNoticeMapper;
    private final LeaseFeePeriodMapper leasePeriodMapper;
    private final LeaseFeeNoticeMapper leaseNoticeMapper;
    private final EngPaymentCreditMapper creditMapper;
    private final FeeNoticePaymentService feePayments;
    private final LeaseFeePaymentService leasePayments;
    private final SysFileMapper sysFileMapper;
    private final FileStorageService storageService;

    @Autowired(required = false)
    private DingTalkInvoiceNotifyService dingTalkNotify;

    private record UnifiedNotice(
            String mode,
            String feeCategory,
            String categoryLabel,
            Long id,
            String period,
            String noticeNo,
            String tenantName,
            String unitName,
            BigDecimal totalDue,
            BigDecimal priorArrears,
            BigDecimal receivedAmount,
            Integer paymentStatus,
            Integer invoiceStatus
    ) {
        BigDecimal effectiveReceived() {
            if (receivedAmount != null) {
                return scale2(receivedAmount.max(BigDecimal.ZERO));
            }
            if (Integer.valueOf(FeeNoticePaymentService.STATUS_PAID).equals(paymentStatus)) {
                return scale2(totalDue == null ? BigDecimal.ZERO : totalDue.max(BigDecimal.ZERO));
            }
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal dueSafe() {
            return scale2(totalDue == null ? BigDecimal.ZERO : totalDue.max(BigDecimal.ZERO));
        }

        BigDecimal priorArrearsSafe() {
            return scale2(priorArrears == null ? BigDecimal.ZERO : priorArrears.max(BigDecimal.ZERO));
        }

        BigDecimal arrears() {
            BigDecimal diff = dueSafe().subtract(effectiveReceived());
            return diff.compareTo(EPS) > 0 ? scale2(diff) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }

        UnifiedNotice withAdjustedTotalDue(BigDecimal adjustedDue) {
            return new UnifiedNotice(mode, feeCategory, categoryLabel, id, period, noticeNo,
                    tenantName, unitName, scale2(adjustedDue.max(BigDecimal.ZERO)),
                    priorArrears, receivedAmount, paymentStatus, invoiceStatus);
        }
    }

    public record AllocationStep(
            Long noticeId,
            String period,
            String noticeNo,
            String unitName,
            BigDecimal totalDue,
            BigDecimal beforeReceived,
            BigDecimal applyAmount,
            BigDecimal afterReceived,
            BigDecimal remainingArrears,
            Integer afterStatus,
            String afterStatusLabel,
            String receiptDisplayName,
            boolean isOriginNotice
    ) {}

    public record CarryoverPreview(
            String mode,
            String feeCategory,
            String categoryLabel,
            String tenantName,
            String startPeriod,
            BigDecimal payAmount,
            boolean willCarryover,
            List<AllocationStep> allocations,
            BigDecimal excessToCredit,
            String summaryText
    ) {}

    // =========================================================================
    // 1. 缴费情况总览（本月 + 累计全部已生成通知单 + 欠费单位聚合 + 预收结余池）
    // =========================================================================

    public Map<String, Object> getOverview(String requestedMonth) {
        List<UnifiedNotice> all = deduplicatePriorArrears(loadAllActiveNotices());

        List<String> availableMonths = all.stream()
                .map(UnifiedNotice::period)
                .filter(StringUtils::hasText)
                .distinct()
                .sorted(Comparator.reverseOrder())
                .toList();

        String currentYm = LocalDate.now().format(YM_FMT);
        String selectedMonth;
        if (StringUtils.hasText(requestedMonth) && availableMonths.contains(requestedMonth.trim())) {
            selectedMonth = requestedMonth.trim();
        } else if (availableMonths.contains(currentYm)) {
            selectedMonth = currentYm;
        } else if (!availableMonths.isEmpty()) {
            selectedMonth = availableMonths.get(0);
        } else {
            selectedMonth = StringUtils.hasText(requestedMonth) ? requestedMonth.trim() : currentYm;
        }

        List<UnifiedNotice> monthlyNotices = all.stream()
                .filter(n -> selectedMonth.equals(n.period()))
                .toList();

        List<EngPaymentCredit> activeCredits = creditMapper.selectList(
                new LambdaQueryWrapper<EngPaymentCredit>()
                        .eq(EngPaymentCredit::getStatus, EngPaymentCredit.STATUS_AVAILABLE)
                        .gt(EngPaymentCredit::getRemainingAmount, BigDecimal.ZERO)
                        .orderByAsc(EngPaymentCredit::getSourcePeriod)
                        .orderByAsc(EngPaymentCredit::getId));

        Map<String, BigDecimal> creditByKey = new HashMap<>();
        BigDecimal totalCreditRemaining = BigDecimal.ZERO;
        for (EngPaymentCredit c : activeCredits) {
            BigDecimal rem = scale2(c.getRemainingAmount());
            if (rem.compareTo(EPS) <= 0) continue;
            totalCreditRemaining = totalCreditRemaining.add(rem);
            creditByKey.merge(tenantCatKey(c.getMode(), c.getFeeCategory(), c.getTenantName()), rem, BigDecimal::add);
        }

        // 按「租户 + 费种」聚合所有欠费通知单
        Map<String, List<UnifiedNotice>> unpaidGroups = new LinkedHashMap<>();
        for (UnifiedNotice n : all) {
            if (n.arrears().compareTo(EPS) > 0) {
                unpaidGroups.computeIfAbsent(tenantCatKey(n.mode(), n.feeCategory(), n.tenantName()), k -> new ArrayList<>())
                        .add(n);
            }
        }

        List<Map<String, Object>> arrearsByTenant = new ArrayList<>();
        for (Map.Entry<String, List<UnifiedNotice>> e : unpaidGroups.entrySet()) {
            List<UnifiedNotice> rows = e.getValue().stream()
                    .sorted(Comparator.comparing(UnifiedNotice::period).thenComparing(UnifiedNotice::id))
                    .toList();
            UnifiedNotice first = rows.get(0);
            BigDecimal dueSum = rows.stream().map(UnifiedNotice::dueSafe).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal recSum = rows.stream().map(UnifiedNotice::effectiveReceived).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal arrSum = rows.stream().map(UnifiedNotice::arrears).reduce(BigDecimal.ZERO, BigDecimal::add);
            List<String> periods = rows.stream().map(UnifiedNotice::period).distinct().toList();

            List<Map<String, Object>> noticeItems = new ArrayList<>();
            for (UnifiedNotice r : rows) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", r.id());
                item.put("period", r.period());
                item.put("noticeNo", safe(r.noticeNo()));
                item.put("unitName", safe(r.unitName()));
                item.put("totalDue", r.dueSafe());
                item.put("receivedAmount", r.effectiveReceived());
                item.put("arrearsAmount", r.arrears());
                item.put("paymentStatus", r.paymentStatus() == null ? 0 : r.paymentStatus());
                noticeItems.add(item);
            }

            Map<String, Object> g = new LinkedHashMap<>();
            g.put("tenantName", first.tenantName());
            g.put("mode", first.mode());
            g.put("feeCategory", first.feeCategory());
            g.put("categoryLabel", first.categoryLabel());
            g.put("unpaidMonthCount", periods.size());
            g.put("periods", periods);
            g.put("earliestNoticeId", first.id());
            g.put("earliestPeriod", first.period());
            g.put("earliestNoticeNo", safe(first.noticeNo()));
            g.put("totalDue", scale2(dueSum));
            g.put("receivedAmount", scale2(recSum));
            g.put("arrearsAmount", scale2(arrSum));
            g.put("availableCredit", scale2(creditByKey.getOrDefault(e.getKey(), BigDecimal.ZERO)));
            g.put("notices", noticeItems);
            arrearsByTenant.add(g);
        }
        arrearsByTenant.sort(Comparator.comparing((Map<String, Object> m) -> (BigDecimal) m.get("arrearsAmount")).reversed());

        // 预收结余池列表（附带当前是否可直接抵扣的未缴欠费额）
        List<Map<String, Object>> creditViews = new ArrayList<>();
        for (EngPaymentCredit c : activeCredits) {
            String key = tenantCatKey(c.getMode(), c.getFeeCategory(), c.getTenantName());
            List<UnifiedNotice> matchUnpaid = unpaidGroups.getOrDefault(key, List.of());
            BigDecimal matchArr = matchUnpaid.stream().map(UnifiedNotice::arrears).reduce(BigDecimal.ZERO, BigDecimal::add);
            Map<String, Object> cv = new LinkedHashMap<>();
            cv.put("id", c.getId());
            cv.put("mode", c.getMode());
            cv.put("feeCategory", c.getFeeCategory());
            cv.put("categoryLabel", categoryLabelOf(c.getFeeCategory()));
            cv.put("tenantName", c.getTenantName());
            cv.put("sourcePeriod", c.getSourcePeriod());
            cv.put("sourceNoticeNo", safe(c.getSourceNoticeNo()));
            cv.put("sourceFileId", c.getSourceFileId());
            cv.put("sourceFileName", safe(c.getSourceFileName()));
            cv.put("originalReceiptAmount", scale2(c.getOriginalReceiptAmount()));
            cv.put("creditAmount", scale2(c.getCreditAmount()));
            cv.put("remainingAmount", scale2(c.getRemainingAmount()));
            cv.put("canOffsetNow", matchArr.compareTo(EPS) > 0);
            cv.put("matchingArrears", scale2(matchArr));
            cv.put("matchingPeriods", matchUnpaid.stream().map(UnifiedNotice::period).distinct().sorted().toList());
            cv.put("remark", safe(c.getRemark()));
            cv.put("createTime", c.getCreateTime());
            creditViews.add(cv);
        }

        Map<String, Object> monthlyBlock = buildStatsBlock(monthlyNotices);
        monthlyBlock.put("month", selectedMonth);

        Map<String, Object> overallBlock = buildStatsBlock(all);
        overallBlock.put("periodCount", availableMonths.size());
        overallBlock.put("creditCount", creditViews.size());
        overallBlock.put("totalCreditRemaining", scale2(totalCreditRemaining));

        List<Map<String, Object>> monthlyUnpaidNotices = toUnpaidNoticeViews(monthlyNotices);
        List<Map<String, Object>> overallUnpaidNotices = toUnpaidNoticeViews(all);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("selectedMonth", selectedMonth);
        resp.put("availableMonths", availableMonths);
        resp.put("monthly", monthlyBlock);
        resp.put("overall", overallBlock);
        resp.put("arrearsByTenant", arrearsByTenant);
        resp.put("credits", creditViews);
        resp.put("monthlyUnpaidNotices", monthlyUnpaidNotices);
        resp.put("overallUnpaidNotices", overallUnpaidNotices);
        return resp;
    }

    private List<Map<String, Object>> toUnpaidNoticeViews(List<UnifiedNotice> source) {
        return source.stream()
                .filter(n -> n.arrears().compareTo(EPS) > 0)
                .sorted(Comparator.comparing(UnifiedNotice::arrears).reversed()
                        .thenComparing(UnifiedNotice::period)
                        .thenComparing(UnifiedNotice::id))
                .map(n -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("mode", n.mode());
                    item.put("id", n.id());
                    item.put("period", n.period());
                    item.put("noticeNo", safe(n.noticeNo()));
                    item.put("tenantName", n.tenantName());
                    item.put("unitName", safe(n.unitName()));
                    item.put("feeCategory", n.feeCategory());
                    item.put("categoryLabel", n.categoryLabel());
                    item.put("totalDue", n.dueSafe());
                    item.put("receivedAmount", n.effectiveReceived());
                    item.put("arrearsAmount", n.arrears());
                    int effStatus = Integer.valueOf(FeeNoticePaymentService.STATUS_PARTIAL).equals(n.paymentStatus())
                            || n.effectiveReceived().compareTo(EPS) > 0
                            ? FeeNoticePaymentService.STATUS_PARTIAL
                            : FeeNoticePaymentService.STATUS_UNPAID;
                    item.put("paymentStatus", effStatus);
                    item.put("paymentStatusLabel", payStatusLabel(effStatus));
                    return item;
                })
                .toList();
    }

    public Map<String, Object> getNoticeState(String mode, Long noticeId) {
        UnifiedNotice n = loadSingleNotice(normalizeMode(mode), noticeId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", n.mode());
        out.put("id", n.id());
        out.put("totalDue", n.dueSafe());
        out.put("receivedAmount", n.receivedAmount());
        out.put("paymentStatus", n.paymentStatus() == null ? 0 : n.paymentStatus());
        out.put("invoiceStatus", n.invoiceStatus() == null ? 0 : n.invoiceStatus());
        return out;
    }

    // =========================================================================
    // 2. 同租户同费种跨月超额顺延预览 & 执行
    // =========================================================================

    public CarryoverPreview previewCarryover(String mode, Long startNoticeId, BigDecimal payAmount, String sampleFileName) {
        if (payAmount == null || payAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException("请输入大于 0 的缴费/回执金额");
        }
        String normMode = normalizeMode(mode);
        UnifiedNotice start = loadSingleNotice(normMode, startNoticeId);
        List<UnifiedNotice> targets = buildCarryoverSequence(start);
        return computePlan(start, targets, scale2(payAmount), sampleFileName);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> executeCarryover(
            String mode,
            Long startNoticeId,
            BigDecimal payAmount,
            MultipartFile receiptFile,
            Long existingSourceFileId) {
        if (payAmount == null || payAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException("请输入大于 0 的缴费/回执金额");
        }
        String normMode = normalizeMode(mode);
        UnifiedNotice start = loadSingleNotice(normMode, startNoticeId);
        List<UnifiedNotice> targets = buildCarryoverSequence(start);

        byte[] fileBytes = null;
        String origFileName = null;
        String contentType = null;
        if (receiptFile != null && !receiptFile.isEmpty()) {
            try {
                fileBytes = receiptFile.getBytes();
                origFileName = StringUtils.hasText(receiptFile.getOriginalFilename())
                        ? receiptFile.getOriginalFilename().trim() : "receipt.pdf";
                contentType = receiptFile.getContentType();
            } catch (Exception e) {
                throw new BizException("读取上传回执文件失败，请重试");
            }
        } else if (existingSourceFileId != null && existingSourceFileId > 0) {
            SysFile ref = sysFileMapper.selectById(existingSourceFileId);
            if (ref != null && StringUtils.hasText(ref.getStorePath())) {
                try {
                    Path p = storageService.resolveExisting(ref.getStorePath());
                    fileBytes = Files.readAllBytes(p);
                    origFileName = ref.getOriginalName();
                    contentType = ref.getContentType();
                } catch (Exception e) {
                    log.warn("Could not read existing receipt file {}: {}", existingSourceFileId, e.getMessage());
                }
            }
        }

        CarryoverPreview plan = computePlan(start, targets, scale2(payAmount), origFileName);
        if (plan.allocations().isEmpty() && plan.excessToCredit().compareTo(EPS) <= 0) {
            throw new BizException("没有可分配的金额或目标账单");
        }

        List<Map<String, Object>> appliedList = new ArrayList<>();
        for (AllocationStep step : plan.allocations()) {
            BigDecimal afterRec;
            Integer afterSt;
            if (MODE_LEASE.equals(normMode)) {
                LeaseFeeNotice updated = leasePayments.addReceivedAmount(step.noticeId(), step.applyAmount());
                afterRec = updated.getReceivedAmount();
                afterSt = updated.getPaymentStatus();
            } else {
                FeeNotice updated = feePayments.addReceivedAmount(step.noticeId(), step.applyAmount());
                afterRec = updated.getReceivedAmount();
                afterSt = updated.getPaymentStatus();
            }

            SysFile savedFile = null;
            if (fileBytes != null && fileBytes.length > 0) {
                MultipartFile copy = inMemoryFile(
                        step.receiptDisplayName(),
                        StringUtils.hasText(contentType) ? contentType : "application/octet-stream",
                        fileBytes);
                savedFile = MODE_LEASE.equals(normMode)
                        ? leasePayments.upload(copy, step.noticeId(), step.receiptDisplayName(), false)
                        : feePayments.upload(copy, step.noticeId(), step.receiptDisplayName(), false);
            }

            if (dingTalkNotify != null && !DingTalkInvoiceNotifyService.isRentCategory(start.feeCategory())) {
                dingTalkNotify.notifyAfterReceipt(
                        start.feeCategory(), step.noticeNo(), step.period(),
                        start.tenantName(), step.unitName(), step.totalDue(), afterRec,
                        normMode, step.noticeId());
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("noticeId", step.noticeId());
            item.put("period", step.period());
            item.put("noticeNo", step.noticeNo());
            item.put("applyAmount", step.applyAmount());
            item.put("afterReceived", afterRec);
            item.put("afterStatus", afterSt);
            item.put("afterStatusLabel", payStatusLabel(afterSt));
            item.put("fileId", savedFile != null ? savedFile.getId() : null);
            item.put("fileName", savedFile != null ? savedFile.getOriginalName() : step.receiptDisplayName());
            appliedList.add(item);
        }

        EngPaymentCredit createdCredit = null;
        if (plan.excessToCredit().compareTo(EPS) > 0) {
            createdCredit = new EngPaymentCredit();
            createdCredit.setMode(normMode);
            createdCredit.setFeeCategory(start.feeCategory());
            createdCredit.setTenantName(start.tenantName());
            createdCredit.setSourcePeriod(start.period());
            createdCredit.setSourceNoticeId(start.id());
            createdCredit.setSourceNoticeNo(safe(start.noticeNo()));
            createdCredit.setOriginalReceiptAmount(scale2(payAmount));
            createdCredit.setCreditAmount(plan.excessToCredit());
            createdCredit.setRemainingAmount(plan.excessToCredit());
            createdCredit.setStatus(EngPaymentCredit.STATUS_AVAILABLE);
            createdCredit.setRemark("来自 " + start.period() + " 单笔回执 ¥" + fmtMoney(payAmount)
                    + " 冲抵已有账单后的超额结余，待后续新出账月份抵扣");
            creditMapper.insert(createdCredit);

            if (fileBytes != null && fileBytes.length > 0) {
                String creditFileName = buildCreditPoolFileName(
                        start.period(), start.tenantName(), start.categoryLabel(),
                        plan.excessToCredit(), scale2(payAmount), origFileName);
                MultipartFile creditFile = inMemoryFile(
                        creditFileName,
                        StringUtils.hasText(contentType) ? contentType : "application/octet-stream",
                        fileBytes);
                FileStorageService.StoredResult stored = storageService.store(creditFile);
                SysFile sf = new SysFile();
                sf.setBizType(BIZ_TYPE_CREDIT_RECEIPT);
                sf.setBizId(createdCredit.getId());
                sf.setOriginalName(creditFileName);
                sf.setStorePath(stored.storePath());
                sf.setUrl(stored.url());
                sf.setExt(stored.ext());
                sf.setContentType(stored.contentType());
                sf.setFileSize(stored.size());
                sysFileMapper.insert(sf);

                createdCredit.setSourceFileId(sf.getId());
                createdCredit.setSourceFileName(creditFileName);
                creditMapper.updateById(createdCredit);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appliedCount", appliedList.size());
        out.put("applied", appliedList);
        out.put("creditCreated", createdCredit != null);
        out.put("creditId", createdCredit != null ? createdCredit.getId() : null);
        out.put("excessToCredit", plan.excessToCredit());
        out.put("summaryText", plan.summaryText());
        return out;
    }

    // =========================================================================
    // 3. 预收结余池抵扣（手动一键抵扣 + 新月份出账自动抵扣）
    // =========================================================================

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> applyCredit(Long creditId) {
        EngPaymentCredit credit = creditMapper.selectById(creditId);
        if (credit == null) {
            throw new BizException(404, "预收结余记录不存在");
        }
        if (!Integer.valueOf(EngPaymentCredit.STATUS_AVAILABLE).equals(credit.getStatus())
                || credit.getRemainingAmount() == null
                || credit.getRemainingAmount().compareTo(EPS) <= 0) {
            throw new BizException("该笔预收结余已全部抵扣或已作废");
        }
        List<UnifiedNotice> unpaid = loadUnpaidNoticesForTenant(credit.getMode(), credit.getFeeCategory(), credit.getTenantName(), null);
        if (unpaid.isEmpty()) {
            throw new BizException("租户「" + credit.getTenantName() + "」在" + categoryLabelOf(credit.getFeeCategory())
                    + "下暂无待缴账单，待下个月生成缴费通知单后再自动抵扣");
        }
        return doOffsetCredit(credit, unpaid);
    }

    /** 新账期生成通知单后自动调用：将同租户同费种预收结余自动抵扣到新生成的 0 实收通知单上（绝不抛出异常阻断生成）。 */
    @Transactional(rollbackFor = Exception.class)
    public int autoApplyCreditsForPeriod(String mode, String period) {
        if (!StringUtils.hasText(period)) return 0;
        String normMode = normalizeMode(mode);
        try {
            List<EngPaymentCredit> credits = creditMapper.selectList(
                    new LambdaQueryWrapper<EngPaymentCredit>()
                            .eq(EngPaymentCredit::getMode, normMode)
                            .eq(EngPaymentCredit::getStatus, EngPaymentCredit.STATUS_AVAILABLE)
                            .gt(EngPaymentCredit::getRemainingAmount, BigDecimal.ZERO)
                            .orderByAsc(EngPaymentCredit::getSourcePeriod)
                            .orderByAsc(EngPaymentCredit::getId));
            if (credits.isEmpty()) return 0;

            int appliedNotices = 0;
            for (EngPaymentCredit credit : credits) {
                // 仅抵扣新账期中尚无任何实收记录的未缴单，避免草稿期重复生成通知单时重复扣款
                List<UnifiedNotice> freshTargets = loadUnpaidNoticesForTenant(
                        normMode, credit.getFeeCategory(), credit.getTenantName(), period.trim())
                        .stream()
                        .filter(n -> n.receivedAmount() == null || n.receivedAmount().compareTo(BigDecimal.ZERO) == 0)
                        .filter(n -> !Integer.valueOf(FeeNoticePaymentService.STATUS_PAID).equals(n.paymentStatus()))
                        .toList();
                if (freshTargets.isEmpty()) continue;
                Map<String, Object> res = doOffsetCredit(credit, freshTargets);
                appliedNotices += ((Number) res.getOrDefault("appliedCount", 0)).intValue();
            }
            return appliedNotices;
        } catch (Exception e) {
            log.warn("autoApplyCreditsForPeriod failed for mode={} period={}: {}", mode, period, e.getMessage());
            return 0;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void voidCredit(Long creditId) {
        EngPaymentCredit credit = creditMapper.selectById(creditId);
        if (credit == null) {
            throw new BizException(404, "预收结余记录不存在");
        }
        credit.setStatus(EngPaymentCredit.STATUS_VOID);
        credit.setRemainingAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        creditMapper.updateById(credit);
    }

    /**
     * 当缴费回执或预收结余池原件被删除时，自动同步对应通知单实收金额/缴费状态，并作废不再成立的可用预收结余。
     */
    @Transactional(rollbackFor = Exception.class)
    public void onReceiptFileDeleted(SysFile deletedFile) {
        if (deletedFile == null || !StringUtils.hasText(deletedFile.getBizType()) || deletedFile.getBizId() == null) {
            return;
        }
        String bizType = deletedFile.getBizType().trim();
        if (BIZ_TYPE_CREDIT_RECEIPT.equals(bizType)) {
            List<EngPaymentCredit> linked = creditMapper.selectList(
                    new LambdaQueryWrapper<EngPaymentCredit>()
                            .eq(EngPaymentCredit::getStatus, EngPaymentCredit.STATUS_AVAILABLE)
                            .and(w -> w.eq(EngPaymentCredit::getId, deletedFile.getBizId())
                                    .or()
                                    .eq(deletedFile.getId() != null, EngPaymentCredit::getSourceFileId, deletedFile.getId())));
            for (EngPaymentCredit c : linked) {
                markCreditVoid(c, "预收结余回执附件已删除，结余自动作废");
            }
            return;
        }
        boolean isLease = LeaseFeePaymentService.BIZ_TYPE.equals(bizType);
        boolean isUtility = FeeNoticePaymentService.BIZ_TYPE.equals(bizType);
        if (!isLease && !isUtility) return;

        String normMode = isLease ? MODE_LEASE : MODE_UTILITY;
        Long noticeId = deletedFile.getBizId();

        List<SysFile> remaining = sysFileMapper.selectList(
                new LambdaQueryWrapper<SysFile>()
                        .eq(SysFile::getBizType, bizType)
                        .eq(SysFile::getBizId, noticeId)
                        .orderByAsc(SysFile::getId));

        BigDecimal due = BigDecimal.ZERO;
        BigDecimal curReceived = null;
        boolean noticeExists = false;
        if (isLease) {
            LeaseFeeNotice n = leaseNoticeMapper.selectById(noticeId);
            if (n != null) {
                noticeExists = true;
                due = scale2(n.getTotalDue());
                curReceived = n.getReceivedAmount() == null ? null : scale2(n.getReceivedAmount());
            }
        } else {
            FeeNotice n = feeNoticeMapper.selectById(noticeId);
            if (n != null) {
                noticeExists = true;
                due = scale2(n.getTotalDue());
                curReceived = n.getReceivedAmount() == null ? null : scale2(n.getReceivedAmount());
            }
        }

        // 解析剩余回执中的金额
        boolean allRemParseable = !remaining.isEmpty();
        BigDecimal remAppliedSum = BigDecimal.ZERO;
        BigDecimal remOrigMax = BigDecimal.ZERO;
        Set<BigDecimal> remOrigAmounts = new HashSet<>();
        for (SysFile sf : remaining) {
            BigDecimal app = NoticeDocumentAiService.parseReceiptAmountFromFileName(sf.getOriginalName());
            BigDecimal orig = parseOriginalReceiptAmount(sf.getOriginalName());
            if (app == null) {
                allRemParseable = false;
            } else {
                remAppliedSum = remAppliedSum.add(app);
            }
            BigDecimal effOrig = orig != null ? orig : app;
            if (effOrig != null) {
                remOrigAmounts.add(effOrig);
                if (effOrig.compareTo(remOrigMax) > 0) remOrigMax = effOrig;
            }
        }
        remAppliedSum = scale2(remAppliedSum);

        // 1) 同步作废不再有回执支撑的可用预收结余
        BigDecimal deletedAppAmt = NoticeDocumentAiService.parseReceiptAmountFromFileName(deletedFile.getOriginalName());
        BigDecimal deletedOrigAmt = parseOriginalReceiptAmount(deletedFile.getOriginalName());
        BigDecimal deletedEffOrig = deletedOrigAmt != null ? deletedOrigAmt : deletedAppAmt;
        List<EngPaymentCredit> candidateCredits = creditMapper.selectList(
                new LambdaQueryWrapper<EngPaymentCredit>()
                        .eq(EngPaymentCredit::getStatus, EngPaymentCredit.STATUS_AVAILABLE)
                        .and(w -> w.eq(deletedFile.getId() != null, EngPaymentCredit::getSourceFileId, deletedFile.getId())
                                .or()
                                .eq(EngPaymentCredit::getMode, normMode)
                                .eq(EngPaymentCredit::getSourceNoticeId, noticeId)));
        for (EngPaymentCredit c : candidateCredits) {
            boolean directFile = deletedFile.getId() != null && Objects.equals(deletedFile.getId(), c.getSourceFileId());
            boolean noReceiptsLeft = remaining.isEmpty();
            boolean deletedMatchedOrig = deletedEffOrig != null && c.getOriginalReceiptAmount() != null
                    && deletedEffOrig.subtract(scale2(c.getOriginalReceiptAmount())).abs().compareTo(EPS) <= 0
                    && remOrigAmounts.stream().noneMatch(r -> r.subtract(scale2(c.getOriginalReceiptAmount())).abs().compareTo(EPS) <= 0);
            boolean remWithinDue = allRemParseable && noticeExists
                    && remAppliedSum.compareTo(due.add(EPS)) <= 0
                    && remOrigMax.compareTo(due.add(EPS)) <= 0;
            if (directFile || noReceiptsLeft || deletedMatchedOrig || remWithinDue || !noticeExists) {
                markCreditVoid(c, "来源回执「" + safe(deletedFile.getOriginalName()) + "」已删除，预收结余自动作废");
            }
        }

        // 2) 同步通知单实收金额与缴费状态
        if (!noticeExists) return;
        if (remaining.isEmpty()) {
            if (isLease) {
                leasePayments.updateStatusAndReceived(noticeId, FeeNoticePaymentService.STATUS_UNPAID, null);
            } else {
                feePayments.updateStatusAndReceived(noticeId, FeeNoticePaymentService.STATUS_UNPAID, null);
            }
        } else if (allRemParseable && curReceived != null && curReceived.compareTo(remAppliedSum.add(EPS)) > 0) {
            BigDecimal nextRec = scale2(remAppliedSum);
            int nextSt = FeeNoticePaymentService.resolvePaymentStatus(due, nextRec, FeeNoticePaymentService.STATUS_UNPAID);
            if (isLease) {
                leasePayments.updateStatusAndReceived(noticeId, nextSt, nextRec);
            } else {
                feePayments.updateStatusAndReceived(noticeId, nextSt, nextRec);
            }
        }
    }

    /** 人工将来源通知单改回「未缴费」或调低实收金额低于应收时，同步作废对应可用预收结余 */
    @Transactional(rollbackFor = Exception.class)
    public void onNoticePaymentChanged(String mode, Long noticeId, BigDecimal due, BigDecimal newReceivedAmount, Integer newStatus) {
        if (noticeId == null) return;
        String normMode = normalizeMode(mode);
        boolean resetToUnpaid = Integer.valueOf(FeeNoticePaymentService.STATUS_UNPAID).equals(newStatus);
        boolean belowDue = newReceivedAmount != null && due != null
                && due.subtract(newReceivedAmount).compareTo(new BigDecimal("0.01")) >= 0;
        if (!resetToUnpaid && !belowDue) return;

        List<EngPaymentCredit> active = creditMapper.selectList(
                new LambdaQueryWrapper<EngPaymentCredit>()
                        .eq(EngPaymentCredit::getStatus, EngPaymentCredit.STATUS_AVAILABLE)
                        .eq(EngPaymentCredit::getMode, normMode)
                        .eq(EngPaymentCredit::getSourceNoticeId, noticeId));
        for (EngPaymentCredit c : active) {
            markCreditVoid(c, "原账单实收状态已调低或重置为未缴费，预收结余自动作废");
        }
    }

    /** 通知单被删除时同步作废其产生的可用预收结余 */
    @Transactional(rollbackFor = Exception.class)
    public void onNoticesDeleted(String mode, List<Long> noticeIds) {
        if (noticeIds == null || noticeIds.isEmpty()) return;
        String normMode = normalizeMode(mode);
        List<EngPaymentCredit> active = creditMapper.selectList(
                new LambdaQueryWrapper<EngPaymentCredit>()
                        .eq(EngPaymentCredit::getStatus, EngPaymentCredit.STATUS_AVAILABLE)
                        .eq(EngPaymentCredit::getMode, normMode)
                        .in(EngPaymentCredit::getSourceNoticeId, noticeIds));
        for (EngPaymentCredit c : active) {
            markCreditVoid(c, "来源通知单已删除，预收结余自动作废");
        }
    }

    private void markCreditVoid(EngPaymentCredit c, String reason) {
        if (c == null) return;
        c.setStatus(EngPaymentCredit.STATUS_VOID);
        c.setRemainingAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        if (StringUtils.hasText(reason)) {
            String prev = safe(c.getRemark());
            String next = StringUtils.hasText(prev) ? prev + " | " + reason : reason;
            c.setRemark(next.length() > 480 ? next.substring(0, 480) : next);
        }
        creditMapper.updateById(c);
    }

    private static BigDecimal parseOriginalReceiptAmount(String name) {
        if (!StringUtils.hasText(name)) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("原回执\\s*([0-9]+(?:\\.[0-9]{1,2})?)\\s*元").matcher(name);
        if (m.find()) {
            try {
                return new BigDecimal(m.group(1)).setScale(2, RoundingMode.HALF_UP);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /**
     * 启动时一次性幂等梳理存量超额缴费单（例如实收 120,000 > 应收 117,000 且被旧逻辑误标为「部分缴费」）：
     * - 将原账单实收修正为满额应收并标记「已缴费」；
     * - 将超额部分连同原回执自动顺延至后续同费种未缴月份，若无未缴月份则自动转入「预收结余池」。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void reconcileOverpaidNoticesOnStartup() {
        try {
            int fixed = reconcileExistingOverpaidNotices();
            if (fixed > 0) {
                log.info("Auto-reconciled {} historical overpaid notice(s) into PAID + carryover/credit pool", fixed);
            }
        } catch (Exception e) {
            log.warn("reconcileOverpaidNoticesOnStartup skipped: {}", e.getMessage());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int reconcileExistingOverpaidNotices() {
        List<UnifiedNotice> all = loadAllActiveNotices();
        int count = 0;
        for (UnifiedNotice n : all) {
            if (n.receivedAmount() == null || n.dueSafe().compareTo(BigDecimal.ZERO) <= 0) continue;
            BigDecimal excess = scale2(n.receivedAmount().subtract(n.dueSafe()));
            if (excess.compareTo(EPS) <= 0) continue;

            BigDecimal origTotal = scale2(n.receivedAmount());
            // 1. 将本账单封顶为满额应收并标记「已缴费」
            if (MODE_LEASE.equals(n.mode())) {
                leasePayments.updateStatusAndReceived(n.id(), FeeNoticePaymentService.STATUS_PAID, n.dueSafe());
            } else {
                feePayments.updateStatusAndReceived(n.id(), FeeNoticePaymentService.STATUS_PAID, n.dueSafe());
            }

            // 2. 找到本账单已有最新回执文件，便于复制挂载到顺延月 / 预收结余池
            String bizType = MODE_LEASE.equals(n.mode())
                    ? LeaseFeePaymentService.BIZ_TYPE : FeeNoticePaymentService.BIZ_TYPE;
            List<SysFile> receiptFiles = sysFileMapper.selectList(
                    new LambdaQueryWrapper<SysFile>()
                            .eq(SysFile::getBizType, bizType)
                            .eq(SysFile::getBizId, n.id())
                            .orderByDesc(SysFile::getId)
                            .last("LIMIT 1"));
            byte[] srcBytes = null;
            String srcOrigName = "receipt.pdf";
            String srcContentType = "application/octet-stream";
            if (!receiptFiles.isEmpty()) {
                SysFile sf = receiptFiles.get(0);
                if (StringUtils.hasText(sf.getOriginalName())) srcOrigName = sf.getOriginalName();
                if (StringUtils.hasText(sf.getContentType())) srcContentType = sf.getContentType();
                if (StringUtils.hasText(sf.getStorePath())) {
                    try {
                        srcBytes = Files.readAllBytes(storageService.resolveExisting(sf.getStorePath()));
                    } catch (Exception ignored) {
                    }
                }
            }

            // 3. 优先将超额部分顺延至该租户同费种后续已出账未缴月份；剩余部分转入预收结余池
            List<UnifiedNotice> nextUnpaid = loadUnpaidNoticesForTenant(n.mode(), n.feeCategory(), n.tenantName(), null)
                    .stream()
                    .filter(u -> !Objects.equals(u.id(), n.id()))
                    .sorted(Comparator.comparing(UnifiedNotice::period).thenComparing(UnifiedNotice::id))
                    .toList();

            BigDecimal remaining = excess;
            int stepIdx = 0;
            for (UnifiedNotice target : nextUnpaid) {
                if (remaining.compareTo(EPS) <= 0) break;
                BigDecimal need = target.arrears();
                if (need.compareTo(EPS) <= 0) continue;
                stepIdx++;
                BigDecimal apply = scale2(remaining.min(need));
                if (MODE_LEASE.equals(n.mode())) {
                    leasePayments.addReceivedAmount(target.id(), apply);
                } else {
                    feePayments.addReceivedAmount(target.id(), apply);
                }
                if (srcBytes != null && srcBytes.length > 0) {
                    String displayName = buildCarryoverReceiptName(
                            target.period(), target.tenantName(), target.categoryLabel(),
                            apply, origTotal, n.period(), stepIdx + 1, stepIdx + 1, true, false, srcOrigName);
                    MultipartFile copy = inMemoryFile(displayName, srcContentType, srcBytes);
                    if (MODE_LEASE.equals(n.mode())) {
                        leasePayments.upload(copy, target.id(), displayName, false);
                    } else {
                        feePayments.upload(copy, target.id(), displayName, false);
                    }
                }
                remaining = scale2(remaining.subtract(apply).max(BigDecimal.ZERO));
            }

            if (remaining.compareTo(EPS) > 0) {
                EngPaymentCredit credit = new EngPaymentCredit();
                credit.setMode(n.mode());
                credit.setFeeCategory(n.feeCategory());
                credit.setTenantName(n.tenantName());
                credit.setSourcePeriod(n.period());
                credit.setSourceNoticeId(n.id());
                credit.setSourceNoticeNo(safe(n.noticeNo()));
                credit.setOriginalReceiptAmount(origTotal);
                credit.setCreditAmount(remaining);
                credit.setRemainingAmount(remaining);
                credit.setStatus(EngPaymentCredit.STATUS_AVAILABLE);
                credit.setRemark("来自 " + n.period() + " 超额缴费（实收 ¥" + fmtMoney(origTotal)
                        + " / 应收 ¥" + fmtMoney(n.dueSafe()) + "）自动梳理转入预收结余池");
                creditMapper.insert(credit);

                if (srcBytes != null && srcBytes.length > 0) {
                    String creditFileName = buildCreditPoolFileName(
                            n.period(), n.tenantName(), n.categoryLabel(), remaining, origTotal, srcOrigName);
                    MultipartFile creditFile = inMemoryFile(creditFileName, srcContentType, srcBytes);
                    FileStorageService.StoredResult stored = storageService.store(creditFile);
                    SysFile sf = new SysFile();
                    sf.setBizType(BIZ_TYPE_CREDIT_RECEIPT);
                    sf.setBizId(credit.getId());
                    sf.setOriginalName(creditFileName);
                    sf.setStorePath(stored.storePath());
                    sf.setUrl(stored.url());
                    sf.setExt(stored.ext());
                    sf.setContentType(stored.contentType());
                    sf.setFileSize(stored.size());
                    sysFileMapper.insert(sf);

                    credit.setSourceFileId(sf.getId());
                    credit.setSourceFileName(creditFileName);
                    creditMapper.updateById(credit);
                }
            }
            count++;
        }
        return count;
    }

    private Map<String, Object> doOffsetCredit(EngPaymentCredit credit, List<UnifiedNotice> targets) {
        byte[] srcBytes = null;
        String srcOrigName = credit.getSourceFileName();
        String srcContentType = "application/octet-stream";
        if (credit.getSourceFileId() != null) {
            SysFile sf = sysFileMapper.selectById(credit.getSourceFileId());
            if (sf != null && StringUtils.hasText(sf.getStorePath())) {
                try {
                    Path p = storageService.resolveExisting(sf.getStorePath());
                    srcBytes = Files.readAllBytes(p);
                    if (!StringUtils.hasText(srcOrigName)) srcOrigName = sf.getOriginalName();
                    if (StringUtils.hasText(sf.getContentType())) srcContentType = sf.getContentType();
                } catch (Exception e) {
                    log.warn("Credit source file {} unreadable: {}", credit.getSourceFileId(), e.getMessage());
                }
            }
        }

        BigDecimal remaining = scale2(credit.getRemainingAmount());
        List<Map<String, Object>> applied = new ArrayList<>();
        List<String> noteParts = new ArrayList<>();

        for (UnifiedNotice target : targets) {
            if (remaining.compareTo(EPS) <= 0) break;
            BigDecimal need = target.arrears();
            if (need.compareTo(EPS) <= 0) continue;

            BigDecimal apply = scale2(remaining.min(need));
            BigDecimal afterRec;
            Integer afterSt;
            if (MODE_LEASE.equals(credit.getMode())) {
                LeaseFeeNotice updated = leasePayments.addReceivedAmount(target.id(), apply);
                afterRec = updated.getReceivedAmount();
                afterSt = updated.getPaymentStatus();
            } else {
                FeeNotice updated = feePayments.addReceivedAmount(target.id(), apply);
                afterRec = updated.getReceivedAmount();
                afterSt = updated.getPaymentStatus();
            }

            String displayName = buildCreditOffsetFileName(
                    target.period(), target.tenantName(), target.categoryLabel(),
                    apply, credit.getSourcePeriod(), credit.getOriginalReceiptAmount(), srcOrigName);
            SysFile savedFile = null;
            if (srcBytes != null && srcBytes.length > 0) {
                MultipartFile copy = inMemoryFile(displayName, srcContentType, srcBytes);
                savedFile = MODE_LEASE.equals(credit.getMode())
                        ? leasePayments.upload(copy, target.id(), displayName, false)
                        : feePayments.upload(copy, target.id(), displayName, false);
            }

            if (dingTalkNotify != null && !DingTalkInvoiceNotifyService.isRentCategory(credit.getFeeCategory())) {
                dingTalkNotify.notifyAfterReceipt(
                        credit.getFeeCategory(), target.noticeNo(), target.period(),
                        target.tenantName(), target.unitName(), target.dueSafe(), afterRec,
                        credit.getMode(), target.id());
            }

            remaining = scale2(remaining.subtract(apply).max(BigDecimal.ZERO));
            noteParts.add(target.period() + "抵扣¥" + fmtMoney(apply) + "(" + payStatusLabel(afterSt) + ")");

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("noticeId", target.id());
            item.put("period", target.period());
            item.put("noticeNo", target.noticeNo());
            item.put("applyAmount", apply);
            item.put("afterReceived", afterRec);
            item.put("afterStatus", afterSt);
            item.put("afterStatusLabel", payStatusLabel(afterSt));
            item.put("fileId", savedFile != null ? savedFile.getId() : null);
            item.put("fileName", savedFile != null ? savedFile.getOriginalName() : displayName);
            applied.add(item);
        }

        credit.setRemainingAmount(remaining);
        if (remaining.compareTo(EPS) <= 0) {
            credit.setRemainingAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
            credit.setStatus(EngPaymentCredit.STATUS_EXHAUSTED);
        }
        String trace = String.join("；", noteParts);
        if (StringUtils.hasText(trace)) {
            String prev = safe(credit.getRemark());
            String merged = StringUtils.hasText(prev) ? prev + " | " + trace : trace;
            credit.setRemark(merged.length() > 480 ? merged.substring(0, 480) : merged);
        }
        creditMapper.updateById(credit);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("creditId", credit.getId());
        resp.put("appliedCount", applied.size());
        resp.put("applied", applied);
        resp.put("remainingAmount", credit.getRemainingAmount());
        resp.put("status", credit.getStatus());
        resp.put("summaryText", applied.isEmpty() ? "未执行抵扣"
                : "已用预收结余完成抵扣：" + trace + (remaining.compareTo(EPS) > 0 ? "（剩余结余 ¥" + fmtMoney(remaining) + "）" : "（结余已全部用完）"));
        return resp;
    }

    // =========================================================================
    // 内部算法 & 文件命名辅助
    // =========================================================================

    private CarryoverPreview computePlan(UnifiedNotice start, List<UnifiedNotice> targets,
                                         BigDecimal payAmount, String sampleFileName) {
        BigDecimal remaining = scale2(payAmount);
        List<TempAlloc> raw = new ArrayList<>();

        for (UnifiedNotice t : targets) {
            if (remaining.compareTo(EPS) <= 0) break;
            BigDecimal need = t.arrears();
            if (need.compareTo(EPS) <= 0) continue;
            BigDecimal apply = scale2(remaining.min(need));
            BigDecimal afterRec = scale2(t.effectiveReceived().add(apply));
            int afterSt = FeeNoticePaymentService.resolvePaymentStatus(t.dueSafe(), afterRec, FeeNoticePaymentService.STATUS_PAID);
            BigDecimal remArr = scale2(t.dueSafe().subtract(afterRec).max(BigDecimal.ZERO));
            raw.add(new TempAlloc(t, apply, afterRec, remArr, afterSt));
            remaining = scale2(remaining.subtract(apply).max(BigDecimal.ZERO));
        }

        BigDecimal excess = remaining.compareTo(EPS) > 0 ? remaining : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        boolean multi = raw.size() > 1 || excess.compareTo(EPS) > 0;
        int totalParts = raw.size() + (excess.compareTo(EPS) > 0 ? 1 : 0);

        List<AllocationStep> steps = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            TempAlloc a = raw.get(i);
            boolean isOrigin = Objects.equals(a.notice.id(), start.id());
            String displayName = buildCarryoverReceiptName(
                    a.notice.period(), a.notice.tenantName(), a.notice.categoryLabel(),
                    a.apply, payAmount, start.period(),
                    i + 1, totalParts, multi, isOrigin, sampleFileName);
            steps.add(new AllocationStep(
                    a.notice.id(), a.notice.period(), safe(a.notice.noticeNo()), safe(a.notice.unitName()),
                    a.notice.dueSafe(), a.notice.effectiveReceived(), a.apply, a.afterRec, a.remArr,
                    a.afterSt, payStatusLabel(a.afterSt), displayName, isOrigin));
        }

        StringBuilder summary = new StringBuilder();
        if (!steps.isEmpty()) {
            summary.append(steps.stream()
                    .map(s -> s.period() + " 核销 ¥" + fmtMoney(s.applyAmount()) + "（" + s.afterStatusLabel() + "）")
                    .collect(Collectors.joining(" → ")));
        }
        if (excess.compareTo(EPS) > 0) {
            if (!summary.isEmpty()) summary.append(" → ");
            summary.append("剩余 ¥").append(fmtMoney(excess)).append(" 自动转入预收结余池");
        }

        return new CarryoverPreview(
                start.mode(), start.feeCategory(), start.categoryLabel(), start.tenantName(),
                start.period(), payAmount, multi, steps, excess, summary.toString());
    }

    private record TempAlloc(UnifiedNotice notice, BigDecimal apply, BigDecimal afterRec, BigDecimal remArr, int afterSt) {}

    static String buildCarryoverReceiptName(
            String period, String tenantName, String categoryLabel,
            BigDecimal applyAmount, BigDecimal originalTotalAmount, String sourcePeriod,
            int partIndex, int totalParts, boolean isCarryover, boolean isOrigin, String origFileName) {
        String ext = extractExt(origFileName);
        String safeTenant = sanitizeFilePart(tenantName);
        String safeCat = sanitizeFilePart(categoryLabel);
        String base = period + "_" + safeTenant + "_" + safeCat + "_回执_" + fmtMoney(applyAmount) + "元";
        if (!isCarryover) {
            return base + ext;
        }
        if (isOrigin) {
            return base + "【跨月分摊" + partIndex + "-" + totalParts + "·原回执" + fmtMoney(originalTotalAmount) + "元】" + ext;
        }
        return base + "【由" + sourcePeriod + "超额顺延" + partIndex + "-" + totalParts + "·原回执" + fmtMoney(originalTotalAmount) + "元】" + ext;
    }

    static String buildCreditPoolFileName(String sourcePeriod, String tenantName, String categoryLabel,
                                          BigDecimal creditAmount, BigDecimal originalTotalAmount, String origFileName) {
        String ext = extractExt(origFileName);
        return sourcePeriod + "_" + sanitizeFilePart(tenantName) + "_" + sanitizeFilePart(categoryLabel)
                + "_预收结余_" + fmtMoney(creditAmount) + "元【原回执" + fmtMoney(originalTotalAmount) + "元】" + ext;
    }

    static String buildCreditOffsetFileName(String targetPeriod, String tenantName, String categoryLabel,
                                            BigDecimal applyAmount, String sourcePeriod,
                                            BigDecimal originalTotalAmount, String origFileName) {
        String ext = extractExt(origFileName);
        return targetPeriod + "_" + sanitizeFilePart(tenantName) + "_" + sanitizeFilePart(categoryLabel)
                + "_回执_" + fmtMoney(applyAmount) + "元【由" + sourcePeriod + "预收结余抵扣·原回执"
                + fmtMoney(originalTotalAmount) + "元】" + ext;
    }

    private List<UnifiedNotice> buildCarryoverSequence(UnifiedNotice start) {
        List<UnifiedNotice> allSame = loadUnpaidNoticesForTenant(start.mode(), start.feeCategory(), start.tenantName(), null);
        List<UnifiedNotice> seq = new ArrayList<>();
        // 起始通知单永远排第一（即使欠费刚好从它开始往后顺延）
        if (start.arrears().compareTo(EPS) > 0) {
            seq.add(start);
        }
        // 后续月份（>= 起始账期）按账期从早到晚自动顺延
        for (UnifiedNotice n : allSame) {
            if (Objects.equals(n.id(), start.id())) continue;
            if (n.period().compareTo(start.period()) >= 0) {
                seq.add(n);
            }
        }
        // 若用户从较晚月份起手仍有剩余且还有更早欠费月未结清，也兜底按时间先后顺延，避免漏欠
        for (UnifiedNotice n : allSame) {
            if (Objects.equals(n.id(), start.id())) continue;
            if (n.period().compareTo(start.period()) < 0) {
                seq.add(n);
            }
        }
        return seq;
    }

    private UnifiedNotice loadSingleNotice(String normMode, Long noticeId) {
        if (noticeId == null || noticeId <= 0) {
            throw new BizException("请选择有效的缴费通知单");
        }
        if (MODE_LEASE.equals(normMode)) {
            LeaseFeeNotice n = leaseNoticeMapper.selectById(noticeId);
            if (n == null) throw new BizException(404, "租金/物业费通知单不存在或已删除");
            String cat = "RENT".equalsIgnoreCase(n.getFeeCategory()) ? CAT_RENT : CAT_PROPERTY;
            return new UnifiedNotice(MODE_LEASE, cat, categoryLabelOf(cat),
                    n.getId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                    safe(n.getTenantName()), safe(n.getUnitName()),
                    n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(), n.getPaymentStatus(), n.getInvoiceStatus());
        }
        FeeNotice n = feeNoticeMapper.selectById(noticeId);
        if (n == null) throw new BizException(404, "水电及垃圾费通知单不存在或已删除");
        return new UnifiedNotice(MODE_UTILITY, CAT_UTILITY, categoryLabelOf(CAT_UTILITY),
                n.getId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                safe(n.getTenantName()), safe(n.getUnitName()),
                n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(), n.getPaymentStatus(), n.getInvoiceStatus());
    }

    /**
     * 跨月前期欠费去重：
     * 通知单上可能手工填入了「前期欠费(priorArrears)」导致 totalDue = 当期费用 + 前期欠费（例如 11 月欠 1.8 万，
     * 12 月通知单把 1.8 万写进前期欠费导致 12 月 totalDue = 3.6 万）。
     * 若更早账期（如 11 月）的通知单在系统里本身仍处于未缴/部分缴状态，直接相加会把 1.8 万重复计算两次（算成 5.4 万）。
     * 本方法按「租户 + 费种」按账期升序扫描，对后续账期中与更早账期系统未缴欠费重叠的 priorArrears 自动扣除，
     * 避免跨月汇总与当月统计重复计欠；若系统里不存在更早未缴单（如系统上线前历史欠费），则原样保留不丢欠费。
     */
    private List<UnifiedNotice> deduplicatePriorArrears(List<UnifiedNotice> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        Map<String, List<UnifiedNotice>> byKey = new LinkedHashMap<>();
        for (UnifiedNotice n : raw) {
            byKey.computeIfAbsent(tenantCatKey(n.mode(), n.feeCategory(), n.tenantName()), k -> new ArrayList<>())
                    .add(n);
        }
        List<UnifiedNotice> result = new ArrayList<>(raw.size());
        for (List<UnifiedNotice> group : byKey.values()) {
            group.sort(Comparator.comparing(UnifiedNotice::period).thenComparing(UnifiedNotice::id));
            BigDecimal priorPeriodsUnpaid = BigDecimal.ZERO;
            String curPeriod = null;
            BigDecimal curPeriodAddedArrears = BigDecimal.ZERO;
            for (UnifiedNotice n : group) {
                if (!Objects.equals(curPeriod, n.period())) {
                    priorPeriodsUnpaid = priorPeriodsUnpaid.add(curPeriodAddedArrears);
                    curPeriod = n.period();
                    curPeriodAddedArrears = BigDecimal.ZERO;
                }
                UnifiedNotice effective = n;
                BigDecimal pa = n.priorArrearsSafe();
                if (pa.compareTo(EPS) > 0 && priorPeriodsUnpaid.compareTo(EPS) > 0) {
                    BigDecimal overlap = pa.min(priorPeriodsUnpaid).min(n.dueSafe());
                    if (overlap.compareTo(EPS) > 0) {
                        effective = n.withAdjustedTotalDue(n.dueSafe().subtract(overlap));
                    }
                }
                curPeriodAddedArrears = curPeriodAddedArrears.add(effective.arrears());
                result.add(effective);
            }
        }
        return result;
    }

    private List<UnifiedNotice> loadAllActiveNotices() {
        List<UnifiedNotice> out = new ArrayList<>();

        Set<Long> activeUtilityPeriodIds = feePeriodMapper.selectList(new LambdaQueryWrapper<FeePeriod>())
                .stream().map(FeePeriod::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (!activeUtilityPeriodIds.isEmpty()) {
            List<FeeNotice> feeNotices = feeNoticeMapper.selectList(
                    new LambdaQueryWrapper<FeeNotice>().in(FeeNotice::getFeePeriodId, activeUtilityPeriodIds));
            for (FeeNotice n : feeNotices) {
                out.add(new UnifiedNotice(MODE_UTILITY, CAT_UTILITY, categoryLabelOf(CAT_UTILITY),
                        n.getId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                        safe(n.getTenantName()), safe(n.getUnitName()),
                        n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(), n.getPaymentStatus(), n.getInvoiceStatus()));
            }
        }

        Set<Long> activeLeasePeriodIds = leasePeriodMapper.selectList(new LambdaQueryWrapper<LeaseFeePeriod>())
                .stream().map(LeaseFeePeriod::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (!activeLeasePeriodIds.isEmpty()) {
            List<LeaseFeeNotice> leaseNotices = leaseNoticeMapper.selectList(
                    new LambdaQueryWrapper<LeaseFeeNotice>().in(LeaseFeeNotice::getLeasePeriodId, activeLeasePeriodIds));
            for (LeaseFeeNotice n : leaseNotices) {
                String cat = "RENT".equalsIgnoreCase(n.getFeeCategory()) ? CAT_RENT : CAT_PROPERTY;
                out.add(new UnifiedNotice(MODE_LEASE, cat, categoryLabelOf(cat),
                        n.getId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                        safe(n.getTenantName()), safe(n.getUnitName()),
                        n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(), n.getPaymentStatus(), n.getInvoiceStatus()));
            }
        }

        return out;
    }

    private List<UnifiedNotice> loadUnpaidNoticesForTenant(String mode, String feeCategory, String tenantName, String onlyPeriod) {
        String normMode = normalizeMode(mode);
        String targetTenant = safe(tenantName);
        if (!StringUtils.hasText(targetTenant)) return List.of();
        List<UnifiedNotice> list = new ArrayList<>();

        if (MODE_LEASE.equals(normMode)) {
            Set<Long> activePeriodIds = leasePeriodMapper.selectList(new LambdaQueryWrapper<LeaseFeePeriod>())
                    .stream().map(LeaseFeePeriod::getId).filter(Objects::nonNull).collect(Collectors.toSet());
            if (activePeriodIds.isEmpty()) return List.of();
            LambdaQueryWrapper<LeaseFeeNotice> qw = new LambdaQueryWrapper<LeaseFeeNotice>()
                    .in(LeaseFeeNotice::getLeasePeriodId, activePeriodIds)
                    .eq(LeaseFeeNotice::getFeeCategory, feeCategory)
                    .eq(LeaseFeeNotice::getTenantName, targetTenant)
                    .eq(StringUtils.hasText(onlyPeriod), LeaseFeeNotice::getPeriod, onlyPeriod)
                    .orderByAsc(LeaseFeeNotice::getPeriod)
                    .orderByAsc(LeaseFeeNotice::getId);
            for (LeaseFeeNotice n : leaseNoticeMapper.selectList(qw)) {
                UnifiedNotice u = new UnifiedNotice(MODE_LEASE, feeCategory, categoryLabelOf(feeCategory),
                        n.getId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                        safe(n.getTenantName()), safe(n.getUnitName()),
                        n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(), n.getPaymentStatus(), n.getInvoiceStatus());
                if (u.arrears().compareTo(EPS) > 0) list.add(u);
            }
        } else {
            Set<Long> activePeriodIds = feePeriodMapper.selectList(new LambdaQueryWrapper<FeePeriod>())
                    .stream().map(FeePeriod::getId).filter(Objects::nonNull).collect(Collectors.toSet());
            if (activePeriodIds.isEmpty()) return List.of();
            LambdaQueryWrapper<FeeNotice> qw = new LambdaQueryWrapper<FeeNotice>()
                    .in(FeeNotice::getFeePeriodId, activePeriodIds)
                    .eq(FeeNotice::getTenantName, targetTenant)
                    .eq(StringUtils.hasText(onlyPeriod), FeeNotice::getPeriod, onlyPeriod)
                    .orderByAsc(FeeNotice::getPeriod)
                    .orderByAsc(FeeNotice::getId);
            for (FeeNotice n : feeNoticeMapper.selectList(qw)) {
                UnifiedNotice u = new UnifiedNotice(MODE_UTILITY, CAT_UTILITY, categoryLabelOf(CAT_UTILITY),
                        n.getId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                        safe(n.getTenantName()), safe(n.getUnitName()),
                        n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(), n.getPaymentStatus(), n.getInvoiceStatus());
                if (u.arrears().compareTo(EPS) > 0) list.add(u);
            }
        }
        return deduplicatePriorArrears(list).stream().filter(u -> u.arrears().compareTo(EPS) > 0).toList();
    }

    private Map<String, Object> buildStatsBlock(List<UnifiedNotice> rows) {
        List<UnifiedNotice> utility = rows.stream().filter(r -> CAT_UTILITY.equals(r.feeCategory())).toList();
        List<UnifiedNotice> rent = rows.stream().filter(r -> CAT_RENT.equals(r.feeCategory())).toList();
        List<UnifiedNotice> property = rows.stream().filter(r -> CAT_PROPERTY.equals(r.feeCategory())).toList();

        List<Map<String, Object>> breakdown = List.of(
                summarizeCategory(CAT_UTILITY, "水电及垃圾费", utility),
                summarizeCategory(CAT_RENT, "租金", rent),
                summarizeCategory(CAT_PROPERTY, "物业管理费", property)
        );
        Map<String, Object> total = summarizeCategory("TOTAL", "合计", rows);

        Map<String, Object> block = new LinkedHashMap<>();
        block.put("total", total);
        block.put("breakdown", breakdown);
        return block;
    }

    private Map<String, Object> summarizeCategory(String key, String label, List<UnifiedNotice> rows) {
        BigDecimal totalDue = BigDecimal.ZERO;
        BigDecimal totalRec = BigDecimal.ZERO;
        BigDecimal totalArr = BigDecimal.ZERO;
        int paid = 0, partial = 0, unpaid = 0;

        for (UnifiedNotice r : rows) {
            totalDue = totalDue.add(r.dueSafe());
            totalRec = totalRec.add(r.effectiveReceived());
            totalArr = totalArr.add(r.arrears());
            int st = r.paymentStatus() == null ? 0 : r.paymentStatus();
            if (st == FeeNoticePaymentService.STATUS_PAID || r.arrears().compareTo(EPS) <= 0 && r.dueSafe().compareTo(BigDecimal.ZERO) > 0) {
                paid++;
            } else if (st == FeeNoticePaymentService.STATUS_PARTIAL || r.effectiveReceived().compareTo(EPS) > 0) {
                partial++;
            } else {
                unpaid++;
            }
        }
        BigDecimal rate = totalDue.compareTo(BigDecimal.ZERO) > 0
                ? totalRec.multiply(BigDecimal.valueOf(100)).divide(totalDue, 1, RoundingMode.HALF_UP)
                    .min(BigDecimal.valueOf(100))
                : BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("noticeCount", rows.size());
        m.put("paidCount", paid);
        m.put("partialCount", partial);
        m.put("unpaidCount", unpaid);
        m.put("totalDue", scale2(totalDue));
        m.put("receivedAmount", scale2(totalRec));
        m.put("arrearsAmount", scale2(totalArr));
        m.put("collectionRate", rate);
        return m;
    }

    private static String normalizeMode(String mode) {
        if (!StringUtils.hasText(mode)) throw new BizException("缺少账单类型 mode");
        String m = mode.trim().toLowerCase(Locale.ROOT);
        if (MODE_LEASE.equals(m) || "rent".equals(m) || "property".equals(m)) return MODE_LEASE;
        if (MODE_UTILITY.equals(m) || "fee".equals(m)) return MODE_UTILITY;
        throw new BizException("不支持的账单类型: " + mode);
    }

    private static String categoryLabelOf(String feeCategory) {
        if (CAT_RENT.equalsIgnoreCase(feeCategory)) return "租金";
        if (CAT_PROPERTY.equalsIgnoreCase(feeCategory)) return "物业管理费";
        return "水电及垃圾费";
    }

    private static String payStatusLabel(Integer status) {
        if (Integer.valueOf(FeeNoticePaymentService.STATUS_PAID).equals(status)) return "已缴费";
        if (Integer.valueOf(FeeNoticePaymentService.STATUS_PARTIAL).equals(status)) return "部分缴费";
        return "未缴费";
    }

    private static String tenantCatKey(String mode, String feeCategory, String tenantName) {
        String normTenant = safe(tenantName).replace('（', '(').replace('）', ')').replaceAll("\\s+", "");
        return safe(mode).toLowerCase(Locale.ROOT) + "|" + safe(feeCategory).toUpperCase(Locale.ROOT) + "|" + normTenant;
    }

    private static String extractExt(String name) {
        if (!StringUtils.hasText(name)) return ".pdf";
        String trimmed = name.trim();
        int dot = trimmed.lastIndexOf('.');
        if (dot >= 0 && dot < trimmed.length() - 1) {
            String ext = trimmed.substring(dot).toLowerCase(Locale.ROOT);
            if (ext.length() <= 6) return ext;
        }
        return ".pdf";
    }

    private static String sanitizeFilePart(String s) {
        if (!StringUtils.hasText(s)) return "未知";
        return s.trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "");
    }

    private static BigDecimal scale2(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static String fmtMoney(BigDecimal v) {
        return scale2(v).toPlainString();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static MultipartFile inMemoryFile(String fileName, String contentType, byte[] bytes) {
        return new BytesMultipartFile("file", fileName, contentType, bytes);
    }

    private static final class BytesMultipartFile implements MultipartFile {
        private final String name;
        private final String originalFilename;
        private final String contentType;
        private final byte[] content;

        private BytesMultipartFile(String name, String originalFilename, String contentType, byte[] content) {
            this.name = name;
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
        @Override public java.io.InputStream getInputStream() { return new java.io.ByteArrayInputStream(content); }
        @Override public void transferTo(java.io.File dest) throws java.io.IOException {
            Files.write(dest.toPath(), content);
        }
    }
}
