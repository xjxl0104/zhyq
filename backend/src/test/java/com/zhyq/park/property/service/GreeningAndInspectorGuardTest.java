package com.zhyq.park.property.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.property.entity.PmGreeningPlant;
import com.zhyq.park.property.entity.PmRoutineTask;
import com.zhyq.park.property.entity.PmRoutineTaskItem;
import com.zhyq.park.property.mapper.PmInspectorMapper;
import com.zhyq.park.property.mapper.PmRoutineTaskItemMapper;
import com.zhyq.park.property.mapper.PmRoutineTaskMapper;
import com.zhyq.park.property.mapper.PmRoutineTemplateItemMapper;
import com.zhyq.park.property.mapper.PmRoutineTemplateMapper;
import com.zhyq.park.property.mapper.WorkOrderMapper;
import com.zhyq.park.file.mapper.FileBusinessAccessMapper;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.marketing.service.MktDocumentAccessService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class GreeningAndInspectorGuardTest {

    private PmRoutineTaskMapper taskMapper;
    private PmRoutineTaskItemMapper taskItemMapper;
    private RoutineInspectionService routineService;

    @BeforeEach
    void setUp() {
        taskMapper = Mockito.mock(PmRoutineTaskMapper.class);
        taskItemMapper = Mockito.mock(PmRoutineTaskItemMapper.class);
        routineService = new RoutineInspectionService(
                Mockito.mock(PmInspectorMapper.class),
                Mockito.mock(PmRoutineTemplateMapper.class),
                Mockito.mock(PmRoutineTemplateItemMapper.class),
                taskMapper,
                taskItemMapper,
                Mockito.mock(WorkOrderMapper.class),
                Mockito.mock(SysFileMapper.class),
                new ObjectMapper()
        );
    }

    @Test
    void rejectsCaptureWhenNoInspectorAssigned() {
        PmRoutineTask task = new PmRoutineTask();
        task.setId(10L);
        task.setInspectorId(null);
        task.setInspectorName("");
        when(taskMapper.selectById(10L)).thenReturn(task);

        RoutineInspectionService.CaptureItemReq req = new RoutineInspectionService.CaptureItemReq(
                List.of(new RoutineInspectionService.PhotoProof(100L, "/f", "2026-12-18 10:00:00", "wm")),
                "NORMAL", "", "", ""
        );

        BizException ex = assertThrows(BizException.class, () -> routineService.submitItemCapture(10L, 1L, req));
        assertTrue(ex.getMessage().contains("巡检人"));
    }

    @Test
    void rejectsClearingInspectorAfterCaptureExists() {
        PmRoutineTask task = new PmRoutineTask();
        task.setId(11L);
        task.setCompletedItems(1);
        task.setStatus(PmRoutineTask.ST_COMPLETED);
        when(taskMapper.selectById(11L)).thenReturn(task);

        BizException ex = assertThrows(BizException.class, () -> routineService.assignTaskInspectors(11L, List.of()));
        assertTrue(ex.getMessage().contains("不可清空"));
    }

    @Test
    void picksMatchingCareStandardByCareType() {
        PmGreeningPlant plant = new PmGreeningPlant();
        plant.setName("造型罗汉松A");
        plant.setWateringStd("每7-10天浇透一次");
        plant.setPruningStd("春季及秋季蓄剪云片轮廓");
        plant.setFertilizingStd("生长季每1-2个月薄施有机肥");
        plant.setPestControlStd("检查枝叶背面防蚧壳虫");
        plant.setCareTips("以蓄剪代替重剪");

        assertTrue(GreeningPlantService.pickStandardForCareType(plant, "浇水").contains("7-10天"));
        assertTrue(GreeningPlantService.pickStandardForCareType(plant, "修剪").contains("云片轮廓"));
        assertTrue(GreeningPlantService.pickStandardForCareType(plant, "施肥").contains("有机肥"));
        assertTrue(GreeningPlantService.pickStandardForCareType(plant, "病虫害防治").contains("蚧壳虫"));
        String combo = GreeningPlantService.pickStandardForCareType(plant, "综合养护");
        assertTrue(combo.contains("【浇水】") && combo.contains("【修剪】") && combo.contains("【防虫】"));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void allowsGreeningPlantPhotoAndOutdoorFloorPlanAccess() {
        MktDocumentAccessService access = new MktDocumentAccessService(Mockito.mock(FileBusinessAccessMapper.class));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("gardener", "N/A",
                        List.of(new SimpleGrantedAuthority("MENU:/property/check-green"))));

        assertDoesNotThrow(() -> access.write("pm_greening_plant"));
        assertDoesNotThrow(() -> access.read("pm_greening_plant"));
        assertDoesNotThrow(() -> access.read("floor_plan"));
    }
}
