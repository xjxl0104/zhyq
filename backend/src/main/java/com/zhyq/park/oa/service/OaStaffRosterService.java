package com.zhyq.park.oa.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffRosterMember;
import com.zhyq.park.oa.entity.OaStaffShift;
import com.zhyq.park.oa.entity.OaStaffShiftConfig;
import com.zhyq.park.oa.mapper.OaParkStaffMapper;
import com.zhyq.park.oa.mapper.OaStaffRosterMemberMapper;
import com.zhyq.park.oa.mapper.OaStaffShiftConfigMapper;
import com.zhyq.park.oa.mapper.OaStaffShiftMapper;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 员工月度排班表服务：
 * 1. 按月查询清晰排班矩阵（参考「编号/姓名/岗位/联系方式 + 1~31日 + 早班/晚班/休/假/出勤汇总」格式）；
 * 2. 支持手动/拖拽上传 Excel(.xlsx/.xls) 与 CSV 排班表（兼容单月/多月Sheet及多月纵向块，自动匹配或补建员工）；
 * 3. 输出排班可视化分析数据（人均出勤、早晚班构成、每日在岗兵力走势、岗位出勤分布、连续上班与缺口预警）；
 * 4. 支持按月导出标准排班表 Excel / 下载导入模板 / 一键复制上月排班。
 */
@Service
@RequiredArgsConstructor
public class OaStaffRosterService {

    private static final Pattern YM_CN_PATTERN = Pattern.compile("(20\\d{2})\\s*年\\s*(\\d{1,2})\\s*月");
    private static final Pattern YM_DASH_PATTERN = Pattern.compile("(20\\d{2})[-/.](\\d{1,2})");
    private static final Pattern UNIT_HINT_PATTERN = Pattern.compile("20\\d{2}\\s*年\\s*\\d{1,2}\\s*月\\s*([\\u4e00-\\u9fa5A-Za-z0-9\\-_]{2,20}?)排班");
    private static final String[] DOW_LABELS = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private final OaParkStaffMapper staffMapper;
    private final OaStaffShiftMapper shiftMapper;
    @Autowired(required = false)
    private OaStaffRosterMemberMapper rosterMemberMapper;
    @Autowired(required = false)
    private OaStaffShiftConfigMapper shiftConfigMapper;

    public record CopyMonthReq(String targetMonth, Boolean overwrite) {}

    public record AddRosterMemberReq(
            String month,
            Long staffId,
            String name,
            String position,
            String phone,
            String unitName,
            String department
    ) {}

    public record RemoveRosterMemberReq(String month, Long staffId, Boolean clearShifts) {}

    public record ResetRosterMembersReq(String month) {}

    // ------------------------------------------------------------------ 班次工作时间配置（早班/晚班/机动班）

    @Transactional
    public List<OaStaffShiftConfig> listShiftConfigs() {
        if (shiftConfigMapper == null) {
            return defaultShiftConfigs();
        }
        List<OaStaffShiftConfig> existing = shiftConfigMapper.selectList(
                new LambdaQueryWrapper<OaStaffShiftConfig>()
                        .orderByAsc(OaStaffShiftConfig::getSortOrder)
                        .orderByAsc(OaStaffShiftConfig::getId));
        if (existing.isEmpty()) {
            List<OaStaffShiftConfig> defaults = defaultShiftConfigs();
            for (OaStaffShiftConfig cfg : defaults) {
                shiftConfigMapper.insert(cfg);
            }
            return defaults;
        }
        // 确保 MORNING / NIGHT / FLEX 三项核心班次均存在
        Set<String> codes = new HashSet<>();
        for (OaStaffShiftConfig c : existing) codes.add(normCode(c.getShiftCode()));
        boolean added = false;
        for (OaStaffShiftConfig def : defaultShiftConfigs()) {
            if (!codes.contains(def.getShiftCode())) {
                shiftConfigMapper.insert(def);
                added = true;
            }
        }
        return added
                ? shiftConfigMapper.selectList(new LambdaQueryWrapper<OaStaffShiftConfig>()
                        .orderByAsc(OaStaffShiftConfig::getSortOrder)
                        .orderByAsc(OaStaffShiftConfig::getId))
                : existing;
    }

    @Transactional(rollbackFor = Exception.class)
    public List<OaStaffShiftConfig> saveShiftConfigs(List<OaStaffShiftConfig> reqList) {
        if (reqList == null || reqList.isEmpty()) {
            throw new BizException("请提供班次工作时间配置");
        }
        if (shiftConfigMapper == null) return reqList;
        List<OaStaffShiftConfig> current = listShiftConfigs();
        Map<String, OaStaffShiftConfig> byCode = new HashMap<>();
        for (OaStaffShiftConfig c : current) {
            byCode.put(normCode(c.getShiftCode()), c);
        }
        int seq = 10;
        for (OaStaffShiftConfig item : reqList) {
            if (item == null || !StringUtils.hasText(item.getShiftCode())) continue;
            String code = normCode(item.getShiftCode());
            OaStaffShiftConfig target = byCode.get(code);
            if (target == null) {
                target = new OaStaffShiftConfig();
                target.setShiftCode(code);
            }
            target.setShiftName(StringUtils.hasText(item.getShiftName()) ? item.getShiftName().trim() : code);
            target.setShortLabel(StringUtils.hasText(item.getShortLabel()) ? item.getShortLabel().trim() : shortLabelOf(code));
            target.setStartTime(nvl(item.getStartTime()));
            target.setEndTime(nvl(item.getEndTime()));
            target.setSortOrder(item.getSortOrder() != null ? item.getSortOrder() : seq);
            target.setEnabled(item.getEnabled() != null ? item.getEnabled() : 1);
            target.setRemark(nvl(item.getRemark()));
            if (target.getId() == null) {
                shiftConfigMapper.insert(target);
            } else {
                shiftConfigMapper.updateById(target);
            }
            seq += 10;
        }
        return listShiftConfigs();
    }

    private List<OaStaffShiftConfig> defaultShiftConfigs() {
        return List.of(
                makeDefaultCfg("MORNING", "早班", "早", "07:00", "19:00", 10),
                makeDefaultCfg("NIGHT", "晚班", "晚", "19:00", "07:00", 20),
                makeDefaultCfg("FLEX", "机动班", "机", "09:00", "18:00", 30)
        );
    }

    private OaStaffShiftConfig makeDefaultCfg(String code, String name, String label, String start, String end, int sort) {
        OaStaffShiftConfig c = new OaStaffShiftConfig();
        c.setShiftCode(code);
        c.setShiftName(name);
        c.setShortLabel(label);
        c.setStartTime(start);
        c.setEndTime(end);
        c.setSortOrder(sort);
        c.setEnabled(1);
        c.setRemark("");
        return c;
    }

    // ------------------------------------------------------------------ 按月增减排班人员（下月默认取员工信息表在职人员）

    @Transactional(rollbackFor = Exception.class)
    public OaParkStaff addRosterMember(AddRosterMemberReq req) {
        if (req == null) throw new BizException("请求参数不能为空");
        YearMonth ym = parseYearMonth(req.month());
        String month = ym.toString();

        OaParkStaff staff;
        if (req.staffId() != null) {
            staff = staffMapper.selectById(req.staffId());
            if (staff == null) throw new BizException("所选员工不存在");
        } else {
            if (!StringUtils.hasText(req.name())) {
                throw new BizException("请选择已有员工或填写新员工姓名");
            }
            staff = new OaParkStaff();
            staff.setName(req.name().trim());
            staff.setStaffNo("YG" + (System.currentTimeMillis() % 1_000_000));
            staff.setUnitName(StringUtils.hasText(req.unitName()) ? req.unitName().trim() : "园区运营团队");
            staff.setPosition(nvl(req.position()));
            staff.setDepartment(StringUtils.hasText(req.department()) ? req.department().trim() : inferDepartment(req.position()));
            staff.setPhone(normalizePhone(req.phone()));
            staff.setEmploymentType("FULL_TIME");
            staff.setWorkStatus("ON_DUTY");
            staffMapper.insert(staff);
        }

        if (rosterMemberMapper != null) {
            OaStaffRosterMember existing = rosterMemberMapper.selectOne(new LambdaQueryWrapper<OaStaffRosterMember>()
                    .eq(OaStaffRosterMember::getRosterMonth, month)
                    .eq(OaStaffRosterMember::getStaffId, staff.getId())
                    .last("LIMIT 1"));
            if (existing == null) {
                OaStaffRosterMember mem = new OaStaffRosterMember();
                mem.setRosterMonth(month);
                mem.setStaffId(staff.getId());
                mem.setMemberMode(OaStaffRosterMember.MODE_INCLUDED);
                mem.setSortOrder(100);
                rosterMemberMapper.insert(mem);
            } else {
                existing.setMemberMode(OaStaffRosterMember.MODE_INCLUDED);
                rosterMemberMapper.updateById(existing);
            }
        }
        return staff;
    }

    @Transactional(rollbackFor = Exception.class)
    public void removeRosterMember(RemoveRosterMemberReq req) {
        if (req == null || req.staffId() == null) {
            throw new BizException("请选择要移出本月排班的员工");
        }
        YearMonth ym = parseYearMonth(req.month());
        String month = ym.toString();

        if (rosterMemberMapper != null) {
            OaStaffRosterMember existing = rosterMemberMapper.selectOne(new LambdaQueryWrapper<OaStaffRosterMember>()
                    .eq(OaStaffRosterMember::getRosterMonth, month)
                    .eq(OaStaffRosterMember::getStaffId, req.staffId())
                    .last("LIMIT 1"));
            if (existing == null) {
                OaStaffRosterMember mem = new OaStaffRosterMember();
                mem.setRosterMonth(month);
                mem.setStaffId(req.staffId());
                mem.setMemberMode(OaStaffRosterMember.MODE_EXCLUDED);
                mem.setSortOrder(100);
                rosterMemberMapper.insert(mem);
            } else {
                existing.setMemberMode(OaStaffRosterMember.MODE_EXCLUDED);
                rosterMemberMapper.updateById(existing);
            }
        }
        if (Boolean.TRUE.equals(req.clearShifts())) {
            shiftMapper.delete(new LambdaQueryWrapper<OaStaffShift>()
                    .eq(OaStaffShift::getStaffId, req.staffId())
                    .ge(OaStaffShift::getShiftDate, ym.atDay(1))
                    .le(OaStaffShift::getShiftDate, ym.atEndOfMonth()));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void resetRosterMembers(String monthStr) {
        YearMonth ym = parseYearMonth(monthStr);
        if (rosterMemberMapper != null) {
            rosterMemberMapper.delete(new LambdaQueryWrapper<OaStaffRosterMember>()
                    .eq(OaStaffRosterMember::getRosterMonth, ym.toString()));
        }
    }

    // ------------------------------------------------------------------ 月度排班与可视化分析

    public Map<String, Object> getMonthlyRoster(String monthStr, String unitName, String position, String keyword) {
        YearMonth ym = parseYearMonth(monthStr);
        LocalDate firstDay = ym.atDay(1);
        LocalDate lastDay = ym.atEndOfMonth();
        int daysInMonth = ym.lengthOfMonth();

        // 统计系统中已有排班记录的所有月份，方便前端快捷切换
        List<OaStaffShift> allShiftDates = shiftMapper.selectList(
                new LambdaQueryWrapper<OaStaffShift>().select(OaStaffShift::getShiftDate));
        TreeSet<String> availableMonths = new TreeSet<>();
        for (OaStaffShift s : allShiftDates) {
            if (s.getShiftDate() != null) {
                availableMonths.add(YearMonth.from(s.getShiftDate()).toString());
            }
        }
        availableMonths.add(YearMonth.now().toString());
        availableMonths.add(ym.toString());

        // 当月全部排班记录
        List<OaStaffShift> monthShiftsAll = shiftMapper.selectList(new LambdaQueryWrapper<OaStaffShift>()
                .ge(OaStaffShift::getShiftDate, firstDay)
                .le(OaStaffShift::getShiftDate, lastDay)
                .orderByAsc(OaStaffShift::getShiftDate)
                .orderByAsc(OaStaffShift::getId));
        Set<Long> scheduledIdsInMonth = new HashSet<>();
        for (OaStaffShift s : monthShiftsAll) {
            if (s.getStaffId() != null) scheduledIdsInMonth.add(s.getStaffId());
        }

        // 读取当月排班人员增减记录（未调整的月份如下个月默认取员工信息表在职人员）
        Set<Long> includedInMonth = new HashSet<>();
        Set<Long> excludedInMonth = new HashSet<>();
        if (rosterMemberMapper != null) {
            List<OaStaffRosterMember> mems = rosterMemberMapper.selectList(
                    new LambdaQueryWrapper<OaStaffRosterMember>()
                            .eq(OaStaffRosterMember::getRosterMonth, ym.toString()));
            for (OaStaffRosterMember m : mems) {
                if (m.getStaffId() == null) continue;
                if (OaStaffRosterMember.MODE_EXCLUDED.equalsIgnoreCase(m.getMemberMode())) {
                    excludedInMonth.add(m.getStaffId());
                } else {
                    includedInMonth.add(m.getStaffId());
                }
            }
        }

        // 查询员工（默认 = 员工信息表在职员工 + 当月有排班/手动加入员工 - 当月移出员工）
        LambdaQueryWrapper<OaParkStaff> sq = new LambdaQueryWrapper<OaParkStaff>()
                .eq(StringUtils.hasText(unitName), OaParkStaff::getUnitName, nvl(unitName))
                .eq(StringUtils.hasText(position), OaParkStaff::getPosition, nvl(position))
                .orderByAsc(OaParkStaff::getId);
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            sq.and(w -> w.like(OaParkStaff::getName, kw)
                    .or().like(OaParkStaff::getPhone, kw)
                    .or().like(OaParkStaff::getPosition, kw)
                    .or().like(OaParkStaff::getUnitName, kw)
                    .or().like(OaParkStaff::getStaffNo, kw));
        }
        List<OaParkStaff> staffList = staffMapper.selectList(sq).stream()
                .filter(s -> !excludedInMonth.contains(s.getId()))
                .filter(s -> !"RESIGNED".equalsIgnoreCase(s.getWorkStatus())
                        || scheduledIdsInMonth.contains(s.getId())
                        || includedInMonth.contains(s.getId()))
                .toList();

        List<OaStaffShiftConfig> shiftConfigs = listShiftConfigs();

        Set<Long> staffIdSet = new HashSet<>();
        for (OaParkStaff st : staffList) staffIdSet.add(st.getId());

        Map<Long, Map<Integer, OaStaffShift>> shiftByStaffDay = new HashMap<>();
        List<OaStaffShift> filteredShifts = new ArrayList<>();
        for (OaStaffShift s : monthShiftsAll) {
            if (!staffIdSet.contains(s.getStaffId()) || s.getShiftDate() == null) continue;
            filteredShifts.add(s);
            shiftByStaffDay
                    .computeIfAbsent(s.getStaffId(), k -> new HashMap<>())
                    .put(s.getShiftDate().getDayOfMonth(), s);
        }

        // 每日列头与每日在岗汇总
        List<Map<String, Object>> days = new ArrayList<>();
        int[] dayMorning = new int[daysInMonth + 1];
        int[] dayNight = new int[daysInMonth + 1];
        int[] dayFlex = new int[daysInMonth + 1];
        int[] dayOtherWork = new int[daysInMonth + 1];
        int[] dayRest = new int[daysInMonth + 1];
        int[] dayLeave = new int[daysInMonth + 1];

        for (OaStaffShift s : filteredShifts) {
            int d = s.getShiftDate().getDayOfMonth();
            String code = normCode(s.getShiftCode());
            switch (code) {
                case "MORNING" -> dayMorning[d]++;
                case "NIGHT" -> dayNight[d]++;
                case "FLEX" -> dayFlex[d]++;
                case "DAY", "EVENING" -> dayOtherWork[d]++;
                case "REST" -> dayRest[d]++;
                case "SICK", "LEAVE" -> dayLeave[d]++;
                default -> {}
            }
        }

        LocalDate today = LocalDate.now();
        for (int d = 1; d <= daysInMonth; d++) {
            LocalDate date = ym.atDay(d);
            DayOfWeek dow = date.getDayOfWeek();
            Map<String, Object> dm = new LinkedHashMap<>();
            dm.put("day", d);
            dm.put("date", date.toString());
            dm.put("dow", DOW_LABELS[dow.getValue()]);
            dm.put("isWeekend", dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY);
            dm.put("isToday", date.equals(today));
            dm.put("morningCount", dayMorning[d]);
            dm.put("nightCount", dayNight[d]);
            dm.put("flexCount", dayFlex[d]);
            dm.put("otherWorkCount", dayOtherWork[d]);
            dm.put("workCount", dayMorning[d] + dayNight[d] + dayFlex[d] + dayOtherWork[d]);
            dm.put("restCount", dayRest[d]);
            dm.put("leaveCount", dayLeave[d]);
            days.add(dm);
        }

        // 每人月度统计 + 岗位汇总 + 预警
        List<Map<String, Object>> staffRows = new ArrayList<>();
        Map<String, int[]> posAgg = new LinkedHashMap<>(); // [staffCount, morning, night, flex, otherWork, rest, leave]
        List<Map<String, Object>> alerts = new ArrayList<>();

        int totalMorning = 0, totalNight = 0, totalFlex = 0, totalOtherWork = 0, totalRest = 0, totalLeaveSick = 0;
        int scheduledStaffCount = 0;
        int globalMaxConsecutive = 0;

        for (OaParkStaff st : staffList) {
            Map<Integer, OaStaffShift> smap = shiftByStaffDay.getOrDefault(st.getId(), Map.of());
            int mCnt = 0, nCnt = 0, fCnt = 0, oCnt = 0, rCnt = 0, sCnt = 0, lCnt = 0, inCnt = 0, outCnt = 0;
            int curStreak = 0, maxStreak = 0;

            Map<String, Object> dayCells = new LinkedHashMap<>();
            for (int d = 1; d <= daysInMonth; d++) {
                OaStaffShift sh = smap.get(d);
                if (sh == null) {
                    curStreak = 0;
                    continue;
                }
                String code = normCode(sh.getShiftCode());
                Map<String, Object> cell = new LinkedHashMap<>();
                cell.put("id", sh.getId());
                cell.put("shiftCode", code);
                cell.put("shiftName", nvl(sh.getShiftName()));
                cell.put("shortLabel", shortLabelOf(code));
                cell.put("startTime", nvl(sh.getStartTime()));
                cell.put("endTime", nvl(sh.getEndTime()));
                cell.put("postArea", nvl(sh.getPostArea()));
                cell.put("remark", nvl(sh.getRemark()));
                dayCells.put(String.valueOf(d), cell);

                boolean isWork = false;
                switch (code) {
                    case "MORNING" -> { mCnt++; isWork = true; }
                    case "NIGHT" -> { nCnt++; isWork = true; }
                    case "FLEX" -> { fCnt++; isWork = true; }
                    case "DAY", "EVENING" -> { oCnt++; isWork = true; }
                    case "REST" -> rCnt++;
                    case "SICK" -> sCnt++;
                    case "LEAVE" -> lCnt++;
                    case "ONBOARD" -> inCnt++;
                    case "RESIGNED" -> outCnt++;
                    default -> {}
                }
                if (isWork) {
                    curStreak++;
                    if (curStreak > maxStreak) maxStreak = curStreak;
                } else {
                    curStreak = 0;
                }
            }

            int workDays = mCnt + nCnt + fCnt + oCnt;
            if (!smap.isEmpty()) scheduledStaffCount++;
            totalMorning += mCnt;
            totalNight += nCnt;
            totalFlex += fCnt;
            totalOtherWork += oCnt;
            totalRest += rCnt;
            totalLeaveSick += (sCnt + lCnt);
            if (maxStreak > globalMaxConsecutive) globalMaxConsecutive = maxStreak;

            double nightRatio = workDays == 0 ? 0.0 : Math.round(nCnt * 1000.0 / workDays) / 10.0;

            String posKey = StringUtils.hasText(st.getPosition()) ? st.getPosition().trim() : "未设岗位";
            int[] pa = posAgg.computeIfAbsent(posKey, k -> new int[7]);
            pa[0]++;
            pa[1] += mCnt;
            pa[2] += nCnt;
            pa[3] += fCnt;
            pa[4] += oCnt;
            pa[5] += rCnt;
            pa[6] += (sCnt + lCnt);

            if (maxStreak >= 10) {
                alerts.add(Map.of(
                        "level", "danger",
                        "type", "连续上班预警",
                        "message", st.getName() + "（" + posKey + "）本月最长连续上班 " + maxStreak + " 天，建议合理安排轮休"
                ));
            } else if (maxStreak >= 8) {
                alerts.add(Map.of(
                        "level", "warning",
                        "type", "连续上班提醒",
                        "message", st.getName() + "（" + posKey + "）本月最长连续上班 " + maxStreak + " 天"
                ));
            }
            if (nCnt >= 15 && nightRatio >= 65.0) {
                alerts.add(Map.of(
                        "level", "warning",
                        "type", "夜班集中提醒",
                        "message", st.getName() + " 本月晚班 " + nCnt + " 天（占出勤 " + nightRatio + "%），建议下月均衡换班"
                ));
            }

            Map<String, Object> sr = new LinkedHashMap<>();
            sr.put("staffId", st.getId());
            sr.put("staffNo", nvl(st.getStaffNo()));
            sr.put("name", nvl(st.getName()));
            sr.put("unitName", nvl(st.getUnitName()));
            sr.put("department", nvl(st.getDepartment()));
            sr.put("position", nvl(st.getPosition()));
            sr.put("phone", nvl(st.getPhone()));
            sr.put("workStatus", nvl(st.getWorkStatus()));
            sr.put("morningDays", mCnt);
            sr.put("nightDays", nCnt);
            sr.put("flexDays", fCnt);
            sr.put("otherWorkDays", oCnt);
            sr.put("workDays", workDays);
            sr.put("restDays", rCnt);
            sr.put("sickDays", sCnt);
            sr.put("leaveDays", lCnt);
            sr.put("onboardDays", inCnt);
            sr.put("resignedDays", outCnt);
            sr.put("maxConsecutiveWorkDays", maxStreak);
            sr.put("nightRatio", nightRatio);
            sr.put("days", dayCells);
            staffRows.add(sr);
        }

        // 岗位汇总列表
        List<Map<String, Object>> positionBreakdown = new ArrayList<>();
        for (Map.Entry<String, int[]> e : posAgg.entrySet()) {
            int[] v = e.getValue();
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("position", e.getKey());
            pm.put("staffCount", v[0]);
            pm.put("morningDays", v[1]);
            pm.put("nightDays", v[2]);
            pm.put("flexDays", v[3]);
            pm.put("otherWorkDays", v[4]);
            pm.put("workDays", v[1] + v[2] + v[3] + v[4]);
            pm.put("restDays", v[5]);
            pm.put("leaveDays", v[6]);
            positionBreakdown.add(pm);
        }

        int totalWork = totalMorning + totalNight + totalFlex + totalOtherWork;
        double avgWorkDays = scheduledStaffCount == 0 ? 0.0 : Math.round(totalWork * 10.0 / scheduledStaffCount) / 10.0;
        double avgRestDays = scheduledStaffCount == 0 ? 0.0 : Math.round(totalRest * 10.0 / scheduledStaffCount) / 10.0;

        // 每日晚班缺口提醒
        if (totalNight > 0) {
            List<String> zeroNightDays = new ArrayList<>();
            for (int d = 1; d <= daysInMonth; d++) {
                if ((dayMorning[d] + dayNight[d] + dayFlex[d] + dayOtherWork[d]) > 0 && dayNight[d] == 0) {
                    zeroNightDays.add(d + "日");
                }
            }
            if (!zeroNightDays.isEmpty() && zeroNightDays.size() <= 10) {
                alerts.add(Map.of(
                        "level", "danger",
                        "type", "晚班缺口预警",
                        "message", "本月 " + String.join("、", zeroNightDays) + " 暂无晚班排班，请核对夜班值守安排"
                ));
            }
        }

        Map<String, Object> analytics = new LinkedHashMap<>();
        analytics.put("totalStaff", staffRows.size());
        analytics.put("scheduledStaff", scheduledStaffCount);
        analytics.put("totalWorkShifts", totalWork);
        analytics.put("totalMorningShifts", totalMorning);
        analytics.put("totalNightShifts", totalNight);
        analytics.put("totalFlexShifts", totalFlex);
        analytics.put("totalOtherWorkShifts", totalOtherWork);
        analytics.put("totalRestShifts", totalRest);
        analytics.put("totalLeaveSickShifts", totalLeaveSick);
        analytics.put("avgWorkDays", avgWorkDays);
        analytics.put("avgRestDays", avgRestDays);
        analytics.put("maxConsecutiveWorkDays", globalMaxConsecutive);
        analytics.put("positionBreakdown", positionBreakdown);
        analytics.put("alerts", alerts);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("month", ym.toString());
        resp.put("year", ym.getYear());
        resp.put("monthValue", ym.getMonthValue());
        resp.put("daysInMonth", daysInMonth);
        resp.put("availableMonths", new ArrayList<>(availableMonths));
        resp.put("shiftConfigs", shiftConfigs);
        resp.put("hasCustomMembers", !includedInMonth.isEmpty() || !excludedInMonth.isEmpty());
        resp.put("days", days);
        resp.put("rows", staffRows);
        resp.put("analytics", analytics);
        return resp;
    }

    // ------------------------------------------------------------------ 上传导入排班表 (Excel & CSV, 单月/多月)

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> importRosterFile(MultipartFile file, String fallbackMonthStr, String defaultUnitName) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请上传有效的排班表文件（支持 .xlsx / .xls / .csv）");
        }
        String fileName = nvl(file.getOriginalFilename());
        YearMonth fallbackYm = StringUtils.hasText(fallbackMonthStr) ? parseYearMonth(fallbackMonthStr) : YearMonth.now();
        String lower = fileName.toLowerCase(Locale.ROOT);

        List<List<List<String>>> sheets;
        List<String> sheetNames = new ArrayList<>();
        try {
            byte[] bytes = file.getBytes();
            if (lower.endsWith(".csv") || lower.endsWith(".txt")) {
                sheets = List.of(parseCsvRows(bytes));
                sheetNames.add(fileName);
            } else {
                sheets = parseExcelSheets(bytes, sheetNames);
            }
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("解析排班表文件失败，请确认文件为标准 Excel 或 CSV 格式: " + e.getMessage());
        }

        // 预加载现有员工按姓名索引
        List<OaParkStaff> allStaff = staffMapper.selectList(new LambdaQueryWrapper<OaParkStaff>().orderByAsc(OaParkStaff::getId));
        Map<String, OaParkStaff> staffByName = new HashMap<>();
        for (OaParkStaff st : allStaff) {
            if (StringUtils.hasText(st.getName())) {
                staffByName.putIfAbsent(st.getName().trim(), st);
            }
        }

        TreeSet<String> importedMonths = new TreeSet<>();
        Set<Long> matchedStaffIds = new HashSet<>();
        Set<Long> createdStaffIds = new HashSet<>();
        int shiftCount = 0;

        for (int sIdx = 0; sIdx < sheets.size(); sIdx++) {
            List<List<String>> rows = sheets.get(sIdx);
            String sName = sIdx < sheetNames.size() ? sheetNames.get(sIdx) : "";
            YearMonth currentYm = extractYearMonth(sName, fallbackYm);
            String currentUnit = StringUtils.hasText(defaultUnitName) ? defaultUnitName.trim() : extractUnitHint(sName);

            int nameCol = -1;
            int posCol = -1;
            int phoneCol = -1;
            int remarkCol = -1;
            Map<Integer, Integer> dayCols = new LinkedHashMap<>();

            for (List<String> row : rows) {
                if (row == null || row.isEmpty()) continue;

                // 1) 检测是否是新的月份标题行（支持一个 CSV/Sheet 内纵向拼接多个月排班表）
                String firstNonEmpty = firstNonEmptyCell(row);
                YearMonth titleYm = extractYearMonth(firstNonEmpty, null);
                if (titleYm != null && (firstNonEmpty.contains("排班") || firstNonEmpty.contains("roster") || firstNonEmpty.contains("月"))) {
                    currentYm = titleYm;
                    if (!StringUtils.hasText(defaultUnitName)) {
                        String hint = extractUnitHint(firstNonEmpty);
                        if (StringUtils.hasText(hint)) currentUnit = hint;
                    }
                    // 重置列头等待新的表头行
                    nameCol = -1;
                    posCol = -1;
                    phoneCol = -1;
                    remarkCol = -1;
                    dayCols.clear();
                    continue;
                }

                // 2) 检测是否是表头行（包含“姓名”且包含日期数字列 1..31）
                HeaderLayout hdr = detectHeaderRow(row);
                if (hdr != null) {
                    nameCol = hdr.nameCol;
                    posCol = hdr.posCol;
                    phoneCol = hdr.phoneCol;
                    remarkCol = hdr.remarkCol;
                    dayCols = hdr.dayCols;
                    continue;
                }

                if (nameCol < 0 || dayCols.isEmpty()) continue;

                // 3) 解析员工行
                String name = cleanCell(getCell(row, nameCol));
                if (!StringUtils.hasText(name) || isIgnoredRow(name, firstNonEmpty)) {
                    continue;
                }
                String pos = posCol >= 0 ? cleanCell(getCell(row, posCol)) : "";
                String phone = phoneCol >= 0 ? normalizePhone(cleanCell(getCell(row, phoneCol))) : "";
                String rowRemark = remarkCol >= 0 ? cleanCell(getCell(row, remarkCol)) : "";

                // 检查该行是否至少包含一个有效班次（防止把纯编号空行或注释行当员工）
                Map<Integer, String> parsedDayShifts = new LinkedHashMap<>();
                for (Map.Entry<Integer, Integer> dc : dayCols.entrySet()) {
                    int day = dc.getValue();
                    if (day < 1 || day > currentYm.lengthOfMonth()) continue;
                    String rawVal = cleanCell(getCell(row, dc.getKey()));
                    String code = parseShiftSymbol(rawVal);
                    if (code != null) {
                        parsedDayShifts.put(day, code);
                    }
                }
                if (parsedDayShifts.isEmpty()) continue;

                OaParkStaff staff = staffByName.get(name);
                if (staff == null) {
                    staff = new OaParkStaff();
                    staff.setName(name);
                    staff.setStaffNo("YG" + (100000 + staffByName.size() + 1));
                    staff.setUnitName(StringUtils.hasText(currentUnit) ? currentUnit : "园区运营团队");
                    staff.setPosition(pos);
                    staff.setDepartment(inferDepartment(pos));
                    staff.setPhone(phone);
                    staff.setEmploymentType("FULL_TIME");
                    staff.setWorkStatus("ON_DUTY");
                    staffMapper.insert(staff);
                    staffByName.put(name, staff);
                    createdStaffIds.add(staff.getId());
                } else {
                    boolean dirty = false;
                    if (!StringUtils.hasText(staff.getPosition()) && StringUtils.hasText(pos)) {
                        staff.setPosition(pos);
                        dirty = true;
                    }
                    if (!StringUtils.hasText(staff.getPhone()) && StringUtils.hasText(phone)) {
                        staff.setPhone(phone);
                        dirty = true;
                    }
                    if (!StringUtils.hasText(staff.getUnitName()) && StringUtils.hasText(currentUnit)) {
                        staff.setUnitName(currentUnit);
                        dirty = true;
                    }
                    if (dirty) staffMapper.updateById(staff);
                    matchedStaffIds.add(staff.getId());
                }

                for (Map.Entry<Integer, String> entry : parsedDayShifts.entrySet()) {
                    LocalDate shiftDate = currentYm.atDay(entry.getKey());
                    upsertShift(staff.getId(), shiftDate, entry.getValue(), rowRemark);
                    shiftCount++;
                }
                importedMonths.add(currentYm.toString());
            }
        }

        if (shiftCount == 0) {
            throw new BizException("未从文件中识别到有效排班数据，请确认表头包含「姓名」及日期列（1~31）且单元格填写了早/晚/休等班次标识");
        }

        String focusMonth = importedMonths.contains(YearMonth.now().toString())
                ? YearMonth.now().toString()
                : importedMonths.last();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("importedMonths", new ArrayList<>(importedMonths));
        summary.put("monthCount", importedMonths.size());
        summary.put("staffMatched", matchedStaffIds.size());
        summary.put("staffCreated", createdStaffIds.size());
        summary.put("shiftCount", shiftCount);
        summary.put("focusMonth", focusMonth);
        return summary;
    }

    // ------------------------------------------------------------------ 导出月度排班表 / 模板下载

    public byte[] exportMonthlyRosterExcel(String monthStr, String unitName, String position, String keyword, boolean templateOnly) {
        YearMonth ym = parseYearMonth(monthStr);
        int daysInMonth = ym.lengthOfMonth();
        Map<String, Object> data = templateOnly ? null : getMonthlyRoster(monthStr, unitName, position, keyword);

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            String titlePrefix = StringUtils.hasText(unitName) ? unitName.trim() : "园区";
            String sheetName = ym.getYear() + "年" + ym.getMonthValue() + "月排班表";
            Sheet sheet = wb.createSheet(sheetName);

            // 样式
            CellStyle titleStyle = wb.createCellStyle();
            Font tf = wb.createFont();
            tf.setBold(true);
            tf.setFontHeightInPoints((short) 14);
            titleStyle.setFont(tf);
            titleStyle.setAlignment(HorizontalAlignment.CENTER);
            titleStyle.setVerticalAlignment(VerticalAlignment.CENTER);

            CellStyle headStyle = borderedStyle(wb, IndexedColors.PALE_BLUE.getIndex(), true);
            CellStyle subStyle = borderedStyle(wb, IndexedColors.GREY_25_PERCENT.getIndex(), false);
            CellStyle bodyStyle = borderedStyle(wb, null, false);
            CellStyle morningStyle = borderedStyle(wb, IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex(), false);
            CellStyle nightStyle = borderedStyle(wb, IndexedColors.LAVENDER.getIndex(), false);
            CellStyle restStyle = borderedStyle(wb, IndexedColors.LIGHT_GREEN.getIndex(), false);
            CellStyle leaveStyle = borderedStyle(wb, IndexedColors.LIGHT_YELLOW.getIndex(), false);

            int totalCols = 4 + daysInMonth + 6; // 编号 姓名 岗位 联系方式 + days + 早班 晚班 机动 休 假/病 出勤

            // Row 0: Title
            Row r0 = sheet.createRow(0);
            r0.setHeightInPoints(28);
            Cell c0 = r0.createCell(0);
            c0.setCellValue(ym.getYear() + "年" + ym.getMonthValue() + "月" + titlePrefix + "排班表");
            c0.setCellStyle(titleStyle);
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, totalCols - 1));

            // Row 1: Column Headers
            Row r1 = sheet.createRow(1);
            String[] leftHdr = {"编号", "姓名", "岗位", "联系方式"};
            for (int i = 0; i < leftHdr.length; i++) {
                Cell c = r1.createCell(i);
                c.setCellValue(leftHdr[i]);
                c.setCellStyle(headStyle);
            }
            for (int d = 1; d <= daysInMonth; d++) {
                Cell c = r1.createCell(3 + d);
                c.setCellValue(d);
                c.setCellStyle(headStyle);
            }
            String[] rightHdr = {"早班", "晚班", "机动", "休", "假/病", "出勤合计"};
            for (int i = 0; i < rightHdr.length; i++) {
                Cell c = r1.createCell(4 + daysInMonth + i);
                c.setCellValue(rightHdr[i]);
                c.setCellStyle(headStyle);
            }

            // Row 2: Weekday sub-header
            Row r2 = sheet.createRow(2);
            for (int i = 0; i < 4; i++) {
                Cell c = r2.createCell(i);
                c.setCellStyle(subStyle);
            }
            for (int d = 1; d <= daysInMonth; d++) {
                LocalDate dt = ym.atDay(d);
                Cell c = r2.createCell(3 + d);
                c.setCellValue(DOW_LABELS[dt.getDayOfWeek().getValue()]);
                c.setCellStyle(subStyle);
            }
            for (int i = 0; i < rightHdr.length; i++) {
                Cell c = r2.createCell(4 + daysInMonth + i);
                c.setCellStyle(subStyle);
            }

            int rowIdx = 3;
            if (templateOnly) {
                // 写入 2 行示例员工供直接填写上传
                String[][] samples = {
                        {"1", "张三", "队长", "13800138000"},
                        {"2", "李四", "保安员", "13900139000"}
                };
                for (String[] sp : samples) {
                    Row r = sheet.createRow(rowIdx++);
                    for (int i = 0; i < 4; i++) {
                        Cell c = r.createCell(i);
                        c.setCellValue(sp[i]);
                        c.setCellStyle(bodyStyle);
                    }
                    for (int d = 1; d <= daysInMonth; d++) {
                        Cell c = r.createCell(3 + d);
                        String sym = (d % 7 == 0) ? "休" : (sp[0].equals("1") ? "早" : "晚");
                        c.setCellValue(sym);
                        c.setCellStyle("休".equals(sym) ? restStyle : ("早".equals(sym) ? morningStyle : nightStyle));
                    }
                    for (int i = 0; i < 6; i++) {
                        r.createCell(4 + daysInMonth + i).setCellStyle(bodyStyle);
                    }
                }
            } else {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> staffRows = (List<Map<String, Object>>) data.get("rows");
                int seq = 1;
                for (Map<String, Object> sr : staffRows) {
                    Row r = sheet.createRow(rowIdx++);
                    Cell cSeq = r.createCell(0); cSeq.setCellValue(seq++); cSeq.setCellStyle(bodyStyle);
                    Cell cName = r.createCell(1); cName.setCellValue(String.valueOf(sr.getOrDefault("name", ""))); cName.setCellStyle(bodyStyle);
                    Cell cPos = r.createCell(2); cPos.setCellValue(String.valueOf(sr.getOrDefault("position", ""))); cPos.setCellStyle(bodyStyle);
                    Cell cPhone = r.createCell(3); cPhone.setCellValue(String.valueOf(sr.getOrDefault("phone", ""))); cPhone.setCellStyle(bodyStyle);

                    @SuppressWarnings("unchecked")
                    Map<String, Map<String, Object>> dayCells = (Map<String, Map<String, Object>>) sr.get("days");
                    for (int d = 1; d <= daysInMonth; d++) {
                        Cell c = r.createCell(3 + d);
                        Map<String, Object> cell = dayCells == null ? null : dayCells.get(String.valueOf(d));
                        if (cell != null) {
                            String code = String.valueOf(cell.getOrDefault("shiftCode", ""));
                            c.setCellValue(String.valueOf(cell.getOrDefault("shortLabel", "")));
                            if ("MORNING".equals(code)) c.setCellStyle(morningStyle);
                            else if ("NIGHT".equals(code)) c.setCellStyle(nightStyle);
                            else if ("REST".equals(code)) c.setCellStyle(restStyle);
                            else if ("SICK".equals(code) || "LEAVE".equals(code)) c.setCellStyle(leaveStyle);
                            else c.setCellStyle(bodyStyle);
                        } else {
                            c.setCellStyle(bodyStyle);
                        }
                    }

                    int base = 4 + daysInMonth;
                    setIntCell(r, base, ((Number) sr.getOrDefault("morningDays", 0)).intValue(), bodyStyle);
                    setIntCell(r, base + 1, ((Number) sr.getOrDefault("nightDays", 0)).intValue(), bodyStyle);
                    setIntCell(r, base + 2, ((Number) sr.getOrDefault("flexDays", 0)).intValue(), bodyStyle);
                    setIntCell(r, base + 3, ((Number) sr.getOrDefault("restDays", 0)).intValue(), bodyStyle);
                    int leaveSick = ((Number) sr.getOrDefault("sickDays", 0)).intValue()
                            + ((Number) sr.getOrDefault("leaveDays", 0)).intValue();
                    setIntCell(r, base + 4, leaveSick, bodyStyle);
                    setIntCell(r, base + 5, ((Number) sr.getOrDefault("workDays", 0)).intValue(), headStyle);
                }

                // 底部统计行
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> days = (List<Map<String, Object>>) data.get("days");
                Row foot = sheet.createRow(rowIdx);
                Cell fl = foot.createCell(0);
                fl.setCellValue("每日在岗");
                fl.setCellStyle(headStyle);
                for (int i = 1; i < 4; i++) foot.createCell(i).setCellStyle(headStyle);
                for (int d = 1; d <= daysInMonth; d++) {
                    int wc = ((Number) days.get(d - 1).getOrDefault("workCount", 0)).intValue();
                    setIntCell(foot, 3 + d, wc, headStyle);
                }
            }

            // 列宽
            sheet.setColumnWidth(0, 6 * 256);
            sheet.setColumnWidth(1, 11 * 256);
            sheet.setColumnWidth(2, 11 * 256);
            sheet.setColumnWidth(3, 14 * 256);
            for (int d = 1; d <= daysInMonth; d++) sheet.setColumnWidth(3 + d, 4 * 256 + 128);
            for (int i = 0; i < 6; i++) sheet.setColumnWidth(4 + daysInMonth + i, 8 * 256);

            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new BizException("导出排班表失败: " + e.getMessage());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int copyPreviousMonth(CopyMonthReq req) {
        YearMonth targetYm = parseYearMonth(req == null ? null : req.targetMonth());
        YearMonth prevYm = targetYm.minusMonths(1);
        boolean overwrite = req != null && Boolean.TRUE.equals(req.overwrite());

        List<OaStaffShift> prevShifts = shiftMapper.selectList(new LambdaQueryWrapper<OaStaffShift>()
                .ge(OaStaffShift::getShiftDate, prevYm.atDay(1))
                .le(OaStaffShift::getShiftDate, prevYm.atEndOfMonth()));
        if (prevShifts.isEmpty()) {
            throw new BizException(prevYm + " 暂无排班记录可复制");
        }
        int copied = 0;
        for (OaStaffShift src : prevShifts) {
            int day = src.getShiftDate().getDayOfMonth();
            if (day > targetYm.lengthOfMonth()) continue;
            LocalDate targetDate = targetYm.atDay(day);
            OaStaffShift existed = shiftMapper.selectOne(new LambdaQueryWrapper<OaStaffShift>()
                    .eq(OaStaffShift::getStaffId, src.getStaffId())
                    .eq(OaStaffShift::getShiftDate, targetDate)
                    .last("LIMIT 1"));
            if (existed != null && !overwrite) continue;
            upsertShift(src.getStaffId(), targetDate, src.getShiftCode(), src.getRemark());
            copied++;
        }
        return copied;
    }

    // ------------------------------------------------------------------ Helpers

    private void upsertShift(Long staffId, LocalDate shiftDate, String code, String remark) {
        String norm = normCode(code);
        OaStaffShiftConfig custom = shiftConfigMapper == null ? null : shiftConfigMapper.selectOne(
                new LambdaQueryWrapper<OaStaffShiftConfig>()
                        .eq(OaStaffShiftConfig::getShiftCode, norm)
                        .last("LIMIT 1"));
        OaStaffService.ShiftPreset preset = OaStaffService.SHIFT_PRESETS.get(norm);
        String name = (custom != null && StringUtils.hasText(custom.getShiftName())) ? custom.getShiftName().trim()
                : (preset != null ? preset.name() : norm);
        String start = (custom != null && StringUtils.hasText(custom.getStartTime())) ? custom.getStartTime().trim()
                : (preset != null ? preset.startTime() : "");
        String end = (custom != null && StringUtils.hasText(custom.getEndTime())) ? custom.getEndTime().trim()
                : (preset != null ? preset.endTime() : "");

        OaStaffShift existed = shiftMapper.selectOne(new LambdaQueryWrapper<OaStaffShift>()
                .eq(OaStaffShift::getStaffId, staffId)
                .eq(OaStaffShift::getShiftDate, shiftDate)
                .last("LIMIT 1"));
        if (existed == null) {
            OaStaffShift entity = new OaStaffShift();
            entity.setStaffId(staffId);
            entity.setShiftDate(shiftDate);
            entity.setShiftCode(norm);
            entity.setShiftName(name);
            entity.setStartTime(start);
            entity.setEndTime(end);
            entity.setPostArea("");
            entity.setRemark(nvl(remark));
            shiftMapper.insert(entity);
        } else {
            existed.setShiftCode(norm);
            existed.setShiftName(name);
            existed.setStartTime(start);
            existed.setEndTime(end);
            if (StringUtils.hasText(remark)) existed.setRemark(remark.trim());
            shiftMapper.updateById(existed);
        }
    }

    private record HeaderLayout(int nameCol, int posCol, int phoneCol, int remarkCol, Map<Integer, Integer> dayCols) {}

    private HeaderLayout detectHeaderRow(List<String> row) {
        int nameCol = -1, posCol = -1, phoneCol = -1, remarkCol = -1;
        Map<Integer, Integer> dayCols = new LinkedHashMap<>();
        int limit = Math.min(row.size(), 60);
        for (int i = 0; i < limit; i++) {
            String cell = cleanCell(row.get(i));
            if (!StringUtils.hasText(cell)) continue;
            if (nameCol < 0 && (cell.equals("姓名") || cell.equals("员工姓名") || cell.equals("员工"))) {
                nameCol = i;
            } else if (posCol < 0 && (cell.equals("岗位") || cell.equals("职位") || cell.equals("职务"))) {
                posCol = i;
            } else if (phoneCol < 0 && (cell.contains("联系") || cell.contains("手机") || cell.contains("电话"))) {
                phoneCol = i;
            } else if (remarkCol < 0 && cell.equals("备注")) {
                remarkCol = i;
            } else {
                Integer day = parseDayHeader(cell);
                if (day != null && !dayCols.containsValue(day)) {
                    dayCols.put(i, day);
                }
            }
        }
        if (nameCol >= 0 && dayCols.size() >= 3) {
            return new HeaderLayout(nameCol, posCol, phoneCol, remarkCol, dayCols);
        }
        return null;
    }

    private Integer parseDayHeader(String cell) {
        String s = cell.replace("日", "").replace("号", "").trim();
        if (!s.matches("\\d{1,2}")) return null;
        int d = Integer.parseInt(s);
        return (d >= 1 && d <= 31) ? d : null;
    }

    public static String parseShiftSymbol(String raw) {
        if (!StringUtils.hasText(raw)) return null;
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.equals("早") || s.equals("早班") || s.equals("MORNING") || s.equals("A")) return "MORNING";
        if (s.equals("晚") || s.equals("晚班") || s.equals("夜") || s.equals("夜班") || s.equals("NIGHT") || s.equals("N")) return "NIGHT";
        if (s.equals("机") || s.equals("机动") || s.equals("机动班") || s.equals("FLEX")) return "FLEX";
        if (s.equals("白") || s.equals("白班") || s.equals("常白") || s.equals("DAY")) return "DAY";
        if (s.equals("中") || s.equals("中班") || s.equals("EVENING")) return "EVENING";
        if (s.equals("休") || s.equals("休息") || s.equals("公休") || s.equals("轮休") || s.equals("REST")) return "REST";
        if (s.equals("病") || s.equals("病假") || s.equals("SICK")) return "SICK";
        if (s.equals("假") || s.equals("请假") || s.equals("事假") || s.equals("年假") || s.equals("调休") || s.equals("LEAVE")) return "LEAVE";
        if (s.equals("入") || s.equals("入职") || s.equals("新入") || s.equals("ONBOARD")) return "ONBOARD";
        if (s.equals("离") || s.equals("离职") || s.equals("RESIGNED")) return "RESIGNED";
        return null;
    }

    public static String shortLabelOf(String code) {
        return switch (normCode(code)) {
            case "MORNING" -> "早";
            case "NIGHT" -> "晚";
            case "FLEX" -> "机";
            case "DAY" -> "白";
            case "EVENING" -> "中";
            case "REST" -> "休";
            case "SICK" -> "病";
            case "LEAVE" -> "假";
            case "ONBOARD" -> "入";
            case "RESIGNED" -> "离";
            default -> code == null ? "" : code;
        };
    }

    private List<List<List<String>>> parseExcelSheets(byte[] bytes, List<String> sheetNames) throws Exception {
        List<List<List<String>>> allSheets = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
            for (int s = 0; s < wb.getNumberOfSheets(); s++) {
                Sheet sheet = wb.getSheetAt(s);
                sheetNames.add(sheet.getSheetName());
                List<List<String>> rows = new ArrayList<>();
                int lastRow = sheet.getLastRowNum();
                for (int r = 0; r <= lastRow; r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) continue;
                    int lastCell = Math.min(row.getLastCellNum(), 64);
                    List<String> cells = new ArrayList<>();
                    for (int c = 0; c < lastCell; c++) {
                        Cell cell = row.getCell(c);
                        cells.add(readCellText(cell, formatter, evaluator));
                    }
                    rows.add(cells);
                }
                allSheets.add(rows);
            }
        }
        return allSheets;
    }

    private String readCellText(Cell cell, DataFormatter formatter, FormulaEvaluator evaluator) {
        if (cell == null) return "";
        if (cell.getCellType() == CellType.NUMERIC && !DateUtil.isCellDateFormatted(cell)) {
            double v = cell.getNumericCellValue();
            if (Math.floor(v) == v && Math.abs(v) < 1e15) {
                return BigDecimal.valueOf(v).toBigInteger().toString();
            }
        }
        try {
            return formatter.formatCellValue(cell, evaluator);
        } catch (Exception e) {
            return formatter.formatCellValue(cell);
        }
    }

    private List<List<String>> parseCsvRows(byte[] bytes) {
        String text = decodeCsvText(bytes);
        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char ch = text.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(ch);
                }
            } else {
                if (ch == '"') {
                    inQuotes = true;
                } else if (ch == ',') {
                    if (currentRow.size() < 64) currentRow.add(field.toString());
                    field.setLength(0);
                } else if (ch == '\r') {
                    // ignore CR
                } else if (ch == '\n') {
                    if (currentRow.size() < 64) currentRow.add(field.toString());
                    field.setLength(0);
                    rows.add(currentRow);
                    currentRow = new ArrayList<>();
                } else {
                    field.append(ch);
                }
            }
        }
        if (field.length() > 0 || !currentRow.isEmpty()) {
            if (currentRow.size() < 64) currentRow.add(field.toString());
            rows.add(currentRow);
        }
        return rows;
    }

    private String decodeCsvText(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, Charset.forName("GB18030"));
        }
    }

    private YearMonth extractYearMonth(String text, YearMonth fallback) {
        if (!StringUtils.hasText(text)) return fallback;
        Matcher m1 = YM_CN_PATTERN.matcher(text);
        if (m1.find()) {
            int y = Integer.parseInt(m1.group(1));
            int mo = Integer.parseInt(m1.group(2));
            if (mo >= 1 && mo <= 12) return YearMonth.of(y, mo);
        }
        Matcher m2 = YM_DASH_PATTERN.matcher(text);
        if (m2.find()) {
            int y = Integer.parseInt(m2.group(1));
            int mo = Integer.parseInt(m2.group(2));
            if (mo >= 1 && mo <= 12) return YearMonth.of(y, mo);
        }
        return fallback;
    }

    private String extractUnitHint(String text) {
        if (!StringUtils.hasText(text)) return "";
        Matcher m = UNIT_HINT_PATTERN.matcher(text);
        return m.find() ? m.group(1).trim() : "";
    }

    private boolean isIgnoredRow(String name, String firstCell) {
        String check = name + " " + firstCell;
        return check.contains("备注说明") || check.contains("版权") || check.contains("Copyright")
                || check.contains("稻壳") || name.matches("周[一二三四五六日天]") || name.matches("\\d+");
    }

    private String inferDepartment(String pos) {
        if (!StringUtils.hasText(pos)) return "";
        if (pos.contains("保安") || pos.contains("队长") || pos.contains("安防")) return "安保部";
        if (pos.contains("电工") || pos.contains("工程") || pos.contains("维修")) return "工程部";
        if (pos.contains("保洁") || pos.contains("绿化")) return "环境部";
        if (pos.contains("经理") || pos.contains("主管") || pos.contains("客服")) return "物业管理部";
        return "";
    }

    private String normalizePhone(String raw) {
        if (!StringUtils.hasText(raw)) return "";
        String digits = raw.replaceAll("[^0-9\\-]", "");
        return digits.length() > 32 ? digits.substring(0, 32) : digits;
    }

    private String firstNonEmptyCell(List<String> row) {
        for (int i = 0; i < Math.min(row.size(), 10); i++) {
            String s = cleanCell(row.get(i));
            if (StringUtils.hasText(s)) return s;
        }
        return "";
    }

    private String getCell(List<String> row, int idx) {
        return (idx >= 0 && idx < row.size()) ? row.get(idx) : "";
    }

    private String cleanCell(String s) {
        return s == null ? "" : s.replace('\uFEFF', ' ').trim();
    }

    private CellStyle borderedStyle(Workbook wb, Short bgIdx, boolean bold) {
        CellStyle st = wb.createCellStyle();
        st.setAlignment(HorizontalAlignment.CENTER);
        st.setVerticalAlignment(VerticalAlignment.CENTER);
        st.setBorderTop(BorderStyle.THIN);
        st.setBorderBottom(BorderStyle.THIN);
        st.setBorderLeft(BorderStyle.THIN);
        st.setBorderRight(BorderStyle.THIN);
        if (bgIdx != null) {
            st.setFillForegroundColor(bgIdx);
            st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        }
        if (bold) {
            Font f = wb.createFont();
            f.setBold(true);
            st.setFont(f);
        }
        return st;
    }

    private void setIntCell(Row row, int col, int val, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(val);
        c.setCellStyle(style);
    }

    private YearMonth parseYearMonth(String raw) {
        if (!StringUtils.hasText(raw)) return YearMonth.now();
        try {
            return YearMonth.parse(raw.trim());
        } catch (Exception e) {
            throw new BizException("月份格式应为 YYYY-MM");
        }
    }

    private static String normCode(String code) {
        return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
    }

    private static String nvl(String s) {
        return s == null ? "" : s.trim();
    }
}
