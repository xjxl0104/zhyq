package com.zhyq.park.oa.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import com.zhyq.park.oa.entity.Document;
import com.zhyq.park.oa.entity.OaDocumentConfig;
import com.zhyq.park.oa.mapper.DocumentMapper;
import com.zhyq.park.oa.mapper.OaDocumentConfigMapper;
import com.zhyq.park.oa.mapper.OaDocumentTemplateMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OaDocumentControllerTest {

    private DocumentMapper documentMapper;
    private OaDocumentConfigMapper configMapper;
    private OaDocumentTemplateMapper templateMapper;
    private SysFileMapper sysFileMapper;
    private FileStorageService storageService;
    private DocumentController controller;

    @BeforeEach
    void setUp() {
        documentMapper = mock(DocumentMapper.class);
        configMapper = mock(OaDocumentConfigMapper.class);
        templateMapper = mock(OaDocumentTemplateMapper.class);
        sysFileMapper = mock(SysFileMapper.class);
        storageService = mock(FileStorageService.class);

        OaDocumentConfig cfg = new OaDocumentConfig();
        cfg.setRedHeaderOrg("DIPARK数智云仓产业园物业服务中心");
        cfg.setSignOrg("DIPARK数智云仓产业园物业服务中心");
        cfg.setPrefixTenantOut("DP租发");
        cfg.setPrefixInternal("DP内通");
        cfg.setPrefixTenantIn("DP租函");
        cfg.setPrefixGovIn("DP政函");
        when(configMapper.selectList(any())).thenReturn(List.of(cfg));

        controller = new DocumentController(documentMapper, configMapper, templateMapper, sysFileMapper, storageService);
    }

    @Test
    void nextNoIncrementsIndependentlyPerCategory() {
        Document existing = new Document();
        existing.setDocNo("DP政函〔2026〕003号");
        when(documentMapper.selectList(any())).thenReturn(List.of(existing));

        var res = controller.nextNo(Document.CAT_GOV_IN, 2026);
        assertEquals("DP政函〔2026〕004号", res.getData().get("docNo"));
    }

    @Test
    void addSupportsImmediateSignAndDefaultRedHeader() {
        when(documentMapper.selectList(any())).thenReturn(List.of());
        when(documentMapper.insert(any(Document.class))).thenAnswer(inv -> {
            Document d = inv.getArgument(0);
            d.setId(101L);
            return 1;
        });

        Document req = new Document();
        req.setCategory(Document.CAT_TENANT_OUT);
        req.setTitle("关于园区停电检修的通知");
        req.setDocDate(LocalDate.of(2026, 12, 7));
        req.setStatus(3);

        Result<Document> res = controller.add(req);
        Document created = res.getData();
        assertEquals("DP租发〔2026〕001号", created.getDocNo());
        assertEquals("DIPARK数智云仓产业园物业服务中心", created.getRedHeaderOrg());
        assertEquals(3, created.getStatus());
        assertNotNull(created.getSignTime());
        assertNotNull(created.getSignBy());
    }

    @Test
    void offlineUploadAutoNumbersAndStoresAttachment() {
        when(documentMapper.selectList(any())).thenReturn(List.of());
        when(documentMapper.insert(any(Document.class))).thenAnswer(inv -> {
            Document d = inv.getArgument(0);
            d.setId(202L);
            return 1;
        });
        when(storageService.store(any())).thenReturn(
                new FileStorageService.StoredResult("2026/12/a.pdf", "/uploads/2026/12/a.pdf", "pdf", "application/pdf", 512L, "消防检查通知.pdf"));

        MockMultipartFile file = new MockMultipartFile("file", "消防检查通知.pdf", "application/pdf", "%PDF-1.4".getBytes());
        Result<Document> res = controller.offlineUpload(file, Document.CAT_GOV_IN, null, "花都区消防救援大队", null, "花消〔2026〕12号", "2026-12-07", null, null);

        Document doc = res.getData();
        assertEquals("DP政函〔2026〕001号", doc.getDocNo());
        assertEquals("消防检查通知", doc.getTitle());
        assertEquals("OFFLINE", doc.getSourceMode());
        assertEquals(2, doc.getStatus()); // 行政收函默认待处理
        assertEquals("收文", doc.getDocType());
        verify(sysFileMapper).insert(any(SysFile.class));
    }
}
