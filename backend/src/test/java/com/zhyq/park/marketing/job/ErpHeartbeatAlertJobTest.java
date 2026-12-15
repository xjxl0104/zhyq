package com.zhyq.park.marketing.job;

import com.zhyq.park.marketing.service.MktAlertService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

/** 云仓 ERP 心跳断连告警：超过 6 小时无心跳的已连接云仓推送告警，恢复后推送恢复通知，从未连接的仓不告警。 */
class ErpHeartbeatAlertJobTest {

    private static JdbcTemplate jdbc;
    private MktAlertService alerts;
    private ErpHeartbeatAlertJob job;

    @BeforeAll
    static void boot() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:erp_heartbeat_alert;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE crm_warehouse_erp (warehouse_id BIGINT, env INT, status INT, last_heartbeat_at TIMESTAMP NULL)");
        jdbc.execute("CREATE TABLE crm_warehouse (id BIGINT PRIMARY KEY, name VARCHAR(80))");
    }

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM crm_warehouse_erp");
        jdbc.update("DELETE FROM crm_warehouse");
        alerts = mock(MktAlertService.class);
        job = new ErpHeartbeatAlertJob(jdbc, alerts);
    }

    @Test
    @DisplayName("最后一次心跳不在近 6 小时内即断连；恰好 6 小时前也算断连，心跳时间晚于当前时间同样算断连")
    void offlineRule() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 13, 12, 0);
        assertFalse(ErpHeartbeatAlertJob.isOffline(null, now));
        assertFalse(ErpHeartbeatAlertJob.isOffline(now.minusHours(6).plusMinutes(1), now));
        assertTrue(ErpHeartbeatAlertJob.isOffline(now.minusHours(6), now));
        assertTrue(ErpHeartbeatAlertJob.isOffline(now.minusHours(7), now));
        assertTrue(ErpHeartbeatAlertJob.isOffline(now.plusMinutes(5), now));
    }

    @Test
    @DisplayName("断连的已连接云仓推送告警，恢复后推送恢复通知；从未心跳或已停用的仓不告警")
    void alertsOfflineAndRecovery() {
        jdbc.update("INSERT INTO crm_warehouse (id, name) VALUES (1,'断连仓'),(2,'正常仓'),(3,'未连接仓'),(4,'已停用仓')");
        jdbc.update("INSERT INTO crm_warehouse_erp (warehouse_id, env, status, last_heartbeat_at) VALUES (1,2,1,?),(2,2,1,?),(3,2,1,NULL),(4,2,0,?)",
                Timestamp.valueOf(LocalDateTime.now().minusHours(8)),
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(10)),
                Timestamp.valueOf(LocalDateTime.now().minusDays(2)));

        job.check();

        verify(alerts).alert(eq("erp-heartbeat-offline:1"), anyString(), startsWith("「断连仓」"));
        verify(alerts, never()).notify(anyString(), anyString());

        jdbc.update("UPDATE crm_warehouse_erp SET last_heartbeat_at=? WHERE warehouse_id=1", Timestamp.valueOf(LocalDateTime.now()));
        job.check();

        verify(alerts, times(1)).alert(anyString(), anyString(), anyString());
        verify(alerts).notify(eq("云仓 ERP 心跳恢复"), startsWith("「断连仓」"));
    }
}
