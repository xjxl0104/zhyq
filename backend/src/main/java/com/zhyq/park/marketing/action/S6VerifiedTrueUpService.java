package com.zhyq.park.marketing.action;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.quote.QuoteProjectAccess;
import com.zhyq.park.marketing.service.WarehouseShipmentFacts;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class S6VerifiedTrueUpService {
    private final CustomerMapper customers;
    private final JdbcTemplate jdbc;
    private final WarehouseShipmentFacts shipments;
    private final ActionPieceworkService actions;
    private final org.springframework.transaction.support.TransactionTemplate transactions;

    private record EligibleContract(Long id, LocalDate qualifiedFrom) {}
    private record Candidate(Long customer, Long promoter) {}

    @Transactional
    public Map<String, Object> trigger(Long customerId, Long promoterId) {
        var customer = customers.selectForUpdate(customerId);
        if (customer == null) throw new BizException(404, "客户不存在");
        long tenant = QuoteProjectAccess.requireTenant(jdbc, customer.getProjectId());
        if (!Objects.equals(tenant, customer.getTenantId())) throw new BizException(403, "无权处理该客户的首月补差");
        return qualifyLockedCustomer(customer, promoterId, LocalDate.now(ZoneId.of("Asia/Shanghai")));
    }

    public Map<String, Integer> runScheduled(LocalDate today) {
        var candidates = jdbc.query("""
                SELECT DISTINCT c.customer_id,c.partner_id
                FROM crm_service_contract c
                JOIN crm_promoter_track_ext p ON p.promoter_id=c.partner_id AND p.tenant_id=c.tenant_id
                WHERE c.deleted=0 AND c.sign_mode=1 AND c.status IN (4,5,6,7)
                  AND c.start_date<=? AND c.effective_at<? AND p.staff_track IN ('INT_D','INT_M')
                  AND NOT EXISTS (SELECT 1 FROM crm_action_record r WHERE r.tenant_id=c.tenant_id
                    AND r.customer_id=c.customer_id AND r.stage_code='S6')
                """, (rs, i) -> new Candidate(rs.getLong(1), rs.getLong(2)),
                today.minusDays(30), today.minusDays(29).atStartOfDay());
        int recorded = 0;
        int pending = 0;
        for (var candidate : candidates) {
            try {
                boolean created = Boolean.TRUE.equals(transactions.execute(status -> {
                    var customer = customers.selectForUpdate(candidate.customer());
                    if (customer == null) return false;
                    var result = qualifyLockedCustomer(customer, candidate.promoter(), today);
                    return Boolean.TRUE.equals(result.get("qualified")) && !Boolean.TRUE.equals(result.get("alreadyRecorded"));
                }));
                if (created) recorded++;
                else pending++;
            } catch (BizException ex) {
                pending++;
            }
        }
        return Map.of("candidates", candidates.size(), "recorded", recorded, "pending", pending);
    }

    private Map<String, Object> qualifyLockedCustomer(com.zhyq.park.crm.entity.Customer customer, Long promoterId,
                                                       LocalDate today) {
        Long customerId = customer.getId();
        Long tenant = customer.getTenantId();
        if (tenant == null) throw new BizException(409, "客户未登记所属运营主体");
        var matches = jdbc.query("""
                SELECT c.id, GREATEST(c.start_date, DATE(c.signed_at), DATE(c.effective_at)) AS qualified_from
                FROM crm_service_contract c
                JOIN crm_promoter_track_ext p ON p.promoter_id=c.partner_id AND p.tenant_id=c.tenant_id
                JOIN crm_warehouse_dispatch_ext x ON x.warehouse_id=c.warehouse_id AND x.tenant_id=c.tenant_id
                WHERE c.customer_id=? AND c.tenant_id=? AND c.project_id=? AND c.partner_id=?
                  AND c.sign_mode=1 AND c.status IN (4,5,6,7) AND c.deleted=0 AND c.deposit>0
                  AND c.signed_at IS NOT NULL AND c.effective_at IS NOT NULL AND c.start_date IS NOT NULL
                  AND p.staff_track IN ('INT_D','INT_M') AND x.erp_passed_4gates=1
                  AND (
                    (c.deposit_paid_at IS NOT NULL AND c.deposit_paid_amount>=c.deposit)
                    OR EXISTS (
                      SELECT 1 FROM fin_bill b WHERE b.contract_id=c.id AND b.tenant_id=c.tenant_id
                        AND b.project_id=c.project_id AND b.deleted=0 AND b.source='mkt_service' AND b.direction=1
                        AND b.fee_type='保证金' AND b.billing_key=CONCAT('mkt_service:',c.id,':first')
                        AND b.status=5 AND b.amount=c.deposit AND b.paid_amount>=c.deposit
                    )
                  )
                ORDER BY qualified_from,c.id LIMIT 1
                """, (rs, i) -> new EligibleContract(rs.getLong(1), rs.getDate(2).toLocalDate()),
                customerId, tenant, customer.getProjectId(), promoterId);
        if (matches.isEmpty()) throw new BizException(409, "找不到该直营人员已缴保证金且完成 ERP 对接的园区主签合同");
        var contract = matches.get(0);
        var volume = shipments.firstVerifiedMonth(tenant, customerId, contract.id(), contract.qualifiedFrom(), today);
        if (volume == null || today.isBefore(volume.firstDay().plusDays(30))) {
            throw new BizException(409, "客户实际出库尚未满 30 天");
        }
        return actions.triggerS6FirstMonthTrueUp(customerId, promoterId, customer.getName(), customer.getPhone(),
                Math.toIntExact(volume.tickets() / 30), tenant, customer.getCreditCode(), customer.getBrandName());
    }
}
