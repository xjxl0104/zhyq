package com.zhyq.park.stats;

import com.zhyq.park.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;

/**
 * 全平台应用日报的只读日汇总(A 机每小时拉一次)。
 *
 * <p>数据取 access_log(每个登录后的请求一行):写请求(POST/PUT/PATCH/DELETE 且成功)= 一次操作,
 * 首末时间按全部请求算。只回每人的次数和时刻,不回路由、参数等操作明细。</p>
 * <p>不走 JWT:用配置里的固定令牌 {@code zhyq.ops.daily-usage-token}(Bearer),没配置时接口不可用。</p>
 */
@Tag(name = "运维-应用日报")
@RestController
@RequestMapping("/ops")
public class OpsDailyUsageController {

    /** 令牌太短等于没配,避免随手填个弱口令就对外开放。 */
    static final int MIN_TOKEN_LENGTH = 32;
    private static final ZoneId BJ = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    static final String SQL = "SELECT u.portal_uid, COALESCE(NULLIF(u.nickname, ''), u.username) AS name, "
            + "SUM(a.method IN ('POST', 'PUT', 'PATCH', 'DELETE') AND a.status_code < 400) AS ops, "
            + "MIN(a.created_at) AS first_at, MAX(a.created_at) AS last_at "
            + "FROM access_log a JOIN sys_user u ON u.id = a.user_id "
            + "WHERE a.created_at >= ? AND a.created_at < ? "
            + "GROUP BY a.user_id, u.portal_uid, u.nickname, u.username "
            + "ORDER BY ops DESC, first_at";

    private final JdbcTemplate jdbc;
    private final byte[] token;
    private final Clock clock;

    @Autowired
    public OpsDailyUsageController(JdbcTemplate jdbc,
                                   @Value("${zhyq.ops.daily-usage-token:}") String token) {
        this(jdbc, token, Clock.systemUTC());
    }

    OpsDailyUsageController(JdbcTemplate jdbc, String token, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        String t = token == null ? "" : token.trim();
        this.token = t.length() >= MIN_TOKEN_LENGTH ? t.getBytes(StandardCharsets.UTF_8) : null;
    }

    @Operation(summary = "某天每人的操作次数与首末时间(北京时间)")
    @GetMapping("/daily-usage")
    public ResponseEntity<Result<Map<String, Object>>> dailyUsage(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(value = "date", required = false) String date) {
        if (token == null) {
            return fail(HttpStatus.SERVICE_UNAVAILABLE, "未配置日报令牌");
        }
        if (!authorized(authorization)) {
            return fail(HttpStatus.UNAUTHORIZED, "令牌无效");
        }
        LocalDate day;
        try {
            day = date == null || date.isBlank() ? LocalDate.now(BJ) : LocalDate.parse(date.trim());
        } catch (DateTimeParseException e) {
            return fail(HttpStatus.BAD_REQUEST, "date 须为 YYYY-MM-DD");
        }

        List<Map<String, Object>> rows = jdbc.queryForList(SQL,
                Timestamp.valueOf(day.atStartOfDay()), Timestamp.valueOf(day.plusDays(1).atStartOfDay()));
        List<Map<String, Object>> people = rows.stream().map(OpsDailyUsageController::person).toList();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("date", day.toString());
        data.put("people", people);
        return ResponseEntity.ok(Result.ok(data));
    }

    private static final Set<String> PERIOD_PARAMS = Set.of("start", "end", "source_user_ids");
    private static final String WRITE = "a.method IN ('POST', 'PUT', 'PATCH', 'DELETE') AND a.status_code < 400";
    private static final String MARKETING = "(a.route = '/crm/marketing' OR a.route LIKE '/crm/marketing/%' OR a.route = '/marketing' OR a.route LIKE '/marketing/%')";

    /** Current backend account identity only; names and Portal UID guesses are never attribution inputs. */
    @Operation(summary = "按稳定后台账号查询本人写操作观测(只读,不声明日志留存完整)")
    @GetMapping("/perf-period")
    public ResponseEntity<Result<Map<String, Object>>> periodUsage(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam MultiValueMap<String, String> query) {
        if (token == null) return fail(HttpStatus.SERVICE_UNAVAILABLE, "未配置日报令牌");
        if (!authorized(authorization)) return fail(HttpStatus.UNAUTHORIZED, "令牌无效");
        LocalDate start, end;
        List<Long> ids = new ArrayList<>();
        try {
            if (query == null || !query.keySet().equals(PERIOD_PARAMS)
                    || query.values().stream().anyMatch(values -> values.size() != 1)) throw new IllegalArgumentException();
            start = strictDay(query.getFirst("start")); end = strictDay(query.getFirst("end"));
            if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) >= 31
                    || end.isAfter(LocalDate.now(clock.withZone(BJ)))) throw new IllegalArgumentException();
            String value = query.getFirst("source_user_ids");
            if (value == null) throw new IllegalArgumentException();
            String[] requested = value.split(",", -1);
            if (requested.length < 1 || requested.length > 100) throw new IllegalArgumentException();
            Set<Long> unique = new LinkedHashSet<>();
            for (String id : requested) {
                if (!id.matches("admin:[1-9][0-9]{0,18}") || !unique.add(Long.parseLong(id.substring(6)))) throw new IllegalArgumentException();
            }
            ids.addAll(unique);
        } catch (RuntimeException ex) {
            return fail(HttpStatus.BAD_REQUEST, "期间或后台账号参数无效(最多31天、100个不同账号)");
        }
        try {
            String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
            List<Map<String, Object>> accounts = jdbc.queryForList(
                    "SELECT id FROM sys_user WHERE status = 1 AND deleted = 0 AND id IN (" + placeholders + ")", ids.toArray());
            Set<Long> known = new LinkedHashSet<>();
            for (Map<String, Object> row : accounts) {
                long id = identifier(row.get("id"));
                if (!ids.contains(id) || !known.add(id)) throw new IllegalStateException();
            }
            Map<Long, Map<LocalDate, long[]>> observations = new LinkedHashMap<>();
            if (!known.isEmpty()) {
                String wanted = String.join(",", java.util.Collections.nCopies(known.size(), "?"));
                String sql = "SELECT a.user_id, DATE(a.created_at) AS day, COUNT(*) AS observed_rows, "
                        + "SUM(CASE WHEN " + WRITE + " THEN 1 ELSE 0 END) AS ops, "
                        + "SUM(CASE WHEN " + WRITE + " AND " + MARKETING + " THEN 1 ELSE 0 END) AS marketing_ops "
                        + "FROM access_log a WHERE a.user_id IN (" + wanted + ") AND a.created_at >= ? AND a.created_at < ? "
                        + "GROUP BY a.user_id, DATE(a.created_at) ORDER BY a.user_id, DATE(a.created_at)";
                List<Object> parameters = new ArrayList<>(known);
                parameters.add(Timestamp.valueOf(start.atStartOfDay())); parameters.add(Timestamp.valueOf(end.plusDays(1).atStartOfDay()));
                for (Map<String, Object> row : jdbc.queryForList(sql, parameters.toArray())) {
                    long id = identifier(row.get("user_id")); LocalDate observedDay = strictDay(String.valueOf(row.get("day")));
                    long n = number(row.get("ops")), marketing = number(row.get("marketing_ops")), records = number(row.get("observed_rows"));
                    if (!known.contains(id) || observedDay.isBefore(start) || observedDay.isAfter(end) || records < 1
                            || n > records || marketing > n) throw new IllegalStateException();
                    Map<LocalDate, long[]> perDay = observations.computeIfAbsent(id, ignored -> new LinkedHashMap<>());
                    if (perDay.putIfAbsent(observedDay, new long[]{n, marketing, n - marketing}) != null) throw new IllegalStateException();
                }
            }
            List<Map<String, Object>> people = new ArrayList<>();
            for (long id : ids) {
                boolean mapped = known.contains(id); int observedDays = 0; long total = 0;
                List<Map<String, Object>> daily = new ArrayList<>();
                for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
                    long[] counts = observations.getOrDefault(id, Map.of()).get(d);
                    if (counts != null) {
                        observedDays++; total = Math.addExact(total, counts[0]);
                        if (total > 9007199254740991L) throw new IllegalStateException();
                    }
                    Map<String, Object> scopes = new LinkedHashMap<>();
                    scopes.put("marketing_admin", counts == null ? null : counts[1]);
                    scopes.put("other_admin", counts == null ? null : counts[2]);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("day", d.toString()); row.put("state", !mapped ? "unmapped" : counts == null ? "missing" : "partial");
                    row.put("observed_count", counts == null ? null : counts[0]); row.put("complete", false); row.put("scopes", scopes);
                    daily.add(row);
                }
                List<String> reasons = new ArrayList<>(); reasons.add("retention_not_verified");
                if (!mapped) reasons.add("source_user_unmapped");
                if (end.equals(LocalDate.now(clock.withZone(BJ)))) reasons.add("current_day_incomplete");
                Map<String, Object> coverage = new LinkedHashMap<>();
                coverage.put("complete", false); coverage.put("expected_days", daily.size()); coverage.put("observed_days", observedDays);
                coverage.put("missing_days", daily.size() - observedDays); coverage.put("reason_codes", reasons);
                Map<String, Object> person = new LinkedHashMap<>();
                person.put("source_user_id", "admin:" + id); person.put("state", !mapped ? "unmapped" : observedDays == 0 ? "missing" : "partial");
                person.put("observed_count", observedDays == 0 ? null : total); person.put("coverage", coverage); person.put("daily", daily);
                people.add(person);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("schema_version", 1); data.put("source", "dipark_access_log"); data.put("metric", "authenticated_http_write_requests");
            data.put("timezone", "Asia/Shanghai"); data.put("as_of", clock.instant().toString());
            data.put("period", Map.of("start", start.toString(), "end", end.toString())); data.put("people", people);
            return ResponseEntity.ok(Result.ok(data));
        } catch (RuntimeException ex) {
            return fail(HttpStatus.BAD_GATEWAY, "后台操作观测暂不可用");
        }
    }

    private static final Set<String> BIZ_PARAMS = Set.of("start", "end");
    private static final String TEST_NAME_FILTER =
            "COALESCE(TRIM(name),'') <> '' AND TRIM(name) <> '/' AND name NOT LIKE '测试%' AND name NOT LIKE '实测%' AND name NOT LIKE '【测试】%'";
    private static final String NEW_MEDIA_SOURCE_FILTER =
            "(source LIKE '%新媒体%' OR source LIKE '%线上广告%' OR source LIKE '%短视频%' OR source LIKE '%抖音%' OR source LIKE '%小红书%' OR source LIKE '%视频号%')";

    /** 只读园区经营与物业绩效汇总(满租率 / CRM 客户与到访拜访 / 新媒体线索 / 全民营销 / 报修工单 SLA)，不返回任何 PII 明细。 */
    @Operation(summary = "按期间查询园区只读绩效业务汇总(CRM/满租率/全民营销/物业工单SLA)")
    @GetMapping("/perf-biz-metrics")
    public ResponseEntity<Result<Map<String, Object>>> perfBizMetrics(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam MultiValueMap<String, String> query) {
        if (token == null) return fail(HttpStatus.SERVICE_UNAVAILABLE, "未配置日报令牌");
        if (!authorized(authorization)) return fail(HttpStatus.UNAUTHORIZED, "令牌无效");
        LocalDate start, end;
        try {
            if (query == null || !query.keySet().equals(BIZ_PARAMS)
                    || query.values().stream().anyMatch(values -> values.size() != 1)) {
                throw new IllegalArgumentException();
            }
            start = strictDay(query.getFirst("start"));
            end = strictDay(query.getFirst("end"));
            if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) >= 93) {
                throw new IllegalArgumentException();
            }
        } catch (RuntimeException ex) {
            return fail(HttpStatus.BAD_REQUEST, "期间参数无效(start/end 须为 YYYY-MM-DD 且不超过 93 天)");
        }

        Timestamp startTs = Timestamp.valueOf(start.atStartOfDay());
        Timestamp endTs = Timestamp.valueOf(end.plusDays(1).atStartOfDay());
        java.sql.Date startDate = java.sql.Date.valueOf(start);
        java.sql.Date endDate = java.sql.Date.valueOf(end);

        try {
            Map<String, Object> metrics = new LinkedHashMap<>();

            // 1. 园区在租与满租率（仅计有效未删除项目 biz_project.deleted = 0，与 DashboardController 口径一致）
            Map<String, Object> occ = queryOne(
                    "SELECT COUNT(DISTINCT r.project_id) AS active_projects, "
                            + "COUNT(*) AS total_rooms, "
                            + "SUM(CASE WHEN r.status = 5 THEN 1 ELSE 0 END) AS rented_rooms, "
                            + "SUM(CASE WHEN r.status = 1 THEN 1 ELSE 0 END) AS vacant_rooms, "
                            + "COALESCE(SUM(CASE WHEN COALESCE(r.rent_area, 0) > 0 THEN r.rent_area ELSE COALESCE(r.build_area, 0) END), 0) AS manage_area, "
                            + "COALESCE(SUM(CASE WHEN r.status = 5 THEN (CASE WHEN COALESCE(r.rent_area, 0) > 0 THEN r.rent_area ELSE COALESCE(r.build_area, 0) END) ELSE 0 END), 0) AS rented_area, "
                            + "COALESCE(SUM(CASE WHEN r.status = 1 THEN (CASE WHEN COALESCE(r.rent_area, 0) > 0 THEN r.rent_area ELSE COALESCE(r.build_area, 0) END) ELSE 0 END), 0) AS vacant_area "
                            + "FROM biz_room r JOIN biz_project p ON p.id = r.project_id AND p.deleted = 0 "
                            + "WHERE r.deleted = 0");
            long activeProjects = safeLong(occ.get("active_projects"));
            long totalRooms = safeLong(occ.get("total_rooms"));
            long rentedRooms = safeLong(occ.get("rented_rooms"));
            long vacantRooms = safeLong(occ.get("vacant_rooms"));
            BigDecimal manageArea = safeDecimal(occ.get("manage_area")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal rentedArea = safeDecimal(occ.get("rented_area")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal vacantArea = safeDecimal(occ.get("vacant_area")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal rentableArea = rentedArea.add(vacantArea);
            BigDecimal occupancyRate = null;
            if (rentableArea.signum() > 0) {
                occupancyRate = rentedArea.multiply(BigDecimal.valueOf(100))
                        .divide(rentableArea, 1, RoundingMode.HALF_UP);
            } else if (rentedRooms + vacantRooms > 0) {
                occupancyRate = BigDecimal.valueOf(rentedRooms * 100.0 / (rentedRooms + vacantRooms))
                        .setScale(1, RoundingMode.HALF_UP);
            }
            metrics.put("active_projects", activeProjects);
            metrics.put("total_rooms", totalRooms);
            metrics.put("rented_rooms", rentedRooms);
            metrics.put("vacant_rooms", vacantRooms);
            metrics.put("manage_area", manageArea);
            metrics.put("rented_area", rentedArea);
            metrics.put("vacant_area", vacantArea);
            metrics.put("occupancy_rate", occupancyRate);

            // 2. CRM 客户录入、新媒体线索、客户到访与上门拜访（排除测试/实测数据）
            Map<String, Object> invCust = queryOne(
                    "SELECT COUNT(*) AS total_cnt, "
                            + "SUM(CASE WHEN create_time >= ? AND create_time < ? THEN 1 ELSE 0 END) AS period_cnt, "
                            + "SUM(CASE WHEN " + NEW_MEDIA_SOURCE_FILTER + " THEN 1 ELSE 0 END) AS nm_total, "
                            + "SUM(CASE WHEN create_time >= ? AND create_time < ? AND " + NEW_MEDIA_SOURCE_FILTER + " THEN 1 ELSE 0 END) AS nm_period, "
                            + "SUM(CASE WHEN visited = 1 AND COALESCE(update_time, create_time) >= ? AND COALESCE(update_time, create_time) < ? THEN 1 ELSE 0 END) AS visited_period "
                            + "FROM crm_inv_customer WHERE deleted = 0 AND " + TEST_NAME_FILTER,
                    startTs, endTs, startTs, endTs, startTs, endTs);
            Map<String, Object> mktCust = queryOne(
                    "SELECT COUNT(*) AS total_cnt, "
                            + "SUM(CASE WHEN create_time >= ? AND create_time < ? THEN 1 ELSE 0 END) AS period_cnt "
                            + "FROM crm_customer WHERE deleted = 0 AND " + TEST_NAME_FILTER,
                    startTs, endTs);
            // 分表查询后在内存按去空格名称去重，规避新旧表 collation 不一致导致 MySQL UNION 报 1271
            Set<String> distinctNames = new LinkedHashSet<>();
            for (Map<String, Object> r : jdbc.queryForList(
                    "SELECT DISTINCT TRIM(name) AS cname FROM crm_inv_customer WHERE deleted = 0 AND "
                            + TEST_NAME_FILTER + " AND create_time >= ? AND create_time < ?",
                    startTs, endTs)) {
                Object v = r.get("cname");
                if (v != null && !v.toString().isBlank()) distinctNames.add(v.toString().trim());
            }
            for (Map<String, Object> r : jdbc.queryForList(
                    "SELECT DISTINCT TRIM(name) AS cname FROM crm_customer WHERE deleted = 0 AND "
                            + TEST_NAME_FILTER + " AND create_time >= ? AND create_time < ?",
                    startTs, endTs)) {
                Object v = r.get("cname");
                if (v != null && !v.toString().isBlank()) distinctNames.add(v.toString().trim());
            }
            long distinctPeriod = distinctNames.size();
            Map<String, Object> leadStat = queryOne(
                    "SELECT COUNT(*) AS period_cnt, "
                            + "SUM(CASE WHEN " + NEW_MEDIA_SOURCE_FILTER + " THEN 1 ELSE 0 END) AS nm_period, "
                            + "SUM(CASE WHEN visited = 1 THEN 1 ELSE 0 END) AS visited_period "
                            + "FROM crm_lead WHERE deleted = 0 AND create_time >= ? AND create_time < ? "
                            + "AND COALESCE(TRIM(company), TRIM(contact), '') NOT LIKE '测试%' AND COALESCE(TRIM(company), TRIM(contact), '') NOT LIKE '实测%'",
                    startTs, endTs);
            Map<String, Object> followStat = queryOne(
                    "SELECT COUNT(*) AS total_cnt, "
                            + "SUM(CASE WHEN type IN ('客户到访','上门到访','邀约看仓','带客看仓') THEN 1 ELSE 0 END) AS visit_in_cnt, "
                            + "SUM(CASE WHEN type IN ('上门拜访','实地拜访','地图扫街/拜访') THEN 1 ELSE 0 END) AS visit_out_cnt "
                            + "FROM crm_follow WHERE deleted = 0 AND COALESCE(follow_date, DATE(create_time)) BETWEEN ? AND ?",
                    startDate, endDate);
            long checkinVisitsOut = safeCount(
                    "SELECT COUNT(*) FROM crm_visit_checkin WHERE checkin_at >= ? AND checkin_at < ? "
                            + "AND customer_name NOT LIKE '测试%' AND customer_name NOT LIKE '实测%'",
                    startTs, endTs);
            Map<String, Object> actionStat = safeQueryOne(
                    "SELECT COUNT(*) AS approved_cnt, "
                            + "SUM(CASE WHEN stage_code = 'S5' THEN 1 ELSE 0 END) AS s5_visit_in, "
                            + "SUM(CASE WHEN stage_code = 'S3' THEN 1 ELSE 0 END) AS s3_visit_out "
                            + "FROM crm_action_record WHERE submitted_at >= ? AND submitted_at < ? "
                            + "AND audit_status = 'APPROVED' "
                            + "AND COALESCE(customer_name, '') NOT LIKE '测试%' AND COALESCE(customer_name, '') NOT LIKE '实测%'",
                    startTs, endTs);

            long invPeriod = safeLong(invCust.get("period_cnt"));
            long mktPeriod = safeLong(mktCust.get("period_cnt"));
            long leadsPeriod = safeLong(leadStat.get("period_cnt"));
            long newMediaPeriod = safeLong(invCust.get("nm_period")) + safeLong(leadStat.get("nm_period"));
            long newMediaTotal = safeLong(invCust.get("nm_total"));
            long visitsIn = safeLong(invCust.get("visited_period"))
                    + safeLong(leadStat.get("visited_period"))
                    + safeLong(followStat.get("visit_in_cnt"))
                    + safeLong(actionStat.get("s5_visit_in"));
            long visitsOut = safeLong(followStat.get("visit_out_cnt"))
                    + checkinVisitsOut
                    + safeLong(actionStat.get("s3_visit_out"));

            metrics.put("crm_inv_customers_period", invPeriod);
            metrics.put("crm_inv_customers_total", safeLong(invCust.get("total_cnt")));
            metrics.put("crm_mkt_customers_period", mktPeriod);
            metrics.put("crm_customers_entered_period", distinctPeriod);
            metrics.put("crm_leads_period", leadsPeriod);
            metrics.put("crm_new_media_leads_period", newMediaPeriod);
            metrics.put("crm_new_media_leads_total", newMediaTotal);
            metrics.put("crm_visits_in_period", visitsIn);
            metrics.put("crm_visits_out_period", visitsOut);
            metrics.put("crm_follows_period", safeLong(followStat.get("total_cnt")));

            // 3. 全民营销系统运行活跃度
            long activePromoters = safeCount("SELECT COUNT(*) FROM crm_promoter WHERE deleted = 0 AND status = 1");
            Map<String, Object> refOrders = safeQueryOne(
                    "SELECT COUNT(*) AS row_cnt, "
                            + "COALESCE(SUM(COALESCE(commission_order_count, qty, 1)), 0) AS order_qty "
                            + "FROM crm_referral_order WHERE deleted = 0 AND COALESCE(event_time, create_time) >= ? AND COALESCE(event_time, create_time) < ?",
                    startTs, endTs);
            long submissions = safeCount(
                    "SELECT COUNT(*) FROM mkt_customer_referral_submission WHERE create_time >= ? AND create_time < ?",
                    startTs, endTs);
            long yunshanConsign = safeCount(
                    "SELECT COALESCE(SUM(COALESCE(consign_num, 0)), 0) FROM crm_yunshan_daily_volume WHERE deleted = 0 AND stat_date BETWEEN ? AND ?",
                    startDate, endDate);
            metrics.put("mkt_active_promoters", activePromoters);
            metrics.put("mkt_referral_orders_period", safeLong(refOrders.get("row_cnt")));
            metrics.put("mkt_referral_order_qty_period", safeLong(refOrders.get("order_qty")));
            metrics.put("mkt_submissions_period", submissions);
            metrics.put("mkt_action_records_period", safeLong(actionStat.get("approved_cnt")));
            metrics.put("mkt_yunshan_consign_period", yunshanConsign);

            // 4. 物业客户报修/投诉工单 15 分钟响应与按期解决 SLA
            List<Map<String, Object>> woRows = jdbc.queryForList(
                    "SELECT w.id, w.order_type, w.status, w.create_time, w.arrive_time, w.finish_time, "
                            + "w.sla_respond_min, w.sla_resolve_min, w.sla_state, w.score, "
                            + "MIN(CASE WHEN l.action IN ('派单','接单','到场','处理') THEN l.create_time END) AS first_log_resp "
                            + "FROM pm_work_order w "
                            + "LEFT JOIN pm_work_order_log l ON l.order_id = w.id AND l.deleted = 0 "
                            + "WHERE w.deleted = 0 AND w.create_time >= ? AND w.create_time < ? "
                            + "GROUP BY w.id, w.order_type, w.status, w.create_time, w.arrive_time, w.finish_time, "
                            + "w.sla_respond_min, w.sla_resolve_min, w.sla_state, w.score",
                    startTs, endTs);
            long allWoTotal = woRows.size();
            long repairTotal = 0;
            long repairResponded15m = 0;
            long repairFinished = 0;
            long repairResolvedInSla = 0;
            long respondMinSum = 0;
            long respondMeasured = 0;
            long scoreSum = 0;
            long scoreCount = 0;
            for (Map<String, Object> r : woRows) {
                String ot = r.get("order_type") == null ? "" : String.valueOf(r.get("order_type"));
                if (!ot.contains("报修") && !ot.contains("投诉")) {
                    continue;
                }
                repairTotal++;
                LocalDateTime createdAt = toDateTime(r.get("create_time"));
                LocalDateTime arriveAt = toDateTime(r.get("arrive_time"));
                LocalDateTime firstLogAt = toDateTime(r.get("first_log_resp"));
                LocalDateTime finishAt = toDateTime(r.get("finish_time"));
                LocalDateTime firstResp = earliest(arriveAt, firstLogAt);
                if (firstResp == null) {
                    firstResp = finishAt;
                }
                if (createdAt != null && firstResp != null) {
                    long sec = Math.max(0L, ChronoUnit.SECONDS.between(createdAt, firstResp));
                    respondMinSum += (sec / 60L);
                    respondMeasured++;
                    long respondLimitSec = safeLong(r.get("sla_respond_min")) > 0
                            ? safeLong(r.get("sla_respond_min")) * 60L : 900L;
                    if (sec <= respondLimitSec) {
                        repairResponded15m++;
                    }
                }
                long st = safeLong(r.get("status"));
                if (st == 5 || st == 6 || finishAt != null) {
                    repairFinished++;
                    long slaState = safeLong(r.get("sla_state"));
                    long resolveLimitMin = safeLong(r.get("sla_resolve_min"));
                    boolean withinResolve = slaState != 2;
                    if (withinResolve && createdAt != null && finishAt != null && resolveLimitMin > 0) {
                        long resolveMin = Math.max(0L, ChronoUnit.MINUTES.between(createdAt, finishAt));
                        withinResolve = resolveMin <= resolveLimitMin;
                    }
                    if (withinResolve) {
                        repairResolvedInSla++;
                    }
                }
                long sc = safeLong(r.get("score"));
                if (sc > 0) {
                    scoreSum += sc;
                    scoreCount++;
                }
            }
            BigDecimal respond15mRate = repairTotal > 0
                    ? BigDecimal.valueOf(repairResponded15m * 100.0 / repairTotal).setScale(2, RoundingMode.HALF_UP)
                    : null;
            BigDecimal resolveSlaRate = repairTotal > 0
                    ? BigDecimal.valueOf(repairResolvedInSla * 100.0 / repairTotal).setScale(2, RoundingMode.HALF_UP)
                    : null;
            BigDecimal avgRespondMin = respondMeasured > 0
                    ? BigDecimal.valueOf(respondMinSum).divide(BigDecimal.valueOf(respondMeasured), 1, RoundingMode.HALF_UP)
                    : null;
            BigDecimal avgScore = scoreCount > 0
                    ? BigDecimal.valueOf(scoreSum).divide(BigDecimal.valueOf(scoreCount), 2, RoundingMode.HALF_UP)
                    : null;

            metrics.put("wo_all_total", allWoTotal);
            metrics.put("wo_repair_total", repairTotal);
            metrics.put("wo_repair_responded_15m", repairResponded15m);
            metrics.put("wo_repair_respond_15m_rate", respond15mRate);
            metrics.put("wo_repair_finished", repairFinished);
            metrics.put("wo_repair_resolved_in_sla", repairResolvedInSla);
            metrics.put("wo_repair_resolve_sla_rate", resolveSlaRate);
            metrics.put("wo_repair_avg_respond_min", avgRespondMin);
            metrics.put("wo_repair_avg_score", avgScore);

            List<String> notes = List.of(
                    "数据源自 DIPARK 智慧园区生产库只读聚合，自动排除已删除项目及「测试/实测」演示数据，不含任何个人隐私明细。",
                    "满租率按有效项目在租面积 ÷ (在租 + 待租)计算；报修/投诉响应时长取首次派单/接单/到场/处理与建单时间差（默认 15 分钟 SLA）。"
            );

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("schema_version", 1);
            data.put("source", "dipark_biz_metrics");
            data.put("timezone", "Asia/Shanghai");
            data.put("as_of", clock.instant().toString());
            data.put("period", Map.of("start", start.toString(), "end", end.toString()));
            data.put("metrics", metrics);
            data.put("notes", notes);
            return ResponseEntity.ok(Result.ok(data));
        } catch (RuntimeException ex) {
            return fail(HttpStatus.BAD_GATEWAY, "智慧园区经营与工单指标暂不可用");
        }
    }

    private Map<String, Object> queryOne(String sql, Object... args) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, args);
        return rows.isEmpty() ? Map.of() : rows.get(0);
    }

    private Map<String, Object> safeQueryOne(String sql, Object... args) {
        try {
            return queryOne(sql, args);
        } catch (RuntimeException ex) {
            return Map.of();
        }
    }

    private long safeCount(String sql, Object... args) {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(sql, args);
            if (rows.isEmpty() || rows.get(0).isEmpty()) return 0L;
            return safeLong(rows.get(0).values().iterator().next());
        } catch (RuntimeException ex) {
            return 0L;
        }
    }

    private static long safeLong(Object v) {
        if (v == null) return 0L;
        if (v instanceof Number n) return n.longValue();
        try {
            return new BigDecimal(v.toString().trim()).longValue();
        } catch (RuntimeException ex) {
            return 0L;
        }
    }

    private static BigDecimal safeDecimal(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        try {
            return new BigDecimal(v.toString().trim());
        } catch (RuntimeException ex) {
            return BigDecimal.ZERO;
        }
    }

    private static LocalDateTime toDateTime(Object v) {
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof LocalDateTime ldt) return ldt;
        return null;
    }

    private static LocalDateTime earliest(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isBefore(b) ? a : b;
    }

    private static LocalDate strictDay(String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException();
        LocalDate d = LocalDate.parse(value);
        if (!d.toString().equals(value)) throw new IllegalArgumentException();
        return d;
    }

    private static long number(Object value) {
        if (!(value instanceof Number)) throw new IllegalStateException();
        long n = new BigDecimal(value.toString()).longValueExact();
        if (n < 0 || n > 9007199254740991L) throw new IllegalStateException();
        return n;
    }

    private static long identifier(Object value) {
        if (!(value instanceof Number)) throw new IllegalStateException();
        long id = new BigDecimal(value.toString()).longValueExact();
        if (id < 1) throw new IllegalStateException();
        return id;
    }

    private boolean authorized(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return false;
        byte[] given = authorization.substring(7).trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(token, given);
    }

    private static Map<String, Object> person(Map<String, Object> row) {
        Map<String, Object> p = new LinkedHashMap<>();
        Object uid = row.get("portal_uid");
        p.put("portalUid", uid == null || uid.toString().isBlank() ? null : uid.toString().trim());
        p.put("name", row.get("name"));
        Object ops = row.get("ops");
        p.put("ops", ops instanceof Number n ? n.longValue() : 0L);
        p.put("first", hhmm(row.get("first_at")));
        p.put("last", hhmm(row.get("last_at")));
        return p;
    }

    /** access_log.created_at 由 JVM(TZ=Asia/Shanghai)写入,本身就是北京时间。 */
    private static String hhmm(Object value) {
        if (value instanceof Timestamp ts) return ts.toLocalDateTime().format(HHMM);
        if (value instanceof LocalDateTime t) return t.format(HHMM);
        return null;
    }

    private static ResponseEntity<Result<Map<String, Object>>> fail(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Result.fail(status.value(), message));
    }
}
