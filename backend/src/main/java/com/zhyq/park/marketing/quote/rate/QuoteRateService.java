package com.zhyq.park.marketing.quote.rate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.marketing.mapper.MktWarehouseMapper;
import com.zhyq.park.marketing.quote.QuoteProjectAccess;
import com.zhyq.park.marketing.quote.QuoteRequirements;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.service.MktWarehouseOnboardingService;
import com.zhyq.park.marketing.wh.WhWorkspaceService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class QuoteRateService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final MktWarehouseMapper warehouses;
    private final WhWorkspaceService workspace;
    private final MktAuditService audit;

    public record Update(Long version, JsonNode card) {}
    private record Stored(long version, QuoteCard card) {}

    public Map<String, Object> adminCard(long id, Long projectId) {
        long tenant = QuoteProjectAccess.requireTenant(jdbc, projectId);
        MktWarehouse w = checkWarehouse(warehouses.selectById(id), tenant, projectId);
        promoteMaturedFilings(w);
        return view(w, current(w));
    }

    @Transactional
    public Map<String, Object> saveAdmin(long id, Long projectId, Update update) {
        long tenant = QuoteProjectAccess.requireTenant(jdbc, projectId);
        return save(checkWarehouse(warehouses.selectForUpdate(id), tenant, projectId), update, "ADMIN", false);
    }

    public Map<String, Object> ownerCard() {
        MktWarehouse w = workspace.owner().warehouse();
        MktWarehouse checked = checkWarehouse(w, w.getTenantId(), w.getProjectId());
        promoteMaturedFilings(checked);
        return view(checked, current(checked));
    }

    @Transactional
    public Map<String, Object> saveOwner(Update update) {
        var w = warehouses.selectForUpdate(com.zhyq.park.marketing.wh.WhAuthContext.currentWarehouseId());
        var identity = workspace.owner().warehouse();
        MktWarehouse checked = checkWarehouse(w, identity.getTenantId(), identity.getProjectId());
        promoteMaturedFilings(checked);
        return save(checked, update, "WH_OWNER", true);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listVersions(long id, Long projectId) {
        long tenant = QuoteProjectAccess.requireTenant(jdbc, projectId);
        MktWarehouse w = checkWarehouse(warehouses.selectById(id), tenant, projectId);
        try {
            return jdbc.query("""
                    SELECT version, filing_status, submitted_by, submitted_role, submitted_at, effective_at,
                           CAST(deviation_warnings AS CHAR CHARACTER SET utf8mb4) AS warnings_json
                      FROM crm_quote_rate_card_version
                     WHERE warehouse_id=? AND tenant_id=? AND project_id=?
                     ORDER BY version DESC
                    """, (rs, n) -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("version", rs.getLong("version"));
                row.put("filingStatus", rs.getString("filing_status"));
                row.put("submittedBy", rs.getString("submitted_by"));
                row.put("submittedRole", rs.getString("submitted_role"));
                row.put("submittedAt", String.valueOf(rs.getTimestamp("submitted_at")));
                row.put("effectiveAt", String.valueOf(rs.getTimestamp("effective_at")));
                String warn = rs.getString("warnings_json");
                row.put("deviationWarnings", warn == null ? List.of() : parseJsonList(warn));
                return row;
            }, w.getId(), w.getTenantId(), w.getProjectId());
        } catch (BadSqlGrammarException ignored) {
            return List.of();
        }
    }

    @Transactional(readOnly = true)
    public Optional<RateSnapshot> activeSnapshot(long warehouseId, long tenantId, Long projectId) {
        if (projectId == null) return Optional.empty();
        List<RateSnapshot> rows = jdbc.query("""
                SELECT version, CAST(card_json AS CHAR CHARACTER SET utf8mb4)
                  FROM crm_quote_rate_card
                 WHERE warehouse_id=? AND tenant_id=? AND project_id=?
                """, (rs, n) -> new RateSnapshot(rs.getLong(1), rs.getString(2), parseStored(rs.getString(2))),
                warehouseId, tenantId, projectId);
        return rows.stream().findFirst();
    }

    public record RateSnapshot(long version, String rawJson, QuoteCard card) {}

    private MktWarehouse checkWarehouse(MktWarehouse w, Long tenant, Long projectId) {
        if (w == null || projectId == null || tenant == null || !tenant.equals(w.getTenantId()) || !projectId.equals(w.getProjectId()))
            throw new BizException(404, "云仓未归属当前园区或无权访问");
        if (!Integer.valueOf(MktWarehouseOnboardingService.JS_ONLINE).equals(w.getJoinStatus()))
            throw new BizException(409, "仅已上线的加盟云仓可以维护报价");
        return w;
    }

    private Stored current(MktWarehouse w) {
        List<Stored> cards = jdbc.query("SELECT version,card_json FROM crm_quote_rate_card WHERE warehouse_id=? AND tenant_id=? AND project_id=?",
                (rs, n) -> new Stored(rs.getLong(1), parseStored(rs.getString(2))), w.getId(), w.getTenantId(), w.getProjectId());
        return cards.isEmpty() ? new Stored(0, QuoteCard.empty()) : cards.get(0);
    }

    private Map<String, Object> view(MktWarehouse w, Stored saved) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("warehouseId", w.getId());
        out.put("warehouseName", w.getName());
        out.put("version", saved.version());
        out.put("card", saved.card());
        out.put("schema", QuoteCard.schema());
        Map<String, Object> pending = findPendingFiling(w);
        if (pending != null) out.put("pendingFiling", pending);
        List<String> warnings = computePeerDeviationWarnings(w, saved.card());
        if (!warnings.isEmpty()) out.put("deviationWarnings", warnings);
        return Collections.unmodifiableMap(out);
    }

    private Map<String, Object> save(MktWarehouse w, Update update, String role, boolean require7DayFilingOnAdjust) {
        if (update == null || update.version() == null || update.version() < 0) throw QuoteCard.bad("缺少原价卡版本，请刷新");
        QuoteCard card = QuoteCard.parse(update.card());
        var prev = current(w);
        long latestVer = Math.max(prev.version(), maxArchivedVersion(w));
        if (prev.version() != update.version() && latestVer != update.version()) throw stale();

        // Older or specialized editors may omit tariff or STD-01 sub-tables; preserve non-submitted peer fields.
        Map<String, Map<String, String>> mergedTariff = !update.card().has("tariff") && !prev.card().tariff().isEmpty()
                ? prev.card().tariff() : card.tariff();
        List<QuoteCard.BoxSpec> mergedBoxes = !update.card().has("boxSpecs") && !prev.card().boxSpecs().isEmpty()
                ? prev.card().boxSpecs() : card.boxSpecs();
        Map<String, BigDecimal> mergedAux = !update.card().has("auxMaterials") && !prev.card().auxMaterials().isEmpty()
                ? prev.card().auxMaterials() : card.auxMaterials();
        Map<String, QuoteCard.TieredService> mergedTiered = !update.card().has("tieredServices") && !prev.card().tieredServices().isEmpty()
                ? prev.card().tieredServices() : card.tieredServices();
        Map<String, BigDecimal> mergedStdRules = !update.card().has("stdRules") && !prev.card().stdRules().isEmpty()
                ? prev.card().stdRules() : card.stdRules();
        card = new QuoteCard(card.scopeNote(), card.fields(), card.carriers(), card.services(),
                mergedTariff, mergedBoxes, mergedAux, mergedTiered, mergedStdRules);

        long version = latestVer + 1;
        String data;
        try { data = json.writeValueAsString(card); } catch (JsonProcessingException e) { throw QuoteCard.bad("价格内容格式错误"); }
        List<String> warnings = computePeerDeviationWarnings(w, card);
        boolean deferredFiling = require7DayFilingOnAdjust && prev.version() > 0 && hasVersionHistoryTable();

        if (!deferredFiling) {
            if (prev.version() == 0) {
                try {
                    jdbc.update("INSERT INTO crm_quote_rate_card(warehouse_id,tenant_id,project_id,version,card_json) VALUES(?,?,?,?,?)",
                            w.getId(), w.getTenantId(), w.getProjectId(), version, data);
                } catch (org.springframework.dao.DuplicateKeyException e) { throw stale(); }
            } else if (jdbc.update("UPDATE crm_quote_rate_card SET card_json=?,version=? WHERE warehouse_id=? AND tenant_id=? AND project_id=? AND version=?",
                    data, version, w.getId(), w.getTenantId(), w.getProjectId(), prev.version()) != 1) {
                throw stale();
            }
            recordVersionHistory(w, version, "EFFECTIVE", data, warnings, role, LocalDateTime.now());
            audit.logRequired("warehouse.quote.update", w, "更新加盟云仓报价", Map.of("version", prev.version()), Map.of("version", version));
            jdbc.update("""
                    UPDATE crm_quote_advice
                    SET status='pending', generation=generation+1, suggestions=NULL, updated_at=NOW()
                    WHERE tenant_id=? AND project_id=?
                    """, w.getTenantId(), w.getProjectId());
            return view(w, new Stored(version, card));
        }

        LocalDateTime effectiveAt = LocalDateTime.now().plusDays(7);
        recordVersionHistory(w, version, "FILING_7D", data, warnings, role, effectiveAt);
        audit.logRequired("warehouse.quote.filing", w, "云仓提交调价7天备案", Map.of("activeVersion", prev.version()),
                Map.of("filingVersion", version, "effectiveAt", effectiveAt.toString()));
        return view(w, prev);
    }

    private boolean hasVersionHistoryTable() {
        try {
            jdbc.queryForObject("SELECT 1 FROM crm_quote_rate_card_version WHERE 1=0", Integer.class);
            return true;
        } catch (DataAccessException e) {
            return false;
        }
    }

    private long maxArchivedVersion(MktWarehouse w) {
        try {
            Long max = jdbc.queryForObject("""
                    SELECT COALESCE(MAX(version), 0) FROM crm_quote_rate_card_version
                     WHERE warehouse_id=? AND tenant_id=? AND project_id=?
                    """, Long.class, w.getId(), w.getTenantId(), w.getProjectId());
            return max == null ? 0L : max;
        } catch (DataAccessException e) {
            return 0L;
        }
    }

    private void recordVersionHistory(MktWarehouse w, long version, String status, String cardJson,
                                      List<String> warnings, String role, LocalDateTime effectiveAt) {
        try {
            if ("EFFECTIVE".equals(status)) {
                jdbc.update("""
                        UPDATE crm_quote_rate_card_version SET filing_status='SUPERSEDED'
                         WHERE warehouse_id=? AND tenant_id=? AND project_id=? AND filing_status IN ('EFFECTIVE','FILING_7D') AND version < ?
                        """, w.getId(), w.getTenantId(), w.getProjectId(), version);
            }
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            String actor = auth == null ? "system" : String.valueOf(auth.getName());
            String warnJson = json.writeValueAsString(warnings);
            jdbc.update("""
                    INSERT INTO crm_quote_rate_card_version
                      (warehouse_id,tenant_id,project_id,version,filing_status,card_json,deviation_warnings,submitted_by,submitted_role,submitted_at,effective_at)
                    VALUES (?,?,?,?,?,?,?,?,?,NOW(3),?)
                    """, w.getId(), w.getTenantId(), w.getProjectId(), version, status, cardJson, warnJson, actor, role, Timestamp.valueOf(effectiveAt));
        } catch (BadSqlGrammarException ignored) {
        } catch (JsonProcessingException ignored) {}
    }

    private void promoteMaturedFilings(MktWarehouse w) {
        try {
            var matured = jdbc.query("""
                    SELECT version, CAST(card_json AS CHAR CHARACTER SET utf8mb4) AS card_json
                      FROM crm_quote_rate_card_version
                     WHERE warehouse_id=? AND tenant_id=? AND project_id=? AND filing_status='FILING_7D' AND effective_at <= NOW(3)
                     ORDER BY version DESC LIMIT 1
                    """, (rs, n) -> Map.of("version", rs.getLong(1), "cardJson", rs.getString(2)),
                    w.getId(), w.getTenantId(), w.getProjectId());
            if (matured.isEmpty()) return;
            long ver = (Long) matured.get(0).get("version");
            String cardJson = (String) matured.get(0).get("cardJson");
            jdbc.update("UPDATE crm_quote_rate_card SET version=?, card_json=? WHERE warehouse_id=? AND tenant_id=? AND project_id=? AND version < ?",
                    ver, cardJson, w.getId(), w.getTenantId(), w.getProjectId(), ver);
            jdbc.update("UPDATE crm_quote_rate_card_version SET filing_status='SUPERSEDED' WHERE warehouse_id=? AND tenant_id=? AND project_id=? AND version < ? AND filing_status='EFFECTIVE'",
                    w.getId(), w.getTenantId(), w.getProjectId(), ver);
            jdbc.update("UPDATE crm_quote_rate_card_version SET filing_status='EFFECTIVE' WHERE warehouse_id=? AND tenant_id=? AND project_id=? AND version=?",
                    w.getId(), w.getTenantId(), w.getProjectId(), ver);
        } catch (DataAccessException ignored) {}
    }

    private Map<String, Object> findPendingFiling(MktWarehouse w) {
        try {
            var list = jdbc.query("""
                    SELECT version, submitted_at, effective_at, CAST(card_json AS CHAR CHARACTER SET utf8mb4) AS card_json
                      FROM crm_quote_rate_card_version
                     WHERE warehouse_id=? AND tenant_id=? AND project_id=? AND filing_status='FILING_7D'
                     ORDER BY version DESC LIMIT 1
                    """, (rs, n) -> Map.<String, Object>of(
                    "version", rs.getLong("version"),
                    "submittedAt", String.valueOf(rs.getTimestamp("submitted_at")),
                    "effectiveAt", String.valueOf(rs.getTimestamp("effective_at")),
                    "card", parseStored(rs.getString("card_json"))),
                    w.getId(), w.getTenantId(), w.getProjectId());
            return list.isEmpty() ? null : list.get(0);
        } catch (DataAccessException e) {
            return null;
        }
    }

    private List<String> computePeerDeviationWarnings(MktWarehouse w, QuoteCard card) {
        if (card.fields().isEmpty()) return List.of();
        try {
            List<String> peers = jdbc.query("""
                    SELECT CAST(r.card_json AS CHAR CHARACTER SET utf8mb4)
                      FROM crm_quote_rate_card r
                      JOIN crm_warehouse cw ON cw.id=r.warehouse_id AND cw.tenant_id=r.tenant_id AND cw.project_id=r.project_id
                     WHERE r.tenant_id=? AND r.project_id=? AND r.warehouse_id<>? AND cw.join_status=? AND cw.deleted=0
                    """, (rs, n) -> rs.getString(1), w.getTenantId(), w.getProjectId(), w.getId(), MktWarehouseOnboardingService.JS_ONLINE);
            if (peers.size() < 2) return List.of();
            List<QuoteCard> peerCards = peers.stream().map(this::parseStored).toList();
            List<String> warns = new ArrayList<>();
            for (QuoteCard.Column col : List.of(
                    new QuoteCard.Column("packBatch", "批量打包首价", "元/票"),
                    new QuoteCard.Column("packSingle", "散单打包首价", "元/票"),
                    new QuoteCard.Column("storageDaily", "常规仓租", "元/板/天"))) {
                BigDecimal mine = card.fields().get(col.key());
                if (mine == null || mine.signum() <= 0) continue;
                List<BigDecimal> vals = peerCards.stream().map(c -> c.fields().get(col.key()))
                        .filter(v -> v != null && v.signum() > 0).sorted().toList();
                if (vals.size() < 2) continue;
                BigDecimal median = vals.get(vals.size() / 2);
                BigDecimal diffRatio = mine.subtract(median).abs().divide(median, 4, RoundingMode.HALF_UP);
                if (diffRatio.compareTo(new BigDecimal("0.30")) > 0) {
                    warns.add(col.label() + "（" + mine + col.unit() + "）偏离本园同业中位数（" + median + col.unit() + "）超 30%，请复核成本");
                }
            }
            return List.copyOf(warns);
        } catch (DataAccessException e) {
            return List.of();
        }
    }

    private List<String> parseJsonList(String raw) {
        try {
            JsonNode n = json.readTree(raw);
            if (!n.isArray()) return List.of();
            List<String> list = new ArrayList<>();
            n.forEach(x -> list.add(x.asText()));
            return list;
        } catch (JsonProcessingException e) { return List.of(); }
    }

    private static BizException stale() { return new BizException(409, "价卡已变更，请刷新后重试"); }

    private JsonNode parseJson(String value) {
        try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException("已保存的报价数据无法读取", e); }
    }

    private QuoteCard parseStored(String data) { return QuoteCard.parse(parseJson(data)); }

    @Transactional(readOnly = true)
    public Map<String, Object> comparison(long customerId, Long projectId) {
        return comparisonForSubmission(customerId, QuoteProjectAccess.requireTenant(jdbc, projectId), projectId);
    }

    /** Also called by the internal after-commit assessment job using its persisted intake scope. */
    @Transactional(readOnly = true)
    public Map<String, Object> comparisonForSubmission(long customerId, long tenantId, Long projectId) {
        if (projectId == null) throw new BizException(409, "客户尚未归属园区，请确认后比价");
        var demand = jdbc.queryForList("""
                SELECT CAST(q.requirements_json AS CHAR CHARACTER SET utf8mb4) AS requirementsJson,q.submitted_at AS submittedAt
                FROM crm_customer c JOIN biz_project p ON p.id=c.project_id AND p.tenant_id=c.tenant_id AND p.deleted=0
                LEFT JOIN crm_quote_intake q ON q.customer_id=c.id AND q.tenant_id=c.tenant_id AND q.project_id=c.project_id
                WHERE c.id=? AND c.project_id=? AND c.tenant_id=? AND c.deleted=0
                """, customerId, projectId, tenantId);
        if (demand.isEmpty()) throw new BizException(404, "客户不存在或不属于当前园区");
        var submission = demand.get(0);
        if (submission.get("requirementsJson") == null || submission.get("submittedAt") == null)
            throw new BizException(409, "客户还未提交报价需求");
        var requirements = parseJson(submission.get("requirementsJson").toString());
        var rows = jdbc.query("""
                SELECT w.id,w.name,r.version,r.card_json,w.daily_capacity
                  FROM crm_warehouse w LEFT JOIN crm_quote_rate_card r
                    ON r.warehouse_id=w.id AND r.tenant_id=w.tenant_id AND r.project_id=w.project_id
                 WHERE w.tenant_id=? AND w.project_id=? AND w.join_status=? AND w.deleted=0 ORDER BY w.name,w.id
                """, (rs, n) -> {
            String raw = rs.getString(4);
            QuoteCard card = raw == null ? QuoteCard.empty() : parseStored(raw);
            Integer cap = rs.getObject("daily_capacity", Integer.class);
            Map<String, Object> wh = new LinkedHashMap<>();
            wh.put("warehouseId", rs.getLong(1));
            wh.put("warehouseName", rs.getString(2));
            wh.put("version", rs.getLong(3));
            wh.put("stageRates", QuoteCalculator.stageRates(card, requirements));
            wh.put("offers", QuoteCalculator.offers(card, requirements, cap));
            wh.put("actuarial", QuoteCalculator.actuarialWorkbook(card, requirements, cap));
            return Collections.unmodifiableMap(wh);
        }, tenantId, projectId, MktWarehouseOnboardingService.JS_ONLINE);
        return Map.of(
                "customerId", customerId,
                "submittedAt", submission.get("submittedAt"),
                "warehouses", rows,
                "demandProfile", QuoteRequirements.assessmentProfile(requirements));
    }
}
