package com.zhyq.park.system;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集包账号并入用户管理：迁移只能收起原「园区生态 → 集包账号」入口，
 * 不能删数据、不能动授权关系、不能停用 ops:jibao-account:manage，更不能顺带授予 system:user:*。
 */
class V203MigrationContractTest {

    private static final String FILE = "/db/migration/V203__jibao_account_into_user_management.sql";

    @Test
    void onlyUpdatesMenuMetadataAndNeverTouchesGrants() throws Exception {
        String sql = statements();
        assertFalse(sql.contains("delete "), "不应删除任何数据");
        assertFalse(sql.contains("insert "), "不应新增菜单或授权");
        assertFalse(sql.contains("sys_role_menu"), "不应改动角色授权");
        assertFalse(sql.contains("sys_user_menu"), "不应改动用户直接授权（林总的权限要保留）");
        assertFalse(sql.contains("system:user:"), "不应涉及用户管理接口权限");
    }

    @Test
    void retiresOnlyTheOldPageRowLikeV81() throws Exception {
        List<String> updates = Arrays.stream(statements().split(";"))
                .map(String::trim).filter(s -> s.startsWith("update ")).toList();
        assertEquals(2, updates.size(), updates.toString());

        String reparent = updates.get(0);
        assertTrue(reparent.contains("set parent_id = @user_menu_id"), reparent);
        assertTrue(reparent.contains("perm = 'ops:jibao-account:manage'"), reparent);
        assertFalse(reparent.contains("status"), "权限行必须保持启用: " + reparent);

        String retire = updates.get(1);
        assertTrue(retire.contains("set visible = 0, status = 0"), retire);
        assertTrue(retire.contains("type = 2"), "只停用页面行: " + retire);
        assertTrue(retire.contains("= 'ops/jibao-account'"), retire);
        assertTrue(retire.contains("(perm is null or perm = '')"), "不能波及带 perm 的权限行: " + retire);
    }

    /** 去掉注释、压缩空白、转小写，方便按语句断言。 */
    private static String statements() throws Exception {
        try (InputStream in = V203MigrationContractTest.class.getResourceAsStream(FILE)) {
            assertNotNull(in, "缺少迁移 " + FILE);
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return raw.replaceAll("(?m)--.*$", " ").replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        }
    }
}
