package com.zhyq.park.property.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.property.entity.PmRoutineReport;
import com.zhyq.park.property.entity.PmRoutineReportTemplate;
import com.zhyq.park.property.entity.PmRoutineTask;
import com.zhyq.park.property.entity.PmRoutineTaskItem;
import com.zhyq.park.property.mapper.PmRoutineReportMapper;
import com.zhyq.park.property.mapper.PmRoutineReportTemplateMapper;
import com.zhyq.park.property.mapper.PmRoutineTaskItemMapper;
import com.zhyq.park.property.mapper.PmRoutineTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 物业四类巡检（设备巡检/安防巡更/保洁检查/绿化检查）统一巡检报告管理服务：
 * - 配置巡检报告模板（支持每模块多套模板与默认模板）；
 * - 按单选、多选或全选巡检班次生成巡检报告（同一天可生成多份独立编号的报告）；
 * - 固化报告生成时刻的完整检查项、异常清单与现场水印照片快照，便于查阅与打印归档。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoutineReportService {

    private static final Map<String, String> MODULE_NAMES = Map.of(
            "EQUIPMENT", "设备巡检",
            "PATROL", "安防巡更",
            "CLEANING", "保洁检查",
            "GREENING", "绿化检查"
    );
    private static final DateTimeFormatter DATE_COMPACT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter HHMM_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private final PmRoutineReportTemplateMapper reportTemplateMapper;
    private final PmRoutineReportMapper reportMapper;
    private final PmRoutineTaskMapper taskMapper;
    private final PmRoutineTaskItemMapper taskItemMapper;
    private final ObjectMapper objectMapper;

    public record GenerateReportReq(
            String moduleType,
            LocalDate reportDate,
            Long templateId,
            String title,
            List<Long> taskIds,
            String remark,
            String creatorName
    ) {}

    // ------------------------------------------------------------------ 报告模板管理

    @Transactional
    public List<PmRoutineReportTemplate> listTemplates(String moduleType) {
        String mod = normalizeModule(moduleType);
        List<PmRoutineReportTemplate> list = reportTemplateMapper.selectList(
                new LambdaQueryWrapper<PmRoutineReportTemplate>()
                        .eq(PmRoutineReportTemplate::getModuleType, mod)
                        .orderByDesc(PmRoutineReportTemplate::getIsDefault)
                        .orderByAsc(PmRoutineReportTemplate::getId));
        if (list.isEmpty()) {
            PmRoutineReportTemplate def = buildDefaultTemplate(mod);
            reportTemplateMapper.insert(def);
            list = new ArrayList<>(List.of(def));
        }
        return list;
    }

    @Transactional
    public PmRoutineReportTemplate saveTemplate(PmRoutineReportTemplate req) {
        if (req == null) {
            throw new BizException("模板数据不能为空");
        }
        String mod = normalizeModule(req.getModuleType());
        if (!StringUtils.hasText(req.getName())) {
            throw new BizException("请填写报告模板名称");
        }
        req.setModuleType(mod);
        req.setName(req.getName().trim());
        if (!StringUtils.hasText(req.getReportTitle())) {
            req.setReportTitle(MODULE_NAMES.get(mod) + "报告");
        }
        if (req.getOrgName() == null) req.setOrgName("园区物业服务中心");
        if (req.getProjectName() == null) req.setProjectName("DI PARK 数智云仓产业园");
        if (req.getIncludePhotos() == null) req.setIncludePhotos(1);
        if (req.getIncludeIssues() == null) req.setIncludeIssues(1);
        if (req.getIncludeSummary() == null) req.setIncludeSummary(1);
        if (!StringUtils.hasText(req.getSignRoles())) req.setSignRoles("巡检人,复核人,物业负责人");
        if (req.getFooterNote() == null) req.setFooterNote("");
        if (req.getIsDefault() == null) req.setIsDefault(0);
        if (req.getStatus() == null) req.setStatus(1);

        if (req.getIsDefault() == 1) {
            clearDefaultTemplates(mod, req.getId());
        }

        if (req.getId() == null) {
            reportTemplateMapper.insert(req);
        } else {
            PmRoutineReportTemplate existed = reportTemplateMapper.selectById(req.getId());
            if (existed == null) {
                throw new BizException("报告模板不存在");
            }
            reportTemplateMapper.updateById(req);
        }
        return reportTemplateMapper.selectById(req.getId());
    }

    @Transactional
    public void deleteTemplate(Long id) {
        if (id == null) return;
        reportTemplateMapper.deleteById(id);
    }

    private void clearDefaultTemplates(String moduleType, Long excludeId) {
        LambdaUpdateWrapper<PmRoutineReportTemplate> uw = new LambdaUpdateWrapper<PmRoutineReportTemplate>()
                .eq(PmRoutineReportTemplate::getModuleType, moduleType)
                .set(PmRoutineReportTemplate::getIsDefault, 0);
        if (excludeId != null) {
            uw.ne(PmRoutineReportTemplate::getId, excludeId);
        }
        reportTemplateMapper.update(null, uw);
    }

    private PmRoutineReportTemplate buildDefaultTemplate(String mod) {
        PmRoutineReportTemplate tpl = new PmRoutineReportTemplate();
        tpl.setModuleType(mod);
        tpl.setName("默认标准" + MODULE_NAMES.get(mod) + "报告模板");
        tpl.setReportTitle("{projectName}{moduleName}报告");
        tpl.setOrgName("园区物业服务中心");
        tpl.setProjectName("DI PARK 数智云仓产业园");
        tpl.setIncludePhotos(1);
        tpl.setIncludeIssues(1);
        tpl.setIncludeSummary(1);
        tpl.setSignRoles("巡检人,复核人,物业负责人");
        tpl.setFooterNote("本报告依据系统现场带水印拍照打卡记录自动生成，仅供内部巡检留档使用。");
        tpl.setIsDefault(1);
        tpl.setStatus(1);
        return tpl;
    }

    // ------------------------------------------------------------------ 巡检报告生成与查询

    public List<Map<String, Object>> listReports(String moduleType, LocalDate reportDate) {
        String mod = normalizeModule(moduleType);
        LambdaQueryWrapper<PmRoutineReport> qw = new LambdaQueryWrapper<PmRoutineReport>()
                .eq(PmRoutineReport::getModuleType, mod)
                .eq(reportDate != null, PmRoutineReport::getReportDate, reportDate)
                .orderByDesc(PmRoutineReport::getReportDate)
                .orderByDesc(PmRoutineReport::getId);
        List<PmRoutineReport> reports = reportMapper.selectList(qw);
        return reports.stream().map(this::toSummaryMap).toList();
    }

    public Map<String, Object> getReport(Long id) {
        PmRoutineReport r = reportMapper.selectById(id);
        if (r == null) {
            throw new BizException("巡检报告不存在");
        }
        Map<String, Object> snapshot = parseSnapshot(r.getSnapshotJson());
        return toDetailMap(r, snapshot);
    }

    @Transactional
    public Map<String, Object> generateReport(GenerateReportReq req) {
        if (req == null) {
            throw new BizException("生成报告参数不能为空");
        }
        String mod = normalizeModule(req.moduleType());
        List<Long> requestedIds = req.taskIds() == null ? List.of() : req.taskIds().stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (requestedIds.isEmpty()) {
            throw new BizException("请至少选择一个巡检班次后再生成报告");
        }

        List<PmRoutineTask> tasks = taskMapper.selectBatchIds(requestedIds).stream()
                .filter(t -> t != null && mod.equalsIgnoreCase(t.getModuleType()))
                .sorted(Comparator
                        .comparing(PmRoutineTask::getTaskDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(PmRoutineTask::getScheduledStart, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(PmRoutineTask::getId))
                .toList();
        if (tasks.isEmpty()) {
            throw new BizException("未找到所选巡检班次，请刷新后重试");
        }

        LocalDate reportDate = req.reportDate();
        if (reportDate == null) {
            reportDate = tasks.get(0).getTaskDate() != null ? tasks.get(0).getTaskDate() : LocalDate.now();
        }

        PmRoutineReportTemplate tpl = resolveTemplate(mod, req.templateId());

        List<Long> validTaskIds = tasks.stream().map(PmRoutineTask::getId).toList();
        List<PmRoutineTaskItem> allItems = taskItemMapper.selectList(
                new LambdaQueryWrapper<PmRoutineTaskItem>()
                        .in(PmRoutineTaskItem::getTaskId, validTaskIds)
                        .orderByAsc(PmRoutineTaskItem::getTaskId)
                        .orderByAsc(PmRoutineTaskItem::getSeqNo)
                        .orderByAsc(PmRoutineTaskItem::getId));
        Map<Long, List<PmRoutineTaskItem>> itemsByTask = allItems.stream()
                .collect(Collectors.groupingBy(PmRoutineTaskItem::getTaskId, LinkedHashMap::new, Collectors.toList()));

        int taskCount = tasks.size();
        int completedCount = 0;
        int totalItems = 0;
        int checkedItems = 0;
        int issueCount = 0;

        List<Map<String, Object>> taskSnapshots = new ArrayList<>();
        List<Map<String, Object>> issueSnapshots = new ArrayList<>();

        for (PmRoutineTask t : tasks) {
            if (PmRoutineTask.ST_COMPLETED.equalsIgnoreCase(t.getStatus())) {
                completedCount++;
            }
            List<PmRoutineTaskItem> tItems = itemsByTask.getOrDefault(t.getId(), List.of());
            List<Map<String, Object>> itemViews = new ArrayList<>();
            int taskIssues = 0;
            int taskChecked = 0;

            for (PmRoutineTaskItem it : tItems) {
                totalItems++;
                boolean checked = Integer.valueOf(1).equals(it.getChecked());
                if (checked) {
                    checkedItems++;
                    taskChecked++;
                }
                boolean abnormal = "ABNORMAL".equalsIgnoreCase(it.getResult());
                if (abnormal) {
                    issueCount++;
                    taskIssues++;
                }
                List<Map<String, Object>> photos = parsePhotos(it.getPhotoUrlsJson());
                Map<String, Object> iv = new LinkedHashMap<>();
                iv.put("id", it.getId());
                iv.put("seqNo", it.getSeqNo());
                iv.put("itemName", safe(it.getItemName()));
                iv.put("areaPoint", safe(it.getAreaPoint()));
                iv.put("standard", safe(it.getStandard()));
                iv.put("checked", checked);
                iv.put("result", safe(it.getResult()));
                iv.put("issueCategory", safe(it.getIssueCategory()));
                iv.put("issueDesc", safe(it.getIssueDesc()));
                iv.put("capturedBy", safe(it.getCapturedBy()));
                iv.put("capturedTime", it.getCapturedTime() == null ? "" : it.getCapturedTime().format(DATETIME_FMT));
                iv.put("workOrderCode", safe(it.getWorkOrderCode()));
                iv.put("photos", photos);
                itemViews.add(iv);

                if (abnormal) {
                    Map<String, Object> iss = new LinkedHashMap<>();
                    iss.put("slotLabel", safe(t.getSlotLabel()));
                    iss.put("templateName", safe(t.getTemplateName()));
                    iss.put("area", safe(t.getArea()));
                    iss.put("inspectorName", safe(t.getInspectorName()));
                    iss.put("itemName", safe(it.getItemName()));
                    iss.put("areaPoint", safe(it.getAreaPoint()));
                    iss.put("issueCategory", safe(it.getIssueCategory()));
                    iss.put("issueDesc", safe(it.getIssueDesc()));
                    iss.put("workOrderCode", safe(it.getWorkOrderCode()));
                    iss.put("capturedTime", it.getCapturedTime() == null ? "" : it.getCapturedTime().format(DATETIME_FMT));
                    iss.put("photos", photos);
                    issueSnapshots.add(iss);
                }
            }

            Map<String, Object> tv = new LinkedHashMap<>();
            tv.put("id", t.getId());
            tv.put("taskDate", t.getTaskDate() == null ? "" : t.getTaskDate().toString());
            tv.put("slotLabel", safe(t.getSlotLabel()));
            tv.put("templateName", safe(t.getTemplateName()));
            tv.put("area", safe(t.getArea()));
            tv.put("inspectorName", safe(t.getInspectorName()));
            tv.put("inspectorPhone", safe(t.getInspectorPhone()));
            tv.put("inspectorPosition", safe(t.getInspectorPosition()));
            tv.put("scheduledStart", t.getScheduledStart() == null ? "" : t.getScheduledStart().format(HHMM_FMT));
            tv.put("deadlineTime", t.getDeadlineTime() == null ? "" : t.getDeadlineTime().format(DATETIME_FMT));
            tv.put("completedTime", t.getCompletedTime() == null ? "" : t.getCompletedTime().format(DATETIME_FMT));
            tv.put("status", safe(t.getStatus()));
            tv.put("totalItems", tItems.size());
            tv.put("completedItems", taskChecked);
            tv.put("issueCount", taskIssues);
            tv.put("items", itemViews);
            taskSnapshots.add(tv);
        }

        int seq = nextDailySeq(mod, reportDate);
        String reportNo = String.format("RPT-%s-%s-%02d", mod, reportDate.format(DATE_COMPACT), seq);
        String title = resolveReportTitle(req.title(), tpl, mod, reportDate, seq);
        String creator = StringUtils.hasText(req.creatorName()) ? req.creatorName().trim() : "管理员";
        String generatedAt = LocalDateTime.now().format(DATETIME_FMT);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("taskCount", taskCount);
        summary.put("completedCount", completedCount);
        summary.put("incompleteCount", Math.max(0, taskCount - completedCount));
        summary.put("totalItems", totalItems);
        summary.put("checkedItems", checkedItems);
        summary.put("issueCount", issueCount);
        summary.put("completionRate", taskCount == 0 ? 0 : Math.round(completedCount * 1000.0 / taskCount) / 10.0);

        Map<String, Object> templateSnap = new LinkedHashMap<>();
        templateSnap.put("id", tpl.getId());
        templateSnap.put("name", safe(tpl.getName()));
        templateSnap.put("reportTitle", safe(tpl.getReportTitle()));
        templateSnap.put("orgName", safe(tpl.getOrgName()));
        templateSnap.put("projectName", safe(tpl.getProjectName()));
        templateSnap.put("includePhotos", Integer.valueOf(1).equals(tpl.getIncludePhotos()));
        templateSnap.put("includeIssues", Integer.valueOf(1).equals(tpl.getIncludeIssues()));
        templateSnap.put("includeSummary", Integer.valueOf(1).equals(tpl.getIncludeSummary()));
        templateSnap.put("signRoles", splitRoles(tpl.getSignRoles()));
        templateSnap.put("footerNote", safe(tpl.getFooterNote()));

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("moduleType", mod);
        snapshot.put("moduleName", MODULE_NAMES.get(mod));
        snapshot.put("reportNo", reportNo);
        snapshot.put("reportDate", reportDate.toString());
        snapshot.put("title", title);
        snapshot.put("generatedAt", generatedAt);
        snapshot.put("creatorName", creator);
        snapshot.put("remark", safe(req.remark()));
        snapshot.put("template", templateSnap);
        snapshot.put("summary", summary);
        snapshot.put("tasks", taskSnapshots);
        snapshot.put("issues", issueSnapshots);

        PmRoutineReport entity = new PmRoutineReport();
        entity.setModuleType(mod);
        entity.setReportNo(reportNo);
        entity.setReportDate(reportDate);
        entity.setTitle(title);
        entity.setTemplateId(tpl.getId());
        entity.setTemplateName(tpl.getName());
        entity.setTaskIds(validTaskIds.stream().map(String::valueOf).collect(Collectors.joining(",")));
        entity.setTaskCount(taskCount);
        entity.setCompletedCount(completedCount);
        entity.setIssueCount(issueCount);
        entity.setCreatorName(creator);
        entity.setRemark(safe(req.remark()));
        entity.setSnapshotJson(writeJson(snapshot));
        reportMapper.insert(entity);

        return toDetailMap(entity, snapshot);
    }

    @Transactional
    public void deleteReport(Long id) {
        if (id == null) return;
        reportMapper.deleteById(id);
    }

    // ------------------------------------------------------------------ Helpers

    private PmRoutineReportTemplate resolveTemplate(String mod, Long templateId) {
        if (templateId != null) {
            PmRoutineReportTemplate tpl = reportTemplateMapper.selectById(templateId);
            if (tpl != null && mod.equalsIgnoreCase(tpl.getModuleType())) {
                return tpl;
            }
        }
        List<PmRoutineReportTemplate> list = listTemplates(mod);
        return list.stream()
                .filter(t -> Integer.valueOf(1).equals(t.getIsDefault()))
                .findFirst()
                .orElse(list.get(0));
    }

    private int nextDailySeq(String mod, LocalDate reportDate) {
        List<PmRoutineReport> sameDay = reportMapper.selectList(
                new LambdaQueryWrapper<PmRoutineReport>()
                        .eq(PmRoutineReport::getModuleType, mod)
                        .eq(PmRoutineReport::getReportDate, reportDate)
                        .select(PmRoutineReport::getReportNo));
        int maxSeq = 0;
        String prefix = String.format("RPT-%s-%s-", mod, reportDate.format(DATE_COMPACT));
        for (PmRoutineReport r : sameDay) {
            String no = r.getReportNo();
            if (no != null && no.startsWith(prefix)) {
                try {
                    int n = Integer.parseInt(no.substring(prefix.length()));
                    if (n > maxSeq) maxSeq = n;
                } catch (NumberFormatException ignored) {}
            }
        }
        return Math.max(maxSeq + 1, sameDay.size() + 1);
    }

    private String resolveReportTitle(String customTitle, PmRoutineReportTemplate tpl, String mod, LocalDate reportDate, int seq) {
        if (StringUtils.hasText(customTitle)) {
            return customTitle.trim();
        }
        String pattern = StringUtils.hasText(tpl.getReportTitle()) ? tpl.getReportTitle().trim() : "{projectName}{moduleName}报告";
        String expanded = pattern
                .replace("{projectName}", safe(tpl.getProjectName()))
                .replace("{orgName}", safe(tpl.getOrgName()))
                .replace("{moduleName}", MODULE_NAMES.get(mod))
                .replace("{date}", reportDate.toString())
                .replace("{seq}", String.format("%02d", seq));
        if (!expanded.contains(reportDate.toString())) {
            expanded = expanded + "（" + reportDate + " 第" + seq + "份）";
        }
        return expanded;
    }

    private Map<String, Object> toSummaryMap(PmRoutineReport r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("moduleType", r.getModuleType());
        m.put("moduleName", MODULE_NAMES.getOrDefault(r.getModuleType(), r.getModuleType()));
        m.put("reportNo", r.getReportNo());
        m.put("reportDate", r.getReportDate() == null ? "" : r.getReportDate().toString());
        m.put("title", r.getTitle());
        m.put("templateId", r.getTemplateId());
        m.put("templateName", safe(r.getTemplateName()));
        m.put("taskIds", safe(r.getTaskIds()));
        m.put("taskCount", r.getTaskCount() == null ? 0 : r.getTaskCount());
        m.put("completedCount", r.getCompletedCount() == null ? 0 : r.getCompletedCount());
        m.put("issueCount", r.getIssueCount() == null ? 0 : r.getIssueCount());
        m.put("creatorName", safe(r.getCreatorName()));
        m.put("remark", safe(r.getRemark()));
        m.put("createTime", r.getCreateTime() == null ? "" : r.getCreateTime().format(DATETIME_FMT));
        return m;
    }

    private Map<String, Object> toDetailMap(PmRoutineReport r, Map<String, Object> snapshot) {
        Map<String, Object> m = toSummaryMap(r);
        m.put("snapshot", snapshot);
        return m;
    }

    private List<Map<String, Object>> parsePhotos(String json) {
        if (!StringUtils.hasText(json)) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, Object> parseSnapshot(String json) {
        if (!StringUtils.hasText(json)) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("Failed to parse routine report snapshot JSON: {}", e.getMessage());
            return Map.of();
        }
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new BizException("生成报告快照失败: " + e.getMessage());
        }
    }

    private List<String> splitRoles(String roles) {
        if (!StringUtils.hasText(roles)) return List.of("巡检人", "复核人", "物业负责人");
        return Arrays.stream(roles.split("[,，、]"))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .toList();
    }

    private String normalizeModule(String moduleType) {
        if (!StringUtils.hasText(moduleType)) {
            throw new BizException("缺少巡检模块类型");
        }
        String mod = moduleType.trim().toUpperCase(Locale.ROOT);
        if (!MODULE_NAMES.containsKey(mod)) {
            throw new BizException("不支持的巡检模块类型: " + moduleType);
        }
        return mod;
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }
}
