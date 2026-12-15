package com.zhyq.park.marketing.governance;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.v3.MktV3ContractAndLifecycleService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 云仓等级联动：B 级下发整改单并在复测达 80 分后恢复，C 级生成换仓计划，由运营指定新仓后下达工单并办理合同分仓切换。 */
class WarehouseGradeActionTest {

    private static JdbcTemplate jdbc;
    private MktScaleBarriersP2Service barriers;
    private MktV3ContractAndLifecycleService lifecycle;
    private WarehouseGradeActionService service;

    @BeforeAll
    static void boot() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:grade_action;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        jdbc = new JdbcTemplate(ds);
        try (var connection = ds.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V189__warehouse_grade_actions.sql"));
        }
        jdbc.execute("""
                CREATE TABLE crm_warehouse_monthly_score (id BIGINT AUTO_INCREMENT PRIMARY KEY, warehouse_id BIGINT,
                  eval_month VARCHAR(16), total_score DECIMAL(6,2), eval_stage VARCHAR(16))
                """);
        jdbc.execute("CREATE TABLE crm_customer (id BIGINT PRIMARY KEY, name VARCHAR(80), assigned_warehouse_id BIGINT, deleted INT DEFAULT 0)");
        jdbc.execute("""
                CREATE TABLE crm_warehouse_dispatch_ext (warehouse_id BIGINT PRIMARY KEY, project_id BIGINT, tier_grade VARCHAR(8),
                  service_score DECIMAL(6,2), deposit_balance DECIMAL(18,2), freeze_new_leads INT, erp_passed_4gates INT)
                """);
        jdbc.execute("CREATE TABLE crm_warehouse (id BIGINT PRIMARY KEY, name VARCHAR(80))");
        jdbc.execute("""
                CREATE TABLE crm_warehouse_relocation_order (id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT DEFAULT 1,
                  project_id BIGINT, reloc_no VARCHAR(64), customer_id BIGINT, from_warehouse_id BIGINT, to_warehouse_id BIGINT,
                  reloc_mode VARCHAR(32), notice_days INT, cutover_date DATE, status VARCHAR(24) DEFAULT 'EXECUTING')
                """);
        jdbc.execute("CREATE TABLE crm_service_contract (id BIGINT PRIMARY KEY, customer_id BIGINT, deleted INT DEFAULT 0)");
        jdbc.execute("""
                CREATE TABLE crm_contract_sub_warehouse (id BIGINT PRIMARY KEY, contract_id BIGINT, warehouse_id BIGINT,
                  sub_status VARCHAR(32), deleted INT DEFAULT 0)
                """);
    }

    @BeforeEach
    void setUp() {
        for (String table : List.of("crm_warehouse_monthly_score", "crm_warehouse_rectification", "crm_warehouse_relocation_plan",
                "crm_customer", "crm_warehouse_dispatch_ext", "crm_warehouse", "crm_warehouse_relocation_order",
                "crm_service_contract", "crm_contract_sub_warehouse")) {
            jdbc.update("DELETE FROM " + table);
        }
        barriers = mock(MktScaleBarriersP2Service.class);
        lifecycle = mock(MktV3ContractAndLifecycleService.class);
        service = new WarehouseGradeActionService(jdbc, mock(MktAuditService.class), lifecycle, barriers);
        jdbc.update("INSERT INTO crm_warehouse (id, name) VALUES (11,'熔断仓'),(12,'杭州A仓'),(13,'待冻结仓')");
        jdbc.update("""
                INSERT INTO crm_warehouse_dispatch_ext (warehouse_id, project_id, tier_grade, service_score, deposit_balance,
                  freeze_new_leads, erp_passed_4gates) VALUES (11, 5, 'C', 50, 50000, 1, 1), (12, 5, 'A', 85, 50000, 0, 1),
                  (13, 5, 'A', 86, 50000, 1, 1)
                """);
    }

    private void finalScore(long warehouseId, String month, String score) {
        jdbc.update("INSERT INTO crm_warehouse_monthly_score (warehouse_id, eval_month, total_score, eval_stage) VALUES (?,?,?,'FINAL')",
                warehouseId, month, new BigDecimal(score));
    }

    @Test
    @DisplayName("分档与派单引擎一致；整改截止日与计划切换日都是触发日起 15 天")
    void pureFunctions() {
        assertEquals("S", WarehouseGradeActionService.gradeOf(new BigDecimal("92.00")));
        assertEquals("A", WarehouseGradeActionService.gradeOf(new BigDecimal("80.00")));
        assertEquals("B", WarehouseGradeActionService.gradeOf(new BigDecimal("79.99")));
        assertEquals("C", WarehouseGradeActionService.gradeOf(new BigDecimal("64.99")));
        assertEquals(LocalDate.of(2026, 12, 23), WarehouseGradeActionService.plusNoticeDays(LocalDate.of(2026, 12, 8)));
    }

    @Test
    @DisplayName("开关关闭时终评结果不产生整改单与换仓计划")
    void disabledByDefault() {
        finalScore(11, "2026-11", "50.00");
        jdbc.update("INSERT INTO crm_customer (id, name, assigned_warehouse_id) VALUES (501,'甲公司',11)");
        var result = service.runAfterFinalEvaluation("2026-11", LocalDate.of(2026, 12, 8));
        assertEquals(false, result.get("enabled"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM crm_warehouse_relocation_plan", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM crm_warehouse_rectification", Integer.class));
    }

    @Test
    @DisplayName("B 级下发 15 天整改单，同月不重复；之后终评达到 80 分记为已恢复")
    void opensAndRestoresRectification() {
        ReflectionTestUtils.setField(service, "gradeActionEnabled", true);
        finalScore(11, "2026-11", "70.00");
        jdbc.update("UPDATE crm_warehouse_dispatch_ext SET tier_grade='B' WHERE warehouse_id=11");

        var first = service.runAfterFinalEvaluation("2026-11", LocalDate.of(2026, 12, 8));
        assertEquals(1, first.get("rectificationNotices"));
        assertEquals(0, first.get("relocationPlans"));
        assertEquals("OPEN", jdbc.queryForObject("SELECT status FROM crm_warehouse_rectification WHERE warehouse_id=11", String.class));
        assertEquals(java.sql.Date.valueOf("2026-12-23"),
                jdbc.queryForObject("SELECT deadline_date FROM crm_warehouse_rectification WHERE warehouse_id=11", Date.class));

        assertEquals(0, service.runAfterFinalEvaluation("2026-11", LocalDate.of(2026, 12, 9)).get("rectificationNotices"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM crm_warehouse_rectification", Integer.class));

        finalScore(11, "2026-12", "81.50");
        var restored = service.runAfterFinalEvaluation("2026-12", LocalDate.of(2027, 1, 8));
        assertEquals(1, restored.get("restoredNotices"));
        var row = jdbc.queryForMap("SELECT status, restored_month, restored_score FROM crm_warehouse_rectification WHERE warehouse_id=11");
        assertEquals("RESTORED", row.get("status"));
        assertEquals("2026-12", row.get("restored_month"));
        assertEquals(0, new BigDecimal("81.50").compareTo((BigDecimal) row.get("restored_score")));
    }

    @Test
    @DisplayName("C 级为名下仍在承接的客户生成换仓计划；已有在途换仓的客户不重复，再次执行不重复生成")
    void createsRelocationPlansForCGrade() {
        ReflectionTestUtils.setField(service, "gradeActionEnabled", true);
        finalScore(11, "2026-11", "50.00");
        jdbc.update("INSERT INTO crm_customer (id, name, assigned_warehouse_id) VALUES (501,'甲公司',11),(502,'乙公司',11),(503,'丙公司',12),(504,'已删除',11)");
        jdbc.update("UPDATE crm_customer SET deleted=1 WHERE id=504");
        jdbc.update("""
                INSERT INTO crm_warehouse_relocation_order (reloc_no, customer_id, from_warehouse_id, to_warehouse_id,
                  reloc_mode, notice_days, cutover_date, status) VALUES ('REL-1', 502, 11, 12, 'NORMAL_15D', 15, '2026-12-20', 'EXECUTING')
                """);

        var result = service.runAfterFinalEvaluation("2026-11", LocalDate.of(2026, 12, 8));

        assertEquals(1, result.get("relocationPlans"));
        assertEquals(1, result.get("skippedCustomers"));
        List<Map<String, Object>> plans = jdbc.queryForList("SELECT * FROM crm_warehouse_relocation_plan ORDER BY id");
        assertEquals(1, plans.size());
        assertEquals(501L, ((Number) plans.get(0).get("customer_id")).longValue());
        assertEquals("PENDING_TARGET", plans.get(0).get("status"));
        assertEquals(java.sql.Date.valueOf("2026-12-23"), plans.get(0).get("plan_cutover_date"));

        var again = service.runAfterFinalEvaluation("2026-11", LocalDate.of(2026, 12, 9));
        assertEquals(0, again.get("relocationPlans"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM crm_warehouse_relocation_plan", Integer.class));
    }

    @Test
    @DisplayName("指定新仓并下达换仓工单：新仓须符合准入且不能是原仓；下达后计划记为已下达，重复下达被拒绝")
    void issuesRelocationOrder() {
        ReflectionTestUtils.setField(service, "gradeActionEnabled", true);
        finalScore(11, "2026-11", "50.00");
        jdbc.update("INSERT INTO crm_customer (id, name, assigned_warehouse_id) VALUES (501,'甲公司',11)");
        service.runAfterFinalEvaluation("2026-11", LocalDate.of(2026, 12, 8));
        long planId = jdbc.queryForObject("SELECT id FROM crm_warehouse_relocation_plan", Long.class);
        when(barriers.createRelocationOrder(anyLong(), any())).thenAnswer(invocation -> {
            Map<String, Object> body = invocation.getArgument(1);
            jdbc.update("""
                    INSERT INTO crm_warehouse_relocation_order (project_id, reloc_no, customer_id, from_warehouse_id, to_warehouse_id,
                      reloc_mode, notice_days, cutover_date, status) VALUES (?,?,?,?,?,?,15,'2026-12-23','EXECUTING')
                    """, invocation.getArgument(0), "REL-AUTO", body.get("customerId"), body.get("fromWarehouseId"),
                    body.get("toWarehouseId"), body.get("relocMode"));
            return Map.of("relocNo", "REL-AUTO");
        });

        assertEquals(1, service.eligibleTargetWarehouses(11, null).size());
        assertEquals(12L, service.eligibleTargetWarehouses(11, 5L).get(0).get("warehouseId"));
        assertThrows(BizException.class, () -> service.assignTargetAndIssue(planId, 11));
        assertThrows(BizException.class, () -> service.assignTargetAndIssue(planId, 13));
        assertThrows(BizException.class, () -> service.assignTargetAndIssue(planId, 99));
        assertThrows(BizException.class, () -> service.assignTargetAndIssue(9999, 12));

        var issued = service.assignTargetAndIssue(planId, 12);
        assertEquals(jdbc.queryForObject("SELECT id FROM crm_warehouse_relocation_order", Long.class), issued.get("relocationOrderId"));
        assertEquals("ISSUED", jdbc.queryForObject("SELECT status FROM crm_warehouse_relocation_plan WHERE id=?", String.class, planId));
        assertEquals("NORMAL_15D", jdbc.queryForObject("SELECT reloc_mode FROM crm_warehouse_relocation_order", String.class));
        verify(barriers, times(1)).createRelocationOrder(eq(5L), any());

        var repeated = assertThrows(BizException.class, () -> service.assignTargetAndIssue(planId, 12));
        assertEquals(409, repeated.getCode());
    }

    @Test
    @DisplayName("已切换的换仓工单中合同分仓仍挂在原仓的列入清单；办理切换时新仓须与工单一致并使用运营填写的价格与客户经理")
    void listsAndSwitchesContractSubWarehouse() {
        ReflectionTestUtils.setField(service, "gradeActionEnabled", true);
        jdbc.update("INSERT INTO crm_customer (id, name, assigned_warehouse_id) VALUES (601,'甲公司',12)");
        jdbc.update("INSERT INTO crm_service_contract (id, customer_id) VALUES (70,601)");
        jdbc.update("INSERT INTO crm_contract_sub_warehouse (id, contract_id, warehouse_id, sub_status) VALUES (801,70,11,'ACTIVE'),(802,70,12,'ACTIVE')");
        jdbc.update("""
                INSERT INTO crm_warehouse_relocation_order (id, reloc_no, customer_id, from_warehouse_id, to_warehouse_id,
                  reloc_mode, notice_days, cutover_date, status) VALUES (1,'REL-1',601,11,12,'NORMAL_15D',15,'2026-12-23','CUTOVER_DONE')
                """);
        V3Entities.ContractSubWarehouse next = new V3Entities.ContractSubWarehouse();
        next.setId(803L);
        when(lifecycle.switchWarehouseSmooth15d(anyLong(), anyLong(), anyLong(), anyLong(), any(), any(), any())).thenReturn(next);

        List<Map<String, Object>> pending = service.pendingContractSwitches(null);
        assertEquals(1, pending.size());
        assertEquals(801L, pending.get(0).get("subWarehouseId"));
        assertEquals(70L, pending.get(0).get("contractId"));
        assertEquals(1, service.pendingContractSwitches(5L).size());
        assertTrue(service.pendingContractSwitches(6L).isEmpty());

        assertThrows(BizException.class, () -> service.switchContract(1, Map.of(
                "toWarehouseId", 13, "contractId", 70, "subWarehouseId", 801, "newP0PromoterId", 9,
                "stdPrice", "2.00", "dealPrice", "2.30", "whCostFloor", "1.50")));
        assertThrows(BizException.class, () -> service.switchContract(1, Map.of(
                "toWarehouseId", 12, "contractId", 70, "subWarehouseId", 801, "newP0PromoterId", 0,
                "stdPrice", "2.00", "dealPrice", "2.30", "whCostFloor", "1.50")));
        assertThrows(BizException.class, () -> service.switchContract(1, Map.of(
                "toWarehouseId", 12, "contractId", 70, "subWarehouseId", 801, "newP0PromoterId", 9,
                "stdPrice", "2.00", "dealPrice", "2.30")));
        assertThrows(BizException.class, () -> service.switchContract(1, Map.of(
                "toWarehouseId", 12, "contractId", 70, "subWarehouseId", 802, "newP0PromoterId", 9,
                "stdPrice", "2.00", "dealPrice", "2.30", "whCostFloor", "1.50")));

        var result = service.switchContract(1, Map.of(
                "toWarehouseId", 12, "contractId", 70, "subWarehouseId", 801, "newP0PromoterId", 9,
                "stdPrice", "2.00", "dealPrice", "2.30", "whCostFloor", "1.50"));
        assertEquals(803L, result.get("newSubWarehouseId"));
        assertEquals(false, result.get("masterContractResignRequired"));
        verify(lifecycle).switchWarehouseSmooth15d(70L, 11L, 12L, 9L,
                new BigDecimal("2.00"), new BigDecimal("2.30"), new BigDecimal("1.50"));
    }
}
