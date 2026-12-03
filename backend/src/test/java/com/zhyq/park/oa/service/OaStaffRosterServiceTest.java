package com.zhyq.park.oa.service;

import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffShift;
import com.zhyq.park.oa.mapper.OaParkStaffMapper;
import com.zhyq.park.oa.mapper.OaStaffShiftMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

class OaStaffRosterServiceTest {

    private OaParkStaffMapper staffMapper;
    private OaStaffShiftMapper shiftMapper;
    private OaStaffRosterService service;

    @BeforeEach
    void setUp() {
        staffMapper = Mockito.mock(OaParkStaffMapper.class);
        shiftMapper = Mockito.mock(OaStaffShiftMapper.class);
        service = new OaStaffRosterService(staffMapper, shiftMapper);
    }

    @Test
    void importRosterFile_parsesMultiMonthHuaduYelinCsvCleanly() {
        String csv = """
                "2026年6月花都椰林排班表
                General staff roster ",,,,,,,,,,,,,,,标识调整栏
                编号,姓名,岗位,23,24,25,26,27,28,29,30,早班,晚班,休,备注
                ,,,周二,周三,周四,周五,周六,周日,周一,周二,,,,,
                1,胡佩涛,队长,早,早,早,早,早,早,早,休,7,0,1,
                2,王祥彬,保安员,晚,晚,晚,晚,晚,晚,休,早,1,6,1,
                备注说明：可以在此处填写公司的排班规定。
                "版权申明：
                Copyright Notes:"
                "2026年10月花都椰林排班表
                General staff roster "
                编号,姓名,岗位,联系方式,1,2,3,4,5,早班,晚班,休
                ,,,,周四,周五,周六,周日,周一,,,
                1,王祥彬,队长,17767908700,早,早,休,病,假,,,
                2,罗园,物业经理,15019066831,入,早,早,早,离,,,
                """;

        AtomicLong staffSeq = new AtomicLong(1);
        List<OaParkStaff> insertedStaff = new ArrayList<>();
        List<OaStaffShift> insertedShifts = new ArrayList<>();

        when(staffMapper.selectList(any())).thenReturn(List.of());
        doAnswer(inv -> {
            OaParkStaff st = inv.getArgument(0);
            st.setId(staffSeq.getAndIncrement());
            insertedStaff.add(st);
            return 1;
        }).when(staffMapper).insert(any(OaParkStaff.class));

        when(shiftMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            OaStaffShift sh = inv.getArgument(0);
            insertedShifts.add(sh);
            return 1;
        }).when(shiftMapper).insert(any(OaStaffShift.class));

        MockMultipartFile file = new MockMultipartFile(
                "file", "2026花都椰林排班表.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));

        Map<String, Object> result = service.importRosterFile(file, "2026-12", null);

        assertEquals(List.of("2026-06", "2026-10"), result.get("importedMonths"));
        assertEquals(3, insertedStaff.size()); // 胡佩涛, 王祥彬, 罗园
        assertEquals("花都椰林", insertedStaff.get(0).getUnitName());
        assertEquals(8 + 8 + 5 + 5, insertedShifts.size());
        assertTrue(insertedShifts.stream().anyMatch(s -> "SICK".equals(s.getShiftCode())));
        assertTrue(insertedShifts.stream().anyMatch(s -> "LEAVE".equals(s.getShiftCode())));
        assertTrue(insertedShifts.stream().anyMatch(s -> "ONBOARD".equals(s.getShiftCode())));
        assertTrue(insertedShifts.stream().anyMatch(s -> "RESIGNED".equals(s.getShiftCode())));
        assertEquals("FLEX", OaStaffRosterService.parseShiftSymbol("机"));
        assertEquals("FLEX", OaStaffRosterService.parseShiftSymbol("机动班"));
        assertEquals("机", OaStaffRosterService.shortLabelOf("FLEX"));
    }
}
