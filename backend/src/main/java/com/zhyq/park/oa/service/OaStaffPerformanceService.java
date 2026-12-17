package com.zhyq.park.oa.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffPerfTemplate;
import com.zhyq.park.oa.entity.OaStaffPerformance;
import com.zhyq.park.oa.entity.OaStaffShift;
import com.zhyq.park.oa.mapper.OaParkStaffMapper;
import com.zhyq.park.oa.mapper.OaStaffPerfTemplateMapper;
import com.zhyq.park.oa.mapper.OaStaffPerformanceMapper;
import com.zhyq.park.oa.mapper.OaStaffShiftMapper;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 员工月度绩效管理服务：
 * - 支持灵活配置绩效评估模板（多维度与分值权重，便于按后续正式模板随时调整）；
 * - 按月展示全体录入员工绩效状态，默认当月，每月 25 号为评估节点；
 * - 线上逐人打分并联动展示当月排班出勤统计，支持草稿/提交与 Excel 汇总导出。
 */
@Service
@RequiredArgsConstructor
public class OaStaffPerformanceService {

    public static final int DEFAULT_EVAL_DAY = 25;

    public record PerfDimension(String key, String name, Integer weight, String desc) {}

    public record ScoreItem(String key, String name, Integer weight, BigDecimal score, String comment) {}

    public record SaveEvalReq(
            Long staffId,
            String perfMonth,
            Long templateId,
            List<ScoreItem> scores,
            BigDecimal totalScore,
            String grade,
            String evalStatus,
            String evaluatorName,
            LocalDate evalDate,
            String summaryComment,
            String improvementPlan
    ) {}

    private final OaStaffPerfTemplateMapper templateMapper;
    private final OaStaffPerformanceMapper perfMapper;
    private final OaParkStaffMapper staffMapper;
    private final OaStaffShiftMapper shiftMapper;
    private final ObjectMapper objectMapper;

    @Transactional
    public List<Map<String, Object>> listTemplates() {
        List<OaStaffPerfTemplate> list = templateMapper.selectList(
                new LambdaQueryWrapper<OaStaffPerfTemplate>()
                        .orderByDesc(OaStaffPerfTemplate::getIsDefault)
                        .orderByAsc(OaStaffPerfTemplate::getId));
        if (list.isEmpty()) {
            OaStaffPerfTemplate def = buildDefaultTemplate();
            templateMapper.insert(def);
            list = new ArrayList<>(List.of(def));
        }
        return list.stream().map(this::toTemplateMap).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveTemplate(OaStaffPerfTemplate req) {
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException("请填写绩效模板名称");
        }
        req.setName(req.getName().trim());
        req.setDepartmentScope(nvl(req.getDepartmentScope()));
        req.setPositionScope(nvl(req.getPositionScope()));
        if (req.getEvalDay() == null || req.getEvalDay() < 1 || req.getEvalDay() > 28) {
            req.setEvalDay(DEFAULT_EVAL_DAY);
        }
        List<PerfDimension> dims = parseDimensions(req.getItemsJson());
        if (dims.isEmpty()) {
            dims = defaultDimensions();
            req.setItemsJson(writeJson(dims));
        }
        int sumWeight = dims.stream().mapToInt(d -> d.weight() == null ? 0 : d.weight()).sum();
        req.setTotalScore(sumWeight > 0 ? sumWeight : 100);
        if (req.getIsDefault() == null) req.setIsDefault(0);
        if (req.getStatus() == null) req.setStatus(1);
        if (req.getRemark() == null) req.setRemark("");

        if (req.getIsDefault() == 1) {
            LambdaUpdateWrapper<OaStaffPerfTemplate> uw = new LambdaUpdateWrapper<OaStaffPerfTemplate>()
                    .set(OaStaffPerfTemplate::getIsDefault, 0);
            if (req.getId() != null) uw.ne(OaStaffPerfTemplate::getId, req.getId());
            templateMapper.update(null, uw);
        }
        if (req.getId() == null) {
            templateMapper.insert(req);
        } else {
            if (templateMapper.selectById(req.getId()) == null) {
                throw new BizException("绩效模板不存在");
            }
            templateMapper.updateById(req);
        }
        return toTemplateMap(templateMapper.selectById(req.getId()));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteTemplate(Long id) {
        if (id != null) {
            templateMapper.deleteById(id);
        }
    }

    @Transactional
    public Map<String, Object> getMonthlyBoard(String monthStr, String unitName, String position, String keyword) {
        YearMonth ym = parseMonth(monthStr);
        String month = ym.toString();
        List<OaStaffPerfTemplate> rawTemplates = loadAllTemplates();
        List<Map<String, Object>> templates = rawTemplates.stream().map(this::toTemplateMap).toList();
        Map<String, Object> defaultTpl = templates.get(0);
        int evalDay = defaultTpl.get("evalDay") instanceof Number n ? n.intValue() : DEFAULT_EVAL_DAY;
        LocalDate evalDate = ym.atDay(Math.min(evalDay, ym.lengthOfMonth()));

        List<OaStaffPerformance> monthRecords = perfMapper.selectList(
                new LambdaQueryWrapper<OaStaffPerformance>()
                        .eq(OaStaffPerformance::getPerfMonth, month));
        Map<Long, OaStaffPerformance> recordByStaff = monthRecords.stream()
                .collect(Collectors.toMap(OaStaffPerformance::getStaffId, r -> r, (a, b) -> b));

        LambdaQueryWrapper<OaParkStaff> sq = new LambdaQueryWrapper<OaParkStaff>()
                .eq(StringUtils.hasText(unitName), OaParkStaff::getUnitName, unitName == null ? "" : unitName.trim())
                .eq(StringUtils.hasText(position), OaParkStaff::getPosition, position == null ? "" : position.trim())
                .orderByAsc(OaParkStaff::getId);
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            sq.and(w -> w.like(OaParkStaff::getName, kw)
                    .or().like(OaParkStaff::getStaffNo, kw)
                    .or().like(OaParkStaff::getPosition, kw)
                    .or().like(OaParkStaff::getUnitName, kw)
                    .or().like(OaParkStaff::getPhone, kw));
        }
        List<OaParkStaff> staffList = staffMapper.selectList(sq).stream()
                .filter(s -> !"RESIGNED".equalsIgnoreCase(s.getWorkStatus()) || recordByStaff.containsKey(s.getId()))
                .toList();

        // 联动当月排班出勤统计，便于评估时参考
        Map<Long, Map<String, Integer>> rosterSummary = buildMonthlyRosterSummary(ym, staffList);

        List<Map<String, Object>> rows = new ArrayList<>();
        int submittedCount = 0;
        int draftCount = 0;
        BigDecimal scoreSum = BigDecimal.ZERO;
        Map<String, Integer> gradeCounts = new LinkedHashMap<>();
        for (String g : List.of("S", "A", "B", "C", "D")) gradeCounts.put(g, 0);

        for (OaParkStaff st : staffList) {
            OaStaffPerformance rec = recordByStaff.get(st.getId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("staffId", st.getId());
            row.put("staffNo", nvl(st.getStaffNo()));
            row.put("name", nvl(st.getName()));
            row.put("unitName", nvl(st.getUnitName()));
            row.put("department", nvl(st.getDepartment()));
            row.put("position", nvl(st.getPosition()));
            row.put("phone", nvl(st.getPhone()));
            row.put("workStatus", nvl(st.getWorkStatus()));
            row.put("attendance", rosterSummary.getOrDefault(st.getId(), emptyAttendance()));

            OaStaffPerfTemplate matchedTpl = matchTemplateForStaff(st, rawTemplates);
            row.put("matchedTemplateId", matchedTpl != null ? matchedTpl.getId() : defaultTpl.get("id"));
            row.put("matchedTemplateName", matchedTpl != null ? nvl(matchedTpl.getName()) : defaultTpl.get("name"));

            if (rec != null) {
                row.put("evalId", rec.getId());
                row.put("templateId", rec.getTemplateId());
                row.put("templateName", nvl(rec.getTemplateName()));
                row.put("scores", parseScores(rec.getScoresJson()));
                row.put("totalScore", rec.getTotalScore());
                row.put("grade", nvl(rec.getGrade()));
                row.put("evalStatus", nvl(rec.getEvalStatus()));
                row.put("evaluatorName", nvl(rec.getEvaluatorName()));
                row.put("evalDate", rec.getEvalDate() == null ? evalDate.toString() : rec.getEvalDate().toString());
                row.put("summaryComment", nvl(rec.getSummaryComment()));
                row.put("improvementPlan", nvl(rec.getImprovementPlan()));
                if ("SUBMITTED".equalsIgnoreCase(rec.getEvalStatus())) {
                    submittedCount++;
                    if (rec.getTotalScore() != null) scoreSum = scoreSum.add(rec.getTotalScore());
                    if (StringUtils.hasText(rec.getGrade()) && gradeCounts.containsKey(rec.getGrade())) {
                        gradeCounts.merge(rec.getGrade(), 1, Integer::sum);
                    }
                } else {
                    draftCount++;
                }
            } else {
                row.put("evalId", null);
                row.put("templateId", matchedTpl != null ? matchedTpl.getId() : defaultTpl.get("id"));
                row.put("templateName", matchedTpl != null ? nvl(matchedTpl.getName()) : defaultTpl.get("name"));
                row.put("scores", List.of());
                row.put("totalScore", null);
                row.put("grade", "");
                row.put("evalStatus", "PENDING");
                row.put("evaluatorName", "");
                row.put("evalDate", evalDate.toString());
                row.put("summaryComment", "");
                row.put("improvementPlan", "");
            }
            rows.add(row);
        }

        int totalCount = rows.size();
        int pendingCount = Math.max(0, totalCount - submittedCount - draftCount);
        BigDecimal avgScore = submittedCount == 0 ? BigDecimal.ZERO
                : scoreSum.divide(BigDecimal.valueOf(submittedCount), 1, RoundingMode.HALF_UP);
        long daysUntilEval = ChronoUnit.DAYS.between(LocalDate.now(), evalDate);
        String evalPhase;
        if (totalCount > 0 && submittedCount == totalCount) {
            evalPhase = "COMPLETED";
        } else if (daysUntilEval > 0) {
            evalPhase = "UPCOMING";
        } else if (daysUntilEval == 0) {
            evalPhase = "TODAY";
        } else {
            evalPhase = "OVERDUE";
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalCount", totalCount);
        summary.put("submittedCount", submittedCount);
        summary.put("draftCount", draftCount);
        summary.put("pendingCount", pendingCount);
        summary.put("completionRate", totalCount == 0 ? 0 : Math.round(submittedCount * 1000.0 / totalCount) / 10.0);
        summary.put("avgScore", avgScore);
        summary.put("gradeCounts", gradeCounts);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("month", month);
        resp.put("evalDay", evalDay);
        resp.put("evalDate", evalDate.toString());
        resp.put("daysUntilEval", daysUntilEval);
        resp.put("evalPhase", evalPhase);
        resp.put("templates", templates);
        resp.put("summary", summary);
        resp.put("rows", rows);
        return resp;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveEvaluation(SaveEvalReq req) {
        if (req == null || req.staffId() == null) {
            throw new BizException("请选择要评估的员工");
        }
        OaParkStaff staff = staffMapper.selectById(req.staffId());
        if (staff == null) {
            throw new BizException("员工不存在");
        }
        YearMonth ym = parseMonth(req.perfMonth());
        String month = ym.toString();

        OaStaffPerfTemplate tpl = resolveTemplate(req.templateId(), staff);
        List<ScoreItem> scores = req.scores() == null ? List.of() : req.scores();
        BigDecimal total;
        if (!scores.isEmpty()) {
            BigDecimal sum = BigDecimal.ZERO;
            for (ScoreItem s : scores) {
                if (s != null && s.score() != null) {
                    sum = sum.add(s.score());
                }
            }
            total = sum.setScale(2, RoundingMode.HALF_UP);
        } else {
            total = req.totalScore() != null ? req.totalScore().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        }
        String grade = StringUtils.hasText(req.grade()) ? req.grade().trim().toUpperCase(Locale.ROOT) : computeGrade(total);
        String status = "DRAFT".equalsIgnoreCase(req.evalStatus()) ? "DRAFT" : "SUBMITTED";
        int evalDay = tpl != null && tpl.getEvalDay() != null ? tpl.getEvalDay() : DEFAULT_EVAL_DAY;
        LocalDate evalDate = req.evalDate() != null ? req.evalDate() : ym.atDay(Math.min(evalDay, ym.lengthOfMonth()));

        OaStaffPerformance existing = perfMapper.selectOne(new LambdaQueryWrapper<OaStaffPerformance>()
                .eq(OaStaffPerformance::getStaffId, req.staffId())
                .eq(OaStaffPerformance::getPerfMonth, month)
                .last("LIMIT 1"));

        OaStaffPerformance entity = existing != null ? existing : new OaStaffPerformance();
        entity.setStaffId(req.staffId());
        entity.setPerfMonth(month);
        entity.setTemplateId(tpl != null ? tpl.getId() : req.templateId());
        entity.setTemplateName(tpl != null ? nvl(tpl.getName()) : "");
        entity.setScoresJson(writeJson(scores));
        entity.setTotalScore(total);
        entity.setGrade(grade);
        entity.setEvalStatus(status);
        entity.setEvaluatorName(StringUtils.hasText(req.evaluatorName()) ? req.evaluatorName().trim() : "管理员");
        entity.setEvalDate(evalDate);
        entity.setSummaryComment(nvl(req.summaryComment()));
        entity.setImprovementPlan(nvl(req.improvementPlan()));

        if (existing == null) {
            perfMapper.insert(entity);
        } else {
            perfMapper.updateById(entity);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", entity.getId());
        out.put("staffId", entity.getStaffId());
        out.put("perfMonth", entity.getPerfMonth());
        out.put("totalScore", entity.getTotalScore());
        out.put("grade", entity.getGrade());
        out.put("evalStatus", entity.getEvalStatus());
        return out;
    }

    public byte[] exportMonthlyExcel(String monthStr, String unitName, String position, String keyword) {
        Map<String, Object> board = getMonthlyBoard(monthStr, unitName, position, keyword);
        String month = String.valueOf(board.get("month"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) board.get("rows");

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(month + "月度绩效");
            CellStyle headStyle = wb.createCellStyle();
            Font hf = wb.createFont();
            hf.setBold(true);
            headStyle.setFont(hf);
            headStyle.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
            headStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headStyle.setAlignment(HorizontalAlignment.CENTER);
            headStyle.setBorderBottom(BorderStyle.THIN);
            headStyle.setBorderTop(BorderStyle.THIN);
            headStyle.setBorderLeft(BorderStyle.THIN);
            headStyle.setBorderRight(BorderStyle.THIN);

            String[] headers = {"序号", "工号", "姓名", "单位", "岗位", "本月出勤(天)", "本月休息(天)", "评估状态", "绩效总分", "绩效等级", "评估人", "评估日期", "综合评语", "改进建议"};
            Row hRow = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                Cell c = hRow.createCell(i);
                c.setCellValue(headers[i]);
                c.setCellStyle(headStyle);
                sheet.setColumnWidth(i, (i >= 12 ? 26 : 14) * 256);
            }

            int rIdx = 1;
            for (Map<String, Object> r : rows) {
                Row row = sheet.createRow(rIdx);
                @SuppressWarnings("unchecked")
                Map<String, Integer> att = (Map<String, Integer>) r.get("attendance");
                row.createCell(0).setCellValue(rIdx);
                row.createCell(1).setCellValue(String.valueOf(r.getOrDefault("staffNo", "")));
                row.createCell(2).setCellValue(String.valueOf(r.getOrDefault("name", "")));
                row.createCell(3).setCellValue(String.valueOf(r.getOrDefault("unitName", "")));
                row.createCell(4).setCellValue(String.valueOf(r.getOrDefault("position", "")));
                row.createCell(5).setCellValue(att == null ? 0 : att.getOrDefault("workDays", 0));
                row.createCell(6).setCellValue(att == null ? 0 : att.getOrDefault("restDays", 0));
                String st = String.valueOf(r.getOrDefault("evalStatus", "PENDING"));
                row.createCell(7).setCellValue("SUBMITTED".equals(st) ? "已提交" : ("DRAFT".equals(st) ? "草稿" : "待评估"));
                Object ts = r.get("totalScore");
                row.createCell(8).setCellValue(ts == null ? "" : String.valueOf(ts));
                row.createCell(9).setCellValue(String.valueOf(r.getOrDefault("grade", "")));
                row.createCell(10).setCellValue(String.valueOf(r.getOrDefault("evaluatorName", "")));
                row.createCell(11).setCellValue(String.valueOf(r.getOrDefault("evalDate", "")));
                row.createCell(12).setCellValue(String.valueOf(r.getOrDefault("summaryComment", "")));
                row.createCell(13).setCellValue(String.valueOf(r.getOrDefault("improvementPlan", "")));
                rIdx++;
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new BizException("导出绩效表失败: " + e.getMessage());
        }
    }

    public static String computeGrade(BigDecimal score) {
        if (score == null) return "";
        double v = score.doubleValue();
        if (v >= 90) return "S";
        if (v >= 80) return "A";
        if (v >= 70) return "B";
        if (v >= 60) return "C";
        return "D";
    }

    private Map<Long, Map<String, Integer>> buildMonthlyRosterSummary(YearMonth ym, List<OaParkStaff> staffList) {
        Map<Long, Map<String, Integer>> result = new HashMap<>();
        if (staffList.isEmpty()) return result;
        List<Long> ids = staffList.stream().map(OaParkStaff::getId).toList();
        List<OaStaffShift> shifts = shiftMapper.selectList(new LambdaQueryWrapper<OaStaffShift>()
                .in(OaStaffShift::getStaffId, ids)
                .ge(OaStaffShift::getShiftDate, ym.atDay(1))
                .le(OaStaffShift::getShiftDate, ym.atEndOfMonth()));
        for (OaStaffShift s : shifts) {
            Map<String, Integer> stat = result.computeIfAbsent(s.getStaffId(), k -> emptyAttendance());
            String code = nvl(s.getShiftCode()).toUpperCase(Locale.ROOT);
            switch (code) {
                case "MORNING" -> { stat.merge("morningDays", 1, Integer::sum); stat.merge("workDays", 1, Integer::sum); }
                case "NIGHT" -> { stat.merge("nightDays", 1, Integer::sum); stat.merge("workDays", 1, Integer::sum); }
                case "DAY", "EVENING" -> stat.merge("workDays", 1, Integer::sum);
                case "REST" -> stat.merge("restDays", 1, Integer::sum);
                case "SICK" -> stat.merge("sickDays", 1, Integer::sum);
                case "LEAVE" -> stat.merge("leaveDays", 1, Integer::sum);
                default -> {}
            }
        }
        return result;
    }

    private Map<String, Integer> emptyAttendance() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("workDays", 0);
        m.put("morningDays", 0);
        m.put("nightDays", 0);
        m.put("restDays", 0);
        m.put("sickDays", 0);
        m.put("leaveDays", 0);
        return m;
    }

    private List<OaStaffPerfTemplate> loadAllTemplates() {
        List<OaStaffPerfTemplate> list = templateMapper.selectList(
                new LambdaQueryWrapper<OaStaffPerfTemplate>()
                        .orderByDesc(OaStaffPerfTemplate::getIsDefault)
                        .orderByAsc(OaStaffPerfTemplate::getId));
        if (list.isEmpty()) {
            OaStaffPerfTemplate def = buildDefaultTemplate();
            templateMapper.insert(def);
            return new ArrayList<>(List.of(def));
        }
        return list;
    }

    private OaStaffPerfTemplate resolveTemplate(Long templateId, OaParkStaff staff) {
        if (templateId != null) {
            OaStaffPerfTemplate t = templateMapper.selectById(templateId);
            if (t != null) return t;
        }
        List<OaStaffPerfTemplate> all = loadAllTemplates();
        OaStaffPerfTemplate matched = matchTemplateForStaff(staff, all);
        return matched != null ? matched : all.get(0);
    }

    /**
     * 按员工所属部门与岗位自动匹配最合适的绩效模板：
     * 1) 适用部门 + 适用岗位均精确匹配（最高优先级）
     * 2) 仅适用部门精确匹配且适用岗位留空（适用该部门全部岗位）
     * 3) 仅适用岗位匹配且适用部门留空（兼容旧模板）
     * 4) 兜底按部门关键词匹配未配置适用部门的历史模板（安保部->保安/安保，环境部->保洁/环境，工程部->工程/电工）
     * 5) 默认模板（isDefault=1）或首个启用模板
     */
    public static OaStaffPerfTemplate matchTemplateForStaff(OaParkStaff staff, List<OaStaffPerfTemplate> templates) {
        if (templates == null || templates.isEmpty()) return null;
        List<OaStaffPerfTemplate> active = templates.stream()
                .filter(t -> t.getStatus() == null || t.getStatus() == 1)
                .toList();
        if (active.isEmpty()) active = templates;

        String staffDept = staff == null || staff.getDepartment() == null ? "" : staff.getDepartment().trim();
        String staffPos = staff == null || staff.getPosition() == null ? "" : staff.getPosition().trim();

        // 1) 部门 + 岗位精确匹配
        if (!staffDept.isEmpty() && !staffPos.isEmpty()) {
            for (OaStaffPerfTemplate t : active) {
                String td = t.getDepartmentScope() == null ? "" : t.getDepartmentScope().trim();
                String tp = t.getPositionScope() == null ? "" : t.getPositionScope().trim();
                if (td.equals(staffDept) && matchesPositionScope(tp, staffPos)) {
                    return t;
                }
            }
        }

        // 2) 部门匹配且未限定岗位（适用整个部门）
        if (!staffDept.isEmpty()) {
            for (OaStaffPerfTemplate t : active) {
                String td = t.getDepartmentScope() == null ? "" : t.getDepartmentScope().trim();
                String tp = t.getPositionScope() == null ? "" : t.getPositionScope().trim();
                if (td.equals(staffDept) && tp.isEmpty()) {
                    return t;
                }
            }
        }

        // 3) 未限定部门但岗位匹配（兼容老模板）
        if (!staffPos.isEmpty()) {
            for (OaStaffPerfTemplate t : active) {
                String td = t.getDepartmentScope() == null ? "" : t.getDepartmentScope().trim();
                String tp = t.getPositionScope() == null ? "" : t.getPositionScope().trim();
                if (td.isEmpty() && matchesPositionScope(tp, staffPos)) {
                    return t;
                }
            }
        }

        // 4) 历史模板名称关键词兜底（若管理员新建了模板未选部门）
        if (!staffDept.isEmpty()) {
            for (OaStaffPerfTemplate t : active) {
                String td = t.getDepartmentScope() == null ? "" : t.getDepartmentScope().trim();
                String tp = t.getPositionScope() == null ? "" : t.getPositionScope().trim();
                if (!td.isEmpty() || !tp.isEmpty()) continue;
                String name = t.getName() == null ? "" : t.getName();
                if (staffDept.contains("安保") && (name.contains("保安") || name.contains("安保"))) return t;
                if (staffDept.contains("环境") && (name.contains("保洁") || name.contains("环境") || name.contains("清洁"))) return t;
                if (staffDept.contains("工程") && (name.contains("工程") || name.contains("电工") || name.contains("维修"))) return t;
            }
        }

        // 5) 默认模板 / 通用模板 / 首个模板
        for (OaStaffPerfTemplate t : active) {
            if (Integer.valueOf(1).equals(t.getIsDefault())) return t;
        }
        return active.get(0);
    }

    private static boolean matchesPositionScope(String scope, String staffPos) {
        if (scope == null || scope.isBlank() || staffPos == null || staffPos.isBlank()) return false;
        for (String part : scope.split("[,，/、;；]+")) {
            if (part.trim().equals(staffPos)) return true;
        }
        return false;
    }

    private OaStaffPerfTemplate buildDefaultTemplate() {
        OaStaffPerfTemplate t = new OaStaffPerfTemplate();
        t.setName("园区员工月度绩效默认模板");
        t.setDepartmentScope("");
        t.setPositionScope("");
        t.setEvalDay(DEFAULT_EVAL_DAY);
        t.setTotalScore(100);
        t.setItemsJson(writeJson(defaultDimensions()));
        t.setIsDefault(1);
        t.setStatus(1);
        t.setRemark("通用月度考核模板（每月25日评估），收到正式绩效模板后可随时调整维度和权重");
        return t;
    }

    private List<PerfDimension> defaultDimensions() {
        return List.of(
                new PerfDimension("quality", "岗位履职与工作质量", 30, "日常巡检、保洁、维保、安防等岗位职责完成度与质量"),
                new PerfDimension("attendance", "出勤排班与纪律遵守", 20, "按排班准时到岗、交接班规范、无迟到早退缺勤"),
                new PerfDimension("standard", "操作规范与安全执行", 20, "按标准流程执行、拍照打卡留痕、安全隐患及时上报"),
                new PerfDimension("service", "服务态度与团队协作", 15, "租户服务满意度、跨岗位配合、服从调度安排"),
                new PerfDimension("bonus", "主动改进与突出贡献", 15, "应急处置、降本增效或获得表扬等加分表现")
        );
    }

    private Map<String, Object> toTemplateMap(OaStaffPerfTemplate t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("name", nvl(t.getName()));
        m.put("departmentScope", nvl(t.getDepartmentScope()));
        m.put("positionScope", nvl(t.getPositionScope()));
        m.put("evalDay", t.getEvalDay() == null ? DEFAULT_EVAL_DAY : t.getEvalDay());
        m.put("totalScore", t.getTotalScore() == null ? 100 : t.getTotalScore());
        m.put("items", parseDimensions(t.getItemsJson()));
        m.put("itemsJson", nvl(t.getItemsJson()));
        m.put("isDefault", t.getIsDefault() == null ? 0 : t.getIsDefault());
        m.put("status", t.getStatus() == null ? 1 : t.getStatus());
        m.put("remark", nvl(t.getRemark()));
        return m;
    }

    private List<PerfDimension> parseDimensions(String json) {
        if (!StringUtils.hasText(json)) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<PerfDimension>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<ScoreItem> parseScores(String json) {
        if (!StringUtils.hasText(json)) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<ScoreItem>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new BizException("序列化绩效数据失败: " + e.getMessage());
        }
    }

    private YearMonth parseMonth(String raw) {
        if (!StringUtils.hasText(raw)) return YearMonth.now();
        try {
            return YearMonth.parse(raw.trim());
        } catch (Exception e) {
            throw new BizException("月份格式不正确，应为 YYYY-MM");
        }
    }

    private String nvl(String s) {
        return s == null ? "" : s.trim();
    }
}
