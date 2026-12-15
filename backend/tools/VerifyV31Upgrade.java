import java.sql.*;
import org.flywaydb.core.Flyway;

/** Synthetic rehearsal. BootstrapEmptyMysql refuses any pre-existing schema. */
public final class VerifyV31Upgrade {
    private static void expect(Statement sql, String query, String expected) throws SQLException {
        try (ResultSet rs = sql.executeQuery(query)) {
            if (!rs.next() || !expected.equals(rs.getString(1))) throw new AssertionError(query);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !args[1].startsWith("qa_v31_"))
            throw new IllegalArgumentException("Use a fresh qa_v31_ schema");
        String url = BootstrapEmptyMysql.create(args, "179");
        String user = System.getenv("BOOTSTRAP_USER"), password = System.getenv("BOOTSTRAP_PASSWORD");
        try (Connection c = DriverManager.getConnection(url, user, password);
             Statement sql = c.createStatement()) {
            expect(sql, "SELECT SUM(total_fixed_pay) > 0 FROM crm_direct_grade_rule", "1");
            sql.executeUpdate("""
                    INSERT INTO crm_contract_sub_warehouse
                    (contract_id,warehouse_id,p0_promoter_id,std_price_snapshot,deal_price)
                    VALUES (1,1,1,3.1000,3.5555),(1,2,1,3.1000,3.1000),(1,3,1,3.1000,3.0000)
                    """);
            Flyway upgrade = Flyway.configure().dataSource(url, user, password)
                    .locations("filesystem:src/main/resources/db/migration").target("182").load();
            if (upgrade.migrate().migrationsExecuted != 3) throw new AssertionError("Expected V180–182");
            upgrade.validate();
            if (upgrade.migrate().migrationsExecuted != 0) throw new AssertionError("Unexpected replay");
            expect(sql, "SELECT GROUP_CONCAT(fixed_delta ORDER BY warehouse_id) FROM crm_contract_sub_warehouse WHERE contract_id=1",
                    "0.4555,0.0000,0.0000");
            expect(sql, "SELECT GROUP_CONCAT(stage_code ORDER BY stage_code) FROM crm_action_piece_rule WHERE tenant_id=1",
                    "S1,S2,S3,S4,S5,S6");
            expect(sql, "SELECT GROUP_CONCAT(stage_code) FROM crm_action_piece_rule WHERE tenant_id=1 AND require_lbs_500m=1", "S3");
            expect(sql, "SELECT COUNT(*) FROM crm_direct_grade_rule WHERE base_pay=0 AND kpi_base_pay=0 AND total_fixed_pay=0", "10");
            System.out.println("VERIFIED synthetic V179 to V182, including zeroing of 10 grade rules");
        }
    }
}
