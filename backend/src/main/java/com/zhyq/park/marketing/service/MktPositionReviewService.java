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

    /** 非构造注入：伙伴升级前锁定既有老合同的分佣标准快照（升级前合同不变，升级后新合同按新标准）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @lombok.Setter
    private com.zhyq.park.marketing.mapper.MktServiceContractMapper contractMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @lombok.Setter
    private com.zhyq.park.marketing.mapper.MktCustomerPricingMapper pricingMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @lombok.Setter
    private com.zhyq.park.marketing.engine.LadderResolver ladderResolver;

    /** V3.0 第三章标准外部晋升阶梯默认常量（后台 crm_position 可动态覆盖配置；仅与客观履约户数及90天有效单量挂钩）。 */
    public static final int STEADY_POST_PROTECT_DAYS = 180;
    public static final int P2_MIN_CLIENTS = 1;
    public static final long P2_MIN_90D_ORDERS = 30_000L;
    public static final int P3_MIN_CLIENTS = 3;
    public static final long P3_MIN_90D_ORDERS = 150_000L;
    public static final int P4_MIN_CLIENTS = 6;
    public static final long P4_MIN_90D_ORDERS = 450_000L;

    /** 遍历正常外部伙伴复核 P1→P2→P3→P4 自动晋升。返回变更人数。 */
    @Transactional
    public int reviewAll() {
        List<MktPromoter> active = promoterMapper.selectList(
                new LambdaQueryWrapper<MktPromoter>().eq(MktPromoter::getStatus, 1));
        int changed = 0;
        for (MktPromoter p : active) {
            if (reviewPromoterEntity(p)) {
                changed++;
            }
        }
        return changed;
    }

    /** 对单个伙伴执行即时自动升级检测（出库单计佣/回款后可自动触发）。 */
    @Transactional
    public boolean reviewPromoter(Long promoterId) {
        if (promoterId == null) return false;
        MktPromoter p = promoterMapper.selectById(promoterId);
        if (p == null || !Integer.valueOf(1).equals(p.getStatus())) return false;
        return reviewPromoterEntity(p);
    }

    public record PromotionProgressVO(
            Long promoterId, String name, String phone, String currentCode, String nextCode,
            int performingClients, int targetClients, long rolling90dOrders, long targetOrders90d,
            boolean eligible, boolean inSteadyGuard, LocalDateTime steadyGuardUntil,
            Long internalOwnerId, Long nearestMentorP4Id, String ruleHint
    ) {}

    /** 查询全量在职外部伙伴（P1~P3）的达标升级进度看板（V3.1 第三章）。 */
    public List<PromotionProgressVO> listPromotionBoard() {
        List<MktPromoter> active = promoterMapper.selectList(
                new LambdaQueryWrapper<MktPromoter>()
                        .eq(MktPromoter::getStatus, 1)
                        .in(MktPromoter::getPositionCode, List.of("P1", "P2", "P3"))
                        .orderByAsc(MktPromoter::getId));
        if (active == null || active.isEmpty()) return List.of();

        java.util.Map<String, MktPosition> posMap = loadPositionMap();
        LocalDateTime since90d = LocalDateTime.now().minusDays(90);
        List<Long> ids = active.stream().map(MktPromoter::getId).toList();
        List<MktReferralOrder> allRecent = orderMapper.selectList(
                new LambdaQueryWrapper<MktReferralOrder>()
                        .in(MktReferralOrder::getPromoterId, ids)
                        .eq(MktReferralOrder::getSourceType, MktCommissionService.SOURCE_OUTBOUND)
                        .ge(MktReferralOrder::getEventTime, since90d));
        java.util.Map<Long, List<MktReferralOrder>> ordersByPromoter = new java.util.HashMap<>();
        if (allRecent != null) {
            for (MktReferralOrder o : allRecent) {
                ordersByPromoter.computeIfAbsent(o.getPromoterId(), k -> new java.util.ArrayList<>()).add(o);
            }
        }
        java.util.Map<Long, com.zhyq.park.marketing.v3.persistence.V3Entities.PromoterTrackExt> extMap = new java.util.HashMap<>();
        if (trackExtMapper != null) {
            try {
                var exts = trackExtMapper.selectBatchIds(ids);
                if (exts != null) {
                    for (var ext : exts) extMap.put(ext.getPromoterId(), ext);
                }
            } catch (Exception ignored) { }
        }

        List<PromotionProgressVO> result = new java.util.ArrayList<>();
        for (MktPromoter p : active) {
            var ext = extMap.get(p.getId());
            if (ext != null && ("INT_D".equals(ext.getStaffTrack()) || "INT_M".equals(ext.getStaffTrack()))) {
                continue; // 仅统计外部 P1~P3 伙伴，不含内部直营 D/M
            }
            List<MktReferralOrder> mine = ordersByPromoter.getOrDefault(p.getId(), List.of());
            long orders90d = mine.stream()
                    .mapToLong(o -> o.getCommissionOrderCount() != null && o.getCommissionOrderCount() > 0
                            ? o.getCommissionOrderCount() : 1)
                    .sum();
            int clients = (int) mine.stream()
                    .map(MktReferralOrder::getCustomerId)
                    .filter(java.util.Objects::nonNull)
                    .distinct()
                    .count();

            String cur = p.getPositionCode().trim().toUpperCase();
            String next = "P1".equals(cur) ? "P2" : ("P2".equals(cur) ? "P3" : "P4");
            int needClients = "P2".equals(next) ? thresholdClients(posMap.get("P2"), P2_MIN_CLIENTS)
                    : ("P3".equals(next) ? thresholdClients(posMap.get("P3"), P3_MIN_CLIENTS)
                    : thresholdClients(posMap.get("P4"), P4_MIN_CLIENTS));
            long needOrders = "P2".equals(next) ? thresholdOrders(posMap.get("P2"), P2_MIN_90D_ORDERS)
                    : ("P3".equals(next) ? thresholdOrders(posMap.get("P3"), P3_MIN_90D_ORDERS)
                    : thresholdOrders(posMap.get("P4"), P4_MIN_90D_ORDERS));
            boolean eligible = "P2".equals(next)
                    ? ((needClients > 0 && clients >= needClients) || (needOrders > 0 && orders90d >= needOrders))
                    : (clients >= needClients && orders90d >= needOrders);
            boolean guard = within180dSteadyPostGuard(p);
            LocalDateTime guardUntil = p.getPositionSince() == null ? null : p.getPositionSince().plusDays(STEADY_POST_PROTECT_DAYS);
            String hint = "P2".equals(next)
                    ? String.format("满足任一：在履约≥%d户 或 近90天≥%d单", needClients, needOrders)
                    : String.format("须同时满足：在履约≥%d户 且 近90天≥%d单", needClients, needOrders);
            result.add(new PromotionProgressVO(
                    p.getId(), p.getName(), p.jsonPhone(), cur, next,
                    clients, needClients, orders90d, needOrders,
                    eligible, guard, guardUntil,
                    ext == null ? null : ext.getInternalOwnerId(),
                    findNearestUpstreamP4(p),
                    hint
            ));
        }
        result.sort(Comparator.comparing(PromotionProgressVO::eligible).reversed()
                .thenComparing(PromotionProgressVO::rolling90dOrders, Comparator.reverseOrder()));
        return result;
    }

    /** 单个伙伴立即检测并返回升级详情。 */
    @Transactional
    public java.util.Map<String, Object> reviewPromoterDetail(Long promoterId) {
        MktPromoter p = promoterMapper.selectById(promoterId);
        if (p == null) throw new BizException("伙伴不存在: " + promoterId);
        String before = p.getPositionCode();
        boolean promoted = reviewPromoterEntity(p);
        String after = p.getPositionCode();
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("promoterId", promoterId);
        out.put("promoted", promoted);
        out.put("fromCode", before);
        out.put("toCode", after);
        out.put("message", promoted
                ? String.format("已达标并自动升级：%s → %s（升级前老合同分佣标准保持不变）", before, after)
                : String.format("当前职级 %s 暂未达到下一级升级条件（或处于稳岗保护期）", before));
        return out;
    }

    private boolean reviewPromoterEntity(MktPromoter p) {
        if (p == null || !StringUtils.hasText(p.getPositionCode()) || !p.getPositionCode().startsWith("P")) {
            return false;
        }
        if ("P0".equals(p.getPositionCode()) || "P4".equals(p.getPositionCode())) {
            return false;
        }
        LocalDateTime since90d = LocalDateTime.now().minusDays(90);
        List<MktReferralOrder> recentOrders = orderMapper.selectList(
                new LambdaQueryWrapper<MktReferralOrder>()
                        .eq(MktReferralOrder::getPromoterId, p.getId())
                        .eq(MktReferralOrder::getSourceType, MktCommissionService.SOURCE_OUTBOUND)
                        .ge(MktReferralOrder::getEventTime, since90d));
        // 出库量按开发手册口径统计：实际出库揽收有效订单数（须带真实物流单号），逐单出库计 1、云山汇总单按计佣单量计；
        // 商品件数不是出库量，任何情况下都不得拿件数兜底
        long orders90d = recentOrders.stream()
                .mapToLong(o -> o.getCommissionOrderCount() != null && o.getCommissionOrderCount() > 0
                        ? o.getCommissionOrderCount() : 1)
                .sum();
        int distinctClients = (int) recentOrders.stream()
                .map(MktReferralOrder::getCustomerId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .count();
        return evaluateAndPromoteV3(p, distinctClients, orders90d);
    }

    /**
     * 评估单个外部伙伴 P1→P2 / P2→P3 / P3→P4 自动升级（支持后台 crm_position 动态阈值，含 180 天稳岗保护期）：
     * 升级前老合同永久锁定原职级分佣标准不变，升级后新合同按新职级标准分佣。
     */
    @Transactional
    public boolean evaluateAndPromoteV3(MktPromoter p, int performingClients, long rolling90dOrders) {
        String cur = p.getPositionCode() == null ? "P1" : p.getPositionCode().trim().toUpperCase();
        if ("P0".equals(cur) || "P4".equals(cur)) {
            return false;
        }
        java.util.Map<String, MktPosition> posMap = loadPositionMap();
        boolean p4Auto = isAutoEnabled(posMap.get("P4"), true);
        boolean p3Auto = isAutoEnabled(posMap.get("P3"), true);
        boolean p2Auto = isAutoEnabled(posMap.get("P2"), true);

        int p4Clients = thresholdClients(posMap.get("P4"), P4_MIN_CLIENTS);
        long p4Orders = thresholdOrders(posMap.get("P4"), P4_MIN_90D_ORDERS);
        int p3Clients = thresholdClients(posMap.get("P3"), P3_MIN_CLIENTS);
        long p3Orders = thresholdOrders(posMap.get("P3"), P3_MIN_90D_ORDERS);
        int p2Clients = thresholdClients(posMap.get("P2"), P2_MIN_CLIENTS);
        long p2Orders = thresholdOrders(posMap.get("P2"), P2_MIN_90D_ORDERS);

        String target = cur;
        if (p4Auto && performingClients >= p4Clients && rolling90dOrders >= p4Orders) {
            target = "P4";
        } else if (p3Auto && performingClients >= p3Clients && rolling90dOrders >= p3Orders) {
            target = "P3";
        } else if (p2Auto && "P1".equals(cur) && ((p2Clients > 0 && performingClients >= p2Clients)
                || (p2Orders > 0 && rolling90dOrders >= p2Orders))) {
            target = "P2";
        } else if (within180dSteadyPostGuard(p)) {
            return false;
        }
        if (rankOfP(target) > rankOfP(cur)) {
            change(p, target, REASON_AUTO,
                    String.format("达标自动升级 %s→%s(在履约%d户,近90天%d单；升级前合同分佣标准保持不变)",
                            cur, target, performingClients, rolling90dOrders));
            // V3.1 做法1：散客P1一旦晋升P2/P3/P4，自动划入园区直辖虚拟P4池，原D/M转为2%归口管家
            if (trackExtMapper != null && ("P2".equals(target) || "P3".equals(target) || "P4".equals(target))) {
                promoteScatterP1ToVirtualP4IfNeeded(p, target);
            }
            if ("P4".equals(target) && trackExtMapper != null) {
                preserveDirectOwnerAndMentorOnAutoP4(p);
            }
            return true;
        }
        return false;
    }

    private java.util.Map<String, MktPosition> loadPositionMap() {
        java.util.Map<String, MktPosition> map = new java.util.HashMap<>();
        try {
            List<MktPosition> all = positionMapper.selectList(null);
            if (all != null) {
                for (MktPosition pos : all) {
                    if (pos.getCode() != null) {
                        map.put(pos.getCode().trim().toUpperCase(), pos);
                    }
                }
            }
        } catch (Exception ignored) {
            // 单元测试未 stub positionMapper 时安全回退常量
        }
        return map;
    }

    private static boolean isAutoEnabled(MktPosition pos, boolean fallback) {
        if (pos == null || pos.getAutoPromoteEnabled() == null) return fallback;
        return pos.getAutoPromoteEnabled() != 0;
    }

    private static int thresholdClients(MktPosition pos, int fallback) {
        if (pos == null || pos.getPromoteClients() == null || pos.getPromoteClients() <= 0) return fallback;
        return pos.getPromoteClients();
    }

    private static long thresholdOrders(MktPosition pos, long fallback) {
        if (pos == null || pos.getPromoteOrders90d() == null || pos.getPromoteOrders90d() <= 0) return fallback;
        return pos.getPromoteOrders90d();
    }

    private void promoteScatterP1ToVirtualP4IfNeeded(MktPromoter p, String targetCode) {
        try {
            var ext = trackExtMapper.selectById(p.getId());
            if (ext != null && "EXT_SCATTER_P1".equals(ext.getStaffTrack())) {
                ext.setStaffTrack("EXT_P");
                if (ext.getMentorP4Id() == null) {
                    ext.setMentorP4Id(0L); // 0 = 园区直辖虚拟P4池
                }
                ext.setUpdatedAt(LocalDateTime.now());
                trackExtMapper.updateById(ext);
                auditService.log("promoter.scatter.promote_virtual_p4", "promoter", p.getId(),
                        "散客P1晋升" + targetCode + "，自动划入园区直辖虚拟P4池，原直营 #" + ext.getInternalOwnerId() + " 转为2%归口管家");
            }
        } catch (Exception ignored) {
            // 不阻断升级主事务
        }
    }

    private void preserveDirectOwnerAndMentorOnAutoP4(MktPromoter p) {
        try {
            Long directParentP4Id = findNearestUpstreamP4(p);
            if (directParentP4Id == null || directParentP4Id <= 0 || directParentP4Id.equals(p.getId())) {
                return;
            }
            var ext = trackExtMapper.selectById(p.getId());
            var parentExt = trackExtMapper.selectById(directParentP4Id);
            if (ext == null) {
                ext = new com.zhyq.park.marketing.v3.persistence.V3Entities.PromoterTrackExt();
                ext.setPromoterId(p.getId());
                ext.setTenantId(p.getTenantId() == null ? 1L : p.getTenantId());
                ext.setStaffTrack("EXT_P");
                ext.setMentorP4Id(directParentP4Id);
                if (parentExt != null && parentExt.getInternalOwnerId() != null && parentExt.getInternalOwnerId() > 0) {
                    ext.setInternalOwnerId(parentExt.getInternalOwnerId());
                }
                ext.setEmploymentStatus("ACTIVE");
                ext.setUpdatedAt(LocalDateTime.now());
                trackExtMapper.insert(ext);
                return;
            }
            boolean changed = false;
            // 单层孵化硬规则：P3 晋升独立建制 P4 时，mentorP4Id 必须绑定最近一位直属上级 P4（B，而非祖父级 A）
            if (!directParentP4Id.equals(ext.getMentorP4Id())) {
                ext.setMentorP4Id(directParentP4Id);
                changed = true;
            }
            if ((ext.getInternalOwnerId() == null || ext.getInternalOwnerId() <= 0)
                    && parentExt != null && parentExt.getInternalOwnerId() != null && parentExt.getInternalOwnerId() > 0) {
                ext.setInternalOwnerId(parentExt.getInternalOwnerId());
                changed = true;
            }
            if (changed) {
                ext.setUpdatedAt(LocalDateTime.now());
                trackExtMapper.updateById(ext);
            }
        } catch (Exception ignored) {
            // 不阻断升级主事务
        }
    }

    private Long findNearestUpstreamP4(MktPromoter p) {
        Long curId = p.getParentId();
        int guard = 0;
        while (curId != null && guard++ < 64) {
            MktPromoter up = promoterMapper.selectById(curId);
            if (up == null) return null;
            if ("P4".equalsIgnoreCase(up.getPositionCode())) return up.getId();
            curId = up.getParentId();
        }
        return null;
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
        String target = toCode == null ? "" : toCode.trim().toUpperCase();
        if (trackExtMapper != null && ("P2".equals(target) || "P3".equals(target) || "P4".equals(target))) {
            promoteScatterP1ToVirtualP4IfNeeded(p, target);
        }
        if ("P4".equals(target) && trackExtMapper != null) {
            preserveDirectOwnerAndMentorOnAutoP4(p);
        }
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
        // 核心红线：升级前已存在的合同永久保持原职级与原分佣标准不变；升级后新签合同按新标准执行。
        freezePreUpgradeContracts(p, from);
        int updated = promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                .eq(MktPromoter::getId, p.getId())
                .eq(MktPromoter::getPositionCode, from)
                .set(MktPromoter::getPositionCode, toCode)
                .set(MktPromoter::getPositionSince, LocalDateTime.now()));
        if (updated == 0) {
            throw new BizException("伙伴 " + p.getId() + " 岗位已被修改,请刷新");
        }
        p.setPositionCode(toCode);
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

    /**
     * 在伙伴岗位变更（升级）写入数据库之前，将该伙伴升级前的所有存量合同锁定为原职级分佣标准快照：
     * 1) 未写入分佣链路快照的老合同立即以旧职级 {@code oldCode} 生成并冻结不可变快照；
     * 2) 若老合同尚未配置合同专属每单分配、但其客户已有客户级每单分配，则自动物化一份合同专属快照，
     *    确保升级前老合同永远保持原标准不变，升级后新签合同才按新职级标准计佣。
     */
    private void freezePreUpgradeContracts(MktPromoter p, String oldCode) {
        if (contractMapper == null || p == null || p.getId() == null) {
            return;
        }
        List<com.zhyq.park.marketing.entity.MktServiceContract> contracts = contractMapper.selectList(
                new LambdaQueryWrapper<com.zhyq.park.marketing.entity.MktServiceContract>()
                        .eq(com.zhyq.park.marketing.entity.MktServiceContract::getPartnerId, p.getId())
                        .in(com.zhyq.park.marketing.entity.MktServiceContract::getStatus, List.of(1, 2, 3, 4, 5, 6, 7)));
        if (contracts == null || contracts.isEmpty()) {
            return;
        }
        List<MktPosition> allPositions = null;
        try {
            allPositions = positionMapper.selectList(null);
        } catch (Exception ignored) {
            allPositions = List.of();
        }
        for (com.zhyq.park.marketing.entity.MktServiceContract c : contracts) {
            if (!StringUtils.hasText(c.getCommissionChainSnapshot()) || !StringUtils.hasText(c.getPartnerPositionSnapshot())) {
                String freezeCode = StringUtils.hasText(c.getPartnerPositionSnapshot()) ? c.getPartnerPositionSnapshot() : oldCode;
                var snap = MktContractCommissionSnapshotHelper.buildSnapshot(p, freezeCode, allPositions, ladderResolver);
                contractMapper.update(null, new LambdaUpdateWrapper<com.zhyq.park.marketing.entity.MktServiceContract>()
                        .eq(com.zhyq.park.marketing.entity.MktServiceContract::getId, c.getId())
                        .set(com.zhyq.park.marketing.entity.MktServiceContract::getPartnerPositionSnapshot, snap.partnerPosition())
                        .set(com.zhyq.park.marketing.entity.MktServiceContract::getCommissionRateSnapshot, snap.commissionRate())
                        .set(com.zhyq.park.marketing.entity.MktServiceContract::getCommissionChainSnapshot,
                                MktContractCommissionSnapshotHelper.toJson(snap))
                        .set(com.zhyq.park.marketing.entity.MktServiceContract::getCommissionStandardLockedAt,
                                c.getCommissionStandardLockedAt() != null ? c.getCommissionStandardLockedAt() : LocalDateTime.now()));
            }
            if (pricingMapper != null && c.getCustomerId() != null) {
                long contractPricingCnt = pricingMapper.selectCount(
                        new LambdaQueryWrapper<com.zhyq.park.marketing.entity.MktCustomerPricing>()
                                .eq(com.zhyq.park.marketing.entity.MktCustomerPricing::getContractId, c.getId()));
                if (contractPricingCnt == 0) {
                    com.zhyq.park.marketing.entity.MktCustomerPricing custPricing = pricingMapper.selectOne(
                            new LambdaQueryWrapper<com.zhyq.park.marketing.entity.MktCustomerPricing>()
                                    .eq(com.zhyq.park.marketing.entity.MktCustomerPricing::getCustomerId, c.getCustomerId())
                                    .isNull(com.zhyq.park.marketing.entity.MktCustomerPricing::getContractId)
                                    .orderByDesc(com.zhyq.park.marketing.entity.MktCustomerPricing::getId)
                                    .last("limit 1"));
                    if (custPricing != null) {
                        com.zhyq.park.marketing.entity.MktCustomerPricing frozen = new com.zhyq.park.marketing.entity.MktCustomerPricing();
                        frozen.setContractId(c.getId());
                        frozen.setCustomerId(c.getCustomerId());
                        frozen.setOwnerPromoterId(custPricing.getOwnerPromoterId());
                        frozen.setTotalPerOrder(custPricing.getTotalPerOrder());
                        frozen.setOwnerPerOrder(custPricing.getOwnerPerOrder());
                        frozen.setSalespersonPerOrder(custPricing.getSalespersonPerOrder());
                        frozen.setBeneficiariesJson(custPricing.getBeneficiariesJson());
                        frozen.setProjectId(c.getProjectId() != null ? c.getProjectId() : custPricing.getProjectId());
                        pricingMapper.insert(frozen);
                    }
                }
            }
        }
    }
}
