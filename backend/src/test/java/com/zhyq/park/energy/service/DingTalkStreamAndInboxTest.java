package com.zhyq.park.energy.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceInbox;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.mapper.EngDingtalkInvoiceInboxMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.service.DingTalkStreamRobotService.ParsedBotMessage;
import com.zhyq.park.energy.service.NoticeDocumentAiService.CrossPeriodCandidateView;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DingTalkStreamAndInboxTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void extractPeriodAndNoticeNoHints_handlesCommonChineseFormats() {
        assertEquals("2026-12", NoticeDocumentAiService.extractPeriodHint("2026-12 物业管理费发票.pdf"));
        assertEquals("2026-09", NoticeDocumentAiService.extractPeriodHint("2026年9月水电费"));
        assertEquals("2026-11", NoticeDocumentAiService.extractPeriodHint("昌泰_202611_电子发票.pdf"));
        assertNotNull(NoticeDocumentAiService.extractPeriodHint("这是12月份物业费发票"));
        assertTrue(NoticeDocumentAiService.extractPeriodHint("这是12月份物业费发票").endsWith("-12"));

        assertEquals("DIPARK-WY-202612-03", NoticeDocumentAiService.extractNoticeNoHint("对应通知单 dipark-wy-202612-03 请查收"));
        assertNull(NoticeDocumentAiService.extractNoticeNoHint("普通发票没有单号"));
    }

    @Test
    void sniffExtensionAndFileName_fixesMissingOrDotFileExtension() {
        byte[] pdfHeader = new byte[]{0x25, 0x50, 0x44, 0x46, 0x2D};
        byte[] pngHeader = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D};
        byte[] jpgHeader = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        byte[] ofdHeader = new byte[]{0x50, 0x4B, 0x03, 0x04};

        assertEquals("invoice.pdf", DingTalkInvoiceInboxService.ensureValidFileName("invoice.file", pdfHeader));
        assertEquals("pic.png", DingTalkInvoiceInboxService.ensureValidFileName("pic", pngHeader));
        assertEquals("scan.jpg", DingTalkInvoiceInboxService.ensureValidFileName("scan.bin", jpgHeader));
        assertEquals("dzfp.ofd", DingTalkInvoiceInboxService.ensureValidFileName("dzfp.tmp", ofdHeader));
        assertEquals("keep.pdf", DingTalkInvoiceInboxService.ensureValidFileName("keep.pdf", pdfHeader));
    }

    @Test
    void parseChoiceNumber_extractsDisambiguationIndex() {
        assertEquals(1, DingTalkInvoiceInboxService.parseChoiceNumber("1"));
        assertEquals(2, DingTalkInvoiceInboxService.parseChoiceNumber("@收票机器人 2"));
        assertEquals(3, DingTalkInvoiceInboxService.parseChoiceNumber("选3"));
        assertEquals(2, DingTalkInvoiceInboxService.parseChoiceNumber("#2"));
        assertNull(DingTalkInvoiceInboxService.parseChoiceNumber("这是2026年12月的发票"));
    }

    @Test
    void parseBotMessage_handlesFilePictureAndRichText() {
        String fileJson = """
                {
                  "msgId": "m-file-1",
                  "msgtype": "file",
                  "conversationId": "cid123",
                  "conversationType": "1",
                  "senderNick": "财务小王",
                  "senderStaffId": "staff01",
                  "robotCode": "dingAppKey",
                  "sessionWebhook": "https://oapi.dingtalk.com/robot/sendBySession?session=abc",
                  "content": {"downloadCode": "dc-pdf-001", "fileName": "昌泰_9400.pdf"}
                }
                """;
        ParsedBotMessage f = DingTalkStreamRobotService.parseBotMessage(fileJson, mapper);
        assertNotNull(f);
        assertEquals("m-file-1", f.msgId());
        assertEquals(1, f.attachments().size());
        assertEquals("dc-pdf-001", f.attachments().get(0).downloadCode());
        assertEquals("昌泰_9400.pdf", f.attachments().get(0).fileName());

        String richJson = """
                {
                  "msgId": "m-rich-2",
                  "msgtype": "richText",
                  "conversationId": "cidGroup",
                  "conversationType": "2",
                  "conversationTitle": "园区开票群",
                  "senderNick": "开票员",
                  "content": {
                    "richText": [
                      {"text": "2026年12月 昌泰物业费"},
                      {"downloadCode": "dc-img-1", "type": "picture"},
                      {"downloadCode": "dc-img-2", "type": "picture"}
                    ]
                  }
                }
                """;
        ParsedBotMessage r = DingTalkStreamRobotService.parseBotMessage(richJson, mapper);
        assertNotNull(r);
        assertEquals("2026年12月 昌泰物业费", r.textHint());
        assertEquals(2, r.attachments().size());
        assertEquals("dc-img-1", r.attachments().get(0).downloadCode());
        assertEquals("dc-img-2", r.attachments().get(1).downloadCode());

        assertTrue(DingTalkStreamRobotService.isConversationAllowed("", "cidAny"));
        assertTrue(DingTalkStreamRobotService.isConversationAllowed("cidA, cidB", "cidB"));
        assertFalse(DingTalkStreamRobotService.isConversationAllowed("cidA,cidB", "cidC"));
    }

    @Test
    void handleDisambiguationReply_bindsChosenCandidateAndMarksInvoiced(@TempDir Path tempDir) throws Exception {
        Path pdfPath = tempDir.resolve("staged.pdf");
        Files.write(pdfPath, new byte[]{0x25, 0x50, 0x44, 0x46, 0x2D, 0x31});

        EngDingtalkInvoiceInboxMapper inboxMapper = Mockito.mock(EngDingtalkInvoiceInboxMapper.class);
        NoticeDocumentAiService aiService = Mockito.mock(NoticeDocumentAiService.class);
        LeaseFeeNoticeMapper leaseNoticeMapper = Mockito.mock(LeaseFeeNoticeMapper.class);
        FeeNoticeMapper feeNoticeMapper = Mockito.mock(FeeNoticeMapper.class);
        LeaseFeePaymentService leasePayments = Mockito.mock(LeaseFeePaymentService.class);
        FeeNoticePaymentService feePayments = Mockito.mock(FeeNoticePaymentService.class);
        FileStorageService storage = Mockito.mock(FileStorageService.class);
        SysFileMapper sysFileMapper = Mockito.mock(SysFileMapper.class);

        EngDingtalkInvoiceInbox pending = new EngDingtalkInvoiceInbox();
        pending.setId(55L);
        pending.setConversationId("cidGroup1");
        pending.setSenderStaffId("staff01");
        pending.setMatchStatus(DingTalkInvoiceInboxService.STATUS_AMBIGUOUS);
        pending.setOriginalFileName("昌泰发票.pdf");
        pending.setStagedFileId(88L);
        pending.setExtractedAmount(new BigDecimal("9400.00"));
        List<CrossPeriodCandidateView> cands = List.of(
                new CrossPeriodCandidateView("lease", 101L, "DIPARK-WY-202611-02", "2026-11", "广州昌泰供应链科技有限公司", "5层A区", "物业管理费", new BigDecimal("9400.00"), new BigDecimal("9400.00"), 0, ""),
                new CrossPeriodCandidateView("lease", 202L, "DIPARK-WY-202612-02", "2026-12", "广州昌泰供应链科技有限公司", "5层A区", "物业管理费", new BigDecimal("9400.00"), new BigDecimal("9400.00"), 0, "")
        );
        pending.setCandidatesJson(mapper.writeValueAsString(cands));

        SysFile stagedFile = new SysFile();
        stagedFile.setId(88L);
        stagedFile.setStorePath("2026/12/staged.pdf");
        stagedFile.setContentType("application/pdf");

        LeaseFeeNotice targetNotice = new LeaseFeeNotice();
        targetNotice.setId(202L);
        targetNotice.setNoticeNo("DIPARK-WY-202612-02");
        targetNotice.setPeriod("2026-12");
        targetNotice.setTenantName("广州昌泰供应链科技有限公司");
        targetNotice.setFeeCategory("PROPERTY");
        targetNotice.setTotalDue(new BigDecimal("9400.00"));

        SysFile archivedFile = new SysFile();
        archivedFile.setId(999L);

        when(inboxMapper.selectList(any())).thenReturn(List.of(pending));
        when(inboxMapper.selectById(55L)).thenReturn(pending);
        when(sysFileMapper.selectById(88L)).thenReturn(stagedFile);
        when(storage.resolveExisting("2026/12/staged.pdf")).thenReturn(pdfPath);
        when(leaseNoticeMapper.selectById(202L)).thenReturn(targetNotice);
        when(aiService.buildStandardInvoiceFileName(any(), any(), any(), any(), any())).thenReturn("2026年12月_广州昌泰_物业管理费发票_9400.00.pdf");
        when(aiService.createInMemoryFile(any(), any(), any())).thenReturn(Mockito.mock(org.springframework.web.multipart.MultipartFile.class));
        when(leasePayments.uploadInvoice(any(), eq(202L), any())).thenReturn(archivedFile);

        DingTalkInvoiceInboxService svc = new DingTalkInvoiceInboxService(
                inboxMapper, aiService, leaseNoticeMapper, feeNoticeMapper,
                leasePayments, feePayments, storage, sysFileMapper, mapper);

        DingTalkInvoiceInboxService.ReplyOutcome outcome = svc.handleDisambiguationReply("cidGroup1", "staff01", "小李", "@机器人 2");
        assertTrue(outcome.handled());
        assertEquals(DingTalkInvoiceInboxService.STATUS_MANUAL_BOUND, pending.getMatchStatus());
        assertEquals(202L, pending.getMatchedNoticeId());
        assertEquals("2026-12", pending.getMatchedPeriod());
        verify(leasePayments).updateInvoiceStatus(202L, 1);
        assertTrue(outcome.replyMarkdown().contains("DIPARK-WY-202612-02"));
    }
}
