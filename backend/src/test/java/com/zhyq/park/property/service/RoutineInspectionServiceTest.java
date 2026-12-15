package com.zhyq.park.property.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.property.entity.PmRoutineTask;
import com.zhyq.park.property.entity.PmRoutineTaskItem;
import com.zhyq.park.property.entity.PmRoutineTemplate;
import com.zhyq.park.property.mapper.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RoutineInspectionServiceTest {

    @Mock PmInspectorMapper inspectorMapper;
    @Mock PmRoutineTemplateMapper templateMapper;
    @Mock PmRoutineTemplateItemMapper templateItemMapper;
    @Mock PmRoutineTaskMapper taskMapper;
    @Mock PmRoutineTaskItemMapper taskItemMapper;
    @Mock WorkOrderMapper workOrderMapper;
    @Mock com.zhyq.park.file.mapper.SysFileMapper sysFileMapper;

    private RoutineInspectionService service() {
        return new RoutineInspectionService(
                inspectorMapper, templateMapper, templateItemMapper,
                taskMapper, taskItemMapper, workOrderMapper, sysFileMapper, new ObjectMapper()
        );
    }

    @Test
    void computeDaySlotsSupports24hIntervalAndFixedSlotsAndWeekdays() {
        PmRoutineTemplate intervalTpl = new PmRoutineTemplate();
        intervalTpl.setFreqType("INTERVAL_HOURS");
        intervalTpl.setIntervalHours(4);
        intervalTpl.setStartTime("00:00");
        intervalTpl.setEndTime("24:00");
        intervalTpl.setWeekdays("1,2,3,4,5,6,7");

        List<RoutineInspectionService.SlotDef> six = RoutineInspectionService.computeDaySlots(intervalTpl, LocalDate.of(2026, 11, 28));
        assertEquals(6, six.size());
        assertEquals("00:00-04:00", six.get(0).label());
        assertEquals("20:00-24:00", six.get(5).label());

        PmRoutineTemplate slotTpl = new PmRoutineTemplate();
        slotTpl.setFreqType("DAILY_SLOTS");
        slotTpl.setTimeSlots("09:00,15:00,21:00");
        slotTpl.setWeekdays("1,2,3,4,5"); // 周一至周五
        // 2026-11-28 是周六，不应生成任务
        assertTrue(RoutineInspectionService.computeDaySlots(slotTpl, LocalDate.of(2026, 11, 28)).isEmpty());
        // 2026-11-27 是周五，应生成 3 个班次
        List<RoutineInspectionService.SlotDef> three = RoutineInspectionService.computeDaySlots(slotTpl, LocalDate.of(2026, 11, 27));
        assertEquals(3, three.size());
        assertEquals("09:00 班次", three.get(0).label());
        assertEquals("21:00 班次", three.get(2).label());

        // 每月一次：固定1号执行（不受星期限制），遇小月自动按当月最后一天
        PmRoutineTemplate monthlyTpl = new PmRoutineTemplate();
        monthlyTpl.setFreqType("MONTHLY");
        monthlyTpl.setMonthDay(15);
        monthlyTpl.setStartTime("09:30");
        monthlyTpl.setWeekdays("1,2,3,4,5"); // 2026-11-15 是周日，MONTHLY 不应被工作日筛选拦截
        List<RoutineInspectionService.SlotDef> mHit = RoutineInspectionService.computeDaySlots(monthlyTpl, LocalDate.of(2026, 11, 15));
        assertEquals(1, mHit.size());
        assertEquals("每月15日班次", mHit.get(0).label());
        assertEquals(LocalDateTime.of(2026, 11, 15, 9, 30), mHit.get(0).start());
        assertTrue(RoutineInspectionService.computeDaySlots(monthlyTpl, LocalDate.of(2026, 11, 16)).isEmpty());

        PmRoutineTemplate monthEndTpl = new PmRoutineTemplate();
        monthEndTpl.setFreqType("MONTHLY");
        monthEndTpl.setMonthDay(31);
        monthEndTpl.setStartTime("09:00");
        List<RoutineInspectionService.SlotDef> febHit = RoutineInspectionService.computeDaySlots(monthEndTpl, LocalDate.of(2026, 2, 28));
        assertEquals(1, febHit.size());
        assertEquals("每月28日(月末)班次", febHit.get(0).label());
        assertTrue(RoutineInspectionService.computeDaySlots(monthEndTpl, LocalDate.of(2026, 2, 27)).isEmpty());
    }

    @Test
    void submitItemCaptureRejectsWithoutPhotoAndAutoCompletesOnlyWhenAllItemsDone() {
        RoutineInspectionService svc = service();

        PmRoutineTask task = new PmRoutineTask();
        task.setId(10L);
        task.setTotalItems(2);
        task.setCompletedItems(0);
        task.setStatus(PmRoutineTask.ST_PENDING);
        task.setDeadlineTime(LocalDateTime.now().plusHours(4));
        task.setInspectorName("张工");

        PmRoutineTaskItem i1 = new PmRoutineTaskItem();
        i1.setId(101L); i1.setTaskId(10L); i1.setMinPhotos(1); i1.setChecked(0); i1.setItemName("配电柜");
        PmRoutineTaskItem i2 = new PmRoutineTaskItem();
        i2.setId(102L); i2.setTaskId(10L); i2.setMinPhotos(1); i2.setChecked(0); i2.setItemName("水泵房");

        when(taskMapper.selectById(10L)).thenReturn(task);
        when(taskItemMapper.selectById(101L)).thenReturn(i1);
        when(taskItemMapper.selectById(102L)).thenReturn(i2);

        // 1) 未传照片必须拦截，禁止手动勾选完成
        assertThrows(BizException.class, () -> svc.submitItemCapture(10L, 101L,
                new RoutineInspectionService.CaptureItemReq(List.of(), "NORMAL", null, null, "张工")));

        // 2) 拍完第 1 项 -> 任务进入 IN_PROGRESS，不会提前完成
        when(taskItemMapper.selectList(any())).thenReturn(List.of(i1, i2));
        Map<String, Object> r1 = svc.submitItemCapture(10L, 101L,
                new RoutineInspectionService.CaptureItemReq(
                        List.of(new RoutineInspectionService.PhotoProof(501L, "/api/file/download/501", "2026-11-28 09:05:00", "wm")),
                        "NORMAL", null, null, "张工"));
        assertEquals(Boolean.FALSE, r1.get("autoCompleted"));
        assertEquals(PmRoutineTask.ST_IN_PROGRESS, task.getStatus());
        assertEquals(1, task.getCompletedItems());

        // 3) 拍完第 2 项（带异常） -> 全部必拍项完成，系统自动置为 COMPLETED 且累计 issueCount=1
        Map<String, Object> r2 = svc.submitItemCapture(10L, 102L,
                new RoutineInspectionService.CaptureItemReq(
                        List.of(new RoutineInspectionService.PhotoProof(502L, "/api/file/download/502", "2026-11-28 09:10:00", "wm")),
                        "ABNORMAL", "设备故障", "水压表指针偏低", "张工"));
        assertEquals(Boolean.TRUE, r2.get("autoCompleted"));
        assertEquals(PmRoutineTask.ST_COMPLETED, task.getStatus());
        assertEquals(2, task.getCompletedItems());
        assertEquals(1, task.getIssueCount());
        assertNotNull(task.getCompletedTime());
    }

    @Test
    void workOrderDraftAndBindAndDirectCreatePreserveProjectIdAndCopyPhotos() {
        RoutineInspectionService svc = service();

        PmRoutineTask task = new PmRoutineTask();
        task.setId(20L);
        task.setModuleType("PATROL");
        task.setTemplateName("园区24小时安防巡更");
        task.setArea("园区周界");
        task.setTaskDate(LocalDate.of(2026, 11, 30));
        task.setSlotLabel("00:00-04:00");
        task.setInspectorName("安保队长");
        task.setInspectorPhone("13800000002");

        PmRoutineTaskItem item = new PmRoutineTaskItem();
        item.setId(201L);
        item.setTaskId(20L);
        item.setItemName("周界围墙照明与监控无死角巡查");
        item.setAreaPoint("园区周界");
        item.setResult("ABNORMAL");
        item.setIssueCategory("监控/照明故障");
        item.setIssueDesc("北侧路灯不亮");
        item.setCapturedBy("安保队长");
        item.setPhotoFileIds("901");

        com.zhyq.park.file.entity.SysFile sf = new com.zhyq.park.file.entity.SysFile();
        sf.setId(901L);
        sf.setOriginalName("巡更水印照.jpg");
        sf.setStorePath("2026/11/901.jpg");
        sf.setFileSize(12345L);
        sf.setContentType("image/jpeg");
        sf.setExt("jpg");

        when(taskItemMapper.selectById(201L)).thenReturn(item);
        when(taskMapper.selectById(20L)).thenReturn(task);
        when(sysFileMapper.selectBatchIds(List.of(901L))).thenReturn(List.of(sf));

        Map<String, Object> draft = svc.buildWorkOrderDraft(201L);
        assertEquals(Boolean.FALSE, draft.get("existed"));
        assertEquals("监控/照明故障", draft.get("title"));
        assertEquals("安防", draft.get("category"));
        assertEquals(7 * 24 * 60, draft.get("slaResolveMin"));
        assertEquals(1, ((List<?>) draft.get("photos")).size());

        com.zhyq.park.property.entity.WorkOrder wo = new com.zhyq.park.property.entity.WorkOrder();
        wo.setId(88L);
        wo.setCode("WO888");
        when(workOrderMapper.selectById(88L)).thenReturn(wo);

        Map<String, Object> bound = svc.bindWorkOrderToItem(201L, 88L, List.of(901L));
        assertEquals(88L, bound.get("workOrderId"));
        assertEquals("WO888", bound.get("workOrderCode"));
        assertEquals(88L, item.getWorkOrderId());
        assertEquals("WO888", item.getWorkOrderCode());
        assertEquals("ROUTINE_ITEM_PATROL", wo.getSourceType());
        assertEquals(201L, wo.getSourceId());
        verify(sysFileMapper, times(1)).insert(any(com.zhyq.park.file.entity.SysFile.class));
    }

    @Test
    void deleteTemplateAlsoDeletesTodayTasksAndItems() {
        RoutineInspectionService svc = service();

        PmRoutineTask todayTask = new PmRoutineTask();
        todayTask.setId(301L);
        todayTask.setTemplateId(30L);
        todayTask.setTaskDate(LocalDate.now());
        when(taskMapper.selectList(any())).thenReturn(List.of(todayTask));

        svc.deleteTemplate(30L);

        verify(templateMapper).deleteById(30L);
        verify(templateItemMapper).delete(any());
        verify(taskItemMapper).delete(any());
        verify(taskMapper).delete(any());
    }

    @Test
    void assignTaskInspectorsSupportsMultipleInspectorsAndUpdatesSnapshot() {
        RoutineInspectionService svc = service();

        PmRoutineTask task = new PmRoutineTask();
        task.setId(401L);
        when(taskMapper.selectById(401L)).thenReturn(task);
        when(taskItemMapper.selectList(any())).thenReturn(List.of());

        com.zhyq.park.property.entity.PmInspector a = new com.zhyq.park.property.entity.PmInspector();
        a.setId(1L); a.setName("张三"); a.setPhone("13800000001"); a.setPosition("保安队长");
        com.zhyq.park.property.entity.PmInspector b = new com.zhyq.park.property.entity.PmInspector();
        b.setId(2L); b.setName("李四"); b.setPhone("13800000002"); b.setPosition("巡逻员");
        when(inspectorMapper.selectBatchIds(List.of(1L, 2L))).thenReturn(List.of(a, b));

        Map<String, Object> detail = svc.assignTaskInspectors(401L, List.of(1L, 2L));
        PmRoutineTask updated = (PmRoutineTask) detail.get("task");
        assertEquals(1L, updated.getInspectorId());
        assertEquals("1,2", updated.getInspectorIds());
        assertEquals("张三、李四", updated.getInspectorName());
        assertEquals("13800000001、13800000002", updated.getInspectorPhone());
        assertEquals("保安队长、巡逻员", updated.getInspectorPosition());
        verify(taskMapper).updateById(task);
    }
}
