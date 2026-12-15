package com.zhyq.park.common;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全部带 {@code @TableName} 的实体，逐个字段与测试库（13326 端口 warehouse_http_it）里的表列比对。
 * 来源：2026-12-14 线上职级接口 500，实体字段 promoteOrders90d 默认映射成 promote_orders90d，而库里是 promote_orders_90d。
 * 测试库需事先载入完整表结构：迁移脚本无法在空库从头执行（V90 与 V144 对排序规则的要求相反），
 * 用 mysqldump --no-data 从已上线库导出结构（不含数据，忽略 flyway_schema_history）后导入即可。
 */
@EnabledIfEnvironmentVariable(named = "QUOTE_IT_MYSQL_USER", matches = ".+")
class EntityColumnSchemaMysqlTest {
    @Test
    @DisplayName("每个实体字段映射的列名都真实存在于数据库的表里")
    void everyEntityColumnExistsInSchema() {
        var dataSource = new SingleConnectionDataSource(
                "jdbc:mysql://127.0.0.1:13326/warehouse_http_it?serverTimezone=Asia/Shanghai",
                System.getenv("QUOTE_IT_MYSQL_USER"), System.getenv("QUOTE_IT_MYSQL_PASSWORD"), true);
        var jdbc = new JdbcTemplate(dataSource);

        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(TableName.class));
        List<String> problems = new ArrayList<>();
        int checked = 0;
        for (BeanDefinition definition : scanner.findCandidateComponents("com.zhyq.park")) {
            Class<?> entity;
            try {
                entity = Class.forName(definition.getBeanClassName());
            } catch (ClassNotFoundException missing) {
                problems.add("实体类无法加载: " + definition.getBeanClassName());
                continue;
            }
            TableInfo info;
            try {
                info = TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
            } catch (RuntimeException mappingFailure) {
                problems.add(entity.getName() + " -> 实体无法解析: " + mappingFailure);
                continue;
            }
            if (info == null) {
                problems.add(entity.getName() + " -> 实体没有映射到任何表");
                continue;
            }
            Set<String> expected = info.getFieldList().stream().map(f -> f.getColumn()).collect(Collectors.toCollection(TreeSet::new));
            if (info.getKeyColumn() != null) expected.add(info.getKeyColumn());
            Set<String> actual = new TreeSet<>(jdbc.queryForList(
                    "SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=?",
                    String.class, info.getTableName()));
            if (actual.isEmpty()) {
                problems.add(entity.getName() + " -> 表不存在: " + info.getTableName());
                continue;
            }
            Set<String> missingColumns = new TreeSet<>(expected);
            missingColumns.removeAll(actual);
            if (!missingColumns.isEmpty()) {
                problems.add(entity.getName() + " -> " + info.getTableName() + " 缺少列: " + missingColumns);
            }
            checked++;
        }
        assertTrue(checked > 100, "应检查到全部实体，实际 " + checked);
        assertTrue(problems.isEmpty(), () -> "实体字段与数据库列不一致:\n" + String.join("\n", problems));
    }
}
