package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.entity.MktServiceContract;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.service.MktContractCommissionSnapshotHelper;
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

    @Autowired private com.zhyq.park.crm.mapper.CustomerMapper customerMapper;
    @Autowired private com.zhyq.park.marketing.mapper.MktYunshanDailyVolumeMapper volumeMapper;
    @Autowired private org.springframework.transaction.support.TransactionTemplate transactions;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private record CustomerDay(Long tenantId, Long customerId) {}
    private record ContractShipments(MktServiceContract contract,
                                     Map<Long, Integer> raw,
                                     Map<Long, Integer> standard) {}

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
    private record LedgerDay(Long tenantId, Long contractId, LocalDate date, String month, Map<Long, Integer> raw) {}

    @Transactional
    public DailyAccrualSummary accrueContractDailyShipments(
            Long contractId,
            LocalDate bizDate,
            List<WarehouseDailyShipments> warehouseShipments,
            boolean mentorSideActiveThisMonth
    ) {
        return accrue(contractId, bizDate, warehouseShipments, mentorSideActiveThisMonth, null);
    }

    private DailyAccrualSummary accrue(Long contractId, LocalDate bizDate, List<WarehouseDailyShipments> warehouseShipments,
                                      boolean mentorSideActiveThisMonth, Map<Long, BigDecimal> batchPool1) {
        if (contractId == null || bizDate == null || warehouseShipments == null) {
            throw new BizException("日结计提参数不能为空");
        }
        V3Entities.ContractV3Ext ext = contractExtMapper.selectById(contractId);
        BigDecimal factor = (ext != null && ext.getStdOrderFactor() != null)
                ? ext.getStdOrderFactor() : BigDecimal.ONE;
        String topology = (ext != null && StringUtils.hasText(ext.getChainTopology()))
                ? ext.getChainTopology().trim().toUpperCase(Locale.ROOT) : "P4_P1";
        String leadSource = (ext != null && StringUtils.hasText(ext.getLeadSourceType()))
                ? ext.getLeadSourceType() : "SELF";
        boolean spinOffNewP4 = ext != null && ext.getMentorP4Id() != null && ext.getMentorP4Id() > 0;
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
            if (subConfig != null && !isActiveWarehouse(subConfig, bizDate)) continue;
            if (ws.missingTrackingNo()) {
                continue; // 无真实物流单号不计入有效出库
            }
            // rawShippedOrders 已代表实际揽收有效单（returned 不倒扣，cancelled 已在发货前拦截不计入）
            int validRaw = Math.max(0, ws.rawShippedOrders());
            if (validRaw == 0) continue;
            whRawOrders.merge(ws.warehouseId(), validRaw, Math::addExact);
        }
        for (var entry : whRawOrders.entrySet()) {
            int stdCnt = V3DualPoolEngine.calcConvertedOrders(entry.getValue(), factor);
            whStdOrders.put(entry.getKey(), stdCnt);
            totalStd = Math.addExact(totalStd, stdCnt);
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
        Map<Long, BigDecimal> whPool1Map = batchPool1 != null ? batchPool1 : V3DualPoolEngine.allocateMultiWarehousePool1(whStdOrders);
        String bizMonth = YearMonth.from(bizDate).toString();
        var day = new LedgerDay(ext != null && ext.getTenantId() != null ? ext.getTenantId() : 1L, contractId, bizDate, bizMonth, whRawOrders);
        if (whStdOrders.isEmpty()) return new DailyAccrualSummary(contractId, bizDate, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, Map.of());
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
            BigDecimal delta = (subCfg != null && subCfg.getFixedDelta() != null && subCfg.getFixedDelta().signum() >= 0)
                    ? subCfg.getFixedDelta()
                    : dealPrice.subtract(stdPrice).max(BigDecimal.ZERO);
            int vRawWh = whRawOrders.getOrDefault(whId, vWh);
            BigDecimal exWh = V3DualPoolEngine.round2(delta.multiply(BigDecimal.valueOf(vRawWh)));
            sumPool2 = sumPool2.add(exWh);

            if (isDirectOrScatter) {
                inserted += accrueDirectOrScatterForWarehouse(
                        day, whId, p0Id, topology, isPublicSea, bWh, exWh, chainPayees, teamWeights);
            } else {
                // 外部 8 种形态：分仓池一精确切分（与 V3DualPoolEngine 同构分位守恒）
                BigDecimal p0Pool1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.15")));
                BigDecimal teamRate = spinOffNewP4 ? new BigDecimal("0.65") : new BigDecimal("0.70");
                BigDecimal extTeam1 = V3DualPoolEngine.round2(bWh.multiply(teamRate).multiply(kSrc));
                BigDecimal mentor1 = (spinOffNewP4 && mentorSideActiveThisMonth)
                        ? V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.08")).multiply(kSrc)) : BigDecimal.ZERO;
                BigDecimal butler1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.02")).multiply(kSrc));
                BigDecimal plat1 = V3DualPoolEngine.round2(bWh.subtract(p0Pool1).subtract(extTeam1).subtract(mentor1).subtract(butler1));

                inserted += insertLedger(day, whId, "P0", p0Id, "BASE_POOL1", p0Pool1, teamWeights);
                inserted += insertExternalTeamPool1Split(day, whId, extTeam1, teamWeights, chainPayees);
                if (mentor1.signum() > 0 && ext != null && ext.getMentorP4Id() != null) {
                    inserted += insertLedger(day, whId, "MENTOR_P4", ext.getMentorP4Id(), "BASE_POOL1", mentor1, teamWeights);
                }
                inserted += insertButler(day, whId, internalOwnerId, chainPayees.get("DIRECT_M"), "BASE_POOL1", butler1, teamWeights);
                inserted += insertLedger(day, whId, "PLATFORM_NET", 0L, "BASE_POOL1", plat1, teamWeights);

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

                    inserted += insertLedger(day, whId, "WAREHOUSE", whId, "BONUS_POOL2", whBonus, teamWeights);
                    inserted += insertLedger(day, whId, "P0", p0Id, "BONUS_POOL2", p0Bonus, teamWeights);
                    inserted += insertLedger(day, whId, "EXT_DIRECT", directPayeeId, "BONUS_POOL2", directBonus, teamWeights);
                    if (upperBonus.signum() > 0) {
                        inserted += insertLedger(day, whId, "EXT_SUPERVISOR", supervisorPayeeId, "BONUS_POOL2", upperBonus, teamWeights);
                    }
                    inserted += insertButler(day, whId, internalOwnerId, chainPayees.get("DIRECT_M"), "BONUS_POOL2", butlerBonus, teamWeights);
                    inserted += insertLedger(day, whId, "PLATFORM_NET", 0L, "BONUS_POOL2", platBonus, teamWeights);
                }
            }
        }
        return new DailyAccrualSummary(contractId, bizDate, totalStd,
                sumPool1.setScale(2, RoundingMode.HALF_UP),
                sumPool2.setScale(2, RoundingMode.HALF_UP),
                inserted, whPool1Map);
    }

    /** 每日按租户及签约客户汇总。单个客户的全部合同在同一事务内更新。 */
    public Map<String, Object> runDailyAccrualBatch(LocalDate bizDate) {
        Objects.requireNonNull(bizDate, "bizDate");
        var extById = new HashMap<Long, V3Entities.ContractV3Ext>();
        contractExtMapper.selectList(null).forEach(ext -> extById.put(ext.getContractId(), ext));
        Map<CustomerDay, List<MktServiceContract>> groups = new LinkedHashMap<>();
        if (!extById.isEmpty()) {
            for (var contract : serviceContractMapper.selectList(new LambdaQueryWrapper<MktServiceContract>()
                    .in(MktServiceContract::getId, extById.keySet()).eq(MktServiceContract::getSignMode, 1)
                    .in(MktServiceContract::getStatus, 4, 5, 6, 7, 8)
                    .le(MktServiceContract::getStartDate, bizDate).ge(MktServiceContract::getEndDate, bizDate)
                    .lt(MktServiceContract::getEffectiveAt, bizDate.plusDays(1).atStartOfDay())
                    .lt(MktServiceContract::getSignedAt, bizDate.plusDays(1).atStartOfDay())
                    .orderByAsc(MktServiceContract::getId))) {
                var key = new CustomerDay(contract.getTenantId(), contract.getCustomerId());
                groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(contract);
            }
        }
        int processed = 0, skipped = 0, totalRows = 0;
        for (var entry : groups.entrySet()) {
            var key = entry.getKey();
            try {
                totalRows += Objects.requireNonNull(transactions.execute(status -> {
                    var owner = customerMapper.selectForUpdate(key.customerId());
                    if (owner == null || !Objects.equals(owner.getTenantId(), key.tenantId())) {
                        throw new BizException("日结客户归属无法确认");
                    }
                    return accrueCustomerDay(key, entry.getValue(), extById, bizDate);
                }));
                processed += entry.getValue().size();
            } catch (org.springframework.dao.DataAccessException | BizException ex) {
                skipped += entry.getValue().size();
                log.warn("[mkt-v3-daily] 租户 {} 客户 {} 日结 {} 未写入: {}", key.tenantId(), key.customerId(), bizDate, ex.getMessage());
            }
        }
        return Map.of("bizDate", bizDate, "contractsProcessed", processed,
                "contractsSkipped", skipped, "totalLedgerRows", totalRows);
    }

    private int accrueCustomerDay(CustomerDay key, List<MktServiceContract> contracts,
                                  Map<Long, V3Entities.ContractV3Ext> extensions, LocalDate date) {
        var snapshots = volumeMapper.selectList(new LambdaQueryWrapper<com.zhyq.park.marketing.entity.MktYunshanDailyVolume>()
                .eq(com.zhyq.park.marketing.entity.MktYunshanDailyVolume::getTenantId, key.tenantId())
                .eq(com.zhyq.park.marketing.entity.MktYunshanDailyVolume::getCustomerId, key.customerId())
                .eq(com.zhyq.park.marketing.entity.MktYunshanDailyVolume::getStatDate, date));
        Map<Long, Integer> yunshan = new HashMap<>();
        for (var snapshot : snapshots) {
            if (snapshot.getWarehouseId() != null && snapshot.getConsignNum() != null && snapshot.getConsignNum() >= 0) {
                yunshan.merge(snapshot.getWarehouseId(), Math.toIntExact(snapshot.getConsignNum()), Math::addExact);
            }
        }
        List<ContractShipments> inputs = new ArrayList<>();
        Map<Long, Integer> customerStandard = new TreeMap<>();
        for (var contract : contracts) {
            var ext = extensions.get(contract.getId());
            if (!Objects.equals(key.tenantId(), ext.getTenantId())) throw new BizException("合同计提配置租户不一致");
            var configs = subWhMapper.selectList(new LambdaQueryWrapper<V3Entities.ContractSubWarehouse>()
                    .eq(V3Entities.ContractSubWarehouse::getContractId, contract.getId())
                    .eq(V3Entities.ContractSubWarehouse::getTenantId, key.tenantId()));
            Map<Long, V3Entities.ContractSubWarehouse> wh = new HashMap<>();
            Set<Long> relevant = new HashSet<>();
            relevant.add(contract.getWarehouseId());
            for (var config : configs) {
                if (isActiveWarehouse(config, date)) {
                    wh.put(config.getWarehouseId(), config);
                    relevant.add(config.getWarehouseId());
                }
            }
            Map<Long, Integer> raw = new TreeMap<>();
            var orders = referralOrderMapper.selectList(new LambdaQueryWrapper<MktReferralOrder>()
                    .eq(MktReferralOrder::getTenantId, key.tenantId()).eq(MktReferralOrder::getCustomerId, key.customerId())
                    .eq(MktReferralOrder::getSourceId, contract.getId()).eq(MktReferralOrder::getSourceType, 2)
                    .in(MktReferralOrder::getStatus, 2, 3).ge(MktReferralOrder::getEventTime, date.atStartOfDay())
                    .lt(MktReferralOrder::getEventTime, date.plusDays(1).atStartOfDay()));
            for (var order : orders) {
                Long warehouse = order.getWarehouseId() != null ? order.getWarehouseId() : contract.getWarehouseId();
                if (!relevant.contains(warehouse) || !isShipmentEvidence(order)) continue;
                int qty = order.getCommissionOrderCount() == null ? 1 : order.getCommissionOrderCount();
                if (qty > 0) raw.merge(warehouse, qty, Math::addExact);
            }
            for (Long warehouse : relevant) {
                var config = wh.get(warehouse);
                if (yunshan.containsKey(warehouse)
                        && (config == null || !config.getEffectiveAt().isAfter(date.atStartOfDay()))) {
                    raw.put(warehouse, yunshan.get(warehouse));
                }
            }
            Map<Long, Integer> standard = new TreeMap<>();
            for (var shipment : raw.entrySet()) {
                if (shipment.getValue() == 0) continue;
                Long warehouse = shipment.getKey();
                if (!wh.containsKey(warehouse)) throw new BizException("有出库的仓缺少已批准的锁价快照，合同 " + contract.getId() + " 仓 " + warehouse);
                if (customerStandard.containsKey(warehouse)) throw new BizException("同一客户同日同仓有多份计提合同，请核对归属");
                int units = V3DualPoolEngine.calcConvertedOrders(shipment.getValue(), ext.getStdOrderFactor());
                standard.put(warehouse, units);
                customerStandard.put(warehouse, units);
            }
            inputs.add(new ContractShipments(contract, raw, standard));
        }
        var byWarehouse = V3DualPoolEngine.allocateMultiWarehousePool1(customerStandard);
        int rows = 0;
        for (var input : inputs) {
            var whRows = input.raw().entrySet().stream()
                    .map(e -> new WarehouseDailyShipments(e.getKey(), e.getValue(), 0, 0, false)).toList();
            Map<Long, BigDecimal> pool1 = new LinkedHashMap<>();
            input.standard().keySet().forEach(wh -> pool1.put(wh, byWarehouse.get(wh)));
            Long id = input.contract().getId();
            rows += accrue(id, date, whRows, isMentorP4ActiveInMonth(id, date), pool1).ledgerRowsInserted();
        }
        return rows;
    }

    private static boolean isShipmentEvidence(MktReferralOrder order) {
        if (order.getSourceNo() != null && order.getSourceNo().startsWith("YS-")) {
            return Integer.valueOf(2).equals(order.getStatus());
        }
        // 已发货后退款仍有原揽收票数。发货前取消没有有效出库行。
        return StringUtils.hasText(order.getLogisticsNo());
    }

    private static boolean isActiveWarehouse(V3Entities.ContractSubWarehouse config, LocalDate date) {
        return "ACTIVE".equals(config.getSubStatus()) && Integer.valueOf(1).equals(config.getLowPriceApproved())
                && config.getEffectiveAt() != null && !config.getEffectiveAt().toLocalDate().isAfter(date);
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
        return Set.of("DIRECT_SOLO", "DIRECT_M_SOLO", "DIRECT_PUBLIC_SEA", "SCATTER_P1").contains(t);
    }

    private int accrueDirectOrScatterForWarehouse(
            LedgerDay day, Long whId, Long p0Id, String topology, boolean systemLead,
            BigDecimal bWh, BigDecimal exWh, Map<String, Long> payees, Map<String, BigDecimal> weights) {
        boolean managerSolo = "DIRECT_M_SOLO".equals(topology);
        var scenario = "SCATTER_P1".equals(topology) ? V3DualPoolEngine.DirectScenario.COACH_SCATTER_P1
                : systemLead ? V3DualPoolEngine.DirectScenario.SYS_20 : V3DualPoolEngine.DirectScenario.GROUND_40;
        Long partner = payees.get("PARTNER");
        Long d = payees.get("DIRECT_D");
        Long m = payees.get("DIRECT_M");
        if (managerSolo && !Objects.equals(m, partner)) throw new BizException("直营经理本人直拓的收款人与签约拓客人不一致");
        var shares = V3DualPoolEngine.splitDirectPools(scenario, bWh, exWh, m != null, managerSolo);
        int rows = insertLedger(day, whId, "P0", p0Id, "BASE_POOL1", shares.p0Base(), weights);
        rows += insertLedger(day, whId, "DIRECT_D", d, "BASE_POOL1", shares.dBase(), weights);
        rows += insertLedger(day, whId, "DIRECT_M", m, "BASE_POOL1", shares.mBase(), weights);
        rows += insertLedger(day, whId, "SCATTER_P1", partner, "BASE_POOL1", shares.p1Base(), weights);
        rows += insertLedger(day, whId, "PLATFORM_NET", 0L, "BASE_POOL1", shares.platformBase(), weights);
        rows += insertLedger(day, whId, "WAREHOUSE", whId, "BONUS_POOL2", shares.warehouseBonus(), weights);
        rows += insertLedger(day, whId, "P0", p0Id, "BONUS_POOL2", shares.p0Bonus(), weights);
        rows += insertLedger(day, whId, "DIRECT_D", d, "BONUS_POOL2", shares.dBonus(), weights);
        rows += insertLedger(day, whId, "DIRECT_M", m, "BONUS_POOL2", shares.mBonus(), weights);
        rows += insertLedger(day, whId, "SCATTER_P1", partner, "BONUS_POOL2", shares.p1Bonus(), weights);
        rows += insertLedger(day, whId, "PLATFORM_NET", 0L, "BONUS_POOL2", shares.platformBonus(), weights);
        return rows;
    }

    /**
     * 生产态按 teamWeights 将外部团队池一精准拆账至真实 P1~P4 个人账户（尾差归最后一个角色，保证分位守恒）；
     * 未注入合同/伙伴表（如存量隔离单测）时安全回退为 EXT_TEAM 汇总行。
     */
    private int insertExternalTeamPool1Split(
            LedgerDay day, Long whId,
            BigDecimal extTeam1, Map<String, BigDecimal> teamWeights, Map<String, Long> chainPayees
    ) {
        if (extTeam1 == null || extTeam1.signum() == 0) return 0;
        if (chainPayees.isEmpty() || teamWeights == null || teamWeights.isEmpty()) {
            return insertLedger(day, whId, "EXT_TEAM", 0L, "BASE_POOL1", extTeam1, teamWeights);
        }
        BigDecimal remaining = extTeam1;
        int rows = 0;
        for (var entry : new TreeMap<>(teamWeights).entrySet()) {
            String role = entry.getKey().toUpperCase(Locale.ROOT);
            if ("P4".equals(role)) continue;
            BigDecimal amount = V3DualPoolEngine.round2(extTeam1.multiply(entry.getValue()).movePointLeft(2)).min(remaining);
            remaining = remaining.subtract(amount);
            rows += insertLedger(day, whId, "EXT_" + role, chainPayees.get(role), "BASE_POOL1", amount, teamWeights);
        }
        rows += insertLedger(day, whId, "EXT_P4", chainPayees.get("P4"), "BASE_POOL1", remaining, teamWeights);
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
        var snapshot = MktContractCommissionSnapshotHelper.fromJson(c.getCommissionChainSnapshot());
        if (snapshot != null && snapshot.chain() != null) {
            for (var member : snapshot.chain()) {
                if (member.promoterId() != null && StringUtils.hasText(member.positionCode())) {
                    map.putIfAbsent(member.positionCode().toUpperCase(Locale.ROOT), member.promoterId());
                }
            }
        }
        Long curId = c.getPartnerId();
        int guard = 0;
        while (curId != null && guard++ < 16) {
            MktPromoter p = promoterMapper.selectById(curId);
            if (p == null || !Objects.equals(c.getTenantId(), p.getTenantId())) break;
            if (snapshot == null && StringUtils.hasText(p.getPositionCode())) {
                map.putIfAbsent(p.getPositionCode().trim().toUpperCase(Locale.ROOT), p.getId());
            }
            if (trackExtMapper != null) {
                V3Entities.PromoterTrackExt tExt = trackExtMapper.selectById(p.getId());
                if (tExt != null && Objects.equals(c.getTenantId(), tExt.getTenantId())) {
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
        if (dId != null && trackExtMapper != null && !map.containsKey("DIRECT_M")) {
            MktPromoter dProm = promoterMapper.selectById(dId);
            if (dProm != null && dProm.getParentId() != null) {
                var manager = trackExtMapper.selectById(dProm.getParentId());
                if (manager != null && Objects.equals(c.getTenantId(), manager.getTenantId()) && "INT_M".equals(manager.getStaffTrack())) {
                    map.put("DIRECT_M", dProm.getParentId());
                }
            }
        }
        return map;
    }

    /** 第七、八章：15 号 24:00 确认终端货主实收到账后，将该合同当月 HOLD_UNPAID 流水批量穿透解冻为 CUSTOMER_PAID。 */
    private record WarehouseDay(Long warehouseId, LocalDate date) {}

    public Map<String, Object> releaseConfirmedMonth(String settleMonth) {
        var month = YearMonth.parse(settleMonth);
        var pending = ledgerMapper.selectList(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .select(V3Entities.CommissionV3Ledger::getContractId)
                .eq(V3Entities.CommissionV3Ledger::getSettleMonth, month.toString())
                .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID")
                .groupBy(V3Entities.CommissionV3Ledger::getContractId));
        int released = 0, held = 0;
        for (var row : pending) {
            try {
                int count = Objects.requireNonNull(transactions.execute(status ->
                        releasePaidLedgerForContractMonth(row.getContractId(), month.toString())));
                released += count;
                if (count == 0) held++;
            } catch (BizException ex) {
                held++;
                log.warn("[mkt-v3-receipt] 合同 {} 月份 {} 未解冻: {}", row.getContractId(), settleMonth, ex.getMessage());
            }
        }
        return Map.of("settleMonth", month.toString(), "releasedRows", released, "heldContracts", held);
    }

    @Transactional
    public int releasePaidLedgerForContractMonth(Long contractId, String settleMonth) {
        if (customerMapper != null) {
            var contract = serviceContractMapper.selectById(contractId);
            var customer = contract == null ? null : customerMapper.selectForUpdate(contract.getCustomerId());
            if (customer == null || !Objects.equals(customer.getTenantId(), contract.getTenantId())) throw new BizException("无法确认合同收款归属");
            if (!confirmedReceiptsCoverLedger(contract, YearMonth.parse(settleMonth))) return 0;
        }
        return ledgerMapper.update(null, new LambdaUpdateWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getContractId, contractId)
                .eq(V3Entities.CommissionV3Ledger::getSettleMonth, settleMonth)
                .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID")
                .set(V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID"));
    }

    boolean confirmedReceiptsCoverLedger(MktServiceContract contract, YearMonth month) {
        var pending = ledgerMapper.selectList(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getTenantId, contract.getTenantId())
                .eq(V3Entities.CommissionV3Ledger::getContractId, contract.getId())
                .eq(V3Entities.CommissionV3Ledger::getSettleMonth, month.toString())
                .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID"));
        if (pending.isEmpty()) return false;
        Map<WarehouseDay, Long> expected = new HashMap<>();
        for (var row : pending) {
            int raw;
            try {
                raw = objectMapper.readTree(row.getCalcTraceJson()).path("rawTickets").asInt(0);
            } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException ex) {
                return false;
            }
            if (raw <= 0) return false;
            var key = new WarehouseDay(row.getWarehouseId(), row.getBizDate());
            Long previous = expected.putIfAbsent(key, (long) raw);
            if (previous != null && previous != raw) return false;
        }
        Map<WarehouseDay, Long> received = jdbc.query("""
                SELECT warehouse_id, biz_date, SUM(tickets) AS tickets, SUM(received_tickets) AS received_tickets
                FROM (
                  SELECT o.warehouse_id, DATE(o.event_time) AS biz_date,
                    COALESCE(o.commission_order_count, 1) AS tickets,
                    CASE WHEN EXISTS (SELECT 1 FROM crm_service_fee_bill_line l
                      JOIN crm_service_fee_bill b ON b.id=l.bill_id AND b.tenant_id=l.tenant_id AND b.deleted=0
                      WHERE l.tenant_id=o.tenant_id AND l.deleted=0 AND l.referral_order_id=o.id AND l.source_type=2
                        AND b.contract_id=o.source_id AND b.warehouse_id=o.warehouse_id AND b.status=4
                        AND b.amount>0 AND b.received_at IS NOT NULL
                        AND NULLIF(TRIM(b.receipt_no),'') IS NOT NULL AND NULLIF(TRIM(b.receipt_proof),'') IS NOT NULL
                        AND DATE(o.event_time) BETWEEN b.period_start AND b.period_end)
                    THEN COALESCE(o.commission_order_count, 1) ELSE 0 END AS received_tickets
                  FROM crm_referral_order o
                  WHERE o.tenant_id=? AND o.source_id=? AND o.customer_id=? AND o.source_type=2 AND o.status=2 AND o.deleted=0
                    AND o.event_time>=? AND o.event_time<?
                    AND (o.source_no LIKE 'YS-%' OR NULLIF(TRIM(o.logistics_no),'') IS NOT NULL)
                ) orders
                GROUP BY warehouse_id, biz_date
                """, result -> {
            Map<WarehouseDay, Long> counts = new HashMap<>();
            while (result.next()) {
                long tickets = result.getLong("tickets");
                if (tickets != result.getLong("received_tickets")) return Map.<WarehouseDay, Long>of();
                counts.put(new WarehouseDay(result.getLong("warehouse_id"), result.getDate("biz_date").toLocalDate()), tickets);
            }
            return counts;
        }, contract.getTenantId(), contract.getId(), contract.getCustomerId(), month.atDay(1).atStartOfDay(),
                month.plusMonths(1).atDay(1).atStartOfDay());
        return expected.equals(received);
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

    private int insertButler(LedgerDay day, Long warehouse, Long owner, Long manager, String pool,
                             BigDecimal amount, Map<String, BigDecimal> weights) {
        if (amount.signum() == 0 || serviceContractMapper == null) {
            return insertLedger(day, warehouse, "INTERNAL_BUTLER", owner, pool, amount, weights);
        }
        var staff = requireInternalTrack(day.tenantId(), owner);
        if ("INT_M".equals(staff.getStaffTrack())) {
            return insertLedger(day, warehouse, "INTERNAL_BUTLER", owner, pool, amount, weights);
        }
        if (!StringUtils.hasText(staff.getDirectGrade())) throw new BizException("外部归口协管缺少直营职级");
        V3DirectKpiAndHrEngine.assertQualifiedButlerAssistantD3Plus(staff.getDirectGrade());
        var managerTrack = requireInternalTrack(day.tenantId(), manager);
        if (!"INT_M".equals(managerTrack.getStaffTrack())) throw new BizException("外部归口协管缺少直属经理");
        BigDecimal d = V3DualPoolEngine.round2(amount.multiply(new BigDecimal("0.75")));
        return insertLedger(day, warehouse, "INTERNAL_BUTLER", owner, pool, d, weights)
                + insertLedger(day, warehouse, "INTERNAL_BUTLER", manager, pool, amount.subtract(d), weights);
    }

    private V3Entities.PromoterTrackExt requireInternalTrack(Long tenant, Long id) {
        var staff = id == null || id <= 0 ? null : trackExtMapper.selectById(id);
        if (staff == null || !Objects.equals(tenant, staff.getTenantId())
                || !Set.of("INT_D", "INT_M").contains(String.valueOf(staff.getStaffTrack()))) {
            throw new BizException("收款人缺少同租户直营身份");
        }
        return staff;
    }

    private int insertLedger(LedgerDay day, Long whId,
                             String role, Long payeeId, String poolType, BigDecimal amt, Map<String, BigDecimal> weights) {
        if (amt == null || amt.signum() == 0) return 0;
        if (amt.signum() < 0) throw new BizException("双池正向分账出现负金额，合同 " + day.contractId());
        V3Entities.CommissionV3Ledger row = new V3Entities.CommissionV3Ledger();
        row.setTenantId(day.tenantId());
        row.setBizDate(day.date());
        row.setSettleMonth(day.month());
        row.setContractId(day.contractId());
        row.setWarehouseId(whId);
        row.setPayeeRole(role);
        if (serviceContractMapper != null && !"PLATFORM_NET".equals(role) && (payeeId == null || payeeId <= 0)) {
            throw new BizException("缺少真实收款人，合同 " + day.contractId() + " 仓 " + whId + " 岗位 " + role);
        }
        if (serviceContractMapper != null && !"PLATFORM_NET".equals(role) && !"WAREHOUSE".equals(role)) {
            var payee = promoterMapper.selectById(payeeId);
            if (payee == null || !Objects.equals(day.tenantId(), payee.getTenantId())) {
                throw new BizException("收款人不存在或租户不一致，合同 " + day.contractId() + " 岗位 " + role);
            }
            if ("DIRECT_D".equals(role) || "DIRECT_M".equals(role)) {
                var track = requireInternalTrack(day.tenantId(), payeeId);
                String expected = "DIRECT_D".equals(role) ? "INT_D" : "INT_M";
                if (!expected.equals(track.getStaffTrack())) throw new BizException("直营收款人岗位与账单不符");
            }
        }
        row.setPayeeId(payeeId == null ? 0L : payeeId);
        row.setPoolType(poolType);
        row.setAmount(amt);
        row.setHoldStatus("HOLD_UNPAID");
        row.setCalcTraceJson(MktV3PersistenceService.toJson(Map.of("weights", weights, "month", day.month(), "rawTickets", day.raw().getOrDefault(whId, 0))));
        row.setCreatedAt(LocalDateTime.now());
        return ledgerMapper.insert(row);
    }
}
