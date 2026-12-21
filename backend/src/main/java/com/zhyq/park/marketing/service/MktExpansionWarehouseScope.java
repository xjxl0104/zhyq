package com.zhyq.park.marketing.service;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktServiceContract;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Contract and warehouse attribution shared by outbound intake and service-fee billing. */
@Service
@RequiredArgsConstructor
public class MktExpansionWarehouseScope {
    private final JdbcTemplate jdbc;

    public record Terms(Long contractId, BigDecimal dealPrice, LocalDateTime effectiveAt) {}

    public Terms resolveShipment(Long tenant, Long project, Long customer, Long warehouse, LocalDateTime shippedAt) {
        var matches = jdbc.query("""
                SELECT c.id,s.deal_price,s.effective_at
                FROM crm_service_contract c
                JOIN crm_contract_sub_warehouse s ON s.contract_id=c.id AND s.tenant_id=c.tenant_id
                JOIN crm_warehouse w ON w.id=s.warehouse_id AND w.tenant_id=c.tenant_id AND (w.project_id=c.project_id OR w.project_id IS NULL)
                WHERE c.tenant_id=? AND c.project_id=? AND c.customer_id=? AND s.warehouse_id=?
                  AND c.warehouse_id<>s.warehouse_id AND w.deleted=0 AND w.join_status=5
                  AND c.deleted=0 AND c.sign_mode=1 AND c.status IN (4,5,6,7)
                  AND c.start_date<=? AND c.end_date>=? AND c.signed_at<=? AND c.effective_at<=?
                  AND s.sub_status='ACTIVE' AND s.low_price_approved=1 AND s.effective_at<=?
                """, (rs, i) -> new Terms(rs.getLong("id"), rs.getBigDecimal("deal_price"),
                rs.getTimestamp("effective_at").toLocalDateTime()), tenant, project, customer, warehouse,
                shippedAt.toLocalDate(), shippedAt.toLocalDate(), shippedAt, shippedAt, shippedAt);
        if (matches.size() > 1) throw new BizException(409, "该客户在此仓有多份生效合同，请先核定出库归属");
        return matches.isEmpty() ? null : matches.get(0);
    }

    public LocalDateTime requireBillable(MktServiceContract contract, Long warehouse, LocalDate end) {
        var starts = jdbc.query("""
                SELECT s.effective_at FROM crm_contract_sub_warehouse s
                JOIN crm_warehouse w ON w.id=s.warehouse_id AND w.tenant_id=s.tenant_id
                WHERE s.tenant_id=? AND s.contract_id=? AND s.warehouse_id=? AND (w.project_id=? OR w.project_id IS NULL) AND w.deleted=0
                  AND s.sub_status='ACTIVE' AND s.low_price_approved=1 AND s.effective_at<?
                """, (rs, i) -> rs.getTimestamp(1).toLocalDateTime(), contract.getTenantId(), contract.getId(),
                warehouse, contract.getProjectId(), end.plusDays(1).atStartOfDay());
        if (starts.size() != 1) throw new BizException(409, "该仓没有账期内生效且已审批的分仓合同");
        return starts.get(0);
    }

    public List<Map<String, Object>> listBillingWarehouses(MktServiceContract contract) {
        return jdbc.queryForList("""
                SELECT w.id AS id, w.name AS name FROM crm_warehouse w
                WHERE w.tenant_id=? AND (w.project_id=? OR w.project_id IS NULL) AND w.deleted=0 AND
                  (w.id=? OR EXISTS (SELECT 1 FROM crm_contract_sub_warehouse s
                        WHERE s.tenant_id=w.tenant_id AND s.warehouse_id=w.id AND s.contract_id=?
                          AND s.sub_status='ACTIVE' AND s.low_price_approved=1 AND s.effective_at<=CURRENT_TIMESTAMP))
                ORDER BY CASE WHEN w.id=? THEN 0 ELSE 1 END, w.name
                """, contract.getTenantId(), contract.getProjectId(), contract.getWarehouseId(), contract.getId(), contract.getWarehouseId());
    }
}
