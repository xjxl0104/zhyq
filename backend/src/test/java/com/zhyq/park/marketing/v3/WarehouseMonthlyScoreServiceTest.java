package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.service.MktPaymentProofService;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 云仓月度服务分评定（手册第十章 10.1）：2 日初评、8 日终评。
 * 货损理赔笔数由系统按月汇总；其余三维指标须有运营录入的依据；缺依据或无出库的仓不自动调级。
 */
@ExtendWith(MockitoExtension.class)
class WarehouseMonthlyScoreServiceTest {

    private static final String MONTH = "2026-11";

    @Mock JdbcTemplate jdbc;
    @Mock V3Mappers.WarehouseScoreInputMapper inputMapper;
    @Mock MktV3PersistenceService persistenceService;
    @Mock MktPaymentProofService proofs;
    @Mock MktAuditService audit;

    private WarehouseMonthlyScoreService service() {
        return spy(new WarehouseMonthlyScoreService(jdbc, inputMapper, persistenceService, proofs, audit));
    }

    private static V3Entities.WarehouseScoreInput input(String month) {
        var input = new V3Entities.WarehouseScoreInput();
        input.setWarehouseId(9L);
        input.setEvalMonth(month);
        input.setTimely24hRate(new BigDecimal("0.9900"));
        input.setErpOnlineRate(new BigDecimal("0.9950"));
        input.setOutageOver6hCnt(0);
        input.setP0Reply2hRate(new BigDecimal("0.9500"));
        input.setValidComplaintCnt(0);
        return input;
    }

    @Test
    @DisplayName("每万单理赔笔数按当月有效出库单量折算，合并主台账与未收敛理赔工单，无出库时为零")
    void claimRateIsDerivedFromMonthlyShipments() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(9L), any(), any()))
                .thenReturn(10_000, 2, 1, 2_500, 1, 0, 0, 3, 2);
        var svc = service();

        var a = svc.claimFacts(9L, YearMonth.parse(MONTH));
        var b = svc.claimFacts(9L, YearMonth.parse(MONTH));
        var c = svc.claimFacts(9L, YearMonth.parse(MONTH));

        assertEquals(new BigDecimal("3.000"), a.perTenThousand());
        assertEquals(new BigDecimal("4.000"), b.perTenThousand());
        assertEquals(0, c.orders());
        assertEquals(BigDecimal.ZERO, c.perTenThousand());
        assertEquals(5, c.claims());
    }

    @Test
    @DisplayName("缺少评定依据的仓不评级并列入待办，不用默认满分代替")
    void warehouseWithoutInputIsLeftUntouched() {
        var svc = service();
        doReturn(List.of(9L)).when(svc).warehousesWithSettlement(MONTH, null);
        doReturn(null).when(svc).findInput(9L, MONTH);

        var outcome = svc.runMonthlyEvaluation(MONTH, WarehouseMonthlyScoreService.STAGE_FINAL, null);

        assertEquals(0, outcome.evaluated());
        assertEquals(1, outcome.pending().size());
        assertEquals("MISSING_SCORE_INPUT", outcome.pending().get(0).get("reason"));
        verify(persistenceService, never()).evaluateAndSaveWarehouseScore(any(), anyString());
    }

    @Test
    @DisplayName("当月没有有效出库的仓不评级")
    void warehouseWithoutMonthlyShipmentIsNotRated() {
        var svc = service();
        doReturn(List.of(9L)).when(svc).warehousesWithSettlement(MONTH, null);
        doReturn(input(MONTH)).when(svc).findInput(9L, MONTH);
        doReturn(new WarehouseMonthlyScoreService.ClaimFacts(0, 2)).when(svc).claimFacts(9L, YearMonth.parse(MONTH));

        var outcome = svc.runMonthlyEvaluation(MONTH, WarehouseMonthlyScoreService.STAGE_INITIAL, null);

        assertEquals(0, outcome.evaluated());
        assertEquals("NO_MONTHLY_SHIPMENT", outcome.pending().get(0).get("reason"));
        verify(persistenceService, never()).evaluateAndSaveWarehouseScore(any(), anyString());
    }

    @Test
    @DisplayName("已录入依据且有出库的仓按录入值与系统理赔笔数评级，并记录评定阶段")
    void warehouseWithInputIsRatedFromEnteredFactsAndSystemClaims() {
        var svc = service();
        doReturn(List.of(9L)).when(svc).warehousesWithSettlement(MONTH, null);
        doReturn(input(MONTH)).when(svc).findInput(9L, MONTH);
        doReturn(new WarehouseMonthlyScoreService.ClaimFacts(5_000, 1)).when(svc).claimFacts(9L, YearMonth.parse(MONTH));

        var outcome = svc.runMonthlyEvaluation(MONTH, WarehouseMonthlyScoreService.STAGE_FINAL, null);

        assertEquals(1, outcome.evaluated());
        assertTrue(outcome.pending().isEmpty());
        var captor = ArgumentCaptor.forClass(V3WarehouseDispatchEngine.ServiceScoreInput.class);
        verify(persistenceService).evaluateAndSaveWarehouseScore(captor.capture(), eq("FINAL"));
        assertEquals(9L, captor.getValue().warehouseId());
        assertEquals(new BigDecimal("2.000"), captor.getValue().claimPer10k());
        assertEquals(new BigDecimal("0.9900"), captor.getValue().timely24hRate());
        assertEquals(new BigDecimal("0.9500"), captor.getValue().p0Reply2hRate());
    }

    @Test
    @DisplayName("初评不覆盖已完成的终评")
    void initialEvaluationNeverOverridesLockedFinalResult() {
        var svc = service();
        doReturn(List.of(9L)).when(svc).warehousesWithSettlement(MONTH, null);
        doReturn("FINAL").when(svc).scoreStage(9L, MONTH);

        var outcome = svc.runMonthlyEvaluation(MONTH, WarehouseMonthlyScoreService.STAGE_INITIAL, null);

        assertEquals(0, outcome.evaluated());
        assertEquals(1, outcome.keptFinal());
        assertEquals("FINAL_ALREADY_LOCKED", outcome.pending().get(0).get("reason"));
        verify(persistenceService, never()).evaluateAndSaveWarehouseScore(any(), anyString());
    }

    @Test
    @DisplayName("单个云仓评定失败只影响该仓，其他仓继续评定")
    void oneFailingWarehouseDoesNotBlockTheOthers() {
        var svc = service();
        doReturn(List.of(9L, 10L)).when(svc).warehousesWithSettlement(MONTH, null);
        doReturn(input(MONTH)).when(svc).findInput(anyLong(), eq(MONTH));
        doReturn(new WarehouseMonthlyScoreService.ClaimFacts(5_000, 1)).when(svc).claimFacts(anyLong(), any());
        doThrow(new BizException("云仓尚未完成准入四关并登记履约保证金，不能评定月度服务分"))
                .when(persistenceService).evaluateAndSaveWarehouseScore(
                        argThat(in -> in != null && in.warehouseId() == 9L), anyString());

        var outcome = svc.runMonthlyEvaluation(MONTH, WarehouseMonthlyScoreService.STAGE_FINAL, null);

        assertEquals(1, outcome.evaluated());
        assertEquals(1, outcome.pending().size());
        assertEquals(9L, outcome.pending().get(0).get("warehouseId"));
    }

    @Test
    @DisplayName("录入依据须为 0 到 1 的比率并附本仓凭证，否则拒绝")
    void scoreInputRejectsOutOfRangeRatesAndForeignProof() {
        var svc = service();
        var valid = new WarehouseMonthlyScoreService.ScoreInputRequest(3L, 9L, MONTH,
                new BigDecimal("0.9900"), new BigDecimal("0.9950"), 0, new BigDecimal("0.9500"), 0, "file:77", null);

        assertThrows(BizException.class, () -> svc.saveInput(
                new WarehouseMonthlyScoreService.ScoreInputRequest(3L, 9L, MONTH, new BigDecimal("1.2000"),
                        new BigDecimal("0.9950"), 0, new BigDecimal("0.9500"), 0, "file:77", null), "ops"));
        assertThrows(BizException.class, () -> svc.saveInput(
                new WarehouseMonthlyScoreService.ScoreInputRequest(3L, 9L, MONTH, new BigDecimal("0.9900"),
                        new BigDecimal("0.9950"), -1, new BigDecimal("0.9500"), 0, "file:77", null), "ops"));
        assertThrows(BizException.class, () -> svc.saveInput(
                new WarehouseMonthlyScoreService.ScoreInputRequest(3L, 9L, MONTH, new BigDecimal("0.9900"),
                        new BigDecimal("0.9950"), 0, new BigDecimal("0.9500"), 0, null, null), "ops"));
        verify(inputMapper, never()).insert(any(V3Entities.WarehouseScoreInput.class));
        verifyNoInteractions(proofs);

        when(jdbc.queryForList(anyString(), eq(9L))).thenReturn(List.of(
                Map.of("tenant_id", 7L, "project_id", 3L, "erp_passed_4gates", 1)));
        when(proofs.require("file:77", "mkt_wh_score", 9L)).thenReturn("file:77");
        when(inputMapper.insert(any(V3Entities.WarehouseScoreInput.class))).thenAnswer(inv -> {
            inv.getArgument(0, V3Entities.WarehouseScoreInput.class).setId(55L);
            return 1;
        });

        assertEquals(55L, svc.saveInput(valid, "ops"));
        var saved = ArgumentCaptor.forClass(V3Entities.WarehouseScoreInput.class);
        verify(inputMapper).insert(saved.capture());
        assertEquals(7L, saved.getValue().getTenantId());
        assertEquals(3L, saved.getValue().getProjectId());
        assertEquals("ops", saved.getValue().getEnteredBy());
        verify(audit).log(eq("warehouse.score.input"), eq("warehouse_score_input"), eq(9L), anyString());
    }

    @Test
    @DisplayName("未完成准入四关的云仓不能录入评定依据")
    void warehouseWithoutFourGatesCannotReceiveScoreInput() {
        var svc = service();
        when(jdbc.queryForList(anyString(), eq(9L))).thenReturn(List.of(
                Map.of("tenant_id", 7L, "project_id", 3L, "erp_passed_4gates", 0)));

        assertThrows(BizException.class, () -> svc.saveInput(new WarehouseMonthlyScoreService.ScoreInputRequest(
                3L, 9L, MONTH, new BigDecimal("0.9900"), new BigDecimal("0.9950"), 0,
                new BigDecimal("0.9500"), 0, "file:77", null), "ops"));
        verifyNoInteractions(proofs);
    }

    @Test
    @DisplayName("月份格式不合法或阶段不合法时拒绝执行")
    void invalidMonthOrStageIsRejected() {
        var svc = service();
        assertThrows(BizException.class, () -> svc.runMonthlyEvaluation("2026/11", "FINAL", null));
        assertThrows(BizException.class, () -> svc.runMonthlyEvaluation(MONTH, "PRELIMINARY", null));
    }

    @Test
    @DisplayName("评分落库不替云仓补记保证金：未登记准入的仓拒绝评定，未缴保证金的仓保持冻结")
    void scorePersistenceNeverFabricatesDepositOrWaivesFreeze() {
        var persistence = new MktV3PersistenceService(
                mock(V3Mappers.WarehouseDispatchExtMapper.class), mock(V3Mappers.WarehouseMonthlyScoreMapper.class),
                mock(V3Mappers.WhInquiryShowingMapper.class), mock(V3Mappers.ContractV3ExtMapper.class),
                mock(V3Mappers.ContractSubWarehouseMapper.class), mock(V3Mappers.CommissionV3LedgerMapper.class),
                mock(V3Mappers.PromoterTrackExtMapper.class), mock(V3Mappers.VisitCheckinMapper.class),
                mock(V3Mappers.ContractCommissionPlanMapper.class), mock(V3Mappers.DirectKpiAppealReviewMapper.class),
                mock(V3Mappers.InternalDeviceMutexGuardMapper.class), mock(JdbcTemplate.class));
        var full = V3WarehouseDispatchEngine.evaluateMonthlyScore(new V3WarehouseDispatchEngine.ServiceScoreInput(
                9L, MONTH, new BigDecimal("0.995"), BigDecimal.ZERO, new BigDecimal("0.999"), 0, false,
                new BigDecimal("0.98"), 0));

        var noDeposit = new V3Entities.WarehouseDispatchExt();
        noDeposit.setDepositBalance(BigDecimal.ZERO);
        assertTrue(MktV3PersistenceService.shouldFreezeNewLeads(full, noDeposit));

        var missingDeposit = new V3Entities.WarehouseDispatchExt();
        assertTrue(MktV3PersistenceService.shouldFreezeNewLeads(full, missingDeposit));

        var paid = new V3Entities.WarehouseDispatchExt();
        paid.setDepositBalance(new BigDecimal("50000.00"));
        assertFalse(MktV3PersistenceService.shouldFreezeNewLeads(full, paid));

        var gradeC = V3WarehouseDispatchEngine.evaluateMonthlyScore(new V3WarehouseDispatchEngine.ServiceScoreInput(
                9L, MONTH, new BigDecimal("0.960"), new BigDecimal("105"), new BigDecimal("0.970"), 2, false,
                new BigDecimal("0.60"), 2));
        assertTrue(MktV3PersistenceService.shouldFreezeNewLeads(gradeC, paid));

        assertThrows(BizException.class, () -> persistence.evaluateAndSaveWarehouseScore(
                new V3WarehouseDispatchEngine.ServiceScoreInput(9L, MONTH, new BigDecimal("0.995"), BigDecimal.ZERO,
                        new BigDecimal("0.999"), 0, false, new BigDecimal("0.98"), 0), "FINAL"));
    }

    @Test
    @DisplayName("录入瞒报漏推标记后，月度评定触发 ERP 维 -20 分归零惩罚")
    void concealedOrdersFoundFlagPropagatesToScoreEvaluation() {
        var svc = service();
        when(jdbc.queryForList(anyString(), eq(9L))).thenReturn(List.of(
                Map.of("tenant_id", 7L, "project_id", 3L, "erp_passed_4gates", 1)));
        when(proofs.require("file:88", "mkt_wh_score", 9L)).thenReturn("file:88");
        var savedCaptor = ArgumentCaptor.forClass(V3Entities.WarehouseScoreInput.class);
        when(inputMapper.insert(savedCaptor.capture())).thenReturn(1);

        svc.saveInput(new WarehouseMonthlyScoreService.ScoreInputRequest(
                3L, 9L, MONTH, new BigDecimal("0.9950"), new BigDecimal("0.9990"), 0,
                new BigDecimal("0.9800"), 0, "file:88", "核查发现漏推ERP单", true), "ops");
        var saved = savedCaptor.getValue();
        assertTrue(WarehouseMonthlyScoreService.isConcealedOrdersFound(saved));

        doReturn(List.of(9L)).when(svc).warehousesWithSettlement(MONTH, null);
        doReturn(saved).when(svc).findInput(9L, MONTH);
        doReturn(new WarehouseMonthlyScoreService.ClaimFacts(10_000, 0)).when(svc).claimFacts(9L, YearMonth.parse(MONTH));

        svc.runMonthlyEvaluation(MONTH, WarehouseMonthlyScoreService.STAGE_FINAL, null);
        var evalCaptor = ArgumentCaptor.forClass(V3WarehouseDispatchEngine.ServiceScoreInput.class);
        verify(persistenceService).evaluateAndSaveWarehouseScore(evalCaptor.capture(), eq("FINAL"));
        assertTrue(evalCaptor.getValue().concealedOrdersFound());
        var evaluated = V3WarehouseDispatchEngine.evaluateMonthlyScore(evalCaptor.getValue());
        assertEquals(new BigDecimal("0.00"), evaluated.erpScore());
        assertEquals(new BigDecimal("80.00"), evaluated.totalScore());
    }
}
