package com.zhyq.park.marketing.action;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.MktV3CalendarAndTaxOrchestrator;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 动作证据：文件归属与类型核对、设备实时定位、服务端按客户登记坐标计算距离。 */
class ActionEvidenceServiceTest {

    private static JdbcTemplate jdbc;
    private SysFileMapper files;
    private FileStorageService storage;
    private ActionEvidenceService evidence;

    @BeforeAll
    static void boot() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:action_evidence;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE crm_customer (id BIGINT PRIMARY KEY, name VARCHAR(80), deleted INT DEFAULT 0,"
                + " version INT DEFAULT 1, update_time TIMESTAMP NULL, longitude DECIMAL(10,6) NULL, latitude DECIMAL(9,6) NULL)");
        jdbc.execute("CREATE TABLE crm_promoter (id BIGINT PRIMARY KEY, tenant_id BIGINT, parent_id BIGINT NULL)");
        jdbc.execute("CREATE TABLE crm_action_record (id BIGINT PRIMARY KEY, promoter_id BIGINT, manager_id BIGINT NULL)");
    }

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM crm_customer");
        jdbc.update("DELETE FROM crm_promoter");
        jdbc.update("DELETE FROM crm_action_record");
        jdbc.update("INSERT INTO crm_customer (id, name, longitude, latitude) VALUES (1,'广州客户',113.264385,23.129110),(2,'未登记坐标客户',NULL,NULL)");
        jdbc.update("INSERT INTO crm_promoter (id, tenant_id, parent_id) VALUES (43, 1, NULL), (44, 1, 43), (55, 1, NULL)");
        files = mock(SysFileMapper.class);
        storage = mock(FileStorageService.class);
        evidence = new ActionEvidenceService(files, storage, jdbc);
    }

    private void file(long id, long owner, String ext) {
        SysFile file = new SysFile();
        file.setId(id);
        file.setBizType(ActionEvidenceService.BIZ_TYPE);
        file.setBizId(owner);
        file.setExt(ext);
        when(files.selectById(id)).thenReturn(file);
    }

    @Test
    @DisplayName("上传证据：类型与大小受限，文件归属提交人并返回引用")
    void uploadChecksTypeAndSize() {
        when(files.insert(any(SysFile.class))).thenAnswer(invocation -> { ((SysFile) invocation.getArgument(0)).setId(31L); return 1; });
        when(storage.store(any())).thenReturn(new FileStorageService.StoredResult(
                "2026/12/x.jpg", "/uploads/2026/12/x.jpg", "jpg", "image/jpeg", 1024L, "门店.jpg"));
        var uploaded = evidence.upload(new MockMultipartFile("file", "门店.jpg", "image/jpeg", new byte[10]), 7L, "image");
        assertEquals("file:31", uploaded.get("reference"));
        ArgumentCaptor<SysFile> saved = ArgumentCaptor.forClass(SysFile.class);
        verify(files).insert(saved.capture());
        assertEquals(7L, saved.getValue().getBizId().longValue());
        assertEquals(ActionEvidenceService.BIZ_TYPE, saved.getValue().getBizType());

        assertThrows(BizException.class, () -> evidence.upload(new MockMultipartFile("file", "录音.mp3", "audio/mpeg", new byte[10]), 7L, "image"));
        assertThrows(BizException.class, () -> evidence.upload(new MockMultipartFile("file", "录音.exe", "application/octet-stream", new byte[10]), 7L, "audio"));
        assertThrows(BizException.class, () -> evidence.upload(new MockMultipartFile("file", "大图.jpg", "image/jpeg", new byte[10 * 1024 * 1024 + 1]), 7L, "image"));
        assertThrows(BizException.class, () -> evidence.upload(new MockMultipartFile("file", "x.jpg", "image/jpeg", new byte[10]), null, "image"));
        verify(storage, times(1)).store(any());
    }

    @Test
    @DisplayName("证据文件须为本人上传且类型与阶段一致；链接、他人文件与类型不符都拒绝")
    void verifiesOwnership() {
        file(31, 7L, "jpg");
        file(32, 8L, "png");
        file(33, 7L, "mp3");

        var verified = evidence.verifyOwnership("S2", Map.of("wechatScreenshot", "file:31", "shopScreenshot", "file:31", "note", "保留"), 7L);
        assertEquals("file:31", verified.get("wechatScreenshot"));
        assertEquals("保留", verified.get("note"));
        assertThrows(BizException.class, () -> evidence.verifyOwnership("S2", Map.of("wechatScreenshot", "https://x/y.jpg", "shopScreenshot", "file:31"), 7L));
        assertThrows(BizException.class, () -> evidence.verifyOwnership("S2", Map.of("wechatScreenshot", "file:32", "shopScreenshot", "file:31"), 7L));
        assertThrows(BizException.class, () -> evidence.verifyOwnership("S1", Map.of("callRecording", "file:31"), 7L));
        assertThrows(BizException.class, () -> evidence.verifyOwnership("S3", Map.of("watermarkPhotos", List.of("file:31", "file:33"), "auxEvidenceFile", "file:31"), 7L));
        assertEquals("file:33", evidence.verifyOwnership("S1", Map.of("callRecording", "file:33"), 7L).get("callRecording"));
    }

    @Test
    @DisplayName("设备实时定位须有范围内的经纬度与定位时间")
    void requiresDeviceLocation() {
        assertThrows(BizException.class, () -> ActionEvidenceService.requireDeviceLocation(Map.of()));
        assertThrows(BizException.class, () -> ActionEvidenceService.requireDeviceLocation(Map.of("deviceLocation", Map.of("latitude", 23.1))));
        assertThrows(BizException.class, () -> ActionEvidenceService.requireDeviceLocation(
                Map.of("deviceLocation", Map.of("latitude", 95, "longitude", 113.26))));
        assertThrows(BizException.class, () -> ActionEvidenceService.requireDeviceLocation(
                Map.of("deviceLocation", Map.of("latitude", 23.1, "longitude", 113.26))));
        var location = ActionEvidenceService.requireDeviceLocation(Map.of("deviceLocation",
                Map.of("latitude", "23.129110", "longitude", 113.264385, "recordedAt", " 2026-12-13 10:00:00 ")));
        assertEquals(23.129110, location.get("latitude"));
        assertEquals("2026-12-13 10:00:00", location.get("recordedAt"));
    }

    @Test
    @DisplayName("球面距离：同一点为 0，纬度相差 1 度约 111 公里")
    void haversine() {
        assertEquals(0, ActionEvidenceService.haversineMeters(23.129110, 113.264385, 23.129110, 113.264385), 0.001);
        double oneDegree = ActionEvidenceService.haversineMeters(23, 113, 24, 113);
        assertEquals(111_190, oneDegree, 500);
        assertEquals(2 * oneDegree, ActionEvidenceService.haversineMeters(23, 113, 25, 113), 1_000);
    }

    @Test
    @DisplayName("S3 距离按客户登记坐标在服务端计算；客户未登记坐标、未建档或已删除时拒绝，不估算")
    void computesDistanceServerSide() {
        Map<String, Object> at = Map.of("latitude", 23.129110, "longitude", 113.264385);
        assertEquals(0, evidence.distanceToCustomer(1L, at));
        double metersPerLng = ActionEvidenceService.haversineMeters(23.129110, 113.264385, 23.129110, 113.264385 + 0.001);
        int east = evidence.distanceToCustomer(1L, Map.of("latitude", 23.129110, "longitude", 113.265385));
        assertEquals(Math.round(metersPerLng), east, 1);
        assertTrue(east > 90 && east < 110, "北纬 23 度经度 0.001 度约 100 米");

        assertThrows(BizException.class, () -> evidence.distanceToCustomer(2L, at));
        assertThrows(BizException.class, () -> evidence.distanceToCustomer(null, at));
        assertThrows(BizException.class, () -> evidence.distanceToCustomer(999L, at));
        jdbc.update("UPDATE crm_customer SET deleted=1 WHERE id=1");
        assertThrows(BizException.class, () -> evidence.distanceToCustomer(1L, at));
    }

    @Test
    @DisplayName("提交 S3 动作时保存的距离是服务端计算值，客户端上报的距离不采信")
    void submitUsesServerDistance() {
        ActionPieceworkMappers.ActionRecordMapper recordMapper = mock(ActionPieceworkMappers.ActionRecordMapper.class);
        ActionPieceworkMappers.ActionPieceRuleMapper ruleMapper = mock(ActionPieceworkMappers.ActionPieceRuleMapper.class);
        MktPromoterMapper promoterMapper = mock(MktPromoterMapper.class);
        ActionPieceworkService service = new ActionPieceworkService(ruleMapper, recordMapper,
                mock(ActionPieceworkMappers.ActionDedup90dMapper.class), mock(ActionPieceworkMappers.ActionSpotCheckMapper.class),
                mock(ActionPieceworkMappers.ActionMonthlyLedgerMapper.class), promoterMapper,
                mock(V3Mappers.PromoterTrackExtMapper.class), mock(V3Mappers.WhInquiryShowingMapper.class),
                mock(MktV3CalendarAndTaxOrchestrator.class));
        ReflectionTestUtils.setField(service, "actionGuardEnabled", true);
        ReflectionTestUtils.setField(service, "actionEvidence", evidence);
        ActionPieceworkEntities.ActionPieceRule rule = new ActionPieceworkEntities.ActionPieceRule();
        rule.setStageCode("S3");
        rule.setSmallPrice(new BigDecimal("12.00"));
        rule.setRequireLbs500m(1);
        rule.setRequireMAudit(1);
        rule.setRequireP0Scan(0);
        rule.setEnabled(1);
        when(ruleMapper.selectOne(any())).thenReturn(rule);
        when(promoterMapper.selectById(7L)).thenReturn(new MktPromoter());
        file(31, 7L, "jpg");
        Map<String, Object> evidenceBody = Map.of("watermarkPhotos", List.of("file:31", "file:31"), "auxEvidenceFile", "file:31",
                "deviceLocation", Map.of("latitude", 23.129110, "longitude", 113.264385, "recordedAt", "2026-12-13 10:00:00"));

        var record = service.submitAction(new ActionPieceworkService.SubmitActionCommand(7L, 1L, "广州客户", null, null,
                "13800000000", "S3", 3, null, evidenceBody));
        assertEquals(0, record.getGpsDistanceM().intValue());

        // 方案 A：客户 #2 尚无登记基线坐标时，允许提交首次现场拜访并打 firstVisitBaseline 标记，经理核验通过后自动沉淀客户坐标
        var firstVisit = service.submitAction(new ActionPieceworkService.SubmitActionCommand(7L, 2L, "未登记坐标客户", null, null,
                "13900000002", "S3", null, null, evidenceBody));
        assertNull(firstVisit.getGpsDistanceM());
        assertEquals("PENDING_M_AUDIT", firstVisit.getAuditStatus());
        assertTrue(firstVisit.getEvidenceJson().contains("firstVisitBaseline"));
        firstVisit.setId(88L);
        when(recordMapper.selectById(88L)).thenReturn(firstVisit);
        V3Mappers.PromoterTrackExtMapper trackMapper = (V3Mappers.PromoterTrackExtMapper) ReflectionTestUtils.getField(service, "trackExtMapper");
        V3Entities.PromoterTrackExt directStaff = new V3Entities.PromoterTrackExt();
        directStaff.setPromoterId(7L);
        directStaff.setStaffTrack("INT_D");
        directStaff.setEmploymentStatus("ACTIVE");
        when(trackMapper.selectOne(any())).thenReturn(directStaff);
        service.auditByManager(88L, null, true, "核对门头照与定位一致", true, "admin");
        assertEquals(new BigDecimal("113.264385"), evidence.customerLocation(2L).get("longitude"));
        assertEquals(new BigDecimal("23.129110"), evidence.customerLocation(2L).get("latitude"));

        Map<String, Object> farAway = Map.of("watermarkPhotos", List.of("file:31", "file:31"), "auxEvidenceFile", "file:31",
                "deviceLocation", Map.of("latitude", 23.135, "longitude", 113.264385, "recordedAt", "2026-12-13 10:00:00"));
        var rejected = assertThrows(BizException.class, () -> service.submitAction(new ActionPieceworkService.SubmitActionCommand(
                7L, 1L, "广州客户", null, null, "13800000000", "S3", 0, null, farAway)));
        assertTrue(rejected.getMessage().contains("500"));
        verify(recordMapper, times(2)).insert(any(ActionPieceworkEntities.ActionRecord.class));
    }

    @Test
    @DisplayName("运营登记客户地址坐标：范围校验，客户不存在时拒绝")
    void savesCustomerLocation() {
        var saved = evidence.saveCustomerLocation(2L, new BigDecimal("113.2643854"), new BigDecimal("23.12911049"), "ops");
        assertEquals(new BigDecimal("113.264385"), saved.get("longitude"));
        assertEquals(new BigDecimal("23.129110"), saved.get("latitude"));
        assertEquals(new BigDecimal("113.264385"), evidence.customerLocation(2L).get("longitude"));

        assertThrows(BizException.class, () -> evidence.saveCustomerLocation(2L, new BigDecimal("190"), BigDecimal.ONE, "ops"));
        assertThrows(BizException.class, () -> evidence.saveCustomerLocation(2L, null, BigDecimal.ONE, "ops"));
        assertThrows(BizException.class, () -> evidence.saveCustomerLocation(999L, BigDecimal.ONE, BigDecimal.ONE, "ops"));
    }

    @Test
    @DisplayName("小程序证据文件下载：本人及直属上级经理可读，无关人员拒绝，m4a 规范为 audio/mp4 并附安全文件名")
    void loadEvidenceFileForPromoterChecksTeamAccessAndNormalizesM4a() {
        SysFile audio = new SysFile();
        audio.setId(4906L);
        audio.setBizType(ActionEvidenceService.BIZ_TYPE);
        audio.setBizId(44L);
        audio.setExt("m4a");
        audio.setContentType("audio/x-m4a");
        audio.setOriginalName("客户沟通录音.m4a");
        audio.setStorePath("2026/12/4906.m4a");
        when(files.selectById(4906L)).thenReturn(audio);
        java.nio.file.Path fakePath = java.nio.file.Path.of("uploads/2026/12/4906.m4a");
        when(storage.resolveExisting("2026/12/4906.m4a")).thenReturn(fakePath);

        var selfRes = evidence.loadEvidenceFileForPromoter(4906L, 44L);
        assertEquals("audio/mp4", selfRes.contentType());
        assertEquals("evidence_4906.m4a", selfRes.safeFilename(4906L));

        var mgrRes = evidence.loadEvidenceFileForPromoter(4906L, 43L);
        assertEquals(fakePath, mgrRes.path());

        BizException denied = assertThrows(BizException.class, () -> evidence.loadEvidenceFileForPromoter(4906L, 55L));
        assertEquals(403, denied.getCode());
    }
}
