package com.zhyq.park.dashboard.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.common.setting.BizSettings;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DashboardControllerTest {

    @Test
    @SuppressWarnings("unchecked")
    void overviewFiltersRoomsAndContractsByProjectIdAndComputesFullOccupancy() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BizSettings settings = mock(BizSettings.class);
        DashboardController controller = new DashboardController(jdbc, settings);

        when(jdbc.queryForObject(anyString(), eq(BigDecimal.class), any(Object[].class)))
                .thenReturn(BigDecimal.ZERO);
        when(jdbc.queryForObject(anyString(), eq(BigDecimal.class)))
                .thenReturn(BigDecimal.ZERO);
        when(jdbc.queryForObject(contains("FROM biz_contract WHERE status=5 AND deleted=0 AND project_id=?"), eq(Long.class), eq(1L)))
                .thenReturn(14L);
        when(jdbc.queryForObject(contains("contract_category='LEASE'"), eq(Long.class), eq(1L)))
                .thenReturn(7L);
        when(jdbc.queryForObject(contains("contract_category='PROPERTY'"), eq(Long.class), eq(1L)))
                .thenReturn(7L);
        when(jdbc.queryForObject(contains("FROM biz_tenant"), eq(Long.class), eq(1L)))
                .thenReturn(7L);
        when(jdbc.queryForList(contains("FROM biz_room WHERE deleted=0 AND project_id=?"), eq(1L)))
                .thenReturn(List.of(
                        Map.of("status", 5, "rent_area", new BigDecimal("4700"), "build_area", new BigDecimal("4700")),
                        Map.of("status", 5, "rent_area", new BigDecimal("4100"), "build_area", new BigDecimal("4100")),
                        Map.of("status", 5, "rent_area", new BigDecimal("4700"), "build_area", new BigDecimal("4700"))
                ));

        Result<Map<String, Object>> res = controller.overview(1L);
        Map<String, Object> data = res.getData();
        Map<String, Object> room = (Map<String, Object>) data.get("room");
        Map<String, Object> contract = (Map<String, Object>) data.get("contract");
        Map<String, Object> other = (Map<String, Object>) data.get("other");

        assertEquals(3L, room.get("total"));
        assertEquals(3L, room.get("rented"));
        assertEquals(100.0, ((Number) room.get("rentRate")).doubleValue(), 0.01);
        assertEquals(14L, contract.get("executing"));
        assertEquals(7L, contract.get("executingLease"));
        assertEquals(7L, contract.get("executingProperty"));
        assertEquals(7L, other.get("tenantTotal"));
    }
}
