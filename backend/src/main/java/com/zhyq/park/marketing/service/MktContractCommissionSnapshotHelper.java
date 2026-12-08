package com.zhyq.park.marketing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.zhyq.park.marketing.engine.ChainNode;
import com.zhyq.park.marketing.engine.LadderResolver;
import com.zhyq.park.marketing.entity.MktPosition;
import com.zhyq.park.marketing.entity.MktPromoter;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 合同分佣标准快照工具：
 * <ul>
 *   <li>在合同创建/生效时或伙伴自动升级前，将当前成交伙伴职级、分佣比例与上级链阶梯冻结为不可变 JSON 快照；</li>
 *   <li>升级前的老合同永久使用其冻结快照计佣（不受伙伴后续升级影响）；</li>
 *   <li>升级后新签的合同自动按新职级与新标准生成快照并计佣。</li>
 * </ul>
 */
public final class MktContractCommissionSnapshotHelper {

    private static final ObjectMapper JSON = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private MktContractCommissionSnapshotHelper() {}

    public record ContractStandardSnapshot(
            Long partnerId,
            String partnerPosition,
            BigDecimal commissionRate,
            List<ChainNode> chain,
            Map<String, Integer> ladder,
            LocalDateTime lockedAt
    ) {}

    public static BigDecimal defaultRateForCode(String positionCode) {
        if (positionCode == null) return new BigDecimal("50.00");
        return switch (positionCode.trim().toUpperCase(Locale.ROOT)) {
            case "P4" -> new BigDecimal("100.00");
            case "P3" -> new BigDecimal("85.00");
            case "P2" -> new BigDecimal("70.00");
            case "P1" -> new BigDecimal("50.00");
            case "P0" -> new BigDecimal("15.00");
            default -> new BigDecimal("50.00");
        };
    }

    public static BigDecimal resolveEffectiveRate(String positionCode, List<MktPosition> allPositions) {
        if (positionCode == null) return new BigDecimal("50.00");
        String code = positionCode.trim().toUpperCase(Locale.ROOT);
        if (allPositions != null) {
            for (MktPosition pos : allPositions) {
                if (code.equalsIgnoreCase(pos.getCode())) {
                    if (pos.getDefaultCommissionRate() != null && pos.getDefaultCommissionRate().signum() > 0) {
                        return pos.getDefaultCommissionRate().setScale(2, RoundingMode.HALF_UP);
                    }
                    if (pos.getSharePct() != null && pos.getSharePct() > 0) {
                        return BigDecimal.valueOf(pos.getSharePct()).setScale(2, RoundingMode.HALF_UP);
                    }
                }
            }
        }
        return defaultRateForCode(code);
    }

    public static ContractStandardSnapshot buildSnapshot(
            MktPromoter partner,
            String effectivePositionCode,
            List<MktPosition> allPositions,
            LadderResolver ladderResolver
    ) {
        String posCode = StringUtils.hasText(effectivePositionCode)
                ? effectivePositionCode.trim().toUpperCase(Locale.ROOT)
                : (partner != null && StringUtils.hasText(partner.getPositionCode())
                ? partner.getPositionCode().trim().toUpperCase(Locale.ROOT) : "P1");
        BigDecimal rate = resolveEffectiveRate(posCode, allPositions);

        List<ChainNode> chain = new ArrayList<>();
        if (partner != null) {
            List<ChainNode> resolvedChain = null;
            if (ladderResolver != null) {
                try {
                    resolvedChain = ladderResolver.chainOf(partner);
                } catch (Exception ignored) {
                    resolvedChain = null;
                }
            }
            if (resolvedChain != null && !resolvedChain.isEmpty()) {
                for (int i = 0; i < resolvedChain.size(); i++) {
                    ChainNode n = resolvedChain.get(i);
                    if (i == 0 && Objects.equals(n.promoterId(), partner.getId())) {
                        chain.add(new ChainNode(n.promoterId(), posCode, n.status(), n.internal()));
                    } else {
                        chain.add(n);
                    }
                }
            } else {
                chain.add(new ChainNode(
                        partner.getId(),
                        posCode,
                        partner.getStatus() == null ? 1 : partner.getStatus(),
                        Integer.valueOf(1).equals(partner.getIsInternal())));
            }
        }

        Map<String, Integer> ladder = buildLadder(partner, allPositions, ladderResolver);
        return new ContractStandardSnapshot(
                partner == null ? null : partner.getId(),
                posCode,
                rate,
                chain,
                ladder,
                LocalDateTime.now()
        );
    }

    public static Map<String, Integer> buildLadder(
            MktPromoter partner,
            List<MktPosition> allPositions,
            LadderResolver ladderResolver
    ) {
        Map<String, Integer> ladder = new LinkedHashMap<>();
        if (allPositions != null && !allPositions.isEmpty()) {
            allPositions.stream()
                    .filter(p -> p.getCode() != null)
                    .sorted(Comparator.comparingInt(p -> p.getSort() == null ? 0 : p.getSort()))
                    .forEach(p -> {
                        int pct;
                        if ("P0".equalsIgnoreCase(p.getCode())) {
                            pct = 0;
                        } else if (p.getDefaultCommissionRate() != null && p.getDefaultCommissionRate().signum() > 0) {
                            pct = Math.min(100, Math.max(0, p.getDefaultCommissionRate().setScale(0, RoundingMode.HALF_UP).intValue()));
                        } else {
                            pct = p.getSharePct() == null ? defaultRateForCode(p.getCode()).intValue() : p.getSharePct();
                        }
                        ladder.put(p.getCode().toUpperCase(Locale.ROOT), pct);
                    });
        }
        if (ladder.isEmpty() && ladderResolver != null && partner != null) {
            try {
                ladder.putAll(ladderResolver.resolve(partner));
            } catch (Exception ignored) {
                // fallback below
            }
        }
        if (ladder.isEmpty()) {
            ladder.put("P0", 0);
            ladder.put("P1", 50);
            ladder.put("P2", 70);
            ladder.put("P3", 85);
            ladder.put("P4", 100);
        }
        return ladder;
    }

    public static String toJson(ContractStandardSnapshot snapshot) {
        if (snapshot == null) return null;
        try {
            return JSON.writeValueAsString(snapshot);
        } catch (Exception e) {
            return null;
        }
    }

    public static ContractStandardSnapshot fromJson(String json) {
        if (!StringUtils.hasText(json)) return null;
        try {
            return JSON.readValue(json, ContractStandardSnapshot.class);
        } catch (Exception e) {
            return null;
        }
    }
}
