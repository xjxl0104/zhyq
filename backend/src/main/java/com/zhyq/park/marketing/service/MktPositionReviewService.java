package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.event.DomainEvent;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktPosition;
import com.zhyq.park.marketing.entity.MktPositionHistory;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.mapper.MktPositionHistoryMapper;
import com.zhyq.park.marketing.mapper.MktPositionMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktReferralOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * 岗位晋升/降级(PARK-MKT-001 §2.11):门槛只含近 12 个月成交额 / 单数(不含人数,合规),
 * 晋升到满足的最高岗位;当前岗位 demote_enabled 且不满足其门槛则降一级;手动调岗 90 天内不自动降。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MktPositionReviewService {

    public static final String REASON_AUTO = "auto";
    public static final String REASON_MANUAL = "manual";
    private static final int MANUAL_GUARD_DAYS = 90;
    private static final int LOOKBACK_MONTHS = 12;

    private final MktPromoterMapper promoterMapper;
    private final MktPositionMapper positionMapper;
    private final MktPositionHistoryMapper historyMapper;
    private final MktReferralOrderMapper orderMapper;
    private final MktAuditService auditService;
    private final ApplicationEventPublisher eventPublisher;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @lombok.Setter
    private com.zhyq.park.marketing.v3.persistence.V3Mappers.PromoterTrackExtMapper trackExtMapper;

    /** V3.0 第三章标准外部晋升阶梯常量（仅与个人/项目组客观履约户数及90天滚动有效单量挂钩，零拉人头）。 */
    public static final int STEADY_POST_PROTECT_DAYS = 180;
    public static final long P2_MIN_90D_ORDERS = 30_000L;
    public static final int P3_MIN_CLIENTS = 3;
    public static final long P3_MIN_90D_ORDERS = 150_000L;
    public static final int P4_MIN_CLIENTS = 6;
    public static final long P4_MIN_90D_ORDERS = 450_000L;

    /** 遍历正常外部伙伴复核 P1→P2→P3 自动晋升（P4 须满足门槛后由后台独立建制授牌）。返回变更人数。 */
    @Transactional
    public int reviewAll() {
        List<MktPromoter> active = promoterMapper.selectList(
                new LambdaQueryWrapper<MktPromoter>().eq(MktPromoter::getStatus, 1));
        int changed = 0;
        LocalDateTime since90d = LocalDateTime.now().minusDays(90);
        for (MktPromoter p : active) {
            if (!StringUtils.hasText(p.getPositionCode()) || !p.getPositionCode().startsWith("P")) {
                continue;
            }
            if ("P0".equals(p.getPositionCode()) || "P4".equals(p.getPositionCode())) {
                continue;
            }
            List<MktReferralOrder> recentOrders = orderMapper.selectList(
                    new LambdaQueryWrapper<MktReferralOrder>()
                            .eq(MktReferralOrder::getPromoterId, p.getId())
                            .eq(MktReferralOrder::getSourceType, MktCommissionService.SOURCE_OUTBOUND)
                            .ge(MktReferralOrder::getEventTime, since90d));
            long orders90d = recentOrders.stream()
                    .mapToLong(o -> o.getQty() != null && o.getQty() > 0 ? o.getQty() : 1L)
                    .sum();
            int distinctClients = (int) recentOrders.stream()
                    .map(MktReferralOrder::getCustomerId)
                    .filter(java.util.Objects::nonNull)
                    .distinct()
                    .count();
            if (evaluateAndPromoteV3(p, distinctClients, orders90d)) {
                changed++;
            }
        }
        return changed;
    }

    /**
     * V3.0 第三章 3.1/3.2 节：评估单个外部伙伴 P1→P2 / P2→P3 自动晋升，含 180 天稳岗保护期。
     */
    @Transactional
    public boolean evaluateAndPromoteV3(MktPromoter p, int performingClients, long rolling90dOrders) {
        String cur = p.getPositionCode() == null ? "P1" : p.getPositionCode().trim().toUpperCase();
        if ("P0".equals(cur) || "P4".equals(cur)) {
            return false;
        }
        String target = cur;
        if (performingClients >= P3_MIN_CLIENTS && rolling90dOrders >= P3_MIN_90D_ORDERS) {
            target = "P3";
        } else if ("P1".equals(cur) && (performingClients >= 1 || rolling90dOrders >= P2_MIN_90D_ORDERS)) {
            target = "P2";
        } else if (within180dSteadyPostGuard(p)) {
            return false;
        }
        if (rankOfP(target) > rankOfP(cur)) {
            change(p, target, REASON_AUTO,
                    String.format("V3客观业绩达标自动晋升(在履约%d户,90天%d单)", performingClients, rolling90dOrders));
            return true;
        }
        return false;
    }

    /**
     * V3.0 第三章 3.2 节：P3 达标（在履约 >=6 户且 90 天 >=45 万单）后台授牌独立建制 P4，
     * 物理绑定单层原孵化 mentor_p4_id（严格限 1 层，绝不跨代传递）与园区内部归口管家 internal_owner_id。
     */
    @Transactional
    public void grantIndependentP4Charter(Long promoterId, int performingClients, long rolling90dOrders,
                                          Long directMentorP4Id, Long internalOwnerId, String charterNote) {
        if (internalOwnerId == null || internalOwnerId <= 0) {
            throw new BizException("外部P4独立事业部必须100%绑定一名园区自聘M/D归口管家");
        }
        if (performingClients < P4_MIN_CLIENTS || rolling90dOrders < P4_MIN_90D_ORDERS) {
            throw new BizException(String.format(
                    "晋升独立建制P4须满足在履约>=%d户且近90天有效单>=%d单(当前%d户/%d单)",
                    P4_MIN_CLIENTS, P4_MIN_90D_ORDERS, performingClients, rolling90dOrders));
        }
        MktPromoter p = promoterMapper.selectById(promoterId);
        if (p == null) {
            throw new BizException("伙伴不存在: " + promoterId);
        }
        change(p, "P4", REASON_MANUAL, StringUtils.hasText(charterNote) ? charterNote : "达标独立建制授牌P4招商事业部");
        if (trackExtMapper != null) {
            var ext = trackExtMapper.selectById(promoterId);
            if (ext == null) {
                ext = new com.zhyq.park.marketing.v3.persistence.V3Entities.PromoterTrackExt();
                ext.setPromoterId(promoterId);
                ext.setTenantId(p.getTenantId() == null ? 1L : p.getTenantId());
                ext.setStaffTrack("EXT_P");
                ext.setMentorP4Id(directMentorP4Id);
                ext.setInternalOwnerId(internalOwnerId);
                ext.setEmploymentStatus("ACTIVE");
                trackExtMapper.insert(ext);
            } else {
                ext.setMentorP4Id(directMentorP4Id);
                ext.setInternalOwnerId(internalOwnerId);
                trackExtMapper.updateById(ext);
            }
        }
    }

    /** 第三章图 3-1④⑤：原孵化 P4 直管侧翼月度活跃度动态重核（直管侧翼当月有效出库 >=3,000 单或新签 >=1 户）。 */
    public static boolean isMentorSideWingActiveThisMonth(int mentorSideMonthlyStdOrders, int mentorSideNewSignedClients) {
        return mentorSideMonthlyStdOrders >= 3000 || mentorSideNewSignedClients >= 1;
    }

    /** 第三章 3.1 / 第九章 9.2：加盟云仓无独立子员工时，主账号自动兼任 P0 驻仓客户经理承接 15% 池一 + 5%Δ 护价奖。 */
    public static Long resolveEffectiveWarehouseP0(Long configuredP0PromoterId, Long warehouseOwnerPromoterId, Long warehouseId) {
        if (configuredP0PromoterId != null && configuredP0PromoterId > 0) {
            return configuredP0PromoterId;
        }
        if (warehouseOwnerPromoterId != null && warehouseOwnerPromoterId > 0) {
            return warehouseOwnerPromoterId;
        }
        return warehouseId;
    }

    private boolean within180dSteadyPostGuard(MktPromoter p) {
        if (p.getPositionSince() != null && p.getPositionSince().isAfter(LocalDateTime.now().minusDays(STEADY_POST_PROTECT_DAYS))) {
            return true;
        }
        return recentlyManuallyChanged(p.getId());
    }

    private static int rankOfP(String code) {
        return switch (code) {
            case "P1" -> 1;
            case "P2" -> 2;
            case "P3" -> 3;
            case "P4" -> 4;
            default -> 0;
        };
    }

    boolean reviewOne(MktPromoter p, List<MktPosition> ladder) {
        return false;
    }

    /** 后台手动调岗(写原因)。 */
    @Transactional
    public void changeManually(Long promoterId, String toCode, String note) {
        if (!StringUtils.hasText(note)) {
            throw new BizException("手动调岗必须填写原因");
        }
        MktPromoter p = promoterMapper.selectById(promoterId);
        if (p == null) {
            throw new BizException("伙伴不存在: " + promoterId);
        }
        if (positionMapper.selectCount(new LambdaQueryWrapper<MktPosition>().eq(MktPosition::getCode, toCode)) == 0) {
            throw new BizException("岗位不存在: " + toCode);
        }
        change(p, toCode, REASON_MANUAL, note);
    }

    private static boolean meets(MktPosition pos, BigDecimal amount, int count) {
        BigDecimal needAmount = pos.getPromoteAmount() == null ? BigDecimal.ZERO : pos.getPromoteAmount();
        int needOrders = pos.getPromoteOrders() == null ? 0 : pos.getPromoteOrders();
        return amount.compareTo(needAmount) >= 0 && count >= needOrders;
    }

    private boolean recentlyManuallyChanged(Long promoterId) {
        return historyMapper.selectCount(new LambdaQueryWrapper<MktPositionHistory>()
                .eq(MktPositionHistory::getPromoterId, promoterId)
                .eq(MktPositionHistory::getReason, REASON_MANUAL)
                .ge(MktPositionHistory::getCreateTime, LocalDateTime.now().minusDays(MANUAL_GUARD_DAYS))) > 0;
    }

    private void change(MktPromoter p, String toCode, String reason, String note) {
        String from = p.getPositionCode();
        if (toCode.equals(from)) {
            return;
        }
        int updated = promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                .eq(MktPromoter::getId, p.getId())
                .eq(MktPromoter::getPositionCode, from)
                .set(MktPromoter::getPositionCode, toCode)
                .set(MktPromoter::getPositionSince, LocalDateTime.now()));
        if (updated == 0) {
            throw new BizException("伙伴 " + p.getId() + " 岗位已被修改,请刷新");
        }
        MktPositionHistory h = new MktPositionHistory();
        h.setPromoterId(p.getId());
        h.setFromCode(from);
        h.setToCode(toCode);
        h.setReason(reason);
        h.setOperator(MktAuditService.currentOperator());
        h.setNote(note);
        h.setProjectId(p.getProjectId());
        historyMapper.insert(h);
        auditService.log("position.change", "promoter", p.getId(), note, from, toCode);
        eventPublisher.publishEvent(new DomainEvent.PositionChanged(p.getId(), from, toCode, reason, LocalDateTime.now()));
    }
}
