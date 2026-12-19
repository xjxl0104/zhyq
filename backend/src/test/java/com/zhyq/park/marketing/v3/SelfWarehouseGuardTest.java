package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.v3.MktV3DailyAccrualService.ReplayLine;
import com.zhyq.park.marketing.v3.MktV3DailyAccrualService.WarehouseReplay;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 云仓自拓自接：登记后该仓新发生的日结外部池置 0，并留下按月可查的剔除记录。
 * 开关关闭、未登记或旧快照缺字段时均按常规分账。
 */
class SelfWarehouseGuardTest {

    private static final Map<String, Long> PAYEES = Map.of(
            "PARTNER", 21L, "P4", 22L, "P3", 23L, "P2", 24L, "P1", 25L, "DIRECT_D", 31L, "DIRECT_M", 32L);
    private static final Map<String, BigDecimal> WEIGHTS = Map.of(
            "P4", new BigDecimal("40"), "P3", new BigDecimal("30"), "P2", new BigDecimal("20"), "P1", new BigDecimal("10"));

    private static WarehouseReplay replay(boolean selfWarehouse) {
        return new WarehouseReplay(11L, 101L, 100, BigDecimal.ONE, new BigDecimal("0.50"), 5L, "P4_P1",
                false, 0L, false, 31L, true, PAYEES, WEIGHTS, selfWarehouse);
    }

    private static MktV3DailyAccrualService service() {
        return new MktV3DailyAccrualService(null, null, mock(V3Mappers.CommissionV3LedgerMapper.class), null);
    }

    private static BigDecimal sum(List<ReplayLine> lines, String pool) {
        return lines.stream().filter(l -> pool.equals(l.pool()))
                .map(ReplayLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Map<String, BigDecimal> byRole(List<ReplayLine> lines, String pool) {
        Map<String, BigDecimal> roles = new LinkedHashMap<>();
        for (var line : lines) {
            if (pool.equals(line.pool())) roles.merge(line.role(), line.amount(), BigDecimal::add);
        }
        return roles;
    }

    @Test
    @DisplayName("自拓自接仓外部池清零：外部团队、孵化、归口津贴、直拓与上级均不产生流水，金额归平台净额")
    void selfWarehouseZeroesExternalPoolsAndKeepsTotalsConserved() {
        var normal = service().replayWarehouseDay(List.of(replay(false)), Map.of());
        var self = service().replayWarehouseDay(List.of(replay(true)), Map.of());

        BigDecimal pool1 = sum(normal, "BASE_POOL1");
        BigDecimal pool2 = sum(normal, "BONUS_POOL2");
        assertTrue(pool1.signum() > 0);
        assertEquals(new BigDecimal("50.00"), pool2);
        // 两个池的总额不因自拓自接而改变，只是去向不同
        assertEquals(pool1, sum(self, "BASE_POOL1"));
        assertEquals(pool2, sum(self, "BONUS_POOL2"));

        var normalRoles1 = byRole(normal, "BASE_POOL1");
        var selfRoles1 = byRole(self, "BASE_POOL1");
        assertTrue(normalRoles1.keySet().stream().anyMatch(r -> r.startsWith("EXT_")));
        assertTrue(normalRoles1.containsKey("INTERNAL_BUTLER"));
        assertEquals(java.util.Set.of("P0", "PLATFORM_NET"), selfRoles1.keySet());
        assertEquals(normalRoles1.get("P0"), selfRoles1.get("P0"));
        assertEquals(0, pool1.subtract(selfRoles1.get("P0")).compareTo(selfRoles1.get("PLATFORM_NET")));

        var normalRoles2 = byRole(normal, "BONUS_POOL2");
        var selfRoles2 = byRole(self, "BONUS_POOL2");
        assertTrue(normalRoles2.containsKey("EXT_DIRECT"));
        assertTrue(normalRoles2.containsKey("EXT_SUPERVISOR"));
        assertEquals(java.util.Set.of("WAREHOUSE", "P0", "PLATFORM_NET"), selfRoles2.keySet());
        assertEquals(new BigDecimal("12.50"), selfRoles2.get("WAREHOUSE"));
        assertEquals(new BigDecimal("2.50"), selfRoles2.get("P0"));
        assertEquals(new BigDecimal("35.00"), selfRoles2.get("PLATFORM_NET"));
        // 被置零归平台的池二金额 = 直拓 35% + 上级 10% + 管家 2%
        assertEquals(new BigDecimal("23.50"),
                normalRoles2.get("EXT_DIRECT").add(normalRoles2.get("EXT_SUPERVISOR"))
                        .add(normalRoles2.get("INTERNAL_BUTLER")));

        assertTrue(self.stream().noneMatch(l -> l.payeeId() != null
                && !l.payeeId().equals(0L) && !l.payeeId().equals(5L) && !l.payeeId().equals(101L)),
                "自拓自接仓除 P0 与仓本身外不得向任何外部人员付款");
    }

    @Test
    @DisplayName("开关关闭或绑定未登记时不按自拓自接分账")
    void guardRequiresBothSwitchAndBindingFlag() {
        var binding = new V3Entities.ContractSubWarehouse();
        assertFalse(MktV3DailyAccrualService.isSelfWarehouse(binding, true));
        binding.setIsSelfWarehouse(1);
        assertFalse(MktV3DailyAccrualService.isSelfWarehouse(binding, false));
        assertTrue(MktV3DailyAccrualService.isSelfWarehouse(binding, true));
        assertFalse(MktV3DailyAccrualService.isSelfWarehouse(null, true));
    }

    @Test
    @DisplayName("规则快照写入自拓自接标记；退款重放读取的旧快照缺该字段时按否处理")
    void replaySnapshotCarriesTheFlagAndOldSnapshotsDefaultToFalse() throws Exception {
        var mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(replay(true));
        assertTrue(json.contains("\"selfWarehouse\":true"));
        assertTrue(mapper.readValue(json, WarehouseReplay.class).selfWarehouse());
        assertFalse(mapper.readValue(json.replace("\"selfWarehouse\":true", "\"selfWarehouse\":false"),
                WarehouseReplay.class).selfWarehouse());
        String legacy = json.replaceAll(",\"selfWarehouse\":(true|false)", "");
        assertFalse(mapper.readValue(legacy, WarehouseReplay.class).selfWarehouse());
    }

    @Test
    @DisplayName("剔除记录按合同与仓汇总每个出库日；同一出库日痕迹不一致或无法解析的列入人工核对")
    void statementSumsEachShippingDayOnceAndQuarantinesInconsistency() throws Exception {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var mapper = new ObjectMapper();
        var rows = new java.util.ArrayList<V3Entities.CommissionV3Ledger>();
        // 合同 11 仓 101：两个出库日，每日多行流水携带相同痕迹，只计一次
        addRow(rows, mapper, 11L, 101L, LocalDate.of(2026, 11, 3), 100, "72.00", "23.50");
        addRow(rows, mapper, 11L, 101L, LocalDate.of(2026, 11, 3), 100, "72.00", "23.50");
        addRow(rows, mapper, 11L, 101L, LocalDate.of(2026, 11, 4), 60, "43.20", "14.10");
        addRow(rows, mapper, 11L, 101L, LocalDate.of(2026, 11, 4), 60, "43.20", "14.10");
        // 合同 12 仓 201：同一出库日痕迹互相矛盾
        addRow(rows, mapper, 12L, 201L, LocalDate.of(2026, 11, 3), 80, "10.00", "5.00");
        addRow(rows, mapper, 12L, 201L, LocalDate.of(2026, 11, 3), 80, "10.00", "6.00");
        // 未登记自拓自接的常规流水不计入
        addPlainRow(rows, mapper, 13L, 301L, LocalDate.of(2026, 11, 3));
        when(ledger.selectList(any())).thenReturn(rows);

        var service = new SelfWarehouseService(mock(V3Mappers.ContractSubWarehouseMapper.class), ledger,
                mock(MktAuditService.class), mapper);
        var statement = service.statement("2026-11");

        assertEquals(1, statement.lines().size());
        var line = statement.lines().get(0);
        assertEquals(11L, line.contractId());
        assertEquals(101L, line.warehouseId());
        assertEquals(2, line.shipDays());
        assertEquals(160, line.rawTickets());
        assertEquals(0, new BigDecimal("115.20").compareTo(line.zeroedPool1()));
        assertEquals(0, new BigDecimal("37.60").compareTo(line.zeroedPool2()));
        assertEquals(160, statement.rawTickets());
        assertEquals(0, new BigDecimal("115.20").compareTo(statement.zeroedPool1()));
        assertEquals(0, new BigDecimal("37.60").compareTo(statement.zeroedPool2()));
        assertEquals(1, statement.pendingManualReview());
        assertThrows(java.time.format.DateTimeParseException.class, () -> service.statement("2026-13"));
    }

    private static void addRow(List<V3Entities.CommissionV3Ledger> rows, ObjectMapper mapper, Long contractId,
                               Long warehouseId, LocalDate day, int raw, String pool1, String pool2) throws Exception {
        var row = plainRow(contractId, warehouseId, day);
        var trace = mapper.createObjectNode();
        trace.put("rawTickets", raw);
        trace.put("selfWarehouseZeroedPool1", new BigDecimal(pool1));
        trace.put("selfWarehouseZeroedPool2", new BigDecimal(pool2));
        trace.putObject("refundReplay").put("selfWarehouse", true);
        row.setCalcTraceJson(mapper.writeValueAsString(trace));
        rows.add(row);
    }

    private static void addPlainRow(List<V3Entities.CommissionV3Ledger> rows, ObjectMapper mapper, Long contractId,
                                    Long warehouseId, LocalDate day) throws Exception {
        var row = plainRow(contractId, warehouseId, day);
        var trace = mapper.createObjectNode();
        trace.put("rawTickets", 999);
        trace.putObject("refundReplay").put("selfWarehouse", false);
        row.setCalcTraceJson(mapper.writeValueAsString(trace));
        rows.add(row);
    }

    private static V3Entities.CommissionV3Ledger plainRow(Long contractId, Long warehouseId, LocalDate day) {
        var row = new V3Entities.CommissionV3Ledger();
        row.setContractId(contractId);
        row.setWarehouseId(warehouseId);
        row.setBizDate(day);
        row.setSettleMonth("2026-11");
        row.setPoolType("BASE_POOL1");
        return row;
    }

    @Test
    @DisplayName("登记与撤销须填写依据，写入登记人与时间，并保留审计前后状态")
    void markingRequiresReasonRecordsOperatorAndAuditsBeforeAndAfter() {
        var mapper = mock(V3Mappers.ContractSubWarehouseMapper.class);
        var audit = mock(MktAuditService.class);
        var service = new SelfWarehouseService(mapper, mock(V3Mappers.CommissionV3LedgerMapper.class),
                audit, new ObjectMapper());
        var binding = new V3Entities.ContractSubWarehouse();
        binding.setId(900L);
        binding.setContractId(11L);
        binding.setWarehouseId(101L);
        binding.setIsSelfWarehouse(0);
        when(mapper.selectOne(any())).thenReturn(binding);

        assertThrows(BizException.class, () -> service.mark(11L, 101L, true, "  ", "ops"));
        assertThrows(BizException.class, () -> service.mark(null, 101L, true, "依据", "ops"));
        var saved = service.mark(11L, 101L, true, " 开发商自有仓，凭加盟协议编号 WH-01 ", "ops");
        assertTrue(saved.selfWarehouse());
        assertEquals("开发商自有仓，凭加盟协议编号 WH-01", saved.reason());
        assertEquals("ops", saved.operator());
        assertNotNull(saved.at());
        assertEquals(1, binding.getIsSelfWarehouse());
        verify(mapper).updateById(binding);
        var captor = ArgumentCaptor.forClass(Object.class);
        verify(audit).log(eq(SelfWarehouseService.ACTION_FLAG), eq("contract_sub_warehouse"), eq(900L),
                eq("开发商自有仓，凭加盟协议编号 WH-01"), captor.capture(), captor.capture());
        var auditArgs = captor.getAllValues();
        assertFalse(((SelfWarehouseService.SelfWarehouseBinding) auditArgs.get(0)).selfWarehouse());
        assertTrue(((SelfWarehouseService.SelfWarehouseBinding) auditArgs.get(1)).selfWarehouse());

        assertThrows(BizException.class, () -> service.mark(11L, 101L, true, "重复登记", "ops"));
        var cleared = service.mark(11L, 101L, false, "复核后撤销", "ops2");
        assertFalse(cleared.selfWarehouse());
        assertEquals(0, binding.getIsSelfWarehouse());
        verify(audit).log(eq(SelfWarehouseService.ACTION_UNFLAG), eq("contract_sub_warehouse"), eq(900L),
                eq("复核后撤销"), any(), any());
    }

    @Test
    @DisplayName("合同未绑定该分仓时拒绝登记")
    void markingAnUnboundWarehouseIsRejected() {
        var mapper = mock(V3Mappers.ContractSubWarehouseMapper.class);
        var service = new SelfWarehouseService(mapper, mock(V3Mappers.CommissionV3LedgerMapper.class),
                mock(MktAuditService.class), new ObjectMapper());
        assertThrows(BizException.class, () -> service.mark(11L, 999L, true, "依据", "ops"));
        verify(mapper, never()).updateById(any(V3Entities.ContractSubWarehouse.class));
    }

    @Test
    @DisplayName("多仓同日重放时仅自拓自接仓清零，其他仓照常分账")
    void onlyTheFlaggedWarehouseIsZeroedInAMultiWarehouseDay() {
        var other = new WarehouseReplay(11L, 102L, 100, BigDecimal.ONE, new BigDecimal("0.50"), 5L, "P4_P1",
                false, 0L, false, 31L, true, PAYEES, WEIGHTS, false);
        var lines = service().replayWarehouseDay(List.of(replay(true), other), Map.of());

        var selfRoles = lines.stream().filter(l -> l.warehouseId().equals(101L)).map(ReplayLine::role)
                .collect(Collectors.toSet());
        var otherRoles = lines.stream().filter(l -> l.warehouseId().equals(102L)).map(ReplayLine::role)
                .collect(Collectors.toSet());
        assertTrue(selfRoles.stream().noneMatch(r -> r.startsWith("EXT_")));
        assertTrue(otherRoles.stream().anyMatch(r -> r.startsWith("EXT_")));
    }

    @Test
    @DisplayName("散客 P1 形态命中自拓自接时同样将外部 P1 份额清零归平台净留并保持双池守恒")
    void scatterP1SelfWarehouseZeroesExternalP1Share() {
        var normal = new WarehouseReplay(11L, 101L, 100, BigDecimal.ONE, new BigDecimal("1.00"), 5L, "SCATTER_P1",
                false, 0L, false, 31L, false, PAYEES, Map.of("topology", BigDecimal.ONE), false);
        var self = new WarehouseReplay(11L, 101L, 100, BigDecimal.ONE, new BigDecimal("1.00"), 5L, "SCATTER_P1",
                false, 0L, false, 31L, false, PAYEES, Map.of("topology", BigDecimal.ONE), true);

        var normalLines = service().replayWarehouseDay(List.of(normal), Map.of());
        var selfLines = service().replayWarehouseDay(List.of(self), Map.of());

        assertEquals(sum(normalLines, "BASE_POOL1"), sum(selfLines, "BASE_POOL1"));
        assertEquals(sum(normalLines, "BONUS_POOL2"), sum(selfLines, "BONUS_POOL2"));
        assertTrue(byRole(normalLines, "BASE_POOL1").containsKey("SCATTER_P1"));
        assertFalse(byRole(selfLines, "BASE_POOL1").containsKey("SCATTER_P1"));
        assertFalse(byRole(selfLines, "BONUS_POOL2").containsKey("SCATTER_P1"));
    }
}
