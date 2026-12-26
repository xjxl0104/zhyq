package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.EngLateFeeConfig;
import com.zhyq.park.energy.entity.EngLateFeeRecord;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.FeePeriod;
import com.zhyq.park.energy.entity.LeaseContract;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.entity.LeaseFeePeriod;
import com.zhyq.park.energy.entity.NoticeHeaderProfile;
import com.zhyq.park.energy.mapper.EngLateFeeConfigMapper;
import com.zhyq.park.energy.mapper.EngLateFeeRecordMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.FeePeriodMapper;
import com.zhyq.park.energy.mapper.LeaseContractMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseFeePeriodMapper;
import com.zhyq.park.energy.mapper.NoticeHeaderProfileMapper;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.oa.entity.Document;
import com.zhyq.park.oa.entity.OaDocumentConfig;
import com.zhyq.park.oa.mapper.DocumentMapper;
import com.zhyq.park.oa.mapper.OaDocumentConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 缴费管理 - 滞纳金管理引擎：
 * 1. 动态汇总租金、物业管理费、水电及垃圾费全部应付款项，按每笔款项的付款截止日每日动态计算滞纳金；
 * 2. 按物业催缴节奏划分两级警示阶段：超期第1天起「催款函阶段」、延误第7天起「滞纳金通知函阶段」；
 * 3. 支持单笔与批量手动消除滞纳金（及撤销恢复计息），留存消除人、时间与原因；
 * 4. 实时关联每笔应付款项在系统中上传的银行回执（含回执列表、上传时间、实收金额），支持一键预览与生成催款函/滞纳金通知函。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LateFeeManageService {

    public static final String MODE_LEASE = "lease";
    public static final String MODE_UTILITY = "utility";
    public static final String CAT_RENT = "RENT";
    public static final String CAT_PROPERTY = "PROPERTY";
    public static final String CAT_UTILITY = "UTILITY";

    public static final String STAGE_PENALTY = "PENALTY_NOTICE"; // 延误>=7天：滞纳金通知函阶段
    public static final String STAGE_REMINDER = "REMINDER";      // 超期1~6天：催款函阶段
    public static final String STAGE_WAIVED = "WAIVED";          // 已手动消除
    public static final String STAGE_SETTLED = "SETTLED";        // 已传回执/已结清（逾期记录）
    public static final String STAGE_NORMAL = "NORMAL";          // 未逾期

    private static final BigDecimal EPS = new BigDecimal("0.005");
    private static final BigDecimal DEFAULT_DAILY_RATE = new BigDecimal("0.000500");
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String DEFAULT_RED_HEADER = "DIPARK数智云仓产业园物业服务中心";
    private static final Pattern DOC_NO_SEQ_PATTERN = Pattern.compile("〔(\\d{4})〕(\\d+)号$");

    private final EngLateFeeConfigMapper configMapper;
    private final EngLateFeeRecordMapper recordMapper;
    private final LeaseFeePeriodMapper leasePeriodMapper;
    private final LeaseFeeNoticeMapper leaseNoticeMapper;
    private final LeaseContractMapper leaseContractMapper;
    private final FeePeriodMapper feePeriodMapper;
    private final FeeNoticeMapper feeNoticeMapper;
    private final NoticeHeaderProfileMapper headerProfileMapper;
    private final SysFileMapper sysFileMapper;
    private final DocumentMapper documentMapper;
    private final OaDocumentConfigMapper oaDocumentConfigMapper;
    private final ObjectMapper objectMapper;

    public record NoticeKey(String mode, Long noticeId) {}

    public record ConfigUpdateReq(
            BigDecimal dailyRate,
            Integer reminderDay,
            Integer penaltyNoticeDay,
            Integer startAfterDays,
            String calcBasis,
            String remark
    ) {}

    public record WaiveReq(
            String mode,
            Long noticeId,
            String reason,
            List<NoticeKey> items
    ) {}

    public record OverrideReq(
            String mode,
            Long noticeId,
            LocalDate dueDateOverride,
            BigDecimal dailyRateOverride,
            String remark
    ) {}

    public record LetterReq(
            String mode,
            Long noticeId,
            String letterType, // REMINDER | PENALTY_NOTICE
            boolean createOaDoc,
            String title,
            String content
    ) {}

    private record RawNotice(
            String mode,
            String feeCategory,
            String categoryLabel,
            Long id,
            Long periodId,
            String period,
            String noticeNo,
            String tenantName,
            String unitName,
            BigDecimal totalDue,
            BigDecimal priorArrears,
            BigDecimal receivedAmount,
            Integer paymentStatus,
            Integer invoiceStatus,
            LocalDate dueDate,
            String dueDateSource
    ) {
        BigDecimal dueSafe() {
            return scale2(totalDue == null ? BigDecimal.ZERO : totalDue.max(BigDecimal.ZERO));
        }

        BigDecimal priorArrearsSafe() {
            return scale2(priorArrears == null ? BigDecimal.ZERO : priorArrears.max(BigDecimal.ZERO));
        }

        BigDecimal effectiveReceived() {
            if (receivedAmount != null) {
                return scale2(receivedAmount.max(BigDecimal.ZERO));
            }
            if (Integer.valueOf(FeeNoticePaymentService.STATUS_PAID).equals(paymentStatus)) {
                return dueSafe();
            }
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal arrears() {
            BigDecimal diff = dueSafe().subtract(effectiveReceived());
            return diff.compareTo(EPS) > 0 ? scale2(diff) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }

        RawNotice withAdjustedTotalDue(BigDecimal adjusted) {
            return new RawNotice(mode, feeCategory, categoryLabel, id, periodId, period, noticeNo,
                    tenantName, unitName, scale2(adjusted.max(BigDecimal.ZERO)),
                    priorArrears, receivedAmount, paymentStatus, invoiceStatus, dueDate, dueDateSource);
        }
    }

    public record LateFeeCalcResult(
            long overdueDays,
            long chargeableDays,
            BigDecimal baseAmount,
            BigDecimal dailyRate,
            BigDecimal dailyIncrement,
            BigDecimal calculatedLateFee,
            BigDecimal effectiveLateFee,
            String stage,
            String stageLabel
    ) {}

    /** 纯函数计算单笔滞纳金（便于单元测试与每日动态重算一致） */
    public static LateFeeCalcResult calculateLateFee(
            BigDecimal totalDue,
            BigDecimal arrears,
            LocalDate dueDate,
            LocalDate accrualEndDate,
            BigDecimal dailyRate,
            int reminderDay,
            int penaltyNoticeDay,
            int startAfterDays,
            String calcBasis,
            boolean waived,
            boolean settled
    ) {
        BigDecimal safeDue = scale2(totalDue == null ? BigDecimal.ZERO : totalDue.max(BigDecimal.ZERO));
        BigDecimal safeArrears = scale2(arrears == null ? BigDecimal.ZERO : arrears.max(BigDecimal.ZERO));
        BigDecimal rate = (dailyRate != null && dailyRate.compareTo(BigDecimal.ZERO) >= 0) ? dailyRate : DEFAULT_DAILY_RATE;

        long overdueDays = 0;
        if (dueDate != null && accrualEndDate != null && accrualEndDate.isAfter(dueDate)) {
            overdueDays = ChronoUnit.DAYS.between(dueDate, accrualEndDate);
        }
        int grace = Math.max(0, startAfterDays);
        long chargeableDays = Math.max(0, overdueDays - grace);

        BigDecimal baseAmount = EngLateFeeConfig.BASIS_TOTAL_DUE.equalsIgnoreCase(calcBasis)
                ? safeDue
                : (safeArrears.compareTo(EPS) > 0 ? safeArrears : safeDue);

        BigDecimal dailyInc = baseAmount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
        BigDecimal calculated = chargeableDays > 0
                ? baseAmount.multiply(rate).multiply(BigDecimal.valueOf(chargeableDays)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal effective = (waived || settled) ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : calculated;

        int remDay = Math.max(1, reminderDay);
        int penDay = Math.max(remDay, penaltyNoticeDay);

        String stage;
        String stageLabel;
        if (waived) {
            stage = STAGE_WAIVED;
            stageLabel = "已手动消除";
        } else if (settled) {
            stage = STAGE_SETTLED;
            stageLabel = overdueDays > 0 ? "已结清（曾逾期" + overdueDays + "天）" : "已结清";
        } else if (overdueDays >= penDay) {
            stage = STAGE_PENALTY;
            stageLabel = "延误≥" + penDay + "天 · 需发滞纳金通知函";
        } else if (overdueDays >= remDay) {
            stage = STAGE_REMINDER;
            stageLabel = "超期" + overdueDays + "天 · 需发催款函";
        } else {
            stage = STAGE_NORMAL;
            stageLabel = "未逾期";
        }

        return new LateFeeCalcResult(
                overdueDays, chargeableDays, baseAmount, rate,
                (waived || settled || overdueDays <= 0) ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : dailyInc,
                calculated, effective, stage, stageLabel
        );
    }

    public EngLateFeeConfig getConfig() {
        EngLateFeeConfig cfg = configMapper.selectById(1L);
        if (cfg == null) {
            cfg = new EngLateFeeConfig();
            cfg.setId(1L);
            cfg.setDailyRate(DEFAULT_DAILY_RATE);
            cfg.setReminderDay(1);
            cfg.setPenaltyNoticeDay(7);
            cfg.setStartAfterDays(0);
            cfg.setCalcBasis(EngLateFeeConfig.BASIS_ARREARS);
            cfg.setRemark("超期第1天发催款函，延误第7天发滞纳金通知函，默认按日万分之五动态计息");
            try {
                configMapper.insert(cfg);
            } catch (Exception ignored) {
            }
        }
        return cfg;
    }

    @Transactional(rollbackFor = Exception.class)
    public EngLateFeeConfig updateConfig(ConfigUpdateReq req) {
        if (req == null) throw new BizException("参数不能为空");
        EngLateFeeConfig cfg = getConfig();
        if (req.dailyRate() != null) {
            if (req.dailyRate().compareTo(BigDecimal.ZERO) < 0 || req.dailyRate().compareTo(new BigDecimal("0.05")) > 0) {
                throw new BizException("日滞纳金率需在 0% ~ 5% 之间");
            }
            cfg.setDailyRate(req.dailyRate().setScale(6, RoundingMode.HALF_UP));
        }
        if (req.reminderDay() != null) {
            cfg.setReminderDay(Math.max(1, req.reminderDay()));
        }
        if (req.penaltyNoticeDay() != null) {
            cfg.setPenaltyNoticeDay(Math.max(cfg.getReminderDay(), req.penaltyNoticeDay()));
        }
        if (req.startAfterDays() != null) {
            cfg.setStartAfterDays(Math.max(0, req.startAfterDays()));
        }
        if (StringUtils.hasText(req.calcBasis())) {
            String basis = req.calcBasis().trim().toUpperCase(Locale.ROOT);
            cfg.setCalcBasis(EngLateFeeConfig.BASIS_TOTAL_DUE.equals(basis)
                    ? EngLateFeeConfig.BASIS_TOTAL_DUE : EngLateFeeConfig.BASIS_ARREARS);
        }
        if (req.remark() != null) {
            cfg.setRemark(req.remark().trim());
        }
        configMapper.updateById(cfg);
        return cfg;
    }

    public Map<String, Object> listLateFees(
            String feeCategory,
            String stageFilter,
            String receiptFilter,
            String periodFilter,
            String keyword,
            boolean includeNotOverdue,
            LocalDate asOfDate
    ) {
        EngLateFeeConfig cfg = getConfig();
        LocalDate today = asOfDate != null ? asOfDate : LocalDate.now();

        List<RawNotice> notices = deduplicatePriorArrears(loadAllActiveNotices());
        Map<String, EngLateFeeRecord> recMap = loadRecordMap();
        Map<String, List<SysFile>> receiptMap = loadReceiptMap(notices);

        List<Map<String, Object>> allRows = new ArrayList<>();
        Set<String> availablePeriods = new TreeSet<>(Comparator.reverseOrder());

        for (RawNotice n : notices) {
            if (n.dueSafe().compareTo(EPS) <= 0) continue;
            if (StringUtils.hasText(n.period())) availablePeriods.add(n.period());

            String key = recordKey(n.mode(), n.id());
            EngLateFeeRecord rec = recMap.get(key);
            List<SysFile> receipts = receiptMap.getOrDefault(key, List.of());

            LocalDate effectiveDueDate = (rec != null && rec.getDueDateOverride() != null)
                    ? rec.getDueDateOverride() : n.dueDate();
            String dueSource = (rec != null && rec.getDueDateOverride() != null) ? "单笔定制" : n.dueDateSource();

            BigDecimal effectiveRate = (rec != null && rec.getDailyRateOverride() != null)
                    ? rec.getDailyRateOverride() : cfg.getDailyRate();

            boolean waived = rec != null && Integer.valueOf(1).equals(rec.getWaived());
            boolean settled = n.arrears().compareTo(EPS) <= 0;

            LocalDateTime latestReceiptTime = receipts.stream()
                    .map(SysFile::getCreateTime)
                    .filter(Objects::nonNull)
                    .max(LocalDateTime::compareTo)
                    .orElse(null);

            // 未结清款项按今日动态计息；已结清款项若有回执则截止至最新回执上传日，便于溯源是否曾逾期缴费
            LocalDate accrualEnd = settled
                    ? (latestReceiptTime != null ? latestReceiptTime.toLocalDate() : effectiveDueDate)
                    : today;

            LateFeeCalcResult calc = calculateLateFee(
                    n.dueSafe(), n.arrears(), effectiveDueDate, accrualEnd, effectiveRate,
                    cfg.getReminderDay(), cfg.getPenaltyNoticeDay(), cfg.getStartAfterDays(),
                    cfg.getCalcBasis(), waived, settled
            );

            boolean isOverdueOrTracked = calc.overdueDays() > 0 || waived
                    || (rec != null && (Integer.valueOf(1).equals(rec.getReminderSent()) || Integer.valueOf(1).equals(rec.getPenaltyNoticeSent())));

            // 默认只展示已超期款项（或有手动消除/发函记录的款项）；切到「已上传回执」或勾选「显示全部」时一并展示
            boolean keepForBase = isOverdueOrTracked
                    || includeNotOverdue
                    || ("HAS_RECEIPT".equalsIgnoreCase(receiptFilter) && !receipts.isEmpty());
            if (!keepForBase) continue;

            List<Map<String, Object>> receiptViews = new ArrayList<>();
            for (SysFile sf : receipts) {
                Map<String, Object> rv = new LinkedHashMap<>();
                rv.put("id", sf.getId());
                rv.put("originalName", safe(sf.getOriginalName()));
                rv.put("url", safe(sf.getUrl()));
                rv.put("ext", safe(sf.getExt()));
                rv.put("contentType", safe(sf.getContentType()));
                rv.put("fileSize", sf.getFileSize());
                rv.put("createTime", sf.getCreateTime() != null ? sf.getCreateTime().format(DT_FMT) : "");
                receiptViews.add(rv);
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("mode", n.mode());
            row.put("noticeId", n.id());
            row.put("periodId", n.periodId());
            row.put("feeCategory", n.feeCategory());
            row.put("categoryLabel", n.categoryLabel());
            row.put("period", n.period());
            row.put("noticeNo", safe(n.noticeNo()));
            row.put("tenantName", n.tenantName());
            row.put("unitName", safe(n.unitName()));
            row.put("totalDue", n.dueSafe());
            row.put("receivedAmount", n.effectiveReceived());
            row.put("arrearsAmount", n.arrears());
            row.put("paymentStatus", n.paymentStatus() == null ? 0 : n.paymentStatus());
            row.put("settled", settled);

            row.put("dueDate", effectiveDueDate != null ? effectiveDueDate.toString() : "");
            row.put("dueDateSource", dueSource);
            row.put("dueDateOverride", rec != null && rec.getDueDateOverride() != null ? rec.getDueDateOverride().toString() : null);
            row.put("overdueDays", calc.overdueDays());
            row.put("chargeableDays", calc.chargeableDays());
            row.put("dailyRate", calc.dailyRate());
            row.put("dailyRateOverride", rec != null ? rec.getDailyRateOverride() : null);
            row.put("dailyIncrement", calc.dailyIncrement());
            row.put("calculatedLateFee", calc.calculatedLateFee());
            row.put("effectiveLateFee", calc.effectiveLateFee());
            row.put("stage", calc.stage());
            row.put("stageLabel", calc.stageLabel());

            row.put("waived", waived);
            row.put("waivedAmount", rec != null ? rec.getWaivedAmount() : null);
            row.put("waivedBy", rec != null ? safe(rec.getWaivedBy()) : "");
            row.put("waivedTime", rec != null && rec.getWaivedTime() != null ? rec.getWaivedTime().format(DT_FMT) : "");
            row.put("waivedReason", rec != null ? safe(rec.getWaivedReason()) : "");

            row.put("reminderSent", rec != null && Integer.valueOf(1).equals(rec.getReminderSent()));
            row.put("reminderSentTime", rec != null && rec.getReminderSentTime() != null ? rec.getReminderSentTime().format(DT_FMT) : "");
            row.put("reminderDocId", rec != null ? rec.getReminderDocId() : null);
            row.put("penaltyNoticeSent", rec != null && Integer.valueOf(1).equals(rec.getPenaltyNoticeSent()));
            row.put("penaltyNoticeSentTime", rec != null && rec.getPenaltyNoticeSentTime() != null ? rec.getPenaltyNoticeSentTime().format(DT_FMT) : "");
            row.put("penaltyNoticeDocId", rec != null ? rec.getPenaltyNoticeDocId() : null);

            row.put("hasReceipt", !receiptViews.isEmpty());
            row.put("receiptCount", receiptViews.size());
            row.put("latestReceiptTime", latestReceiptTime != null ? latestReceiptTime.format(DT_FMT) : "");
            row.put("receipts", receiptViews);

            allRows.add(row);
        }

        // 先按所有已超期记录汇总顶部全局 KPI（不受单选 stage 影响，便于点击卡片切换过滤）
        BigDecimal totalActiveLateFee = BigDecimal.ZERO;
        BigDecimal totalDailyIncrement = BigDecimal.ZERO;
        BigDecimal totalOverdueArrears = BigDecimal.ZERO;
        BigDecimal totalWaivedAmount = BigDecimal.ZERO;
        int activeOverdueCount = 0;
        int reminderStageCount = 0;
        int penaltyStageCount = 0;
        int waivedCount = 0;
        int withReceiptCount = 0;
        Set<String> overdueTenants = new HashSet<>();

        for (Map<String, Object> r : allRows) {
            String st = (String) r.get("stage");
            boolean isWaived = Boolean.TRUE.equals(r.get("waived"));
            boolean isSettled = Boolean.TRUE.equals(r.get("settled"));
            boolean hasReceipt = Boolean.TRUE.equals(r.get("hasReceipt"));
            long days = ((Number) r.get("overdueDays")).longValue();

            if (hasReceipt) withReceiptCount++;
            if (isWaived) {
                waivedCount++;
                BigDecimal wAmt = (BigDecimal) r.get("waivedAmount");
                if (wAmt == null) wAmt = (BigDecimal) r.get("calculatedLateFee");
                totalWaivedAmount = totalWaivedAmount.add(wAmt == null ? BigDecimal.ZERO : wAmt);
            } else if (!isSettled && days > 0) {
                activeOverdueCount++;
                overdueTenants.add(String.valueOf(r.get("tenantName")));
                totalActiveLateFee = totalActiveLateFee.add((BigDecimal) r.get("effectiveLateFee"));
                totalDailyIncrement = totalDailyIncrement.add((BigDecimal) r.get("dailyIncrement"));
                totalOverdueArrears = totalOverdueArrears.add((BigDecimal) r.get("arrearsAmount"));
                if (STAGE_PENALTY.equals(st)) penaltyStageCount++;
                else if (STAGE_REMINDER.equals(st)) reminderStageCount++;
            }
        }

        // 按前端筛选条件过滤表格展示行
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase(Locale.ROOT) : "";
        List<Map<String, Object>> filtered = allRows.stream().filter(r -> {
            if (StringUtils.hasText(feeCategory) && !"ALL".equalsIgnoreCase(feeCategory)) {
                if (!feeCategory.equalsIgnoreCase(String.valueOf(r.get("feeCategory")))) return false;
            }
            if (StringUtils.hasText(periodFilter) && !"ALL".equalsIgnoreCase(periodFilter)) {
                if (!periodFilter.equals(String.valueOf(r.get("period")))) return false;
            }
            if (StringUtils.hasText(stageFilter) && !"ALL".equalsIgnoreCase(stageFilter)) {
                String st = String.valueOf(r.get("stage"));
                if ("ACTIVE".equalsIgnoreCase(stageFilter)) {
                    if (!STAGE_REMINDER.equals(st) && !STAGE_PENALTY.equals(st)) return false;
                } else if (!stageFilter.equalsIgnoreCase(st)) {
                    return false;
                }
            }
            if (StringUtils.hasText(receiptFilter) && !"ALL".equalsIgnoreCase(receiptFilter)) {
                boolean hasReceipt = Boolean.TRUE.equals(r.get("hasReceipt"));
                if ("HAS_RECEIPT".equalsIgnoreCase(receiptFilter) && !hasReceipt) return false;
                if ("NO_RECEIPT".equalsIgnoreCase(receiptFilter) && hasReceipt) return false;
            }
            if (!kw.isEmpty()) {
                String hay = (safe((String) r.get("tenantName")) + " " + safe((String) r.get("unitName")) + " "
                        + safe((String) r.get("noticeNo")) + " " + safe((String) r.get("period"))).toLowerCase(Locale.ROOT);
                if (!hay.contains(kw)) return false;
            }
            return true;
        }).sorted(Comparator
                .comparingInt((Map<String, Object> r) -> stagePriority(String.valueOf(r.get("stage"))))
                .thenComparing(Comparator.comparingLong((Map<String, Object> r) -> ((Number) r.get("overdueDays")).longValue()).reversed())
                .thenComparing(Comparator.comparing((Map<String, Object> r) -> (BigDecimal) r.get("effectiveLateFee")).reversed())
        ).toList();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalActiveLateFee", scale2(totalActiveLateFee));
        summary.put("totalDailyIncrement", scale2(totalDailyIncrement));
        summary.put("totalOverdueArrears", scale2(totalOverdueArrears));
        summary.put("totalWaivedAmount", scale2(totalWaivedAmount));
        summary.put("activeOverdueCount", activeOverdueCount);
        summary.put("overdueTenantCount", overdueTenants.size());
        summary.put("reminderStageCount", reminderStageCount);
        summary.put("penaltyStageCount", penaltyStageCount);
        summary.put("waivedCount", waivedCount);
        summary.put("withReceiptCount", withReceiptCount);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("today", today.toString());
        result.put("config", cfg);
        result.put("summary", summary);
        result.put("periods", new ArrayList<>(availablePeriods));
        result.put("records", filtered);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public int waive(WaiveReq req) {
        if (req == null) throw new BizException("参数不能为空");
        List<NoticeKey> targets = new ArrayList<>();
        if (req.items() != null && !req.items().isEmpty()) {
            targets.addAll(req.items());
        } else if (StringUtils.hasText(req.mode()) && req.noticeId() != null) {
            targets.add(new NoticeKey(req.mode(), req.noticeId()));
        }
        if (targets.isEmpty()) throw new BizException("请选择需要消除滞纳金的记录");

        EngLateFeeConfig cfg = getConfig();
        LocalDate today = LocalDate.now();
        String operator = currentOperator();
        String reason = StringUtils.hasText(req.reason()) ? req.reason().trim() : "物业手动消除滞纳金（仅作警示）";

        int count = 0;
        for (NoticeKey k : targets) {
            String normMode = normalizeMode(k.mode());
            RawNotice notice = loadSingleNotice(normMode, k.noticeId());
            EngLateFeeRecord rec = findOrCreateRecord(normMode, notice);
            LocalDate dueDate = rec.getDueDateOverride() != null ? rec.getDueDateOverride() : notice.dueDate();
            BigDecimal rate = rec.getDailyRateOverride() != null ? rec.getDailyRateOverride() : cfg.getDailyRate();
            LateFeeCalcResult calc = calculateLateFee(
                    notice.dueSafe(), notice.arrears(), dueDate, today, rate,
                    cfg.getReminderDay(), cfg.getPenaltyNoticeDay(), cfg.getStartAfterDays(),
                    cfg.getCalcBasis(), false, false
            );
            rec.setWaived(1);
            rec.setWaivedAmount(calc.calculatedLateFee());
            rec.setWaivedBy(operator);
            rec.setWaivedTime(LocalDateTime.now());
            rec.setWaivedReason(reason);
            saveRecord(rec);
            count++;
        }
        return count;
    }

    @Transactional(rollbackFor = Exception.class)
    public void restore(String mode, Long noticeId) {
        String normMode = normalizeMode(mode);
        EngLateFeeRecord rec = recordMapper.selectOne(new LambdaQueryWrapper<EngLateFeeRecord>()
                .eq(EngLateFeeRecord::getNoticeMode, normMode)
                .eq(EngLateFeeRecord::getNoticeId, noticeId)
                .last("LIMIT 1"));
        if (rec == null) return;
        rec.setWaived(0);
        rec.setWaivedAmount(null);
        rec.setWaivedBy(null);
        rec.setWaivedTime(null);
        rec.setWaivedReason(null);
        recordMapper.updateById(rec);
    }

    @Transactional(rollbackFor = Exception.class)
    public EngLateFeeRecord updateOverride(OverrideReq req) {
        if (req == null || !StringUtils.hasText(req.mode()) || req.noticeId() == null) {
            throw new BizException("缺少账单标识");
        }
        String normMode = normalizeMode(req.mode());
        RawNotice notice = loadSingleNotice(normMode, req.noticeId());
        EngLateFeeRecord rec = findOrCreateRecord(normMode, notice);
        rec.setDueDateOverride(req.dueDateOverride());
        rec.setDailyRateOverride(req.dailyRateOverride() != null
                ? req.dailyRateOverride().setScale(6, RoundingMode.HALF_UP) : null);
        if (req.remark() != null) rec.setRemark(req.remark().trim());
        saveRecord(rec);
        return rec;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> recordLetter(LetterReq req) {
        if (req == null || !StringUtils.hasText(req.mode()) || req.noticeId() == null) {
            throw new BizException("缺少账单标识");
        }
        String normMode = normalizeMode(req.mode());
        String letterType = "PENALTY_NOTICE".equalsIgnoreCase(req.letterType()) ? "PENALTY_NOTICE" : "REMINDER";
        RawNotice notice = loadSingleNotice(normMode, req.noticeId());
        EngLateFeeRecord rec = findOrCreateRecord(normMode, notice);

        Long createdDocId = null;
        String createdDocNo = null;
        if (req.createOaDoc()) {
            OaDocumentConfig docCfg = loadOrDefaultOaDocConfig();
            LocalDate today = LocalDate.now();
            String prefix = StringUtils.hasText(docCfg.getPrefixTenantOut()) ? docCfg.getPrefixTenantOut().trim() : "DP租发";
            createdDocNo = generateNextTenantOutDocNo(prefix, today.getYear());

            Document doc = new Document();
            doc.setDocNo(createdDocNo);
            doc.setCategory(Document.CAT_TENANT_OUT);
            doc.setSourceMode(Document.MODE_ONLINE);
            doc.setDocType("发文");
            doc.setFromUnit(StringUtils.hasText(docCfg.getSignOrg()) ? docCfg.getSignOrg().trim() : DEFAULT_RED_HEADER);
            String periodCn = formatPeriodCn(notice.period());
            doc.setTitle(StringUtils.hasText(req.title()) ? req.title().trim()
                    : ("PENALTY_NOTICE".equals(letterType)
                    ? "关于" + periodCn + notice.categoryLabel() + "逾期计收滞纳金的通知函"
                    : "关于限期缴清" + periodCn + notice.categoryLabel() + "的催款函"));
            doc.setRecipient(notice.tenantName());
            doc.setContent(StringUtils.hasText(req.content()) ? req.content() : "");
            doc.setRedHeaderOrg(StringUtils.hasText(docCfg.getRedHeaderOrg()) ? docCfg.getRedHeaderOrg().trim() : DEFAULT_RED_HEADER);
            doc.setDocDate(today);
            doc.setStatus(1); // 草稿态，进入公文管理可直接套红盖章签发
            documentMapper.insert(doc);
            createdDocId = doc.getId();
        }

        if ("PENALTY_NOTICE".equals(letterType)) {
            rec.setPenaltyNoticeSent(1);
            rec.setPenaltyNoticeSentTime(LocalDateTime.now());
            if (createdDocId != null) rec.setPenaltyNoticeDocId(createdDocId);
        } else {
            rec.setReminderSent(1);
            rec.setReminderSentTime(LocalDateTime.now());
            if (createdDocId != null) rec.setReminderDocId(createdDocId);
        }
        saveRecord(rec);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("letterType", letterType);
        resp.put("docId", createdDocId);
        resp.put("docNo", createdDocNo);
        resp.put("sentTime", LocalDateTime.now().format(DT_FMT));
        return resp;
    }

    private OaDocumentConfig loadOrDefaultOaDocConfig() {
        List<OaDocumentConfig> rows = oaDocumentConfigMapper.selectList(
                new LambdaQueryWrapper<OaDocumentConfig>().orderByAsc(OaDocumentConfig::getId));
        if (rows != null && !rows.isEmpty()) return rows.get(0);
        OaDocumentConfig def = new OaDocumentConfig();
        def.setRedHeaderOrg(DEFAULT_RED_HEADER);
        def.setSignOrg(DEFAULT_RED_HEADER);
        def.setPrefixTenantOut("DP租发");
        return def;
    }

    private String generateNextTenantOutDocNo(String prefix, int year) {
        String marker = prefix + "〔" + year + "〕";
        List<Document> existing = documentMapper.selectList(new LambdaQueryWrapper<Document>()
                .likeRight(Document::getDocNo, marker));
        int maxSeq = 0;
        if (existing != null) {
            for (Document d : existing) {
                if (!StringUtils.hasText(d.getDocNo())) continue;
                Matcher m = DOC_NO_SEQ_PATTERN.matcher(d.getDocNo().trim());
                if (m.find() && String.valueOf(year).equals(m.group(1))) {
                    try {
                        int seq = Integer.parseInt(m.group(2));
                        if (seq > maxSeq) maxSeq = seq;
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return marker + String.format("%03d", maxSeq + 1) + "号";
    }

    // =========================================================================
    // 内部数据加载与截止日解析
    // =========================================================================

    private Map<String, EngLateFeeRecord> loadRecordMap() {
        Map<String, EngLateFeeRecord> map = new HashMap<>();
        for (EngLateFeeRecord r : recordMapper.selectList(new LambdaQueryWrapper<>())) {
            if (r.getNoticeMode() != null && r.getNoticeId() != null) {
                map.put(recordKey(r.getNoticeMode(), r.getNoticeId()), r);
            }
        }
        return map;
    }

    private Map<String, List<SysFile>> loadReceiptMap(List<RawNotice> notices) {
        Map<String, List<SysFile>> out = new HashMap<>();
        List<Long> leaseIds = notices.stream()
                .filter(n -> MODE_LEASE.equals(n.mode())).map(RawNotice::id).filter(Objects::nonNull).toList();
        List<Long> utilIds = notices.stream()
                .filter(n -> MODE_UTILITY.equals(n.mode())).map(RawNotice::id).filter(Objects::nonNull).toList();

        if (!leaseIds.isEmpty()) {
            List<SysFile> files = sysFileMapper.selectList(new LambdaQueryWrapper<SysFile>()
                    .eq(SysFile::getBizType, LeaseFeePaymentService.BIZ_TYPE)
                    .in(SysFile::getBizId, leaseIds)
                    .orderByDesc(SysFile::getId));
            for (SysFile sf : files) {
                out.computeIfAbsent(recordKey(MODE_LEASE, sf.getBizId()), k -> new ArrayList<>()).add(sf);
            }
        }
        if (!utilIds.isEmpty()) {
            List<SysFile> files = sysFileMapper.selectList(new LambdaQueryWrapper<SysFile>()
                    .eq(SysFile::getBizType, FeeNoticePaymentService.BIZ_TYPE)
                    .in(SysFile::getBizId, utilIds)
                    .orderByDesc(SysFile::getId));
            for (SysFile sf : files) {
                out.computeIfAbsent(recordKey(MODE_UTILITY, sf.getBizId()), k -> new ArrayList<>()).add(sf);
            }
        }
        return out;
    }

    private List<RawNotice> loadAllActiveNotices() {
        List<RawNotice> out = new ArrayList<>();
        Map<String, NoticeHeaderProfile> leaseProfiles = loadHeaderProfileMap(NoticeHeaderProfileService.SCOPE_LEASE);
        Map<String, NoticeHeaderProfile> utilityProfiles = loadHeaderProfileMap(NoticeHeaderProfileService.SCOPE_UTILITY);
        Map<String, List<LeaseContract>> contractsByTenant = loadActiveLeaseContractsByTenant();

        Map<Long, FeePeriod> utilPeriods = feePeriodMapper.selectList(new LambdaQueryWrapper<>())
                .stream().filter(p -> p.getId() != null)
                .collect(Collectors.toMap(FeePeriod::getId, p -> p, (a, b) -> a));
        if (!utilPeriods.isEmpty()) {
            List<FeeNotice> feeNotices = feeNoticeMapper.selectList(
                    new LambdaQueryWrapper<FeeNotice>().in(FeeNotice::getFeePeriodId, utilPeriods.keySet()));
            for (FeeNotice n : feeNotices) {
                FeePeriod p = utilPeriods.get(n.getFeePeriodId());
                DueDateInfo due = resolveDueDate(n.getPeriod(), n.getHeaderOverrideJson(),
                        utilityProfiles.get(safe(n.getTenantName())), null, p != null ? p.getDueDate() : null, false);
                out.add(new RawNotice(MODE_UTILITY, CAT_UTILITY, "水电及垃圾费",
                        n.getId(), n.getFeePeriodId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                        safe(n.getTenantName()), safe(n.getUnitName()),
                        n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(),
                        n.getPaymentStatus(), n.getInvoiceStatus(), due.date(), due.source()));
            }
        }

        Map<Long, LeaseFeePeriod> leasePeriods = leasePeriodMapper.selectList(new LambdaQueryWrapper<>())
                .stream().filter(p -> p.getId() != null)
                .collect(Collectors.toMap(LeaseFeePeriod::getId, p -> p, (a, b) -> a));
        if (!leasePeriods.isEmpty()) {
            List<LeaseFeeNotice> leaseNotices = leaseNoticeMapper.selectList(
                    new LambdaQueryWrapper<LeaseFeeNotice>().in(LeaseFeeNotice::getLeasePeriodId, leasePeriods.keySet()));
            for (LeaseFeeNotice n : leaseNotices) {
                LeaseFeePeriod p = leasePeriods.get(n.getLeasePeriodId());
                String cat = CAT_RENT.equalsIgnoreCase(n.getFeeCategory()) ? CAT_RENT : CAT_PROPERTY;
                LocalDate contractDue = resolveContractDueDateForNotice(n.getPeriod(), n.getTenantName(), n.getUnitName(), contractsByTenant);
                DueDateInfo due = resolveDueDate(n.getPeriod(), n.getHeaderOverrideJson(),
                        leaseProfiles.get(safe(n.getTenantName())), contractDue, p != null ? p.getDueDate() : null, true);
                out.add(new RawNotice(MODE_LEASE, cat, CAT_RENT.equals(cat) ? "租金" : "物业管理费",
                        n.getId(), n.getLeasePeriodId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                        safe(n.getTenantName()), safe(n.getUnitName()),
                        n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(),
                        n.getPaymentStatus(), n.getInvoiceStatus(), due.date(), due.source()));
            }
        }
        return out;
    }

    private RawNotice loadSingleNotice(String normMode, Long noticeId) {
        if (MODE_LEASE.equals(normMode)) {
            LeaseFeeNotice n = leaseNoticeMapper.selectById(noticeId);
            if (n == null) throw new BizException(404, "租金/物业费通知单不存在");
            LeaseFeePeriod p = n.getLeasePeriodId() != null ? leasePeriodMapper.selectById(n.getLeasePeriodId()) : null;
            NoticeHeaderProfile hp = loadHeaderProfileMap(NoticeHeaderProfileService.SCOPE_LEASE).get(safe(n.getTenantName()));
            String cat = CAT_RENT.equalsIgnoreCase(n.getFeeCategory()) ? CAT_RENT : CAT_PROPERTY;
            LocalDate contractDue = resolveContractDueDateForNotice(n.getPeriod(), n.getTenantName(), n.getUnitName(), loadActiveLeaseContractsByTenant());
            DueDateInfo due = resolveDueDate(n.getPeriod(), n.getHeaderOverrideJson(), hp, contractDue, p != null ? p.getDueDate() : null, true);
            return new RawNotice(MODE_LEASE, cat, CAT_RENT.equals(cat) ? "租金" : "物业管理费",
                    n.getId(), n.getLeasePeriodId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                    safe(n.getTenantName()), safe(n.getUnitName()),
                    n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(),
                    n.getPaymentStatus(), n.getInvoiceStatus(), due.date(), due.source());
        }
        FeeNotice n = feeNoticeMapper.selectById(noticeId);
        if (n == null) throw new BizException(404, "水电及垃圾费通知单不存在");
        FeePeriod p = n.getFeePeriodId() != null ? feePeriodMapper.selectById(n.getFeePeriodId()) : null;
        NoticeHeaderProfile hp = loadHeaderProfileMap(NoticeHeaderProfileService.SCOPE_UTILITY).get(safe(n.getTenantName()));
        DueDateInfo due = resolveDueDate(n.getPeriod(), n.getHeaderOverrideJson(), hp, null, p != null ? p.getDueDate() : null, false);
        return new RawNotice(MODE_UTILITY, CAT_UTILITY, "水电及垃圾费",
                n.getId(), n.getFeePeriodId(), safe(n.getPeriod()), safe(n.getNoticeNo()),
                safe(n.getTenantName()), safe(n.getUnitName()),
                n.getTotalDue(), n.getPriorArrears(), n.getReceivedAmount(),
                n.getPaymentStatus(), n.getInvoiceStatus(), due.date(), due.source());
    }

    private Map<String, List<LeaseContract>> loadActiveLeaseContractsByTenant() {
        Map<String, List<LeaseContract>> map = new LinkedHashMap<>();
        List<LeaseContract> contracts = leaseContractMapper.selectList(
                new LambdaQueryWrapper<LeaseContract>()
                        .eq(LeaseContract::getStatus, 1)
                        .orderByAsc(LeaseContract::getSeqNo)
                        .orderByAsc(LeaseContract::getId));
        if (contracts != null) {
            for (LeaseContract c : contracts) {
                if (StringUtils.hasText(c.getTenantName())) {
                    map.computeIfAbsent(c.getTenantName().trim(), k -> new ArrayList<>()).add(c);
                }
            }
        }
        return map;
    }

    private LocalDate resolveContractDueDateForNotice(String period, String tenantName, String unitName,
                                                      Map<String, List<LeaseContract>> contractsByTenant) {
        YearMonth ym = parseYearMonth(period);
        if (ym == null || !StringUtils.hasText(tenantName) || contractsByTenant == null) return null;
        List<LeaseContract> list = contractsByTenant.get(tenantName.trim());
        String timing = LeaseFeeCalculator.pickTenantCollectionTiming(list, unitName);
        return LeaseFeeCalculator.resolveContractDueDate(ym, timing);
    }

    private Map<String, NoticeHeaderProfile> loadHeaderProfileMap(String scopeType) {
        Map<String, NoticeHeaderProfile> map = new HashMap<>();
        for (NoticeHeaderProfile p : headerProfileMapper.selectList(
                new LambdaQueryWrapper<NoticeHeaderProfile>().eq(NoticeHeaderProfile::getScopeType, scopeType))) {
            if (StringUtils.hasText(p.getTenantName())) {
                map.put(p.getTenantName().trim(), p);
            }
        }
        return map;
    }

    record DueDateInfo(LocalDate date, String source) {}

    DueDateInfo resolveDueDate(String period, String headerOverrideJson, NoticeHeaderProfile profile,
                               LocalDate contractDueDate, LocalDate periodDueDate, boolean isLease) {
        // 1. 通知单级自定义抬头 dueDate（若仅沿用了账期通用默认月末且合同另约了收款时点，则交由租户抬头/合同约定优先）
        LocalDate overrideDate = extractDueDateFromJson(headerOverrideJson);
        if (overrideDate != null && (contractDueDate == null || !overrideDate.equals(periodDueDate))) {
            return new DueDateInfo(overrideDate, "通知单抬头");
        }
        // 2. 租户定制抬头配置（优先按相对月份偏移 + 日推算）
        YearMonth ym = parseYearMonth(period);
        if (profile != null) {
            if (ym != null && profile.getDueDay() != null) {
                int offset = profile.getDueMonthOffset() != null ? profile.getDueMonthOffset() : 0;
                YearMonth targetYm = ym.plusMonths(offset);
                int day = Math.min(Math.max(1, profile.getDueDay()), targetYm.lengthOfMonth());
                return new DueDateInfo(targetYm.atDay(day), "租户抬头配置");
            }
            if (profile.getDueDate() != null) {
                return new DueDateInfo(profile.getDueDate(), "租户抬头配置");
            }
        }
        // 3. 合同基础台账「约定收款时点」（如「当月30日前收取下个月租金」「当月13号前缴纳当月租金」）
        if (isLease && contractDueDate != null) {
            return new DueDateInfo(contractDueDate, "合同约定");
        }
        // 4. 账期级截止日
        if (periodDueDate != null) {
            return new DueDateInfo(periodDueDate, "账期设置");
        }
        // 5. 默认兜底
        if (ym != null) {
            return new DueDateInfo(isLease ? ym.atEndOfMonth() : ym.atEndOfMonth().plusDays(7), "默认账期规则");
        }
        return new DueDateInfo(LocalDate.now(), "默认");
    }

    private static String formatPeriodCn(String period) {
        YearMonth ym = parseYearMonth(period);
        if (ym == null) return safe(period);
        return ym.getYear() + "年" + String.format("%02d", ym.getMonthValue()) + "月";
    }

    private LocalDate extractDueDateFromJson(String json) {
        if (!StringUtils.hasText(json)) return null;
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<>() {});
            Object val = map.get("dueDate");
            if (val != null && StringUtils.hasText(String.valueOf(val))) {
                return LocalDate.parse(String.valueOf(val).trim().substring(0, 10));
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private List<RawNotice> deduplicatePriorArrears(List<RawNotice> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        Map<String, List<RawNotice>> byKey = new LinkedHashMap<>();
        for (RawNotice n : raw) {
            byKey.computeIfAbsent(n.mode() + "|" + n.feeCategory() + "|" + safe(n.tenantName()), k -> new ArrayList<>())
                    .add(n);
        }
        List<RawNotice> result = new ArrayList<>(raw.size());
        for (List<RawNotice> group : byKey.values()) {
            group.sort(Comparator.comparing(RawNotice::period).thenComparing(RawNotice::id));
            BigDecimal priorUnpaid = BigDecimal.ZERO;
            String curPeriod = null;
            BigDecimal curAdded = BigDecimal.ZERO;
            for (RawNotice n : group) {
                if (!Objects.equals(curPeriod, n.period())) {
                    priorUnpaid = priorUnpaid.add(curAdded);
                    curPeriod = n.period();
                    curAdded = BigDecimal.ZERO;
                }
                RawNotice eff = n;
                BigDecimal pa = n.priorArrearsSafe();
                if (pa.compareTo(EPS) > 0 && priorUnpaid.compareTo(EPS) > 0) {
                    BigDecimal overlap = pa.min(priorUnpaid).min(n.dueSafe());
                    if (overlap.compareTo(EPS) > 0) {
                        eff = n.withAdjustedTotalDue(n.dueSafe().subtract(overlap));
                    }
                }
                curAdded = curAdded.add(eff.arrears());
                result.add(eff);
            }
        }
        return result;
    }

    private EngLateFeeRecord findOrCreateRecord(String normMode, RawNotice notice) {
        EngLateFeeRecord rec = recordMapper.selectOne(new LambdaQueryWrapper<EngLateFeeRecord>()
                .eq(EngLateFeeRecord::getNoticeMode, normMode)
                .eq(EngLateFeeRecord::getNoticeId, notice.id())
                .last("LIMIT 1"));
        if (rec == null) {
            rec = new EngLateFeeRecord();
            rec.setNoticeMode(normMode);
            rec.setNoticeId(notice.id());
            rec.setWaived(0);
            rec.setReminderSent(0);
            rec.setPenaltyNoticeSent(0);
        }
        rec.setFeeCategory(notice.feeCategory());
        rec.setPeriod(notice.period());
        rec.setTenantName(notice.tenantName());
        return rec;
    }

    private void saveRecord(EngLateFeeRecord rec) {
        if (rec.getId() == null) {
            recordMapper.insert(rec);
        } else {
            recordMapper.updateById(rec);
        }
    }

    private static int stagePriority(String stage) {
        return switch (stage) {
            case STAGE_PENALTY -> 1;
            case STAGE_REMINDER -> 2;
            case STAGE_WAIVED -> 3;
            case STAGE_SETTLED -> 4;
            default -> 5;
        };
    }

    private static String normalizeMode(String mode) {
        return MODE_LEASE.equalsIgnoreCase(safe(mode)) ? MODE_LEASE : MODE_UTILITY;
    }

    private static String recordKey(String mode, Long id) {
        return normalizeMode(mode) + ":" + id;
    }

    private static YearMonth parseYearMonth(String ym) {
        if (!StringUtils.hasText(ym)) return null;
        try {
            return YearMonth.parse(ym.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String currentOperator() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && StringUtils.hasText(auth.getName())) return auth.getName();
        } catch (Exception ignored) {
        }
        return "管理员";
    }

    private static BigDecimal scale2(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
