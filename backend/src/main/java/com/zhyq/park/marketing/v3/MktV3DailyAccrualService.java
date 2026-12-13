package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.entity.MktServiceContract;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktReferralOrderMapper;
import com.zhyq.park.marketing.mapper.MktServiceContractMapper;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * V3.0 生产出库单双池日结、同客多店多仓合并累进、15号实收穿透解冻与跨月负向冲红落库服务。
 *
 * <p>严格对齐《ZHYQ-DEV-MKT-V3.0》第二、四、五、七、八、十一、十二章：
 * <ol>
 *   <li>包裹计量边界：必须带真实物流单号；发货前拦截取消（CANCELLED）自动剔除不计单；已发售后退货（RETURNED）服务已发生不倒扣；</li>
 *   <li>多店多仓合并累进：同一合同/货主当日各店铺各分仓原始单量先乘 {@code std_order_factor} 折算标单，合并算 5,000 单累进再按仓分摊；</li>
 *   <li>跨月补推匹配历史快照：按 {@code bizDate} 所属月份匹配当月 {@code ACTIVE/ARCHIVED} 工分计划，绝不误用新月比例；</li>
 *   <li>零垫资实收穿透：所有新生成分账流水默认写入 {@code HOLD_UNPAID}，仅在 15 号确认 {@code CUSTOMER_PAID} 后解冻。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MktV3DailyAccrualService {

    private final V3Mappers.ContractV3ExtMapper contractExtMapper;
    private final V3Mappers.ContractSubWarehouseMapper subWhMapper;
    private final V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    private final MktV3PersistenceService persistenceService;

    /** V3.1 阶段2 可选注入（保持存量 4 参单测兼容）：生产态解析真实 P1~P4 / D / M 收款人 ID 与聚合出库单。 */
    @Autowired(required = false)
    private MktServiceContractMapper serviceContractMapper;

    @Autowired(required = false)
    private MktPromoterMapper promoterMapper;

    @Autowired(required = false)
    private MktReferralOrderMapper referralOrderMapper;

    @Autowired(required = false)
    private V3Mappers.PromoterTrackExtMapper trackExtMapper;

    public record WarehouseDailyShipments(
            Long warehouseId,
            int rawShippedOrders,
            int cancelledBeforeShipOrders,
            int returnedAfterShipOrders,
            boolean missingTrackingNo
    ) {}

    public record DailyAccrualSummary(
            Long contractId,
            LocalDate bizDate,
            int totalStdOrders,
            BigDecimal totalPool1,
            BigDecimal totalPool2,
            int ledgerRowsInserted,
            Map<Long, BigDecimal> warehouseAllocatedPool1
    ) {}

    /**
     * 执行单份主合同某业务日全分仓合并累进与双池分账落库（幂等：同合同同日重跑先清理未解冻草稿再重算）。
     */
    @Transactional
    public DailyAccrualSummary accrueContractDailyShipments(
            Long contractId,
            LocalDate bizDate,
            List<WarehouseDailyShipments> warehouseShipments,
            boolean mentorSideActiveThisMonth
    ) {
        if (contractId == null || bizDate == null || warehouseShipments == null || warehouseShipments.isEmpty()) {
            throw new BizException("日结计提参数不能为空");
        }
        V3Entities.ContractV3Ext ext = contractExtMapper.selectById(contractId);
        BigDecimal factor = (ext != null && ext.getStdOrderFactor() != null)
                ? ext.getStdOrderFactor() : BigDecimal.ONE;
        String topology = (ext != null && StringUtils.hasText(ext.getChainTopology()))
                ? ext.getChainTopology() : "P4_P1";
        String leadSource = (ext != null && StringUtils.hasText(ext.getLeadSourceType()))
                ? ext.getLeadSourceType() : "SELF";
        boolean spinOffNewP4 = ext != null && ext.getMentorP4Id() != null;
        Long internalOwnerId = ext != null && ext.getInternalOwnerId() != null ? ext.getInternalOwnerId() : 0L;

        List<V3Entities.ContractSubWarehouse> subConfigs = subWhMapper.selectList(
                new LambdaQueryWrapper<V3Entities.ContractSubWarehouse>()
                        .eq(V3Entities.ContractSubWarehouse::getContractId, contractId));
        Map<Long, V3Entities.ContractSubWarehouse> subMap = new HashMap<>();
        for (V3Entities.ContractSubWarehouse s : subConfigs) subMap.put(s.getWarehouseId(), s);

        // 1. 过滤发货前拦截(cancelled)，保留已发货售后退货(returned)，分别累计真实票数 whRawOrders(池二) 与折算标单 whStdOrders(池一)
        Map<Long, Integer> whStdOrders = new LinkedHashMap<>();
        Map<Long, Integer> whRawOrders = new LinkedHashMap<>();
        int totalStd = 0;
        for (WarehouseDailyShipments ws : warehouseShipments) {
            var subConfig = subMap.get(ws.warehouseId());
            if (subConfig != null && ("PENDING_WH_OWNER_75PCT".equals(subConfig.getSubStatus())
                    || !Integer.valueOf(1).equals(subConfig.getLowPriceApproved())
                    || subConfig.getEffectiveAt() == null
                    || subConfig.getEffectiveAt().toLocalDate().isAfter(bizDate))) continue;
            if (ws.missingTrackingNo()) {
                continue; // 无真实物流单号不计入有效出库
            }
            // rawShippedOrders 已代表实际揽收有效单（returned 不倒扣，cancelled 已在发货前拦截不计入）
            int validRaw = Math.max(0, ws.rawShippedOrders());
            if (validRaw == 0) continue;
            int stdCnt = V3DualPoolEngine.calcConvertedOrders(validRaw, factor);
            whRawOrders.merge(ws.warehouseId(), validRaw, Integer::sum);
            whStdOrders.merge(ws.warehouseId(), stdCnt, Integer::sum);
            totalStd += stdCnt;
        }
        if (totalStd <= 0) {
            return new DailyAccrualSummary(contractId, bizDate, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, Map.of());
        }

        // 2. 幂等保护：若已存在 CUSTOMER_PAID / PAID_OUT 锁死流水则拒绝覆盖历史账
        long lockedCnt = ledgerMapper.selectCount(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getContractId, contractId)
                .eq(V3Entities.CommissionV3Ledger::getBizDate, bizDate)
                .in(V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID", "PAID_OUT"));
        if (lockedCnt > 0) {
            throw new BizException("该业务日流水已完成实收解冻或发放锁单，严禁原地重算篡改，请走跨月冲红");
        }
        ledgerMapper.delete(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getContractId, contractId)
                .eq(V3Entities.CommissionV3Ledger::getBizDate, bizDate)
                .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID"));

        // 3. 合并全国全仓总标单计算 5,000 单超额累进总池一，再按各分仓占比分摊（尾差归最大仓）
        Map<Long, BigDecimal> whPool1Map = V3DualPoolEngine.allocateMultiWarehousePool1(whStdOrders);
        String bizMonth = YearMonth.from(bizDate).toString();
        boolean isDirectOrScatter = isDirectOrScatterTopology(topology);
        Map<String, BigDecimal> teamWeights = isDirectOrScatter
                ? Map.of("topology", BigDecimal.ONE)
                : persistenceService.resolveWeightsForContractAndMonth(contractId, bizMonth, topology);

        BigDecimal sumPool1 = BigDecimal.ZERO;
        BigDecimal sumPool2 = BigDecimal.ZERO;
        int inserted = 0;
        boolean isPublicSea = "PUBLIC_SEA_AD".equalsIgnoreCase(leadSource)
                || "SYSTEM_LEAD".equalsIgnoreCase(leadSource)
                || "DIRECT_PUBLIC_SEA".equalsIgnoreCase(topology);
        BigDecimal kSrc = isPublicSea ? new BigDecimal("0.50") : BigDecimal.ONE;
        Map<String, Long> chainPayees = resolveChainPayees(contractId, internalOwnerId);

        for (Map.Entry<Long, Integer> entry : whStdOrders.entrySet()) {
            Long whId = entry.getKey();
            int vWh = entry.getValue();
            BigDecimal bWh = whPool1Map.getOrDefault(whId, BigDecimal.ZERO);
            sumPool1 = sumPool1.add(bWh);

            V3Entities.ContractSubWarehouse subCfg = subMap.get(whId);
            BigDecimal stdPrice = subCfg != null ? subCfg.getStdPriceSnapshot() : new BigDecimal("2.50");
            BigDecimal dealPrice = subCfg != null ? subCfg.getDealPrice() : new BigDecimal("2.50");
            Long p0Id = subCfg != null && subCfg.getP0PromoterId() != null ? subCfg.getP0PromoterId() : whId;

            // V3.1 CHG-01：优先取方案 A 锁定的分仓固定溢价 fixed_delta，且池二严格按真实出库票数 vRawWh 核算（防大件穿仓）
            BigDecimal delta = (subCfg != null && subCfg.getFixedDelta() != null && subCfg.getFixedDelta().signum() > 0)
                    ? subCfg.getFixedDelta()
                    : dealPrice.subtract(stdPrice).max(BigDecimal.ZERO);
            int vRawWh = whRawOrders.getOrDefault(whId, vWh);
            BigDecimal exWh = V3DualPoolEngine.round2(delta.multiply(BigDecimal.valueOf(vRawWh)));
            sumPool2 = sumPool2.add(exWh);

            if (isDirectOrScatter) {
                inserted += accrueDirectOrScatterForWarehouse(
                        bizDate, bizMonth, contractId, whId, p0Id, topology, kSrc, bWh, exWh, chainPayees, teamWeights);
            } else {
                // 外部 8 种形态：分仓池一精确切分（与 V3DualPoolEngine 同构分位守恒）
                BigDecimal p0Pool1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.15")));
                BigDecimal teamRate = spinOffNewP4 ? new BigDecimal("0.65") : new BigDecimal("0.70");
                BigDecimal extTeam1 = V3DualPoolEngine.round2(bWh.multiply(teamRate).multiply(kSrc));
                BigDecimal mentor1 = (spinOffNewP4 && mentorSideActiveThisMonth)
                        ? V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.08")).multiply(kSrc)) : BigDecimal.ZERO;
                BigDecimal butler1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.02")).multiply(kSrc));
                BigDecimal plat1 = V3DualPoolEngine.round2(bWh.subtract(p0Pool1).subtract(extTeam1).subtract(mentor1).subtract(butler1));

                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "P0", p0Id, "BASE_POOL1", p0Pool1, teamWeights);
                inserted += insertExternalTeamPool1Split(bizDate, bizMonth, contractId, whId, extTeam1, teamWeights, chainPayees);
                if (mentor1.signum() > 0 && ext != null && ext.getMentorP4Id() != null) {
                    inserted += insertLedger(bizDate, bizMonth, contractId, whId, "MENTOR_P4", ext.getMentorP4Id(), "BASE_POOL1", mentor1, teamWeights);
                }
                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "INTERNAL_BUTLER", internalOwnerId, "BASE_POOL1", butler1, teamWeights);
                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BASE_POOL1", plat1, teamWeights);

                if (exWh.signum() > 0) {
                    BigDecimal whBonus = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.25")));
                    BigDecimal p0Bonus = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.05")));
                    BigDecimal directBonus = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.35")));
                    String supervisorRole = V3DualPoolEngine.resolvePool2SupervisorRole(topology);
                    boolean hasUpper = supervisorRole != null && !"PLATFORM".equals(supervisorRole);
                    BigDecimal upperBonus = hasUpper ? V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.10"))) : BigDecimal.ZERO;
                    BigDecimal butlerBonus = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.02")));
                    BigDecimal platBonus = V3DualPoolEngine.round2(exWh.subtract(whBonus).subtract(p0Bonus).subtract(directBonus).subtract(upperBonus).subtract(butlerBonus));

                    Long directPayeeId = chainPayees.getOrDefault("PARTNER", 0L);
                    Long supervisorPayeeId = hasUpper ? chainPayees.getOrDefault(supervisorRole, 0L) : 0L;

                    inserted += insertLedger(bizDate, bizMonth, contractId, whId, "WAREHOUSE", whId, "BONUS_POOL2", whBonus, teamWeights);
                    inserted += insertLedger(bizDate, bizMonth, contractId, whId, "P0", p0Id, "BONUS_POOL2", p0Bonus, teamWeights);
                    inserted += insertLedger(bizDate, bizMonth, contractId, whId, "EXT_DIRECT", directPayeeId, "BONUS_POOL2", directBonus, teamWeights);
                    if (upperBonus.signum() > 0) {
                        inserted += insertLedger(bizDate, bizMonth, contractId, whId, "EXT_SUPERVISOR", supervisorPayeeId, "BONUS_POOL2", upperBonus, teamWeights);
                    }
                    inserted += insertLedger(bizDate, bizMonth, contractId, whId, "INTERNAL_BUTLER", internalOwnerId, "BONUS_POOL2", butlerBonus, teamWeights);
                    inserted += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BONUS_POOL2", platBonus, teamWeights);
                }
            }
        }
        return new DailyAccrualSummary(contractId, bizDate, totalStd,
                sumPool1.setScale(2, RoundingMode.HALF_UP),
                sumPool2.setScale(2, RoundingMode.HALF_UP),
                inserted, whPool1Map);
    }

    /**
     * V3.1 阶段2：生产级每日双池日结批处理入口。
     * 聚合 bizDate 当日所有有效出库计佣单（sourceType=2, status IN (1,2)），按 (contractId, warehouseId) 分组执行双池落账。
     */
    @Transactional
    public Map<String, Object> runDailyAccrualBatch(LocalDate bizDate) {
        if (referralOrderMapper == null || bizDate == null) {
            return Map.of("bizDate", String.valueOf(bizDate), "contractsProcessed", 0, "totalLedgerRows", 0);
        }
        LocalDateTime start = bizDate.atStartOfDay();
        LocalDateTime end = bizDate.plusDays(1).atStartOfDay();
        List<MktReferralOrder> orders = referralOrderMapper.selectList(
                new LambdaQueryWrapper<MktReferralOrder>()
                        .eq(MktReferralOrder::getSourceType, 2)
                        .in(MktReferralOrder::getStatus, 1, 2)
                        .ge(MktReferralOrder::getEventTime, start)
                        .lt(MktReferralOrder::getEventTime, end));
        if (orders == null || orders.isEmpty()) {
            return Map.of("bizDate", bizDate.toString(), "contractsProcessed", 0, "totalLedgerRows", 0);
        }

        // 按 (contractId -> (warehouseId -> validRawOrders)) 聚合
        Map<Long, Map<Long, Integer>> byContractWh = new LinkedHashMap<>();
        for (MktReferralOrder o : orders) {
            if (o.getSourceId() == null || o.getWarehouseId() == null) continue;
            int qty = (o.getCommissionOrderCount() != null && o.getCommissionOrderCount() > 0)
                    ? o.getCommissionOrderCount()
                    : (o.getQty() != null && o.getQty() > 0 ? o.getQty() : 1);
            byContractWh.computeIfAbsent(o.getSourceId(), k -> new LinkedHashMap<>())
                    .merge(o.getWarehouseId(), qty, Integer::sum);
        }

        int processed = 0;
        int totalRows = 0;
        int skipped = 0;
        for (Map.Entry<Long, Map<Long, Integer>> ce : byContractWh.entrySet()) {
            Long contractId = ce.getKey();
            List<WarehouseDailyShipments> list = new ArrayList<>();
            for (Map.Entry<Long, Integer> we : ce.getValue().entrySet()) {
                list.add(new WarehouseDailyShipments(we.getKey(), we.getValue(), 0, 0, false));
            }
            boolean mentorActive = isMentorP4ActiveInMonth(contractId, bizDate);
            try {
                DailyAccrualSummary summary = accrueContractDailyShipments(contractId, bizDate, list, mentorActive);
                processed++;
                totalRows += summary.ledgerRowsInserted();
            } catch (BizException ex) {
                // 已锁单/已解冻的合同跳过不阻断其他合同日结
                skipped++;
                log.warn("[mkt-v3-daily] 合同 {} 日结 {} 跳过: {}", contractId, bizDate, ex.getMessage());
            }
        }
        return Map.of(
                "bizDate", bizDate.toString(),
                "contractsProcessed", processed,
                "contractsSkipped", skipped,
                "totalLedgerRows", totalRows
        );
    }

    private boolean isMentorP4ActiveInMonth(Long contractId, LocalDate bizDate) {
        V3Entities.ContractV3Ext ext = contractExtMapper.selectById(contractId);
        if (ext == null || ext.getMentorP4Id() == null || ext.getMentorP4Id() <= 0 || referralOrderMapper == null) {
            return true;
        }
        YearMonth ym = YearMonth.from(bizDate);
        Long cnt = referralOrderMapper.selectCount(new LambdaQueryWrapper<MktReferralOrder>()
                .eq(MktReferralOrder::getPromoterId, ext.getMentorP4Id())
                .eq(MktReferralOrder::getSourceType, 2)
                .in(MktReferralOrder::getStatus, 1, 2)
                .ge(MktReferralOrder::getEventTime, ym.atDay(1).atStartOfDay())
                .lt(MktReferralOrder::getEventTime, ym.plusMonths(1).atDay(1).atStartOfDay()));
        return cnt != null && cnt > 0;
    }

    private static boolean isDirectOrScatterTopology(String topology) {
        if (!StringUtils.hasText(topology)) return false;
        String t = topology.trim().toUpperCase(Locale.ROOT);
        return t.startsWith("DIRECT_") || "SCATTER_P1".equals(t);
    }

    /**
     * V3.1 第十二章：直营 4 种拓客场景双池分账落库（全部写实收款人 payeeId，分位守恒）。
     * 1) DIRECT_SOLO: 池一 D40% + M10% + P0 15% + 园区35%；池二 云仓25% + 园区45% + P0 5% + D20% + M5%
     * 2) DIRECT_M_SOLO: 池一 M50% + P0 15% + 园区35%；池二 云仓25% + 园区45% + P0 5% + M25%
     * 3) DIRECT_PUBLIC_SEA: 池一按 kSrc=0.5 减半（D20% + M5% + P0 15% + 园区60%）；池二同 DIRECT_SOLO
     * 4) SCATTER_P1: 池一 散客P1 49% + D6% + M2% + P0 15% + 园区28%（乘 kSrc）；池二 云仓25% + 园区25% + P0 5% + 散客P1 35% + D8% + M2%
     */
    private int accrueDirectOrScatterForWarehouse(
            LocalDate bizDate, String bizMonth, Long contractId, Long whId, Long p0Id,
            String topology, BigDecimal kSrc, BigDecimal bWh, BigDecimal exWh,
            Map<String, Long> chainPayees, Map<String, BigDecimal> teamWeights
    ) {
        String t = topology.trim().toUpperCase(Locale.ROOT);
        Long partnerId = chainPayees.getOrDefault("PARTNER", 0L);
        Long directDId = chainPayees.getOrDefault("DIRECT_D", partnerId);
        Long directMId = chainPayees.getOrDefault("DIRECT_M", 0L);
        int rows = 0;

        BigDecimal p0Pool1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.15")));
        rows += insertLedger(bizDate, bizMonth, contractId, whId, "P0", p0Id, "BASE_POOL1", p0Pool1, teamWeights);

        if ("DIRECT_M_SOLO".equals(t)) {
            BigDecimal m1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.50")).multiply(kSrc));
            BigDecimal plat1 = V3DualPoolEngine.round2(bWh.subtract(p0Pool1).subtract(m1));
            Long mPayee = directMId > 0 ? directMId : partnerId;
            rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_M", mPayee, "BASE_POOL1", m1, teamWeights);
            rows += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BASE_POOL1", plat1, teamWeights);
            if (exWh.signum() > 0) {
                BigDecimal wh2 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.25")));
                BigDecimal p02 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.05")));
                BigDecimal m2 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.25")));
                BigDecimal plat2 = V3DualPoolEngine.round2(exWh.subtract(wh2).subtract(p02).subtract(m2));
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "WAREHOUSE", whId, "BONUS_POOL2", wh2, teamWeights);
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "P0", p0Id, "BONUS_POOL2", p02, teamWeights);
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_M", mPayee, "BONUS_POOL2", m2, teamWeights);
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BONUS_POOL2", plat2, teamWeights);
            }
        } else if ("SCATTER_P1".equals(t)) {
            BigDecimal p1Amt = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.49")).multiply(kSrc));
            BigDecimal d1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.06")).multiply(kSrc));
            BigDecimal m1 = directMId > 0 ? V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.02")).multiply(kSrc)) : BigDecimal.ZERO;
            BigDecimal plat1 = V3DualPoolEngine.round2(bWh.subtract(p0Pool1).subtract(p1Amt).subtract(d1).subtract(m1));
            rows += insertLedger(bizDate, bizMonth, contractId, whId, "SCATTER_P1", partnerId, "BASE_POOL1", p1Amt, teamWeights);
            rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_D", directDId, "BASE_POOL1", d1, teamWeights);
            if (m1.signum() > 0) {
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_M", directMId, "BASE_POOL1", m1, teamWeights);
            }
            rows += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BASE_POOL1", plat1, teamWeights);
            if (exWh.signum() > 0) {
                BigDecimal wh2 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.25")));
                BigDecimal p02 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.05")));
                BigDecimal p12 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.35")));
                BigDecimal d2 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.08")));
                BigDecimal m2 = directMId > 0 ? V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.02"))) : BigDecimal.ZERO;
                BigDecimal plat2 = V3DualPoolEngine.round2(exWh.subtract(wh2).subtract(p02).subtract(p12).subtract(d2).subtract(m2));
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "WAREHOUSE", whId, "BONUS_POOL2", wh2, teamWeights);
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "P0", p0Id, "BONUS_POOL2", p02, teamWeights);
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "SCATTER_P1", partnerId, "BONUS_POOL2", p12, teamWeights);
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_D", directDId, "BONUS_POOL2", d2, teamWeights);
                if (m2.signum() > 0) {
                    rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_M", directMId, "BONUS_POOL2", m2, teamWeights);
                }
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BONUS_POOL2", plat2, teamWeights);
            }
        } else {
            // DIRECT_SOLO / DIRECT_PUBLIC_SEA
            BigDecimal d1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.40")).multiply(kSrc));
            BigDecimal m1 = directMId > 0 ? V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.10")).multiply(kSrc)) : BigDecimal.ZERO;
            BigDecimal plat1 = V3DualPoolEngine.round2(bWh.subtract(p0Pool1).subtract(d1).subtract(m1));
            rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_D", directDId, "BASE_POOL1", d1, teamWeights);
            if (m1.signum() > 0) {
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_M", directMId, "BASE_POOL1", m1, teamWeights);
            }
            rows += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BASE_POOL1", plat1, teamWeights);
            if (exWh.signum() > 0) {
                BigDecimal wh2 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.25")));
                BigDecimal p02 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.05")));
                BigDecimal d2 = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.20")));
                BigDecimal m2 = directMId > 0 ? V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.05"))) : BigDecimal.ZERO;
                BigDecimal plat2 = V3DualPoolEngine.round2(exWh.subtract(wh2).subtract(p02).subtract(d2).subtract(m2));
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "WAREHOUSE", whId, "BONUS_POOL2", wh2, teamWeights);
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "P0", p0Id, "BONUS_POOL2", p02, teamWeights);
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_D", directDId, "BONUS_POOL2", d2, teamWeights);
                if (m2.signum() > 0) {
                    rows += insertLedger(bizDate, bizMonth, contractId, whId, "DIRECT_M", directMId, "BONUS_POOL2", m2, teamWeights);
                }
                rows += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BONUS_POOL2", plat2, teamWeights);
            }
        }
        return rows;
    }

    /**
     * 生产态按 teamWeights 将外部团队池一精准拆账至真实 P1~P4 个人账户（尾差归最后一个角色，保证分位守恒）；
     * 未注入合同/伙伴表（如存量隔离单测）时安全回退为 EXT_TEAM 汇总行。
     */
    private int insertExternalTeamPool1Split(
            LocalDate bizDate, String bizMonth, Long contractId, Long whId,
            BigDecimal extTeam1, Map<String, BigDecimal> teamWeights, Map<String, Long> chainPayees
    ) {
        if (extTeam1 == null || extTeam1.signum() == 0) return 0;
        if (chainPayees.isEmpty() || teamWeights == null || teamWeights.isEmpty()) {
            return insertLedger(bizDate, bizMonth, contractId, whId, "EXT_TEAM", 0L, "BASE_POOL1", extTeam1, teamWeights);
        }
        BigDecimal totalWeight = teamWeights.values().stream()
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (totalWeight.signum() <= 0) {
            return insertLedger(bizDate, bizMonth, contractId, whId, "EXT_TEAM", 0L, "BASE_POOL1", extTeam1, teamWeights);
        }
        List<Map.Entry<String, BigDecimal>> entries = new ArrayList<>(teamWeights.entrySet());
        BigDecimal remaining = extTeam1;
        int rows = 0;
        for (int i = 0; i < entries.size(); i++) {
            Map.Entry<String, BigDecimal> e = entries.get(i);
            String role = e.getKey();
            BigDecimal w = e.getValue() == null ? BigDecimal.ZERO : e.getValue();
            BigDecimal amt = (i == entries.size() - 1)
                    ? remaining
                    : V3DualPoolEngine.round2(extTeam1.multiply(w).divide(totalWeight, 6, RoundingMode.HALF_UP));
            remaining = remaining.subtract(amt);
            Long payeeId = chainPayees.getOrDefault(role.toUpperCase(Locale.ROOT), 0L);
            rows += insertLedger(bizDate, bizMonth, contractId, whId, "EXT_" + role.toUpperCase(Locale.ROOT), payeeId, "BASE_POOL1", amt, teamWeights);
        }
        return rows;
    }

    /** 从主合同成交伙伴向上遍历上级链，解析真实 P1~P4 / DIRECT_D / DIRECT_M 收款人 ID。 */
    private Map<String, Long> resolveChainPayees(Long contractId, Long internalOwnerId) {
        Map<String, Long> map = new LinkedHashMap<>();
        if (internalOwnerId != null && internalOwnerId > 0) {
            map.put("DIRECT_D", internalOwnerId);
        }
        if (serviceContractMapper == null || promoterMapper == null || contractId == null) {
            return map;
        }
        MktServiceContract c = serviceContractMapper.selectById(contractId);
        if (c == null || c.getPartnerId() == null) {
            return map;
        }
        map.put("PARTNER", c.getPartnerId());
        Long curId = c.getPartnerId();
        int guard = 0;
        while (curId != null && guard++ < 16) {
            MktPromoter p = promoterMapper.selectById(curId);
            if (p == null) break;
            if (StringUtils.hasText(p.getPositionCode())) {
                map.putIfAbsent(p.getPositionCode().trim().toUpperCase(Locale.ROOT), p.getId());
            }
            if (trackExtMapper != null) {
                V3Entities.PromoterTrackExt tExt = trackExtMapper.selectById(p.getId());
                if (tExt != null) {
                    if ("INT_D".equals(tExt.getStaffTrack())) map.putIfAbsent("DIRECT_D", p.getId());
                    if ("INT_M".equals(tExt.getStaffTrack())) map.putIfAbsent("DIRECT_M", p.getId());
                    if (tExt.getInternalOwnerId() != null && tExt.getInternalOwnerId() > 0) {
                        map.putIfAbsent("DIRECT_D", tExt.getInternalOwnerId());
                    }
                }
            }
            curId = p.getParentId();
        }
        // 若已知直营 D，再向上查其直属经理 M
        Long dId = map.get("DIRECT_D");
        if (dId != null && !map.containsKey("DIRECT_M")) {
            MktPromoter dProm = promoterMapper.selectById(dId);
            if (dProm != null && dProm.getParentId() != null) {
                map.put("DIRECT_M", dProm.getParentId());
            }
        }
        return map;
    }

    /** 第七、八章：15 号 24:00 确认终端货主实收到账后，将该合同当月 HOLD_UNPAID 流水批量穿透解冻为 CUSTOMER_PAID。 */
    @Transactional
    public int releasePaidLedgerForContractMonth(Long contractId, String settleMonth) {
        return ledgerMapper.update(null, new LambdaUpdateWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getContractId, contractId)
                .eq(V3Entities.CommissionV3Ledger::getSettleMonth, settleMonth)
                .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID")
                .set(V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID"));
    }

    /** 第八章 8.1⑦：事后退费/刷单/错绑生成跨月负向冲红流水（原月账单严禁原地篡改）。 */
    @Transactional
    public V3Entities.CommissionV3Ledger recordCrossMonthReversalInDb(Long originalLedgerId, String nextSettleMonth, String reason) {
        V3Entities.CommissionV3Ledger orig = ledgerMapper.selectById(originalLedgerId);
        if (orig == null || orig.getAmount() == null || orig.getAmount().signum() <= 0) {
            throw new BizException("原正向分账流水不存在或金额异常，无法冲红");
        }
        long dup = ledgerMapper.selectCount(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getReversalOfId, originalLedgerId));
        if (dup > 0) {
            throw new BizException("该历史流水已生成过负向冲红，请勿重复扣回");
        }
        V3Entities.CommissionV3Ledger rev = new V3Entities.CommissionV3Ledger();
        rev.setTenantId(orig.getTenantId());
        rev.setBizDate(LocalDate.now());
        rev.setSettleMonth(nextSettleMonth);
        rev.setContractId(orig.getContractId());
        rev.setWarehouseId(orig.getWarehouseId());
        rev.setPayeeRole(orig.getPayeeRole());
        rev.setPayeeId(orig.getPayeeId());
        rev.setPoolType("REVERSAL_OFFSET");
        rev.setAmount(orig.getAmount().negate());
        rev.setHoldStatus("REVERSAL");
        rev.setReversalOfId(orig.getId());
        rev.setCalcTraceJson(MktV3PersistenceService.toJson(Map.of("reversalReason", String.valueOf(reason), "origId", orig.getId())));
        rev.setCreatedAt(LocalDateTime.now());
        ledgerMapper.insert(rev);
        return rev;
    }

    private int insertLedger(LocalDate bizDate, String month, Long contractId, Long whId,
                             String role, Long payeeId, String poolType, BigDecimal amt, Map<String, BigDecimal> weights) {
        if (amt == null || amt.signum() == 0) return 0;
        V3Entities.CommissionV3Ledger row = new V3Entities.CommissionV3Ledger();
        row.setTenantId(1L);
        row.setBizDate(bizDate);
        row.setSettleMonth(month);
        row.setContractId(contractId);
        row.setWarehouseId(whId);
        row.setPayeeRole(role);
        row.setPayeeId(payeeId == null ? 0L : payeeId);
        row.setPoolType(poolType);
        row.setAmount(amt);
        row.setHoldStatus("HOLD_UNPAID");
        row.setCalcTraceJson(MktV3PersistenceService.toJson(Map.of("weights", weights, "month", month)));
        row.setCreatedAt(LocalDateTime.now());
        return ledgerMapper.insert(row);
    }
}
