package com.zhyq.park.marketing.action;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.MktV3CalendarAndTaxOrchestrator;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 动作计件硬校验：证据、零元重复记录、经理审核、按人抽查、托底与转化冻结的纯函数。 */
class ActionGuardTest {

    private ActionPieceworkMappers.ActionPieceRuleMapper ruleMapper = mock(ActionPieceworkMappers.ActionPieceRuleMapper.class);
    private ActionPieceworkMappers.ActionRecordMapper recordMapper = mock(ActionPieceworkMappers.ActionRecordMapper.class);
    private ActionPieceworkMappers.ActionDedup90dMapper dedupMapper = mock(ActionPieceworkMappers.ActionDedup90dMapper.class);
    private ActionPieceworkMappers.ActionSpotCheckMapper spotCheckMapper = mock(ActionPieceworkMappers.ActionSpotCheckMapper.class);
    private ActionPieceworkMappers.ActionMonthlyLedgerMapper ledgerMapper = mock(ActionPieceworkMappers.ActionMonthlyLedgerMapper.class);
    private MktPromoterMapper promoterMapper = mock(MktPromoterMapper.class);
    private V3Mappers.PromoterTrackExtMapper trackExtMapper = mock(V3Mappers.PromoterTrackExtMapper.class);
    private V3Mappers.WhInquiryShowingMapper showingMapper = mock(V3Mappers.WhInquiryShowingMapper.class);
    private MktV3CalendarAndTaxOrchestrator orchestrator = mock(MktV3CalendarAndTaxOrchestrator.class);

    private ActionPieceworkService service;

    @BeforeEach
    void setUp() {
        for (Class<?> type : List.of(ActionPieceworkEntities.ActionRecord.class,
                ActionPieceworkEntities.ActionDedup90d.class, ActionPieceworkEntities.ActionSpotCheck.class,
                ActionPieceworkEntities.ActionMonthlyLedger.class, ActionPieceworkEntities.ActionPieceRule.class,
                V3Entities.PromoterTrackExt.class)) {
            com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                    new org.apache.ibatis.builder.MapperBuilderAssistant(new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                    type);
        }
        service = new ActionPieceworkService(ruleMapper, recordMapper, dedupMapper, spotCheckMapper, ledgerMapper,
                promoterMapper, trackExtMapper, showingMapper, orchestrator);
        ReflectionTestUtils.setField(service, "actionGuardEnabled", true);
    }

    private static ActionPieceworkEntities.ActionPieceRule rule(String code, int lbs, int mAudit) {
        ActionPieceworkEntities.ActionPieceRule r = new ActionPieceworkEntities.ActionPieceRule();
        r.setStageCode(code);
        r.setSmallPrice(new BigDecimal("12.00"));
        r.setMidPrice(new BigDecimal("17.00"));
        r.setLargePrice(new BigDecimal("20.00"));
        r.setRequireLbs500m(lbs);
        r.setRequireMAudit(mAudit);
        r.setRequireP0Scan(0);
        r.setEnabled(1);
        return r;
    }

    private static Map<String, Object> s3Evidence() {
        return Map.of("watermarkPhotos", List.of("a.jpg", "b.jpg"), "auxEvidenceFile", "card.jpg",
                "deviceLocation", Map.of("latitude", 23.129110, "longitude", 113.264385, "accuracy", 18, "recordedAt", "2026-12-13 10:00:00"));
    }

    private static ActionPieceworkService.SubmitActionCommand s3(Map<String, Object> evidence, Integer distance) {
        return new ActionPieceworkService.SubmitActionCommand(7L, 1L, "甲公司", null, "91440101MA5EXAMP01",
                "13800000000", "S3", distance, null, evidence);
    }

    private static Map<String, Object> s2Evidence() {
        Map<String, Object> profile = new HashMap<>();
        for (String field : ActionEvidenceGuard.S2_PROFILE_FIELDS) profile.put(field, "有");
        Map<String, Object> evidence = new HashMap<>();
        evidence.put("profile", profile);
        evidence.put("wechatScreenshot", "wx.png");
        evidence.put("shopScreenshot", "shop.png");
        return evidence;
    }

    @Test
    @DisplayName("证据不全的动作在服务端被拒绝：S1 通话 89 秒与缺录音、S2 缺任一项画像或截图、S3 缺定位、水印照或辅助证据")
    void incompleteEvidenceIsRejected() {
        Map<String, Object> short89 = Map.of("callDurationSec", 89, "callRecording", "a.mp3");
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S1", null, short89));
        assertDoesNotThrow(() -> ActionEvidenceGuard.requireEvidence("S1", null,
                Map.of("callDurationSec", 90, "callRecording", "a.mp3")));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S1", null,
                Map.of("callDurationSec", 90, "callRecording", "a.mp3", "estDailyOrders", 199)));
        assertDoesNotThrow(() -> ActionEvidenceGuard.requireEvidence("S1", null,
                Map.of("callDurationSec", 90, "callRecording", "a.mp3", "estDailyOrders", 200)));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S4", null, Map.of()));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S4", null,
                Map.of("quoteSummary", "华南仓标准价 2.5 元/单对比方案")));
        assertDoesNotThrow(() -> ActionEvidenceGuard.requireEvidence("S4", null,
                Map.of("creditCode", "91440101MA5ABCDEF1", "quoteSummary", "华南仓标准价 2.5 元/单对比方案")));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S1", null,
                Map.of("callDurationSec", 120)));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S1", null,
                Map.of("callDurationSec", "九十秒", "callRecording", "a.mp3")));

        assertDoesNotThrow(() -> ActionEvidenceGuard.requireEvidence("S2", null, s2Evidence()));
        // S2 阶段统一社会信用代码改为选填，留空应放行
        Map<String, Object> s2WithoutCreditCode = s2Evidence();
        @SuppressWarnings("unchecked")
        Map<String, Object> s2Prof = (Map<String, Object>) s2WithoutCreditCode.get("profile");
        s2Prof.put("creditCode", " ");
        assertDoesNotThrow(() -> ActionEvidenceGuard.requireEvidence("S2", null, s2WithoutCreditCode));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S2", null, Map.of()));
        Map<String, Object> missingShop = s2Evidence();
        missingShop.remove("shopScreenshot");
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S2", null, missingShop));
        @SuppressWarnings("unchecked")
        Map<String, Object> ninthBlank = s2Evidence();
        @SuppressWarnings("unchecked")
        Map<String, Object> profile = (Map<String, Object>) ninthBlank.get("profile");
        profile.put("expectedSwitchTime", " ");
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S2", null, ninthBlank));

        assertDoesNotThrow(() -> ActionEvidenceGuard.requireEvidence("S3", 500, s3Evidence()));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S3", 501, s3Evidence()));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S3", null, s3Evidence()));
        Map<String, Object> s3FirstVisit = new HashMap<>(s3Evidence());
        s3FirstVisit.put("firstVisitBaseline", true);
        assertDoesNotThrow(() -> ActionEvidenceGuard.requireEvidence("S3", null, s3FirstVisit));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S3", 120,
                Map.of("watermarkPhotos", List.of("a.jpg"), "auxEvidenceFile", "card.jpg")));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S3", 120,
                Map.of("watermarkPhotos", List.of("a.jpg", "b.jpg"))));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S3", 120,
                Map.of("watermarkPhotos", List.of("a.jpg", "b.jpg"), "auxEvidenceFile", "card.jpg")));
        assertThrows(BizException.class, () -> ActionEvidenceGuard.requireEvidence("S3", 120,
                Map.of("watermarkPhotos", List.of("a.jpg", "b.jpg"), "auxEvidenceFile", "card.jpg",
                        "deviceLocation", Map.of("latitude", 23.1, "longitude", 113.26))));

        when(ruleMapper.selectOne(any())).thenReturn(rule("S3", 1, 1));
        assertThrows(BizException.class, () -> service.submitAction(s3(Map.of(), 120)));
        verify(recordMapper, never()).insert(any(ActionPieceworkEntities.ActionRecord.class));
    }

    @Test
    @DisplayName("90 天内换人、换渠道再次提交同一客户同一阶段的动作，保留一条零元跟进记录，不计件、不进入审核、不顺延期限")
    void duplicateWithinNinetyDaysKeepsZeroPaidRecord() {
        when(ruleMapper.selectOne(any())).thenReturn(rule("S3", 1, 1));
        ActionPieceworkEntities.ActionDedup90d hit = new ActionPieceworkEntities.ActionDedup90d();
        hit.setDedupKeyType("PHONE");
        hit.setDedupKeyValue("13800000000");
        hit.setStageCode("S3");
        hit.setFirstPromoterId(8L);
        hit.setActionRecordId(99L);
        hit.setLockUntil(LocalDateTime.of(2027, 3, 1, 0, 0));
        when(dedupMapper.selectOne(any())).thenReturn(hit);

        var record = service.submitAction(s3(s3Evidence(), 120));

        assertEquals(ActionPieceworkService.STATUS_ZERO_DUPLICATE, record.getAuditStatus());
        assertEquals(0, BigDecimal.ZERO.compareTo(record.getBasePaidAmount()));
        assertEquals(7L, record.getPromoterId());
        assertTrue(record.getMAuditNote().contains("2027-03-01"));
        verify(recordMapper).insert(record);
        verify(dedupMapper, never()).insert(any(ActionPieceworkEntities.ActionDedup90d.class));
        verify(dedupMapper, never()).delete(any());
    }

    @Test
    @DisplayName("没有直属经理的提交保持待审由运营升级，不再直接通过")
    void submissionWithoutManagerStaysPending() {
        when(ruleMapper.selectOne(any())).thenReturn(rule("S3", 1, 1));
        when(dedupMapper.selectOne(any())).thenReturn(null);
        when(promoterMapper.selectById(7L)).thenReturn(null);

        var record = service.submitAction(s3(s3Evidence(), 120));

        assertEquals("PENDING_M_AUDIT", record.getAuditStatus());
        assertNull(record.getManagerId());
        assertEquals(new BigDecimal("12.00"), record.getBasePaidAmount());
    }

    @Test
    @DisplayName("经理审核：自审、跨团队、非直营经理与超过 48 小时均被拦截，符合条件的审核通过")
    void managerAuditChecksTeamIdentityAndFortyEightHours() {
        when(ruleMapper.selectOne(any())).thenReturn(rule("S3", 1, 1));
        when(dedupMapper.selectOne(any())).thenReturn(null);
        MktPromoter submitter = new MktPromoter();
        submitter.setId(7L);
        submitter.setParentId(5L);
        when(promoterMapper.selectById(7L)).thenReturn(submitter);
        var pending = service.submitAction(s3(s3Evidence(), 120));
        assertEquals(5L, pending.getManagerId());

        V3Entities.PromoterTrackExt manager = new V3Entities.PromoterTrackExt();
        manager.setPromoterId(5L);
        manager.setStaffTrack("INT_M");
        manager.setEmploymentStatus("ACTIVE");
        when(trackExtMapper.selectOne(any())).thenReturn(manager);

        when(recordMapper.selectById(1L)).thenReturn(pending);
        assertThrows(BizException.class, () -> service.auditByManager(1L, 7L, true, "自审"));
        assertThrows(BizException.class, () -> service.auditByManager(1L, null, true, "未指定"));
        manager.setStaffTrack("INT_D");
        assertThrows(BizException.class, () -> service.auditByManager(1L, 5L, true, "审核人不是经理"));
        manager.setStaffTrack("INT_M");
        manager.setEmploymentStatus("RESIGNED");
        assertThrows(BizException.class, () -> service.auditByManager(1L, 5L, true, "离职经理不能审核"));
        manager.setEmploymentStatus("ACTIVE");

        var otherTeam = service.submitAction(s3(s3Evidence(), 130));
        otherTeam.setManagerId(6L);
        when(recordMapper.selectById(2L)).thenReturn(otherTeam);
        assertThrows(BizException.class, () -> service.auditByManager(2L, 5L, true, "跨团队"));

        var approved = service.auditByManager(1L, 5L, true, "现场核实通过");
        assertEquals("APPROVED", approved.getAuditStatus());

        var stale = service.submitAction(s3(s3Evidence(), 140));
        stale.setSubmittedAt(LocalDateTime.now().minusHours(49));
        when(recordMapper.selectById(3L)).thenReturn(stale);
        assertThrows(BizException.class, () -> service.auditByManager(3L, 5L, true, "超时"));
        assertEquals("PENDING_M_AUDIT", stale.getAuditStatus());
    }

    @Test
    @DisplayName("按人抽查：10 条现场类合格动作抽 3 条，40 条抽 6 条，每人至少 1 条")
    void spotCheckSamplesPerPersonWithSiteVisitMinimum() {
        assertEquals(3, ActionEvidenceGuard.sampleSize(10, 10));
        assertEquals(6, ActionEvidenceGuard.sampleSize(40, 40));
        assertEquals(1, ActionEvidenceGuard.sampleSize(2, 0));
        assertEquals(0, ActionEvidenceGuard.sampleSize(0, 0));

        List<ActionPieceworkEntities.ActionRecord> approved = new ArrayList<>();
        long id = 1;
        for (int i = 0; i < 10; i++) {
            ActionPieceworkEntities.ActionRecord r = new ActionPieceworkEntities.ActionRecord();
            r.setId(id++);
            r.setPromoterId(7L);
            r.setStageCode("S3");
            approved.add(r);
        }
        for (int i = 0; i < 40; i++) {
            ActionPieceworkEntities.ActionRecord r = new ActionPieceworkEntities.ActionRecord();
            r.setId(id++);
            r.setPromoterId(8L);
            r.setStageCode(i < 4 ? "S3" : "S1");
            approved.add(r);
        }
        when(recordMapper.selectList(any())).thenReturn(approved);
        when(spotCheckMapper.selectCount(any())).thenReturn(0L);

        Map<String, Object> result = service.generateDay2SpotCheckPool("2026-11");

        ArgumentCaptor<ActionPieceworkEntities.ActionSpotCheck> captor =
                ArgumentCaptor.forClass(ActionPieceworkEntities.ActionSpotCheck.class);
        verify(spotCheckMapper, times(9)).insert(captor.capture());
        Map<Long, Integer> perPerson = new HashMap<>();
        for (var check : captor.getAllValues()) perPerson.merge(check.getPromoterId(), 1, Integer::sum);
        assertEquals(3, perPerson.get(7L));
        assertEquals(6, perPerson.get(8L));
        assertEquals(9, result.get("sampledCount"));
    }

    @Test
    @DisplayName("最低工资托底只补一次；新人前两月不触发转化冻结，老员工两月合计达到 3,000 元且零签约才触发")
    void floorTopUpAndConversionFreezeRules() {
        assertEquals(new BigDecimal("1420.00"), ActionEvidenceGuard.topUpDue(
                new BigDecimal("2420.00"), new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO));
        assertEquals(new BigDecimal("820.00"), ActionEvidenceGuard.topUpDue(
                new BigDecimal("2420.00"), new BigDecimal("1000.00"), BigDecimal.ZERO, new BigDecimal("600.00")));
        assertEquals(new BigDecimal("0.00"), ActionEvidenceGuard.topUpDue(
                new BigDecimal("2420.00"), new BigDecimal("1000.00"), new BigDecimal("1420.00"), new BigDecimal("600.00")));
        assertEquals(new BigDecimal("0.00"), ActionEvidenceGuard.topUpDue(
                new BigDecimal("2420.00"), new BigDecimal("3000.00"), BigDecimal.ZERO, BigDecimal.ZERO));

        assertFalse(ActionEvidenceGuard.conversionFrozen(1, new BigDecimal("1500"), new BigDecimal("1500"), 0, new BigDecimal("3000")));
        assertTrue(ActionEvidenceGuard.conversionFrozen(2, new BigDecimal("1500"), new BigDecimal("1500"), 0, new BigDecimal("3000")));
        assertFalse(ActionEvidenceGuard.conversionFrozen(2, new BigDecimal("1500"), new BigDecimal("1499.99"), 0, new BigDecimal("3000")));
        assertFalse(ActionEvidenceGuard.conversionFrozen(2, new BigDecimal("2000"), new BigDecimal("2000"), 1, new BigDecimal("3000")));
    }
}
