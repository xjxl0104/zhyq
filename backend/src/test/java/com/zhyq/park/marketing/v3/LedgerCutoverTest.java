package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.marketing.entity.MktServiceContract;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 账本切账日：切账日当天及之后的出库只进入 V3 双池账本，之前的只进入原佣金账本。
 * 未配置切账日时所有判定保持原行为。
 */
class LedgerCutoverTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 10);

    @Test
    @DisplayName("切账日当天归 V3 账本，前一天归原账本；未配置或格式错误时保持原行为")
    void cutoverDayBelongsToV3AndDaysBeforeStayOnLegacyLedger() {
        var cutover = LedgerCutover.parse("2027-01-01");
        assertEquals(Optional.of(LocalDate.of(2027, 1, 1)), cutover);
        assertTrue(LedgerCutover.valid("2027-01-01"));
        assertTrue(LedgerCutover.valid(""));
        assertTrue(LedgerCutover.valid(null));

        assertFalse(LedgerCutover.onV3Ledger(LocalDateTime.parse("2026-12-31T23:59:59"), cutover));
        assertTrue(LedgerCutover.onV3Ledger(LocalDateTime.parse("2027-01-01T00:00:00"), cutover));
        assertTrue(LedgerCutover.onV3Ledger(LocalDate.of(2027, 3, 8), cutover));
        assertFalse(LedgerCutover.onV3Ledger((LocalDateTime) null, cutover));
        assertFalse(LedgerCutover.onV3Ledger((LocalDate) null, cutover));

        var unset = LedgerCutover.parse("");
        assertTrue(LedgerCutover.onV3Ledger(LocalDateTime.parse("2020-01-01T00:00:00"), unset));
        assertTrue(LedgerCutover.onV3Ledger(LocalDate.of(2020, 1, 1), unset));

        assertTrue(LedgerCutover.parse("2027/01/01").isEmpty());
        assertFalse(LedgerCutover.valid("2027/01/01"));
    }

    @Test
    @DisplayName("打包配置把切账日固定在全部业务日之前：全部出库自始只进 V3 账本")
    void packagedConfigurationKeepsEveryOutboundOnV3Ledger() throws Exception {
        String yml = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/application.yml"));
        var matcher = java.util.regex.Pattern.compile(
                "^\\s*ledger-cutover-date:\\s*\\$\\{ZHYQ_MKT_LEDGER_CUTOVER_DATE:(\\d{4}-\\d{2}-\\d{2})\\}\\s*$",
                java.util.regex.Pattern.MULTILINE).matcher(yml);
        assertTrue(matcher.find(), "application.yml 必须配置账本切账日，否则主仓出库会从两个账本各付一次");
        // 切账日必须早于任何真实业务日，晚于它的出库之前才算切到 V3 账本
        assertTrue(LedgerCutover.parse(matcher.group(1)).orElseThrow().isBefore(LocalDate.of(2020, 1, 1)),
                "切账日 " + matcher.group(1) + " 必须早于全部业务日");
        assertTrue(LedgerCutover.onV3Ledger(LocalDate.of(2020, 1, 1), LedgerCutover.parse(matcher.group(1))));
    }

    @Test
    @DisplayName("切账日之前的流水即使对应账单已收款也不解冻")
    void ledgerRowsBeforeCutoverAreNeverReleasedEvenWhenTheirBillIsPaid() {
        var ledger = mock(V3Mappers.CommissionV3LedgerMapper.class);
        var svc = new MktV3DailyAccrualService(null, null, ledger, null);
        var db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:ledgerCutover" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        ReflectionTestUtils.setField(svc, "jdbc", db);
        ReflectionTestUtils.setField(svc, "objectMapper", new com.fasterxml.jackson.databind.ObjectMapper());
        ReflectionTestUtils.setField(svc, "ledgerCutoverDate", DATE.toString());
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
        var before = new V3Entities.CommissionV3Ledger();
        before.setId(900L); before.setWarehouseId(101L); before.setBizDate(DATE.minusDays(1));
        before.setCalcTraceJson("{\"rawTickets\":1}");
        var onAndAfter = new V3Entities.CommissionV3Ledger();
        onAndAfter.setId(901L); onAndAfter.setWarehouseId(101L); onAndAfter.setBizDate(DATE);
        onAndAfter.setCalcTraceJson("{\"rawTickets\":1}");
        when(ledger.selectList(any())).thenReturn(List.of(before, onAndAfter));

        var month = java.time.YearMonth.from(DATE);
        var contract = new MktServiceContract();
        contract.setId(11L); contract.setTenantId(7L); contract.setCustomerId(55L);
        db.update("INSERT INTO crm_referral_order VALUES(1,7,11,55,2,2,0,?,'ERP-1','TRACK-1',101,1)", DATE.minusDays(1).atStartOfDay());
        db.update("INSERT INTO crm_referral_order VALUES(2,7,11,55,2,2,0,?,'ERP-2','TRACK-2',101,1)", DATE.atStartOfDay());
        db.update("INSERT INTO crm_service_fee_bill VALUES(1,7,0,11,101,4,100,CURRENT_TIMESTAMP,'R1','P1',?,?)",
                month.atDay(1), month.atEndOfMonth());
        db.update("INSERT INTO crm_service_fee_bill_line VALUES(1,7,0,1,2)");
        db.update("INSERT INTO crm_service_fee_bill_line VALUES(1,7,0,2,2)");
        try {
            assertEquals(List.of(onAndAfter), svc.verifiedReceiptRows(contract, month));

            // 未配置切账日时两行都可解冻，保持原行为
            ReflectionTestUtils.setField(svc, "ledgerCutoverDate", "");
            assertEquals(2, svc.verifiedReceiptRows(contract, month).size());
        } finally {
            db.execute("SHUTDOWN");
        }
    }

    @Test
    @DisplayName("并表只取切账日及之后的流水及其冲红；切账日后冲销影子流水的负数不并表")
    void payrollSourcesOnlyIncludeRowsOnOrAfterCutover() {
        var calendar = new MktV3CalendarAndTaxOrchestrator(null, null, null, null, null, null,
                mock(V3Mappers.CommissionV3LedgerMapper.class));
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), "ledger-cutover-test"),
                V3Entities.CommissionV3Ledger.class);

        var unset = ((LambdaQueryWrapper<?>) ReflectionTestUtils.invokeMethod(calendar, "payrollSources", "2026-11"))
                .getSqlSegment();
        assertFalse(unset.contains("reversal_of_id"));

        ReflectionTestUtils.setField(calendar, "ledgerCutoverDate", "2027-01-01");
        assertTrue(((LambdaQueryWrapper<?>) ReflectionTestUtils.invokeMethod(calendar, "payrollSources", "2027-01"))
                .getSqlSegment().contains("reversal_of_id"));

        var cutover = LocalDate.of(2027, 1, 1);
        var db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:payrollCutover" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.execute("""
                CREATE TABLE crm_commission_v3_ledger(id BIGINT, biz_date DATE, reversal_of_id BIGINT)
                """);
        db.update("INSERT INTO crm_commission_v3_ledger VALUES(1,'2026-12-20',NULL)");   // 切账日前的影子正向
        db.update("INSERT INTO crm_commission_v3_ledger VALUES(2,'2027-01-05',NULL)");   // 切账日后的正向
        db.update("INSERT INTO crm_commission_v3_ledger VALUES(3,'2027-02-10',1)");       // 切账日后冲销影子正向：不并表
        db.update("INSERT INTO crm_commission_v3_ledger VALUES(4,'2027-02-10',2)");       // 冲销切账日后的正向：并表
        db.update("INSERT INTO crm_commission_v3_ledger VALUES(5,'2027-03-01',99)");      // 原行缺失：不并表，交人工
        db.update("INSERT INTO crm_commission_v3_ledger VALUES(6,'2027-03-02',NULL)");    // 自身业务日晚于切账日：并表
        try {
            assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L), db.queryForList(
                    "SELECT id FROM crm_commission_v3_ledger WHERE " + LedgerCutover.payrollSourceCondition(Optional.empty())
                            + " ORDER BY id", Long.class));
            assertEquals(List.of(2L, 4L, 6L), db.queryForList(
                    "SELECT id FROM crm_commission_v3_ledger WHERE " + LedgerCutover.payrollSourceCondition(Optional.of(cutover))
                            + " ORDER BY id", Long.class));
        } finally {
            db.execute("SHUTDOWN");
        }
    }
}
