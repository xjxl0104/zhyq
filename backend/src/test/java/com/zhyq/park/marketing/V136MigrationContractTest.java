package com.zhyq.park.marketing;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V136 云仓平台标准体系 P0 迁移契约单测：零 ALTER 存量核心表、统一排序规则、C1~C5 标准模板预置校验。
 */
class V136MigrationContractTest {

    private static final String V136 = "/db/migration/V152__cloud_warehouse_standards_p0.sql";

    @Test
    void v136CreatesExtensionSnapshotTablesWithoutAlteringLegacyTables() throws Exception {
        String sql = read(V136);
        assertFalse(sql.toUpperCase().contains("ALTER TABLE "), "V152 禁止 ALTER 存量大表，确保镜像回退零风险");
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS crm_quote_rate_card_version"));
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS crm_contract_std_snapshot"));
        assertTrue(sql.contains("COLLATE=utf8mb4_general_ci"));
    }

    @Test
    void v136SeedsAllFiveStandardContractTemplatesWithValidNamesAndJsonVariables() throws Exception {
        String sql = read(V136);
        for (String name : List.of(
                "'C1-园区云仓仓配一体化服务主合同-V1'",
                "'C2-加盟云仓合作与背靠背履约主协议-V1'",
                "'C3-过渡期三方资金监管代收补充协议-V1'",
                "'C4-外部招商推广服务合作协议-V1'",
                "'C5-标准报价确认及换仓调价补充单-V1'")) {
            assertTrue(name.length() - 2 <= 64, "模板名称须 <= VARCHAR(64): " + name);
            assertTrue(sql.contains(name), "缺少标准合同模板预置: " + name);
        }
        assertTrue(sql.contains("JSON_ARRAY("), "crm_contract_template.variables 须插入合法 JSON 数组");
    }

    private static String read(String resourcePath) throws Exception {
        try (InputStream in = V136MigrationContractTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "迁移脚本不存在: " + resourcePath);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
