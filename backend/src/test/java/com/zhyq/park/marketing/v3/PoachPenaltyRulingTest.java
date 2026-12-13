package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 私接罚没按库内数据裁决：同一询价单只执行一次，赔付给原报备人，不用界面传入的金额。 */
class PoachPenaltyRulingTest {

    private V3Mappers.WarehouseDispatchExtMapper whExtMapper = mock(V3Mappers.WarehouseDispatchExtMapper.class);
    private V3Mappers.WhInquiryShowingMapper showingMapper = mock(V3Mappers.WhInquiryShowingMapper.class);
    private V3Mappers.CommissionV3LedgerMapper ledgerMapper = mock(V3Mappers.CommissionV3LedgerMapper.class);
    private MktV3PersistenceService service;

    @BeforeEach
    void setUp() {
        for (Class<?> type : new Class<?>[]{V3Entities.WarehouseDispatchExt.class, V3Entities.WhInquiryShowing.class,
                V3Entities.CommissionV3Ledger.class}) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), type);
        }
        service = new MktV3PersistenceService(whExtMapper, mock(V3Mappers.WarehouseMonthlyScoreMapper.class), showingMapper,
                mock(V3Mappers.ContractV3ExtMapper.class), mock(V3Mappers.ContractSubWarehouseMapper.class), ledgerMapper,
                mock(V3Mappers.PromoterTrackExtMapper.class), mock(V3Mappers.VisitCheckinMapper.class),
                mock(V3Mappers.ContractCommissionPlanMapper.class), mock(V3Mappers.DirectKpiAppealReviewMapper.class),
                mock(V3Mappers.InternalDeviceMutexGuardMapper.class), mock(JdbcTemplate.class));
    }

    private V3Entities.WhInquiryShowing inquiry(String poachStatus, int confirmed, LocalDateTime protectUntil) {
        V3Entities.WhInquiryShowing inq = new V3Entities.WhInquiryShowing();
        inq.setId(31L);
        inq.setWarehouseId(101L);
        inq.setPromoterId(7L);
        inq.setPoachStatus(poachStatus);
        inq.setP0RealConfirmed(confirmed);
        inq.setProtectUntil(protectUntil);
        return inq;
    }

    private V3Entities.WarehouseDispatchExt warehouse(String deposit) {
        V3Entities.WarehouseDispatchExt ext = new V3Entities.WarehouseDispatchExt();
        ext.setWarehouseId(101L);
        ext.setDepositBalance(new BigDecimal(deposit));
        ext.setTierGrade("A");
        return ext;
    }

    @Test
    @DisplayName("5 万保证金裁决生效：罚没按库内余额，赔付记给原报备人，同一询价单重复裁决被拒绝")
    void rulingUsesStoredBalanceAndRunsOnce() {
        when(showingMapper.selectById(31L)).thenReturn(inquiry("NORMAL", 1, LocalDateTime.now().plusDays(30)));
        when(whExtMapper.selectById(101L)).thenReturn(warehouse("50000.00"));

        var result = service.executePoachPenaltyInDb(101L, 31L, "绕开平台与货主私签");

        assertEquals(new BigDecimal("50000.00"), result.forfeitedDeposit());
        assertEquals(new BigDecimal("25000.00"), result.promoterCompensation50Pct());
        assertEquals(new BigDecimal("25000.00"), result.platformRiskPool50Pct());
        var captor = org.mockito.ArgumentCaptor.forClass(V3Entities.CommissionV3Ledger.class);
        verify(ledgerMapper).insert(captor.capture());
        assertEquals(7L, captor.getValue().getPayeeId(), "赔付对象是询价单的原报备人");
        assertEquals(new BigDecimal("25000.00"), captor.getValue().getAmount());
        verify(showingMapper).update(isNull(), any());
        verify(whExtMapper).update(isNull(), any());

        when(showingMapper.selectById(31L)).thenReturn(inquiry("PENALIZED_BLACKLISTED", 1, LocalDateTime.now().plusDays(30)));
        assertThrows(BizException.class, () -> service.executePoachPenaltyInDb(101L, 31L, "重复"));
        verify(ledgerMapper, times(1)).insert(any(V3Entities.CommissionV3Ledger.class));
    }

    @Test
    @DisplayName("未经 P0 核销、已过保护期、仓不一致或没有保证金余额时不执行罚没")
    void rejectsUnprovenOrRepeatedOrUnfundedRulings() {
        when(whExtMapper.selectById(101L)).thenReturn(warehouse("50000.00"));

        when(showingMapper.selectById(31L)).thenReturn(inquiry("NORMAL", 0, LocalDateTime.now().plusDays(30)));
        assertThrows(BizException.class, () -> service.executePoachPenaltyInDb(101L, 31L, null));

        when(showingMapper.selectById(31L)).thenReturn(inquiry("NORMAL", 1, LocalDateTime.now().minusDays(1)));
        assertThrows(BizException.class, () -> service.executePoachPenaltyInDb(101L, 31L, null));

        when(showingMapper.selectById(31L)).thenReturn(inquiry("NORMAL", 1, LocalDateTime.now().plusDays(30)));
        assertThrows(BizException.class, () -> service.executePoachPenaltyInDb(102L, 31L, null));

        when(whExtMapper.selectById(101L)).thenReturn(warehouse("0.00"));
        assertThrows(BizException.class, () -> service.executePoachPenaltyInDb(101L, 31L, null));

        when(whExtMapper.selectById(101L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.executePoachPenaltyInDb(101L, 31L, null));
        verify(ledgerMapper, never()).insert(any(V3Entities.CommissionV3Ledger.class));
    }
}
