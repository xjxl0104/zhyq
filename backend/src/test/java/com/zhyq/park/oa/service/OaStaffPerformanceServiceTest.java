package com.zhyq.park.oa.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffPerfTemplate;
import com.zhyq.park.oa.entity.OaStaffPerformance;
import com.zhyq.park.oa.mapper.OaParkStaffMapper;
import com.zhyq.park.oa.mapper.OaStaffPerfTemplateMapper;
import com.zhyq.park.oa.mapper.OaStaffPerformanceMapper;
import com.zhyq.park.oa.mapper.OaStaffShiftMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OaStaffPerformanceServiceTest {

    private OaStaffPerfTemplateMapper templateMapper;
    private OaStaffPerformanceMapper perfMapper;
    private OaParkStaffMapper staffMapper;
    private OaStaffShiftMapper shiftMapper;
    private OaStaffPerformanceService service;

    @BeforeEach
    void setUp() {
        templateMapper = Mockito.mock(OaStaffPerfTemplateMapper.class);
        perfMapper = Mockito.mock(OaStaffPerformanceMapper.class);
        staffMapper = Mockito.mock(OaParkStaffMapper.class);
        shiftMapper = Mockito.mock(OaStaffShiftMapper.class);
        service = new OaStaffPerformanceService(templateMapper, perfMapper, staffMapper, shiftMapper, new ObjectMapper());
    }

    @Test
    void saveEvaluation_calculatesTotalScoreGradeAndDefault25thDate() {
        OaParkStaff st = new OaParkStaff();
        st.setId(12L);
        st.setName("王祥彬");
        when(staffMapper.selectById(12L)).thenReturn(st);

        OaStaffPerfTemplate tpl = new OaStaffPerfTemplate();
        tpl.setId(1L);
        tpl.setName("园区月度默认模板");
        tpl.setEvalDay(25);
        when(templateMapper.selectById(1L)).thenReturn(tpl);
        when(perfMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            OaStaffPerformance p = inv.getArgument(0);
            p.setId(88L);
            return 1;
        }).when(perfMapper).insert(any(OaStaffPerformance.class));

        Map<String, Object> out = service.saveEvaluation(new OaStaffPerformanceService.SaveEvalReq(
                12L, "2026-12", 1L,
                List.of(
                        new OaStaffPerformanceService.ScoreItem("quality", "岗位履职", 30, new BigDecimal("28"), ""),
                        new OaStaffPerformanceService.ScoreItem("attendance", "出勤纪律", 20, new BigDecimal("19"), ""),
                        new OaStaffPerformanceService.ScoreItem("standard", "操作规范", 20, new BigDecimal("18"), ""),
                        new OaStaffPerformanceService.ScoreItem("service", "服务协作", 15, new BigDecimal("14"), ""),
                        new OaStaffPerformanceService.ScoreItem("bonus", "主动改进", 15, new BigDecimal("13"), "")
                ),
                null, null, "SUBMITTED", "罗经理", null, "工作踏实负责", "继续保持"
        ));

        assertEquals(new BigDecimal("92.00"), out.get("totalScore"));
        assertEquals("S", out.get("grade"));
        assertEquals("SUBMITTED", out.get("evalStatus"));

        ArgumentCaptor<OaStaffPerformance> cap = ArgumentCaptor.forClass(OaStaffPerformance.class);
        verify(perfMapper).insert(cap.capture());
        assertEquals(LocalDate.of(2026, 12, 25), cap.getValue().getEvalDate());
    }
}
