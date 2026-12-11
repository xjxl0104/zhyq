package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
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

        // 1. 过滤发货前拦截(cancelled)，保留已发货售后退货(returned)，分别累计真实票数 whRawOrders(池二) 与折算标单 whStdOrders(池一)
        Map<Long, Integer> whStdOrders = new LinkedHashMap<>();
        Map<Long, Integer> whRawOrders = new LinkedHashMap<>();
        int totalStd = 0;
        for (WarehouseDailyShipments ws : warehouseShipments) {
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
        Map<String, BigDecimal> teamWeights = persistenceService.resolveWeightsForContractAndMonth(
                contractId, bizMonth, topology);

        List<V3Entities.ContractSubWarehouse> subConfigs = subWhMapper.selectList(
                new LambdaQueryWrapper<V3Entities.ContractSubWarehouse>()
                        .eq(V3Entities.ContractSubWarehouse::getContractId, contractId));
        Map<Long, V3Entities.ContractSubWarehouse> subMap = new HashMap<>();
        for (V3Entities.ContractSubWarehouse s : subConfigs) subMap.put(s.getWarehouseId(), s);

        BigDecimal sumPool1 = BigDecimal.ZERO;
        BigDecimal sumPool2 = BigDecimal.ZERO;
        int inserted = 0;
        boolean isPublicSea = "PUBLIC_SEA_AD".equalsIgnoreCase(leadSource);
        BigDecimal kSrc = isPublicSea ? new BigDecimal("0.50") : BigDecimal.ONE;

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

            // 分仓池一精确切分（与 V3DualPoolEngine 同构分位守恒）
            BigDecimal p0Pool1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.15")));
            BigDecimal teamRate = spinOffNewP4 ? new BigDecimal("0.65") : new BigDecimal("0.70");
            BigDecimal extTeam1 = V3DualPoolEngine.round2(bWh.multiply(teamRate).multiply(kSrc));
            BigDecimal mentor1 = (spinOffNewP4 && mentorSideActiveThisMonth)
                    ? V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.08")).multiply(kSrc)) : BigDecimal.ZERO;
            BigDecimal butler1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.02")).multiply(kSrc));
            BigDecimal plat1 = V3DualPoolEngine.round2(bWh.subtract(p0Pool1).subtract(extTeam1).subtract(mentor1).subtract(butler1));

            inserted += insertLedger(bizDate, bizMonth, contractId, whId, "P0", p0Id, "BASE_POOL1", p0Pool1, teamWeights);
            inserted += insertLedger(bizDate, bizMonth, contractId, whId, "EXT_TEAM", 0L, "BASE_POOL1", extTeam1, teamWeights);
            if (mentor1.signum() > 0 && ext != null && ext.getMentorP4Id() != null) {
                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "MENTOR_P4", ext.getMentorP4Id(), "BASE_POOL1", mentor1, teamWeights);
            }
            inserted += insertLedger(bizDate, bizMonth, contractId, whId, "INTERNAL_BUTLER", internalOwnerId, "BASE_POOL1", butler1, teamWeights);
            inserted += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BASE_POOL1", plat1, teamWeights);

            if (exWh.signum() > 0) {
                BigDecimal whBonus = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.25")));
                BigDecimal p0Bonus = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.05")));
                BigDecimal directBonus = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.35")));
                boolean hasUpper = !"P4_SOLO".equalsIgnoreCase(topology);
                BigDecimal upperBonus = hasUpper ? V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.10"))) : BigDecimal.ZERO;
                BigDecimal butlerBonus = V3DualPoolEngine.round2(exWh.multiply(new BigDecimal("0.02")));
                BigDecimal platBonus = V3DualPoolEngine.round2(exWh.subtract(whBonus).subtract(p0Bonus).subtract(directBonus).subtract(upperBonus).subtract(butlerBonus));

                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "WAREHOUSE", whId, "BONUS_POOL2", whBonus, teamWeights);
                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "P0", p0Id, "BONUS_POOL2", p0Bonus, teamWeights);
                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "EXT_DIRECT", 0L, "BONUS_POOL2", directBonus, teamWeights);
                if (upperBonus.signum() > 0) {
                    inserted += insertLedger(bizDate, bizMonth, contractId, whId, "EXT_SUPERVISOR", 0L, "BONUS_POOL2", upperBonus, teamWeights);
                }
                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "INTERNAL_BUTLER", internalOwnerId, "BONUS_POOL2", butlerBonus, teamWeights);
                inserted += insertLedger(bizDate, bizMonth, contractId, whId, "PLATFORM_NET", 0L, "BONUS_POOL2", platBonus, teamWeights);
            }
        }
        return new DailyAccrualSummary(contractId, bizDate, totalStd,
                sumPool1.setScale(2, RoundingMode.HALF_UP),
                sumPool2.setScale(2, RoundingMode.HALF_UP),
                inserted, whPool1Map);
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
