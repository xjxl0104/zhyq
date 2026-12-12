import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.Set;
import org.flywaydb.core.Flyway;

/** Offline bootstrap for a new, unserved local MySQL 8 schema only. */
public final class BootstrapEmptyMysql {
    private static Flyway flyway(String url, String user, String password, String target) {
        return Flyway.configure().dataSource(url, user, password)
                .locations("filesystem:src/main/resources/db/migration")
                .cleanDisabled(true).baselineOnMigrate(false).target(target).load();
    }

    public static void main(String[] args) throws Exception {
        create(args, "latest");
    }

    static String create(String[] args, String target) throws Exception {
        if (!Files.isRegularFile(Path.of("src/main/resources/db/migration/V182__v31_zero_base_direct_grade_rule.sql")))
            throw new IllegalStateException("Run from backend with the complete migration directory");
        if (args.length != 3 || !args[0].matches("[1-9][0-9]{0,4}")
                || Integer.parseInt(args[0]) > 65535 || !args[1].matches("[a-z][a-z0-9_]{0,63}")
                || !Set.of("utf8mb4_general_ci", "utf8mb4_unicode_ci", "utf8mb4_0900_ai_ci").contains(args[2])) {
            throw new IllegalArgumentException("Expected local port, NEW schema name, utf8mb4 collation");
        }
        String user = System.getenv("BOOTSTRAP_USER"), password = System.getenv("BOOTSTRAP_PASSWORD");
        if (user == null || user.isBlank() || password == null || password.isBlank())
            throw new IllegalArgumentException("Provide BOOTSTRAP_USER and BOOTSTRAP_PASSWORD");
        String base = "jdbc:mysql://127.0.0.1:" + args[0] + "/";
        String schema = args[1], quoted = "`" + schema + "`", normal = args[2];
        String url = base + schema;
        try (Connection c = DriverManager.getConnection(base, user, password);
             Statement sql = c.createStatement()) {
            if (!c.getMetaData().getDatabaseProductVersion().startsWith("8.0."))
                throw new IllegalStateException("Requires MySQL 8.0");
            // No IF NOT EXISTS. An existing database, even an empty one, must never be touched.
            sql.execute("CREATE DATABASE " + quoted + " CHARACTER SET utf8mb4 COLLATE " + normal);
            String alter = "ALTER DATABASE " + quoted + " CHARACTER SET utf8mb4 COLLATE ";
            // V144 compares V3 tenant names and V4 codes with V136's explicit general_ci.
            // V90 uses DEFAULT CHARSET=utf8mb4, whose collation depends on the server.
            String erp;
            try (ResultSet rs = sql.executeQuery("SELECT @@default_collation_for_utf8mb4")) {
                rs.next();
                erp = rs.getString(1);
            }
            if (!Set.of("utf8mb4_general_ci", "utf8mb4_0900_ai_ci").contains(erp))
                throw new IllegalStateException("Unexpected utf8mb4 default");
            flyway(url, user, password, "2").migrate();
            try {
                sql.execute(alter + "utf8mb4_general_ci");
                flyway(url, user, password, "4").migrate();
                sql.execute(alter + normal);
                flyway(url, user, password, "60").migrate();
                sql.execute(alter + erp);
                flyway(url, user, password, "61").migrate();
            } finally {
                sql.execute(alter + normal);
            }
            Flyway all = flyway(url, user, password, target);
            all.migrate();
            all.validate();
            if (all.migrate().migrationsExecuted != 0) throw new IllegalStateException("Unexpected pending migrations");
            System.out.println("VERIFIED " + schema + " version=" + all.info().current().getVersion());
            return url;
        }
    }
}
