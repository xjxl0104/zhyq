package com.zhyq.park.marketing.action;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.MktV3CalendarAndTaxOrchestrator;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * V3.1 零底薪 S1~S6 过程动作计件核心引擎（第十二~十三章）。
 *
 * <p>核心规则：
 * <ul>
 *   <li>小单先行、不限户数、无陪访费：S1=3 / S2=7 / S3=12 / S4=8 / S5=70 元；</li>
 *   <li>S6 首月 30 天真实日均单量定级补差：小(200~999)=500元、中(1000~2999)=800元+S1~S5补差、大(>=3000)=1000元+S1~S5补差；</li>
 *   <li>四道防刷闸：90天三要素去重、LBS<=500m+M 48h审核+P0扫码+15%抽查、造假一票否决（M 2倍倒扣）、第3月转化率熔断；</li>
 *   <li>劳动法最低工资托底冲抵计算 + 每月 5 日锁单幂等入队 {@code crm_zhiren_outbox}。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActionPieceworkService {

    public static final BigDecimal DEFAULT_MIN_WAGE_FLOOR = new BigDecimal("2420.00");
    public static final BigDecimal DEFAULT_M_ALLOWANCE_RATE = new BigDecimal("0.1200");

    private final ActionPieceworkMappers.ActionPieceRuleMapper ruleMapper;
    private final ActionPieceworkMappers.ActionRecordMapper recordMapper;
    private final ActionPieceworkMappers.ActionDedup90dMapper dedupMapper;
    private final ActionPieceworkMappers.ActionSpotCheckMapper spotCheckMapper;
    private final ActionPieceworkMappers.ActionMonthlyLedgerMapper ledgerMapper;
    private final MktPromoterMapper promoterMapper;
    private final V3Mappers.PromoterTrackExtMapper trackExtMapper;
    private final V3Mappers.WhInquiryShowingMapper showingMapper;
    private final MktV3CalendarAndTaxOrchestrator calendarOrchestrator;

    public List<ActionPieceworkEntities.ActionPieceRule> listRules() {
        return ruleMapper.selectList(new LambdaQueryWrapper<ActionPieceworkEntities.ActionPieceRule>()
                .orderByAsc(ActionPieceworkEntities.ActionPieceRule::getStageCode));
    }

    @Transactional
    public ActionPieceworkEntities.ActionPieceRule updateRule(String stageCode, BigDecimal smallPrice,
                                                              BigDecimal midPrice, BigDecimal largePrice) {
        String code = stageCode == null ? "" : stageCode.trim().toUpperCase(Locale.ROOT);
        ActionPieceworkEntities.ActionPieceRule rule = ruleMapper.selectOne(
                new LambdaQueryWrapper<ActionPieceworkEntities.ActionPieceRule>()
                        .eq(ActionPieceworkEntities.ActionPieceRule::getStageCode, code).last("limit 1"));
        if (rule == null) throw new BizException(404, "未找到动作阶段规则: " + code);
        if (smallPrice == null || midPrice == null || largePrice == null
                || smallPrice.signum() < 0 || midPrice.compareTo(smallPrice) < 0 || largePrice.compareTo(midPrice) < 0) {
            throw new BizException(400, "单价须满足 0 <= 小单 <= 中单 <= 大单");
        }
        rule.setSmallPrice(smallPrice.setScale(2, RoundingMode.HALF_UP));
        rule.setMidPrice(midPrice.setScale(2, RoundingMode.HALF_UP));
        rule.setLargePrice(largePrice.setScale(2, RoundingMode.HALF_UP));
        rule.setUpdatedAt(LocalDateTime.now());
        ruleMapper.updateById(rule);
        return rule;
    }

    public record SubmitActionCommand(
            Long promoterId,
            Long customerId,
            String customerName,
            String brandShopName,
            String creditCode,
            String contactPhone,
            String stageCode,
            Integer gpsDistanceM,
            String showingCode,
            Map<String, Object> evidence
    ) {}

    /**
     * 直营 D/M 提交 S1~S5 过程动作：校验 90 天三要素去重、LBS<=500m、S5 P0 扫码核销，一律按小单独立单价即做即核。
     */
    @Transactional
    public ActionPieceworkEntities.ActionRecord submitAction(SubmitActionCommand cmd) {
        if (cmd == null || cmd.promoterId() == null || !StringUtils.hasText(cmd.customerName())
                || !StringUtils.hasText(cmd.contactPhone()) || !StringUtils.hasText(cmd.stageCode())) {
            throw new BizException(400, "提交动作必须填写提交人、客户名称、决策人电话与动作阶段(S1~S5)");
        }
        String stage = cmd.stageCode().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("S1", "S2", "S3", "S4", "S5").contains(stage)) {
            throw new BizException(400, "日常过程动作仅支持 S1~S5，S6 由入仓满30天真实发货自动定级触发");
        }
        ActionPieceworkEntities.ActionPieceRule rule = ruleMapper.selectOne(
                new LambdaQueryWrapper<ActionPieceworkEntities.ActionPieceRule>()
                        .eq(ActionPieceworkEntities.ActionPieceRule::getStageCode, stage).last("limit 1"));
        if (rule == null || !Integer.valueOf(1).equals(rule.getEnabled())) {
            throw new BizException(400, "该动作阶段未启用: " + stage);
        }

        // 防刷闸1：90天全平台三要素去重（统一信用代码 + 决策人手机 + 品牌/店铺名）
        LocalDateTime now = LocalDateTime.now();
        assertNotDedupBlocked(stage, cmd.creditCode(), cmd.contactPhone(), cmd.brandShopName(), now);

        // 防刷闸2a：S3 现场拜访强制 LBS <= 500m
        if (Integer.valueOf(1).equals(rule.getRequireLbs500m())) {
            if (cmd.gpsDistanceM() == null || cmd.gpsDistanceM() > 500) {
                throw new BizException(400, "S3有效现场拜访硬拦截：现场GPS定位距客户地址超过 500 米，无法计件");
            }
        }
        // 防刷闸2b：S5 实地看仓强制校验 SHOWING_CODE 与驻仓 P0 核销
        int p0Confirmed = 0;
        if (Integer.valueOf(1).equals(rule.getRequireP0Scan())) {
            if (!StringUtils.hasText(cmd.showingCode())) {
                throw new BizException(400, "S5有效邀约实地看仓硬拦截：必须提供驻仓P0核销的 SHOWING_CODE");
            }
            V3Entities.WhInquiryShowing showing = showingMapper.selectOne(
                    new LambdaQueryWrapper<V3Entities.WhInquiryShowing>()
                            .eq(V3Entities.WhInquiryShowing::getShowingCode, cmd.showingCode().trim()).last("limit 1"));
            if (showing == null || !Integer.valueOf(1).equals(showing.getP0RealConfirmed())) {
                throw new BizException(400, "S5实地看仓核验未通过：该 SHOWING_CODE 尚未由驻仓P0现场扫码确认真实客户");
            }
            p0Confirmed = 1;
        }

        MktPromoter submitter = promoterMapper.selectById(cmd.promoterId());
        Long managerId = submitter == null ? null : submitter.getParentId();
        boolean needsMAudit = Integer.valueOf(1).equals(rule.getRequireMAudit()) && managerId != null;

        ActionPieceworkEntities.ActionRecord rec = new ActionPieceworkEntities.ActionRecord();
        rec.setTenantId(1L);
        rec.setBizMonth(YearMonth.from(now).toString());
        rec.setPromoterId(cmd.promoterId());
        rec.setManagerId(managerId);
        rec.setCustomerId(cmd.customerId());
        rec.setCustomerName(cmd.customerName().trim());
        rec.setBrandShopName(StringUtils.hasText(cmd.brandShopName()) ? cmd.brandShopName().trim() : null);
        rec.setCreditCode(StringUtils.hasText(cmd.creditCode()) ? cmd.creditCode().trim().toUpperCase(Locale.ROOT) : null);
        rec.setContactPhone(cmd.contactPhone().trim());
        rec.setStageCode(stage);
        rec.setEvidenceJson(MktV3PersistenceService.toJson(cmd.evidence() == null ? Map.of() : cmd.evidence()));
        rec.setGpsDistanceM(cmd.gpsDistanceM());
        rec.setShowingCode(StringUtils.hasText(cmd.showingCode()) ? cmd.showingCode().trim() : null);
        rec.setP0Confirmed(p0Confirmed);
        // 小单先行独立单价（不限户数，无陪访费）
        rec.setBasePaidAmount(rule.getSmallPrice());
        rec.setTrueupDiffAmount(BigDecimal.ZERO);
        rec.setAuditStatus(needsMAudit ? "PENDING_M_AUDIT" : "APPROVED");
        rec.setSubmittedAt(now);
        recordMapper.insert(rec);

        registerDedup90d(stage, cmd.creditCode(), cmd.contactPhone(), cmd.brandShopName(), cmd.promoterId(), rec.getId(), now);
        return rec;
    }

    /** 直营经理 M 48h 内审核动作单。 */
    @Transactional
    public ActionPieceworkEntities.ActionRecord auditByManager(Long recordId, Long managerId, boolean approve, String note) {
        ActionPieceworkEntities.ActionRecord rec = recordMapper.selectById(recordId);
        if (rec == null) throw new BizException(404, "动作记录不存在: " + recordId);
        if (!"PENDING_M_AUDIT".equals(rec.getAuditStatus())) {
            throw new BizException(409, "该动作记录当前状态为 " + rec.getAuditStatus() + "，不可重复审核");
        }
        rec.setManagerId(managerId != null ? managerId : rec.getManagerId());
        rec.setAuditStatus(approve ? "APPROVED" : "REJECTED");
        rec.setMAuditNote(note);
        rec.setMAuditedAt(LocalDateTime.now());
        recordMapper.updateById(rec);
        return rec;
    }

    /**
     * S6 首月 30 天真实发货日均单量自动定级补差：
     * - <200单/日：未达小单门槛，不发破冰奖与补差；
     * - 200~999单/日：SMALL（破冰奖 500 元，S1~S5 已按小单发齐，差额 0）；
     * - 1000~2999单/日：MID（破冰奖 800 元 + 自动补差 S1~S5 中单与小单差额）；
     * - >=3000单/日：LARGE（破冰奖 1000 元 + 自动补差 S1~S5 大单与小单差额）。
     */
    @Transactional
    public Map<String, Object> triggerS6FirstMonthTrueUp(Long customerId, Long promoterId, String customerName,
                                                         String contactPhone, int firstMonthAvgDailyOrders) {
        return triggerS6FirstMonthTrueUp(customerId, promoterId, customerName, contactPhone, firstMonthAvgDailyOrders, 1L);
    }

    @Transactional
    public Map<String, Object> triggerS6FirstMonthTrueUp(Long customerId, Long promoterId, String customerName,
                                                        String contactPhone, int firstMonthAvgDailyOrders, long tenantId) {
        if (firstMonthAvgDailyOrders < 200) {
            return Map.of("qualified", false, "reason", "首月日均出库不足200单，未达S6破冰奖门槛", "tier", "BELOW_SMALL");
        }
        Long s6Dup = recordMapper.selectCount(new LambdaQueryWrapper<ActionPieceworkEntities.ActionRecord>()
                .eq(ActionPieceworkEntities.ActionRecord::getTenantId, tenantId)
                .eq(ActionPieceworkEntities.ActionRecord::getCustomerId, customerId)
                .eq(ActionPieceworkEntities.ActionRecord::getStageCode, "S6"));
        if (s6Dup != null && s6Dup > 0) return Map.of("qualified", true, "alreadyRecorded", true);
        String tier = firstMonthAvgDailyOrders >= 3000 ? "LARGE"
                : (firstMonthAvgDailyOrders >= 1000 ? "MID" : "SMALL");
        Map<String, ActionPieceworkEntities.ActionPieceRule> rules = new HashMap<>();
        for (ActionPieceworkEntities.ActionPieceRule r : listRules()) {
            rules.put(r.getStageCode(), r);
        }
        ActionPieceworkEntities.ActionPieceRule s6Rule = rules.get("S6");
        BigDecimal s6Bonus = priceForTier(s6Rule, tier);

        // 1. 回溯该客户名下已审核通过的 S1~S5 动作并计算差额补发
        List<ActionPieceworkEntities.ActionRecord> priors = recordMapper.selectList(
                new LambdaQueryWrapper<ActionPieceworkEntities.ActionRecord>()
                        .eq(ActionPieceworkEntities.ActionRecord::getTenantId, tenantId)
                        .eq(ActionPieceworkEntities.ActionRecord::getCustomerId, customerId)
                        .eq(ActionPieceworkEntities.ActionRecord::getPromoterId, promoterId)
                        .eq(ActionPieceworkEntities.ActionRecord::getAuditStatus, "APPROVED")
                        .in(ActionPieceworkEntities.ActionRecord::getStageCode, "S1", "S2", "S3", "S4", "S5"));
        BigDecimal totalDiff = BigDecimal.ZERO;
        int trueupCount = 0;
        if (priors != null) {
            for (ActionPieceworkEntities.ActionRecord p : priors) {
                if (StringUtils.hasText(p.getTrueupTier())) continue; // 幂等防重复补差
                ActionPieceworkEntities.ActionPieceRule r = rules.get(p.getStageCode());
                BigDecimal targetPrice = priceForTier(r, tier);
                BigDecimal diff = targetPrice.subtract(p.getBasePaidAmount()).max(BigDecimal.ZERO);
                p.setTrueupTier(tier);
                recordMapper.updateById(p);
                totalDiff = totalDiff.add(diff);
                trueupCount++;
            }
        }

        // 破冰奖及差额计入定档月，原动作所属月份与历史已锁账单保持原金额。
        ActionPieceworkEntities.ActionRecord s6 = new ActionPieceworkEntities.ActionRecord();
        s6.setTenantId(tenantId);
        var chinaTime = LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"));
        s6.setBizMonth(YearMonth.from(chinaTime).toString());
        s6.setPromoterId(promoterId);
        s6.setCustomerId(customerId);
        s6.setCustomerName(StringUtils.hasText(customerName) ? customerName : ("客户#" + customerId));
        s6.setContactPhone(StringUtils.hasText(contactPhone) ? contactPhone : "00000000000");
        s6.setStageCode("S6");
        s6.setBasePaidAmount(s6Bonus);
        s6.setTrueupTier(tier);
        s6.setTrueupDiffAmount(totalDiff);
        s6.setAuditStatus("APPROVED");
        s6.setSubmittedAt(chinaTime);
        recordMapper.insert(s6);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("qualified", true);
        out.put("tier", tier);
        out.put("firstMonthAvgDailyOrders", firstMonthAvgDailyOrders);
        out.put("s6IceBreakBonus", s6Bonus);
        out.put("priorActionsTrueupCount", trueupCount);
        out.put("priorActionsTrueupDiffTotal", totalDiff);
        out.put("grandTotalAwarded", s6Bonus.add(totalDiff));
        return out;
    }

    /** 每月 2 日 02:00：自动按 15% 抽取上月已通过动作进入运营电话抽查池。 */
    @Transactional
    public Map<String, Object> generateDay2SpotCheckPool(String bizMonth) {
        List<ActionPieceworkEntities.ActionRecord> approved = recordMapper.selectList(
                new LambdaQueryWrapper<ActionPieceworkEntities.ActionRecord>()
                        .eq(ActionPieceworkEntities.ActionRecord::getBizMonth, bizMonth)
                        .eq(ActionPieceworkEntities.ActionRecord::getAuditStatus, "APPROVED")
                        .in(ActionPieceworkEntities.ActionRecord::getStageCode, "S1", "S2", "S3", "S4", "S5"));
        if (approved == null || approved.isEmpty()) {
            return Map.of("bizMonth", bizMonth, "totalApproved", 0, "sampledCount", 0);
        }
        int target = Math.max(1, (int) Math.ceil(approved.size() * 0.15));
        List<ActionPieceworkEntities.ActionRecord> copy = new ArrayList<>(approved);
        Collections.shuffle(copy);
        int inserted = 0;
        for (int i = 0; i < Math.min(target, copy.size()); i++) {
            ActionPieceworkEntities.ActionRecord r = copy.get(i);
            Long dup = spotCheckMapper.selectCount(new LambdaQueryWrapper<ActionPieceworkEntities.ActionSpotCheck>()
                    .eq(ActionPieceworkEntities.ActionSpotCheck::getActionRecordId, r.getId()));
            if (dup != null && dup > 0) continue;
            ActionPieceworkEntities.ActionSpotCheck sc = new ActionPieceworkEntities.ActionSpotCheck();
            sc.setTenantId(1L);
            sc.setBizMonth(bizMonth);
            sc.setActionRecordId(r.getId());
            sc.setPromoterId(r.getPromoterId());
            sc.setManagerId(r.getManagerId());
            sc.setCheckStatus("PENDING");
            sc.setCreatedAt(LocalDateTime.now());
            spotCheckMapper.insert(sc);
            inserted++;
        }
        return Map.of("bizMonth", bizMonth, "totalApproved", approved.size(), "sampledCount", inserted);
    }

    /** 运营抽查定性：若查实造假，触发一票否决（该动作标记 FRAUD_VETOED，月结时提交人整月动作费归零、审批 M 倒扣 2 倍）。 */
    @Transactional
    public ActionPieceworkEntities.ActionSpotCheck resolveSpotCheck(Long spotCheckId, boolean verifiedReal,
                                                                    String checkerName, String note) {
        ActionPieceworkEntities.ActionSpotCheck sc = spotCheckMapper.selectById(spotCheckId);
        if (sc == null) throw new BizException(404, "抽查工单不存在: " + spotCheckId);
        sc.setCheckStatus(verifiedReal ? "VERIFIED_REAL" : "FRAUD_CONFIRMED");
        sc.setCheckerName(checkerName);
        sc.setCheckNote(note);
        sc.setCheckedAt(LocalDateTime.now());
        spotCheckMapper.updateById(sc);

        if (!verifiedReal) {
            recordMapper.update(null, new LambdaUpdateWrapper<ActionPieceworkEntities.ActionRecord>()
                    .eq(ActionPieceworkEntities.ActionRecord::getId, sc.getActionRecordId())
                    .set(ActionPieceworkEntities.ActionRecord::getAuditStatus, "FRAUD_VETOED"));
        }
        return sc;
    }

    /**
     * 每月 5 日 24:00：汇总锁定全员直营 D/M 上月动作计件台账（含造假一票否决、M 10%~15% 团队督导津贴与 2 倍倒扣、
     * 劳动法最低工资托底冲抵计算），并幂等写入 {@code crm_zhiren_outbox} 待推「知人」发薪。
     */
    @Transactional
    public Map<String, Object> lockDay5MonthlyActionBillsAndEnqueue(String bizMonth, BigDecimal minWageFloor) {
        BigDecimal floor = minWageFloor == null ? DEFAULT_MIN_WAGE_FLOOR : minWageFloor;
        List<V3Entities.PromoterTrackExt> directStaff = trackExtMapper.selectList(
                new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                        .in(V3Entities.PromoterTrackExt::getStaffTrack, "INT_D", "INT_M")
                        .eq(V3Entities.PromoterTrackExt::getEmploymentStatus, "ACTIVE"));
        if (directStaff == null || directStaff.isEmpty()) {
            return Map.of("bizMonth", bizMonth, "staffCount", 0, "enqueuedOutbox", 0);
        }

        List<ActionPieceworkEntities.ActionRecord> monthRecs = recordMapper.selectList(
                new LambdaQueryWrapper<ActionPieceworkEntities.ActionRecord>()
                        .eq(ActionPieceworkEntities.ActionRecord::getBizMonth, bizMonth));
        if (monthRecs == null) monthRecs = List.of();

        // 统计每个人的合格动作费、补差、造假标记，以及每个 M 名下团队合格动作总额与造假 2 倍倒扣
        Map<Long, BigDecimal> selfActionMap = new HashMap<>();
        Map<Long, BigDecimal> trueupMap = new HashMap<>();
        Set<Long> fraudPromoters = new HashSet<>();
        Map<Long, BigDecimal> mgrTeamQualifiedMap = new HashMap<>();
        Map<Long, BigDecimal> mgrFraudPenaltyMap = new HashMap<>();

        for (ActionPieceworkEntities.ActionRecord r : monthRecs) {
            if ("FRAUD_VETOED".equals(r.getAuditStatus())) {
                fraudPromoters.add(r.getPromoterId());
                if (r.getManagerId() != null) {
                    BigDecimal twoX = r.getBasePaidAmount().multiply(new BigDecimal("2"));
                    mgrFraudPenaltyMap.merge(r.getManagerId(), twoX, BigDecimal::add);
                }
            } else if ("APPROVED".equals(r.getAuditStatus())) {
                selfActionMap.merge(r.getPromoterId(), r.getBasePaidAmount(), BigDecimal::add);
                trueupMap.merge(r.getPromoterId(), r.getTrueupDiffAmount() == null ? BigDecimal.ZERO : r.getTrueupDiffAmount(), BigDecimal::add);
                if (r.getManagerId() != null && !Objects.equals(r.getManagerId(), r.getPromoterId())) {
                    mgrTeamQualifiedMap.merge(r.getManagerId(), r.getBasePaidAmount(), BigDecimal::add);
                }
            }
        }

        int enqueued = 0;
        for (V3Entities.PromoterTrackExt staff : directStaff) {
            Long pid = staff.getPromoterId();
            boolean isM = "INT_M".equals(staff.getStaffTrack());
            boolean fraudVetoed = fraudPromoters.contains(pid);

            BigDecimal selfAmt = fraudVetoed ? BigDecimal.ZERO : selfActionMap.getOrDefault(pid, BigDecimal.ZERO);
            BigDecimal trueupAmt = fraudVetoed ? BigDecimal.ZERO : trueupMap.getOrDefault(pid, BigDecimal.ZERO);
            BigDecimal mPenalty = mgrFraudPenaltyMap.getOrDefault(pid, BigDecimal.ZERO);
            BigDecimal mRate = isM ? (mPenalty.signum() > 0 ? new BigDecimal("0.0600") : DEFAULT_M_ALLOWANCE_RATE) : BigDecimal.ZERO;
            BigDecimal mAllowance = isM
                    ? mgrTeamQualifiedMap.getOrDefault(pid, BigDecimal.ZERO).multiply(mRate).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

            BigDecimal netBeforeFloor = selfAmt.add(trueupAmt).add(mAllowance).subtract(mPenalty).max(BigDecimal.ZERO);

            // 防刷闸4（V3.1 第十三章）：第3个月起转化率熔断 —— 连续2个月动作费>=3000且0笔S6签约自动冻结动作费（仅保留最低工资托底）
            boolean conversionFrozen = false;
            if (!fraudVetoed && selfAmt.compareTo(new BigDecimal("3000.00")) >= 0) {
                String prevMonthStr = YearMonth.parse(bizMonth).minusMonths(1).toString();
                ActionPieceworkEntities.ActionMonthlyLedger prevLedger = ledgerMapper.selectOne(
                        new LambdaQueryWrapper<ActionPieceworkEntities.ActionMonthlyLedger>()
                                .eq(ActionPieceworkEntities.ActionMonthlyLedger::getBizMonth, prevMonthStr)
                                .eq(ActionPieceworkEntities.ActionMonthlyLedger::getPromoterId, pid).last("limit 1"));
                if (prevLedger != null && prevLedger.getSelfActionAmount() != null
                        && prevLedger.getSelfActionAmount().compareTo(new BigDecimal("3000.00")) >= 0) {
                    Long s6Count = recordMapper.selectCount(new LambdaQueryWrapper<ActionPieceworkEntities.ActionRecord>()
                            .eq(ActionPieceworkEntities.ActionRecord::getPromoterId, pid)
                            .eq(ActionPieceworkEntities.ActionRecord::getStageCode, "S6")
                            .in(ActionPieceworkEntities.ActionRecord::getBizMonth, prevMonthStr, bizMonth));
                    if (s6Count == null || s6Count == 0) {
                        conversionFrozen = true;
                        netBeforeFloor = BigDecimal.ZERO;
                    }
                }
            }

            // 劳动法最低工资托底冲抵：若当月净动作费 < 法定最低工资且未触发造假开除，补足至法定最低工资
            BigDecimal floorTopup = (!fraudVetoed && netBeforeFloor.compareTo(floor) < 0)
                    ? floor.subtract(netBeforeFloor).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            BigDecimal finalPay = netBeforeFloor.add(floorTopup).setScale(2, RoundingMode.HALF_UP);

            ActionPieceworkEntities.ActionMonthlyLedger existing = ledgerMapper.selectOne(
                    new LambdaQueryWrapper<ActionPieceworkEntities.ActionMonthlyLedger>()
                            .eq(ActionPieceworkEntities.ActionMonthlyLedger::getBizMonth, bizMonth)
                            .eq(ActionPieceworkEntities.ActionMonthlyLedger::getPromoterId, pid).last("limit 1"));
            ActionPieceworkEntities.ActionMonthlyLedger ledger = existing == null
                    ? new ActionPieceworkEntities.ActionMonthlyLedger() : existing;
            ledger.setTenantId(1L);
            ledger.setBizMonth(bizMonth);
            ledger.setPromoterId(pid);
            ledger.setStaffTrack(staff.getStaffTrack());
            ledger.setSelfActionAmount(selfAmt);
            ledger.setS6TrueupAmount(trueupAmt);
            ledger.setMgrAllowanceRate(mRate);
            ledger.setMgrAllowanceAmount(mAllowance);
            ledger.setFraudPenaltyAmount(mPenalty);
            ledger.setMinWageFloor(floor);
            ledger.setFloorTopupAmount(floorTopup);
            ledger.setFinalPayableAmount(finalPay);
            ledger.setFraudVetoed(fraudVetoed ? 1 : 0);
            ledger.setConversionFrozen(conversionFrozen ? 1 : 0);
            ledger.setLedgerStatus("LOCKED_DAY5");
            ledger.setLockedAt(LocalDateTime.now());
            if (existing == null) ledgerMapper.insert(ledger);
            else ledgerMapper.updateById(ledger);

            String msgId = "ZHIREN-ACTION-" + bizMonth + "-" + pid;
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("bizMonth", bizMonth);
            payload.put("promoterId", pid);
            payload.put("staffTrack", staff.getStaffTrack());
            payload.put("selfActionAmount", selfAmt);
            payload.put("s6TrueupAmount", trueupAmt);
            payload.put("mgrAllowanceAmount", mAllowance);
            payload.put("fraudPenaltyAmount", mPenalty);
            payload.put("floorTopupAmount", floorTopup);
            payload.put("finalPayableAmount", finalPay);
            if (calendarOrchestrator.enqueueZhirenOutboxBill(msgId, "action-bill", "/api/zhiren/v1/payroll/action-bill", payload)) {
                enqueued++;
            }
        }
        return Map.of("bizMonth", bizMonth, "staffCount", directStaff.size(), "enqueuedOutbox", enqueued);
    }

    public List<ActionPieceworkEntities.ActionRecord> listRecords(String bizMonth, Long promoterId, String auditStatus) {
        return recordMapper.selectList(new LambdaQueryWrapper<ActionPieceworkEntities.ActionRecord>()
                .eq(StringUtils.hasText(bizMonth), ActionPieceworkEntities.ActionRecord::getBizMonth, bizMonth)
                .eq(promoterId != null, ActionPieceworkEntities.ActionRecord::getPromoterId, promoterId)
                .eq(StringUtils.hasText(auditStatus), ActionPieceworkEntities.ActionRecord::getAuditStatus, auditStatus)
                .orderByDesc(ActionPieceworkEntities.ActionRecord::getId).last("limit 200"));
    }

    public List<ActionPieceworkEntities.ActionSpotCheck> listSpotChecks(String bizMonth) {
        return spotCheckMapper.selectList(new LambdaQueryWrapper<ActionPieceworkEntities.ActionSpotCheck>()
                .eq(StringUtils.hasText(bizMonth), ActionPieceworkEntities.ActionSpotCheck::getBizMonth, bizMonth)
                .orderByDesc(ActionPieceworkEntities.ActionSpotCheck::getId).last("limit 200"));
    }

    public List<ActionPieceworkEntities.ActionMonthlyLedger> listMonthlyLedgers(String bizMonth) {
        return ledgerMapper.selectList(new LambdaQueryWrapper<ActionPieceworkEntities.ActionMonthlyLedger>()
                .eq(StringUtils.hasText(bizMonth), ActionPieceworkEntities.ActionMonthlyLedger::getBizMonth, bizMonth)
                .orderByDesc(ActionPieceworkEntities.ActionMonthlyLedger::getFinalPayableAmount));
    }

    private void assertNotDedupBlocked(String stage, String creditCode, String phone, String brandShop, LocalDateTime now) {
        List<Map.Entry<String, String>> keys = new ArrayList<>();
        if (StringUtils.hasText(creditCode)) keys.add(Map.entry("CREDIT_CODE", creditCode.trim().toUpperCase(Locale.ROOT)));
        if (StringUtils.hasText(phone)) keys.add(Map.entry("PHONE", phone.trim()));
        if (StringUtils.hasText(brandShop)) keys.add(Map.entry("BRAND_SHOP", brandShop.trim().toLowerCase(Locale.ROOT)));

        for (Map.Entry<String, String> k : keys) {
            ActionPieceworkEntities.ActionDedup90d hit = dedupMapper.selectOne(
                    new LambdaQueryWrapper<ActionPieceworkEntities.ActionDedup90d>()
                            .eq(ActionPieceworkEntities.ActionDedup90d::getDedupKeyType, k.getKey())
                            .eq(ActionPieceworkEntities.ActionDedup90d::getDedupKeyValue, k.getValue())
                            .eq(ActionPieceworkEntities.ActionDedup90d::getStageCode, stage)
                            .gt(ActionPieceworkEntities.ActionDedup90d::getLockUntil, now)
                            .last("limit 1"));
            if (hit != null) {
                throw new BizException(409, "90天去重拦截：该客户的 " + k.getKey()
                        + " 近90天内已计费过 " + stage + " 阶段动作（截止 " + hit.getLockUntil().toLocalDate() + "），不可重复计件");
            }
        }
    }

    private void registerDedup90d(String stage, String creditCode, String phone, String brandShop,
                                  Long promoterId, Long recordId, LocalDateTime now) {
        LocalDateTime until = now.plusDays(90);
        List<Map.Entry<String, String>> keys = new ArrayList<>();
        if (StringUtils.hasText(creditCode)) keys.add(Map.entry("CREDIT_CODE", creditCode.trim().toUpperCase(Locale.ROOT)));
        if (StringUtils.hasText(phone)) keys.add(Map.entry("PHONE", phone.trim()));
        if (StringUtils.hasText(brandShop)) keys.add(Map.entry("BRAND_SHOP", brandShop.trim().toLowerCase(Locale.ROOT)));
        for (Map.Entry<String, String> k : keys) {
            dedupMapper.delete(new LambdaQueryWrapper<ActionPieceworkEntities.ActionDedup90d>()
                    .eq(ActionPieceworkEntities.ActionDedup90d::getDedupKeyType, k.getKey())
                    .eq(ActionPieceworkEntities.ActionDedup90d::getDedupKeyValue, k.getValue())
                    .eq(ActionPieceworkEntities.ActionDedup90d::getStageCode, stage));
            ActionPieceworkEntities.ActionDedup90d d = new ActionPieceworkEntities.ActionDedup90d();
            d.setTenantId(1L);
            d.setDedupKeyType(k.getKey());
            d.setDedupKeyValue(k.getValue());
            d.setStageCode(stage);
            d.setFirstPromoterId(promoterId);
            d.setActionRecordId(recordId);
            d.setLockUntil(until);
            d.setCreatedAt(now);
            dedupMapper.insert(d);
        }
    }

    private static BigDecimal priceForTier(ActionPieceworkEntities.ActionPieceRule rule, String tier) {
        if (rule == null) return BigDecimal.ZERO;
        return switch (tier) {
            case "LARGE" -> rule.getLargePrice();
            case "MID" -> rule.getMidPrice();
            default -> rule.getSmallPrice();
        };
    }
}
