package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktPosition;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.mapper.MktPositionMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * V3.0 第四批收尾服务（一）：
 * 覆盖存量职务字典迁移(T07)、外部无主孤儿账号巡检补绑(T08)、ERP出库包裹有效边界(T10)、
 * 五类非单量杂费剥离(T11)、大件标单折算(T12)、标准价卡提前7天备案锁(T14)、
 * 合同补签调价00:00版本切换(T15)与8种协同组空缺层隐藏减法残差配置器(T21)。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MktV3OrderMeteringAndRateGuardService {

    public static final Map<String, String> STANDARD_POSITION_TITLES = Map.of(
            "P0", "驻仓客户经理",
            "P1", "招商专员",
            "P2", "高级招商主管",
            "P3", "资深招商经理",
            "P4", "招商事业部总监"
    );

    private final MktPositionMapper positionMapper;
    private final MktPromoterMapper promoterMapper;
    private final V3Mappers.PromoterTrackExtMapper trackExtMapper;
    private final V3Mappers.ContractV3ExtMapper contractExtMapper;

    public record RawOutboundParcel(
            String orderNo,
            String trackingNo,
            String parcelState, // SHIPPED, CANCELLED_BEFORE_SHIP, RETURNED_AFTER_SHIP
            int parcelCount
    ) {}

    public record MeteringFilterResult(
            int validRawOrders,
            int strippedCancelledCount,
            int strippedMissingTrackingCount,
            int retainedAfterShipReturnedCount
    ) {}

    /** T07：将存量 crm_position 职务名称统一迁移为附件七合规标准职称（零涉传词）。 */
    @Transactional
    public int migrateStandardPositionDictionary() {
        int updated = 0;
        for (Map.Entry<String, String> entry : STANDARD_POSITION_TITLES.entrySet()) {
            updated += positionMapper.update(null, new LambdaUpdateWrapper<MktPosition>()
                    .eq(MktPosition::getCode, entry.getKey())
                    .set(MktPosition::getName, entry.getValue()));
        }
        return updated;
    }

    /** T08：全表扫描外部 P1~P4 无主孤儿账号并批量补绑默认内部归口管家（实现 100% 零孤儿基线）。 */
    @Transactional
    public int scanAndBindOrphanExternalPromoters(Long fallbackInternalOwnerId) {
        if (fallbackInternalOwnerId == null || fallbackInternalOwnerId <= 0) {
            throw new BizException("必须指定合法的园区自聘 M/D 默认归口负责人 ID");
        }
        List<MktPromoter> externals = promoterMapper.selectList(new LambdaQueryWrapper<MktPromoter>()
                .in(MktPromoter::getPositionCode, "P1", "P2", "P3", "P4"));
        int bound = 0;
        for (MktPromoter p : externals) {
            V3Entities.PromoterTrackExt ext = trackExtMapper.selectById(p.getId());
            if (ext == null) {
                ext = new V3Entities.PromoterTrackExt();
                ext.setPromoterId(p.getId());
                ext.setTenantId(p.getTenantId() == null ? 1L : p.getTenantId());
                ext.setStaffTrack("EXT_P");
                ext.setInternalOwnerId(fallbackInternalOwnerId);
                ext.setEmploymentStatus("ACTIVE");
                ext.setUpdatedAt(LocalDateTime.now());
                trackExtMapper.insert(ext);
                bound++;
            } else if (ext.getInternalOwnerId() == null || ext.getInternalOwnerId() <= 0) {
                trackExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.PromoterTrackExt>()
                        .eq(V3Entities.PromoterTrackExt::getPromoterId, p.getId())
                        .set(V3Entities.PromoterTrackExt::getInternalOwnerId, fallbackInternalOwnerId));
                bound++;
            }
        }
        return bound;
    }

    /** T10：出库包裹有效计量边界守卫 —— 剔除无真实物流单号与发货前拦截取消单，保留已发售后退货单。 */
    public MeteringFilterResult filterValidOutboundParcels(List<RawOutboundParcel> parcels) {
        int valid = 0, cancelled = 0, noTrack = 0, returnedKept = 0;
        if (parcels == null) {
            return new MeteringFilterResult(0, 0, 0, 0);
        }
        for (RawOutboundParcel item : parcels) {
            int qty = Math.max(1, item.parcelCount());
            if ("CANCELLED_BEFORE_SHIP".equalsIgnoreCase(item.parcelState())) {
                cancelled += qty;
                continue;
            }
            if (!StringUtils.hasText(item.trackingNo())) {
                noTrack += qty;
                continue;
            }
            valid += qty;
            if ("RETURNED_AFTER_SHIP".equalsIgnoreCase(item.parcelState())) {
                returnedKept += qty;
            }
        }
        return new MeteringFilterResult(valid, cancelled, noTrack, returnedKept);
    }

    /** T11：剥离超重费、偏远加价、包材耗材、仓租与贴标增值费，还原纯净每单基础仓配成交单价 P_deal。 */
    public BigDecimal stripNonBaseSurchargesToPureDealPrice(
            BigDecimal grossBillAmount,
            BigDecimal overweightFee,
            BigDecimal remoteAreaSurcharge,
            BigDecimal packagingMaterialFee,
            BigDecimal storageRentFee,
            BigDecimal vasLabelingFee,
            int validOrders
    ) {
        if (validOrders <= 0) {
            throw new BizException("有效出库单量必须大于 0");
        }
        BigDecimal pureBaseTotal = nz(grossBillAmount)
                .subtract(nz(overweightFee))
                .subtract(nz(remoteAreaSurcharge))
                .subtract(nz(packagingMaterialFee))
                .subtract(nz(storageRentFee))
                .subtract(nz(vasLabelingFee));
        if (pureBaseTotal.signum() < 0) {
            throw new BizException("剥离非单量增值杂费后基础仓配金额异常为负，请核对账单明细");
        }
        return pureBaseTotal.divide(BigDecimal.valueOf(validOrders), 4, RoundingMode.HALF_UP);
    }

    /** T12：读取合同备案的大件重货折算系数(1.00~5.00x)统一折算标单。 */
    public int convertToStandardOrdersForContract(Long contractId, int validRawOrders) {
        V3Entities.ContractV3Ext ext = contractExtMapper.selectById(contractId);
        BigDecimal factor = (ext != null && ext.getStdOrderFactor() != null)
                ? ext.getStdOrderFactor() : BigDecimal.ONE;
        return V3DualPoolEngine.calcConvertedOrders(validRawOrders, factor);
    }

    /** T14：云仓标准价卡(P_std)淡旺季调价「提前 7 天备案审批」守卫，且绝不追溯篡改老客户签约快照。 */
    public BigDecimal resolveApplicableStdPriceWith7DayFiling(
            boolean isExistingSignedContract,
            BigDecimal contractLockedStdSnapshot,
            BigDecimal oldRateCardStd,
            BigDecimal filedNewRateCardStd,
            LocalDateTime filingApprovedAt,
            LocalDateTime now
    ) {
        if (isExistingSignedContract && contractLockedStdSnapshot != null) {
            return contractLockedStdSnapshot;
        }
        if (filedNewRateCardStd == null || filingApprovedAt == null) {
            return oldRateCardStd;
        }
        if (Duration.between(filingApprovedAt, now).toDays() < 7) {
            throw new BizException("标准价卡调价未满7天公示备案期：须审批通过满7天后方对新签合同生效");
        }
        return filedNewRateCardStd;
    }

    /** T15：合同中途补签协商调价单或到期续签自 effective_date 00:00 自动切换版本（历史日结快照永久锁死）。 */
    public Map<String, BigDecimal> resolveVersionedPriceAtBizTime(
            LocalDateTime bizEventTime,
            LocalDateTime amendmentEffectiveZeroHour,
            BigDecimal prevStd, BigDecimal prevDeal,
            BigDecimal nextStd, BigDecimal nextDeal
    ) {
        boolean useNext = amendmentEffectiveZeroHour != null && !bizEventTime.isBefore(amendmentEffectiveZeroHour);
        return Map.of(
                "stdPrice", useNext ? nextStd : prevStd,
                "dealPrice", useNext ? nextDeal : prevDeal
        );
    }

    /** T21：自动识别 8 种外部协同形态、隐藏空缺中间层并以减法残差核定负责 P4 份额（确保 100.00% 零分位溢出）。 */
    public Map<String, Object> buildTopologyAwareCommissionPlan(
            Set<String> presentRoles,
            Map<String, BigDecimal> specialistWeightsPct
    ) {
        boolean hasP3 = presentRoles.contains("P3");
        boolean hasP2 = presentRoles.contains("P2");
        boolean hasP1 = presentRoles.contains("P1");

        String topology;
        if (hasP3 && hasP2 && hasP1) topology = "P4_P3_P2_P1";
        else if (hasP3 && hasP2) topology = "P4_P3_P2";
        else if (hasP3 && hasP1) topology = "P4_P3_P1";
        else if (hasP2 && hasP1) topology = "P4_P2_P1";
        else if (hasP3) topology = "P4_P3";
        else if (hasP2) topology = "P4_P2";
        else if (hasP1) topology = "P4_P1";
        else topology = "P4_SOLO";

        Map<String, BigDecimal> defaults = V3DualPoolEngine.defaultTeamWeights(topology);
        Map<String, BigDecimal> resolved = new LinkedHashMap<>();
        BigDecimal sumSpecialists = BigDecimal.ZERO;

        for (String role : List.of("P1", "P2", "P3")) {
            if (!presentRoles.contains(role)) {
                continue; // 空缺中间层级自动隐藏，绝不分配空气份额
            }
            BigDecimal val = (specialistWeightsPct != null && specialistWeightsPct.containsKey(role))
                    ? specialistWeightsPct.get(role)
                    : defaults.getOrDefault(role, BigDecimal.ZERO);
            if (val.signum() < 0) {
                throw new BizException("成员分成比例不能为负数: " + role);
            }
            resolved.put(role, val.setScale(2, RoundingMode.HALF_UP));
            sumSpecialists = sumSpecialists.add(resolved.get(role));
        }
        if (sumSpecialists.compareTo(new BigDecimal("100.00")) > 0) {
            throw new BizException("在场专员分成比例之和不能超过 100%");
        }
        BigDecimal p4Residual = new BigDecimal("100.00").subtract(sumSpecialists).setScale(2, RoundingMode.HALF_UP);
        resolved.put("P4", p4Residual);

        return Map.of(
                "topology", topology,
                "hiddenRoles", filterHiddenRoles(presentRoles),
                "weightsPct", resolved
        );
    }

    private static List<String> filterHiddenRoles(Set<String> presentRoles) {
        List<String> hidden = new ArrayList<>();
        for (String r : List.of("P3", "P2", "P1")) {
            if (!presentRoles.contains(r)) hidden.add(r);
        }
        return hidden;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
