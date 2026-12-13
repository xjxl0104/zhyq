package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.action.ActionPieceworkEntities;
import com.zhyq.park.marketing.action.ActionPieceworkMappers;
import com.zhyq.park.marketing.action.ActionPieceworkService;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * V3.1 阶段 3 & 阶段 4 终极 QA 验收测试集：
 * 覆盖零底薪 S1~S6 动作计件（90天去重、LBS<=500m、小单先行、S6首月自动定级补差、一票否决+M 2倍倒扣、最低工资托底）
 * 与知人 Outbox 异步投递闭环。
 */
@ExtendWith(MockitoExtension.class)
class V31FinalQaAcceptanceTest {

    @Mock ActionPieceworkMappers.ActionPieceRuleMapper ruleMapper;
    @Mock ActionPieceworkMappers.ActionRecordMapper recordMapper;
    @Mock ActionPieceworkMappers.ActionDedup90dMapper dedupMapper;
    @Mock ActionPieceworkMappers.ActionSpotCheckMapper spotCheckMapper;
    @Mock ActionPieceworkMappers.ActionMonthlyLedgerMapper ledgerMapper;
    @Mock MktPromoterMapper promoterMapper;
    @Mock V3Mappers.PromoterTrackExtMapper trackExtMapper;
    @Mock V3Mappers.WhInquiryShowingMapper showingMapper;
    @Mock MktV3CalendarAndTaxOrchestrator calendarOrchestrator;
    @Mock V3Mappers.WarehouseDispatchExtMapper whExtMapper;
    @Mock MktV3PersistenceService persistenceService;

    private static ActionPieceworkEntities.ActionPieceRule rule(String code, String s, String m, String l, int lbs, int mAudit, int p0) {
        ActionPieceworkEntities.ActionPieceRule r = new ActionPieceworkEntities.ActionPieceRule();
        r.setStageCode(code);
        r.setSmallPrice(new BigDecimal(s));
        r.setMidPrice(new BigDecimal(m));
        r.setLargePrice(new BigDecimal(l));
        r.setRequireLbs500m(lbs);
        r.setRequireMAudit(mAudit);
        r.setRequireP0Scan(p0);
        r.setEnabled(1);
        return r;
    }

    @Test
    @DisplayName("QA-1: S3 现场拜访超 500m 硬拦截 + 90 天去重拦截 + 小单先行 12 元计件")
    void actionSubmitGuardsAndSmallTierFirst() {
        ActionPieceworkService svc = new ActionPieceworkService(
                ruleMapper, recordMapper, dedupMapper, spotCheckMapper, ledgerMapper,
                promoterMapper, trackExtMapper, showingMapper, calendarOrchestrator);
        when(ruleMapper.selectOne(any())).thenReturn(rule("S3", "12.00", "17.00", "20.00", 1, 1, 0));
        when(dedupMapper.selectOne(any())).thenReturn(null);

        // 超 500m 硬拦截
        assertThrows(BizException.class, () -> svc.submitAction(new ActionPieceworkService.SubmitActionCommand(
                10L, 100L, "测试品牌", "旗舰店", "91440101TEST", "13800001111", "S3", 680, null, Map.of())));

        // 正常 <=500m 放行，小单先行 12 元，进入 PENDING_M_AUDIT
        MktPromoter d = new MktPromoter();
        d.setId(10L);
        d.setParentId(20L);
        when(promoterMapper.selectById(10L)).thenReturn(d);
        when(recordMapper.insert(any(ActionPieceworkEntities.ActionRecord.class))).thenAnswer(inv -> {
            inv.getArgument(0, ActionPieceworkEntities.ActionRecord.class).setId(1L);
            return 1;
        });

        var rec = svc.submitAction(new ActionPieceworkService.SubmitActionCommand(
                10L, 100L, "测试品牌", "旗舰店", "91440101TEST", "13800001111", "S3", 120, null, Map.of()));
        assertEquals(new BigDecimal("12.00"), rec.getBasePaidAmount());
        assertEquals("PENDING_M_AUDIT", rec.getAuditStatus());

        // 90 天去重命中拦截
        ActionPieceworkEntities.ActionDedup90d lock = new ActionPieceworkEntities.ActionDedup90d();
        lock.setLockUntil(LocalDateTime.now().plusDays(85));
        when(dedupMapper.selectOne(any())).thenReturn(lock);
        assertThrows(BizException.class, () -> svc.submitAction(new ActionPieceworkService.SubmitActionCommand(
                11L, 100L, "测试品牌", "旗舰店", "91440101TEST", "13800001111", "S3", 80, null, Map.of())));
    }

    @Test
    @DisplayName("QA-2: S6 首月真实日均 3200 单自动定级 LARGE(1000元) 并自动补差 S1~S5 差额")
    void s6FirstMonthTrueUpAutoCalculatesDiff() {
        ActionPieceworkService svc = new ActionPieceworkService(
                ruleMapper, recordMapper, dedupMapper, spotCheckMapper, ledgerMapper,
                promoterMapper, trackExtMapper, showingMapper, calendarOrchestrator);
        when(ruleMapper.selectList(any())).thenReturn(List.of(
                rule("S1", "3.00", "4.00", "5.00", 0, 1, 0),
                rule("S3", "12.00", "17.00", "20.00", 1, 1, 0),
                rule("S5", "70.00", "160.00", "250.00", 0, 1, 1),
                rule("S6", "500.00", "800.00", "1000.00", 0, 0, 0)
        ));
        ActionPieceworkEntities.ActionRecord priorS3 = new ActionPieceworkEntities.ActionRecord();
        priorS3.setId(1L); priorS3.setStageCode("S3"); priorS3.setBasePaidAmount(new BigDecimal("12.00"));
        ActionPieceworkEntities.ActionRecord priorS5 = new ActionPieceworkEntities.ActionRecord();
        priorS5.setId(2L); priorS5.setStageCode("S5"); priorS5.setBasePaidAmount(new BigDecimal("70.00"));
        when(recordMapper.selectList(any())).thenReturn(List.of(priorS3, priorS5));
        when(recordMapper.selectCount(any())).thenReturn(0L);

        Map<String, Object> res = svc.triggerS6FirstMonthTrueUp(100L, 10L, "大客户", "13800002222", 3200);
        assertEquals("LARGE", res.get("tier"));
        assertEquals(new BigDecimal("1000.00"), res.get("s6IceBreakBonus"));
        // S3 补差 20-12=8，S5 补差 250-70=180，合计补差 188.00
        assertEquals(new BigDecimal("188.00"), res.get("priorActionsTrueupDiffTotal"));
        assertEquals(new BigDecimal("1188.00"), res.get("grandTotalAwarded"));
        assertNull(priorS3.getTrueupDiffAmount());
        assertNull(priorS5.getTrueupDiffAmount());
        var inserted = org.mockito.ArgumentCaptor.forClass(ActionPieceworkEntities.ActionRecord.class);
        org.mockito.Mockito.verify(recordMapper).insert(inserted.capture());
        assertEquals(new BigDecimal("188.00"), inserted.getValue().getTrueupDiffAmount());
    }

    @Test
    @DisplayName("QA-3: 5日锁单劳动法最低工资托底冲抵 + 造假一票否决与 M 2倍倒扣")
    void day5LockMinimumWageFloorAndFraudVeto() {
        ActionPieceworkService svc = new ActionPieceworkService(
                ruleMapper, recordMapper, dedupMapper, spotCheckMapper, ledgerMapper,
                promoterMapper, trackExtMapper, showingMapper, calendarOrchestrator);
        V3Entities.PromoterTrackExt staffD = new V3Entities.PromoterTrackExt();
        staffD.setPromoterId(10L); staffD.setStaffTrack("INT_D"); staffD.setEmploymentStatus("ACTIVE");
        V3Entities.PromoterTrackExt staffM = new V3Entities.PromoterTrackExt();
        staffM.setPromoterId(20L); staffM.setStaffTrack("INT_M"); staffM.setEmploymentStatus("ACTIVE");
        when(trackExtMapper.selectList(any())).thenReturn(List.of(staffD, staffM));

        // 业务 D 有一笔被抽查定性为造假(FRAUD_VETOED, 70元) -> D整月归零；M 2倍倒扣 140元
        ActionPieceworkEntities.ActionRecord fraudRec = new ActionPieceworkEntities.ActionRecord();
        fraudRec.setPromoterId(10L); fraudRec.setManagerId(20L);
        fraudRec.setBasePaidAmount(new BigDecimal("70.00"));
        fraudRec.setAuditStatus("FRAUD_VETOED");
        when(recordMapper.selectList(any())).thenReturn(List.of(fraudRec));
        when(ledgerMapper.selectOne(any())).thenReturn(null);
        when(calendarOrchestrator.enqueueZhirenOutboxBill(any(), any(), any(), any())).thenReturn(true);

        List<ActionPieceworkEntities.ActionMonthlyLedger> saved = new java.util.ArrayList<>();
        when(ledgerMapper.insert(any(ActionPieceworkEntities.ActionMonthlyLedger.class))).thenAnswer(inv -> {
            saved.add(inv.getArgument(0));
            return 1;
        });

        Map<String, Object> res = svc.lockDay5MonthlyActionBillsAndEnqueue("2026-12", new BigDecimal("2420.00"));
        assertEquals(2, res.get("staffCount"));
        assertEquals(2, res.get("enqueuedOutbox"));

        var dLedger = saved.stream().filter(l -> Long.valueOf(10L).equals(l.getPromoterId())).findFirst().orElseThrow();
        var mLedger = saved.stream().filter(l -> Long.valueOf(20L).equals(l.getPromoterId())).findFirst().orElseThrow();
        assertEquals(1, dLedger.getFraudVetoed());
        assertEquals(new BigDecimal("0.00"), dLedger.getFinalPayableAmount());
        assertEquals(new BigDecimal("140.00"), mLedger.getFraudPenaltyAmount());
        assertEquals(new BigDecimal("2420.00"), mLedger.getFloorTopupAmount());
    }
}
