package com.zhyq.park.energy.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceConfig;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceInbox;
import com.zhyq.park.energy.entity.LeaseContract;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.mapper.EngDingtalkInvoiceConfigMapper;
import com.zhyq.park.energy.mapper.EngDingtalkInvoiceInboxMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseContractMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.service.NoticeDocumentAiService.ExtractedFields;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PublicInvoiceUploadTest {

    private static final String TEST_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void tokenServiceRoundtripAndRejectsTamperedOrExpired() {
        PublicInvoiceUploadTokenService svc = new PublicInvoiceUploadTokenService(TEST_SECRET, "https://zhyq.aoleplat.com/");

        String url = svc.buildPublicUploadUrl("lease", 1234L);
        assertTrue(url.startsWith("https://zhyq.aoleplat.com/open/invoice-upload/"));
        String token = url.substring(url.lastIndexOf('/') + 1);

        var parsed = svc.parseAndVerify(token);
        assertEquals("lease", parsed.mode());
        assertEquals(1234L, parsed.noticeId());

        // Tamper signature
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("AA") ? "BB" : "AA");
        BizException exTampered = assertThrows(BizException.class, () -> svc.parseAndVerify(tampered));
        assertEquals(403, exTampered.getCode());

        // Expired token
        String expired = svc.createToken("utility", 55L, Instant.now().getEpochSecond() - 10);
        BizException exExpired = assertThrows(BizException.class, () -> svc.parseAndVerify(expired));
        assertEquals(410, exExpired.getCode());
    }

    @Test
    void dingTalkNotifySendsActionCardWithUploadButtonWhenNoticeIdProvided() throws Exception {
        EngDingtalkInvoiceConfigMapper configMapper = mock(EngDingtalkInvoiceConfigMapper.class);
        LeaseContractMapper contractMapper = mock(LeaseContractMapper.class);
        ObjectMapper om = new ObjectMapper();
        List<String> bodies = new ArrayList<>();

        DingTalkInvoiceNotifyService notifyService = new DingTalkInvoiceNotifyService(configMapper, contractMapper, om) {
            @Override
            protected String sendHttpPost(String targetUrl, String jsonBody) {
                bodies.add(jsonBody);
                return "{\"errcode\":0,\"errmsg\":\"ok\"}";
            }
        };
        PublicInvoiceUploadTokenService tokenService = new PublicInvoiceUploadTokenService(TEST_SECRET, "https://zhyq.aoleplat.com");
        ReflectionTestUtils.setField(notifyService, "uploadTokenService", tokenService);

        EngDingtalkInvoiceConfig cfg = new EngDingtalkInvoiceConfig();
        cfg.setEnabled(1);
        cfg.setWebhookUrl("https://oapi.dingtalk.com/robot/send?access_token=tok");
        cfg.setAtMobiles("13800138000");
        when(configMapper.selectList(any())).thenReturn(List.of(cfg));
        when(contractMapper.selectList(any())).thenReturn(List.of());

        boolean sent = notifyService.notifyAfterReceipt(
                "PROPERTY", "WY-202612-08", "2026-12", "广州测试物流有限公司", "3栋1F",
                new BigDecimal("4200.00"), new BigDecimal("4200.00"),
                PublicInvoiceUploadTokenService.MODE_LEASE, 88L);

        assertTrue(sent);
        assertEquals(1, bodies.size());
        JsonNode root = om.readTree(bodies.get(0));
        assertEquals("actionCard", root.path("msgtype").asText());
        assertEquals("📤 点此传发票", root.path("actionCard").path("singleTitle").asText());
        String singleUrl = root.path("actionCard").path("singleURL").asText();
        assertTrue(singleUrl.startsWith("https://zhyq.aoleplat.com/open/invoice-upload/"));
        String token = singleUrl.substring(singleUrl.lastIndexOf('/') + 1);
        var parsed = tokenService.parseAndVerify(token);
        assertEquals("lease", parsed.mode());
        assertEquals(88L, parsed.noticeId());
    }

    @Test
    void publicUploadServiceWarnsOnMismatchAndArchivesOnConfirm() {
        PublicInvoiceUploadTokenService tokenService = new PublicInvoiceUploadTokenService(TEST_SECRET, "https://zhyq.aoleplat.com");
        FeeNoticeMapper feeNoticeMapper = mock(FeeNoticeMapper.class);
        LeaseFeeNoticeMapper leaseNoticeMapper = mock(LeaseFeeNoticeMapper.class);
        LeaseContractMapper leaseContractMapper = mock(LeaseContractMapper.class);
        FeeNoticePaymentService feePayments = mock(FeeNoticePaymentService.class);
        LeaseFeePaymentService leasePayments = mock(LeaseFeePaymentService.class);
        SysFileMapper sysFileMapper = mock(SysFileMapper.class);
        NoticeDocumentAiService aiService = mock(NoticeDocumentAiService.class);
        EngDingtalkInvoiceInboxMapper inboxMapper = mock(EngDingtalkInvoiceInboxMapper.class);
        DingTalkInvoiceNotifyService dingTalkNotify = mock(DingTalkInvoiceNotifyService.class);

        LeaseFeeNotice notice = new LeaseFeeNotice();
        notice.setId(99L);
        notice.setFeeCategory("PROPERTY");
        notice.setNoticeNo("WY-202612-09");
        notice.setPeriod("2026-12");
        notice.setTenantName("广州数智物流有限公司");
        notice.setUnitName("A区2F");
        notice.setTotalDue(new BigDecimal("3500.00"));
        notice.setReceivedAmount(new BigDecimal("3500.00"));
        notice.setInvoiceStatus(0);
        when(leaseNoticeMapper.selectById(99L)).thenReturn(notice);

        LeaseContract contract = new LeaseContract();
        contract.setTenantName("广州数智物流有限公司");
        contract.setInvoiceTitle("广州数智物流有限公司");
        contract.setInvoiceTaxNo("91440101MA59XXXXXX");
        when(leaseContractMapper.selectList(any())).thenReturn(List.of(contract));
        when(sysFileMapper.selectList(any())).thenReturn(List.of());

        PublicInvoiceUploadService svc = new PublicInvoiceUploadService(
                tokenService, feeNoticeMapper, leaseNoticeMapper, leaseContractMapper,
                feePayments, leasePayments, sysFileMapper, aiService, inboxMapper);
        ReflectionTestUtils.setField(svc, "dingTalkNotify", dingTalkNotify);

        String token = tokenService.createToken("lease", 99L);
        Map<String, Object> summary = svc.getBillSummary(token);
        assertEquals("广州数智物流有限公司", summary.get("tenantName"));
        assertEquals("91440101MA59XXXXXX", summary.get("invoiceTaxNo"));

        byte[] pdfBytes = "%PDF-1.4 dummy invoice".getBytes();
        MockMultipartFile file = new MockMultipartFile("file", "inv.pdf", "application/pdf", pdfBytes);

        // 1) Mismatch amount triggers NEED_CONFIRM when force=false
        when(aiService.quickInspectInvoice(any(), any())).thenReturn(
                new ExtractedFields(null, null, null, null, "另一家无关公司", "园区", new BigDecimal("9999.00"), "12345678", null, null, "PDF", null));
        Map<String, Object> warnRes = svc.uploadInvoice(token, file, false, "财务小李");
        assertEquals("NEED_CONFIRM", warnRes.get("status"));
        verify(leasePayments, never()).uploadInvoice(any(), any(), any());

        // 2) Confirm with force=true archives, marks invoiced, inserts inbox audit, and sends DingTalk ack
        when(aiService.buildStandardInvoiceFileName(any(), any(), any(), any(), any()))
                .thenReturn("2026-12_广州数智物流有限公司_物业管理费_发票_9999.00元.pdf");
        when(aiService.createInMemoryFile(any(), any(), any())).thenReturn(file);
        SysFile saved = new SysFile();
        saved.setId(777L);
        saved.setOriginalName("2026-12_广州数智物流有限公司_物业管理费_发票_9999.00元.pdf");
        when(leasePayments.uploadInvoice(any(), eq(99L), any())).thenReturn(saved);

        Map<String, Object> okRes = svc.uploadInvoice(token, file, true, "财务小李");
        assertEquals("UPLOADED", okRes.get("status"));
        assertEquals(777L, okRes.get("fileId"));
        verify(leasePayments).updateInvoiceStatus(99L, 1);
        ArgumentCaptor<EngDingtalkInvoiceInbox> inboxCap = ArgumentCaptor.forClass(EngDingtalkInvoiceInbox.class);
        verify(inboxMapper).insert(inboxCap.capture());
        assertEquals("DINGTALK_CARD_LINK", inboxCap.getValue().getSourceType());
        assertEquals("财务小李", inboxCap.getValue().getSenderNick());
        verify(dingTalkNotify).notifyInvoiceUploaded(eq("物业管理费"), eq("WY-202612-09"), eq("2026-12"),
                eq("广州数智物流有限公司"), any(), any(), eq("财务小李"));
    }
}
