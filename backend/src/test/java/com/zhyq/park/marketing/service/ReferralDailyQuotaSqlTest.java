package com.zhyq.park.marketing.service;

import com.zhyq.park.crm.mapper.CustomerMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReferralDailyQuotaSqlTest {
    @Test
    void countEachCustomerOnceIncludingReleasedDeletedAndReclaimedRecords() {
        checkQuota(new SingleConnectionDataSource("jdbc:h2:mem:referralQuota;MODE=MySQL", "sa", "", true));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "QUOTE_IT_MYSQL_USER", matches = ".+")
    void verifyDailyQuotaOnMysql() {
        checkQuota(new SingleConnectionDataSource("jdbc:mysql://127.0.0.1:13326/warehouse_http_it?serverTimezone=Asia/Shanghai",
                System.getenv("QUOTE_IT_MYSQL_USER"), System.getenv("QUOTE_IT_MYSQL_PASSWORD"), true));
    }

    private void checkQuota(SingleConnectionDataSource ds) {
        try (ds) {
            var jdbc = new JdbcTemplate(ds);
            jdbc.execute("CREATE TEMPORARY TABLE crm_customer(id BIGINT, referrer_id BIGINT, create_time TIMESTAMP, deleted INT)");
            jdbc.execute("CREATE TEMPORARY TABLE crm_customer_lock(customer_id BIGINT, promoter_id BIGINT, create_time TIMESTAMP, deleted INT, confirmed_at TIMESTAMP NULL)");
            jdbc.execute("""
                    INSERT INTO crm_customer VALUES
                    (1,7,'2026-01-01',0),(2,NULL,'2026-01-01',0),(3,7,'2025-12-31',0),
                    (4,7,'2026-01-01',1),(5,8,'2026-01-01',0),(6,7,'2025-12-31',0),
                    (7,7,'2026-01-01',0),(8,7,'2025-12-31',0)
                    """);
            jdbc.execute("""
                    INSERT INTO crm_customer_lock VALUES
                    (1,7,'2026-01-01',0,NULL),(2,7,'2026-01-01',1,NULL),(3,7,'2026-01-01',0,NULL),
                    (5,8,'2026-01-01',0,NULL),(6,7,'2025-12-31 23:59:59',0,NULL),
                    (7,7,'2026-01-01',0,'2026-01-01'),(8,7,'2026-01-01',0,'2026-01-01')
                    """);
            var cfg = new Configuration(new Environment("test", new JdbcTransactionFactory(), ds));
            cfg.addMapper(CustomerMapper.class);
            try (var session = new SqlSessionFactoryBuilder().build(cfg).openSession()) {
                var mapper = session.getMapper(CustomerMapper.class);
                var midnight = LocalDate.of(2026, 1, 1).atStartOfDay();
                assertEquals(4L, mapper.countReferralsSince(7L, midnight));
                assertEquals(1L, mapper.countReferralsSince(8L, midnight));
                assertEquals(0L, mapper.countReferralsSince(7L, midnight.plusDays(1)));
            }
        }
    }
}
