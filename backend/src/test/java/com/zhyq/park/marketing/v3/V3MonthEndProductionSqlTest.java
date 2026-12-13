package com.zhyq.park.marketing.v3;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.YearMonth;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "QUOTE_IT_MYSQL_USER", matches = ".+")
class V3MonthEndProductionSqlTest {
    @Test
    void monthEndSourcesUseRealMysqlAndAreIdempotent() {
        var source = new SingleConnectionDataSource(
                "jdbc:mysql://127.0.0.1:13326/warehouse_http_it?serverTimezone=Asia/Shanghai",
                System.getenv("QUOTE_IT_MYSQL_USER"), System.getenv("QUOTE_IT_MYSQL_PASSWORD"), true);
        try {
            var db = new JdbcTemplate(source);
            db.execute("CREATE TEMPORARY TABLE crm_customer(id BIGINT,tenant_id BIGINT,deleted INT)");
            db.execute("""
                    CREATE TEMPORARY TABLE crm_referral_order(id BIGINT,tenant_id BIGINT,source_id BIGINT,
                      warehouse_id BIGINT,customer_id BIGINT,source_type INT,status INT,deleted INT,
                      event_time DATETIME,commission_order_count INT)
                    """);
            db.execute("""
                    CREATE TEMPORARY TABLE crm_service_fee_bill(id BIGINT,tenant_id BIGINT,warehouse_id BIGINT,
                      contract_id BIGINT,deleted INT,status INT,period_start DATE,period_end DATE,dispute_reason VARCHAR(500))
                    """);
            db.execute("""
                    CREATE TEMPORARY TABLE crm_service_fee_bill_line(bill_id BIGINT,tenant_id BIGINT,deleted INT,
                      referral_order_id BIGINT,amount DECIMAL(18,2))
                    """);
            db.execute("""
                    CREATE TEMPORARY TABLE crm_commission_v3_ledger(tenant_id BIGINT,contract_id BIGINT,warehouse_id BIGINT,
                      settle_month VARCHAR(7),hold_status VARCHAR(32),biz_date DATE)
                    """);
            db.execute("""
                    CREATE TEMPORARY TABLE crm_settlement_dispute(tenant_id BIGINT,settle_month VARCHAR(7),
                      warehouse_id BIGINT,contract_id BIGINT,disputed_orders INT,disputed_amount DECIMAL(18,2),
                      dispute_reason VARCHAR(500),dispute_status VARCHAR(32),source_bill_id BIGINT,
                      UNIQUE KEY(source_bill_id,settle_month))
                    """);
            db.execute("""
                    CREATE TEMPORARY TABLE crm_commission_v3_refund_review(referral_order_id BIGINT PRIMARY KEY,tenant_id BIGINT,
                      contract_id BIGINT,warehouse_id BIGINT,event_id VARCHAR(128))
                    """);
            db.execute("INSERT INTO crm_customer VALUES(15,7,0)");
            db.execute("INSERT INTO crm_service_fee_bill VALUES(5,7,3,11,0,5,'2026-11-01','2026-11-30','待对账')");
            db.execute("INSERT INTO crm_service_fee_bill_line VALUES(5,7,0,1,23.00)");
            db.execute("""
                    INSERT INTO crm_referral_order VALUES
                      (1,7,11,3,15,2,2,0,'2026-11-10 10:00:00',1),
                      (2,7,11,4,15,2,3,0,'2026-11-10 14:00:00',1)
                    """);
            db.execute("""
                    INSERT INTO crm_commission_v3_ledger VALUES
                      (7,11,3,'2026-11','HOLD_UNPAID','2026-11-10'),
                      (7,11,4,'2026-11','CUSTOMER_PAID','2026-11-10')
                    """);
            var calendar = new MktV3CalendarAndTaxOrchestrator(null, null, null, null, null, null, null);
            ReflectionTestUtils.setField(calendar, "jdbc", db);
            calendar.captureMonthlyBillDisputes(YearMonth.of(2026, 11));
            calendar.captureMonthlyBillDisputes(YearMonth.of(2026, 11));
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM crm_settlement_dispute WHERE source_bill_id=5 AND disputed_orders=1", Integer.class));

            var accrual = new MktV3DailyAccrualService(null, null, null, null);
            ReflectionTestUtils.setField(accrual, "jdbc", db);
            accrual.captureRefundForReview(2L, "REFUND-1");
            accrual.captureRefundForReview(2L, "REFUND-RETRY");
            assertEquals("REFUND-1", db.queryForObject("SELECT event_id FROM crm_commission_v3_refund_review WHERE referral_order_id=2", String.class));
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM crm_commission_v3_refund_review", Integer.class));

            db.execute("""
                    ALTER TABLE crm_service_fee_bill ADD amount DECIMAL(18,2), ADD received_at DATETIME,
                      ADD receipt_no VARCHAR(64), ADD receipt_proof VARCHAR(128)
                    """);
            db.execute("ALTER TABLE crm_service_fee_bill_line ADD source_type INT DEFAULT 2");
            db.execute("INSERT INTO crm_service_fee_bill VALUES(6,7,4,11,0,4,'2026-11-01','2026-11-30',NULL,23.00,NOW(),'R6',NULL)");
            db.execute("INSERT INTO crm_service_fee_bill_line VALUES(6,7,0,2,23.00,2)");
            var order = new com.zhyq.park.marketing.entity.MktReferralOrder();
            order.setId(2L);
            order.setSourceId(11L);
            order.setTenantId(7L);
            order.setWarehouseId(4L);
            LocalDate shipped = LocalDate.of(2026, 11, 10);
            assertFalse(accrual.refundHasCollectedSource(order, shipped));
            db.execute("UPDATE crm_service_fee_bill SET receipt_proof='file:9' WHERE id=6");
            assertTrue(accrual.refundHasCollectedSource(order, shipped));
        } finally {
            source.destroy();
        }
    }
}
