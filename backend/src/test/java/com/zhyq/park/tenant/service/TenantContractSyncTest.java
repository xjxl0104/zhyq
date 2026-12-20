package com.zhyq.park.tenant.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TenantContractSyncTest {

    @Test
    void parsesParkZoneAndFireZoneAliasesIntoExactRoomNumbers() {
        // 1层B区、2层A~C区、3层A~C区、6层B~C区（云山供应链实际租赁范围）
        Set<String> yunshan = TenantContractSyncService.parseRoomNosFromScope("1层B区、2层A~C区、3层A~C区、6层B~C区");
        assertEquals(Set.of("102", "201", "202", "203", "301", "302", "303", "602", "603"), yunshan);

        // 防火分区一/二/三 ↔ 1/2/3 ↔ A/B/C
        assertEquals(Set.of("101"), TenantContractSyncService.parseRoomNosFromScope("一楼防火分区一"));
        assertEquals(Set.of("202", "203"), TenantContractSyncService.parseRoomNosFromScope("二层防火分区二至三"));
        assertEquals(Set.of("401", "402", "403"), TenantContractSyncService.parseRoomNosFromScope("4层A~C区"));
        assertEquals(Set.of("501"), TenantContractSyncService.parseRoomNosFromScope("5层A区"));
        assertEquals(Set.of("502", "503"), TenantContractSyncService.parseRoomNosFromScope("5层B~C区"));
        assertEquals(Set.of("601"), TenantContractSyncService.parseRoomNosFromScope("六楼防火分区1"));
        assertEquals(Set.of("701", "702", "703"), TenantContractSyncService.parseRoomNosFromScope("7楼整层"));
        assertEquals(Set.of("101", "601"), TenantContractSyncService.parseRoomNosFromScope("自编号101房、自编号601房"));
        assertEquals(Set.of("101"), TenantContractSyncService.parseRoomNosFromScope("DI PARK数智云仓产业园首层A区"));
        assertEquals(Set.of("102"), TenantContractSyncService.parseRoomNosFromScope("DI PARK数智云仓产业园首层B区"));
        assertEquals(Set.of("601"), TenantContractSyncService.parseRoomNosFromScope("DIPARK第六层的储存区一"));
        assertEquals(Set.of("502", "503"), TenantContractSyncService.parseRoomNosFromScope("DIPARK第五层储存区二及储存区三"));
        assertEquals(Set.of("602", "603"), TenantContractSyncService.parseRoomNosFromScope("DI PARK数智云仓产业园第六层储存区二及储存区三"));
    }

    @Test
    void containsAllSevenSampleParkEnterprisesAndElevenPropertyContracts() {
        assertEquals(7, TenantContractSyncService.PARK_ENTERPRISES.size());
        assertEquals(11, TenantContractSyncService.PARK_PROPERTY_CONTRACTS.size());
        assertTrue(TenantContractSyncService.PARK_PROPERTY_CONTRACTS.stream()
                .allMatch(c -> c.code().startsWith("WYFW-") && c.propertyPrice().compareTo(new java.math.BigDecimal("2.00")) == 0));
        assertTrue(TenantContractSyncService.PARK_ENTERPRISES.stream()
                .anyMatch(c -> "广东云山供应链科技有限公司".equals(c.fullName())
                        && "91440101MA59CKWN6A".equals(c.creditCode())));
        assertTrue(TenantContractSyncService.PARK_ENTERPRISES.stream()
                .anyMatch(c -> "广州云帕供应链管理有限公司".equals(c.fullName())
                        && "2026.8".equals(c.moveInDate())));
    }
}
