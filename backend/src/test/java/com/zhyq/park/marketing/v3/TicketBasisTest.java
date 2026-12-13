package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.entity.MktServiceContract;
import com.zhyq.park.marketing.v3.MktV3DailyAccrualService.ReplayLine;
import com.zhyq.park.marketing.v3.MktV3DailyAccrualService.WarehouseReplay;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 审计口径②：一单两包五件分别记 1 个出库单、2 票、5 件。
 * 池一按唯一有效出库单折算，池二按票数核算；件数不参与任何出库量，禁止拿件数兜底。
 */
class TicketBasisTest {

    private static final Map<String, Long> PAYEES = Map.of(
            "PARTNER", 21L, "P4", 22L, "P3", 23L, "P2", 24L, "P1", 25L, "DIRECT_D", 31L, "DIRECT_M", 32L);
    private static final Map<String, BigDecimal> WEIGHTS = Map.of(
            "P4", new BigDecimal("40"), "P3", new BigDecimal("30"), "P2", new BigDecimal("20"), "P1", new BigDecimal("10"));

    private static WarehouseReplay replay(int orders, Integer tickets) {
        return new WarehouseReplay(11L, 101L, orders, BigDecimal.ONE, new BigDecimal("0.50"), 5L, "P4_P1",
                false, 0L, false, 31L, true, PAYEES, WEIGHTS, false, tickets);
    }

    private static MktV3DailyAccrualService service() {
        return new MktV3DailyAccrualService(null, null, mock(V3Mappers.CommissionV3LedgerMapper.class), null);
    }

    private static BigDecimal sum(List<ReplayLine> lines, String pool) {
        return lines.stream().filter(l -> pool.equals(l.pool()))
                .map(ReplayLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static MktReferralOrder order(String sourceNo, Integer commissionOrderCount, Integer packages) {
        var order = new MktReferralOrder();
        order.setSourceNo(sourceNo);
        order.setCommissionOrderCount(commissionOrderCount);
        order.setPackages(packages);
        order.setQty(5);
        return order;
    }

    @Test
    @DisplayName("一单两包五件记 1 单 2 票：ERP 逐单按包裹数计票，云山汇总单按计佣单量，件数不参与")
    void oneOrderTwoPackagesFiveItemsCountsOneOrderTwoTickets() {
        var erp = order("ERP-1", null, 2);
        assertEquals(1, TicketBasis.orders(erp, true));
        assertEquals(2, TicketBasis.tickets(erp, true));

        // 扩仓出库单的计佣单量恒为 1，仍以包裹数为准
        var expansion = order("ERP-2", 1, 3);
        assertEquals(1, TicketBasis.orders(expansion, true));
        assertEquals(3, TicketBasis.tickets(expansion, true));

        var yunshan = order("YS-202611-001", 30, null);
        assertEquals(30, TicketBasis.orders(yunshan, true));
        assertEquals(30, TicketBasis.tickets(yunshan, true));

        // 包裹数缺失的旧数据没有拆分依据，保持原取数，不拿件数兜底
        var noPackages = order("ERP-3", null, null);
        assertEquals(1, TicketBasis.orders(noPackages, true));
        assertEquals(1, TicketBasis.tickets(noPackages, true));
        var legacyCount = order("ERP-4", 4, 0);
        assertEquals(4, TicketBasis.orders(legacyCount, true));
        assertEquals(4, TicketBasis.tickets(legacyCount, true));
    }

    @Test
    @DisplayName("开关关闭时单数与票数都取计佣单量，与历史行为一致")
    void legacyBasisKeepsOrdersAndTicketsOnCommissionOrderCount() {
        assertEquals(1, TicketBasis.orders(order("ERP-1", null, 2), false));
        assertEquals(1, TicketBasis.tickets(order("ERP-1", null, 2), false));
        assertEquals(3, TicketBasis.tickets(order("ERP-2", 3, 9), false));
        assertEquals(1, TicketBasis.tickets(order("ERP-3", null, 9), false));
        assertEquals(0, TicketBasis.tickets((MktReferralOrder) null, true));
    }

    @Test
    @DisplayName("SQL 口径与 Java 口径等价")
    void sqlExpressionsMatchTheJavaRule() {
        var db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:ticketBasis" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        try {
            db.execute("CREATE TABLE crm_referral_order(source_no VARCHAR, commission_order_count INT, packages INT)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-1',NULL,2)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-2',1,3)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-3',NULL,NULL)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-4',4,0)");
            db.update("INSERT INTO crm_referral_order VALUES('YS-1',30,NULL)");
            db.update("INSERT INTO crm_referral_order VALUES(NULL,NULL,2)");

            long orders = 0;
            long tickets = 0;
            long legacyOrders = 0;
            long legacyTickets = 0;
            for (var row : db.queryForList("SELECT source_no, commission_order_count c, packages p FROM crm_referral_order")) {
                var order = order((String) row.get("source_no"), row.get("c") == null ? null : ((Number) row.get("c")).intValue(),
                        row.get("p") == null ? null : ((Number) row.get("p")).intValue());
                orders += TicketBasis.orders(order, true);
                tickets += TicketBasis.tickets(order, true);
                legacyOrders += TicketBasis.orders(order, false);
                legacyTickets += TicketBasis.tickets(order, false);
            }
            String sql = "SELECT SUM(%s) AS o1, SUM(%s) AS t1, SUM(%s) AS o0, SUM(%s) AS t0 FROM crm_referral_order"
                    .formatted(TicketBasis.ordersSql("", true), TicketBasis.ticketsSql("", true),
                            TicketBasis.ordersSql("", false), TicketBasis.ticketsSql("", false));
            var sums = db.queryForMap(sql);
            // 6 行数据：单数 1+1+1+4+30+1=38，票数 2+3+1+4+30+2=42（单号为空的行不是云山汇总单，按包裹数计票）
            assertEquals(38, orders);
            assertEquals(42, tickets);
            assertEquals(orders, ((Number) sums.get("O1")).longValue());
            assertEquals(tickets, ((Number) sums.get("T1")).longValue());
            assertEquals(legacyOrders, ((Number) sums.get("O0")).longValue());
            assertEquals(legacyTickets, ((Number) sums.get("T0")).longValue());
            // 计佣单量口径下单数与票数相同：1+1+1+4+30+1=38
            assertEquals(38, ((Number) sums.get("O0")).longValue());
            assertEquals(38, legacyTickets);
        } finally {
            db.execute("SHUTDOWN");
        }
    }

    @Test
    @DisplayName("池一按单折算、池二按票核算：100 单 180 票时池二多于按单核算，池一不变")
    void poolTwoFollowsTicketsWhilePoolOneFollowsOrders() {
        var legacy = service().replayWarehouseDay(List.of(replay(100, null)), Map.of());
        var split = service().replayWarehouseDay(List.of(replay(100, 180)), Map.of());

        assertEquals(new BigDecimal("50.00"), sum(legacy, "BONUS_POOL2"));
        assertEquals(new BigDecimal("90.00"), sum(split, "BONUS_POOL2"));
        assertEquals(sum(legacy, "BASE_POOL1"), sum(split, "BASE_POOL1"));
    }

    @Test
    @DisplayName("退款同时扣减单数与票数：退 1 单 2 票后池二按 178 票、池一按 99 单重放")
    void refundRemovesBothOrdersAndTickets() {
        var svc = service();
        var full = svc.replayWarehouseDay(List.of(replay(100, 180)), Map.of());
        var after = svc.replayWarehouseDay(List.of(replay(100, 180)), Map.of(101L, 1), Map.of(101L, 2));

        assertEquals(new BigDecimal("90.00"), sum(full, "BONUS_POOL2"));
        assertEquals(new BigDecimal("89.00"), sum(after, "BONUS_POOL2"));
        var by99 = svc.replayWarehouseDay(List.of(replay(100, 180)), Map.of(101L, 1));
        assertEquals(sum(by99, "BASE_POOL1"), sum(after, "BASE_POOL1"));
        assertTrue(sum(after, "BASE_POOL1").compareTo(sum(full, "BASE_POOL1")) < 0);

        // 扣减后单数或票数为负、退款仓没有原日结快照，都说明取数有误，不估算
        assertThrows(BizException.class, () -> svc.replayWarehouseDay(
                List.of(replay(100, 180)), Map.of(101L, 101), Map.of(101L, 101)));
        assertThrows(BizException.class, () -> svc.replayWarehouseDay(
                List.of(replay(100, 180)), Map.of(101L, 0), Map.of(999L, 1)));
    }

    @Test
    @DisplayName("规则快照携带票数与计提口径；分口径之前的旧快照缺票数字段时票数与单数相同")
    void snapshotCarriesTicketsAndOldSnapshotsFallBackToOrders() throws Exception {
        var mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(replay(100, 180));
        assertTrue(json.contains("\"tickets\":180"));
        assertEquals(180, mapper.readValue(json, WarehouseReplay.class).effectiveTickets());

        String legacy = json.replaceAll(",\"tickets\":\\d+", "");
        var restored = mapper.readValue(legacy, WarehouseReplay.class);
        assertEquals(100, restored.effectiveTickets());
        assertEquals(new BigDecimal("50.00"), sum(service().replayWarehouseDay(List.of(restored), Map.of()), "BONUS_POOL2"));

        // 旧版测试与调用方使用的 15 参构造同样按单数计票
        var fifteen = new WarehouseReplay(11L, 101L, 100, BigDecimal.ONE, new BigDecimal("0.50"), 5L, "P4_P1",
                false, 0L, false, 31L, true, PAYEES, WEIGHTS, false);
        assertEquals(100, fifteen.effectiveTickets());
    }

    @Test
    @DisplayName("实收解冻沿用计提当次记录的口径：包裹口径按包裹数核对，计佣单量口径按计佣单量核对")
    void receiptReleaseFollowsTheBasisRecordedAtAccrual() {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var svc = new MktV3DailyAccrualService(null, null, ledger, null);
        var db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:ticketRelease" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        ReflectionTestUtils.setField(svc, "jdbc", db);
        ReflectionTestUtils.setField(svc, "objectMapper", new ObjectMapper());
        var day = LocalDate.of(2026, 11, 10);
        var month = YearMonth.from(day);
        db.execute("""
                CREATE TABLE crm_referral_order(id BIGINT, tenant_id BIGINT, source_id BIGINT, customer_id BIGINT,
                  source_type INT, status INT, deleted INT, event_time TIMESTAMP, source_no VARCHAR,
                  logistics_no VARCHAR, warehouse_id BIGINT, commission_order_count INT, packages INT)
                """);
        db.execute("""
                CREATE TABLE crm_service_fee_bill(id BIGINT, tenant_id BIGINT, deleted INT, contract_id BIGINT,
                  warehouse_id BIGINT, status INT, amount DECIMAL, received_at TIMESTAMP, receipt_no VARCHAR,
                  receipt_proof VARCHAR, period_start DATE, period_end DATE)
                """);
        db.execute("""
                CREATE TABLE crm_service_fee_bill_line(bill_id BIGINT, tenant_id BIGINT, deleted INT,
                  referral_order_id BIGINT, source_type INT)
                """);
        // 同一天两张出库单各 2 包：计佣单量口径 2 票，包裹口径 4 票
        db.update("INSERT INTO crm_referral_order VALUES(1,7,11,55,2,2,0,?,'ERP-1','TRACK-1',101,NULL,2)", day.atStartOfDay());
        db.update("INSERT INTO crm_referral_order VALUES(2,7,11,55,2,2,0,?,'ERP-2','TRACK-2',101,NULL,2)", day.atStartOfDay());
        db.update("INSERT INTO crm_service_fee_bill VALUES(1,7,0,11,101,4,100,CURRENT_TIMESTAMP,'R1','P1',?,?)",
                month.atDay(1), month.atEndOfMonth());
        db.update("INSERT INTO crm_service_fee_bill_line VALUES(1,7,0,1,2)");
        db.update("INSERT INTO crm_service_fee_bill_line VALUES(1,7,0,2,2)");

        var packageRow = new V3Entities.CommissionV3Ledger();
        packageRow.setId(900L); packageRow.setWarehouseId(101L); packageRow.setBizDate(day);
        packageRow.setCalcTraceJson("{\"rawTickets\":2,\"shippedTickets\":4,\"ticketBasis\":\"PACKAGE\"}");
        var legacyRow = new V3Entities.CommissionV3Ledger();
        legacyRow.setId(901L); legacyRow.setWarehouseId(101L); legacyRow.setBizDate(day);
        legacyRow.setCalcTraceJson("{\"rawTickets\":2}");
        // 票数与同仓同日其他流水不一致
        var mismatch = new V3Entities.CommissionV3Ledger();
        mismatch.setId(902L); mismatch.setWarehouseId(101L); mismatch.setBizDate(day);
        mismatch.setCalcTraceJson("{\"rawTickets\":2,\"shippedTickets\":3,\"ticketBasis\":\"PACKAGE\"}");

        var twin = new V3Entities.CommissionV3Ledger();
        twin.setId(904L); twin.setWarehouseId(101L); twin.setBizDate(day);
        twin.setCalcTraceJson(packageRow.getCalcTraceJson());
        var contract = new MktServiceContract();
        contract.setId(11L); contract.setTenantId(7L); contract.setCustomerId(55L);
        try {
            when(ledger.selectList(any())).thenReturn(List.of(packageRow, twin));
            assertEquals(List.of(packageRow, twin), svc.verifiedReceiptRows(contract, month));

            // 同仓同日按两种口径计提的流水对不上，不解冻
            when(ledger.selectList(any())).thenReturn(List.of(packageRow, legacyRow));
            assertTrue(svc.verifiedReceiptRows(contract, month).isEmpty());
            // 分口径之前的流水仍按计佣单量核对：两张单各 1 票
            when(ledger.selectList(any())).thenReturn(List.of(legacyRow));
            assertEquals(List.of(legacyRow), svc.verifiedReceiptRows(contract, month));

            when(ledger.selectList(any())).thenReturn(List.of(packageRow, mismatch));
            assertTrue(svc.verifiedReceiptRows(contract, month).isEmpty());

            // 计提 5 票而订单只有 4 票时对不上，不解冻
            var over = new V3Entities.CommissionV3Ledger();
            over.setId(903L); over.setWarehouseId(101L); over.setBizDate(day);
            over.setCalcTraceJson("{\"rawTickets\":2,\"shippedTickets\":5,\"ticketBasis\":\"PACKAGE\"}");
            when(ledger.selectList(any())).thenReturn(List.of(over));
            assertTrue(svc.verifiedReceiptRows(contract, month).isEmpty());

            // 其中一单未收款时实收票数少于计提票数，不解冻
            db.update("DELETE FROM crm_service_fee_bill_line WHERE referral_order_id=2");
            when(ledger.selectList(any())).thenReturn(List.of(packageRow));
            assertTrue(svc.verifiedReceiptRows(contract, month).isEmpty());
        } finally {
            db.execute("SHUTDOWN");
        }
    }

    @Test
    @DisplayName("按月剔除记录按真实出库票数统计，旧流水沿用计佣单量")
    void selfWarehouseStatementCountsRealTickets() throws Exception {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var mapper = new ObjectMapper();
        var row = new V3Entities.CommissionV3Ledger();
        row.setContractId(11L); row.setWarehouseId(101L);
        row.setBizDate(LocalDate.of(2026, 11, 10)); row.setSettleMonth("2026-11"); row.setPoolType("BASE_POOL1");
        var trace = mapper.createObjectNode();
        trace.put("rawTickets", 100);
        trace.put("shippedTickets", 180);
        trace.put("selfWarehouseZeroedPool1", new BigDecimal("15.00"));
        trace.put("selfWarehouseZeroedPool2", new BigDecimal("0"));
        trace.putObject("refundReplay").put("selfWarehouse", true);
        row.setCalcTraceJson(mapper.writeValueAsString(trace));
        when(ledger.selectList(any())).thenReturn(List.of(row));

        var statement = new SelfWarehouseService(mock(V3Mappers.ContractSubWarehouseMapper.class), ledger,
                mock(com.zhyq.park.marketing.service.MktAuditService.class), mapper).statement("2026-11");
        assertEquals(180, statement.rawTickets());

        trace.remove("shippedTickets");
        row.setCalcTraceJson(mapper.writeValueAsString(trace));
        assertEquals(100, new SelfWarehouseService(mock(V3Mappers.ContractSubWarehouseMapper.class), ledger,
                mock(com.zhyq.park.marketing.service.MktAuditService.class), mapper).statement("2026-11").rawTickets());
    }

    @Test
    @DisplayName("人工审核分摊的退款重放沿用同一份数字作为单数与票数")
    void manualAllocationReplayTreatsOrdersAndTicketsAlike() {
        var lines = service().replayWarehouseDay(List.of(replay(100, 180)), Map.of(101L, 10));
        assertEquals(new BigDecimal("85.00"), sum(lines, "BONUS_POOL2"));
    }
}
