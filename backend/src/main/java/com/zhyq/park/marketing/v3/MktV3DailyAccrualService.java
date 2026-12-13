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
    /** 账本切账日；仅切账日当天及之后的流水可被实收解冻。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.ledger-cutover-date:}")
    private String ledgerCutoverDate;
    /** 自拓自接防套利开关：默认关闭。关闭时即使绑定已登记自拓自接，日结仍按常规分账。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.self-warehouse-guard-enabled:false}")
    private boolean selfWarehouseGuardEnabled;
    /**
     * 出库单、票、件分口径开关：默认关闭。开启后 ERP 逐单出库的单数记 1、票数取包裹数（池一按单折算、池二按票核算）；
     * 关闭时单数与票数都取计佣单量，与历史行为一致。
     */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.ticket-basis-enabled:false}")
    private boolean ticketBasisEnabled;

    private record CustomerDay(Long tenantId, Long customerId) {}
    private record ContractShipments(MktServiceContract contract,
                                     Map<Long, Integer> raw,
                                     Map<Long, Integer> tickets,
                                     Map<Long, Integer> standard) {}

    public record WarehouseDailyShipments(
            Long warehouseId,
            int rawShippedOrders,
            int cancelledBeforeShipOrders,
            int returnedAfterShipOrders,
            boolean missingTrackingNo,
            int shippedTickets
    ) {
        /** 票数与单数相同时的简写。 */
        public WarehouseDailyShipments(Long warehouseId, int rawShippedOrders, int cancelledBeforeShipOrders,
                                       int returnedAfterShipOrders, boolean missingTrackingNo) {
            this(warehouseId, rawShippedOrders, cancelledBeforeShipOrders, returnedAfterShipOrders, missingTrackingNo,
                    rawShippedOrders);
        }
    }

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
    record WarehouseReplay(Long contractId, Long warehouseId, int raw, BigDecimal factor, BigDecimal delta, Long p0Id,
                           String topology, boolean systemLead, Long mentorId, boolean mentorActive, Long internalOwnerId,
                           boolean assistedButler, Map<String, Long> payees, Map<String, BigDecimal> weights,
                           boolean selfWarehouse, Integer tickets) {
        /** 兼容未登记自拓自接的常规场景；退款重放读取的旧快照缺少该字段时同样按否处理。 */
        public WarehouseReplay(Long contractId, Long warehouseId, int raw, BigDecimal factor, BigDecimal delta, Long p0Id,
                               String topology, boolean systemLead, Long mentorId, boolean mentorActive, Long internalOwnerId,
                               boolean assistedButler, Map<String, Long> payees, Map<String, BigDecimal> weights) {
            this(contractId, warehouseId, raw, factor, delta, p0Id, topology, systemLead, mentorId, mentorActive,
                    internalOwnerId, assistedButler, payees, weights, false, null);
        }

        public WarehouseReplay(Long contractId, Long warehouseId, int raw, BigDecimal factor, BigDecimal delta, Long p0Id,
                               String topology, boolean systemLead, Long mentorId, boolean mentorActive, Long internalOwnerId,
                               boolean assistedButler, Map<String, Long> payees, Map<String, BigDecimal> weights,
                               boolean selfWarehouse) {
            this(contractId, warehouseId, raw, factor, delta, p0Id, topology, systemLead, mentorId, mentorActive,
                    internalOwnerId, assistedButler, payees, weights, selfWarehouse, null);
        }

        /** 池二核算票数；分口径之前的快照没有票数，票数与单数相同。 */
        public int effectiveTickets() {
            return tickets == null ? raw : tickets;
        }
    }

    record ReplayLine(Long contractId, Long warehouseId, String role, Long payeeId, String pool, BigDecimal amount) {}

    private record LedgerDay(Long tenantId, Long contractId, LocalDate date, String month, Map<Long, Integer> raw,
                             WarehouseReplay snapshot, List<ReplayLine> replay, Map<String, Object> trace) {}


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
        Long internalOwnerId = ext != null && ext.getInternalOwnerId() != null ? ext.getInternalOwnerId() : 0L;

        List<V3Entities.ContractSubWarehouse> subConfigs = subWhMapper.selectList(
                new LambdaQueryWrapper<V3Entities.ContractSubWarehouse>()
                        .eq(V3Entities.ContractSubWarehouse::getContractId, contractId));
        Map<Long, V3Entities.ContractSubWarehouse> subMap = new HashMap<>();
        for (V3Entities.ContractSubWarehouse s : subConfigs) subMap.put(s.getWarehouseId(), s);

        // 1. 过滤发货前拦截(cancelled)，保留已发货售后退货(returned)，分别累计真实票数 whRawOrders(池二) 与折算标单 whStdOrders(池一)
        Map<Long, Integer> whStdOrders = new LinkedHashMap<>();
        Map<Long, Integer> whRawOrders = new LinkedHashMap<>();
        Map<Long, Integer> whTickets = new LinkedHashMap<>();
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
            // 票数是池二的核算基数，一单多票时票数多于单数；开关关闭时票数与单数相同。
            // 票数少于单数说明取数有误，不估算，直接拒绝
            int tickets = ticketBasisEnabled ? ws.shippedTickets() : validRaw;
            if (tickets < validRaw) throw new BizException("出库票数少于出库单数，合同 " + contractId + " 仓 " + ws.warehouseId());
            whTickets.merge(ws.warehouseId(), tickets, Math::addExact);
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

            // V3.1 CHG-01：优先取方案 A 锁定的分仓固定溢价 fixed_delta，且池二严格按真实出库票数 vTickets 核算（防大件穿仓）
            BigDecimal delta = (subCfg != null && subCfg.getFixedDelta() != null && subCfg.getFixedDelta().signum() >= 0)
                    ? subCfg.getFixedDelta()
                    : dealPrice.subtract(stdPrice).max(BigDecimal.ZERO);
            int vRawWh = whRawOrders.getOrDefault(whId, vWh);
            int vTickets = whTickets.getOrDefault(whId, vRawWh);
            BigDecimal exWh = V3DualPoolEngine.round2(delta.multiply(BigDecimal.valueOf(vTickets)));
            sumPool2 = sumPool2.add(exWh);

            Long mentor = ext == null ? null : ext.getMentorP4Id();
            boolean assisted = !isDirectOrScatter && resolveAssistedButler(ext, internalOwnerId, chainPayees.get("DIRECT_M"));
            var rules = new WarehouseReplay(contractId, whId, vRawWh, factor, delta, p0Id, topology, isPublicSea,
                    mentor, mentorSideActiveThisMonth, internalOwnerId, assisted, chainPayees, teamWeights,
                    isSelfWarehouse(subCfg, selfWarehouseGuardEnabled), vTickets);
            Long tenant = ext != null && ext.getTenantId() != null ? ext.getTenantId() : 1L;
            var day = new LedgerDay(tenant, contractId, bizDate, bizMonth, whRawOrders, rules, null, new LinkedHashMap<>());
            day.trace().put("shippedTickets", vTickets);
            day.trace().put("ticketBasis", ticketBasisEnabled ? TicketBasis.PACKAGE : TicketBasis.LEGACY);
            inserted += splitWarehouse(day, rules, bWh, exWh);
        }
        return new DailyAccrualSummary(contractId, bizDate, totalStd,
                sumPool1.setScale(2, RoundingMode.HALF_UP),
                sumPool2.setScale(2, RoundingMode.HALF_UP),
                inserted, whPool1Map);
    }

    private int splitWarehouse(LedgerDay day, WarehouseReplay rules, BigDecimal bWh, BigDecimal exWh) {
        Long whId = rules.warehouseId();
        String topology = rules.topology();
        var chainPayees = rules.payees();
        var teamWeights = rules.weights();
        boolean spinOffNewP4 = rules.mentorId() != null && rules.mentorId() > 0;
        BigDecimal kSrc = rules.systemLead() ? new BigDecimal("0.50") : BigDecimal.ONE;
        int inserted = 0;
        if (isDirectOrScatterTopology(rules.topology())) {
            return accrueDirectOrScatterForWarehouse(
                    day, whId, rules.p0Id(), topology, rules.systemLead(), bWh, exWh, chainPayees, teamWeights);
        }
        // 外部 8 种形态：分仓池一精确切分（与 V3DualPoolEngine 同构分位守恒）
        BigDecimal p0Pool1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.15")));
        BigDecimal teamRate = spinOffNewP4 ? new BigDecimal("0.65") : new BigDecimal("0.70");
        BigDecimal extTeam1 = V3DualPoolEngine.round2(bWh.multiply(teamRate).multiply(kSrc));
        BigDecimal mentor1 = (spinOffNewP4 && rules.mentorActive())
                ? V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.08")).multiply(kSrc)) : BigDecimal.ZERO;
        BigDecimal butler1 = V3DualPoolEngine.round2(bWh.multiply(new BigDecimal("0.02")).multiply(kSrc));
        BigDecimal plat1 = V3DualPoolEngine.round2(bWh.subtract(p0Pool1).subtract(extTeam1).subtract(mentor1).subtract(butler1));
        if (rules.selfWarehouse()) {
            // 自拓自接：外部团队池、孵化池与归口津贴不发给开发商一侧，全部归平台净额；仅保留 P0 的 15%
            BigDecimal zeroed = extTeam1.add(mentor1).add(butler1);
            extTeam1 = BigDecimal.ZERO;
            mentor1 = BigDecimal.ZERO;
            butler1 = BigDecimal.ZERO;
            plat1 = V3DualPoolEngine.round2(bWh.subtract(p0Pool1));
            day.trace().put("selfWarehouseZeroedPool1", zeroed);
        }

        inserted += insertLedger(day, whId, "P0", rules.p0Id(), "BASE_POOL1", p0Pool1, teamWeights);
        inserted += insertExternalTeamPool1Split(day, whId, extTeam1, teamWeights, chainPayees);
        if (mentor1.signum() > 0) {
            inserted += insertLedger(day, whId, "MENTOR_P4", rules.mentorId(), "BASE_POOL1", mentor1, teamWeights);
        }
        inserted += insertButler(day, whId, rules, "BASE_POOL1", butler1, teamWeights);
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
            if (rules.selfWarehouse()) {
                // 自拓自接：直拓 35%、上级 10% 与管家 2% 不发给开发商一侧，归平台净额；仓保留 25%Δ，P0 保留 5%Δ
                day.trace().put("selfWarehouseZeroedPool2", directBonus.add(upperBonus).add(butlerBonus));
                directBonus = BigDecimal.ZERO;
                upperBonus = BigDecimal.ZERO;
                butlerBonus = BigDecimal.ZERO;
                platBonus = V3DualPoolEngine.round2(exWh.subtract(whBonus).subtract(p0Bonus));
            }

            Long directPayeeId = chainPayees.getOrDefault("PARTNER", 0L);
            Long supervisorPayeeId = hasUpper ? chainPayees.getOrDefault(supervisorRole, 0L) : 0L;

            inserted += insertLedger(day, whId, "WAREHOUSE", whId, "BONUS_POOL2", whBonus, teamWeights);
            inserted += insertLedger(day, whId, "P0", rules.p0Id(), "BONUS_POOL2", p0Bonus, teamWeights);
            inserted += insertLedger(day, whId, "EXT_DIRECT", directPayeeId, "BONUS_POOL2", directBonus, teamWeights);
            if (upperBonus.signum() > 0) {
                inserted += insertLedger(day, whId, "EXT_SUPERVISOR", supervisorPayeeId, "BONUS_POOL2", upperBonus, teamWeights);
            }
            inserted += insertButler(day, whId, rules, "BONUS_POOL2", butlerBonus, teamWeights);
            inserted += insertLedger(day, whId, "PLATFORM_NET", 0L, "BONUS_POOL2", platBonus, teamWeights);
        }

        return inserted;
    }

    List<ReplayLine> replayWarehouseDay(List<WarehouseReplay> snapshots, Map<Long, Integer> refundedTickets) {
        return replayWarehouseDay(snapshots, refundedTickets, refundedTickets);
    }

    /** 按原快照重放：池一用扣减退款后的单数，池二用扣减退款后的票数；两者都必须逐仓对得上原快照。 */
    List<ReplayLine> replayWarehouseDay(List<WarehouseReplay> snapshots, Map<Long, Integer> refundedOrders,
                                        Map<Long, Integer> refundedTickets) {
        Map<Long, Integer> netRaw = new TreeMap<>();
        Map<Long, Integer> netTickets = new TreeMap<>();
        Map<Long, Integer> netStandard = new TreeMap<>();
        for (var snapshot : snapshots) {
            int raw = snapshot.raw() - refundedOrders.getOrDefault(snapshot.warehouseId(), 0);
            int tickets = snapshot.effectiveTickets() - refundedTickets.getOrDefault(snapshot.warehouseId(), 0);
            if (raw < 0 || tickets < raw || netRaw.putIfAbsent(snapshot.warehouseId(), raw) != null
                    || netTickets.putIfAbsent(snapshot.warehouseId(), tickets) != null) {
                throw new BizException("退款票数或历史作业仓快照不一致");
            }
            netStandard.put(snapshot.warehouseId(), V3DualPoolEngine.calcConvertedOrders(raw, snapshot.factor()));
        }
        if (!netRaw.keySet().containsAll(refundedTickets.keySet()) || !netRaw.keySet().containsAll(refundedOrders.keySet())) {
            throw new BizException("退款仓缺少原日结快照");
        }
        Map<Long, BigDecimal> perWarehouse = V3DualPoolEngine.allocateMultiWarehousePool1(netStandard);
        List<ReplayLine> lines = new ArrayList<>();
        for (var snapshot : snapshots) {
            int raw = netRaw.get(snapshot.warehouseId());
            if (raw == 0) continue;
            var day = new LedgerDay(null, snapshot.contractId(), null, null, netRaw, snapshot, lines, new LinkedHashMap<>());
            BigDecimal pool2 = V3DualPoolEngine.round2(snapshot.delta().multiply(BigDecimal.valueOf(netTickets.get(snapshot.warehouseId()))));
            splitWarehouse(day, snapshot, perWarehouse.get(snapshot.warehouseId()), pool2);
        }
        return lines;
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
            Map<Long, Integer> tickets = new TreeMap<>();
            var orders = referralOrderMapper.selectList(new LambdaQueryWrapper<MktReferralOrder>()
                    .eq(MktReferralOrder::getTenantId, key.tenantId()).eq(MktReferralOrder::getCustomerId, key.customerId())
                    .eq(MktReferralOrder::getSourceId, contract.getId()).eq(MktReferralOrder::getSourceType, 2)
                    .in(MktReferralOrder::getStatus, 2, 3).ge(MktReferralOrder::getEventTime, date.atStartOfDay())
                    .lt(MktReferralOrder::getEventTime, date.plusDays(1).atStartOfDay()));
            for (var order : orders) {
                Long warehouse = order.getWarehouseId() != null ? order.getWarehouseId() : contract.getWarehouseId();
                if (!relevant.contains(warehouse) || !isShipmentEvidence(order)) continue;
                int orderCount = TicketBasis.orders(order, ticketBasisEnabled);
                if (orderCount <= 0) continue;
                raw.merge(warehouse, orderCount, Math::addExact);
                tickets.merge(warehouse, TicketBasis.tickets(order, ticketBasisEnabled), Math::addExact);
            }
            for (Long warehouse : relevant) {
                var config = wh.get(warehouse);
                if (yunshan.containsKey(warehouse)
                        && (config == null || !config.getEffectiveAt().isAfter(date.atStartOfDay()))) {
                    // 云山发货量按汇总票数覆盖当日出库量：汇总单没有逐单数据，单数与票数同为票数
                    raw.put(warehouse, yunshan.get(warehouse));
                    tickets.put(warehouse, yunshan.get(warehouse));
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
            inputs.add(new ContractShipments(contract, raw, tickets, standard));
        }
        var byWarehouse = V3DualPoolEngine.allocateMultiWarehousePool1(customerStandard);
        int rows = 0;
        for (var input : inputs) {
            var whRows = input.raw().entrySet().stream()
                    .map(e -> new WarehouseDailyShipments(e.getKey(), e.getValue(), 0, 0, false,
                            input.tickets().getOrDefault(e.getKey(), e.getValue()))).toList();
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

    /** 仅在防套利开关开启且合同与分仓的绑定已登记自拓自接时，才按外部池置 0 分账。 */
    static boolean isSelfWarehouse(V3Entities.ContractSubWarehouse binding, boolean guardEnabled) {
        return guardEnabled && binding != null && binding.getIsSelfWarehouse() != null
                && binding.getIsSelfWarehouse() == 1;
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
                .select(V3Entities.CommissionV3Ledger::getContractId, V3Entities.CommissionV3Ledger::getSettleMonth)
                .le(V3Entities.CommissionV3Ledger::getSettleMonth, month.toString())
                .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID")
                .groupBy(V3Entities.CommissionV3Ledger::getContractId, V3Entities.CommissionV3Ledger::getSettleMonth));
        int released = 0, held = 0;
        for (var row : pending) {
            try {
                int count = Objects.requireNonNull(transactions.execute(status ->
                        releasePaidLedgerForContractMonth(row.getContractId(), row.getSettleMonth())));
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
            var covered = verifiedReceiptRows(contract, YearMonth.parse(settleMonth));
            int released = 0;
            for (int from = 0; from < covered.size(); from += 500) {
                var ids = covered.subList(from, Math.min(from + 500, covered.size())).stream()
                        .map(V3Entities.CommissionV3Ledger::getId).toList();
                released += ledgerMapper.update(null, new LambdaUpdateWrapper<V3Entities.CommissionV3Ledger>()
                        .eq(V3Entities.CommissionV3Ledger::getTenantId, contract.getTenantId())
                        .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID")
                        .in(V3Entities.CommissionV3Ledger::getId, ids)
                        .set(V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID")
                        .setSql("receipt_released_at=CURRENT_TIMESTAMP(3)"));
            }
            return released;
        }
        var cutover = LedgerCutover.parse(ledgerCutoverDate);
        return ledgerMapper.update(null, new LambdaUpdateWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getContractId, contractId)
                .eq(V3Entities.CommissionV3Ledger::getSettleMonth, settleMonth)
                .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID")
                .ge(cutover.isPresent(), V3Entities.CommissionV3Ledger::getBizDate, cutover.orElse(null))
                .set(V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID"));
    }

    List<V3Entities.CommissionV3Ledger> verifiedReceiptRows(MktServiceContract contract, YearMonth month) {
        var pending = ledgerMapper.selectList(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getTenantId, contract.getTenantId())
                .eq(V3Entities.CommissionV3Ledger::getContractId, contract.getId())
                .eq(V3Entities.CommissionV3Ledger::getSettleMonth, month.toString())
                .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID"));
        var cutover = LedgerCutover.parse(ledgerCutoverDate);
        if (cutover.isPresent()) {
            // 切账日之前的流水属于原佣金账本，只作影子核算，不进入实收解冻与发薪
            pending = pending.stream().filter(row -> LedgerCutover.onV3Ledger(row.getBizDate(), cutover)).toList();
        }
        if (pending.isEmpty()) return List.of();
        Map<WarehouseDay, Long> expected = new HashMap<>();
        Map<WarehouseDay, String> basis = new HashMap<>();
        Set<WarehouseDay> invalid = new HashSet<>();
        for (var row : pending) {
            var key = new WarehouseDay(row.getWarehouseId(), row.getBizDate());
            int raw;
            String rowBasis;
            try {
                var trace = objectMapper.readTree(row.getCalcTraceJson());
                rowBasis = TicketBasis.isPackage(trace.path("ticketBasis").asText()) ? TicketBasis.PACKAGE : TicketBasis.LEGACY;
                raw = TicketBasis.PACKAGE.equals(rowBasis) ? trace.path("shippedTickets").asInt(0) : trace.path("rawTickets").asInt(0);
            } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException ex) {
                invalid.add(key);
                continue;
            }
            Long previous = expected.putIfAbsent(key, (long) raw);
            // 同仓同日的流水必须按同一口径、同一票数计提，否则不解冻
            String previousBasis = basis.putIfAbsent(key, rowBasis);
            if (raw <= 0 || (previous != null && previous != raw) || (previousBasis != null && !previousBasis.equals(rowBasis))) {
                invalid.add(key);
            }
        }
        // 实收核对沿用计提当次记录的口径：两种口径各汇总一份，再逐仓逐日取计提时用到的那一份
        String legacyTickets = TicketBasis.ticketsSql("o.", false);
        String packageTickets = TicketBasis.ticketsSql("o.", true);
        Map<WarehouseDay, ReceivedTickets> received = new HashMap<>();
        for (var day : jdbc.query("""
                SELECT warehouse_id, biz_date,
                  SUM(legacy_tickets) AS legacy_tickets, SUM(package_tickets) AS package_tickets,
                  SUM(CASE WHEN paid=1 THEN legacy_tickets ELSE 0 END) AS received_legacy_tickets,
                  SUM(CASE WHEN paid=1 THEN package_tickets ELSE 0 END) AS received_package_tickets
                FROM (
                  SELECT o.warehouse_id, DATE(o.event_time) AS biz_date, paid,
                """ + legacyTickets + " AS legacy_tickets, " + packageTickets + """
                 AS package_tickets
                  FROM (
                    SELECT o.*,
                      CASE WHEN EXISTS (SELECT 1 FROM crm_service_fee_bill_line l
                        JOIN crm_service_fee_bill b ON b.id=l.bill_id AND b.tenant_id=l.tenant_id AND b.deleted=0
                        WHERE l.tenant_id=o.tenant_id AND l.deleted=0 AND l.referral_order_id=o.id AND l.source_type=2
                          AND b.contract_id=o.source_id AND b.warehouse_id=o.warehouse_id AND b.status=4
                          AND b.amount>0 AND b.received_at IS NOT NULL
                          AND NULLIF(TRIM(b.receipt_no),'') IS NOT NULL AND NULLIF(TRIM(b.receipt_proof),'') IS NOT NULL
                          AND DATE(o.event_time) BETWEEN b.period_start AND b.period_end)
                      THEN 1 ELSE 0 END AS paid
                    FROM crm_referral_order o
                    WHERE o.tenant_id=? AND o.source_id=? AND o.customer_id=? AND o.source_type=2 AND o.status=2 AND o.deleted=0
                      AND o.event_time>=? AND o.event_time<?
                      AND (o.source_no LIKE 'YS-%' OR NULLIF(TRIM(o.logistics_no),'') IS NOT NULL)
                  ) o
                ) orders
                GROUP BY warehouse_id, biz_date
                """, (result, i) -> new ReceivedTickets(
                new WarehouseDay(result.getLong("warehouse_id"), result.getDate("biz_date").toLocalDate()),
                result.getLong("legacy_tickets"), result.getLong("received_legacy_tickets"),
                result.getLong("package_tickets"), result.getLong("received_package_tickets")),
                contract.getTenantId(), contract.getId(), contract.getCustomerId(), month.atDay(1).atStartOfDay(),
                month.plusMonths(1).atDay(1).atStartOfDay())) {
            received.put(day.key(), day);
        }
        return pending.stream().filter(row -> {
            var key = new WarehouseDay(row.getWarehouseId(), row.getBizDate());
            var sums = received.get(key);
            if (invalid.contains(key) || sums == null) return false;
            boolean byPackage = TicketBasis.PACKAGE.equals(basis.get(key));
            long counted = byPackage ? sums.packageTickets() : sums.legacyTickets();
            long paid = byPackage ? sums.receivedPackageTickets() : sums.receivedLegacyTickets();
            return counted > 0 && counted == paid && Objects.equals(expected.get(key), counted);
        }).toList();
    }

    /** 某仓某日已确认订单的票数：两种口径各一份，以及其中已收款账单覆盖的部分。 */
    private record ReceivedTickets(WarehouseDay key, long legacyTickets, long receivedLegacyTickets,
                                   long packageTickets, long receivedPackageTickets) {}

    /** 第八章 8.1⑦：事后退费/刷单/错绑生成跨月负向冲红流水（原月账单严禁原地篡改）。 */
    @Transactional
    public void captureRefundForReview(Long orderId, String eventId) {
        jdbc.queryForList("""
                SELECT c.id FROM crm_customer c JOIN crm_referral_order o
                  ON o.customer_id=c.id AND o.tenant_id=c.tenant_id
                WHERE o.id=? AND c.deleted=0 FOR UPDATE
                """, Long.class, orderId);
        jdbc.update("""
                INSERT INTO crm_commission_v3_refund_review(referral_order_id,tenant_id,contract_id,warehouse_id,event_id)
                SELECT o.id,o.tenant_id,o.source_id,o.warehouse_id,?
                FROM crm_referral_order o WHERE o.id=? AND o.source_type=2 AND o.status=3 AND o.deleted=0
                  AND EXISTS (SELECT 1 FROM crm_commission_v3_ledger v
                      WHERE v.tenant_id=o.tenant_id AND v.contract_id=o.source_id AND v.warehouse_id=o.warehouse_id
                        AND v.biz_date=DATE(o.event_time) AND v.hold_status IN ('CUSTOMER_PAID','PAID_OUT'))
                ON DUPLICATE KEY UPDATE event_id=crm_commission_v3_refund_review.event_id
                """, eventId, orderId);
    }

    public List<Map<String, Object>> pendingRefunds(Long projectId) {
        long tenant = com.zhyq.park.marketing.quote.QuoteProjectAccess.requireTenant(jdbc, projectId);
        return jdbc.queryForList("""
                SELECT r.referral_order_id AS orderId,r.contract_id AS contractId,r.warehouse_id AS warehouseId,
                       o.source_no AS orderNo,o.event_time AS shippedAt,r.received_at AS receivedAt
                FROM crm_commission_v3_refund_review r
                JOIN crm_service_contract c ON c.id=r.contract_id AND c.tenant_id=r.tenant_id
                JOIN crm_referral_order o ON o.id=r.referral_order_id AND o.tenant_id=r.tenant_id
                WHERE r.tenant_id=? AND c.project_id=? AND r.review_status='PENDING'
                ORDER BY r.received_at,r.referral_order_id LIMIT 100
                """, tenant, projectId);
    }

    public List<Map<String, Object>> refundSources(Long projectId, Long orderId) {
        long tenant = com.zhyq.park.marketing.quote.QuoteProjectAccess.requireTenant(jdbc, projectId);
        return jdbc.queryForList("""
                SELECT v.id AS ledgerId,v.payee_role AS payeeRole,v.payee_id AS payeeId,
                       v.pool_type AS poolType,v.amount AS originalAmount,
                       v.amount+COALESCE((SELECT SUM(delta.amount) FROM crm_commission_v3_ledger delta
                           WHERE delta.tenant_id=v.tenant_id AND delta.reversal_of_id=v.id
                             AND delta.pool_type='REVERSAL_OFFSET'),0) AS available
                FROM crm_commission_v3_refund_review r
                JOIN crm_service_contract c ON c.id=r.contract_id AND c.tenant_id=r.tenant_id
                JOIN crm_referral_order o ON o.id=r.referral_order_id AND o.tenant_id=r.tenant_id
                JOIN crm_commission_v3_ledger v ON v.tenant_id=r.tenant_id AND v.contract_id=r.contract_id
                    AND v.warehouse_id=r.warehouse_id AND v.biz_date=DATE(o.event_time)
                WHERE r.tenant_id=? AND c.project_id=? AND r.referral_order_id=? AND r.review_status='PENDING'
                  AND v.amount>0 AND v.hold_status IN ('CUSTOMER_PAID','PAID_OUT')
                ORDER BY v.payee_role,v.id
                """, tenant, projectId, orderId);
    }

    public record RefundAllocation(Long ledgerId, BigDecimal amount) {}
    private record RefundContext(long tenant, Long project, long contract, long warehouse, LocalDate shipDay, String status) {}

    private record ReplayPayee(Long contractId, Long warehouseId, String role, Long payee, String pool) {}

    record RefundDifference(Long contractId, Long warehouseId, String role, Long payeeId, String originalPool,
                            BigDecimal amount, Long originalLedgerId) {}

    private Map<ReplayPayee, BigDecimal> replayTotals(List<ReplayLine> lines) {
        Map<ReplayPayee, BigDecimal> totals = new LinkedHashMap<>();
        for (var line : lines) {
            var key = new ReplayPayee(line.contractId(), line.warehouseId(), line.role(), line.payeeId(), line.pool());
            totals.merge(key, line.amount(), BigDecimal::add);
        }
        return totals;
    }

    public Map<String, Integer> replayPendingRefunds() {
        var ids = jdbc.queryForList("""
                SELECT referral_order_id FROM crm_commission_v3_refund_review
                WHERE review_status='PENDING' ORDER BY replay_checked_at,referral_order_id LIMIT 100
                """, Long.class);
        int posted = 0;
        int held = 0;
        for (Long id : ids) {
            try {
                if (Boolean.TRUE.equals(transactions.execute(status -> postRefundFromSnapshot(id)))) posted++;
                else held++;
            } catch (BizException ex) {
                held++;
                log.warn("原快照退款重算待核账，出库单 {}：{}", id, ex.getMessage());
            }
            jdbc.update("UPDATE crm_commission_v3_refund_review SET replay_checked_at=CURRENT_TIMESTAMP(3) "
                    + "WHERE referral_order_id=? AND review_status='PENDING'", id);
        }
        return Map.of("posted", posted, "held", held);
    }

    private boolean postRefundFromSnapshot(Long orderId) {
        var order = referralOrderMapper.selectById(orderId);
        if (order == null || order.getEventTime() == null || !Integer.valueOf(3).equals(order.getStatus())) return false;
        var customer = customerMapper.selectForUpdate(order.getCustomerId());
        if (customer == null || !Objects.equals(customer.getTenantId(), order.getTenantId())) return false;
        var reviewStatus = jdbc.queryForList("""
                SELECT review_status FROM crm_commission_v3_refund_review
                WHERE referral_order_id=? AND tenant_id=? FOR UPDATE
                """, String.class, orderId, order.getTenantId());
        if (!reviewStatus.equals(List.of("PENDING"))) return false;
        var date = order.getEventTime().toLocalDate();
        if (!refundHasCollectedSource(order, date)) return false;
        var originalRows = originalCustomerDayRows(order.getTenantId(), order.getCustomerId(), date);
        if (originalRows.isEmpty() || originalRows.stream().anyMatch(row ->
                !Set.of("CUSTOMER_PAID", "PAID_OUT").contains(row.getHoldStatus()))) return false;
        Boolean packageBasis = ticketBasisOf(originalRows);
        // 原日流水的计提口径不一致或读不出来时不估算，留在待审核由人工处理
        if (packageBasis == null) return false;
        String refundedOrdersSql = TicketBasis.ordersSql("o.", packageBasis);
        String refundedTicketsSql = TicketBasis.ticketsSql("o.", packageBasis);
        var refunds = jdbc.query("""
                SELECT q.referral_order_id,q.review_status,q.warehouse_id,%s AS refunded_orders,%s AS refunded_tickets
                FROM crm_commission_v3_refund_review q JOIN crm_referral_order o
                  ON o.id=q.referral_order_id AND o.tenant_id=q.tenant_id
                WHERE q.tenant_id=? AND o.customer_id=? AND o.event_time>=? AND o.event_time<?
                """.formatted(refundedOrdersSql, refundedTicketsSql),
                (rs, i) -> new PriorRefund(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getInt(4), rs.getInt(5)),
                order.getTenantId(), order.getCustomerId(), date.atStartOfDay(), date.plusDays(1).atStartOfDay());
        if (refunds.stream().anyMatch(r -> "REVIEWED".equals(r.status()))) return false;
        Map<Long, Integer> previousOrders = new HashMap<>();
        Map<Long, Integer> previousTickets = new HashMap<>();
        for (var refund : refunds) {
            if ("REPLAYED".equals(refund.status())) {
                previousOrders.merge(refund.warehouse(), refund.orders(), Math::addExact);
                previousTickets.merge(refund.warehouse(), refund.tickets(), Math::addExact);
            }
        }
        var current = refunds.stream().filter(r -> r.orderId() == orderId).findFirst().orElse(null);
        if (current == null || current.tickets() <= 0 || current.orders() <= 0 || current.tickets() < current.orders()) return false;
        var nextOrders = new HashMap<>(previousOrders);
        var nextTickets = new HashMap<>(previousTickets);
        nextOrders.merge(current.warehouse(), current.orders(), Math::addExact);
        nextTickets.merge(current.warehouse(), current.tickets(), Math::addExact);
        var changes = computeRefundDifferences(originalRows, previousOrders, previousTickets, nextOrders, nextTickets);
        if (changes == null) return false;
        lockPayrollRecipients(order.getTenantId(), changes.stream()
                .filter(row -> Set.of("DIRECT_D", "DIRECT_M", "INTERNAL_BUTLER").contains(row.role()))
                .map(RefundDifference::payeeId).toList());
        var today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        var month = adjustmentMonth(date, today);
        for (var change : changes) {
            jdbc.update("""
                    INSERT INTO crm_commission_v3_ledger(tenant_id,biz_date,settle_month,contract_id,warehouse_id,
                        payee_role,payee_id,pool_type,amount,hold_status,reversal_of_id,calc_trace_json,reversal_ref)
                    VALUES(?,?,?,?,?,?,?,?,?,'REVERSAL',?,?,?)
                    """, order.getTenantId(), today, month.toString(), change.contractId(), change.warehouseId(),
                    change.role(), change.payeeId(), change.amount().signum() < 0 ? "REVERSAL_OFFSET" : "REFUND_ADJUSTMENT",
                    change.amount(), change.originalLedgerId(), MktV3PersistenceService.toJson(Map.of(
                            "orderId", orderId, "originalDay", date.toString(), "originalPool", change.originalPool(),
                            "basis", "LOCKED_CUSTOMER_DAY_REPLAY")), "ERP:" + orderId);
        }
        jdbc.update("""
                UPDATE crm_commission_v3_refund_review SET review_status='REPLAYED',reviewed_at=CURRENT_TIMESTAMP(3)
                WHERE referral_order_id=? AND tenant_id=? AND review_status='PENDING'
                """, orderId, order.getTenantId());
        return true;
    }

    boolean refundHasCollectedSource(MktReferralOrder order, LocalDate date) {
        Integer paidSource = jdbc.queryForObject("""
                SELECT COUNT(*) FROM crm_service_fee_bill_line l
                JOIN crm_service_fee_bill b ON b.id=l.bill_id AND b.tenant_id=l.tenant_id
                WHERE l.referral_order_id=? AND l.tenant_id=? AND l.deleted=0 AND l.source_type=2
                  AND b.contract_id=? AND b.warehouse_id=? AND b.deleted=0 AND b.status=4
                  AND b.amount>0 AND b.received_at IS NOT NULL
                  AND NULLIF(TRIM(b.receipt_no),'') IS NOT NULL AND NULLIF(TRIM(b.receipt_proof),'') IS NOT NULL
                  AND ? BETWEEN b.period_start AND b.period_end
                """, Integer.class, order.getId(), order.getTenantId(), order.getSourceId(), order.getWarehouseId(), date);
        return Integer.valueOf(1).equals(paidSource);
    }

    private record PriorRefund(long orderId, String status, long warehouse, int orders, int tickets) {}

    /** 原日流水计提时采用的口径：包裹口径返回 true，计佣单量口径返回 false，口径混杂或读不出来返回 null。 */
    private Boolean ticketBasisOf(List<V3Entities.CommissionV3Ledger> rows) {
        Boolean result = null;
        for (var row : rows) {
            boolean packageBasis;
            try {
                packageBasis = TicketBasis.isPackage(objectMapper.readTree(row.getCalcTraceJson()).path("ticketBasis").asText());
            } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException ex) {
                return null;
            }
            if (result != null && result != packageBasis) return null;
            result = packageBasis;
        }
        return result;
    }

    private List<V3Entities.CommissionV3Ledger> originalCustomerDayRows(Long tenant, Long customer, LocalDate date) {
        var ids = jdbc.queryForList("""
                SELECT v.id FROM crm_commission_v3_ledger v JOIN crm_service_contract c
                    ON c.id=v.contract_id AND c.tenant_id=v.tenant_id
                WHERE v.tenant_id=? AND c.customer_id=? AND v.biz_date=?
                  AND v.pool_type IN ('BASE_POOL1','BONUS_POOL2')
                ORDER BY v.id
                """, Long.class, tenant, customer, date);
        if (ids.isEmpty()) return List.of();
        var rows = ledgerMapper.selectBatchIds(ids);
        return rows.size() == ids.size() ? rows : List.of();
    }

    private static YearMonth adjustmentMonth(LocalDate originalDay, LocalDate today) {
        var earliest = YearMonth.from(originalDay).plusMonths(1);
        var current = YearMonth.from(today);
        return earliest.isAfter(current) ? earliest : current;
    }

    private void lockPayrollRecipients(Long tenant, List<Long> payees) {
        payees.stream().filter(id -> id != null && id > 0).distinct().sorted()
                .forEach(payee -> jdbc.queryForList("SELECT id FROM crm_promoter WHERE id=? AND tenant_id=? FOR UPDATE",
                        Long.class, payee, tenant));
    }

    List<RefundDifference> computeRefundDifferences(List<V3Entities.CommissionV3Ledger> originals,
                                                     Map<Long, Integer> previous, Map<Long, Integer> next) {
        // 退款单数与票数未分开给出时（计佣单量口径、人工审核分摊），两者按同一份数字重放
        return computeRefundDifferences(originals, previous, previous, next, next);
    }

    List<RefundDifference> computeRefundDifferences(List<V3Entities.CommissionV3Ledger> originals,
                                                     Map<Long, Integer> previousOrders, Map<Long, Integer> previousTickets,
                                                     Map<Long, Integer> nextOrders, Map<Long, Integer> nextTickets) {
        Map<Long, WarehouseReplay> warehouses = new TreeMap<>();
        Map<ReplayPayee, BigDecimal> recorded = new HashMap<>();
        Map<ReplayPayee, Long> originalIds = new HashMap<>();
        for (var row : originals) {
            try {
                var node = objectMapper.readTree(row.getCalcTraceJson());
                if (node == null) return null;
                var trace = node.path("refundReplay");
                if (!trace.isObject()) return null;
                var snapshot = objectMapper.treeToValue(trace, WarehouseReplay.class);
                if (!Objects.equals(snapshot.warehouseId(), row.getWarehouseId())
                        || !Objects.equals(snapshot.contractId(), row.getContractId())
                        || snapshot.raw() <= 0 || snapshot.factor() == null || snapshot.delta() == null
                        || snapshot.topology() == null || snapshot.payees() == null || snapshot.weights() == null) return null;
                var saved = warehouses.putIfAbsent(snapshot.warehouseId(), snapshot);
                if (saved != null && !saved.equals(snapshot)) return null;
            } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException ex) {
                return null;
            }
            var key = new ReplayPayee(row.getContractId(), row.getWarehouseId(), row.getPayeeRole(), row.getPayeeId(), row.getPoolType());
            if (row.getAmount() == null) return null;
            recorded.merge(key, row.getAmount(), BigDecimal::add);
            originalIds.putIfAbsent(key, row.getId());
        }
        var snapshots = new ArrayList<>(warehouses.values());
        Map<ReplayPayee, BigDecimal> originalAmounts;
        try {
            originalAmounts = replayTotals(replayWarehouseDay(snapshots, Map.of()));
        } catch (BizException | ArithmeticException ex) {
            return null;
        }
        // Never estimate when the exact historic payout cannot be reproduced to the cent.
        if (!originalAmounts.keySet().equals(recorded.keySet()) || recorded.entrySet().stream()
                .anyMatch(e -> e.getValue().compareTo(originalAmounts.get(e.getKey())) != 0)) return null;
        var before = replayTotals(replayWarehouseDay(snapshots, previousOrders, previousTickets));
        var after = replayTotals(replayWarehouseDay(snapshots, nextOrders, nextTickets));
        Set<ReplayPayee> all = new LinkedHashSet<>(before.keySet());
        all.addAll(after.keySet());
        List<RefundDifference> changes = new ArrayList<>();
        for (var key : all) {
            var amount = after.getOrDefault(key, BigDecimal.ZERO).subtract(before.getOrDefault(key, BigDecimal.ZERO));
            if (amount.signum() != 0) changes.add(new RefundDifference(key.contractId(), key.warehouseId(),
                    key.role(), key.payee(), key.pool(), amount, originalIds.get(key)));
        }
        return changes;
    }

    @Transactional
    public int reviewRefund(Long orderId, String financeReference, String reason, List<RefundAllocation> allocations) {
        if (!StringUtils.hasText(financeReference) || financeReference.length() > 64
                || !StringUtils.hasText(reason) || reason.length() > 500 || allocations == null || allocations.isEmpty()
                || allocations.size() > 100) throw new BizException("请提供财务凭证号、核准原因及冲红分摊明细");
        var order = referralOrderMapper.selectById(orderId);
        if (order == null || customerMapper.selectForUpdate(order.getCustomerId()) == null)
            throw new BizException(404, "找不到退款所属客户");
        var records = jdbc.query("""
                SELECT r.tenant_id,c.project_id,r.contract_id,r.warehouse_id,DATE(o.event_time) AS ship_day,r.review_status
                FROM crm_commission_v3_refund_review r
                JOIN crm_service_contract c ON c.id=r.contract_id AND c.tenant_id=r.tenant_id
                JOIN crm_referral_order o ON o.id=r.referral_order_id AND o.tenant_id=r.tenant_id
                WHERE r.referral_order_id=? AND o.status=3 AND o.deleted=0 FOR UPDATE
                """, (rs, i) -> new RefundContext(rs.getLong("tenant_id"), rs.getObject("project_id", Long.class),
                rs.getLong("contract_id"), rs.getLong("warehouse_id"), rs.getDate("ship_day").toLocalDate(),
                rs.getString("review_status")), orderId);
        if (records.isEmpty()) throw new BizException(404, "该出库退款未进入待核账队列");
        var record = records.get(0);
        long tenant = com.zhyq.park.marketing.quote.QuoteProjectAccess.requireTenant(jdbc, record.project());
        if (tenant != record.tenant()) throw new BizException(403, "无权处理该退款");
        if (!"PENDING".equals(record.status())) throw new BizException(409, "该退款已审核");
        var originalDay = originalCustomerDayRows(tenant, order.getCustomerId(), record.shipDay());
        if (!originalDay.isEmpty() && computeRefundDifferences(originalDay, Map.of(), Map.of()) != null) {
            throw new BizException(409, "该退款具备可复算快照，将按货主整日双池重算，等同日各仓核准实收后处理");
        }
        Map<Long, BigDecimal> amounts = new TreeMap<>();
        for (var allocation : allocations) {
            if (allocation == null || allocation.ledgerId() == null || allocation.amount() == null
                    || allocation.amount().signum() <= 0 || allocation.amount().scale() > 2
                    || amounts.putIfAbsent(allocation.ledgerId(), allocation.amount()) != null) {
                throw new BizException("冲红金额须为正数，精确到分，且流水不可重复");
            }
        }
        var originals = ledgerMapper.selectBatchIds(amounts.keySet());
        if (originals.size() != amounts.size()) throw new BizException("找不到全部原始流水");
        // Payroll takes the same promoter row locks before reading or claiming its balances.
        originals.stream().filter(r -> r.getTenantId() == tenant && r.getPayeeId() > 0
                && Set.of("DIRECT_D", "DIRECT_M", "INTERNAL_BUTLER").contains(r.getPayeeRole()))
                .map(V3Entities.CommissionV3Ledger::getPayeeId).distinct().sorted()
                .forEach(payee -> jdbc.queryForList("SELECT id FROM crm_promoter WHERE id=? AND tenant_id=? FOR UPDATE",
                        Long.class, payee, tenant));
        for (var source : originals) {
            var original = ledgerMapper.selectOne(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                    .eq(V3Entities.CommissionV3Ledger::getId, source.getId()).last("FOR UPDATE"));
            if (original == null || original.getTenantId() != tenant
                    || original.getContractId() != record.contract()
                    || original.getWarehouseId() != record.warehouse()
                    || !original.getBizDate().equals(record.shipDay())
                    || !Set.of("CUSTOMER_PAID", "PAID_OUT").contains(original.getHoldStatus())) {
                throw new BizException("冲红必须对应同一退款订单所属的已锁定合同、仓及出库日");
            }
            var amount = amounts.get(original.getId());
            var prior = jdbc.queryForObject("""
                    SELECT COALESCE(-SUM(amount),0) FROM crm_commission_v3_ledger
                    WHERE reversal_of_id=? AND tenant_id=? AND pool_type='REVERSAL_OFFSET'
                    """, BigDecimal.class, original.getId(), tenant);
            if (prior == null || original.getAmount() == null || prior.add(amount).compareTo(original.getAmount()) > 0) {
                throw new BizException("累计冲红超过原流水金额");
            }
            var now = LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"));
            var earliest = YearMonth.parse(original.getSettleMonth()).plusMonths(1);
            var current = YearMonth.from(now);
            var settleMonth = earliest.isAfter(current) ? earliest : current;
            jdbc.update("""
                    INSERT INTO crm_commission_v3_ledger(tenant_id,biz_date,settle_month,contract_id,warehouse_id,
                        payee_role,payee_id,pool_type,amount,hold_status,reversal_of_id,calc_trace_json,reversal_ref)
                    VALUES(?,?,?,?,?,?,?,'REVERSAL_OFFSET',?,'REVERSAL',?,?,?)
                    """, tenant, now.toLocalDate(), settleMonth.toString(), original.getContractId(),
                    original.getWarehouseId(), original.getPayeeRole(), original.getPayeeId(), amount.negate(),
                    original.getId(), MktV3PersistenceService.toJson(Map.of("orderId", orderId, "reason", reason.trim())),
                    "ERP:" + orderId);
        }
        jdbc.update("""
                UPDATE crm_commission_v3_refund_review SET review_status='REVIEWED', finance_reference=?,
                    reviewed_at=CURRENT_TIMESTAMP(3) WHERE referral_order_id=? AND tenant_id=?
                """, financeReference.trim(), orderId, tenant);
        return originals.size();
    }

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

    private boolean resolveAssistedButler(V3Entities.ContractV3Ext ext, Long owner, Long manager) {
        if (serviceContractMapper == null) return false;
        var staff = requireInternalTrack(ext.getTenantId(), owner);
        if ("INT_M".equals(staff.getStaffTrack())) return false;
        if (!StringUtils.hasText(staff.getDirectGrade())) throw new BizException("外部归口协管缺少直营职级");
        V3DirectKpiAndHrEngine.assertQualifiedButlerAssistantD3Plus(staff.getDirectGrade());
        var managerTrack = requireInternalTrack(ext.getTenantId(), manager);
        if (!"INT_M".equals(managerTrack.getStaffTrack())) throw new BizException("外部归口协管缺少直属经理");
        return true;
    }

    private int insertButler(LedgerDay day, Long warehouse, WarehouseReplay rules, String pool,
                             BigDecimal amount, Map<String, BigDecimal> weights) {
        if (!rules.assistedButler()) {
            return insertLedger(day, warehouse, "INTERNAL_BUTLER", rules.internalOwnerId(), pool, amount, weights);
        }
        BigDecimal d = V3DualPoolEngine.round2(amount.multiply(new BigDecimal("0.75")));
        return insertLedger(day, warehouse, "INTERNAL_BUTLER", rules.internalOwnerId(), pool, d, weights)
                + insertLedger(day, warehouse, "INTERNAL_BUTLER", rules.payees().get("DIRECT_M"), pool, amount.subtract(d), weights);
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
        if (day.replay() != null) {
            day.replay().add(new ReplayLine(day.contractId(), whId, role, payeeId == null ? 0L : payeeId, poolType, amt));
            return 1;
        }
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
        Map<String, Object> trace = new LinkedHashMap<>(day.trace());
        trace.put("weights", weights);
        trace.put("month", day.month());
        trace.put("rawTickets", day.raw().getOrDefault(whId, 0));
        trace.put("shippedTickets", day.snapshot().effectiveTickets());
        trace.put("refundReplay", day.snapshot());
        row.setCalcTraceJson(MktV3PersistenceService.toJson(trace));
        row.setCreatedAt(LocalDateTime.now());
        return ledgerMapper.insert(row);
    }
}
