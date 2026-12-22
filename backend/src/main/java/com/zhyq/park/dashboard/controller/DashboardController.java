package com.zhyq.park.dashboard.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.zhyq.park.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import com.zhyq.park.common.setting.BizSettings;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * 驾驶舱 / 首页工作台 / 大屏 统一聚合接口。
 * 用 JdbcTemplate 直接聚合,跨模块只读,避免大量跨包 mapper 依赖。
 */
@Tag(name = "数据中心-驾驶舱聚合")
@RestController
@RequestMapping("/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final JdbcTemplate jdbc;
    private final BizSettings settings;

    private long count(String sql, Object... args) {
        Long n = args.length == 0
                ? jdbc.queryForObject(sql, Long.class)
                : jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private BigDecimal sum(String sql, Object... args) {
        BigDecimal v = args.length == 0
                ? jdbc.queryForObject(sql, BigDecimal.class)
                : jdbc.queryForObject(sql, BigDecimal.class, args);
        return v == null ? BigDecimal.ZERO : v;
    }

    @Operation(summary = "首页工作台概览")
    @GetMapping("/workbench")
    public Result<Map<String, Object>> workbench(@RequestParam(required = false) Long projectId) {
        Map<String, Object> m = new LinkedHashMap<>();
        int remindDays = settings.getInt("contract", "expire_remind_days", 90);
        m.put("contractExpiringDays", remindDays);
        if (projectId != null) {
            m.put("contractPending", count("SELECT COUNT(*) FROM biz_contract WHERE status=2 AND deleted=0 AND project_id=?", projectId));
            m.put("contractExpiring", count(
                    "SELECT COUNT(*) FROM biz_contract WHERE status=5 AND deleted=0 AND project_id=? AND end_date <= DATE_ADD(CURDATE(), INTERVAL "
                            + remindDays + " DAY)", projectId));
            m.put("billUnpaid", count("SELECT COUNT(*) FROM fin_bill WHERE status IN (3,4,6) AND deleted=0 AND project_id=?", projectId));
            m.put("workOrderPending", count("SELECT COUNT(*) FROM pm_work_order WHERE status IN (1,2,3) AND deleted=0 AND (project_id=? OR project_id IS NULL)", projectId));
        } else {
            m.put("contractPending", count("SELECT COUNT(*) FROM biz_contract WHERE status=2 AND deleted=0"));
            m.put("contractExpiring", count(
                    "SELECT COUNT(*) FROM biz_contract WHERE status=5 AND deleted=0 AND end_date <= DATE_ADD(CURDATE(), INTERVAL "
                            + remindDays + " DAY)"));
            m.put("billUnpaid", count("SELECT COUNT(*) FROM fin_bill WHERE status IN (3,4,6) AND deleted=0"));
            m.put("workOrderPending", count("SELECT COUNT(*) FROM pm_work_order WHERE status IN (1,2,3) AND deleted=0"));
        }
        m.put("leadFollow", count("SELECT COUNT(*) FROM crm_lead WHERE status=3 AND deleted=0"));
        m.put("approvalPending", count("SELECT COUNT(*) FROM biz_approval WHERE status=2 AND deleted=0"));
        m.put("todoCount", count("SELECT COUNT(*) FROM sys_todo WHERE status=1 AND deleted=0"));
        return Result.ok(m);
    }

    public Result<Map<String, Object>> overview() {
        return overview(null);
    }

    @Operation(summary = "数据中心/大屏 综合看板（严格按当前项目 projectId 聚合，口径与租控管理一致）")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview(@RequestParam(required = false) Long projectId) {
        Map<String, Object> m = new LinkedHashMap<>();
        Object[] pArgs = projectId != null ? new Object[]{projectId} : new Object[0];
        String pFilter = projectId != null ? " AND project_id=?" : "";
        String bpFilter = projectId != null ? " AND b.project_id=?" : "";

        // 财务数字概览
        Map<String, Object> fin = new LinkedHashMap<>();
        fin.put("dueReceivable", sum("SELECT COALESCE(SUM(amount+late_fee-paid_amount),0) FROM fin_bill WHERE direction=1 AND status IN (3,4,6) AND deleted=0" + pFilter, pArgs));
        fin.put("future30", sum("SELECT COALESCE(SUM(amount),0) FROM fin_bill WHERE direction=1 AND status=3 AND due_date BETWEEN CURDATE() AND DATE_ADD(CURDATE(), INTERVAL 30 DAY) AND deleted=0" + pFilter, pArgs));
        fin.put("overdue", sum("""
                SELECT COALESCE(SUM(b.amount+b.late_fee-b.paid_amount),0) FROM fin_bill b
                LEFT JOIN fin_receivable_register r ON r.id = b.receivable_register_id
                WHERE b.direction=1 AND b.status IN (3,4,6) AND b.deleted=0 AND b.due_date IS NOT NULL
                  AND GREATEST(b.due_date, COALESCE(r.late_fee_start_date, b.due_date)) < CURDATE()
                """ + bpFilter, pArgs));
        fin.put("received", sum("SELECT COALESCE(SUM(paid_amount),0) FROM fin_bill WHERE direction=1 AND deleted=0" + pFilter, pArgs));
        m.put("finance", fin);

        // 经营收入来源
        Map<String, Object> incomeSources = new LinkedHashMap<>();
        incomeSources.put("rentPropertyBilled", sum("""
                SELECT COALESCE(SUM(amount + late_fee),0) FROM fin_bill
                WHERE direction=1 AND status IN (3,4,5,6) AND deleted=0
                  AND (fee_type LIKE '%租金%' OR fee_type LIKE '%物业%')
                  AND fee_type NOT LIKE '%保证金%'
                """ + pFilter, pArgs));
        incomeSources.put("rentPropertyReceived", sum("""
                SELECT COALESCE(SUM(paid_amount),0) FROM fin_bill
                WHERE direction=1 AND status IN (3,4,5,6) AND deleted=0
                  AND (fee_type LIKE '%租金%' OR fee_type LIKE '%物业%')
                  AND fee_type NOT LIKE '%保证金%'
                """ + pFilter, pArgs));
        incomeSources.put("vendingSales", sum("""
                SELECT COALESCE(SUM(paid_amount),0) FROM ops_vending_sale
                WHERE order_status NOT IN ('已退款','已取消') AND deleted=0
                """));
        m.put("incomeSources", incomeSources);

        // 合同执行（严格按当前项目过滤，同时统计租赁/物业拆分）
        Map<String, Object> contract = new LinkedHashMap<>();
        contract.put("total", count("SELECT COUNT(*) FROM biz_contract WHERE deleted=0" + pFilter, pArgs));
        long execTotal = count("SELECT COUNT(*) FROM biz_contract WHERE status=5 AND deleted=0" + pFilter, pArgs);
        contract.put("executing", execTotal);
        try {
            long execLease = count("SELECT COUNT(*) FROM biz_contract WHERE status=5 AND deleted=0 AND (contract_category IS NULL OR contract_category='LEASE')" + pFilter, pArgs);
            long execProp = count("SELECT COUNT(*) FROM biz_contract WHERE status=5 AND deleted=0 AND contract_category='PROPERTY'" + pFilter, pArgs);
            contract.put("executingLease", execLease);
            contract.put("executingProperty", execProp);
        } catch (Exception ignored) {
            contract.put("executingLease", execTotal);
            contract.put("executingProperty", 0L);
        }
        contract.put("terminated", count("SELECT COUNT(*) FROM biz_contract WHERE status=9 AND deleted=0" + pFilter, pArgs));
        contract.put("expired", count("SELECT COUNT(*) FROM biz_contract WHERE status=8 AND deleted=0" + pFilter, pArgs));
        m.put("contract", contract);

        // 设备
        Map<String, Object> device = new LinkedHashMap<>();
        device.put("total", count("SELECT COUNT(*) FROM iot_device WHERE deleted=0" + pFilter, pArgs));
        device.put("online", count("SELECT COUNT(*) FROM iot_device WHERE status=1 AND deleted=0" + pFilter, pArgs));
        device.put("offline", count("SELECT COUNT(*) FROM iot_device WHERE status=2 AND deleted=0" + pFilter, pArgs));
        device.put("alarm", count("SELECT COUNT(*) FROM iot_alarm WHERE status IN (1,2,3) AND deleted=0"));
        m.put("device", device);

        // 房源（严格按当前项目过滤，出租率按计租面积口径与租控管理 RoomController.stats 完全一致）
        List<Map<String, Object>> roomRows = projectId != null
                ? jdbc.queryForList("SELECT status, COALESCE(rent_area, 0) AS rent_area, COALESCE(build_area, 0) AS build_area FROM biz_room WHERE deleted=0 AND project_id=?", projectId)
                : jdbc.queryForList("SELECT status, COALESCE(rent_area, 0) AS rent_area, COALESCE(build_area, 0) AS build_area FROM biz_room WHERE deleted=0");
        long totalRoom = roomRows.size();
        long rented = 0;
        long vacant = 0;
        BigDecimal manageArea = BigDecimal.ZERO;
        BigDecimal rentedArea = BigDecimal.ZERO;
        for (Map<String, Object> r : roomRows) {
            int st = r.get("status") == null ? 0 : ((Number) r.get("status")).intValue();
            BigDecimal rArea = toDec(r.get("rent_area"));
            BigDecimal bArea = toDec(r.get("build_area"));
            BigDecimal eff = rArea.signum() > 0 ? rArea : bArea;
            manageArea = manageArea.add(eff);
            if (st == 5) {
                rented++;
                rentedArea = rentedArea.add(eff);
            } else if (st == 1) {
                vacant++;
            }
        }
        BigDecimal rentRate = BigDecimal.ZERO;
        if (manageArea.signum() > 0) {
            rentRate = rentedArea.multiply(BigDecimal.valueOf(100)).divide(manageArea, 1, RoundingMode.HALF_UP);
        } else if (totalRoom > 0) {
            rentRate = BigDecimal.valueOf(rented * 100.0 / totalRoom).setScale(1, RoundingMode.HALF_UP);
        }
        Map<String, Object> room = new LinkedHashMap<>();
        room.put("total", totalRoom);
        room.put("rented", rented);
        room.put("vacant", vacant);
        room.put("manageArea", manageArea.setScale(2, RoundingMode.HALF_UP));
        room.put("rentedArea", rentedArea.setScale(2, RoundingMode.HALF_UP));
        room.put("rentRate", rentRate.stripTrailingZeros().scale() <= 0 ? rentRate.intValue() : rentRate.doubleValue());
        room.put("avgPrice", sum("SELECT COALESCE(AVG(base_price),0) FROM biz_room WHERE status=5 AND deleted=0" + pFilter, pArgs));
        m.put("room", room);

        // 租客 & 工单
        Map<String, Object> other = new LinkedHashMap<>();
        long tenantCnt = projectId != null
                ? count("SELECT COUNT(*) FROM biz_tenant WHERE deleted=0 AND (project_id=? OR project_id IS NULL)", projectId)
                : count("SELECT COUNT(*) FROM biz_tenant WHERE deleted=0");
        other.put("tenantTotal", tenantCnt);
        other.put("leadTotal", count("SELECT COUNT(*) FROM crm_lead WHERE deleted=0"));
        other.put("workOrderOpen", projectId != null
                ? count("SELECT COUNT(*) FROM pm_work_order WHERE status IN (1,2,3) AND deleted=0 AND (project_id=? OR project_id IS NULL)", projectId)
                : count("SELECT COUNT(*) FROM pm_work_order WHERE status IN (1,2,3) AND deleted=0"));
        m.put("other", other);

        return Result.ok(m);
    }

    @Operation(summary = "房源状态分布(大屏饼图)")
    @GetMapping("/room-status")
    public Result<List<Map<String, Object>>> roomStatus(@RequestParam(required = false) Long projectId) {
        List<Map<String, Object>> rows = projectId != null
                ? jdbc.queryForList("SELECT status, COUNT(*) AS cnt FROM biz_room WHERE deleted=0 AND project_id=? GROUP BY status", projectId)
                : jdbc.queryForList("SELECT status, COUNT(*) AS cnt FROM biz_room WHERE deleted=0 GROUP BY status");
        Map<Integer, String> names = Map.of(
                0, "未配置", 1, "可租", 2, "锁定", 3, "意向占用", 4, "签约中",
                5, "在租", 6, "退租处理中", 7, "维修", 8, "停用");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            int st = ((Number) r.get("status")).intValue();
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("name", names.getOrDefault(st, "其它"));
            o.put("value", r.get("cnt"));
            out.add(o);
        }
        return Result.ok(out);
    }

    @Operation(summary = "近6月应收/实收趋势(大屏折线)")
    @GetMapping("/revenue-trend")
    public Result<Map<String, Object>> revenueTrend(@RequestParam(required = false) Long projectId) {
        String sql = """
                SELECT DATE_FORMAT(due_date,'%Y-%m') AS ym,
                       COALESCE(SUM(amount+late_fee),0) AS receivable,
                       COALESCE(SUM(paid_amount),0) AS received
                FROM fin_bill
                WHERE direction=1 AND deleted=0
                  AND due_date >= DATE_SUB(CURDATE(), INTERVAL 6 MONTH)
                """ + (projectId != null ? " AND project_id=?" : "") + " GROUP BY ym ORDER BY ym";
        List<Map<String, Object>> rows = projectId != null
                ? jdbc.queryForList(sql, projectId)
                : jdbc.queryForList(sql);
        List<String> months = new ArrayList<>();
        List<Object> receivable = new ArrayList<>();
        List<Object> received = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            months.add((String) r.get("ym"));
            receivable.add(r.get("receivable"));
            received.add(r.get("received"));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("months", months);
        m.put("receivable", receivable);
        m.put("received", received);
        return Result.ok(m);
    }

    @Operation(summary = "工单分类统计(大屏柱状)")
    @GetMapping("/workorder-category")
    public Result<List<Map<String, Object>>> workOrderCategory(@RequestParam(required = false) Long projectId) {
        List<Map<String, Object>> rows = projectId != null
                ? jdbc.queryForList("SELECT COALESCE(category,'其它') AS name, COUNT(*) AS value FROM pm_work_order WHERE deleted=0 AND (project_id=? OR project_id IS NULL) GROUP BY category", projectId)
                : jdbc.queryForList("SELECT COALESCE(category,'其它') AS name, COUNT(*) AS value FROM pm_work_order WHERE deleted=0 GROUP BY category");
        return Result.ok(rows);
    }

    @Operation(summary = "云仓/园区运营总览实时聚合（面积、出租率、分楼层出租率、执行中合同与租金收缴）")
    @GetMapping("/twin-summary")
    public Result<Map<String, Object>> twinSummary(@RequestParam(required = false) Long projectId) {
        Map<String, Object> out = new LinkedHashMap<>();

        // 1. 当前项目基础信息（项目管理中维护的管理面积 / 建筑面积）
        List<Map<String, Object>> projects = projectId != null
                ? jdbc.queryForList("SELECT id, name, address, manage_area, build_area FROM biz_project WHERE id=? AND deleted=0 LIMIT 1", projectId)
                : jdbc.queryForList("SELECT id, name, address, manage_area, build_area FROM biz_project WHERE deleted=0 ORDER BY status DESC, id ASC LIMIT 1");
        Map<String, Object> project = projects.isEmpty() ? null : projects.get(0);
        Long resolvedProjectId = project != null && project.get("id") != null
                ? ((Number) project.get("id")).longValue() : projectId;

        BigDecimal projManageArea = project != null ? toDec(project.get("manage_area")) : BigDecimal.ZERO;
        BigDecimal projBuildArea = project != null ? toDec(project.get("build_area")) : BigDecimal.ZERO;
        BigDecimal projArea = projManageArea.signum() > 0 ? projManageArea : projBuildArea;

        // 2. 房源租控实时统计（按楼层聚合，口径与 RoomController.stats 一致）
        List<Map<String, Object>> roomRows = resolvedProjectId != null
                ? jdbc.queryForList("""
                    SELECT f.floor_no, r.status, COALESCE(r.build_area, 0) AS build_area, COALESCE(r.rent_area, 0) AS rent_area
                    FROM biz_room r
                    LEFT JOIN biz_floor f ON f.id = r.floor_id AND f.deleted = 0
                    WHERE r.deleted = 0 AND r.project_id = ?
                    """, resolvedProjectId)
                : List.of();
        if (roomRows.isEmpty()) {
            roomRows = jdbc.queryForList("""
                    SELECT f.floor_no, r.status, COALESCE(r.build_area, 0) AS build_area, COALESCE(r.rent_area, 0) AS rent_area
                    FROM biz_room r
                    LEFT JOIN biz_floor f ON f.id = r.floor_id AND f.deleted = 0
                    WHERE r.deleted = 0
                    """);
        }

        BigDecimal roomBuildTotal = BigDecimal.ZERO;
        BigDecimal rentedArea = BigDecimal.ZERO;
        BigDecimal vacantArea = BigDecimal.ZERO;
        int rentedCount = 0;
        int vacantCount = 0;

        Map<Integer, BigDecimal> floorRentArea = new HashMap<>();
        Map<Integer, BigDecimal> floorVacantArea = new HashMap<>();
        Map<Integer, Integer> floorRentCnt = new HashMap<>();
        Map<Integer, Integer> floorVacantCnt = new HashMap<>();

        for (Map<String, Object> r : roomRows) {
            int st = r.get("status") == null ? 0 : ((Number) r.get("status")).intValue();
            BigDecimal bArea = toDec(r.get("build_area"));
            BigDecimal rArea = toDec(r.get("rent_area"));
            BigDecimal effArea = bArea.signum() > 0 ? bArea : rArea;
            roomBuildTotal = roomBuildTotal.add(effArea);

            Integer floorNo = r.get("floor_no") == null ? null : ((Number) r.get("floor_no")).intValue();
            if (st == 5) {
                rentedCount++;
                rentedArea = rentedArea.add(effArea);
                if (floorNo != null) {
                    floorRentArea.merge(floorNo, effArea, BigDecimal::add);
                    floorRentCnt.merge(floorNo, 1, Integer::sum);
                }
            } else if (st == 1) {
                vacantCount++;
                vacantArea = vacantArea.add(effArea);
                if (floorNo != null) {
                    floorVacantArea.merge(floorNo, effArea, BigDecimal::add);
                    floorVacantCnt.merge(floorNo, 1, Integer::sum);
                }
            }
        }

        // 3. 在租计费合同台账（eng_lease_contract）与正式合同（biz_contract）
        BigDecimal contractLeaseArea = BigDecimal.ZERO;
        long leaseContractActive = 0;
        List<String> activeContractUnits = new ArrayList<>();
        try {
            List<Map<String, Object>> lcRows = jdbc.queryForList(
                    "SELECT unit_name, COALESCE(lease_area, 0) AS lease_area FROM eng_lease_contract WHERE status=1 AND deleted=0");
            leaseContractActive = lcRows.size();
            for (Map<String, Object> lc : lcRows) {
                contractLeaseArea = contractLeaseArea.add(toDec(lc.get("lease_area")));
                if (lc.get("unit_name") != null) activeContractUnits.add(String.valueOf(lc.get("unit_name")));
            }
        } catch (Exception ignored) {
            // 兼容仅含基础表结构的精简测试库
        }
        long bizContractExecuting = resolvedProjectId != null
                ? count("SELECT COUNT(*) FROM biz_contract WHERE status=5 AND deleted=0 AND project_id=?", resolvedProjectId)
                : count("SELECT COUNT(*) FROM biz_contract WHERE status=5 AND deleted=0");
        long executingContracts = bizContractExecuting > 0 ? bizContractExecuting : leaseContractActive;

        // 4. 园区总面积口径：优先项目管理维护面积，且不小于房源实测管理面积与在租合同计租面积
        BigDecimal totalArea = projArea;
        if (roomBuildTotal.compareTo(totalArea) > 0) totalArea = roomBuildTotal;
        if (contractLeaseArea.compareTo(totalArea) > 0) totalArea = contractLeaseArea;

        // 5. 园区综合出租率：优先按房源租控面积口径（在租 / (在租 + 待租)），全在租即 100.0%
        BigDecimal rentableArea = rentedArea.add(vacantArea);
        BigDecimal occupancyRate;
        if (rentableArea.signum() > 0) {
            occupancyRate = rentedArea.multiply(BigDecimal.valueOf(100))
                    .divide(rentableArea, 1, RoundingMode.HALF_UP);
        } else if (rentedCount + vacantCount > 0) {
            occupancyRate = BigDecimal.valueOf(rentedCount * 100.0 / (rentedCount + vacantCount))
                    .setScale(1, RoundingMode.HALF_UP);
        } else if (contractLeaseArea.signum() > 0 && totalArea.signum() > 0) {
            BigDecimal pct = contractLeaseArea.multiply(BigDecimal.valueOf(100))
                    .divide(totalArea, 1, RoundingMode.HALF_UP);
            occupancyRate = pct.compareTo(BigDecimal.valueOf(100)) > 0 ? BigDecimal.valueOf(100.0) : pct;
        } else {
            occupancyRate = BigDecimal.ZERO;
        }

        // 6. 分楼层出租率（1F–7F）
        boolean parkFull = occupancyRate.compareTo(new BigDecimal("99.9")) >= 0;
        List<Map<String, Object>> floors = new ArrayList<>();
        for (int fNo = 1; fNo <= 7; fNo++) {
            BigDecimal fRent = floorRentArea.getOrDefault(fNo, BigDecimal.ZERO);
            BigDecimal fVac = floorVacantArea.getOrDefault(fNo, BigDecimal.ZERO);
            int fRentCnt = floorRentCnt.getOrDefault(fNo, 0);
            int fVacCnt = floorVacantCnt.getOrDefault(fNo, 0);
            BigDecimal fTotal = fRent.add(fVac);
            BigDecimal fOcc;
            if (fTotal.signum() > 0) {
                fOcc = fRent.multiply(BigDecimal.valueOf(100)).divide(fTotal, 1, RoundingMode.HALF_UP);
            } else if (fRentCnt + fVacCnt > 0) {
                fOcc = BigDecimal.valueOf(fRentCnt * 100.0 / (fRentCnt + fVacCnt)).setScale(1, RoundingMode.HALF_UP);
            } else if (parkFull || floorMentionedInContracts(fNo, activeContractUnits)) {
                fOcc = new BigDecimal("100.0");
            } else {
                fOcc = occupancyRate;
            }
            Map<String, Object> fm = new LinkedHashMap<>();
            fm.put("floorNo", fNo);
            fm.put("label", fNo + "F");
            fm.put("occupancy", fOcc);
            fm.put("rentedArea", fRent.setScale(2, RoundingMode.HALF_UP));
            fm.put("totalArea", fTotal.setScale(2, RoundingMode.HALF_UP));
            floors.add(fm);
        }

        // 7. 近期租金收缴趋势（优先取租金通知单实收口径，无则回退 fin_bill）
        List<Map<String, Object>> rentTrend = loadTwinRentTrend();

        out.put("projectId", resolvedProjectId);
        out.put("projectName", project != null && project.get("name") != null ? String.valueOf(project.get("name")) : "DIPARK 数智云仓产业园");
        out.put("projectAddress", project != null && project.get("address") != null ? String.valueOf(project.get("address")) : "广州市花都区炭步镇");
        out.put("totalArea", totalArea.setScale(2, RoundingMode.HALF_UP));
        out.put("manageArea", projManageArea.setScale(2, RoundingMode.HALF_UP));
        out.put("buildArea", projBuildArea.setScale(2, RoundingMode.HALF_UP));
        out.put("roomManageArea", roomBuildTotal.setScale(2, RoundingMode.HALF_UP));
        out.put("contractLeaseArea", contractLeaseArea.setScale(2, RoundingMode.HALF_UP));
        out.put("rentedArea", rentedArea.setScale(2, RoundingMode.HALF_UP));
        out.put("vacantArea", vacantArea.setScale(2, RoundingMode.HALF_UP));
        out.put("rentedCount", rentedCount);
        out.put("vacantCount", vacantCount);
        out.put("occupancyRate", occupancyRate);
        out.put("executingContracts", executingContracts);
        out.put("floors", floors);
        out.put("rentTrend", rentTrend);
        return Result.ok(out);
    }

    private List<Map<String, Object>> loadTwinRentTrend() {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT period,
                           COALESCE(SUM(total_due), 0) AS billed,
                           COALESCE(SUM(COALESCE(received_amount, CASE WHEN payment_status = 1 THEN total_due ELSE 0 END)), 0) AS collected
                    FROM eng_lease_fee_notice
                    WHERE deleted = 0 AND fee_category = 'RENT' AND period IS NOT NULL AND period <> ''
                    GROUP BY period
                    ORDER BY period DESC
                    LIMIT 6
                    """);
            Collections.reverse(rows);
            for (Map<String, Object> r : rows) {
                String p = String.valueOf(r.get("period"));
                BigDecimal billed = toDec(r.get("billed"));
                BigDecimal collected = toDec(r.get("collected"));
                String monthLabel = p.length() >= 7 ? Integer.parseInt(p.substring(5, 7)) + "月" : p;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("period", p);
                m.put("month", monthLabel);
                m.put("billed", billed.divide(BigDecimal.valueOf(10000), 2, RoundingMode.HALF_UP));
                m.put("collected", collected.divide(BigDecimal.valueOf(10000), 2, RoundingMode.HALF_UP));
                out.add(m);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static boolean floorMentionedInContracts(int floorNo, List<String> units) {
        String[] cn = {"", "一", "二", "三", "四", "五", "六", "七"};
        String c = (floorNo >= 1 && floorNo < cn.length) ? cn[floorNo] : String.valueOf(floorNo);
        for (String u : units) {
            if (u == null) continue;
            if (u.contains("第" + c + "层") || u.contains(c + "层")
                    || u.contains("第" + floorNo + "层") || u.contains(floorNo + "层")
                    || u.toUpperCase(Locale.ROOT).contains(floorNo + "F")) {
                return true;
            }
        }
        return false;
    }

    private static BigDecimal toDec(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof BigDecimal bd) return bd;
        return new BigDecimal(String.valueOf(v));
    }
}
