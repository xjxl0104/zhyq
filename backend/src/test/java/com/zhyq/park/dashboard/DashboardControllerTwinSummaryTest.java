package com.zhyq.park.dashboard;

import com.zhyq.park.common.setting.BizSettings;
import com.zhyq.park.dashboard.controller.DashboardController;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DashboardControllerTwinSummaryTest {

    @Test
    void twinSummaryComputesRealTotalAreaAndFullOccupancyAcrossFloors() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:twin_summary_test;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        jdbc.execute("CREATE TABLE biz_project (id BIGINT, name VARCHAR(100), address VARCHAR(200), manage_area DECIMAL(14,2), build_area DECIMAL(14,2), status INT, deleted INT)");
        jdbc.execute("CREATE TABLE biz_floor (id BIGINT, floor_no INT, deleted INT)");
        jdbc.execute("CREATE TABLE biz_room (id BIGINT, project_id BIGINT, floor_id BIGINT, status INT, build_area DECIMAL(12,2), rent_area DECIMAL(12,2), deleted INT)");
        jdbc.execute("CREATE TABLE biz_contract (id BIGINT, status INT, deleted INT)");
        jdbc.execute("CREATE TABLE eng_lease_contract (id BIGINT, unit_name VARCHAR(100), lease_area DECIMAL(14,2), status INT, deleted INT)");
        jdbc.execute("CREATE TABLE eng_lease_fee_notice (id BIGINT, fee_category VARCHAR(32), period VARCHAR(16), total_due DECIMAL(14,2), received_amount DECIMAL(14,2), payment_status INT, deleted INT)");
        jdbc.execute("CREATE TABLE sys_setting (group_key VARCHAR(64), setting_key VARCHAR(64), setting_value VARCHAR(255), deleted INT)");

        jdbc.update("INSERT INTO biz_project VALUES (1, 'DIPARK 数智云仓产业园', '广州市花都区炭步镇', 91600.00, 91600.00, 1, 0)");
        for (int f = 1; f <= 7; f++) {
            jdbc.update("INSERT INTO biz_floor VALUES (?, ?, 0)", f, f);
        }
        jdbc.update("INSERT INTO biz_room VALUES (1, 1, 1, 5, 13000.00, 13000.00, 0)");
        jdbc.update("INSERT INTO biz_room VALUES (2, 1, 4, 5, 13500.00, 13500.00, 0)");
        jdbc.update("INSERT INTO biz_contract VALUES (1, 5, 0), (2, 5, 0)");
        jdbc.update("INSERT INTO eng_lease_contract VALUES (1, 'DIPARK第一层B区', 3500.00, 1, 0), (2, 'DIPARK第四层', 13500.00, 1, 0), (3, 'DIPARK全园合租', 74600.00, 1, 0)");
        jdbc.update("INSERT INTO eng_lease_fee_notice VALUES (1, 'RENT', '2026-12', 1154050.00, 1154050.00, 1, 0)");

        DashboardController controller = new DashboardController(jdbc, new BizSettings(jdbc));
        Map<String, Object> data = controller.twinSummary(1L).getData();

        assertEquals(new BigDecimal("91600.00"), data.get("totalArea"));
        assertEquals(new BigDecimal("100.0"), data.get("occupancyRate"));
        assertEquals(3L, data.get("executingContracts"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> floors = (List<Map<String, Object>>) data.get("floors");
        assertEquals(7, floors.size());
        for (Map<String, Object> f : floors) {
            assertEquals(new BigDecimal("100.0"), f.get("occupancy"));
        }
    }
}
