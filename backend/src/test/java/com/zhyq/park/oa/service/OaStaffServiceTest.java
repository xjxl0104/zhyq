package com.zhyq.park.oa.service;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffShift;
import com.zhyq.park.oa.mapper.OaParkStaffMapper;
import com.zhyq.park.oa.mapper.OaStaffShiftMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OaStaffServiceTest {

    @Mock OaParkStaffMapper staffMapper;
    @Mock OaStaffShiftMapper shiftMapper;
    @Mock SysFileMapper sysFileMapper;

    private OaStaffService service() {
        return new OaStaffService(staffMapper, shiftMapper, sysFileMapper);
    }

    @Test
    void saveStaffValidatesNameAndBindsIdCardFiles() {
        OaStaffService svc = service();
        OaParkStaff invalid = new OaParkStaff();
        assertThrows(BizException.class, () -> svc.saveStaff(invalid));

        OaParkStaff req = new OaParkStaff();
        req.setName("陈明");
        req.setUnitName("智汇园区物业公司");
        req.setPosition("安保主管");
        req.setPhone("13900001111");
        req.setIdCardNo("44010119900101123x");
        req.setIdCardFrontFileId(101L);
        req.setIdCardBackFileId(102L);
        doAnswer(inv -> {
            OaParkStaff s = inv.getArgument(0);
            s.setId(77L);
            return 1;
        }).when(staffMapper).insert(any(OaParkStaff.class));

        OaParkStaff saved = svc.saveStaff(req);
        assertEquals(77L, saved.getId());
        assertEquals("44010119900101123X", saved.getIdCardNo());
        assertEquals("ON_DUTY", saved.getWorkStatus());
        assertTrue(saved.getStaffNo().startsWith("YG"));
        verify(sysFileMapper, times(1)).update(isNull(), any());
    }

    @Test
    void saveShiftUpsertsPresetAndClearsOnEmpty() {
        OaStaffService svc = service();
        OaParkStaff staff = new OaParkStaff();
        staff.setId(10L);
        when(staffMapper.selectById(10L)).thenReturn(staff);
        when(shiftMapper.selectOne(any())).thenReturn(null);

        OaStaffShift saved = svc.saveShift(new OaStaffService.ShiftSaveReq(
                10L, LocalDate.of(2026, 12, 1), "MORNING", null, null, null, "1号门岗", ""));
        assertNotNull(saved);
        assertEquals("早班", saved.getShiftName());
        assertEquals("07:00", saved.getStartTime());
        assertEquals("15:00", saved.getEndTime());
        verify(shiftMapper).insert(any(OaStaffShift.class));

        assertNull(svc.saveShift(new OaStaffService.ShiftSaveReq(
                10L, LocalDate.of(2026, 12, 1), "CLEAR", null, null, null, null, null)));
        verify(shiftMapper).delete(any());
    }
}
