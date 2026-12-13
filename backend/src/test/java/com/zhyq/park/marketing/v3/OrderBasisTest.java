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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 出库量口径：两池统一按唯一出库单核算。ERP 逐单出库的一条出库单号计 1 单，拆成几个包裹、装了几件商品都不改变出库量；
 * 商品件数不参与任何出库量，禁止拿件数兜底。
 */
class OrderBasisTest {

    private static final Map<String, Long> PAYEES = Map.of(
            "PARTNER", 21L, "P4", 22L, "P3", 23L, "P2", 24L, "P1", 25L, "DIRECT_D", 31L, "DIRECT_M", 32L);
    private static final Map<String, BigDecimal> WEIGHTS = Map.of(
            "P4", new BigDecimal("40"), "P3", new BigDecimal("30"), "P2", new BigDecimal("20"), "P1", new BigDecimal("10"));

    private static WarehouseReplay replay(int orders) {
        return new WarehouseReplay(11L, 101L, orders, BigDecimal.ONE, new BigDecimal("0.50"), 5L, "P4_P1",
                false, 0L, false, 31L, true, PAYEES, WEIGHTS, false);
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
    @DisplayName("一单两包五件记 1 单：包裹数与件数不参与，云山汇总单与包裹数缺失的行保持原取数")
    void oneOrderTwoPackagesFiveItemsCountsOneOrder() {
        // 一单两包五件
        var oneOrderTwoPackages = order("ERP-1", null, 2);
        assertEquals(1, OrderBasis.count(oneOrderTwoPackages, true));
        // 一单一包与一单三包的出库量相同
        assertEquals(OrderBasis.count(order("ERP-2", 1, 1), true), OrderBasis.count(order("ERP-3", 1, 3), true));

        // 云山汇总单一条代表多票，没有逐单数据，仍取计佣单量
        var yunshan = order("YS-202611-001", 30, null);
        assertEquals(30, OrderBasis.count(yunshan, true));

        // 包裹数缺失的旧数据无法确认是否逐单推送，保持原取数，不拿件数兜底
        assertEquals(1, OrderBasis.count(order("ERP-4", null, null), true));
        assertEquals(4, OrderBasis.count(order("ERP-5", 4, 0), true));
        assertEquals(0, OrderBasis.count(null, true));
    }

    @Test
    @DisplayName("开关关闭时取计佣单量，与历史行为一致")
    void switchOffKeepsCommissionOrderCount() {
        assertEquals(1, OrderBasis.count(order("ERP-1", null, 2), false));
        assertEquals(3, OrderBasis.count(order("ERP-2", 3, 9), false));
        assertEquals(1, OrderBasis.count(order("ERP-3", null, 9), false));
        assertEquals(0, OrderBasis.count(null, false));
    }

    @Test
    @DisplayName("SQL 口径与 Java 口径等价")
    void sqlExpressionsMatchTheJavaRule() {
        var db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:orderBasis" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        try {
            db.execute("CREATE TABLE crm_referral_order(source_no VARCHAR, commission_order_count INT, packages INT)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-1',NULL,2)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-2',1,3)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-3',NULL,NULL)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-4',4,0)");
            db.update("INSERT INTO crm_referral_order VALUES('YS-1',30,NULL)");
            db.update("INSERT INTO crm_referral_order VALUES(NULL,NULL,2)");
            db.update("INSERT INTO crm_referral_order VALUES('ERP-5',3,2)");

            long uniqueOrders = 0;
            long legacyOrders = 0;
            for (var row : db.queryForList("SELECT source_no, commission_order_count c, packages p FROM crm_referral_order")) {
                var order = order((String) row.get("source_no"), row.get("c") == null ? null : ((Number) row.get("c")).intValue(),
                        row.get("p") == null ? null : ((Number) row.get("p")).intValue());
                uniqueOrders += OrderBasis.count(order, true);
                legacyOrders += OrderBasis.count(order, false);
            }
            var sums = db.queryForMap("SELECT SUM(%s) AS o1, SUM(%s) AS o0 FROM crm_referral_order"
                    .formatted(OrderBasis.countSql("", true), OrderBasis.countSql("", false)));
            // 7 行数据：唯一出库单 1+1+1+4+30+1+1=39；计佣单量 1+1+1+4+30+1+3=41（最后一行计佣单量 3 大于实际出库单数）
            assertEquals(39, uniqueOrders);
            assertEquals(41, legacyOrders);
            assertEquals(uniqueOrders, ((Number) sums.get("O1")).longValue());
            assertEquals(legacyOrders, ((Number) sums.get("O0")).longValue());

            var aliased = db.queryForObject("SELECT " + OrderBasis.countSql("o.", true) + " FROM crm_referral_order o"
                    + " WHERE o.source_no='ERP-5'", Long.class);
            assertEquals(1L, aliased);
        } finally {
            db.execute("SHUTDOWN");
        }
    }

    @Test
    @DisplayName("池一与池二同以出库单数为基数：退款重放按扣减后的出库单数重算两池")
    void bothPoolsFollowTheRefundedOrderCount() {
        var svc = service();
        var full = svc.replayWarehouseDay(List.of(replay(100)), Map.of());
        var after = svc.replayWarehouseDay(List.of(replay(100)), Map.of(101L, 1));

        assertEquals(new BigDecimal("50.00"), sum(full, "BONUS_POOL2"));
        assertEquals(new BigDecimal("49.50"), sum(after, "BONUS_POOL2"));
        assertTrue(sum(after, "BASE_POOL1").compareTo(sum(full, "BASE_POOL1")) < 0);

        // 扣减后为负、退款仓没有原日结快照，都说明取数有误，不估算
        assertThrows(BizException.class, () -> svc.replayWarehouseDay(List.of(replay(100)), Map.of(101L, 101)));
        assertThrows(BizException.class, () -> svc.replayWarehouseDay(List.of(replay(100)), Map.of(999L, 1)));
    }

    @Test
    @DisplayName("分口径之前的旧快照缺少自拓自接字段时仍可重放")
    void oldSnapshotsWithoutSelfWarehouseFlagStillReplay() {
        var old = new WarehouseReplay(11L, 101L, 100, BigDecimal.ONE, new BigDecimal("0.50"), 5L, "P4_P1",
                false, 0L, false, 31L, true, PAYEES, WEIGHTS);
        assertEquals(new BigDecimal("50.00"), sum(service().replayWarehouseDay(List.of(old), Map.of()), "BONUS_POOL2"));
    }

    @Test
    @DisplayName("实收解冻沿用计提当次记录的口径：按唯一出库单计提的按出库单核对，按计佣单量计提的按计佣单量核对")
    void receiptReleaseFollowsTheBasisRecordedAtAccrual() {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var svc = new MktV3DailyAccrualService(null, null, ledger, null);
        var db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:orderRelease" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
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
        // 同一天两张出库单：第一张计佣单量误记为 3（两包），第二张计佣单量为空（两包）
        // 唯一出库单口径合计 2 单，计佣单量口径合计 4 单
        db.update("INSERT INTO crm_referral_order VALUES(1,7,11,55,2,2,0,?,'ERP-1','TRACK-1',101,3,2)", day.atStartOfDay());
        db.update("INSERT INTO crm_referral_order VALUES(2,7,11,55,2,2,0,?,'ERP-2','TRACK-2',101,NULL,2)", day.atStartOfDay());
        db.update("INSERT INTO crm_service_fee_bill VALUES(1,7,0,11,101,4,100,CURRENT_TIMESTAMP,'R1','P1',?,?)",
                month.atDay(1), month.atEndOfMonth());
        db.update("INSERT INTO crm_service_fee_bill_line VALUES(1,7,0,1,2)");
        db.update("INSERT INTO crm_service_fee_bill_line VALUES(1,7,0,2,2)");

        var uniqueOrderRow = new V3Entities.CommissionV3Ledger();
        uniqueOrderRow.setId(900L); uniqueOrderRow.setWarehouseId(101L); uniqueOrderRow.setBizDate(day);
        uniqueOrderRow.setCalcTraceJson("{\"rawTickets\":2,\"orderBasis\":\"UNIQUE_OUTBOUND_ORDER\"}");
        var legacyRow = new V3Entities.CommissionV3Ledger();
        legacyRow.setId(901L); legacyRow.setWarehouseId(101L); legacyRow.setBizDate(day);
        legacyRow.setCalcTraceJson("{\"rawTickets\":4}");
        var contract = new MktServiceContract();
        contract.setId(11L); contract.setTenantId(7L); contract.setCustomerId(55L);
        try {
            var twin = new V3Entities.CommissionV3Ledger();
            twin.setId(904L); twin.setWarehouseId(101L); twin.setBizDate(day);
            twin.setCalcTraceJson(uniqueOrderRow.getCalcTraceJson());
            when(ledger.selectList(any())).thenReturn(List.of(uniqueOrderRow, twin));
            assertEquals(List.of(uniqueOrderRow, twin), svc.verifiedReceiptRows(contract, month));

            // 分口径之前的流水没有口径标记，按计佣单量核对
            when(ledger.selectList(any())).thenReturn(List.of(legacyRow));
            assertEquals(List.of(legacyRow), svc.verifiedReceiptRows(contract, month));

            // 同仓同日按两种口径计提的流水对不上，不解冻
            when(ledger.selectList(any())).thenReturn(List.of(uniqueOrderRow, legacyRow));
            assertTrue(svc.verifiedReceiptRows(contract, month).isEmpty());

            // 按计佣单量 4 计提、却标记为唯一出库单口径时对不上，不解冻
            var over = new V3Entities.CommissionV3Ledger();
            over.setId(903L); over.setWarehouseId(101L); over.setBizDate(day);
            over.setCalcTraceJson("{\"rawTickets\":4,\"orderBasis\":\"UNIQUE_OUTBOUND_ORDER\"}");
            when(ledger.selectList(any())).thenReturn(List.of(over));
            assertTrue(svc.verifiedReceiptRows(contract, month).isEmpty());

            // 其中一单未收款时实收单数少于计提单数，不解冻
            db.update("DELETE FROM crm_service_fee_bill_line WHERE referral_order_id=2");
            when(ledger.selectList(any())).thenReturn(List.of(uniqueOrderRow));
            assertTrue(svc.verifiedReceiptRows(contract, month).isEmpty());
        } finally {
            db.execute("SHUTDOWN");
        }
    }

    @Test
    @DisplayName("按月剔除记录按计提时的出库单数统计")
    void selfWarehouseStatementCountsOrdersAtAccrual() throws Exception {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var mapper = new ObjectMapper();
        var row = new V3Entities.CommissionV3Ledger();
        row.setContractId(11L); row.setWarehouseId(101L);
        row.setBizDate(LocalDate.of(2026, 11, 10)); row.setSettleMonth("2026-11"); row.setPoolType("BASE_POOL1");
        var trace = mapper.createObjectNode();
        trace.put("rawTickets", 100);
        trace.put("selfWarehouseZeroedPool1", new BigDecimal("15.00"));
        trace.put("selfWarehouseZeroedPool2", new BigDecimal("0"));
        trace.putObject("refundReplay").put("selfWarehouse", true);
        row.setCalcTraceJson(mapper.writeValueAsString(trace));
        when(ledger.selectList(any())).thenReturn(List.of(row));

        var statement = new SelfWarehouseService(mock(V3Mappers.ContractSubWarehouseMapper.class), ledger,
                mock(com.zhyq.park.marketing.service.MktAuditService.class), mapper).statement("2026-11");
        assertEquals(100, statement.rawTickets());
    }
}
