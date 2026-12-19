package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 云仓差额履约款（对齐 ZHYQ-DEV-MKT-V3.1 第八章月度日历 15 日 24:00 节点：
 * 「15~20 号凭物流专票向统收云仓付差额履约款（自动扣除 100% 背靠背理赔）」）。
 *
 * <ul>
 *   <li>付款对象是 V3 台账中收款角色为 WAREHOUSE 的流水，只取已解冻、尚未并入任何付款的流水。</li>
 *   <li>应付金额 = 已解冻履约款净额 − 已定责待扣的背靠背理赔。净额不大于 0 时不付款、不并入流水、不扣理赔，留待后续月份。</li>
 *   <li>已收验物流专票的价税合计须与应付金额完全相等，否则不付款，列入待处理交财务。</li>
 *   <li>云仓主数据没有纳税人识别号，销方识别号以该仓首次收验的专票为准，同一仓的专票销方识别号须一致。</li>
 *   <li>付款分两步：先按结算月生成待付款记录并占用台账流水与理赔工单，财务登记银行付款凭证后才记为已付款。</li>
 * </ul>
 *
 * <p>手册未规定物流专票的税率与品目，这里不设硬校验，税率按票面登记。金额对不上一律不付款、不估算。</p>
 */
@Service
public class WarehousePerformancePaymentService {

    public static final String STATUS_READY = "READY_TO_TRANSFER";
    public static final String STATUS_PAID = "PAID";
    public static final String STATUS_PAUSED = "PAUSED_NEGATIVE_CARRYOVER";
    public static final String ROLE = "WAREHOUSE";

    static final String ACTION_INVOICE = "finance.warehouse_invoice.register";
    static final String ACTION_INVOICE_VOID = "finance.warehouse_invoice.void";
    static final String ACTION_PAYMENT_PREPARE = "finance.warehouse_payment.prepare";
    static final String ACTION_PAYMENT_PAID = "finance.warehouse_payment.paid";

    private static final Pattern TAX_NO = Pattern.compile("[0-9A-HJ-NPQRTUWXY]{18}");
    private static final Pattern INVOICE_NO = Pattern.compile("[0-9A-Za-z]{1,32}");

    private final V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    private final V3Mappers.WarehouseInvoiceMapper invoiceMapper;
    private final V3Mappers.WarehousePaymentMapper paymentMapper;
    private final MktAuditService audit;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbc;

    @Value("${zhyq.marketing.v31.ledger-cutover-date:}")
    private String ledgerCutoverDate;

    public WarehousePerformancePaymentService(V3Mappers.CommissionV3LedgerMapper ledgerMapper,
                                             V3Mappers.WarehouseInvoiceMapper invoiceMapper,
                                             V3Mappers.WarehousePaymentMapper paymentMapper,
                                             MktAuditService audit, ObjectMapper objectMapper, JdbcTemplate jdbc) {
        this.ledgerMapper = ledgerMapper;
        this.invoiceMapper = invoiceMapper;
        this.paymentMapper = paymentMapper;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
    }

    public record InvoiceView(Long id, Long warehouseId, String settleMonth, String invoiceCode, String invoiceNo,
                              String sellerTaxNo, BigDecimal amount, Integer vatRatePct, LocalDate invoiceDate,
                              String invoiceFile, String status, String voidReason) {}

    /** 收验登记云仓物流专票；同一仓的销方识别号须一致，同一张发票不能重复登记。 */
    @Transactional
    public InvoiceView registerInvoice(InvoiceView draft, String operator) {
        if (draft == null || draft.warehouseId() == null) throw new BizException(400, "请指定云仓");
        Long tenantId = requireWarehouse(draft.warehouseId());
        String month = requireMonth(draft.settleMonth());
        String operatorName = requireText(operator, "操作人", 64);
        String seller = draft.sellerTaxNo() == null ? "" : draft.sellerTaxNo().trim().toUpperCase();
        if (!TAX_NO.matcher(seller).matches()) throw new BizException(400, "销方纳税人识别号须为 18 位统一社会信用代码");
        String knownSeller = knownSeller(draft.warehouseId());
        if (knownSeller != null && !knownSeller.equals(seller)) {
            throw new BizException("专票销方识别号与该仓此前收验的专票不一致");
        }
        BigDecimal amount = draft.amount();
        if (amount == null || amount.signum() <= 0) throw new BizException(400, "专票价税合计须大于 0");
        if (amount.scale() > 2) throw new BizException(400, "专票价税合计最多两位小数");
        if (amount.compareTo(new BigDecimal("9999999999999999")) >= 0) throw new BizException(400, "专票金额超出允许范围");
        Integer rate = draft.vatRatePct();
        if (rate == null || rate <= 0 || rate > 13) throw new BizException(400, "请按票面填写征收率");
        String invoiceNo = draft.invoiceNo() == null ? "" : draft.invoiceNo().trim().toUpperCase();
        if (!INVOICE_NO.matcher(invoiceNo).matches()) throw new BizException(400, "发票号码须为 1 至 32 位字母或数字");
        String invoiceCode = draft.invoiceCode() == null ? "" : draft.invoiceCode().trim().toUpperCase();
        if (invoiceCode.length() > 32) throw new BizException(400, "发票代码不能超过 32 位");
        if (draft.invoiceDate() == null) throw new BizException(400, "请填写开票日期");
        String file = requireText(draft.invoiceFile(), "发票影像文件", 512);
        Long duplicated = invoiceMapper.selectCount(new LambdaQueryWrapper<V3Entities.WarehouseInvoice>()
                .eq(V3Entities.WarehouseInvoice::getTenantId, tenantId)
                .eq(V3Entities.WarehouseInvoice::getInvoiceCode, invoiceCode)
                .eq(V3Entities.WarehouseInvoice::getInvoiceNo, invoiceNo));
        if (duplicated != null && duplicated > 0) throw new BizException("该发票已登记，不能重复收验");

        var row = new V3Entities.WarehouseInvoice();
        row.setTenantId(tenantId);
        row.setWarehouseId(draft.warehouseId());
        row.setSettleMonth(month);
        row.setInvoiceCode(invoiceCode);
        row.setInvoiceNo(invoiceNo);
        row.setSellerTaxNo(seller);
        row.setAmount(amount);
        row.setVatRatePct(rate);
        row.setInvoiceDate(draft.invoiceDate());
        row.setInvoiceFile(file);
        row.setStatus("VERIFIED");
        row.setRegisteredBy(operatorName);
        row.setRegisteredAt(LocalDateTime.now());
        invoiceMapper.insert(row);
        var after = view(row);
        audit.log(ACTION_INVOICE, "warehouse_invoice", row.getId(),
                month + " 收验云仓物流专票 " + displayNo(row) + " 价税合计 " + amount.toPlainString(), null, after);
        return after;
    }

    /** 作废收验登记；已生成付款记录的结算月不能作废专票。 */
    @Transactional
    public InvoiceView voidInvoice(Long invoiceId, String reason, String operator) {
        if (invoiceId == null) throw new BizException(400, "请指定专票");
        String note = requireText(reason, "作废原因", 255);
        String operatorName = requireText(operator, "操作人", 64);
        var row = invoiceMapper.selectOne(new LambdaQueryWrapper<V3Entities.WarehouseInvoice>()
                .eq(V3Entities.WarehouseInvoice::getId, invoiceId).last("FOR UPDATE"));
        if (row == null) throw new BizException("专票登记不存在");
        if (!"VERIFIED".equals(row.getStatus())) throw new BizException("该专票登记已作废");
        Long used = paymentMapper.selectCount(new LambdaQueryWrapper<V3Entities.WarehousePayment>()
                .eq(V3Entities.WarehousePayment::getWarehouseId, row.getWarehouseId())
                .eq(V3Entities.WarehousePayment::getSettleMonth, row.getSettleMonth())
                .in(V3Entities.WarehousePayment::getStatus, STATUS_READY, STATUS_PAID));
        if (used != null && used > 0) throw new BizException("该结算月已生成付款记录，不能作废专票");
        var before = view(row);
        row.setStatus("VOID");
        row.setVoidReason(note);
        row.setVoidedBy(operatorName);
        row.setVoidedAt(LocalDateTime.now());
        invoiceMapper.updateById(row);
        audit.log(ACTION_INVOICE_VOID, "warehouse_invoice", row.getId(), note, before, view(row));
        return view(row);
    }

    public List<InvoiceView> invoices(Long warehouseId, String settleMonth) {
        if (settleMonth != null) requireMonth(settleMonth);
        return invoiceMapper.selectList(new LambdaQueryWrapper<V3Entities.WarehouseInvoice>()
                        .eq(warehouseId != null, V3Entities.WarehouseInvoice::getWarehouseId, warehouseId)
                        .eq(settleMonth != null, V3Entities.WarehouseInvoice::getSettleMonth, settleMonth)
                        .orderByAsc(V3Entities.WarehouseInvoice::getId))
                .stream().map(WarehousePerformancePaymentService::view).toList();
    }

    public record Bill(Long warehouseId, Long tenantId, int sourceCount, BigDecimal gross, BigDecimal reversal,
                       BigDecimal ledgerNet, BigDecimal pendingClaims, BigDecimal claimDeduct,
                       BigDecimal payable, BigDecimal invoiced, String blockReason) {}

    /** 按结算月预览各云仓的应付履约款与暂不付款的原因；只读，不占用台账流水，不扣理赔。 */
    public List<Bill> preview(String settleMonth) {
        requireMonth(settleMonth);
        List<Bill> bills = new ArrayList<>();
        for (Long warehouseId : warehouses(settleMonth)) {
            var sources = sources(warehouseId, settleMonth, null, false);
            var totals = totals(sources);
            var claims = pendingClaims(warehouseId, false);
            BigDecimal deduct = deduct(totals.net(), claims);
            BigDecimal payable = totals.net().subtract(deduct);
            BigDecimal invoiced = invoiced(warehouseId, settleMonth);
            String block;
            if (prepared(warehouseId, settleMonth)) block = "该结算月已生成付款记录";
            else if (payable.signum() <= 0) block = "净额扣除理赔后不大于 0，暂不付款并结转";
            else if (invoiced.compareTo(payable) != 0) {
                block = "已收验专票价税合计 " + invoiced.toPlainString() + " 元，与应付金额 " + payable.toPlainString() + " 元不一致";
            } else block = null;
            bills.add(new Bill(warehouseId, tenantOf(sources, warehouseId), totals.count(), totals.gross(),
                    totals.reversal(), totals.net(), sum(claims), deduct, payable, invoiced, block));
        }
        return bills;
    }

    /**
     * 按结算月生成云仓差额履约款付款记录（15~20 日节点）。同一仓同一结算月只生成一次；
     * 净额扣除理赔后不大于 0 的暂停并结转；专票与应付金额不一致的不付款，留待补正后重新生成。
     */
    @Transactional
    public Map<String, Object> prepare(String settleMonth, String operator) {
        requireMonth(settleMonth);
        String operatorName = requireText(operator, "操作人", 64);
        int ready = 0;
        int paused = 0;
        int held = 0;
        int skipped = 0;
        Map<Long, String> pending = new LinkedHashMap<>();
        for (Long warehouseId : warehouses(settleMonth)) {
            if (prepared(warehouseId, settleMonth)) {
                skipped++;
                continue;
            }
            var sources = sources(warehouseId, settleMonth, null, true);
            var totals = totals(sources);
            var claims = pendingClaims(warehouseId, true);
            BigDecimal deduct = deduct(totals.net(), claims);
            BigDecimal payable = totals.net().subtract(deduct);
            BigDecimal invoiced = invoiced(warehouseId, settleMonth);
            boolean isPaused = payable.signum() <= 0;
            if (!isPaused && invoiced.compareTo(payable) != 0) {
                held++;
                pending.put(warehouseId, "已收验专票价税合计 " + invoiced.toPlainString()
                        + " 元，与应付金额 " + payable.toPlainString() + " 元不一致");
                continue;
            }
            Long tenantId = tenantOf(sources, warehouseId);
            var row = new V3Entities.WarehousePayment();
            row.setTenantId(tenantId);
            row.setWarehouseId(warehouseId);
            row.setSettleMonth(settleMonth);
            row.setSellerTaxNo(isPaused ? "" : knownSeller(warehouseId));
            row.setSourceCount(isPaused ? 0 : totals.count());
            row.setGrossAmount(totals.gross());
            row.setReversalAmount(totals.reversal());
            row.setClaimDeductAmount(isPaused ? new BigDecimal("0.00") : deduct);
            row.setPayableAmount(isPaused ? new BigDecimal("0.00") : payable);
            row.setCarryOver(isPaused ? payable : new BigDecimal("0.00"));
            row.setStatus(isPaused ? STATUS_PAUSED : STATUS_READY);
            List<Long> deductedClaims = isPaused ? List.of() : claimIdsUpTo(claims, deduct);
            List<Long> ids = isPaused ? List.of() : sources.stream().map(V3Entities.CommissionV3Ledger::getId).toList();
            row.setPreparedBy(operatorName);
            row.setPreparedAt(LocalDateTime.now());
            paymentMapper.insert(row);
            if (isPaused) {
                paused++;
            } else {
                claimLedger(ids, tenantId, settleMonth);
                deductClaims(deductedClaims, row.getId());
                ready++;
            }
            row.setSourceIdsJson(isPaused ? null : toJson(ids));
            row.setClaimIdsJson(isPaused || deductedClaims.isEmpty() ? null : toJson(deductedClaims));
            paymentMapper.updateById(row);
            audit.log(ACTION_PAYMENT_PREPARE, "warehouse_payment", row.getId(),
                    settleMonth + " " + (isPaused ? "净额扣除理赔后不大于 0，暂不付款并结转" : "生成待付款"), null, view(row));
        }
        return Map.of("calendarNode", "DAY_15_WAREHOUSE_PERFORMANCE_PAYMENT", "settleMonth", settleMonth,
                "readyToTransfer", ready, "pausedNegativeCarryover", paused, "heldForManualReview", held,
                "alreadyPrepared", skipped, "pendingManualReview", pending);
    }

    public record PaymentView(Long id, Long warehouseId, String settleMonth, String sellerTaxNo, int sourceCount,
                              BigDecimal grossAmount, BigDecimal reversalAmount, BigDecimal claimDeductAmount,
                              BigDecimal payableAmount, BigDecimal carryOver, String status,
                              String transferVoucher, String paidBy, LocalDateTime paidAt) {}

    public List<PaymentView> payments(String settleMonth, Long warehouseId) {
        if (settleMonth != null) requireMonth(settleMonth);
        return paymentMapper.selectList(new LambdaQueryWrapper<V3Entities.WarehousePayment>()
                        .eq(settleMonth != null, V3Entities.WarehousePayment::getSettleMonth, settleMonth)
                        .eq(warehouseId != null, V3Entities.WarehousePayment::getWarehouseId, warehouseId)
                        .orderByDesc(V3Entities.WarehousePayment::getSettleMonth)
                        .orderByAsc(V3Entities.WarehousePayment::getWarehouseId))
                .stream().map(WarehousePerformancePaymentService::view).toList();
    }

    /** 财务登记银行付款凭证后，付款记录与其并入的台账流水才记为已付款。 */
    @Transactional
    public PaymentView confirmPaid(Long paymentId, String transferVoucher, String transferFile, String operator) {
        if (paymentId == null) throw new BizException(400, "请指定付款记录");
        String voucher = requireText(transferVoucher, "银行付款凭证号", 128);
        String operatorName = requireText(operator, "操作人", 64);
        var row = paymentMapper.selectOne(new LambdaQueryWrapper<V3Entities.WarehousePayment>()
                .eq(V3Entities.WarehousePayment::getId, paymentId).last("FOR UPDATE"));
        if (row == null) throw new BizException("付款记录不存在");
        if (!STATUS_READY.equals(row.getStatus())) throw new BizException("只有待付款的记录可以登记付款");
        var before = view(row);
        for (Long id : readIds(row.getSourceIdsJson())) {
            int updated = jdbc.update("""
                    UPDATE crm_commission_v3_ledger SET hold_status='PAID_OUT'
                    WHERE id=? AND tenant_id=? AND payroll_claim_month=? AND payee_role='WAREHOUSE'
                      AND hold_status IN ('CUSTOMER_PAID','REVERSAL')
                    """, id, row.getTenantId(), row.getSettleMonth());
            if (updated != 1) throw new BizException("并入付款的台账流水状态已变化，请核对后重试");
        }
        row.setStatus(STATUS_PAID);
        row.setTransferVoucher(voucher);
        row.setTransferFile(transferFile == null || transferFile.isBlank() ? null : transferFile.trim());
        row.setPaidBy(operatorName);
        row.setPaidAt(LocalDateTime.now());
        paymentMapper.updateById(row);
        audit.log(ACTION_PAYMENT_PAID, "warehouse_payment", row.getId(),
                row.getSettleMonth() + " 登记付款凭证 " + voucher, before, view(row));
        return view(row);
    }

    /** 仅纳入平台统收(SETTLE_PARK)或未建 V3 扩展的合同流水，排除过渡期云仓代收(SETTLE_TRUST_WH)防止重复付款。 */
    private static final String SETTLE_PARK_ONLY_CONDITION =
            "NOT EXISTS (SELECT 1 FROM crm_contract_v3_ext e "
                    + "WHERE e.contract_id = crm_commission_v3_ledger.contract_id "
                    + "AND e.tenant_id = crm_commission_v3_ledger.tenant_id "
                    + "AND COALESCE(e.settle_channel, 'SETTLE_PARK') <> 'SETTLE_PARK')";

    /** 结算月及之前已解冻、尚未并入付款的云仓履约款流水。 */
    private List<V3Entities.CommissionV3Ledger> sources(Long warehouseId, String settleMonth, Long tenantId,
                                                        boolean lock) {
        var query = new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getPayeeRole, ROLE)
                .eq(V3Entities.CommissionV3Ledger::getPayeeId, warehouseId)
                .eq(tenantId != null, V3Entities.CommissionV3Ledger::getTenantId, tenantId)
                .apply(LedgerCutover.payrollSourceCondition(LedgerCutover.parse(ledgerCutoverDate)))
                .apply(SETTLE_PARK_ONLY_CONDITION)
                .le(V3Entities.CommissionV3Ledger::getSettleMonth, settleMonth)
                .in(V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID", "REVERSAL")
                .apply("payroll_claim_month IS NULL")
                .orderByAsc(V3Entities.CommissionV3Ledger::getId);
        if (lock) query.last("FOR UPDATE");
        return ledgerMapper.selectList(query);
    }

    private LinkedHashSet<Long> warehouses(String settleMonth) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (var row : ledgerMapper.selectList(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .select(V3Entities.CommissionV3Ledger::getPayeeId)
                .eq(V3Entities.CommissionV3Ledger::getPayeeRole, ROLE)
                .gt(V3Entities.CommissionV3Ledger::getPayeeId, 0L)
                .apply(LedgerCutover.payrollSourceCondition(LedgerCutover.parse(ledgerCutoverDate)))
                .apply(SETTLE_PARK_ONLY_CONDITION)
                .le(V3Entities.CommissionV3Ledger::getSettleMonth, settleMonth)
                .in(V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID", "REVERSAL")
                .apply("payroll_claim_month IS NULL")
                .orderByAsc(V3Entities.CommissionV3Ledger::getId))) {
            if (row.getPayeeId() != null) ids.add(row.getPayeeId());
        }
        return ids;
    }

    private record Claim(Long id, BigDecimal amount) {}

    /** 已定责待扣的背靠背理赔；生成付款记录时按工单顺序加锁，预览时不加锁。 */
    private List<Claim> pendingClaims(Long warehouseId, boolean lock) {
        return jdbc.query("""
                        SELECT id, approved_payout FROM crm_warehouse_claim_order
                         WHERE warehouse_id=? AND deduct_status='PENDING_DEDUCT' AND approved_payout > 0
                         ORDER BY id ASC %s
                        """.formatted(lock ? "FOR UPDATE" : ""),
                (rs, i) -> new Claim(rs.getLong("id"), rs.getBigDecimal("approved_payout")), warehouseId);
    }

    /** 本次可扣除的理赔合计：不超过履约款净额，剩余理赔保持待扣。 */
    private static BigDecimal deduct(BigDecimal net, List<Claim> claims) {
        if (net.signum() <= 0) return new BigDecimal("0.00");
        BigDecimal remaining = net;
        BigDecimal deduct = new BigDecimal("0.00");
        for (Claim claim : claims) {
            BigDecimal part = claim.amount().min(remaining);
            deduct = deduct.add(part);
            remaining = remaining.subtract(part);
            if (remaining.signum() <= 0) break;
        }
        return deduct;
    }

    private static List<Long> claimIdsUpTo(List<Claim> claims, BigDecimal deduct) {
        List<Long> ids = new ArrayList<>();
        BigDecimal used = new BigDecimal("0.00");
        for (Claim claim : claims) {
            if (used.compareTo(deduct) >= 0) break;
            ids.add(claim.id());
            used = used.add(claim.amount());
        }
        return ids;
    }

    private void deductClaims(List<Long> claimIds, Long paymentId) {
        for (Long claimId : claimIds) {
            int updated = jdbc.update("""
                    UPDATE crm_warehouse_claim_order
                       SET deduct_status='DEDUCTED_IN_SETTLEMENT', performance_payment_id=?
                     WHERE id=? AND deduct_status='PENDING_DEDUCT'
                    """, paymentId, claimId);
            if (updated != 1) throw new BizException("理赔工单的扣除状态已变化，请重新生成付款记录");
        }
    }

    private void claimLedger(List<Long> ids, Long tenantId, String settleMonth) {
        for (int from = 0; from < ids.size(); from += 500) {
            var batch = ids.subList(from, Math.min(ids.size(), from + 500));
            int updated = ledgerMapper.update(null, new LambdaUpdateWrapper<V3Entities.CommissionV3Ledger>()
                    .in(V3Entities.CommissionV3Ledger::getId, batch)
                    .eq(V3Entities.CommissionV3Ledger::getTenantId, tenantId)
                    .apply("payroll_claim_month IS NULL").setSql("payroll_claim_month={0}", settleMonth));
            if (updated != batch.size()) throw new BizException("履约款流水状态已变化，请重新生成付款记录");
        }
    }

    private boolean prepared(Long warehouseId, String settleMonth) {
        Long count = paymentMapper.selectCount(new LambdaQueryWrapper<V3Entities.WarehousePayment>()
                .eq(V3Entities.WarehousePayment::getWarehouseId, warehouseId)
                .eq(V3Entities.WarehousePayment::getSettleMonth, settleMonth));
        return count != null && count > 0;
    }

    private BigDecimal invoiced(Long warehouseId, String settleMonth) {
        BigDecimal invoiced = new BigDecimal("0.00");
        for (var invoice : invoices(warehouseId, settleMonth)) {
            if ("VERIFIED".equals(invoice.status())) invoiced = invoiced.add(invoice.amount());
        }
        return scale(invoiced);
    }

    /** 该仓已收验专票的销方识别号；没有已收验专票时为空。 */
    private String knownSeller(Long warehouseId) {
        var row = invoiceMapper.selectOne(new LambdaQueryWrapper<V3Entities.WarehouseInvoice>()
                .eq(V3Entities.WarehouseInvoice::getWarehouseId, warehouseId)
                .eq(V3Entities.WarehouseInvoice::getStatus, "VERIFIED")
                .orderByAsc(V3Entities.WarehouseInvoice::getId)
                .last("LIMIT 1"));
        return row == null ? null : row.getSellerTaxNo();
    }

    private Long requireWarehouse(Long warehouseId) {
        var tenants = jdbc.queryForList(
                "SELECT tenant_id FROM crm_warehouse WHERE id=? AND deleted=0", Long.class, warehouseId);
        if (tenants.size() != 1) throw new BizException("云仓不存在");
        return tenants.get(0);
    }

    private static Long tenantOf(List<V3Entities.CommissionV3Ledger> sources, Long warehouseId) {
        if (sources.isEmpty()) {
            throw new BizException("云仓 " + warehouseId + " 没有可付款的履约款流水");
        }
        return sources.get(0).getTenantId();
    }

    private List<Long> readIds(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<Long>>() {});
        } catch (Exception unreadable) {
            throw new BizException("付款记录并入的台账流水无法读取，请人工核对");
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception failure) {
            throw new BizException("付款记录保存失败");
        }
    }

    private static record Totals(int count, BigDecimal gross, BigDecimal reversal) {
        BigDecimal net() {
            return gross.subtract(reversal);
        }
    }

    private static Totals totals(List<V3Entities.CommissionV3Ledger> sources) {
        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal reversal = BigDecimal.ZERO;
        for (var row : sources) {
            BigDecimal amount = row.getAmount() == null ? BigDecimal.ZERO : row.getAmount();
            if (amount.signum() >= 0) gross = gross.add(amount);
            else reversal = reversal.add(amount.abs());
        }
        return new Totals(sources.size(), scale(gross), scale(reversal));
    }

    private static BigDecimal sum(List<Claim> claims) {
        BigDecimal total = BigDecimal.ZERO;
        for (Claim claim : claims) total = total.add(claim.amount());
        return scale(total);
    }

    private static BigDecimal scale(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String requireMonth(String settleMonth) {
        try {
            YearMonth.parse(settleMonth);
            return settleMonth;
        } catch (Exception invalid) {
            throw new BizException(400, "结算月格式须为 YYYY-MM");
        }
    }

    private static String requireText(String value, String field, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) throw new BizException(400, "请填写" + field);
        if (text.length() > maxLength) throw new BizException(400, field + "不能超过 " + maxLength + " 字");
        return text;
    }

    private static String displayNo(V3Entities.WarehouseInvoice row) {
        return row.getInvoiceCode() == null || row.getInvoiceCode().isEmpty()
                ? row.getInvoiceNo() : row.getInvoiceCode() + "-" + row.getInvoiceNo();
    }

    private static InvoiceView view(V3Entities.WarehouseInvoice row) {
        return new InvoiceView(row.getId(), row.getWarehouseId(), row.getSettleMonth(), row.getInvoiceCode(),
                row.getInvoiceNo(), row.getSellerTaxNo(), row.getAmount(), row.getVatRatePct(), row.getInvoiceDate(),
                row.getInvoiceFile(), row.getStatus(), row.getVoidReason());
    }

    private static PaymentView view(V3Entities.WarehousePayment row) {
        return new PaymentView(row.getId(), row.getWarehouseId(), row.getSettleMonth(), row.getSellerTaxNo(),
                row.getSourceCount() == null ? 0 : row.getSourceCount(),
                row.getGrossAmount() == null ? new BigDecimal("0.00") : row.getGrossAmount(),
                row.getReversalAmount() == null ? new BigDecimal("0.00") : row.getReversalAmount(),
                row.getClaimDeductAmount() == null ? new BigDecimal("0.00") : row.getClaimDeductAmount(),
                row.getPayableAmount() == null ? new BigDecimal("0.00") : row.getPayableAmount(),
                row.getCarryOver() == null ? new BigDecimal("0.00") : row.getCarryOver(),
                row.getStatus(), row.getTransferVoucher(), row.getPaidBy(), row.getPaidAt());
    }
}
