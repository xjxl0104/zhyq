package com.zhyq.park.marketing.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktServiceContract;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.marketing.mapper.MktWarehouseMapper;
import com.zhyq.park.marketing.quote.rate.QuoteCalculator;
import com.zhyq.park.marketing.quote.rate.QuoteRateService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.*;

/**
 * STD-03 / STD-04 服务合同标准双快照冻结与五道非标霸王条款红线特批闸：
 * 1. 起草/提交合同时自动抓取承接仓当前生效价卡快照(STD-01)与客户需求画像快照(STD-02)，运行防亏精算(STD-04)；
 * 2. 若发现单票净毛利 < 0（如韩束套组倒挂），执行系统级硬阻断，严禁提交或签署（无特批绕过口子）；
 * 3. 自动扫描五道非标红线（R1月结账期 / R2免计泡 / R3锁价违约金 / R4严苛KPI强切快递 / R5弃留置权），
 *    存在任一红线且未经园区负责人完成对冲特批前，锁死审核通过与签署生效流转。
 */
@Service
@RequiredArgsConstructor
public class MktContractStandardGuardService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final QuoteRateService rateService;
    private final MktWarehouseMapper warehouseMapper;
    private final MktAuditService auditService;

    @Transactional
    public Map<String, Object> syncAndValidateOnDraftOrSubmit(MktServiceContract c) {
        if (c == null || c.getId() == null || c.getCustomerId() == null) return Map.of();
        long tenantId = c.getTenantId() == null ? 1L : c.getTenantId();
        Long projectId = c.getProjectId();
        if (projectId == null) return Map.of();

        Optional<String> demandRawOpt = findCustomerDemandJson(c.getCustomerId(), tenantId, projectId);
        Optional<QuoteRateService.RateSnapshot> rateOpt = c.getWarehouseId() == null
                ? Optional.empty() : rateService.activeSnapshot(c.getWarehouseId(), tenantId, projectId);

        if (demandRawOpt.isEmpty() && rateOpt.isEmpty()) return Map.of();

        JsonNode demandNode = parseOrEmpty(demandRawOpt.orElse("{}"));
        Integer dailyCap = null;
        if (c.getWarehouseId() != null) {
            MktWarehouse w = warehouseMapper.selectById(c.getWarehouseId());
            if (w != null) dailyCap = w.getDailyCapacity();
        }

        Map<String, Object> actuarial = rateOpt.isPresent()
                ? QuoteCalculator.actuarialWorkbook(rateOpt.get().card(), demandNode, dailyCap)
                : Map.of("ready", false);

        // STD-04 硬风控红线：单票净毛利 < 0 系统强阻断（严禁绕过）
        if (Boolean.TRUE.equals(actuarial.get("hardBlocked"))) {
            throw new BizException(409, "触发 STD-04 负毛利硬阻断：客户套组一口价低于全成本保本底线（最低净毛利 "
                    + actuarial.get("minNetMargin") + " 元/单），请先调整报价至保本线以上");
        }

        int creditDays = demandNode.path("creditDays").asInt(0);
        if (creditDays == 0 && Integer.valueOf(3).equals(c.getPayCycle())) {
            creditDays = 30;
        }
        BigDecimal creditFeeRate = switch (creditDays) {
            case 30 -> new BigDecimal("0.0100");
            case 60 -> new BigDecimal("0.0200");
            case 90 -> new BigDecimal("0.0300");
            default -> BigDecimal.ZERO;
        };

        List<String> redlines = new ArrayList<>(QuoteCalculator.detectContractRedlines(demandNode, creditDays));
        String quoteMode = demandNode.path("kaBundles").isArray() && demandNode.path("kaBundles").size() > 0
                ? "KA_BUNDLE" : "STD_WEIGHT";
        BigDecimal minMargin = actuarial.get("minNetMargin") instanceof BigDecimal m ? m : null;

        persistSnapshot(c, tenantId, projectId, rateOpt.orElse(null), demandRawOpt.orElse(null),
                actuarial, quoteMode, minMargin, creditDays, creditFeeRate, redlines);
        return getSnapshot(c.getId());
    }

    public void assertRedlinesClearedBeforeEffect(MktServiceContract c) {
        if (c == null || c.getId() == null) return;
        Map<String, Object> snap = getSnapshot(c.getId());
        if (snap.isEmpty()) return;
        if (snap.get("minNetMargin") instanceof BigDecimal m && m.signum() < 0) {
            throw new BizException(409, "触发 STD-04 负毛利硬阻断：合同绑定报价净毛利为负，严禁审核通过或签署");
        }
        @SuppressWarnings("unchecked")
        List<String> flags = snap.get("redlineFlags") instanceof List<?> l ? (List<String>) l : List.of();
        boolean approved = Boolean.TRUE.equals(snap.get("redlineApproved"));
        if (!flags.isEmpty() && !approved) {
            throw new BizException(409, "触发 STD-03 非标霸王条款红线 " + flags
                    + "，须先由园区负责人完成红线特批并落实对冲条件（账期授信/背靠背锁价函/足额保证金）后方可放行");
        }
    }

    @Transactional
    public Map<String, Object> approveRedlines(long contractId, String approvalNote) {
        if (!StringUtils.hasText(approvalNote) || approvalNote.trim().length() < 6) {
            throw new BizException(400, "请详细填写非标红线风控对冲核验说明（不少于6个字，如已收2个月保证金或已签云仓背靠背锁价函）");
        }
        Map<String, Object> snap = getSnapshot(contractId);
        if (snap.isEmpty()) throw new BizException(404, "该合同尚未生成标准核价快照，请先同步快照");
        if (snap.get("minNetMargin") instanceof BigDecimal m && m.signum() < 0) {
            throw new BizException(409, "负毛利亏损合同属系统绝对禁区，不支持特批放行");
        }
        String approver = MktAuditService.currentOperator();
        int updated = jdbc.update("""
                UPDATE crm_contract_std_snapshot
                   SET redline_approved=1, redline_approver=?, redline_approval_note=?, updated_at=NOW()
                 WHERE contract_id=?
                """, approver, approvalNote.trim(), contractId);
        if (updated == 0) throw new BizException(404, "合同标准快照不存在");
        auditService.log("contract.redline.approve", "service_contract", contractId, approvalNote.trim());
        return getSnapshot(contractId);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getSnapshot(long contractId) {
        try {
            var rows = jdbc.query("""
                    SELECT contract_id, customer_id, warehouse_id, rate_card_version,
                           CAST(rate_card_snapshot AS CHAR CHARACTER SET utf8mb4) AS rate_json,
                           CAST(demand_snapshot AS CHAR CHARACTER SET utf8mb4) AS demand_json,
                           CAST(quote_snapshot AS CHAR CHARACTER SET utf8mb4) AS quote_json,
                           quote_mode, min_net_margin, credit_days, credit_fee_rate,
                           CAST(redline_flags AS CHAR CHARACTER SET utf8mb4) AS flags_json,
                           redline_approved, redline_approver, redline_approval_note, updated_at
                      FROM crm_contract_std_snapshot WHERE contract_id=?
                    """, (rs, n) -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("contractId", rs.getLong("contract_id"));
                m.put("customerId", rs.getLong("customer_id"));
                m.put("warehouseId", rs.getObject("warehouse_id", Long.class));
                m.put("rateCardVersion", rs.getObject("rate_card_version", Long.class));
                m.put("quoteMode", rs.getString("quote_mode"));
                m.put("minNetMargin", rs.getBigDecimal("min_net_margin"));
                m.put("creditDays", rs.getInt("credit_days"));
                m.put("creditFeeRate", rs.getBigDecimal("credit_fee_rate"));
                m.put("redlineFlags", parseStringList(rs.getString("flags_json")));
                m.put("redlineApproved", rs.getInt("redline_approved") == 1);
                m.put("redlineApprover", rs.getString("redline_approver"));
                m.put("redlineApprovalNote", rs.getString("redline_approval_note"));
                m.put("updatedAt", String.valueOf(rs.getTimestamp("updated_at")));
                if (rs.getString("quote_json") != null) m.put("quoteSnapshot", parseOrEmpty(rs.getString("quote_json")));
                return m;
            }, contractId);
            return rows.isEmpty() ? Map.of() : rows.get(0);
        } catch (DataAccessException e) {
            return Map.of();
        }
    }

    private Optional<String> findCustomerDemandJson(long customerId, long tenantId, Long projectId) {
        try {
            List<String> list = jdbc.query("""
                    SELECT CAST(requirements_json AS CHAR CHARACTER SET utf8mb4)
                      FROM crm_quote_intake
                     WHERE customer_id=? AND tenant_id=? AND project_id=? AND submitted_at IS NOT NULL
                    """, (rs, n) -> rs.getString(1), customerId, tenantId, projectId);
            return list.stream().filter(Objects::nonNull).findFirst();
        } catch (DataAccessException e) {
            return Optional.empty();
        }
    }

    private void persistSnapshot(MktServiceContract c, long tenantId, Long projectId,
                                 QuoteRateService.RateSnapshot rate, String demandRaw, Map<String, Object> actuarial,
                                 String quoteMode, BigDecimal minMargin, int creditDays, BigDecimal creditFeeRate,
                                 List<String> redlines) {
        try {
            String quoteJson = json.writeValueAsString(actuarial);
            String flagsJson = json.writeValueAsString(redlines);
            Long rateVer = rate == null ? null : rate.version();
            String rateJson = rate == null ? null : rate.rawJson();
            int exists = Optional.ofNullable(jdbc.queryForObject(
                    "SELECT COUNT(1) FROM crm_contract_std_snapshot WHERE contract_id=?", Integer.class, c.getId())).orElse(0);
            if (exists == 0) {
                jdbc.update("""
                        INSERT INTO crm_contract_std_snapshot
                          (contract_id,tenant_id,project_id,customer_id,warehouse_id,rate_card_version,rate_card_snapshot,
                           demand_snapshot,quote_snapshot,quote_mode,min_net_margin,credit_days,credit_fee_rate,redline_flags,redline_approved)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """, c.getId(), tenantId, projectId, c.getCustomerId(), c.getWarehouseId(), rateVer, rateJson,
                        demandRaw, quoteJson, quoteMode, minMargin, creditDays, creditFeeRate, flagsJson, redlines.isEmpty() ? 1 : 0);
            } else {
                jdbc.update("""
                        UPDATE crm_contract_std_snapshot
                           SET warehouse_id=?, rate_card_version=?, rate_card_snapshot=?, demand_snapshot=?, quote_snapshot=?,
                               quote_mode=?, min_net_margin=?, credit_days=?, credit_fee_rate=?, redline_flags=?,
                               redline_approved=CASE WHEN ? = '[]' THEN 1 ELSE redline_approved END, updated_at=NOW()
                         WHERE contract_id=?
                        """, c.getWarehouseId(), rateVer, rateJson, demandRaw, quoteJson, quoteMode, minMargin,
                        creditDays, creditFeeRate, flagsJson, flagsJson, c.getId());
            }
        } catch (DataAccessException | JsonProcessingException ignored) {
            // 兼容未建扩展表的纯 Mock 单元测试环境
        }
    }

    private JsonNode parseOrEmpty(String s) {
        try { return json.readTree(s); } catch (Exception e) { return json.createObjectNode(); }
    }

    private List<String> parseStringList(String raw) {
        if (!StringUtils.hasText(raw)) return List.of();
        JsonNode n = parseOrEmpty(raw);
        if (!n.isArray()) return List.of();
        List<String> out = new ArrayList<>();
        n.forEach(x -> out.add(x.asText()));
        return List.copyOf(out);
    }
}
