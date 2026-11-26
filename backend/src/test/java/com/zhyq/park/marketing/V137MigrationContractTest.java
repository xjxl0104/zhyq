package com.zhyq.park.marketing;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V137 SQL 迁移合规守卫测试（遵循 schema-migration 安全变更防线）：
 * 1. 纯新增 4 张扩展与预付水池台账表，零 ALTER / DROP / TRUNCATE 存量核心表；
 * 2. 统一使用 utf8mb4_unicode_ci 与本仓既有迁移保持 100% 字符集/排序规则一致；
 * 3. 资金池流水强制具备 uk_prepay_tx_no 唯一业务幂等键。
 */
class V137MigrationContractTest {

    @Test
    void v137MigrationFollowsAdditiveZeroAlterAndIdempotencyRules() throws Exception {
        Path sqlPath = Path.of("src/main/resources/db/migration/V137__erp_v12_snapshot_settlement_and_prepay_pool.sql");
        if (!Files.exists(sqlPath)) {
            sqlPath = Path.of("backend/src/main/resources/db/migration/V137__erp_v12_snapshot_settlement_and_prepay_pool.sql");
        }
        assertThat(Files.exists(sqlPath)).isTrue();
        String sql = Files.readString(sqlPath, StandardCharsets.UTF_8);
        String strippedComments = sql.replaceAll("(?m)^\\s*--.*$", "");
        String upper = strippedComments.toUpperCase(Locale.ROOT);

        assertThat(upper).contains(
                "CREATE TABLE IF NOT EXISTS CRM_ERP_SHIPMENT_EXT",
                "CREATE TABLE IF NOT EXISTS CRM_WAREHOUSE_PALLET_DAILY",
                "CREATE TABLE IF NOT EXISTS CRM_CUSTOMER_PREPAY_ACCOUNT",
                "CREATE TABLE IF NOT EXISTS CRM_CUSTOMER_PREPAY_LEDGER",
                "UNIQUE KEY UK_PREPAY_TX_NO",
                "UNIQUE KEY UK_WH_CUST_PALLET_DAY",
                "UNIQUE KEY UK_ERP_EXT_WH_ORDER"
        );
        assertThat(upper).doesNotContain("ALTER TABLE", "DROP TABLE", "TRUNCATE TABLE");
        assertThat(sql).contains("utf8mb4_unicode_ci");
    }
}
