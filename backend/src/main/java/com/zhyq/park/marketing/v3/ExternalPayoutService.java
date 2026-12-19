package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import com.zhyq.park.receivable.service.FieldEncryptionService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 外部付款（对齐 ZHYQ-DEV-MKT-V3.1 第八章月度日历 16 日与 25~30 日节点、第十三章财务凭证红线）。
 *
 * <p>外部收款主体的双轨集中发放：</p>
 * <ul>
 *   <li>收款主体是企业还是个人，系统没有可自动判定的依据，由财务凭主体证明在后台登记；未登记的主体不进入发放。</li>
 *   <li>外部企业须先收验 6% 增值税专用发票，品目限三大法定品目，已收验专票的价税合计须等于应付款，专票 0 代扣。</li>
 *   <li>外部个人依法预扣预缴劳务报酬个人所得税。</li>
 *   <li>银行摘要固定为「某年某月招商业务绩效报酬」。</li>
 *   <li>并入正向流水与负向冲红后净余额不大于 0 时暂停打款，台账流水不并入，留待后续月份补正后一并核算。</li>
 * </ul>
 *
 * <p>发放分两步：先按结算月生成待发放记录并占用对应台账流水，再由财务登记银行付款凭证，
 * 登记后台账流水才记为已发放。对不上的情况一律不发放、不估算，列入待处理交人工。</p>
 */
@Service
public class ExternalPayoutService {

    public static final String ENTERPRISE = "ENTERPRISE";
    public static final String INDIVIDUAL = "INDIVIDUAL";
    public static final String STATUS_READY = "READY_TO_TRANSFER";
    public static final String STATUS_PAID = "PAID";
    public static final String STATUS_PAUSED = "PAUSED_NEGATIVE_CARRYOVER";

    /** 不属于外部双轨发放的台账角色：自聘直营 16 日并表发薪，云仓履约款凭物流专票另付，平台净额不对外付款。 */
    static final Set<String> NON_EXTERNAL_ROLES = Set.of(
            "DIRECT_D", "DIRECT_M", "INTERNAL_BUTLER", "WAREHOUSE", "PLATFORM_NET");

    /** 内部直营 D/M 的防私接直赔流水走 16 日并表发薪，不进入外部双轨发放。 */
    private static final String EXCLUDE_INTERNAL_ANTI_POACH =
            "NOT (crm_commission_v3_ledger.payee_role='ANTI_POACH_COMP' AND EXISTS ("
                    + "SELECT 1 FROM crm_promoter_track_ext t "
                    + "WHERE t.promoter_id=crm_commission_v3_ledger.payee_id "
                    + "AND t.tenant_id=crm_commission_v3_ledger.tenant_id "
                    + "AND t.staff_track IN ('INT_D','INT_M')))";

    static final String ACTION_ENTITY = "finance.payee_entity.register";
    static final String ACTION_INVOICE = "finance.external_invoice.register";
    static final String ACTION_INVOICE_VOID = "finance.external_invoice.void";
    static final String ACTION_PAYOUT_PREPARE = "finance.external_payout.prepare";
    static final String ACTION_PAYOUT_PAID = "finance.external_payout.paid";

    /** 统一社会信用代码：18 位大写字母与数字，不含 I、O、Z、S、V。 */
    private static final Pattern TAX_NO = Pattern.compile("[0-9A-HJ-NPQRTUWXY]{18}");
    private static final Pattern ID_CARD = Pattern.compile("[0-9]{17}[0-9Xx]");
    private static final Pattern INVOICE_NO = Pattern.compile("[0-9A-Za-z]{1,32}");

    private final V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    private final V3Mappers.PayeeEntityMapper entityMapper;
    private final V3Mappers.ExternalInvoiceMapper invoiceMapper;
    private final V3Mappers.ExternalPayoutMapper payoutMapper;
    private final FieldEncryptionService encryption;
    private final MktAuditService audit;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbc;

    /** 账本切账日：并入发放的台账与 16 日并表取行采用同一条件。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.ledger-cutover-date:}")
    private String ledgerCutoverDate;

    public ExternalPayoutService(V3Mappers.CommissionV3LedgerMapper ledgerMapper,
                                V3Mappers.PayeeEntityMapper entityMapper,
                                V3Mappers.ExternalInvoiceMapper invoiceMapper,
                                V3Mappers.ExternalPayoutMapper payoutMapper,
                                FieldEncryptionService encryption, MktAuditService audit,
                                ObjectMapper objectMapper, JdbcTemplate jdbc) {
        this.ledgerMapper = ledgerMapper;
        this.entityMapper = entityMapper;
        this.invoiceMapper = invoiceMapper;
        this.payoutMapper = payoutMapper;
        this.encryption = encryption;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
    }

    public record PayeeEntityView(Long promoterId, String entityType, String entityName, String taxNo,
                                  String idNoMasked, String proofFile, String registeredBy,
                                  LocalDateTime registeredAt) {}

    /** 财务登记外部收款主体并上传主体证明；同一推广人重复登记时以最近一次为准，并保留审计前后状态。 */
    @Transactional
    public PayeeEntityView registerEntity(Long promoterId, String entityType, String entityName, String taxNo,
                                         String idCardNo, String proofFile, String operator) {
        Long tenantId = requirePromoter(promoterId);
        String type = normalizeEntityType(entityType);
        String name = requireText(entityName, "主体名称", 128);
        String proof = requireText(proofFile, "主体证明文件", 512);
        String operatorName = requireText(operator, "操作人", 64);
        String creditCode = taxNo == null ? "" : taxNo.trim().toUpperCase();
        String idNo = idCardNo == null ? "" : idCardNo.trim().toUpperCase();
        if (ENTERPRISE.equals(type)) {
            if (!TAX_NO.matcher(creditCode).matches()) throw new BizException(400, "企业主体须填写 18 位统一社会信用代码");
            if (!idNo.isEmpty()) throw new BizException(400, "企业主体不登记身份证号");
        } else {
            if (!ID_CARD.matcher(idNo).matches()) throw new BizException(400, "个人主体须填写 18 位身份证号");
            if (!creditCode.isEmpty()) throw new BizException(400, "个人主体不登记统一社会信用代码");
        }
        var existing = entityMapper.selectOne(new LambdaQueryWrapper<V3Entities.PayeeEntity>()
                .eq(V3Entities.PayeeEntity::getPromoterId, promoterId).last("FOR UPDATE"));
        var before = existing == null ? null : view(existing);
        var row = existing == null ? new V3Entities.PayeeEntity() : existing;
        row.setTenantId(tenantId);
        row.setPromoterId(promoterId);
        row.setEntityType(type);
        row.setEntityName(name);
        row.setTaxNo(ENTERPRISE.equals(type) ? creditCode : null);
        row.setIdNoEnc(INDIVIDUAL.equals(type) ? encryption.encrypt(idNo) : null);
        row.setIdNoMasked(INDIVIDUAL.equals(type) ? encryption.mask(idNo) : null);
        row.setProofFile(proof);
        row.setRegisteredBy(operatorName);
        row.setRegisteredAt(LocalDateTime.now());
        if (existing == null) entityMapper.insert(row);
        else entityMapper.updateById(row);
        var after = view(row);
        audit.log(ACTION_ENTITY, "payee_entity", row.getId(), "登记外部收款主体", before, after);
        return after;
    }

    public PayeeEntityView entityOf(Long promoterId) {
        if (promoterId == null) return null;
        var row = entityMapper.selectOne(new LambdaQueryWrapper<V3Entities.PayeeEntity>()
                .eq(V3Entities.PayeeEntity::getPromoterId, promoterId));
        return row == null ? null : view(row);
    }

    public record InvoiceView(Long id, Long promoterId, String settleMonth, String invoiceCode, String invoiceNo,
                              String sellerTaxNo, BigDecimal amount, Integer vatRatePct, String itemName,
                              LocalDate invoiceDate, String invoiceFile, String status, String voidReason) {}

    /**
     * 收验登记外部企业 6% 增值税专用发票。登记时硬校验税率、法定品目、销方识别号与金额；
     * 只接受已登记为企业主体的推广人，个人主体不开专票。
     */
    @Transactional
    public InvoiceView registerInvoice(InvoiceView draft, String operator) {
        if (draft == null || draft.promoterId() == null) throw new BizException(400, "请指定推广人");
        Long tenantId = requirePromoter(draft.promoterId());
        String month = draft.settleMonth();
        requireMonth(month);
        String operatorName = requireText(operator, "操作人", 64);
        var entity = entityOf(draft.promoterId());
        if (entity == null) throw new BizException("该推广人尚未登记收款主体，不能收验专票");
        if (!ENTERPRISE.equals(entity.entityType())) throw new BizException("专票只向外部企业收验，该推广人登记为个人主体");
        String seller = draft.sellerTaxNo() == null ? "" : draft.sellerTaxNo().trim().toUpperCase();
        if (!TAX_NO.matcher(seller).matches() || !seller.equals(entity.taxNo())) {
            throw new BizException("专票销方识别号与登记的收款企业不一致");
        }
        if (draft.vatRatePct() == null || draft.vatRatePct() != 6) {
            throw new BizException("专票税率拦截：外部企业主体须开具等额 6% 增值税专用发票");
        }
        String item = draft.itemName() == null ? "" : draft.itemName().trim();
        if (!MktV3CalendarAndTaxOrchestrator.VALID_6PCT_INVOICE_ITEMS.contains(item)) {
            throw new BizException("专票品目白名单拦截：发票品目须严格限定为 *现代服务*商务辅助服务费 / 招商推广服务费 / 企业管理咨询服务费");
        }
        BigDecimal amount = draft.amount();
        if (amount == null || amount.signum() <= 0) throw new BizException(400, "专票价税合计须大于 0");
        if (amount.scale() > 2) throw new BizException(400, "专票价税合计最多两位小数");
        if (amount.compareTo(new BigDecimal("9999999999999999")) >= 0) throw new BizException(400, "专票金额超出允许范围");
        String invoiceNo = draft.invoiceNo() == null ? "" : draft.invoiceNo().trim().toUpperCase();
        if (!INVOICE_NO.matcher(invoiceNo).matches()) throw new BizException(400, "发票号码须为 1 至 32 位字母或数字");
        String invoiceCode = draft.invoiceCode() == null ? "" : draft.invoiceCode().trim().toUpperCase();
        if (invoiceCode.length() > 32) throw new BizException(400, "发票代码不能超过 32 位");
        if (draft.invoiceDate() == null) throw new BizException(400, "请填写开票日期");
        String file = requireText(draft.invoiceFile(), "发票影像文件", 512);

        Long duplicated = invoiceMapper.selectCount(new LambdaQueryWrapper<V3Entities.ExternalInvoice>()
                .eq(V3Entities.ExternalInvoice::getTenantId, tenantId)
                .eq(V3Entities.ExternalInvoice::getInvoiceCode, invoiceCode)
                .eq(V3Entities.ExternalInvoice::getInvoiceNo, invoiceNo));
        if (duplicated != null && duplicated > 0) throw new BizException("该发票已登记，不能重复收验");

        var row = new V3Entities.ExternalInvoice();
        row.setTenantId(tenantId);
        row.setPromoterId(draft.promoterId());
        row.setSettleMonth(month);
        row.setInvoiceCode(invoiceCode);
        row.setInvoiceNo(invoiceNo);
        row.setSellerTaxNo(seller);
        row.setAmount(amount);
        row.setVatRatePct(6);
        row.setItemName(item);
        row.setInvoiceDate(draft.invoiceDate());
        row.setInvoiceFile(file);
        row.setStatus("VERIFIED");
        row.setRegisteredBy(operatorName);
        row.setRegisteredAt(LocalDateTime.now());
        invoiceMapper.insert(row);
        var after = view(row);
        audit.log(ACTION_INVOICE, "external_invoice", row.getId(),
                month + " 收验专票 " + displayNo(row) + " 价税合计 " + amount.toPlainString(), null, after);
        return after;
    }

    /** 作废收验登记。已生成待发放或已发放记录的结算月不能作废专票，避免发票与发放金额对不上。 */
    @Transactional
    public InvoiceView voidInvoice(Long invoiceId, String reason, String operator) {
        if (invoiceId == null) throw new BizException(400, "请指定专票");
        String note = requireText(reason, "作废原因", 255);
        String operatorName = requireText(operator, "操作人", 64);
        var row = invoiceMapper.selectOne(new LambdaQueryWrapper<V3Entities.ExternalInvoice>()
                .eq(V3Entities.ExternalInvoice::getId, invoiceId).last("FOR UPDATE"));
        if (row == null) throw new BizException("专票登记不存在");
        if (!"VERIFIED".equals(row.getStatus())) throw new BizException("该专票登记已作废");
        Long used = payoutMapper.selectCount(new LambdaQueryWrapper<V3Entities.ExternalPayout>()
                .eq(V3Entities.ExternalPayout::getPromoterId, row.getPromoterId())
                .eq(V3Entities.ExternalPayout::getSettleMonth, row.getSettleMonth())
                .in(V3Entities.ExternalPayout::getStatus, STATUS_READY, STATUS_PAID));
        if (used != null && used > 0) throw new BizException("该结算月已生成发放记录，不能作废专票");
        var before = view(row);
        row.setStatus("VOID");
        row.setVoidReason(note);
        row.setVoidedBy(operatorName);
        row.setVoidedAt(LocalDateTime.now());
        invoiceMapper.updateById(row);
        audit.log(ACTION_INVOICE_VOID, "external_invoice", row.getId(), note, before, view(row));
        return view(row);
    }

    public List<InvoiceView> invoicesOf(Long promoterId, String settleMonth) {
        return invoiceMapper.selectList(new LambdaQueryWrapper<V3Entities.ExternalInvoice>()
                        .eq(promoterId != null, V3Entities.ExternalInvoice::getPromoterId, promoterId)
                        .eq(settleMonth != null, V3Entities.ExternalInvoice::getSettleMonth, settleMonth)
                        .orderByAsc(V3Entities.ExternalInvoice::getId))
                .stream().map(ExternalPayoutService::view).toList();
    }

    public record PayeeBill(Long promoterId, Long tenantId, int sourceCount, BigDecimal gross, BigDecimal reversal,
                            BigDecimal net, String blockReason) {}

    /** 按结算月预览每位外部收款人的待发金额与暂不发放的原因；只读，不占用台账流水。 */
    public List<PayeeBill> preview(String settleMonth) {
        requireMonth(settleMonth);
        List<PayeeBill> bills = new ArrayList<>();
        for (var payee : payees(settleMonth)) {
            var totals = totals(sources(payee, settleMonth));
            String block;
            if (prepared(payee.promoterId(), settleMonth)) block = "该结算月已生成发放记录";
            else if (totals.net().signum() <= 0) block = "净余额不大于 0，暂停打款并结转";
            else block = blockReason(payee.promoterId(), settleMonth, totals.net());
            bills.add(new PayeeBill(payee.promoterId(), payee.tenantId(), totals.count(), totals.gross(),
                    totals.reversal(), totals.net(), block));
        }
        return bills;
    }

    private record Payee(Long tenantId, Long promoterId) {}

    private record Totals(int count, BigDecimal gross, BigDecimal reversal, BigDecimal net) {}

    /**
     * 按结算月生成外部发放记录（25~30 日节点）。同一人同一结算月只生成一次；
     * 未登记主体、专票对不上或净余额不大于 0 的人不发放，台账流水保持未并入，留待补正后重新生成。
     */
    @Transactional
    public Map<String, Object> prepare(String settleMonth, String operator) {
        requireMonth(settleMonth);
        String operatorName = requireText(operator, "操作人", 64);
        String memo = MktV3CalendarAndTaxOrchestrator.bankTransferMemo(settleMonth);
        int ready = 0;
        int paused = 0;
        int held = 0;
        int skipped = 0;
        Map<Long, String> pending = new LinkedHashMap<>();
        for (var payee : payees(settleMonth)) {
            // 同一人的发放串行处理，在占用台账流水之前先锁定
            var owners = jdbc.queryForList("SELECT id FROM crm_promoter WHERE id=? AND tenant_id=? AND deleted=0 FOR UPDATE",
                    Long.class, payee.promoterId(), payee.tenantId());
            if (owners.size() != 1) continue;
            if (prepared(payee.promoterId(), settleMonth)) {
                skipped++;
                continue;
            }
            var sources = sources(payee, settleMonth).stream()
                    .sorted(Comparator.comparing(V3Entities.CommissionV3Ledger::getId)).toList();
            var totals = totals(sources);
            boolean isPaused = totals.net().signum() <= 0;
            String block = isPaused ? null : blockReason(payee.promoterId(), settleMonth, totals.net());
            if (!isPaused && block != null) {
                held++;
                pending.put(payee.promoterId(), block);
                continue;
            }
            var existingPaused = payoutMapper.selectOne(new LambdaQueryWrapper<V3Entities.ExternalPayout>()
                    .eq(V3Entities.ExternalPayout::getPromoterId, payee.promoterId())
                    .eq(V3Entities.ExternalPayout::getSettleMonth, settleMonth)
                    .eq(V3Entities.ExternalPayout::getStatus, STATUS_PAUSED)
                    .last("LIMIT 1"));
            if (isPaused && existingPaused != null
                    && totals.net().compareTo(nz(existingPaused.getCarryOver())) == 0
                    && totals.gross().compareTo(nz(existingPaused.getGrossAmount())) == 0
                    && totals.reversal().compareTo(nz(existingPaused.getReversalAmount())) == 0) {
                skipped++;
                continue;
            }
            var entity = isPaused ? null : entityOf(payee.promoterId());
            BigDecimal tax = !isPaused && INDIVIDUAL.equals(entity.entityType())
                    ? LaborTaxWithholding.withholding(totals.net()) : new BigDecimal("0.00");
            List<Long> ids = sources.stream().map(V3Entities.CommissionV3Ledger::getId).toList();
            var before = existingPaused == null ? null : view(existingPaused);
            var row = existingPaused == null ? new V3Entities.ExternalPayout() : existingPaused;
            row.setTenantId(payee.tenantId());
            row.setPromoterId(payee.promoterId());
            row.setSettleMonth(settleMonth);
            row.setEntityType(isPaused ? "" : entity.entityType());
            row.setSourceCount(isPaused ? 0 : totals.count());
            row.setGrossAmount(totals.gross());
            row.setReversalAmount(totals.reversal());
            row.setWithholdingTax(tax);
            row.setNetTransfer(isPaused ? new BigDecimal("0.00") : totals.net().subtract(tax));
            row.setCarryOver(isPaused ? totals.net() : new BigDecimal("0.00"));
            row.setBankTransferMemo(memo);
            row.setStatus(isPaused ? STATUS_PAUSED : STATUS_READY);
            row.setSourceIdsJson(isPaused ? null : toJson(ids));
            row.setPreparedBy(operatorName);
            row.setPreparedAt(LocalDateTime.now());
            if (existingPaused == null) payoutMapper.insert(row);
            else payoutMapper.updateById(row);
            if (isPaused) {
                paused++;
            } else {
                claim(ids, payee.tenantId(), settleMonth);
                ready++;
            }
            audit.log(ACTION_PAYOUT_PREPARE, "external_payout", row.getId(),
                    settleMonth + " " + (isPaused ? "净余额不大于 0，暂停打款并结转" : "生成待发放"), before, view(row));
        }
        return Map.of("calendarNode", "DAY_25_EXTERNAL_PAYOUT", "settleMonth", settleMonth,
                "readyToTransfer", ready, "pausedNegativeCarryover", paused, "heldForManualReview", held,
                "alreadyPrepared", skipped, "pendingManualReview", pending);
    }

    /** 占用台账流水：并入本次发放后，这些流水不再进入之后的发放，也不再进入其他并表。 */
    private void claim(List<Long> ids, Long tenantId, String settleMonth) {
        for (int from = 0; from < ids.size(); from += 500) {
            var batch = ids.subList(from, Math.min(ids.size(), from + 500));
            int updated = ledgerMapper.update(null, new LambdaUpdateWrapper<V3Entities.CommissionV3Ledger>()
                    .in(V3Entities.CommissionV3Ledger::getId, batch)
                    .eq(V3Entities.CommissionV3Ledger::getTenantId, tenantId)
                    .apply("payroll_claim_month IS NULL").setSql("payroll_claim_month={0}", settleMonth));
            if (updated != batch.size()) throw new BizException("计提来源状态已变化，请重新生成发放记录");
        }
    }

    public record PayoutView(Long id, Long promoterId, String settleMonth, String entityType, int sourceCount,
                             BigDecimal grossAmount, BigDecimal reversalAmount, BigDecimal withholdingTax,
                             BigDecimal netTransfer, BigDecimal carryOver, String bankTransferMemo, String status,
                             String transferVoucher, String paidBy, LocalDateTime paidAt) {}

    public List<PayoutView> payouts(String settleMonth, Long promoterId) {
        if (settleMonth != null) requireMonth(settleMonth);
        return payoutMapper.selectList(new LambdaQueryWrapper<V3Entities.ExternalPayout>()
                        .eq(settleMonth != null, V3Entities.ExternalPayout::getSettleMonth, settleMonth)
                        .eq(promoterId != null, V3Entities.ExternalPayout::getPromoterId, promoterId)
                        .orderByDesc(V3Entities.ExternalPayout::getSettleMonth)
                        .orderByAsc(V3Entities.ExternalPayout::getPromoterId))
                .stream().map(ExternalPayoutService::view).toList();
    }

    /** 财务登记银行付款凭证后，发放记录与并入的台账流水才记为已发放。 */
    @Transactional
    public PayoutView confirmPaid(Long payoutId, String transferVoucher, String transferFile, String operator) {
        if (payoutId == null) throw new BizException(400, "请指定发放记录");
        String voucher = requireText(transferVoucher, "银行付款凭证号", 128);
        String operatorName = requireText(operator, "操作人", 64);
        var row = payoutMapper.selectOne(new LambdaQueryWrapper<V3Entities.ExternalPayout>()
                .eq(V3Entities.ExternalPayout::getId, payoutId).last("FOR UPDATE"));
        if (row == null) throw new BizException("发放记录不存在");
        if (!STATUS_READY.equals(row.getStatus())) throw new BizException("只有待发放的记录可以登记付款");
        List<Long> ids = sourceIds(row);
        var before = view(row);
        for (Long id : ids) {
            int updated = jdbc.update("""
                    UPDATE crm_commission_v3_ledger SET hold_status='PAID_OUT'
                    WHERE id=? AND tenant_id=? AND payroll_claim_month=? AND hold_status IN ('CUSTOMER_PAID','REVERSAL')
                    """, id, row.getTenantId(), row.getSettleMonth());
            if (updated != 1) throw new BizException("并入发放的台账流水状态已变化，请核对后重试");
        }
        row.setStatus(STATUS_PAID);
        row.setTransferVoucher(voucher);
        row.setTransferFile(transferFile == null || transferFile.isBlank() ? null : transferFile.trim());
        row.setPaidBy(operatorName);
        row.setPaidAt(LocalDateTime.now());
        payoutMapper.updateById(row);
        audit.log(ACTION_PAYOUT_PAID, "external_payout", row.getId(),
                row.getSettleMonth() + " 登记付款凭证 " + voucher, before, view(row));
        return view(row);
    }

    public record Balance(Long promoterId, BigDecimal unreleased, BigDecimal payableUnclaimed,
                          BigDecimal carryOver, BigDecimal readyToTransfer, BigDecimal paid,
                          BigDecimal withheldTax, BigDecimal ledgerReleased, boolean balanced) {}

    /**
     * 外部余额对账。台账中已解冻的外部流水合计，必须等于「未并入的待发净额」加「各次发放并入的正向减冲红」；
     * 应付款加代扣个税，必须等于并入的净额。任何一项对不上都只标记不平，不调整金额。
     */
    public Balance balance(Long promoterId) {
        if (promoterId == null) throw new BizException(400, "请指定推广人");
        requirePromoter(promoterId);
        String placeholders = String.join(",", Collections.nCopies(NON_EXTERNAL_ROLES.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(promoterId);
        args.addAll(NON_EXTERNAL_ROLES);
        String sql = """
                SELECT
                  COALESCE(SUM(CASE WHEN hold_status='HOLD_UNPAID' THEN amount ELSE 0 END),0) AS unreleased,
                  COALESCE(SUM(CASE WHEN hold_status<>'HOLD_UNPAID' AND payroll_claim_month IS NULL THEN amount ELSE 0 END),0) AS payable,
                  COALESCE(SUM(CASE WHEN hold_status<>'HOLD_UNPAID' THEN amount ELSE 0 END),0) AS ledger_released
                FROM crm_commission_v3_ledger
                WHERE payee_id=? AND payee_id>0 AND payee_role NOT IN (%s) AND %s AND %s
                """.formatted(placeholders, LedgerCutover.payrollSourceCondition(LedgerCutover.parse(ledgerCutoverDate)),
                EXCLUDE_INTERNAL_ANTI_POACH);
        var sums = jdbc.query(sql, (rs, i) -> new BigDecimal[]{
                rs.getBigDecimal("unreleased"), rs.getBigDecimal("payable"), rs.getBigDecimal("ledger_released")}, args.toArray());
        BigDecimal unreleased = sums.isEmpty() ? BigDecimal.ZERO : nz(sums.get(0)[0]);
        BigDecimal payable = sums.isEmpty() ? BigDecimal.ZERO : nz(sums.get(0)[1]);
        BigDecimal ledgerReleased = sums.isEmpty() ? BigDecimal.ZERO : nz(sums.get(0)[2]);
        BigDecimal carryOver = BigDecimal.ZERO;
        BigDecimal ready = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        BigDecimal claimedNet = BigDecimal.ZERO;
        for (var payout : payouts(null, promoterId)) {
            carryOver = carryOver.add(nz(payout.carryOver()));
            if (STATUS_PAUSED.equals(payout.status())) continue;
            claimedNet = claimedNet.add(nz(payout.grossAmount())).subtract(nz(payout.reversalAmount()));
            tax = tax.add(nz(payout.withholdingTax()));
            if (STATUS_READY.equals(payout.status())) ready = ready.add(nz(payout.netTransfer()));
            else if (STATUS_PAID.equals(payout.status())) paid = paid.add(nz(payout.netTransfer()));
        }
        BigDecimal cash = ready.add(paid).add(tax);
        boolean balanced = ledgerReleased.compareTo(payable.add(claimedNet)) == 0
                && claimedNet.compareTo(cash) == 0;
        return new Balance(promoterId, scale(unreleased), scale(payable), scale(carryOver), scale(ready),
                scale(paid), scale(tax), scale(ledgerReleased), balanced);
    }

    /** 扣缴申报明细的一行：含身份证号明文，只能导给财务用于申报，不得写入日志。 */
    public record TaxDeclarationRow(Long promoterId, String promoterName, String entityName, String idCardNo,
                                    String settleMonth, BigDecimal income, BigDecimal taxableIncome,
                                    int taxRatePct, BigDecimal quickDeduction, BigDecimal withholdingTax,
                                    String transferVoucher) {}

    /**
     * 某结算月外部个人的劳务报酬扣缴申报明细。系统不直接对接税务机关的申报接口，
     * 由财务导出明细后在扣缴客户端申报。只列个人主体的发放记录；身份证号无法解密时列入不了明细，抛错交人工。
     */
    public List<TaxDeclarationRow> taxDeclaration(String settleMonth) {
        requireMonth(settleMonth);
        List<TaxDeclarationRow> rows = new ArrayList<>();
        for (var payout : payouts(settleMonth, null)) {
            if (!INDIVIDUAL.equals(payout.entityType())) continue;
            var entity = entityMapper.selectOne(new LambdaQueryWrapper<V3Entities.PayeeEntity>()
                    .eq(V3Entities.PayeeEntity::getPromoterId, payout.promoterId()));
            if (entity == null) throw new BizException("推广人 " + payout.promoterId() + " 的收款主体登记不存在，无法生成申报明细");
            String idCardNo;
            try {
                idCardNo = encryption.decrypt(entity.getIdNoEnc());
            } catch (Exception unreadable) {
                throw new BizException("推广人 " + payout.promoterId() + " 的身份证号无法解密，无法生成申报明细");
            }
            var names = jdbc.query("SELECT name FROM crm_promoter WHERE id=? AND deleted=0",
                    (rs, i) -> rs.getString("name"), payout.promoterId());
            BigDecimal income = payout.grossAmount().subtract(payout.reversalAmount());
            var bracket = LaborTaxWithholding.bracket(income);
            rows.add(new TaxDeclarationRow(payout.promoterId(), names.isEmpty() ? null : names.get(0),
                    entity.getEntityName(), idCardNo, settleMonth, income, bracket.taxableIncome(),
                    bracket.taxRatePct(), bracket.quickDeduction(), bracket.tax(), payout.transferVoucher()));
        }
        audit.log("finance.external_tax_declaration.export", "external_payout", null,
                settleMonth + " 导出外部个人劳务报酬扣缴申报明细 " + rows.size() + " 行", null, Map.of("rows", rows.size()));
        return rows;
    }

    /** 扣缴申报明细的标准 CSV 文本，供财务导入扣缴客户端。 */
    public static String taxDeclarationCsv(List<TaxDeclarationRow> rows) {
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("所得人姓名,身份证号码,结算月,收入额,应纳税所得额,预扣率(%),速算扣除数,应预扣预缴税额,付款凭证号\r\n");
        for (var row : rows) {
            csv.append(csv(row.entityName())).append(',')
                    .append(csv(row.idCardNo())).append(',')
                    .append(csv(row.settleMonth())).append(',')
                    .append(row.income().toPlainString()).append(',')
                    .append(row.taxableIncome().toPlainString()).append(',')
                    .append(row.taxRatePct()).append(',')
                    .append(row.quickDeduction().toPlainString()).append(',')
                    .append(row.withholdingTax().toPlainString()).append(',')
                    .append(csv(row.transferVoucher() == null ? "" : row.transferVoucher())).append("\r\n");
        }
        return csv.toString();
    }

    private static String csv(String value) {
        String text = value == null ? "" : value;
        return text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0
                ? "\"" + text.replace("\"", "\"\"") + "\"" : text;
    }

    /** 外部收款人的台账流水；传入结算月时只取该月及之前已解冻、尚未并入发放的流水。 */
    private LambdaQueryWrapper<V3Entities.CommissionV3Ledger> external(String settleMonth, Long promoterId) {
        return new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .gt(V3Entities.CommissionV3Ledger::getPayeeId, 0L)
                .notIn(V3Entities.CommissionV3Ledger::getPayeeRole, NON_EXTERNAL_ROLES)
                .apply(EXCLUDE_INTERNAL_ANTI_POACH)
                .apply(LedgerCutover.payrollSourceCondition(LedgerCutover.parse(ledgerCutoverDate)))
                .eq(promoterId != null, V3Entities.CommissionV3Ledger::getPayeeId, promoterId)
                .le(settleMonth != null, V3Entities.CommissionV3Ledger::getSettleMonth, settleMonth)
                .in(settleMonth != null, V3Entities.CommissionV3Ledger::getHoldStatus, "CUSTOMER_PAID", "REVERSAL")
                .apply(settleMonth != null, "payroll_claim_month IS NULL");
    }

    /** 结算月及之前已解冻、尚未并入任何发放的外部收款人。 */
    private LinkedHashSet<Payee> payees(String settleMonth) {
        LinkedHashSet<Payee> payees = new LinkedHashSet<>();
        for (var row : ledgerMapper.selectList(external(settleMonth, null))) {
            if (row.getTenantId() != null && row.getPayeeId() != null) {
                payees.add(new Payee(row.getTenantId(), row.getPayeeId()));
            }
        }
        return payees;
    }

    private List<V3Entities.CommissionV3Ledger> sources(Payee payee, String settleMonth) {
        return ledgerMapper.selectList(external(settleMonth, payee.promoterId())
                .eq(V3Entities.CommissionV3Ledger::getTenantId, payee.tenantId()).last("FOR UPDATE"));
    }

    private boolean prepared(Long promoterId, String settleMonth) {
        Long count = payoutMapper.selectCount(new LambdaQueryWrapper<V3Entities.ExternalPayout>()
                .eq(V3Entities.ExternalPayout::getPromoterId, promoterId)
                .eq(V3Entities.ExternalPayout::getSettleMonth, settleMonth)
                .in(V3Entities.ExternalPayout::getStatus, STATUS_READY, STATUS_PAID));
        return count != null && count > 0;
    }

    private static Totals totals(List<V3Entities.CommissionV3Ledger> sources) {
        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal reversal = BigDecimal.ZERO;
        for (var row : sources) {
            BigDecimal amount = nz(row.getAmount());
            if (amount.signum() >= 0) gross = gross.add(amount);
            else reversal = reversal.add(amount.abs());
        }
        return new Totals(sources.size(), scale(gross), scale(reversal), scale(gross.subtract(reversal)));
    }

    /** 暂不发放的原因；可以发放时返回 null。金额对不上一律不发放，不估算。 */
    private String blockReason(Long promoterId, String settleMonth, BigDecimal net) {
        var entity = entityOf(promoterId);
        if (entity == null) return "未登记收款主体";
        if (INDIVIDUAL.equals(entity.entityType())) return null;
        BigDecimal invoiced = BigDecimal.ZERO;
        for (var invoice : invoicesOf(promoterId, settleMonth)) {
            if ("VERIFIED".equals(invoice.status())) invoiced = invoiced.add(invoice.amount());
        }
        if (invoiced.compareTo(net) != 0) {
            return "已收验专票价税合计 " + invoiced.toPlainString() + " 元，与应付款 " + net.toPlainString() + " 元不一致";
        }
        return null;
    }

    private List<Long> sourceIds(V3Entities.ExternalPayout row) {
        try {
            return objectMapper.readValue(row.getSourceIdsJson(), new TypeReference<List<Long>>() {});
        } catch (Exception unreadable) {
            throw new BizException("发放记录并入的台账流水无法读取，请人工核对");
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception failure) {
            throw new BizException("发放记录保存失败");
        }
    }

    private Long requirePromoter(Long promoterId) {
        if (promoterId == null) throw new BizException(400, "请指定推广人");
        var tenants = jdbc.queryForList("SELECT tenant_id FROM crm_promoter WHERE id=? AND deleted=0",
                Long.class, promoterId);
        if (tenants.size() != 1) throw new BizException("推广人不存在");
        return tenants.get(0);
    }

    private static void requireMonth(String settleMonth) {
        try {
            YearMonth.parse(settleMonth);
        } catch (Exception invalid) {
            throw new BizException(400, "结算月格式须为 YYYY-MM");
        }
    }

    private static String normalizeEntityType(String entityType) {
        String type = entityType == null ? "" : entityType.trim().toUpperCase();
        if (!ENTERPRISE.equals(type) && !INDIVIDUAL.equals(type)) {
            throw new BizException(400, "收款主体类型须为企业或个人");
        }
        return type;
    }

    private static String requireText(String value, String field, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) throw new BizException(400, "请填写" + field);
        if (text.length() > maxLength) throw new BizException(400, field + "不能超过 " + maxLength + " 字");
        return text;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal scale(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String displayNo(V3Entities.ExternalInvoice row) {
        return row.getInvoiceCode() == null || row.getInvoiceCode().isEmpty()
                ? row.getInvoiceNo() : row.getInvoiceCode() + "-" + row.getInvoiceNo();
    }

    private static PayeeEntityView view(V3Entities.PayeeEntity row) {
        return new PayeeEntityView(row.getPromoterId(), row.getEntityType(), row.getEntityName(), row.getTaxNo(),
                row.getIdNoMasked(), row.getProofFile(), row.getRegisteredBy(), row.getRegisteredAt());
    }

    private static InvoiceView view(V3Entities.ExternalInvoice row) {
        return new InvoiceView(row.getId(), row.getPromoterId(), row.getSettleMonth(), row.getInvoiceCode(),
                row.getInvoiceNo(), row.getSellerTaxNo(), row.getAmount(), row.getVatRatePct(), row.getItemName(),
                row.getInvoiceDate(), row.getInvoiceFile(), row.getStatus(), row.getVoidReason());
    }

    private static PayoutView view(V3Entities.ExternalPayout row) {
        return new PayoutView(row.getId(), row.getPromoterId(), row.getSettleMonth(), row.getEntityType(),
                row.getSourceCount() == null ? 0 : row.getSourceCount(), nz(row.getGrossAmount()),
                nz(row.getReversalAmount()), nz(row.getWithholdingTax()), nz(row.getNetTransfer()),
                nz(row.getCarryOver()), row.getBankTransferMemo(), row.getStatus(), row.getTransferVoucher(),
                row.getPaidBy(), row.getPaidAt());
    }
}
