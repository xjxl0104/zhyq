package com.zhyq.park.marketing.governance;

import com.zhyq.park.marketing.mapper.MktServiceContractMapper;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.service.MktContractStandardGuardService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 换仓工单到期切换：到了切换日货主承接仓改为新仓，未到期的工单不动，合同分仓切换列入待确认。 */
class RelocationCutoverTest {

    private static JdbcTemplate jdbc;
    private MktScaleBarriersP2Service service;

    @BeforeAll
    static void boot() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:relocation_cutover;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("""
                CREATE TABLE crm_warehouse_relocation_order (id BIGINT PRIMARY KEY, tenant_id BIGINT DEFAULT 1, project_id BIGINT,
                  reloc_no VARCHAR(64), customer_id BIGINT, from_warehouse_id BIGINT, to_warehouse_id BIGINT,
                  reloc_mode VARCHAR(32), notice_days INT, cutover_date DATE, status VARCHAR(24))
                """);
        jdbc.execute("""
                CREATE TABLE crm_customer (id BIGINT PRIMARY KEY, assigned_warehouse_id BIGINT, version INT DEFAULT 1,
                  update_time TIMESTAMP NULL, deleted INT DEFAULT 0)
                """);
        jdbc.execute("CREATE TABLE crm_service_contract (id BIGINT PRIMARY KEY, customer_id BIGINT, deleted INT DEFAULT 0)");
        jdbc.execute("""
                CREATE TABLE crm_contract_sub_warehouse (id BIGINT PRIMARY KEY, contract_id BIGINT, warehouse_id BIGINT,
                  sub_status VARCHAR(32), deleted INT DEFAULT 0)
                """);
    }

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM crm_warehouse_relocation_order");
        jdbc.update("DELETE FROM crm_customer");
        jdbc.update("DELETE FROM crm_service_contract");
        jdbc.update("DELETE FROM crm_contract_sub_warehouse");
        service = new MktScaleBarriersP2Service(jdbc, mock(MktServiceContractMapper.class),
                mock(MktContractStandardGuardService.class), mock(MktBackToBackClaimService.class), mock(MktAuditService.class));
    }

    private void relocation(long id, long customer, long from, long to, String cutoverDate, String mode) {
        jdbc.update("INSERT INTO crm_warehouse_relocation_order (id, reloc_no, customer_id, from_warehouse_id, to_warehouse_id,"
                        + " reloc_mode, cutover_date, status) VALUES (?,?,?,?,?,?,?,'EXECUTING')",
                id, "REL-" + id, customer, from, to, mode, java.sql.Date.valueOf(cutoverDate));
    }

    @Test
    @DisplayName("到了切换日的工单把货主承接仓由原仓改为新仓并记为已切换；未到期的工单保持执行中")
    void cutsOverCustomerOnCutoverDate() {
        LocalDate today = LocalDate.of(2026, 12, 28);
        relocation(1, 501, 11, 12, "2026-12-28", "NORMAL_15D");
        relocation(2, 502, 11, 12, "2026-12-29", "NORMAL_15D");
        relocation(3, 503, 11, 13, "2026-12-20", "BREACH_ZERO_WAIT");
        jdbc.update("INSERT INTO crm_customer (id, assigned_warehouse_id) VALUES (501,11),(502,11),(503,14)");

        var disabled = service.runDueRelocationCutover(today);
        assertEquals(false, disabled.get("enabled"));
        assertEquals("EXECUTING", jdbc.queryForObject("SELECT status FROM crm_warehouse_relocation_order WHERE id=1", String.class));

        ReflectionTestUtils.setField(service, "relocationCutoverEnabled", true);
        var result = service.runDueRelocationCutover(today);

        assertEquals(2, result.get("cutoverDone"));
        assertEquals(1, result.get("customerReassigned"));
        assertEquals(12L, jdbc.queryForObject("SELECT assigned_warehouse_id FROM crm_customer WHERE id=501", Long.class));
        assertEquals(11L, jdbc.queryForObject("SELECT assigned_warehouse_id FROM crm_customer WHERE id=502", Long.class));
        assertEquals(14L, jdbc.queryForObject("SELECT assigned_warehouse_id FROM crm_customer WHERE id=503", Long.class));
        assertEquals("CUTOVER_DONE", jdbc.queryForObject("SELECT status FROM crm_warehouse_relocation_order WHERE id=1", String.class));
        assertEquals("EXECUTING", jdbc.queryForObject("SELECT status FROM crm_warehouse_relocation_order WHERE id=2", String.class));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> pending = (List<Map<String, Object>>) result.get("pending");
        assertEquals(1, pending.size());
        assertEquals(503L, pending.get(0).get("customerId"));
        assertEquals(false, pending.get(0).get("customerAtTarget"));

        // 已切换的工单再次执行不重复处理
        assertEquals(0, service.runDueRelocationCutover(today).get("cutoverDone"));
    }

    @Test
    @DisplayName("生效合同的分仓仍挂在原仓时不自动改合同与价格，列入待确认清单")
    void listsActiveContractSubWarehousesForManualSwitch() {
        ReflectionTestUtils.setField(service, "relocationCutoverEnabled", true);
        relocation(1, 601, 11, 12, "2026-12-28", "NORMAL_15D");
        jdbc.update("INSERT INTO crm_customer (id, assigned_warehouse_id) VALUES (601,11)");
        jdbc.update("INSERT INTO crm_service_contract (id, customer_id) VALUES (70,601)");
        jdbc.update("INSERT INTO crm_contract_sub_warehouse (id, contract_id, warehouse_id, sub_status) VALUES (801,70,11,'ACTIVE'),(802,70,12,'ACTIVE')");

        var result = service.runDueRelocationCutover(LocalDate.of(2026, 12, 30));

        assertEquals(1, result.get("customerReassigned"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> pending = (List<Map<String, Object>>) result.get("pending");
        assertEquals(1, pending.size());
        assertEquals(true, pending.get(0).get("customerAtTarget"));
        assertEquals(List.of(801L), pending.get(0).get("activeSubWarehouseIdsOnOldWarehouse"));
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT sub_status FROM crm_contract_sub_warehouse WHERE id=801", String.class));
    }
}
