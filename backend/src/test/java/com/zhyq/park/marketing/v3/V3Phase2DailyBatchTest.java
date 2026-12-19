package com.zhyq.park.marketing.v3;

import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktServiceContract;
import com.zhyq.park.marketing.entity.MktYunshanDailyVolume;
import com.zhyq.park.marketing.mapper.MktReferralOrderMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktServiceContractMapper;
import com.zhyq.park.marketing.mapper.MktYunshanDailyVolumeMapper;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class V3Phase2DailyBatchTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 10);

    @Test
    void refundReplaysBothWarehousesAndOnlyPostsTheLatestIncrementalDifference() throws Exception {
        var service = new MktV3DailyAccrualService(null, null, null, null);
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        ReflectionTestUtils.setField(service, "objectMapper", json);
        var snapshots = List.of(replayWarehouse(11L, 101L, 4000, 91L), replayWarehouse(12L, 102L, 2000, 92L));
        List<V3Entities.CommissionV3Ledger> originals = new ArrayList<>();
        for (var line : service.replayWarehouseDay(snapshots, java.util.Map.of())) {
            var row = payrollRow(7, line.payeeId(), line.amount().toString());
            row.setId((long) originals.size() + 1);
            row.setContractId(line.contractId());
            row.setWarehouseId(line.warehouseId());
            row.setPayeeRole(line.role());
            row.setPoolType(line.pool());
            var snapshot = snapshots.stream().filter(s -> s.warehouseId().equals(line.warehouseId())).findFirst().orElseThrow();
            row.setCalcTraceJson(json.writeValueAsString(java.util.Map.of("refundReplay", snapshot)));
            originals.add(row);
        }
        var first = service.computeRefundDifferences(originals, java.util.Map.of(), java.util.Map.of(101L, 500));
        assertEquals(new BigDecimal("-550.00"), first.stream().map(MktV3DailyAccrualService.RefundDifference::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        assertEquals(new BigDecimal("7.58"), first.stream().filter(change -> change.warehouseId().equals(102L))
                .map(MktV3DailyAccrualService.RefundDifference::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertEquals(new BigDecimal("-19.00"), first.stream().filter(change -> change.payeeId().equals(91L)
                && "BASE_POOL1".equals(change.originalPool())).findFirst().orElseThrow().amount());
        var second = service.computeRefundDifferences(originals, java.util.Map.of(101L, 500),
                java.util.Map.of(101L, 600));
        assertEquals(new BigDecimal("-110.00"), second.stream().map(MktV3DailyAccrualService.RefundDifference::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        originals.get(0).setAmount(originals.get(0).getAmount().add(new BigDecimal("0.01")));
        org.junit.jupiter.api.Assertions.assertNull(service.computeRefundDifferences(originals, java.util.Map.of(),
                java.util.Map.of(101L, 500)));
    }

    private static MktV3DailyAccrualService.WarehouseReplay replayWarehouse(long contract, long warehouse, int raw, long d) {
        return new MktV3DailyAccrualService.WarehouseReplay(contract, warehouse, raw, BigDecimal.ONE,
                BigDecimal.ONE, warehouse + 100, "DIRECT_SOLO", false, null, false, d, false,
                java.util.Map.of("DIRECT_D", d), java.util.Map.of("topology", BigDecimal.ONE));
    }

    @Test
    void receiptGateRequiresEveryCountedTicketToBelongToAPaidBillInTheSameScope() {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var svc = new MktV3DailyAccrualService(null, null, ledger, null);
        var db = new org.springframework.jdbc.core.JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:phase2Receipts" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        ReflectionTestUtils.setField(svc, "jdbc", db);
        ReflectionTestUtils.setField(svc, "objectMapper", new com.fasterxml.jackson.databind.ObjectMapper());
        db.execute("""
                CREATE TABLE crm_referral_order(id BIGINT, tenant_id BIGINT, source_id BIGINT, customer_id BIGINT,
                  source_type INT, status INT, deleted INT, event_time TIMESTAMP, source_no VARCHAR,
                  logistics_no VARCHAR, warehouse_id BIGINT, commission_order_count INT)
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
        var row = payrollRow(7, 91, "10.00");
        row.setBizDate(DATE);
        row.setWarehouseId(101L);
        row.setCalcTraceJson("{\"rawTickets\":1}");
        var disputed = payrollRow(7, 92, "12.00");
        disputed.setBizDate(DATE);
        disputed.setWarehouseId(102L);
        disputed.setCalcTraceJson("{\"rawTickets\":1}");
        when(ledger.selectList(any())).thenReturn(List.of(row, disputed));
        var month = java.time.YearMonth.from(DATE);
        var contract = contract(11, 101);
        db.update("INSERT INTO crm_referral_order VALUES(1,7,11,55,2,2,0,?,'ERP-1','TRACK-1',101,1)", DATE.atStartOfDay());
        db.update("INSERT INTO crm_service_fee_bill VALUES(1,7,0,11,101,3,100,NULL,NULL,NULL,?,?)",
                month.atDay(1), month.atEndOfMonth());
        db.update("INSERT INTO crm_service_fee_bill_line VALUES(1,7,0,1,2)");
        db.update("INSERT INTO crm_referral_order VALUES(3,7,11,55,2,2,0,?,'ERP-3','TRACK-3',102,1)", DATE.atStartOfDay());
        db.update("INSERT INTO crm_service_fee_bill VALUES(2,7,0,11,102,5,100,NULL,NULL,NULL,?,?)",
                month.atDay(1), month.atEndOfMonth());
        db.update("INSERT INTO crm_service_fee_bill_line VALUES(2,7,0,3,2)");
        try {
            assertEquals(List.of(), svc.verifiedReceiptRows(contract, month));
            db.update("UPDATE crm_service_fee_bill SET status=4,received_at=CURRENT_TIMESTAMP,receipt_no='R1',receipt_proof='P1' WHERE id=1");
            assertEquals(List.of(row), svc.verifiedReceiptRows(contract, month));
            db.update("INSERT INTO crm_referral_order VALUES(2,7,11,55,2,2,0,?,'ERP-2','TRACK-2',101,1)", DATE.atStartOfDay());
            assertEquals(List.of(), svc.verifiedReceiptRows(contract, month));
            db.update("DELETE FROM crm_referral_order WHERE id=2");
            db.update("UPDATE crm_service_fee_bill SET tenant_id=8");
            assertEquals(List.of(), svc.verifiedReceiptRows(contract, month));
        } finally {
            db.execute("SHUTDOWN");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "SYS_20,false,16,4,0,20,5,0",
            "SYS_20,true,0,20,0,0,25,0",
            "GROUND_40,false,33,7,0,20,5,0",
            "GROUND_40,true,0,40,0,0,25,0",
            "COACH_SCATTER_P1,false,6,2,49,7,3,35",
            "COACH_SCATTER_P1,true,0,8,49,0,10,35"
    })
    void directSceneMatchesManualAndConservesBothPools(V3DualPoolEngine.DirectScenario scenario, boolean solo,
            int d1, int m1, int p1, int d2, int m2, int p2) {
        var pool = new BigDecimal("100.00");
        var split = V3DualPoolEngine.splitDirectPools(scenario, pool, pool, true, solo);
        assertEquals(BigDecimal.valueOf(d1).setScale(2), split.dBase());
        assertEquals(BigDecimal.valueOf(m1).setScale(2), split.mBase());
        assertEquals(BigDecimal.valueOf(p1).setScale(2), split.p1Base());
        assertEquals(BigDecimal.valueOf(d2).setScale(2), split.dBonus());
        assertEquals(BigDecimal.valueOf(m2).setScale(2), split.mBonus());
        assertEquals(BigDecimal.valueOf(p2).setScale(2), split.p1Bonus());
        assertEquals(pool, split.dBase().add(split.mBase()).add(split.p1Base()).add(split.p0Base()).add(split.platformBase()));
        assertEquals(pool, split.dBonus().add(split.mBonus()).add(split.p1Bonus()).add(split.p0Bonus())
                .add(split.warehouseBonus()).add(split.platformBonus()));
    }

    @ParameterizedTest
    @CsvSource({
            "P4_SOLO,4,0,10.50",
            "P4_P1,1,4,3.15",
            "P4_P2,2,4,2.62",
            "P4_P3,3,4,2.10",
            "P4_P2_P1,1,2,2.10",
            "P4_P3_P1,1,3,2.10",
            "P4_P3_P2,2,3,2.09",
            "P4_P3_P2_P1,1,2,2.09"
    })
    void externalTeamPostsToEightActualRoleChains(String topology, long lead, long supervisor, String p4Residual) {
        var extMapper = mock(V3Mappers.ContractV3ExtMapper.class);
        var pricing = mock(V3Mappers.ContractSubWarehouseMapper.class);
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var plans = mock(MktV3PersistenceService.class);
        var contracts = mock(MktServiceContractMapper.class);
        var promoters = mock(MktPromoterMapper.class);
        var tracks = mock(V3Mappers.PromoterTrackExtMapper.class);
        var service = new MktV3DailyAccrualService(extMapper, pricing, ledger, plans);
        ReflectionTestUtils.setField(service, "serviceContractMapper", contracts);
        ReflectionTestUtils.setField(service, "promoterMapper", promoters);
        ReflectionTestUtils.setField(service, "trackExtMapper", tracks);

        var config = extension(11, 90, "1.00");
        config.setChainTopology(topology);
        when(extMapper.selectById(11L)).thenReturn(config);
        when(pricing.selectList(any())).thenReturn(List.of(warehouse(11, 101, 81)));
        var weights = V3DualPoolEngine.defaultTeamWeights(topology);
        when(plans.resolveWeightsForContractAndMonth(11L, "2026-12", topology)).thenReturn(weights);
        var contract = contract(11, 101);
        contract.setPartnerId(lead);
        var chain = weights.keySet().stream()
                .map(role -> new com.zhyq.park.marketing.engine.ChainNode(
                        Long.valueOf(role.substring(1)), role, 1, false)).toList();
        contract.setCommissionChainSnapshot(com.zhyq.park.marketing.service.MktContractCommissionSnapshotHelper.toJson(
                new com.zhyq.park.marketing.service.MktContractCommissionSnapshotHelper.ContractStandardSnapshot(
                        lead, "P" + lead, BigDecimal.ONE, chain, java.util.Map.of(), DATE.atStartOfDay())));
        when(contracts.selectById(11L)).thenReturn(contract);
        for (long id : List.of(1L, 2L, 3L, 4L, 81L, 90L)) {
            var person = new MktPromoter();
            person.setId(id);
            person.setTenantId(7L);
            when(promoters.selectById(id)).thenReturn(person);
        }
        var manager = new V3Entities.PromoterTrackExt();
        manager.setTenantId(7L);
        manager.setStaffTrack("INT_M");
        when(tracks.selectById(90L)).thenReturn(manager);
        List<V3Entities.CommissionV3Ledger> rows = new ArrayList<>();
        when(ledger.insert(any(V3Entities.CommissionV3Ledger.class))).thenAnswer(invocation -> {
            rows.add(invocation.getArgument(0));
            return 1;
        });

        service.accrueContractDailyShipments(11L, DATE,
                List.of(new MktV3DailyAccrualService.WarehouseDailyShipments(101L, 100, 0, 0, false)), false);

        assertEquals(new BigDecimal("15.00"), total(rows, "BASE_POOL1"));
        assertEquals(new BigDecimal("100.00"), total(rows, "BONUS_POOL2"));
        assertEquals(new BigDecimal(p4Residual), amount(rows, 4, "EXT_P4", "BASE_POOL1"));
        assertEquals(new BigDecimal("35.00"), amount(rows, lead, "EXT_DIRECT", "BONUS_POOL2"));
        assertEquals(supervisor == 0 ? BigDecimal.ZERO : new BigDecimal("10.00"),
                amount(rows, supervisor, "EXT_SUPERVISOR", "BONUS_POOL2"));
        assertEquals(new BigDecimal("2.00"), amount(rows, 90, "INTERNAL_BUTLER", "BONUS_POOL2"));
    }

    @Test
    void day16CombinesClearedDirectAmountsPerTenantAndPutsEachPayrollBillInOutboxOnce() {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var outbox = mock(V3Mappers.ZhirenOutboxMapper.class);
        var calendar = new MktV3CalendarAndTaxOrchestrator(null, null, null, null, null, null, ledger);
        ReflectionTestUtils.setField(calendar, "zhirenOutboxMapper", outbox);
        when(ledger.selectList(any())).thenReturn(List.of(payrollRow(7, 91, "10.00"),
                payrollRow(7, 91, "2.30"), payrollRow(8, 91, "3.20"), payrollRow(7, 0, "99.00")));
        List<V3Entities.ZhirenOutbox> rows = new ArrayList<>();
        when(outbox.insert(any(V3Entities.ZhirenOutbox.class))).thenAnswer(invocation -> {
            var row = invocation.<V3Entities.ZhirenOutbox>getArgument(0);
            if (rows.stream().anyMatch(existing -> existing.getMessageId().equals(row.getMessageId()))) {
                throw new org.springframework.dao.DuplicateKeyException("unique message_id");
            }
            rows.add(row);
            return 1;
        });

        assertEquals(2, calendar.enqueueDay16DirectCommissionBillsToOutbox("2026-11").get("outboxEnqueued"));
        assertEquals(0, calendar.enqueueDay16DirectCommissionBillsToOutbox("2026-11").get("outboxEnqueued"));
        assertEquals(List.of(7L, 8L), rows.stream().map(V3Entities.ZhirenOutbox::getTenantId).toList());
        org.junit.jupiter.api.Assertions.assertTrue(rows.get(0).getPayloadJson().contains("\"commissionAmount\":12.30"));
        org.junit.jupiter.api.Assertions.assertTrue(rows.get(1).getPayloadJson().contains("\"commissionAmount\":3.20"));
    }

    private static V3Entities.CommissionV3Ledger payrollRow(long tenant, long payee, String amount) {
        var row = new V3Entities.CommissionV3Ledger();
        row.setTenantId(tenant);
        row.setPayeeId(payee);
        row.setAmount(new BigDecimal(amount));
        return row;
    }

    @Test
    void negativeBalanceCarriesAndOnlyTheRemainingPayIsEnqueuedAndClaimed() {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var outbox = mock(V3Mappers.ZhirenOutboxMapper.class);
        var db = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var calendar = new MktV3CalendarAndTaxOrchestrator(null, null, null, null, null, null, ledger);
        ReflectionTestUtils.setField(calendar, "zhirenOutboxMapper", outbox);
        ReflectionTestUtils.setField(calendar, "jdbc", db);
        when(db.queryForList(anyString(), eq(Long.class), eq(91L), eq(7L))).thenReturn(List.of(91L));
        var latePaid = payrollRow(7, 91, "10.00");
        latePaid.setId(1L);
        var reversal = payrollRow(7, 91, "-16.00");
        reversal.setId(2L);
        reversal.setHoldStatus("REVERSAL");
        var nextPaid = payrollRow(7, 91, "30.00");
        nextPaid.setId(3L);
        when(ledger.selectList(any())).thenReturn(List.of(latePaid, reversal), List.of(latePaid, reversal),
                List.of(latePaid, reversal, nextPaid), List.of(latePaid, reversal, nextPaid), List.of());
        when(ledger.update(isNull(), any())).thenReturn(3);

        var first = calendar.enqueueDay16DirectCommissionBillsToOutbox("2026-11");
        assertEquals(1, first.get("heldForOffset"));
        assertEquals(0, first.get("outboxEnqueued"));
        verifyNoInteractions(outbox);
        verify(ledger, never()).update(any(), any());
        assertEquals(1, calendar.enqueueDay16DirectCommissionBillsToOutbox("2026-12").get("outboxEnqueued"));
        var sent = org.mockito.ArgumentCaptor.forClass(V3Entities.ZhirenOutbox.class);
        verify(outbox).insert(sent.capture());
        org.junit.jupiter.api.Assertions.assertTrue(sent.getValue().getPayloadJson().contains("\"commissionAmount\":24.00"));
        verify(ledger).update(isNull(), any());
        assertEquals(0, calendar.enqueueDay16DirectCommissionBillsToOutbox("2026-12").get("outboxEnqueued"));
    }

    @Test
    void combinesOneCustomersContractsWithYunshanAndErpAndWritesTenantAndPayees() {
        var extensions = mock(V3Mappers.ContractV3ExtMapper.class);
        var pricing = mock(V3Mappers.ContractSubWarehouseMapper.class);
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var orders = mock(MktReferralOrderMapper.class);
        var volumes = mock(MktYunshanDailyVolumeMapper.class);
        var contracts = mock(MktServiceContractMapper.class);
        var customers = mock(CustomerMapper.class);
        var promoters = mock(MktPromoterMapper.class);
        var tracks = mock(V3Mappers.PromoterTrackExtMapper.class);
        var transaction = mock(TransactionTemplate.class);
        var service = new MktV3DailyAccrualService(extensions, pricing, ledger, mock(MktV3PersistenceService.class));
        ReflectionTestUtils.setField(service, "customerMapper", customers);
        ReflectionTestUtils.setField(service, "volumeMapper", volumes);
        ReflectionTestUtils.setField(service, "serviceContractMapper", contracts);
        ReflectionTestUtils.setField(service, "referralOrderMapper", orders);
        ReflectionTestUtils.setField(service, "transactions", transaction);
        ReflectionTestUtils.setField(service, "promoterMapper", promoters);
        ReflectionTestUtils.setField(service, "trackExtMapper", tracks);
        when(transaction.execute(any())).thenAnswer(invocation ->
                invocation.<TransactionCallback<?>>getArgument(0).doInTransaction(new SimpleTransactionStatus()));

        var customer = new Customer();
        customer.setTenantId(7L);
        when(customers.selectForUpdate(55L)).thenReturn(customer);
        for (long id : List.of(81L, 82L, 91L, 92L)) {
            var payee = new MktPromoter();
            payee.setId(id);
            payee.setTenantId(7L);
            when(promoters.selectById(id)).thenReturn(payee);
        }
        for (long id : List.of(91L, 92L)) {
            var staff = new V3Entities.PromoterTrackExt();
            staff.setStaffTrack("INT_D");
            staff.setTenantId(7L);
            when(tracks.selectById(id)).thenReturn(staff);
        }
        var ext1 = extension(11, 91, "1.00");
        var ext2 = extension(12, 92, "2.00");
        when(extensions.selectList(null)).thenReturn(List.of(ext1, ext2));
        when(extensions.selectById(11L)).thenReturn(ext1);
        when(extensions.selectById(12L)).thenReturn(ext2);
        when(contracts.selectList(any())).thenReturn(List.of(contract(11, 101), contract(12, 102)));
        var wh1 = warehouse(11, 101, 81);
        var wh2 = warehouse(12, 102, 82);
        when(pricing.selectList(any())).thenReturn(List.of(wh1), List.of(wh2), List.of(wh1), List.of(wh2));
        var snapshot = new MktYunshanDailyVolume();
        snapshot.setWarehouseId(101L);
        snapshot.setConsignNum(4000L);
        when(volumes.selectList(any())).thenReturn(List.of(snapshot));
        var refundedAfterShipment = order(102, "erp-a", "LOG-1", 1000);
        refundedAfterShipment.setStatus(3);
        when(orders.selectList(any())).thenReturn(List.of(order(101, "YS-1", null, 4000)),
                List.of(refundedAfterShipment, order(102, "erp-b", null, 4000)));
        List<V3Entities.CommissionV3Ledger> rows = new ArrayList<>();
        when(ledger.insert(any(V3Entities.CommissionV3Ledger.class))).thenAnswer(invocation -> {
            rows.add(invocation.getArgument(0));
            return 1;
        });

        var result = service.runDailyAccrualBatch(DATE);

        assertEquals(2, result.get("contractsProcessed"));
        assertEquals(0, result.get("contractsSkipped"));
        assertEquals(new BigDecimal("850.00"), total(rows, "BASE_POOL1"));
        assertEquals(new BigDecimal("5000.00"), total(rows, "BONUS_POOL2"));
        assertEquals(new BigDecimal("400.00"), amount(rows, 92, "DIRECT_D", "BONUS_POOL2")
                .add(amount(rows, 81, "P0", "BONUS_POOL2")));
        assertEquals(new BigDecimal("280.50"), amount(rows, 91, "DIRECT_D", "BASE_POOL1")
                .add(amount(rows, 92, "DIRECT_D", "BASE_POOL1")));
        assertEquals(List.of(7L), rows.stream().map(V3Entities.CommissionV3Ledger::getTenantId).distinct().toList());
    }

    @Test
    void virtualP4D1ButlerFallbackAndManagerCoachingScatterP1AndBannedSkipWorkWithoutCrash() {
        var extMapper = mock(V3Mappers.ContractV3ExtMapper.class);
        var pricing = mock(V3Mappers.ContractSubWarehouseMapper.class);
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var plans = mock(MktV3PersistenceService.class);
        var contracts = mock(MktServiceContractMapper.class);
        var promoters = mock(MktPromoterMapper.class);
        var tracks = mock(V3Mappers.PromoterTrackExtMapper.class);
        var service = new MktV3DailyAccrualService(extMapper, pricing, ledger, plans);
        ReflectionTestUtils.setField(service, "serviceContractMapper", contracts);
        ReflectionTestUtils.setField(service, "promoterMapper", promoters);
        ReflectionTestUtils.setField(service, "trackExtMapper", tracks);

        // 1) Virtual P4 (P4=null, P2=2L) + D1 butler (91L) falling back to direct INT_M (90L)
        var config = extension(11, 91, "1.00");
        config.setChainTopology("P4_P2");
        config.setMentorP4Id(0L);
        when(extMapper.selectById(11L)).thenReturn(config);
        when(pricing.selectList(any())).thenReturn(List.of(warehouse(11, 101, 81)));
        when(plans.resolveWeightsForContractAndMonth(11L, "2026-12", "P4_P2"))
                .thenReturn(V3DualPoolEngine.defaultTeamWeights("P4_P2"));
        var c11 = contract(11, 101);
        c11.setPartnerId(2L);
        when(contracts.selectById(11L)).thenReturn(c11);

        var p2 = new MktPromoter(); p2.setId(2L); p2.setTenantId(7L); p2.setPositionCode("P2"); p2.setStatus(1);
        var p0 = new MktPromoter(); p0.setId(81L); p0.setTenantId(7L); p0.setPositionCode("P0"); p0.setStatus(1);
        var d1 = new MktPromoter(); d1.setId(91L); d1.setTenantId(7L); d1.setParentId(90L); d1.setStatus(1);
        var m = new MktPromoter(); m.setId(90L); m.setTenantId(7L); m.setStatus(1);
        when(promoters.selectById(2L)).thenReturn(p2);
        when(promoters.selectById(81L)).thenReturn(p0);
        when(promoters.selectById(91L)).thenReturn(d1);
        when(promoters.selectById(90L)).thenReturn(m);

        var d1Track = new V3Entities.PromoterTrackExt();
        d1Track.setPromoterId(91L); d1Track.setTenantId(7L); d1Track.setStaffTrack("INT_D"); d1Track.setDirectGrade("D1");
        var mTrack = new V3Entities.PromoterTrackExt();
        mTrack.setPromoterId(90L); mTrack.setTenantId(7L); mTrack.setStaffTrack("INT_M"); mTrack.setDirectGrade("M2");
        when(tracks.selectById(91L)).thenReturn(d1Track);
        when(tracks.selectById(90L)).thenReturn(mTrack);

        List<V3Entities.CommissionV3Ledger> rows = new ArrayList<>();
        when(ledger.insert(any(V3Entities.CommissionV3Ledger.class))).thenAnswer(inv -> {
            rows.add(inv.getArgument(0));
            return 1;
        });

        service.accrueContractDailyShipments(11L, DATE,
                List.of(new MktV3DailyAccrualService.WarehouseDailyShipments(101L, 100, 0, 0, false)), false);
        // Pool 1 = 15.00; Virtual P4 share (25% of 70% = 2.62) routed to PLATFORM_NET; butler falls back to M #90
        assertEquals(new BigDecimal("15.00"), total(rows, "BASE_POOL1"));
        assertEquals(new BigDecimal("100.00"), total(rows, "BONUS_POOL2"));
        assertEquals(BigDecimal.ZERO, amount(rows, 0, "EXT_P4", "BASE_POOL1"));
        assertEquals(new BigDecimal("0.30"), amount(rows, 90, "INTERNAL_BUTLER", "BASE_POOL1"));
        assertEquals(new BigDecimal("2.00"), amount(rows, 90, "INTERNAL_BUTLER", "BONUS_POOL2"));
        assertEquals(new BigDecimal("33.00"), amount(rows, 0, "PLATFORM_NET", "BONUS_POOL2"));

        // 2) INT_M directly coaching SCATTER_P1 (no INT_D): M gets 8% Pool1 + 10% Pool2 without DIRECT_D crash
        rows.clear();
        var scatterExt = extension(12, 90, "1.00");
        scatterExt.setChainTopology("SCATTER_P1");
        when(extMapper.selectById(12L)).thenReturn(scatterExt);
        when(pricing.selectList(any())).thenReturn(List.of(warehouse(12, 101, 81)));
        var c12 = contract(12, 101);
        c12.setPartnerId(2L);
        when(contracts.selectById(12L)).thenReturn(c12);

        service.accrueContractDailyShipments(12L, DATE,
                List.of(new MktV3DailyAccrualService.WarehouseDailyShipments(101L, 100, 0, 0, false)), false);
        assertEquals(new BigDecimal("15.00"), total(rows, "BASE_POOL1"));
        assertEquals(new BigDecimal("100.00"), total(rows, "BONUS_POOL2"));
        assertEquals(new BigDecimal("1.20"), amount(rows, 90, "DIRECT_M", "BASE_POOL1"));
        assertEquals(new BigDecimal("10.00"), amount(rows, 90, "DIRECT_M", "BONUS_POOL2"));
        assertEquals(BigDecimal.ZERO, amount(rows, 90, "DIRECT_D", "BASE_POOL1"));

        // 3) recordCrossMonthReversalInDb rejects same/earlier settleMonth
        var orig = new V3Entities.CommissionV3Ledger();
        orig.setId(500L); orig.setAmount(new BigDecimal("10.00")); orig.setSettleMonth("2026-12");
        when(ledger.selectById(500L)).thenReturn(orig);
        org.junit.jupiter.api.Assertions.assertThrows(com.zhyq.park.common.exception.BizException.class,
                () -> service.recordCrossMonthReversalInDb(500L, "2026-12", "同月应拦截"));
        org.junit.jupiter.api.Assertions.assertThrows(com.zhyq.park.common.exception.BizException.class,
                () -> service.recordCrossMonthReversalInDb(500L, "2026-11", "早月应拦截"));
    }

    private static BigDecimal total(List<V3Entities.CommissionV3Ledger> rows, String pool) {
        return rows.stream().filter(row -> pool.equals(row.getPoolType()))
                .map(V3Entities.CommissionV3Ledger::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal amount(List<V3Entities.CommissionV3Ledger> rows, long payee, String role, String pool) {
        return total(rows.stream().filter(row -> Long.valueOf(payee).equals(row.getPayeeId())
                && role.equals(row.getPayeeRole())).toList(), pool);
    }

    private static MktServiceContract contract(long id, long warehouse) {
        var contract = new MktServiceContract();
        contract.setId(id);
        contract.setTenantId(7L);
        contract.setCustomerId(55L);
        contract.setWarehouseId(warehouse);
        return contract;
    }

    private static V3Entities.ContractV3Ext extension(long contract, long seller, String factor) {
        var ext = new V3Entities.ContractV3Ext();
        ext.setContractId(contract);
        ext.setTenantId(7L);
        ext.setChainTopology("DIRECT_SOLO");
        ext.setInternalOwnerId(seller);
        ext.setStdOrderFactor(new BigDecimal(factor));
        return ext;
    }

    private static V3Entities.ContractSubWarehouse warehouse(long contract, long warehouse, long p0) {
        var wh = new V3Entities.ContractSubWarehouse();
        wh.setContractId(contract);
        wh.setTenantId(7L);
        wh.setWarehouseId(warehouse);
        wh.setP0PromoterId(p0);
        wh.setSubStatus("ACTIVE");
        wh.setEffectiveAt(DATE.minusDays(1).atStartOfDay());
        wh.setLowPriceApproved(1);
        wh.setStdPriceSnapshot(new BigDecimal("3.00"));
        wh.setDealPrice(new BigDecimal("4.00"));
        wh.setFixedDelta(new BigDecimal("1.00"));
        return wh;
    }

    private static MktReferralOrder order(long warehouse, String number, String tracking, int count) {
        var order = new MktReferralOrder();
        order.setWarehouseId(warehouse);
        order.setSourceNo(number);
        order.setStatus(2);
        order.setLogisticsNo(tracking);
        order.setCommissionOrderCount(count);
        return order;
    }
}
