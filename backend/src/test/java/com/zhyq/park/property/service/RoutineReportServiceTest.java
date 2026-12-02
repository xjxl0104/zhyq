package com.zhyq.park.property.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.property.entity.PmRoutineReport;
import com.zhyq.park.property.entity.PmRoutineReportTemplate;
import com.zhyq.park.property.entity.PmRoutineTask;
import com.zhyq.park.property.entity.PmRoutineTaskItem;
import com.zhyq.park.property.mapper.PmRoutineReportMapper;
import com.zhyq.park.property.mapper.PmRoutineReportTemplateMapper;
import com.zhyq.park.property.mapper.PmRoutineTaskItemMapper;
import com.zhyq.park.property.mapper.PmRoutineTaskMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RoutineReportServiceTest {

    private PmRoutineReportTemplateMapper templateMapper;
    private PmRoutineReportMapper reportMapper;
    private PmRoutineTaskMapper taskMapper;
    private PmRoutineTaskItemMapper taskItemMapper;
    private RoutineReportService service;

    @BeforeEach
    void setUp() {
        templateMapper = Mockito.mock(PmRoutineReportTemplateMapper.class);
        reportMapper = Mockito.mock(PmRoutineReportMapper.class);
        taskMapper = Mockito.mock(PmRoutineTaskMapper.class);
        taskItemMapper = Mockito.mock(PmRoutineTaskItemMapper.class);
        service = new RoutineReportService(templateMapper, reportMapper, taskMapper, taskItemMapper, new ObjectMapper());
    }

    @Test
    void listTemplates_autoCreatesDefaultWhenEmpty() {
        when(templateMapper.selectList(any())).thenReturn(List.of());
        doAnswer(inv -> {
            PmRoutineReportTemplate t = inv.getArgument(0);
            t.setId(10L);
            return 1;
        }).when(templateMapper).insert(any(PmRoutineReportTemplate.class));

        List<PmRoutineReportTemplate> list = service.listTemplates("PATROL");
        assertEquals(1, list.size());
        assertEquals("PATROL", list.get(0).getModuleType());
        assertEquals(1, list.get(0).getIsDefault());
        assertTrue(list.get(0).getName().contains("安防巡更"));
    }

    @Test
    void generateReport_supportsMultipleReportsSameDayAndIncrementingSeq() {
        LocalDate day = LocalDate.of(2026, 12, 2);

        PmRoutineReportTemplate tpl = new PmRoutineReportTemplate();
        tpl.setId(5L);
        tpl.setModuleType("PATROL");
        tpl.setName("安防标准日报模板");
        tpl.setReportTitle("{projectName}{moduleName}报告");
        tpl.setProjectName("DI PARK");
        tpl.setOrgName("园区物业");
        tpl.setIncludePhotos(1);
        tpl.setIncludeIssues(1);
        tpl.setIncludeSummary(1);
        tpl.setSignRoles("巡检人,复核人");
        tpl.setIsDefault(1);
        when(templateMapper.selectById(5L)).thenReturn(tpl);

        PmRoutineTask t1 = new PmRoutineTask();
        t1.setId(101L);
        t1.setModuleType("PATROL");
        t1.setTaskDate(day);
        t1.setSlotLabel("08:00 班次");
        t1.setTemplateName("园区道路巡查");
        t1.setArea("东门");
        t1.setInspectorName("张三");
        t1.setScheduledStart(LocalDateTime.of(2026, 12, 2, 8, 0));
        t1.setStatus(PmRoutineTask.ST_COMPLETED);

        PmRoutineTask t2 = new PmRoutineTask();
        t2.setId(102L);
        t2.setModuleType("PATROL");
        t2.setTaskDate(day);
        t2.setSlotLabel("12:00 班次");
        t2.setTemplateName("消防通道巡查");
        t2.setArea("1栋");
        t2.setInspectorName("李四");
        t2.setScheduledStart(LocalDateTime.of(2026, 12, 2, 12, 0));
        t2.setStatus(PmRoutineTask.ST_OVERDUE);

        when(taskMapper.selectBatchIds(List.of(101L, 102L))).thenReturn(List.of(t1, t2));

        PmRoutineTaskItem it1 = new PmRoutineTaskItem();
        it1.setId(201L);
        it1.setTaskId(101L);
        it1.setSeqNo(1);
        it1.setItemName("门岗检查");
        it1.setChecked(1);
        it1.setResult("NORMAL");

        PmRoutineTaskItem it2 = new PmRoutineTaskItem();
        it2.setId(202L);
        it2.setTaskId(102L);
        it2.setSeqNo(1);
        it2.setItemName("防火门闭门器");
        it2.setChecked(1);
        it2.setResult("ABNORMAL");
        it2.setIssueCategory("设施破损");
        it2.setIssueDesc("闭门器松动");
        when(taskItemMapper.selectList(any())).thenReturn(List.of(it1, it2));

        PmRoutineReport existing = new PmRoutineReport();
        existing.setReportNo("RPT-PATROL-20261202-01");
        when(reportMapper.selectList(any())).thenReturn(List.of(existing));
        doAnswer(inv -> {
            PmRoutineReport r = inv.getArgument(0);
            r.setId(99L);
            return 1;
        }).when(reportMapper).insert(any(PmRoutineReport.class));

        Map<String, Object> result = service.generateReport(new RoutineReportService.GenerateReportReq(
                "PATROL", day, 5L, null, List.of(101L, 102L), "白班抽查", "丁经理"));

        assertEquals("RPT-PATROL-20261202-02", result.get("reportNo"));
        assertEquals(2, result.get("taskCount"));
        assertEquals(1, result.get("completedCount"));
        assertEquals(1, result.get("issueCount"));

        ArgumentCaptor<PmRoutineReport> cap = ArgumentCaptor.forClass(PmRoutineReport.class);
        verify(reportMapper).insert(cap.capture());
        assertEquals("101,102", cap.getValue().getTaskIds());
        assertTrue(cap.getValue().getSnapshotJson().contains("闭门器松动"));
    }
}
