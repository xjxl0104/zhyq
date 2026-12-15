package com.zhyq.park.marketing.finance;

import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.service.MktNoticeService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MktPrepayPoolBalanceTest {
    @Test
    void balanceAndLockAgree() throws Exception {
        exercise(new SingleConnectionDataSource("jdbc:h2:mem:prepay;MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "", true));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "QUOTE_IT_MYSQL_USER", matches = ".+")
    void mysqlBalanceAndLockAgree() throws Exception {
        exercise(new SingleConnectionDataSource("jdbc:mysql://127.0.0.1:13326/warehouse_http_it?serverTimezone=Asia/Shanghai",
                System.getenv("QUOTE_IT_MYSQL_USER"), System.getenv("QUOTE_IT_MYSQL_PASSWORD"), true));
    }

    private void exercise(SingleConnectionDataSource ds) throws Exception {
        var jdbc = new JdbcTemplate(ds);
        try {
            var migration = new ClassPathResource("db/migration/V154__erp_v12_snapshot_settlement_and_prepay_pool.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            var sql = migration.substring(migration.indexOf("CREATE TABLE IF NOT EXISTS crm_customer_prepay_account"))
                    .replace("CREATE TABLE IF NOT EXISTS", "CREATE TEMPORARY TABLE")
                    .replaceAll("ENGINE=InnoDB[^;]*", "");
            for (String statement : sql.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
            jdbc.execute("CREATE TEMPORARY TABLE sys_user(username VARCHAR(32), tenant_id BIGINT, status INT, deleted INT)");
            jdbc.execute("CREATE TEMPORARY TABLE biz_project(id BIGINT, tenant_id BIGINT, deleted INT)");
            jdbc.execute("CREATE TEMPORARY TABLE crm_customer(id BIGINT, name VARCHAR(32), assigned_warehouse_id BIGINT, tenant_id BIGINT, project_id BIGINT, deleted INT, biz_line INT)");
            jdbc.execute("CREATE TEMPORARY TABLE crm_warehouse(id BIGINT, name VARCHAR(32))");
            jdbc.update("INSERT INTO sys_user VALUES ('operator',1,1,0)");
            jdbc.update("INSERT INTO biz_project VALUES (7,1,0)");
            jdbc.update("INSERT INTO crm_customer VALUES (1,'A',5,1,7,0,2),(2,'B',5,1,7,0,2)");
            jdbc.update("INSERT INTO crm_customer_prepay_account(customer_id,project_id,balance,dispatch_locked,est_unit_cost) VALUES (1,7,10,0,6),(2,7,-10,1,6)");
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken("operator", null, List.of()));
            var notices = mock(MktNoticeService.class);
            var svc = new MktPrepayPoolService(jdbc, notices, mock(MktAuditService.class));
            new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(tx -> {
                assertFalse(svc.deductOnOutboundIfTracked(1L,5L,7L,"a",1));
                assertAccount(jdbc,1,"4",0);
                verifyNoInteractions(notices);
                assertTrue(svc.deductOnOutboundIfTracked(1L,5L,7L,"b",1));
                assertTrue(svc.deductOnOutboundIfTracked(1L,5L,7L,"b",1));
                assertAccount(jdbc,1,"-2",1);
                assertEquals(1, mockingDetails(notices).getInvocations().size());
                svc.topup(2L,7L,"c",new BigDecimal("6"),null,null,null);
                svc.topup(2L,7L,"c",new BigDecimal("6"),null,null,null);
                assertAccount(jdbc,2,"-4",1);
                svc.topup(2L,7L,"d",new BigDecimal("3.99"),null,null,null);
                assertAccount(jdbc,2,"-0.01",1);
                svc.topup(2L,7L,"e",new BigDecimal("0.01"),null,null,null);
                assertAccount(jdbc,2,"0",0);
                svc.topup(2L,7L,"f",new BigDecimal("0.01"),null,null,null);
                assertAccount(jdbc,2,"0.01",0);
                assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM crm_customer_prepay_ledger",Integer.class));
            });
        } finally {
            SecurityContextHolder.clearContext();
            ds.destroy();
        }
    }

    private void assertAccount(JdbcTemplate jdbc, long id, String amount, int lock) {
        var row = jdbc.queryForMap("SELECT balance, dispatch_locked FROM crm_customer_prepay_account WHERE customer_id=?",id);
        assertEquals(0, ((BigDecimal) row.get("balance")).compareTo(new BigDecimal(amount)));
        assertEquals(lock, ((Number) row.get("dispatch_locked")).intValue());
    }
}
