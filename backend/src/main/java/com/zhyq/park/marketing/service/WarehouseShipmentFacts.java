package com.zhyq.park.marketing.service;

import com.zhyq.park.common.config.MyMetaObjectHandler;
import com.zhyq.park.marketing.entity.MktWarehouse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.util.Map;

/** Physical outbound tickets are independent of partner commission eligibility. */
@Service
@RequiredArgsConstructor
public class WarehouseShipmentFacts {
    private final NamedParameterJdbcTemplate jdbc;

    private static String facts(boolean oneWarehouse) {
        String snapshotScope = oneWarehouse ? " AND v.warehouse_id=:warehouseId " : "";
        String orderScope = oneWarehouse ? " AND COALESCE(o.warehouse_id,c.warehouse_id)=:warehouseId " : "";
        return """
            WITH daily_sources AS (
                SELECT v.warehouse_id,v.customer_id,v.stat_date AS ship_day,SUM(v.consign_num) AS snapshot_volume, 0 AS order_volume
                FROM crm_yunshan_daily_volume v
                WHERE v.tenant_id=:tenantId AND v.deleted=0 AND v.consign_num>=0
                  AND v.stat_date>=:startDate AND v.stat_date<:endExclusive
            """ + snapshotScope + """
                GROUP BY v.warehouse_id,v.customer_id,v.stat_date
                UNION ALL
                SELECT COALESCE(o.warehouse_id,c.warehouse_id),o.customer_id,DATE(o.event_time),
                       NULL,SUM(GREATEST(COALESCE(o.commission_order_count,1),0))
                FROM crm_referral_order o
                LEFT JOIN crm_service_contract c ON c.id=o.source_id AND c.customer_id=o.customer_id
                  AND c.tenant_id=o.tenant_id AND c.deleted=0
                WHERE o.tenant_id=:tenantId AND o.deleted=0 AND o.source_type=2 AND o.status=2
                  AND COALESCE(o.source_no,'') NOT LIKE 'YS-%'
                  AND o.event_time>=:startDate AND o.event_time<:endExclusive
            """ + orderScope + """
                GROUP BY COALESCE(o.warehouse_id,c.warehouse_id),o.customer_id,DATE(o.event_time)
            ), facts AS (
                SELECT warehouse_id,customer_id,ship_day,COALESCE(MAX(snapshot_volume),SUM(order_volume)) AS volume
                FROM daily_sources GROUP BY warehouse_id,customer_id,ship_day
            )
            """;
    }

    public record FirstMonthVolume(LocalDate firstDay, long tickets) {}

    private record ContractWindow(long warehouseId, LocalDate start, LocalDate end) {}
    private record VerifiedWarehouseDay(LocalDate date, long warehouse) {}

    public FirstMonthVolume firstVerifiedMonth(Long tenant, Long customerId, Long contractId,
                                               LocalDate qualifiedFrom, LocalDate today) {
        var params = new MapSqlParameterSource().addValue("tenantId", tenant).addValue("customerId", customerId)
                .addValue("contractId", contractId).addValue("startDate", qualifiedFrom.toString())
                .addValue("endExclusive", today.toString());
        ContractWindow contract = jdbc.query("""
                SELECT warehouse_id,start_date,end_date FROM crm_service_contract
                WHERE id=:contractId AND tenant_id=:tenantId AND customer_id=:customerId AND deleted=0
                """, params, rs -> rs.next() ? new ContractWindow(
                rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getDate(3).toLocalDate()) : null);
        if (contract == null) return null;
        var expansion = jdbc.query("""
                SELECT warehouse_id,effective_at FROM crm_contract_sub_warehouse
                WHERE tenant_id=:tenantId AND contract_id=:contractId AND sub_status='ACTIVE' AND low_price_approved=1
                """, params, rs -> {
            Map<Long, java.time.LocalDateTime> dates = new java.util.HashMap<>();
            while (rs.next()) dates.put(rs.getLong(1), rs.getTimestamp(2).toLocalDateTime());
            return dates;
        });
        Map<VerifiedWarehouseDay, Long> volumes = new java.util.HashMap<>();
        jdbc.query("""
                SELECT CAST(event_time AS DATE) AS ship_day,COALESCE(warehouse_id,:primaryWarehouse) AS shipping_warehouse,
                       SUM(GREATEST(COALESCE(commission_order_count,1),0))
                FROM crm_referral_order
                WHERE tenant_id=:tenantId AND customer_id=:customerId AND source_id=:contractId
                  AND deleted=0 AND source_type=2 AND status=2 AND COALESCE(source_no,'') NOT LIKE 'YS-%'
                  AND NULLIF(TRIM(logistics_no),'') IS NOT NULL
                  AND event_time>=:shipFrom AND event_time<:shipUntil
                GROUP BY ship_day,shipping_warehouse
                """, params.addValue("primaryWarehouse", contract.warehouseId())
                .addValue("shipFrom", qualifiedFrom.atStartOfDay()).addValue("shipUntil", today.atStartOfDay()),
                rs -> { volumes.put(new VerifiedWarehouseDay(rs.getDate(1).toLocalDate(), rs.getLong(2)), rs.getLong(3)); });
        jdbc.query("""
                SELECT stat_date,warehouse_id,SUM(consign_num)
                FROM crm_yunshan_daily_volume
                WHERE tenant_id=:tenantId AND customer_id=:customerId AND deleted=0 AND consign_num>=0
                  AND stat_date>=:qualifiedFrom AND stat_date<:today
                GROUP BY stat_date,warehouse_id
                """, params.addValue("qualifiedFrom", qualifiedFrom).addValue("today", today),
                rs -> { volumes.put(new VerifiedWarehouseDay(rs.getDate(1).toLocalDate(), rs.getLong(2)), rs.getLong(3)); });
        Map<LocalDate, Long> daily = new java.util.TreeMap<>();
        volumes.forEach((day, count) -> {
            if (count <= 0 || day.date().isBefore(contract.start()) || day.date().isAfter(contract.end())) return;
            var effective = expansion.get(day.warehouse());
            if (day.warehouse() == contract.warehouseId() || (effective != null && !effective.isAfter(day.date().atStartOfDay()))) {
                daily.merge(day.date(), count, Math::addExact);
            }
        });
        if (daily.isEmpty()) return null;
        var first = daily.keySet().iterator().next();
        long count = daily.entrySet().stream().filter(e -> e.getKey().isBefore(first.plusDays(30)))
                .mapToLong(Map.Entry::getValue).reduce(0L, Math::addExact);
        return new FirstMonthVolume(first, count);
    }

    static String overviewSql() {
        return facts(false) + """
            SELECT f.warehouse_id AS warehouseId,f.customer_id,SUM(f.volume) AS volume
            FROM facts f
            JOIN crm_customer cu ON cu.id=f.customer_id AND cu.tenant_id=:tenantId AND cu.deleted=0
            JOIN crm_warehouse w ON w.id=f.warehouse_id AND w.tenant_id=:tenantId AND w.deleted=0
            GROUP BY f.warehouse_id,f.customer_id
            """;
    }

    public Map<String,Object> month(MktWarehouse warehouse, Long salespersonId, LocalDate today) {
        var params = new MapSqlParameterSource()
                .addValue("tenantId", warehouse.getTenantId()==null ? MyMetaObjectHandler.DEFAULT_TENANT_ID : warehouse.getTenantId())
                .addValue("warehouseId",warehouse.getId()).addValue("today",today.toString())
                .addValue("startDate",today.withDayOfMonth(1).toString()).addValue("endExclusive",today.plusDays(1).toString());
        String scope = "";
        if (warehouse.getProjectId()!=null) {
            scope += " AND cu.project_id=:projectId";
            params.addValue("projectId",warehouse.getProjectId());
        }
        if (salespersonId!=null) {
            scope += " AND cu.assigned_warehouse_id=:warehouseId AND cu.warehouse_salesperson_id=:salespersonId";
            params.addValue("salespersonId",salespersonId);
        }
        return jdbc.queryForMap(facts(true) + """
            SELECT COALESCE(SUM(CASE WHEN f.ship_day=:today THEN f.volume ELSE 0 END),0) AS todayOrders,
                   COALESCE(SUM(f.volume),0) AS monthOrders
            FROM facts f JOIN crm_customer cu ON cu.id=f.customer_id AND cu.deleted=0 AND cu.tenant_id=:tenantId
            WHERE f.warehouse_id=:warehouseId
            """ + scope, params);
    }
}
