package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.event.DomainEvent;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.engine.CommissionEngine;
import com.zhyq.park.marketing.engine.LadderResolver;
import com.zhyq.park.marketing.engine.Split;
import com.zhyq.park.marketing.engine.SplitRequest;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktPromoterCommission;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.entity.MktSettleBatch;
import com.zhyq.park.marketing.mapper.MktPromoterCommissionMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktReferralOrderMapper;
import com.zhyq.park.marketing.mapper.MktSettleBatchMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/**
 * 计佣落库(PARK-MKT-001 §2.7 / §2.8):计佣事件 → 级差拆分 → 佣金流水,以及冻结/解冻/作废/扣回/结算的状态流转。
 *
 * <p>状态流转全部条件更新(CLAUDE.md 硬约束):{@code update … where id=? and status in (前态)},影响行数 0 抛业务异常。
 * 幂等:同一 (source_type, source_no) 只生成一次(唯一键 uk_referral_order_source 兜底并发);
 * 同一 (order, promoter, sign) 只有一行流水(uk_commission_order_payee)。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MktCommissionService {

    public static final int SOURCE_LEASE = 1;
    public static final int SOURCE_OUTBOUND = 2;
    public static final int SOURCE_PLATFORM_FEE = 3;
    public static final int SOURCE_CONTRACT_BONUS = 4;

    public static final int ORDER_PENDING = 1;
    public static final int ORDER_CONFIRMED = 2;
    public static final int ORDER_REFUNDED = 3;
    public static final int ORDER_CANCELLED = 4;

    public static final int C_FROZEN = 1;
    public static final int C_SETTLEABLE = 2;
    public static final int C_SETTLED = 3;
    public static final int C_WITHDRAWN = 4;
    public static final int C_VOID = 5;

    private static final int SIGN_POSITIVE = 1;
    private static final int SIGN_CLAWBACK = -1;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final DateTimeFormatter BATCH_DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final MktReferralOrderMapper orderMapper;
    private final MktPromoterCommissionMapper commissionMapper;
    private final MktSettleBatchMapper batchMapper;
    private final MktPromoterMapper promoterMapper;
    private final LadderResolver ladderResolver;
    private final MktCustomerPricingService pricingService;
    private final MktAuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final com.zhyq.park.marketing.mapper.MktWithdrawalMapper withdrawalMapper;

    /** 非构造注入：读取合同签约时锁定的职级与分佣标准快照（升级前合同不变，升级后新合同按新标准）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @lombok.Setter
    private com.zhyq.park.marketing.mapper.MktServiceContractMapper contractMapper;

    /** 非构造注入：出库单计佣落库后即时检测 P1/P2/P3 自动升级条件。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @lombok.Setter
    private MktPositionReviewService positionReviewService;

    /** 计佣事件的输入。poolFactor:租赁 = 佣金月数;入仓/直签 = 总比例%。 */
    public record CommissionEvent(int sourceType, String sourceNo, Long sourceId, Long customerId,
                                  Long sellerPromoterId, String grade, BigDecimal poolFactor,
                                  BigDecimal baseAmount, BigDecimal poolAmount, LocalDateTime eventTime,
                                  LocalDateTime unfreezeAt, Long projectId, Long warehouseId,
                                  Integer qty, Integer packages, BigDecimal goodsAmount, String logisticsNo) {
        public CommissionEvent(int sourceType, String sourceNo, Long sourceId, Long customerId,
                Long sellerPromoterId, String grade, BigDecimal poolFactor, BigDecimal baseAmount,
                BigDecimal poolAmount, LocalDateTime eventTime, LocalDateTime unfreezeAt, Long projectId, Long warehouseId) {
            this(sourceType, sourceNo, sourceId, customerId, sellerPromoterId, grade, poolFactor, baseAmount,
                    poolAmount, eventTime, unfreezeAt, projectId, warehouseId, null, null, null, null);
        }
    }

    /**
     * 一个事务:写 crm_referral_order(已确认)+ 若干 crm_promoter_commission(冻结)。
     * 已存在同 (source_type, source_no) 的订单直接返回已有记录,不重复生成。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public MktReferralOrder createAndSplit(CommissionEvent ev) { return createInternal(ev); }

    /** Use this entry point from a contract/payment transaction so all records commit together. */
    @Transactional
    public MktReferralOrder createAndSplitInTransaction(CommissionEvent ev) { return createInternal(ev); }

    /** 云山发货量汇总订单：一条订单代表 orderCount 票，个人佣金 = 每单金额 × 票数；与调用方同一事务。 */
    @Transactional
    public MktReferralOrder createAggregatedOutboundInTransaction(CommissionEvent ev, int orderCount) {
        if (orderCount < 1) throw new BizException("汇总票数必须为正整数");
        if (ev == null || ev.sourceType() != SOURCE_OUTBOUND) throw new BizException("汇总订单只能是出库类计佣事件");
        return createInternal(ev, orderCount);
    }

    private MktReferralOrder createInternal(CommissionEvent ev) { return createInternal(ev, 1); }

    private MktReferralOrder createInternal(CommissionEvent ev, int orderCount) {
        return createInternal(ev, orderCount, false);
    }

    /** Expansion warehouse shipments go to the daily dual-pool ledger. */
    @Transactional
    public MktReferralOrder createExpansionOutbound(CommissionEvent event, int tickets) {
        if (event == null || event.sourceType() != SOURCE_OUTBOUND || event.poolAmount() == null
                || event.poolAmount().signum() != 0 || tickets <= 0) throw new BizException("分仓出库必须通过双池计提");
        return createInternal(event, tickets, true);
    }

    /**
     * 账本切账日（YYYY-MM-DD）。当天及之后发生的出库订单只进入 V3 双池日结，
     * 不再写入旧佣金表，保证一张出库订单只从一个账本付款。未配置或早于切账日的订单沿用原账本。
     */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.ledger-cutover-date:}")
    private String ledgerCutoverDate;

    /** 出库订单是否只进入 V3 双池账本：分仓出库恒定走 V3；主仓出库自账本切账日起走 V3。 */
    boolean onDualPoolLedgerOnly(CommissionEvent ev, boolean expansion) {
        if (expansion) return true;
        if (ev == null || ev.sourceType() != SOURCE_OUTBOUND || ev.eventTime() == null
                || !StringUtils.hasText(ledgerCutoverDate)) return false;
        try {
            return !ev.eventTime().toLocalDate().isBefore(java.time.LocalDate.parse(ledgerCutoverDate.trim()));
        } catch (java.time.format.DateTimeParseException invalid) {
            log.error("[mkt] 账本切账日配置 {} 不是 YYYY-MM-DD，出库订单沿用原账本", ledgerCutoverDate);
            return false;
        }
    }

    private MktReferralOrder createInternal(CommissionEvent ev, int orderCount, boolean expansion) {
        if (ev == null || ev.sourceNo() == null || ev.sourceNo().isBlank() || ev.sourceNo().length() > 64
                || ev.baseAmount() == null || ev.baseAmount().signum() < 0 || ev.poolAmount() == null
                || ev.poolAmount().signum() < 0 || ev.poolFactor() == null || ev.poolFactor().signum() < 0)
            throw new BizException("计佣事件参数或金额无效");
        boolean byCutover = !expansion && onDualPoolLedgerOnly(ev, expansion);
        expansion = expansion || byCutover;
        MktReferralOrder existing = findOrder(ev.sourceType(), ev.sourceNo(), ev.warehouseId());
        if (existing != null) {
            requireSameOwner(existing, ev);
            log.info("[mkt] 计佣事件已存在,跳过: type={} no={}", ev.sourceType(), ev.sourceNo());
            return existing;
        }
        MktPromoter seller = promoterMapper.selectForUpdate(ev.sellerPromoterId());
        if (seller == null) {
            throw new BizException("成交伙伴不存在: " + ev.sellerPromoterId());
        }
        MktCustomerPricingService.PricingSnapshot pricing = !expansion && ev.sourceType() == SOURCE_OUTBOUND
                ? pricingService.forAccrual(ev.customerId(), ev.sourceId()) : null;
        if (pricing != null && ev.poolAmount().compareTo(pricing.totalPerOrder().subtract(pricing.companyPerOrder()).multiply(BigDecimal.valueOf(orderCount))) != 0) {
            throw new BizException("客户定价已变化，请按最新定价重试该出库单");
        }
        MktReferralOrder order = newOrder(ev);
        if (expansion) order.setCommissionOrderCount(orderCount);
        if (pricing != null) {
            order.setBaseMode(2);
            order.setPoolFactor(BigDecimal.ZERO);
            order.setPricingId(pricing.pricingId());
            order.setCommissionUnitPrice(pricing.totalPerOrder());
            order.setCommissionOrderCount(orderCount);
            order.setCompanyPerOrder(pricing.companyPerOrder());
            order.setPlatformServiceFeePerOrder(pricing.platformServiceFeePerOrder());
            order.setSalespersonCommissionPerOrder(pricing.salespersonPerOrder());
            order.setSalespersonContactId(pricing.salespersonContactId());
            order.setUnallocatedPerOrder(pricing.unallocatedPerOrder());
        }
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException dup) {
            MktReferralOrder raced = findOrder(ev.sourceType(), ev.sourceNo(), ev.warehouseId());
            if (raced == null) throw new BizException("订单幂等冲突,请重试");
            requireSameOwner(raced, ev);
            return raced;
        }
        if (expansion) {
            auditService.log("commission.expansion.intake", "referral_order", order.getId(),
                    byCutover ? "出库订单自账本切账日起纳入 V3 双池日结" : "分仓出库纳入 V3 双池日结");
            return order;
        }
        int count = 0;
        if (pricing != null) {
            record PayeeLine(Long promoterId, String positionCode, BigDecimal perOrder) {}
            java.util.Map<Long, PayeeLine> payees = new java.util.LinkedHashMap<>();
            if (pricing.ownerPerOrder().signum() > 0) {
                payees.put(pricing.ownerPromoterId(),
                        new PayeeLine(pricing.ownerPromoterId(), pricing.ownerPositionCode(), pricing.ownerPerOrder()));
            }
            for (MktCustomerPricingService.Beneficiary beneficiary : pricing.beneficiaries()) {
                if (beneficiary.amountPerOrder().signum() <= 0) continue;
                payees.merge(beneficiary.promoterId(),
                        new PayeeLine(beneficiary.promoterId(), beneficiary.positionCode(), beneficiary.amountPerOrder()),
                        (a, b) -> new PayeeLine(a.promoterId(), a.positionCode(), a.perOrder().add(b.perOrder())));
            }
            if (pricing.salespersonPromoterId() != null && pricing.salespersonPerOrder() != null
                    && pricing.salespersonPerOrder().signum() > 0) {
                payees.merge(pricing.salespersonPromoterId(),
                        new PayeeLine(pricing.salespersonPromoterId(), "P0", pricing.salespersonPerOrder()),
                        (a, b) -> new PayeeLine(a.promoterId(), a.positionCode(), a.perOrder().add(b.perOrder())));
            }
            for (PayeeLine line : payees.values()) {
                commissionMapper.insert(newPerOrderCommission(order, ev, line.promoterId(),
                        line.positionCode(), line.perOrder(), orderCount));
                count++;
            }
        } else {
            SplitRequest splitReq = resolveContractSplitRequest(ev, seller);
            List<Split> splits = CommissionEngine.split(splitReq);
            for (Split s : splits) commissionMapper.insert(newCommission(order, ev, s));
            count = splits.size();
        }
        auditService.log("commission.create", "referral_order", order.getId(),
                "生成 " + count + " 行佣金,池 " + ev.poolAmount());
        if (positionReviewService != null && ev.sourceType() == SOURCE_OUTBOUND && ev.sellerPromoterId() != null) {
            try {
                positionReviewService.reviewPromoter(ev.sellerPromoterId());
            } catch (Exception ex) {
                log.debug("[mkt] 出库单计佣后自动升级检测跳过: {}", ex.getMessage());
            }
        }
        return order;
    }

    /** 冻结 → 可结算(路径 A:到账事件触发)。返回解冻行数。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int unfreezeByOrder(Long referralOrderId) { return unfreezeOrder(referralOrderId); }

    @Transactional
    public int unfreezeByOrderInTransaction(Long referralOrderId) { return unfreezeOrder(referralOrderId); }

    private int unfreezeOrder(Long referralOrderId) {
        List<MktPromoterCommission> rows = lockOrderRows(referralOrderId);
        int n = 0;
        for (MktPromoterCommission c : rows) {
            if (!original(c) || gate(c) == 2) continue;
            if (Integer.valueOf(C_FROZEN).equals(c.getStatus())) n += unfreezeOne(c);
            else if (gate(c) == 1 && paidOrSettled(c)) {
                // Restore a previously settled entitlement with a new credit, even if its debit was already withdrawn.
                insertReceiptAdjustment(c, SIGN_POSITIVE, revision(c), "首期租金补收足额,恢复佣金资格");
                updateReceiptGate(c, 0, revision(c));
                n++;
            }
        }
        return n;
    }

    /** Insufficient net receipt suspends entitlement; settled history is adjusted with an append-only debit. */
    @Transactional
    public int refreezeByOrder(Long referralOrderId) {
        List<MktPromoterCommission> rows = lockOrderRows(referralOrderId);
        boolean changes = rows.stream().anyMatch(c -> original(c) && gate(c) == 0
                && (Integer.valueOf(C_SETTLEABLE).equals(c.getStatus()) || paidOrSettled(c)));
        if (!changes) return 0;
        // A restoration credit may be locked in a different withdrawal from the original principal.
        for (var row : rows) cancelPendingWithdrawal(row, "首期净实收不足,请核对佣金后重新申请");
        int changed = 0;
        for (MktPromoterCommission c : rows) {
            if (!original(c) || gate(c) != 0) continue;
            if (Integer.valueOf(C_SETTLEABLE).equals(c.getStatus())) {
                changed += commissionMapper.update(null, new LambdaUpdateWrapper<MktPromoterCommission>()
                        .eq(MktPromoterCommission::getId, c.getId()).eq(MktPromoterCommission::getStatus, C_SETTLEABLE)
                        .eq(MktPromoterCommission::getSign, SIGN_POSITIVE).isNull(MktPromoterCommission::getWithdrawalId)
                        .set(MktPromoterCommission::getStatus, C_FROZEN));
            } else if (paidOrSettled(c)) {
                int cycle = Math.addExact(revision(c), 1);
                insertReceiptAdjustment(c, SIGN_CLAWBACK, cycle, "首期净实收不足,暂停佣金资格");
                updateReceiptGate(c, 1, cycle);
                changed++;
            }
        }
        auditService.log("commission.receipt.reverse", "referral_order", referralOrderId, "未结算回冻,已结算/已提现追加扣回");
        return changed;
    }

    /** 冻结 → 可结算(路径 B:UnfreezeJob 按 unfreeze_at 触发,订单未退款/取消)。 */
    @Transactional
    public int unfreezeDue(LocalDateTime now) {
        List<MktPromoterCommission> due = commissionMapper.selectList(new LambdaQueryWrapper<MktPromoterCommission>()
                .eq(MktPromoterCommission::getStatus, C_FROZEN)
                .eq(MktPromoterCommission::getAdjustmentSequence, 0).ne(MktPromoterCommission::getReceiptSuspended, 2)
                .isNotNull(MktPromoterCommission::getUnfreezeAt)
                .le(MktPromoterCommission::getUnfreezeAt, now));
        int n = 0;
        for (MktPromoterCommission c : due) {
            MktReferralOrder o = orderMapper.selectById(c.getReferralOrderId());
            if (o == null || o.getStatus() != ORDER_CONFIRMED) {
                continue;
            }
            n += unfreezeOne(c);
        }
        return n;
    }

    /**
     * 扣回(§2.8):未结算(冻结/可结算)的流水直接作废;已结算/已提现的生成一条负向流水(sign=-1,可结算),
     * 从伙伴可提现余额里抵扣。同一订单只扣回一次(uk_commission_order_payee 的 sign=-1 行)。
     */
    @Transactional
    public void clawback(Long referralOrderId, String reason) {
        List<MktPromoterCommission> rows = lockOrderRows(referralOrderId);
        for (var row : rows) cancelPendingWithdrawal(row, reason);
        for (MktPromoterCommission c : rows) {
            if (!original(c) || gate(c) == 2) continue;
            if (c.getStatus() == C_FROZEN || c.getStatus() == C_SETTLEABLE) {
                voidOne(c, reason);
            } else if (paidOrSettled(c)) {
                // A suspended entitlement already has its full debit; do not deduct the principal twice.
                if (gate(c) == 0) insertClawbackRow(c, reason);
                updateReceiptGate(c, 2, revision(c));
            }
        }
        auditService.log("commission.clawback", "referral_order", referralOrderId, reason);
    }

    /** 按来源(合同 id)找到计佣订单后扣回,合同终止/退租时用。 */
    @Transactional
    public void clawbackBySource(int sourceType, Long sourceId, String reason) {
        List<MktReferralOrder> orders = orderMapper.selectList(new LambdaQueryWrapper<MktReferralOrder>()
                .eq(MktReferralOrder::getSourceType, sourceType)
                .eq(MktReferralOrder::getSourceId, sourceId));
        for (MktReferralOrder o : orders) {
            clawback(o.getId(), reason);
        }
    }

    /** 运营作废单条(冻结/可结算 → 作废,写原因)。 */
    @Transactional
    public void voidCommission(Long commissionId, String reason) {
        MktPromoterCommission c = commissionMapper.selectById(commissionId);
        if (c == null) {
            throw new BizException("佣金流水不存在: " + commissionId);
        }
        if (!Integer.valueOf(SIGN_POSITIVE).equals(c.getSign())) {
            throw new BizException("扣回流水不可作废结算");
        }
        voidOne(c, reason);
        auditService.log("commission.void", "commission", commissionId, reason);
    }

    /** 批量结算:可结算 → 已结算,生成结算批次。返回批次号。 */
    @Transactional
    public String settle(List<Long> commissionIds, String operator) {
        if (commissionIds == null || commissionIds.isEmpty()) {
            throw new BizException("没有选择要结算的流水");
        }
        MktSettleBatch batch = new MktSettleBatch();
        batch.setBatchNo("SB-" + LocalDateTime.now().format(BATCH_DAY) + "-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase());
        batch.setOperator(operator);
        batch.setCnt(0);
        batch.setTotalAmount(BigDecimal.ZERO);
        batchMapper.insert(batch);

        BigDecimal total = BigDecimal.ZERO;
        int cnt = 0;
        for (Long id : new java.util.LinkedHashSet<>(commissionIds)) {
            MktPromoterCommission c = commissionMapper.selectById(id);
            if (c == null) {
                throw new BizException("佣金流水不存在: " + id);
            }
            if (!Integer.valueOf(SIGN_POSITIVE).equals(c.getSign())) {
                throw new BizException("扣回流水不可结算");
            }
            int updated = commissionMapper.update(null, new LambdaUpdateWrapper<MktPromoterCommission>()
                    .eq(MktPromoterCommission::getId, id)
                    .eq(MktPromoterCommission::getStatus, C_SETTLEABLE)
                    .isNull(MktPromoterCommission::getWithdrawalId)
                    .eq(MktPromoterCommission::getSign, SIGN_POSITIVE)
                    .set(MktPromoterCommission::getStatus, C_SETTLED)
                    .set(MktPromoterCommission::getSettleBatchId, batch.getId()));
            if (updated == 0) {
                throw new BizException("流水 " + id + " 不是可结算状态,请刷新后重试");
            }
            total = total.add(c.getAmount());
            cnt++;
        }
        batch.setCnt(cnt);
        batch.setTotalAmount(total);
        batchMapper.updateById(batch);
        auditService.log("commission.settle", "settle_batch", batch.getId(), "结算 " + cnt + " 行,合计 " + total);
        return batch.getBatchNo();
    }

    /** 合同终止时无条件作废未结算的正向签约奖。 */
    @Transactional
    public void voidUnsettledBySource(int sourceType, Long sourceId, String reason) {
        List<MktReferralOrder> orders = orderMapper.selectList(new LambdaQueryWrapper<MktReferralOrder>()
                .eq(MktReferralOrder::getSourceType, sourceType)
                .eq(MktReferralOrder::getSourceId, sourceId));
        for (MktReferralOrder o : orders) {
            List<MktPromoterCommission> rows = lockOrderRows(o.getId());
            for (MktPromoterCommission row : rows) {
                if (!original(row) || gate(row) == 2) continue;
                if (Integer.valueOf(C_FROZEN).equals(row.getStatus()) || Integer.valueOf(C_SETTLEABLE).equals(row.getStatus()))
                    voidOne(row, reason);
                else if (gate(row) == 1) updateReceiptGate(row, 2, revision(row));
            }
        }
    }

    // ---------------- 内部 ----------------

    /**
     * 解析计佣分润的链路与阶梯标准：
     * 若计佣来源关联了一份已锁定分佣标准快照的服务合同（升级前老合同），则严格使用该合同签约时冻结的职级链与分佣阶梯，
     * 不受成交伙伴后续升级影响；升级后新签的合同使用新合同快照（新职级标准）。
     */
    private SplitRequest resolveContractSplitRequest(CommissionEvent ev, MktPromoter seller) {
        if (contractMapper != null && ev.sourceId() != null
                && (ev.sourceType() == SOURCE_PLATFORM_FEE || ev.sourceType() == SOURCE_CONTRACT_BONUS)) {
            com.zhyq.park.marketing.entity.MktServiceContract contract = contractMapper.selectById(ev.sourceId());
            if (contract != null && (ev.customerId() == null || java.util.Objects.equals(contract.getCustomerId(), ev.customerId()))) {
                var snap = MktContractCommissionSnapshotHelper.fromJson(contract.getCommissionChainSnapshot());
                if (snap != null && snap.chain() != null && !snap.chain().isEmpty()
                        && snap.ladder() != null && !snap.ladder().isEmpty()) {
                    return new SplitRequest(ev.poolAmount(), snap.chain(), snap.ladder());
                }
                if (contract.getPartnerPositionSnapshot() != null && !contract.getPartnerPositionSnapshot().isBlank()) {
                    String frozenPos = contract.getPartnerPositionSnapshot().trim().toUpperCase();
                    List<com.zhyq.park.marketing.engine.ChainNode> liveChain = ladderResolver.chainOf(seller);
                    java.util.List<com.zhyq.park.marketing.engine.ChainNode> frozenChain = new java.util.ArrayList<>(liveChain.size());
                    for (int i = 0; i < liveChain.size(); i++) {
                        var node = liveChain.get(i);
                        if (i == 0 && java.util.Objects.equals(node.promoterId(), seller.getId())) {
                            frozenChain.add(new com.zhyq.park.marketing.engine.ChainNode(
                                    node.promoterId(), frozenPos, node.status(), node.internal()));
                        } else {
                            frozenChain.add(node);
                        }
                    }
                    java.util.Map<String, Integer> ladder = new java.util.LinkedHashMap<>(ladderResolver.resolve(seller));
                    if (contract.getCommissionRateSnapshot() != null && contract.getCommissionRateSnapshot().signum() > 0) {
                        ladder.put(frozenPos, Math.min(100, contract.getCommissionRateSnapshot().intValue()));
                    }
                    return new SplitRequest(ev.poolAmount(), frozenChain, ladder);
                }
            }
        }
        return new SplitRequest(ev.poolAmount(), ladderResolver.chainOf(seller), ladderResolver.resolve(seller));
    }

    private MktReferralOrder findOrder(int sourceType, String sourceNo, Long warehouseId) {
        return orderMapper.selectOne(new LambdaQueryWrapper<MktReferralOrder>()
                .eq(MktReferralOrder::getSourceType, sourceType)
                .eq(MktReferralOrder::getSourceNo, sourceNo)
                .eq(sourceType == SOURCE_OUTBOUND && warehouseId != null, MktReferralOrder::getWarehouseId, warehouseId)
                .isNull(sourceType == SOURCE_OUTBOUND && warehouseId == null, MktReferralOrder::getWarehouseId)
                .last("limit 1 FOR UPDATE"));
    }

    private static void requireSameOwner(MktReferralOrder old, CommissionEvent ev) {
        if (ev.sourceType() == SOURCE_OUTBOUND && (!java.util.Objects.equals(old.getWarehouseId(), ev.warehouseId())
                || !java.util.Objects.equals(old.getCustomerId(), ev.customerId())
                || !java.util.Objects.equals(old.getSourceId(), ev.sourceId())))
            throw new BizException("同号订单已属于其他云仓、客户或合同,禁止覆盖");
    }

    private List<MktPromoterCommission> lockOrderRows(Long orderId) {
        var query = new LambdaQueryWrapper<MktPromoterCommission>()
                .eq(MktPromoterCommission::getReferralOrderId, orderId);
        var rows = commissionMapper.selectList(query);
        rows.stream().map(MktPromoterCommission::getPromoterId).filter(java.util.Objects::nonNull)
                .distinct().sorted().forEach(promoterMapper::selectForUpdate);
        // Current read after the account lock observes a withdrawal that committed while we waited.
        return commissionMapper.selectList(new LambdaQueryWrapper<MktPromoterCommission>()
                .eq(MktPromoterCommission::getReferralOrderId, orderId)
                .orderByAsc(MktPromoterCommission::getId).last("FOR UPDATE"));
    }

    private void cancelPendingWithdrawal(MktPromoterCommission row, String reason) {
        if (row.getWithdrawalId() == null || Integer.valueOf(C_WITHDRAWN).equals(row.getStatus())) return;
        Long id = row.getWithdrawalId();
        int n = withdrawalMapper.update(null, new LambdaUpdateWrapper<com.zhyq.park.marketing.entity.MktWithdrawal>()
                .eq(com.zhyq.park.marketing.entity.MktWithdrawal::getId, id)
                .eq(com.zhyq.park.marketing.entity.MktWithdrawal::getPromoterId, row.getPromoterId())
                .in(com.zhyq.park.marketing.entity.MktWithdrawal::getStatus, MktWithdrawalService.WS_PENDING, MktWithdrawalService.WS_APPROVED)
                .set(com.zhyq.park.marketing.entity.MktWithdrawal::getStatus, MktWithdrawalService.WS_REJECTED)
                .set(com.zhyq.park.marketing.entity.MktWithdrawal::getRejectReason, "佣金扣回自动驳回: " + reason)
                .set(com.zhyq.park.marketing.entity.MktWithdrawal::getAuditBy, "system")
                .set(com.zhyq.park.marketing.entity.MktWithdrawal::getAuditAt, LocalDateTime.now()));
        // Multiple rows of this order can share the same withdrawal, already cancelled by the first row.
        if (n == 0) {
            var current = withdrawalMapper.selectOne(new LambdaQueryWrapper<com.zhyq.park.marketing.entity.MktWithdrawal>()
                    .eq(com.zhyq.park.marketing.entity.MktWithdrawal::getId, id).last("FOR UPDATE"));
            if (current == null || !Integer.valueOf(MktWithdrawalService.WS_REJECTED).equals(current.getStatus()))
                throw new BizException("提现状态已变化,佣金扣回已回滚,请重试");
        }
        commissionMapper.update(null, new LambdaUpdateWrapper<MktPromoterCommission>()
                .eq(MktPromoterCommission::getWithdrawalId, id).eq(MktPromoterCommission::getPromoterId, row.getPromoterId())
                .set(MktPromoterCommission::getWithdrawalId, null)
                .set(MktPromoterCommission::getWithdrawalAmount, null));
        row.setWithdrawalId(null); row.setWithdrawalAmount(null);
        if (n > 0) auditService.log("withdrawal.reject", "withdrawal", id, "佣金扣回自动驳回: " + reason);
    }

    private static MktReferralOrder newOrder(CommissionEvent ev) {
        MktReferralOrder o = new MktReferralOrder();
        o.setSourceType(ev.sourceType());
        o.setSourceNo(ev.sourceNo());
        o.setSourceId(ev.sourceId());
        o.setCustomerId(ev.customerId());
        o.setPromoterId(ev.sellerPromoterId());
        o.setCustomerGrade(ev.grade());
        o.setPoolFactor(ev.poolFactor());
        o.setBaseAmount(ev.baseAmount());
        if (ev.sourceType() == SOURCE_OUTBOUND) o.setServiceFee(ev.baseAmount());
        o.setQty(ev.qty()); o.setPackages(ev.packages()); o.setGoodsAmount(ev.goodsAmount()); o.setLogisticsNo(ev.logisticsNo());
        o.setPoolAmount(ev.poolAmount());
        o.setBaseMode(ev.sourceType() == SOURCE_LEASE ? 4 : 1);
        o.setStatus(ORDER_CONFIRMED);
        o.setEventTime(ev.eventTime() == null ? LocalDateTime.now() : ev.eventTime());
        o.setConfirmTime(LocalDateTime.now());
        o.setProjectId(ev.projectId());
        o.setWarehouseId(ev.warehouseId());
        return o;
    }

    private static MktPromoterCommission newPerOrderCommission(MktReferralOrder order, CommissionEvent ev,
            Long promoterId, String positionCode, BigDecimal perOrder, int orderCount) {
        MktPromoterCommission c = new MktPromoterCommission();
        c.setReferralOrderId(order.getId()); c.setPromoterId(promoterId); c.setPositionCode(positionCode);
        // 兼容非空的历史字段；新模式只解释 amountPerOrder / orderCount，不伪造百分比。
        c.setSharePct(0); c.setDiffPct(0); c.setRate(BigDecimal.ZERO); c.setBaseAmount(ev.baseAmount());
        c.setPricingId(order.getPricingId()); c.setAmountPerOrder(perOrder); c.setOrderCount(orderCount);
        c.setAmount(perOrder.multiply(BigDecimal.valueOf(orderCount))); c.setSign(SIGN_POSITIVE); c.setStatus(C_FROZEN);
        c.setUnfreezeAt(ev.unfreezeAt()); c.setProjectId(ev.projectId());
        return c;
    }

    private static MktPromoterCommission newCommission(MktReferralOrder order, CommissionEvent ev, Split s) {
        MktPromoterCommission c = new MktPromoterCommission();
        c.setReferralOrderId(order.getId());
        c.setPromoterId(s.promoterId());
        c.setPositionCode(s.positionCode());
        c.setSharePct(s.sharePct());
        c.setDiffPct(s.diffPct());
        c.setBaseAmount(ev.baseAmount());
        // 实际比例 = poolFactor × diff / 100:租赁是"月数",入仓是"%",口径见 crm_referral_order.pool_factor 注释
        c.setRate(ev.poolFactor().multiply(BigDecimal.valueOf(s.diffPct())).divide(HUNDRED, 4, RoundingMode.HALF_UP));
        c.setAmount(s.amount());
        c.setSign(SIGN_POSITIVE);
        c.setAdjustmentSequence(0); c.setReceiptRevision(0); c.setReceiptSuspended(0);
        c.setStatus(C_FROZEN);
        c.setUnfreezeAt(ev.unfreezeAt());
        c.setProjectId(ev.projectId());
        return c;
    }

    private int unfreezeOne(MktPromoterCommission c) {
        int updated = commissionMapper.update(null, new LambdaUpdateWrapper<MktPromoterCommission>()
                .eq(MktPromoterCommission::getId, c.getId())
                .eq(MktPromoterCommission::getStatus, C_FROZEN)
                .ne(MktPromoterCommission::getReceiptSuspended, 2)
                .set(MktPromoterCommission::getStatus, C_SETTLEABLE));
        if (updated == 1) {
            eventPublisher.publishEvent(new DomainEvent.CommissionUnfrozen(
                    c.getId(), c.getPromoterId(), c.getAmount(), LocalDateTime.now()));
        }
        return updated;
    }

    private void voidOne(MktPromoterCommission c, String reason) {
        if (!Integer.valueOf(SIGN_POSITIVE).equals(c.getSign())) {
            throw new BizException("扣回流水不可作废结算");
        }
        int updated = commissionMapper.update(null, new LambdaUpdateWrapper<MktPromoterCommission>()
                .eq(MktPromoterCommission::getId, c.getId())
                .in(MktPromoterCommission::getStatus, C_FROZEN, C_SETTLEABLE)
                .isNull(MktPromoterCommission::getWithdrawalId)
                .eq(MktPromoterCommission::getSign, SIGN_POSITIVE)
                .set(MktPromoterCommission::getStatus, C_VOID)
                .set(MktPromoterCommission::getReceiptSuspended, 2)
                .set(MktPromoterCommission::getVoidReason, reason));
        if (updated == 0) {
            throw new BizException("流水 " + c.getId() + " 当前状态不可作废,请刷新后重试");
        }
    }

    private static int gate(MktPromoterCommission c) { return c.getReceiptSuspended() == null ? 0 : c.getReceiptSuspended(); }
    private static int revision(MktPromoterCommission c) { return c.getReceiptRevision() == null ? 0 : c.getReceiptRevision(); }
    private static boolean original(MktPromoterCommission c) {
        return Integer.valueOf(SIGN_POSITIVE).equals(c.getSign())
                && (c.getAdjustmentSequence() == null || c.getAdjustmentSequence() == 0);
    }
    private static boolean paidOrSettled(MktPromoterCommission c) {
        return Integer.valueOf(C_SETTLED).equals(c.getStatus()) || Integer.valueOf(C_WITHDRAWN).equals(c.getStatus());
    }
    private void updateReceiptGate(MktPromoterCommission src, int suspended, int cycle) {
        int n = commissionMapper.update(null, new LambdaUpdateWrapper<MktPromoterCommission>()
                .eq(MktPromoterCommission::getId, src.getId()).eq(MktPromoterCommission::getSign, SIGN_POSITIVE)
                .eq(MktPromoterCommission::getAdjustmentSequence, 0)
                .eq(MktPromoterCommission::getReceiptSuspended, gate(src))
                .eq(MktPromoterCommission::getReceiptRevision, revision(src))
                .set(MktPromoterCommission::getReceiptSuspended, suspended)
                .set(MktPromoterCommission::getReceiptRevision, cycle));
        if (n != 1) throw new BizException("佣金资格已变化,本次收款调整已回滚,请重试");
        src.setReceiptSuspended(suspended); src.setReceiptRevision(cycle);
    }
    private void insertReceiptAdjustment(MktPromoterCommission src, int sign, int cycle, String reason) {
        MktPromoterCommission row = new MktPromoterCommission();
        row.setReferralOrderId(src.getReferralOrderId()); row.setPromoterId(src.getPromoterId());
        row.setPositionCode(src.getPositionCode()); row.setSharePct(src.getSharePct()); row.setDiffPct(src.getDiffPct());
        row.setBaseAmount(src.getBaseAmount()); row.setRate(src.getRate()); row.setProjectId(src.getProjectId());
        row.setPricingId(src.getPricingId()); row.setAmountPerOrder(src.getAmountPerOrder()); row.setOrderCount(src.getOrderCount());
        row.setAmount(sign == SIGN_POSITIVE ? src.getAmount() : src.getAmount().negate());
        row.setSign(sign); row.setAdjustmentSequence(cycle); row.setVoidReason(reason);
        row.setStatus(sign == SIGN_POSITIVE ? C_SETTLED : C_SETTLEABLE);
        // The source row lock plus this unique (order,payee,sign,sequence) key protect retries and races.
        commissionMapper.insert(row);
    }

    private void insertClawbackRow(MktPromoterCommission src, String reason) {
        MktPromoterCommission back = new MktPromoterCommission();
        back.setReferralOrderId(src.getReferralOrderId());
        back.setPromoterId(src.getPromoterId());
        back.setPositionCode(src.getPositionCode());
        back.setSharePct(src.getSharePct());
        back.setDiffPct(src.getDiffPct());
        back.setBaseAmount(src.getBaseAmount());
        back.setRate(src.getRate());
        back.setPricingId(src.getPricingId()); back.setAmountPerOrder(src.getAmountPerOrder()); back.setOrderCount(src.getOrderCount());
        back.setAmount(src.getAmount().negate());
        back.setSign(SIGN_CLAWBACK);
        back.setAdjustmentSequence(0);
        back.setStatus(C_SETTLEABLE);
        back.setVoidReason(reason);
        back.setProjectId(src.getProjectId());
        try {
            commissionMapper.insert(back);
        } catch (DuplicateKeyException dup) {
            log.info("[mkt] 扣回行已存在,跳过: order={} promoter={}", src.getReferralOrderId(), src.getPromoterId());
        }
    }
}
