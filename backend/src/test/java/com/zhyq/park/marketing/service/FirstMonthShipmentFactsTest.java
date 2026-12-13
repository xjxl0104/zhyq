package com.zhyq.park.marketing.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FirstMonthShipmentFactsTest {
    @Test
    void countsOnlyVerifiedFirstThirtyDaysAndPrefersYunshanSnapshots() {
        var db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:s6_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        try {
            db.execute("CREATE TABLE crm_service_contract(id BIGINT,tenant_id BIGINT,customer_id BIGINT,warehouse_id BIGINT,"
                    + "deleted INT,start_date DATE,end_date DATE)");
            db.execute("CREATE TABLE crm_yunshan_daily_volume(tenant_id BIGINT, warehouse_id BIGINT,customer_id BIGINT,"
                    + "deleted INT,stat_date DATE,consign_num INT)");
            db.execute("CREATE TABLE crm_referral_order(tenant_id BIGINT,warehouse_id BIGINT,customer_id BIGINT,source_id BIGINT,"
                    + "deleted INT,event_time TIMESTAMP,commission_order_count INT,source_type INT, status INT,source_no VARCHAR,logistics_no VARCHAR)");
            db.execute("CREATE TABLE crm_contract_sub_warehouse(tenant_id BIGINT,warehouse_id BIGINT,contract_id BIGINT,"
                    + "sub_status VARCHAR,low_price_approved INT,effective_at TIMESTAMP)");
            db.execute("INSERT INTO crm_service_contract VALUES(9,1,5,11,0,DATE '2026-08-01',DATE '2026-12-01')");
            db.execute("INSERT INTO crm_contract_sub_warehouse VALUES(1,12,9,'ACTIVE',1,TIMESTAMP '2026-08-04 00:00:00')");
            db.execute("INSERT INTO crm_yunshan_daily_volume VALUES(1,12,5,0,DATE '2026-08-03',20000),"
                    + "(1,12,5,0,DATE '2026-08-04',6000),(1,12,5,0,DATE '2026-09-03',30000)");
            db.execute("INSERT INTO crm_referral_order VALUES(1,11,5,9,0,TIMESTAMP '2026-08-01 05:00:00',9000,2,2,'NO-TRACK',NULL),"
                    + "(1,12,5,9,0,TIMESTAMP '2026-08-04 05:00:00',123,2,2,'DUP','TRACK1'),"
                    + "(1,11,5,9,0,TIMESTAMP '2026-09-02 05:00:00',77,2,2,'LATER','TRACK2')");

            var facts = new WarehouseShipmentFacts(new NamedParameterJdbcTemplate(db));
            assertEquals(new WarehouseShipmentFacts.FirstMonthVolume(LocalDate.of(2026, 8, 4), 6077L),
                    facts.firstVerifiedMonth(1L, 5L, 9L, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 5)));
        } finally {
            db.execute("SHUTDOWN");
        }
    }
}
