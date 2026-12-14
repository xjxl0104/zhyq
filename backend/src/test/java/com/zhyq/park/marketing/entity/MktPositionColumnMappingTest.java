package com.zhyq.park.marketing.entity;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 实体字段到表列名的守卫：带数字的字段名按默认驼峰规则会转成 promote_orders90d，而迁移脚本里的列是 promote_orders_90d。 */
class MktPositionColumnMappingTest {
    @Test
    @DisplayName("MktPosition 的每个字段都对应 crm_position 在 V177 之后的真实列名")
    void everyFieldMapsToARealColumn() {
        TableInfo info = tableInfo(MktPosition.class);
        assertEquals("crm_position", info.getTableName());
        Set<String> columns = info.getFieldList().stream().map(f -> f.getColumn()).collect(Collectors.toSet());
        columns.add(info.getKeyColumn());
        assertTrue(columns.contains("promote_orders_90d"), "promoteOrders90d 必须映射到 promote_orders_90d");
        assertEquals(Set.of("id", "tenant_id", "create_by", "create_time", "update_by", "update_time", "version", "deleted",
                        "code", "name", "sort", "share_pct", "share_min_pct", "lock_cap", "promote_amount", "promote_orders",
                        "promote_clients", "promote_orders_90d", "auto_promote_enabled", "default_commission_rate",
                        "default_per_order_amount", "team_counted", "demote_enabled", "status", "project_id"),
                columns);
    }

    private static TableInfo tableInfo(Class<?> entity) {
        return TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
    }
}
