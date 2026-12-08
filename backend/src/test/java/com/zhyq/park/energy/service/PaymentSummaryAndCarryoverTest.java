package com.zhyq.park.energy.service;

import com.zhyq.park.energy.entity.EngPaymentCredit;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.FeePeriod;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.entity.LeaseFeePeriod;
import com.zhyq.park.energy.mapper.EngPaymentCreditMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.FeePeriodMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseFeePeriodMapper;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PaymentSummaryAndCarryoverTest {

    private FeePeriodMapper feePeriodMapper;
    private FeeNoticeMapper feeNoticeMapper;
    private LeaseFeePeriodMapper leasePeriodMapper;
    private LeaseFeeNoticeMapper leaseNoticeMapper;
    private EngPaymentCreditMapper creditMapper;
    private FeeNoticePaymentService feePayments;
    private LeaseFeePaymentService leasePayments;
    private SysFileMapper sysFileMapper;
    private FileStorageService storageService;
    private PaymentSummaryAndCarryoverService service;

    @BeforeEach
    void setUp() {
        feePeriodMapper = mock(FeePeriodMapper.class);
        feeNoticeMapper = mock(FeeNoticeMapper.class);
        leasePeriodMapper = mock(LeaseFeePeriodMapper.class);
        leaseNoticeMapper = mock(LeaseFeeNoticeMapper.class);
        creditMapper = mock(EngPaymentCreditMapper.class);
        feePayments = mock(FeeNoticePaymentService.class);
        leasePayments = mock(LeaseFeePaymentService.class);
        sysFileMapper = mock(SysFileMapper.class);
        storageService = mock(FileStorageService.class);

        service = new PaymentSummaryAndCarryoverService(
                feePeriodMapper, feeNoticeMapper, leasePeriodMapper, leaseNoticeMapper,
                creditMapper, feePayments, leasePayments, sysFileMapper, storageService);
    }

    @Test
    void carryoverDistributesAcrossMonthsAndCreatesDistinctNamesAndCreditPool() {
        LeaseFeePeriod p10 = new LeaseFeePeriod(); p10.setId(10L); p10.setPeriod("2026-10");
        LeaseFeePeriod p11 = new LeaseFeePeriod(); p11.setId(11L); p11.setPeriod("2026-11");
        when(leasePeriodMapper.selectList(any())).thenReturn(List.of(p10, p11));

        LeaseFeeNotice n10 = makeLeaseNotice(101L, 10L, "2026-10", "PROPERTY", "广州数智物流", "10000.00", null, 0);
        LeaseFeeNotice n11 = makeLeaseNotice(102L, 11L, "2026-11", "PROPERTY", "广州数智物流", "10000.00", null, 0);
        when(leaseNoticeMapper.selectById(101L)).thenReturn(n10);
        when(leaseNoticeMapper.selectList(any())).thenReturn(List.of(n10, n11));

        // 1) Preview 25,000 across two 10,000 months -> 10k + 10k + 5k excess credit pool
        var preview = service.previewCarryover("lease", 101L, new BigDecimal("25000.00"), "bank.pdf");
        assertTrue(preview.willCarryover());
        assertEquals(2, preview.allocations().size());
        assertEquals(new BigDecimal("10000.00"), preview.allocations().get(0).applyAmount());
        assertEquals(1, preview.allocations().get(0).afterStatus());
        assertTrue(preview.allocations().get(0).receiptDisplayName().contains("跨月分摊1-3"));
        assertEquals(new BigDecimal("10000.00"), preview.allocations().get(1).applyAmount());
        assertEquals(1, preview.allocations().get(1).afterStatus());
        assertTrue(preview.allocations().get(1).receiptDisplayName().contains("由2026-10超额顺延2-3"));
        assertEquals(new BigDecimal("5000.00"), preview.excessToCredit());

        // 2) Execute carryover with receipt file
        when(leasePayments.addReceivedAmount(eq(101L), eq(new BigDecimal("10000.00"))))
                .thenReturn(makeLeaseNotice(101L, 10L, "2026-10", "PROPERTY", "广州数智物流", "10000.00", "10000.00", 1));
        when(leasePayments.addReceivedAmount(eq(102L), eq(new BigDecimal("10000.00"))))
                .thenReturn(makeLeaseNotice(102L, 11L, "2026-11", "PROPERTY", "广州数智物流", "10000.00", "10000.00", 1));
        when(leasePayments.upload(any(), any(), any(), eq(false))).thenAnswer(inv -> {
            SysFile sf = new SysFile();
            sf.setId(500L);
            sf.setOriginalName(inv.getArgument(2));
            return sf;
        });
        when(creditMapper.insert(any(EngPaymentCredit.class))).thenAnswer(inv -> {
            EngPaymentCredit c = inv.getArgument(0);
            c.setId(801L);
            return 1;
        });
        when(storageService.store(any())).thenReturn(
                new FileStorageService.StoredResult("2026/12/c.pdf", "/uploads/2026/12/c.pdf", "pdf", "application/pdf", 123L, "c.pdf"));

        MockMultipartFile receipt = new MockMultipartFile("file", "bank.pdf", "application/pdf", "%PDF-1.4 receipt".getBytes());
        Map<String, Object> exec = service.executeCarryover("lease", 101L, new BigDecimal("25000.00"), receipt, null);

        assertEquals(2, exec.get("appliedCount"));
        assertEquals(true, exec.get("creditCreated"));
        assertEquals(new BigDecimal("5000.00"), exec.get("excessToCredit"));

        ArgumentCaptor<EngPaymentCredit> creditCap = ArgumentCaptor.forClass(EngPaymentCredit.class);
        verify(creditMapper).insert(creditCap.capture());
        assertEquals(new BigDecimal("5000.00"), creditCap.getValue().getRemainingAmount());
        assertEquals("2026-10", creditCap.getValue().getSourcePeriod());
        assertEquals("PROPERTY", creditCap.getValue().getFeeCategory());
    }

    @Test
    void carryoverMarksSecondMonthPartialWhenOverflowLessThanNextMonthDue() {
        FeePeriod p10 = new FeePeriod(); p10.setId(1L); p10.setPeriod("2026-10");
        FeePeriod p11 = new FeePeriod(); p11.setId(2L); p11.setPeriod("2026-11");
        when(feePeriodMapper.selectList(any())).thenReturn(List.of(p10, p11));

        FeeNotice n10 = new FeeNotice();
        n10.setId(201L); n10.setFeePeriodId(1L); n10.setPeriod("2026-10"); n10.setTenantName("云仓甲公司");
        n10.setTotalDue(new BigDecimal("10000.00")); n10.setPaymentStatus(0);
        FeeNotice n11 = new FeeNotice();
        n11.setId(202L); n11.setFeePeriodId(2L); n11.setPeriod("2026-11"); n11.setTenantName("云仓甲公司");
        n11.setTotalDue(new BigDecimal("10000.00")); n11.setPaymentStatus(0);

        when(feeNoticeMapper.selectById(201L)).thenReturn(n10);
        when(feeNoticeMapper.selectList(any())).thenReturn(List.of(n10, n11));

        var preview = service.previewCarryover("utility", 201L, new BigDecimal("16000.00"), "pay.jpg");
        assertEquals(2, preview.allocations().size());
        assertEquals(1, preview.allocations().get(0).afterStatus()); // 10月 已缴费
        assertEquals(2, preview.allocations().get(1).afterStatus()); // 11月 部分缴费
        assertEquals(new BigDecimal("6000.00"), preview.allocations().get(1).applyAmount());
        assertEquals(new BigDecimal("4000.00"), preview.allocations().get(1).remainingArrears());
        assertEquals(new BigDecimal("0.00"), preview.excessToCredit());
        assertTrue(preview.allocations().get(1).receiptDisplayName().endsWith(".jpg"));
        assertTrue(preview.allocations().get(1).receiptDisplayName().contains("由2026-10超额顺延2-2"));
    }

    @Test
    void overviewAggregatesMonthlyAndOverallAndArrears() {
        FeePeriod fp10 = new FeePeriod(); fp10.setId(1L); fp10.setPeriod("2026-10");
        when(feePeriodMapper.selectList(any())).thenReturn(List.of(fp10));
        FeeNotice fn10 = new FeeNotice();
        fn10.setId(11L); fn10.setFeePeriodId(1L); fn10.setPeriod("2026-10"); fn10.setTenantName("甲公司");
        fn10.setTotalDue(new BigDecimal("5000.00")); fn10.setReceivedAmount(new BigDecimal("2000.00")); fn10.setPaymentStatus(2);
        when(feeNoticeMapper.selectList(any())).thenReturn(List.of(fn10));

        LeaseFeePeriod lp11 = new LeaseFeePeriod(); lp11.setId(2L); lp11.setPeriod("2026-11");
        when(leasePeriodMapper.selectList(any())).thenReturn(List.of(lp11));
        LeaseFeeNotice ln11 = makeLeaseNotice(22L, 2L, "2026-11", "RENT", "甲公司", "10000.00", "10000.00", 1);
        when(leaseNoticeMapper.selectList(any())).thenReturn(List.of(ln11));
        when(creditMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> ov = service.getOverview("2026-11");
        assertEquals("2026-11", ov.get("selectedMonth"));
        @SuppressWarnings("unchecked")
        Map<String, Object> overallTotal = (Map<String, Object>) ((Map<String, Object>) ov.get("overall")).get("total");
        assertEquals(new BigDecimal("15000.00"), overallTotal.get("totalDue"));
        assertEquals(new BigDecimal("12000.00"), overallTotal.get("receivedAmount"));
        assertEquals(new BigDecimal("3000.00"), overallTotal.get("arrearsAmount"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> arrears = (List<Map<String, Object>>) ov.get("arrearsByTenant");
        assertEquals(1, arrears.size());
        assertEquals("甲公司", arrears.get(0).get("tenantName"));
    }

    @Test
    void resolvePaymentStatusTreatsOverpaymentAsPaidAndReconcilesIntoCreditPool() {
        assertEquals(FeeNoticePaymentService.STATUS_PAID,
                FeeNoticePaymentService.resolvePaymentStatus(new BigDecimal("117000.00"), new BigDecimal("120000.00"), 2));
        assertEquals(FeeNoticePaymentService.STATUS_PARTIAL,
                FeeNoticePaymentService.resolvePaymentStatus(new BigDecimal("117000.00"), new BigDecimal("100000.00"), 1));

        LeaseFeePeriod lp11 = new LeaseFeePeriod(); lp11.setId(11L); lp11.setPeriod("2026-11");
        when(feePeriodMapper.selectList(any())).thenReturn(List.of());
        when(leasePeriodMapper.selectList(any())).thenReturn(List.of(lp11));
        LeaseFeeNotice xinchen11 = makeLeaseNotice(301L, 11L, "2026-11", "RENT", "鑫晨", "117000.00", "120000.00", 2);
        when(leaseNoticeMapper.selectList(any())).thenReturn(List.of(xinchen11));
        when(sysFileMapper.selectList(any())).thenReturn(List.of());
        when(creditMapper.insert(any(EngPaymentCredit.class))).thenAnswer(inv -> {
            EngPaymentCredit c = inv.getArgument(0);
            c.setId(901L);
            return 1;
        });

        int fixed = service.reconcileExistingOverpaidNotices();
        assertEquals(1, fixed);
        verify(leasePayments).updateStatusAndReceived(301L, FeeNoticePaymentService.STATUS_PAID, new BigDecimal("117000.00"));
        ArgumentCaptor<EngPaymentCredit> creditCap = ArgumentCaptor.forClass(EngPaymentCredit.class);
        verify(creditMapper).insert(creditCap.capture());
        assertEquals("鑫晨", creditCap.getValue().getTenantName());
        assertEquals(new BigDecimal("3000.00"), creditCap.getValue().getRemainingAmount());
        assertEquals(new BigDecimal("120000.00"), creditCap.getValue().getOriginalReceiptAmount());
    }

    @Test
    void deletingExcessReceiptVoidsCreditPoolAndUpdatesNoticeAndOverviewReturnsUnpaidBreakdown() {
        LeaseFeeNotice origin = makeLeaseNotice(301L, 11L, "2026-11", "RENT", "鑫晨", "117000.00", "117000.00", 1);
        when(leaseNoticeMapper.selectById(301L)).thenReturn(origin);

        SysFile remainingFile = new SysFile();
        remainingFile.setId(501L);
        remainingFile.setBizType(LeaseFeePaymentService.BIZ_TYPE);
        remainingFile.setBizId(301L);
        remainingFile.setOriginalName("2026-11_鑫晨_租金_回执_117000.00元.jpg");
        when(sysFileMapper.selectList(any())).thenReturn(List.of(remainingFile));

        EngPaymentCredit credit = new EngPaymentCredit();
        credit.setId(901L);
        credit.setMode("lease");
        credit.setFeeCategory("RENT");
        credit.setTenantName("鑫晨");
        credit.setSourceNoticeId(301L);
        credit.setOriginalReceiptAmount(new BigDecimal("120000.00"));
        credit.setCreditAmount(new BigDecimal("3000.00"));
        credit.setRemainingAmount(new BigDecimal("3000.00"));
        credit.setStatus(EngPaymentCredit.STATUS_AVAILABLE);
        when(creditMapper.selectList(any())).thenReturn(List.of(credit));

        SysFile deleted = new SysFile();
        deleted.setId(502L);
        deleted.setBizType(LeaseFeePaymentService.BIZ_TYPE);
        deleted.setBizId(301L);
        deleted.setOriginalName("2026-11_鑫晨_租金_回执_120000.00元.jpg");
        service.onReceiptFileDeleted(deleted);

        assertEquals(EngPaymentCredit.STATUS_VOID, credit.getStatus());
        assertEquals(new BigDecimal("0.00"), credit.getRemainingAmount());
        verify(creditMapper).updateById(credit);

        // If all receipts are deleted, notice resets to UNPAID / null receivedAmount
        when(sysFileMapper.selectList(any())).thenReturn(List.of());
        service.onReceiptFileDeleted(remainingFile);
        verify(leasePayments).updateStatusAndReceived(301L, FeeNoticePaymentService.STATUS_UNPAID, null);
    }

    private static LeaseFeeNotice makeLeaseNotice(Long id, Long periodId, String period, String cat,
                                                  String tenant, String due, String rec, int st) {
        LeaseFeeNotice n = new LeaseFeeNotice();
        n.setId(id);
        n.setLeasePeriodId(periodId);
        n.setPeriod(period);
        n.setFeeCategory(cat);
        n.setNoticeNo("NO-" + id);
        n.setTenantName(tenant);
        n.setTotalDue(new BigDecimal(due));
        if (rec != null) n.setReceivedAmount(new BigDecimal(rec));
        n.setPaymentStatus(st);
        return n;
    }
}
